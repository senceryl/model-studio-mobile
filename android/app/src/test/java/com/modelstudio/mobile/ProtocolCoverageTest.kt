package com.modelstudio.mobile.runtime

import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.EOFException

class ProtocolCoverageTest {
    private fun obj(raw: String) = Json.parseToJsonElement(raw).jsonObject
    private val caps = obj("""{"agentCapabilities":{"loadSession":true,"sessionCapabilities":{"resume":{},"list":{}}}}""")
    private val args = obj("""{"sessionId":"x","cwd":"/a"}""")

    @Test fun onlyExplicitLocalPortsAndSixDigits() {
        assertTrue(validPairing(65535, "003019"))
        for (port in listOf(-1,0,80,65536)) assertFalse(validPairing(port,"111111"))
        for (pin in listOf("12345","1234567","abcd12","1;id  ","12345\n")) assertFalse(validPairing(5000,pin))
        assertEquals("127.0.0.1:45001",adbTarget(45001))
        assertThrows(IllegalArgumentException::class.java) { adbTarget(0) }
    }

    @Test fun utf8ByteCountAndConsecutiveFrames() {
        val first = obj("""{"text":"你好 🙂 ö"}""")
        val second = obj("""{"result":[]}""")
        val stream = ByteArrayInputStream(LspWire.frame(first) + LspWire.frame(second))
        assertEquals(first,LspWire.read(stream))
        assertEquals(second,LspWire.read(stream))
    }

    @Test fun truncatedOrOversizeResponseRejected() {
        fun read(size: Int) = LspWire.read(ByteArrayInputStream(("Content-Length: " + size + "\r\n\r\n{}").toByteArray()))
        assertThrows(EOFException::class.java) { read(3) }
        assertThrows(IllegalArgumentException::class.java) { read(9000000) }
    }

    @Test fun languageRoutesUseKnownTools() {
        assertEquals("pyright-langserver --stdio",languageTool("demo.PY")?.command)
        assertEquals("typescriptreact",languageTool("demo.tsx")?.language)
        assertEquals("clangd",languageTool("demo.cpp")?.command)
        assertNull(languageTool("file.py;echo"))
    }

    @Test fun completionRespectsServerEditRange() {
        val result = obj("""{"items":[{"label":"sample","textEdit":{"range":{"start":{"line":2,"character":3},"end":{"line":2,"character":6}},"newText":"sample()"}}]}""")
        assertEquals(LspHint("sample","sample()",2,3,6),hints("completion",result,"file:///a").single())
    }

    @Test fun remoteDefinitionDoesNotJumpInWrongDocument() {
        val result = obj("""{"uri":"file:///b","range":{"start":{"line":3}}}""")
        assertNull(hints("definition",result,"file:///a").single().line)
        assertEquals(3,hints("definition",result,"file:///b").single().line)
    }

    @Test fun cyclicCursorDeduplicatesAndFiltersOtherProjects() = runTest {
        var calls = 0
        val sessions = AcpSessions({ method, params ->
            assertEquals("session/list",method)
            assertEquals(JsonPrimitive("/a"),params["cwd"])
            calls++
            obj("""{"sessions":[{"sessionId":"x","cwd":"/a"},{"sessionId":"y","cwd":"/b"},{"sessionId":"../z","cwd":"/a"}],"nextCursor":"repeat"}""")
        },{ true })
        sessions.initialize(caps)
        assertTrue(sessions.sync("/a"))
        assertEquals(2,calls)
        assertEquals("x",sessions.remote.single().id)
        sessions.forget(listOf("x"))
        assertTrue(sessions.remote.isEmpty())
    }

    @Test fun unknownMethodIsRemembered() = runTest {
        var calls = 0
        val sessions = AcpSessions({ _, _ -> calls++; throw AcpFailure(-32601,"unsupported") },{ true })
        assertFalse(sessions.sync("/a"))
        sessions.initialize(caps)
        repeat(2) { assertFalse(sessions.sync("/a")) }
        assertEquals(1,calls)
    }

    @Test fun singleFlightResumeAndForget() = runTest {
        var calls = 0
        val sessions = AcpSessions({ method, _ ->
            assertEquals("session/resume",method)
            calls++
            delay(20)
            JsonNull
        }, { true })
        sessions.initialize(caps)
        (1..8).map { async { sessions.restore("x",args) } }.awaitAll()
        assertEquals(1,calls)
        sessions.forget(listOf("x"))
        sessions.restore("x",args)
        assertEquals(2,calls)
    }

    @Test fun resumeFallsBackToLoadAndReplayStaysIsolated() = runTest {
        lateinit var sessions: AcpSessions
        val update = obj("""{"sessionId":"x","update":{"sessionUpdate":"agent_message_chunk","content":{"text":"ok"}}}""")
        sessions = AcpSessions({ method, _ ->
            if (method == "session/resume") throw AcpFailure(-32601,"missing")
            assertEquals("session/load",method)
            assertTrue(sessions.intercept(update))
            assertTrue(sessions.intercept(update))
            JsonNull
        },{ true })
        sessions.initialize(caps)
        assertEquals("okok",sessions.restore("x",args).second.single().text)
        assertFalse(sessions.intercept(update))
    }

    @Test fun restartedProcessNeverPublishesOldResponse() = runTest {
        var current = true
        val sessions = AcpSessions({ _, _ -> current = false; obj("""{"sessions":[]}""") }, { current })
        sessions.initialize(caps)
        assertTrue(runCatching { sessions.sync("/a") }.isFailure)
        assertTrue(sessions.remote.isEmpty())
    }

    @Test fun forkOnlyRunsWhenAdvertisedAndPreservesSource() = runTest {
        var calls = 0
        val sessions = AcpSessions({ method, params ->
            calls++
            assertEquals("session/fork",method)
            assertEquals(args,params)
            obj("""{"sessionId":"branch"}""")
        },{ true })
        assertNull(sessions.fork(args))
        sessions.initialize(obj("""{"agentCapabilities":{"sessionCapabilities":{"fork":{}}}}"""))
        assertEquals(JsonPrimitive("branch"),sessions.fork(args)?.get("sessionId"))
        assertEquals(1,calls)
    }

    @Test fun wrongSessionIdRejected() = runTest {
        val sessions = AcpSessions({ _, _ -> obj("""{"sessionId":"y"}""") }, { true })
        assertTrue(runCatching { sessions.restore("x",args) }.isFailure)
    }
}
