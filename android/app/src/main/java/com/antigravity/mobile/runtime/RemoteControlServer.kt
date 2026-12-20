package com.antigravity.mobile.runtime

import com.antigravity.mobile.uiText

import com.antigravity.mobile.data.asBooleanOrNull
import com.antigravity.mobile.data.asDoubleOrNull
import com.antigravity.mobile.data.asIntOrNull
import com.antigravity.mobile.data.asJsonArrayOrNull
import com.antigravity.mobile.data.asJsonObjectOrNull
import com.antigravity.mobile.data.asJsonPrimitiveOrNull
import com.antigravity.mobile.data.asLongOrNull
import com.antigravity.mobile.data.asStringOrNull

import com.antigravity.mobile.data.RemoteControlSnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.BindException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

interface RemoteControlCallbacks {
    fun onGetStatusJson(): String
    fun onGetMessagesJson(): String
    fun onSendPrompt(text: String, workspace: String? = null): String
    fun onSelectWorkspace(path: String): String
    fun onRunTermux(cmd: String): String
    fun onGetOfficeJson(): String
    fun onLaunchSwarm(task: String): String
}

/**
 * Isolated LAN Remote Control HTTP server (`0.0.0.0:<port>`).
 * Strictly separated from `EmbeddedControlServer` so LAN errors, scans, or port conflicts
 * can NEVER disrupt internal OAuth callbacks or outbound proxy tunnels.
 *
 * OFF by default; starts only when explicitly enabled by the user.
 */
