package com.modelstudio.mobile

import com.modelstudio.mobile.data.*
import com.modelstudio.mobile.engine.Phase
import com.modelstudio.mobile.runtime.ChatJournal
import com.modelstudio.mobile.runtime.SavedChat
import com.modelstudio.mobile.runtime.StudioRuntime
import com.modelstudio.mobile.viewmodel.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class TurnPersistenceTest {
    private val provider = ActiveProvider.CODEX
    private fun opened() = WorkspaceStore(MutableStateFlow(IdeUiState(
        activeWorkspace = "A", activeSessionId = "chat", isSendingPrompt = true,
        messages = listOf(ChatMessage("user","user","hello"), ChatMessage("reply","assistant"))
    )))

    @Test fun streamingAndTerminalWritesKeepTheOriginalOwner() = runTest {
        val writes = mutableListOf<Pair<Phase,SavedChat>>()
        val store = opened()
        val turn = TurnRegistry.Turn(provider,"chat")
        val journal = ChatJournal { chat,key,queue,phase,first,from ->
            assertEquals(turn.key,key)
            assertEquals("queued",queue)
            assertEquals("codex",chat.provider)
            assertEquals(if (first) 0 else 1,from)
            writes.add(phase to chat)
        }
        val persistence = TurnPersistence(this,journal,store,StandardTestDispatcher(testScheduler)) { fail() }
        assertTrue(persistence.begin("A",turn,provider,"queued"))
        store.update("A") { s ->
            s.copy(messages = s.messages.take(1) + ChatMessage("status","system","git") +
                s.messages.last().copy(text="partial"))
        }
        testScheduler.advanceTimeBy(1100)
        assertEquals("partial",writes.last().second.messages.last().text)
        store.update("A") { s -> s.withReportedUsage(4,3,7) }
        var settled = false
        persistence.finish("A",turn,true) { settled = it }
        assertFalse(settled)
        testScheduler.advanceUntilIdle()
        assertTrue(settled)
        assertEquals(listOf(Phase.RUNNING,Phase.RUNNING,Phase.COMPLETED),writes.map { it.first })
        assertEquals(7L,writes.last().second.spent)
        assertEquals("git",writes.last().second.messages[1].text)
    }

    @Test fun failedInitialWritePreventsSending() = runTest {
        val journal = ChatJournal { _,_,_,_,_,_ -> error("disk full") }
        var warned = false
        val persistence = TurnPersistence(this,journal,opened(),StandardTestDispatcher(testScheduler)) { warned = true }
        assertFalse(persistence.begin("A",TurnRegistry.Turn(provider,"chat"),provider,null))
        assertTrue(warned)
    }

    @Test fun failedFinalWriteDoesNotReleaseQueue() = runTest {
        val journal = ChatJournal { _,_,_,phase,_,_ -> if (phase == Phase.COMPLETED) error("disk full") }
        val persistence = TurnPersistence(this,journal,opened(),StandardTestDispatcher(testScheduler)) {}
        val turn = TurnRegistry.Turn(provider,"chat")
        assertTrue(persistence.begin("A",turn,provider,"queued"))
        var next: Boolean? = null
        persistence.finish("A",turn,true) { next = it }
        testScheduler.advanceUntilIdle()
        assertEquals(false,next)
    }

    @Test fun staleSessionCannotMoveTheChat() = runTest {
        val store = opened()
        val turn = TurnRegistry.Turn(provider,"chat")
        val writes = mutableListOf<String>()
        val journal = ChatJournal { chat,_,_,_,_,_ -> writes.add(chat.id) }
        val persistence = TurnPersistence(this,journal,store,StandardTestDispatcher(testScheduler)) {}
        assertTrue(persistence.begin("A",turn,provider,null))
        store.update("A") { it.copy(sessionId="different") }
        persistence.finish("A",turn,true) { assertFalse(it) }
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("chat"),writes)
    }

    @Test fun nestedProjectPathsRespectDirectoryBoundaries() {
        val input = WorkspaceContextStore(defaultWorkspace="/p/src", customWorkspaces=listOf("/p","/p/src","/p2"),
            extraWorkspaceDirs=mapOf("/p2" to listOf("/p/doc","/p2/doc")),
            sessionToWorkspace = mapOf("a" to "/p/src","b" to "/p2"))
        val moved = StudioRuntime.remapWorkspaceContextStore(input,"/p","/new")
        assertEquals("/new/src",moved.defaultWorkspace)
        assertEquals(listOf("/new/doc","/p2/doc"),moved.extraWorkspaceDirs["/p2"])
        val deleted = StudioRuntime.remapWorkspaceContextStore(moved,"/new",null)
        assertEquals(mapOf("b" to "/p2"),deleted.sessionToWorkspace)
        assertEquals(listOf("/p2"),deleted.customWorkspaces)
    }
}
