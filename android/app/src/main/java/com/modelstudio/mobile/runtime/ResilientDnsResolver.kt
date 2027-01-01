package com.modelstudio.mobile.runtime

import com.modelstudio.mobile.data.asBooleanOrNull
import com.modelstudio.mobile.data.asDoubleOrNull
import com.modelstudio.mobile.data.asIntOrNull
import com.modelstudio.mobile.data.asJsonArrayOrNull
import com.modelstudio.mobile.data.asJsonObjectOrNull
import com.modelstudio.mobile.data.asJsonPrimitiveOrNull
import com.modelstudio.mobile.data.asLongOrNull
import com.modelstudio.mobile.data.asStringOrNull

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.ProxyInfo
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URLEncoder
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory

/**
 * Multi-layer Android network & DNS resolver for the embedded HTTP CONNECT proxy.
 * Resolves hostnames via:
 * 1. Android ConnectivityManager.activeNetwork (respects active Wi-Fi/Cellular/VPN)
 * 2. Standard system InetAddress.getAllByName
 * 3. DNS-over-HTTPS (DoH) via direct IP (1.1.1.1 & 8.8.8.8) - bypasses broken/blocked netd DNS
 * 4. Direct UDP DNS (RFC 1035) to 8.8.8.8:53 & 1.1.1.1:53
 * Also chains through Android's active system HTTP proxy (if configured on Wi-Fi/VPN).
 */
class ResilientDnsResolver(context: Context? = null) {
    private val connectivityManager: ConnectivityManager? = runCatching {
        context?.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    }.getOrNull()

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private data class CacheEntry(val addresses: List<InetAddress>, val source: String, val expiresAtMs: Long)
    private val cache = ConcurrentHashMap<String, CacheEntry>()
    internal fun trimCache() = cache.clear()

    fun resolveHost(host: String): Pair<List<InetAddress>, String> {
        val clean = host.trim().trimStart('[').trimEnd(']')
        if (isIpLiteral(clean)) {
            return listOf(InetAddress.getByName(clean)) to "literal"
        }

        val now = System.currentTimeMillis()
        cache[clean]?.takeIf { it.expiresAtMs > now }?.let {
            return it.addresses to "${it.source}(cached)"
        }

        val errors = mutableListOf<String>()

        // 1. Android ConnectivityManager activeNetwork DNS (respects VPN & active interface)
        val activeNet = currentActiveNetwork()
        if (activeNet != null) {
            runCatching { activeNet.getAllByName(clean).toList() }
                .onSuccess { list ->
                    if (list.isNotEmpty()) {
                        val sorted = preferIpv4(list)
                        cache[clean] = CacheEntry(sorted, "activeNetwork", now + CACHE_TTL_MS)
                        return sorted to "activeNetwork"
                    }
                }
                .onFailure { errors.add("activeNetwork:${it.message}") }
        }

        // 2. Standard JVM/Bionic DNS
        runCatching { InetAddress.getAllByName(clean).toList() }
            .onSuccess { list ->
                if (list.isNotEmpty()) {
                    val sorted = preferIpv4(list)
                    cache[clean] = CacheEntry(sorted, "system", now + CACHE_TTL_MS)
                    return sorted to "system"
                }
            }
            .onFailure { errors.add("system:${it.message}") }

        // 3. DNS-over-HTTPS (DoH) via direct IP (requires zero system DNS!)
        val dohIps = resolveViaDoH(clean, activeNet)
        if (dohIps.isNotEmpty()) {
            cache[clean] = CacheEntry(dohIps, "DoH", now + CACHE_TTL_MS)
            return dohIps to "DoH"
        }

        // 4. Raw UDP DNS A-record query to 8.8.8.8 / 1.1.1.1
        val udpIps = resolveViaUdpDns(clean)
        if (udpIps.isNotEmpty()) {
            cache[clean] = CacheEntry(udpIps, "UDP-DNS", now + CACHE_TTL_MS)
            return udpIps to "UDP-DNS"
        }

        throw UnknownHostException("Could not resolve $clean (${errors.joinToString("; ")})")
    }

