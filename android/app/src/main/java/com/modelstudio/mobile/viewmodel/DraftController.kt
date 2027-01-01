package com.modelstudio.mobile.viewmodel

import com.modelstudio.mobile.data.ConversationItem
import com.modelstudio.mobile.studio.ChatDraft
import com.modelstudio.mobile.studio.ChatDrafts
import com.modelstudio.mobile.studio.DraftId
import com.modelstudio.mobile.uiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Manages encrypted composer drafts (text + files + images) per (workspace, session).
 */
internal class DraftController(
    private val scope: CoroutineScope,
    private val uiState: MutableStateFlow<IdeUiState>,
    private val workspaces: WorkspaceStore,
    private val storeProvider: () -> ChatDrafts,
    private val canReplaceSession: (String) -> Boolean,
    private val isAgySessionId: (String?) -> Boolean,
    private val onResumeConversation: (ConversationItem) -> Unit,
) {
    private val draftStore by lazy(storeProvider)
    private val savingDrafts = mutableMapOf<DraftId, ChatDraft>()
    private val draftWrites = Mutex()

    private fun IdeUiState.draftId() = DraftId(activeWorkspace, activeSessionId)
    private fun IdeUiState.composer() = ChatDraft(draftText, pendingFiles, pendingImages)

    suspend fun restore(id: DraftId) {
        val remembered = savingDrafts[id]
        val (draft, others) = try {
            withContext(Dispatchers.IO) {
                (remembered ?: draftStore.read(id)) to draftStore.sessions(id.workspace)
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            uiState.update { it.copy(errorMessage = uiText("Taslak okunamadı. Dosya korundu.")) }
            ChatDraft() to emptyList<String?>()
        }
        val sessions = (others + savingDrafts.keys.filter { it.workspace == id.workspace }.map { it.session })
            .distinct()
            .filterNot { it == id.session }
        uiState.update { state ->
            if (state.draftId() != id) state else state.copy(
                draftWorkspace = id.workspace,
                draftSession = id.session,
                draftText = draft.text,
                pendingImages = draft.images,
                pendingFiles = draft.files,
                otherDrafts = sessions,
                errorMessage = if (draft.missing > 0) {
                    uiText("{0} ek eksik veya değişmiş. Yeniden seçin.", draft.missing)
                } else state.errorMessage,
            )
        }
    }

    fun save(id: DraftId, draft: ChatDraft, immediate: Boolean = false): Boolean {
        val version = draftStore.reserve(id)
        if (draft.empty || immediate) {
            return try {
                draftStore.write(id, version, draft)
                savingDrafts.remove(id)
                true
            } catch (_: Exception) {
                uiState.update { it.copy(errorMessage = uiText("Taslak kaydedilemedi. Depolama alanını kontrol edin.")) }
                false
            }
        }
        savingDrafts[id] = draft
        scope.launch {
            try {
                withContext(Dispatchers.IO) { draftWrites.withLock { draftStore.write(id, version, draft) } }
                if (draftStore.current(id, version)) savingDrafts.remove(id)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                if (draftStore.current(id, version)) {
                    uiState.update { it.copy(errorMessage = uiText("Taslak kaydedilemedi. Depolama alanını kontrol edin.")) }
                }
            }
        }
        return true
    }

    fun edit(ws: String, sid: String?, value: String) {
        val state = uiState.value
        val id = DraftId(ws, sid)
        if (!state.draftReady || state.draftId() != id || value == state.draftText) return
        if (save(id, state.composer().copy(text = value), value.isEmpty())) {
            uiState.update { it.copy(draftText = value) }
        }
    }

    fun clear() {
        val state = uiState.value
        if (!state.draftReady || state.activeWorkspace in state.importingAttachments) return
        if (save(state.draftId(), ChatDraft())) {
            uiState.update { it.copy(draftText = "", pendingImages = emptyList(), pendingFiles = emptyList()) }
        }
    }

    fun open(session: String?) {
        val state = uiState.value
        val ws = state.activeWorkspace
        if (!state.draftReady || session !in state.otherDrafts || !canReplaceSession(ws)) return
        if (isAgySessionId(session)) {
            val conv = state.conversations.firstOrNull { it.id == session }
            if (conv != null) onResumeConversation(conv.copy(workspacePath = ws))
            else uiState.update { it.copy(errorMessage = uiText("Sohbet bulunamadı.")) }
            return
        }
        workspaces.update(ws) { WorkspaceRuntimeSnapshot(workspacePath = ws, sessionId = session) }
    }

    fun updateAttachments(value: ChatDraft, removing: Boolean = false) {
        val state = uiState.value
        if (!state.draftReady || !save(state.draftId(), value, removing)) return
        workspaces.update(state.activeWorkspace) {
            it.copy(pendingFiles = value.files, pendingImages = value.images)
        }
    }

    fun consume(state: IdeUiState, clearText: Boolean): Boolean {
        if (!state.draftReady) return false
        val next = if (clearText) ChatDraft() else ChatDraft(state.draftText)
        if (!save(state.draftId(), next, true)) return false
        uiState.update { it.copy(draftText = next.text, pendingImages = emptyList(), pendingFiles = emptyList()) }
        return true
    }

    suspend fun deleteProjects(workspacesToRemove: Set<String>) {
        savingDrafts.keys.removeAll { it.workspace in workspacesToRemove }
        withContext(Dispatchers.IO) { workspacesToRemove.forEach(draftStore::deleteProject) }
    }

    fun deleteSessions(ids: Set<String>) {
        savingDrafts.keys.removeAll { it.session in ids }
        draftStore.deleteSessions(ids)
        uiState.update { state -> state.copy(otherDrafts = state.otherDrafts.filterNot { it in ids }) }
    }
}
