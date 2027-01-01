package com.modelstudio.mobile.viewmodel

import com.modelstudio.mobile.data.*
import com.modelstudio.mobile.runtime.StudioRuntime
import com.modelstudio.mobile.uiText
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class LibraryActions(
    private val scope: CoroutineScope, private val _uiState: MutableStateFlow<IdeUiState>,
    private val runtime: StudioRuntime, private val refresh: () -> Unit,
) {
    private val mcpMutex = Mutex()

    private fun changeMcp(message: String, edit: () -> List<McpServerItem>) {
        scope.launch {
            mcpMutex.withLock {
                try {
                    val servers = withContext(Dispatchers.IO) { edit() }
                    _uiState.update { state ->
                        state.copy(
                            customizations = state.customizations.copy(mcpServers = servers),
                            statusBanner = message + if (runtime.agy.isAcpProcessAlive()) uiText(" Uygulamak için motoru yeniden başlatın.") else "",
                        )
                    }
                } catch (err: Exception) {
                    if (err is kotlinx.coroutines.CancellationException) throw err
                    _uiState.update { it.copy(errorMessage = err.message ?: uiText("MCP kaydedilemedi.")) }
                }
            }
        }
    }

    fun setMcpServerEnabled(name: String, enabled: Boolean) =
        changeMcp(uiText("MCP ayarı kaydedildi: {0}.", name)) { runtime.setMcpServerEnabled(name, enabled) }

    fun saveMcpServer(item: McpServerItem) =
        changeMcp(uiText("MCP kaydedildi: {0}.", item.name.trim())) { runtime.upsertMcpServer(item) }

    fun deleteMcpServer(name: String) =
        changeMcp(uiText("MCP silindi: {0}.", name)) { runtime.deleteMcpServer(name) }

    fun importMcpConfigJson(rawJson: String) =
        changeMcp(uiText("MCP yapılandırması içe aktarıldı.")) { runtime.importMcpConfigJson(rawJson).getOrThrow() }

    fun renameConversation(conversationId: String, newTitle: String) {
        scope.launch {
            val updated = withContext(Dispatchers.IO) { runtime.renameConversation(conversationId, newTitle) }
            _uiState.update { s ->
                s.copy(
                    workspaceContextStore = updated,
                    activeSessionTitle = if (s.activeSessionId == conversationId) newTitle.trim() else s.activeSessionTitle,
                    statusBanner = uiText("Sohbet başlığı güncellendi."),
                )
            }
            refresh()
        }
    }

    fun togglePinConversation(conversationId: String) {
        scope.launch {
            val updated = withContext(Dispatchers.IO) { runtime.togglePinConversation(conversationId) }
            _uiState.update { it.copy(workspaceContextStore = updated) }
            refresh()
        }
    }

    fun toggleStarConversation(conversationId: String) {
        scope.launch {
            val updated = withContext(Dispatchers.IO) { runtime.toggleStarConversation(conversationId) }
            _uiState.update { it.copy(workspaceContextStore = updated) }
            refresh()
        }
    }

    fun toggleArchiveConversation(conversationId: String) {
        scope.launch {
            val updated = withContext(Dispatchers.IO) { runtime.toggleArchiveConversation(conversationId) }
            _uiState.update { it.copy(workspaceContextStore = updated) }
            refresh()
        }
    }

    fun exportCurrentConversation() {
        val source = _uiState.value
        if (source.messages.isEmpty()) {
            _uiState.update { it.copy(statusBanner = uiText("Dışa aktarılacak mesaj yok.")) }
            return
        }
        scope.launch {
            val ws = source.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath }
            val title = source.activeSessionTitle.ifBlank { "sohbet" }
            val outFile = try {
                withContext(Dispatchers.IO) {
                    val msgs = source.withHistoryPrefix(source.messages, runtime.conversations::load)
                    runtime.exportConversationMarkdown(msgs, title, ws)
                }
            } catch (e: CancellationException) { throw e } catch (_: Exception) {
                _uiState.update { it.copy(errorMessage = uiText("Sohbet dışa aktarılamadı.")) }
                return@launch
            }
            _uiState.update { it.copy(statusBanner = uiText("Sohbet dışa aktarıldı: {0}", outFile.name)) }
            refresh()
        }
    }
}
