package com.modelstudio.mobile.viewmodel

import com.modelstudio.mobile.data.*
import com.modelstudio.mobile.runtime.*
import com.modelstudio.mobile.uiText
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonObject

internal class SessionTransfer(
    private val _uiState: MutableStateFlow<IdeUiState>,
    private val workspaces: WorkspaceStore,
    private val canReplace: (String) -> Boolean,
) {
    fun exportSessionHandoff(): String {
        val s = _uiState.value
        val bundle = SessionHandoffManager.exportBundle(
            sessionId = s.activeSessionId,
            title = s.activeSessionTitle.ifBlank { s.activeWorkspace.substringAfterLast('/') },
            workspacePath = s.activeWorkspace,
            gitBranch = s.gitDiff.branch,
            gitCommit = s.lastGitCheckpointRef,
            providerId = s.activeProvider.id,
            modelId = s.selectedModelId,
            effort = when (s.activeProvider) {
                ActiveProvider.CODEX -> s.codexReasoningEffort
                ActiveProvider.CLAUDE -> s.claudeReasoningEffort
                else -> s.defaultEffort
            },
            messages = s.messages,
        )
        _uiState.update { it.copy(statusBanner = uiText("Oturum devri paketi oluşturuldu ({0} bayt) ✓", bundle.toByteArray().size)) }
        return bundle
    }

    fun importSessionHandoff(rawJson: String) {
        val state = _uiState.value
        val ws = state.activeWorkspace
        if (ws.isBlank() || !canReplace(ws)) return
        if (state.pendingImages.isNotEmpty() || state.pendingFiles.isNotEmpty() || state.draftText.isNotBlank()) {
            _uiState.update { it.copy(errorMessage = uiText("İçe aktarmadan önce taslağı ve ekleri kaldırın.")) }
            return
        }
        runCatching {
            val (payload, messages) = SessionHandoffManager.importBundle(rawJson)
            require(messages.isNotEmpty())
            // A foreign identifier must never resume a local CLI session, even after a valid checksum.
            val localId = "local-handoff-" + java.util.UUID.randomUUID()
            workspaces.update(ws) { snap ->
                snap.copy(
                    sessionId = localId, sessionTitle = SecretRedactor.redact(payload.title), messages = messages,
                    historyOffset = 0, codexThreadId = null, claudeSessionId = null, contextUsedTokens = 0L,
                    contextWindowTokens = 0L, sessionTotalTokens = 0L,
                )
            }
            _uiState.update {
                it.copy(activeTab = IdeTab.CHAT, errorMessage = null,
                    statusBanner = uiText("Oturum devri içe aktarıldı: {0} ({1} mesaj) ✓", SecretRedactor.redact(payload.title), messages.size))
            }
        }.onFailure { err ->
            _uiState.update { it.copy(errorMessage = uiText("Geçersiz oturum devri paketi: {0}", err.message)) }
        }
    }
}
