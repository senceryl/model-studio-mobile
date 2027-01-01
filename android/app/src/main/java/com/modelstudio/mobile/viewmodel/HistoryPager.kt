package com.modelstudio.mobile.viewmodel

import com.modelstudio.mobile.data.ChatMessage
import com.modelstudio.mobile.runtime.SavedChat
import com.modelstudio.mobile.uiText
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

internal data class HistoryCursor(
    val workspace: String, val session: String, val offset: Int, val anchor: String,
) {
    companion object {
        fun from(ui: IdeUiState): HistoryCursor? {
            if (ui.isSendingPrompt || ui.historyOffset <= 0) return null
            return HistoryCursor(ui.activeWorkspace, ui.activeSessionId ?: return null,
                ui.historyOffset, ui.messages.firstOrNull()?.id ?: return null)
        }
    }
    fun prepend(ui: IdeUiState, page: SavedChat): IdeUiState {
        if (from(ui) != this) return ui
        check(page.workspace == workspace && page.id == session && page.historyOffset in 0 until offset)
        check(page.messages.size == offset - page.historyOffset)
        return ui.copy(historyOffset = page.historyOffset, messages = page.messages + ui.messages)
    }
}

internal class HistoryPager(
    private val scope: CoroutineScope,
    private val ui: MutableStateFlow<IdeUiState>,
    private val load: (String, String, Int, String) -> SavedChat?,
    private val generation: () -> Long,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    fun earlier() {
        val cursor = HistoryCursor.from(ui.value) ?: return
        if (ui.value.historyLoading) return
        val version = generation()
        ui.update { it.copy(historyLoading = true) }
        scope.launch {
            try {
                val page = withContext(io) {
                    requireNotNull(load(cursor.session, cursor.workspace, cursor.offset, cursor.anchor))
                }
                if (version == generation()) ui.update { cursor.prepend(it, page) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (version == generation()) ui.update {
                    if (HistoryCursor.from(it) != cursor) it else it.copy(
                        errorMessage = uiText("Önceki mesajlar yüklenemedi. Sohbeti yeniden açın."))
                }
            } finally {
                ui.update { it.copy(historyLoading = false) }
            }
        }
    }
}

/** Fork/export deliberately include the invisible prefix, plus any newer UI-only notices. */
internal fun IdeUiState.withHistoryPrefix(visible: List<ChatMessage>, load: (String) -> SavedChat?): List<ChatMessage> {
    if (historyOffset == 0) return visible
    val full = requireNotNull(load(requireNotNull(activeSessionId)))
    check(full.workspace == activeWorkspace && full.id == activeSessionId && full.historyOffset == 0)
    check(full.messages.getOrNull(historyOffset)?.id == messages.first().id)
    return full.messages.take(historyOffset) + visible
}
