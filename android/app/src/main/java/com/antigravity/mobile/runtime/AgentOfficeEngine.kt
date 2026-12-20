package com.antigravity.mobile.runtime

import com.antigravity.mobile.uiText

import com.antigravity.mobile.data.asBooleanOrNull
import com.antigravity.mobile.data.asDoubleOrNull
import com.antigravity.mobile.data.asIntOrNull
import com.antigravity.mobile.data.asJsonArrayOrNull
import com.antigravity.mobile.data.asJsonObjectOrNull
import com.antigravity.mobile.data.asJsonPrimitiveOrNull
import com.antigravity.mobile.data.asLongOrNull
import com.antigravity.mobile.data.asStringOrNull

import com.antigravity.mobile.data.AgentDeskItem
import com.antigravity.mobile.data.AgentDeskStatus
import com.antigravity.mobile.data.ModelQuotaItem
import com.antigravity.mobile.data.OfficeBoardMessage
import com.antigravity.mobile.data.TieredModelsSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import java.util.Locale
import java.util.UUID

/**
 * Live auto-tracked Sub-Agent Office engine synced directly to real `libagy.so` activity.
 *
 * - Always maintains the dedicated **Yönetici Ajan** (`coordinator`, `isCoordinator = true`) desk.
 * - Automatically creates/updates worker desks whenever `libagy.so` invokes `invoke_subagent`,
 *   `swarm` (`add`/`kill`/`model`), or `post_message`/`send_message` in ANY project.
 * - Consumes ZERO tokens and ZERO background coroutines when idle.
 */
