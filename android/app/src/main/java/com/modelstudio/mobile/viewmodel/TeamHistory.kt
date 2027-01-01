package com.modelstudio.mobile.viewmodel

import com.modelstudio.mobile.data.ActiveProvider
import com.modelstudio.mobile.data.ChatMessage
import com.modelstudio.mobile.runtime.SavedChat
import com.modelstudio.mobile.uiText

/** The room is a bounded coordinator log. Prefer the durable display transcript
 * when it belongs to the same turn and the user has not moved on during I/O. */
internal fun IdeUiState.restoreTeamHistory(
    displayed: List<ChatMessage>, saved: SavedChat,
): IdeUiState {
    if (activeProvider != ActiveProvider.TEAM || saved.provider != activeProvider.id ||
        activeWorkspace != saved.workspace || activeSessionId != saved.id ||
        isSendingPrompt || messages !== displayed || saved.messages.isEmpty()) return this

    val lastPrompt = messages.lastOrNull { it.role == "user" }?.text
    val persistedPrompt = saved.messages.lastOrNull { it.role == "user" }?.text
    val samePrompt = lastPrompt == null || persistedPrompt?.startsWith(lastPrompt) == true
    if (!saved.interrupted && !samePrompt) return this

    // A completed team answer can reach the room log just before a process kill.
    val answer = messages.lastOrNull()?.takeIf { it.role == "assistant" }?.text
    val persistedAnswer = saved.messages.lastOrNull()?.takeIf { it.role == "assistant" }?.text
    if (samePrompt && !answer.isNullOrBlank() && persistedAnswer?.startsWith(answer) != true) return this

    return copy(messages = saved.messages, historyOffset = saved.historyOffset, sessionTotalTokens = saved.spent,
        contextUsedTokens = saved.used, contextWindowTokens = saved.capacity,
        statusBanner = if (saved.interrupted)
            uiText("Yanıt kesildi. Son kayıt gösteriliyor. İstek yeniden gönderilmedi.")
        else statusBanner)
}
