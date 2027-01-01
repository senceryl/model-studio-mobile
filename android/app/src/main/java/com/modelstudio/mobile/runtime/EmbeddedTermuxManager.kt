package com.modelstudio.mobile.runtime

import com.modelstudio.mobile.uiText

import android.content.Context
import android.system.Os
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

enum class TermuxStatus {
    NOT_INITIALIZED,
    EXTRACTING,
    READY,
    ERROR,
}

enum class UbuntuDistroStatus {
    NOT_INSTALLED,
    INSTALLING,
    READY,
    ERROR,
}

enum class ShellRuntimeMode(val id: String, val label: String) {
    TERMUX_BIONIC("termux", "Termux (Bionic)"),
    PROOT_UBUNTU("ubuntu", "PRoot Ubuntu (glibc)"),
}

data class UbuntuDistroState(
    val status: UbuntuDistroStatus = UbuntuDistroStatus.NOT_INSTALLED,
    val message: String = uiText("PRoot Ubuntu (glibc) kurulu değil"),
    val diskUsageMb: Long = 0L,
    val selfTestPassed: Boolean? = null,
    val selfTestDetail: String = "",
)

data class TermuxEnvironmentState(
    val status: TermuxStatus = TermuxStatus.NOT_INITIALIZED,
    val message: String = uiText("Gömülü Termux hazırlanıyor..."),
    val progressPercent: Int = 0,
    val installedPackageCount: Int = 0,
    val selfTestPassed: Boolean? = null,
    val selfTestDetail: String = "",
)

data class TermuxCommandResult(
    val exitCode: Int,
    val output: String,
)

/**
 * Manages the embedded Termux ARM64 bootstrap inside `filesDir/termux/usr` using bundled
 * `libproot.so` + `libproot_loader.so` + `libtermux_sh.so` with an isolated app-private
 * PRoot rootfs (`filesDir/termux/rootfs`).
 *
 * The isolated rootfs guarantees `/data/data/com.termux/files/usr` and `/data/data/com.termux/files/home`
 * never traverse the host's `/data/data/com.termux` directory (preventing Android SELinux/EACCES
 * failures when external Termux is installed).
 */
class EmbeddedTermuxManager(private val context: Context) {
    private val nativeLibDir = File(context.applicationInfo.nativeLibraryDir ?: File(context.filesDir, "native").absolutePath)
    val prootBinary = File(nativeLibDir, "libproot.so")
    val prootLoaderBinary = File(nativeLibDir, "libproot_loader.so")
    val tallocLibrary = File(nativeLibDir, "libtalloc.so")
    val shmemLibrary = File(nativeLibDir, "libandroid-shmem.so")
    val termuxShBinary = File(nativeLibDir, "libtermux_sh.so")
    val studioPtyBinary = File(nativeLibDir, "libstudio_pty.so")

    val appDataDir: File = context.filesDir.parentFile ?: context.filesDir
    val termuxRootDir = File(context.filesDir, "termux")
    val rootfsDir = File(termuxRootDir, "rootfs")
    val usrDir = File(termuxRootDir, "usr")
    val prootLibDir = File(termuxRootDir, "proot_lib")
    val tmpDir = File(termuxRootDir, "tmp")
    val homeDir = File(context.filesDir, "home")
    val binDir = File(context.filesDir, "bin")
    val termuxShScript = File(binDir, "termux-sh")
    val ubuntuShScript = File(binDir, "ubuntu-sh")
    val ubuntuBaseDir = File(context.filesDir, "ubuntu")
    val ubuntuRootfsDir = File(ubuntuBaseDir, "rootfs")
    val ubuntuProcStubsDir = File(ubuntuBaseDir, "proc_stubs")
    val ubuntuMarkerFile = File(ubuntuBaseDir, ".ubuntu_ready_v1")

    val markerFile = File(termuxRootDir, ".bootstrap_ready_v2")
    private val legacyMarkerV1 = File(termuxRootDir, ".bootstrap_ready_v1")
    val extractingFlagFile = File(termuxRootDir, ".bootstrap_extracting")
    private val extractMutex = Mutex()

    private val _state = MutableStateFlow(TermuxEnvironmentState())
    val state: StateFlow<TermuxEnvironmentState> = _state.asStateFlow()

    private val _ubuntuState = MutableStateFlow(UbuntuDistroState())
    val ubuntuState: StateFlow<UbuntuDistroState> = _ubuntuState.asStateFlow()

    fun isReady(): Boolean =
        markerFile.exists() &&
            rootfsDir.isDirectory &&
            File(usrDir, "bin/bash").canExecute() &&
            File(usrDir, "bin/coreutils").canExecute() &&
            prootBinary.canExecute() &&
            prootLoaderBinary.exists()

    @Synchronized
    fun ensureProotLibSymlinks() {
        listOf(termuxRootDir, rootfsDir, usrDir, prootLibDir, tmpDir, homeDir, binDir).forEach { it.mkdirs() }
        recreateSymlink(tallocLibrary, File(prootLibDir, "libtalloc.so.2"))
        recreateSymlink(shmemLibrary, File(prootLibDir, "libandroid-shmem.so"))
        ensureRootfsMountpoints()
        ensureUbuntuProcStubs()
        writeTermuxShellWrapper()
        writeUbuntuShellWrapper()
    }

    private val previousUbuntu = File(ubuntuBaseDir, "previous")
    private fun ubuntuComplete(dir: File) =
        listOf("usr/bin/bash","usr/bin/env","usr/bin/script","usr/bin/stty","usr/lib/ld-linux-aarch64.so.1")
            .all { File(dir,it).let { f -> f.isFile && f.length() > 0 && f.canExecute() } }

    fun isUbuntuInstalled(): Boolean = synchronized(InstallTree) {
        if (!ubuntuMarkerFile.isFile) return@synchronized false
        runCatching {
            if (!ubuntuComplete(ubuntuRootfsDir)) ubuntuBaseDir.withUbuntuMutation { InstallTree.recover(ubuntuRootfsDir, previousUbuntu, ::ubuntuComplete) }
            ubuntuMarkerFile.length() == 3L && ubuntuMarkerFile.readText() == "v1\n" && ubuntuComplete(ubuntuRootfsDir)
        }.getOrDefault(false)
    }

