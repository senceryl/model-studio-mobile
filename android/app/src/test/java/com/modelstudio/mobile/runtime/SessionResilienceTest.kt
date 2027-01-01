package com.modelstudio.mobile.runtime

import com.modelstudio.mobile.data.ChatMessage
import com.modelstudio.mobile.studio.Agent
import com.modelstudio.mobile.studio.CliTurnStream
import com.modelstudio.mobile.studio.ProviderStreamEvent
import com.modelstudio.mobile.viewmodel.*
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SessionResilienceTest {
    private val cipher = AesGcmMessageCipher { SecretKeySpec(ByteArray(32) { it.toByte() }, "AES") }

    @Test fun openCodeDistinguishesFreeQuotaFromRetry() {
        val line = """level=ERROR run=test message="stream error" error.error="AI_APICallError: Free usage limit reached.""""
        assertTrue(com.modelstudio.mobile.studio.openCodeQuotaDenied(line))
        assertFalse(com.modelstudio.mobile.studio.openCodeQuotaDenied(line.replace("Free usage limit reached", "Temporary failure")))
        assertFalse(com.modelstudio.mobile.studio.openCodeQuotaDenied("Free usage limit reached"))
    }

    @Test fun contextKeepsRoomForReplyAndSmallerLimits() {
        assertEquals(512000L, contextLimit(0))
        assertEquals(512000L, contextLimit(1000000))
        assertEquals(512000L, contextLimit(100000))
        assertFalse(shouldCompact(0, 512000, 0))
        assertFalse(shouldCompact(460799, 1, 0))
        assertTrue(shouldCompact(460800, 1, 0))
        assertFalse(shouldCompact(80000, 16000, 100000))
        assertFalse(shouldCompact(20000, 1000, 100000))
    }

    @Test fun longSummaryProcessesMiddleAndLastSegmentWithoutLeakingSecret() = runBlocking {
        val log = mutableListOf<String>()
        val text = "goal password=example-only " + "a".repeat(25000) + "middle" + "b".repeat(25000) + "final"
        val answer = summarizeWindow(text, "tests") {
            log.add(it)
            if (log.size == 4) "merged" else "decision-${log.size}"
        }
        assertEquals("merged", answer)
        assertEquals(4, log.size)
        assertFalse(log.any { it.contains("example-only") })
        assertTrue("middle" in log[1] && "final" in log[2])
        assertTrue("decision-1" in log.last() && "decision-3" in log.last())
    }

    @Test fun failedCompactionDoesNotProduceAReplacement() = runBlocking {
        assertTrue(runCatching { summarizeWindow("goal", "") { "" } }.isFailure)
        assertTrue(runCatching { summarizeWindow("goal", "") { error("offline") } }.isFailure)
    }

    @Test fun automaticBoundaryPreservesNextTurnAndManualDoesNotRepeatCommand() {
        val user = ChatMessage("1", "user", "old")
        val prompt = ChatMessage("2", "user", "continue")
        val reply = ChatMessage("3", "assistant", "done", compactSummary = "brief", automaticCompact = true)
        val history = listOf(user, prompt, MessageCodec.decode(MessageCodec.encode(reply)))
        assertEquals(listOf("brief", "continue", "done"), history.contextTail().map { it.text })
        assertEquals(listOf("brief"), listOf(user, prompt.copy(text = "/compact"),
            reply.copy(automaticCompact = false)).contextTail().map { it.text })
        assertEquals(3, history.size)
    }

    @Test fun journalRejectsDuplicateRecordOrOtherSession() {
        val bytes = ByteArrayOutputStream()
        CliJournal("a", cipher).append(bytes, "out", "private text")
        val line = bytes.toString("UTF-8").trimEnd()
        assertFalse("private text" in line)
        val reader = CliJournal("a", cipher)
        assertEquals("private text", reader.decode(line).payload)
        assertTrue(runCatching { reader.decode(line) }.isFailure)
        assertTrue(runCatching { CliJournal("b", cipher).decode(line) }.isFailure)
        assertTrue(runCatching { CliJournal("a", cipher).decode(line.replace("\"out\"", "\"exit\"")) }.isFailure)
    }

    @Test fun reconnectAtPartialWriteWaitsForNewline() {
        val file = File.createTempFile("studio-replay", ".jsonl")
        try {
            file.writeText("first\n" + "新".repeat(13000))
            file.inputStream().use { input ->
                val tail = CliTail(input)
                assertEquals("first", tail.next())
                assertNull(tail.next())
                file.appendText("abc\nnext\n")
                assertEquals("新".repeat(13000) + "abc", tail.next())
                assertEquals("next", tail.next())
                assertNull(tail.next())
            }
        } finally {
            file.delete()
        }
    }

    @Test fun replayMatchesOpenCodeData() {
        val bytes = ByteArrayOutputStream()
        val writer = CliJournal("test", cipher)
        writer.append(bytes, "out", """{"type":"step_start"}""")
        writer.append(bytes, "out", """{"type":"text","part":{"text":"recovered","id":"m1"}}""")
        writer.append(bytes, "out", """{"type":"step_finish","part":{"tokens":{"input":123,"output":1}}}""")
        val reader = CliJournal("test", cipher)
        val tail = CliTail(ByteArrayInputStream(bytes.toByteArray()))
        val stream = CliTurnStream(Agent.OPENCODE)
        val events = generateSequence { tail.next() }.flatMap { stream.accept(reader.decode(it).payload) }.toList()
        assertTrue(events.filterIsInstance<ProviderStreamEvent.TextDelta>().any { it.text.trim() == "recovered" })
        assertFalse(stream.expectingCompletion)
    }

    @Test fun scopeIncludesChatTurnAndWorkspace() {
        val values = listOf(cliPrefix("ab", "c", "d"), cliPrefix("a", "bc", "d"), cliPrefix("a", "b", "cd"))
        assertEquals(3, values.distinct().size)
        assertTrue(runFileName.matches(values.first() + java.util.UUID.randomUUID()))
    }

    @Test fun mountGuardChecksExactTreeAndEscapedWhitespace() {
        fun mounted(path: String) = hasUbuntuMount("/x y/ubuntu", sequenceOf("41 2 8:1 / $path rw - tmpfs none rw"))
        assertTrue(mounted("/x\\040y/ubuntu"))
        assertTrue(mounted("/x\\040y/ubuntu/rootfs/dev/pts"))
        assertFalse(mounted("/x\\040y/ubuntu-old"))
        assertTrue(runCatching { hasUbuntuMount("/", sequenceOf("?")) }.isFailure)
    }
}