class RemoteControlServer(
    private val callbacks: RemoteControlCallbacks,
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val random = SecureRandom()

    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private var workerPool: ExecutorService? = null

    @Volatile
    private var currentPin: String = ""

    private val activeClients = AtomicInteger(0)

    private data class AuthAttemptState(
        val failures: Int,
        val blockedUntilMs: Long,
    )

    private val authRateLimiter = ConcurrentHashMap<String, AuthAttemptState>()

    private val _snapshot = MutableStateFlow(RemoteControlSnapshot())
    val snapshot: StateFlow<RemoteControlSnapshot> = _snapshot.asStateFlow()
    val state: StateFlow<RemoteControlSnapshot> get() = snapshot

    val isRunning: Boolean
        get() = serverSocket?.let { !it.isClosed } == true

    @Synchronized
    fun start(
        preferredPort: Int = DEFAULT_PORT,
        bindLocalhostOnly: Boolean = false,
    ): RemoteControlSnapshot {
        val existing = serverSocket
        if (existing != null && !existing.isClosed) {
            return _snapshot.value
        }

        val safeBasePort = preferredPort.coerceIn(1024, 65500)
        val bindAddr = InetAddress.getByName(if (bindLocalhostOnly) "127.0.0.1" else "0.0.0.0")
        var boundSocket: ServerSocket? = null
        var lastBindError: String? = null

        for (candidate in safeBasePort..(safeBasePort + PORT_SCAN_RANGE)) {
            try {
                boundSocket = ServerSocket(candidate, 32, bindAddr)
                break
            } catch (be: BindException) {
                lastBindError = uiText("Port {1} kullanımda: {0}", be.message, candidate)
            } catch (e: Exception) {
                lastBindError = uiText("Port {1} açılamadı: {0}", e.message, candidate)
                break
            }
        }

        val ss = boundSocket
        if (ss == null) {
            val errSnap = RemoteControlSnapshot(
                enabled = false,
                running = false,
                port = safeBasePort,
                pin = "",
                urls = emptyList(),
                connectedClients = 0,
                lastError = lastBindError ?: uiText("Uygun ağ portu bulunamadı"),
            )
            _snapshot.value = errSnap
            return errSnap
        }

        val pin = generateSixDigitPin()
        currentPin = pin
        authRateLimiter.clear()
        activeClients.set(0)
        serverSocket = ss

        val pool = Executors.newFixedThreadPool(MAX_WORKER_THREADS) { r ->
            Thread(r, "agy-remote-worker").apply { isDaemon = true }
        }
        workerPool = pool

        val boundPort = ss.localPort
        val urls = if (bindLocalhostOnly) listOf("http://127.0.0.1:$boundPort") else enumerateLanUrls(boundPort)
        val runningSnap = RemoteControlSnapshot(
            enabled = true,
            running = true,
            port = boundPort,
            pin = pin,
            urls = urls,
            connectedClients = 0,
            lastError = null,
            mode = if (bindLocalhostOnly) "web" else "both",
        )
        _snapshot.value = runningSnap

        val acceptor = Thread({
            while (!ss.isClosed) {
                try {
                    val client = ss.accept()
                    try {
                        pool.execute {
                            val currentCount = activeClients.incrementAndGet()
                            updateClientCount(currentCount)
                            try {
                                handleClient(client)
                            } catch (_: Throwable) {
                                runCatching { client.close() }
                            } finally {
                                val nextCount = activeClients.decrementAndGet().coerceAtLeast(0)
                                updateClientCount(nextCount)
                            }
                        }
                    } catch (_: Throwable) {
                        runCatching { client.close() }
                    }
                } catch (_: Throwable) {
                    if (ss.isClosed) break
                }
            }
        }, "agy-remote-accept").apply { isDaemon = true }
        acceptThread = acceptor
        acceptor.start()

        return runningSnap
    }

    @Synchronized
    fun stop(): RemoteControlSnapshot {
        runCatching { serverSocket?.close() }
        serverSocket = null
        runCatching { acceptThread?.interrupt() }
        acceptThread = null
        runCatching { workerPool?.shutdownNow() }
        workerPool = null
        currentPin = ""
        activeClients.set(0)
        authRateLimiter.clear()

        val prevPort = _snapshot.value.port.takeIf { it in 1024..65535 } ?: DEFAULT_PORT
        val stopped = RemoteControlSnapshot(
            enabled = false,
            running = false,
            port = prevPort,
            pin = "",
            urls = emptyList(),
            connectedClients = 0,
            lastError = null,
        )
        _snapshot.value = stopped
        return stopped
    }

    @Synchronized
    fun regeneratePin(): String {
        if (!isRunning) return ""
        val nextPin = generateSixDigitPin()
        currentPin = nextPin
        authRateLimiter.clear()
        _snapshot.value = _snapshot.value.copy(pin = nextPin)
        return nextPin
    }

    @Synchronized
    fun refreshLanUrls() {
        val ss = serverSocket ?: return
        if (ss.isClosed) return
        _snapshot.value = _snapshot.value.copy(urls = enumerateLanUrls(ss.localPort))
    }

    private fun updateClientCount(count: Int) {
        val cur = _snapshot.value
        if (cur.running && cur.connectedClients != count) {
            _snapshot.value = cur.copy(connectedClients = count)
        }
    }

    private fun handleClient(socket: Socket) {
        socket.use { sock ->
            sock.soTimeout = CLIENT_SOCKET_TIMEOUT_MS
            sock.tcpNoDelay = true
            val remoteIp = sock.inetAddress?.hostAddress ?: "unknown"
            val input = BufferedInputStream(sock.getInputStream())
            val output = sock.getOutputStream()

            val headerBytes = readHeaders(input) ?: return
            val headerText = String(headerBytes, Charsets.UTF_8)
            val lines = headerText.split("\r\n")
            val requestLine = lines.firstOrNull().orEmpty().split(" ")
            if (requestLine.size < 2) {
                writeHttp(output, 400, "application/json; charset=utf-8", """{"ok":false,"error":"Bad Request"}""")
                return
            }

            val method = requestLine[0].uppercase(Locale.ROOT)
            val rawTarget = requestLine[1]
            val path = rawTarget.substringBefore('?')
            val headers = lines.drop(1).mapNotNull { line ->
                val idx = line.indexOf(':')
                if (idx > 0) line.substring(0, idx).trim().lowercase(Locale.ROOT) to line.substring(idx + 1).trim()
                else null
            }.toMap()
            val clientIp = resolveClientIp(headers, remoteIp)

            if (method == "OPTIONS") {
                writeHttp(output, 204, "text/plain; charset=utf-8", "")
                return
            }

            // Serve self-contained HTML dashboard at root (PIN login happens via /api/*)
            if (method == "GET" && (path == "/" || path == "/index.html")) {
                writeHttp(output, 200, "text/html; charset=utf-8", DASHBOARD_HTML)
                return
            }

            if (!path.startsWith("/api/")) {
                writeHttp(output, 404, "application/json; charset=utf-8", """{"ok":false,"error":"Not Found"}""")
                return
            }

            // Rate-limit check per client IP (supports Cloudflare / reverse-proxy headers)
            val now = System.currentTimeMillis()
            val rateState = authRateLimiter[clientIp]
            if (rateState != null && rateState.blockedUntilMs > now) {
                val retryAfterSec = ((rateState.blockedUntilMs - now) / 1000L).coerceAtLeast(1L)
                writeHttp(
                    output,
                    429,
                    "application/json; charset=utf-8",
                    """{"ok":false,"error":${jsonQuote(uiText("Çok fazla hatalı PIN denemesi. {0}s sonra tekrar deneyin.",retryAfterSec))}}""",
                )
                return
            }

            val providedPin = extractProvidedPin(headers)
            if (!isValidPin(providedPin)) {
                val nextFailures = (rateState?.failures ?: 0) + 1
                val blockedUntil = if (nextFailures >= MAX_AUTH_FAILURES) now + RATE_LIMIT_COOLDOWN_MS else 0L
                authRateLimiter[clientIp] = AuthAttemptState(
                    failures = if (blockedUntil > 0L) 0 else nextFailures,
                    blockedUntilMs = blockedUntil,
                )
                val code = if (blockedUntil > 0L) 429 else 401
                val msg = if (blockedUntil > 0L) {
                    uiText("Çok fazla hatalı PIN denemesi. 60s bekleme süresi başlatıldı.")
                } else {
                    uiText("Yetkisiz erişim: geçersiz PIN")
                }
                writeHttp(output, code, "application/json; charset=utf-8", """{"ok":false,"error":${jsonQuote(msg)}}""")
                return
            }
            authRateLimiter.remove(clientIp)

            // Read request body with strict 256 KB cap
            val contentLengthRaw = headers["content-length"]?.toIntOrNull() ?: 0
            if (contentLengthRaw < 0 || contentLengthRaw > MAX_BODY_BYTES) {
                writeHttp(output, 413, "application/json; charset=utf-8", """{"ok":false,"error":"Payload Too Large (max 256 KB)"}""")
                return
            }
            val bodyBuf = ByteArray(contentLengthRaw)
            var totalRead = 0
            while (totalRead < contentLengthRaw) {
                val n = input.read(bodyBuf, totalRead, contentLengthRaw - totalRead)
                if (n <= 0) break
                totalRead += n
            }
            val bodyStr = String(bodyBuf, 0, totalRead, Charsets.UTF_8)

            try {
                when {
                    method == "GET" && path == "/api/status" -> {
                        writeHttp(output, 200, "application/json; charset=utf-8", callbacks.onGetStatusJson())
                    }
                    method == "GET" && path == "/api/messages" -> {
                        writeHttp(output, 200, "application/json; charset=utf-8", callbacks.onGetMessagesJson())
                    }
                    method == "GET" && path == "/api/office" -> {
                        writeHttp(output, 200, "application/json; charset=utf-8", callbacks.onGetOfficeJson())
                    }
                    method == "POST" && path == "/api/prompt" -> {
                        val obj = runCatching { json.parseToJsonElement(bodyStr).asJsonObjectOrNull() }.getOrNull()
                        val text = obj?.get("text").asStringOrNull() ?: bodyStr.trim()
                        val ws = obj?.get("workspace").asStringOrNull()?.takeIf { it.isNotBlank() }
                        if (text.isBlank()) {
                            writeHttp(output, 400, "application/json; charset=utf-8", """{"ok":false,"error":${jsonQuote(uiText("Prompt boş olamaz"))}}""")
                        } else {
                            writeHttp(output, 200, "application/json; charset=utf-8", callbacks.onSendPrompt(text, ws))
                        }
                    }
                    method == "POST" && path == "/api/workspace" -> {
                        val obj = runCatching { json.parseToJsonElement(bodyStr).asJsonObjectOrNull() }.getOrNull()
                        val wsPath = obj?.get("path").asStringOrNull() ?: bodyStr.trim()
                        if (wsPath.isBlank()) {
                            writeHttp(output, 400, "application/json; charset=utf-8", """{"ok":false,"error":${jsonQuote(uiText("Çalışma alanı yolu boş"))}}""")
                        } else {
                            writeHttp(output, 200, "application/json; charset=utf-8", callbacks.onSelectWorkspace(wsPath))
                        }
                    }
                    method == "POST" && path == "/api/termux" -> {
                        val obj = runCatching { json.parseToJsonElement(bodyStr).asJsonObjectOrNull() }.getOrNull()
                        val cmd = obj?.get("cmd").asStringOrNull() ?: bodyStr.trim()
                        if (cmd.isBlank()) {
                            writeHttp(output, 400, "application/json; charset=utf-8", """{"ok":false,"error":${jsonQuote(uiText("Komut boş"))}}""")
                        } else {
                            writeHttp(output, 200, "application/json; charset=utf-8", callbacks.onRunTermux(cmd))
                        }
                    }
                    method == "POST" && path == "/api/swarm" -> {
                        val obj = runCatching { json.parseToJsonElement(bodyStr).asJsonObjectOrNull() }.getOrNull()
                        val task = obj?.get("task").asStringOrNull() ?: bodyStr.trim()
                        if (task.isBlank()) {
                            writeHttp(output, 400, "application/json; charset=utf-8", """{"ok":false,"error":${jsonQuote(uiText("Swarm görevi boş"))}}""")
                        } else {
                            writeHttp(output, 200, "application/json; charset=utf-8", callbacks.onLaunchSwarm(task))
                        }
                    }
                    else -> {
                        writeHttp(output, 404, "application/json; charset=utf-8", """{"ok":false,"error":${jsonQuote(uiText("Bilinmeyen uç nokta: {0}",path))}}""")
                    }
                }
            } catch (t: Throwable) {
                writeHttp(
                    output,
                    500,
                    "application/json; charset=utf-8",
                    """{"ok":false,"error":${jsonQuote(t.message ?: uiText("Sunucu hatası"))}}""",
                )
            }
        }
    }

    private fun extractProvidedPin(headers: Map<String, String>): String {
        val auth = headers["authorization"].orEmpty()
        if (auth.startsWith("Bearer ", ignoreCase = true)) {
            return auth.substring(7).trim()
        }
        return headers["x-remote-pin"].orEmpty().trim()
    }

    private fun isValidPin(provided: String): Boolean {
        val expected = currentPin
        if (expected.isBlank() || provided.isBlank()) return false
        return MessageDigest.isEqual(
            expected.toByteArray(Charsets.UTF_8),
            provided.toByteArray(Charsets.UTF_8),
        )
    }

    private fun generateSixDigitPin(): String =
        "%06d".format(Locale.ROOT, random.nextInt(1_000_000))

    private fun readHeaders(input: BufferedInputStream): ByteArray? {
        val out = ByteArrayOutputStream()
        var matched = 0
        val marker = byteArrayOf('\r'.code.toByte(), '\n'.code.toByte(), '\r'.code.toByte(), '\n'.code.toByte())
        while (out.size() < MAX_HEADER_BYTES) {
            val b = input.read()
            if (b == -1) return null
            out.write(b)
            matched = if (b.toByte() == marker[matched]) matched + 1 else if (b.toByte() == marker[0]) 1 else 0
            if (matched == 4) return out.toByteArray()
        }
        return null
    }

    private fun writeHttp(output: OutputStream, status: Int, contentType: String, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val reason = when (status) {
            200 -> "OK"
            204 -> "No Content"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            404 -> "Not Found"
            413 -> "Payload Too Large"
            429 -> "Too Many Requests"
            500 -> "Internal Server Error"
            else -> "Error"
        }
        val hdr = buildString {
            append("HTTP/1.1 $status $reason\r\n")
            append("Content-Type: $contentType\r\n")
            append("Content-Length: ${bytes.size}\r\n")
            append("Cache-Control: no-store\r\n")
            append("X-Content-Type-Options: nosniff\r\n")
            append("Connection: close\r\n\r\n")
        }
        runCatching {
            output.write(hdr.toByteArray(Charsets.UTF_8))
            if (bytes.isNotEmpty()) output.write(bytes)
            output.flush()
        }
    }

    private fun jsonQuote(value: String): String {
        val sb = StringBuilder(value.length + 2)
        sb.append('"')
        for (ch in value) {
            when (ch) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> sb.append(ch)
            }
        }
        sb.append('"')
        return sb.toString()
    }

    companion object {
        const val DEFAULT_PORT = 8787
        private const val PORT_SCAN_RANGE = 8
        private const val MAX_WORKER_THREADS = 8
        private const val CLIENT_SOCKET_TIMEOUT_MS = 15_000
        private const val MAX_HEADER_BYTES = 16_384
        private const val MAX_BODY_BYTES = 256 * 1024
        private const val MAX_AUTH_FAILURES = 10
        private const val RATE_LIMIT_COOLDOWN_MS = 60_000L

        fun resolveClientIp(headers: Map<String, String>, socketIp: String): String {
            val cfIp = headers["cf-connecting-ip"]?.trim().orEmpty()
            if (cfIp.isNotBlank()) return cfIp
            val xff = headers["x-forwarded-for"]?.split(',')?.firstOrNull()?.trim().orEmpty()
            if (xff.isNotBlank()) return xff
            return socketIp
        }

        fun enumerateLanUrls(port: Int): List<String> {
            val found = mutableListOf<Pair<Int, String>>()
            runCatching {
                val interfaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
                while (interfaces.hasMoreElements()) {
                    val nif = interfaces.nextElement()
                    if (!runCatching { nif.isUp && !nif.isLoopback }.getOrDefault(false)) continue
                    val name = nif.name.lowercase(Locale.ROOT)
                    val priority = when {
                        name.startsWith("wlan") -> 0
                        name.startsWith("ap") -> 1
                        name.startsWith("eth") -> 2
                        name.startsWith("rndis") || name.startsWith("usb") -> 3
                        else -> 4
                    }
                    val addrs = nif.inetAddresses
                    while (addrs.hasMoreElements()) {
                        val addr = addrs.nextElement()
                        if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                            val ip = addr.hostAddress ?: continue
                            found.add(priority to "http://$ip:$port")
                        }
                    }
                }
            }
            return found.sortedBy { it.first }.map { it.second }.distinct()
        }

        private val DASHBOARD_HTML get() = """
<!DOCTYPE html>
<html lang="${com.antigravity.mobile.UiLanguage.current}">
<head>
<meta charset="UTF-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>${uiText("Model Studio — Uzaktan Erişim")}</title>
<style>
  :root { color-scheme: dark; --bg:#0b1020; --card:#131b31; --card2:#1b2542; --txt:#e8eefc; --muted:#93a3c7; --acc:#4f8cff; --ok:#34d399; --err:#f87171; --border:#243055; }
  * { box-sizing:border-box; }
  body { margin:0; font-family:system-ui,-apple-system,Segoe UI,Roboto,sans-serif; background:var(--bg); color:var(--txt); min-height:100vh; }
  .wrap { max-width:960px; margin:0 auto; padding:16px; }
  .card { background:var(--card); border:1px solid var(--border); border-radius:14px; padding:16px; margin-bottom:14px; }
  h1,h2,h3 { margin:0 0 10px 0; font-weight:600; }
  .row { display:flex; gap:8px; flex-wrap:wrap; align-items:center; }
  input,textarea,select { width:100%; background:var(--card2); color:var(--txt); border:1px solid var(--border); border-radius:10px; padding:10px 12px; font-size:14px; }
  button { background:var(--acc); color:#fff; border:0; border-radius:10px; padding:10px 14px; font-weight:600; cursor:pointer; }
  button.sec { background:var(--card2); border:1px solid var(--border); color:var(--txt); }
  button.danger { background:#dc2626; }
  .tabs { display:flex; gap:8px; margin-bottom:14px; flex-wrap:wrap; }
  .tab { background:var(--card); border:1px solid var(--border); color:var(--muted); padding:8px 14px; border-radius:10px; cursor:pointer; }
  .tab.active { background:var(--acc); color:#fff; border-color:var(--acc); }
  .msg { padding:10px 12px; border-radius:10px; margin-bottom:8px; white-space:pre-wrap; word-break:break-word; font-size:14px; }
  .msg.user { background:#1d3566; margin-left:12%; }
  .msg.assistant { background:var(--card2); border:1px solid var(--border); margin-right:6%; }
  .msg.system { background:#27243f; color:var(--muted); font-size:12px; }
  .badge { display:inline-block; padding:3px 8px; border-radius:99px; font-size:12px; background:var(--card2); border:1px solid var(--border); color:var(--muted); }
  .badge.ok { color:var(--ok); border-color:#1f5c4a; }
  .badge.err { color:var(--err); border-color:#6b2626; }
  pre { background:#090d1a; border:1px solid var(--border); border-radius:10px; padding:12px; overflow:auto; max-height:320px; font-size:12px; white-space:pre-wrap; }
  .grid { display:grid; grid-template-columns:repeat(auto-fill,minmax(210px,1fr)); gap:10px; }
  .hidden { display:none; }
</style>
</head>
<body>
<div class="wrap">
  <div id="loginView" class="card" style="max-width:400px;margin:60px auto;">
    <h2>${uiText("Model Studio Uzaktan Kontrol")}</h2>
    <p style="color:var(--muted);font-size:13px;">${uiText("Telefonunuzdaki 6 haneli PIN kodunu girin.")}</p>
    <input id="pinInput" type="password" inputmode="numeric" maxlength="6" placeholder="${uiText("6 haneli PIN")}" />
    <div style="height:10px"></div>
    <button onclick="login()" style="width:100%;">${uiText("Bağlan")}</button>
    <p id="loginErr" style="color:var(--err);font-size:13px;margin-top:8px;"></p>
  </div>

  <div id="appView" class="hidden">
    <div class="card row" style="justify-content:space-between;">
      <div>
        <h2 style="margin-bottom:4px;">Model Studio</h2>
        <div id="statusMeta" style="font-size:12px;color:var(--muted);">${uiText("Yükleniyor...")}</div>
      </div>
      <div class="row">
        <button class="sec" onclick="refreshAll()">${uiText("Yenile")}</button>
        <button class="danger" onclick="logout()">${uiText("Çıkış")}</button>
      </div>
    </div>

    <div class="tabs">
      <button class="tab active" onclick="showTab('chat',this)">${uiText("Sohbet")}</button>
      <button class="tab" onclick="showTab('termux',this)">Termux</button>
      <button class="tab" onclick="showTab('office',this)">${uiText("Ajan Ofisi")}</button>
      <button class="tab" onclick="showTab('workspace',this)">${uiText("Çalışma Alanı")}</button>
    </div>

    <div id="tab-chat" class="card">
      <div id="messagesBox" style="max-height:420px;overflow-y:auto;margin-bottom:12px;"></div>
      <textarea id="promptInput" rows="3" placeholder="${uiText("Antigravity ajanına mesaj gönderin...")}"></textarea>
      <div style="height:8px"></div>
      <button onclick="sendPrompt()">${uiText("Gönder")}</button>
    </div>

    <div id="tab-termux" class="card hidden">
      <h3>${uiText("Termux Komutu Çalıştır")}</h3>
      <div class="row">
        <input id="termuxCmd" placeholder="${uiText("ör. uname -a && git status")}" style="flex:1;" />
        <button onclick="runTermux()">${uiText("Çalıştır")}</button>
      </div>
      <pre id="termuxOut">${uiText("Komut çıktısı burada görünecek.")}</pre>
    </div>

    <div id="tab-office" class="card hidden">
      <h3>${uiText("Ajan Ofisi & Swarm")}</h3>
      <div class="row" style="margin-bottom:12px;">
        <input id="swarmInput" placeholder="${uiText("Swarm görevi yazın...")}" style="flex:1;" />
        <button onclick="launchSwarm()">${uiText("Swarm Başlat")}</button>
      </div>
      <div id="desksGrid" class="grid"></div>
      <h3 style="margin-top:14px;">${uiText("Ortak Pano")}</h3>
      <pre id="boardBox"></pre>
    </div>

    <div id="tab-workspace" class="card hidden">
      <h3>${uiText("Aktif Çalışma Alanı")}</h3>
      <div class="row">
        <input id="wsInput" placeholder="/data/user/0/.../projects/my-app" style="flex:1;" />
        <button onclick="selectWorkspace()">${uiText("Değiştir")}</button>
      </div>
      <div id="wsList" style="margin-top:12px;"></div>
    </div>
  </div>
</div>
<script>
let PIN = sessionStorage.getItem('agy_pin') || '';
let pollTimer = null;

async function api(path, method='GET', body=null) {
  const opts = { method, headers: { 'Authorization': 'Bearer ' + PIN } };
  if (body !== null) {
    opts.headers['Content-Type'] = 'application/json';
    opts.body = JSON.stringify(body);
  }
  const res = await fetch(path, opts);
  const txt = await res.text();
  let data = null;
  try { data = JSON.parse(txt); } catch { data = { raw: txt }; }
  if (!res.ok) throw new Error(data.error || ('HTTP ' + res.status));
  return data;
}

async function login() {
  const val = document.getElementById('pinInput').value.trim();
  if (!val) return;
  PIN = val;
  document.getElementById('loginErr').textContent = '';
  try {
    await api('/api/status');
    sessionStorage.setItem('agy_pin', PIN);
    document.getElementById('loginView').classList.add('hidden');
    document.getElementById('appView').classList.remove('hidden');
    await refreshAll();
    if (pollTimer) clearInterval(pollTimer);
    pollTimer = setInterval(refreshAll, 4000);
  } catch (e) {
    PIN = '';
    document.getElementById('loginErr').textContent = e.message;
  }
}

function logout() {
  PIN = '';
  sessionStorage.removeItem('agy_pin');
  if (pollTimer) clearInterval(pollTimer);
  document.getElementById('appView').classList.add('hidden');
  document.getElementById('loginView').classList.remove('hidden');
}

function showTab(name, btn) {
  ['chat','termux','office','workspace'].forEach(t => {
    document.getElementById('tab-' + t).classList.toggle('hidden', t !== name);
  });
  document.querySelectorAll('.tab').forEach(b => b.classList.remove('active'));
  if (btn) btn.classList.add('active');
}

function esc(s) {
  return String(s ?? '').replace(/[&<>]/g, c => ({'&':'&amp;','<':'&lt;','>':'&gt;'}[c]));
}

async function refreshAll() {
  if (!PIN) return;
  try {
    const st = await api('/api/status');
    document.getElementById('statusMeta').innerHTML =
      '<span class="badge ok">' + esc(st.model || 'Model') + '</span> ' +
      '<span class="badge">' + esc(st.workspace || '') + '</span> ' +
      (st.sending ? '<span class="badge ok">${uiText("Ajan çalışıyor...")}</span>' : '');
    if (Array.isArray(st.workspaces)) {
      document.getElementById('wsList').innerHTML = st.workspaces.map(w =>
        '<button class="sec" style="margin:4px;" onclick="pickWs(' + JSON.stringify(w) + ')">' + esc(w) + '</button>'
      ).join('');
    }
  } catch {}
  try {
    const msgs = await api('/api/messages');
    const list = Array.isArray(msgs.messages) ? msgs.messages : [];
    const box = document.getElementById('messagesBox');
    box.innerHTML = list.map(m =>
      '<div class="msg ' + esc(m.role) + '"><b>' + esc(m.role) + ':</b>\n' + esc(m.text) + '</div>'
    ).join('') || '<p style="color:var(--muted)">${uiText("Henüz mesaj yok.")}</p>';
  } catch {}
  try {
    const off = await api('/api/office');
    const desks = Array.isArray(off.desks) ? off.desks : [];
    document.getElementById('desksGrid').innerHTML = desks.map(d =>
      '<div class="card" style="margin:0;padding:12px;">' +
      '<b>' + esc(d.name) + '</b> <span class="badge">' + esc(d.status) + '</span>' +
      '<div style="font-size:12px;color:var(--muted);margin:4px 0;">' + esc(d.role) + '</div>' +
      '<div style="font-size:12px;">' + esc((d.currentTask || d.latestOutput || ${kotlinx.serialization.json.JsonPrimitive(uiText("Uyuyor (0 token)"))}).slice(0,120)) + '</div>' +
      '</div>'
    ).join('');
    const board = Array.isArray(off.board) ? off.board : [];
    document.getElementById('boardBox').textContent = board.map(b => '[' + b.sender + '] ' + b.text).join('\n') || ${kotlinx.serialization.json.JsonPrimitive(uiText("Pano boş."))};
  } catch {}
}

async function sendPrompt() {
  const el = document.getElementById('promptInput');
  const text = el.value.trim();
  if (!text) return;
  el.value = '';
  try { await api('/api/prompt', 'POST', { text }); await refreshAll(); } catch (e) { alert(e.message); }
}

async function runTermux() {
  const cmd = document.getElementById('termuxCmd').value.trim();
  if (!cmd) return;
  document.getElementById('termuxOut').textContent = ${kotlinx.serialization.json.JsonPrimitive(uiText("Çalıştırılıyor..."))};
  try {
    const res = await api('/api/termux', 'POST', { cmd });
    document.getElementById('termuxOut').textContent = res.output ?? JSON.stringify(res, null, 2);
  } catch (e) {
    document.getElementById('termuxOut').textContent = 'Hata: ' + e.message;
  }
}

async function launchSwarm() {
  const el = document.getElementById('swarmInput');
  const task = el.value.trim();
  if (!task) return;
  el.value = '';
  try { await api('/api/swarm', 'POST', { task }); await refreshAll(); } catch (e) { alert(e.message); }
}

async function pickWs(p) {
  document.getElementById('wsInput').value = p;
  await selectWorkspace();
}

async function selectWorkspace() {
  const path = document.getElementById('wsInput').value.trim();
  if (!path) return;
  try { await api('/api/workspace', 'POST', { path }); await refreshAll(); } catch (e) { alert(e.message); }
}

if (PIN) {
  document.getElementById('pinInput').value = PIN;
  login();
}
</script>
</body>
</html>
        """.trimIndent()
    }
}