    fun ensureUbuntuProcStubs() {
        ubuntuProcStubsDir.mkdirs()
        val stubs = mapOf(
            "loadavg" to "0.12 0.08 0.05 1/128 1234\n",
            "stat" to buildString {
                appendLine("cpu  1000 0 500 50000 0 0 0 0 0 0")
                appendLine("cpu0 1000 0 500 50000 0 0 0 0 0 0")
                appendLine("intr 0")
                appendLine("ctxt 1000")
                appendLine("btime 1700000000")
                appendLine("processes 100")
                appendLine("procs_running 1")
                appendLine("procs_blocked 0")
            },
            "uptime" to "12345.67 12345.67\n",
            "version" to "Linux version 6.1.0-antigravity (gcc (Ubuntu 13.3.0) 13.3.0) #1 SMP PREEMPT\n",
            "vmstat" to buildString {
                appendLine("nr_free_pages 500000")
                appendLine("nr_active_anon 100000")
                appendLine("nr_inactive_anon 50000")
                appendLine("nr_active_file 100000")
                appendLine("nr_inactive_file 50000")
            },
        )
        stubs.forEach { (name, content) ->
            val f = File(ubuntuProcStubsDir, name)
            if (!f.exists()) {
                runCatching { f.writeText(content, Charsets.UTF_8) }
            }
        }
    }

    fun refreshUbuntuState() {
        if (isUbuntuInstalled()) {
            _ubuntuState.value = _ubuntuState.value.copy(
                status = UbuntuDistroStatus.READY,
                message = uiText("PRoot Ubuntu (glibc) hazır ✓"),
            )
        } else if (_ubuntuState.value.status != UbuntuDistroStatus.INSTALLING) {
            _ubuntuState.value = UbuntuDistroState(
                status = UbuntuDistroStatus.NOT_INSTALLED,
                message = uiText("PRoot Ubuntu (glibc) kurulu değil"),
            )
        }
    }

    fun writeUbuntuShellWrapper(): File {
        binDir.mkdirs()
        ensureUbuntuProcStubs()
        prepareGuestDirs(ubuntuRootfsDir, appDataDir)
        if (context.getSharedPreferences("device_privilege", 0).getBoolean("root_previously_granted", false)) {
            File(context.filesDir, ".root-authorized").createNewFile()
        }
        val hostBinds = listOf("/sdcard", "/storage").filter { File(it).exists() }
        val scriptContent = buildUbuntuWrapperScript(
            prootBinPath = prootBinary.absolutePath,
            prootLoaderPath = prootLoaderBinary.absolutePath,
            prootLibDirPath = prootLibDir.absolutePath,
            ubuntuRootfsPath = ubuntuRootfsDir.absolutePath,
            ubuntuReadyFilePath = ubuntuMarkerFile.absolutePath,
            procStubsDirPath = ubuntuProcStubsDir.absolutePath,
            tmpDirPath = tmpDir.absolutePath,
            homeDirPath = homeDir.absolutePath,
            appDataDirPath = appDataDir.absolutePath,
            termuxShPath = termuxShScript.absolutePath,
            hostBinds = hostBinds,
        )
        installText(ubuntuShScript, scriptContent, executable = true)
        return ubuntuShScript
    }

    /**
     * Generates the self-contained POSIX `/system/bin/sh` wrapper at `filesDir/bin/termux-sh`.
     * Baking app-private paths and existing host binds directly into this script guarantees:
     * 1. Isolated PRoot rootfs (`-r filesDir/termux/rootfs`) that NEVER traverses host `/data/data/com.termux`
     * 2. Always sets `$PATH` before `exec libproot.so` (eliminating `$PATH=(null)`)
     * 3. Resilient even if a parent process strips custom `AGY_*` environment variables
     * 4. Works immediately with zero external NDK recompilation required
     */
    fun writeTermuxShellWrapper(): File {
        binDir.mkdirs()
        val hostSystemBinds = listOf(
            "/system",
            "/vendor",
            "/apex",
            "/product",
            "/system_ext",
            "/odm",
            "/dev",
            "/proc",
            "/sys",
            "/etc",
            "/storage",
            "/sdcard",
            "/mnt",
            "/data/local/tmp",
        ).filter { File(it).exists() }

        val scriptContent = buildTermuxWrapperScript(
            prootBinPath = prootBinary.absolutePath,
            prootLoaderPath = prootLoaderBinary.absolutePath,
            prootLibDirPath = prootLibDir.absolutePath,
            rootfsDirPath = rootfsDir.absolutePath,
            usrDirPath = usrDir.absolutePath,
            homeDirPath = homeDir.absolutePath,
            tmpDirPath = tmpDir.absolutePath,
            binDirPath = binDir.absolutePath,
            appDataDirPath = appDataDir.absolutePath,
            packageName = context.packageName,
            nativeLibDirPath = nativeLibDir.absolutePath,
            readyFilePath = markerFile.absolutePath,
            extractingFilePath = extractingFlagFile.absolutePath,
            hostSystemBinds = hostSystemBinds,
        )

        installText(termuxShScript, scriptContent, executable = true)
        return termuxShScript
    }

    /**
     * Creates all guest mountpoint directories inside our app-private PRoot rootfs (`0755`, owned by this app)
     * so PRoot bind mounts never hit EACCES/ENOENT on Android system/app directories.
     */
    fun ensureRootfsMountpoints() {
        val dirs = mutableListOf(
            "data/data/com.termux/files/usr",
            "data/data/com.termux/files/home",
            "data/user/0/com.termux/files/usr",
            "data/user/0/com.termux/files/home",
            "data/data/${context.packageName}",
            "data/local/tmp",
            "tmp",
            "dev",
            "proc",
            "sys",
            "system",
            "vendor",
            "apex",
            "linkerconfig",
            "product",
            "system_ext",
            "odm",
            "etc",
            "storage",
            "sdcard",
            "mnt",
        )
        appDataDir.absolutePath.trimStart('/').takeIf { it.isNotBlank() }?.let { dirs.add(it) }
        nativeLibDir.absolutePath.trimStart('/').takeIf { it.isNotBlank() }?.let { dirs.add(it) }

        dirs.forEach { rel ->
            File(rootfsDir, rel).mkdirs()
        }
    }

    /**
     * Defense-in-depth: ensures critical coreutils/shell symlinks & executable bits exist
     * even if an upgrade or interrupted run missed them.
     */
    private fun ensureEssentialTermuxSymlinks() {
        val bin = File(usrDir, "bin")
        val bash = File(bin, "bash")
        val coreutils = File(bin, "coreutils")
        if (bash.exists() && !isSymlink(bash)) {
            runCatching { Os.chmod(bash.absolutePath, 0x1ED) }
        }
        if (coreutils.exists() && !isSymlink(coreutils)) {
            runCatching { Os.chmod(coreutils.absolutePath, 0x1ED) }
        }
        if (coreutils.exists()) {
            val envLink = File(bin, "env")
            if (!envLink.exists() && runCatching { Os.lstat(envLink.absolutePath) }.isFailure) {
                runCatching { Os.symlink("coreutils", envLink.absolutePath) }
            }
        }
        if (bash.exists()) {
            val shLink = File(bin, "sh")
            if (!shLink.exists() && runCatching { Os.lstat(shLink.absolutePath) }.isFailure) {
                runCatching { Os.symlink("bash", shLink.absolutePath) }
            }
        }
        File(usrDir, "tmp").mkdirs()
        ensureDefaultFastMirror()
    }

