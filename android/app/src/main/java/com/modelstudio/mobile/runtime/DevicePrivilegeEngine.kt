package com.modelstudio.mobile.runtime

import com.modelstudio.mobile.uiText

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.webkit.MimeTypeMap
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.modelstudio.mobile.MainActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.lang.ref.WeakReference
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.atomic.AtomicReference

enum class PrivilegeMode(private val rawLabel: String) {
    ROOT("ROOT (Tam Yetki)"),
    SHIZUKU("SHIZUKU (ADB Yetkisi)"),
    WIRELESS("Wireless ADB"),
    PC_ADB("PC ADB (Özel İzinli)"),
    SANDBOX("STANDART (Uygulama Alanı)");

    val label: String get() = com.modelstudio.mobile.uiText(rawLabel)
}

data class DevicePrivilegeSnapshot(
    val mode: PrivilegeMode = PrivilegeMode.SANDBOX,
    val rootGranted: Boolean = false,
    val rootDetail: String = uiText("Henüz kontrol edilmedi"),
    val shizukuInstalled: Boolean = false,
    val shizukuRunning: Boolean = false,
    val shizukuGranted: Boolean = false,
    val pcAdbGranted: Boolean = false,
    val allFilesGranted: Boolean = false,
    val batteryUnrestricted: Boolean = false,
    val notificationsGranted: Boolean = false,
    val autoGrantNote: String = "",
)

data class ShellExecResult(
    val exitCode: Int,
    val output: String,
    val executedWith: PrivilegeMode,
)

class DevicePrivilegeEngine(private val context: Context) {
    internal val guard by lazy { BiometricPrivilegeGuard(context) }
    @Volatile internal var wireless: WirelessAdb? = null

    @Volatile
    var cachedRootGranted: Boolean = false
        private set

    private val privilegePrefs by lazy {
        runCatching { context.getSharedPreferences("device_privilege", Context.MODE_PRIVATE) }.getOrNull()
    }

    fun wasPreviouslyGrantedRoot(): Boolean =
        runCatching { privilegePrefs?.getBoolean("root_previously_granted", false) == true }.getOrDefault(false)

    fun shouldProbeRootAutomatically(): Boolean = cachedRootGranted || wasPreviouslyGrantedRoot()

    fun hasSuBinary(): Boolean = listOf(
        "/system/bin/su",
        "/system/xbin/su",
        "/sbin/su",
        "/su/bin/su",
        "/vendor/bin/su",
        "/product/bin/su",
        "/magisk/.core/bin/su",
    ).any { File(it).exists() }

    private fun recordRootProbe(granted: Boolean) {
        cachedRootGranted = granted
        runCatching {
            val marker = java.io.File(context.filesDir, ".root-authorized")
            if (granted) marker.createNewFile() else marker.delete()
        }
        runCatching {
            privilegePrefs?.edit()?.putBoolean("root_previously_granted", granted)?.apply()
        }
    }

    @Volatile
    private var activeActivityRef: WeakReference<Activity> = WeakReference(null)
    private val mainHandler = Handler(Looper.getMainLooper())

    fun attachActivity(activity: Activity?) {
        activeActivityRef = WeakReference(activity)
    }

    fun detachActivity(activity: Activity) {
        if (activeActivityRef.get() === activity) {
            activeActivityRef = WeakReference(null)
        }
    }

