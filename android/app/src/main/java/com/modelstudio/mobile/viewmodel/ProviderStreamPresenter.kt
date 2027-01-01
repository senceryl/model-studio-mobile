package com.modelstudio.mobile.viewmodel

import com.modelstudio.mobile.uiText
import com.modelstudio.mobile.data.*
import com.modelstudio.mobile.runtime.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import com.modelstudio.mobile.studio.Agent
import com.modelstudio.mobile.studio.ProviderStreamEvent
import java.util.Collections
import java.util.LinkedHashMap

internal class ProviderStreamPresenter(
    private val workspaces: WorkspaceStore,
    private val _uiState: MutableStateFlow<IdeUiState>,
    private val transcript: ConversationTranscript,
    private val agentOfficeEngine: AgentOfficeEngine,
    private val observed: (Agent, String) -> Unit,
) {
    private data class ToolKey(val ws: String, val agent: Agent, val id: String)
    private val providerSubagentByToolId = Collections.synchronizedMap(
        object : LinkedHashMap<ToolKey, Triple<String, String, String>>(32, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<ToolKey, Triple<String, String, String>>?): Boolean = size > 128
        }
    )

    fun reset(ws: String) {
        synchronized(providerSubagentByToolId) { providerSubagentByToolId.keys.removeAll { it.ws == ws } }
    }

    private fun status(value: String) = when (value) {
        "completed" -> AgentDeskStatus.COMPLETED
        "failed" -> AgentDeskStatus.ERROR
        "cancelled", "interrupted" -> AgentDeskStatus.IDLE
        else -> AgentDeskStatus.WORKING
    }

    fun accept(
        workspacePath: String,
        agent: Agent,
        providerLabel: String,
        event: ProviderStreamEvent,
    ) {
        val now = System.currentTimeMillis()
        when (event) {
            is ProviderStreamEvent.SessionId -> {
                if (agent == Agent.OPENCODE) return // Fresh CLI turn with bounded shared history.
                workspaces.update(workspacePath) { s ->
                    if (agent == Agent.CODEX) s.copy(codexThreadId = event.id)
                    else s.copy(claudeSessionId = event.id)
                }
            }
            is ProviderStreamEvent.ModelObserved -> {
                observed(agent, event.modelId)
            }
            is ProviderStreamEvent.ThinkingDelta -> {
                transcript.appendThinkingChunk(workspacePath, event.text.takeIf { it.isNotBlank() }?.plus("\n").orEmpty(), now, providerLabel)
            }
            is ProviderStreamEvent.TextDelta -> {
                transcript.appendAssistantChunk(workspacePath, event.text, now, providerLabel, event.replace)
            }
            is ProviderStreamEvent.ToolUpdate -> {
                val toolKey = ToolKey(workspacePath, agent, event.id)
                val linkedSubagent = providerSubagentByToolId[toolKey]
                workspaces.update(workspacePath) { snap ->
                    snap.copy(
                        messages = snap.messages.updateReply { last ->
                            val title = event.title.ifBlank { last.tools.find { it.id == event.id }?.title ?: uiText("Araç") }
                            last.recordTool(ToolActivityItem(event.id, title, event.status, event.detail), now,
                                worker = linkedSubagent != null).copy(providerLabel = providerLabel)
                        },
                        lastAgentActivityMs = now,
                        currentActivityLabel = ActivityLog.visible(event.title, 180).ifBlank { snap.currentActivityLabel },
                    )
                }
                val deskStatus = status(event.status)
                agentOfficeEngine.syncCoordinator(
                    workspacePath = workspacePath,
                    modelLabel = providerLabel,
                    status = AgentDeskStatus.WORKING,
                    activity = event.title.ifBlank { uiText("{0} araç çalıştırıyor...", agent.title) },
                    tokens = workspaces[workspacePath]?.sessionTotalTokens ?: 0L,
                )
                if (linkedSubagent != null) {
                    val (deskId, subName, subModel) = linkedSubagent
                    val notice = when (deskStatus) {
                        AgentDeskStatus.COMPLETED -> "[done] ${event.detail.lines().firstOrNull { it.isNotBlank() }?.take(120) ?: uiText("Tamamlandı.")}"
                        AgentDeskStatus.ERROR -> "[error] ${event.detail.lines().firstOrNull { it.isNotBlank() }?.take(120) ?: uiText("Hata oluştu.")}"
                        else -> null
                    }
                    agentOfficeEngine.syncProviderWorker(
                        id = deskId,
                        name = subName,
                        role = uiText("{0} Alt Ajanı", agent.title),
                        modelName = subModel.ifBlank { providerLabel },
                        status = deskStatus,
                        task = if (deskStatus == AgentDeskStatus.WORKING) event.title else "",
                        output = event.detail.ifBlank { event.title },
                        workspacePath = workspacePath,
                        boardNotice = notice,
                    )
                    if (deskStatus != AgentDeskStatus.WORKING) {
                        providerSubagentByToolId.remove(toolKey)
                    }
                }
            }
            is ProviderStreamEvent.SubagentUpdate -> {
                val deskStatus = status(event.status)
                val resolvedModel = event.modelName.ifBlank { providerLabel }
                val linkedId = if (agent == Agent.CODEX) event.id else event.toolCallId.ifBlank { event.id }
                val title = listOf(event.name, event.modelName).filter { it.isNotBlank() }.joinToString(" · ")
                workspaces.update(workspacePath) { snap ->
                    snap.copy(lastAgentActivityMs = now, messages = snap.messages.updateReply { last ->
                        last.recordTool(ToolActivityItem(linkedId, title, event.status, event.detail.ifBlank { event.task }),
                            now, worker = true)
                    })
                }
                if (agent == Agent.CLAUDE && event.toolCallId.isNotBlank()) {
                    providerSubagentByToolId[ToolKey(workspacePath, agent, event.toolCallId)] = Triple(event.id, event.name, resolvedModel)
                }
                val boardNotice = when (deskStatus) {
                    AgentDeskStatus.WORKING -> uiText("@{0} başlatıldı: {1}", event.name, event.task.take(120))
                    AgentDeskStatus.COMPLETED -> "[done] ${event.detail.lines().firstOrNull { it.isNotBlank() }?.take(120) ?: uiText("Tamamlandı.")}"
                    AgentDeskStatus.ERROR -> "[error] ${event.detail.lines().firstOrNull { it.isNotBlank() }?.take(120) ?: uiText("Hata oluştu.")}"
                    AgentDeskStatus.IDLE -> null
                }
                agentOfficeEngine.syncProviderWorker(
                    id = event.id,
                    name = event.name,
                    role = event.role,
                    modelName = resolvedModel,
                    status = deskStatus,
                    task = event.task,
                    output = event.detail.ifBlank { event.task },
                    workspacePath = workspacePath,
                    boardNotice = boardNotice,
                )
            }
            is ProviderStreamEvent.UsageUpdate -> {
                transcript.applyProviderUsage(workspacePath, event.inputTokens, event.outputTokens, incremental = agent == Agent.OPENCODE)
            }
            is ProviderStreamEvent.StatusText -> {
                transcript.updateProviderActivity(workspacePath, event.label, providerLabel)
            }
            is ProviderStreamEvent.Failure -> {
                _uiState.update { if (it.activeWorkspace == workspacePath) it.copy(errorMessage = ActivityLog.visible(event.message)) else it }
            }
        }
    }
}
