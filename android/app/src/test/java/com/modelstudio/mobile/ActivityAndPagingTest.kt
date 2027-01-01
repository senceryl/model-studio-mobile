package com.modelstudio.mobile

import com.modelstudio.mobile.data.*
import com.modelstudio.mobile.runtime.MessageCodec
import com.modelstudio.mobile.runtime.SavedChat
import com.modelstudio.mobile.viewmodel.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class ActivityAndPagingTest {
    private val prompt = ChatMessage("p", "user", "new")
    private val reply = ChatMessage("r", "assistant")
    private val notice = ChatMessage("s", "system", "git")
    private val earlier = ChatMessage("old", "assistant", "old reply")
    private val ui = IdeUiState(activeWorkspace = "A", activeSessionId = "chat",
        messages = listOf(prompt, reply), historyOffset = 1, sessionTotalTokens = 50)
    private val page = SavedChat("chat", "A", "codex", "title", listOf(earlier), 0L, 0L, 40L, null, null)

    @Test fun phasesAreContiguousAndConcurrentCallsHaveIndependentOutcomes() {
        val start = ActivityLog.phase(emptyList(), StepKind.PREPARING, 100L)
        val thinking = ActivityLog.phase(start, StepKind.THINKING, 110L, "Read")
        val more = ActivityLog.phase(thinking, StepKind.THINKING, 115L, " files")
        val a = reply.progress(more).recordTool(ToolActivityItem("a", "A"), 135L)
        val both = a.recordTool(ToolActivityItem("b", "B"), 140L, true)
        val failed = both.recordTool(ToolActivityItem("a", "A", "failed"), 145L)
        assertSame(failed, failed.recordTool(ToolActivityItem("a", "A"), 155L))
        val finished = failed.finishActivity(160L, "cancelled")
        assertEquals("Read files", finished.steps[1].summary)
        assertEquals(25L, finished.thinkingDurationMs)
        assertEquals(listOf("completed","completed","failed","cancelled"), finished.steps.map { it.status })
        assertEquals(listOf(10L,25L,10L,20L), finished.steps.map { it.durationMs })
    }

    @Test fun checkpointsKeepPublicActivityWithoutRawThoughtsOrSecretValues() {
        val message = reply.copy(thinkingText = "private",
            steps = ActivityLog.phase(emptyList(), StepKind.THINKING, 1L, "Opening file"))
            .recordTool(ToolActivityItem("a","shell",detail="Authorization: Bearer example"), 20L)
        val encoded = MessageCodec.encode(message)
        assertFalse(encoded.decodeToString().contains("private"))
        assertFalse(encoded.decodeToString().contains("example"))
        val restored = MessageCodec.decode(encoded)
        assertEquals("Opening file",restored.steps.first().summary)
        assertEquals("interrupted",restored.steps.last().status)
        assertEquals("interrupted",restored.tools.single().status)
    }

    @Test fun activityRemainsBounded() {
        var msg = reply
        repeat(200) { msg = msg.recordTool(ToolActivityItem("a-$it","tool","completed"), it.toLong()) }
        assertEquals(ActivityLog.MAX_STEPS, msg.steps.size)
        assertEquals(msg.steps.map { it.toolId },msg.tools.map { it.id })
        assertEquals("a-199", msg.steps.last().toolId)
    }

    @Test fun gitNoticesDoNotStealOutputOrUsage() {
        val messages = listOf(earlier, prompt, reply, notice)
        val state = WorkspaceRuntimeSnapshot("A",messages = messages).withUsage(3,4)
        assertEquals(7L,state.messages.currentReply()?.totalTokens)
        assertEquals(notice,state.messages.last())
        assertEquals(listOf(earlier),messages.beforeCurrentPrompt())
        assertNull((messages + prompt).currentReply())
    }

    @Test fun earlierMessagesDoNotChangeSpendAndAreNotAppliedTwice() {
        val cursor = requireNotNull(HistoryCursor.from(ui))
        val loaded = cursor.prepend(ui,page)
        assertEquals(listOf(earlier,prompt,reply),loaded.messages)
        assertEquals(50L,loaded.sessionTotalTokens)
        assertSame(loaded,cursor.prepend(loaded,page))
        assertNull(HistoryCursor.from(loaded))
    }

    @Test fun pageCannotLandInAnotherTurn() {
        val cursor = requireNotNull(HistoryCursor.from(ui))
        for (other in listOf(ui.copy(activeWorkspace="B"),ui.copy(activeSessionId="other"),
            ui.copy(isSendingPrompt=true),ui.copy(messages=listOf(notice)))) {
            assertSame(other,cursor.prepend(other,page))
        }
    }

    @Test fun generationChangeInvalidatesQueuedRead() = runTest {
        var generation = 1L
        val state = MutableStateFlow(ui)
        val pager = HistoryPager(this, state, { _,_,_,_ -> page }, { generation }, StandardTestDispatcher(testScheduler))
        pager.earlier()
        generation++
        testScheduler.advanceUntilIdle()
        assertEquals(ui,state.value)
    }

    @Test fun exportAndRewindIncludeUnloadedPrefix() {
        val full = page.copy(messages=listOf(earlier,prompt,reply))
        assertEquals(listOf(earlier,prompt),ui.withHistoryPrefix(listOf(prompt)) { full })
        assertEquals(full.messages,ui.withHistoryPrefix(ui.messages) { full })
        assertThrows(IllegalStateException::class.java) {
            ui.withHistoryPrefix(ui.messages) { full.copy(workspace="B") }
        }
    }
}
