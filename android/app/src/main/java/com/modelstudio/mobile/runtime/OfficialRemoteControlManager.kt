package com.modelstudio.mobile.runtime

import com.modelstudio.mobile.uiText

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit

/** UI snapshot of the official Antigravity CLI Remote Control (`agy remote-control serve`). */
data class OfficialRemoteSnapshot(
    /** idle | starting | needs_auth | running | error */
    val status: String = "idle",
    val message: String = "",
    val authUrl: String = "",
    val dashboardUrl: String = DASHBOARD_URL,
    val log: String = "",
    val lastError: String? = null,
) {
    companion object {
        const val DASHBOARD_URL = "https://antigravity.google.com"
    }
}

/**
 * Runs the bundled native Bionic `libagy.so` directly in headless `remote-control serve` mode.
 *
 * Android does not support `remote-control start|status|stop` (no systemd/launchd daemon manager),
 * so this manager spawns `libagy.so` directly via `ProcessBuilder` with the app's sandboxed `HOME`,
 * OAuth token (`~/.gemini/antigravity-cli/antigravity-oauth-token`), and loopback proxy.
 */
class OfficialRemoteControlManager(
    private val runtime: StudioRuntime,
    @Suppress("UNUSED_PARAMETER") private val termux: EmbeddedTermuxManager? = null,
) {
    private val _state = MutableStateFlow(OfficialRemoteSnapshot())
    val state: StateFlow<OfficialRemoteSnapshot> = _state.asStateFlow()

    @Volatile private var process: Process? = null
    @Volatile private var stoppingIntentionally: Boolean = false
    @Volatile private var activeMachineName: String = DEFAULT_MACHINE_NAME
    @Volatile private var startedAtMs: Long = 0L
    private var monitorJob: Job? = null
    private var probeJob: Job? = null
    private val logBuffer = StringBuilder()

    private val serveLogFile: File
        get() = File(runtime.tmpDir, "remote-control-serve.log")

    fun start(scope: CoroutineScope, machineName: String) {
        if (process?.isAlive == true) return
        monitorJob?.cancel()
        probeJob?.cancel()
        monitorJob = scope.launch(Dispatchers.IO) {
            stoppingIntentionally = false
            synchronized(logBuffer) { logBuffer.setLength(0) }
            val name = sanitizeMachineName(machineName)
            activeMachineName = name
            _state.value = OfficialRemoteSnapshot(
                status = "starting",
                message = uiText("Remote Control ({0}) başlatılıyor...", name),
            )
            try {
                runtime.prepareSandbox()
                if (!runtime.agy.hasSavedOAuthToken()) {
                    _state.value = _state.value.copy(
                        status = "needs_auth",
                        message = uiText("Google oturumu bulunamadı; giriş başlatılıyor..."),
                    )
                    try {
                        runtime.agy.authenticateGoogle(scope)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        _state.value = _state.value.copy(
                            status = "needs_auth",
                            message = uiText("Google hesabı girişi tamamlanamadı."),
                            lastError = t.message ?: uiText("Önce Google hesabıyla giriş yapın."),
                        )
                        return@launch
                    }
                    if (!runtime.agy.hasSavedOAuthToken()) {
                        _state.value = _state.value.copy(
                            status = "needs_auth",
                            message = uiText("OAuth token bulunamadı; önce Google hesabıyla giriş yapın."),
                        )
                        return@launch
                    }
                }

                _state.value = _state.value.copy(
                    status = "starting",
                    authUrl = "",
                    lastError = null,
                    message = uiText("Resmî Remote Control bağlanıyor ({0})...", name),
                )

                val logFile = serveLogFile
                runCatching {
                    logFile.parentFile?.mkdirs()
                    if (logFile.exists()) logFile.writeText("")
                }

                var exitCode = runServeProcess(scope, name, logFile, useLogFileFlag = true)
                if (!stoppingIntentionally && exitCode != null && exitCode != 0) {
                    val tail = synchronized(logBuffer) { logBuffer.toString().lowercase() }
                    if (tail.contains("unknown flag") && tail.contains("log-file")) {
                        synchronized(logBuffer) { logBuffer.setLength(0) }
                        _state.value = _state.value.copy(
                            status = "starting",
                            lastError = null,
                            message = uiText("Resmî Remote Control bağlanıyor ({0})...", name),
                        )
                        exitCode = runServeProcess(scope, name, logFile, useLogFileFlag = false)
                    }
                }
                finish(exitCode)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                _state.value = _state.value.copy(
                    status = "error",
                    lastError = uiText("Remote Control başlatılamadı: {0}", t.message ?: t::class.java.simpleName),
                )
            }
        }
    }

    private suspend fun runServeProcess(
        scope: CoroutineScope,
        machineName: String,
        logFile: File,
        useLogFileFlag: Boolean,
    ): Int? {
        val args = buildServeArgs(machineName, if (useLogFileFlag) logFile.absolutePath else null)
        val pb = runtime.newAgyProcess(args)
        pb.redirectErrorStream(true)
        startedAtMs = System.currentTimeMillis()
        val proc = pb.start()
        process = proc

        probeJob?.cancel()
        probeJob = scope.launch(Dispatchers.IO) {
            monitorLogAndHealth(proc, logFile, machineName, startedAtMs)
        }

        val reader = BufferedReader(InputStreamReader(proc.inputStream, Charsets.UTF_8))
        try {
            while (true) {
                val line = reader.readLine() ?: break
                onLine(line)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: java.io.IOException) {
            // Stream closed on intentional stop or process exit.
        } finally {
            probeJob?.cancel()
            probeJob = null
        }

        val code = runCatching { DevicePrivilegeEngine.waitForProcessExit(proc, 5L) }.getOrNull()
        if (process === proc) {
            process = null
        }
        return code
    }

    private suspend fun CoroutineScope.monitorLogAndHealth(
        proc: Process,
        logFile: File,
        machineName: String,
        startMs: Long,
    ) {
        var logOffset = 0L
        while (isActive && proc.isAlive && !stoppingIntentionally) {
            // 1. Tail `--log-file` output because headless `libagy.so` writes [RemoteControl] events there
            if (logFile.exists()) {
                runCatching {
                    val len = logFile.length()
                    if (len < logOffset) logOffset = 0L
                    if (len > logOffset) {
                        RandomAccessFile(logFile, "r").use { raf ->
                            raf.seek(logOffset)
                            val bytes = ByteArray((len - logOffset).coerceAtMost(65_536L).toInt())
                            val read = raf.read(bytes)
                            if (read > 0) {
                                logOffset += read
                                val chunk = String(bytes, 0, read, Charsets.UTF_8)
                                chunk.lineSequence().forEach { line ->
                                    if (line.isNotBlank()) onLine(line)
                                }
                            }
                        }
                    }
                }
            }

            // 2. Detect live connection via telemetry/mesh artifacts or clean headless startup
            val cur = _state.value
            if (cur.status == "starting") {
                val elapsed = System.currentTimeMillis() - startMs
                val hasArtifactSignal = hasLiveRemoteControlArtifact(runtime.cliDir, startMs)
                if ((hasArtifactSignal && elapsed >= ARTIFACT_READY_MS) || elapsed >= HEADLESS_READY_MS) {
                    _state.value = cur.copy(
                        status = "running",
                        message = "Uzaktan kontrol aktif ($machineName)",
                        lastError = null,
                    )
                }
            }
            delay(350L)
        }
    }

    suspend fun refreshStatus() = withContext(Dispatchers.IO) {
        val alive = process?.isAlive == true
        val cur = _state.value
        val elapsed = if (startedAtMs > 0L) System.currentTimeMillis() - startedAtMs else 0L
        val promotedRunning = alive && cur.status == "starting" &&
            (hasLiveRemoteControlArtifact(runtime.cliDir, startedAtMs) || elapsed >= ARTIFACT_READY_MS)
        _state.value = when {
            alive && (cur.status == "running" || promotedRunning) -> cur.copy(
                status = "running",
                message = "Uzaktan kontrol aktif ($activeMachineName)",
                lastError = null,
            )
            alive -> cur.copy(
                message = cur.message.ifBlank { uiText("Resmî Remote Control bağlanıyor ({0})...", activeMachineName) },
            )
            cur.status == "error" || cur.status == "needs_auth" -> cur
            else -> cur.copy(
                status = "idle",
                message = if (runtime.agy.hasSavedOAuthToken()) {
                    uiText("Süreç çalışmıyor; Başlat'a basın")
                } else {
                    uiText("Google hesabı girişi gerekli")
                },
            )
        }
    }

    fun stopNow() {
        stoppingIntentionally = true
        probeJob?.cancel()
        probeJob = null
        val proc = process
        process = null
        if (proc != null) {
            runCatching { proc.destroy() }
            val exited = runCatching { proc.waitFor(2L, TimeUnit.SECONDS) }.getOrDefault(false)
            if (!exited) {
                runCatching { proc.destroyForcibly() }
            }
        }
        monitorJob?.cancel()
        monitorJob = null
        _state.value = OfficialRemoteSnapshot(status = "idle", message = "Durduruldu")
    }

    suspend fun stop() = withContext(Dispatchers.IO) {
        stopNow()
    }

    fun restartIfRunning(scope: CoroutineScope) {
        if (process?.isAlive != true) return
        val name = activeMachineName
        stopNow()
        start(scope, name)
    }

    private fun onLine(raw: String) {
        val line = ANSI_REGEX.replace(raw, "").trim()
        if (line.isBlank()) return
        val log = synchronized(logBuffer) {
            logBuffer.append(line).append('\n')
            if (logBuffer.length > 6000) logBuffer.delete(0, logBuffer.length - 4000)
            logBuffer.toString()
        }
        _state.value = reduceOutputLine(_state.value, line, log, activeMachineName)
    }

    private fun finish(code: Int?) {
        if (stoppingIntentionally) {
            _state.value = OfficialRemoteSnapshot(status = "idle", message = "Durduruldu")
            return
        }
        val cur = _state.value
        if (cur.status == "needs_auth") return
        if (code == 0) {
            _state.value = cur.copy(
                status = "idle",
                message = cur.message.ifBlank { "Remote Control durdu" },
            )
        } else {
            val tail = synchronized(logBuffer) { logBuffer.toString().trim().takeLast(300) }
            _state.value = cur.copy(
                status = "error",
                lastError = cur.lastError ?: uiText("agy remote-control serve çıktı (exit={0}): {1}", code ?: "?", tail),
            )
        }
    }

    companion object {
        const val DEFAULT_MACHINE_NAME = "antigravity-mobile"
        private const val ARTIFACT_READY_MS = 1_500L
        private const val HEADLESS_READY_MS = 3_000L

        private val ANSI_REGEX = Regex("\u001B\\[[0-9;?]*[ -/]*[@-~]|\u001B\\][^\u0007\u001B]*(\u0007|\u001B\\\\)|\u001B[()][A-Za-z0-9]")
        private val URL_REGEX = Regex("""https?://[^\s"'<>]+""")

        fun sanitizeMachineName(raw: String): String =
            raw.trim().replace(Regex("[^a-zA-Z0-9._-]"), "-").trim('-').ifBlank { DEFAULT_MACHINE_NAME }

        fun buildServeArgs(machineName: String, logFilePath: String? = null): List<String> = buildList {
            add("--app_data_dir=antigravity-cli")
            if (!logFilePath.isNullOrBlank()) {
                add("--log-file=$logFilePath")
            }
            add("--remote-control-name=${sanitizeMachineName(machineName)}")
            add("--hub-port=0")
            add("remote-control")
            add("serve")
        }

        internal fun hasLiveRemoteControlArtifact(cliDir: File, sinceMs: Long): Boolean {
            val candidates = listOf(
                File(cliDir, "remote-control-serve-telemetry.json"),
                File(cliDir, "remote_control_mesh_identity.json"),
                File(cliDir, "cache/remote-control-serve-telemetry.json"),
            )
            val threshold = (sinceMs - 2_000L).coerceAtLeast(0L)
            return candidates.any { f -> f.exists() && f.length() > 0L && f.lastModified() >= threshold }
        }

        internal fun reduceOutputLine(
            cur: OfficialRemoteSnapshot,
            line: String,
            log: String,
            machineName: String = DEFAULT_MACHINE_NAME,
        ): OfficialRemoteSnapshot {
            val lower = line.lowercase()
            val url = URL_REGEX.find(line)?.value?.trimEnd('.', ',', ')', ']', '"', '\'')
            return when {
                url != null && (url.contains("accounts.google.com") || url.contains("oauth", true) || url.contains("/auth", true)) ->
                    cur.copy(status = "needs_auth", authUrl = url, message = uiText("Google hesabıyla giriş yapın"), log = log)
                lower.contains("not signed in") ||
                    lower.contains("no signed-in account") ||
                    lower.contains("expired or revoked") ->
                    cur.copy(
                        status = "needs_auth",
                        message = uiText("Google oturumu gerekli veya süresi dolmuş."),
                        lastError = line.take(240),
                        log = log,
                    )
                lower.contains("remote control is not enabled for your account") ||
                    lower.contains("remote-control-setting-enabled") ||
                    lower.contains("disabled by admin controls") ||
                    lower.contains("remote control user setting is off") ->
                    cur.copy(
                        status = "error",
                        message = uiText("Bu Google hesabında Remote Control etkin değil."),
                        lastError = line.take(240),
                        log = log,
                    )
                lower.contains("failed to start:") ||
                    lower.contains("server exited with an error:") ||
                    lower.contains("cli panicked:") ->
                    cur.copy(
                        status = "error",
                        lastError = line.take(240),
                        log = log,
                    )
                url != null && url.contains("antigravity.google") ->
                    cur.copy(
                        status = "running",
                        dashboardUrl = url,
                        message = "Uzaktan kontrol aktif ($machineName)",
                        lastError = null,
                        log = log,
                    )
                isRunningLine(lower) ->
                    cur.copy(
                        status = "running",
                        message = "Uzaktan kontrol aktif ($machineName)",
                        lastError = null,
                        log = log,
                    )
                cur.status == "running" -> cur.copy(log = log)
                else -> cur.copy(message = line.take(160), log = log)
            }
        }

        internal fun isRunningLine(lower: String): Boolean {
            if (lower.contains("staying disconnected") || lower.contains("failed to connect")) return false
            if (lower.contains("antigravity server is running")) return true
            if (lower.contains("starting remote control connection") || lower.contains("starting v2 remote control connection")) return true
            if (lower.contains("remote control enabled, starting connection")) return true
            if (lower.contains("remote control on for this session")) return true
            if (lower.contains("resolved proxyserverurl")) return true
            if (lower.contains("saved cli remote control hostname") || lower.contains("generated and saved default remote control hostname")) return true
            if (lower.contains("sendsignalinganswer")) return true
            if (lower.contains("press ctrl-c to stop the server")) return true
            return (lower.contains("running") || lower.contains("active") || lower.contains("connected")) &&
                !lower.contains("not running") && !lower.contains("not active") && !lower.contains("disconnected")
        }
    }
}
