package com.antigravity.mobile

import com.antigravity.mobile.data.ModelQuotaItem
import com.antigravity.mobile.runtime.CloudCodeQuotaClient
import com.antigravity.mobile.runtime.EmbeddedControlServer
import com.antigravity.mobile.runtime.ResilientDnsResolver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Base64

class EmbeddedProxyTest {

    @Test
    fun parseDohJsonAnswers_extractsIpv4AndIgnoresCname() {
        val resolver = ResilientDnsResolver(context = null)
        val json = """
            {
              "Status": 0,
              "Answer": [
                {"name": "oauth2.googleapis.com", "type": 5, "TTL": 300, "data": "googleapis.l.google.com."},
                {"name": "googleapis.l.google.com", "type": 1, "TTL": 60, "data": "142.251.127.95"}
              ]
            }
        """.trimIndent()
        val addrs = resolver.parseDohJsonAnswers(json)
        assertEquals(1, addrs.size)
        assertEquals("142.251.127.95", addrs[0].hostAddress)
    }

    @Test
    fun buildAndParseUdpDnsPacket_roundTripsARecord() {
        val resolver = ResilientDnsResolver(context = null)
        val query = resolver.buildDnsAQuery("oauth2.googleapis.com")
        assertNotNull(query)
        assertTrue(query!!.size > 20)

        // Minimal synthetic DNS response answering 142.251.127.95 for 1 question
        val resp = byteArrayOf(
            0x47, 0x82.toByte(),
            0x81.toByte(), 0x80.toByte(),
            0x00, 0x01,
            0x00, 0x01,
            0x00, 0x00, 0x00, 0x00,
            0x01, 'a'.code.toByte(), 0x00, 0x00, 0x01, 0x00, 0x01,
            0xC0.toByte(), 0x0C, 0x00, 0x01, 0x00, 0x01, 0x00, 0x00, 0x00, 0x3C,
            0x00, 0x04, 142.toByte(), 251.toByte(), 127, 95,
        )
        val addrs = resolver.parseDnsAResponse(resp, resp.size)
        assertEquals(1, addrs.size)
        assertEquals("142.251.127.95", addrs[0].hostAddress)
    }

    @Test
    fun connectTunnel_requiresProxyAuthAndRelaysBytes() {
        val echoServer = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val echoPort = echoServer.localPort
        val echoThread = Thread {
            runCatching {
                echoServer.accept().use { s ->
                    val line = BufferedReader(InputStreamReader(s.getInputStream())).readLine()
                    s.getOutputStream().write("ECHO:$line\n".toByteArray(Charsets.UTF_8))
                    s.getOutputStream().flush()
                }
            }
        }.apply { isDaemon = true; start() }

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val control = EmbeddedControlServer(
            scope = scope,
            privilegeEngine = null,
            onOpenUrl = {},
            context = null,
        )
        control.start()

        try {
            assertTrue(control.port > 0)
            assertTrue(control.proxyUrl!!.contains("127.0.0.1:${control.port}"))

            // 1. Unauthenticated CONNECT must return 407
            Socket("127.0.0.1", control.port).use { sock ->
                sock.soTimeout = 5000
                sock.getOutputStream().write(
                    "CONNECT 127.0.0.1:$echoPort HTTP/1.1\r\nHost: 127.0.0.1:$echoPort\r\n\r\n".toByteArray()
                )
                sock.getOutputStream().flush()
                val status = BufferedReader(InputStreamReader(sock.getInputStream())).readLine()
                assertTrue("Expected 407 but got $status", status.contains("407"))
            }

            // 2. Authenticated CONNECT must establish tunnel and relay payload
            val auth = Base64.getEncoder().encodeToString("agy:${control.token}".toByteArray())
            Socket("127.0.0.1", control.port).use { sock ->
                sock.soTimeout = 5000
                val out = sock.getOutputStream()
                out.write(
                    (
                        "CONNECT 127.0.0.1:$echoPort HTTP/1.1\r\n" +
                            "Host: 127.0.0.1:$echoPort\r\n" +
                            "Proxy-Authorization: Basic $auth\r\n\r\n"
                        ).toByteArray()
                )
                out.flush()
                val reader = BufferedReader(InputStreamReader(sock.getInputStream()))
                val status = reader.readLine()
                assertTrue("Expected 200 but got $status", status.contains("200"))
                reader.readLine() // blank line

                out.write("hello-antigravity\n".toByteArray())
                out.flush()
                val echoed = reader.readLine()
                assertEquals("ECHO:hello-antigravity", echoed)
            }
        } finally {
            control.stop()
            echoServer.close()
            echoThread.interrupt()
        }
    }

