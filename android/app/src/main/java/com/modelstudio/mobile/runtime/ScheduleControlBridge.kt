package com.modelstudio.mobile.runtime

import com.modelstudio.mobile.engine.CronExpression
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

enum class ScheduleMutationAction { CREATE, UPDATE, PAUSE, RESUME, DELETE }

data class ScheduleProposal(
    val action: ScheduleMutationAction,
    val task: ScheduledAutomation,
)

data class ScheduleCallContext(
    val cwd: String = "",
)

internal fun resolveScheduleWorkspace(
    cwd: String,
    runningWorkspaces: Collection<String>,
    knownWorkspaces: Collection<String> = emptyList(),
): String? {
    val cleanCwd = cwd.trim().takeIf { it.isNotBlank() } ?: return null
    val targetPath = runCatching { File(cleanCwd).canonicalPath }.getOrElse { cleanCwd }
    fun bestMatch(candidates: Collection<String>): String? = candidates
        .asSequence()
        .filter { it.isNotBlank() }
        .map { ws -> ws to runCatching { File(ws).canonicalPath }.getOrElse { ws } }
        .filter { (_, canon) ->
            targetPath == canon ||
                targetPath.startsWith(if (canon.endsWith(File.separator)) canon else "$canon${File.separator}")
        }
        .maxByOrNull { (_, canon) -> canon.length }
        ?.first
    return bestMatch(runningWorkspaces) ?: bestMatch(knownWorkspaces)
}

interface ScheduleControlBridge {
    suspend fun handle(args: List<String>, context: ScheduleCallContext = ScheduleCallContext()): Pair<Int, String>
}

internal data class ScheduleDefaults(
    val workspace: String,
    val providerId: String,
    val model: String,
    val effort: String,
    val allowedRoots: List<File>,
    val sessionId: String = "",
    val sessionTitle: String = "",
)

/**
 * Validated bridge for `schedule-ctl` CLI calls over [EmbeddedControlServer].
 * Read operations (`list`, `history`) return immediately; mutations validate strictly,
 * redact secrets, bind to the originating chat session by default (unless `--standalone`),
 * and apply directly so agents can schedule work on command or on their own initiative
 * (pass `--preview` to open the in-app confirmation dialog instead).
 */
