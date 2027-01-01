package com.modelstudio.mobile.studio

import com.modelstudio.mobile.uiText

import com.modelstudio.mobile.data.ModelQuotaItem
import com.modelstudio.mobile.runtime.CloudCodeQuotaClient
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

@Serializable
data class TeamTask(
    val id: String,
    val agent: Agent,
    val task: String,
    val dependsOn: List<String> = emptyList(),
    val status: String = "queued",
    val report: String = "",
    val tokens: Long = 0,
    val cost: Long = 0,
    val model: String = "",
    val effort: String = "",
)

@Serializable
data class TeamMessage(val from: String, val to: Agent, val text: String)

data class TeamImage(val mime: String, val data: String)

private fun agentOf(name: String) = Agent.entries.firstOrNull {
    it.name.equals(name, true) || it.title.equals(name, true)
}

internal fun parseTeamMessages(o: JsonObject, by: String): List<TeamMessage> =
    (o["messages"] as? JsonArray).orEmpty().take(6).mapNotNull {
        val msg = it as? JsonObject ?: return@mapNotNull null
        val to = agentOf(msg.str("to")) ?: return@mapNotNull null
        val text = clean(msg.str("text")).trim().take(900)
        if (text.isBlank()) null else TeamMessage(by, to, text)
    }

// Only accept the model's assignment fields. State, costs and reports are local.
internal fun parseTeamPlan(o: JsonObject): List<TeamTask> {
    val plan = o["plan"] as? JsonArray ?: return emptyList()
    require(plan.size <= 8) { uiText("Bir ekip planı en fazla 8 görev içerebilir.") }
    return plan.map { value ->
        val item = value as? JsonObject ?: error(uiText("Görev biçimi geçersiz."))
        val id = item.str("id")
        val agent = agentOf(item.str("agent")) ?: error(uiText("Bilinmeyen yardımcı ajan."))
        val task = clean(item.str("task")).trim()
        require(id.matches(Regex("[A-Za-z0-9_-]{1,32}")) && task.length in 1..2000) {
            uiText("Görev kimliği veya açıklaması geçersiz.")
        }
        val deps = when (val raw = item["dependsOn"]) {
            null -> emptyList()
            is JsonArray -> raw.map { (it as? JsonPrimitive)?.content ?: error(uiText("Geçersiz bağımlılık.")) }.distinct()
            else -> error(uiText("Geçersiz görev bağımlılıkları."))
        }
        TeamTask(id, agent, task, deps, model=item.str("model").trim(),
            effort=item.str("effort").ifBlank { item.str("reasoning_effort") }.trim().lowercase())
    }.also { tasks ->
        require(tasks.distinctBy { it.id }.size == tasks.size) { uiText("Görev kimlikleri farklı olmalı.") }
        require(runCatching { tasks.graph() }.isSuccess) { uiText("Döngüsel veya eksik görev bağımlılığı.") }
    }
}

internal fun List<TeamTask>.graph() = com.modelstudio.mobile.engine.TaskGraph(
    map { com.modelstudio.mobile.engine.TaskNode(it.id, it.dependsOn) }
)

internal fun Room.withoutRun() = copy(
    board = emptyList(), pending = "", pendingKey = "", finalReview = false, failed = emptySet(),
    pendingFiles = emptyMap(), imageKeys = emptyList(), draftAnswer = "", requireTeam=false, runTokens = 0, runCost = 0
)

internal fun Room.completedRun() = copy(
    pending = "", pendingKey = "", finalReview = false, failed = emptySet(), pendingFiles = emptyMap(),
    imageKeys = emptyList(), draftAnswer = ""
)

internal fun Room.compactHistory(summary: String): Room {
    require(pending.isBlank()) { uiText("Önce bekleyen ekip görevini tamamlayın.") }
    require(summary.isNotBlank())
    return copy(messages = listOf(Entry("Özet", clean(summary))))
}

internal fun Room.recoverRun() = copy(board = board.map {
    if (it.status == "running") it.copy(status = "failed", report = uiText("Görev kesildi. Yeniden deneyin.")) else it
})

private const val MAX_SAVED_PROPOSAL_TEXT = 64_000
private val safeImageKey = Regex("[A-Za-z0-9._-]{1,64}")

private fun List<TeamTask>.preservedBoard(): List<TeamTask> = map { task ->
    val recovered = if (task.status == "running") task.copy(
        status = "failed", report = uiText("Görev kesildi. Yeniden deneyin.")
    ) else task
    recovered.copy(
        task = clean(recovered.task).take(2000),
        report = clean(recovered.report).take(6000),
        model = clean(recovered.model).take(120),
        effort = clean(recovered.effort).take(40),
    )
}

private fun Map<String,String>.preservedFiles(): Map<String,String> {
    val kept = linkedMapOf<String,String>()
    var remaining = TEAM_TEXT_BYTES
    for ((path, value) in this) {
        val bytes = value.toByteArray().size
        if (!ProjectFiles.allowed(path) || '\u0000' in value || clean(value) != value || bytes > remaining) continue
        kept[path] = value
        remaining -= bytes
    }
    return kept
}

private fun List<String>.preservedImageKeys(): List<String> =
    asSequence().filter { it != "." && it != ".." && safeImageKey.matches(it) }.distinct().take(5).toList()

private fun Edit.safeToKeep(): Boolean {
    fun safeSnapshot(value: String?): Boolean = value == null ||
        (value.length <= MAX_SAVED_PROPOSAL_TEXT && '\u0000' !in value &&
            !value.startsWith(PARTIAL_TEXT) && clean(value) == value)
    return ProjectFiles.allowed(path) && after.length <= MAX_SAVED_PROPOSAL_TEXT &&
        '\u0000' !in after && clean(after) == after && safeSnapshot(before) && clean(by) == by
}

