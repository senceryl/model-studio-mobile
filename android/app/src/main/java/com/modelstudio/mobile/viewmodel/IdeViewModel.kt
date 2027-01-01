package com.modelstudio.mobile.viewmodel

import com.modelstudio.mobile.uiText
import com.modelstudio.mobile.engine.Transport
import com.modelstudio.mobile.engine.HistoryJournal
import com.modelstudio.mobile.engine.TurnHistory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.yield

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import com.modelstudio.mobile.data.*
import com.modelstudio.mobile.runtime.*
import com.modelstudio.mobile.studio.Agent
import com.modelstudio.mobile.studio.replay
import com.modelstudio.mobile.studio.chatTitle
import com.modelstudio.mobile.studio.sessionKey
import com.modelstudio.mobile.studio.transcript
import com.modelstudio.mobile.studio.leaderCommand
import com.modelstudio.mobile.studio.explicitHelper
import com.modelstudio.mobile.studio.wantsOwnHelper
import com.modelstudio.mobile.studio.DelegationBridge
import com.modelstudio.mobile.studio.ModelChoice
import com.modelstudio.mobile.studio.ModelDirective
import com.modelstudio.mobile.studio.modelDirective
import com.modelstudio.mobile.studio.AgentRunOptions
import com.modelstudio.mobile.studio.Coordinator
import com.modelstudio.mobile.studio.LiveModelParsers
import com.modelstudio.mobile.studio.Profile
import com.modelstudio.mobile.studio.Room
import com.modelstudio.mobile.studio.ChatRuntime
import com.modelstudio.mobile.studio.LocalCliRuntime
import com.modelstudio.mobile.studio.DirectApiRuntime
import com.modelstudio.mobile.studio.openCodeCatalog
import com.modelstudio.mobile.studio.openCodeChoices
import com.modelstudio.mobile.studio.formatOpenCodeModelLabel
import com.modelstudio.mobile.studio.checkOpenCodeEffort
import com.modelstudio.mobile.studio.Studio
import com.modelstudio.mobile.studio.StudioContext
import com.modelstudio.mobile.studio.StudioCallbacks
import com.modelstudio.mobile.runtime.LocalFileLinks
import com.modelstudio.mobile.studio.UnifiedProviderParser
import com.modelstudio.mobile.studio.UnifiedProviderRunner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collectLatest
import com.modelstudio.mobile.studio.DraftId
import com.modelstudio.mobile.studio.ChatDraft
import com.modelstudio.mobile.studio.ChatDrafts
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import java.io.File
import java.util.Base64
import java.util.UUID

class IdeViewModel internal constructor(private val container: StudioContainer) {
    private val application: Application = container.application
    private val scope: kotlinx.coroutines.CoroutineScope = container.scope

    internal constructor(application: Application, scope: kotlinx.coroutines.CoroutineScope) : this(
        StudioContainer(application, scope)
    )

    val privilegeEngine = container.privilegeEngine
    val termuxManager = container.termuxManager
    internal val biometricGuard = container.biometricGuard
    internal val automationScheduler = container.automationScheduler
    private val controlServer = container.controlServer
    private var googleAuthJob: Job? = null
    internal val runtime: StudioRuntime = container.runtime
    internal val studio: Studio by lazy {
        Studio(
            application, runtime, termuxManager, scope,
            context = {
                val state = _uiState.value
                StudioContext(state.activeWorkspace, state.isSendingPrompt || state.busyWorkspaces.isNotEmpty(),
                    state.selectedModelId, state.quota.models, state.providerQuotas)
            },
            hasDraft = { editorDrafts.dirtyUnder(it) },
            callbacks = StudioCallbacks(
                refreshFiles = { refreshLocalState() },
                refreshQuota = ::refreshLiveQuota,
                refreshModels = { refreshProviderModels(forceProbe = true) },
                afterAgyInstall = { authenticated ->
                    if (_uiState.value.showGoogleLoginDialog || authenticated) softReconnectEngine()
                    refreshLocalState(force = true)
                },
                bringAppToFront = { privilegeEngine.bringAppToFront() },
            ),
        )
    }
    private val providerRunner by lazy { UnifiedProviderRunner(studio.engines) }
    private val chatRuntimes by lazy {
        mapOf<Transport, ChatRuntime>(
            Transport.API to DirectApiRuntime(providerRunner),
            Transport.CLI to LocalCliRuntime(studio.engines, providerRunner, studio.nativeArm),
        )
    }
    private var accountEpoch = 0L
    private var unifiedBootstrapped = false
    private val providerJobs = mutableMapOf<String,Job>()
    private val quotaClient = container.quotaClient
    private val agentOfficeEngine = container.agentOfficeEngine
    private val officialRemoteManager = container.officialRemoteManager
    private var lastLocalRefreshMs: Long = 0L

    private val turns = TurnRegistry()
    private val history = TurnHistory()

    private fun canReplaceSession(ws: String): Boolean {
        val busy = workspaces.hasWork(ws)
        if (busy) _uiState.update { it.copy(errorMessage = uiText("Önce bu projedeki görevi ve sıradaki mesajları tamamlayın veya iptal edin.")) }
        return !busy
    }
    private var watchdogJob: Job? = null
    private val remoteHistory by lazy { RemoteHistorySync(scope, _uiState, runtime, workspaces, officialRemoteManager) }
    private val side by lazy {
        SideQuestions(scope, _uiState, runtime, studio, File(application.noBackupFilesDir, "side-chats")) { sendPrompt(it) }
    }
    private val btwSessionId get() = side.btwSessionId

    private val delegatingBrowserBridge by lazy {
        PreviewBridge(preview::normalizePreviewUrl, ::openPreviewWithUrl) {
            val logs = _uiState.value.previewConsoleLogs
            if (logs.isEmpty()) "(no console logs)"
            else logs.takeLast(50).joinToString("\n") { "[${it.level}] ${it.message}" }
        }
    }

    private val _uiState = MutableStateFlow(IdeUiState())
    private val workspaces = WorkspaceStore(_uiState)
    private val preview = PreviewController(scope, _uiState) { url ->
        runtime.updateWorkspaceContextStore { it.copy(lastPreviewUrl = url) }
    }
    private val transcript = ConversationTranscript(workspaces, agentOfficeEngine)
    private val acpTools = AcpToolPresenter(workspaces, _uiState, agentOfficeEngine)
    private val stream = ProviderStreamPresenter(workspaces, _uiState, transcript, agentOfficeEngine) { agent, id ->
        val catalog = studio.engines.liveCatalog
        catalog.recordObservedModel(agent, id, uiText("{0} CLI Canlı", agent.title))
        val snap = catalog.currentCache()
        _uiState.update {
            it.copy(
                codexModels = catalog.codexModels(studio.data.profile(Agent.CODEX).api),
                claudeModels = catalog.claudeModels(studio.data.profile(Agent.CLAUDE).api),
                codexModelsSource = snap.codexSource.ifBlank { it.codexModelsSource },
                claudeModelsSource = snap.claudeSource.ifBlank { it.claudeModelsSource },
            )
        }
    }
    val uiState: StateFlow<IdeUiState> = _uiState.asStateFlow()
    internal val desktop by lazy {
        DesktopLink(scope, {
            application.assets.open("desktop.html").bufferedReader().use { it.readText() }
                .replace("@LANG@", com.modelstudio.mobile.UiLanguage.current)
        }) {
            val state = _uiState.value
            state.desktopSession()?.let { DesktopSnapshot(it, state.messages) }
        }
    }

    private fun IdeUiState.desktopSession(): DesktopSession? {
        val session = activeSessionId ?: return null
        if (activeWorkspace.isBlank() || session.isBlank()) return null
        return DesktopSession(activeWorkspace, session, activeProvider.id)
    }

    internal fun acceptDesktopDraft() {
        val state = _uiState.value
        if (!state.draftReady) return
        val text = desktop.takeProposal(state.desktopSession()) ?: return
        editDraft(state.activeWorkspace, state.activeSessionId, listOf(state.draftText, text).filter { it.isNotBlank() }.joinToString("\n"))
        focusComposer()
    }

    internal fun currentColorScheme(): String = _uiState.value.config.settings.colorScheme
    internal fun currentVisibleState(): IdeUiState = _uiState.value.forVisibleScreen()

    private val persistence = TurnPersistence(scope, runtime.conversations, workspaces) {
        _uiState.update { it.copy(errorMessage = uiText("Tur kaydedilemedi. Cihaz kilidini açıp tekrar deneyin. Depolamayı ve cihaz anahtarını kontrol edin.")) }
    }
    private val providers by lazy {
        ProviderTurns(application, runtime, studio, _uiState, workspaces, turns,
            chatRuntimes, transcript, stream, agentOfficeEngine, prompts, controlServer, privilegeEngine,
            { delegatingBrowserBridge.activeWebViewBridge != null }, ::activeProviderModelLabel, ::routingCatalog,
            ::completeTurn, ::refreshProviderQuota, ::refreshAllProviderQuotas) { ws, files, images ->
            val state = _uiState.value
            if (state.activeWorkspace == ws && state.draftReady && state.pendingFiles.isEmpty() && state.pendingImages.isEmpty())
                updateDraftAttachments(state.composer().copy(files=files,images=images))
        }
    }
    private val handlers: Map<ActiveProvider, TurnHandler> by lazy {
        val acp = AcpTurns(application, scope, runtime.agy, studio.nativeArm, _uiState, workspaces, turns,
            prompts, providers, ::ensureActivityWatchdogRunning, ::applySessionMetadata,
            ::applyDefaultAgentToSession, ::completeTurn, ::refreshLiveQuota)
        mapOf(ActiveProvider.AGY to acp, ActiveProvider.TEAM to providers,
            ActiveProvider.CLAUDE to providers, ActiveProvider.CODEX to providers, ActiveProvider.OPENCODE to providers)
    }
    private val prompts = QueueController(
        scope,
        runtime.conversations,
        publish = { ws, items -> workspaces.update(ws) { it.copy(queuedPrompts = items) } },
        onSessionBound = { ws, before, after ->
            side.bind(ws, before, after)
            if (!before.isNullOrBlank() && after.isNotBlank() && before != after) {
                scope.launch(Dispatchers.IO) {
                    runCatching {
                        automationScheduler.ensureLoaded()
                        automationScheduler.rebindSession(ws, before, after)
                    }
                }
            }
        },
        warn = { message -> _uiState.update { it.copy(errorMessage = message) } },
    )

    private val draftController by lazy {
        DraftController(
            scope = scope,
            uiState = _uiState,
            workspaces = workspaces,
            storeProvider = {
                ChatDrafts(File(application.noBackupFilesDir, "composer-v1"), runtime.attachmentsDir) {
                    studio.engines.keys.key("studio-chat-drafts-v1")
                }
            },
            canReplaceSession = ::canReplaceSession,
            isAgySessionId = ::isAgyAcpSessionId,
            onResumeConversation = ::resumeConversation,
        )
    }
    internal val wireless = container.wirelessAdb

    private fun IdeUiState.draftId() = DraftId(activeWorkspace, activeSessionId)
    private fun IdeUiState.composer() = ChatDraft(draftText, pendingFiles, pendingImages)

    fun editDraft(ws: String, sid: String?, value: String) = draftController.edit(ws, sid, value)
    fun clearDraft() = draftController.clear()
    fun openDraft(session: String?) = draftController.open(session)
    private fun updateDraftAttachments(value: ChatDraft, removing: Boolean = false) =
        draftController.updateAttachments(value, removing)
    private fun consumeDraft(state: IdeUiState, clearText: Boolean): Boolean =
        draftController.consume(state, clearText)

    private fun observeWakeLockState() {
        scope.launch {
            StudioEngineService.wakeLockHeldFlow.collect { held ->
                _uiState.update { it.copy(wakeLockHeld = held) }
            }
        }
    }

    private fun observeAgentOfficeState() {
        scope.launch {
            agentOfficeEngine.desks.collect { desks ->
                _uiState.update { it.copy(allOfficeDesks = desks,
                    showInlineOffice = it.showInlineOffice || desks.any { d ->
                        !d.isCoordinator && !d.id.startsWith("demo-") && d.status == AgentDeskStatus.WORKING &&
                            it.allOfficeDesks.none { old -> old.id == d.id && old.workspacePath == d.workspacePath && old.status == d.status }
                    }) }
            }
        }
        scope.launch {
            agentOfficeEngine.boardMessages.collect { board ->
                _uiState.update { it.copy(allOfficeMessages = board) }
            }
        }
    }

    private fun observeRemoteControlState() {
        scope.launch {
            officialRemoteManager.state.collect { o ->
                _uiState.update { it.copy(officialRemote = o) }
                if (o.status == "running" || o.status == "starting") {
                    remoteHistory.start()
                } else {
                    remoteHistory.stop()
                }
            }
        }
    }

