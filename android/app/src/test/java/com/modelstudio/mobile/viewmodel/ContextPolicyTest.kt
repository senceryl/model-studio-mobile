package com.modelstudio.mobile.viewmodel

import com.modelstudio.mobile.data.ChatMessage
import com.modelstudio.mobile.data.ToolActivityItem
import com.modelstudio.mobile.studio.ProviderStreamEvent.UsageUpdate
import com.modelstudio.mobile.studio.windowAfter
import org.junit.Assert.*
import org.junit.Test

class ContextPolicyTest {
    @Test fun spendAndCurrentWindowAreSeparate() {
        val steps = (20..23).map { UsageUpdate(it * 1000L, 1000L) }
        val active = steps.fold(0L) { previous, step -> step.windowAfter(previous) }
        assertEquals(90000L, steps.sumOf { it.inputTokens + it.outputTokens })
        assertEquals(24000L, active)
        assertEquals(active, UsageUpdate(86000, 4000, turnTotal = true).windowAfter(active))
        assertEquals(active, UsageUpdate(0, 0).windowAfter(active))
    }

    @Test fun remindersRequireUnchangedConfirmedSession() {
        val hints = SessionHints()
        val full = "allow only the configured tools"
        assertEquals(full, hints.select("a", full))
        hints.confirm("a", full)
        assertNotEquals(full, hints.select("a", full))
        assertEquals("revoked", hints.select("a", "revoked"))
        assertEquals(full, hints.select("b", full))
        assertEquals(full, hints.select(null, full))
    }

    @Test fun oldLogsKeepErrorsAndLastLinesWithoutDuplicating() {
        val log = "start\n" + "line\n".repeat(2000) + "fatal: stop\n" + "test\n".repeat(1800) + "done"
        val tool = ToolActivityItem("1", "test", "failed", log)
        val first = ChatMessage("a", "assistant", "result", tools = listOf(tool, tool))
        val text = transferTranscript(listOf(first) + (1..20).map { ChatMessage("$it", "user", "next") })
        assertTrue("fatal: stop" in text && "done" in text && "start" in text)
        assertTrue("same as output" in text && text.length < 1800)
        assertEquals(log, first.tools.first().detail)
    }
}
