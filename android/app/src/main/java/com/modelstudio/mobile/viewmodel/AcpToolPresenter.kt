package com.modelstudio.mobile.viewmodel

import com.modelstudio.mobile.uiText
import com.modelstudio.mobile.data.*
import com.modelstudio.mobile.runtime.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.*
import java.util.Collections
import java.util.LinkedHashMap
import java.util.UUID

internal class AcpToolPresenter(
    private val workspaces: WorkspaceStore,
    private val _uiState: MutableStateFlow<IdeUiState>,
    private val agentOfficeEngine: AgentOfficeEngine,
) {
    private val toolMetaByCallId = Collections.synchronizedMap(
        object : LinkedHashMap<Pair<String, String>, Pair<String, JsonObject?>>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<String, String>, Pair<String, JsonObject?>>?): Boolean = size > 256
        }
    )

    fun reset(ws: String) {
        synchronized(toolMetaByCallId) { toolMetaByCallId.keys.removeAll { it.first == ws } }
    }

    fun upsertToolActivity(workspacePath: String, update: JsonObject, now: Long) {
        val callId = update["toolCallId"].asStringOrNull()
            ?: update["id"].asStringOrNull()
            ?: UUID.randomUUID().toString()
        val rawTitle = update["title"].asStringOrNull()
            ?: update["name"].asStringOrNull()
            ?: update["kind"].asStringOrNull()
            ?: ""
        val rawToolName = update["name"].asStringOrNull()
            ?: update["toolName"].asStringOrNull()
            ?: update["kind"].asStringOrNull()
            ?: rawTitle
        val rawInputIncoming = update["rawInput"] as? JsonObject
        val metaKey = workspacePath to callId
        val cachedMeta = toolMetaByCallId[metaKey]
        val toolName = rawToolName.ifBlank { cachedMeta?.first.orEmpty() }
        val rawInputObj = rawInputIncoming ?: cachedMeta?.second
        if (toolName.isNotBlank() || rawInputObj != null) {
            toolMetaByCallId[metaKey] = toolName to rawInputObj
        }
        val rawStatus = update["status"].asStringOrNull()?.lowercase().orEmpty()
        val normalizedStatus = if (rawStatus.isBlank()) "" else ActivityLog.status(rawStatus)
        val detail = ActivityLog.visible(formatToolDetail(update, rawInputObj), 8192)
        val resolvedTitleForOffice = ActivityLog.visible(rawTitle.ifBlank {
            val messages = workspaces.current(workspacePath).messages
            messages.getOrNull(messages.replyIndex())?.tools?.find { it.id == callId }?.title
                ?: uiText("Araç Çalıştırılıyor")
        }, 180)
        val item = ToolActivityItem(callId, resolvedTitleForOffice, normalizedStatus, detail)
        val worker = toolName.lowercase() in setOf("spawn_agent", "subagent", "task", "delegate_task")
        workspaces.update(workspacePath) { snap ->
            snap.copy(
                messages = snap.messages.updateReply { it.recordTool(item, now, worker) },
                lastAgentActivityMs = now,
                currentActivityLabel = uiText("Araç: {0}", resolvedTitleForOffice.take(36)),
            )
        }

        val modelLabel = workspaces[workspacePath]?.modelLabel.orEmpty()
        val tokens = workspaces[workspacePath]?.sessionTotalTokens ?: 0L
        agentOfficeEngine.syncCoordinator(
            workspacePath = workspacePath,
            modelLabel = modelLabel,
            status = AgentDeskStatus.WORKING,
            activity = uiText("Araç: {0}", resolvedTitleForOffice.take(40)),
            tokens = tokens,
        )
        agentOfficeEngine.onToolActivity(
            workspacePath = workspacePath,
            toolName = toolName,
            callId = callId,
            rawInput = rawInputObj,
            title = resolvedTitleForOffice,
            status = normalizedStatus.ifBlank { "running" },
            detail = detail,
            defaultModelLabel = modelLabel,
            tieredModels = _uiState.value.quota.tieredModels,
            allModels = _uiState.value.quota.models,
        )
    }

    private fun formatToolDetail(update: JsonObject, rawInput: JsonObject?): String {
        val parts = mutableListOf<String>()
        if (rawInput != null) {
            rawInput["CommandLine"].asStringOrNull()?.let { parts.add("$ $it") }
            rawInput["command"].asStringOrNull()?.let { parts.add("$ $it") }
            rawInput["Path"].asStringOrNull()?.let { parts.add(uiText("Dosya: {0}", it)) }
            rawInput["path"].asStringOrNull()?.let { parts.add(uiText("Dosya: {0}", it)) }
            rawInput["query"].asStringOrNull()?.let { parts.add(uiText("Arama: {0}", it)) }
        }
        val contentArr = update["content"] as? JsonArray
        contentArr?.forEach { item ->
            val obj = item as? JsonObject ?: return@forEach
            val inner = (obj["content"] as? JsonObject)?.get("text").asStringOrNull()
                ?: obj["text"].asStringOrNull()
            if (!inner.isNullOrBlank()) {
                parts.add(ActivityLog.visible(inner, 8192))
            }
        }
        val rawOut = update["rawOutput"]
        if (rawOut is JsonPrimitive && rawOut.isString && rawOut.content.isNotBlank()) {
            parts.add(ActivityLog.visible(rawOut.content, 8192))
        }
        return parts.joinToString("\n").trim()
    }
}
