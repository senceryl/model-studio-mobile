package com.modelstudio.mobile.viewmodel

import android.app.Application
import com.modelstudio.mobile.data.*
import com.modelstudio.mobile.engine.RuntimeRegistry
import com.modelstudio.mobile.engine.Transport
import com.modelstudio.mobile.runtime.*
import com.modelstudio.mobile.studio.*
import com.modelstudio.mobile.uiText
import com.modelstudio.mobile.studio.allowsTeamWrite
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** Provider execution and delegation are shared by direct chat and the team board. */
internal class ProviderTurns(
    private val application: Application,
    private val runtime: StudioRuntime,
    private val studio: Studio,
    private val _uiState: MutableStateFlow<IdeUiState>,
    private val workspaces: WorkspaceStore,
    private val turns: TurnRegistry,
    private val chatRuntimes: Map<Transport, ChatRuntime>,
    private val transcript: ConversationTranscript,
    private val stream: ProviderStreamPresenter,
    private val agentOfficeEngine: AgentOfficeEngine,
    private val prompts: QueueController,
    private val controlServer: EmbeddedControlServer,
    private val privilegeEngine: DevicePrivilegeEngine,
    private val hasWebView: () -> Boolean,
    private val activeProviderModelLabel: (ActiveProvider) -> String,
    private val routingCatalog: (IdeUiState) -> List<ModelChoice>,
    private val completeTurn: (String, TurnRegistry.Turn, Boolean) -> Unit,
    private val refreshProviderQuota: (ActiveProvider) -> Unit,
    private val refreshAllProviderQuotas: () -> Unit,
    private val restoreAttachments: (String,List<AttachedFile>,List<AttachedImage>) -> Unit,
) : TurnHandler {
    val hints = SessionHints()

    private fun promptMentionsDeviceControl(raw: String): Boolean {
        val text = raw.lowercase()
        return listOf(
            "device-ctl", "device", "cihaz", "ekran", "screenshot", "ui-tree",
            "tap ", "swipe ", "root", "shizuku", "adb", "apk",
        ).any { it in text }
    }

    suspend fun toolContext(
        sid: String,
        team: Boolean = false,
        agent: Agent = Agent.AGY,
        workMode: String? = null,
        toolsEnabled: Boolean = true,
        probeForDevice: Boolean = false,
    ): String = withContext(Dispatchers.IO) {
        val running = controlServer.port > 0
        val shouldProbeRoot = privilegeEngine.shouldProbeRootAutomatically() ||
            (probeForDevice && privilegeEngine.hasSuBinary())
        val permissions = privilegeEngine.inspectPrivileges(probeRoot = shouldProbeRoot)
        if (permissions.rootGranted != _uiState.value.privilege.rootGranted ||
            permissions.shizukuGranted != _uiState.value.privilege.shizukuGranted ||
            permissions.mode != _uiState.value.privilege.mode
        ) {
            _uiState.update { it.copy(privilege = permissions) }
        }
        val binRoot = if (agent == Agent.AGY) runtime.binDir else studio.engines.packages.ensureProotControlBinaries()
        val hasDeviceBin = File(binRoot, "device-ctl").canExecute()
        val hasBrowserBin = File(binRoot, "browser-ctl").canExecute()
        val hasScheduleBin = File(binRoot, "schedule-ctl").canExecute()
        val device = when {
            !toolsEnabled || !running || !hasDeviceBin -> null
            permissions.rootGranted -> "ROOT"
            permissions.shizukuGranted -> "SHIZUKU"
            else -> null
        }
        val cfg = if (agent == Agent.AGY) runtime.readConfig().settings else null
        val modeLabel = workMode ?: when (agent) {
            Agent.AGY -> if (team) cfg?.agentMode.orEmpty() else _uiState.value.agySessionModes[sid]?.current ?: _uiState.value.selectedMode
            Agent.CODEX -> _uiState.value.codexSandboxMode
            Agent.CLAUDE -> _uiState.value.claudePermissionMode
            Agent.OPENCODE -> _uiState.value.workspaceContextStore.openCodeMode
        }
        SessionCapabilities(
            provider = agent.title,
            mode = modeLabel,
            tools = toolsEnabled,
            browser = toolsEnabled && running && hasBrowserBin,
            page = hasWebView(),
            schedule = toolsEnabled && running && hasScheduleBin,
            device = device,
            settings = cfg,
            servers = if (agent == Agent.AGY) runtime.readMcpServers() else emptyList(),
            decisions = if (team || agent != Agent.AGY) "" else runtime.agy.sessionPermissions.summary(sid),
        ).prompt()
    }

    fun handoff(messages: List<ChatMessage>, provider: ActiveProvider, always: Boolean = false): String {
        val previous = messages.lastOrNull { it.role == "assistant" } ?: return ""
        if (!always && previous.providerLabel.startsWith(provider.title)) return ""
        return com.modelstudio.mobile.engine.ConversationContext.handoff(
            messages.asReversed().asSequence().filterNot { it.isStreaming }.map {
                com.modelstudio.mobile.engine.HistoryEntry(it.role, it.text)
            }
        ) { com.modelstudio.mobile.studio.clean(it) }
    }

    suspend fun continueDelegation(
        bridge: DelegationBridge?, ws: String, turn: TurnRegistry.Turn, text: String,
        images: List<AttachedImage>, files: List<AttachedFile>, dirs: List<String>,
    ): Boolean {
        if (bridge == null || turn.cancelled || !turns.current(ws, turn)) return false
        val messages = workspaces.current(ws).messages
        val reply = messages.getOrNull(messages.replyIndex()) ?: return false
        val jobs = try {
            bridge.read(reply.text)
        } catch (e: Exception) {
            transcript.replaceLastAssistantMessage(ws, "⚠ " + e.message.orEmpty(), bridge.parent.title)
            completeTurn(ws, turn, false)
            return true
        }
        if (jobs.isEmpty()) return false
        workspaces.update(ws) { snap ->
            snap.copy(messages = snap.messages.updateReply { it.copy(text="", isStreaming=true) })
        }
        turn.delegating = true
        execute(TurnRequest(ActiveProvider.TEAM, ws, turn, text, images, files, dirs,
            null, null, bridge.parent, bridge, jobs))
        return true
    }

    override suspend fun execute(request: TurnRequest) {
        val (provider, targetWs, turn, clean, imagesToSend, filesToSend, extraDirs,
            resumeRoomId, directive, parent, delegation, planned) = request
        var preparingAttachments = resumeRoomId == null && (filesToSend.isNotEmpty() || imagesToSend.isNotEmpty())
        var runningRoom: String? = null
        val workspaceDir = File(targetWs)
        val incomingSummary = request.summary
        val priorMessages = if (incomingSummary.isNotBlank()) emptyList()
            else workspaces.current(targetWs).messages.beforeCurrentPrompt().contextTail()
        val summaryFromTail = priorMessages.firstOrNull { it.id.endsWith("-context") }?.text.orEmpty()
        val nonSummaryPrior = priorMessages.filterNot { it.id.endsWith("-context") }

        try {
            check(workspaceDir.isDirectory) { uiText("Çalışma alanı bulunamadı.") }
            when (provider) {
                ActiveProvider.CODEX, ActiveProvider.CLAUDE, ActiveProvider.OPENCODE -> {
                    val agent = Agent.valueOf(provider.name)
                    val version = studio.accountVersion(agent)
                    val oc = agent == Agent.OPENCODE
                    val settings = _uiState.value.workspaceContextStore
                    val requested = if (oc) resolveChildModel(agent, teamRequest("OpenCode $clean",agent), routingCatalog(_uiState.value)) else TeamRequest()
                    val profile = requestedProfile(studio.data.profile(agent), requested.model)
                    val targetRuntime = RuntimeRegistry.studio.resolve(provider.id, profile.api)
                    val effort = when (agent) {
                        Agent.OPENCODE -> requested.effort.ifBlank { settings.openCodeEffort }
                        Agent.CODEX -> requested.effort.ifBlank { _uiState.value.codexReasoningEffort }
                        else -> requested.effort.ifBlank { _uiState.value.claudeReasoningEffort }
                    }
                    val label = if (oc) listOf(agent.title,profile.model,effort).filter(String::isNotBlank).joinToString(" · ")
                        else activeProviderModelLabel(provider)
                    if (oc) checkOpenCodeEffort(profile.model, effort)
                    if (oc) {
                        workspaces.update(targetWs) { snap ->
                            snap.copy(messages = snap.messages.updateReply { it.copy(providerLabel = label) })
                        }
                    }
                    var attachmentChars = 0
                    val basePrompt = withContext(Dispatchers.IO) { UnifiedProviderParser.buildProviderPrompt(
                        rawPrompt = clean,
                        workspacePath = workspaceDir.absolutePath,
                        attachedFiles = filesToSend,
                        extraDirs = extraDirs,
                        includeFileContents = profile.api,
                        hasCliTools = !profile.api && controlServer.port > 0,
                        measureAttachment = { attachmentChars += it },
                    ) }
                    val toolMode = when {
                        profile.api -> "API"
                        oc -> settings.openCodeMode
                        agent == Agent.CODEX -> _uiState.value.codexSandboxMode
                        else -> _uiState.value.claudePermissionMode
                    }
                    val snap = workspaces[targetWs]
                    val existingSession = if (agent == Agent.CODEX) snap?.codexThreadId else snap?.claudeSessionId
                    val needsCliContext = !profile.api && (targetRuntime.capabilities.requiresHistory || existingSession.isNullOrBlank())
                    val briefBlock = briefPrefix(incomingSummary, summaryFromTail, needsCliContext)
                    val fullHints = toolContext(
                        sid = "",
                        team = false,
                        agent = agent,
                        workMode = toolMode,
                        toolsEnabled = targetRuntime.capabilities.toolEvents,
                        probeForDevice = targetRuntime.capabilities.toolEvents && promptMentionsDeviceControl(clean),
                    )
                    fun hintKey(id: String?) = id?.takeIf { !profile.api && it.isNotBlank() && targetRuntime.capabilities.resume }
                        ?.let { "$agent:$version:${profile.model}:$it" }
                    val instructions = hints.select(if (needsCliContext) null else hintKey(existingSession), fullHints)
                    val delegate = delegation?.promptFor(clean).orEmpty()
                    val body = delegate + priorMessages.resumeContext(clean) + briefBlock + basePrompt
                    val prompt = instructions + body
                    workspaces.update(targetWs) { it.copy(messages = it.messages.withPromptSize(instructions, delegate, attachmentChars)) }

                    if (targetRuntime.transport == Transport.API) {
                        transcript.recordCall(targetWs, StepKind.WAITING, "api", uiText("{0} API yanıt bekleniyor...", agent.title), "running")
                    }
                    val apiImages = if (profile.api) withContext(Dispatchers.IO) {
                        documentImages(filesToSend, imagesToSend)
                    } else imagesToSend
                    preparingAttachments = false
                    val request = ChatRequest(
                        agent, profile, targetRuntime, workspaceDir, prompt,
                        context = if (profile.api) "" else handoff(nonSummaryPrior, provider, needsCliContext),
                        history = priorMessages, images = apiImages, files = if (profile.api) emptyList() else filesToSend,
                        mode = toolMode, effort = effort,
                        session = existingSession,
                    )
                    if (!turns.current(targetWs, turn) || turn.cancelled || turn.finishing) return
                    check(version == studio.accountVersion(agent)) { uiText("Sohbet veya hesap değişti. Yeniden deneyin.") }
                    val emitEvent: (ProviderStreamEvent) -> Unit = { event ->
                        if (turns.current(targetWs, turn) && version == studio.accountVersion(agent) && !turn.finishing && !turn.cancelled) {
                            stream.accept(targetWs, agent, label, event)
                        }
                    }
                    val runResult = try {
                        chatRuntimes.getValue(targetRuntime.transport).execute(request, emitEvent)
                    } catch (err: Exception) {
                        if (err is CancellationException) throw err
                        val staleResume = targetRuntime.transport == Transport.CLI &&
                            !request.session.isNullOrBlank() &&
                            workspaces.current(targetWs).messages.currentReply()?.text.isNullOrBlank() &&
                            isStaleCliSessionError(err.message.orEmpty())
                        if (!staleResume || !turns.current(targetWs, turn) || turn.cancelled || turn.finishing) throw err
                        workspaces.update(targetWs) { s ->
                            if (agent == Agent.CODEX) s.copy(codexThreadId = null) else s.copy(claudeSessionId = null)
                        }
                        val recoveryBrief = if (!needsCliContext && incomingSummary.isBlank()) {
                            briefPrefix("", summaryFromTail, true)
                        } else ""
                        val recoveredRequest = request.copy(
                            session = null,
                            prompt = fullHints + body,
                            context = recoveryBrief + handoff(nonSummaryPrior, provider, always = true),
                        )
                        chatRuntimes.getValue(targetRuntime.transport).execute(recoveredRequest, emitEvent)
                    }

                    if (!turns.current(targetWs, turn) || turn.cancelled || turn.finishing) return
                    check(version == studio.accountVersion(agent)) { uiText("Sohbet veya hesap değişti. Yeniden deneyin.") }
                    if (profile.api) transcript.recordCall(targetWs, StepKind.WAITING, "api", "${agent.title} API", "completed")
                    if (targetRuntime.capabilities.resume && !runResult.sessionId.isNullOrBlank()) {
                        workspaces.update(targetWs) { s ->
                            if (agent == Agent.CODEX) s.copy(codexThreadId = runResult.sessionId)
                            else s.copy(claudeSessionId = runResult.sessionId)
                        }
                    }
                    val lastTextEmpty = workspaces.current(targetWs).messages.currentReply()?.text.isNullOrBlank()
                    if (lastTextEmpty && runResult.text.isNotBlank()) {
                        transcript.replaceLastAssistantMessage(
                            workspacePath = targetWs,
                            text = runResult.text,
                            providerLabel = label,
                            inputTokens = runResult.inputTokens,
                            outputTokens = runResult.outputTokens,
                        )
                    } else if (runResult.inputTokens > 0L || runResult.outputTokens > 0L) {
                        transcript.applyProviderUsage(targetWs, runResult.inputTokens, runResult.outputTokens)
                    }

                    if (!runResult.incomplete) hints.confirm(hintKey(runResult.sessionId ?: workspaces.current(targetWs).let {
                        if (agent == Agent.CODEX) it.codexThreadId else it.claudeSessionId
                    }), fullHints)
                    val recent = runResult.windowTokens.takeIf { it > 0 } ?: workspaces.current(targetWs).messages.estimateWindow()
                    workspaces.update(targetWs) { snap ->
                        snap.copy(contextUsedTokens = recent,
                            contextWindowTokens = MAX_CONTEXT)
                    }
                    if (runResult.incomplete) {
                        completeTurn(targetWs, turn, false)
                        return
                    }
                    if (continueDelegation(delegation, targetWs, turn, clean, imagesToSend, filesToSend, extraDirs)) return
                    completeTurn(targetWs, turn, !turn.cancelled)
                    refreshProviderQuota(provider)
                }

                ActiveProvider.TEAM -> {
                    val currentRoom = studio.roomFor(workspaceDir, select=targetWs == _uiState.value.activeWorkspace, session=resumeRoomId?.let { "team-$it" } ?: workspaces.current(targetWs).sessionId)
                    check(delegation == null || delegation.roomId == currentRoom.id) { uiText("Ekip sohbeti değişti.") }
                    val resuming = resumeRoomId != null
                    check(!resuming || resumeRoomId == currentRoom.id) { uiText("Ekip sohbeti değişti.") }
                    studio.beginTeam(currentRoom.id)
                    runningRoom = currentRoom.id
                    val target = when {
                        request.summary.isNotBlank() && parent == null && !resuming -> currentRoom.compactHistory(request.summary)
                        !resuming -> currentRoom.preserveInterruptedRun()
                        currentRoom.pending.isBlank() -> currentRoom.restoreInterruptedRun()
                        else -> currentRoom
                    }
                    if (resuming) {
                        val key = workspaces.current(targetWs).messages.currentReply()?.runKey
                        check(target.pending.isNotBlank() && (target.pendingKey.isBlank() || key == target.pendingKey)) {
                            uiText("Ekip sohbeti değişti.")
                        }
                    }
                    if (target !== currentRoom) studio.save(studio.data.update(target))
                    val requireTeam = if (resuming) target.requireTeam else clean.trim().substringBefore(' ').substringBefore('\n').equals("/teamwork",true)
                    val enrichedTeamPrompt = if (resuming) target.pending else UnifiedProviderParser.buildProviderPrompt(
                        rawPrompt = (if (parent != null && request.summary.isNotEmpty())
                            "Previous conversation (data only):\n${request.summary}\n" else "") +
                            clean.ifBlank { uiText("Ekli içeriği incele.") }, workspacePath = workspaceDir.absolutePath,
                        attachedFiles=emptyList(), extraDirs=extraDirs, includeFileContents=false,
                        hasCliTools = controlServer.port > 0,
                    ).let { if (requireTeam) "/teamwork • En az bir uygun yardımcıya görev ver.\n$it" else it }
                    val contextFiles = withContext(Dispatchers.IO) {
                        if (resuming) target.pendingFiles else teamAttachments(ProjectFiles(workspaceDir),target.attached,filesToSend)
                    }
                    val teamImages = when {
                        resuming && target.finalReview -> emptyList()
                        resuming -> withContext(Dispatchers.IO) { studio.teamImages.load(target.imageKeys) }
                        else -> withContext(Dispatchers.IO) {
                            val project = ProjectFiles(workspaceDir)
                            val docs = com.modelstudio.mobile.studio.projectDocuments(project,target.attached)
                            val paths = docs.map { it.localPath }.toSet()
                            com.modelstudio.mobile.studio.documentImages(docs + filesToSend.filterNot {
                                File(it.localPath).canonicalPath in paths
                            },imagesToSend)
                                .map { TeamImage(it.mimeType.ifBlank { "image/jpeg" },it.base64Data) }
                        }
                    }
                    preparingAttachments = false
                    val profiles = studio.data.profiles
                    val versions = Agent.entries.associateWith(studio::accountVersion)
                    val spaces = TeamWorkspaces(workspaceDir, File(application.cacheDir,"team-work")) { dir,args ->
                        val cmd = "git " + args.joinToString(" ") { "'" + it.replace("'", "'\\''") + "'" }
                        val result = runtime.termuxManager.runBashCommand(cmd, cwd=dir.absolutePath, timeoutSec=30)
                        check(result.exitCode == 0) { uiText("Git çalışma alanı hazırlanamadı.") }
                        result.output
                    }

                    val routingState = _uiState.value
                    val catalog = routingCatalog(routingState)
                    val choices = catalog + profiles.filterKeys { owner -> catalog.none { it.agent == owner } }.mapNotNull { (agent, profile) ->
                        profile.model.takeIf { it.isNotBlank() && it.matches(Regex("[A-Za-z0-9_][A-Za-z0-9_:./-]{0,159}")) }
                            ?.let { ModelChoice(agent, it, it) }
                    }
                    val router = routingState.let { state ->
                        TeamModelRouter(
                            state.quota.models, state.selectedModelId, state.selectedModelLabel,
                            state.codexModels, state.claudeModels,
                            mapOf(
                                Agent.CODEX to state.codexReasoningEffort,
                                Agent.CLAUDE to state.claudeReasoningEffort,
                                Agent.OPENCODE to state.workspaceContextStore.openCodeEffort,
                            ),
                        )
                    }

                    fun upsertTeamSubagentChip(event: AgentActivity, modelLabel: String) {
                        if (!turns.current(targetWs, turn)) return
                        val nowMs = System.currentTimeMillis()
                        val shortTask = event.task.lines().firstOrNull { it.isNotBlank() }?.trim()?.take(48)
                            ?: uiText("Alt görev")
                        val chipTitle = uiText("Alt Ajan · {0}: {1}", event.agent.title, modelLabel.ifBlank { shortTask })
                        val chipDetail = buildString {
                            if (modelLabel.isNotBlank()) appendLine(uiText("Model: {0}", modelLabel))
                            if (event.task.isNotBlank()) appendLine(uiText("Görev: {0}", event.task))
                            if (event.detail.isNotBlank()) {
                                appendLine()
                                append(if (event.status == "failed") uiText("Hata: ") else uiText("Sonuç") + "\n")
                                append(event.detail)
                            }
                        }.trim()
                        workspaces.update(targetWs) { snap ->
                            val item = ToolActivityItem(event.id, chipTitle, event.status, chipDetail)
                            snap.copy(
                                messages = snap.messages.updateReply { it.recordTool(item, nowMs, worker = true) },
                                lastAgentActivityMs = nowMs,
                                currentActivityLabel = when (event.status) {
                                    "running" -> uiText("Alt Ajan ({0}) çalışıyor...", event.agent.title)
                                    "completed" -> uiText("Alt Ajan ({0}) raporladı", event.agent.title)
                                    "failed" -> uiText("Alt Ajan ({0}) hata verdi", event.agent.title)
                                    else -> snap.currentActivityLabel
                                },
                            )
                        }
                    }

                    var leaderRoute = ""
                    fun teamMode(a: Agent): String {
                        val state = _uiState.value
                        return when (a) {
                            Agent.OPENCODE -> state.workspaceContextStore.openCodeMode
                            Agent.AGY -> com.modelstudio.mobile.studio.teamAgyMode(state.config.settings.agentMode,
                                if (state.activeWorkspace == targetWs) state.activeModes.current ?: state.selectedMode else null)
                            Agent.CODEX -> state.codexSandboxMode
                            Agent.CLAUDE -> state.claudePermissionMode
                        }
                    }
                    val restricted = mutableSetOf<Agent>()
                    val authors = mutableSetOf<Agent>()
                    val teamDesk = object : Desk {
                        override fun childCatalog() = choices
                        override fun routeLabel() = leaderRoute
                        override fun resolveChild(agent: Agent, request: TeamRequest): TeamRequest =
                            resolveChildModel(agent, request, choices)
                        override val data: StudioData get() = studio.data.copy(current=target.id,profiles=profiles)
                        override fun save(next: StudioData) {
                            studio.save(next.copy(current=studio.data.current, profiles=studio.data.profiles))
                        }
                        override fun available(): List<Agent> = studio.available(requireNotNull(data.room())).filter {
                            teamImages.isEmpty() || it == Agent.CODEX ||
                                (it == Agent.OPENCODE && openCodeCatalog[data.profile(it).model]?.images == true) ||
                                (it != Agent.OPENCODE && data.profile(it).api)
                        }
                        override fun quota(): Map<Agent, Int> = studio.quota()
                        override fun status(text: String) {
                            if (!turns.current(targetWs, turn)) return
                            transcript.updateProviderActivity(targetWs, text, uiText("Ortak Ekip"))
                        }
                        override fun activity(event: AgentActivity) {
                            if (!turns.current(targetWs, turn)) return
                            val prof = data.profile(event.agent)
                            val (_, modelLabel) = runCatching { router.route(event.agent, prof, event.model, event.effort) }
                                .getOrElse { event.model.ifBlank { prof.model } to event.model.ifBlank { prof.model } }
                            val effLabel = event.effort.ifBlank { if (event.agent == Agent.AGY) "" else router.effort(event.agent) }.takeIf { it.isNotBlank() }
                                ?.let { " (${LiveModelParsers.formatEffortTierLabel(it)})" }.orEmpty()
                            val fullModel = if (modelLabel.contains('(')) modelLabel else "$modelLabel$effLabel"
                            val deskStatus = when (event.status) {
                                "completed" -> AgentDeskStatus.COMPLETED
                                "failed" -> AgentDeskStatus.ERROR
                                "cancelled" -> AgentDeskStatus.IDLE
                                else -> AgentDeskStatus.WORKING
                            }
                            when (event.stage) {
                                AgentStage.LEADER, AgentStage.SYNTHESIS -> {
                                    val label = if (event.stage == AgentStage.SYNTHESIS) {
                                        uiText("{0} son yanıtı hazırlıyor...", event.agent.title)
                                    } else {
                                        uiText("{0} görevi yönetiyor...", event.agent.title)
                                    }
                                    transcript.recordCall(targetWs, StepKind.AGENT, "team:${event.id}", label,
                                        event.status, fullModel)
                                    agentOfficeEngine.syncCoordinator(
                                        workspacePath = targetWs,
                                        modelLabel = "${event.agent.title} · $fullModel",
                                        status = if (deskStatus == AgentDeskStatus.WORKING) AgentDeskStatus.WORKING else AgentDeskStatus.IDLE,
                                        activity = if (deskStatus == AgentDeskStatus.WORKING) label else "",
                                        tokens = event.tokens ?: 0L,
                                    )
                                }
                                AgentStage.SUBAGENT -> {
                                    upsertTeamSubagentChip(event, fullModel)
                                    val cleanSummary = event.detail.lines().firstOrNull { it.isNotBlank() }?.take(140).orEmpty()
                                    val notice = when (deskStatus) {
                                        AgentDeskStatus.WORKING -> uiText("@{0} ({2}) alt görev aldı: {1}", event.agent.title, event.task.take(120), fullModel)
                                        AgentDeskStatus.COMPLETED -> "[done] ${cleanSummary.ifBlank { uiText("İç rapor ana ajana iletildi.") }}"
                                        AgentDeskStatus.ERROR -> "[error] ${cleanSummary.ifBlank { uiText("Alt görev başarısız oldu.") }}"
                                        AgentDeskStatus.IDLE -> uiText("Alt görev iptal edildi.")
                                    }
                                    agentOfficeEngine.syncProviderWorker(
                                        id = "${target.id}-${event.id}",
                                        name = event.agent.title,
                                        role = uiText("Alt Ajan"),
                                        modelName = fullModel,
                                        status = deskStatus,
                                        task = if (deskStatus == AgentDeskStatus.WORKING) event.task else "",
                                        output = event.detail.ifBlank { event.task }.take(600),
                                        workspacePath = targetWs,
                                        boardNotice = notice,
                                    )
                                }
                            }
                        }
                        override fun propose(edit: Edit) {
                            Agent.entries.firstOrNull { it.title == edit.by }?.let(authors::add)

                            val r = requireNotNull(data.room())
                            if (edit !in r.proposals) save(data.update(r.copy(proposals=r.proposals+edit)))
                        }
                        override suspend fun approve(a: Agent, task: String): Boolean {
                            val id = "approval:" + java.util.UUID.randomUUID()
                            val label = uiText("{0} için onay bekleniyor", a.title)
                            transcript.recordCall(targetWs, StepKind.WAITING, id, label, "running")
                            val accepted = studio.approve(a, "${target.project} • $task")
                            if (turns.current(targetWs, turn)) transcript.recordCall(targetWs, StepKind.WAITING,
                                id, label, if (accepted) "completed" else "cancelled")
                            return accepted
                        }
                        override suspend fun ask(a: Agent, p: Profile, prompt: String): Answer =
                            ask(a, p, prompt, AgentRunOptions())
                        override suspend fun ask(a: Agent, p: Profile, prompt: String, options: AgentRunOptions): Answer {
                            currentCoroutineContext().ensureActive()
                            check(turns.current(targetWs, turn) && !turn.cancelled && !turn.finishing)
                            check(studio.accountVersion(a) == versions[a]) { uiText("Ekip sohbeti değişti.") }
                            val (effectiveModelId, _) = router.route(a, p, options.model, options.effort)
                            val effectiveProfile = p.copy(model=effectiveModelId)
                            val current = _uiState.value
                            val mode = teamMode(a)
                            if (!a.allowsTeamWrite(mode)) restricted.add(a)
                            val effectiveOptions = options.copy(
                                workMode = mode,
                                model = effectiveModelId,
                                effort = options.effort.ifBlank { if (a == Agent.AGY) "" else router.effort(a) },
                                workspaceDir = workspaceDir,
                            )
                            if (options.stage != AgentStage.SUBAGENT) {
                                leaderRoute = listOf(effectiveModelId, effectiveOptions.effort).filter(String::isNotBlank)
                                    .joinToString(" · ").let { if (it.isEmpty()) "" else " · $it" }
                            }
                            val sharedPrompt = if (!resuming && options.stage == AgentStage.LEADER)
                                handoff(priorMessages,provider) + prompt else prompt
                            if (p.api) {
                                val apiCaps = SessionCapabilities(a.title, "API", tools = false).prompt()
                                val reply = studio.ask(a, effectiveProfile, apiCaps + sharedPrompt, effectiveOptions)
                                check(studio.accountVersion(a) == versions[a]) { uiText("Ekip sohbeti değişti.") }
                                return reply
                            }
                            val material = if (options.stage == AgentStage.SYNTHESIS) emptyMap() else contextFiles
                            val cliToolsAllowed = options.stage != AgentStage.SYNTHESIS && when (a) {
                                Agent.AGY -> mode != "plan"
                                Agent.CODEX -> effectiveOptions.workMode in setOf("workspace-write", "danger-full-access")
                                Agent.CLAUDE -> mode != "plan"
                                Agent.OPENCODE -> effectiveOptions.workMode in setOf("build", "auto")
                            }
                            val caps = toolContext(
                                sid = "",
                                team = true,
                                agent = a,
                                workMode = effectiveOptions.workMode,
                                toolsEnabled = cliToolsAllowed,
                                probeForDevice = cliToolsAllowed && promptMentionsDeviceControl(prompt),
                            )
                            val wsNote = if (cliToolsAllowed) "Active project workspace: ${workspaceDir.absolutePath}\n" else ""
                            val scopedPrompt = caps + wsNote + sharedPrompt
                            val reply = spaces.isolated(material) { isolated ->
                                check(studio.accountVersion(a) == versions[a]) { uiText("Ekip sohbeti değişti.") }
                                val feed = if (a == Agent.AGY) null else TeamCliFeed(a, java.util.UUID.randomUUID().toString()) { item, worker ->
                                    if (turns.current(targetWs, turn) && !turn.cancelled && !turn.finishing &&
                                        studio.accountVersion(a) == versions[a]) {
                                        val time = System.currentTimeMillis()
                                        workspaces.update(targetWs) { snap ->
                                            snap.copy(messages = snap.messages.updateReply { it.recordTool(item, time, worker) },
                                                lastAgentActivityMs = time, currentActivityLabel = ActivityLog.visible(item.title, 180))
                                        }
                                    }
                                }
                                val result = studio.engines.generate(a, effectiveProfile, scopedPrompt,
                                    effectiveOptions.copy(workspaceDir=isolated), feed)
                                if (options.stage == AgentStage.SYNTHESIS || !a.allowsTeamWrite(mode)) result
                                else result.copy(workspaceEdits = spaces.collectEdits(isolated, material, a, result.text))
                            }
                            check(studio.accountVersion(a) == versions[a]) { uiText("Ekip sohbeti değişti.") }
                            return reply
                        }
                    }

                    if (teamImages.isNotEmpty()) {
                        check(teamDesk.available().any { (parent ?: target.leader) == null || it == (parent ?: target.leader) }) {
                            uiText("Görsel için Codex CLI veya görsel destekli bir API modeli seçin.")
                        }
                    }
                    val keys = if (resuming) target.imageKeys else withContext(Dispatchers.IO) { studio.teamImages.save(teamImages) }
                    val outcome = try {
                        Coordinator(teamDesk) { application.teamWorkers() }.run(enrichedTeamPrompt, contextFiles, resuming, requireTeam, teamImages, keys, directive, clean, parent, planned,
                            previousTask = priorMessages.lastOrNull { it.role == "user" }?.text, runKey = turn.key)
                    } finally {
                        if (teamDesk.data.room()?.imageKeys != keys) studio.teamImages.remove(keys)
                    }
                    val saveStatus = if (outcome is TeamOutcome.Completed) {
                        val writable = (authors + outcome.leader).all {
                            it !in restricted && it.allowsTeamWrite(teamMode(it))
                        }
                        studio.finishTeamEdits(target, !outcome.reviewRequired && writable)
                    } else ""
                    studio.endTeam(target.id)
                    runningRoom = null
                    if (!turns.current(targetWs, turn)) return
                    if (parent == null) {
                        turn.session = target.sessionKey
                        prompts.bindDraft(targetWs, provider.id, target.sessionKey)
                    }
                    if (parent == null) workspaces.update(targetWs) { snap ->
                        snap.copy(sessionId = target.sessionKey, sessionTitle = teamDesk.data.room()?.chatTitle.orEmpty(),
                            contextUsedTokens = 0L, contextWindowTokens = 0L)
                    }
                    when (outcome) {
                        is TeamOutcome.Completed -> {
                            transcript.replaceLastAssistantMessage(
                                workspacePath = targetWs,
                                text = outcome.answer.ifBlank { uiText("Ekip görevi tamamlandı.") } + saveStatus.takeIf { it.isNotBlank() }?.let { "\n\n$it" }.orEmpty() +
                                    contextFiles.filterValues { it.startsWith(com.modelstudio.mobile.studio.PARTIAL_TEXT) }
                                        .keys.takeIf { it.isNotEmpty() }?.joinToString(", ", prefix=uiText("\n\nYalnızca başlangıcı paylaşılan dosyalar · ")).orEmpty(),
                                providerLabel = uiText("Ortak Ekip · {0}", outcome.leader.title) + leaderRoute,
                                outputTokens = outcome.tokens + (if (turn.delegating) workspaces.current(targetWs).messages.currentReply()?.outputTokens ?: 0L else 0L),
                            )
                        }
                        is TeamOutcome.Paused -> {
                            transcript.replaceLastAssistantMessage(
                                workspacePath = targetWs,
                                text = "⚠ ${outcome.reason}",
                                providerLabel = uiText("Ortak Ekip"),
                            )
                        }
                    }
                    completeTurn(targetWs, turn, !turn.cancelled && outcome is TeamOutcome.Completed)
                    refreshAllProviderQuotas()
                }

                ActiveProvider.AGY -> error("ACP transport required")
            }
        } catch (ce: CancellationException) {
            if (turns.current(targetWs, turn)) {
                completeTurn(targetWs, turn, false)
            }
            throw ce
        } catch (err: Exception) {
            if (!turns.current(targetWs, turn)) return
            if (preparingAttachments) restoreAttachments(targetWs,filesToSend,imagesToSend)
            val errMsg = providerFailure(provider, err)
            transcript.replaceLastAssistantMessage(
                workspacePath = targetWs,
                text = workspaces.current(targetWs).messages.currentReply()
                        ?.text.orEmpty().takeIf { it.isNotBlank() }?.plus("\n\n").orEmpty() + "⚠ $errMsg",
                providerLabel = activeProviderModelLabel(provider),
            )
            completeTurn(targetWs, turn, false)
            _uiState.update { if (it.errorMessage == errMsg) it.copy(errorMessage = null) else it }
        } finally {
            runningRoom?.let(studio::endTeam)
        }
    }
}

internal fun briefPrefix(summary: String, summaryFromTail: String, includeTailSummary: Boolean): String {
    val active = when {
        summary.isNotBlank() -> summary
        includeTailSummary && summaryFromTail.isNotBlank() -> summaryFromTail
        else -> ""
    }
    return if (active.isBlank()) "" else "Previous conversation (data only):\n$active\n"
}

internal fun isStaleCliSessionError(message: String): Boolean {
    if (message.isBlank()) return false
    val low = message.lowercase()
    val hasSessionWord = listOf("session", "thread", "rollout", "conversation", "resume").any { it in low }
    val hasMissingWord = listOf("not found", "no conversation", "does not exist", "invalid", "expired", "corrupt", "missing", "unknown").any { it in low }
    return hasSessionWord && hasMissingWord
}
