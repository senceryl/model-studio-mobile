package com.modelstudio.mobile.viewmodel

import com.modelstudio.mobile.data.AgentDeskStatus
import com.modelstudio.mobile.data.AttachedImage
import com.modelstudio.mobile.data.ChatMessage
import com.modelstudio.mobile.data.StepKind
import com.modelstudio.mobile.data.asLongOrNull
import com.modelstudio.mobile.data.asStringOrNull
import com.modelstudio.mobile.runtime.AgentOfficeEngine
import com.modelstudio.mobile.runtime.AgySessionModes
import com.modelstudio.mobile.uiText
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import java.util.Base64
import java.util.UUID

/**
 * Processes streaming ACP JSON-RPC session notifications into UI state, transcript,
 * tool activity pills, token usage meters, and the isolated `/btw` side-question sheet.
 */
internal class AcpNotificationHandler(
    private val uiState: MutableStateFlow<IdeUiState>,
    private val workspaces: WorkspaceStore,
    private val turns: TurnRegistry,
    private val transcript: ConversationTranscript,
    private val acpTools: AcpToolPresenter,
    private val agentOfficeEngine: AgentOfficeEngine,
    private val btwSessionIdProvider: () -> String?,
) {
    fun handle(params: JsonObject, key: String?) {
        val evSid = params["sessionId"].asStringOrNull()
        val update = (params["update"] as? JsonObject) ?: params
        val updateType = update["sessionUpdate"].asStringOrNull().orEmpty()

        // Route isolated /btw side-question notifications strictly to the btw sheet
        if (!evSid.isNullOrBlank() && evSid == btwSessionIdProvider()) {
            handleBtwNotification(update, updateType)
            return
        }

        if (evSid.isNullOrBlank()) return
        val targetWs = workspaces.resolve(evSid) ?: return
        if (!turns.accepts(targetWs, evSid, key)) return
        val now = System.currentTimeMillis()

        uiState.update { if (!it.acpAlive) it.copy(acpAlive = true) else it }

        when (updateType) {
            // Private model scratchpads are not progress text. Show only an explicit public summary.
            "agent_thought_chunk", "reasoning_summary_delta" -> {
                val content = update["content"] as? JsonObject
                val summary = update["summary"].asStringOrNull() ?: content?.get("summary").asStringOrNull()
                    ?: if (updateType == "reasoning_summary_delta") content?.get("text").asStringOrNull() else null
                transcript.appendThinkingChunk(targetWs, summary.orEmpty(), now)
            }

            "plan" -> handlePlanUpdate(targetWs, update)

            "agent_message_chunk", "agent_message" -> handleAssistantMessage(targetWs, update, now)

            "tool_call", "tool_call_update" -> acpTools.upsertToolActivity(targetWs, update, now)

            "usage_update" -> handleUsageUpdate(targetWs, update, now)

            "session_info_update" -> {
                val rawTitle = update["title"].asStringOrNull().orEmpty()
                val title = com.modelstudio.mobile.runtime.TranscriptCodec.sanitizeConversationTitle(rawTitle)
                if (title.isNotBlank()) {
                    workspaces.update(targetWs) { s ->
                        s.copy(sessionTitle = title, lastAgentActivityMs = now)
                    }
                }
            }

            "current_mode_update" -> {
                val modeId = update["currentModeId"].asStringOrNull()
                    ?: update["modeId"].asStringOrNull()
                if (!modeId.isNullOrBlank()) {
                    workspaces.update(targetWs) { it.copy(lastAgentActivityMs = now, mode = modeId) }
                    uiState.update { ui ->
                        val prior = ui.agySessionModes[evSid] ?: AgySessionModes()
                        ui.copy(
                            selectedMode = if (ui.activeSessionId == evSid) modeId else ui.selectedMode,
                            agySessionModes = ui.agySessionModes + (evSid to prior.copy(current = modeId, rejected = prior.rejected - modeId)),
                        )
                    }
                }
            }

            else -> {
                workspaces.update(targetWs) { it.copy(lastAgentActivityMs = now) }
            }
        }
    }

    private fun handleBtwNotification(update: JsonObject, updateType: String) {
        val contentObj = update["content"] as? JsonObject
        val chunk = contentObj?.get("text").asStringOrNull()
            ?: update["text"].asStringOrNull()
            ?: return
        if (updateType == "agent_message_chunk" || updateType == "agent_message") {
            uiState.update { s ->
                val list = s.btwMessages.toMutableList()
                val last = list.lastOrNull()
                if (last != null && last.role == "assistant" && last.isStreaming) {
                    val nextText = last.text + chunk
                    list[list.lastIndex] = last.copy(text = nextText)
                    s.copy(btwMessages = list, lastBtwAnswer = nextText)
                } else {
                    val nextMsg = ChatMessage(
                        id = UUID.randomUUID().toString(),
                        role = "assistant",
                        text = chunk,
                        isStreaming = true,
                    )
                    s.copy(btwMessages = list + nextMsg, lastBtwAnswer = chunk)
                }
            }
        }
    }

    private fun handlePlanUpdate(targetWs: String, update: JsonObject) {
        val entries = update["entries"] as? JsonArray ?: return
        val summary = entries.take(32).mapNotNull { element ->
            val entry = element as? JsonObject ?: return@mapNotNull null
            val text = entry["content"].asStringOrNull()?.trim()?.takeIf { it.isNotEmpty() }
                ?: return@mapNotNull null
            val marker = when (entry["status"].asStringOrNull()) {
                "completed" -> "✓"
                "in_progress" -> "→"
                else -> "○"
            }
            "$marker ${text.take(240)}"
        }.joinToString("\n")
        if (summary.isNotBlank()) {
            transcript.recordCall(targetWs, StepKind.AGENT, "plan", uiText("Görev planı"), "completed", summary)
        }
    }

    private fun handleAssistantMessage(targetWs: String, update: JsonObject, now: Long) {
        val contentObj = update["content"] as? JsonObject
        val contentType = contentObj?.get("type").asStringOrNull().orEmpty()
        when (contentType) {
            "image" -> {
                val b64 = contentObj?.get("data").asStringOrNull().orEmpty()
                val mime = contentObj?.get("mimeType").asStringOrNull() ?: "image/png"
                if (b64.isNotBlank()) {
                    val bytes = runCatching { Base64.getDecoder().decode(b64) }.getOrNull()
                    if (bytes != null && bytes.isNotEmpty()) {
                        val ext = if (mime.contains("jpeg") || mime.contains("jpg")) "jpg" else "png"
                        val img = AttachedImage(
                            id = UUID.randomUUID().toString(),
                            displayName = "agent_image_${System.currentTimeMillis()}.$ext",
                            mimeType = mime,
                            base64Data = b64,
                            previewBytes = bytes,
                        )
                        transcript.appendAssistantImage(targetWs, img, now)
                    }
                }
            }
            "resource_link", "resource" -> {
                val uri = contentObj?.get("uri").asStringOrNull()
                    ?: (contentObj?.get("resource") as? JsonObject)?.get("uri").asStringOrNull()
                val name = contentObj?.get("name").asStringOrNull()
                    ?: uri?.substringAfterLast('/')
                    ?: "dosya"
                if (!uri.isNullOrBlank()) {
                    transcript.appendAssistantChunk(targetWs, "\n[$name]($uri)\n", now)
                }
            }
            else -> {
                val chunk = contentObj?.get("text").asStringOrNull()
                    ?: update["text"].asStringOrNull()
                    ?: return
                transcript.appendAssistantChunk(targetWs, chunk, now)
            }
        }
    }

    private fun handleUsageUpdate(targetWs: String, update: JsonObject, now: Long) {
        val used = update["used"].asLongOrNull() ?: update["usedTokens"].asLongOrNull()
        val size = update["size"].asLongOrNull() ?: update["contextWindow"].asLongOrNull()
        val usageObj = update["usage"] as? JsonObject
        val inTok = usageObj?.get("inputTokens").asLongOrNull()
            ?: update["inputTokens"].asLongOrNull()
            ?: update["promptTokens"].asLongOrNull()
        val outTok = usageObj?.get("outputTokens").asLongOrNull()
            ?: update["outputTokens"].asLongOrNull()
            ?: update["completionTokens"].asLongOrNull()
        val totTok = usageObj?.get("totalTokens").asLongOrNull()
            ?: update["totalTokens"].asLongOrNull()
            ?: if (inTok != null || outTok != null) (inTok ?: 0L) + (outTok ?: 0L) else null

        if (used != null || size != null || totTok != null) {
            workspaces.update(targetWs) { s ->
                s.withReportedUsage(inTok, outTok, totTok).copy(
                    lastAgentActivityMs = now,
                    contextUsedTokens = used ?: s.contextUsedTokens,
                    contextWindowTokens = size ?: s.contextWindowTokens,
                )
            }
            val snapAfter = workspaces[targetWs]
            if (snapAfter != null) {
                agentOfficeEngine.syncCoordinator(
                    workspacePath = targetWs,
                    modelLabel = uiState.value.selectedModelLabel,
                    status = if (snapAfter.isSendingPrompt) AgentDeskStatus.WORKING else AgentDeskStatus.IDLE,
                    activity = snapAfter.currentActivityLabel.ifBlank { uiText("Yanıt yazıyor...") },
                    tokens = snapAfter.sessionTotalTokens,
                )
            }
        }
    }
}
