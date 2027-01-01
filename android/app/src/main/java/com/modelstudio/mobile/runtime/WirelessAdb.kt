package com.modelstudio.mobile.runtime

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.net.NetworkInterface

internal enum class AdbPhase { OFF, INSTALLING, PAIRING, PAIRED, CONNECTING, ONLINE, RETRY, FAILED, MISSING }
internal data class WirelessState(val phase: AdbPhase = AdbPhase.OFF, val port: Int = 0, val detail: String = "")

internal fun validPairing(port: Int, pin: String) = port in 1024..65535 && pin.matches(Regex("[0-9]{6}"))
internal fun adbTarget(port: Int): String {
    require(port in 1024..65535)
    return "127.0.0.1:$port"
}

/** Only contact this device. Never replay a shell request after transport loss. */
internal class WirelessAdb(
    context: Context, private val termux: EmbeddedTermuxManager, private val scope: CoroutineScope,
    private val guard: BiometricPrivilegeGuard,
) {
    private val prefs = context.getSharedPreferences("wireless-adb", Context.MODE_PRIVATE)
    private val nsd = context.getSystemService(NsdManager::class.java)
    private val status = MutableStateFlow(WirelessState())
    val state = status.asStateFlow()
    val online get() = status.value.phase == AdbPhase.ONLINE
    private var worker: Job? = null
    private var discovery: NsdManager.DiscoveryListener? = null
    @Volatile private var found = 0
    private val installed get() = File(termux.usrDir, "bin/adb").canExecute()

    fun resume() {
        val port = prefs.getInt("port", 0)
        if (port in 1024..65535 && worker?.isActive != true) connect(port)
    }

    private fun stop() {
        worker?.cancel()
        discovery?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        discovery = null
        found = 0
        prefs.edit().remove("port").apply()
        status.value = WirelessState()
    }

    fun disconnect() {
        val old = status.value.port
        stop()
        if (old in 1024..65535) worker = scope.launch {
            runCatching { adb("disconnect " + adbTarget(old)) }
        }
    }

    private fun run(phase: AdbPhase, action: suspend () -> Unit) {
        stop()
        status.value = WirelessState(phase)
        worker = scope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { status.value = WirelessState(AdbPhase.FAILED, detail = e.javaClass.simpleName) }
        }
    }

    fun install() = run(AdbPhase.INSTALLING) {
        val result = termux.runBashCommand("apt-get update && apt-get install -y android-tools", timeoutSec = 600)
        status.value = if (installed) WirelessState() else WirelessState(AdbPhase.MISSING, detail = result.output.takeLast(260))
    }

    private suspend fun adb(args: String, seconds: Long = 12, pin: String? = null): TermuxCommandResult =
        withContext(Dispatchers.IO) {
            check(installed)
            termux.ensureProotLibSymlinks()
            val process = ProcessBuilder("/system/bin/sh", termux.termuxShScript.absolutePath, "-c",
                "exec \"\$PREFIX/bin/adb\" -P 5039 $args").apply {
                directory(termux.homeDir)
                environment().putAll(termux.buildEnvExtras())
                redirectErrorStream(true)
            }.start()
            try {
                if (pin != null) process.outputStream.bufferedWriter().use { it.write(pin + "\n") }
                collectShellProcess(process, seconds)
            } finally { if (process.isAlive) process.destroyForcibly() }
        }

    fun pair(port: Int, pin: String) {
        if (!validPairing(port, pin)) return
        run(AdbPhase.PAIRING) {
            if (!installed) { status.value = WirelessState(AdbPhase.MISSING); return@run }
            if (!guard.authorize("wireless_pair", "ADB", "WIRELESS")) {
                status.value = WirelessState(AdbPhase.FAILED, detail = com.modelstudio.mobile.uiText("İşlem için cihaz onayı gerekli."))
                return@run
            }
            val result = adb("pair " + adbTarget(port), 45, pin)
            val ok = result.exitCode == 0 && result.output.contains("Successfully paired", true)
            status.value = WirelessState(if (ok) AdbPhase.PAIRED else AdbPhase.FAILED)
        }
    }

    @Suppress("DEPRECATION")
    private fun discover() {
        if (discovery != null) return
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) {}
            override fun onDiscoveryStopped(type: String) {}
            override fun onStartDiscoveryFailed(type: String, code: Int) {}
            override fun onStopDiscoveryFailed(type: String, code: Int) {}
            override fun onServiceLost(info: NsdServiceInfo) {}
            override fun onServiceFound(info: NsdServiceInfo) {
                val owner = this
                runCatching {
                    nsd.resolveService(info, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(s: NsdServiceInfo, code: Int) {}
                        override fun onServiceResolved(s: NsdServiceInfo) {
                            val host = s.host ?: return
                            if (runCatching { NetworkInterface.getByInetAddress(host) }.getOrNull() == null) return
                            scope.launch { if (discovery === owner && s.port in 1024..65535) found = s.port }
                        }
                    })
                }
            }
        }
        discovery = listener
        runCatching { nsd.discoverServices("_adb-tls-connect._tcp.", NsdManager.PROTOCOL_DNS_SD, listener) }
    }

    fun connect(initial: Int) {
        if (initial !in 1024..65535) return
        run(AdbPhase.CONNECTING) {
            if (!installed) { status.value = WirelessState(AdbPhase.MISSING); return@run }
            var port = initial
            var wait = 2000L
            var connected = false
            while (currentCoroutineContext().isActive) {
                if (!connected) {
                    if (found != 0) { port = found; found = 0 }
                    adb("connect " + adbTarget(port))
                }
                val check = adb("-s " + adbTarget(port) + " get-state")
                connected = check.exitCode == 0 && check.output.lineSequence().lastOrNull { it.isNotBlank() }?.trim() == "device"
                if (connected) {
                    discovery?.let { runCatching { nsd.stopServiceDiscovery(it) } }
                    discovery = null
                    found = 0
                    prefs.edit().putInt("port", port).apply()
                    status.value = WirelessState(AdbPhase.ONLINE, port)
                    wait = 2000L
                    delay(20000L)
                } else {
                    status.value = WirelessState(AdbPhase.RETRY, port)
                    discover()
                    delay(wait)
                    wait = minOf(60000L, wait * 2)
                }
            }
        }
    }

    suspend fun execute(command: String, timeout: Long): ShellExecResult {
        val connection = state.value
        if (connection.phase != AdbPhase.ONLINE) return ShellExecResult(1, "ADB offline", PrivilegeMode.WIRELESS)
        val quoted = "'" + command.replace("'", "'\\''") + "'"
        return try {
            val result = adb("-s " + adbTarget(connection.port) + " shell -T $quoted", timeout)
            ShellExecResult(result.exitCode, result.output, PrivilegeMode.WIRELESS)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { ShellExecResult(1, e.javaClass.simpleName, PrivilegeMode.WIRELESS) }
    }
}