class AgentOfficeEngine(
    @Suppress("UNUSED_PARAMETER")
    private val runtime: EmbeddedAgyRuntime? = null,
) {
    private val _desks = MutableStateFlow(listOf(defaultCoordinatorDesk()))
    val desks: StateFlow<List<AgentDeskItem>> = _desks.asStateFlow()

    private val _boardMessages = MutableStateFlow<List<OfficeBoardMessage>>(emptyList())
    val boardMessages: StateFlow<List<OfficeBoardMessage>> = _boardMessages.asStateFlow()

    private val _hasActiveSubagents = MutableStateFlow(false)
    val hasActiveSubagents: StateFlow<Boolean> = _hasActiveSubagents.asStateFlow()

    /** Compatibility alias mirroring [hasActiveSubagents]. */
    val isSwarmRunning: StateFlow<Boolean> = _hasActiveSubagents.asStateFlow()

    private var demoJob: Job? = null

    /**
     * Syncs the top-level **Yönetici Ajan** desk with the active turn, model, activity, and token count.
     */
    fun syncCoordinator(
        workspacePath: String,
        modelLabel: String,
        status: AgentDeskStatus,
        activity: String,
        tokens: Long = 0L,
    ) {
        val now = System.currentTimeMillis()
        val currentList = _desks.value
        val existing = currentList.firstOrNull { it.id == COORDINATOR_DESK_ID || it.isCoordinator }
        val updated = if (existing != null) {
            existing.copy(
                id = COORDINATOR_DESK_ID,
                isCoordinator = true,
                modelName = modelLabel.ifBlank { existing.modelName },
                status = status,
                currentTask = if (status == AgentDeskStatus.IDLE) "" else activity.take(180),
                latestOutput = if (activity.isNotBlank()) activity.takeLast(MAX_OUTPUT_CHARS) else existing.latestOutput,
                tokenCount = if (tokens > 0L) tokens else existing.tokenCount,
                workspacePath = workspacePath.ifBlank { existing.workspacePath },
                updatedAtMs = now,
            )
        } else {
            defaultCoordinatorDesk().copy(
                modelName = modelLabel,
                status = status,
                currentTask = if (status == AgentDeskStatus.IDLE) "" else activity.take(180),
                latestOutput = activity.takeLast(MAX_OUTPUT_CHARS),
                tokenCount = tokens.coerceAtLeast(0L),
                workspacePath = workspacePath,
                updatedAtMs = now,
            )
        }

        val others = currentList.filterNot { it.id == COORDINATOR_DESK_ID || it.isCoordinator }
        _desks.value = listOf(updated) + others
        recomputeActiveSubagents()
    }

    fun beginTurn(workspacePath: String) {
        _desks.value = _desks.value.filter { it.isCoordinator || it.workspacePath != workspacePath }
        _boardMessages.value = _boardMessages.value.filterNot { it.workspacePath == workspacePath }
        recomputeActiveSubagents()
    }

    /**
     * Ingests live tool activity from `libagy.so` ACP notifications and automatically spawns,
     * updates, or completes worker desks and shared board messages.
     */
    fun onToolActivity(
        workspacePath: String,
        toolName: String,
        rawInput: JsonObject?,
        title: String,
        status: String,
        detail: String,
        defaultModelLabel: String = "",
        tieredModels: TieredModelsSummary = TieredModelsSummary(),
        allModels: List<ModelQuotaItem> = emptyList(),
        callId: String = "",
    ) {
        val normalizedTool = toolName.trim().lowercase(Locale.ROOT)
        val normalizedTitle = title.trim().lowercase(Locale.ROOT)
        val mappedStatus = mapToolStatus(status)
        val now = System.currentTimeMillis()

        when {
            normalizedTool == "invoke_subagent" ||
                normalizedTool.endsWith(":invoke_subagent") ||
                normalizedTitle.substringBefore(':').removePrefix("run ").trim() == "invoke_subagent" -> {
                // Pending tool notifications are not proof that ACP created a child.
                if (callId.isNotBlank() && mappedStatus != AgentDeskStatus.COMPLETED) return
                val roleName = extractString(rawInput, "Role", "role", "TypeName", "typeName", "subagent_type", "Name", "name")
                    ?: title.substringAfter(':', "").trim().ifBlank { uiText("Alt Ajan") }
                val model = normalizeModelDisplayLabel(extractString(rawInput, "Model", "model"), defaultModelLabel, tieredModels, allModels)
                val prompt = extractString(rawInput, "Prompt", "prompt", "Task", "task", "Description", "description")
                    ?: title.ifBlank { roleName }
                val deskId = "subagent-" + callId.ifBlank { slugify(roleName) }
                val prev = _desks.value.firstOrNull { it.id == deskId && it.workspacePath == workspacePath }
                // `invoke_subagent` launches an asynchronous background worker and returns immediately
                // with a conversationId while the subagent is still running. Keep the desk WORKING
                // until `onTurnFinished` or `manage_subagents(kill)`, unless the launch itself failed.
                val effectiveStatus = if (mappedStatus == AgentDeskStatus.ERROR) {
                    AgentDeskStatus.ERROR
                } else {
                    AgentDeskStatus.WORKING
                }

                upsertWorkerDesk(
                    id = deskId,
                    name = roleName,
                    role = uiText("Alt Ajan"),
                    modelName = model,
                    status = effectiveStatus,
                    currentTask = if (effectiveStatus == AgentDeskStatus.WORKING) prompt.take(180) else "",
                    latestOutput = detail.ifBlank { prompt }.takeLast(MAX_OUTPUT_CHARS),
                    workspacePath = workspacePath,
                    now = now,
                )

                if (prev == null || prev.status != effectiveStatus) {
                    when (effectiveStatus) {
                        AgentDeskStatus.WORKING -> {
                            val mTag = model.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
                            postBoardMessage(uiText("Koordinatör"), uiText("@{1}{2} başlatıldı: {0}", prompt.take(140), roleName, mTag))
                        }
                        AgentDeskStatus.ERROR -> {
                            val snippet = detail.lines().firstOrNull { it.isNotBlank() }?.take(160) ?: uiText("Hata oluştu.")
                            postBoardMessage(roleName, "[error] $snippet")
                        }
                        AgentDeskStatus.COMPLETED, AgentDeskStatus.IDLE -> Unit
                    }
                }
            }

            normalizedTool == "manage_subagents" ||
                normalizedTool.endsWith(":manage_subagents") ||
                normalizedTitle.substringBefore(':').removePrefix("run ").trim() == "manage_subagents" -> {
                val action = extractString(rawInput, "Action", "action")?.lowercase(Locale.ROOT).orEmpty()
                if (action == "kill_all" || action == "kill") {
                    val target = extractString(rawInput, "Name", "name", "Role", "role", "TypeName", "typeName")
                    _desks.value = _desks.value.map { d ->
                        if (d.workspacePath == workspacePath && !d.isCoordinator && d.id.startsWith("subagent-") &&
                            d.status == AgentDeskStatus.WORKING && (action == "kill_all" || d.name.equals(target, true))) {
                            d.copy(
                                status = AgentDeskStatus.COMPLETED,
                                currentTask = "",
                                updatedAtMs = now,
                            )
                        } else {
                            d
                        }
                    }
                    postBoardMessage(uiText("Koordinatör"), uiText("Alt ajan oturumları kapatıldı."))
                }
            }

            normalizedTool == "swarm" ||
                normalizedTool.endsWith(":swarm") ||
                normalizedTitle.substringBefore(':').removePrefix("run ").trim() == "swarm" -> {
                val action = extractString(rawInput, "action", "Action")?.lowercase(Locale.ROOT).orEmpty()
                when (action) {
                    "add" -> {
                        if (callId.isNotBlank() && mappedStatus != AgentDeskStatus.COMPLETED) return
                        val baseName = extractString(rawInput, "name", "Name") ?: "worker"
                        val model = normalizeModelDisplayLabel(extractString(rawInput, "model", "Model"), defaultModelLabel, tieredModels, allModels)
                        val brief = extractString(rawInput, "brief", "Brief") ?: title.ifBlank { uiText("Swarm görevi") }
                        val tasksArr = rawInput?.get("tasks") as? JsonArray
                        val countN = rawInput?.get("n").asIntOrNull() ?: 1

                        val workerPairs: List<Pair<String, String>> = when {
                            tasksArr != null && tasksArr.isNotEmpty() -> {
                                tasksArr.mapIndexed { idx, el ->
                                    val slice = el.asStringOrNull().orEmpty()
                                    "$baseName-${idx + 1}" to if (slice.isNotBlank()) "$slice — $brief" else brief
                                }
                            }
                            countN > 1 -> {
                                (1..countN.coerceAtMost(8)).map { idx -> "$baseName-$idx" to brief }
                            }
                            else -> listOf(baseName to brief)
                        }

                        val workerStatus = if (mappedStatus == AgentDeskStatus.ERROR) {
                            AgentDeskStatus.ERROR
                        } else {
                            AgentDeskStatus.WORKING
                        }

                        var anyNew = false
                        workerPairs.forEach { (wName, wTask) ->
                            val deskId = "swarm-${slugify(wName)}"
                            if (_desks.value.none { it.id == deskId }) anyNew = true
                            upsertWorkerDesk(
                                id = deskId,
                                name = wName,
                                role = uiText("Swarm İşçisi"),
                                modelName = model,
                                status = workerStatus,
                                currentTask = wTask.take(180),
                                latestOutput = detail.ifBlank { wTask }.takeLast(MAX_OUTPUT_CHARS),
                                workspacePath = workspacePath,
                                now = now,
                            )
                        }
                        if (anyNew) {
                            val mTag = model.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
                            postBoardMessage(uiText("Koordinatör"), uiText("@{1}{2} sürüye katıldı: {0}", brief.take(140), baseName, mTag))
                        }
                    }

                    "kill" -> {
                        val targetName = extractString(rawInput, "name", "Name").orEmpty()
                        if (targetName.isNotBlank()) {
                            val targetId = "swarm-${slugify(targetName)}"
                            _desks.value = _desks.value.map { d ->
                                if (d.workspacePath == workspacePath && (d.id == targetId || d.name.equals(targetName, ignoreCase = true))) {
                                    d.copy(
                                        status = AgentDeskStatus.COMPLETED,
                                        currentTask = "",
                                        latestOutput = detail.ifBlank { d.latestOutput.ifBlank { uiText("Görev tamamlandı.") } }
                                            .takeLast(MAX_OUTPUT_CHARS),
                                        updatedAtMs = now,
                                    )
                                } else {
                                    d
                                }
                            }
                            postBoardMessage(uiText("Koordinatör"), uiText("@{0} çalışmasını tamamladı (kapatıldı).", targetName))
                        }
                    }

                    "model" -> {
                        val targetName = extractString(rawInput, "name", "Name").orEmpty()
                        val nextModel = normalizeModelDisplayLabel(extractString(rawInput, "model", "Model"), defaultModelLabel, tieredModels, allModels)
                        if (nextModel.isNotBlank()) {
                            val targetIsCoordinator =
                                targetName.isBlank() || targetName.equals("coordinator", ignoreCase = true)
                            val targetId = "swarm-${slugify(targetName)}"
                            _desks.value = _desks.value.map { d ->
                                val matches = if (targetIsCoordinator) {
                                    d.isCoordinator || d.id == COORDINATOR_DESK_ID
                                } else {
                                    d.id == targetId || d.name.equals(targetName, ignoreCase = true)
                                }
                                if (matches && d.workspacePath == workspacePath) d.copy(modelName = nextModel, updatedAtMs = now) else d
                            }
                            postBoardMessage(
                                uiText("Koordinatör"),
                                uiText("Model değiştirildi ({0} -> {1}).", targetName.ifBlank { uiText("Yönetici Ajan") }, nextModel),
                            )
                        }
                    }
                }
            }

            normalizedTool == "post_message" ||
                normalizedTool == "send_message" ||
                normalizedTool.endsWith(":post_message") ||
                normalizedTool.endsWith(":send_message") -> {
                val msgText = extractString(rawInput, "text", "Text", "message", "Message", "content", "Content")
                    ?: detail.ifBlank { title }
                val sender = extractString(rawInput, "sender", "from") ?: uiText("Yönetici Ajan")
                if (msgText.isNotBlank()) {
                    postBoardMessage(sender, msgText.take(280))
                }
            }
        }

        recomputeActiveSubagents()
    }

    /**
     * Called when the active turn in [workspacePath] finishes (or errors/cancels):
     * transitions the Coordinator back to `IDLE` and marks any still-running workers as `COMPLETED`.
     */
    fun onTurnFinished(workspacePath: String = "", cancelled: Boolean = false) {
        val now = System.currentTimeMillis()
        val finishedWorkers = mutableListOf<String>()
        _desks.value = _desks.value.map { d ->
            when {
                workspacePath.isNotBlank() && d.workspacePath.isNotBlank() && d.workspacePath != workspacePath -> d
                d.isCoordinator || d.id == COORDINATOR_DESK_ID -> {
                    d.copy(
                        status = AgentDeskStatus.IDLE,
                        currentTask = "",
                        updatedAtMs = now,
                    )
                }
                d.status == AgentDeskStatus.WORKING &&
                    (workspacePath.isBlank() || d.workspacePath.isBlank() || d.workspacePath == workspacePath) -> {
                    if (!cancelled) finishedWorkers.add(d.name)
                    d.copy(
                        status = if (cancelled) AgentDeskStatus.IDLE else AgentDeskStatus.COMPLETED,
                        currentTask = "",
                        latestOutput = if (cancelled) uiText("İptal edildi.") else d.latestOutput,
                        updatedAtMs = now,
                    )
                }
                else -> d
            }
        }
        finishedWorkers.forEach { name ->
            postBoardMessage(name, uiText("[done] Görev tamamlandı."), workspacePath)
        }
        recomputeActiveSubagents()
    }

    fun postBoardMessage(sender: String, text: String, workspacePath: String = _desks.value.firstOrNull()?.workspacePath.orEmpty()) {
        val cleanText = text.trim()
        if (cleanText.isBlank()) return
        val prev = _boardMessages.value.lastOrNull()
        if (prev != null && prev.workspacePath == workspacePath && prev.sender == sender && prev.text == cleanText) return

        val msg = OfficeBoardMessage(
            id = "msg-${UUID.randomUUID().toString().take(8)}",
            sender = sender,
            workspacePath = workspacePath,
            text = cleanText,
            timestampMs = System.currentTimeMillis(),
        )
        val next = _boardMessages.value + msg
        _boardMessages.value = if (next.size > MAX_BOARD_MESSAGES) {
            next.takeLast(MAX_BOARD_MESSAGES)
        } else {
            next
        }
    }

    fun resetAllToIdle() {
        stopAllDesks()
        val now = System.currentTimeMillis()
        val coord = _desks.value.firstOrNull { it.isCoordinator || it.id == COORDINATOR_DESK_ID }
            ?: defaultCoordinatorDesk()
        _desks.value = listOf(
            coord.copy(
                id = COORDINATOR_DESK_ID,
                isCoordinator = true,
                status = AgentDeskStatus.IDLE,
                currentTask = "",
                updatedAtMs = now,
            )
        )
        _hasActiveSubagents.value = false
    }

    /**
     * Offline 0-token visual demo waking the Coordinator + sample auto-spawned subagents in
     * sequence so the user can preview the live office animation with zero quota cost.
     */
    fun runDemoSimulation(scope: CoroutineScope) {
        stopAllDesks()
        val existingCoord = _desks.value.firstOrNull { it.isCoordinator || it.id == COORDINATOR_DESK_ID }
            ?: defaultCoordinatorDesk()
        val coordModel = existingCoord.modelName.ifBlank { "Gemini 4 Neon" }

        postBoardMessage(uiText("Ofis (Demo)"), uiText("0-token canlı ofis demosu başlatıldı — API çağrısı yapılmaz."))
        _hasActiveSubagents.value = true

        demoJob = scope.launch(Dispatchers.Default) {
            try {
                syncCoordinator(
                    workspacePath = existingCoord.workspacePath,
                    modelLabel = coordModel,
                    status = AgentDeskStatus.WORKING,
                    activity = uiText("Demo görevi alt ajanlara dağıtılıyor..."),
                )
                delay(700L)

                val demoWorkers = listOf(
                    Triple("demo-architect", uiText("Mimar"), uiText("Modül mimarisini ve sınırlarını planlıyor")),
                    Triple("demo-coder", uiText("Kodlayıcı"), uiText("Çekirdek akışı ve bileşenleri hazırlıyor")),
                    Triple("demo-tester", uiText("Testçi"), uiText("Birim testlerini ve kenar durumları doğruluyor")),
                )

                for ((id, name, task) in demoWorkers) {
                    upsertWorkerDesk(
                        id = id,
                        name = name,
                        role = uiText("Alt Ajan (Demo)"),
                        modelName = coordModel,
                        status = AgentDeskStatus.WORKING,
                        currentTask = task,
                        latestOutput = uiText("Demo çalışıyor: {0}...", task),
                        workspacePath = existingCoord.workspacePath,
                        now = System.currentTimeMillis(),
                    )
                    postBoardMessage(uiText("Koordinatör"), uiText("@{0} ({1}) uyandı -> {2}", name, coordModel, task))
                    recomputeActiveSubagents()
                    delay(950L)
                }

                delay(1_200L)

                for ((id, name, _) in demoWorkers) {
                    _desks.value = _desks.value.map { d ->
                        if (d.id == id) {
                            d.copy(
                                status = AgentDeskStatus.COMPLETED,
                                currentTask = "",
                                latestOutput = uiText("Demo görevi tamamlandı ✓ (0 token harcandı)"),
                                updatedAtMs = System.currentTimeMillis(),
                            )
                        } else {
                            d
                        }
                    }
                    postBoardMessage(name, uiText("[done] Demo görevi tamamlandı (0 token)."))
                    delay(550L)
                }

                syncCoordinator(
                    workspacePath = existingCoord.workspacePath,
                    modelLabel = coordModel,
                    status = AgentDeskStatus.IDLE,
                    activity = "",
                )
                delay(1_500L)

                _desks.value = _desks.value.map { d ->
                    if (d.id.startsWith("demo-")) {
                        d.copy(status = AgentDeskStatus.IDLE, currentTask = "", updatedAtMs = System.currentTimeMillis())
                    } else {
                        d
                    }
                }
                postBoardMessage(uiText("Ofis (Demo)"), uiText("Tüm kediler tekrar uykuya geçti (0 token)."))
            } catch (ce: CancellationException) {
                resetWorkingDesksToIdle()
                throw ce
            } finally {
                if (demoJob == coroutineContext[Job]) {
                    demoJob = null
                }
                recomputeActiveSubagents()
            }
        }
    }

    fun stopAllDesks() {
        demoJob?.cancel()
        demoJob = null
        resetWorkingDesksToIdle()
        _hasActiveSubagents.value = false
    }

    fun toSummaryJson(): String {
        val obj = buildJsonObject {
            put("running", _hasActiveSubagents.value)
            put("hasActiveSubagents", _hasActiveSubagents.value)
            put(
                "desks",
                buildJsonArray {
                    _desks.value.forEach { d ->
                        add(
                            buildJsonObject {
                                put("id", d.id)
                                put("name", d.name)
                                put("role", d.role)
                                put("modelName", d.modelName)
                                put("isCoordinator", d.isCoordinator)
                                put("status", d.status.name)
                                put("currentTask", d.currentTask)
                                put("latestOutput", d.latestOutput.take(500))
                                put("tokenCount", d.tokenCount)
                            }
                        )
                    }
                },
            )
            put(
                "board",
                buildJsonArray {
                    _boardMessages.value.takeLast(30).forEach { m ->
                        add(
                            buildJsonObject {
                                put("id", m.id)
                                put("sender", m.sender)
                                put("text", m.text)
                                put("timestampMs", m.timestampMs)
                            }
                        )
                    }
                },
            )
        }
        return obj.toString()
    }

    private fun upsertWorkerDesk(
        id: String,
        name: String,
        role: String,
        modelName: String,
        status: AgentDeskStatus,
        currentTask: String,
        latestOutput: String,
        workspacePath: String,
        now: Long,
    ) {
        val current = _desks.value
        val existingIdx = current.indexOfFirst { it.id == id && it.workspacePath == workspacePath }
        if (existingIdx >= 0) {
            val prev = current[existingIdx]
            val updated = prev.copy(
                name = name.ifBlank { prev.name },
                role = role.ifBlank { prev.role },
                modelName = modelName.ifBlank { prev.modelName },
                status = status,
                currentTask = currentTask,
                latestOutput = latestOutput.ifBlank { prev.latestOutput },
                workspacePath = workspacePath.ifBlank { prev.workspacePath },
                updatedAtMs = now,
            )
            _desks.value = current.toMutableList().apply { set(existingIdx, updated) }
        } else {
            val workerCount = current.count { !it.isCoordinator }
            val color = WORKER_CAT_PALETTE[workerCount % WORKER_CAT_PALETTE.size]
            val created = AgentDeskItem(
                id = id,
                name = name,
                role = role,
                catColorHex = color,
                status = status,
                currentTask = currentTask,
                latestOutput = latestOutput,
                tokenCount = 0L,
                workspacePath = workspacePath,
                updatedAtMs = now,
                modelName = modelName,
                isCoordinator = false,
            )
            val next = current + created
            _desks.value = if (next.size > MAX_DESKS) {
                val coord = next.firstOrNull { it.isCoordinator || it.id == COORDINATOR_DESK_ID }
                val workers = next.filterNot { it.isCoordinator || it.id == COORDINATOR_DESK_ID }
                    .takeLast(MAX_DESKS - 1)
                listOfNotNull(coord) + workers
            } else {
                next
            }
        }
    }

    private fun resetWorkingDesksToIdle() {
        val now = System.currentTimeMillis()
        _desks.value = _desks.value.map { cur ->
            if (cur.status == AgentDeskStatus.WORKING) {
                cur.copy(status = AgentDeskStatus.IDLE, currentTask = "", updatedAtMs = now)
            } else {
                cur
            }
        }
    }

    /**
     * Syncs a provider worker desk (Codex / Claude / Antigravity) during single-provider
     * actual delegation, never ordinary CLI tool calls.
     */
    fun syncProviderWorker(
        id: String,
        name: String,
        role: String,
        modelName: String,
        status: AgentDeskStatus,
        task: String,
        output: String,
        workspacePath: String,
        boardNotice: String? = null,
    ) {
        val now = System.currentTimeMillis()
        upsertWorkerDesk(
            id = id,
            name = name,
            role = role,
            modelName = modelName,
            status = status,
            currentTask = if (status == AgentDeskStatus.WORKING) task.take(180) else "",
            latestOutput = output.ifBlank { task }.takeLast(MAX_OUTPUT_CHARS),
            workspacePath = workspacePath,
            now = now,
        )
        if (!boardNotice.isNullOrBlank()) {
            postBoardMessage(name, boardNotice.take(180), workspacePath)
        }
        recomputeActiveSubagents()
    }

    private fun recomputeActiveSubagents() {
        val hasWorkingSubagent = _desks.value.any { !it.isCoordinator && it.status == AgentDeskStatus.WORKING }
        _hasActiveSubagents.value = hasWorkingSubagent || demoJob?.isActive == true
    }

    private fun mapToolStatus(raw: String): AgentDeskStatus = when (raw.trim().lowercase(Locale.ROOT)) {
        "completed", "done", "success", "succeeded" -> AgentDeskStatus.COMPLETED
        "failed", "error", "cancelled", "canceled" -> AgentDeskStatus.ERROR
        "idle" -> AgentDeskStatus.IDLE
        else -> AgentDeskStatus.WORKING
    }

    private fun extractString(obj: JsonObject?, vararg keys: String): String? {
        if (obj == null) return null
        for (k in keys) {
            val v = obj[k].asStringOrNull()?.trim()
            if (!v.isNullOrBlank()) return v
        }
        return null
    }

    private fun slugify(raw: String): String =
        raw.trim()
            .lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9_-]+"), "-")
            .trim('-')
            .ifBlank { "worker" }

    companion object {
        const val COORDINATOR_DESK_ID = "coordinator"
        private const val MAX_BOARD_MESSAGES = 200
        private const val MAX_OUTPUT_CHARS = 8_000
        private const val MAX_DESKS = 12

        fun normalizeModelDisplayLabel(
            rawModel: String?,
            defaultModelLabel: String,
            tieredModels: TieredModelsSummary = TieredModelsSummary(),
            allModels: List<ModelQuotaItem> = emptyList(),
        ): String {
            val clean = rawModel?.trim().orEmpty()
            if (clean.isEmpty() || clean.equals("inherit", ignoreCase = true)) {
                return defaultModelLabel
            }
            return when (clean.lowercase(Locale.ROOT)) {
                "pro" -> tieredModels.proLabel.ifBlank { "Pro" }
                "flash" -> tieredModels.flashLabel.ifBlank { "Flash" }
                "flash_lite", "flash-lite" -> tieredModels.flashLiteLabel.ifBlank { "Flash Lite" }
                else -> {
                    val matched = allModels.firstOrNull {
                        it.id.equals(clean, ignoreCase = true) || it.label.equals(clean, ignoreCase = true)
                    }
                    when {
                        matched != null -> matched.label.ifBlank { matched.id }
                        clean.contains('-') && !clean.contains(' ') -> CloudCodeQuotaClient.formatModelIdForDisplay(clean)
                        else -> clean
                    }
                }
            }
        }

        private const val COORDINATOR_CAT_COLOR = 0xFFFFB74DL // Warm golden ginger

        private val WORKER_CAT_PALETTE = listOf(
            0xFF64B5F6L, // Slate blue
            0xFF81C784L, // Sage mint
            0xFFCE93D8L, // Soft lavender
            0xFFFF8A65L, // Peach tabby
            0xFF4DD0E1L, // Teal tuxedo
            0xFFFFD54FL, // Cream calico
        )

        fun defaultCoordinatorDesk(): AgentDeskItem = AgentDeskItem(
            id = COORDINATOR_DESK_ID,
            name = uiText("Yönetici Ajan"),
            role = uiText("Koordinatör"),
            catColorHex = COORDINATOR_CAT_COLOR,
            status = AgentDeskStatus.IDLE,
            modelName = "",
            isCoordinator = true,
        )
    }
}