internal class StudioScheduleBridge(
    private val scheduler: AutomationScheduler,
    private val defaults: (ScheduleCallContext) -> ScheduleDefaults,
    private val propose: (ScheduleProposal) -> Unit,
    private val cancelRun: (String) -> Unit = {},
    private val onApplied: (ScheduleProposal) -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
) : ScheduleControlBridge {
    override suspend fun handle(args: List<String>, context: ScheduleCallContext): Pair<Int, String> {
        val cmd = args.firstOrNull()?.trim()?.lowercase().orEmpty()
        if (cmd.isBlank()) return 1 to USAGE
        scheduler.ensureLoaded()
        return when (cmd) {
            "list" -> 0 to formatList(scheduler.tasks.value)
            "history" -> 0 to formatHistory(scheduler.history.value)
            "create" -> handleCreate(args.drop(1), context)
            "update" -> handleUpdate(args.drop(1))
            "pause" -> handleToggle(args.drop(1), ScheduleMutationAction.PAUSE)
            "resume" -> handleToggle(args.drop(1), ScheduleMutationAction.RESUME)
            "delete" -> handleToggle(args.drop(1), ScheduleMutationAction.DELETE)
            else -> 1 to "Unknown schedule-ctl subcommand: $cmd\n$USAGE"
        }
    }

    private fun handleCreate(args: List<String>, context: ScheduleCallContext): Pair<Int, String> {
        val flags = parseFlags(args)
        val lookupCwd = flags["workspace"]?.trim()?.takeIf { it.isNotBlank() } ?: context.cwd.trim()
        val ctx = defaults(ScheduleCallContext(cwd = lookupCwd))
        val workspace = resolveWorkspace(flags["workspace"] ?: ctx.workspace, ctx.allowedRoots)
            ?: return 1 to "schedule-ctl: invalid or inaccessible workspace\n"
        val provider = (flags["provider"] ?: ctx.providerId).trim().lowercase()
        if (provider !in VALID_PROVIDERS) return 1 to "schedule-ctl: invalid provider '$provider'\n"
        val prompt = SecretRedactor.redact(flags["prompt"].orEmpty().trim())
        if (prompt.isBlank() || prompt.length > 8000) return 1 to "schedule-ctl: --prompt is required (1..8000 chars)\n"
        val timing = resolveTiming(flags) ?: return 1 to "schedule-ctl: specify exactly one valid --cron, --in, or --at\n"
        val network = normalizeNetwork(flags["network"] ?: "none") ?: return 1 to "schedule-ctl: --network must be none|any|unmetered\n"
        val name = SecretRedactor.redact((flags["name"] ?: prompt).trim()).take(80)
        val charging = flags.containsKey("charging") && flags["charging"] != "false"
        val standalone = flags.containsKey("standalone") && flags["standalone"] != "false"
        val boundSessionId = if (standalone) "" else (flags["session"] ?: ctx.sessionId).trim().take(180)
        val boundSessionTitle = if (boundSessionId.isBlank()) "" else SecretRedactor.redact(ctx.sessionTitle.trim()).take(80)
        val task = ScheduledAutomation(
            name = name,
            cron = timing.first,
            onceAtMs = timing.second,
            catchUp = timing.second > 0L,
            workspace = workspace,
            providerId = provider,
            prompt = prompt,
            requireCharging = charging,
            requireNetwork = network,
            model = (flags["model"] ?: ctx.model).trim().take(200),
            effort = (flags["effort"] ?: ctx.effort).trim().take(48),
            sessionId = boundSessionId,
            sessionTitle = boundSessionTitle,
        )
        val proposal = ScheduleProposal(ScheduleMutationAction.CREATE, task)
        if (isPreviewFlag(flags)) {
            propose(proposal)
            return 0 to "PENDING_USER_APPROVAL: create '${task.name}' (${timingLabel(task)}) opened in Model Studio for confirmation.\n"
        }
        val saved = runCatching { scheduler.upsert(task) }.getOrElse { return 1 to "schedule-ctl: ${it.message}\n" }
        onApplied(ScheduleProposal(ScheduleMutationAction.CREATE, saved))
        val scopeLabel = if (saved.sessionId.isNotBlank()) "chat=${saved.sessionId}" else "standalone"
        return 0 to "CREATED: id=${saved.id} name='${saved.name}' schedule=${timingLabel(saved)} $scopeLabel\n"
    }

    private fun handleUpdate(args: List<String>): Pair<Int, String> {
        val id = args.firstOrNull()?.takeIf { !it.startsWith("--") }?.trim().orEmpty()
        if (id.isBlank()) return 1 to "Usage: schedule-ctl update <id> [--name ...] [--cron|--in|--at ...] [--prompt ...] [--charging true|false] [--network none|any|unmetered] [--preview]\n"
        val existing = scheduler.tasks.value.firstOrNull { it.id == id }
            ?: return 1 to "schedule-ctl: task not found: $id\n"
        val flags = parseFlags(args.drop(1))
        val updated = mergeTaskUpdate(existing, flags)
            .getOrElse { return 1 to "${it.message}\n" }
        val proposal = ScheduleProposal(ScheduleMutationAction.UPDATE, updated)
        if (isPreviewFlag(flags)) {
            propose(proposal)
            return 0 to "PENDING_USER_APPROVAL: update '${updated.name}' (${timingLabel(updated)}) opened in Model Studio for confirmation.\n"
        }
        val saved = runCatching { scheduler.upsert(updated) }.getOrElse { return 1 to "schedule-ctl: ${it.message}\n" }
        onApplied(ScheduleProposal(ScheduleMutationAction.UPDATE, saved))
        return 0 to "UPDATED: id=${saved.id} name='${saved.name}' schedule=${timingLabel(saved)}\n"
    }

    private fun mergeTaskUpdate(existing: ScheduledAutomation, flags: Map<String, String>): Result<ScheduledAutomation> = runCatching {
        val (cron, once, hasTiming) = resolveUpdatedTiming(existing, flags)
        val network = resolveUpdatedNetwork(existing.requireNetwork, flags["network"])
        val prompt = resolveUpdatedPrompt(existing.prompt, flags["prompt"])
        val rawName = flags["name"]
        val name = if (rawName == null) existing.name else SecretRedactor.redact(rawName.trim()).take(80).ifBlank { existing.name }
        val rawCharging = flags["charging"]
        val charging = if (rawCharging == null) existing.requireCharging else rawCharging != "false" && rawCharging != "0"
        existing.copy(
            name = name,
            cron = cron,
            onceAtMs = once,
            catchUp = if (hasTiming) once > 0L else existing.catchUp,
            prompt = prompt,
            requireCharging = charging,
            requireNetwork = network,
            model = flags["model"]?.trim()?.take(200) ?: existing.model,
            effort = flags["effort"]?.trim()?.take(48) ?: existing.effort,
        )
    }

    private fun resolveUpdatedTiming(existing: ScheduledAutomation, flags: Map<String, String>): Triple<String, Long, Boolean> {
        val hasTiming = listOf("cron", "in", "at").any(flags::containsKey)
        if (!hasTiming) return Triple(existing.cron, existing.onceAtMs, false)
        val (cron, once) = requireNotNull(resolveTiming(flags)) { "schedule-ctl: invalid schedule timing" }
        return Triple(cron, once, true)
    }

    private fun resolveUpdatedNetwork(current: String, raw: String?): String =
        if (raw == null) current else requireNotNull(normalizeNetwork(raw)) { "schedule-ctl: --network must be none|any|unmetered" }

    private fun resolveUpdatedPrompt(current: String, raw: String?): String {
        val next = if (raw == null) current else SecretRedactor.redact(raw.trim())
        require(next.isNotBlank() && next.length <= 8000) { "schedule-ctl: invalid prompt" }
        return next
    }

    private fun handleToggle(args: List<String>, action: ScheduleMutationAction): Pair<Int, String> {
        val id = args.firstOrNull()?.takeIf { !it.startsWith("--") }?.trim().orEmpty()
        if (id.isBlank()) return 1 to "Usage: schedule-ctl ${action.name.lowercase()} <id> [--preview]\n"
        val existing = scheduler.tasks.value.firstOrNull { it.id == id }
            ?: return 1 to "schedule-ctl: task not found: $id\n"
        val flags = parseFlags(args.drop(1))
        val proposal = ScheduleProposal(action, existing)
        if (isPreviewFlag(flags)) {
            propose(proposal)
            return 0 to "PENDING_USER_APPROVAL: ${action.name.lowercase()} '${existing.name}' ($id) opened in Model Studio for confirmation.\n"
        }
        val err = runCatching {
            when (action) {
                ScheduleMutationAction.PAUSE -> scheduler.setEnabled(existing.id, false)
                ScheduleMutationAction.RESUME -> scheduler.setEnabled(existing.id, true)
                ScheduleMutationAction.DELETE -> {
                    cancelRun(existing.id)
                    scheduler.delete(existing.id)
                }
                else -> Unit
            }
        }.exceptionOrNull()
        if (err != null) return 1 to "schedule-ctl: ${err.message}\n"
        onApplied(proposal)
        val verb = when (action) {
            ScheduleMutationAction.PAUSE -> "PAUSED"
            ScheduleMutationAction.RESUME -> "RESUMED"
            ScheduleMutationAction.DELETE -> "DELETED"
            else -> action.name
        }
        return 0 to "$verb: id=${existing.id} name='${existing.name}'\n"
    }

    private fun isPreviewFlag(flags: Map<String, String>): Boolean =
        flags.containsKey("preview") && flags["preview"] != "false" && flags["preview"] != "0"

    private fun resolveTiming(flags: Map<String, String>): Pair<String, Long>? {
        val cron = flags["cron"]?.trim().orEmpty()
        val delay = flags["in"]?.trim().orEmpty()
        val at = flags["at"]?.trim().orEmpty()
        val specified = listOf(cron.isNotBlank(), delay.isNotBlank(), at.isNotBlank()).count { it }
        if (specified != 1) return null
        val now = clock()
        return when {
            cron.isNotBlank() -> if (CronExpression.isValid(cron)) cron to 0L else null
            delay.isNotBlank() -> parseDelayMs(delay)?.let { d ->
                runCatching { Math.addExact(now, d) }.getOrNull()?.takeIf { it > now }?.let { "" to it }
            }
            else -> runCatching {
                LocalDateTime.parse(at).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            }.getOrNull()?.takeIf { it > now }?.let { "" to it }
        }
    }

    companion object {
        private val VALID_PROVIDERS = setOf("codex", "claude", "agy", "opencode")
        private const val USAGE =
            "Usage: schedule-ctl <list|history|create|update|pause|resume|delete> [args...]\n"

        internal fun parseDelayMs(raw: String): Long? {
            val match = Regex("""^(\d+)\s*(s|m|h|d|sn|dk|sa)$""", RegexOption.IGNORE_CASE).matchEntire(raw.trim())
                ?: return null
            val count = match.groupValues[1].toLongOrNull()?.takeIf { it > 0L } ?: return null
            val unitMs = when (match.groupValues[2].lowercase()) {
                "m", "dk" -> 60_000L
                "h", "sa" -> 3_600_000L
                "d" -> 86_400_000L
                else -> 1_000L
            }
            return runCatching { Math.multiplyExact(count, unitMs) }.getOrNull()
        }

        internal fun normalizeNetwork(raw: String): String? = when (raw.trim().lowercase()) {
            "", "none" -> "none"
            "any", "internet" -> "any"
            "unmetered", "wifi", "wi-fi" -> "unmetered"
            else -> null
        }

        internal fun parseFlags(args: List<String>): Map<String, String> {
            val result = linkedMapOf<String, String>()
            var idx = 0
            while (idx < args.size) {
                val token = args[idx]
                if (!token.startsWith("--")) {
                    idx++
                    continue
                }
                val eq = token.indexOf('=')
                if (eq > 2) {
                    result[token.substring(2, eq).lowercase()] = token.substring(eq + 1)
                    idx++
                } else {
                    val key = token.substring(2).lowercase()
                    val next = args.getOrNull(idx + 1)
                    if (next != null && !next.startsWith("--")) {
                        result[key] = next
                        idx += 2
                    } else {
                        result[key] = "true"
                        idx++
                    }
                }
            }
            return result
        }

        internal fun resolveWorkspace(raw: String, allowedRoots: List<File>): String? {
            val candidate = File(raw.trim())
            if (!candidate.isAbsolute || !candidate.isDirectory || !candidate.canRead()) return null
            val canonical = runCatching { candidate.canonicalFile }.getOrNull() ?: return null
            if (canonical.path != candidate.absolutePath) return null
            val roots = allowedRoots.mapNotNull { runCatching { it.canonicalFile }.getOrNull() }
            if (roots.isNotEmpty() && roots.none { root ->
                    canonical == root || canonical.path.startsWith(root.path + File.separator)
                }
            ) return null
            return canonical.path
        }

        private fun timingLabel(task: ScheduledAutomation): String =
            if (task.onceAtMs > 0L) Instant.ofEpochMilli(task.onceAtMs).atZone(ZoneId.systemDefault()).toString()
            else task.cron

        private fun formatList(tasks: List<ScheduledAutomation>): String {
            if (tasks.isEmpty()) return "No scheduled automations.\n"
            return tasks.joinToString("\n", postfix = "\n") { t ->
                val state = if (t.enabled) "enabled" else "paused"
                val conds = listOfNotNull(
                    "charging".takeIf { t.requireCharging },
                    "network=${t.requireNetwork}".takeIf { t.requireNetwork != "none" },
                ).joinToString(",")
                val suffix = if (conds.isBlank()) "" else " [$conds]"
                val scope = if (t.sessionId.isNotBlank()) "chat=${t.sessionId}" else "standalone"
                "${t.id} | ${t.name} | ${timingLabel(t)} | $state | $scope | ${t.providerId} ${t.model} | ${t.workspace}$suffix | last=${t.lastStatus.ifBlank { "-" }}"
            }
        }

        private fun formatHistory(records: List<AutomationRunRecord>): String {
            if (records.isEmpty()) return "No automation history.\n"
            return records.takeLast(20).reversed().joinToString("\n", postfix = "\n") { r ->
                val whenStr = Instant.ofEpochMilli(r.startedAtMs).atZone(ZoneId.systemDefault()).toString()
                "[${r.status}] ${r.taskName} (${r.taskId}) @ $whenStr — ${r.summary.take(180)}"
            }
        }
    }
}
