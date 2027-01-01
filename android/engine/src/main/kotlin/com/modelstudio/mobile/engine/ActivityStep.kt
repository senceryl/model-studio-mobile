package com.modelstudio.mobile.data

import kotlinx.serialization.Serializable

@Serializable
enum class StepKind { PREPARING, THINKING, TOOL, AGENT, WRITING, WAITING }

/** A public progress event. IDs are local to one assistant message. */
@Serializable
data class ActivityStep(
    val id: String,
    val kind: StepKind,
    val title: String = "",
    val status: String = "running",
    val startedAtMs: Long = 0,
    val durationMs: Long = 0,
    val summary: String = "",
    val toolId: String = "",
) {
    fun finish(now: Long, outcome: String): ActivityStep {
        if (status != "running") return this
        val elapsed = if (startedAtMs > 0) (now - startedAtMs).coerceAtLeast(0L) else 0L
        return copy(status = outcome, durationMs = maxOf(durationMs, elapsed))
    }
}

object ActivityLog {
    const val MAX_STEPS = 128
    const val MAX_SUMMARY = 4096
    private val secret = Regex(
        """(?i)(?:\b(?:bearer|basic)\s+|(?:api[-_]?key|access[-_]?token|password|secret|authorization|cookie)["']?\s*[:=]\s*|(?:sk-|ghp_|github_pat_|glpat-|xox[baprs]-|ya29\.|AIza|AKIA)[\w.-]{5,})[^\n\r]*"""
    )
    private val pem = Regex("""(?s)-----BEGIN [^\r\n-]*PRIVATE KEY-----.*?(?:-----END [^\r\n-]*PRIVATE KEY-----|$)""")

    fun visible(text: String, limit: Int = MAX_SUMMARY): String {
        val part = text.take(limit).replace('\u0000', ' ')
        val safe = secret.replace(pem.replace(part, "[…]"), "[…]")
        return if (text.length > limit) safe.take(limit - 1) + "…" else safe.take(limit)
    }

    fun status(value: String): String = when (value.lowercase()) {
        "completed", "complete", "done", "ok", "success", "succeeded" -> "completed"
        "cancelled", "canceled", "aborted" -> "cancelled"
        "error", "failed", "failure", "denied" -> "failed"
        "interrupted" -> "interrupted"
        else -> "running"
    }

    private fun List<ActivityStep>.addStep(step: ActivityStep): List<ActivityStep> {
        if (size < MAX_STEPS) return this + step
        val victim = indexOfFirst { it.status != "running" }.coerceAtLeast(0)
        return toMutableList().apply { removeAt(victim); add(step) }
    }

    private fun ActivityStep.phase() = kind == StepKind.PREPARING ||
        kind == StepKind.THINKING || kind == StepKind.WRITING

    private fun List<ActivityStep>.endPhase(now: Long): List<ActivityStep> {
        val i = indexOfLast { it.phase() && it.status == "running" }
        return if (i < 0) this else toMutableList().apply { set(i, get(i).finish(now, "completed")) }
    }

    /** A text delta extends one contiguous phase. Only explicitly public summaries go here. */
    fun phase(steps: List<ActivityStep>, kind: StepKind, now: Long, delta: String = "", title: String = ""): List<ActivityStep> {
        val i = steps.indexOfLast { it.phase() && it.status == "running" }
        val old = steps.getOrNull(i)
        if (old != null && old.kind == kind && old.title == title) {
            if (delta.isEmpty() || old.summary.length >= MAX_SUMMARY) return steps
            val summary = visible(old.summary + delta.take(MAX_SUMMARY + 1))
            return steps.toMutableList().apply { set(i, old.copy(summary = summary)) }
        }
        val next = steps.endPhase(now)
        return next.addStep(ActivityStep("phase:$now:${steps.size}:${kind.name}", kind,
            title = visible(title, 180), startedAtMs = now, summary = visible(delta)))
    }

    /** Independent calls can overlap. An old 'running' event may never reopen a finished call. */
    fun call(steps: List<ActivityStep>, kind: StepKind, id: String, title: String,
             state: String, now: Long, summary: String = "", toolId: String = ""): List<ActivityStep> {
        val key = "call:$id"
        val index = steps.indexOfLast { it.id == key }
        val prior = steps.getOrNull(index)
        val outcome = status(state)
        if (prior != null && prior.status != "running" && prior.status != outcome) return steps
        val item = (prior ?: ActivityStep(key, kind, startedAtMs = now)).copy(
            title = if (title.isBlank()) prior?.title.orEmpty() else visible(title, 180),
            summary = if (summary.isBlank()) prior?.summary.orEmpty() else visible(summary),
            toolId = toolId.ifBlank { prior?.toolId.orEmpty() },
            kind = if (prior?.kind == StepKind.AGENT) StepKind.AGENT else kind,
        )
        val updated = if (outcome == "running") item else item.finish(now, outcome)
        if (index < 0) return steps.endPhase(now).addStep(updated)
        if (updated == prior) return steps
        return steps.toMutableList().apply { set(index, updated) }
    }
}
