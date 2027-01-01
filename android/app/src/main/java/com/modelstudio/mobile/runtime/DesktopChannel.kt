package com.modelstudio.mobile.runtime

import com.modelstudio.mobile.data.ChatMessage
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import kotlinx.serialization.json.*

internal data class DesktopSession(val workspace: String, val session: String, val provider: String)
internal data class DesktopSnapshot(val session: DesktopSession, val messages: List<ChatMessage>)

internal fun desktopPayload(snapshot: DesktopSnapshot): String = buildJsonObject {
    put("provider", snapshot.session.provider)
    putJsonArray("messages") {
        for (item in snapshot.messages.takeLast(30)) {
            if (item.role !in setOf("user", "assistant") || item.text.isBlank()) continue
            addJsonObject {
                put("role", item.role)
                put("text", SecretRedactor.redact(item.text.take(12000)))
            }
        }
    }
}.toString()

internal class DesktopChannel(
    private val port: Int,
    private val code: String,
    private val page: () -> String,
    private val state: () -> DesktopSnapshot?,
    private val proposal: (String) -> Boolean,
) {
    fun handle(source: InputStream, output: OutputStream) {
        val input = DataInputStream(BufferedInputStream(source))
        val req = DesktopRequest.read(input) ?: return output.respond(400)
        if (!req.local(port)) return output.respond(403)
        if (req.route == "GET /") return output.respond(200, page(), "text/html")
        if (!req.authorized(code)) return output.respond(401)
        val current = state() ?: return output.respond(410)
        when (req.route) {
            "GET /messages" -> {
                val json = desktopPayload(current)
                if (current.session == state()?.session) output.respond(200, json) else output.respond(410)
            }
            "POST /draft" -> {
                if (req.length !in 1..8192) return output.respond(413)
                val text = ByteArray(req.length).also { input.readFully(it) }.decodeToString().trim()
                output.respond(if (text.isNotBlank() && proposal(text)) 202 else 409)
            }
            else -> output.respond(404)
        }
    }
}

private class DesktopRequest(val route: String, val headers: Map<String, String>) {
    val length = headers["content-length"]?.toIntOrNull() ?: -1

    fun local(port: Int): Boolean {
        val host = "127.0.0.1:$port"
        return headers["host"] == host && (headers["origin"] ?: "http://$host") == "http://$host" &&
            "transfer-encoding" !in headers
    }

    fun authorized(code: String): Boolean = MessageDigest.isEqual(
        headers["authorization"].orEmpty().toByteArray(), "Bearer $code".toByteArray(),
    )

    companion object {
        fun read(input: DataInputStream): DesktopRequest? {
            val buffer = ByteArrayOutputStream()
            val start = System.nanoTime()
            var last = 0
            while (last != 0x0d0a0d0a) {
                if (buffer.size() >= 8192 || System.nanoTime() - start > 5_000_000_000L) return null
                val b = input.read()
                if (b < 0) return null
                buffer.write(b)
                last = (last shl 8) or b
            }
            val lines = buffer.toString("US-ASCII").split("\r\n")
            if (!lines.first().endsWith(" HTTP/1.1")) return null
            val headers = mutableMapOf<String, String>()
            for (line in lines.drop(1).filter(String::isNotEmpty)) {
                val key = line.substringBefore(':').trim().lowercase()
                if (key.isEmpty() || ':' !in line || key in headers) return null
                headers[key] = line.substringAfter(':').trim()
            }
            return DesktopRequest(lines.first().removeSuffix(" HTTP/1.1"), headers)
        }
    }
}

private fun OutputStream.respond(status: Int, content: String = "", type: String = "application/json") {
    val data = content.toByteArray()
    val headers = "HTTP/1.1 $status Response\r\nContent-Type: $type; charset=UTF-8\r\n" +
        "Cache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nX-Content-Type-Options: nosniff\r\n" +
        "Content-Security-Policy: default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; " +
        "connect-src 'self'; frame-ancestors 'none'; form-action 'none'; base-uri 'none'\r\n" +
        "Content-Length: ${data.size}\r\nConnection: close\r\n\r\n"
    write(headers.toByteArray())
    write(data)
    flush()
}
