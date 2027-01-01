package com.modelstudio.mobile.ui.chat

import com.modelstudio.mobile.data.ActivityStep
import com.modelstudio.mobile.data.ChatMessage
import com.modelstudio.mobile.data.StepKind
import com.modelstudio.mobile.data.ToolActivityItem
import org.junit.Assert.*
import org.junit.Test

class ActivityTimelineTest {
    private val reply = ChatMessage("m", "assistant")

    @Test fun emptyMessageDoesNotCreateASyntheticStep() {
        assertTrue(reply.turnTimeline().rows.isEmpty())
    }

    @Test fun duplicateIdsKeepStableRowsAndElapsedTimeSpansConcurrentWork() {
        val first = ActivityStep("task", StepKind.AGENT, status = "completed", startedAtMs = 100, durationMs = 800)
        val second = ActivityStep("task", StepKind.AGENT, status = "completed", startedAtMs = 200, durationMs = 500)
        val timeline = reply.copy(steps = listOf(first, second)).turnTimeline()
        assertEquals(listOf(0,1), timeline.rows.map { it.occurrence })
        assertEquals(800L, timeline.elapsedMs(9_000))
        assertEquals("completed", timeline.status)
    }

    @Test fun failedSiblingRemainsVisibleWhileAnotherWorkerRuns() {
        val failure = ActivityStep("a", StepKind.TOOL, status = "failed", startedAtMs = 200, durationMs = 50)
        val worker = ActivityStep("b", StepKind.AGENT, startedAtMs = 230)
        val timeline = reply.copy(isStreaming = true, steps = listOf(failure, worker)).turnTimeline()
        assertEquals(1, timeline.failures)
        assertEquals(worker, timeline.running)
        assertEquals(50L, timeline.elapsedMs(100))
        assertEquals(700L, timeline.elapsedMs(900))
    }

    @Test fun legacyArchiveExposesTimingAndToolsButNoRawThought() {
        val tool = ToolActivityItem("team-sub-1", "Review", "completed", "ok")
        val timeline = reply.copy(thinkingText = "private", thinkingDurationMs = 123,
            tools = listOf(tool)).turnTimeline()
        assertEquals(listOf(StepKind.THINKING, StepKind.AGENT), timeline.rows.map { it.step.kind })
        assertEquals("", timeline.rows.first().step.summary)
        assertEquals(123L, timeline.elapsedMs(999))
        assertEquals(tool, timeline.rows.last().tool)
    }

    @Test fun rolledOffToolsDoNotReplaceTheLatestVisibleStep() {
        val older = ToolActivityItem("a", "Read", "completed")
        val recent = ToolActivityItem("b", "Write", "completed")
        val step = ActivityStep("call", StepKind.TOOL, status = "completed", toolId = "b")
        val timeline = reply.copy(steps = listOf(step), tools = listOf(older,recent)).turnTimeline()
        assertEquals(listOf(older,recent), timeline.rows.map { it.tool })
    }

    @Test fun interruptedStreamStopsTheTimerAndJoinsOutputOnlyOnce() {
        val call = ActivityStep("read", StepKind.TOOL, toolId = "t", startedAtMs = 10)
        val tool = ToolActivityItem("t", "List", "running", "initial")
        val latest = tool.copy(detail = "more")
        val timeline = reply.copy(steps = listOf(call), tools = listOf(tool, latest)).turnTimeline()
        assertEquals(latest, timeline.rows.single().tool)
        assertEquals("interrupted", timeline.status)
        assertNull(timeline.running)
        assertEquals(0L, timeline.elapsedMs(1_000))
    }
}