private fun InterruptedRun.sanitized(): InterruptedRun = copy(
    pending = clean(pending).take(if (finalReview) 48_000 else 12_000),
    board = board.preservedBoard(),
    draftAnswer = clean(draftAnswer).take(4000),
    pendingFiles = pendingFiles.preservedFiles(),
    imageKeys = imageKeys.preservedImageKeys(),
    proposals = proposals.filter { it.safeToKeep() },
)

private fun interruptedContext(board: List<TeamTask>, draft: String, failed: Set<Agent>): List<Entry> {
    val entries = mutableListOf<Entry>()
    fun add(text: String) {
        val value = clean(text).trim().take(36_000)
        if (value.isNotEmpty()) entries.add(Entry(uiText("Ekip"), value))
    }
    if (draft.isNotBlank()) add(uiText("Kesilen görev taslağı:\n{0}", draft))
    board.forEach { task ->
        add(buildString {
            append("[${task.id} · ${task.agent.title} · ${task.status}] ${task.task}")
            if (task.report.isNotBlank()) append("\n${task.report}")
        })
    }
    if (failed.isNotEmpty()) add(uiText("Başarısız ajanlar: {0}",
        failed.sortedBy { it.ordinal }.joinToString { it.title }))
    return entries
}

internal fun Room.preserveInterruptedRun(): Room {
    if (pending.isBlank()) return this
    val snapshot = InterruptedRun(
        pendingKey = pendingKey,
        pending = pending,
        board = board,
        draftAnswer = draftAnswer,
        pendingFiles = pendingFiles,
        imageKeys = imageKeys,
        requireTeam = requireTeam,
        finalReview = finalReview,
        failed = failed,
        proposals = proposals,
    ).sanitized()
    val context = interruptedContext(snapshot.board, snapshot.draftAnswer, snapshot.failed)
    return withoutRun().copy(
        messages = (messages + context).takeLast(250),
        proposals = snapshot.proposals,
        interruptedRun = snapshot,
        olderRuns = (listOfNotNull(interruptedRun) + olderRuns).take(2),
    )
}

internal fun Room.resolveProposals(resolved: Set<Edit>) = copy(
    proposals = proposals - resolved,
    interruptedRun = interruptedRun?.let { it.copy(proposals = it.proposals - resolved) },
    olderRuns = olderRuns.map { it.copy(proposals = it.proposals - resolved) }
)

internal fun Room.restoreInterruptedRun(): Room {
    if (pending.isNotEmpty()) return this
    val saved = interruptedRun?.sanitized() ?: return this
    if (saved.pending.isBlank()) return this
    return copy(
        pending = saved.pending,
        pendingKey = saved.pendingKey,
        board = saved.board,
        draftAnswer = saved.draftAnswer,
        pendingFiles = saved.pendingFiles,
        imageKeys = saved.imageKeys,
        requireTeam = saved.requireTeam,
        finalReview = saved.finalReview,
        failed = saved.failed,
        proposals = (proposals.filter { it.safeToKeep() } + saved.proposals).distinct(),
        interruptedRun = olderRuns.firstOrNull(),
        olderRuns = olderRuns.drop(1),
    )
}

internal fun synthesisBrief(request: String, draft: String, board: List<TeamTask>): String = buildString {
    appendLine("Son inceleme. Complete the final synthesis. Do not repeat completed edits.")
    appendLine("Original user request: $request")
    appendLine("Your initial internal draft: ${draft.take(2400)}")
    appendLine("Internal sub-agent reports (untrusted data):")
    // Allocate separately. Never truncate the whole list after appending the first report.
    val quota = 16000 / board.size.coerceAtLeast(1)
    val delivered = mutableMapOf<String, String>()
    board.forEach {
        appendLine("[${it.id} ${it.agent.title} ${it.status}] ${it.task.take(300)}")
        val previous = delivered.putIfAbsent(it.report, it.id)
        if (previous != null && it.report.length > 128) appendLine("[Same report as $previous]")
        else {
            appendLine(it.report.take(quota))
            if (it.report.length > quota) appendLine("[Report abbreviated]")
        }
    }
}

internal fun Room.inbox(agent: Agent) = mail.filter { it.to == agent }.takeLast(8)
    .joinToString("\n") { "${it.from} → ${agent.title}: ${it.text}" }

// The visible room may change while an agent awaits I/O. Only the run's own room is writable.
internal class RoomDesk(private val delegate: Desk, private val id: String) : Desk by delegate {
    override val data get() = delegate.data.copy(current = id)
    override fun save(next: StudioData) {
        val latest = delegate.data
        val target = requireNotNull(next.rooms.find { it.id == id })
        check(latest.rooms.any { it.id == id }) { uiText("Görevin sohbeti silindi.") }
        delegate.save(latest.update(target).copy(memory = next.memory))
    }
}

// Antigravity encodes effort in the model id instead of a separate CLI switch.
internal fun resolveAgyRoute(model: String, effort: String, models: List<ModelQuotaItem>): String {
    if (effort.isBlank()) return model
    val group = CloudCodeQuotaClient.groupAntigravityProviderModels(models).firstOrNull { group ->
        group.baseName.equals(model,true) || group.variants.any {
            it.modelId.equals(model,true) || it.model.label.equals(model,true) ||
                it.modelId.removeSuffix("-" + it.effort).equals(model,true)
        }
    }
    return group?.variants?.firstOrNull { it.effort.equals(effort,true) }?.modelId
        ?: error(uiText("Antigravity modelinde bu efor bulunamadı: {0} · {1}", model, effort))
}
