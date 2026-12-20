package com.antigravity.mobile.runtime

import com.antigravity.mobile.uiText

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.net.InetAddress
import java.util.Locale
import java.util.concurrent.TimeUnit

data class WebTunnelSnapshot(
    val provider: String = "cloudflare",
    val status: String = "idle", // "idle" | "installing" | "connecting" | "connected" | "error"
    val publicUrl: String = "",
    val message: String = "",
    val lastError: String? = null,
)

/**
 * Manages outbound HTTPS reverse tunnels for `RemoteControlServer` (`127.0.0.1:<port>`)
 * so the user can control Antigravity IDE Mobile directly over the internet (`https://...`)
 * without needing to be on the same Wi-Fi/LAN.
 *
 * Supported providers:
 * - `cloudflare`: Official Cloudflare Quick Tunnel (`trycloudflare.com`), auto-downloaded ARM64 binary.
 * - `pinggy`: Pinggy port-443 HTTPS SSH tunnel (`a.pinggy.io`) via embedded Termux `ssh`.
 * - `localhost_run`: `localhost.run` SSH tunnel (`lhr.life`) via embedded Termux `ssh`.
 */
class WebRemoteTunnelManager(
    private val context: Context,
    private val termuxManager: EmbeddedTermuxManager,
    private val dnsResolver: ResilientDnsResolver,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val binDir = File(context.filesDir, "bin")
    private val cloudflaredBin = File(binDir, "cloudflared")

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> =
                    dnsResolver.resolveHost(hostname).first
            })
            .build()
    }

    private val _state = MutableStateFlow(WebTunnelSnapshot())
    val state: StateFlow<WebTunnelSnapshot> = _state.asStateFlow()

    @Volatile
    private var tunnelProcess: Process? = null
    private var tunnelJob: Job? = null
    private var readerThread: Thread? = null

    fun start(
        localPort: Int,
        provider: String = "cloudflare",
        extraEnv: Map<String, String> = emptyMap(),
    ) {
        val cleanProvider = normalizeProvider(provider)
        stop()

        _state.value = WebTunnelSnapshot(
            provider = cleanProvider,
            status = "connecting",
            publicUrl = "",
            message = uiText("Web tüneli başlatılıyor ({0})...", cleanProvider),
            lastError = null,
        )

        tunnelJob = scope.launch {
            try {
                when (cleanProvider) {
                    "cloudflare" -> startCloudflareTunnel(localPort, extraEnv)
                    "pinggy" -> startSshTunnel(
                        localPort = localPort,
                        provider = "pinggy",
                        sshCommand = "ssh -p 443 -o StrictHostKeyChecking=no -o UserKnownHostsFile=/dev/null -o ServerAliveInterval=25 -o ExitOnForwardFailure=yes -R0:127.0.0.1:$localPort a.pinggy.io",
                        extraEnv = extraEnv,
                    )
                    "localhost_run" -> startSshTunnel(
                        localPort = localPort,
                        provider = "localhost_run",
                        sshCommand = "ssh -o StrictHostKeyChecking=no -o UserKnownHostsFile=/dev/null -o ServerAliveInterval=25 -o ExitOnForwardFailure=yes -R 80:127.0.0.1:$localPort nokey@localhost.run",
                        extraEnv = extraEnv,
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                _state.value = WebTunnelSnapshot(
                    provider = cleanProvider,
                    status = "error",
                    publicUrl = "",
                    message = "",
                    lastError = uiText("Web tüneli hatası: {0}", t.message ?: t::class.java.simpleName),
                )
            }
        }
    }

    @Synchronized
    fun stop() {
        tunnelJob?.cancel()
        tunnelJob = null
        val proc = tunnelProcess
        tunnelProcess = null
        if (proc != null) {
            runCatching { proc.outputStream.close() }
            runCatching { proc.destroyForcibly() }
        }
        runCatching { readerThread?.interrupt() }
        readerThread = null
        val prevProvider = _state.value.provider
        _state.value = WebTunnelSnapshot(
            provider = prevProvider,
            status = "idle",
            publicUrl = "",
            message = "",
            lastError = null,
        )
    }

    private suspend fun startCloudflareTunnel(localPort: Int, extraEnv: Map<String, String>) {
        val bin = ensureCloudflaredBinary() ?: return
        _state.value = _state.value.copy(
            status = "connecting",
            message = uiText("Cloudflare Quick Tunnel bağlanıyor..."),
            lastError = null,
        )
        val resolvFile = File(binDir, "resolv.conf")
        if (!resolvFile.exists() || resolvFile.length() == 0L) {
            runCatching {
                binDir.mkdirs()
                resolvFile.writeText("nameserver 1.1.1.1\nnameserver 8.8.8.8\n", Charsets.UTF_8)
            }
        }
        val useProot = termuxManager.prootBinary.exists() &&
            termuxManager.prootBinary.canExecute() &&
            termuxManager.prootLoaderBinary.exists() &&
            resolvFile.exists()

        val cmd = buildCloudflaredCommand(
            cloudflaredPath = bin.absolutePath,
            localPort = localPort,
            prootBinPath = if (useProot) termuxManager.prootBinary.absolutePath else null,
            resolvConfPath = if (useProot) resolvFile.absolutePath else null,
        )
        val pb = ProcessBuilder(cmd)
        pb.redirectErrorStream(true)
        pb.environment().putAll(extraEnv)
        pb.environment()["NO_PROXY"] = "127.0.0.1,localhost,::1"
        pb.environment()["no_proxy"] = "127.0.0.1,localhost,::1"
        // Go on Android has no system CA bundle in /etc/ssl: point it at Termux or Android trust stores.
        val termuxCa = File(termuxManager.usrDir, "etc/tls/cert.pem")
        if (termuxCa.exists() && termuxCa.length() > 0L) {
            pb.environment()["SSL_CERT_FILE"] = termuxCa.absolutePath
        }
        pb.environment()["SSL_CERT_DIR"] =
            "/apex/com.android.conscrypt/cacerts:/system/etc/security/cacerts"
        if (useProot) {
            val prootTmp = File(context.filesDir, "termux/tmp").apply { mkdirs() }
            val prootLib = File(context.filesDir, "termux/proot_lib")
            pb.environment()["PROOT_LOADER"] = termuxManager.prootLoaderBinary.absolutePath
            pb.environment()["PROOT_TMP_DIR"] = prootTmp.absolutePath
            if (prootLib.exists()) {
                val prevLd = pb.environment()["LD_LIBRARY_PATH"].orEmpty()
                pb.environment()["LD_LIBRARY_PATH"] = if (prevLd.isBlank()) {
                    prootLib.absolutePath
                } else {
                    "${prootLib.absolutePath}:$prevLd"
                }
            }
        }
        val proc = pb.start()
        tunnelProcess = proc
        runCatching { proc.outputStream.close() }
        monitorTunnelProcess(proc, "cloudflare")
    }

    private suspend fun startSshTunnel(
        localPort: Int,
        provider: String,
        sshCommand: String,
        extraEnv: Map<String, String>,
    ) {
        if (!termuxManager.isReady()) {
            _state.value = WebTunnelSnapshot(
                provider = provider,
                status = "error",
                lastError = uiText("Termux ortamı henüz hazır değil; Cloudflare sağlayıcısını seçin veya Termux kurulumunu bekleyin."),
            )
            return
        }
        val sshBin = File(termuxManager.usrDir, "bin/ssh")
        if (!sshBin.exists()) {
            _state.value = _state.value.copy(
                status = "installing",
                message = "OpenSSH (ssh) kuruluyor...",
            )
            val res = termuxManager.runBashCommand(
                command = "A=\"\${TMPDIR:-/tmp}/apt-archives\"; mkdir -p \"\$A/partial\" /data/data/com.termux/cache/apt/archives/partial 2>/dev/null; " +
                    "apt-get -o Dir::Cache::archives=\"\$A\" update && apt-get -o Dir::Cache::archives=\"\$A\" install -y openssh",
                extraEnv = extraEnv,
                timeoutSec = 180L,
            )
            if (!sshBin.exists()) {
                _state.value = WebTunnelSnapshot(
                    provider = provider,
                    status = "error",
                    lastError = uiText("OpenSSH kurulamadı (exit={0}): {1}", res.exitCode, res.output.takeLast(200)),
                )
                return
            }
        }
        _state.value = _state.value.copy(
            status = "connecting",
            message = uiText("{0} HTTPS tüneli bağlanıyor...", provider),
            lastError = null,
        )
        val termuxSh = File(context.filesDir, "bin/termux-sh")
        val cmd = if (termuxSh.exists()) {
            listOf(termuxSh.absolutePath, "-lc", sshCommand)
        } else {
            listOf("/system/bin/sh", "-c", sshCommand)
        }
        val pb = ProcessBuilder(cmd)
        pb.redirectErrorStream(true)
        pb.environment().putAll(extraEnv)
        val proc = pb.start()
        tunnelProcess = proc
        runCatching { proc.outputStream.close() }
        monitorTunnelProcess(proc, provider)
    }

    private suspend fun monitorTunnelProcess(proc: Process, provider: String) {
        val tailLines = ArrayDeque<String>()
        val reader = Thread({
            runCatching {
                proc.inputStream.bufferedReader(Charsets.UTF_8).use { br ->
                    while (true) {
                        val line = br.readLine() ?: break
                        val trimmed = line.trim()
                        if (trimmed.isNotEmpty()) {
                            synchronized(tailLines) {
                                tailLines.addLast(trimmed)
                                if (tailLines.size > 16) tailLines.removeFirst()
                            }
                            val foundUrl = extractPublicUrl(trimmed)
                            if (foundUrl != null) {
                                _state.value = WebTunnelSnapshot(
                                    provider = provider,
                                    status = "connected",
                                    publicUrl = foundUrl,
                                    message = uiText("Web tüneli aktif ✓"),
                                    lastError = null,
                                )
                            }
                        }
                    }
                }
            }
        }, "agy-web-tunnel-reader").apply { isDaemon = true }
        readerThread = reader
        reader.start()

        val exitCode = withContext(Dispatchers.IO) {
            DevicePrivilegeEngine.waitForProcessExit(proc, timeoutSec = 86_400L)
        }
        runCatching { reader.join(500L) }
        if (tunnelProcess === proc) {
            tunnelProcess = null
            val lastTail = synchronized(tailLines) { tailLines.takeLast(3).joinToString(" | ") }
            _state.value = WebTunnelSnapshot(
                provider = provider,
                status = "error",
                publicUrl = "",
                message = "",
                lastError = uiText("Web tüneli kapandı (exit={0}){1}", exitCode ?: "?", if (lastTail.isNotBlank()) ": $lastTail" else ""),
            )
        }
    }

    private suspend fun ensureCloudflaredBinary(): File? = withContext(Dispatchers.IO) {
        val termuxBin = File(termuxManager.usrDir, "bin/cloudflared")
        if (termuxBin.exists() && termuxBin.canExecute()) return@withContext termuxBin
        if (cloudflaredBin.exists() && cloudflaredBin.length() > 1_000_000L) {
            cloudflaredBin.setExecutable(true, false)
            return@withContext cloudflaredBin
        }

        _state.value = _state.value.copy(
            status = "installing",
            message = "Cloudflare Tunnel (cloudflared ARM64) indiriliyor...",
            lastError = null,
        )
        binDir.mkdirs()
        val tmpFile = File(binDir, "cloudflared.tmp")
        return@withContext runCatching {
            val req = Request.Builder()
                .url(CLOUDFLARED_ARM64_URL)
                .header("User-Agent", "Antigravity-IDE-Mobile")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    error("HTTP ${resp.code} (${resp.message})")
                }
                val body = resp.body ?: error(uiText("Boş yanıt"))
                FileOutputStream(tmpFile).use { out ->
                    body.byteStream().use { inp ->
                        inp.copyTo(out, bufferSize = 32 * 1024)
                    }
                }
            }
            if (tmpFile.length() < 1_000_000L) {
                tmpFile.delete()
                error(uiText("İndirilen ikili dosya eksik görünüyor"))
            }
            if (cloudflaredBin.exists()) cloudflaredBin.delete()
            if (!tmpFile.renameTo(cloudflaredBin)) {
                tmpFile.copyTo(cloudflaredBin, overwrite = true)
                tmpFile.delete()
            }
            cloudflaredBin.setExecutable(true, false)
            cloudflaredBin
        }.onFailure { err ->
            tmpFile.delete()
            _state.value = WebTunnelSnapshot(
                provider = "cloudflare",
                status = "error",
                publicUrl = "",
                message = "",
                lastError = uiText("cloudflared indirilemedi: {0}. Alternatif olarak Pinggy veya localhost.run seçebilirsiniz.", err.message),
            )
        }.getOrNull()
    }

    companion object {
        private const val CLOUDFLARED_ARM64_URL =
            "https://github.com/cloudflare/cloudflared/releases/latest/download/cloudflared-linux-arm64"

        private val TUNNEL_URL_REGEX = Regex(
            """https://[a-zA-Z0-9-]+(?:\.[a-zA-Z0-9-]+)*\.(?:trycloudflare\.com|lhr\.life|pinggy\.link|pinggy\.io)(?::\d+)?(?:/[^\s"'<>]*)?""",
            RegexOption.IGNORE_CASE,
        )

        fun normalizeProvider(raw: String): String = when (raw.trim().lowercase(Locale.ROOT)) {
            "pinggy" -> "pinggy"
            "localhost_run", "localhost.run", "lhr" -> "localhost_run"
            else -> "cloudflare"
        }

        fun buildCloudflaredCommand(
            cloudflaredPath: String,
            localPort: Int,
            prootBinPath: String? = null,
            resolvConfPath: String? = null,
        ): List<String> {
            val base = listOf(
                cloudflaredPath,
                "tunnel",
                "--no-autoupdate",
                "--protocol",
                "http2",
                "--edge-ip-version",
                "4",
                "--url",
                "http://127.0.0.1:$localPort",
            )
            return if (!prootBinPath.isNullOrBlank() && !resolvConfPath.isNullOrBlank()) {
                listOf(prootBinPath, "-b", "$resolvConfPath:/etc/resolv.conf") + base
            } else {
                base
            }
        }

        fun extractPublicUrl(line: String): String? {
            val match = TUNNEL_URL_REGEX.find(line) ?: return null
            return match.value.trimEnd('/', '.', ',', ';', ')', ']', '"', '\'')
        }
    }
}