    fun openTunnelSocket(host: String, port: Int, connectTimeoutMs: Int = 15_000): Socket {
        val cleanHost = host.trim().trimStart('[').trimEnd(']')
        val activeNet = currentActiveNetwork()

        // Check Android system HTTP proxy first (e.g. Wi-Fi proxy or Clash/V2Ray HTTP proxy)
        val proxyInfo = currentSystemProxy()
        if (proxyInfo != null && shouldUseSystemProxy(proxyInfo, cleanHost)) {
            val proxyHost = proxyInfo.host
            val proxyPort = proxyInfo.port
            if (!proxyHost.isNullOrBlank() && proxyPort > 0) {
                runCatching {
                    return openViaUpstreamHttpProxy(proxyHost, proxyPort, cleanHost, port, activeNet, connectTimeoutMs)
                }
            }
        }

        val (addrs, _) = resolveHost(cleanHost)
        var lastError: Exception? = null
        val factory: SocketFactory? = runCatching { activeNet?.socketFactory }.getOrNull()

        for (addr in addrs) {
            try {
                val s = factory?.createSocket() ?: Socket()
                s.connect(InetSocketAddress(addr, port), connectTimeoutMs)
                s.tcpNoDelay = true
                return s
            } catch (e: Exception) {
                lastError = e
            }
            // If activeNetwork socketFactory failed (e.g. VPN/sandbox quirk), retry with plain Socket
            if (factory != null) {
                try {
                    val s = Socket()
                    s.connect(InetSocketAddress(addr, port), connectTimeoutMs)
                    s.tcpNoDelay = true
                    return s
                } catch (e: Exception) {
                    lastError = e
                }
            }
        }
        throw lastError ?: IOException("Failed to connect to $cleanHost:$port")
    }

    fun diagnose(host: String = "oauth2.googleapis.com"): String {
        return try {
            val (addrs, source) = resolveHost(host)
            "OK ($source -> ${addrs.firstOrNull()?.hostAddress})"
        } catch (e: Exception) {
            "FAIL (${e.message})"
        }
    }

    private fun openViaUpstreamHttpProxy(
        proxyHost: String,
        proxyPort: Int,
        targetHost: String,
        targetPort: Int,
        activeNet: Network?,
        connectTimeoutMs: Int,
    ): Socket {
        val sock = runCatching { activeNet?.socketFactory?.createSocket() }.getOrNull() ?: Socket()
        try {
            sock.connect(InetSocketAddress(proxyHost, proxyPort), connectTimeoutMs)
            sock.soTimeout = connectTimeoutMs
            val out = sock.getOutputStream()
            val req = "CONNECT $targetHost:$targetPort HTTP/1.1\r\nHost: $targetHost:$targetPort\r\nProxy-Connection: Keep-Alive\r\n\r\n"
            out.write(req.toByteArray(Charsets.UTF_8))
            out.flush()

            val inp = sock.getInputStream()
            val headerBuf = ByteArrayOutputStream()
            var matched = 0
            val crlfcrlf = byteArrayOf('\r'.code.toByte(), '\n'.code.toByte(), '\r'.code.toByte(), '\n'.code.toByte())
            while (headerBuf.size() < 8192) {
                val b = inp.read()
                if (b == -1) throw IOException("Upstream proxy closed connection")
                headerBuf.write(b)
                matched = if (b.toByte() == crlfcrlf[matched]) matched + 1 else if (b.toByte() == crlfcrlf[0]) 1 else 0
                if (matched == 4) break
            }
            val statusLine = headerBuf.toString(Charsets.UTF_8.name()).substringBefore("\r\n")
            if (!statusLine.contains(" 200")) {
                throw IOException("Upstream proxy rejected CONNECT: $statusLine")
            }
            sock.soTimeout = 0
            sock.tcpNoDelay = true
            return sock
        } catch (e: Exception) {
            runCatching { sock.close() }
            throw e
        }
    }

