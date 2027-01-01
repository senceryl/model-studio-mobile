package com.modelstudio.mobile

import com.modelstudio.mobile.data.*
import com.modelstudio.mobile.engine.*
import com.modelstudio.mobile.viewmodel.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TurnCoordinatorTest {
    @get:Rule val root = TemporaryFolder()

    @Test fun cancellationThenLateReplyCannotFinishReplacementOrOtherWorkspace() = runTest {
        val ui = MutableStateFlow(IdeUiState(activeWorkspace = "A"))
        val store = WorkspaceStore(ui)
        val registry = TurnRegistry()
        val history = TurnHistory { 42L }
        val queue = QueueController(backgroundScope, QueueJournal(root.root.resolve("q")),
            { ws, items -> store.update(ws) { it.copy(queuedPrompts = items) } }, { fail(it) },
            StandardTestDispatcher(testScheduler))
        testScheduler.runCurrent()
        val released = mutableListOf<String>()
        val finished = mutableListOf<Pair<String,Boolean>>()
        val coordinator = TurnCoordinator(registry, store, history, queue, released::add,
            { ws, cancelled -> finished.add(ws to cancelled) }, { 42L })
        fun start(ws: String, agent: ActiveProvider): TurnRegistry.Turn {
            val turn = requireNotNull(registry.begin(ws, agent, "session-$ws"))
            turn.historyId = history.start(ws, agent.id)
            store.update(ws) { it.copy(sessionId = turn.session, isSendingPrompt = true,
                messages = it.messages + ChatMessage(turn.key, "assistant", isStreaming = true)) }
            return turn
        }
        fun reply(ws: String, turn: TurnRegistry.Turn, tokens: Long) {
            if (registry.accepts(ws, turn.session, turn.key)) store.update(ws) { it.withUsage(0, tokens) }
        }
        val a = start("A", ActiveProvider.AGY)
        val b = start("B", ActiveProvider.CODEX)
        assertTrue(queue.enqueue("A", QueuedPromptItem("p","task",providerId="agy", sessionId=a.session)))
        assertTrue(queue.checkpoint())
        assertNotNull(queue.claim("A","agy",a.session,null))
        reply("A", a, 2)
        store.update("B") { it.withUsage(1, 4) }
        assertTrue(registry.cancel("A"))
        reply("A", a, 30)
        assertFalse(coordinator.finish("A", a, true))
        assertTrue(queue.checkpoint())
        assertNull(queue.claim("A","agy",a.session,null))
        val next = start("A", ActiveProvider.AGY)
        reply("A", next, 7)
        reply("A", a, 500)
        assertFalse(coordinator.finish("A", a, true))
        assertTrue(ui.value.isSendingPrompt)
        assertEquals(9L, ui.value.sessionTotalTokens)
        assertEquals(5L, store.current("B").sessionTotalTokens)
        assertTrue(store.current("B").isSendingPrompt)
        assertFalse(registry.accepts("A","other",next.key))
        assertTrue(coordinator.finish("B", b, true))
        assertTrue(coordinator.finish("A", next, true))
        assertFalse(coordinator.finish("A", next, true))
        assertEquals(listOf("session-A","session-B","session-A"), released)
        assertEquals(listOf("A" to true,"B" to false,"A" to false), finished)
        assertEquals(listOf(Phase.COMPLETED, Phase.COMPLETED, Phase.CANCELLED), history.records.value.map { it.phase })
        assertTrue(ui.value.queuedPrompts.single().needsReview)
    }

    @Test fun diskFailureBlocksDispatchUntilACompleteSnapshotCanBeSaved() = runTest {
        val dir = root.newFile()
        val journal = QueueJournal(dir.resolve("queue"))
        val errors = mutableListOf<String>()
        val queue = QueueController(backgroundScope, journal, { _, _ -> }, { errors.add(it) },
            StandardTestDispatcher(testScheduler))
        testScheduler.runCurrent()
        assertTrue(queue.enqueue("A", QueuedPromptItem("p", "task", providerId="agy")))
        assertFalse(queue.checkpoint())
        assertNull(queue.claim("A","agy",null,null))
        assertTrue(errors.isNotEmpty())
        assertTrue(dir.delete())
        queue.prioritize("A","p")
        assertTrue(queue.checkpoint())
        assertEquals("p",journal.read().getValue("A").single().id)
    }

    @Test fun parentFolderIncludesOnlyItsOwnBusyDescendants() {
        val store = WorkspaceStore(MutableStateFlow(IdeUiState(activeWorkspace = "/p/a")))
        store.update("/p/a/sub") { it.copy(isSendingPrompt = true) }
        assertTrue(store.hasWorkUnder("/p/a"))
        assertFalse(store.hasWorkUnder("/p/ab"))
    }
}