    fun isShizukuInstalled(): Boolean {
        return try {
            context.packageManager.getPackageInfo("moe.shizuku.privileged.api", 0)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun isShizukuRunning(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    fun isShizukuGranted(): Boolean {
        if (!isShizukuRunning()) return false
        return runCatching {
            !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
    }

    fun isAllFilesAccessGranted(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            true
        }
    }

    fun isBatteryUnrestricted(): Boolean = runCatching {
        val pm = context.getSystemService(PowerManager::class.java)
        pm?.isIgnoringBatteryOptimizations(context.packageName) ?: true
    }.getOrDefault(false)

    fun isNotificationsGranted(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun isPcAdbPermissionGranted(): Boolean {
        val writeSecure = ContextCompat.checkSelfPermission(context, "android.permission.WRITE_SECURE_SETTINGS") ==
            PackageManager.PERMISSION_GRANTED
        val dumpPerm = ContextCompat.checkSelfPermission(context, "android.permission.DUMP") ==
            PackageManager.PERMISSION_GRANTED
        return hasPcAdbGrants(writeSecure, dumpPerm)
    }

    fun buildPcAdbGrantCommand(): String = buildPcAdbGrantCommandForPackage(context.packageName)

    /**
     * Automatically grants background execution, battery whitelist, notification, storage,
     * phantom-process-killer exemption, and secure permissions whenever Root or Shizuku ADB privilege is available.
     */
    suspend fun autoGrantAppPermissions(): ShellExecResult = withContext(Dispatchers.IO) {
        val pkg = context.packageName
        val cmd = listOf(
            "dumpsys deviceidle whitelist +$pkg 2>/dev/null || true",
            "cmd appops set $pkg RUN_IN_BACKGROUND allow 2>/dev/null || true",
            "cmd appops set $pkg RUN_ANY_IN_BACKGROUND allow 2>/dev/null || true",
            "am set-standby-bucket $pkg active 2>/dev/null || true",
            "cmd appops set $pkg MANAGE_EXTERNAL_STORAGE allow 2>/dev/null || true",
            "pm grant $pkg android.permission.POST_NOTIFICATIONS 2>/dev/null || true",
            "pm grant $pkg android.permission.WRITE_SECURE_SETTINGS 2>/dev/null || true",
            "pm grant $pkg android.permission.DUMP 2>/dev/null || true",
            "pm grant $pkg android.permission.READ_EXTERNAL_STORAGE 2>/dev/null || true",
            "device_config set_sync_disabled_for_tests persistent 2>/dev/null || true",
            "device_config put activity_manager max_phantom_processes 2147483647 2>/dev/null || true",
            "settings put global settings_enable_monitor_phantom_procs false 2>/dev/null || true",
            "echo AUTO_GRANT_DONE",
        ).joinToString("; ")
        execPrivileged(cmd, timeoutSec = 20)
    }

    fun openAppDetailsSettings() {
        runCatching {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }

    fun openNotificationSettings() {
        runCatching {
            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }.onFailure {
            openAppDetailsSettings()
        }
    }

    fun openBatteryOptimizationSettings() {
        runCatching {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }.onFailure {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
    }

    suspend fun inspectPrivileges(probeRoot: Boolean = true, autoGrantIfPrivileged: Boolean = false): DevicePrivilegeSnapshot = withContext(Dispatchers.IO) {
        var rootOk = cachedRootGranted
        var rootDetail = if (rootOk) "uid=0(root)" else uiText("Root algılanmadı")
        if (probeRoot) {
            val res = runRootCommand("id", timeoutSec = 4)
            rootOk = res.exitCode == 0 && res.output.contains("uid=0")
            recordRootProbe(rootOk)
            rootDetail = if (rootOk) res.output.trim() else res.output.ifBlank { uiText("Root erişimi yok") }
        }

        val shizukuInstalled = isShizukuInstalled()
        val shizukuRunning = isShizukuRunning()
        val shizukuGranted = isShizukuGranted()

        var autoNote = ""
        if (autoGrantIfPrivileged && (rootOk || shizukuGranted)) {
            val needsGrant = !isBatteryUnrestricted() || !isAllFilesAccessGranted() || !isNotificationsGranted() || !isPcAdbPermissionGranted()
            if (needsGrant) {
                val res = autoGrantAppPermissions()
                if (res.output.contains("AUTO_GRANT_DONE") || res.exitCode == 0) {
                    autoNote = uiText("Arka plan, pil ve dosya izinleri {0} ile otomatik verildi ✓", if (rootOk) "Root" else "Shizuku")
                }
            }
        }

        val allFiles = isAllFilesAccessGranted()
        val batteryUnrestricted = isBatteryUnrestricted()
        val notificationsGranted = isNotificationsGranted()
        val pcAdbGranted = isPcAdbPermissionGranted()

        val mode = when {
            rootOk -> PrivilegeMode.ROOT
            shizukuGranted -> PrivilegeMode.SHIZUKU
            wireless?.online == true -> PrivilegeMode.WIRELESS
            pcAdbGranted -> PrivilegeMode.PC_ADB
            else -> PrivilegeMode.SANDBOX
        }

        DevicePrivilegeSnapshot(
            mode = mode,
            rootGranted = rootOk,
            rootDetail = rootDetail,
            shizukuInstalled = shizukuInstalled,
            shizukuRunning = shizukuRunning,
            shizukuGranted = shizukuGranted,
            pcAdbGranted = pcAdbGranted,
            allFilesGranted = allFiles,
            batteryUnrestricted = batteryUnrestricted,
            notificationsGranted = notificationsGranted,
            autoGrantNote = autoNote,
        )
    }

    fun requestShizukuPermission(requestCode: Int = 1001): String {
        if (!isShizukuRunning()) {
            return if (isShizukuInstalled()) {
                uiText("Shizuku kurulu ancak servisi çalışmıyor. Shizuku uygulamasından Kablosuz Hata Ayıklama ile başlatın.")
            } else {
                uiText("Shizuku uygulaması kurulu değil. Root yoksa Shizuku kurarak tam ADB yetkisi verebilirsiniz.")
            }
        }
        return try {
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                uiText("Shizuku izni zaten verilmiş.")
            } else if (Shizuku.shouldShowRequestPermissionRationale()) {
                uiText("Shizuku ayarlarından Antigravity IDE uygulamasına izin verin.")
            } else {
                Shizuku.requestPermission(requestCode)
                uiText("Shizuku izin penceresi açıldı.")
            }
        } catch (e: Exception) {
            uiText("Shizuku izin hatası: {0}", e.message)
        }
    }

    fun openShizukuApp() {
        val launch = context.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(launch)
        } else {
            openGoogleAuthInBrowser("https://shizuku.rikka.app/")
        }
    }

    fun openAllFilesSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                    data = Uri.parse("package:${context.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                return
            } catch (_: Exception) {
                // Fallback below
            }
        }
        val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(fallback)
    }

    fun openDeveloperOptions() {
        val intent = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(intent)
        } catch (_: Exception) {
            context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    fun openGoogleAuthInBrowser(authUrl: String): Boolean {
        val uri = Uri.parse(authUrl)
        val launchTask = Runnable {
            val activity = activeActivityRef.get()?.takeIf { !it.isFinishing && !it.isDestroyed }
            val customTabPkg = runCatching {
                androidx.browser.customtabs.CustomTabsClient.getPackageName(
                    context,
                    listOf(
                        "com.android.chrome",
                        "com.chrome.beta",
                        "com.huawei.browser",
                        "com.microsoft.emmx",
                        "org.mozilla.firefox",
                    ),
                    false,
                )
            }.getOrNull()
            try {
                val customTabs = CustomTabsIntent.Builder()
                    .setShowTitle(true)
                    .setShareState(CustomTabsIntent.SHARE_STATE_OFF)
                    .build()
                if (!customTabPkg.isNullOrBlank()) {
                    customTabs.intent.setPackage(customTabPkg)
                }
                if (activity != null) {
                    // Launch inside MainActivity's task (NO FLAG_ACTIVITY_NEW_TASK) so Custom Tabs
                    // opens in-task and closes cleanly when we return to MainActivity.
                    customTabs.launchUrl(activity, uri)
                } else {
                    customTabs.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    customTabs.launchUrl(context, uri)
                }
            } catch (_: Exception) {
                runCatching {
                    val viewIntent = Intent(Intent.ACTION_VIEW, uri).apply {
                        addCategory(Intent.CATEGORY_BROWSABLE)
                        if (activity == null) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    (activity ?: context).startActivity(viewIntent)
                }.onFailure {
                    runCatching {
                        val fallback = Intent(Intent.ACTION_VIEW, uri).apply {
                            addCategory(Intent.CATEGORY_BROWSABLE)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        context.startActivity(fallback)
                    }
                }
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            launchTask.run()
        } else {
            mainHandler.post(launchTask)
        }
        return true
    }

    /**
     * Brings MainActivity back to the foreground after Google OAuth finishes, automatically
     * dismissing any in-app Chrome Custom Tab overlay sitting on top of our task.
     */
    fun bringAppToFront() {
        mainHandler.post {
            val activity = activeActivityRef.get()?.takeIf { !it.isFinishing && !it.isDestroyed }
            val launchedFromActivity = if (activity != null) {
                runCatching {
                    val intent = Intent(activity, MainActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    }
                    activity.startActivity(intent)
                    true
                }.getOrDefault(false)
            } else false
            if (!launchedFromActivity) {
                runCatching {
                    val intent = Intent(context, MainActivity::class.java).apply {
                        addFlags(
                            Intent.FLAG_ACTIVITY_CLEAR_TOP or
                                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                                Intent.FLAG_ACTIVITY_NEW_TASK
                        )
                    }
                    context.startActivity(intent)
                }
            }
        }
    }

    fun openWebDownload(url: String): Boolean {
        if (!LocalFileLinks.isWeb(url)) return false
        return runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)
            val act = activeActivityRef.get()?.takeIf { !it.isFinishing && !it.isDestroyed }
            if (act == null) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            (act ?: context).startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun openLocalFile(path: String): Boolean {
        val file = File(path.removePrefix("file://"))
        if (!file.exists() || !file.isFile) return false
        val ext = file.extension.lowercase()
        // Some OEM MIME tables classify APKs as ZIP archives or generic binary files.
        val mime = when (ext) {
            "apk" -> "application/vnd.android.package-archive"
            "pdf" -> "application/pdf"
            else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
                ?: if (LocalFileLinks.isText(file)) "text/plain" else "*/*"
        }
        return runCatching {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime)
                clipData = ClipData.newRawUri(file.name, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val act = activeActivityRef.get()?.takeIf { !it.isFinishing && !it.isDestroyed }
            if (act != null) {
                act.startActivity(intent)
            } else {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
            }
            true
        }.getOrDefault(false)
    }

    fun shareLocalFile(path: String): Boolean {
        val file = File(path.removePrefix("file://"))
        if (!file.exists() || !file.isFile) return false
        val ext = file.extension.lowercase()
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
        return runCatching {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(sendIntent, file.name)
            val act = activeActivityRef.get()?.takeIf { !it.isFinishing && !it.isDestroyed }
            if (act != null) {
                act.startActivity(chooser)
            } else {
                chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(chooser)
            }
            true
        }.getOrDefault(false)
    }

    suspend fun execPrivileged(command: String, timeoutSec: Long = 30): ShellExecResult =
        guarded("exec", command, timeoutSec)

    private suspend fun guarded(action: String, command: String, timeoutSec: Long = 30): ShellExecResult =
        withContext(Dispatchers.IO) {
            val mode = when {
                cachedRootGranted -> PrivilegeMode.ROOT
                isShizukuGranted() -> PrivilegeMode.SHIZUKU
                wireless?.online == true -> PrivilegeMode.WIRELESS
                else -> PrivilegeMode.SANDBOX
            }
            val detail = if (action == "text") "[private]" else command
            if (!guard.authorize(action, detail, mode.name)) {
                return@withContext ShellExecResult(126, uiText("İşlem için cihaz onayı gerekli."), mode)
            }
            when (mode) {
                PrivilegeMode.ROOT -> runRootCommand(command, timeoutSec)
                PrivilegeMode.SHIZUKU -> runShizukuCommand(command, timeoutSec)
                PrivilegeMode.WIRELESS -> wireless?.takeIf { it.online }?.execute(command, timeoutSec)
                    ?: ShellExecResult(1, "ADB disconnected", mode)
                else -> runSandboxCommand(command, timeoutSec)
            }
        }

    private fun readProcessOutput(proc: Process, timeoutSec: Long, mode: PrivilegeMode, timeoutMsg: String): ShellExecResult {
        val outBuf = StringBuilder()
        val errBuf = StringBuilder()
        val outThread = Thread {
            runCatching {
                BufferedReader(InputStreamReader(proc.inputStream)).use { br ->
                    var line = br.readLine()
                    while (line != null) {
                        outBuf.append(line).append('\n')
                        line = br.readLine()
                    }
                }
            }
        }.apply { isDaemon = true }
        val errThread = Thread {
            runCatching {
                BufferedReader(InputStreamReader(proc.errorStream)).use { br ->
                    var line = br.readLine()
                    while (line != null) {
                        errBuf.append(line).append('\n')
                        line = br.readLine()
                    }
                }
            }
        }.apply { isDaemon = true }
        outThread.start()
        errThread.start()
        val exitCode = waitForProcessExit(proc, timeoutSec)
        if (exitCode == null) {
            runCatching { outThread.join(1000) }
            runCatching { errThread.join(1000) }
            return ShellExecResult(124, timeoutMsg, mode)
        }
        runCatching { outThread.join(2000) }
        runCatching { errThread.join(2000) }
        val merged = buildString {
            if (outBuf.isNotEmpty()) append(outBuf.toString().trimEnd())
            if (errBuf.isNotEmpty()) {
                if (isNotEmpty()) append('\n')
                append(errBuf.toString().trimEnd())
            }
        }
        return ShellExecResult(exitCode, merged, mode)
    }

    private fun runRootCommand(command: String, timeoutSec: Long): ShellExecResult {
        return try {
            val proc = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
            readProcessOutput(proc, timeoutSec, PrivilegeMode.ROOT, uiText("Root komutu zaman aşımına uğradı"))
        } catch (e: Exception) {
            ShellExecResult(1, e.message ?: uiText("su çalıştırılamadı"), PrivilegeMode.SANDBOX)
        }
    }

    private fun runShizukuCommand(command: String, timeoutSec: Long): ShellExecResult {
        return try {
            val method = Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java,
            )
            method.isAccessible = true
            val proc = method.invoke(null, arrayOf("sh", "-c", command), null, null) as Process
            readProcessOutput(proc, timeoutSec, PrivilegeMode.SHIZUKU, uiText("Shizuku komutu zaman aşımına uğradı"))
        } catch (t: Throwable) {
            val rootCause = if (t is InvocationTargetException) t.targetException ?: t else t
            val detail = rootCause.message?.takeIf { it.isNotBlank() } ?: rootCause::class.java.simpleName
            ShellExecResult(1, uiText("Shizuku yürütme hatası: {0}", detail), PrivilegeMode.SHIZUKU)
        }
    }

    private fun runSandboxCommand(command: String, timeoutSec: Long): ShellExecResult {
        return try {
            val proc = ProcessBuilder("/system/bin/sh", "-c", command).redirectErrorStream(true).start()
            readProcessOutput(proc, timeoutSec, PrivilegeMode.SANDBOX, uiText("Komut zaman aşımına uğradı"))
        } catch (e: Exception) {
            ShellExecResult(1, e.message ?: uiText("sh hatası"), PrivilegeMode.SANDBOX)
        }
    }

    // High-level screen & device automation helpers (Root or Shizuku)
    suspend fun takeScreenshot(outputPath: String): ShellExecResult {
        val path = shellArg(outputPath)
        return guarded("screenshot", "screencap -p $path && ls -lh $path")
    }

    suspend fun tap(x: Int, y: Int): ShellExecResult = guarded("tap", "input tap $x $y")

    suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int = 300): ShellExecResult =
        guarded("swipe", "input swipe $x1 $y1 $x2 $y2 $durationMs")

    suspend fun inputText(text: String): ShellExecResult =
        guarded("text", "input text ${shellArg(text.replace(" ", "%s"))}")

    suspend fun pressKey(keyCode: String): ShellExecResult = guarded("key", "input keyevent ${shellArg(keyCode)}")

    suspend fun dumpUiTree(): ShellExecResult {
        val path = "/data/local/tmp/studio-${java.util.UUID.randomUUID()}.xml"
        return guarded("ui-tree", "umask 077; trap 'rm -f $path' EXIT; uiautomator dump $path >/dev/null && cat $path")
    }

    suspend fun installApk(apkPath: String): ShellExecResult =
        guarded("install", "pm install -r ${shellArg(apkPath)}", timeoutSec = 60)

    private fun shellArg(s: String): String = "'" + s.replace("'", "'\\''") + "'"

    companion object {
        /**
         * Safely waits for a [Process] (including `ShizukuRemoteProcess`, which overrides blocking
         * no-arg `waitFor(): Int` rather than timed `waitFor(timeout, unit)`) without ever calling
         * `exitValue()`.
         *
         * Returns the process exit code if it exited before [timeoutSec], or `null` on timeout.
         */
        fun waitForProcessExit(proc: Process, timeoutSec: Long): Int? {
            runCatching { proc.outputStream.close() }
            val result = AtomicReference<Int?>(null)
            val waitThread = Thread({
                runCatching {
                    result.set(proc.waitFor())
                }
            }, "agy-proc-wait").apply { isDaemon = true }
            waitThread.start()
            val timeoutMs = timeoutSec.coerceAtLeast(1L) * 1000L
            try {
                waitThread.join(timeoutMs)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            result.get()?.let { return it }
            runCatching { proc.destroyForcibly() }
            runCatching { waitThread.join(500L) }
            return result.get()
        }

        fun hasPcAdbGrants(writeSecure: Boolean, dump: Boolean) = writeSecure && dump

        // First-run pairing never changes system-wide process limits or storage access.
        fun pcAdbSetup(pkg: String): String {
            require(Regex("[A-Za-z][A-Za-z0-9_.]+").matches(pkg))
            return "adb shell pm grant $pkg android.permission.WRITE_SECURE_SETTINGS\n" +
                "adb shell pm grant $pkg android.permission.DUMP"
        }

        fun buildPcAdbGrantCommandForPackage(pkg: String): String {
            return "adb shell \"dumpsys deviceidle whitelist +$pkg; " +
                "cmd appops set $pkg RUN_IN_BACKGROUND allow; " +
                "cmd appops set $pkg RUN_ANY_IN_BACKGROUND allow; " +
                "am set-standby-bucket $pkg active 2>/dev/null; " +
                "cmd appops set $pkg MANAGE_EXTERNAL_STORAGE allow; " +
                "pm grant $pkg android.permission.POST_NOTIFICATIONS 2>/dev/null; " +
                "pm grant $pkg android.permission.WRITE_SECURE_SETTINGS 2>/dev/null; " +
                "pm grant $pkg android.permission.DUMP 2>/dev/null; " +
                "device_config set_sync_disabled_for_tests persistent 2>/dev/null; " +
                "device_config put activity_manager max_phantom_processes 2147483647 2>/dev/null; " +
                "settings put global settings_enable_monitor_phantom_procs false 2>/dev/null\""
        }
    }
}