    /**
     * Points Termux `pkg`/`apt` to the fast global Cloudflare mirror if no mirror is selected yet,
     * preventing `pkg update` from probing 30+ mirrors and causing slow/dropped connections.
     */
    private fun ensureDefaultFastMirror() {
        runCatching {
            val chosenMirror = File(usrDir, "etc/termux/chosen_mirrors")
            val cfMirror = File(usrDir, "etc/termux/mirrors/north_america/packages-cf.termux.dev")
            if (!chosenMirror.exists() && runCatching { Os.lstat(chosenMirror.absolutePath) }.isFailure && cfMirror.exists()) {
                chosenMirror.parentFile?.mkdirs()
                Os.symlink("/data/data/com.termux/files/usr/etc/termux/mirrors/north_america/packages-cf.termux.dev", chosenMirror.absolutePath)
            }
            val sourcesList = File(usrDir, "etc/apt/sources.list")
            if (sourcesList.exists()) {
                val txt = sourcesList.readText()
                if (txt.contains("packages.termux.dev") && !txt.contains("packages-cf.termux.dev")) {
                    sourcesList.writeText(txt.replace("packages.termux.dev", "packages-cf.termux.dev"))
                }
            }
        }
    }

    /**
     * Extracts `assets/termux-bootstrap-aarch64.zip` once on first boot, or upgrades v1 -> v2 seamlessly.
     * Safe to call multiple times concurrently; returns true when ready.
     */
    fun canBootstrapOffline() = isReady() || RuntimeArchive.TERMUX.available(context)

    suspend fun ensureBootstrapReady(forceReinstall: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        extractMutex.withLock {
            val stage = File(termuxRootDir, "usr.staging")
            val previous = File(termuxRootDir, "usr.previous")
            fun complete(dir: File) = File(dir, "bin/bash").canExecute() && File(dir, "bin/coreutils").canExecute()
            InstallTree.recover(usrDir, previous, ::complete)
            ensureProotLibSymlinks()

            if (!forceReinstall && isReady()) {
                ensureEssentialTermuxSymlinks()
                val count = countInstalledPackages()
                _state.value = _state.value.copy(
                    status = TermuxStatus.READY,
                    message = uiText("Gömülü Termux hazır ({0} paket)", count),
                    progressPercent = 100,
                    installedPackageCount = count,
                )
                refreshUbuntuState()
                return@withLock true
            }

            // Fast in-place upgrade from v1 bootstrap if binaries are intact
            if (!forceReinstall &&
                legacyMarkerV1.exists() &&
                File(usrDir, "bin/bash").canExecute() &&
                File(usrDir, "bin/coreutils").canExecute()
            ) {
                ensureRootfsMountpoints()
                ensureEssentialTermuxSymlinks()

                val rootfsEtc = File(termuxRootDir, "rootfs/etc").apply { mkdirs() }
                val rootfsResolv = File(rootfsEtc, "resolv.conf")
                if (!rootfsResolv.exists() || rootfsResolv.length() == 0L) {
                    runCatching { rootfsResolv.writeText("nameserver 1.1.1.1\nnameserver 8.8.8.8\n", Charsets.UTF_8) }
                }
                markerFile.writeText("v2\n")
                val count = countInstalledPackages()
                _state.value = _state.value.copy(
                    status = TermuxStatus.READY,
                    message = uiText("Gömülü Termux hazır ({0} paket)", count),
                    progressPercent = 100,
                    installedPackageCount = count,
                )
                refreshUbuntuState()
                return@withLock true
            }

            if (!prootBinary.exists() || !prootLoaderBinary.exists()) {
                _state.value = TermuxEnvironmentState(
                    status = TermuxStatus.ERROR,
                    message = uiText("Gömülü proot ikilileri bulunamadı"),
                )
                return@withLock false
            }

            _state.value = TermuxEnvironmentState(
                status = TermuxStatus.EXTRACTING,
                message = uiText("Gömülü Termux ortamı kuruluyor..."),
                progressPercent = 5,
            )

            try {
                val open = RuntimeArchive.TERMUX.verified(context)
                extractingFlagFile.writeText("extracting\n")
                UbuntuArchive.discard(stage)
                check(stage.mkdirs())
                fun safePath(relative: String): File {
                    require(!relative.startsWith("/") && ".." !in relative.split('/') && relative.isNotBlank())
                    return File(stage, relative)
                }

                val symlinks = mutableListOf<Pair<String, String>>()
                val execFiles = mutableListOf<String>()
                var extracted = 0
                val estimatedEntries = 2050

                open().use { assetStream ->
                    ZipInputStream(assetStream.buffered(64 * 1024)).use { zis ->
                        val buffer = ByteArray(32 * 1024)
                        while (true) {
                            ensureActive()
                            val entry = zis.nextEntry ?: break
                            val name = entry.name
                            when {
                                name == "SYMLINKS.txt" -> {
                                    val text = zis.readBytes().toString(Charsets.UTF_8)
                                    text.lineSequence().forEach { rawLine ->
                                        val line = rawLine.trimEnd('\r', '\n')
                                        val idx = line.indexOf('\u2190')
                                        if (idx > 0) {
                                            symlinks.add(line.substring(0, idx) to line.substring(idx + 1))
                                        }
                                    }
                                }
                                name == "EXEC_FILES.txt" -> {
                                    val text = zis.readBytes().toString(Charsets.UTF_8)
                                    text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.forEach {
                                        execFiles.add(it)
                                    }
                                }
                                entry.isDirectory -> {
                                    safePath(name).mkdirs()
                                }
                                else -> {
                                    val outFile = safePath(name)
                                    outFile.parentFile?.mkdirs()
                                    BufferedOutputStream(FileOutputStream(outFile), 32 * 1024).use { bos ->
                                        while (true) {
                                            val n = zis.read(buffer)
                                            if (n <= 0) break
                                            bos.write(buffer, 0, n)
                                        }
                                    }
                                }
                            }
                            zis.closeEntry()
                            extracted++
                            if (extracted % 120 == 0) {
                                val pct = (5 + (extracted * 75 / estimatedEntries)).coerceIn(5, 80)
                                _state.value = _state.value.copy(
                                    status = TermuxStatus.EXTRACTING,
                                    message = uiText("Gömülü Termux çıkarılıyor (%{0})...", pct),
                                    progressPercent = pct,
                                )
                            }
                        }
                    }
                }

                _state.value = _state.value.copy(
                    status = TermuxStatus.EXTRACTING,
                    message = uiText("Sembolik bağlantılar ve izinler ayarlanıyor..."),
                    progressPercent = 85,
                )

                // Recreate symlinks
                for ((target, relPath) in symlinks) {
                    val dest = safePath(relPath)
                    dest.parentFile?.mkdirs()
                    if (dest.exists() || runCatching { Os.lstat(dest.absolutePath) }.isSuccess) {
                        dest.delete()
                    }
                    runCatching { Os.symlink(target, dest.absolutePath) }
                }

                // Restore executable permissions on all Termux binaries, libs, and apt methods
                for (rel in execFiles) {
                    val f = safePath(rel)
                    if (f.exists() && !isSymlink(f)) {
                        runCatching { Os.chmod(f.absolutePath, 0x1ED) } // 0755
                    }
                }
                // Extra safety sweep on bin/, libexec/, and apt methods
                listOf("bin", "libexec", "lib/apt/methods").forEach { sub ->
                    safePath(sub).walkTopDown().onEnter { !isSymlink(it) }.forEach { f ->
                        if (f.isFile && !isSymlink(f)) {
                            runCatching { Os.chmod(f.absolutePath, 0x1ED) }
                        }
                    }
                }

                // Ensure apt/dpkg required directories exist
                listOf(
                    "etc/apt/apt.conf.d",
                    "etc/apt/preferences.d",
                    "etc/apt/sources.list.d",
                    "var/log/apt",
                    "var/lib/apt/lists/partial",
                    "var/cache/apt/archives/partial",
                    "var/lib/dpkg/updates",
                    "var/lib/dpkg/triggers",
                    "tmp",
                ).forEach { safePath(it).mkdirs() }

                InstallTree.activate(usrDir, previous, stage, ::complete) {
                    ensureRootfsMountpoints()
                    ensureEssentialTermuxSymlinks()
                    installText(markerFile, "v2\n")
                }
                legacyMarkerV1.delete()
                runCatching { UbuntuArchive.discard(previous) }

                val rootfsEtc = File(termuxRootDir, "rootfs/etc").apply { mkdirs() }
                val rootfsResolv = File(rootfsEtc, "resolv.conf")
                if (!rootfsResolv.exists() || rootfsResolv.length() == 0L) {
                    runCatching { rootfsResolv.writeText("nameserver 1.1.1.1\nnameserver 8.8.8.8\n", Charsets.UTF_8) }
                }

                val pkgCount = countInstalledPackages()
                _state.value = TermuxEnvironmentState(
                    status = TermuxStatus.READY,
                    message = uiText("Gömülü Termux hazır ({0} paket)", pkgCount),
                    progressPercent = 100,
                    installedPackageCount = pkgCount,
                )
                refreshUbuntuState()
                true
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                _state.value = TermuxEnvironmentState(
                    status = TermuxStatus.ERROR,
                    message = uiText("Termux kurulum hatası: {0}", e.message),
                )
                false
            } finally {
                extractingFlagFile.delete()
            }
        }
    }

