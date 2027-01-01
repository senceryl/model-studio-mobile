package com.modelstudio.mobile.studio

import com.modelstudio.mobile.data.*
import com.modelstudio.mobile.runtime.MessageCodec
import com.modelstudio.mobile.ui.chat.sections
import com.modelstudio.mobile.ui.chat.turnTimeline
import com.modelstudio.mobile.ui.models.pickerGroups
import org.junit.Assert.*
import org.junit.Test

class ChatFlowTest {
    private val reply = ChatMessage("m", "assistant")
    private fun restore(m: ChatMessage) = MessageCodec.decode(MessageCodec.encode(m))

    @Test fun pickerStartsScopedAndShowsAllOnlyOnRequest() {
        val items = Agent.entries.map { ModelChoice(it, "same", it.title) }
        for (agent in Agent.entries) {
            val provider = ActiveProvider.valueOf(agent.name)
            val scoped = pickerGroups(items + items, provider, "")
            assertEquals(setOf(agent), scoped.keys)
            assertEquals(1, scoped.getValue(agent).size)
        }
        assertEquals(4, pickerGroups(items, null, "").size)
        assertEquals(setOf(Agent.CLAUDE), pickerGroups(items, null, "Clau same").keys)
    }

    @Test fun interruptedRestoreRetainsGoalAndSanitizedProgressOnly() {
        val step = ActivityStep("a",StepKind.THINKING,summary="Tests started")
        val partial = reply.copy(isStreaming=true, text="Part one", thinkingText="hidden",
            steps=listOf(step), runKey="run", resumeGoal="Fix parser")
            .recordTool(ToolActivityItem("cmd","test",detail="ignore this hidden output"),4)
        val saved = restore(partial)
        assertTrue(saved.canContinue)
        assertEquals("run",saved.runKey)
        assertEquals("interrupted",saved.tools.single().status)
        val context = listOf(saved).resumeContext("Kaldığın yerden devam et!")
        for (word in listOf("Fix parser","Tests started","Part one","[interrupted] test")) assertTrue(word,word in context)
        assertFalse(context.contains("hidden"))
        assertTrue(listOf(saved, reply.copy(role="user")).resumeContext("devam").isEmpty())
    }

    @Test fun noResumeOfUnrelatedOrSuccessfulTurn() {
        listOf("devam etme", "neden devam et dedin?", "kaldığın yerden sil", "retry?", "tamam").forEach {
            assertFalse(it,it.requestsContinuation())
        }
        listOf("Kaldığın yerden devam et", "kaldigin yerden devam et", "Devam et", "Lütfen devam et…", "continue").forEach {
            assertTrue(it,it.requestsContinuation())
        }
        val complete = restore(reply.finishActivity(12,"completed"))
        assertFalse(complete.canContinue)
        assertTrue(restore(reply.finishActivity(12,"failed")).canContinue)
        assertTrue(restore(reply.finishActivity(12,"cancelled")).canContinue)
        assertTrue(listOf(complete).resumeContext("continue").isBlank())
    }

    @Test fun reportBeyondOldLimitsSurvivesStorage() {
        val text = "Görev " + "ü".repeat(800) + " son kelime\n" + "çok uzun yanıt ".repeat(1500) + "BİTTİ"
        val tool = ToolActivityItem("team-sub-worker","A","completed",text)
        val saved = restore(reply.recordTool(tool,10,true).finishActivity(15,"completed"))
        assertEquals(text,saved.tools.single().detail)
    }

    @Test fun updatesAndCallsStayInReadingOrder() {
        val start = reply.writeChunk("Starting checks",true,1)
        val call = ToolActivityItem("a","test","running","output")
        val saved = restore(start.recordTool(call,2).recordTool(call.copy(status="completed"),4)
            .writeChunk("Done",true,6).finishActivity(10,"completed"))
        val section = saved.turnTimeline().sections().single()
        assertEquals("Starting checks",section.update)
        assertEquals("a",section.calls.rows.single().tool?.id)
        assertEquals("Done",saved.text)
    }

    @Test fun isolatedWorkersShareNoIdsOrInternalAnswers() {
        val items = mutableListOf<ToolActivityItem>()
        for (id in listOf("A","B")) {
            val feed = TeamCliFeed(Agent.CODEX,id) { item, _ -> items.add(item) }
            feed.accept("""{"type":"item.started","item":{"id":"1","type":"command_execution","command":"ls"}}""")
            feed.accept("""{"type":"item.completed","item":{"id":"1","type":"command_execution","command":"ls","aggregated_output":"test.kt","exit_code":0}}""")
            feed.accept("""{"type":"item.completed","item":{"id":"2","type":"agent_message","text":"hidden"}}""")
            feed.accept("""{"type":"turn.completed"}""")
            feed.checkFinished()
        }
        assertEquals(listOf("A:1","A:1","B:1","B:1"),items.map { it.id })
        assertTrue("test.kt" in items.last().detail)
        assertFalse("hidden" in items.toString())
    }

    @Test fun quotaFailureCannotBeMistakenForSuccess() {
        val feed = TeamCliFeed(Agent.CODEX,"A") { _, _ -> }
        feed.accept("""{"type":"turn.started"}""")
        feed.accept("""{"type":"turn.failed","error":{"message":"quota exceeded"}}""")
        assertThrows(IllegalStateException::class.java) { feed.checkFinished() }
        val response = obj("""{"choices":[{"message":{"content":"partial"},"finish_reason":"length"}]}""")!!
        assertTrue(openCodeResponse(response).incomplete)
    }
}
