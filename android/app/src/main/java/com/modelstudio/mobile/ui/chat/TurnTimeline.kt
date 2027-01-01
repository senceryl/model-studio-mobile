package com.modelstudio.mobile.ui.chat

import com.modelstudio.mobile.data.ActivityLog
import com.modelstudio.mobile.data.ActivityStep
import com.modelstudio.mobile.data.ChatMessage
import com.modelstudio.mobile.data.StepKind
import com.modelstudio.mobile.data.ToolActivityItem

/** Display-only join. Details stay in the tool record rather than being copied into each event. */
internal data class TimelineRow(
    val step: ActivityStep,
    val occurrence: Int,
    val tool: ToolActivityItem?,
)

internal class TurnTimeline(val rows: List<TimelineRow>) {
    val running = rows.lastOrNull { it.step.status == "running" }?.step
    val failures = rows.count { it.step.status == "failed" }
    private val lastProblem = rows.lastOrNull { it.step.status != "completed" }?.step
    val status = when {
        running != null -> "running"
        failures > 0 -> "failed"
        else -> lastProblem?.status ?: "completed"
    }
    private val start = rows.map { it.step.startedAtMs }.filter { it > 0 }.minOrNull()
    private val duration = rows.maxOfOrNull { row ->
        val step = row.step
        val offset = if (start != null && step.startedAtMs > start) step.startedAtMs - start else 0L
        offset + step.durationMs.coerceIn(0L, Long.MAX_VALUE - offset)
    } ?: 0L

    // Concurrent calls share wall time. Summing their durations would count it twice.
    fun elapsedMs(now: Long): Long = if (running != null && start != null && now > start)
        maxOf(duration, now - start) else duration
}

internal fun ChatMessage.turnTimeline(): TurnTimeline {
    val byId = tools.associateBy { it.id }
    val linked = steps.mapNotNullTo(mutableSetOf()) { it.toolId.takeIf(String::isNotEmpty) }
    val occurrences = mutableMapOf<String, Int>()
    val rows = mutableListOf<TimelineRow>()
    fun append(step: ActivityStep, tool: ToolActivityItem? = null) {
        val occurrence = occurrences[step.id] ?: 0
        occurrences[step.id] = occurrence + 1
        val status = ActivityLog.status(step.status)
        val resolved = if (status == "running" && !isStreaming && !isThinkingActive) "interrupted" else status
        rows.add(TimelineRow(if (step.status == resolved) step else step.copy(status = resolved), occurrence, tool))
    }

    // Some older archives have only a timer and unstructured text. Do not promote that
    // text to a public summary. Only explicit step summaries are eligible for display.
    if (steps.isEmpty() && (isThinkingActive || thinkingDurationMs > 0 || thinkingText.isNotBlank())) {
        append(ActivityStep("legacy-thinking", StepKind.THINKING,
            status = if (isThinkingActive) "running" else "completed",
            startedAtMs = thinkingStartedAtMs, durationMs = thinkingDurationMs))
    }
    // When the event window rolls over an older tool may outlive its step.
    // Place it before the next surviving call, preserving the tool record order.
    val unpaired = byId.values.iterator()
    fun appendOlderTools(until: String?) {
        while (unpaired.hasNext()) {
            val tool = unpaired.next()
            if (tool.id == until) return
            if (tool.id in linked) continue
            val helper = tool.id.startsWith("team-sub-") || tool.title.startsWith("Alt Ajan")
            append(ActivityStep("legacy-tool:${tool.id}", if (helper) StepKind.AGENT else StepKind.TOOL,
                title = ActivityLog.visible(tool.title, 180), status = tool.status, toolId = tool.id), tool)
        }
    }
    for (step in steps) {
        val tool = if (step.toolId.isNotEmpty()) byId[step.toolId] else null
        if (tool != null) appendOlderTools(tool.id)
        append(step, tool)
    }
    appendOlderTools(null)
    return TurnTimeline(rows)
}

/** Keep public updates between the calls they describe. Never parse a tool result as Markdown. */
internal data class FeedSection(val update: String, val calls: TurnTimeline)

internal fun TurnTimeline.sections(): List<FeedSection> {
    val sections = mutableListOf<FeedSection>()
    var lines = mutableListOf<TimelineRow>()
    var update = ""
    fun flush() {
        if (lines.isNotEmpty() || update.isNotBlank()) sections.add(FeedSection(update, TurnTimeline(lines)))
        lines = mutableListOf()
        update = ""
    }
    for (row in rows) {
        val step = row.step
        if (step.kind == StepKind.THINKING && step.summary.isNotBlank()) {
            flush()
            update = ActivityLog.visible(step.summary).trim()
            if (step.status != "completed") lines.add(row.copy(step = step.copy(summary = "")))
        } else if (step.status != "completed" || step.kind !in setOf(StepKind.PREPARING, StepKind.WRITING, StepKind.THINKING)) {
            lines.add(row)
        }
    }
    flush()
    return sections
}