    @Test
    fun cloudCodeQuotaParser_separatesFiveHourAndWeeklyLimits() {
        val resolver = ResilientDnsResolver(context = null)
        val client = CloudCodeQuotaClient(File("/tmp"), resolver)
        val json = Json { ignoreUnknownKeys = true }
        val summary = json.parseToJsonElement(
            """
            {
              "groups": [
                {
                  "displayName": "Claude and GPT models",
                  "buckets": [
                    {"bucketId": "3p-weekly", "window": "weekly", "remainingFraction": 0.0, "resetTime": "2026-12-03T17:18:51Z"},
                    {"bucketId": "3p-5h", "window": "5h", "remainingFraction": 1.0, "disabled": true}
                  ]
                },
                {
                  "displayName": "Gemini Models",
                  "buckets": [
                    {"bucketId": "gemini-weekly", "window": "weekly", "remainingFraction": 0.41, "resetTime": "2026-12-08T08:21:19Z"},
                    {"bucketId": "gemini-5h", "window": "5h", "remainingFraction": 0.34, "resetTime": "2026-12-02T19:32:54Z"}
                  ]
                }
              ]
            }
            """.trimIndent()
        ).jsonObject

        val res = client.parseQuotaResponses(
            summaryJson = summary,
            modelsJson = null,
            codeAssistJson = null,
            savedEmail = "dev@example.com",
            existingModels = listOf(
                ModelQuotaItem(id = "gemini-4-neon-high", label = "Gemini 4 Neon (High)"),
                ModelQuotaItem(id = "claude-opus-5-5-high", label = "Claude Opus 5.5 (High)"),
            ),
        )

        assertEquals(2, res.groups.size)
        // Gemini group sorted first, 5h bucket ordered before weekly
        assertEquals("Gemini Models", res.groups[0].displayName)
        assertEquals("5h", res.groups[0].buckets[0].window)
        assertEquals("weekly", res.groups[0].buckets[1].window)
        assertEquals(0.34, res.groups[0].buckets[0].remainingFraction!!, 0.001)
        assertEquals(0.41, res.groups[0].buckets[1].remainingFraction!!, 0.001)

        // Models inherit live group quota cleanly
        assertEquals(0.34, res.models[0].remainingFraction!!, 0.001)
        assertEquals(0.0, res.models[1].remainingFraction!!, 0.001)
        assertEquals("dev@example.com", res.user.email)
    }

    @Test
    fun connectTunnel_survivesAbruptClientDisconnectWithoutCrashing() {
        val control = EmbeddedControlServer(
            scope = CoroutineScope(Dispatchers.IO),
            privilegeEngine = null,
            onOpenUrl = {},
        )
        control.start()
        try {
            val auth = Base64.getEncoder().encodeToString("agy:${control.token}".toByteArray())
            // Simulate pkg mirror probe: send CONNECT to closed port and immediately drop socket (Broken pipe)
            Socket("127.0.0.1", control.port).use { sock ->
                sock.setSoLinger(true, 0)
                val out = sock.getOutputStream()
                out.write("CONNECT 127.0.0.1:1 HTTP/1.1\r\nProxy-Authorization: Basic $auth\r\n\r\n".toByteArray())
                out.flush()
            }
            Thread.sleep(150)

            // Server must still be healthy and respond cleanly to subsequent requests
            Socket("127.0.0.1", control.port).use { sock ->
                val out = sock.getOutputStream()
                val reader = BufferedReader(InputStreamReader(sock.getInputStream()))
                out.write("CONNECT 127.0.0.1:1 HTTP/1.1\r\n\r\n".toByteArray())
                out.flush()
                val statusLine = reader.readLine()
                assertTrue("Expected 407 after broken pipe recovery, got: $statusLine", statusLine.contains("407"))
            }
        } finally {
            control.stop()
        }
    }
}