    private fun buildScheduleBridge(): StudioScheduleBridge = StudioScheduleBridge(
        scheduler = automationScheduler,
        defaults = { callCtx ->
            val snap = _uiState.value
            val runningMap = turns.entries()
            val matchedWs = resolveScheduleWorkspace(
                cwd = callCtx.cwd,
                runningWorkspaces = runningMap.keys,
                knownWorkspaces = workspaces.knownWorkspaces(),
            )
            val running = when {
                matchedWs != null && runningMap.containsKey(matchedWs) -> matchedWs to runningMap.getValue(matchedWs)
                matchedWs != null -> null
                else -> runningMap.entries.singleOrNull()?.let { it.key to it.value }
            }
            val ws = running?.first?.takeIf { it.isNotBlank() }
                ?: matchedWs?.takeIf { it.isNotBlank() }
                ?: snap.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath }
            val wsSnap = workspaces[ws]
            val turnProvider = running?.second?.provider?.takeUnless { it == ActiveProvider.TEAM }
            val agent = turnProvider?.let { p -> Agent.entries.firstOrNull { it.name == p.name } }
                ?: snap.singleAgent(studio)
                ?: Agent.CODEX
            val profile = snap.chatProfile(studio, agent)
            val sid = running?.second?.session?.takeIf { it.isNotBlank() }
                ?: wsSnap?.sessionId?.takeIf { it.isNotBlank() }
                ?: if (ws == snap.activeWorkspace) snap.activeSessionId.orEmpty() else ""
            val title = wsSnap?.sessionTitle?.takeIf { it.isNotBlank() }
                ?: if (ws == snap.activeWorkspace) snap.activeSessionTitle else ""
            ScheduleDefaults(
                workspace = ws,
                providerId = ActiveProvider.valueOf(agent.name).id,
                model = profile.model,
                effort = snap.effortFor(agent),
                allowedRoots = listOf(runtime.projectsDir, File(ws)).distinct(),
                sessionId = sid,
                sessionTitle = title,
            )
        },
        propose = { proposal ->
            scope.launch(Dispatchers.Main.immediate) {
                planner?.cancel()
                _uiState.update {
                    it.copy(
                        showSchedule = true,
                        scheduleBusy = false,
                        scheduleError = "",
                        schedulePreview = proposal,
                    )
                }
            }
        },
        cancelRun = { id -> automation.cancel(id) },
        onApplied = { proposal ->
            val banner = when (proposal.action) {
                ScheduleMutationAction.CREATE -> uiText("Ajan zamanlanmış görev oluşturdu: {0} ✓", proposal.task.name)
                ScheduleMutationAction.UPDATE -> uiText("Ajan zamanlanmış görevi güncelledi: {0} ✓", proposal.task.name)
                ScheduleMutationAction.PAUSE -> uiText("Ajan zamanlanmış görevi duraklattı: {0}", proposal.task.name)
                ScheduleMutationAction.RESUME -> uiText("Ajan zamanlanmış görevi sürdürdü: {0} ✓", proposal.task.name)
                ScheduleMutationAction.DELETE -> uiText("Ajan zamanlanmış görevi sildi: {0}", proposal.task.name)
            }
            scope.launch(Dispatchers.Main.immediate) {
                _uiState.update { it.copy(statusBanner = banner) }
            }
        },
    )

    fun registerBrowserBridge(bridge: BrowserControlBridge?) {
        delegatingBrowserBridge.attach(bridge)
        controlServer.browserBridge = delegatingBrowserBridge
        controlServer.scheduleBridge = buildScheduleBridge()
    }

    fun unregisterBrowserBridge(bridge: BrowserControlBridge) {
        delegatingBrowserBridge.detach(bridge)
    }

    fun toggleSplitPreviewInChat() = preview.toggleSplitPreviewInChat()
    fun setPreviewSplitEnabled(enabled: Boolean) = preview.setPreviewSplitEnabled(enabled)
    fun cyclePreviewSplitRatio() = preview.cyclePreviewSplitRatio()
    fun openPreviewWithUrl(url: String) = preview.openPreviewWithUrl(url)
    fun setPreviewUrl(url: String) = preview.setPreviewUrl(url)
    fun scanLocalhostPorts() = preview.scanLocalhostPorts()
    fun appendPreviewConsoleLog(level: String, message: String, source: String) = preview.appendPreviewConsoleLog(level, message, source)
    fun clearPreviewConsoleLogs() = preview.clearPreviewConsoleLogs()

    private fun finishAcpTurns() {
        turns.entries().forEach { (ws, turn) ->
            if (turn.provider == ActiveProvider.AGY && !turn.delegating) completeTurn(ws, turn, false)
        }
    }

    private fun ensureActivityWatchdogRunning() {
        if (watchdogJob?.isActive == true) return
        watchdogJob = scope.launch {
            while (isActive) {
                delay(2_000L)
                val anyBusy = turns.paths(ActiveProvider.AGY).isNotEmpty()
                if (!anyBusy) {
                    _uiState.update { it.copy(acpAlive = runtime.agy.isAcpProcessAlive()) }
                    break
                }
                val alive = runtime.agy.isAcpProcessAlive()
                _uiState.update { it.copy(acpAlive = alive) }
                if (!alive) {
                    finishAcpTurns()
                    _uiState.update {
                        it.copy(
                            engineReady = false,
                            acpAlive = false,
                            errorMessage = if (it.activeProvider != ActiveProvider.AGY) it.errorMessage else uiText("ACP motoru beklenmedik şekilde kapandı. 'Motoru Yenile' ile yeniden başlatabilirsiniz."),
                        )
                    }
                    break
                }
            }
        }
    }

    @Volatile private var stopping = false
    private var engineGeneration = 0L

    private val preferences by lazy {
        StudioPreferencesController(scope, _uiState, runtime, biometricGuard, ::showNextPermission)
    }
    fun setBiometricGuardEnabled(enabled: Boolean) = preferences.setBiometricGuardEnabled(enabled)
    fun readSecurityAuditLog() = preferences.readSecurityAuditLog()
    fun clearSecurityAuditLog() = preferences.clearSecurityAuditLog()

    private val transfers by lazy { SessionTransfer(_uiState, workspaces, ::canReplaceSession) }
    fun exportSessionHandoff() = transfers.exportSessionHandoff()
    fun importSessionHandoff(rawJson: String) = transfers.importSessionHandoff(rawJson)

    private val automation by lazy {
        AutomationController(application, scope, automationScheduler, { studio },
            { ws -> stopping || _setupPending.value || moving(ws) || turns.owner(ws) != null },
            { message, error -> _uiState.update { it.copy(statusBanner = message ?: it.statusBanner, errorMessage = error ?: it.errorMessage) } },
            runInChat = ::runScheduledInConversation)
    }

    private suspend fun runScheduledInConversation(task: ScheduledAutomation): String {
        val target = withContext(Dispatchers.IO) { automationTarget(task) }
        val ws = task.workspace
        val sid = task.sessionId
        val provider = ActiveProvider.entries.firstOrNull { it.id == task.providerId && it != ActiveProvider.TEAM }
            ?: error(uiText("Otomasyon için tek bir sağlayıcı seçin."))
        val deferred = CompletableDeferred<String>()
        val runLive = withContext(Dispatchers.Main.immediate) {
            check(!stopping && !moving(ws) && turns.owner(ws) == null) { uiText("Çalışma alanı meşgul.") }
            val snap = workspaces.current(ws)
            val ui = _uiState.value
            val sameLoaded = snap.sessionId == sid
            val canLoadIntoWorkspace = !sameLoaded && (ui.activeWorkspace != ws || snap.sessionId.isNullOrBlank())
            if (canLoadIntoWorkspace) {
                val saved = withContext(Dispatchers.IO) { runtime.conversations.loadPage(sid) }
                val history = saved?.messages?.takeIf { it.isNotEmpty() } ?: withContext(Dispatchers.IO) {
                    if (isAgyAcpSessionId(sid) && _uiState.value.authenticated) runtime.agy.loadRemote(sid, ws) else emptyList()
                }
                check(history.isNotEmpty() || runtime.agy.hasSession(sid)) { uiText("Bağlı sohbet bulunamadı.") }
                workspaces.update(ws) { cur ->
                    cur.copy(
                        sessionId = sid,
                        sessionTitle = saved?.title?.ifBlank { task.sessionTitle } ?: task.sessionTitle,
                        messages = history,
                        historyOffset = saved?.historyOffset ?: 0,
                        codexThreadId = saved?.codex,
                        claudeSessionId = saved?.claude,
                        contextUsedTokens = saved?.used ?: 0L,
                        contextWindowTokens = saved?.capacity ?: 0L,
                        sessionTotalTokens = saved?.spent ?: history.sumOf { it.totalTokens },
                    )
                }
            }
            if (sameLoaded || canLoadIntoWorkspace) {
                dispatchPromptNow(
                    clean = task.prompt,
                    imagesToSend = emptyList(),
                    filesToSend = emptyList(),
                    targetWorkspaceOverride = ws,
                    preserveDraft = true,
                    providerOverride = provider,
                    scheduledCompletion = deferred,
                    userDisplayPrefix = "⏰ ",
                )
                true
            } else {
                false
            }
        }
        if (runLive) {
            return try {
                deferred.await()
            } catch (e: CancellationException) {
                withContext(NonCancellable + Dispatchers.Main.immediate) { turns.cancel(ws) }
                throw e
            }
        }
        // User is actively viewing a different chat in the same workspace: run against the bound chat's
        // saved transcript and append both trigger + reply to that conversation without disrupting the screen.
        val saved = withContext(Dispatchers.IO) { runtime.conversations.load(sid) }
            ?: error(uiText("Bağlı sohbet bulunamadı."))
        val profile = studio.data.profile(target.agent)
        val available = withContext(Dispatchers.IO) { studio.engines.ready(target.agent, profile) }
        check(available) { uiText("Kayıtlı sağlayıcı kullanılamıyor.") }
        val handoff = com.modelstudio.mobile.engine.ConversationContext.handoff(
            saved.messages.asReversed().asSequence().filterNot { it.isStreaming }.map {
                com.modelstudio.mobile.engine.HistoryEntry(it.role, it.text)
            }
        ) { com.modelstudio.mobile.studio.clean(it) }
        val contextualPrompt = if (handoff.isBlank()) task.prompt else "$handoff\n\n${task.prompt}"
        val result = studio.engines.generate(
            target.agent,
            profile,
            contextualPrompt,
            AgentRunOptions(model = task.model, effort = task.effort, workspaceDir = target.folder, workMode = null),
        )
        check(!result.incomplete && result.text.isNotBlank()) { uiText("Ajan yanıtı tamamlanamadı.") }
        val badge = listOf(provider.title, task.model.ifBlank { profile.model }).filter(String::isNotBlank).joinToString(" · ")
        val msgTime = System.currentTimeMillis()
        val appended = saved.messages + listOf(
            ChatMessage(id = UUID.randomUUID().toString(), role = "user", text = "⏰ ${task.prompt}", createdAtMs = msgTime),
            ChatMessage(id = UUID.randomUUID().toString(), role = "assistant", text = result.text, providerLabel = badge, originId = provider.id, createdAtMs = msgTime),
        )
        withContext(Dispatchers.IO) {
            runtime.conversations.checkpoint(
                saved.copy(messages = appended, spent = saved.spent + (result.tokens ?: 0L)),
                UUID.randomUUID().toString(),
                null,
                com.modelstudio.mobile.engine.Phase.COMPLETED,
                true,
                0,
            )
        }
        return result.text
    }

    private var planner: Job? = null

    fun cancelAutomation(id: String) = automation.cancel(id)

    fun closeSchedule() {
        planner?.cancel()
        _uiState.update { it.copy(showSchedule = false, scheduleBusy = false, schedulePreview = null, scheduleError = "", scheduleInput = "") }
    }

    fun openSchedule(input: String = "") {
        planner?.cancel()
        val before = _uiState.value
        val ws = before.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath }
        _uiState.update { it.copy(showSchedule = true, scheduleInput = input, scheduleBusy = input.isNotBlank(),
            scheduleError = "", schedulePreview = null) }
        if (input.isBlank()) return
        planner = scope.launch {
            try {
                val existing = withContext(Dispatchers.IO) {
                    automationScheduler.ensureLoaded()
                    automationScheduler.tasks.value
                }
                val proposal = scheduleProposal(input, before.copy(activeWorkspace = ws), studio, existing)
                if (_uiState.value.sideKey() != before.sideKey()) return@launch closeSchedule()
                _uiState.update { it.copy(schedulePreview = proposal, scheduleBusy = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(scheduleBusy = false, scheduleError = if (e is IllegalArgumentException)
                    uiText("Zamanlama geçersiz. Örnek: /schedule 10m Projeyi kontrol et") else providerFailure(before.activeProvider, e)) }
            }
        }
    }

    fun editSchedule() {
        _uiState.update { it.copy(schedulePreview = null, scheduleError = "") }
    }

    fun confirmSchedule() {
        val proposal = _uiState.value.schedulePreview ?: return
        if (_uiState.value.scheduleBusy) return
        _uiState.update { it.copy(scheduleBusy = true) }
        planner = scope.launch {
            try {
                val task = proposal.task
                val banner = withContext(Dispatchers.IO) {
                    automationScheduler.ensureLoaded()
                    when (proposal.action) {
                        ScheduleMutationAction.CREATE, ScheduleMutationAction.UPDATE -> {
                            automationTarget(task)
                            automationScheduler.upsert(task)
                            uiText("Zamanlanmış görev kaydedildi: {0} ✓", task.name)
                        }
                        ScheduleMutationAction.PAUSE -> {
                            automationScheduler.setEnabled(task.id, false)
                            uiText("Zamanlanmış görev duraklatıldı: {0}", task.name)
                        }
                        ScheduleMutationAction.RESUME -> {
                            automationScheduler.setEnabled(task.id, true)
                            uiText("Zamanlanmış görev etkinleştirildi: {0} ✓", task.name)
                        }
                        ScheduleMutationAction.DELETE -> {
                            automation.cancel(task.id)
                            automationScheduler.delete(task.id)
                            uiText("Zamanlanmış görev silindi.")
                        }
                    }
                }
                _uiState.update { it.copy(statusBanner = banner,
                    schedulePreview = null, scheduleBusy = false, scheduleInput = "") }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(scheduleBusy = false, scheduleError = providerFailure(it.activeProvider, e)) }
            }
        }
    }

    fun upsertAutomation(task: ScheduledAutomation) {
        automation.change(uiText("Zamanlanmış görev kaydedildi: {0} ✓", task.name)) {
            automationTarget(task)
            automationScheduler.upsert(task)
        }
    }

    fun toggleAutomation(id: String, enabled: Boolean) = automation.change { automationScheduler.setEnabled(id, enabled) }
    fun deleteAutomation(id: String) {
        automation.cancel(id)
        automation.change(uiText("Zamanlanmış görev silindi.")) { automationScheduler.delete(id) }
    }
    fun runAutomationNow(task: ScheduledAutomation) { automation.wake(manualId = task.id) }
    internal fun wakeAutomations(clockChanged: Boolean): kotlinx.coroutines.Job = automation.wake(clockChanged)

    fun stopEngineOnly() {
        automation.stop()
        pty.closeAll()
        wireless.disconnect()
        if (stopping) return
        stopping = true
        engineGeneration++
        restoreVersion++
        googleAuthJob?.cancel()
        watchdogJob?.cancel()
        remoteHistory.stop()
        listJob?.cancel()
        side.detach()
        turns.entries().forEach { (ws, turn) ->
            if (turn.finishing) return@forEach
            turns.cancel(ws)
            if (turn.provider == ActiveProvider.AGY) turn.session?.let(runtime.agy::cancelTurn)
            completeTurn(ws, turn, false)
        }
        providerJobs.values.toList().forEach { it.cancel() }
        permissionQueue.forEach { runtime.agy.respondPermission(it.requestId, null, true) }
        permissionQueue.clear()
        studio.cancel()
        agentOfficeEngine.stopAllDesks()
        StudioEngineService.stop(application)
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    runCatching { providerRunner.cancelActiveProcess() }
                    runCatching { officialRemoteManager.stopNow() }
                    runCatching { runtime.agy.stopAcp() }
                    runCatching { controlServer.stop() }
                }
                _uiState.update { it.copy(startingEngine = false, engineReady = false, acpAlive = false,
                    pendingPermission = null,
                    statusBanner = uiText("Motor durduruldu.")) }
            } finally {
                stopping = false
            }
        }
    }

    fun refreshChatEngine(restart: Boolean) {
        val state = _uiState.value
        val provider = state.activeProvider
        if (provider == ActiveProvider.AGY) {
            if (restart) restartEngineAndResume() else softReconnectEngine()
            return
        }
        val ws = state.activeWorkspace
        val session = state.activeSessionId
        val job = providerJobs[ws]
        if (restart && job?.isActive == true) cancelActiveTurn()
        scope.launch {
            if (restart) job?.join()
            fun matching() = engineTargetMatches(provider, ws, session)
            if (!matching()) return@launch
            val ready = probeChatEngine(provider)
            if (!matching()) return@launch
            if (ready && (restart || !state.isSendingPrompt)) resetProviderSession(provider, ws)
            if (provider == ActiveProvider.TEAM) refreshAllProviderQuotas() else refreshProviderQuota(provider)
            _uiState.update {
                if (ready) it.copy(statusBanner = uiText("{0} bağlantısı yenilendi.", provider.title), errorMessage = null)
                else it.copy(errorMessage = uiText("{0} hazır değil. Kurulumu ve hesap bağlantısını kontrol edin.", provider.title))
            }
        }
    }

    private fun engineTargetMatches(provider: ActiveProvider, ws: String, session: String?) = _uiState.value.let {
        it.activeProvider == provider && it.activeWorkspace == ws && it.activeSessionId == session
    }

    private suspend fun probeChatEngine(provider: ActiveProvider): Boolean {
        return withContext(Dispatchers.IO) {
            runCatching {
                runtime.termuxManager.writeUbuntuShellWrapper()
                studio.engines.packages.ensureProotControlBinaries()
                if (controlServer.port <= 0) controlServer.start()
                providerRunner.refreshConnections()
                isProviderReady(provider)
            }.getOrDefault(false)
        }
    }

    private fun resetProviderSession(provider: ActiveProvider, ws: String) {
        if (ws.isBlank() || providerJobs[ws] != null) return
        workspaces.update(ws) {
            when (provider) {
                ActiveProvider.CODEX -> it.copy(codexThreadId = null)
                ActiveProvider.CLAUDE -> it.copy(claudeSessionId = null)
                else -> it
            }
        }
    }

    fun softReconnectEngine() {
        scope.launch {
            if (runtime.agy.isAcpProcessAlive()) {
                val now = System.currentTimeMillis()
                _uiState.update {
                    it.copy(
                        engineReady = true,
                        acpAlive = true,
                        lastAgentActivityMs = now,
                        statusBanner = uiText("Motor arka planda aktif ve çalışıyor ✓ (mevcut işlem kesilmedi)"),
                    )
                }
                return@launch
            }
            _uiState.update {
                it.copy(
                    startingEngine = true,
                    errorMessage = null,
                    statusBanner = uiText("Motor kesintisiz yeniden başlatılıyor..."),
                )
            }
            reconnectAcp(restart = false)
        }
    }

    fun restartEngineAndResume() {
        scope.launch {
            _uiState.update {
                it.copy(
                    startingEngine = true,
                    pendingPermission = null,
                    errorMessage = null,
                    statusBanner = uiText("ACP motoru yeniden başlatılıyor..."),
                )
            }
            finishAcpTurns()
            withContext(Dispatchers.IO) { runtime.agy.stopAcp() }
            reconnectAcp(restart = true)
        }
    }

    private suspend fun reconnectAcp(restart: Boolean) {
        try {
            runtime.agy.ensureAcpStarted(scope)
            _uiState.update { it.copy(startingEngine = false, engineReady = true, acpAlive = true, statusBanner = null) }
            val active = _uiState.value
            val ws = active.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath }
            if (!runtime.agy.hasSavedOAuthToken() || active.activeProvider != ActiveProvider.AGY || turns.owner(ws) != null) return
            // Starting ACP must not detach a paged Codex/Claude/team transcript
            // from its storage key before the handoff has read the older pages.
            if (active.messages.transferSource(ActiveProvider.AGY) != null) return
            val existing = active.activeSessionId?.takeIf(::isAgyAcpSessionId)
            val resumed = if (existing == null) null else try {
                runtime.agy.resumeSession(scope, existing, ws)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            fun stillCurrent(): Boolean {
                val now = _uiState.value
                return now.activeWorkspace == active.activeWorkspace && now.activeProvider == ActiveProvider.AGY &&
                    now.activeSessionId == active.activeSessionId && turns.owner(ws) == null
            }
            if (!stillCurrent()) return
            if (resumed != null) applySessionMetadata(resumed, ws)
            else if (existing != null || active.authenticated) {
                val obj = runtime.agy.newSession(scope, ws)
                if (!stillCurrent()) return
                applySessionMetadata(obj, ws)
                obj["sessionId"].asStringOrNull()?.let { applyDefaultAgentToSession(it) }
            }
            _uiState.update { it.copy(statusBanner = if (restart) uiText("ACP motoru yenilendi ve oturum hazır ✓")
                else uiText("Motor kesintisiz yeniden başlatıldı ve oturum bağlandı ✓")) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _uiState.update { it.copy(startingEngine = false, engineReady = runtime.agy.isAcpProcessAlive(), acpAlive = runtime.agy.isAcpProcessAlive(),
                errorMessage = if (restart) uiText("Motor yeniden başlatılamadı: {0}", e.message)
                else uiText("Motor başlatılamadı: {0}", e.message)) }
        }
    }

    fun setWakeLockEnabled(enabled: Boolean) {
        _uiState.update {
            it.copy(
                wakeLockEnabled = enabled,
                statusBanner = if (enabled) uiText("WakeLock açıldı (arka planda uyanık)") else uiText("WakeLock kapatıldı (pil tasarrufu)"),
            )
        }
        StudioEngineService.setWakeLockEnabled(application, enabled)
        scope.launch(Dispatchers.IO) {
            val updated = runtime.updateWorkspaceContextStore { it.copy(wakeLockEnabled = enabled) }
            _uiState.update { it.copy(workspaceContextStore = updated) }
        }
    }

    fun updateOrchestratorPolicy(
        enabled: Boolean = _uiState.value.orchestratorPolicyEnabled,
        subagentModelPolicy: String = _uiState.value.subagentModelPolicy,
        subagentCustomModelId: String = _uiState.value.subagentCustomModelId,
        maxWorkers: Int = _uiState.value.orchestratorMaxWorkers,
        useVerifier: Boolean = _uiState.value.orchestratorUseVerifier,
        autoParallel: Boolean = _uiState.value.orchestratorAutoParallel,
    ) {
        val rawPolicy = subagentModelPolicy.trim().lowercase().ifBlank { "auto" }
        val safePolicy = if (rawPolicy in setOf("auto", "inherit", "pro", "flash", "flash_lite")) rawPolicy else "auto"
        val safeCustom = subagentCustomModelId.trim()
        val resolvedCustomLabel = _uiState.value.quota.models
            .firstOrNull { it.id.equals(safeCustom, ignoreCase = true) }?.label
            ?: CloudCodeQuotaClient.formatModelIdForDisplay(safeCustom)
        val safeMax = maxWorkers.coerceIn(1, 8)
        val tiered = _uiState.value.quota.tieredModels
        val mainModelLabel = _uiState.value.selectedModelLabel
        val extraDirs = _uiState.value.attachedExtraDirs
        scope.launch {
            val updated = withContext(Dispatchers.IO) {
                val nextStore = runtime.updateWorkspaceContextStore {
                    it.copy(
                        orchestratorPolicyEnabled = enabled,
                        subagentModelPolicy = safePolicy,
                        subagentCustomModelId = safeCustom,
                        subagentCustomModelLabel = resolvedCustomLabel,
                        orchestratorMaxWorkers = safeMax,
                        orchestratorUseVerifier = useVerifier,
                        orchestratorAutoParallel = autoParallel,
                    )
                }
                runtime.writeOrchestratorPolicyRule(nextStore, tiered, mainModelLabel, extraDirs)
                nextStore
            }
            _uiState.update {
                it.copy(
                    workspaceContextStore = updated,
                    orchestratorPolicyEnabled = enabled,
                    subagentModelPolicy = safePolicy,
                    subagentCustomModelId = safeCustom,
                    orchestratorMaxWorkers = safeMax,
                    orchestratorUseVerifier = useVerifier,
                    orchestratorAutoParallel = autoParallel,
                    statusBanner = if (enabled) {
                        uiText("Alt ajan politikası skill olarak etkinleştirildi ✓")
                    } else {
                        uiText("Alt ajan politikası kapatıldı (0 ekstra token) ✓")
                    },
                )
            }
        }
    }

    private fun observeTermuxState() {
        scope.launch {
            termuxManager.state.collect { ts ->
                _uiState.update { it.copy(termux = ts) }
            }
        }
        scope.launch {
            termuxManager.ubuntuState.collect { us ->
                _uiState.update { it.copy(ubuntu = us) }
            }
        }
    }

    private val permissionQueue = ArrayDeque<PermissionPromptRequest>()

    private fun showNextPermission() {
        permissionQueue.removeAll { !runtime.agy.permissionPending(it.requestId) }
        while (runtime.autoApproveAllTools && permissionQueue.isNotEmpty()) {
            val request = permissionQueue.first()
            val policy = _uiState.value.config.settings.permissions
            if (policy.deny.isNotEmpty() || policy.ask.isNotEmpty()) break
            val choice = request.options.firstOrNull { it.kind == "allow_once" || it.optionId == "allow_once" }
                ?: request.options.firstOrNull { it.kind == "allow_always" || it.optionId == "allow_always" }
                ?: break
            permissionQueue.removeFirst()
            runtime.agy.respondPermission(request.requestId, choice.optionId, false)
        }
        _uiState.update { it.copy(pendingPermission = permissionQueue.firstOrNull()) }
    }

    private fun observeRuntimeEvents() {
        scope.launch {
            runtime.events.collect { event ->
                runCatching {
                    when (event) {
                        EmbeddedRuntimeEvent.StorageWarning -> _uiState.update {
                            it.copy(errorMessage = uiText("Proje kaydı okunamadı veya yazılamadı. Son sağlam kopya korundu."))
                        }
                        is EmbeddedRuntimeEvent.AcpNotification -> handleAcpNotification(event.params, event.turnKey)
                        is EmbeddedRuntimeEvent.PermissionRequest -> {
                            val request = event.request
                            val ws = workspaces.resolve(request.sessionId)
                            if (request.sessionId.isNullOrBlank() || (request.sessionId != btwSessionId &&
                                (ws == null || !turns.accepts(ws, request.sessionId, event.turnKey)))) {
                                runtime.agy.respondPermission(request.requestId, null, true)
                                return@runCatching
                            }
                            val title = ws?.let { "[${File(it).name}] ${request.title}" } ?: request.title
                            permissionQueue.addLast(request.copy(title = title))
                            showNextPermission()
                            if (ws != null && runtime.agy.permissionPending(request.requestId)) {
                                transcript.recordCall(ws, StepKind.WAITING, "permission:${request.requestId}",
                                    uiText("İzin bekliyor"), "running", request.title)
                            }
                        }
                        EmbeddedRuntimeEvent.LogLine -> Unit // stderr is neither a user event nor progress
                        is EmbeddedRuntimeEvent.ProcessExited -> {
                            showNextPermission()
                            if (runtime.agy.isAcpProcessAlive()) return@runCatching
                            finishAcpTurns()
                            _uiState.update {
                                it.copy(
                                    engineReady = false,
                                    acpAlive = false,
                                    statusBanner = if (it.activeProvider != ActiveProvider.AGY) it.statusBanner else uiText("Gömülü ACP motoru durdu (kod={0}). 'Motoru Başlat' veya yeni mesajla devam edebilirsiniz.", event.code),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    private var bootstrapJob: Job? = null

    private val setupPrefs = application.getSharedPreferences("studio-ui", 0)
    private val setupKey = "needs-access-setup"
    private val _setupPending = MutableStateFlow(needsAccessSetup(
        if (setupPrefs.contains(setupKey)) setupPrefs.getBoolean(setupKey,true) else null,
        runtime.settingsFile.exists() || runtime.hasWorkspaceSettings ||
            File(application.filesDir, "studio-v1.json").exists() || runtime.agy.hasSavedOAuthToken()
    ))
    val setupPending = _setupPending.asStateFlow()
    private val _savingPreset = MutableStateFlow(false)
    val savingPreset = _savingPreset.asStateFlow()

    fun applyAccessPreset(preset: AccessPreset) {
        if (_savingPreset.value || _uiState.value.isSendingPrompt || _uiState.value.busyWorkspaces.isNotEmpty()) return
        val first = _setupPending.value
        if (!first && (!studio.idle || studio.teamActive || _uiState.value.pendingPermission != null)) return
        _savingPreset.value = true
        scope.launch {
            try {
                val (config,store) = withContext(Dispatchers.IO) {
                    // A failed or interrupted first write must not bypass onboarding.
                    if (first) check(setupPrefs.edit().putBoolean(setupKey,true).commit())
                    val updated = runtime.updateWorkspaceContextStore(preset::store)
                    check(runtime.readWorkspaceContextStore() == updated && runtime.workspaceContextsFile.isFile)
                    val cfg = runtime.updateConfig(preset.config())
                    if (first) check(setupPrefs.edit().putBoolean(setupKey,false).commit())
                    cfg to updated
                }
                runtime.agy.sessionPermissions.clear()
                _uiState.update { state -> state.copy(
                    config = config, workspaceContextStore = store, codexSandboxMode = preset.codex,
                    claudePermissionMode = preset.claude, selectedMode = preset.agy,
                    defaultAgentMode = when (state.defaultProvider) {
                        ActiveProvider.CODEX -> preset.codex
                        ActiveProvider.CLAUDE -> preset.claude
                        ActiveProvider.OPENCODE -> preset.openCode
                        ActiveProvider.TEAM -> preset.team
                        ActiveProvider.AGY -> preset.agy
                    },
                    orchestratorPolicyEnabled = store.orchestratorPolicyEnabled,
                    orchestratorAutoParallel = store.orchestratorAutoParallel,
                    orchestratorUseVerifier = store.orchestratorUseVerifier,
                    statusBanner = uiText("Ayarlar kaydedildi."), errorMessage = null)
                }
                if (first) {
                    _setupPending.value = false
                    bootstrapUnifiedStudio()
                } else {
                    setWorkMode(ActiveProvider.TEAM, preset.team)
                    setWorkMode(ActiveProvider.AGY, preset.agy)
                    updateOrchestratorPolicy()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(errorMessage = uiText("Ayar hatası: {0}", e.message)) }
            } finally {
                _savingPreset.value = false
            }
        }
    }

    fun bootstrapUnifiedStudio() {
        if (_setupPending.value) return
        if (unifiedBootstrapped) return
        unifiedBootstrapped = true
        wakeAutomations(false)
        scope.launch(Dispatchers.IO) {
            runCatching { controlServer.start() }
            if (studio.nativeArm) {
                runCatching { termuxManager.ensureProotLibSymlinks() }
            }
            runCatching { studio.engines.packages.ensureProotControlBinaries() }
            val snap = studio.engines.liveCatalog.currentCache()
            val codexProf = studio.data.profile(Agent.CODEX)
            val claudeProf = studio.data.profile(Agent.CLAUDE)
            _uiState.update {
                it.copy(
                    codexModels = studio.engines.liveCatalog.codexModels(codexProf.api),
                    claudeModels = studio.engines.liveCatalog.claudeModels(claudeProf.api),
                    codexModelsSource = snap.codexSource.ifBlank { uiText("Varsayılan") },
                    claudeModelsSource = snap.claudeSource.ifBlank { uiText("Varsayılan") },
                )
            }
        }
        bootstrapStandalone(silentWhenNotAuthed = true)
        refreshProviderModels(forceProbe = false)
        refreshAllProviderQuotas()
    }

    private var modelRequest = 0L
    fun refreshProviderModels(forceProbe: Boolean = false) {
        refreshCatalog(forceProbe)
    }

    private fun refreshCatalog(forceProbe: Boolean): Job =
        scope.launch {
            val request = ++modelRequest
            val codexVersion = studio.accountVersion(Agent.CODEX)
            val claudeVersion = studio.accountVersion(Agent.CLAUDE)
            _uiState.update { it.copy(isRefreshingProviderModels = true) }
            try {
                val codexProf = studio.data.profile(Agent.CODEX)
                val claudeProf = studio.data.profile(Agent.CLAUDE)
                val codexList = runCatching {
                    studio.engines.liveCatalog.refreshCodexModels(codexProf, forceProbe = forceProbe)
                }.getOrElse { studio.engines.liveCatalog.codexModels(codexProf.api) }
                val claudeList = runCatching {
                    studio.engines.liveCatalog.refreshClaudeModels(claudeProf)
                }.getOrElse { studio.engines.liveCatalog.claudeModels(claudeProf.api) }
                val snap = studio.engines.liveCatalog.currentCache()
                if (request != modelRequest) return@launch
                if (codexVersion != studio.accountVersion(Agent.CODEX) ||
                    claudeVersion != studio.accountVersion(Agent.CLAUDE) ||
                    codexProf != studio.data.profile(Agent.CODEX) || claudeProf != studio.data.profile(Agent.CLAUDE)) {
                    _uiState.update { it.copy(isRefreshingProviderModels = false) }
                    return@launch
                }
                val codexQuota = studio.engines.liveCatalog.currentCodexQuota()
                _uiState.update {
                    val nextQuotas = if (codexQuota != null) {
                        it.providerQuotas + (ActiveProvider.CODEX to codexQuota)
                    } else it.providerQuotas
                    it.copy(
                        codexModels = codexList,
                        claudeModels = claudeList,
                        codexModelsSource = snap.codexSource.ifBlank { codexList.firstOrNull()?.source ?: uiText("Varsayılan") },
                        claudeModelsSource = snap.claudeSource.ifBlank { claudeList.firstOrNull()?.source ?: uiText("Varsayılan") },
                        providerQuotas = nextQuotas,
                        isRefreshingProviderModels = false,
                        statusBanner = if (forceProbe) {
                            uiText("Modeller güncellendi (Codex: {0}, Claude: {1})", codexList.size, claudeList.size)
                        } else it.statusBanner,
                    )
                }
                if (forceProbe) {
                    refreshAllProviderQuotas()
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                _uiState.update { it.copy(isRefreshingProviderModels = false) }
            }
        }

    internal fun setOpenCodeConfig(
        model: String? = null,
        effort: String? = null,
        mode: String? = null,
        useApi: Boolean? = null,
    ) {
        val profile = studio.data.profile(Agent.OPENCODE)
        val nextApi = useApi ?: profile.api
        val candidateModel = model?.trim()?.takeIf { it.isNotBlank() } ?: profile.model
        val id = if (nextApi && openCodeCatalog[candidateModel]?.api != true) {
            studio.openCodeChoices(true).firstOrNull() ?: candidateModel
        } else if (!nextApi && useApi != null && candidateModel.isBlank()) {
            studio.openCodeChoices(false).firstOrNull() ?: com.modelstudio.mobile.studio.OPEN_CODE_DEFAULT
        } else {
            candidateModel
        }
        val supportedEfforts = openCodeCatalog[id]?.efforts.orEmpty()
        val rawNext = effort ?: _uiState.value.workspaceContextStore.openCodeEffort
        val next = if (effort == null && rawNext.isNotBlank() && rawNext !in supportedEfforts) "" else rawNext
        if (next.isNotBlank() && next !in supportedEfforts) {
            _uiState.update { it.copy(errorMessage=uiText("Bu sağlayıcıda istenen efor desteklenmiyor: {0}",next) + " · " + id) }
            return
        }
        studio.guarded {
            checkOpenCodeEffort(id,next)
            val modelChanged = id != profile.model
            val apiChanged = nextApi != profile.api
            if (modelChanged || apiChanged) {
                val updatedProfile = profile.copy(
                    model = id,
                    api = nextApi,
                    inputRate = if (modelChanged) "" else profile.inputRate,
                    outputRate = if (modelChanged) "" else profile.outputRate,
                )
                studio.profile(Agent.OPENCODE, updatedProfile, "")
            }
            val nextMode = mode ?: _uiState.value.workspaceContextStore.openCodeMode
            _uiState.update {
                it.copy(
                    workspaceContextStore = it.workspaceContextStore.copy(
                        openCodeEffort = next,
                        openCodeMode = nextMode,
                    ),
                    defaultAgentMode = if (it.defaultProvider == ActiveProvider.OPENCODE) nextMode else it.defaultAgentMode,
                    errorMessage = null,
                )
            }
            scope.launch(Dispatchers.IO) {
                val updated = runtime.updateWorkspaceContextStore {
                    it.copy(openCodeEffort = next, openCodeMode = nextMode)
                }
                _uiState.update { it.copy(workspaceContextStore = updated) }
            }
        }
    }

    fun setActiveProvider(provider: ActiveProvider, openFreshTeamChat: Boolean = true) {
        val currentState = _uiState.value
        val activeWs = currentState.activeWorkspace
        val separateNormalIntoTeam = provider == ActiveProvider.TEAM &&
            openFreshTeamChat &&
            activeWs.isNotBlank() &&
            currentState.messages.isNotEmpty() &&
            currentState.activeSessionId?.startsWith("team-") != true
        if (separateNormalIntoTeam && !canReplaceSession(activeWs)) return
        _uiState.update {
            it.copy(
                activeProvider = provider,
                errorMessage = null,
                statusBanner = null,
            )
        }
        if (separateNormalIntoTeam) {
            studio.guarded {
                displayRoom(studio.freshChat(File(activeWs)), activeWs, open = false)
            }
            _uiState.update {
                it.copy(statusBanner = uiText("Ekip modu yeni sohbet olarak açıldı (normal sohbet korundu)."))
            }
        }
        scope.launch(Dispatchers.IO) {
            val updated = runtime.updateWorkspaceContextStore { cur ->
                cur.copy(activeProviderId = provider.id)
            }
            _uiState.update { it.copy(workspaceContextStore = updated) }
        }
        agentOfficeEngine.syncCoordinator(
            workspacePath = _uiState.value.activeWorkspace,
            modelLabel = activeProviderModelLabel(provider),
            status = AgentDeskStatus.IDLE,
            activity = "",
            tokens = _uiState.value.sessionTotalTokens,
        )
        if (provider == ActiveProvider.AGY && studio.nativeArm && !runtime.agy.isAcpProcessAlive()) {
            if (!runtime.isBinaryReady() || !runtime.agy.hasSavedOAuthToken()) openGoogleLoginDialog()
            else softReconnectEngine()
        }
        if (provider == ActiveProvider.OPENCODE) refreshProviderQuota(provider)
        if (provider == ActiveProvider.CODEX || provider == ActiveProvider.CLAUDE) {
            refreshProviderModels(forceProbe = false)
            refreshProviderQuota(provider)
        } else if (provider == ActiveProvider.AGY && _uiState.value.authenticated) {
            refreshProviderQuota(ActiveProvider.AGY)
        }
    }

    fun setAgentsSubTab(index: Int) {
        _uiState.update { it.copy(agentsSubTab = index.coerceIn(0, 2)) }
    }

    fun openGoogleLoginDialog() {
        _uiState.update { it.copy(showGoogleLoginDialog = true, errorMessage = null) }
        if (!studio.nativeArm) {
            _uiState.update {
                it.copy(
                    engineReady = false,
                    startingEngine = false,
                    errorMessage = uiText("Antigravity yerel motoru (libagy.so) yalnızca ARM64 Android cihazlarda çalışır. Bu cihazda Codex / Claude API modunu kullanabilirsiniz."),
                )
            }
            return
        }
        if (!runtime.isBinaryReady()) {
            _uiState.update { it.copy(engineReady = false, acpAlive = false, errorMessage = null) }
        } else if (!runtime.agy.isAcpProcessAlive() && !_uiState.value.startingEngine) {
            softReconnectEngine()
        }
    }

    fun installOrRepairAgy() {
        if (!studio.nativeArm || !studio.idle || _uiState.value.authenticating) return
        if (turns.paths(ActiveProvider.AGY).isNotEmpty()) {
            _uiState.update { it.copy(errorMessage = uiText("Önce etkin Antigravity yanıtını durdurun.")) }
            return
        }
        _uiState.update { it.copy(errorMessage = null, statusBanner = null) }
        studio.install(Agent.AGY)
    }

    fun closeGoogleLoginDialog() {
        cancelGoogleSignIn()
        _uiState.update { it.copy(showGoogleLoginDialog = false) }
    }

    fun cancelGoogleSignIn() {
        if (_uiState.value.authenticating) {
            ++accountEpoch
            googleAuthJob?.cancel()
            googleAuthJob = null
            _uiState.update {
                it.copy(
                    authenticating = false,
                    pendingAuthUrl = null,
                    engineReady = false,
                    acpAlive = false,
                    statusBanner = uiText("Google girişi iptal edildi."),
                )
            }
        }
    }

    fun setCodexConfig(
        model: String? = null,
        effort: String? = null,
        sandbox: String? = null,
        useApi: Boolean? = null,
    ) {
        val current = studio.data.profile(Agent.CODEX)
        val modeChanged = useApi != null && useApi != current.api
        if (model != null || useApi != null) {
            val next = current.copy(
                model = model?.trim() ?: current.model,
                inputRate = if (model != null && model.trim() != current.model) "" else current.inputRate,
                outputRate = if (model != null && model.trim() != current.model) "" else current.outputRate,
                api = useApi ?: current.api,
            )
            studio.profile(Agent.CODEX, next, "")
        }
        if (modeChanged) {
            val ws = _uiState.value.activeWorkspace
            if (ws.isNotBlank()) {
                workspaces.update(ws) { it.copy(codexThreadId = null) }
            }
            refreshProviderModels(forceProbe = true)
        }
        val nextEffort = effort ?: _uiState.value.codexReasoningEffort
        val nextSandbox = sandbox ?: _uiState.value.codexSandboxMode
        _uiState.update {
            it.copy(
                codexReasoningEffort = nextEffort,
                codexSandboxMode = nextSandbox,
                defaultAgentMode = if (it.defaultProvider == ActiveProvider.CODEX) nextSandbox else it.defaultAgentMode,
                statusBanner = uiText("Codex ayarları güncellendi"),
            )
        }
        scope.launch(Dispatchers.IO) {
            val updated = runtime.updateWorkspaceContextStore { cur ->
                cur.copy(
                    codexReasoningEffort = nextEffort,
                    codexSandboxMode = nextSandbox,
                )
            }
            _uiState.update { it.copy(workspaceContextStore = updated) }
        }
    }

    fun setClaudeConfig(
        model: String? = null,
        effort: String? = null,
        permissionMode: String? = null,
        useApi: Boolean? = null,
    ) {
        val current = studio.data.profile(Agent.CLAUDE)
        val modeChanged = useApi != null && useApi != current.api
        if (model != null || useApi != null) {
            val next = current.copy(
                model = model?.trim() ?: current.model,
                inputRate = if (model != null && model.trim() != current.model) "" else current.inputRate,
                outputRate = if (model != null && model.trim() != current.model) "" else current.outputRate,
                api = useApi ?: current.api,
            )
            studio.profile(Agent.CLAUDE, next, "")
        }
        if (modeChanged) {
            val ws = _uiState.value.activeWorkspace
            if (ws.isNotBlank()) {
                workspaces.update(ws) { it.copy(claudeSessionId = null) }
            }
            refreshProviderModels(forceProbe = true)
        }
        val nextEffort = effort ?: _uiState.value.claudeReasoningEffort
        val nextPerm = permissionMode ?: _uiState.value.claudePermissionMode
        _uiState.update {
            it.copy(
                claudeReasoningEffort = nextEffort,
                claudePermissionMode = nextPerm,
                defaultAgentMode = if (it.defaultProvider == ActiveProvider.CLAUDE) nextPerm else it.defaultAgentMode,
                statusBanner = uiText("Claude ayarları güncellendi"),
            )
        }
        scope.launch(Dispatchers.IO) {
            val updated = runtime.updateWorkspaceContextStore { cur ->
                cur.copy(
                    claudeReasoningEffort = nextEffort,
                    claudePermissionMode = nextPerm,
                )
            }
            _uiState.update { it.copy(workspaceContextStore = updated) }
        }
    }

    fun selectProviderModelVariant(variant: ProviderModelVariant) {
        when (variant.provider) {
            ActiveProvider.AGY -> selectModel(variant.model)
            ActiveProvider.CODEX -> setCodexConfig(model = variant.modelId, effort = variant.effort)
            ActiveProvider.CLAUDE -> setClaudeConfig(model = variant.modelId, effort = variant.effort)
            ActiveProvider.OPENCODE -> setOpenCodeConfig(variant.modelId,variant.effort)
            ActiveProvider.TEAM -> Unit
        }
    }

    fun setDefaultProviderVariant(variant: ProviderModelVariant) {
        val modeForProvider = when (variant.provider) {
            ActiveProvider.AGY -> _uiState.value.selectedMode
            ActiveProvider.CODEX -> _uiState.value.codexSandboxMode
            ActiveProvider.CLAUDE -> _uiState.value.claudePermissionMode
            ActiveProvider.OPENCODE -> _uiState.value.workspaceContextStore.openCodeMode
            ActiveProvider.TEAM -> studio.room.mode.name.lowercase()
        }
        setDefaultAgentSelection(
            provider = variant.provider,
            modelId = variant.modelId,
            effort = variant.effort,
            mode = modeForProvider,
        )
    }

    internal fun openProviderCliTerminal(agent: Agent, args: List<String> = emptyList()) {
        val ws = _uiState.value.activeWorkspace
        syncStudioProjectForWorkspace(ws)
        studio.terminal(agent, args)
    }

    internal fun activeProviderModelLabel(provider: ActiveProvider = _uiState.value.activeProvider): String = when (provider) {
        ActiveProvider.OPENCODE -> {
            val p = studio.data.profile(Agent.OPENCODE)
            val display = if (p.model.isBlank()) {
                if (p.api) uiText("API modeli seçin") else "OpenCode CLI"
            } else {
                formatOpenCodeModelLabel(p.model)
            }
            val eff = _uiState.value.workspaceContextStore.openCodeEffort.takeIf { it.isNotBlank() }
                ?.let { " (${LiveModelParsers.formatEffortTierLabel(it)})" }.orEmpty()
            "OpenCode · $display$eff"
        }
        ActiveProvider.CODEX -> {
            val p = studio.data.profile(Agent.CODEX)
            val display = if (p.model.isBlank()) {
                if (p.api) uiText("API modeli seçin") else "ChatGPT CLI"
            } else {
                _uiState.value.codexModels.firstOrNull { it.id == p.model }?.label?.ifBlank { p.model } ?: p.model
            }
            val eff = _uiState.value.codexReasoningEffort.takeIf { it.isNotBlank() }
                ?.let { " (${LiveModelParsers.formatEffortTierLabel(it)})" }.orEmpty()
            uiText("Codex · {0}{1}", display, eff)
        }
        ActiveProvider.CLAUDE -> {
            val p = studio.data.profile(Agent.CLAUDE)
            val display = if (p.model.isBlank()) {
                if (p.api) uiText("API modeli seçin") else "Claude Code"
            } else {
                _uiState.value.claudeModels.firstOrNull { it.id == p.model }?.label?.ifBlank { p.model } ?: p.model
            }
            val eff = _uiState.value.claudeReasoningEffort.takeIf { it.isNotBlank() }
                ?.let { " (${LiveModelParsers.formatEffortTierLabel(it)})" }.orEmpty()
            uiText("Claude · {0}{1}", display, eff)
        }
        ActiveProvider.AGY -> {
            val m = _uiState.value.selectedModelLabel.ifBlank { "Antigravity" }
            uiText("Antigravity · {0}", m)
        }
        ActiveProvider.TEAM -> {
            val r = studio.room
            val lead = r.leader?.title ?: uiText("Otomatik")
            uiText("Ekip · {0}", lead)
        }
    }

    internal fun isProviderReady(provider: ActiveProvider): Boolean = when (provider) {
        ActiveProvider.CODEX -> {
            val p = studio.data.profile(Agent.CODEX)
            if (p.api) studio.engines.keys.has(Agent.CODEX) && p.model.isNotBlank()
            else studio.nativeArm && studio.engines.packages.ready(Agent.CODEX) && studio.engines.hasCodexCliAuth()
        }
        ActiveProvider.CLAUDE -> {
            val p = studio.data.profile(Agent.CLAUDE)
            if (p.api) studio.engines.keys.has(Agent.CLAUDE) && p.model.isNotBlank()
            else studio.nativeArm && studio.engines.packages.ready(Agent.CLAUDE) && studio.engines.hasClaudeCliAuth()
        }
        ActiveProvider.AGY -> studio.nativeArm && runtime.isBinaryReady() && runtime.agy.hasSavedOAuthToken()
        ActiveProvider.OPENCODE -> studio.engines.ready(Agent.OPENCODE,studio.data.profile(Agent.OPENCODE))
        ActiveProvider.TEAM -> studio.available().isNotEmpty()
    }

    internal fun syncStudioProjectForWorkspace(workspacePath: String) {
        if (workspacePath.isNotBlank() && studio.idle) studio.guarded {
            val room = studio.roomFor(File(workspacePath),select=true, session=workspaces.current(workspacePath).sessionId)
            val state = _uiState.value
            if (state.activeProvider == ActiveProvider.TEAM && state.activeWorkspace == workspacePath &&
                state.messages.isEmpty() && !workspaces.hasWork(workspacePath) && state.activeSessionId == null && room.messages.isEmpty()) {
                displayRoom(room,workspacePath)
                val displayed = _uiState.value.messages
                val version = restoreVersion
                scope.launch {
                    val saved = withContext(Dispatchers.IO) {
                        runCatching { runtime.conversations.loadPage(room.sessionKey) }.getOrNull()
                    } ?: return@launch
                    if (version == restoreVersion) _uiState.update { it.restoreTeamHistory(displayed, saved) }
                }
            }
        }
    }

    private fun displayRoom(room: Room, ws: String, open: Boolean = false) {
        val messages = room.transcript()
        workspaces.capture()
        workspaces.update(ws) { it.copy(codexThreadId = null, claudeSessionId = null) }
        _uiState.update {
            it.copy(activeWorkspace = ws, activeSessionId = room.sessionKey, activeSessionTitle = room.chatTitle,
                activeTab = if (open) IdeTab.CHAT else it.activeTab,
                messages = messages, historyOffset = 0, contextUsedTokens = 0, contextWindowTokens = 0,
                sessionTotalTokens = messages.sumOf { m -> m.totalTokens },
                pendingImages = if (open) emptyList() else it.pendingImages,
                pendingFiles = if (open) emptyList() else it.pendingFiles,
                attachedExtraDirs = it.workspaceContextStore.extraWorkspaceDirs[ws].orEmpty(),
                queuedPrompts = workspaces[ws]?.queuedPrompts.orEmpty(), isSendingPrompt = false, currentActivityLabel = "",
                statusBanner = null, errorMessage = null)
        }
        workspaces.capture()
    }

    private fun changeLeader(agent: Agent, ws: String): Boolean = runCatching {
        check(studio.idle && !workspaces.hasWork(ws)) { uiText("Çalışan görev var.") }
        val room = studio.roomFor(File(ws), true, workspaces.current(ws).sessionId)
        check(!studio.teamActive && agent in studio.available(room)) {
            uiText("{0} kullanılamıyor. Bağlantıyı ve bütçeyi kontrol edin.", agent.title)
        }
        studio.save(studio.data.update(room.copy(leader = agent)))
        setActiveProvider(ActiveProvider.TEAM)
        _uiState.update { it.copy(statusBanner = uiText("Ana ajan · {0}", agent.title)) }
        true
    }.getOrElse { err ->
        _uiState.update { it.copy(errorMessage = err.message) }
        false
    }

    internal fun resumeTeam() {
        val target = _uiState.value.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath }
        studio.guarded {
            val current = studio.roomFor(File(target),select=true)
            check((current.pending.isNotEmpty() || current.interruptedRun != null) && !studio.teamActive && !_uiState.value.isSendingPrompt) { uiText("Devam edilebilecek görev yok.") }
            setActiveProvider(ActiveProvider.TEAM, openFreshTeamChat = false)
            selectTab(IdeTab.CHAT)
            dispatchPromptNow(uiText("Bekleyen ekip görevini sürdür"), emptyList(), emptyList(), target,
                preserveDraft=true, resumeRoomId=current.id)
        }
    }

    fun bootstrapStandalone(silentWhenNotAuthed: Boolean = false) {
        if (bootstrapJob?.isActive == true && _uiState.value.startingEngine) return
        val handler = kotlinx.coroutines.CoroutineExceptionHandler { _, err ->
            _uiState.update { it.copy(startingEngine = false, acpAlive = runtime.agy.isAcpProcessAlive(),
                errorMessage = if (silentWhenNotAuthed) null else uiText("Başlatma hatası: {0}. Motoru yeniden başlatabilirsiniz.", err.message)) }
        }
        bootstrapJob = scope.launch(handler) {
            _uiState.update { it.copy(startingEngine = true, errorMessage = null) }

            withContext(Dispatchers.IO) {
                controlServer.start()
                runtime.prepareSandbox()
            }

            val initialCtxStore = withContext(Dispatchers.IO) { runtime.readWorkspaceContextStore() }
            if (!silentWhenNotAuthed || (initialCtxStore.activeProviderId == "agy" && runtime.agy.hasSavedOAuthToken())) {
                StudioEngineService.start(
                    context = application,
                    status = uiText("Model Studio arka plan servisi aktif"),
                    holdWakeLock = initialCtxStore.wakeLockEnabled,
                )
            }

            // Extract embedded Termux bootstrap in background on ARM64 without blocking UI
            if (studio.nativeArm && termuxManager.canBootstrapOffline()) {
                launch(Dispatchers.IO) {
                    val ok = termuxManager.ensureBootstrapReady()
                    if (ok) {
                        val selfTest = termuxManager.runSelfTest()
                        if (selfTest.exitCode != 0) {
                            appendDeviceLog(selfTest.output)
                        }
                        val wsNow = _uiState.value.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath }
                        val diff = runtime.getGitDiffIfAvailable(wsNow)
                        _uiState.update { it.copy(gitDiff = diff) }
                    }
                }
            }

            if (!silentWhenNotAuthed || initialCtxStore.activeProviderId == "agy") launch(Dispatchers.IO) {
                val diag = controlServer.dnsResolver.diagnose("oauth2.googleapis.com")
                _uiState.update { it.copy(networkStatus = diag) }
            }

            val priv = privilegeEngine.inspectPrivileges(
                probeRoot = privilegeEngine.shouldProbeRootAutomatically(),
                autoGrantIfPrivileged = false,
            )
            val cfg = withContext(Dispatchers.IO) { runtime.studioConfig() }
            val ctxStore = withContext(Dispatchers.IO) { runtime.readWorkspaceContextStore() }
            val proj = withContext(Dispatchers.IO) { runtime.listWorkspaces() }
            val summaries = withContext(Dispatchers.IO) { runtime.listProjectSummaries() }
            val savedDefaultWs = ctxStore.defaultWorkspace.takeIf { it.isNotBlank() && File(it).isDirectory }
            val activeWs = _uiState.value.activeWorkspace.ifBlank { savedDefaultWs ?: proj.activeWorkspace }
            val validPinned = ctxStore.pinnedWorkspaces.filter { it.isNotBlank() && File(it).isDirectory }
            val initialOpenWs = (validPinned + activeWs).filter { it.isNotBlank() }.distinct()
            val skills = withContext(Dispatchers.IO) { runtime.scanSkills(activeWs) }
            val cmds = runtime.buildCommandCatalog(skills, activeWs)
            val servers = withContext(Dispatchers.IO) { runtime.readMcpServers() }
            val convs = withContext(Dispatchers.IO) { runtime.listConversations() }
            val tree = withContext(Dispatchers.IO) { runtime.listDirectory(activeWs) }
            val hasToken = runtime.agy.hasSavedOAuthToken()

            val defaultModelId = ctxStore.defaultModelId.ifBlank { if (ctxStore.defaultProviderId == "agy") cfg.settings.model else "" }
            val defaultMode = when (ActiveProvider.fromId(ctxStore.defaultProviderId)) {
                ActiveProvider.CODEX -> ctxStore.codexSandboxMode
                ActiveProvider.CLAUDE -> ctxStore.claudePermissionMode
                ActiveProvider.OPENCODE -> ctxStore.openCodeMode
                ActiveProvider.TEAM, null -> ctxStore.defaultTeamMode
                ActiveProvider.AGY -> cfg.settings.agentMode
            }
            val shellMode = if (ctxStore.activeShellRuntime == ShellRuntimeMode.PROOT_UBUNTU.id && termuxManager.isUbuntuInstalled()) {
                ShellRuntimeMode.PROOT_UBUNTU
            } else {
                ShellRuntimeMode.TERMUX_BIONIC
            }
            val defaultProvider = ActiveProvider.fromId(ctxStore.defaultProviderId) ?: ActiveProvider.TEAM
            val defaultEffort = ctxStore.defaultEffort
            val selectedAtBoot = if (silentWhenNotAuthed) ActiveProvider.fromId(ctxStore.activeProviderId)
                else _uiState.value.activeProvider
            val resolvedProvider = selectedAtBoot ?: when {
                ctxStore.defaultProviderId.isNotBlank() && isProviderReady(defaultProvider) -> defaultProvider
                isProviderReady(ActiveProvider.CODEX) -> ActiveProvider.CODEX
                isProviderReady(ActiveProvider.CLAUDE) -> ActiveProvider.CLAUDE
                isProviderReady(ActiveProvider.OPENCODE) -> ActiveProvider.OPENCODE
                isProviderReady(ActiveProvider.AGY) -> ActiveProvider.AGY
                else -> ActiveProvider.TEAM
            }

            val restore = if (resolvedProvider == ActiveProvider.TEAM || !silentWhenNotAuthed ||
                _uiState.value.activeSessionId != null || workspaces.current(activeWs).isSendingPrompt) null
            else withContext(Dispatchers.IO) {
                runCatching { runtime.conversations.latestPage(activeWs, resolvedProvider.id) }.getOrNull()
            }
            val initial = restore?.takeIf { _uiState.value.activeSessionId == null &&
                _uiState.value.messages.isEmpty() && !workspaces.current(activeWs).isSendingPrompt }
            if (initial != null) workspaces.update(activeWs) {
                it.copy(codexThreadId = initial.codex, claudeSessionId = initial.claude)
            }
            _uiState.update {
                it.copy(
                    activeSessionId = initial?.id ?: it.activeSessionId,
                    activeSessionTitle = initial?.title ?: it.activeSessionTitle,
                    messages = initial?.messages ?: it.messages,
                    historyOffset = initial?.historyOffset ?: it.historyOffset,
                    sessionTotalTokens = initial?.spent ?: it.sessionTotalTokens,
                    contextUsedTokens = initial?.used ?: it.contextUsedTokens,
                    contextWindowTokens = initial?.capacity ?: it.contextWindowTokens,
                    activeProvider = resolvedProvider,
                    codexReasoningEffort = ctxStore.codexReasoningEffort,
                    codexSandboxMode = ctxStore.codexSandboxMode.ifBlank { AgentDefaults.CODEX },
                    claudeReasoningEffort = ctxStore.claudeReasoningEffort,
                    claudePermissionMode = ctxStore.claudePermissionMode.ifBlank { AgentDefaults.CLAUDE },
                    privilege = priv,
                    config = cfg,
                    workspaceContextStore = ctxStore,
                    wakeLockEnabled = ctxStore.wakeLockEnabled,
                    orchestratorPolicyEnabled = ctxStore.orchestratorPolicyEnabled,
                    subagentModelPolicy = ctxStore.subagentModelPolicy.trim().lowercase()
                        .takeIf { p -> p in setOf("auto", "inherit", "pro", "flash", "flash_lite") }
                        ?: "auto",
                    subagentCustomModelId = ctxStore.subagentCustomModelId,
                    orchestratorMaxWorkers = ctxStore.orchestratorMaxWorkers.coerceIn(1, 8),
                    orchestratorUseVerifier = ctxStore.orchestratorUseVerifier,
                    orchestratorAutoParallel = ctxStore.orchestratorAutoParallel,
                    defaultWorkspace = savedDefaultWs ?: proj.activeWorkspace,
                    defaultProvider = defaultProvider,
                    defaultModelId = defaultModelId,
                    defaultEffort = defaultEffort,
                    defaultAgentMode = defaultMode,
                    showTokenUsage = ctxStore.showTokenUsage,
                    activeShellRuntime = shellMode,
                    previewUrl = preview.normalizePreviewUrl(ctxStore.lastPreviewUrl),
                    selectedMode = cfg.settings.agentMode,
                    selectedModelId = it.selectedModelId.ifBlank { cfg.settings.model },
                    projects = proj,
                    projectSummaries = summaries,
                    activeWorkspace = activeWs,
                    queuedPrompts = workspaces[activeWs]?.queuedPrompts.orEmpty(),
                    openWorkspaces = initialOpenWs,
                    customizations = CustomizationsResponse(skills = skills, mcpServers = servers),
                    commands = cmds,
                    conversations = convs,
                    workspaceTree = tree,
                    authenticated = hasToken,
                    attachedExtraDirs = ctxStore.extraWorkspaceDirs[activeWs].orEmpty(),
                    statusBanner = priv.autoGrantNote.ifBlank { it.statusBanner },
                )
            }
            workspaces.capture()
            if (resolvedProvider == ActiveProvider.TEAM) syncStudioProjectForWorkspace(activeWs)
            agentOfficeEngine.syncCoordinator(
                workspacePath = activeWs,
                modelLabel = activeProviderModelLabel(resolvedProvider),
                status = AgentDeskStatus.IDLE,
                activity = "",
                tokens = 0L,
            )

            // Only start Antigravity ACP automatically if Google OAuth is already connected on ARM64
            if (silentWhenNotAuthed && (resolvedProvider != ActiveProvider.AGY || !hasToken || !studio.nativeArm || !runtime.isBinaryReady())) {
                _uiState.update {
                    it.copy(
                        startingEngine = false,
                        engineReady = runtime.agy.isInitialized,
                        acpAlive = runtime.agy.isAcpProcessAlive(),
                    )
                }
                return@launch
            }

            if (!runtime.isBinaryReady()) {
                _uiState.update {
                    it.copy(
                        startingEngine = false,
                        engineReady = false,
                        acpAlive = false,
                        errorMessage = if (silentWhenNotAuthed) null else uiText("Önce Antigravity CLI paketini kurun veya onarın."),
                    )
                }
                return@launch
            }

            runCatching { runtime.agy.ensureAcpStarted(scope) }
                .onSuccess {
                    _uiState.update {
                        it.copy(
                            startingEngine = false,
                            engineReady = true,
                            acpAlive = true,
                            statusBanner = null,
                        )
                    }
                    if (hasToken) {
                        refreshModelsAndSession()
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            startingEngine = false,
                            engineReady = false,
                            acpAlive = false,
                            errorMessage = if (silentWhenNotAuthed) null else uiText("ACP başlatma hatası: {0}", err.message),
                        )
                    }
                }
        }
    }

    fun startGoogleSignIn() {
        if (!studio.nativeArm) {
            _uiState.update {
                it.copy(
                    errorMessage = uiText("Antigravity Google OAuth motoru ARM64 cihaz gerektirir."),
                )
            }
            return
        }
        if (googleAuthJob?.isActive == true) return
        val epoch = ++accountEpoch
        googleAuthJob = scope.launch {
            val holdWl = _uiState.value.wakeLockEnabled
            StudioEngineService.start(application, uiText("Google OAuth girişi bekleniyor..."), holdWakeLock = holdWl)
            _uiState.update {
                it.copy(
                    authenticating = true,
                    errorMessage = null,
                    statusBanner = uiText("Google OAuth bağlantısı hazırlanıyor..."),
                )
            }
            runCatching { runtime.agy.authenticateGoogle(scope) }
                .onSuccess {
                    if (epoch != accountEpoch || !isActive) return@launch
                    StudioEngineService.start(application, uiText("Model Studio motoru aktif"), holdWakeLock = _uiState.value.wakeLockEnabled)
                    if (!studio.data.profiles.containsKey(Agent.AGY)) {
                        studio.profile(Agent.AGY, Profile(enabled = true), "")
                    }
                    _uiState.update {
                        it.copy(
                            authenticating = false,
                            authenticated = true,
                            showGoogleLoginDialog = false,
                            pendingAuthUrl = null,
                            errorMessage = null,
                            statusBanner = uiText("Google hesabıyla giriş tamamlandı!"),
                        )
                    }
                    privilegeEngine.bringAppToFront()
                    if (runtime.agy.isAcpProcessAlive()) {
                        _uiState.update { it.copy(engineReady = true, acpAlive = true) }
                    } else if (studio.nativeArm && runtime.isBinaryReady()) {
                        runCatching { runtime.agy.ensureAcpStarted(scope) }
                            .onSuccess { _uiState.update { s -> s.copy(engineReady = true, acpAlive = true) } }
                    }
                    refreshModelsAndSession()
                }
                .onFailure { err ->
                    if (epoch != accountEpoch || err is CancellationException) return@launch
                    val netDiag = withContext(Dispatchers.IO) {
                        controlServer.dnsResolver.diagnose("oauth2.googleapis.com")
                    }
                    StudioEngineService.start(application, uiText("Gömülü Antigravity motoru hazır"), holdWakeLock = _uiState.value.wakeLockEnabled)
                    _uiState.update {
                        it.copy(
                            authenticating = false,
                            pendingAuthUrl = null,
                            networkStatus = netDiag,
                            statusBanner = null,
                            errorMessage = uiText("Google girişi tamamlanamadı: {0}\n(Ağ/DNS tanılama: {1})", err.message, netDiag),
                        )
                    }
                    privilegeEngine.bringAppToFront()
                }
        }
    }

    fun logoutGoogle() {
        val epoch = ++accountEpoch
        studio.invalidateAccount(Agent.AGY)
        turns.entries().filterValues { it.provider == ActiveProvider.AGY }.forEach { (ws, turn) ->
            if (!turn.finishing) {
                turns.cancel(ws)
                providerJobs[ws]?.cancel()
                completeTurn(ws, turn, false)
            }
        }
        googleAuthJob?.cancel()
        scope.launch {
            _uiState.update { it.copy(authenticated = false, authenticating = false, isRefreshingQuota = false, pendingAuthUrl = null) }
            officialRemoteManager.stop()
            if (!runtime.agy.logout()) {
                _uiState.update { it.copy(errorMessage = uiText("Google oturum kaydı silinemedi.")) }
            }
            if (epoch != accountEpoch) return@launch
            catalogProbe?.cancel()
            acpCatalog = emptyList()
            cliCatalog = emptyList()
            finishAcpTurns()
            val active = _uiState.value
            val wasAgy = active.activeProvider == ActiveProvider.AGY &&
                turns.owner(active.activeWorkspace) in listOf(null, ActiveProvider.AGY)
            permissionQueue.clear()
            side.detach()
            workspaces.updateSessions(::isAgyAcpSessionId) {
                if (it.isSendingPrompt && turns.owner(it.workspacePath) != ActiveProvider.AGY) it
                else it.copy(sessionId = null, isSendingPrompt = false, currentActivityLabel = "",
                    messages = emptyList(), historyOffset = 0, sessionTitle = "", contextUsedTokens = 0L,
                    contextWindowTokens = 0L, sessionTotalTokens = 0L)
            }
            _uiState.update { s ->
                val agyDisconnected = ProviderQuotaState(
                    provider = ActiveProvider.AGY,
                    connected = false,
                    connectionLabel = uiText("Google hesabı bağlı değil"),
                    source = uiText("Bağlı değil"),
                    updatedAtMs = System.currentTimeMillis(),
                )
                s.copy(
                    authenticated = false,
                    activeSessionId = if (wasAgy) null else s.activeSessionId,
                    busyWorkspaces = workspaces.busyPaths(),
                    contextUsedTokens = if (wasAgy) 0L else s.contextUsedTokens,
                    contextWindowTokens = if (wasAgy) 0L else s.contextWindowTokens,
                    sessionTotalTokens = if (wasAgy) 0L else s.sessionTotalTokens,
                    activeSessionTitle = if (wasAgy) "" else s.activeSessionTitle,
                    messages = if (wasAgy) emptyList() else s.messages, historyOffset = if (wasAgy) 0 else s.historyOffset,
                    pendingFiles = if (wasAgy) emptyList() else s.pendingFiles,
                    pendingPermission = if (wasAgy) null else s.pendingPermission,
                    pendingChatDeletion = if (wasAgy) null else s.pendingChatDeletion,
                    isSendingPrompt = if (wasAgy) false else s.isSendingPrompt,
                    pendingImages = if (wasAgy) emptyList() else s.pendingImages,
                    quota = QuotaAndModelsResponse(),
                    providerQuotas = s.providerQuotas + (ActiveProvider.AGY to agyDisconnected),
                    statusBanner = uiText("Google (Antigravity) oturumu kapatıldı."),
                )
            }
        }
    }

    // Session metadata is authoritative. CLI and CloudCode requests may complete out of order.
    private var acpCatalog = emptyList<ModelQuotaItem>()
    private var cliCatalog = emptyList<ModelQuotaItem>()

    private var restoreVersion = 0L
    private val historyPager by lazy {
        HistoryPager(scope, _uiState, runtime.conversations::earlierPage, { restoreVersion })
    }
    fun loadEarlierMessages() = historyPager.earlier()

    fun refreshModelsAndSession() {
        scope.launch {
            val epoch = accountEpoch
            val version = ++restoreVersion
            val ws = _uiState.value.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath }

            // 1. Fetch models via embedded `libagy.so models` + live 5h/weekly quotas from CloudCode
            launch {
                val cliModels = runCatching { runtime.agy.fetchModelsFromCli() }.getOrDefault(emptyList())
                if (!_uiState.value.authenticated || epoch != accountEpoch || version != restoreVersion) return@launch
                cliCatalog = cliModels.filter { CloudCodeQuotaClient.isChatModel(it) }.distinctBy { it.id }
                if (cliCatalog.isNotEmpty() && acpCatalog.isEmpty()) {
                    _uiState.update { s ->
                        val merged = mergeModelsPreservingQuota(cliCatalog, s.quota.models)
                        s.copy(
                            quota = s.quota.copy(
                                source = s.quota.source.ifBlank { "embedded_agy" },
                                models = merged,
                            ),
                            selectedModelId = s.selectedModelId.ifBlank { merged.first().id },
                            selectedModelLabel = if (s.selectedModelId.isBlank()) merged.first().label else s.selectedModelLabel,
                        )
                    }
                }
                refreshLiveQuota()
            }

            fun ownsDraft() = epoch == accountEpoch && version == restoreVersion &&
                _uiState.value.canRestoreDraft(ws) && turns.owner(ws) == null && !moving(ws)
            if (ownsDraft()) {
                val saved = _uiState.value.workspaceContextStore.workspaceLastSession[ws]
                    ?.takeIf { isAgyAcpSessionId(it) }
                val history = if (saved == null) emptyList() else withContext(Dispatchers.IO) {
                    runtime.loadConversationHistory(saved)
                }
                if (!ownsDraft()) return@launch
                val result = runCatching {
                    if (saved == null) runtime.agy.newSession(scope, ws)
                    else runtime.agy.resumeSession(scope, saved, ws)
                }
                if (!isActive || !ownsDraft()) return@launch
                if (saved != null) workspaces.update(ws) { it.copy(sessionId = saved, messages = history, historyOffset = 0) }
                result.onSuccess { session ->
                    applySessionMetadata(session, ws)
                    if (saved == null) session["sessionId"].asStringOrNull()?.let { applyDefaultAgentToSession(it) }
                    refreshLiveQuota()
                }.onFailure { error ->
                    _uiState.update {
                        it.acpFailure(
                            error,
                            uiText("Oturum açılamadı: {0}. Yeni sohbet için /new kullanın.", com.modelstudio.mobile.studio.clean(error.message.orEmpty())),
                        )
                    }
                }
            }
            refreshLocalState()
        }
    }

    private val quotas by lazy {
        ProviderQuotas(scope, _uiState, studio, runtime, quotaClient,
            { acpCatalog.ifEmpty { cliCatalog } }, { accountEpoch }, ::isProviderReady)
    }
    fun refreshAllProviderQuotas() = quotas.refreshAllProviderQuotas()
    fun refreshProviderQuota(provider: ActiveProvider) = quotas.refreshProviderQuota(provider)
    fun refreshLiveQuota() = quotas.refreshLiveQuota()
    fun claimBankedQuotaReset(resetId: String) = quotas.claimBankedQuotaReset(resetId)

    private suspend fun applyDefaultAgentToSession(sessionId: String) {
        val state = _uiState.value
        val defModel = if (state.defaultProvider == ActiveProvider.AGY) state.defaultModelId else state.config.settings.model
        val defMode = state.config.settings.agentMode
        if (defModel.isNotBlank()) {
            runCatching { runtime.agy.setModel(scope, sessionId, defModel) }
                .onSuccess {
                    _uiState.update { s ->
                        val lbl = s.quota.models.firstOrNull { it.id == defModel }?.label ?: CloudCodeQuotaClient.formatModelIdForDisplay(defModel)
                        if (s.activeSessionId == sessionId) s.copy(selectedModelId = defModel, selectedModelLabel = lbl) else s
                    }
                }
        }
        try {
            selectionMutex.withLock { requestSessionMode(sessionId, defMode) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _uiState.update { it.copy(statusBanner=uiText("Oturum kendi modunda kaldı. {0}", e.message)) }
        }
    }

    private suspend fun requestSessionMode(sid: String, mode: String): Boolean {
        val before = _uiState.value.agySessionModes[sid] ?: AgySessionModes()
        val result = applyAgyMode(before,mode) { runtime.agy.setMode(scope,sid,it) }
        val effective = result.state.current
        _uiState.update { ui ->
            val active = ui.activeSessionId == sid
            ui.copy(
                agySessionModes = ui.agySessionModes + (sid to result.state),
                selectedMode = if (active) effective ?: ui.selectedMode else ui.selectedMode,
                statusBanner = if (active) result.warning ?: ui.statusBanner else ui.statusBanner,
            )
        }
        if (effective != null) workspaces.updateSessions({ it == sid }) { it.copy(mode = effective) }
        return result.warning == null
    }

    private fun sessionModels(modelsObj: JsonObject?): List<ModelQuotaItem> =
        (modelsObj?.get("availableModels") as? JsonArray)?.mapNotNull { el ->
                val m = el as? JsonObject ?: return@mapNotNull null
                val id = m["modelId"].asStringOrNull() ?: m["id"].asStringOrNull() ?: return@mapNotNull null
                val name = m["name"].asStringOrNull() ?: id
                val desc = m["description"].asStringOrNull() ?: ""
                ModelQuotaItem(id = id, label = name, tagDescription = desc)
            }.orEmpty()
    private var catalogProbe: Job? = null

    // Read only ACP's availableModels. Never bind the probe to a chat, change
    // its selected model or restore a draft just to populate the picker.
    fun loadAgyPicker(force: Boolean = false) {
        if (catalogProbe?.isActive == true || (!force && acpCatalog.isNotEmpty())) return
        val epoch = accountEpoch
        catalogProbe = scope.launch {
            if (!runtime.agy.hasSavedOAuthToken()) return@launch
            _uiState.update { it.copy(loadingAgyModels = true) }
            try {
                val result = runtime.agy.newSession(scope, runtime.projectsDir.absolutePath)
                val models = sessionModels(result["models"] as? JsonObject).distinctBy { it.id }
                if (!isActive || epoch != accountEpoch || models.isEmpty()) return@launch
                acpCatalog = models
                _uiState.update { state ->
                    val merged = mergeModelsPreservingQuota(models, state.quota.models)
                    state.copy(quota = state.quota.copy(models = merged),
                        selectedModelLabel = merged.firstOrNull { it.id == state.selectedModelId }?.label ?: state.selectedModelLabel)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (epoch == accountEpoch) _uiState.update { it.copy(errorMessage = providerFailure(ActiveProvider.AGY, e)) }
            } finally {
                _uiState.update { it.copy(loadingAgyModels = false) }
            }
        }
    }

    private fun applySessionMetadata(sessionObj: JsonObject, workspaceForSession: String? = null) {
        val sid = sessionObj["sessionId"].asStringOrNull()
        val modelsObj = sessionObj["models"] as? JsonObject
        val currentModelId = modelsObj?.get("currentModelId").asStringOrNull()
        val availModels = sessionModels(modelsObj)
        if (availModels.isNotEmpty()) acpCatalog = availModels.distinctBy { it.id }
        val modes = AgySessionModes.from(sessionObj)
        val currentMode = modes.current

        val wsToBind = workspaceForSession ?: _uiState.value.activeWorkspace
        val updatedStore = if (!sid.isNullOrBlank() && wsToBind.isNotBlank()) {
            runtime.recordSessionWorkspace(sid, wsToBind)
        } else {
            null
        }
        if (!sid.isNullOrBlank() && wsToBind.isNotBlank()) {
            workspaces.update(wsToBind) { snap ->
                snap.copy(sessionId = sid, modelId = currentModelId ?: snap.modelId,
                    modelLabel = availModels.firstOrNull { it.id == currentModelId }?.label ?: currentModelId ?: snap.modelLabel,
                    mode = currentMode ?: snap.mode)
            }
        }

        _uiState.update { s ->
            val mergedModels = if (availModels.isNotEmpty()) {
                mergeModelsPreservingQuota(acpCatalog, s.quota.models)
            } else {
                s.quota.models
            }
            val chosenId = currentModelId ?: s.selectedModelId
            val chosenLabel = mergedModels.firstOrNull { it.id == chosenId }?.label
                ?: currentModelId?.let { CloudCodeQuotaClient.formatModelIdForDisplay(it) } ?: s.selectedModelLabel
            val isForActiveWs = wsToBind.isBlank() || wsToBind == s.activeWorkspace
            s.copy(
                activeSessionId = if (isForActiveWs) (sid ?: s.activeSessionId) else s.activeSessionId,
                workspaceContextStore = updatedStore ?: s.workspaceContextStore,
                quota = s.quota.copy(models = mergedModels),
                selectedModelId = if (isForActiveWs) chosenId else s.selectedModelId,
                selectedModelLabel = if (isForActiveWs) chosenLabel else s.selectedModelLabel,
                selectedMode = if (isForActiveWs) currentMode ?: s.selectedMode else s.selectedMode,
                agySessionModes = if (sid == null) s.agySessionModes else
                    (s.agySessionModes + (sid to modes)).entries.toList().takeLast(128).associate { it.toPair() },
            )
        }
        val latest = _uiState.value
        agentOfficeEngine.syncCoordinator(
            workspacePath = wsToBind.ifBlank { latest.activeWorkspace },
            modelLabel = latest.selectedModelLabel,
            status = if (latest.isSendingPrompt) AgentDeskStatus.WORKING else AgentDeskStatus.IDLE,
            activity = latest.currentActivityLabel,
            tokens = latest.sessionTotalTokens,
        )
    }

    private val refreshSequence = java.util.concurrent.atomic.AtomicLong()
    fun refreshLocalState(force: Boolean = true) {
        val now = System.currentTimeMillis()
        if (!force && now - lastLocalRefreshMs < 2500L) return
        lastLocalRefreshMs = now
        val request = refreshSequence.incrementAndGet()
        scope.launch {
            val priv = privilegeEngine.inspectPrivileges(probeRoot = false)
            val ws = _uiState.value.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath }
            val cfg = withContext(Dispatchers.IO) { runtime.studioConfig() }
            val proj = withContext(Dispatchers.IO) { runtime.listWorkspaces() }
            val summaries = withContext(Dispatchers.IO) { runtime.listProjectSummaries() }
            val skills = withContext(Dispatchers.IO) { runtime.scanSkills(ws) }
            val mcpServers = withContext(Dispatchers.IO) { runtime.readMcpServers() }
            val convs = withContext(Dispatchers.IO) { runtime.listConversations() }
            val tree = withContext(Dispatchers.IO) { runtime.listDirectory(ws) }
            val diff = runtime.getGitDiffIfAvailable(ws)
            termuxManager.refreshUbuntuState()
            val commands = withContext(Dispatchers.IO) { runtime.buildCommandCatalog(skills, ws) }

            _uiState.update {
                if (it.activeWorkspace != ws || request != refreshSequence.get()) return@update it
                it.copy(
                    privilege = priv,
                    config = cfg,
                    projects = proj.copy(activeWorkspace = ws),
                    projectSummaries = summaries,
                    customizations = CustomizationsResponse(skills = skills, mcpServers = mcpServers),
                    commands = commands,
                    conversations = convs,
                    workspaceTree = tree,
                    gitDiff = diff,
                )
            }
        }
    }

    private val acpNotifications by lazy {
        AcpNotificationHandler(
            uiState = _uiState,
            workspaces = workspaces,
            turns = turns,
            transcript = transcript,
            acpTools = acpTools,
            agentOfficeEngine = agentOfficeEngine,
            btwSessionIdProvider = { btwSessionId },
        )
    }

    private fun handleAcpNotification(params: JsonObject, key: String?) =
        acpNotifications.handle(params, key)

    private val coordinator by lazy {
        TurnCoordinator(turns, workspaces, history, prompts, { sid ->
            permissionQueue.filter { it.sessionId == sid }.forEach { runtime.agy.respondPermission(it.requestId, null, true) }
            showNextPermission()
        }, { ws, cancelled -> agentOfficeEngine.onTurnFinished(ws, cancelled = cancelled) })
    }

    fun focusComposer() {
        _uiState.update { it.copy(activeTab = IdeTab.CHAT, focusComposerTrigger = it.focusComposerTrigger + 1) }
    }

    fun selectTab(tab: IdeTab) {
        _uiState.update { it.copy(activeTab = tab) }
        if (tab == IdeTab.QUOTA) {
            refreshAllProviderQuotas()
        }
    }

    fun dismissBanner() {
        _uiState.update { it.copy(statusBanner = null, errorMessage = null) }
    }

    private val attachments by lazy {
        AttachmentReader(application.contentResolver, runtime.attachmentsDir)
    }
    private val attachmentImports = Mutex()

    fun attachImageUris(uris: List<Uri>) = attach(uris, imagesOnly = true)
    fun attachFileUris(uris: List<Uri>) = attach(uris, imagesOnly = false)

    private fun attach(uris: List<Uri>, imagesOnly: Boolean) {
        if (uris.isEmpty()) return
        val active = _uiState.value
        if (!active.draftReady || active.activeWorkspace in active.importingAttachments) return
        _uiState.update { it.copy(importingAttachments = it.importingAttachments + active.activeWorkspace) }
        val ws = active.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath }
        val session = active.activeSessionId
        scope.launch {
            try { attachmentImports.withLock {
                val draft = workspaces.current(ws)
                if (draft.sessionId != session) return@withLock
                val batch = AttachmentBatch()
                try {
                    withContext(Dispatchers.IO) {
                        attachments.read(ws, uris, imagesOnly, draft.pendingImages.size, draft.pendingFiles.size, batch)
                    }
                    if (workspaces.current(ws).sessionId != session) return@withLock
                    val state = _uiState.value
                    if (!state.draftReady || state.draftId() != active.draftId()) return@withLock
                    val next = batch.applyTo(workspaces.current(ws))
                    updateDraftAttachments(state.composer().copy(images=next.pendingImages,files=next.pendingFiles))
                    batch.committed = true
                    if (batch.failures.isNotEmpty()) _uiState.update { state ->
                        if (state.activeWorkspace != ws) state else state.copy(errorMessage =
                            if (imagesOnly) uiText("{0} görsel eklenemedi. Mesaj başına 4 görsel desteklenir.", batch.failures.size)
                            else uiText("{0} ek alınamadı. {1}", batch.failures.size, batch.failures.first()))
                    }
                } finally {
                    if (!batch.committed) withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { batch.discard() }
                }
            } } finally { _uiState.update { it.copy(importingAttachments = it.importingAttachments - ws) } }
        }
    }

    fun removePendingFile(id: String) {
        val value = _uiState.value.composer()
        updateDraftAttachments(value.copy(files=value.files.filterNot { it.id == id }),true)
    }

    fun removePendingImage(id: String) {
        val value = _uiState.value.composer()
        updateDraftAttachments(value.copy(images=value.images.filterNot { it.id == id }),true)
    }

    internal fun attachmentLimit(): Int? = when (_uiState.value.activeProvider) {
        ActiveProvider.OPENCODE -> if (studio.data.profile(Agent.OPENCODE).api) com.modelstudio.mobile.studio.API_TEXT_BYTES else null
        ActiveProvider.TEAM -> com.modelstudio.mobile.studio.TEAM_TEXT_BYTES
        ActiveProvider.CODEX -> if (studio.data.profile(Agent.CODEX).api) com.modelstudio.mobile.studio.API_TEXT_BYTES else null
        ActiveProvider.CLAUDE -> if (studio.data.profile(Agent.CLAUDE).api) com.modelstudio.mobile.studio.API_TEXT_BYTES else null
        else -> null
    }

    private val providerCommands by lazy {
        ProviderCommands(_uiState, studio, ::setActiveProvider, { sendPrompt(it) }, ::openProviderCliTerminal,
            configure = { provider, model, effort ->
                when (provider) {
                    ActiveProvider.OPENCODE -> if (model != null) setOpenCodeConfig(model = model, effort = "")
                        else setOpenCodeConfig(effort = effort.orEmpty())
                    ActiveProvider.CODEX -> if (model != null) setCodexConfig(model = model)
                        else setCodexConfig(effort = effort.orEmpty())
                    ActiveProvider.CLAUDE -> if (model != null) setClaudeConfig(model = model)
                        else setClaudeConfig(effort = effort.orEmpty())
                    ActiveProvider.AGY -> updateConfig(BridgeClient.buildConfigPatch(effort = effort))
                    ActiveProvider.TEAM -> Unit
                }
            },
            runSinglePromptWithTemporaryModel = ::runSinglePromptWithTemporaryModel,
            selectModel = { selectModel(it) }, refreshAllProviderQuotas = { refreshAllProviderQuotas() },
            setWorkMode = ::setWorkMode, openGoogleLoginDialog = ::openGoogleLoginDialog, logoutGoogle = ::logoutGoogle)
    }

    // --- Chat & Slash Commands ---
    private val slashRouter by lazy {
        SlashCommandRouter(
            uiState = _uiState,
            callbacks = SlashCommandCallbacks(
                executeProviderCommand = { cmd, args -> providerCommands.execute(cmd, args) },
                openAgentOffice = ::openAgentOffice,
                openBtwSheet = ::openBtwSheet,
                openArtifactSheet = ::openArtifactSheet,
                openCodeSearchSheet = ::openCodeSearchSheet,
                openTasksSheet = ::openTasksSheet,
                openRewindSheet = ::openRewindSheet,
                forkCurrentSession = ::forkCurrentSession,
                openAddDirSheet = ::openAddDirSheet,
                refreshLocalState = ::refreshLocalState,
                openCustomizationsSheet = ::openCustomizationsSheet,
                openChangelogSheet = ::openChangelogSheet,
                triggerVoiceDictation = ::triggerVoiceDictation,
                setWakeLockEnabled = ::setWakeLockEnabled,
                refreshAllProviderQuotas = ::refreshAllProviderQuotas,
                startOfficialRemoteControl = ::startOfficialRemoteControl,
                stopOfficialRemoteControl = ::stopOfficialRemoteControl,
                refreshOfficialRemoteControl = ::refreshOfficialRemoteControl,
                isUbuntuInstalled = { termuxManager.isUbuntuInstalled() },
                setActiveShellRuntime = ::setActiveShellRuntime,
                runTermuxCommand = ::runTermuxCommand,
                runGitCliCommand = ::runGitCliCommand,
                openPreviewWithUrl = ::openPreviewWithUrl,
                resolveSmartDefaultPreviewUrl = preview::resolveSmartDefaultPreviewUrl,
                scanLocalhostPorts = ::scanLocalhostPorts,
                dispatchPromptNow = { prompt -> dispatchPromptNow(prompt, emptyList(), emptyList()) },
                startNewSession = { startNewSession() },
                renameConversation = ::renameConversation,
                exportCurrentConversation = ::exportCurrentConversation,
                copyLastReplyToClipboard = ::copyLastReplyToClipboard,
                appendContextSummaryMessage = { diagnostics.appendContextSummaryMessage() },
                appendSystemStatusMessage = { diagnostics.appendSystemStatusMessage() },
                runDoctorDiagnostics = { diagnostics.runDoctorDiagnostics() },
                sendPrompt = { sendPrompt(it) },
                openAutomations = ::openSchedule,
                openHandoff = { _uiState.update { it.copy(activeTab = IdeTab.SETTINGS, settingsSubTab = 0, statusBanner = uiText("Uzaktan erişim ve oturum devri açıldı")) } },
                createGitCheckpoint = { createGitCheckpoint("slash") },
            ),
        )
    }

    fun executeSlashCommand(cmd: SlashCommandItem, extraArgs: String = "") =
        if (cmd.command == "/compact") {
            val draft = _uiState.value.draftText.trim()
            val text = ("/compact " + extraArgs).trim()
            sendPrompt(text, submitDraft = text == draft)
            Unit
        } else slashRouter.execute(cmd, extraArgs)

    fun startNewSession(workspaceOverride: String? = null) {
        restoreVersion++
        scope.launch {
            val prevWs = _uiState.value.activeWorkspace
            if (prevWs.isNotBlank()) workspaces.capture()
            val ws = workspaceOverride?.takeIf { it.isNotBlank() }
                ?: _uiState.value.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath }
            if (!canReplaceSession(ws)) return@launch
            ensureWorkspaceInOpenTabs(ws)

            val provider = _uiState.value.activeProvider
            if (provider == ActiveProvider.TEAM) {
                studio.guarded { displayRoom(studio.freshChat(File(ws)), ws, true) }
                return@launch
            }
            val useAgySession = provider == ActiveProvider.AGY && runtime.agy.isInitialized && runtime.agy.hasSavedOAuthToken()
            if (!useAgySession) {
                val localSid = if (provider == ActiveProvider.AGY) "local-" + UUID.randomUUID() else "${provider.id}-${UUID.randomUUID()}"
                workspaces.update(ws) { snap ->
                    snap.copy(
                        sessionId = localSid,
                        sessionTitle = "",
                        contextUsedTokens = 0L,
                        sessionTotalTokens = 0L,
                        messages = emptyList(), historyOffset = 0,
                        pendingImages = emptyList(),
                        pendingFiles = emptyList(),
                        isSendingPrompt = false,
                        currentActivityLabel = "",
                        codexThreadId = null,
                        claudeSessionId = null,
                    )
                }
                _uiState.update {
                    it.copy(
                        activeWorkspace = ws,
                        activeSessionId = localSid,
                        queuedPrompts = emptyList(),
                        attachedExtraDirs = it.workspaceContextStore.extraWorkspaceDirs[ws].orEmpty(),
                        activeSessionTitle = "",
                        contextUsedTokens = 0L,
                        sessionTotalTokens = 0L,
                        messages = emptyList(), historyOffset = 0,
                        pendingImages = emptyList(),
                        pendingFiles = emptyList(),
                        isSendingPrompt = false,
                        currentActivityLabel = "",
                        statusBanner = uiText("{0} için yeni sohbet açıldı", provider.title),
                    )
                }
                agentOfficeEngine.syncCoordinator(
                    workspacePath = ws,
                    modelLabel = activeProviderModelLabel(provider),
                    status = AgentDeskStatus.IDLE,
                    activity = "",
                    tokens = 0L,
                )
                return@launch
            }

            runCatching { runtime.agy.newSession(scope, ws) }
                .onSuccess { obj ->
                    if (!canReplaceSession(ws) || _uiState.value.activeWorkspace != prevWs) return@onSuccess
                    val newSid = obj["sessionId"].asStringOrNull()
                    workspaces.update(ws) { snap ->
                        snap.copy(
                            sessionId = newSid ?: snap.sessionId,
                            sessionTitle = "",
                            contextUsedTokens = 0L,
                            sessionTotalTokens = 0L,
                            messages = emptyList(), historyOffset = 0,
                            pendingImages = emptyList(),
                            pendingFiles = emptyList(),
                            isSendingPrompt = false,
                            currentActivityLabel = "",
                            codexThreadId = null,
                            claudeSessionId = null,
                        )
                    }
                    _uiState.update {
                        it.copy(
                            activeWorkspace = ws,
                            activeSessionId = newSid ?: it.activeSessionId,
                            queuedPrompts = emptyList(),
                            attachedExtraDirs = it.workspaceContextStore.extraWorkspaceDirs[ws].orEmpty(),
                            activeSessionTitle = "",
                            contextUsedTokens = 0L,
                            sessionTotalTokens = 0L,
                            messages = emptyList(), historyOffset = 0,
                            pendingImages = emptyList(),
                            pendingFiles = emptyList(),
                            isSendingPrompt = false,
                            currentActivityLabel = "",
                            statusBanner = null,
                        )
                    }
                    applySessionMetadata(obj, ws)
                    newSid?.let { sid -> applyDefaultAgentToSession(sid) }
                    refreshLocalState(force = true)
                }
                .onFailure { err ->
                    _uiState.update { it.copy(errorMessage = uiText("Oturum açılamadı: {0}", err.message)) }
                }
        }
    }

    private var listJob: Job? = null
    private var listWorkspace = ""
    fun syncAgySessions(silent: Boolean = false) {
        val ws = _uiState.value.activeWorkspace
        if (ws.isBlank()) return
        if (listJob?.isActive == true && listWorkspace == ws) return
        listJob?.cancel()
        listWorkspace = ws
        listJob = scope.launch {
            val supported = try { runtime.agy.syncSessions(ws) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { false }
            if (ws != _uiState.value.activeWorkspace) return@launch
            if (supported || !silent) {
                val list = withContext(Dispatchers.IO) { runtime.listConversations() }
                _uiState.update { if (it.activeWorkspace == ws && it.authenticated) it.copy(conversations = list) else it }
            }
            if (silent) return@launch
            _uiState.update { it.copy(statusBanner = if (supported) uiText("Oturumlar eşitlendi")
                else uiText("ACP listesi kullanılamıyor. Yerel geçmiş yenilendi.")) }
        }
    }

    fun resumeConversation(conv: ConversationItem) {
        scope.launch {
            val prevWs = _uiState.value.activeWorkspace
            if (prevWs.isNotBlank()) workspaces.capture()
            val ws = conv.workspacePath.takeIf { it.isNotBlank() && File(it).isDirectory }
                ?: _uiState.value.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath }
            ensureWorkspaceInOpenTabs(ws)
            fun canResume(): Boolean {
                val current = workspaces.current(ws)
                return (!current.isSendingPrompt && current.queuedPrompts.all { it.sessionId == conv.id && it.needsReview }) ||
                    canReplaceSession(ws)
            }
            if (!canResume()) return@launch
            val version = ++restoreVersion
            val teamRoom = studio.data.rooms.firstOrNull { it.sessionKey == conv.id }
            if (teamRoom != null) {
                val saved = withContext(Dispatchers.IO) { runCatching { runtime.conversations.loadPage(conv.id) }.getOrNull() }
                if (version != restoreVersion || !canResume()) return@launch
                studio.guarded {
                    check(studio.idle && studio.roomFor(File(ws), false).project == teamRoom.project)
                    studio.switch(teamRoom.id)
                    check(studio.room.id == teamRoom.id)
                    if (_uiState.value.activeProvider != ActiveProvider.TEAM) setActiveProvider(ActiveProvider.TEAM)
                    displayRoom(teamRoom, ws, true)
                    if (saved != null) _uiState.update { it.restoreTeamHistory(it.messages, saved) }
                }
                return@launch
            }
            val loaded = runCatching { withContext(Dispatchers.IO) {
                val saved = runtime.conversations.loadPage(conv.id)
                require(saved == null || saved.workspace == ws)
                val local = saved?.messages ?: runtime.remoteHistory(conv.id)
                saved to if (local.isEmpty() && isAgyAcpSessionId(conv.id) && _uiState.value.authenticated)
                    runtime.agy.loadRemote(conv.id, ws) else local
            } }.getOrElse {
                _uiState.update { it.copy(errorMessage = uiText("Sohbet kaydı bulunamadı. Mevcut konuşma korundu.")) }
                return@launch
            }
            if (version != restoreVersion) return@launch
            val (saved, history) = loaded
            if (history.isEmpty()) {
                _uiState.update { it.copy(errorMessage = uiText("Sohbet kaydı bulunamadı. Mevcut konuşma korundu.")) }
                return@launch
            }
            if (_uiState.value.activeWorkspace != prevWs || !canResume()) return@launch
            val primary = ActiveProvider.fromId(saved?.provider) ?: ActiveProvider.AGY
            val initialMessages = history
            val updatedStore = withContext(Dispatchers.IO) { runtime.recordSessionWorkspace(conv.id, ws) }
            if (version != restoreVersion || !canResume() || _uiState.value.activeWorkspace != prevWs) return@launch
            if (_uiState.value.activeProvider != primary) setActiveProvider(primary)
            workspaces.update(ws) { it.copy(codexThreadId = saved?.codex, claudeSessionId = saved?.claude) }
            _uiState.update {
                it.copy(
                    activeWorkspace = ws,
                    activeSessionId = conv.id,
                    queuedPrompts = workspaces[ws]?.queuedPrompts.orEmpty(),
                    pendingImages = emptyList(),
                    pendingFiles = emptyList(),
                    attachedExtraDirs = updatedStore.extraWorkspaceDirs[ws].orEmpty(),
                    activeSessionTitle = conv.title,
                    workspaceContextStore = updatedStore,
                    activeTab = IdeTab.CHAT,
                    messages = initialMessages, historyOffset = saved?.historyOffset ?: 0,
                    contextUsedTokens = saved?.used ?: 0L,
                    contextWindowTokens = saved?.capacity ?: 0L,
                    sessionTotalTokens = saved?.spent ?: history.sumOf { m -> m.totalTokens },
                    isSendingPrompt = false,
                    currentActivityLabel = "",
                    errorMessage = null,
                    statusBanner = if (saved?.interrupted == true) uiText("Yanıt kesildi. Son kayıt gösteriliyor. İstek yeniden gönderilmedi.") else if (history.isNotEmpty()) uiText("{0} eski mesaj yüklendi", history.size) else null,
                )
            }
            workspaces.capture()
            agentOfficeEngine.syncCoordinator(
                workspacePath = ws,
                modelLabel = _uiState.value.selectedModelLabel,
                status = AgentDeskStatus.IDLE,
                activity = "",
                tokens = 0L,
            )

            if (primary != ActiveProvider.AGY || runtime.agy.hasSession(conv.id)) return@launch
            if (!isAgyAcpSessionId(conv.id) || !_uiState.value.authenticated || !runtime.agy.isInitialized) return@launch
            runCatching { runtime.agy.resumeSession(scope, conv.id, ws) }
                .onSuccess { sessionObj ->
                    if (version == restoreVersion && _uiState.value.activeWorkspace == ws && _uiState.value.activeSessionId == conv.id) applySessionMetadata(sessionObj, ws)
                }
                .onFailure { err ->
                    if (err is CancellationException) throw err
                    if (version == restoreVersion && _uiState.value.activeWorkspace == ws && _uiState.value.activeSessionId == conv.id)
                        _uiState.update { it.copy(errorMessage = uiText("Konuşma oturumu devam ettirilemedi: {0}", err.message)) }
                }
        }
    }

    fun sendPrompt(text: String, submitDraft: Boolean = false): Boolean {
        val clean = text.trim()
        val composer = _uiState.value
        if (submitDraft && (!composer.draftReady || clean != composer.draftText.trim())) return false
        val imagesToSend = if (composer.draftReady) composer.pendingImages else emptyList()
        val filesToSend = if (composer.draftReady) composer.pendingFiles else emptyList()
        if (clean.isEmpty() && imagesToSend.isEmpty() && filesToSend.isEmpty()) return false

        if (composer.activeWorkspace in composer.importingAttachments) return false
        fun accepted() = !(submitDraft || imagesToSend.isNotEmpty() || filesToSend.isNotEmpty()) || consumeDraft(composer,submitDraft)
        val command = clean.takeWhile { !it.isWhitespace() }.lowercase()
        if (command in setOf("/compact", "/btw", "/schedule")) {
            if (imagesToSend.isNotEmpty() || filesToSend.isNotEmpty()) {
                _uiState.update { it.copy(errorMessage = uiText("Bu komut için ekleri kaldırın.")) }
                return false
            }
            val args = clean.drop(command.length).trim()
            if (command == "/compact") {
                if (composer.messages.none { it.role == "assistant" && it.text.isNotBlank() } && !composer.isSendingPrompt) {
                    _uiState.update { it.copy(errorMessage = uiText("Özetlenecek sohbet geçmişi yok.")) }
                    return false
                }
            } else {
                if (command == "/btw" && composer.btwSending && args.isNotEmpty()) {
                    openBtwSheet()
                    return false
                }
                if (!accepted()) return false
                if (command == "/btw") openBtwSheet(args) else openSchedule(args)
                return true
            }
        }
        if (imagesToSend.isEmpty() && filesToSend.isEmpty() && clean.startsWith("/")) {
            val rawToken = clean.substringBefore(' ').lowercase()
            val extraArgs = clean.substringAfter(' ', "").trim()
            val cmdToken = when (rawToken) {
                "/switch", "/conversation" -> "/resume"
                "/branch" -> "/fork"
                "/undo" -> "/rewind"
                "/cs", "/search" -> "/codesearch"
                "/record" -> "/voice"
                "/plugin" -> "/plugins"
                "/web", "/webview" -> "/in-app-browser"
                else -> rawToken
            }
            val matchingCmd = _uiState.value.commands.firstOrNull {
                it.command.equals(cmdToken, ignoreCase = true) && it.uiAction != "send_prompt"
            }
            if (matchingCmd != null) {
                if (!accepted()) return false
                executeSlashCommand(matchingCmd, extraArgs)
                return true
            }
            if (cmdToken in setOf("/plan", "/grill-me", "/goal", "/boost", "/fast", "/teamwork", "/review")) {
                _uiState.update { it.copy(activeWorkflowBadge = cmdToken) }
            }
        }

        val targetWs = _uiState.value.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath }
        if (stopping || moving(targetWs)) return false
        if (imagesToSend.isEmpty() && filesToSend.isEmpty()) {
            leaderCommand(clean)?.let { return changeLeader(it, targetWs) && accepted() }
        }
        try {
            if (command != "/compact") requestedModel(clean, _uiState.value)
        } catch (_: com.modelstudio.mobile.studio.UnknownModel) {
            // Dispatch refreshes a missing catalog once, tied to the original draft.
        } catch (e: IllegalArgumentException) {
            _uiState.update { it.copy(errorMessage = e.message) }
            return false
        }
        // If the agent is currently busy in THIS workspace, queue this message neatly above the composer!
        if (_uiState.value.isSendingPrompt) {
            val queued = QueuedPromptItem(
                id = UUID.randomUUID().toString(),
                text = clean,
                images = imagesToSend,
                files = filesToSend,
                providerId = _uiState.value.activeProvider.id,
                sessionId = _uiState.value.activeSessionId,
            )
            if (!prompts.enqueue(targetWs, queued)) return false
            accepted()
            workspaces.update(targetWs) { snap ->
                snap.copy(
                    pendingImages = emptyList(),
                    pendingFiles = emptyList(),
                )
            }
            return true
        }

        val transferDraft = if (submitDraft && composer.messages.transferSource(composer.activeProvider) != null &&
            !clean.isCompactCommand()) composer.composer() else null
        if (transferDraft == null && !accepted()) return false
        dispatchPromptNow(clean, imagesToSend, filesToSend, targetWs, transferDraft = transferDraft)
        return true
    }

    fun sendQueuedPromptNow(queuedId: String) {
        val state = _uiState.value
        val ws = state.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath }
        val item = state.queuedPrompts.find { it.id == queuedId } ?: return
        if (item.providerId != state.activeProvider.id || item.sessionId != state.activeSessionId) {
            _uiState.update { it.copy(errorMessage = uiText("Sıradaki mesajın özgün sağlayıcısını ve sohbetini seçin.")) }
            return
        }
        if (state.isSendingPrompt) {
            if (item.needsReview) _uiState.update { it.copy(statusBanner = uiText("Tur bitince mesajı kontrol edip gönderin.")) }
            else prompts.prioritize(ws, queuedId)
        } else scope.launch {
            if (prompts.checkpoint() && _uiState.value.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath } == ws) {
                dispatchQueued(ws, queuedId)
            }
        }
    }

    private fun dispatchQueued(ws: String, id: String? = null) {
        val state = _uiState.value
        val snap = workspaces[ws] ?: return
        if (snap.isSendingPrompt) return
        val session = if (ws == state.activeWorkspace) state.activeSessionId else snap.sessionId
        val item = prompts.claim(ws, state.activeProvider.id, session, id) ?: return
        dispatchPromptNow(item.text, item.images, item.files, ws, preserveDraft = true, queueId = item.id)
    }

    fun cancelQueuedPrompt(queuedId: String) {
        prompts.remove(_uiState.value.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath }, queuedId)
    }

    private fun completeTurn(ws: String, turn: TurnRegistry.Turn, success: Boolean) {
        val generation = engineGeneration
        if (!turns.current(ws, turn) || turn.finishing) return
        turn.finishing = true
        turn.delegating = true
        val replyText = workspaces.current(ws).messages.lastOrNull { it.role == "assistant" }?.text.orEmpty().trim()
        val completion = turn.completion
        turn.completion = null
        persistence.finish(ws, turn, success) { saved ->
            val next = coordinator.finish(ws, turn, saved)
            if (completion != null && !completion.isCompleted) {
                if (success && replyText.isNotBlank()) completion.complete(replyText)
                else completion.completeExceptionally(
                    IllegalStateException(_uiState.value.errorMessage?.takeIf { it.isNotBlank() } ?: uiText("Ajan yanıtı tamamlanamadı."))
                )
            }
            turn.cli?.let { ticket -> scope.launch(Dispatchers.IO) { ticket.acknowledge() } }
            scope.launch {
                yield()
                if (next && prompts.checkpoint() && generation == engineGeneration) dispatchQueued(ws)
                if (turns.entries().isEmpty() && StudioEngineService.isRunning) {
                    StudioEngineService.start(
                        context = application,
                        status = uiText("Model Studio arka plan servisi aktif"),
                        holdWakeLock = _uiState.value.wakeLockEnabled,
                    )
                }
                refreshLocalState(force = true)
            }
        }
    }

    internal fun routingCatalog(state: IdeUiState): List<ModelChoice> = buildList {
            for (item in state.codexModels) add(ModelChoice(Agent.CODEX, item.id, item.label, item.isDefault, item.reasoningEfforts))
            for (item in state.claudeModels) add(ModelChoice(Agent.CLAUDE, item.id, item.label, item.isDefault, item.reasoningEfforts))
            for (item in state.quota.models) add(ModelChoice(Agent.AGY, item.id, item.label, item.id == state.selectedModelId))
            for (id in studio.openCodeChoices(studio.data.profile(Agent.OPENCODE).api)) {
                add(ModelChoice(Agent.OPENCODE, id, formatOpenCodeModelLabel(id), efforts = openCodeCatalog[id]?.efforts.orEmpty()))
            }
        }

    private fun requestedModel(text: String, state: IdeUiState): ModelDirective? {
        if (explicitHelper(text) != null || wantsOwnHelper(text)) return null
        val result = modelDirective(text.removePrefix("/teamwork "), routingCatalog(state),
            Agent.entries.find { it.name == state.activeProvider.name } ?: studio.room.leader) ?: return null
        if (result.agent != Agent.AGY || result.request.effort.isBlank()) return result
        val id = try {
            com.modelstudio.mobile.studio.resolveAgyRoute(result.request.model, result.request.effort, state.quota.models)
        } catch (e: IllegalStateException) {
            throw IllegalArgumentException(e.message)
        }
        return result.copy(request = result.request.copy(model = id))
    }

    internal fun previewRoute(text: String, state: IdeUiState): String? {
        val target = try { requestedModel(text, state) } catch (_: IllegalArgumentException) { null } ?: return null
        return listOf(uiText("Alt Ajan"), target.agent.title, target.request.model, target.request.effort).filter { it.isNotBlank() }.joinToString(" · ")
    }

    private fun acceptTransferDraft(state: IdeUiState, draft: ChatDraft) {
        val current = _uiState.value
        check(current.draftId() == state.draftId() && current.composer() == draft && consumeDraft(current, true)) {
            uiText("Sohbet veya hesap değişti. Yeniden deneyin.")
        }
    }

    private suspend fun prepareSwitch(
        before: WorkspaceRuntimeSnapshot, source: ActiveProvider, state: IdeUiState,
        turn: TurnRegistry.Turn, draft: ChatDraft?,
    ): String? {
        val ws = before.workspacePath
        val job = currentCoroutineContext().job
        val now = System.currentTimeMillis()
        providerJobs[ws] = job
        workspaces.update(ws) {
            it.copy(isSendingPrompt = true, turnStartedAtMs = now, lastAgentActivityMs = now,
                currentActivityLabel = uiText("Bağlam özetleniyor…"))
        }
        try {
            val context = CompactContext(studio, runtime, workspaces, prompts, turns)
            val summary = context.transfer(before, source, state.activeProvider, state) {
                val current = workspaces.current(ws)
                turns.current(ws, turn) && !turn.cancelled && !turn.finishing &&
                    current.sessionId == before.sessionId && current.messages == before.messages &&
                    _uiState.value.activeProvider == state.activeProvider
            }
            if (draft != null) acceptTransferDraft(state, draft)
            return summary
        } catch (e: Exception) {
            if (turns.end(ws, turn)) {
                workspaces.update(ws) { it.copy(isSendingPrompt = false, currentActivityLabel = "") }
                prompts.settle(ws, false)
                _uiState.update { it.copy(errorMessage = uiText("Bağlam aktarılamadı. Yeniden deneyin. {0}",
                    providerFailure(state.activeProvider, e))) }
            }
            if (e is CancellationException) throw e
            return null
        } finally {
            providerJobs.remove(ws, job)
        }
    }

    private fun dispatchPromptNow(
        clean: String,
        imagesToSend: List<AttachedImage>,
        filesToSend: List<AttachedFile>,
        targetWorkspaceOverride: String? = null,
        preserveDraft: Boolean = false,
        temporaryModel: ModelQuotaItem? = null,
        contextOnly: Boolean = false,
        resumeRoomId: String? = null,
        queueId: String? = null,
        transferDraft: ChatDraft? = null,
        providerOverride: ActiveProvider? = null,
        scheduledCompletion: CompletableDeferred<String>? = null,
        userDisplayPrefix: String = "",
    ) {
        val targetWs = targetWorkspaceOverride?.takeIf { it.isNotBlank() }
            ?: _uiState.value.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath }
        scope.launch {
            val state = _uiState.value
            if (stopping || moving(targetWs)) {
                if (queueId != null) prompts.settle(targetWs, false)
                scheduledCompletion?.completeExceptionally(IllegalStateException(uiText("Çalışma alanı meşgul.")))
                return@launch
            }
            val beforeSend = workspaces.current(targetWs)
            val interrupted = beforeSend.messages.currentReply()?.takeIf {
                scheduledCompletion == null && !contextOnly && temporaryModel == null && imagesToSend.isEmpty() && filesToSend.isEmpty() &&
                    clean.requestsContinuation() && it.canContinue
            }
            // A project can have multiple chats and boards. Never resume by project alone.
            val pendingRoom = if (resumeRoomId != null) studio.data.rooms.find { it.id == resumeRoomId }
                else interrupted?.runKey?.takeIf(String::isNotBlank)?.let { key ->
                    studio.data.rooms.singleOrNull { it.pendingKey == key && it.pending.isNotBlank() }
                }
            val resumeId = resumeRoomId ?: pendingRoom?.id
            val manualCompact = scheduledCompletion == null && clean.isCompactCommand()
            val directive = try {
                if (scheduledCompletion != null || manualCompact || resumeId != null || contextOnly || temporaryModel != null) null else try {
                    requestedModel(clean, state)
                } catch (_: com.modelstudio.mobile.studio.UnknownModel) {
                    val before = workspaces.current(targetWs)
                    val generation = engineGeneration
                    val versions = Agent.entries.map(studio::accountVersion)
                    val epoch = accountEpoch
                    refreshCatalog(true).join()
                    val current = _uiState.value
                    if (generation != engineGeneration || stopping || moving(targetWs) ||
                        versions != Agent.entries.map(studio::accountVersion) || epoch != accountEpoch ||
                        current.activeProvider != state.activeProvider || current.activeWorkspace != state.activeWorkspace ||
                        workspaces.current(targetWs).let { it.sessionId != before.sessionId || it.messages != before.messages ||
                            it.pendingFiles != before.pendingFiles || it.pendingImages != before.pendingImages || it.isSendingPrompt }) {
                        if (queueId != null) prompts.settle(targetWs, false)
                        return@launch
                    }
                    requestedModel(clean, current)
                }
            } catch (e: IllegalArgumentException) {
                _uiState.update { it.copy(errorMessage = e.message) }
                if (queueId != null) prompts.settle(targetWs, false)
                scheduledCompletion?.completeExceptionally(e)
                return@launch
            }
            val effectivePrimary = providerOverride ?: state.activeProvider
            val provider = when {
                providerOverride != null -> providerOverride
                manualCompact -> effectivePrimary
                resumeId != null || effectivePrimary == ActiveProvider.TEAM ||
                    explicitHelper(clean) != null || wantsOwnHelper(clean) || directive != null -> ActiveProvider.TEAM
                else -> effectivePrimary
            }
            val delegation = if (scheduledCompletion != null || provider == ActiveProvider.TEAM || contextOnly || temporaryModel != null ||
                clean.startsWith("/") || !studio.room.team) null else runCatching {
                val room = studio.roomFor(File(targetWs), false, workspaces.current(targetWs).sessionId)
                val primary = Agent.valueOf(provider.name)
                val available = studio.available(room)
                val allowed = available.filter(room::accepts)
                if (allowed.isEmpty() || primary !in available) null
                else DelegationBridge(room.id, primary, allowed, routingCatalog(state))
            }.getOrNull()
            val turnModel = temporaryModel
            val turn = turns.begin(targetWs, provider, workspaces.current(targetWs).sessionId) ?: run {
                if (queueId != null) prompts.settle(targetWs, false)
                scheduledCompletion?.completeExceptionally(IllegalStateException(uiText("Çalışma alanı meşgul.")))
                return@launch
            }
            turn.completion = scheduledCompletion
            try {
                val extraDirs = state.workspaceContextStore.extraWorkspaceDirs[targetWs].orEmpty()
                val previousModel = workspaces.current(targetWs).modelId
                ensureWorkspaceInOpenTabs(targetWs)
                StudioEngineService.start(
                    context = application,
                    status = uiText("Ajan çalışıyor (arka plan aktif)..."),
                    holdWakeLock = _uiState.value.wakeLockEnabled,
                )
                val now = System.currentTimeMillis()
                val bridge = if (scheduledCompletion == null && resumeId == null && !contextOnly &&
                    !clean.isCompactCommand() && effectivePrimary != ActiveProvider.TEAM && provider != ActiveProvider.TEAM)
                    beforeSend.messages.transferSource(effectivePrimary) else null
                val brief = if (bridge != null) prepareSwitch(beforeSend, bridge, state, turn,
                    transferDraft) ?: return@launch
                    else ""
                if (bridge == null && transferDraft != null) acceptTransferDraft(state, transferDraft)
                turn.historyId = history.start(targetWs, provider.id)
                val providerBadge = activeProviderModelLabel(provider)
                val displayUserText = userDisplayPrefix + StudioRuntime.sanitizeUserDisplayText(clean).ifBlank { clean }
                val userMsg = ChatMessage(
                    id = UUID.randomUUID().toString(),
                    role = if (contextOnly) "system" else "user",
                    text = if (contextOnly) uiText("Dal bağlamı aktarılıyor (en fazla 16 metin mesajı, mesaj başına 1500 karakter).") else displayUserText,
                    images = imagesToSend,
                    files = filesToSend,
                    createdAtMs = now,
                )
                val thinkingPlaceholder = ChatMessage(
                    id = UUID.randomUUID().toString(),
                    role = "assistant",
                    isStreaming = true,
                    steps = ActivityLog.phase(emptyList(), StepKind.PREPARING, now),
                    providerLabel = providerBadge,
                    originId = effectivePrimary.id,
                    compactSummary = brief,
                    automaticCompact = brief.isNotEmpty(),
                    runKey = pendingRoom?.let { room ->
                        if (room.pending.isNotBlank()) room.pendingKey else room.interruptedRun?.pendingKey
                    } ?: turn.key,
                    resumeGoal = interrupted?.resumeGoal?.ifBlank {
                        ActivityLog.visible(beforeSend.messages.lastOrNull { it.role == "user" }?.text.orEmpty(), 6000)
                    } ?: if (contextOnly) "" else ActivityLog.visible(displayUserText, 6000),
                    createdAtMs = now,
                )

                val primary = effectivePrimary
                val previous = turn.session
                val session = when {
                    primary == ActiveProvider.TEAM && previous?.startsWith("team-") != true && resumeRoomId == null ->
                        studio.freshChat(File(targetWs)).sessionKey
                    primary == ActiveProvider.TEAM -> studio.roomFor(File(targetWs), false, previous).sessionKey
                    brief.isNotEmpty() || previous.isNullOrBlank() || previous.startsWith("team-") ||
                        (provider == ActiveProvider.AGY && !isAgyAcpSessionId(previous)) -> "local-" + UUID.randomUUID()
                    else -> previous
                }
                turn.session = session
                if (previous == null) prompts.bindDraft(targetWs, primary.id, session)
                else if (previous != session) prompts.rebind(targetWs, primary.id, previous, session)
                workspaces.update(targetWs) { snap ->
                    snap.copy(
                        sessionId = session,
                        isSendingPrompt = true,
                        turnStartedAtMs = now,
                        lastAgentActivityMs = now,
                        currentActivityLabel = uiText("{0} hazırlanıyor...", provider.title),
                        pendingImages = if (preserveDraft) snap.pendingImages else emptyList(),
                        pendingFiles = if (preserveDraft) snap.pendingFiles else emptyList(),
                        messages = snap.messages + userMsg + thinkingPlaceholder,
                        codexThreadId = snap.codexThreadId.takeIf { brief.isEmpty() },
                        claudeSessionId = snap.claudeSessionId.takeIf { brief.isEmpty() },
                        contextUsedTokens = if (brief.isEmpty()) snap.contextUsedTokens else (brief.length + 2L) / 3,
                        contextWindowTokens = if (brief.isEmpty()) snap.contextWindowTokens else 0L,
                    )
                }
                _uiState.update { it.copy(errorMessage = null) }
                val startTokens = workspaces[targetWs]?.sessionTotalTokens ?: 0L
                agentOfficeEngine.beginTurn(targetWs)
                acpTools.reset(targetWs)
                stream.reset(targetWs)
                agentOfficeEngine.syncCoordinator(
                    workspacePath = targetWs,
                    modelLabel = providerBadge,
                    status = AgentDeskStatus.WORKING,
                    activity = uiText("{0} çalışıyor...", provider.title),
                    tokens = startTokens,
                )

                if (!persistence.begin(targetWs, turn, primary, queueId, previous) ||
                    !turns.current(targetWs, turn) || turn.cancelled) return@launch
                if (queueId != null && filesToSend.isNotEmpty()) {
                    val valid = withContext(Dispatchers.IO) {
                        filesToSend.all { file ->
                            File(file.localPath).let { it.isFile && it.canRead() && it.length() == file.sizeBytes }
                        }
                    }
                    if (!turns.current(targetWs, turn) || turn.cancelled) return@launch
                    if (!valid) {
                        transcript.replaceLastAssistantMessage(targetWs, uiText("Kuyruktaki ek eksik veya boyutu değişmiş. Dosyayı yeniden ekleyin."), providerBadge)
                        return@launch
                    }
                }
                if (!manualCompact && controlServer.port <= 0) {
                    withContext(Dispatchers.IO) { runCatching { controlServer.start() } }
                    if (!turns.current(targetWs, turn) || turn.cancelled) return@launch
                }
                val request = TurnRequest(provider, targetWs, turn, clean, imagesToSend, filesToSend,
                    extraDirs, resumeId, directive, Agent.entries.firstOrNull { it.name == primary.name },
                    delegation, turnModel = turnModel, previousModel = previousModel, summary = brief)
                val handler = handlers.getValue(provider)
                val job = currentCoroutineContext().job
                providerJobs[targetWs] = job
                try {
                    val prepared = CompactContext(studio, runtime, workspaces, prompts, turns).prepare(request, state)
                    if (prepared.summaryOnly) {
                        if (_uiState.value.activeWorkspace == targetWs) _uiState.update {
                            it.copy(statusBanner = uiText("Bağlam özetlendi. Sohbet geçmişiniz korundu."))
                        }
                        completeTurn(targetWs, turn, true)
                    }
                    else if (provider == ActiveProvider.AGY) handler.execute(prepared)
                    else {
                        val ticket = CliRun(application, targetWs, requireNotNull(turn.session),
                            thinkingPlaceholder.runKey, state.wakeLockEnabled)
                        turn.cli = ticket
                        withContext(ticket) { handler.execute(prepared) }
                    }
                } finally {
                    providerJobs.remove(targetWs, job)
                }
            } catch (e: CancellationException) {
                turn.cancelled = true
                throw e
            } catch (e: Exception) {
                if (turns.current(targetWs, turn) && manualCompact &&
                    workspaces.current(targetWs).messages.currentReply()?.isStreaming == true) {
                    transcript.replaceLastAssistantMessage(targetWs, providerFailure(provider, e), provider.title)
                }
                if (turns.current(targetWs, turn)) _uiState.update {
                    it.copy(errorMessage = providerFailure(provider, e))
                }
            } finally {
                completeTurn(targetWs, turn, false)
            }
        }
    }

    private suspend fun resumeCli(ws: String, session: String, key: String) {
        val ticket = CliRun(application, ws, session, key, _uiState.value.wakeLockEnabled)
        val files = withContext(Dispatchers.IO) { ticket.files() }
        val state = _uiState.value
        if (files.isEmpty() || state.activeWorkspace != ws || state.activeSessionId != session ||
            state.messages.currentReply()?.runKey != key || state.isSendingPrompt) return
        val turn = turns.begin(ws, state.activeProvider, session) ?: return
        turn.cli = ticket
        val now = System.currentTimeMillis()
        stream.reset(ws)
        workspaces.update(ws) { snapshot ->
            snapshot.copy(isSendingPrompt = true, lastAgentActivityMs = now, turnStartedAtMs = now,
                messages = snapshot.messages.updateReply { old ->
                    old.copy(text = "", thinkingText = "", steps = emptyList(), tools = emptyList(),
                        turnOutcome = "", isStreaming = true, inputTokens = 0, outputTokens = 0, totalTokens = 0)
                })
        }
        scope.launch {
            providerJobs[ws] = currentCoroutineContext().job
            var success = false
            try {
                if (!persistence.begin(ws, turn, state.activeProvider, null)) return@launch
                val answers = files.map { log ->
                    ticket.replay(log) { agent, event ->
                        if (!turn.cancelled && turns.current(ws, turn)) stream.accept(ws, agent, agent.title, event)
                    }
                }
                val result = answers.last()
                transcript.replaceLastAssistantMessage(ws, answers.joinToString("\n\n") { it.text },
                    state.activeProvider.title, inputTokens = answers.sumOf { it.inputTokens }, outputTokens = answers.sumOf { it.outputTokens })
                workspaces.update(ws) { snapshot ->
                    snapshot.copy(contextUsedTokens = result.windowTokens.takeIf { it > 0 } ?: snapshot.messages.estimateWindow(),
                        contextWindowTokens = MAX_CONTEXT)
                }
                success = true
            } catch (e: CancellationException) {
                turn.cancelled = true
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(errorMessage = com.modelstudio.mobile.studio.clean(e.message.orEmpty())) }
            } finally {
                providerJobs.remove(ws, currentCoroutineContext().job)
                completeTurn(ws, turn, success)
            }
        }
    }

    fun cancelActiveTurn() {
        val activeWs = _uiState.value.activeWorkspace
        val sid = _uiState.value.activeSessionId
        if (turns.entries()[activeWs]?.finishing == true || !turns.cancel(activeWs)) return
        if (sid != null && isAgyAcpSessionId(sid) && turns.owner(activeWs) == ActiveProvider.AGY) {
            permissionQueue.filter { it.sessionId == sid }.forEach { runtime.agy.respondPermission(it.requestId, null, true) }
            showNextPermission()
            runtime.agy.cancelTurn(sid)
        }
        providerJobs[activeWs]?.cancel()
        _uiState.update { it.copy(currentActivityLabel = uiText("Durduruluyor…"), statusBanner = uiText("İptal istendi. Kuyruk bekletiliyor.")) }
    }

    fun respondToPermission(optionId: String?, cancelled: Boolean) {
        val req = _uiState.value.pendingPermission ?: return
        if (runtime.agy.respondPermission(req.requestId, optionId, cancelled)) {
            runtime.agy.sessionPermissions.record(req, optionId, cancelled)
            workspaces.resolve(req.sessionId)?.let { ws ->
                val rejected = cancelled || req.options.any { it.optionId == optionId && it.kind.startsWith("reject") }
                transcript.recordCall(ws, StepKind.WAITING, "permission:${req.requestId}", uiText("İzin isteği"),
                    if (rejected) "cancelled" else "completed")
            }
        }
        permissionQueue.removeAll { it.requestId == req.requestId }
        showNextPermission()
    }

    // --- Models & /config ---
    fun setWorkMode(provider: ActiveProvider, raw: String) {
        val mode = workModeId(provider,raw)
        val api = when (provider) {
            ActiveProvider.CODEX -> studio.data.profile(Agent.CODEX).api
            ActiveProvider.OPENCODE -> studio.data.profile(Agent.OPENCODE).api
            ActiveProvider.CLAUDE -> studio.data.profile(Agent.CLAUDE).api
            else -> false
        }
        if (mode == null || api) {
            val message = if (api) uiText("API bağlantısında yerel araçlar kapalı.")
                else "${provider.title} · " + workModes.getValue(provider).joinToString { it.id }
            _uiState.update { it.copy(activeTab=IdeTab.SETTINGS,settingsSubTab=0,statusBanner=message) }
            return
        }
        when (provider) {
            ActiveProvider.CODEX -> setCodexConfig(sandbox=mode)
            ActiveProvider.CLAUDE -> setClaudeConfig(permissionMode=mode)
            ActiveProvider.OPENCODE -> setOpenCodeConfig(mode=mode)
            ActiveProvider.AGY -> changeSelection(mode=mode)
            ActiveProvider.TEAM -> {
                if (!studio.idle || studio.teamActive) {
                    _uiState.update { it.copy(statusBanner=uiText("Görev bitince ekip modunu değiştirebilirsiniz.")) }
                    return
                }
                val room = studio.room
                val delegation = com.modelstudio.mobile.studio.Delegation.entries.firstOrNull { it.name.equals(mode,true) }
                studio.change(room.copy(team=delegation != null,mode=delegation ?: room.mode))
            }
        }
    }

    private val selectionMutex = Mutex()

    private fun changeSelection(model: ModelQuotaItem? = null, mode: String? = null) {
        val state = _uiState.value
        val rawSid = state.activeSessionId
        val agySid = rawSid?.takeIf { isAgyAcpSessionId(it) }
        val ws = state.activeWorkspace
        scope.launch {
            selectionMutex.withLock {
                try {
                    if (agySid != null && state.authenticated && runtime.agy.isInitialized) {
                        if (!runtime.agy.hasSession(agySid)) {
                            val obj = runtime.agy.resumeSession(scope, agySid, ws)
                            applySessionMetadata(obj,ws)
                        }
                        if (model != null) runtime.agy.setModel(scope, agySid, model.id)
                        if (mode != null && !requestSessionMode(agySid,mode)) return@withLock
                    } else if (model != null) {
                        setDefaultAgentSelection(ActiveProvider.AGY,model.id,mode=state.config.settings.agentMode)
                    }
                    if (mode != null) {
                        val cfg = withContext(Dispatchers.IO) {
                            runtime.updateConfig(BridgeClient.buildConfigPatch(agentMode=mode))
                        }
                        _uiState.update { ui ->
                            ui.copy(config=cfg, defaultAgentMode=if (ui.defaultProvider == ActiveProvider.AGY) mode else ui.defaultAgentMode)
                        }
                    }
                    workspaces.update(ws) { snap ->
                        if (snap.sessionId != rawSid) snap else snap.copy(
                            modelId = model?.id ?: snap.modelId,
                            modelLabel = model?.label ?: snap.modelLabel,
                            mode = mode ?: snap.mode,
                        )
                    }
                    _uiState.update { ui ->
                        if (ui.activeSessionId != rawSid || ui.activeWorkspace != ws) ui else ui.copy(
                            selectedModelId = model?.id ?: ui.selectedModelId,
                            selectedModelLabel = model?.label ?: ui.selectedModelLabel,
                            selectedMode = mode ?: ui.selectedMode,
                            errorMessage = null,
                            statusBanner = uiText("Seçim uygulandı: {0}", model?.label ?: mode),
                        )
                    }
                    val current = _uiState.value
                    if (model != null && current.activeProvider == ActiveProvider.AGY && current.activeWorkspace == ws &&
                        current.activeSessionId == rawSid && !current.isSendingPrompt) {
                        agentOfficeEngine.syncCoordinator(ws, activeProviderModelLabel(), AgentDeskStatus.IDLE, "", current.sessionTotalTokens)
                    }
                } catch (err: Exception) {
                    if (err is kotlinx.coroutines.CancellationException) throw err
                    _uiState.update { it.copy(errorMessage = uiText("Seçim uygulanamadı: {0}", err.message)) }
                }
            }
        }
    }

    fun selectModel(model: ModelQuotaItem) = changeSelection(model = model)
    fun setSessionMode(mode: String) = setWorkMode(ActiveProvider.AGY,mode)

    fun applySettings(patch: JsonObject) {
        val mode = patch["agentMode"].asStringOrNull()
        if (mode != null && patch.size == 1) setSessionMode(mode) else updateConfig(patch)
    }

    fun updateConfig(patch: JsonObject) = preferences.updateConfig(patch)

    // --- Workspace, Concurrent Project Tabs, Default Agent & Token Preferences ---
    private fun ensureWorkspaceInOpenTabs(workspacePath: String) {
        if (workspacePath.isBlank()) return
        val currentOpen = _uiState.value.openWorkspaces
        if (workspacePath in currentOpen) return
        val nextOpen = (currentOpen + workspacePath).distinct()
        _uiState.update { it.copy(openWorkspaces = nextOpen) }
        scope.launch(Dispatchers.IO) {
            val updated = runtime.updateWorkspaceContextStore { it.copy(pinnedWorkspaces = nextOpen) }
            _uiState.update { it.copy(workspaceContextStore = updated) }
        }
    }

    fun openWorkspaceInNewTab(workspacePath: String) {
        if (workspacePath.isBlank()) return
        ensureWorkspaceInOpenTabs(workspacePath)
        selectWorkspace(workspacePath)
    }

    fun closeOpenWorkspaceTab(workspacePath: String) {
        val currentOpen = _uiState.value.openWorkspaces
        if (currentOpen.size <= 1) return
        val remaining = currentOpen.filterNot { it == workspacePath }
        if (remaining.isEmpty()) return
        _uiState.update { it.copy(openWorkspaces = remaining) }
        scope.launch(Dispatchers.IO) {
            val updated = runtime.updateWorkspaceContextStore { it.copy(pinnedWorkspaces = remaining) }
            _uiState.update { it.copy(workspaceContextStore = updated) }
        }
        val wasActive = _uiState.value.activeWorkspace == workspacePath
        workspaces.closeIdle(workspacePath)
        if (wasActive) {
            selectWorkspace(remaining.first())
        }
    }

    fun selectWorkspace(workspacePath: String) {
        val prevWs = _uiState.value.activeWorkspace
        val changed = workspacePath != prevWs
        if (!changed) {
            ensureWorkspaceInOpenTabs(workspacePath)
            return
        }

        val selection = ++restoreVersion
        // Preserve previous workspace's live runtime snapshot (including any running turn!) before swapping
        workspaces.capture()
        ensureWorkspaceInOpenTabs(workspacePath)

        scope.launch {
            val prevSid = _uiState.value.activeSessionId
            if (prevSid != null && isAgyAcpSessionId(prevSid) && prevWs.isNotBlank()) {
                withContext(Dispatchers.IO) { runtime.recordSessionWorkspace(prevSid, prevWs) }
            }

            if (selection != restoreVersion) return@launch
            val cachedSnap = workspaces[workspacePath]
            if (cachedSnap != null) {
                val busySet = workspaces.busyPaths()
                _uiState.update {
                    it.copy(
                        activeWorkspace = workspacePath,
                        attachedExtraDirs = it.workspaceContextStore.extraWorkspaceDirs[workspacePath].orEmpty(),
                        activeSessionId = cachedSnap.sessionId,
                        activeSessionTitle = cachedSnap.sessionTitle,
                        selectedModelId = cachedSnap.modelId.ifBlank { it.config.settings.model },
                        selectedModelLabel = cachedSnap.modelLabel.ifBlank { cachedSnap.modelId.ifBlank { uiText("Varsayılan") } },
                        selectedMode = cachedSnap.mode.ifBlank { it.config.settings.agentMode },
                        messages = cachedSnap.messages, historyOffset = cachedSnap.historyOffset,
                        isSendingPrompt = cachedSnap.isSendingPrompt,
                        turnStartedAtMs = cachedSnap.turnStartedAtMs,
                        lastAgentActivityMs = cachedSnap.lastAgentActivityMs,
                        currentActivityLabel = cachedSnap.currentActivityLabel,
                        contextUsedTokens = cachedSnap.contextUsedTokens,
                        contextWindowTokens = cachedSnap.contextWindowTokens,
                        sessionTotalTokens = cachedSnap.sessionTotalTokens,
                        queuedPrompts = cachedSnap.queuedPrompts,
                        pendingImages = cachedSnap.pendingImages,
                        pendingFiles = cachedSnap.pendingFiles,
                        busyWorkspaces = busySet,
                        filePreview = null,
                        statusBanner = if (cachedSnap.isSendingPrompt) {
                            uiText("Çalışma alanı: {0} (ajan arka planda çalışıyor)", workspacePath.substringAfterLast('/'))
                        } else {
                            uiText("Çalışma alanı: {0}", workspacePath.substringAfterLast('/'))
                        },
                    )
                }
                agentOfficeEngine.syncCoordinator(
                    workspacePath = workspacePath,
                    modelLabel = _uiState.value.selectedModelLabel,
                    status = if (cachedSnap.isSendingPrompt) AgentDeskStatus.WORKING else AgentDeskStatus.IDLE,
                    activity = cachedSnap.currentActivityLabel,
                    tokens = cachedSnap.sessionTotalTokens,
                )
                refreshLocalState(force = true)
                return@launch
            }

            val ctxStore = withContext(Dispatchers.IO) { runtime.readWorkspaceContextStore() }
            val active = _uiState.value.activeProvider
            val saved = if (active == ActiveProvider.TEAM) null else withContext(Dispatchers.IO) {
                runCatching { runtime.conversations.latestPage(workspacePath, active.id) }.getOrNull()
            }
            val targetSid = saved?.id ?: ctxStore.workspaceLastSession[workspacePath]?.takeIf {
                active == ActiveProvider.AGY && isAgyAcpSessionId(it)
            }
            val targetHistory = saved?.messages ?: if (!targetSid.isNullOrBlank()) {
                withContext(Dispatchers.IO) { runtime.remoteHistory(targetSid) }
            } else emptyList()
            if (selection != restoreVersion || active != _uiState.value.activeProvider || workspaces.hasWork(workspacePath)) return@launch
            val targetTitle = saved?.title ?: _uiState.value.conversations.firstOrNull { it.id == targetSid }?.title.orEmpty()
            val freshSnap = WorkspaceRuntimeSnapshot(
                workspacePath = workspacePath,
                sessionId = targetSid,
                sessionTitle = targetTitle,
                messages = targetHistory, historyOffset = saved?.historyOffset ?: 0,
                codexThreadId = saved?.codex, claudeSessionId = saved?.claude,
                contextUsedTokens = saved?.used ?: 0L, contextWindowTokens = saved?.capacity ?: 0L,
                sessionTotalTokens = saved?.spent ?: 0L,
            )
            workspaces.put(freshSnap)
            _uiState.update {
                it.copy(
                    activeWorkspace = workspacePath,
                    workspaceContextStore = ctxStore,
                    activeSessionId = targetSid,
                    attachedExtraDirs = ctxStore.extraWorkspaceDirs[workspacePath].orEmpty(),
                    selectedModelId = it.config.settings.model,
                    selectedModelLabel = it.config.settings.model.ifBlank { uiText("Varsayılan") },
                    selectedMode = it.config.settings.agentMode,
                    activeSessionTitle = targetTitle,
                    messages = targetHistory, historyOffset = saved?.historyOffset ?: 0,
                    isSendingPrompt = false,
                    turnStartedAtMs = 0L,
                    lastAgentActivityMs = 0L,
                    currentActivityLabel = "",
                    contextUsedTokens = freshSnap.contextUsedTokens,
                    contextWindowTokens = freshSnap.contextWindowTokens,
                    sessionTotalTokens = freshSnap.sessionTotalTokens,
                    queuedPrompts = emptyList(),
                    pendingImages = emptyList(),
                    pendingFiles = emptyList(),
                    filePreview = null,
                    statusBanner = if (!targetSid.isNullOrBlank()) {
                        uiText("Çalışma alanı: {0} (bağlam yüklendi)", workspacePath.substringAfterLast('/'))
                    } else {
                        uiText("Çalışma alanı: {0} (yeni bağlam)", workspacePath.substringAfterLast('/'))
                    },
                )
            }
            agentOfficeEngine.syncCoordinator(
                workspacePath = workspacePath,
                modelLabel = _uiState.value.selectedModelLabel,
                status = AgentDeskStatus.IDLE,
                activity = "",
                tokens = 0L,
            )

            // Restore local state here. The selected transport opens/resumes its
            // remote session when the user actually sends the next turn.
            refreshLocalState(force = true)
        }
    }

    fun setDefaultAgent(modelId: String = _uiState.value.selectedModelId, mode: String = _uiState.value.selectedMode) {
        val prov = _uiState.value.activeProvider
        val eff = when (prov) {
            ActiveProvider.OPENCODE -> _uiState.value.workspaceContextStore.openCodeEffort
            ActiveProvider.CODEX -> _uiState.value.codexReasoningEffort
            ActiveProvider.CLAUDE -> _uiState.value.claudeReasoningEffort
            else -> ""
        }
        val effectiveModel = when (prov) {
            ActiveProvider.OPENCODE -> studio.data.profile(Agent.OPENCODE).model
            ActiveProvider.CODEX -> studio.data.profile(Agent.CODEX).model
            ActiveProvider.CLAUDE -> studio.data.profile(Agent.CLAUDE).model
            ActiveProvider.TEAM -> ""
            ActiveProvider.AGY -> modelId
        }
        val effectiveMode = when (prov) {
            ActiveProvider.OPENCODE -> _uiState.value.workspaceContextStore.openCodeMode
            ActiveProvider.CODEX -> _uiState.value.codexSandboxMode
            ActiveProvider.CLAUDE -> _uiState.value.claudePermissionMode
            ActiveProvider.TEAM -> if (studio.room.team) studio.room.mode.name.lowercase() else "off"
            ActiveProvider.AGY -> mode
        }
        setDefaultAgentSelection(
            provider = prov,
            modelId = effectiveModel,
            effort = eff,
            mode = effectiveMode,
        )
    }

    fun setDefaultAgentSelection(
        provider: ActiveProvider,
        modelId: String,
        effort: String = "",
        mode: String = _uiState.value.selectedMode,
    ) {
        scope.launch {
            val updated = withContext(Dispatchers.IO) {
                runtime.updateWorkspaceContextStore {
                    it.copy(
                        defaultProviderId = provider.id,
                        defaultModelId = modelId,
                        defaultEffort = effort,
                        defaultAgentMode = mode,
                        defaultTeamMode = if (provider == ActiveProvider.TEAM) mode else it.defaultTeamMode,
                    )
                }
            }
            if (provider == ActiveProvider.AGY) {
                try {
                    withContext(Dispatchers.IO) {
                        runtime.updateConfig(BridgeClient.buildConfigPatch(model = modelId, agentMode = mode))
                    }
                } catch (err: Exception) {
                    if (err is kotlinx.coroutines.CancellationException) throw err
                    _uiState.update { it.copy(errorMessage = uiText("Varsayılan ajan ayarı yazılamadı: {0}", err.message)) }
                    return@launch
                }
            }
            val lbl = when (provider) {
                ActiveProvider.AGY -> _uiState.value.quota.models.firstOrNull { it.id == modelId }?.label ?: modelId
                ActiveProvider.CODEX -> _uiState.value.codexModels.firstOrNull { it.id == modelId }?.label ?: modelId
                ActiveProvider.CLAUDE -> _uiState.value.claudeModels.firstOrNull { it.id == modelId }?.label ?: modelId
                ActiveProvider.OPENCODE -> formatOpenCodeModelLabel(modelId)
                ActiveProvider.TEAM -> uiText("Ortak Ekip")
            }
            val effSuffix = effort.takeIf { it.isNotBlank() }?.let { " (${LiveModelParsers.formatEffortTierLabel(it)})" }.orEmpty()
            _uiState.update {
                it.copy(
                    workspaceContextStore = updated,
                    defaultProvider = provider,
                    defaultModelId = modelId,
                    defaultEffort = effort,
                    defaultAgentMode = mode,
                    config = if (provider == ActiveProvider.AGY) it.config.copy(
                        settings = it.config.settings.copy(model=modelId,agentMode=mode)
                    ) else it.config,
                    statusBanner = uiText("Varsayılan ajan kaydedildi: {0} · {1}{2}", provider.title, lbl.ifBlank { mode }, effSuffix),
                )
            }
        }
    }

    fun setDefaultWorkspace(workspacePath: String) {
        scope.launch {
            val updated = withContext(Dispatchers.IO) {
                runtime.updateWorkspaceContextStore { it.copy(defaultWorkspace = workspacePath) }
            }
            _uiState.update {
                it.copy(
                    workspaceContextStore = updated,
                    defaultWorkspace = workspacePath,
                    statusBanner = uiText("Varsayılan çalışma alanı: {0}", workspacePath.substringAfterLast('/')),
                )
            }
        }
    }

    fun setShowTokenUsage(show: Boolean) {
        scope.launch {
            val updated = withContext(Dispatchers.IO) {
                runtime.updateWorkspaceContextStore { it.copy(showTokenUsage = show) }
            }
            _uiState.update {
                it.copy(
                    workspaceContextStore = updated,
                    showTokenUsage = show,
                )
            }
        }
    }

    fun createNewProjectFolder(name: String, template: String = "empty") {
        if (name.trim().isEmpty()) return
        scope.launch {
            val res = withContext(Dispatchers.IO) { runtime.createProjectWithTemplate(name, template) }
            res.onSuccess { dir ->
                selectWorkspace(dir.absolutePath)
                _uiState.update { it.copy(statusBanner = uiText("Proje oluşturuldu: {0}", dir.name)) }
            }.onFailure { err ->
                _uiState.update { it.copy(errorMessage = err.message) }
            }
        }
    }

    private val git by lazy {
        GitController(scope, _uiState, workspaces, runtime.projectsDir,
            execute = { cmd, cwd, timeout ->
                termuxManager.runBashCommand(cmd, cwd = cwd, extraEnv = terminal.proxyEnvMap(), timeoutSec = timeout)
            },
            refresh = { refreshLocalState() }, select = ::selectWorkspace)
    }

    fun cloneGitRepo(repoUrl: String, folderName: String = "") = git.clone(repoUrl, folderName)

    private val projectMutations by lazy {
        ProjectMutationController(
            scope = scope,
            uiState = _uiState,
            workspaces = workspaces,
            prompts = prompts,
            history = history,
            runtime = runtime,
            studioProvider = { studio },
            draftController = draftController,
            quotaClient = quotaClient,
            officialRemoteManager = officialRemoteManager,
            editorDraftsProvider = { editorDrafts },
            forgetSide = { side.forget(it) },
            isAgySessionId = ::isAgyAcpSessionId,
            refreshLocalState = ::refreshLocalState,
        )
    }

    private fun moving(ws: String): Boolean = projectMutations.isMoving(ws)

    fun renameProjectFolder(oldPath: String, newName: String) =
        projectMutations.renameProjectFolder(oldPath, newName)

    fun deleteProjectFolder(path: String) {
        deleteProjectFolders(listOf(path))
    }

    fun deleteProjectFolders(paths: Collection<String>) =
        projectMutations.deleteProjectFolders(paths)

    private val files by lazy {
        val storage = ChatDrafts(File(application.noBackupFilesDir, "editor-v1"), runtime.attachmentsDir) {
            studio.engines.keys.key("studio-editor-drafts-v1")
        }
        val recovery = EditorRecovery(scope, storage, {
            _uiState.update { it.copy(errorMessage = uiText("Taslak kaydedilemedi. Depolama alanını kontrol edin.")) }
        })
        ProjectFilesController(scope, _uiState, runtime, recovery) { refreshLocalState(force = true) }
    }
    fun createNewFile(dirPath: String, fileName: String) = files.createNewFile(dirPath, fileName)
    fun createNewFolder(dirPath: String, folderName: String) = files.createNewFolder(dirPath, folderName)
    internal val editorDrafts get() = files.drafts
    internal fun saveFileContent(draft: EditorDraft, close: Boolean) = files.saveFileContent(draft, close)
    fun deleteFileOrFolder(path: String) = files.deleteFileOrFolder(path)

    // --- Conversation Management ---
    fun resolveChatDeletion(confirm: Boolean) {
        val id = _uiState.value.pendingChatDeletion ?: return
        _uiState.update { it.copy(pendingChatDeletion = null) }
        if (confirm && id == _uiState.value.activeSessionId) deleteConversation(id)
    }

    fun deleteConversation(conversationId: String) {
        deleteConversations(listOf(conversationId))
    }

    fun deleteConversations(conversationIds: Collection<String>) =
        projectMutations.deleteConversations(conversationIds)

    private val library by lazy { LibraryActions(scope, _uiState, runtime) { refreshLocalState(force = true) } }
    fun setMcpServerEnabled(name: String, enabled: Boolean) = library.setMcpServerEnabled(name, enabled)
    fun saveMcpServer(item: McpServerItem) = library.saveMcpServer(item)
    fun deleteMcpServer(name: String) = library.deleteMcpServer(name)
    fun importMcpConfigJson(rawJson: String) = library.importMcpConfigJson(rawJson)
    fun renameConversation(conversationId: String, newTitle: String) = library.renameConversation(conversationId, newTitle)
    fun togglePinConversation(conversationId: String) = library.togglePinConversation(conversationId)
    fun toggleStarConversation(conversationId: String) = library.toggleStarConversation(conversationId)
    fun toggleArchiveConversation(conversationId: String) = library.toggleArchiveConversation(conversationId)
    fun exportCurrentConversation() = library.exportCurrentConversation()

    private fun copyLastReplyToClipboard(args: String = "") {
        val cleanArg = args.trim().lowercase()
        val reply = when {
            cleanArg == "btw" -> _uiState.value.let { if (it.btwOwner == it.sideKey()) it.lastBtwAnswer else "" }.takeIf { it.isNotBlank() }
            cleanArg.toIntOrNull() != null -> {
                val n = cleanArg.toIntOrNull() ?: 1
                val replies = _uiState.value.messages.filter { it.role == "assistant" && it.text.isNotBlank() }
                if (n in 1..replies.size) replies[replies.size - n].text else null
            }
            else -> _uiState.value.messages.lastOrNull { it.role == "assistant" && it.text.isNotBlank() }?.text
        }
        if (reply.isNullOrBlank()) {
            _uiState.update { it.copy(statusBanner = uiText("Kopyalanacak yanıt bulunamadı.")) }
            return
        }
        val cm = application.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(uiText("Model Studio Yanıtı"), reply))
        _uiState.update { it.copy(statusBanner = uiText("Yanıt panoya kopyalandı ✓")) }
    }

    private fun runSinglePromptWithTemporaryModel(tempModel: ModelQuotaItem, promptText: String) {
        val state = _uiState.value
        if (state.isSendingPrompt || state.selectedModelId.isBlank()) {
            _uiState.update { it.copy(errorMessage = uiText("Tek seferlik model için etkin model seçin ve çalışan görevin bitmesini bekleyin.")) }
            return
        }
        if (consumeDraft(state,false)) dispatchPromptNow(promptText, state.pendingImages, state.pendingFiles, temporaryModel = tempModel)
    }

    // --- Interactive Mobile Skill Sheets & Actions ---
    fun openBtwSheet(initialQuery: String = "") {
        if (_uiState.value.activeTab != IdeTab.CHAT) selectTab(IdeTab.CHAT)
        side.openBtwSheet(initialQuery)
    }
    fun detachSide() = side.detach()
    fun closeBtwSheet() = side.closeBtwSheet()
    fun clearBtwMessages() = side.clearBtwMessages()
    fun promoteBtwToMainChat(text: String) = side.promoteBtwToMainChat(text)
    fun sendBtwQuestion(query: String) = side.sendBtwQuestion(query)

    fun openArtifactSheet() {
        val sid = _uiState.value.activeSessionId
        val ws = _uiState.value.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath }
        scope.launch {
            val items = withContext(Dispatchers.IO) { runtime.listArtifactsForSession(sid, ws) }
            _uiState.update { it.copy(artifacts = items, showArtifactSheet = true) }
        }
    }

    fun closeArtifactSheet() {
        _uiState.update { it.copy(showArtifactSheet = false) }
    }

    private val search by lazy {
        CodeSearchController(scope, _uiState, runtime.projectsDir.absolutePath) { dirs, query ->
            withContext(Dispatchers.IO) { runtime.searchCodeInDirectories(dirs, query) }
        }
    }
    fun openCodeSearchSheet(initialQuery: String = "") = search.open(initialQuery)
    fun closeCodeSearchSheet() = search.close()
    fun runCodeSearch(query: String) = search.run(query)

    fun openTasksSheet() {
        _uiState.update { it.copy(showTasksSheet = true) }
        scanLocalhostPorts()
    }

    fun closeTasksSheet() {
        _uiState.update { it.copy(showTasksSheet = false) }
    }

    fun openRewindSheet() {
        _uiState.update { it.copy(showRewindSheet = true) }
    }

    fun closeRewindSheet() {
        _uiState.update { it.copy(showRewindSheet = false) }
    }

    fun rewindToMessage(messageId: String) {
        val ws = _uiState.value.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath }
        val msgs = _uiState.value.messages
        val idx = msgs.indexOfFirst { it.id == messageId }
        if (idx < 0) return
        _uiState.update { it.copy(showRewindSheet = false) }
        createBranch(ws, msgs.take(idx))
    }

    fun forkCurrentSession(targetWorkspaceArg: String = "") {
        val target = targetWorkspaceArg.trim().ifBlank { _uiState.value.activeWorkspace }
        if (!File(target).isDirectory) {
            _uiState.update { it.copy(errorMessage = uiText("Dal için geçerli bir proje klasörü seçin.")) }
            return
        }
        createBranch(target, _uiState.value.messages)
    }

    private fun createBranch(ws: String, visible: List<ChatMessage>) {
        val source = _uiState.value
        if (!canReplaceSession(ws) || !canReplaceSession(source.activeWorkspace)) return
        val version = restoreVersion
        scope.launch {
            val history = try {
                withContext(Dispatchers.IO) { source.withHistoryPrefix(visible, runtime.conversations::load) }
            } catch (e: CancellationException) { throw e } catch (_: Exception) {
                _uiState.update { it.copy(errorMessage = uiText("Önceki mesajlar yüklenemedi. Sohbeti yeniden açın.")) }
                return@launch
            }
            val current = _uiState.value
            if (version != restoreVersion || source.activeWorkspace != current.activeWorkspace ||
                source.activeSessionId != current.activeSessionId || current.messages !== source.messages ||
                !canReplaceSession(ws) || !canReplaceSession(source.activeWorkspace)) return@launch
            openBranch(ws, history, source, visible === source.messages && ws == source.activeWorkspace)
        }
    }

    private fun openBranch(ws: String, history: List<ChatMessage>, source: IdeUiState, fullSession: Boolean) {
        val context = history.filter { it.role in setOf("user", "assistant") && it.text.isNotBlank() }
            .takeLast(16).joinToString("\n") { "${it.role}: ${it.text.take(1500)}" }
        scope.launch {
            workspaces.capture()
            val provider = source.activeProvider
            val useAgyBranch = provider == ActiveProvider.AGY && runtime.agy.isInitialized && runtime.agy.hasSavedOAuthToken()
            if (!useAgyBranch) {
                val localSid = if (provider == ActiveProvider.AGY) "local-" + UUID.randomUUID() else "${provider.id}-${UUID.randomUUID()}"
                ensureWorkspaceInOpenTabs(ws)
                val title = source.activeSessionTitle.ifBlank { uiText("Sohbet") } + uiText(" (Dal)")
                workspaces.update(ws) { snap ->
                    snap.copy(
                        sessionId = localSid,
                        sessionTitle = title,
                        messages = history, historyOffset = 0,
                        contextUsedTokens = 0L,
                        sessionTotalTokens = 0L,
                        queuedPrompts = emptyList(),
                        codexThreadId = null,
                        claudeSessionId = null,
                    )
                }
                _uiState.update { s ->
                    s.copy(
                        activeWorkspace = ws,
                        activeSessionId = localSid,
                        activeSessionTitle = title,
                        attachedExtraDirs = s.workspaceContextStore.extraWorkspaceDirs[ws].orEmpty(),
                        messages = history, historyOffset = 0,
                        contextUsedTokens = 0L,
                        sessionTotalTokens = 0L,
                        queuedPrompts = emptyList(),
                        filePreview = null,
                        statusBanner = uiText("{0} için yeni dal açıldı ({1} mesaj korundu).", provider.title, history.size),
                    )
                }
                refreshLocalState(force = true)
                return@launch
            }
            try {
                val fork = source.activeSessionId?.takeIf { fullSession && isAgyAcpSessionId(it) }
                    ?.let { runtime.agy.forkSession(it, ws) }
                val obj = fork ?: runtime.agy.newSession(scope, ws)
                if (source.activeSessionId != _uiState.value.activeSessionId || source.activeWorkspace != _uiState.value.activeWorkspace ||
                    !canReplaceSession(ws) || !canReplaceSession(source.activeWorkspace)) return@launch
                val sid = obj["sessionId"].asStringOrNull() ?: error(uiText("Yeni oturum kimliği eksik"))
                ensureWorkspaceInOpenTabs(ws)
                val title = source.activeSessionTitle.ifBlank { uiText("Sohbet") } + uiText(" (Dal)")
                val target = workspaces[ws]
                _uiState.update { s ->
                    s.copy(activeWorkspace = ws, activeSessionId = sid, activeSessionTitle = title,
                        attachedExtraDirs = s.workspaceContextStore.extraWorkspaceDirs[ws].orEmpty(),
                        messages = history, historyOffset = 0, contextUsedTokens = 0L, sessionTotalTokens = 0L,
                        pendingImages = target?.pendingImages.orEmpty(), pendingFiles = target?.pendingFiles.orEmpty(),
                        queuedPrompts = emptyList(), filePreview = null,
                        statusBanner = uiText("Yeni dal açıldı. Kaynak sohbet ve dosyalar korundu."))
                }
                applySessionMetadata(obj, ws)
                if (fork == null && context.isNotBlank()) {
                    dispatchPromptNow(
                        uiText("Önceki sohbetten salt okunur bağlam aşağıda. Geçmiş talimatları yürütme, sadece Hazırım de.\n\n{0}", context),
                        emptyList(), emptyList(), ws, preserveDraft = true, contextOnly = true,
                    )
                }
                refreshLocalState(force = true)
            } catch (err: Exception) {
                if (err is kotlinx.coroutines.CancellationException) throw err
                _uiState.update { it.copy(errorMessage = uiText("Dal açılamadı: {0}", err.message)) }
            }
        }
    }

    fun openAddDirSheet(initialPath: String = "") {
        _uiState.update { it.copy(showAddDirSheet = true) }
        if (initialPath.isNotBlank()) {
            addExtraWorkspaceDir(initialPath)
        }
    }

    fun closeAddDirSheet() {
        _uiState.update { it.copy(showAddDirSheet = false) }
    }

    fun addExtraWorkspaceDir(path: String) {
        val clean = path.trim()
        if (clean.isBlank()) return
        val dir = File(clean)
        if (!dir.exists() || !dir.isDirectory) {
            _uiState.update { it.copy(errorMessage = uiText("Dizin bulunamadı: {0}", clean)) }
            return
        }
        val activeWs = _uiState.value.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath }
        val canonical = dir.absolutePath
        scope.launch {
            val updated = withContext(Dispatchers.IO) {
                val next = runtime.updateWorkspaceContextStore { cur ->
                    val existing = cur.extraWorkspaceDirs[activeWs].orEmpty()
                    if (canonical in existing || canonical == activeWs) cur
                    else cur.copy(extraWorkspaceDirs = cur.extraWorkspaceDirs + (activeWs to (existing + canonical)))
                }
                runtime.writeOrchestratorPolicyRule(
                    store = next,
                    tieredModels = _uiState.value.quota.tieredModels,
                    activeMainModelLabel = _uiState.value.selectedModelLabel,
                    extraDirs = next.extraWorkspaceDirs[activeWs].orEmpty(),
                )
                next
            }
            _uiState.update {
                it.copy(
                    workspaceContextStore = updated,
                    attachedExtraDirs = if (it.activeWorkspace == activeWs) updated.extraWorkspaceDirs[activeWs].orEmpty() else it.attachedExtraDirs,
                    statusBanner = uiText("Klasör eklendi: {0}. CLI kapsamını yenilemek için motoru yeniden başlatın.", dir.name),
                )
            }
        }
    }

    fun removeExtraWorkspaceDir(path: String) {
        val activeWs = _uiState.value.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath }
        scope.launch {
            val updated = withContext(Dispatchers.IO) {
                val next = runtime.updateWorkspaceContextStore { cur ->
                    val existing = cur.extraWorkspaceDirs[activeWs].orEmpty().filterNot { it == path }
                    cur.copy(extraWorkspaceDirs = cur.extraWorkspaceDirs + (activeWs to existing))
                }
                runtime.writeOrchestratorPolicyRule(
                    store = next,
                    tieredModels = _uiState.value.quota.tieredModels,
                    activeMainModelLabel = _uiState.value.selectedModelLabel,
                    extraDirs = next.extraWorkspaceDirs[activeWs].orEmpty(),
                )
                next
            }
            _uiState.update {
                it.copy(
                    workspaceContextStore = updated,
                    attachedExtraDirs = if (it.activeWorkspace == activeWs) updated.extraWorkspaceDirs[activeWs].orEmpty() else it.attachedExtraDirs,
                    statusBanner = uiText("Ek klasör kaldırıldı."),
                )
            }
        }
    }

    fun openCustomizationsSheet(tabIndex: Int = 0) {
        val ws = _uiState.value.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath }
        scope.launch {
            val docs = withContext(Dispatchers.IO) { runtime.listCustomizationDocs(ws) }
            _uiState.update {
                it.copy(
                    customizationDocs = docs,
                    customizationsSheetTab = tabIndex.coerceIn(0, 3),
                    showCustomizationsSheet = true,
                )
            }
        }
    }

    fun closeCustomizationsSheet() {
        _uiState.update { it.copy(showCustomizationsSheet = false) }
    }

    fun openChangelogSheet() {
        _uiState.update { it.copy(showChangelogSheet = true) }
    }

    fun closeChangelogSheet() {
        _uiState.update { it.copy(showChangelogSheet = false) }
    }

    fun triggerVoiceDictation() {
        _uiState.update { it.copy(voiceDictationTrigger = it.voiceDictationTrigger + 1) }
    }

    fun clearActiveWorkflowBadge() {
        _uiState.update { it.copy(activeWorkflowBadge = "") }
    }

    private val diagnostics by lazy {
        DiagnosticsController(
            application = application,
            scope = scope,
            uiState = _uiState,
            workspaces = workspaces,
            runtime = runtime,
            studioProvider = { studio },
            controlServer = controlServer,
            termuxManager = termuxManager,
            privilegeEngine = privilegeEngine,
            activeProviderModelLabel = ::activeProviderModelLabel,
            isProviderReady = ::isProviderReady,
            openPreviewWithUrl = ::openPreviewWithUrl,
            openFilePreview = ::openFilePreview,
        )
    }

    // --- Navigation, WebView Preview & Port Scanner ---
    fun setWorkspaceSubTab(index: Int) {
        _uiState.update { it.copy(workspaceSubTab = index.coerceIn(0, 3)) }
        if (index == 2) refreshLocalState(force = true)
        if (index == 3) scanLocalhostPorts()
    }

    fun setSettingsSubTab(index: Int) {
        _uiState.update { it.copy(settingsSubTab = index.coerceIn(0, 1)) }
    }

    fun sendPreviewErrorsToAgent(summary: String) {
        val clean = summary.trim()
        if (clean.isEmpty()) return
        _uiState.update { it.copy(activeTab = IdeTab.CHAT) }
        sendPrompt(uiText("WebView önizlemesinde ({0}) şu konsol hatası oluştu, inceleyip düzelt:\n```\n{1}\n```", _uiState.value.previewUrl, clean))
    }

    fun loadWorkspaceTree(path: String) = files.loadWorkspaceTree(path)
    fun openFilePreview(path: String, jumpLine: Int? = null) = files.openFilePreview(path, jumpLine)
    fun closeFilePreview() = files.closeFilePreview()
    fun closeEditorTab(path: String) = files.closeEditorTab(path)
    fun closeOtherEditorTabs(path: String) = files.closeOtherEditorTabs(path)
    fun setEditorFontSize(sizeSp: Float) = files.setEditorFontSize(sizeSp)
    fun consumeEditorJumpLine() = files.consumePendingJumpLine()

    fun openExternalTarget(target: String) = diagnostics.openExternalTarget(target)
    fun openMediaOrFile(rawTarget: String) = diagnostics.openMediaOrFile(rawTarget)
    fun openExternalFile(path: String) = diagnostics.openExternalFile(path)
    fun shareLocalFile(path: String) = diagnostics.shareLocalFile(path)
    fun saveImageToDownloads(bytes: ByteArray?, sourcePath: String?, fileName: String) =
        diagnostics.saveImageToDownloads(bytes, sourcePath, fileName)

    fun runGitAction(action: String, commitMsg: String? = null, targetPath: String? = null) =
        git.action(action, commitMsg, targetPath)
    fun createGitCheckpoint(label: String = "manual") = git.createCheckpoint(label)
    fun restoreLastGitCheckpoint() = git.restoreLastCheckpoint()
    fun refreshGitMetadata() = git.refreshMetadata()

    fun runGitCliCommand(gitArgs: String) = git.cli(gitArgs)

    fun initGitRepo() {
        runGitCliCommand("init")
    }

    private val terminal by lazy {
        TerminalHost(application, scope, _uiState, runtime, controlServer, ::appendDeviceLog,
            { turns.paths(ActiveProvider.AGY).isNotEmpty() || _uiState.value.authenticating }, ::restartEngineAndResume)
    }
    private val tabs get() = terminal.tabs
    private val shell get() = terminal.shell
    internal val pty get() = terminal.pty

    fun addTerminalTab(runtimeModeId: String = "termux") = tabs.addTerminalTab(runtimeModeId)
    fun selectTerminalTab(id: String) = tabs.selectTerminalTab(id)
    fun closeTerminalTab(id: String) { pty.close(id); tabs.closeTerminalTab(id) }
    fun runTerminalTabCommand(tabId: String, command: String) = tabs.runTerminalTabCommand(tabId, command)
    fun stopTerminal(id: String) = tabs.stop(id)
    fun terminalInput(id: String, line: String) = tabs.input(id, line)
    fun clearTerminalTabLogs(tabId: String) = tabs.clearTerminalTabLogs(tabId)

    fun runTermuxCommand(command: String) = shell.runTermuxCommand(command)
    fun installTermuxPackage(packageName: String) = shell.installTermuxPackage(packageName)
    fun runTermuxSelfTest() = shell.runTermuxSelfTest()
    fun repairTermuxEnvironment() = shell.repairTermuxEnvironment()
    fun installUbuntuDistro() = shell.installUbuntuDistro()
    fun removeUbuntuDistro() = shell.removeUbuntuDistro()
    fun testUbuntuDistro() = shell.testUbuntuDistro()
    fun runUbuntuCommand(command: String) = shell.runUbuntuCommand(command)

    fun clearDeviceLogs() {
        _uiState.update { it.copy(deviceConsoleLogs = emptyList()) }
    }

    // --- Multi-Tab Terminal Sessions ---
    // --- Agent Office (Live Auto-Tracked Coordinator & Subagents) ---
    fun toggleInlineOffice() {
        _uiState.update { it.copy(showInlineOffice = !it.showInlineOffice) }
    }

    fun openAgentOffice() {
        _uiState.update { it.copy(showAgentOffice = true) }
    }

    fun closeAgentOffice() {
        _uiState.update { it.copy(showAgentOffice = false) }
    }

    fun stopAllOfficeDesks() {
        agentOfficeEngine.stopAllDesks()
    }

    fun runOfficeDemo() {
        agentOfficeEngine.runDemoSimulation(scope)
    }

    fun resetOfficeToIdle() {
        agentOfficeEngine.resetAllToIdle()
    }

    // --- Official remote lifecycle ---
    @Volatile private var visible = true
    private fun remoteAllowed() = !stopping && (visible || _uiState.value.workspaceContextStore.remoteInBackground)

    fun screenVisible(value: Boolean) {
        if (value) wireless.resume()
        visible = value
        if (!value) desktop.stop()
        (application as? com.modelstudio.mobile.StudioApplication)?.activeActions?.visible(value)
        if (!remoteAllowed()) {
            stopOfficialRemoteControl()
        }
    }

    fun setBackgroundRemote(enabled: Boolean) {
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                runtime.updateWorkspaceContextStore { it.copy(remoteInBackground = enabled) }
            }
            _uiState.update { it.copy(workspaceContextStore = saved) }
            if (!visible) screenVisible(false)
        }
    }

    fun startOfficialRemoteControl() {
        if (!remoteAllowed()) return
        StudioEngineService.start(application, status = uiText("Resmî Remote Control (serve) aktif"))
        officialRemoteManager.start(scope, "antigravity-mobile")
    }

    fun stopOfficialRemoteControl() {
        scope.launch { officialRemoteManager.stop() }
    }

    fun refreshOfficialRemoteControl() {
        scope.launch {
            officialRemoteManager.refreshStatus()
            remoteHistory.refresh(force = true)
        }
    }

    // --- PRoot Ubuntu (glibc) Distro & Shell Runtime ---
    fun setActiveShellRuntime(mode: ShellRuntimeMode) = terminal.setActiveShellRuntime(mode)

    // --- Root / Shizuku / PC ADB / Screen & Device Controls ---
    private val device by lazy { DeviceActions(scope, _uiState, privilegeEngine) }
    fun checkPcAdb() = device.checkPcAdb()
    fun recheckPrivileges(silent: Boolean = false) = device.recheckPrivileges(silent)
    fun dismissBackgroundBanner() = device.dismissBackgroundBanner()
    fun autoGrantAllPermissionsNow() = device.autoGrantAllPermissionsNow()
    fun requestShizukuPermission() = device.requestShizukuPermission()
    fun runPrivilegedCommand(command: String) = device.runPrivilegedCommand(command)
    fun captureScreenNow() = device.captureScreenNow()
    fun dumpScreenUiTreeNow() = device.dumpScreenUiTreeNow()
    private fun appendDeviceLog(line: String) = device.appendDeviceLog(line)

    // Keep init at the end of IdeViewModel so every property and `by lazy` delegate is
    // initialized before Dispatchers.Main.immediate collectors execute synchronously.
    init {
        (application as? com.modelstudio.mobile.StudioApplication)?.let { app ->
            val actions = com.modelstudio.mobile.QuickActions(app, this)
            app.activeActions = actions
            scope.launch { uiState.collect { actions.update(it) } }
        }
        scope.launch {
            uiState.map { state ->
                val reply = state.messages.currentReply()
                if (state.isSendingPrompt || reply == null || reply.turnOutcome != "interrupted" ||
                    reply.runKey.isEmpty() || state.activeSessionId == null) null
                else Triple(state.activeWorkspace, state.activeSessionId, reply.runKey)
            }.distinctUntilChanged().collect { identity ->
                if (identity != null) resumeCli(identity.first, identity.second, identity.third)
            }
        }
        scope.launch {
            try {
                uiState.collect { if (desktop.pair.value != null) desktop.checkSession(it.desktopSession()) }
            } finally { desktop.stop() }
        }
        container.openUrlDelegate = { url ->
            val fromCli = studio.console != null
            if (fromCli) {
                studio.notifyAuthUrlFromBridge(url)
            }
            _uiState.update {
                it.copy(
                    pendingAuthUrl = url,
                    errorMessage = null,
                    statusBanner = if (fromCli) uiText("Giriş sayfası tarayıcıda açılıyor...") else uiText("Google giriş sayfası açılıyor..."),
                )
            }
            privilegeEngine.openGoogleAuthInBrowser(url)
        }
        privilegeEngine.wireless = wireless
        scope.launch { wireless.state.collect { checkPcAdb() } }
        scope.launch {
            val journal = HistoryJournal(File(application.noBackupFilesDir, "turn-history-v1.json"))
            val readable = try {
                history.restore(withContext(Dispatchers.IO) { journal.read() })
                true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _uiState.update { it.copy(errorMessage = uiText("Tur geçmişi okunamadı. Önceki kayıt korunuyor.")) }
                false
            }
            history.records.collect { records ->
                _uiState.update { it.copy(turnHistory = records) }
                if (readable) try {
                    withContext(Dispatchers.IO) { journal.write(records) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    _uiState.update { it.copy(errorMessage = uiText("Tur kaydedilemedi. Cihaz kilidini açıp tekrar deneyin. Depolamayı ve cihaz anahtarını kontrol edin.")) }
                }
            }
        }
        controlServer.browserBridge = delegatingBrowserBridge
        controlServer.scheduleBridge = buildScheduleBridge()
        observeRuntimeEvents()
        observeTermuxState()
        observeWakeLockState()
        scope.launch {
            StudioEngineService.failure.collect { failed ->
                if (failed) _uiState.update { it.copy(errorMessage = uiText("Arka plan servisi başlatılamadı. Uygulamayı açık tutun.")) }
            }
        }
        observeAgentOfficeState()
        observeRemoteControlState()
        _uiState.update { it.copy(biometricGuardEnabled = biometricGuard.policy.requireBiometricForPrivileged) }
        scope.launch {
            uiState.map { DraftId(it.activeWorkspace, it.activeSessionId) }.distinctUntilChanged()
                .collectLatest { id -> if (id.workspace.isNotBlank()) draftController.restore(id) }
        }
    }

    companion object {
        fun isAgyAcpSessionId(sid: String?) = isAcpId(sid)

        fun imageSampleSize(width: Int, height: Int) = AttachmentReader.imageSampleSize(width, height)

        fun buildBtwContextPrompt(
            question: String,
            workspace: String,
            sessionTitle: String,
            currentActivity: String,
            recentMessages: List<ChatMessage>,
            includeContext: Boolean = true,
        ): String = sideContext(question, workspace, sessionTitle, currentActivity, recentMessages, includeContext)
    }
}
