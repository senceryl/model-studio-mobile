package com.modelstudio.mobile.viewmodel

import com.modelstudio.mobile.data.*
import com.modelstudio.mobile.runtime.*
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

internal class RemoteHistorySync(
    private val scope: CoroutineScope, private val _uiState: MutableStateFlow<IdeUiState>,
    private val runtime: StudioRuntime, private val workspaces: WorkspaceStore,
    private val officialRemoteManager: OfficialRemoteControlManager,
) {
    private var officialRemoteSyncJob: Job? = null

    fun stop() {
        officialRemoteSyncJob?.cancel()
        officialRemoteSyncJob = null
    }

    fun start() {
        if (officialRemoteSyncJob?.isActive == true) return
        officialRemoteSyncJob = scope.launch(Dispatchers.IO) {
            var lastBrainSig = ""
            var lastConvSig = ""
            var lastTrackedSid = ""
            while (isActive) {
                val status = officialRemoteManager.state.value.status
                if (status != "running" && status != "starting") break

                val brainSig = runCatching { runtime.getBrainDirectorySyncSignature() }.getOrDefault("")
                if (brainSig.isNotBlank() && brainSig != lastBrainSig) {
                    lastBrainSig = brainSig
                    val convs = runCatching { runtime.listConversations() }.getOrNull()
                    if (convs != null) {
                        _uiState.update { it.copy(conversations = convs) }
                        // If mobile chat is empty with no bound session, auto-attach the freshest web session
                        val curUi = _uiState.value
                        if (curUi.activeProvider == ActiveProvider.AGY && curUi.activeSessionId.isNullOrBlank() && curUi.messages.isEmpty() && !curUi.isSendingPrompt) {
                            val newestId = brainSig.substringAfterLast('|', "")
                            val newestConv = convs.firstOrNull { it.id == newestId }
                            if (newestConv != null) {
                                val ws = newestConv.workspacePath.takeIf { it.isNotBlank() && File(it).isDirectory }
                                    ?: curUi.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath }
                                val history = runCatching { runtime.remoteHistory(newestConv.id).ifEmpty { runtime.loadConversationHistory(newestConv.id) } }.getOrDefault(emptyList())
                                if (history.isNotEmpty()) {
                                    withContext(Dispatchers.Main) {
                                        workspaces.update(ws) { snap ->
                                            if (snap.isSendingPrompt || snap.sessionId != null || snap.messages.isNotEmpty()) snap
                                            else snap.copy(
                                            sessionId = newestConv.id,
                                            sessionTitle = newestConv.title,
                                            messages = history, historyOffset = 0,
                                        )
                                    }
                                    }
                                    lastTrackedSid = newestConv.id
                                    lastConvSig = runtime.getConversationSyncSignature(newestConv.id)
                                }
                            }
                        }
                    }
                }

                val uiNow = _uiState.value
                val activeSid = uiNow.activeSessionId.orEmpty()
                val activeWs = uiNow.activeWorkspace
                if (uiNow.activeProvider == ActiveProvider.AGY && activeSid.isNotBlank() && activeWs.isNotBlank() && !uiNow.isSendingPrompt) {
                    if (activeSid != lastTrackedSid) {
                        lastTrackedSid = activeSid
                        lastConvSig = ""
                    }
                    val convSig = runCatching { runtime.getConversationSyncSignature(activeSid) }.getOrDefault("")
                    if (convSig.isNotBlank() && convSig != lastConvSig) {
                        lastConvSig = convSig
                        syncActiveConversationFromDisk(activeWs, activeSid)
                    }
                }
                delay(1_000L)
            }
        }
    }

    suspend fun refresh(force: Boolean) {
        withContext(Dispatchers.IO) {
            val convs = runCatching { runtime.listConversations() }.getOrNull()
            if (convs != null) {
                _uiState.update { it.copy(conversations = convs) }
            }
            val ui = _uiState.value
            val sid = ui.activeSessionId.orEmpty()
            if (ui.activeProvider == ActiveProvider.AGY && force && sid.isNotBlank() && ui.activeWorkspace.isNotBlank() && !ui.isSendingPrompt) {
                syncActiveConversationFromDisk(ui.activeWorkspace, sid)
            }
        }
    }

    private suspend fun syncActiveConversationFromDisk(workspacePath: String, sessionId: String) {
        val history = runCatching { runtime.remoteHistory(sessionId) }.getOrDefault(emptyList())
        if (history.isEmpty()) return
        withContext(Dispatchers.Main) {
            workspaces.update(workspacePath) { snap ->
                if (snap.isSendingPrompt || snap.sessionId != sessionId || snap.historyOffset > 0 ||
                    snap.messages.size > history.size || areMessageListsEquivalent(snap.messages, history)) snap
                else snap.copy(messages = history, historyOffset = 0)
            }
        }
    }

    private fun areMessageListsEquivalent(a: List<ChatMessage>, b: List<ChatMessage>): Boolean {
        if (a.size != b.size) return false
        for (i in a.indices) {
            val x = a[i]
            val y = b[i]
            if (x.role != y.role || x.text != y.text || x.thinkingText != y.thinkingText || x.tools.size != y.tools.size) {
                return false
            }
        }
        return true
    }
}