    fun buildEnvExtras(): Map<String, String> {
        ensureProotLibSymlinks()
        return mapOf(
            "AGY_PROOT_BIN" to prootBinary.absolutePath,
            "AGY_PROOT_LOADER" to prootLoaderBinary.absolutePath,
            "AGY_PROOT_LIB_DIR" to prootLibDir.absolutePath,
            "AGY_TERMUX_ROOTFS" to rootfsDir.absolutePath,
            "AGY_TERMUX_READY_FILE" to markerFile.absolutePath,
            "AGY_TERMUX_EXTRACTING_FILE" to extractingFlagFile.absolutePath,
            "AGY_TERMUX_USR" to usrDir.absolutePath,
            "AGY_TERMUX_HOME" to homeDir.absolutePath,
            "AGY_TERMUX_TMP" to tmpDir.absolutePath,
            "AGY_BIN_DIR" to binDir.absolutePath,
            "AGY_APP_DATA_DIR" to appDataDir.absolutePath,
            "AGY_NATIVE_LIB_DIR" to nativeLibDir.absolutePath,
        )
    }

    /**
     * Executes a bash command inside the embedded Termux proot environment.
     */
    suspend fun runBashCommand(
        command: String,
        cwd: String = homeDir.absolutePath,
        extraEnv: Map<String, String> = emptyMap(),
        timeoutSec: Long = 120,
        pipe: TerminalPipe? = null,
    ): TermuxCommandResult = withContext(Dispatchers.IO) {
        if (!isReady()) {
            val ok = ensureBootstrapReady()
            if (!ok) {
                return@withContext TermuxCommandResult(1, uiText("Gömülü Termux henüz hazır değil: {0}", _state.value.message))
            }
        }
        try {
            ensureProotLibSymlinks()
            val pb = ProcessBuilder("/system/bin/sh", termuxShScript.absolutePath, "-c", command)
                .directory(File(cwd).takeIf { it.exists() && it.isDirectory } ?: homeDir)
                .redirectErrorStream(true)
            pb.environment().putAll(buildEnvExtras())
            pb.environment().putAll(extraEnv)

            val result = collectShellProcess(pb.start(), timeoutSec, pipe)
            if (command.contains("pkg ") || command.contains("apt") || command.contains("dpkg")) {
                refreshPackageCount()
            }
            result
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            TermuxCommandResult(1, uiText("Termux çalıştırma hatası: {0}", e.message))
        }
    }

    /**
     * Runs a fast end-to-end health check inside `libtermux_sh.so` -> `libproot.so` -> `bash`.
     * If it fails, automatically re-runs with `AGY_TERMUX_VERBOSE=1` for instant diagnostics.
     */
    suspend fun runSelfTest(): TermuxCommandResult {
        val probeCmd = "echo \"OK:\$(uname -m) bash=\$(command -v bash) env=\$(command -v env) git=\$(command -v git) apt=\$(command -v apt-get)\""
        val res = runBashCommand(probeCmd, timeoutSec = 20)
        val passed = res.exitCode == 0 && res.output.contains("OK:")
        if (passed) {
            _state.value = _state.value.copy(
                selfTestPassed = true,
                selfTestDetail = res.output.lines().firstOrNull { it.contains("OK:") } ?: res.output,
            )
            return res
        }
        val diag = runBashCommand(
            probeCmd,
            extraEnv = mapOf("AGY_TERMUX_VERBOSE" to "1"),
            timeoutSec = 20,
        )
        _state.value = _state.value.copy(
            selfTestPassed = false,
            selfTestDetail = res.output.ifBlank { "exit=${res.exitCode}" }.take(200),
        )
        return TermuxCommandResult(
            res.exitCode,
            buildString {
                appendLine("=== Termux Self-Test Hata (exit=${res.exitCode}) ===")
                appendLine(res.output)
                if (diag.output.isNotBlank() && diag.output != res.output) {
                    appendLine(uiText("=== Verbose PRoot Teşhis ==="))
                    appendLine(diag.output.take(1600))
                }
            }.trimEnd(),
        )
    }

    suspend fun runTermuxPostRepairAptSync(extraEnv: Map<String, String> = emptyMap()): TermuxCommandResult {
        ensureDefaultFastMirror()
        return runBashCommand(
            command = "dpkg --configure -a; apt-get update && apt-get -f install -y && apt-get install -y git curl ca-certificates",
            extraEnv = extraEnv,
            timeoutSec = 240,
        )
    }

