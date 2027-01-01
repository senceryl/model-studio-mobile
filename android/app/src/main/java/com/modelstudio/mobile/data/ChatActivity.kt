package com.modelstudio.mobile.data

import java.util.Base64

/** System notices (git, permissions, etc.) can be inserted behind an active reply. */
internal fun List<ChatMessage>.replyIndex(): Int {
    val i = indexOfLast { it.role == "assistant" || it.role == "user" }
    return if (i >= 0 && get(i).role == "assistant") i else -1
}

internal fun List<ChatMessage>.beforeCurrentPrompt(): List<ChatMessage> {
    val i = indexOfLast { it.role == "user" }
    return if (i < 0) emptyList() else take(i)
}

internal fun List<ChatMessage>.currentReply(): ChatMessage? = getOrNull(replyIndex())

internal fun List<ChatMessage>.updateReply(transform: (ChatMessage) -> ChatMessage): List<ChatMessage> {
    val index = replyIndex()
    if (index < 0) return this
    val next = transform(get(index))
    return if (next === get(index)) this else toMutableList().apply { set(index, next) }
}

internal fun ChatMessage.progress(next: List<ActivityStep>): ChatMessage {
    val thinking = next.lastOrNull { it.kind == StepKind.THINKING && it.status == "running" }
    return copy(steps = next, isStreaming = true, isThinkingActive = thinking != null,
        thinkingStartedAtMs = thinking?.startedAtMs ?: 0L,
        thinkingDurationMs = next.sumOf { if (it.kind == StepKind.THINKING) it.durationMs else 0L })
}

internal fun ChatMessage.recordTool(
    item: ToolActivityItem, now: Long, worker: Boolean = false
): ChatMessage {
    val i = tools.indexOfLast { it.id == item.id }
    val old = tools.getOrNull(i)
    val status = ActivityLog.status(item.status.ifBlank { old?.status.orEmpty() })
    if (old != null && old.status != "running" && old.status != status) return this
    val value = item.copy(
        title = ActivityLog.visible(item.title.ifBlank { old?.title.orEmpty() }, 180),
        detail = ActivityLog.visible(item.detail.ifBlank { old?.detail.orEmpty() }, if (worker) 65536 else 8192),
        status = status,
    )
    val kind = if (worker) StepKind.AGENT else StepKind.TOOL
    val next = ActivityLog.call(steps, kind, "tool:${item.id}", value.title, status, now, toolId = item.id)
    val retained = if (i >= 0) tools.toMutableList().apply { set(i, value) } else tools + value
    val bounded = if (retained.size <= ActivityLog.MAX_STEPS) retained else {
        val ids = next.mapTo(mutableSetOf()) { it.toolId }
        retained.filter { it.id in ids }.takeLast(ActivityLog.MAX_STEPS)
    }
    return progress(next).copy(tools = bounded)
}

internal fun ChatMessage.finishActivity(now: Long, outcome: String): ChatMessage {
    val closed = steps.map { it.finish(now, outcome) }
    val duration = when {
        closed.isNotEmpty() -> closed.sumOf { if (it.kind == StepKind.THINKING) it.durationMs else 0L }
        isThinkingActive && thinkingStartedAtMs > 0 -> maxOf(thinkingDurationMs, now - thinkingStartedAtMs)
        else -> thinkingDurationMs
    }
    return copy(steps = closed, turnOutcome = outcome, isThinkingActive = false, isStreaming = false, thinkingDurationMs = duration,
        tools = tools.map { if (it.status == "running") it.copy(status = outcome) else it })
}

// Legacy raw thought fields must never enter the new journal. Only public summaries
// and the actions displayed in the timeline are retained, with bounded payloads.
internal fun ChatMessage.forStorage() = copy(
    thinkingText = "",
    steps = steps.takeLast(ActivityLog.MAX_STEPS).map {
        it.copy(title = ActivityLog.visible(it.title, 180), summary = ActivityLog.visible(it.summary))
    },
    tools = tools.takeLast(ActivityLog.MAX_STEPS).map {
        it.copy(title = ActivityLog.visible(it.title, 180), detail = ActivityLog.visible(it.detail, if (it.id.startsWith("team-sub-")) 65536 else 8192))
    },
)

internal fun ChatMessage.afterRestore() = forStorage().let {
    if (it.isStreaming || it.isThinkingActive || it.steps.any { step -> step.status == "running" } ||
        it.tools.any { tool -> tool.status == "running" }) it.finishActivity(0L, "interrupted") else it
}.copy(
    images = images.map { it.copy(previewBytes = Base64.getDecoder().decode(it.base64Data)) }
)

// Older CLIs do not label commentary. A completed writing phase before a tool
// can otherwise disappear when a new item replaces the reply with the final text.
internal fun ChatMessage.writeChunk(chunk: String, replace: Boolean, now: Long): ChatMessage {
    var next = steps
    if (replace && text.isNotBlank() && !chunk.contains(text) && !text.trimStart().startsWith("{")) {
        val index = steps.indexOfLast { it.kind == StepKind.WRITING }
        if (index >= 0 && steps[index].status == "completed" &&
            steps.drop(index + 1).any { it.kind == StepKind.TOOL || it.kind == StepKind.AGENT }) {
            next = steps.toMutableList().apply {
                set(index, get(index).copy(kind = StepKind.THINKING, summary = ActivityLog.visible(text)))
            }
        }
    }
    return progress(ActivityLog.phase(next, StepKind.WRITING, now)).copy(text = if (replace) chunk else text + chunk)
}
