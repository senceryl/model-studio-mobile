package com.modelstudio.mobile.viewmodel

import com.modelstudio.mobile.uiText
import com.modelstudio.mobile.data.*
import com.modelstudio.mobile.runtime.*
import java.util.UUID

internal class ConversationTranscript(
    private val workspaces: WorkspaceStore,
    private val agentOfficeEngine: AgentOfficeEngine,
) {
    private fun append(ws: String, now: Long, activity: String, transform: (ChatMessage) -> ChatMessage) {
        workspaces.update(ws) { snap ->
            val messages = if (snap.messages.replyIndex() < 0) {
                snap.messages + transform(ChatMessage(id = UUID.randomUUID().toString(), role = "assistant"))
            } else snap.messages.updateReply(transform)
            snap.copy(messages = messages, lastAgentActivityMs = now, currentActivityLabel = activity)
        }
    }

    fun appendThinkingChunk(workspacePath: String, chunk: String, now: Long, model: String? = null) {
        val label = uiText("Düşünüyor...")
        append(workspacePath, now, label) { last ->
            last.progress(ActivityLog.phase(last.steps, StepKind.THINKING, now, chunk))
        }
        notifyOffice(workspacePath, label, model)
    }

    fun appendAssistantChunk(workspacePath: String, chunk: String, now: Long, model: String? = null, replace: Boolean = false) {
        val label = uiText("Yanıt yazıyor...")
        append(workspacePath, now, label) { last ->
            last.writeChunk(chunk, replace, now).copy(providerLabel = model ?: last.providerLabel)
        }
        notifyOffice(workspacePath, label, model)
    }

    fun appendAssistantImage(workspacePath: String, image: AttachedImage, now: Long) {
        append(workspacePath, now, uiText("Yanıt yazıyor...")) { last ->
            last.progress(ActivityLog.phase(last.steps, StepKind.WRITING, now)).copy(images = last.images + image)
        }
    }

    fun recordCall(ws: String, kind: StepKind, id: String, title: String, state: String, summary: String = "") {
        val now = System.currentTimeMillis()
        workspaces.update(ws) { snap ->
            if (!snap.isSendingPrompt) snap else snap.copy(
                messages = snap.messages.updateReply { last ->
                    last.progress(ActivityLog.call(last.steps, kind, id, title, state, now, summary))
                },
                lastAgentActivityMs = now,
                currentActivityLabel = if (state == "running") title else snap.currentActivityLabel)
        }
    }

    fun updateProviderActivity(workspacePath: String, label: String, modelLabel: String) {
        val now = System.currentTimeMillis()
        workspaces.update(workspacePath) { it.copy(lastAgentActivityMs = now, currentActivityLabel = label) }
        notifyOffice(workspacePath, label, modelLabel)
    }

    private fun notifyOffice(ws: String, label: String, model: String?) {
        val snap = workspaces[ws] ?: return
        agentOfficeEngine.syncCoordinator(workspacePath = ws, modelLabel = model ?: snap.modelLabel,
            status = AgentDeskStatus.WORKING, activity = label, tokens = snap.sessionTotalTokens)
    }

    fun replaceLastAssistantMessage(
        workspacePath: String, text: String, providerLabel: String, inputTokens: Long = 0, outputTokens: Long = 0,
    ) {
        val now = System.currentTimeMillis()
        workspaces.update(workspacePath) { snap ->
            val base = snap.messages.getOrNull(snap.messages.replyIndex())
                ?: ChatMessage(id = UUID.randomUUID().toString(), role = "assistant")
            val msg = base.copy(text = text, isThinkingActive = false, isStreaming = false, providerLabel = providerLabel)
            val messages = if (snap.messages.replyIndex() < 0) snap.messages + msg else snap.messages.updateReply { msg }
            snap.copy(messages = messages, lastAgentActivityMs = now).withUsage(inputTokens, outputTokens)
        }
    }

    fun applyProviderUsage(workspacePath: String, inTok: Long, outTok: Long, incremental: Boolean = false) {
        workspaces.update(workspacePath) { it.withUsage(inTok, outTok, incremental) }
    }
}

// OpenCode step_finish events are deltas. Final results and other providers report turn totals.
internal fun WorkspaceRuntimeSnapshot.withUsage(input: Long, output: Long, incremental: Boolean = false): WorkspaceRuntimeSnapshot {
    val last = messages.getOrNull(messages.replyIndex()) ?: return this
    if (input <= 0 && output <= 0) return this
    fun merge(old: Long, value: Long) = when {
        value <= 0 -> old
        incremental -> old + value
        else -> value
    }
    val nextInput = merge(last.inputTokens, input)
    val nextOutput = merge(last.outputTokens, output)
    val total = nextInput + nextOutput
    val updated = last.copy(inputTokens = nextInput, outputTokens = nextOutput, totalTokens = total)
    return copy(messages = messages.updateReply { updated },
        sessionTotalTokens = (sessionTotalTokens - last.totalTokens).coerceAtLeast(0) + total)
}

/** ACP can emit a running total and then the same value with the final response.
 * Window occupancy includes cached context and is never charged as spend. */
internal fun WorkspaceRuntimeSnapshot.withReportedUsage(
    input: Long?, output: Long?, total: Long?
): WorkspaceRuntimeSnapshot {
    val last = messages.getOrNull(messages.replyIndex()) ?: return this
    val nextInput = maxOf(input ?: 0L, last.inputTokens)
    val nextOutput = maxOf(output ?: 0L, last.outputTokens)
    val value = maxOf(total ?: 0L, nextInput + nextOutput, last.totalTokens)
    if (value == 0L) return this
    return copy(
        messages = messages.updateReply { last.copy(inputTokens=nextInput,outputTokens=nextOutput,totalTokens=value) },
        sessionTotalTokens = (sessionTotalTokens - last.totalTokens).coerceAtLeast(0) + value,
    )
}