    suspend fun installUbuntuDistro(): TermuxCommandResult = ubuntuMutex.withLock {
        withContext(Dispatchers.IO) {
            val staged = File(ubuntuBaseDir,"staging")
            val previous = previousUbuntu
            try {
                ubuntuBaseDir.withUbuntuMutation { InstallTree.recover(ubuntuRootfsDir, previous, ::ubuntuComplete) }
                ensureProotLibSymlinks()
                if (isUbuntuInstalled()) return@withContext TermuxCommandResult(0,uiText("Ubuntu hazır."))
                _ubuntuState.value = UbuntuDistroState(status = UbuntuDistroStatus.INSTALLING,
                    message = uiText("APK içindeki Ubuntu doğrulanıyor ve kuruluyor…"))
                ubuntuBaseDir.withUbuntuMutation { UbuntuArchive.discard(staged) }
                check(ubuntuBaseDir.usableSpace > 220000000L) { uiText("Ubuntu için boş alan yetersiz.") }
                UbuntuArchive.extract(RuntimeArchive.UBUNTU.verified(context),staged,
                    { file, path -> Os.symlink(path,file.absolutePath) }) { ensureActive() }

                val rootfsSubDirs = mutableListOf(
                    "dev",
                    "dev/shm",
                    "proc",
                    "sys",
                    "tmp",
                    "root",
                    "sdcard",
                    "storage",
                    "etc",
                    "etc/apt/apt.conf.d",
                )
                appDataDir.absolutePath.trimStart('/').takeIf { it.isNotBlank() }?.let { rootfsSubDirs.add(it) }
                rootfsSubDirs.add("data/data/"+context.packageName)
                rootfsSubDirs.forEach {
                    val dir = File(staged,it)
                    check(dir.isDirectory || dir.mkdirs()) { uiText("Ubuntu için boş alan yetersiz.") }
                }

                val resolvFile = File(staged, "etc/resolv.conf")
                if (resolvFile.exists() || runCatching { Os.lstat(resolvFile.absolutePath) }.isSuccess) {
                    check(resolvFile.delete())
                }
                resolvFile.writeText("nameserver 1.1.1.1\nnameserver 8.8.8.8\n", Charsets.UTF_8)

                val hostsFile = File(staged, "etc/hosts")
                hostsFile.writeText("127.0.0.1 localhost\n::1 localhost ip6-localhost ip6-loopback\n", Charsets.UTF_8)

                val aptProotConf = File(staged, "etc/apt/apt.conf.d/99antigravity-proot")
                aptProotConf.writeText(
                    "APT::Sandbox::User \"root\";\nAcquire::http::Pipeline-Depth \"0\";\n",
                    Charsets.UTF_8,
                )

                ensureUbuntuProcStubs()
                ensureActive()
                val usageMb = java.nio.file.Files.walk(staged.toPath()).use { paths ->
                    paths.filter { java.nio.file.Files.isRegularFile(it,java.nio.file.LinkOption.NOFOLLOW_LINKS) }.mapToLong { it.toFile().length() }.sum() / 1048576
                }
                ensureActive()
                ubuntuBaseDir.withUbuntuMutation {
                    InstallTree.activate(ubuntuRootfsDir, previous, staged, ::ubuntuComplete) {
                        installText(ubuntuMarkerFile, "v1\n")
                    }
                    prepareGuestDirs(ubuntuRootfsDir, appDataDir)
                }

                _ubuntuState.value = UbuntuDistroState(
                    status = UbuntuDistroStatus.READY,
                    message = uiText("PRoot Ubuntu (glibc) kuruldu ve hazır ✓"),
                    diskUsageMb = usageMb,
                )
                TermuxCommandResult(0, uiText("PRoot Ubuntu 24.04 ARM64 başarıyla kuruldu ({0} MB)", usageMb))
            } catch (ce: CancellationException) {
                _ubuntuState.value = UbuntuDistroState()
                refreshUbuntuState()
                throw ce
            } catch (e: Exception) {
                _ubuntuState.value = UbuntuDistroState(
                    status = UbuntuDistroStatus.ERROR,
                    message = uiText("Ubuntu kurulum hatası: {0}", e.message),
                )
                TermuxCommandResult(1, e.message ?: uiText("Ubuntu kurulum hatası"))
            } finally {
                runCatching { ubuntuBaseDir.withUbuntuMutation { UbuntuArchive.discard(staged) } }
            }
        }
    }

    suspend fun removeUbuntuDistro(): TermuxCommandResult = withContext(Dispatchers.IO) {
        val deleted = ubuntuMutex.withLock { runCatching { ubuntuBaseDir.withUbuntuMutation { UbuntuArchive.discard(ubuntuBaseDir) } }.isSuccess }
        writeUbuntuShellWrapper()
        refreshUbuntuState()
        if (deleted) {
            TermuxCommandResult(0, uiText("PRoot Ubuntu ortamı kaldırıldı."))
        } else {
            TermuxCommandResult(1, "PRoot Ubuntu dizini tamamen silinemedi: ${ubuntuBaseDir.absolutePath}")
        }
    }

    suspend fun runUbuntuCommand(
        command: String,
        cwd: String = homeDir.absolutePath,
        extraEnv: Map<String, String> = emptyMap(),
        timeoutSec: Long = 180,
        pipe: TerminalPipe? = null,
    ): TermuxCommandResult = withContext(Dispatchers.IO) {
        if (!isUbuntuInstalled()) {
            return@withContext TermuxCommandResult(1, uiText("PRoot Ubuntu (glibc) henüz kurulu değil."))
        }
        try {
            ensureProotLibSymlinks()
            val pb = ProcessBuilder("/system/bin/sh", ubuntuShScript.absolutePath, "-c", command)
                .directory(File(cwd).takeIf { it.exists() && it.isDirectory } ?: homeDir)
                .redirectErrorStream(true)
            pb.environment().putAll(buildEnvExtras())
            pb.environment().putAll(extraEnv)

            val result = collectShellProcess(pb.start(), timeoutSec, pipe)
            result
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            TermuxCommandResult(1, uiText("PRoot Ubuntu çalıştırma hatası: {0}", e.message))
        }
    }

    suspend fun runUbuntuSelfTest(extraEnv: Map<String, String> = emptyMap()): TermuxCommandResult {
        val probe = "echo \"UBUNTU_OK:\$(uname -m) \$(. /etc/os-release 2>/dev/null && echo \$PRETTY_NAME) ldd=\$(ldd --version 2>&1 | head -n 1)\""
        val res = runUbuntuCommand(probe, extraEnv = extraEnv, timeoutSec = 30)
        val passed = res.exitCode == 0 && res.output.contains("UBUNTU_OK:")
        _ubuntuState.value = _ubuntuState.value.copy(
            selfTestPassed = passed,
            selfTestDetail = if (passed) {
                res.output.lines().firstOrNull { it.contains("UBUNTU_OK:") } ?: res.output
            } else {
                res.output.ifBlank { "exit=${res.exitCode}" }.take(200)
            },
        )
        return res
    }