    private fun resolveViaDoH(host: String, activeNet: Network?): List<InetAddress> {
        val encoded = URLEncoder.encode(host, "UTF-8")
        val endpoints = listOf(
            "https://1.1.1.1/dns-query?name=$encoded&type=A",
            "https://8.8.8.8/resolve?name=$encoded&type=A",
        )
        val clientBuilder = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
        runCatching { activeNet?.socketFactory }.getOrNull()?.let {
            clientBuilder.socketFactory(it)
        }
        val client = clientBuilder.build()

        for (url in endpoints) {
            val found = runCatching {
                val req = Request.Builder()
                    .url(url)
                    .header("Accept", "application/dns-json")
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use emptyList()
                    val body = resp.body?.string().orEmpty()
                    parseDohJsonAnswers(body)
                }
            }.getOrDefault(emptyList())
            if (found.isNotEmpty()) return found
        }
        return emptyList()
    }

    internal fun parseDohJsonAnswers(body: String): List<InetAddress> {
        val root = runCatching { json.parseToJsonElement(body).asJsonObjectOrNull() }.getOrNull() ?: return emptyList()
        val answers = root["Answer"] as? JsonArray ?: return emptyList()
        return answers.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val type = obj["type"].asIntOrNull()
            val data = obj["data"].asStringOrNull()?.trim()
            // Type 1 = A (IPv4), Type 28 = AAAA (IPv6)
            if ((type == 1 || type == 28) && !data.isNullOrBlank() && isIpLiteral(data)) {
                runCatching { InetAddress.getByName(data) }.getOrNull()
            } else null
        }
    }

    private fun resolveViaUdpDns(host: String): List<InetAddress> {
        val query = buildDnsAQuery(host) ?: return emptyList()
        for (dnsIp in listOf("8.8.8.8", "1.1.1.1")) {
            val result = runCatching {
                DatagramSocket().use { sock ->
                    sock.soTimeout = 2500
                    val addr = InetAddress.getByName(dnsIp)
                    sock.send(DatagramPacket(query, query.size, addr, 53))
                    val buf = ByteArray(512)
                    val resp = DatagramPacket(buf, buf.size)
                    sock.receive(resp)
                    parseDnsAResponse(buf, resp.length)
                }
            }.getOrDefault(emptyList())
            if (result.isNotEmpty()) return result
        }
        return emptyList()
    }

    internal fun buildDnsAQuery(host: String): ByteArray? {
        val labels = host.split('.').filter { it.isNotEmpty() }
        if (labels.isEmpty()) return null
        val baos = ByteArrayOutputStream()
        val out = DataOutputStream(baos)
        out.writeShort(0x4782) // Transaction ID
        out.writeShort(0x0100) // Standard query, recursion desired
        out.writeShort(1)      // QDCOUNT = 1
        out.writeShort(0)      // ANCOUNT
        out.writeShort(0)      // NSCOUNT
        out.writeShort(0)      // ARCOUNT
        for (label in labels) {
            val bytes = label.toByteArray(Charsets.US_ASCII)
            if (bytes.size > 63) return null
            out.writeByte(bytes.size)
            out.write(bytes)
        }
        out.writeByte(0)       // Root label
        out.writeShort(1)      // QTYPE = A
        out.writeShort(1)      // QCLASS = IN
        return baos.toByteArray()
    }

    internal fun parseDnsAResponse(buf: ByteArray, len: Int): List<InetAddress> {
        if (len < 12) return emptyList()
        val qdCount = ((buf[4].toInt() and 0xFF) shl 8) or (buf[5].toInt() and 0xFF)
        val anCount = ((buf[6].toInt() and 0xFF) shl 8) or (buf[7].toInt() and 0xFF)
        var pos = 12

        fun skipName(start: Int): Int {
            var p = start
            while (p < len) {
                val b = buf[p].toInt() and 0xFF
                if (b == 0) return p + 1
                if ((b and 0xC0) == 0xC0) return p + 2
                p += 1 + b
            }
            return len
        }

        repeat(qdCount) {
            pos = skipName(pos) + 4
        }
        val out = mutableListOf<InetAddress>()
        repeat(anCount) {
            if (pos >= len) return@repeat
            pos = skipName(pos)
            if (pos + 10 > len) return@repeat
            val type = ((buf[pos].toInt() and 0xFF) shl 8) or (buf[pos + 1].toInt() and 0xFF)
            val rdLen = ((buf[pos + 8].toInt() and 0xFF) shl 8) or (buf[pos + 9].toInt() and 0xFF)
            pos += 10
            if (type == 1 && rdLen == 4 && pos + 4 <= len) {
                val ip = buf.copyOfRange(pos, pos + 4)
                runCatching { InetAddress.getByAddress(ip) }.getOrNull()?.let { out.add(it) }
            }
            pos += rdLen
        }
        return out
    }

    private fun currentActiveNetwork(): Network? = runCatching {
        connectivityManager?.activeNetwork
    }.getOrNull()

    private fun currentSystemProxy(): ProxyInfo? = runCatching {
        connectivityManager?.defaultProxy
    }.getOrNull()

    private fun shouldUseSystemProxy(proxyInfo: ProxyInfo, host: String): Boolean {
        val lower = host.lowercase()
        if (lower == "localhost" || lower == "127.0.0.1" || lower == "::1") return false
        val exclusions = runCatching { proxyInfo.exclusionList }.getOrDefault(emptyArray())
        return exclusions.none { ex ->
            val clean = ex.trim().lowercase()
            clean.isNotEmpty() && (lower == clean || lower.endsWith(".$clean") || lower.endsWith(clean))
        }
    }

    private fun preferIpv4(list: List<InetAddress>): List<InetAddress> =
        list.sortedBy { if (it is Inet4Address) 0 else 1 }

    private fun isIpLiteral(s: String): Boolean {
        if (s.contains(':')) return true // IPv6
        val parts = s.split('.')
        return parts.size == 4 && parts.all { it.toIntOrNull()?.let { n -> n in 0..255 } == true }
    }

    companion object {
        private const val CACHE_TTL_MS = 60_000L
    }
}
