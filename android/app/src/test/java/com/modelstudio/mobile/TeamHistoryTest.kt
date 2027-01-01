package com.modelstudio.mobile

import com.modelstudio.mobile.data.ActiveProvider
import com.modelstudio.mobile.data.ChatMessage
import com.modelstudio.mobile.runtime.SavedChat
import com.modelstudio.mobile.viewmodel.IdeUiState
import com.modelstudio.mobile.viewmodel.restoreTeamHistory
import org.junit.Assert.*
import org.junit.Test

class TeamHistoryTest {
    private val prompt = ChatMessage("p", "user", "hello")
    private val answer = ChatMessage("a", "assistant", "welcome")
    private val displayed = listOf(prompt, answer)
    private val state = IdeUiState(activeWorkspace = "A", activeSessionId = "team-1",
        activeProvider = ActiveProvider.TEAM, messages = displayed)
    private val full = listOf(ChatMessage("old", "user", "earlier"), prompt, answer.copy(text = "welcome back"))
    private val saved = SavedChat("team-1", "A", ActiveProvider.TEAM.id, "title", full, 0, 0, 110, null, null)

    @Test fun restoresCompleteTranscriptAndUsageWithoutChargingTwice() {
        val restored = state.restoreTeamHistory(displayed,saved)
        assertEquals(full,restored.messages)
        assertEquals(110L,restored.restoreTeamHistory(full,saved).sessionTotalTokens)
    }

    @Test fun lateLoadCannotReplaceAnotherChatOrNewMessages() {
        listOf(state.copy(activeSessionId="team-2"), state.copy(activeWorkspace="B"),
            state.copy(activeProvider=ActiveProvider.CLAUDE), state.copy(isSendingPrompt=true),
            state.copy(messages=displayed + prompt)).forEach {
            assertSame(it,it.restoreTeamHistory(displayed,saved))
        }
    }

    @Test fun newerRoomAnswerSurvivesStaleDiskSnapshot() {
        val stale = saved.copy(messages=listOf(prompt,answer.copy(text="wel")),interrupted=true)
        assertSame(state,state.restoreTeamHistory(displayed,stale))
        assertSame(state,state.restoreTeamHistory(displayed,saved.copy(messages=listOf(prompt.copy(text="old")))))
    }

    @Test fun interruptedTurnRestoresPromptAndPartialResponse() {
        val partial = saved.copy(messages=full + prompt.copy(text="next") + answer.copy(text="partial"),interrupted=true)
        val restored = state.restoreTeamHistory(displayed,partial)
        assertEquals(partial.messages,restored.messages)
        assertFalse(restored.isSendingPrompt)
        assertFalse(restored.statusBanner.isNullOrEmpty())
    }
}