    fun refreshPackageCount() {
        if (!isReady()) return
        val count = countInstalledPackages()
        _state.value = _state.value.copy(
            status = TermuxStatus.READY,
            message = uiText("Gömülü Termux hazır ({0} paket)", count),
            progressPercent = 100,
            installedPackageCount = count,
        )
    }

    fun countInstalledPackages(): Int {
        val statusFile = File(usrDir, "var/lib/dpkg/status")
        if (!statusFile.exists()) return 0
        return runCatching {
            statusFile.useLines { seq ->
                seq.count { it.startsWith("Package: ") }
            }
        }.getOrDefault(0)
    }

    private fun isSymlink(file: File): Boolean = runCatching {
        val st = Os.lstat(file.absolutePath)
        (st.st_mode and 0xF000) == 0xA000 // S_IFLNK
    }.getOrDefault(false)

    private fun recreateSymlink(target: File, link: File) {
        if (link.exists() || runCatching { Os.lstat(link.absolutePath) }.isSuccess) {
            if (runCatching { Os.readlink(link.absolutePath) }.getOrNull() == target.absolutePath) return
            val tmp = File(link.parentFile, link.name + ".new")
            tmp.delete()
            try {
                Os.symlink(target.absolutePath, tmp.absolutePath)
                Os.rename(tmp.absolutePath, link.absolutePath)
            } finally { tmp.delete() }
        } else Os.symlink(target.absolutePath, link.absolutePath)
    }

