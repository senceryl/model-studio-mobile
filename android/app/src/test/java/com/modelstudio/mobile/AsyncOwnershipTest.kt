package com.modelstudio.mobile

import com.modelstudio.mobile.data.CodeSearchMatch
import com.modelstudio.mobile.runtime.AcpExchange
import com.modelstudio.mobile.viewmodel.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class AsyncOwnershipTest {
    @Test fun completingInstallerDoesNotStopALaterChat() {
        val starts = com.modelstudio.mobile.runtime.ServiceStarts()
        val install = starts.begin()
        val chat = starts.begin()
        assertFalse(starts.release(install))
        assertTrue(starts.release(chat))
        assertFalse(starts.release(chat))
    }

    @Test fun restorationCannotTakeOverASelectedSessionOrAnotherProject() {
        val draft = IdeUiState(activeWorkspace = "A", authenticated = true,
            activeProvider = com.modelstudio.mobile.data.ActiveProvider.AGY)
        assertTrue(draft.canRestoreDraft("A"))
        assertFalse(draft.canRestoreDraft("B"))
        assertFalse(draft.copy(activeSessionId = "new").canRestoreDraft("A"))
        assertFalse(draft.copy(authenticated = false).canRestoreDraft("A"))
        assertFalse(draft.copy(isSendingPrompt = true).canRestoreDraft("A"))
        assertFalse(draft.copy(messages = listOf(com.modelstudio.mobile.data.ChatMessage("1","user"))).canRestoreDraft("A"))
        assertFalse(draft.copy(activeProvider = com.modelstudio.mobile.data.ActiveProvider.CODEX).canRestoreDraft("A"))
    }

    @Test fun settingsIgnoreStreamingButChatKeepsItsContent() {
        val initial = IdeUiState(activeTab = IdeTab.SETTINGS)
        val next = initial.copy(messages = listOf(com.modelstudio.mobile.data.ChatMessage("x", "assistant", "text")),
            lastAgentActivityMs = 34L, sessionTotalTokens = 4L)
        assertEquals(initial.forVisibleScreen(), next.forVisibleScreen())
        assertEquals("text", next.copy(activeTab = IdeTab.CHAT).forVisibleScreen().messages.single().text)
        assertNotEquals(initial.forVisibleScreen(), next.copy(errorMessage = "failure").forVisibleScreen())
    }

    @Test fun disconnectedRpcCannotCompleteItsSuccessor() = runTest {
        val sent = mutableListOf<JsonObject>()
        val exchange = AcpExchange({ sent.add(it) }, StandardTestDispatcher(testScheduler))
        val first = async { runCatching { exchange.sendRpc("session/prompt") } }
        testScheduler.runCurrent()
        exchange.liveSessions.add("s")
        exchange.promptKeys["s"] = "first"
        exchange.disconnect("lost")
        assertTrue(first.await().isFailure)
        assertTrue(exchange.liveSessions.isEmpty())
        assertTrue(exchange.promptKeys.isEmpty())
        val next = async { exchange.sendRpc("session/prompt") }
        testScheduler.runCurrent()
        val old = sent.first().getValue("id").jsonPrimitive.int
        val fresh = sent.last().getValue("id").jsonPrimitive.int
        assertNotEquals(old, fresh)
        exchange.reply(old, buildJsonObject { put("result","late") })
        testScheduler.runCurrent()
        assertFalse(next.isCompleted)
        exchange.reply(fresh, buildJsonObject { put("result","new") })
        exchange.reply(fresh, buildJsonObject { put("result","duplicate") })
        assertEquals(JsonPrimitive("new"), next.await())
    }

    @Test fun timeoutReleasesCorrelation() = runTest {
        val exchange = AcpExchange({}, StandardTestDispatcher(testScheduler))
        assertTrue(runCatching { exchange.sendRpc("list", timeoutMs = 5) }.isFailure)
        exchange.reply(1, JsonObject(emptyMap()))
        exchange.disconnect("closed")
    }

    @Test fun oldSearchCannotOverwriteNewSearchOrFollowProjectSwitch() = runTest {
        val state = MutableStateFlow(IdeUiState(activeWorkspace = "one"))
        val search = CodeSearchController(this, state, "fallback") { dirs, query ->
            delay(if (query == "old") 200 else 5)
            listOf(CodeSearchMatch(dirs.first(), "name", 1, query))
        }
        search.open("old")
        testScheduler.runCurrent()
        search.run("new")
        testScheduler.advanceUntilIdle()
        assertEquals("new",state.value.codeSearchResults.single().lineText)
        search.run("late")
        testScheduler.runCurrent()
        state.value = state.value.copy(activeWorkspace = "two")
        testScheduler.advanceUntilIdle()
        assertTrue(state.value.codeSearchResults.isEmpty())
        assertFalse(state.value.isSearchingCode)
        search.close()
    }
}
