package com.modelstudio.mobile

import com.modelstudio.mobile.runtime.EmbeddedControlServer
import kotlinx.coroutines.*
import org.junit.*
import org.junit.Assert.*
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList

class ControlLimitsTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val opened = CopyOnWriteArrayList<String>()
    private val server = EmbeddedControlServer(scope, onOpenUrl = { opened += it })
    private val loopback = InetAddress.getByName("127.0.0.1")
    private val auth get() = "X-Agy-Token: ${server.token}\r\n"
    private val proxy get() = "Proxy-Authorization: Basic " + Base64.getEncoder().encodeToString("agy:${server.token}".toByteArray()) + "\r\n"

    @Before fun prepare() = server.start()
    @After fun close() { server.stop(); scope.cancel() }

    private fun send(request: String): String = Socket(loopback, server.port).use { client ->
        client.soTimeout = 3000
        val out = client.getOutputStream()
        out.write(request.toByteArray())
        out.flush()
        client.shutdownOutput()
        client.getInputStream().bufferedReader().readLine().orEmpty()
    }

    private fun status(raw: String) = send(raw).split(" ").getOrNull(1)?.toIntOrNull()

    @Test fun openUrlIsAuthenticatedAndNeverReceivesPartialData() {
        val body = "https://example.invalid/ç"
        val n = body.toByteArray().size
        fun request(headers: String) = "POST /open-url HTTP/1.1\r\n${headers}Content-Length: $n\r\n\r\n$body"
        assertEquals(401, status(request("")))
        assertEquals(401, status(request("X-Agy-Token: wrong\r\n")))
        assertEquals("", send(request(auth).dropLast(3)))
        assertTrue(opened.isEmpty())
        assertEquals(200, status(request(auth)))
        assertEquals(listOf(body), opened.toList())
    }

    @Test fun framingAndLimitsRejectBeforeProcessing() {
        fun make(headers: String) = "POST /open-url HTTP/1.1\r\n$auth$headers\r\n\r\n"
        assertEquals(400, status(make("X: unknown")))
        assertEquals(400, status(make("Transfer-Encoding: chunked\r\nContent-Length: 0")))
        assertEquals(400, status(make("Content-Length: 0\r\nContent-Length: 0")))
        assertEquals(413, status(make("Content-Length: -1")))
        assertEquals(413, status(make("Content-Length: 524289")))
        assertEquals(413, status(make("Content-Length: text")))
        assertEquals(431, status(make("X-Probe: " + "A".repeat(16400))))
        assertEquals(431, status(make("X: 1\r\n".repeat(110))))
        assertEquals(431, status("POST /" + "a".repeat(4100) + " HTTP/1.1\r\n\r\n"))
        assertTrue(opened.isEmpty())
    }

    @Test fun explicitRoutesOnlyAcceptHttpAndKnownMethods() {
        assertEquals(400, status("GET /open-url HTTP/1.1\r\n${auth}Content-Length: 0\r\n\r\n"))
        assertEquals(400, status("POST /open-url HTTP/1.1\r\n${auth}Content-Length: 4\r\n\r\nfile"))
        assertEquals(404, status("POST /unused HTTP/1.1\r\n${auth}Content-Length: 0\r\n\r\n"))
        assertEquals(407, status("CONNECT 127.0.0.1:1 HTTP/1.1\r\n\r\n"))
        assertEquals(407, status("GET http://127.0.0.1/ HTTP/1.1\r\n\r\n"))
        assertTrue(opened.isEmpty())
    }

    @Test fun stopClosesBothSidesOfIdleTunnelAndAllowsImmediateRestart() {
        ServerSocket(0, 1, loopback).use { listener ->
            listener.soTimeout = 4000
            Socket(loopback, server.port).use { client ->
                client.soTimeout = 3500
                val request = "CONNECT 127.0.0.1:${listener.localPort} HTTP/1.1\r\n$proxy\r\n"
                client.getOutputStream().write(request.toByteArray())
                listener.accept().use { peer ->
                    peer.soTimeout = 3500
                    assertTrue(client.getInputStream().bufferedReader().readLine().contains("200"))
                    server.stop()
                    assertEquals(0, server.port)
                    assertEquals(-1, peer.getInputStream().read())
                }
            }
        }
        server.start()
        val same = server.port
        server.start()
        assertEquals(same, server.port)
        assertEquals(401, status("POST /open-url HTTP/1.1\r\n\r\n"))
    }

    @Test fun plainHttpForwardsRequestWithoutProxyCredentials() {
        ServerSocket(0, 1, loopback).use { listener ->
            listener.soTimeout = 4000
            Socket(loopback, server.port).use { client ->
                client.soTimeout = 3500
                val url = "http://127.0.0.1:${listener.localPort}/notes?q=test"
                client.getOutputStream().write("GET $url HTTP/1.1\r\n${proxy}Connection: keep-alive\r\n\r\n".toByteArray())
                listener.accept().use { peer ->
                    peer.soTimeout = 3000
                    val input = peer.getInputStream().bufferedReader()
                    val headers = generateSequence { input.readLine() }.takeWhile { it.isNotEmpty() }.toList()
                    assertEquals("GET /notes?q=test HTTP/1.1", headers.first())
                    assertTrue(headers.none { it.startsWith("Proxy-", true) })
                    assertEquals(listOf("Connection: close"), headers.filter { it.startsWith("Connection:") })
                    peer.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok".toByteArray())
                    peer.shutdownOutput()
                    assertTrue(client.getInputStream().bufferedReader().readText().endsWith("ok"))
                }
            }
        }
    }
}