    companion object {
        private val ubuntuMutex = Mutex()
        const val BOOTSTRAP_ASSET_NAME = "termux-bootstrap-aarch64.zip"
        private val ubuntuArm64Regex = Regex("""ubuntu-base-24\.04(?:\.(\d+))?-base-arm64\.tar\.gz""")

        private fun sq(value: String): String = "'" + value.replace("'", "'\\''") + "'"

        fun parseLatestUbuntuArm64Filename(sha256Sums: String): String? {
            return ubuntuArm64Regex.findAll(sha256Sums)
                .map { match ->
                    val patch = match.groupValues.getOrNull(1)?.toIntOrNull() ?: 0
                    patch to match.value
                }
                .maxByOrNull { it.first }
                ?.second
        }

        internal fun buildUbuntuWrapperScript(
            prootBinPath: String,
            prootLoaderPath: String,
            prootLibDirPath: String,
            ubuntuRootfsPath: String,
            ubuntuReadyFilePath: String,
            procStubsDirPath: String,
            tmpDirPath: String,
            homeDirPath: String,
            appDataDirPath: String,
            termuxShPath: String,
            hostBinds: List<String>,
        ): String {
            val guestPath = File(File(prootBinPath).parentFile, "libstudio_guest.so").absolutePath
            val binds = mutableListOf(
                "-b /dev",
                "-b /proc",
                "-b /sys",
                "-b ${sq("$tmpDirPath:/dev/shm")}",
                "-b ${sq("$tmpDirPath:/tmp")}",
                "-b ${sq("$procStubsDirPath/loadavg:/proc/loadavg")}",
                "-b ${sq("$procStubsDirPath/stat:/proc/stat")}",
                "-b ${sq("$procStubsDirPath/uptime:/proc/uptime")}",
                "-b ${sq("$procStubsDirPath/version:/proc/version")}",
                "-b ${sq("$procStubsDirPath/vmstat:/proc/vmstat")}",
                "-b ${sq("$homeDirPath:/root")}",
            )
            if (appDataDirPath.isNotBlank()) {
                binds.add("-b ${sq("$appDataDirPath:$appDataDirPath")}")
            }
            val alias = "/data/data/" + appDataDirPath.substringAfterLast('/')
            if (appDataDirPath.startsWith("/data/user/0/")) binds.add("-b "+sq("$appDataDirPath:$alias"))
            hostBinds.forEach { p ->
                if (p.isNotBlank()) binds.add("-b ${sq(p)}")
            }
            val bindArgs = binds.joinToString(" \\\n    ")

            return buildString {
                appendLine("#!/system/bin/sh")
                appendLine("PROG=\"\${0##*/}\"")
                appendLine("if [ \"\$AGY_IN_UBUNTU_PROOT\" = '1' ]; then")
                appendLine("  if [ \"\$PROG\" = 'ubuntu-exec' ] && [ \$# -ge 1 ]; then")
                appendLine("    exec \"\$@\"")
                appendLine("  fi")
                appendLine("  exec /bin/bash \"\$@\"")
                appendLine("fi")
                appendLine()
                appendLine("TERMUX_SH=${sq(termuxShPath)}")
                appendLine("UBUNTU_ROOTFS=${sq(ubuntuRootfsPath)}")
                appendLine("UBUNTU_READY=${sq(ubuntuReadyFilePath)}")
                appendLine("PROOT_BIN=${sq(prootBinPath)}")
                appendLine("if [ ! -f \"\$UBUNTU_READY\" ] || { [ ! -e \"\$UBUNTU_ROOTFS/usr/bin/bash\" ] && [ ! -e \"\$UBUNTU_ROOTFS/bin/bash\" ]; }; then")
                appendLine("  exec \"\$TERMUX_SH\" \"\$@\"")
                appendLine("fi")
                appendLine()
                appendLine("if [ \"\$AGY_IN_TERMUX_PROOT\" = '1' ]; then")
                appendLine("  echo 'Error: cannot run PRoot Ubuntu inside an active Termux PRoot session. Switch shell runtime to PRoot Ubuntu (glibc) instead.' >&2")
                appendLine("  exit 1")
                appendLine("fi")
                appendLine()
                appendLine("CUR_PWD=\"\$(pwd 2>/dev/null || echo '/root')\"")
                appendLine("GUEST_CWD=\"\$CUR_PWD\"")
                appendLine("case \"\$CUR_PWD\" in")
                appendLine("  ${sq(appDataDirPath)}*|${sq(alias)}*|/root*|/sdcard*|/storage*|/tmp*) ;;")
                appendLine("  *) GUEST_CWD='/root' ;;")
                appendLine("esac")
                appendLine()
                appendLine("export LD_LIBRARY_PATH=${sq(prootLibDirPath)}")
                appendLine("export PROOT_LOADER=${sq(prootLoaderPath)}")
                appendLine("export PROOT_TMP_DIR=${sq(tmpDirPath)}")
                appendLine("export PROOT_NO_SECCOMP='1'")
                appendLine("export PATH='/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin'")
                appendLine()
                // Claude must see the app UID. Keep PRoot's simulated root for package management.
                appendLine("FAKE_ROOT=-0")
                appendLine("GUEST_USER=root")
                appendLine("if [ \"\$MS_APP_UID\" = '1' ]; then FAKE_ROOT=''; GUEST_USER=android; fi")
                appendLine("guest_env() {")
                appendLine("  launcher=\"\$1\"; shift")
                appendLine("  \"\$launcher\" \\")
                appendLine("    /usr/bin/env -i \\")
                appendLine("      HOME=/root \\")
                appendLine("      USER=\$GUEST_USER \\")
                appendLine("      SHELL=/bin/bash \\")
                appendLine("      TERM=xterm-256color \\")
                appendLine("      LANG=C.UTF-8 \\")
                appendLine("      DEBIAN_FRONTEND=noninteractive \\")
                appendLine("      AGY_IN_UBUNTU_PROOT=1 \\")
                appendLine("      \${HTTP_PROXY:+\"HTTP_PROXY=\$HTTP_PROXY\"} \\")
                appendLine("      \${HTTPS_PROXY:+\"HTTPS_PROXY=\$HTTPS_PROXY\"} \\")
                appendLine("      \${http_proxy:+\"http_proxy=\$http_proxy\"} \\")
                appendLine("      \${https_proxy:+\"https_proxy=\$https_proxy\"} \\")
                appendLine("      \${NO_PROXY:+\"NO_PROXY=\$NO_PROXY\"} \\")
                appendLine("      \${no_proxy:+\"no_proxy=\$no_proxy\"} \\")
                val prootBinPath = if (appDataDirPath.isNotBlank()) "$appDataDirPath/files/proot-bin:" else ""
                appendLine("      \${AGY_CTL_PORT:+\"AGY_CTL_PORT=\$AGY_CTL_PORT\"} \\")
                appendLine("      \${AGY_CTL_TOKEN:+\"AGY_CTL_TOKEN=\$AGY_CTL_TOKEN\"} \\")
                appendLine("      \${BROWSER:+\"BROWSER=\$BROWSER\"} \\")
                appendLine("      PATH=${sq("${prootBinPath}/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin")} \\")
                appendLine("      \"\$@\"")
                appendLine("}")
                appendLine("native_guest() {")
                appendLine("  ${sq(guestPath)} --launch ${sq(appDataDirPath)} \"\$GUEST_CWD\" \"\$@\"")
                appendLine("}")
                appendLine("run_ubuntu_proot() {")
                appendLine("  exec \"\$PROOT_BIN\" --link2symlink \$FAKE_ROOT -r \"\$UBUNTU_ROOTFS\" \\")
                appendLine("    $bindArgs \\")
                appendLine("    -w \"\$GUEST_CWD\" \\")
                appendLine("    \"\$@\"")
                appendLine("}")
                appendLine()
                appendLine("if [ \"\$PROG\" = 'ubuntu-exec' ] && [ \$# -ge 1 ]; then")
                appendLine("  :")
                appendLine("else")
                appendLine("  set -- /bin/bash \"\$@\"")
                appendLine("fi")
                val choice = sq("$appDataDirPath/files/ubuntu-engine")
                val granted = sq("$appDataDirPath/files/.root-authorized")
                appendLine("backend=\$(/system/bin/cat $choice 2>/dev/null || echo auto)")
                appendLine("if [ -x ${sq(guestPath)} ] && { [ \"\$backend\" = chroot ] || { [ \"\$backend\" = auto ] && [ -f $granted ]; }; }; then")
                appendLine("  guest_env native_guest \"\$@\"")
                appendLine("  rc=\$?; [ \"\$rc\" = 125 ] || exit \"\$rc\"")
                appendLine("fi")
                appendLine("guest_env run_ubuntu_proot \"\$@\"")
            }
        }

        internal fun buildTermuxWrapperScript(
            prootBinPath: String,
            prootLoaderPath: String,
            prootLibDirPath: String,
            rootfsDirPath: String,
            usrDirPath: String,
            homeDirPath: String,
            tmpDirPath: String,
            binDirPath: String,
            appDataDirPath: String,
            packageName: String,
            nativeLibDirPath: String,
            readyFilePath: String,
            extractingFilePath: String,
            hostSystemBinds: List<String>,
        ): String {
            val binds = mutableListOf<String>()
            hostSystemBinds.forEach { p -> binds.add("-b ${sq(p)}") }
            if (appDataDirPath.isNotBlank()) {
                binds.add("-b ${sq("$appDataDirPath:$appDataDirPath")}")
                val legacyAppDir = "/data/data/$packageName"
                if (packageName.isNotBlank() && legacyAppDir != appDataDirPath) {
                    binds.add("-b ${sq("$appDataDirPath:$legacyAppDir")}")
                }
            }
            if (nativeLibDirPath.isNotBlank()) {
                binds.add("-b ${sq("$nativeLibDirPath:$nativeLibDirPath")}")
            }
            binds.add("-b ${sq("$usrDirPath/tmp:/tmp")}")
            binds.add("-b ${sq("$usrDirPath:/data/data/com.termux/files/usr")}")
            binds.add("-b ${sq("$homeDirPath:/data/data/com.termux/files/home")}")
            binds.add("-b ${sq("$usrDirPath:/data/user/0/com.termux/files/usr")}")
            binds.add("-b ${sq("$homeDirPath:/data/user/0/com.termux/files/home")}")

            val bindArgs = binds.joinToString(" \\\n    ")
            val innerPathVal = "/data/data/com.termux/files/usr/bin:$binDirPath:/system/bin:/vendor/bin"

            return buildString {
                appendLine("#!/system/bin/sh")
                appendLine("PROG=\"\${0##*/}\"")
                appendLine("TARGET_BIN='/data/data/com.termux/files/usr/bin/bash'")
                appendLine("case \"\$PROG\" in")
                appendLine("  termux-exec)")
                appendLine("    if [ \$# -lt 1 ]; then")
                appendLine("      echo 'Usage: termux-exec <command> [args...]' >&2")
                appendLine("      exit 1")
                appendLine("    fi")
                appendLine("    TARGET_BIN=\"\$1\"")
                appendLine("    shift")
                appendLine("    ;;")
                appendLine("  pkg) TARGET_BIN='/data/data/com.termux/files/usr/bin/pkg' ;;")
                appendLine("  apt) TARGET_BIN='/data/data/com.termux/files/usr/bin/apt' ;;")
                appendLine("  apt-get) TARGET_BIN='/data/data/com.termux/files/usr/bin/apt-get' ;;")
                appendLine("  dpkg) TARGET_BIN='/data/data/com.termux/files/usr/bin/dpkg' ;;")
                appendLine("  git) TARGET_BIN='/data/data/com.termux/files/usr/bin/git' ;;")
                appendLine("  node) TARGET_BIN='/data/data/com.termux/files/usr/bin/node' ;;")
                appendLine("  npm) TARGET_BIN='/data/data/com.termux/files/usr/bin/npm' ;;")
                appendLine("  npx) TARGET_BIN='/data/data/com.termux/files/usr/bin/npx' ;;")
                appendLine("  python) TARGET_BIN='/data/data/com.termux/files/usr/bin/python' ;;")
                appendLine("  python3) TARGET_BIN='/data/data/com.termux/files/usr/bin/python3' ;;")
                appendLine("  uv) TARGET_BIN='/data/data/com.termux/files/usr/bin/uv' ;;")
                appendLine("  uvx) TARGET_BIN='/data/data/com.termux/files/usr/bin/uvx' ;;")
                appendLine("esac")
                appendLine()
                appendLine("if [ \"\$AGY_IN_TERMUX_PROOT\" = '1' ]; then")
                appendLine("  exec \"\$TARGET_BIN\" \"\$@\"")
                appendLine("fi")
                appendLine()
                appendLine("READY_FILE=${sq(readyFilePath)}")
                appendLine("EXTRACTING_FILE=${sq(extractingFilePath)}")
                appendLine("USR_DIR=${sq(usrDirPath)}")
                appendLine("PROOT_BIN=${sq(prootBinPath)}")
                appendLine("ROOTFS_DIR=${sq(rootfsDirPath)}")
                appendLine()
                appendLine("if [ ! -f \"\$READY_FILE\" ] && [ -f \"\$EXTRACTING_FILE\" ]; then")
                appendLine("  WAIT_I=0")
                appendLine("  while [ \"\$WAIT_I\" -lt 15 ]; do")
                appendLine("    sleep 1 2>/dev/null || break")
                appendLine("    if [ -f \"\$READY_FILE\" ] || [ ! -f \"\$EXTRACTING_FILE\" ]; then")
                appendLine("      break")
                appendLine("    fi")
                appendLine("    WAIT_I=\$((WAIT_I + 1))")
                appendLine("  done")
                appendLine("fi")
                appendLine()
                appendLine("if [ ! -f \"\$READY_FILE\" ] || [ ! -x \"\$USR_DIR/bin/bash\" ] || [ ! -x \"\$PROOT_BIN\" ] || [ ! -d \"\$ROOTFS_DIR\" ]; then")
                appendLine("  if [ \"\$PROG\" = 'termux-exec' ]; then")
                appendLine("    exec \"\$TARGET_BIN\" \"\$@\"")
                appendLine("  fi")
                appendLine("  exec /system/bin/sh \"\$@\"")
                appendLine("fi")
                appendLine()
                appendLine("CUR_PWD=\"\$(pwd 2>/dev/null || echo ${sq(homeDirPath)})\"")
                appendLine("GUEST_CWD=\"\$CUR_PWD\"")
                appendLine("case \"\$CUR_PWD\" in")
                appendLine("  ${sq(appDataDirPath)}*|/data/data/com.termux*|/data/user/0/com.termux*|/sdcard*|/storage*|/tmp*|/data/local/tmp*) ;;")
                appendLine("  *) GUEST_CWD='/data/data/com.termux/files/home' ;;")
                appendLine("esac")
                appendLine()
                appendLine("export PATH=${sq(innerPathVal)}")
                appendLine("export LD_LIBRARY_PATH=${sq(prootLibDirPath)}")
                appendLine("export PROOT_LOADER=${sq(prootLoaderPath)}")
                appendLine("export PROOT_TMP_DIR=${sq(tmpDirPath)}")
                appendLine("export PROOT_NO_SECCOMP='1'")
                appendLine("export ANDROID_DATA=\"\${ANDROID_DATA:-/data}\"")
                appendLine("export ANDROID_ROOT=\"\${ANDROID_ROOT:-/system}\"")
                appendLine()
                appendLine("run_proot() {")
                appendLine("  if [ \"\$AGY_TERMUX_VERBOSE\" = '1' ]; then")
                appendLine("    exec \"\$PROOT_BIN\" --link2symlink -v 5 -r \"\$ROOTFS_DIR\" \\")
                appendLine("      $bindArgs \\")
                appendLine("      -w \"\$GUEST_CWD\" \"\$@\"")
                appendLine("  else")
                appendLine("    exec \"\$PROOT_BIN\" --link2symlink -r \"\$ROOTFS_DIR\" \\")
                appendLine("      $bindArgs \\")
                appendLine("      -w \"\$GUEST_CWD\" \"\$@\"")
                appendLine("  fi")
                appendLine("}")
                appendLine()
                appendLine("if [ -x \"\$USR_DIR/bin/env\" ]; then")
                appendLine("  run_proot /data/data/com.termux/files/usr/bin/env \\")
                appendLine("    -u LD_LIBRARY_PATH \\")
                appendLine("    PREFIX=/data/data/com.termux/files/usr \\")
                appendLine("    HOME=/data/data/com.termux/files/home \\")
                appendLine("    TMPDIR=/data/data/com.termux/files/usr/tmp \\")
                appendLine("    SHELL=/data/data/com.termux/files/usr/bin/bash \\")
                appendLine("    TERM=xterm-256color \\")
                appendLine("    LANG=C.UTF-8 \\")
                appendLine("    DEBIAN_FRONTEND=noninteractive \\")
                appendLine("    AGY_IN_TERMUX_PROOT=1 \\")
                appendLine("    SSL_CERT_FILE=/data/data/com.termux/files/usr/etc/tls/cert.pem \\")
                appendLine("    CURL_CA_BUNDLE=/data/data/com.termux/files/usr/etc/tls/cert.pem \\")
                appendLine("    PATH=${sq(innerPathVal)} \\")
                appendLine("    \"\$TARGET_BIN\" \"\$@\"")
                appendLine("elif [ -x \"\$USR_DIR/bin/coreutils\" ]; then")
                appendLine("  run_proot /data/data/com.termux/files/usr/bin/coreutils --coreutils-prog=env \\")
                appendLine("    -u LD_LIBRARY_PATH \\")
                appendLine("    PREFIX=/data/data/com.termux/files/usr \\")
                appendLine("    HOME=/data/data/com.termux/files/home \\")
                appendLine("    TMPDIR=/data/data/com.termux/files/usr/tmp \\")
                appendLine("    SHELL=/data/data/com.termux/files/usr/bin/bash \\")
                appendLine("    TERM=xterm-256color \\")
                appendLine("    LANG=C.UTF-8 \\")
                appendLine("    DEBIAN_FRONTEND=noninteractive \\")
                appendLine("    AGY_IN_TERMUX_PROOT=1 \\")
                appendLine("    PATH=${sq(innerPathVal)} \\")
                appendLine("    \"\$TARGET_BIN\" \"\$@\"")
                appendLine("else")
                appendLine("  run_proot \"\$TARGET_BIN\" \"\$@\"")
                appendLine("fi")
            }
        }
    }
}
