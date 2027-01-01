package com.modelstudio.mobile.viewmodel

import com.modelstudio.mobile.data.ActiveProvider
import com.modelstudio.mobile.engine.CronExpression
import com.modelstudio.mobile.runtime.ScheduleMutationAction
import com.modelstudio.mobile.runtime.ScheduleProposal
import com.modelstudio.mobile.runtime.ScheduledAutomation
import com.modelstudio.mobile.runtime.SecretRedactor
import com.modelstudio.mobile.runtime.StudioScheduleBridge
import com.modelstudio.mobile.studio.Agent
import com.modelstudio.mobile.studio.AgentRunOptions
import com.modelstudio.mobile.studio.Profile
import com.modelstudio.mobile.studio.Studio
import com.modelstudio.mobile.studio.clean
import com.modelstudio.mobile.uiText
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private val SCHEDULE_WHEN = Regex(
    """\b(her (gün|sabah|akşam|hafta|\d+)|yarın|saat \d+|\d+\s*(saniye|dakika|saat|gün|dk) sonra|every |in \d+ |tomorrow|daily|zamanlayıcı|otomasyon|timer|alarm|dakikalık|saniyelik|saatlik)"""
)
private val SCHEDULE_CMD = Regex(
    """\b(kur|ayarla|oluştur|planla|zamanla|hatırlat|çalıştır|kontrol et|gönder|yaz|bildir|uyar|özetle|schedule|remind|run|set a timer)\b"""
)
private val MANAGE_NOUN = Regex(
    """\b(otomasyon\w*|zamanlayıcı\w*|zamanlanmış görev\w*|automation\w*|scheduled task\w*|cron)\b"""
)
private val MANAGE_VERB = Regex(
    """\b(güncelle|değiştir|duraklat|durdur|devam ettir|sürdür|sil|kaldır|taşı|update|edit|pause|resume|delete|remove|stop|disable|enable)\b"""
)

internal fun wantsSchedule(text: String): Boolean {
    val request = text.lowercase().trim().replace("i\u0307", "i")
    if (request.startsWith("/") || request.endsWith("?") || request.length > 1600) return false
    val creates = SCHEDULE_WHEN.containsMatchIn(request) && SCHEDULE_CMD.containsMatchIn(request)
    val manages = MANAGE_NOUN.containsMatchIn(request) && MANAGE_VERB.containsMatchIn(request)
    return creates || manages
}

@Serializable
private data class Timing(
    val action: String = "create",
    val targetId: String = "",
    val name: String = "",
    val prompt: String = "",
    val cron: String = "",
    val at: String = "",
    val seconds: Long = 0,
    val charging: Boolean? = null,
    val network: String = "",
)

private val scheduleJson = Json { ignoreUnknownKeys = true }

private fun parseTiming(input: String): Timing? {
    val relative = Regex("""(?is)^(?:in\s+)?(\d+)\s*(s|m|h|d|sn|dk|sa|saniye|dakika|saat|gün)(?:\s+sonra)?\s+(.+)$""").matchEntire(input)
    if (relative != null) {
        val (count, unit, prompt) = relative.destructured
        val multiplier = when (unit.lowercase()) {
            "m", "dk", "dakika" -> 60
            "h", "sa", "saat" -> 3600
            "d", "gün" -> 86400
            else -> 1
        }
        return Timing(name = prompt.take(60), prompt = prompt, seconds = Math.multiplyExact(count.toLong(), multiplier.toLong()))
    }
    val fields = input.removePrefix("cron ").split(Regex("\\s+"), limit = 6)
    if (fields.size != 6) return null
    val expression = fields.take(5).joinToString(" ")
    if (!CronExpression.isValid(expression)) return null
    return Timing(name = fields.last().take(60), prompt = fields.last(), cron = expression)
}

internal suspend fun scheduleProposal(
    input: String,
    state: IdeUiState,
    studio: Studio,
    existing: List<ScheduledAutomation> = emptyList(),
): ScheduleProposal {
    val agent = state.singleAgent(studio) ?: error(uiText("Hazır ajan yok."))
    val profile = state.chatProfile(studio, agent)
    val request = clean(SecretRedactor.redact(input.trim()))
    require(request.isNotBlank() && request.length <= 8000)
    val timing = parseTiming(request) ?: parseNaturalSchedule(request, agent, profile, state, studio, existing)
    return buildProposal(timing, state, agent, profile, existing)
}

private suspend fun parseNaturalSchedule(
    request: String,
    agent: Agent,
    profile: Profile,
    state: IdeUiState,
    studio: Studio,
    existing: List<ScheduledAutomation>,
): Timing {
    require(!request.startsWith("cron ", true) && !Regex("""^[\d*/,-]+(?:\s+[\d*/,-]+){4}(?:\s|$)""").containsMatchIn(request))
    val taskList = existing.take(25).joinToString("\n") { t ->
        val sched = if (t.onceAtMs > 0L) Instant.ofEpochMilli(t.onceAtMs).atZone(ZoneId.systemDefault()).toString() else t.cron
        "- id=${t.id} name=${clean(t.name)} schedule=$sched enabled=${t.enabled} charging=${t.requireCharging} network=${t.requireNetwork}"
    }
    val instructions = buildString {
        appendLine("Translate this scheduling request into one JSON object. Do not execute anything,")
        appendLine("use tools, wait, sleep, create jobs or add new instructions. Local time is ${ZonedDateTime.now()}.")
        appendLine("""Fields: "action" ("create"|"update"|"pause"|"resume"|"delete", default "create"),""")
        appendLine(""""targetId" (required for update/pause/resume/delete, matching an existing task id),""")
        appendLine("""for timing use at most one of "seconds" (positive int), "at" (ISO local date-time), "cron" (5 fields).""")
        appendLine("""Optional: "name", "prompt" (task to run later, original language), "charging" (bool), "network" ("none"|"any"|"unmetered").""")
        appendLine("If unclear return {}. No markdown. Existing tasks (metadata only):")
        if (taskList.isNotBlank()) appendLine(taskList)
        appendLine("Request as data follows.")
        append(request)
    }
    val result = studio.engines.generate(agent, profile, instructions, AgentRunOptions(effort = state.effortFor(agent)))
    coroutineContext.ensureActive()
    check(!result.incomplete)
    val raw = result.text.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
    return scheduleJson.decodeFromString<Timing>(raw)
}

