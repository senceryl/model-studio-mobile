package com.antigravity.mobile.runtime

import com.antigravity.mobile.uiText

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

interface BrowserControlBridge {
    suspend fun openUrl(url: String): String
    suspend fun evalJs(script: String): String
    suspend fun clickSelector(selector: String): String
    suspend fun typeSelector(selector: String, text: String): String
    suspend fun dumpDom(): String
    suspend fun captureScreenshot(outputPath: String): String
    fun getConsoleLogs(): String
}

/**
 * In-process loopback control & proxy server (127.0.0.1:<ephemeral>) used strictly by:
 * 1. libxdg_open.so (Google OAuth browser redirect -> /open-url)
 * 2. libdevice_ctl.so (Root/Shizuku device control -> /device-ctl)
 * 3. browser-ctl (In-app WebView DOM/JS/screenshot control -> /browser-ctl)
 * 4. libagy.so outbound HTTPS/HTTP traffic (HTTP CONNECT tunnel authenticated via Basic proxy auth),
 *    backed by Android's ConnectivityManager + DoH/UDP DNS fallback so Go/Bionic DNS never fails.
 */
class EmbeddedControlServer(
    private val scope: CoroutineScope,
    private val privilegeEngine: DevicePrivilegeEngine? = null,
    private val onOpenUrl: (String) -> Unit,
    private val context: Context? = null,
    val dnsResolver: ResilientDnsResolver = ResilientDnsResolver(context),
) {
    @Volatile
    var browserBridge: BrowserControlBridge? = null

    val token: String = generateSecret()
    private val expectedProxyAuth: String =
        "Basic " + Base64.getEncoder().encodeToString("agy:$token".toByteArray(Charsets.UTF_8))

    private var serverSocket: ServerSocket? = null
    private var executor: ExecutorService? = null

    val port: Int
        get() = serverSocket?.localPort ?: 0

    val proxyUrl: String?
        get() = port.takeIf { it > 0 }?.let { "http://agy:$token@127.0.0.1:$it" }

    @Synchronized
    fun start() {
        val existing = serverSocket
        if (existing != null && !existing.isClosed) return
        val ss = ServerSocket(0, 64, InetAddress.getByName("127.0.0.1"))
        serverSocket = ss
        val pool = Executors.newCachedThreadPool { r ->
            Thread(r, "agy-ctl-proxy").apply { isDaemon = true }
        }
        executor = pool
        pool.execute {
            while (!ss.isClosed) {
                try {
                    val client = ss.accept()
                    pool.execute {
                        try {
                            handleClient(client)
                        } catch (_: Throwable) {
                            // Never allow a client socket drop (e.g. Broken pipe / ECONNRESET) to crash the app
                            runCatching { client.close() }
                        }
                    }
                } catch (_: Exception) {
                    if (ss.isClosed) break
                }
            }
        }
    }

    @Synchronized
    fun stop() {
        runCatching { serverSocket?.close() }
        serverSocket = null
        runCatching { executor?.shutdownNow() }
        executor = null
    }

    private fun handleClient(socket: Socket) {
        socket.use { sock ->
            sock.soTimeout = 60_000
            sock.tcpNoDelay = true
            val input = BufferedInputStream(sock.getInputStream())
            val output = sock.getOutputStream()

            val headerBytes = readUntilHeaderEnd(input) ?: return
            val headerText = String(headerBytes, Charsets.UTF_8)
            val lines = headerText.split("\r\n")
            val requestLine = lines.firstOrNull().orEmpty().split(" ")
            if (requestLine.size < 2) {
                writeResponse(output, 400, "Bad Request")
                return
            }
            val method = requestLine[0].uppercase()
            val target = requestLine[1]
            val headers = lines.drop(1).mapNotNull { line ->
                val idx = line.indexOf(':')
                if (idx > 0) line.substring(0, idx).trim().lowercase() to line.substring(idx + 1).trim() else null
            }.toMap()

            // 1. Authenticated HTTP CONNECT tunnel (for libagy.so HTTPS, HTTP/2 & gRPC)
            if (method == "CONNECT") {
                if (headers["proxy-authorization"] != expectedProxyAuth) {
                    writeProxyAuthRequired(output)
                    return
                }
                handleConnectTunnel(sock, input, output, target)
                return
            }

            // 2. Authenticated plain HTTP proxy request (e.g., GET http://host/path)
            if (target.startsWith("http://", ignoreCase = true)) {
                if (headers["proxy-authorization"] != expectedProxyAuth) {
                    writeProxyAuthRequired(output)
                    return
                }
                handlePlainHttpProxy(sock, input, output, method, target, lines.drop(1))
                return
            }

            // 3. Internal control endpoints (/open-url, /device-ctl)
            if (headers["x-agy-token"] != token) {
                writeResponse(output, 401, "Unauthorized")
                return
            }

            val contentLength = headers["content-length"]?.toIntOrNull()?.coerceIn(0, 512 * 1024) ?: 0
            val bodyBuf = ByteArray(contentLength)
            var readTotal = 0
            while (readTotal < contentLength) {
                val n = input.read(bodyBuf, readTotal, contentLength - readTotal)
                if (n <= 0) break
                readTotal += n
            }
            val body = String(bodyBuf, 0, readTotal, Charsets.UTF_8)

            when (target) {
                "/open-url" -> {
                    val url = body.trim()
                    if (url.startsWith("http://") || url.startsWith("https://")) {
                        onOpenUrl(url)
                        writeResponse(output, 200, "OK")
                    } else {
                        writeResponse(output, 400, "Invalid URL")
                    }
                }
                "/device-ctl" -> {
                    val args = body.split("\n")
                    val (code, text) = handleDeviceCtl(args)
                    writeResponse(output, if (code == 0) 200 else 500, text)
                }
                "/browser-ctl" -> {
                    val args = body.split("\n")
                    val (code, text) = handleBrowserCtl(args)
                    writeResponse(output, if (code == 0) 200 else 500, text)
                }
                else -> writeResponse(output, 404, "Not Found")
            }
        }
    }

    private fun handleConnectTunnel(
        clientSock: Socket,
        clientIn: BufferedInputStream,
        clientOut: OutputStream,
        authority: String,
    ) {
        val (host, port) = parseAuthority(authority, defaultPort = 443)
        if (host.isBlank() || port !in 1..65535) {
            writeResponse(clientOut, 400, "Invalid CONNECT target: $authority")
            return
        }

        val remote = try {
            dnsResolver.openTunnelSocket(host, port, connectTimeoutMs = 15_000)
        } catch (e: Exception) {
            writeResponse(clientOut, 502, "Proxy dial failed for $host:$port: ${e.message}")
            return
        }

        remote.use { remoteSock ->
            try {
                clientOut.write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray(Charsets.UTF_8))
                clientOut.flush()
            } catch (_: java.io.IOException) {
                // Client closed early (e.g. pkg mirror probe timeout -> Broken pipe)
                return
            }

            // Disable read timeout for long-lived gRPC / SSE / streaming tunnels
            runCatching { clientSock.soTimeout = 0 }
            runCatching { remoteSock.soTimeout = 0 }

            val pool = executor ?: return
            val remoteIn = remoteSock.getInputStream()
            val remoteOut = remoteSock.getOutputStream()

            val f1 = pool.submit {
                pipeStreams(clientIn, remoteOut)
                runCatching { remoteSock.shutdownOutput() }
            }
            val f2 = pool.submit {
                pipeStreams(remoteIn, clientOut)
                runCatching { clientSock.shutdownOutput() }
            }
            runCatching { f1.get() }
            runCatching { f2.get() }
        }
    }

    private fun handlePlainHttpProxy(
        clientSock: Socket,
        clientIn: BufferedInputStream,
        clientOut: OutputStream,
        method: String,
        fullUrl: String,
        rawHeaders: List<String>,
    ) {
        val uri = runCatching { URI(fullUrl) }.getOrNull()
        val host = uri?.host.orEmpty()
        val port = uri?.port?.takeIf { it > 0 } ?: 80
        if (host.isBlank()) {
            writeResponse(clientOut, 400, "Invalid proxy URL")
            return
        }
        val path = buildString {
            append(uri?.rawPath?.ifEmpty { "/" } ?: "/")
            val q = uri?.rawQuery
            if (!q.isNullOrEmpty()) {
                append('?')
                append(q)
            }
        }

        val remote = try {
            dnsResolver.openTunnelSocket(host, port, connectTimeoutMs = 15_000)
        } catch (e: Exception) {
            writeResponse(clientOut, 502, "Proxy dial failed: ${e.message}")
            return
        }

        remote.use { remoteSock ->
            val remoteOut = remoteSock.getOutputStream()
            val sb = StringBuilder()
            sb.append("$method $path HTTP/1.1\r\n")
            var hasHost = false
            for (h in rawHeaders) {
                if (h.isBlank()) continue
                val low = h.lowercase()
                if (low.startsWith("proxy-authorization:") || low.startsWith("proxy-connection:")) continue
                if (low.startsWith("host:")) hasHost = true
                sb.append(h).append("\r\n")
            }
            if (!hasHost) {
                sb.append("Host: ").append(if (port == 80) host else "$host:$port").append("\r\n")
            }
            sb.append("Connection: close\r\n\r\n")
            try {
                remoteOut.write(sb.toString().toByteArray(Charsets.UTF_8))
                remoteOut.flush()
            } catch (_: java.io.IOException) {
                return
            }

            runCatching { clientSock.soTimeout = 0 }
            runCatching { remoteSock.soTimeout = 0 }
            val pool = executor ?: return
            val f1 = pool.submit {
                pipeStreams(clientIn, remoteOut)
                runCatching { remoteSock.shutdownOutput() }
            }
            val f2 = pool.submit {
                pipeStreams(remoteSock.getInputStream(), clientOut)
                runCatching { clientSock.shutdownOutput() }
            }
            runCatching { f2.get() }
            runCatching { f1.cancel(true) }
        }
    }

    private fun pipeStreams(input: java.io.InputStream, output: OutputStream) {
        val buf = ByteArray(16 * 1024)
        try {
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                output.write(buf, 0, n)
                output.flush()
            }
        } catch (_: Exception) {
            // Connection closed normally
        }
    }

    private fun parseAuthority(authority: String, defaultPort: Int): Pair<String, Int> {
        val trimmed = authority.trim()
        if (trimmed.startsWith("[")) {
            val endBracket = trimmed.indexOf(']')
            if (endBracket > 1) {
                val host = trimmed.substring(1, endBracket)
                val rest = trimmed.substring(endBracket + 1)
                val port = if (rest.startsWith(":")) rest.drop(1).toIntOrNull() ?: defaultPort else defaultPort
                return host to port
            }
        }
        val colon = trimmed.lastIndexOf(':')
        return if (colon > 0) {
            trimmed.substring(0, colon) to (trimmed.substring(colon + 1).toIntOrNull() ?: defaultPort)
        } else {
            trimmed to defaultPort
        }
    }

    private fun handleDeviceCtl(args: List<String>): Pair<Int, String> {
        val engine = privilegeEngine ?: return 1 to "privilege engine unavailable\n"
        val cmd = args.firstOrNull()?.trim().orEmpty()
        return runBlocking {
            val snap = engine.inspectPrivileges(probeRoot = true)
            if (cmd != "status" && !snap.rootGranted && !snap.shizukuGranted) {
                return@runBlocking 1 to "device-ctl: no active Root or Shizuku permission\n"
            }
            when (cmd) {
                "status" -> {
                    0 to "mode=${snap.mode.name} root=${snap.rootGranted} shizuku=${snap.shizukuGranted} allFiles=${snap.allFilesGranted}\n"
                }
                "exec" -> {
                    val shellCmd = args.drop(1).joinToString(" ").trim()
                    if (shellCmd.isEmpty()) 1 to "error: empty command\n"
                    else {
                        val r = engine.execPrivileged(shellCmd)
                        r.exitCode to r.output
                    }
                }
                "screenshot" -> {
                    val path = args.getOrNull(1)?.takeIf { it.isNotBlank() } ?: "/data/local/tmp/agy_screen.png"
                    val r = engine.takeScreenshot(path)
                    r.exitCode to r.output
                }
                "tap" -> {
                    val x = args.getOrNull(1)?.toIntOrNull()
                    val y = args.getOrNull(2)?.toIntOrNull()
                    if (x == null || y == null) 1 to "Usage: device-ctl tap <x> <y>\n"
                    else engine.tap(x, y).let { it.exitCode to it.output }
                }
                "swipe" -> {
                    val x1 = args.getOrNull(1)?.toIntOrNull()
                    val y1 = args.getOrNull(2)?.toIntOrNull()
                    val x2 = args.getOrNull(3)?.toIntOrNull()
                    val y2 = args.getOrNull(4)?.toIntOrNull()
                    val dur = args.getOrNull(5)?.toIntOrNull() ?: 300
                    if (x1 == null || y1 == null || x2 == null || y2 == null) {
                        1 to "Usage: device-ctl swipe <x1> <y1> <x2> <y2> [ms]\n"
                    } else {
                        engine.swipe(x1, y1, x2, y2, dur).let { it.exitCode to it.output }
                    }
                }
                "text" -> {
                    val txt = args.drop(1).joinToString(" ")
                    engine.inputText(txt).let { it.exitCode to it.output }
                }
                "key" -> {
                    val key = args.getOrNull(1).orEmpty()
                    if (key.isBlank()) 1 to "Usage: device-ctl key <keycode>\n"
                    else engine.pressKey(key).let { it.exitCode to it.output }
                }
                "ui-tree" -> engine.dumpUiTree().let { it.exitCode to it.output }
                "install" -> {
                    val apk = args.getOrNull(1).orEmpty()
                    if (apk.isBlank()) 1 to "Usage: device-ctl install <apk_path>\n"
                    else engine.installApk(apk).let { it.exitCode to it.output }
                }
                else -> 1 to "Unknown device-ctl subcommand: $cmd\n"
            }
        }
    }

    private fun handleBrowserCtl(args: List<String>): Pair<Int, String> {
        val bridge = browserBridge
            ?: return 1 to uiText("browser-ctl: In-app WebView önizleme paneli açık değil. Önce /preview veya Önizleme sekmesini açın.\n")
        val cmd = args.firstOrNull()?.trim()?.lowercase().orEmpty()
        return try {
            runBlocking {
                withTimeout(15_000L) {
                    when (cmd) {
                        "open" -> {
                            val url = args.getOrNull(1)?.trim().orEmpty()
                            if (url.isBlank()) {
                                1 to "Usage: browser-ctl open <url>\n"
                            } else {
                                0 to bridge.openUrl(url)
                            }
                        }
                        "eval" -> {
                            val script = args.drop(1).joinToString("\n").trim()
                            if (script.isBlank()) {
                                1 to "Usage: browser-ctl eval <js_script>\n"
                            } else {
                                0 to bridge.evalJs(script)
                            }
                        }
                        "click" -> {
                            val selector = args.drop(1).joinToString(" ").trim()
                            if (selector.isBlank()) {
                                1 to "Usage: browser-ctl click <css_selector>\n"
                            } else {
                                0 to bridge.clickSelector(selector)
                            }
                        }
                        "type" -> {
                            val selector = args.getOrNull(1)?.trim().orEmpty()
                            val text = args.drop(2).joinToString("\n")
                            if (selector.isBlank()) {
                                1 to "Usage: browser-ctl type <css_selector> <text>\n"
                            } else {
                                0 to bridge.typeSelector(selector, text)
                            }
                        }
                        "dom", "text" -> 0 to bridge.dumpDom()
                        "screenshot" -> {
                            val defaultPath = context?.cacheDir?.let { java.io.File(it, "agy_browser.png").absolutePath }
                                ?: "/data/local/tmp/agy_browser.png"
                            val outPath = args.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() }
                                ?: defaultPath
                            0 to bridge.captureScreenshot(outPath)
                        }
                        "console" -> 0 to bridge.getConsoleLogs()
                        else -> 1 to "Unknown browser-ctl subcommand: $cmd (open|eval|click|type|dom|text|screenshot|console)\n"
                    }
                }
            }
        } catch (_: TimeoutCancellationException) {
            1 to "browser-ctl timed out (15s)\n"
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            1 to "browser-ctl error ($cmd): ${e.message}\n"
        }
    }

    private fun readUntilHeaderEnd(input: BufferedInputStream): ByteArray? {
        val out = ByteArrayOutputStream()
        var matched = 0
        val target = byteArrayOf('\r'.code.toByte(), '\n'.code.toByte(), '\r'.code.toByte(), '\n'.code.toByte())
        while (out.size() < 16_384) {
            val b = input.read()
            if (b == -1) return null
            out.write(b)
            matched = if (b.toByte() == target[matched]) matched + 1 else if (b.toByte() == target[0]) 1 else 0
            if (matched == 4) return out.toByteArray()
        }
        return null
    }

    private fun writeProxyAuthRequired(output: OutputStream) {
        val resp = "HTTP/1.1 407 Proxy Authentication Required\r\n" +
            "Proxy-Authenticate: Basic realm=\"Antigravity\"\r\n" +
            "Content-Length: 0\r\n" +
            "Connection: close\r\n\r\n"
        runCatching {
            output.write(resp.toByteArray(Charsets.UTF_8))
            output.flush()
        }
    }

    private fun writeResponse(output: OutputStream, status: Int, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val reason = when (status) {
            200 -> "OK"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            404 -> "Not Found"
            502 -> "Bad Gateway"
            else -> "Error"
        }
        val hdr = "HTTP/1.1 $status $reason\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
        runCatching {
            output.write(hdr.toByteArray(Charsets.UTF_8))
            output.write(bytes)
            output.flush()
        }
    }

    companion object {
        private fun generateSecret(): String {
            val bytes = ByteArray(20)
            SecureRandom().nextBytes(bytes)
            return bytes.joinToString("") { "%02x".format(it) }
        }
    }
}