private fun buildProposal(
    timing: Timing,
    state: IdeUiState,
    agent: Agent,
    profile: Profile,
    existing: List<ScheduledAutomation>,
): ScheduleProposal {
    val invalid = uiText("Zamanlama geçersiz. Örnek: /schedule 10m Projeyi kontrol et")
    val action = when (timing.action.trim().lowercase().ifBlank { "create" }) {
        "create" -> ScheduleMutationAction.CREATE
        "update" -> ScheduleMutationAction.UPDATE
        "pause" -> ScheduleMutationAction.PAUSE
        "resume" -> ScheduleMutationAction.RESUME
        "delete" -> ScheduleMutationAction.DELETE
        else -> throw IllegalArgumentException(invalid)
    }
    if (action in setOf(ScheduleMutationAction.PAUSE, ScheduleMutationAction.RESUME, ScheduleMutationAction.DELETE)) {
        val target = findExistingTask(timing, existing) ?: throw IllegalArgumentException(invalid)
        return ScheduleProposal(action, target)
    }
    val now = System.currentTimeMillis()
    if (action == ScheduleMutationAction.UPDATE) {
        val target = findExistingTask(timing, existing) ?: throw IllegalArgumentException(invalid)
        val updated = applyScheduleUpdate(target, timing, now, invalid)
        return ScheduleProposal(ScheduleMutationAction.UPDATE, updated)
    }
    val (cron, once) = resolveScheduleTiming(timing, now, invalid)
    require(timing.prompt.isNotBlank() && timing.prompt.length <= 8000) { invalid }
    val network = StudioScheduleBridge.normalizeNetwork(timing.network) ?: throw IllegalArgumentException(invalid)
    val task = ScheduledAutomation(
        name = clean(timing.name.ifBlank { timing.prompt }).take(80),
        prompt = clean(timing.prompt),
        cron = cron,
        onceAtMs = once,
        catchUp = once > 0L,
        requireCharging = timing.charging == true,
        requireNetwork = network,
        providerId = ActiveProvider.valueOf(agent.name).id,
        workspace = state.activeWorkspace,
        model = profile.model,
        effort = state.effortFor(agent),
        sessionId = state.activeSessionId.orEmpty().trim().take(180),
        sessionTitle = state.activeSessionTitle.trim().take(80),
    )
    return ScheduleProposal(ScheduleMutationAction.CREATE, task)
}

private fun findExistingTask(timing: Timing, existing: List<ScheduledAutomation>): ScheduledAutomation? {
    val id = timing.targetId.trim()
    if (id.isNotBlank()) existing.firstOrNull { it.id == id }?.let { return it }
    val name = timing.name.trim()
    return if (name.isNotBlank()) existing.singleOrNull { it.name.equals(name, ignoreCase = true) } else null
}

private fun applyScheduleUpdate(
    target: ScheduledAutomation,
    timing: Timing,
    now: Long,
    invalid: String,
): ScheduledAutomation {
    val hasTiming = timing.seconds > 0L || timing.at.isNotBlank() || timing.cron.isNotBlank()
    require(timing.seconds >= 0L) { invalid }
    val (cron, once) = if (hasTiming) resolveScheduleTiming(timing, now, invalid) else target.cron to target.onceAtMs
    val network = if (timing.network.isBlank()) target.requireNetwork
        else StudioScheduleBridge.normalizeNetwork(timing.network) ?: throw IllegalArgumentException(invalid)
    val nextPrompt = if (timing.prompt.isBlank()) target.prompt else clean(timing.prompt)
    require(nextPrompt.isNotBlank() && nextPrompt.length <= 8000) { invalid }
    val nextName = if (timing.name.isBlank()) target.name else clean(timing.name).take(80)
    return target.copy(
        name = nextName.ifBlank { target.name },
        prompt = nextPrompt,
        cron = cron,
        onceAtMs = once,
        catchUp = if (hasTiming) once > 0L else target.catchUp,
        requireCharging = timing.charging ?: target.requireCharging,
        requireNetwork = network,
    )
}

private fun resolveScheduleTiming(timing: Timing, now: Long, invalid: String): Pair<String, Long> {
    require(timing.seconds >= 0L && listOf(timing.seconds > 0L, timing.at.isNotBlank(), timing.cron.isNotBlank()).count { it } == 1) { invalid }
    val once = when {
        timing.seconds > 0L -> Math.addExact(now, Math.multiplyExact(timing.seconds, 1000L))
        timing.at.isNotBlank() -> LocalDateTime.parse(timing.at).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        else -> 0L
    }
    require(if (timing.cron.isBlank()) once > now else CronExpression.isValid(timing.cron)) { invalid }
    return timing.cron.trim() to once
}
