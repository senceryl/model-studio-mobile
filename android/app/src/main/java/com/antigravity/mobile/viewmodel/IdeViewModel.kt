package com.antigravity.mobile.viewmodel

import com.antigravity.mobile.uiText

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.antigravity.mobile.data.*
import com.antigravity.mobile.runtime.*
import com.antigravity.mobile.studio.Agent
import com.antigravity.mobile.studio.resolveAgyRoute
import com.antigravity.mobile.studio.AgentActivity
import com.antigravity.mobile.studio.AgentRunOptions
import com.antigravity.mobile.studio.AgentStage
import com.antigravity.mobile.studio.Answer
import com.antigravity.mobile.studio.ClaudeQuotaClient
import com.antigravity.mobile.studio.Coordinator
import com.antigravity.mobile.studio.Desk
import com.antigravity.mobile.studio.Edit
import com.antigravity.mobile.studio.LiveModelParsers
import com.antigravity.mobile.studio.Profile
import com.antigravity.mobile.studio.ProviderModelItem
import com.antigravity.mobile.studio.ProviderStreamEvent
import com.antigravity.mobile.studio.Room
import com.antigravity.mobile.studio.preserveInterruptedRun
import com.antigravity.mobile.studio.restoreInterruptedRun
import com.antigravity.mobile.studio.openCodeArgs
import com.antigravity.mobile.studio.openCodeCatalog
import com.antigravity.mobile.studio.openCodeChoices
import com.antigravity.mobile.studio.formatOpenCodeModelLabel
import com.antigravity.mobile.studio.checkOpenCodeEffort
import com.antigravity.mobile.studio.teamRequest
import com.antigravity.mobile.studio.requestedProfile
import com.antigravity.mobile.studio.StudioData
import com.antigravity.mobile.studio.TeamOutcome
import com.antigravity.mobile.studio.TeamWorkspaces
import com.antigravity.mobile.studio.TeamImage
import com.antigravity.mobile.studio.ProjectFiles
import com.antigravity.mobile.studio.teamAttachments
import com.antigravity.mobile.studio.compactHistory
import com.antigravity.mobile.runtime.LocalFileLinks
import com.antigravity.mobile.studio.UnifiedProviderParser
import com.antigravity.mobile.studio.UnifiedProviderRunner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

enum class IdeTab(private val rawLabel: String) {
    CHAT("Sohbet"),
    WORKSPACE("Projeler"),
    QUOTA("Ajanlar"),
    SETTINGS("Ayarlar");

    val label: String get() = com.antigravity.mobile.uiText(rawLabel)
}

data class IdeUiState(
    val activeTab: IdeTab = IdeTab.CHAT,
    val workspaceSubTab: Int = 0, // 0 = Projeler, 1 = Dosyalar, 2 = Git & Diff, 3 = Önizleme
    val agentsSubTab: Int = 0,    // 0 = Bağlantılar & Kontrol, 1 = Ortak Ekip, 2 = Limitler
    val settingsSubTab: Int = 0,  // 0 = Genel & /config, 1 = Termux, PRoot & Cihaz
    val activeProvider: ActiveProvider = ActiveProvider.TEAM,
    val codexReasoningEffort: String = "",
    val codexSandboxMode: String = AgentDefaults.CODEX,
    val claudeReasoningEffort: String = "",
    val claudePermissionMode: String = AgentDefaults.CLAUDE,
    val codexModels: List<ProviderModelItem> = LiveModelParsers.FALLBACK_CODEX_MODELS,
    val claudeModels: List<ProviderModelItem> = LiveModelParsers.FALLBACK_CLAUDE_CLI_MODELS,
    val codexModelsSource: String = uiText("Varsayılan"),
    val claudeModelsSource: String = uiText("Varsayılan"),
    val providerQuotas: Map<ActiveProvider, ProviderQuotaState> = emptyMap(),
    val isRefreshingProviderModels: Boolean = false,
    val showGoogleLoginDialog: Boolean = false,
    val showSlashPaletteTrigger: Int = 0,
    val openDrawerTrigger: Int = 0,
    val engineReady: Boolean = false,
    val startingEngine: Boolean = false,
    val authenticated: Boolean = false,
    val authenticating: Boolean = false,
    val pendingAuthUrl: String? = null,
    val privilege: DevicePrivilegeSnapshot = DevicePrivilegeSnapshot(),
    val termux: TermuxEnvironmentState = TermuxEnvironmentState(),
    val ubuntu: UbuntuDistroState = UbuntuDistroState(),
    val activeShellRuntime: ShellRuntimeMode = ShellRuntimeMode.TERMUX_BIONIC,
    val isRunningTermuxCmd: Boolean = false,
    val quota: QuotaAndModelsResponse = QuotaAndModelsResponse(),
    val isRefreshingQuota: Boolean = false,
    val config: ConfigResponse = ConfigResponse(),
    val commands: List<SlashCommandItem> = EmbeddedAgyRuntime.BUILTIN_SLASH_COMMANDS,
    val customizations: CustomizationsResponse = CustomizationsResponse(),
    val projects: ProjectsResponse = ProjectsResponse(),
    val projectSummaries: List<ProjectSummaryItem> = emptyList(),
    val activeWorkspace: String = "",
    val openWorkspaces: List<String> = emptyList(),
    val busyWorkspaces: Set<String> = emptySet(),
    val defaultWorkspace: String = "",
    val defaultProvider: ActiveProvider = ActiveProvider.AGY,
    val defaultModelId: String = "",
    val defaultEffort: String = "",
    val defaultAgentMode: String = AgentDefaults.ANTIGRAVITY,
    val workspaceContextStore: WorkspaceContextStore = WorkspaceContextStore(),
    val conversations: List<ConversationItem> = emptyList(),
    val activeSessionId: String? = null,
    val activeSessionTitle: String = "",
    val contextUsedTokens: Long = 0L,
    val contextWindowTokens: Long = 0L,
    val sessionTotalTokens: Long = 0L,
    val showTokenUsage: Boolean = true,
    val selectedModelLabel: String = "Gemini 4 Neon",
    val selectedModelId: String = "",
    val selectedMode: String = AgentDefaults.ANTIGRAVITY,
    val agySessionModes: Map<String,AgySessionModes> = emptyMap(),
    val messages: List<ChatMessage> = emptyList(),
    val pendingImages: List<AttachedImage> = emptyList(),
    val pendingFiles: List<AttachedFile> = emptyList(),
    val queuedPrompts: List<QueuedPromptItem> = emptyList(),
    val isSendingPrompt: Boolean = false,
    val turnStartedAtMs: Long = 0L,
    val lastAgentActivityMs: Long = 0L,
    val currentActivityLabel: String = "",
    val acpAlive: Boolean = true,
    val wakeLockEnabled: Boolean = true,
    val wakeLockHeld: Boolean = false,
    val pendingPermission: PermissionPromptRequest? = null,
    val pendingChatDeletion: String? = null,
    val workspaceTree: WorkspaceTreeResponse = WorkspaceTreeResponse(),
    val filePreview: FilePreviewResponse? = null,
    val gitDiff: GitDiffResponse = GitDiffResponse(),
    val previewUrl: String = "http://127.0.0.1:3000",
    val previewConsoleLogs: List<PreviewConsoleEntry> = emptyList(),
    val detectedLocalPorts: List<Int> = emptyList(),
    val isScanningPorts: Boolean = false,
    val splitPreviewInChat: Boolean = false,
    val previewSplitEnabled: Boolean = true,
    val previewSplitRatio: Float = 0.5f,
    val terminalTabs: List<TerminalTabSession> = listOf(
        TerminalTabSession(id = "term-1", title = "Terminal 1", runtimeModeId = "termux"),
    ),
    val activeTerminalTabId: String = "term-1",
    val allOfficeDesks: List<AgentDeskItem> = emptyList(),
    val allOfficeMessages: List<OfficeBoardMessage> = emptyList(),
    val showInlineOffice: Boolean = false,
    val showAgentOffice: Boolean = false,
    val orchestratorPolicyEnabled: Boolean = true,
    val subagentModelPolicy: String = "auto",
    val subagentCustomModelId: String = "",
    val orchestratorMaxWorkers: Int = 4,
    val orchestratorUseVerifier: Boolean = false,
    val orchestratorAutoParallel: Boolean = true,
    val remoteControl: RemoteControlSnapshot = RemoteControlSnapshot(),
    val officialRemote: OfficialRemoteSnapshot = OfficialRemoteSnapshot(),
    val showBtwSheet: Boolean = false,
    val btwMessages: List<ChatMessage> = emptyList(),
    val btwSending: Boolean = false,
    val lastBtwAnswer: String = "",
    val showArtifactSheet: Boolean = false,
    val artifacts: List<ArtifactFileItem> = emptyList(),
    val showCodeSearchSheet: Boolean = false,
    val codeSearchQuery: String = "",
    val codeSearchResults: List<CodeSearchMatch> = emptyList(),
    val isSearchingCode: Boolean = false,
    val showTasksSheet: Boolean = false,
    val showRewindSheet: Boolean = false,
    val showAddDirSheet: Boolean = false,
    val attachedExtraDirs: List<String> = emptyList(),
    val showCustomizationsSheet: Boolean = false,
    val customizationsSheetTab: Int = 0,
    val customizationDocs: List<CustomizationDocItem> = emptyList(),
    val showChangelogSheet: Boolean = false,
    val voiceDictationTrigger: Int = 0,
    val activeWorkflowBadge: String = "",
    val deviceConsoleLogs: List<String> = emptyList(),
    val networkStatus: String = "",
    val backgroundBannerDismissed: Boolean = false,
    val statusBanner: String? = null,
    val errorMessage: String? = null,
) {
    val activeModes get() = agySessionModes[activeSessionId] ?: AgySessionModes()
    val officeDesks get() = allOfficeDesks.filter { it.workspacePath == activeWorkspace || it.workspacePath.isBlank() }
    val officeBoardMessages get() = allOfficeMessages.filter { it.workspacePath == activeWorkspace || it.workspacePath.isBlank() }
    val liveOfficeDesks get() = officeDesks.filter {
        !it.id.startsWith("demo-") && (it.isCoordinator || it.status == AgentDeskStatus.WORKING)
    }
    val isOfficeSwarmRunning get() = liveOfficeDesks.any { !it.isCoordinator }
}

private data class WorkspaceRuntimeSnapshot(
    val workspacePath: String,
    val sessionId: String? = null,
    val sessionTitle: String = "",
    val modelId: String = "",
    val modelLabel: String = "",
    val mode: String = "",
    val messages: List<ChatMessage> = emptyList(),
    val isSendingPrompt: Boolean = false,
    val turnStartedAtMs: Long = 0L,
    val lastAgentActivityMs: Long = 0L,
    val currentActivityLabel: String = "",
    val contextUsedTokens: Long = 0L,
    val contextWindowTokens: Long = 0L,
    val sessionTotalTokens: Long = 0L,
    val queuedPrompts: List<QueuedPromptItem> = emptyList(),
    val pendingImages: List<AttachedImage> = emptyList(),
    val pendingFiles: List<AttachedFile> = emptyList(),
    val codexThreadId: String? = null,
    val claudeSessionId: String? = null,
)

class IdeViewModel(application: Application) : AndroidViewModel(application) {

    val privilegeEngine = DevicePrivilegeEngine(application)
    val termuxManager = EmbeddedTermuxManager(application)
    private val controlServer = EmbeddedControlServer(
        scope = viewModelScope,
        privilegeEngine = privilegeEngine,
        context = application,
        onOpenUrl = { url ->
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
        },
    )
    private var googleAuthJob: Job? = null
    internal val runtime = EmbeddedAgyRuntime(application, controlServer, privilegeEngine, termuxManager)
    internal val studio by lazy { com.antigravity.mobile.studio.Studio(getApplication(),this,viewModelScope) }
    private val providerRunner by lazy { UnifiedProviderRunner(studio.engines) }
    private val claudeQuotaClient by lazy { ClaudeQuotaClient(studio.engines) }
    private var unifiedBootstrapped = false
    private val providerJobs = mutableMapOf<String,Job>()
    private val quotaClient = CloudCodeQuotaClient(runtime.cliDir, controlServer.dnsResolver)
    private val agentOfficeEngine = AgentOfficeEngine(runtime)
    private val webRemoteTunnelManager = WebRemoteTunnelManager(application, termuxManager, controlServer.dnsResolver)
    private val officialRemoteManager = OfficialRemoteControlManager(runtime, termuxManager)
    private val quotaRefreshMutex = Mutex()
    private val codexQuotaMutex = Mutex()
    private val claudeQuotaMutex = Mutex()
    private var lastLocalRefreshMs: Long = 0L

    private val workspaceSnapshots = ConcurrentHashMap<String, WorkspaceRuntimeSnapshot>()
    private val snapshotLock = Any()
    private val turns = TurnRegistry()
    private val toolMetaByCallId = ConcurrentHashMap<String, Pair<String, JsonObject?>>()
    private val providerSubagentByToolId = ConcurrentHashMap<String, Triple<String, String, String>>()

    private fun canReplaceSession(ws: String): Boolean {
        val busy = synchronized(snapshotLock) {
            val snap = workspaceSnapshots[ws]
            snap?.isSendingPrompt == true || !snap?.queuedPrompts.isNullOrEmpty()
        }
        if (busy) _uiState.update { it.copy(errorMessage = uiText("Önce bu projedeki görevi ve sıradaki mesajları tamamlayın veya iptal edin.")) }
        return !busy
    }
    private var watchdogJob: Job? = null
    private var officialRemoteSyncJob: Job? = null
    private var btwSessionId: String? = null
    private var btwSyncedSessionId: String? = null
    private var btwSyncedMessageCount: Int = 0
    private var btwJob: Job? = null
    private var nextTerminalTabCounter: Int = 2

    @Volatile
    private var activeWebViewBridge: BrowserControlBridge? = null

    private val delegatingBrowserBridge = object : BrowserControlBridge {
        override suspend fun openUrl(url: String): String {
            val clean = normalizePreviewUrl(url)
            val alreadyOpen = activeWebViewBridge != null
            openPreviewWithUrl(clean)
            var bridge = activeWebViewBridge
            if (bridge == null) {
                var waited = 0
                while (bridge == null && waited < 5000) {
                    delay(100L)
                    waited += 100
                    bridge = activeWebViewBridge
                }
            }
            if (bridge == null) {
                return uiText("OK: Yan ekran tarayıcı açıldı ({0}). Sayfa yükleniyor.", clean)
            }
            return if (alreadyOpen) bridge.openUrl(clean) else bridge.openUrl(clean)
        }

        override suspend fun evalJs(script: String): String {
            val bridge = activeWebViewBridge
                ?: return uiText("ERROR: WebView önizleme paneli açık değil. Önce 'browser-ctl open <url>' çağırın veya Önizleme sekmesini açın.")
            return bridge.evalJs(script)
        }

        override suspend fun clickSelector(selector: String): String {
            val bridge = activeWebViewBridge
                ?: return uiText("ERROR: WebView önizleme paneli açık değil. Önce 'browser-ctl open <url>' çağırın.")
            return bridge.clickSelector(selector)
        }

        override suspend fun typeSelector(selector: String, text: String): String {
            val bridge = activeWebViewBridge
                ?: return uiText("ERROR: WebView önizleme paneli açık değil. Önce 'browser-ctl open <url>' çağırın.")
            return bridge.typeSelector(selector, text)
        }

        override suspend fun dumpDom(): String {
            val bridge = activeWebViewBridge
                ?: return uiText("ERROR: WebView önizleme paneli açık değil. Önce 'browser-ctl open <url>' çağırın.")
            return bridge.dumpDom()
        }

        override suspend fun captureScreenshot(outputPath: String): String {
            val bridge = activeWebViewBridge
                ?: return uiText("ERROR: WebView önizleme paneli açık değil. Önce 'browser-ctl open <url>' çağırın.")
            return bridge.captureScreenshot(outputPath)
        }

        override fun getConsoleLogs(): String {
            activeWebViewBridge?.let { return it.getConsoleLogs() }
            val logs = _uiState.value.previewConsoleLogs
            if (logs.isEmpty()) return "(no console logs)"
            return logs.takeLast(50).joinToString("\n") { "[${it.level}] ${it.message}" }
        }
    }

    private val remoteControlServer = RemoteControlServer(
        callbacks = object : RemoteControlCallbacks {
            override fun onGetStatusJson(): String {
                val s = _uiState.value
                return buildJsonObject {
                    put("ok", true)
                    put("provider", s.activeProvider.id)
                    put("model", activeProviderModelLabel(s.activeProvider))
                    put("modelId", s.selectedModelId)
                    put("mode", s.selectedMode)
                    put("workspace", s.activeWorkspace)
                    put("sending", s.isSendingPrompt)
                    put("acpAlive", s.acpAlive)
                    put("wakeLockEnabled", s.wakeLockEnabled)
                    put("wakeLockHeld", s.wakeLockHeld)
                    put("activity", s.currentActivityLabel)
                    putJsonArray("workspaces") {
                        s.projects.workspaces.forEach { add(JsonPrimitive(it)) }
                    }
                    putJsonArray("openWorkspaces") {
                        s.openWorkspaces.forEach { add(JsonPrimitive(it)) }
                    }
                    putJsonArray("busyWorkspaces") {
                        s.busyWorkspaces.forEach { add(JsonPrimitive(it)) }
                    }
                }.toString()
            }

            override fun onGetMessagesJson(): String {
                val s = _uiState.value
                return buildJsonObject {
                    put("ok", true)
                    put("workspace", s.activeWorkspace)
                    put("sessionId", s.activeSessionId.orEmpty())
                    putJsonArray("messages") {
                        s.messages.takeLast(60).forEach { m ->
                            val cleanText = if (m.role == "user") {
                                EmbeddedAgyRuntime.sanitizeUserDisplayText(m.text).ifBlank { m.text }
                            } else m.text
                            add(
                                buildJsonObject {
                                    put("id", m.id)
                                    put("role", m.role)
                                    put("text", cleanText)
                                    put("provider", m.providerLabel)
                                    put("isStreaming", m.isStreaming)
                                }
                            )
                        }
                    }
                }.toString()
            }

            override fun onSendPrompt(text: String, workspace: String?): String {
                val clean = text.trim()
                if (clean.isEmpty()) return """{"ok":false,"error":${JsonPrimitive(uiText("Prompt boş olamaz"))}}"""
                val requestedWs = workspace?.trim()?.takeIf { it.isNotBlank() && File(it).isDirectory }
                viewModelScope.launch {
                    val targetWs = requestedWs ?: _uiState.value.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath }
                    if (requestedWs != null && requestedWs != _uiState.value.activeWorkspace) {
                        ensureWorkspaceInOpenTabs(requestedWs)
                    }
                    val targetBusy = synchronized(snapshotLock) { workspaceSnapshots[targetWs]?.isSendingPrompt == true } ||
                        (_uiState.value.activeWorkspace == targetWs && _uiState.value.isSendingPrompt)
                    when {
                        targetBusy -> {
                            val queued = QueuedPromptItem(
                                id = UUID.randomUUID().toString(),
                                text = clean,
                            )
                            updateWorkspaceSnapshot(targetWs) { snap ->
                                snap.copy(queuedPrompts = snap.queuedPrompts + queued)
                            }
                        }
                        requestedWs == null || requestedWs == _uiState.value.activeWorkspace -> {
                            sendPrompt(clean)
                        }
                        else -> {
                            dispatchPromptNow(clean, emptyList(), emptyList(), targetWorkspaceOverride = targetWs)
                        }
                    }
                }
                return """{"ok":true}"""
            }

            override fun onSelectWorkspace(path: String): String {
                val target = File(path.trim())
                if (!target.exists() || !target.isDirectory) {
                    return """{"ok":false,"error":${JsonPrimitive(uiText("Çalışma alanı bulunamadı"))}}"""
                }
                selectWorkspace(target.absolutePath)
                return buildJsonObject {
                    put("ok", true)
                    put("workspace", target.absolutePath)
                }.toString()
            }

            override fun onRunTermux(cmd: String): String {
                val clean = cmd.trim()
                if (clean.isEmpty()) return """{"ok":false,"error":${JsonPrimitive(uiText("Komut boş"))}}"""
                val ws = _uiState.value.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath }
                val res = runBlocking {
                    withTimeout(60_000L) {
                        termuxManager.runBashCommand(
                            command = clean,
                            cwd = ws,
                            extraEnv = proxyEnvMap(),
                            timeoutSec = 55,
                        )
                    }
                }
                appendDeviceLog("[remote]$ $clean")
                appendDeviceLog(res.output.take(2000).ifBlank { "(exit=${res.exitCode})" })
                return buildJsonObject {
                    put("ok", res.exitCode == 0)
                    put("exitCode", res.exitCode)
                    put("output", res.output)
                }.toString()
            }

            override fun onGetOfficeJson(): String = agentOfficeEngine.toSummaryJson()

            override fun onLaunchSwarm(task: String): String {
                val clean = task.trim()
                if (clean.isEmpty()) return """{"ok":false,"error":${JsonPrimitive(uiText("Swarm görevi boş"))}}"""
                viewModelScope.launch {
                    _uiState.update { it.copy(showInlineOffice = true) }
                    sendPrompt("/teamwork $clean")
                }
                return """{"ok":true}"""
            }
        },
    )

    private val _uiState = MutableStateFlow(IdeUiState())
    val uiState: StateFlow<IdeUiState> = _uiState.asStateFlow()

    init {
        controlServer.browserBridge = delegatingBrowserBridge
        observeRuntimeEvents()
        observeTermuxState()
        observeWakeLockState()
        observeAgentOfficeState()
        observeRemoteControlState()
    }

    private fun observeWakeLockState() {
        viewModelScope.launch {
            AntigravityEngineService.wakeLockHeldFlow.collect { held ->
                _uiState.update { it.copy(wakeLockHeld = held) }
            }
        }
    }

    private fun observeAgentOfficeState() {
        viewModelScope.launch {
            agentOfficeEngine.desks.collect { desks ->
                _uiState.update { it.copy(allOfficeDesks = desks,
                    showInlineOffice = it.showInlineOffice || desks.any { d ->
                        !d.isCoordinator && !d.id.startsWith("demo-") && d.status == AgentDeskStatus.WORKING &&
                            it.allOfficeDesks.none { old -> old.id == d.id && old.workspacePath == d.workspacePath && old.status == d.status }
                    }) }
            }
        }
        viewModelScope.launch {
            agentOfficeEngine.boardMessages.collect { board ->
                _uiState.update { it.copy(allOfficeMessages = board) }
            }
        }
    }

    private fun observeRemoteControlState() {
        viewModelScope.launch {
            remoteControlServer.snapshot.collect { snap ->
                _uiState.update { s ->
                    val t = webRemoteTunnelManager.state.value
                    s.copy(
                        remoteControl = snap.copy(
                            mode = s.workspaceContextStore.remoteControlMode.ifBlank { snap.mode },
                            tunnelProvider = s.workspaceContextStore.remoteTunnelProvider.ifBlank { t.provider },
                            publicUrl = t.publicUrl,
                            tunnelStatus = t.status,
                            tunnelMessage = t.message,
                            lastError = snap.lastError ?: t.lastError,
                        )
                    )
                }
            }
        }
        viewModelScope.launch {
            officialRemoteManager.state.collect { o ->
                _uiState.update { it.copy(officialRemote = o) }
                if (o.status == "running" || o.status == "starting") {
                    ensureOfficialRemoteLiveSyncRunning()
                } else {
                    officialRemoteSyncJob?.cancel()
                    officialRemoteSyncJob = null
                }
            }
        }
        viewModelScope.launch {
            webRemoteTunnelManager.state.collect { t ->
                _uiState.update { s ->
                    val cur = s.remoteControl
                    s.copy(
                        remoteControl = cur.copy(
                            tunnelProvider = t.provider,
                            publicUrl = t.publicUrl,
                            tunnelStatus = t.status,
                            tunnelMessage = t.message,
                            lastError = remoteControlServer.snapshot.value.lastError ?: t.lastError,
                        )
                    )
                }
            }
        }
        controlServer.browserBridge = delegatingBrowserBridge
    }

    fun registerBrowserBridge(bridge: BrowserControlBridge?) {
        activeWebViewBridge = bridge
        controlServer.browserBridge = delegatingBrowserBridge
    }

    fun unregisterBrowserBridge(bridge: BrowserControlBridge) {
        if (activeWebViewBridge === bridge) {
            activeWebViewBridge = null
        }
    }

    private fun resolveSmartDefaultPreviewUrl(): String {
        val current = normalizePreviewUrl(_uiState.value.previewUrl)
        val lower = current.lowercase()
        val isGenericDefault = current.isBlank() ||
            current == "http://127.0.0.1:3000" ||
            lower == "about:blank" ||
            lower.startsWith("https://about:") ||
            lower.startsWith("http://about:")
        if (!isGenericDefault) return current
        val openPort = _uiState.value.detectedLocalPorts.firstOrNull()
        if (openPort != null) return "http://127.0.0.1:$openPort"
        val ws = _uiState.value.activeWorkspace
        if (ws.isNotBlank()) {
            val indexHtml = File(ws, "index.html")
            if (indexHtml.isFile) return "file://${indexHtml.absolutePath}"
        }
        return "http://127.0.0.1:3000"
    }

    fun toggleSplitPreviewInChat() {
        val turningOn = !_uiState.value.splitPreviewInChat
        if (turningOn) {
            val smart = resolveSmartDefaultPreviewUrl()
            _uiState.update { it.copy(splitPreviewInChat = true, previewUrl = smart) }
            scanLocalhostPorts()
        } else {
            _uiState.update { it.copy(splitPreviewInChat = false) }
        }
    }

    fun setPreviewSplitEnabled(enabled: Boolean) {
        _uiState.update { it.copy(previewSplitEnabled = enabled) }
    }

    fun cyclePreviewSplitRatio() {
        _uiState.update { s ->
            val next = when {
                s.previewSplitRatio < 0.45f -> 0.5f
                s.previewSplitRatio < 0.56f -> 0.62f
                else -> 0.38f
            }
            s.copy(previewSplitRatio = next)
        }
    }

    fun openPreviewWithUrl(url: String) {
        setPreviewUrl(url)
        _uiState.update { s ->
            if (s.activeTab == IdeTab.CHAT) {
                s.copy(splitPreviewInChat = true)
            } else {
                s.copy(activeTab = IdeTab.WORKSPACE, workspaceSubTab = 3, previewSplitEnabled = true)
            }
        }
        scanLocalhostPorts()
    }

    private fun captureActiveWorkspaceSnapshot(state: IdeUiState = _uiState.value) {
        val ws = state.activeWorkspace
        if (ws.isBlank()) return
        synchronized(snapshotLock) {
            val existing = workspaceSnapshots[ws]
            workspaceSnapshots[ws] = WorkspaceRuntimeSnapshot(
                workspacePath = ws,
                sessionId = state.activeSessionId,
                sessionTitle = state.activeSessionTitle,
                modelId = state.selectedModelId, modelLabel = state.selectedModelLabel, mode = state.selectedMode,
                messages = state.messages,
                isSendingPrompt = state.isSendingPrompt,
                turnStartedAtMs = state.turnStartedAtMs,
                lastAgentActivityMs = state.lastAgentActivityMs,
                currentActivityLabel = state.currentActivityLabel,
                contextUsedTokens = state.contextUsedTokens,
                contextWindowTokens = state.contextWindowTokens,
                sessionTotalTokens = state.sessionTotalTokens,
                queuedPrompts = state.queuedPrompts,
                pendingImages = state.pendingImages,
                pendingFiles = state.pendingFiles,
                codexThreadId = existing?.codexThreadId,
                claudeSessionId = existing?.claudeSessionId,
            )
        }
    }

    private fun updateWorkspaceSnapshot(
        workspacePath: String,
        transform: (WorkspaceRuntimeSnapshot) -> WorkspaceRuntimeSnapshot,
    ) {
        if (workspacePath.isBlank()) return
        val updatedSnap: WorkspaceRuntimeSnapshot
        val busySet: Set<String>
        synchronized(snapshotLock) {
            val existing = workspaceSnapshots[workspacePath]
            val current = run {
                val curUi = _uiState.value
                if (curUi.activeWorkspace == workspacePath) {
                    WorkspaceRuntimeSnapshot(
                        workspacePath = workspacePath,
                        sessionId = curUi.activeSessionId,
                        sessionTitle = curUi.activeSessionTitle,
                        modelId = curUi.selectedModelId, modelLabel = curUi.selectedModelLabel, mode = curUi.selectedMode,
                        messages = curUi.messages,
                        isSendingPrompt = curUi.isSendingPrompt,
                        turnStartedAtMs = curUi.turnStartedAtMs,
                        lastAgentActivityMs = curUi.lastAgentActivityMs,
                        currentActivityLabel = curUi.currentActivityLabel,
                        contextUsedTokens = curUi.contextUsedTokens,
                        contextWindowTokens = curUi.contextWindowTokens,
                        sessionTotalTokens = curUi.sessionTotalTokens,
                        queuedPrompts = curUi.queuedPrompts,
                        pendingImages = curUi.pendingImages,
                        pendingFiles = curUi.pendingFiles,
                        codexThreadId = existing?.codexThreadId,
                        claudeSessionId = existing?.claudeSessionId,
                    )
                } else {
                    existing ?: WorkspaceRuntimeSnapshot(workspacePath = workspacePath)
                }
            }
            updatedSnap = transform(current)
            workspaceSnapshots[workspacePath] = updatedSnap
            busySet = workspaceSnapshots.values.filter { it.isSendingPrompt }.map { it.workspacePath }.toSet()
        }
        _uiState.update { ui ->
            if (ui.activeWorkspace == workspacePath) {
                ui.copy(
                    activeSessionId = updatedSnap.sessionId,
                    activeSessionTitle = updatedSnap.sessionTitle,
                    messages = updatedSnap.messages,
                    isSendingPrompt = updatedSnap.isSendingPrompt,
                    turnStartedAtMs = updatedSnap.turnStartedAtMs,
                    lastAgentActivityMs = updatedSnap.lastAgentActivityMs,
                    currentActivityLabel = updatedSnap.currentActivityLabel,
                    contextUsedTokens = updatedSnap.contextUsedTokens,
                    contextWindowTokens = updatedSnap.contextWindowTokens,
                    sessionTotalTokens = updatedSnap.sessionTotalTokens,
                    queuedPrompts = updatedSnap.queuedPrompts,
                    pendingImages = updatedSnap.pendingImages,
                    pendingFiles = updatedSnap.pendingFiles,
                    busyWorkspaces = busySet,
                )
            } else {
                ui.copy(busyWorkspaces = busySet)
            }
        }
    }

    private fun resolveWorkspaceForSession(sessionId: String?): String? {
        if (!sessionId.isNullOrBlank()) {
            synchronized(snapshotLock) {
                workspaceSnapshots.values.firstOrNull { it.sessionId == sessionId }?.let { return it.workspacePath }
            }
            val ui = _uiState.value
            if (ui.activeSessionId == sessionId && ui.activeWorkspace.isNotBlank()) {
                return ui.activeWorkspace
            }
            // Session ID belongs to an isolated AgentOffice sub-agent or unknown session; do not leak into main chat
            return null
        }
        return _uiState.value.activeWorkspace.takeIf { it.isNotBlank() }
    }

    private fun ensureActivityWatchdogRunning() {
        if (watchdogJob?.isActive == true) return
        watchdogJob = viewModelScope.launch {
            while (isActive) {
                delay(2_000L)
                val anyBusy = synchronized(snapshotLock) {
                    workspaceSnapshots.values.any { it.isSendingPrompt }
                } || _uiState.value.isSendingPrompt
                if (!anyBusy) {
                    _uiState.update { it.copy(acpAlive = runtime.isAcpProcessAlive() || !it.engineReady) }
                    break
                }
                val alive = runtime.isAcpProcessAlive()
                _uiState.update { it.copy(acpAlive = alive) }
                if (!alive) {
                    val busyPaths = synchronized(snapshotLock) {
                        workspaceSnapshots.values.filter { it.isSendingPrompt }.map { it.workspacePath }
                    }
                    busyPaths.forEach { ws -> finishAssistantTurnForWorkspace(ws, clearSending = true) }
                    finishActiveAssistantTurn()
                    _uiState.update {
                        it.copy(
                            engineReady = false,
                            acpAlive = false,
                            isSendingPrompt = false,
                            currentActivityLabel = "",
                            busyWorkspaces = emptySet(),
                            errorMessage = uiText("ACP motoru beklenmedik şekilde kapandı. 'Motoru Yenile' ile yeniden başlatabilirsiniz."),
                        )
                    }
                    break
                }
            }
        }
    }

    fun stopEngineOnly() {
        viewModelScope.launch {
            _uiState.value.activeSessionId?.let { runCatching { runtime.cancelTurn(it) } }
            val busyPaths = synchronized(snapshotLock) {
                workspaceSnapshots.values.filter { it.isSendingPrompt }.map { it.workspacePath }
            }
            busyPaths.forEach { ws -> finishAssistantTurnForWorkspace(ws, clearSending = true) }
            if (busyPaths.isEmpty()) agentOfficeEngine.onTurnFinished("")
            finishActiveAssistantTurn()
            withContext(Dispatchers.IO) { runtime.stopAcp() }
            _uiState.update {
                it.copy(
                    startingEngine = false,
                    engineReady = true,
                    acpAlive = false,
                    isSendingPrompt = false,
                    currentActivityLabel = "",
                    busyWorkspaces = emptySet(),
                    pendingPermission = null,
                    statusBanner = uiText("ACP motoru durduruldu. Mesaj gönderdiğinizde veya 'Motoru Başlat' dediğinizde yeniden açılır."),
                )
            }
        }
    }

    fun softReconnectEngine() {
        viewModelScope.launch {
            if (runtime.isAcpProcessAlive()) {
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
            runCatching { runtime.ensureAcpStarted(viewModelScope) }
                .onSuccess {
                    val ws = _uiState.value.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath }
                    val existingSid = _uiState.value.activeSessionId?.takeIf { isAgyAcpSessionId(it) }
                    _uiState.update { it.copy(startingEngine = false, engineReady = true, acpAlive = true) }
                    if (!existingSid.isNullOrBlank()) {
                        runCatching { runtime.resumeSession(viewModelScope, existingSid, ws) }
                            .onSuccess { obj -> applySessionMetadata(obj, ws) }
                            .onFailure {
                                runCatching { runtime.newSession(viewModelScope, ws) }
                                    .onSuccess { obj ->
                                        applySessionMetadata(obj, ws)
                                        obj["sessionId"].asStringOrNull()?.let { applyDefaultAgentToSession(it) }
                                    }
                            }
                    } else if (_uiState.value.authenticated) {
                        runCatching { runtime.newSession(viewModelScope, ws) }
                            .onSuccess { obj ->
                                applySessionMetadata(obj, ws)
                                obj["sessionId"].asStringOrNull()?.let { applyDefaultAgentToSession(it) }
                            }
                    }
                    _uiState.update { it.copy(statusBanner = uiText("Motor kesintisiz yeniden başlatıldı ve oturum bağlandı ✓")) }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            startingEngine = false,
                            engineReady = true,
                            acpAlive = false,
                            errorMessage = uiText("Motor başlatılamadı: {0}", err.message),
                        )
                    }
                }
        }
    }

    fun restartEngineAndResume() {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    startingEngine = true,
                    pendingPermission = null,
                    errorMessage = null,
                    statusBanner = uiText("ACP motoru yeniden başlatılıyor..."),
                )
            }
            val busyPaths = synchronized(snapshotLock) {
                workspaceSnapshots.values.filter { it.isSendingPrompt }.map { it.workspacePath }
            }
            busyPaths.forEach { ws -> finishAssistantTurnForWorkspace(ws, clearSending = true) }
            finishActiveAssistantTurn()
            _uiState.update {
                it.copy(
                    isSendingPrompt = false,
                    currentActivityLabel = "",
                    busyWorkspaces = emptySet(),
                )
            }

            withContext(Dispatchers.IO) { runtime.stopAcp() }
            runCatching { runtime.ensureAcpStarted(viewModelScope) }
                .onSuccess {
                    val ws = _uiState.value.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath }
                    val existingSid = _uiState.value.activeSessionId?.takeIf { isAgyAcpSessionId(it) }
                    _uiState.update { it.copy(startingEngine = false, engineReady = true, acpAlive = true) }
                    if (!existingSid.isNullOrBlank()) {
                        runCatching { runtime.resumeSession(viewModelScope, existingSid, ws) }
                            .onSuccess { obj -> applySessionMetadata(obj, ws) }
                            .onFailure {
                                runCatching { runtime.newSession(viewModelScope, ws) }
                                    .onSuccess { obj ->
                                        applySessionMetadata(obj, ws)
                                        obj["sessionId"].asStringOrNull()?.let { applyDefaultAgentToSession(it) }
                                    }
                            }
                    } else if (_uiState.value.authenticated) {
                        runCatching { runtime.newSession(viewModelScope, ws) }
                            .onSuccess { obj ->
                                applySessionMetadata(obj, ws)
                                obj["sessionId"].asStringOrNull()?.let { applyDefaultAgentToSession(it) }
                            }
                    }
                    _uiState.update { it.copy(statusBanner = uiText("ACP motoru yenilendi ve oturum hazır ✓")) }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            startingEngine = false,
                            engineReady = true,
                            acpAlive = false,
                            errorMessage = uiText("Motor yeniden başlatılamadı: {0}", err.message),
                        )
                    }
                }
        }
    }

    fun setWakeLockEnabled(enabled: Boolean) {
        _uiState.update {
            it.copy(
                wakeLockEnabled = enabled,
                statusBanner = if (enabled) uiText("WakeLock açıldı (arka planda uyanık)") else uiText("WakeLock kapatıldı (pil tasarrufu)"),
            )
        }
        AntigravityEngineService.setWakeLockEnabled(getApplication(), enabled)
        viewModelScope.launch(Dispatchers.IO) {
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
        viewModelScope.launch {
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
        viewModelScope.launch {
            termuxManager.state.collect { ts ->
                _uiState.update { it.copy(termux = ts) }
            }
        }
        viewModelScope.launch {
            termuxManager.ubuntuState.collect { us ->
                _uiState.update { it.copy(ubuntu = us) }
            }
        }
    }

    private val permissionQueue = ArrayDeque<PermissionPromptRequest>()

    private fun showNextPermission() {
        permissionQueue.removeAll { !runtime.permissionPending(it.requestId) }
        while (runtime.autoApproveAllTools && permissionQueue.isNotEmpty()) {
            val request = permissionQueue.first()
            val policy = _uiState.value.config.settings.permissions
            if (policy.deny.isNotEmpty() || policy.ask.isNotEmpty()) break
            val choice = request.options.firstOrNull { it.kind == "allow_once" || it.optionId == "allow_once" }
                ?: request.options.firstOrNull { it.kind == "allow_always" || it.optionId == "allow_always" }
                ?: break
            permissionQueue.removeFirst()
            runtime.respondPermission(request.requestId, choice.optionId, false)
        }
        _uiState.update { it.copy(pendingPermission = permissionQueue.firstOrNull()) }
    }

    private fun observeRuntimeEvents() {
        viewModelScope.launch {
            runtime.events.collect { event ->
                when (event) {
                    is EmbeddedRuntimeEvent.AcpNotification -> runCatching { handleAcpNotification(event.params) }
                    is EmbeddedRuntimeEvent.PermissionRequest -> {
                        val request = event.request
                        val ws = resolveWorkspaceForSession(request.sessionId)
                        val title = ws?.let { "[${File(it).name}] ${request.title}" } ?: request.title
                        permissionQueue.addLast(request.copy(title = title))
                        showNextPermission()
                        if (ws != null && runtime.permissionPending(request.requestId)) {
                            updateWorkspaceSnapshot(ws) { it.copy(lastAgentActivityMs = System.currentTimeMillis(), currentActivityLabel = uiText("İzin bekliyor")) }
                        }
                    }
                    is EmbeddedRuntimeEvent.LogLine -> {
                        val now = System.currentTimeMillis()
                        val busyPaths = synchronized(snapshotLock) {
                            workspaceSnapshots.values.filter { it.isSendingPrompt }.map { it.workspacePath }
                        }
                        busyPaths.forEach { ws ->
                            updateWorkspaceSnapshot(ws) { snap ->
                                snap.copy(lastAgentActivityMs = now)
                            }
                        }
                        _uiState.update { s ->
                            s.copy(
                                deviceConsoleLogs = (s.deviceConsoleLogs + event.line).takeLast(300),
                                lastAgentActivityMs = if (s.isSendingPrompt) now else s.lastAgentActivityMs,
                            )
                        }
                    }
                    is EmbeddedRuntimeEvent.ProcessExited -> {
                        showNextPermission()
                        val busyPaths = synchronized(snapshotLock) {
                            workspaceSnapshots.values.filter { it.isSendingPrompt }.map { it.workspacePath }
                        }
                        busyPaths.forEach { ws -> finishAssistantTurnForWorkspace(ws, clearSending = true) }
                        if (busyPaths.isEmpty()) agentOfficeEngine.onTurnFinished("")
                        finishActiveAssistantTurn()
                        _uiState.update {
                            it.copy(
                                engineReady = it.authenticated || it.engineReady,
                                acpAlive = false,
                                isSendingPrompt = false,
                                currentActivityLabel = "",
                                busyWorkspaces = emptySet(),
                                statusBanner = uiText("Gömülü ACP motoru durdu (kod={0}). 'Motoru Başlat' veya yeni mesajla devam edebilirsiniz.", event.code),
                            )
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
        runtime.settingsFile.exists() || runtime.workspaceContextsFile.exists() ||
            File(application.filesDir, "studio-v1.json").exists() || runtime.hasSavedOAuthToken()
    ))
    val setupPending = _setupPending.asStateFlow()
    private val _savingPreset = MutableStateFlow(false)
    val savingPreset = _savingPreset.asStateFlow()

    fun applyAccessPreset(preset: AccessPreset) {
        if (_savingPreset.value || _uiState.value.isSendingPrompt || _uiState.value.busyWorkspaces.isNotEmpty()) return
        val first = _setupPending.value
        if (!first && (!studio.idle || studio.teamActive || _uiState.value.pendingPermission != null)) return
        _savingPreset.value = true
        viewModelScope.launch {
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
                runtime.sessionPermissions.clear()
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
        viewModelScope.launch(Dispatchers.IO) {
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

    fun refreshProviderModels(forceProbe: Boolean = false) {
        viewModelScope.launch {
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
            studio.openCodeChoices(false).firstOrNull() ?: com.antigravity.mobile.studio.OPEN_CODE_DEFAULT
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
            viewModelScope.launch(Dispatchers.IO) {
                val updated = runtime.updateWorkspaceContextStore {
                    it.copy(openCodeEffort = next, openCodeMode = nextMode)
                }
                _uiState.update { it.copy(workspaceContextStore = updated) }
            }
        }
    }

    fun setActiveProvider(provider: ActiveProvider) {
        _uiState.update {
            it.copy(
                activeProvider = provider,
                errorMessage = null,
                statusBanner = uiText("Aktif sağlayıcı: {0}", provider.title),
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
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
        if (provider == ActiveProvider.AGY && runtime.hasSavedOAuthToken() && studio.nativeArm && !runtime.isInitialized) {
            bootstrapStandalone(silentWhenNotAuthed = false)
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
        if (!_uiState.value.engineReady && !_uiState.value.startingEngine) {
            bootstrapStandalone(silentWhenNotAuthed = false)
        }
    }

    fun closeGoogleLoginDialog() {
        cancelGoogleSignIn()
        _uiState.update { it.copy(showGoogleLoginDialog = false) }
    }

    fun cancelGoogleSignIn() {
        googleAuthJob?.cancel()
        googleAuthJob = null
        if (_uiState.value.authenticating) {
            _uiState.update {
                it.copy(
                    authenticating = false,
                    pendingAuthUrl = null,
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
                updateWorkspaceSnapshot(ws) { it.copy(codexThreadId = null) }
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
        viewModelScope.launch(Dispatchers.IO) {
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
                updateWorkspaceSnapshot(ws) { it.copy(claudeSessionId = null) }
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
        viewModelScope.launch(Dispatchers.IO) {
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
        ActiveProvider.AGY -> studio.nativeArm && runtime.isBinaryReady() && runtime.hasSavedOAuthToken()
        ActiveProvider.OPENCODE -> studio.engines.ready(Agent.OPENCODE,studio.data.profile(Agent.OPENCODE))
        ActiveProvider.TEAM -> studio.available().isNotEmpty()
    }

    internal fun syncStudioProjectForWorkspace(workspacePath: String) {
        if (workspacePath.isNotBlank() && studio.idle) studio.guarded {
            studio.roomFor(File(workspacePath),select=true)
        }
    }

    internal fun resumeTeam() {
        val target = _uiState.value.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath }
        studio.guarded {
            val current = studio.roomFor(File(target),select=true)
            check((current.pending.isNotEmpty() || current.interruptedRun != null) && !studio.teamActive && !_uiState.value.isSendingPrompt) { uiText("Devam edilebilecek görev yok.") }
            setActiveProvider(ActiveProvider.TEAM)
            selectTab(IdeTab.CHAT)
            dispatchPromptNow(uiText("Bekleyen ekip görevini sürdür"), emptyList(), emptyList(), target,
                preserveDraft=true, resumeRoomId=current.id)
        }
    }

    fun bootstrapStandalone(silentWhenNotAuthed: Boolean = false) {
        if (bootstrapJob?.isActive == true && _uiState.value.startingEngine) return
        val handler = kotlinx.coroutines.CoroutineExceptionHandler { _, err ->
            _uiState.update { it.copy(startingEngine = false, acpAlive = runtime.isAcpProcessAlive(),
                errorMessage = if (silentWhenNotAuthed) null else uiText("Başlatma hatası: {0}. Motoru yeniden başlatabilirsiniz.", err.message)) }
        }
        bootstrapJob = viewModelScope.launch(handler) {
            _uiState.update { it.copy(startingEngine = true, errorMessage = null) }

            withContext(Dispatchers.IO) {
                controlServer.start()
                runtime.prepareSandbox()
            }

            val initialCtxStore = withContext(Dispatchers.IO) { runtime.readWorkspaceContextStore() }
            if (!silentWhenNotAuthed || runtime.hasSavedOAuthToken()) {
                AntigravityEngineService.start(
                    context = getApplication(),
                    status = uiText("Model Studio arka plan servisi aktif"),
                    holdWakeLock = initialCtxStore.wakeLockEnabled,
                )
            }

            // Extract embedded Termux bootstrap in background on ARM64 without blocking UI
            if (studio.nativeArm) {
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

            launch(Dispatchers.IO) {
                val diag = controlServer.dnsResolver.diagnose("oauth2.googleapis.com")
                _uiState.update { it.copy(networkStatus = diag) }
            }

            val priv = privilegeEngine.inspectPrivileges(
                probeRoot = privilegeEngine.shouldProbeRootAutomatically(),
                autoGrantIfPrivileged = false,
            )
            val cfg = withContext(Dispatchers.IO) { runtime.readConfig() }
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
            val hasToken = runtime.hasSavedOAuthToken()

            val defaultModelId = ctxStore.defaultModelId.ifBlank { cfg.settings.model }
            val defaultMode = when (ActiveProvider.fromId(ctxStore.defaultProviderId)) {
                ActiveProvider.CODEX -> ctxStore.codexSandboxMode
                ActiveProvider.CLAUDE -> ctxStore.claudePermissionMode
                ActiveProvider.OPENCODE -> ctxStore.openCodeMode
                else -> cfg.settings.agentMode
            }
            val shellMode = if (ctxStore.activeShellRuntime == ShellRuntimeMode.PROOT_UBUNTU.id && termuxManager.isUbuntuInstalled()) {
                ShellRuntimeMode.PROOT_UBUNTU
            } else {
                ShellRuntimeMode.TERMUX_BIONIC
            }
            val safeRemotePort = ctxStore.remoteControlPort.coerceIn(1024, 65500)
            val defaultProvider = ActiveProvider.fromId(ctxStore.defaultProviderId) ?: ActiveProvider.AGY
            val defaultEffort = ctxStore.defaultEffort
            val resolvedProvider = ActiveProvider.fromId(ctxStore.activeProviderId) ?: when {
                isProviderReady(defaultProvider) -> defaultProvider
                isProviderReady(ActiveProvider.CODEX) -> ActiveProvider.CODEX
                isProviderReady(ActiveProvider.CLAUDE) -> ActiveProvider.CLAUDE
                isProviderReady(ActiveProvider.OPENCODE) -> ActiveProvider.OPENCODE
                hasToken && studio.nativeArm -> ActiveProvider.AGY
                else -> ActiveProvider.TEAM
            }

            _uiState.update {
                it.copy(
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
                    previewUrl = normalizePreviewUrl(ctxStore.lastPreviewUrl),
                    selectedMode = cfg.settings.agentMode,
                    selectedModelId = it.selectedModelId.ifBlank { defaultModelId },
                    projects = proj,
                    projectSummaries = summaries,
                    activeWorkspace = activeWs,
                    openWorkspaces = initialOpenWs,
                    customizations = CustomizationsResponse(skills = skills, mcpServers = servers),
                    commands = cmds,
                    conversations = convs,
                    workspaceTree = tree,
                    authenticated = hasToken,
                    attachedExtraDirs = ctxStore.extraWorkspaceDirs[activeWs].orEmpty(),
                    remoteControl = if (remoteControlServer.isRunning) {
                        it.remoteControl
                    } else {
                        it.remoteControl.copy(
                            enabled = ctxStore.remoteControlEnabled,
                            port = safeRemotePort,
                            mode = ctxStore.remoteControlMode.ifBlank { "web" },
                            tunnelProvider = ctxStore.remoteTunnelProvider.ifBlank { "cloudflare" },
                        )
                    },
                    statusBanner = priv.autoGrantNote.ifBlank { it.statusBanner },
                )
            }
            captureActiveWorkspaceSnapshot()
            agentOfficeEngine.syncCoordinator(
                workspacePath = activeWs,
                modelLabel = activeProviderModelLabel(resolvedProvider),
                status = AgentDeskStatus.IDLE,
                activity = "",
                tokens = 0L,
            )

            // Start Remote Control Server ONLY if explicitly enabled by user (OFF by default!)
            if (ctxStore.remoteControlEnabled && !remoteControlServer.isRunning) {
                val rcMode = ctxStore.remoteControlMode.ifBlank { "web" }
                val rcProvider = ctxStore.remoteTunnelProvider.ifBlank { "cloudflare" }
                launch(Dispatchers.IO) {
                    val snap = remoteControlServer.start(
                        preferredPort = safeRemotePort,
                        bindLocalhostOnly = (rcMode == "web"),
                    )
                    if (snap.running && rcMode != "lan") {
                        webRemoteTunnelManager.start(
                            localPort = snap.port,
                            provider = rcProvider,
                            extraEnv = proxyEnvMap(),
                        )
                    }
                }
            }

            // Only start Antigravity ACP automatically if Google OAuth is already connected on ARM64
            if (silentWhenNotAuthed && (!hasToken || !studio.nativeArm || !runtime.isBinaryReady())) {
                _uiState.update {
                    it.copy(
                        startingEngine = false,
                        engineReady = runtime.isInitialized,
                        acpAlive = runtime.isAcpProcessAlive(),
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
                        errorMessage = if (silentWhenNotAuthed) null else uiText("Gömülü libagy.so ikilisi bulunamadı veya çalıştırılamıyor."),
                    )
                }
                return@launch
            }

            runCatching { runtime.ensureAcpStarted(viewModelScope) }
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
        googleAuthJob?.cancel()
        googleAuthJob = viewModelScope.launch {
            val holdWl = _uiState.value.wakeLockEnabled
            AntigravityEngineService.start(getApplication(), uiText("Google OAuth girişi bekleniyor..."), holdWakeLock = holdWl)
            _uiState.update {
                it.copy(
                    authenticating = true,
                    errorMessage = null,
                    statusBanner = uiText("Google OAuth bağlantısı hazırlanıyor..."),
                )
            }
            runCatching { runtime.authenticateGoogle(viewModelScope) }
                .onSuccess {
                    AntigravityEngineService.start(getApplication(), uiText("Model Studio motoru aktif"), holdWakeLock = _uiState.value.wakeLockEnabled)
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
                    if (!runtime.isInitialized && studio.nativeArm && runtime.isBinaryReady()) {
                        runCatching { runtime.ensureAcpStarted(viewModelScope) }
                            .onSuccess { _uiState.update { s -> s.copy(engineReady = true, acpAlive = true) } }
                    }
                    refreshModelsAndSession()
                }
                .onFailure { err ->
                    val netDiag = withContext(Dispatchers.IO) {
                        controlServer.dnsResolver.diagnose("oauth2.googleapis.com")
                    }
                    AntigravityEngineService.start(getApplication(), uiText("Gömülü Antigravity motoru hazır"), holdWakeLock = _uiState.value.wakeLockEnabled)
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
        viewModelScope.launch {
            officialRemoteManager.stop()
            runtime.logout()
            acpCatalog = emptyList()
            cliCatalog = emptyList()
            val wasAgy = _uiState.value.activeProvider == ActiveProvider.AGY
            if (wasAgy) {
                turns.clear()
                permissionQueue.clear()
                synchronized(snapshotLock) { workspaceSnapshots.clear() }
                clearBtwMessages()
            } else {
                synchronized(snapshotLock) {
                    workspaceSnapshots.keys.toList().forEach { ws ->
                        workspaceSnapshots[ws]?.let { snap ->
                            if (isAgyAcpSessionId(snap.sessionId)) {
                                workspaceSnapshots[ws] = snap.copy(sessionId = null)
                            }
                        }
                    }
                }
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
                    activeSessionId = if (isAgyAcpSessionId(s.activeSessionId)) null else s.activeSessionId,
                    activeSessionTitle = if (wasAgy) "" else s.activeSessionTitle,
                    messages = if (wasAgy) emptyList() else s.messages,
                    queuedPrompts = if (wasAgy) emptyList() else s.queuedPrompts,
                    pendingFiles = if (wasAgy) emptyList() else s.pendingFiles,
                    pendingPermission = if (wasAgy) null else s.pendingPermission,
                    pendingChatDeletion = if (wasAgy) null else s.pendingChatDeletion,
                    isSendingPrompt = if (wasAgy) false else s.isSendingPrompt,
                    busyWorkspaces = if (wasAgy) emptySet() else s.busyWorkspaces,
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

    fun refreshModelsAndSession() {
        viewModelScope.launch {
            val ws = _uiState.value.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath }

            // 1. Fetch models via embedded `libagy.so models` + live 5h/weekly quotas from CloudCode
            launch {
                val cliModels = runCatching { runtime.fetchModelsFromCli() }.getOrDefault(emptyList())
                if (!_uiState.value.authenticated) return@launch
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

            // 2. Start or resume active workspace's session with user's Default Agent (only if AGY ACP)
            if (_uiState.value.activeSessionId == null && _uiState.value.authenticated) {
                val lastWsSid = _uiState.value.workspaceContextStore.workspaceLastSession[ws]?.takeIf { isAgyAcpSessionId(it) }
                if (!lastWsSid.isNullOrBlank()) {
                    val history = withContext(Dispatchers.IO) { runtime.loadConversationHistory(lastWsSid) }
                    if (history.isNotEmpty()) {
                        _uiState.update { it.copy(activeSessionId = lastWsSid, messages = history) }
                    }
                    runCatching { runtime.resumeSession(viewModelScope, lastWsSid, ws) }
                        .onSuccess { sessionObj ->
                            applySessionMetadata(sessionObj, ws)
                            refreshLiveQuota()
                        }
                        .onFailure {
                            runCatching { runtime.newSession(viewModelScope, ws) }
                                .onSuccess { sessionObj ->
                                    applySessionMetadata(sessionObj, ws)
                                    sessionObj["sessionId"].asStringOrNull()?.let { applyDefaultAgentToSession(it) }
                                    refreshLiveQuota()
                                }
                        }
                } else {
                    runCatching { runtime.newSession(viewModelScope, ws) }
                        .onSuccess { sessionObj ->
                            applySessionMetadata(sessionObj, ws)
                            sessionObj["sessionId"].asStringOrNull()?.let { applyDefaultAgentToSession(it) }
                            refreshLiveQuota()
                        }
                }
            }
            refreshLocalState()
        }
    }

    fun refreshAllProviderQuotas() {
        refreshProviderQuota(ActiveProvider.OPENCODE)
        refreshProviderQuota(ActiveProvider.AGY)
        refreshProviderQuota(ActiveProvider.CODEX)
        refreshProviderQuota(ActiveProvider.CLAUDE)
    }

    fun refreshProviderQuota(provider: ActiveProvider) {
        when (provider) {
            ActiveProvider.AGY -> {
                if (_uiState.value.authenticated || runtime.hasSavedOAuthToken()) {
                    refreshLiveQuota()
                } else {
                    _uiState.update { s ->
                        s.copy(
                            providerQuotas = s.providerQuotas + (
                                ActiveProvider.AGY to ProviderQuotaState(
                                    provider = ActiveProvider.AGY,
                                    connected = false,
                                    connectionLabel = if (studio.nativeArm) uiText("Google hesabı bağlı değil") else uiText("ARM64 cihaz gerekli"),
                                    source = uiText("Bağlı değil"),
                                    updatedAtMs = System.currentTimeMillis(),
                                )
                            )
                        )
                    }
                }
            }
            ActiveProvider.CODEX -> {
                viewModelScope.launch {
                    if (!codexQuotaMutex.tryLock()) return@launch
                    try {
                        _uiState.update { s ->
                            val cur = s.providerQuotas[ActiveProvider.CODEX]
                                ?: ProviderQuotaState(provider = ActiveProvider.CODEX)
                            s.copy(providerQuotas = s.providerQuotas + (ActiveProvider.CODEX to cur.copy(refreshing = true)))
                        }
                        val prof = studio.data.profile(Agent.CODEX)
                        val qState = try {
                            studio.engines.liveCatalog.refreshCodexLiveQuota(prof)
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (e: Throwable) {
                            val prev = _uiState.value.providerQuotas[ActiveProvider.CODEX]
                                ?: ProviderQuotaState(provider = ActiveProvider.CODEX)
                            prev.copy(refreshing = false, error = com.antigravity.mobile.studio.clean(e.message.orEmpty()).take(160))
                        }
                        val snap = studio.engines.liveCatalog.currentCache()
                        val codexModelsNow = studio.engines.liveCatalog.codexModels(prof.api)
                        _uiState.update { s ->
                            s.copy(
                                codexModels = codexModelsNow,
                                codexModelsSource = snap.codexSource.ifBlank { s.codexModelsSource },
                                providerQuotas = s.providerQuotas + (ActiveProvider.CODEX to qState.copy(refreshing = false)),
                            )
                        }
                    } finally {
                        codexQuotaMutex.unlock()
                    }
                }
            }
            ActiveProvider.CLAUDE -> {
                viewModelScope.launch {
                    if (!claudeQuotaMutex.tryLock()) return@launch
                    try {
                        val prof = studio.data.profile(Agent.CLAUDE)
                        val qState = withContext(Dispatchers.IO) {
                            claudeQuotaClient.readStatus(prof)
                        }
                        _uiState.update { s ->
                            s.copy(
                                providerQuotas = s.providerQuotas + (ActiveProvider.CLAUDE to qState.copy(refreshing = false)),
                            )
                        }
                    } catch (ce: CancellationException) {
                        throw ce
                    } finally {
                        claudeQuotaMutex.unlock()
                    }
                }
            }
            ActiveProvider.OPENCODE -> {
                val p = studio.data.profile(Agent.OPENCODE)
                val quota = ProviderQuotaState(provider, connected=isProviderReady(provider),
                    connectionLabel=if (p.api) "API" else "CLI", source="OpenCode", updatedAtMs=System.currentTimeMillis())
                _uiState.update { it.copy(providerQuotas=it.providerQuotas + (provider to quota)) }
            }
            ActiveProvider.TEAM -> refreshAllProviderQuotas()
        }
    }

    fun refreshLiveQuota() {
        if (!_uiState.value.authenticated && !runtime.hasSavedOAuthToken()) return
        viewModelScope.launch {
            if (!quotaRefreshMutex.tryLock()) return@launch
            try {
                _uiState.update { s ->
                    val curAgy = s.providerQuotas[ActiveProvider.AGY]
                        ?: ProviderQuotaState(provider = ActiveProvider.AGY, connected = true)
                    s.copy(
                        isRefreshingQuota = true,
                        providerQuotas = s.providerQuotas + (ActiveProvider.AGY to curAgy.copy(refreshing = true)),
                    )
                }
                val response = try {
                    quotaClient.fetchLiveQuota(acpCatalog.ifEmpty { cliCatalog })
                } catch (ce: kotlinx.coroutines.CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    null
                }
                val catalog = acpCatalog.ifEmpty { cliCatalog }
                val live = if (response == null || catalog.isEmpty()) response
                    else response.copy(models = mergeModelsPreservingQuota(catalog, response.models))
                _uiState.update { s ->
                    if (live != null && s.authenticated) {
                        val chosenId = s.selectedModelId.ifBlank { live.models.firstOrNull()?.id.orEmpty() }
                        val chosenLabel = live.models.firstOrNull { it.id == chosenId }?.label
                            ?: s.selectedModelLabel
                        launch(Dispatchers.IO) {
                            runCatching {
                                runtime.writeOrchestratorPolicyRule(
                                    store = s.workspaceContextStore,
                                    tieredModels = live.tieredModels,
                                    activeMainModelLabel = chosenLabel,
                                    extraDirs = s.attachedExtraDirs,
                                )
                            }
                        }
                        val agyState = ProviderQuotaState(
                            provider = ActiveProvider.AGY,
                            connected = true,
                            connectionLabel = "Google Antigravity (ACP)",
                            account = live.user.email.ifBlank { live.user.name },
                            plan = live.user.planName,
                            groups = live.groups,
                            models = live.models,
                            source = uiText("Google CloudCode Canlı"),
                            updatedAtMs = live.lastUpdatedMs,
                            refreshing = false,
                        )
                        s.copy(
                            quota = live,
                            providerQuotas = s.providerQuotas + (ActiveProvider.AGY to agyState),
                            selectedModelId = chosenId,
                            selectedModelLabel = chosenLabel,
                            isRefreshingQuota = false,
                        )
                    } else {
                        val prevAgy = s.providerQuotas[ActiveProvider.AGY]
                            ?: ProviderQuotaState(provider = ActiveProvider.AGY, connected = s.authenticated)
                        s.copy(
                            isRefreshingQuota = false,
                            providerQuotas = s.providerQuotas + (ActiveProvider.AGY to prevAgy.copy(refreshing = false)),
                        )
                    }
                }
            } finally {
                quotaRefreshMutex.unlock()
            }
        }
    }

    fun claimBankedQuotaReset(resetId: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isRefreshingQuota = true, errorMessage = null) }
            val ok = quotaClient.claimBankedReset(resetId)
            if (ok) {
                _uiState.update { it.copy(statusBanner = uiText("Yedek kota sıfırlaması uygulandı!")) }
                refreshLiveQuota()
            } else {
                _uiState.update {
                    it.copy(
                        isRefreshingQuota = false,
                        errorMessage = uiText("Yedek kota sıfırlaması şu an kullanılamıyor."),
                    )
                }
            }
        }
    }

    private fun mergeModelsPreservingQuota(
        fresh: List<ModelQuotaItem>,
        previous: List<ModelQuotaItem>,
    ): List<ModelQuotaItem> {
        val prevById = previous.associateBy { it.id }
        val prevByLabel = previous.associateBy { it.label }
        return fresh.map { m ->
            val old = prevById[m.id] ?: prevByLabel[m.label]
            m.copy(
                remainingFraction = m.remainingFraction ?: old?.remainingFraction,
                resetTime = m.resetTime ?: old?.resetTime,
                shortTermFraction = m.shortTermFraction ?: old?.shortTermFraction,
                shortTermResetTime = m.shortTermResetTime ?: old?.shortTermResetTime,
                weeklyFraction = m.weeklyFraction ?: old?.weeklyFraction,
                weeklyResetTime = m.weeklyResetTime ?: old?.weeklyResetTime,
                family = m.family.ifBlank { old?.family.orEmpty() },
                availabilityState = m.availabilityState.ifBlank { old?.availabilityState.orEmpty() },
                availabilityExplanation = m.availabilityExplanation.ifBlank { old?.availabilityExplanation.orEmpty() },
                tagTitle = m.tagTitle.ifBlank { old?.tagTitle.orEmpty() },
                tagDescription = m.tagDescription.ifBlank { old?.tagDescription.orEmpty() },
            )
        }
    }

    private suspend fun applyDefaultAgentToSession(sessionId: String) {
        val state = _uiState.value
        val defModel = if (state.defaultProvider == ActiveProvider.AGY) state.defaultModelId else state.config.settings.model
        val defMode = state.config.settings.agentMode
        if (defModel.isNotBlank()) {
            runCatching { runtime.setModel(viewModelScope, sessionId, defModel) }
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
        val result = applyAgyMode(before,mode) { runtime.setMode(viewModelScope,sid,it) }
        val effective = result.state.current
        _uiState.update { ui ->
            val active = ui.activeSessionId == sid
            ui.copy(
                agySessionModes = ui.agySessionModes + (sid to result.state),
                selectedMode = if (active) effective ?: ui.selectedMode else ui.selectedMode,
                statusBanner = if (active) result.warning ?: ui.statusBanner else ui.statusBanner,
            )
        }
        if (effective != null) synchronized(snapshotLock) {
            workspaceSnapshots.entries.filter { it.value.sessionId == sid }.forEach {
                it.setValue(it.value.copy(mode=effective))
            }
        }
        return result.warning == null
    }

    private fun applySessionMetadata(sessionObj: JsonObject, workspaceForSession: String? = null) {
        val sid = sessionObj["sessionId"].asStringOrNull()
        val modelsObj = sessionObj["models"] as? JsonObject
        val currentModelId = modelsObj?.get("currentModelId").asStringOrNull()
        val availModels = (modelsObj?.get("availableModels") as? JsonArray)?.mapNotNull { el ->
            val m = el as? JsonObject ?: return@mapNotNull null
            val id = m["modelId"].asStringOrNull() ?: m["id"].asStringOrNull() ?: return@mapNotNull null
            val name = m["name"].asStringOrNull() ?: id
            val desc = m["description"].asStringOrNull() ?: ""
            ModelQuotaItem(id = id, label = name, tagDescription = desc)
        }.orEmpty()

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
            updateWorkspaceSnapshot(wsToBind) { snap ->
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

    fun refreshLocalState(force: Boolean = true) {
        val now = System.currentTimeMillis()
        if (!force && now - lastLocalRefreshMs < 2500L) return
        lastLocalRefreshMs = now
        viewModelScope.launch {
            val priv = privilegeEngine.inspectPrivileges(probeRoot = false)
            val ws = _uiState.value.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath }
            val cfg = withContext(Dispatchers.IO) { runtime.readConfig() }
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
                if (it.activeWorkspace != ws) return@update it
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

    private fun handleAcpNotification(params: JsonObject) {
        val evSid = params["sessionId"].asStringOrNull()
        val update = (params["update"] as? JsonObject) ?: params
        val updateType = update["sessionUpdate"].asStringOrNull().orEmpty()

        // Route isolated /btw side-question notifications strictly to the btw sheet
        if (!evSid.isNullOrBlank() && evSid == btwSessionId) {
            val contentObj = update["content"] as? JsonObject
            val chunk = contentObj?.get("text").asStringOrNull()
                ?: update["text"].asStringOrNull()
                ?: return
            if (updateType == "agent_message_chunk" || updateType == "agent_message") {
                _uiState.update { s ->
                    val list = s.btwMessages.toMutableList()
                    val last = list.lastOrNull()
                    if (last != null && last.role == "assistant" && last.isStreaming) {
                        val nextText = last.text + chunk
                        list[list.lastIndex] = last.copy(text = nextText)
                        s.copy(btwMessages = list, lastBtwAnswer = nextText)
                    } else {
                        val nextMsg = ChatMessage(
                            id = UUID.randomUUID().toString(),
                            role = "assistant",
                            text = chunk,
                            isStreaming = true,
                        )
                        s.copy(btwMessages = list + nextMsg, lastBtwAnswer = chunk)
                    }
                }
            }
            return
        }

        val targetWs = resolveWorkspaceForSession(evSid) ?: return
        val now = System.currentTimeMillis()

        _uiState.update { if (!it.acpAlive) it.copy(acpAlive = true) else it }

        when {
            // 1. Thinking / Reasoning chunks -> kept collapsed in "Düşünüyor..." pill!
            updateType == "agent_thought_chunk" || updateType.contains("thought", ignoreCase = true) -> {
                val contentObj = update["content"] as? JsonObject
                val chunk = contentObj?.get("text").asStringOrNull()
                    ?: update["text"].asStringOrNull()
                    ?: return
                appendThinkingChunk(targetWs, chunk, now)
            }

            // 2. Main Assistant response chunks -> streamed into clean Markdown reply (plus image/resource blocks)
            updateType == "agent_message_chunk" || updateType == "agent_message" -> {
                val contentObj = update["content"] as? JsonObject
                val contentType = contentObj?.get("type").asStringOrNull().orEmpty()
                when (contentType) {
                    "image" -> {
                        val b64 = contentObj?.get("data").asStringOrNull().orEmpty()
                        val mime = contentObj?.get("mimeType").asStringOrNull() ?: "image/png"
                        if (b64.isNotBlank()) {
                            val bytes = runCatching { Base64.getDecoder().decode(b64) }.getOrNull()
                            if (bytes != null && bytes.isNotEmpty()) {
                                val ext = if (mime.contains("jpeg") || mime.contains("jpg")) "jpg" else "png"
                                val img = AttachedImage(
                                    id = UUID.randomUUID().toString(),
                                    displayName = "agent_image_${System.currentTimeMillis()}.$ext",
                                    mimeType = mime,
                                    base64Data = b64,
                                    previewBytes = bytes,
                                )
                                appendAssistantImage(targetWs, img, now)
                            }
                        }
                    }
                    "resource_link", "resource" -> {
                        val uri = contentObj?.get("uri").asStringOrNull()
                            ?: (contentObj?.get("resource") as? JsonObject)?.get("uri").asStringOrNull()
                        val name = contentObj?.get("name").asStringOrNull()
                            ?: uri?.substringAfterLast('/')
                            ?: "dosya"
                        if (!uri.isNullOrBlank()) {
                            appendAssistantChunk(targetWs, "\n[$name]($uri)\n", now)
                        }
                    }
                    else -> {
                        val chunk = contentObj?.get("text").asStringOrNull()
                            ?: update["text"].asStringOrNull()
                            ?: return
                        appendAssistantChunk(targetWs, chunk, now)
                    }
                }
            }

            // 3. Tool calls & updates -> compact collapsible pills inside the assistant turn
            updateType == "tool_call" || updateType == "tool_call_update" -> {
                upsertToolActivity(targetWs, update, now)
            }

            // 4. Context window & turn token usage updates
            updateType == "usage_update" -> {
                val used = update["used"].asLongOrNull()
                val size = update["size"].asLongOrNull()
                val usageObj = update["usage"] as? JsonObject
                val inTok = usageObj?.get("inputTokens").asLongOrNull()
                    ?: update["inputTokens"].asLongOrNull()
                    ?: update["promptTokens"].asLongOrNull()
                val outTok = usageObj?.get("outputTokens").asLongOrNull()
                    ?: update["outputTokens"].asLongOrNull()
                    ?: update["completionTokens"].asLongOrNull()
                val totTok = usageObj?.get("totalTokens").asLongOrNull()
                    ?: update["totalTokens"].asLongOrNull()
                    ?: if (inTok != null || outTok != null) (inTok ?: 0L) + (outTok ?: 0L) else null

                if (used != null || size != null || totTok != null) {
                    updateWorkspaceSnapshot(targetWs) { s ->
                        val prevUsed = s.contextUsedTokens
                        val newUsed = used ?: s.contextUsedTokens
                        val delta = if (totTok != null && totTok > 0L) totTok else (newUsed - prevUsed).coerceAtLeast(0L)
                        val updatedMsgs = if (delta > 0L && s.messages.lastOrNull()?.role == "assistant") {
                            val list = s.messages.toMutableList()
                            val last = list.last()
                            list[list.lastIndex] = last.copy(
                                inputTokens = inTok ?: last.inputTokens,
                                outputTokens = outTok ?: last.outputTokens,
                                totalTokens = if (totTok != null && totTok > 0L) totTok else (last.totalTokens + delta),
                            )
                            list
                        } else {
                            s.messages
                        }
                        s.copy(
                            lastAgentActivityMs = now,
                            contextUsedTokens = newUsed,
                            contextWindowTokens = size ?: s.contextWindowTokens,
                            sessionTotalTokens = maxOf(s.sessionTotalTokens + if (totTok == null) delta else 0L, newUsed, totTok ?: 0L),
                            messages = updatedMsgs,
                        )
                    }
                    val snapAfter = synchronized(snapshotLock) { workspaceSnapshots[targetWs] }
                    if (snapAfter != null) {
                        agentOfficeEngine.syncCoordinator(
                            workspacePath = targetWs,
                            modelLabel = _uiState.value.selectedModelLabel,
                            status = if (snapAfter.isSendingPrompt) AgentDeskStatus.WORKING else AgentDeskStatus.IDLE,
                            activity = snapAfter.currentActivityLabel.ifBlank { uiText("Yanıt yazıyor...") },
                            tokens = snapAfter.sessionTotalTokens,
                        )
                    }
                }
            }

            // 5. Live conversation title
            updateType == "session_info_update" -> {
                val title = update["title"].asStringOrNull()
                if (!title.isNullOrBlank()) {
                    updateWorkspaceSnapshot(targetWs) { s ->
                        s.copy(sessionTitle = title, lastAgentActivityMs = now)
                    }
                }
            }

            // 6. Mode sync
            updateType == "current_mode_update" -> {
                val modeId = update["currentModeId"].asStringOrNull()
                    ?: update["modeId"].asStringOrNull()
                if (!modeId.isNullOrBlank()) {
                    updateWorkspaceSnapshot(targetWs) { it.copy(lastAgentActivityMs = now, mode = modeId) }
                    _uiState.update { ui ->
                        val sid = evSid ?: ui.activeSessionId ?: return@update ui
                        val prior = ui.agySessionModes[sid] ?: AgySessionModes()
                        ui.copy(
                            selectedMode = if (ui.activeSessionId == sid) modeId else ui.selectedMode,
                            agySessionModes = ui.agySessionModes + (sid to prior.copy(current=modeId,rejected=prior.rejected-modeId)),
                        )
                    }
                }
            }

            else -> {
                updateWorkspaceSnapshot(targetWs) { it.copy(lastAgentActivityMs = now) }
            }
        }
    }

    private fun appendThinkingChunk(workspacePath: String, chunk: String, now: Long) {
        updateWorkspaceSnapshot(workspacePath) { snap ->
            val list = snap.messages.toMutableList()
            val last = list.lastOrNull()
            if (last != null && last.role == "assistant") {
                val startMs = if (last.thinkingStartedAtMs > 0L) last.thinkingStartedAtMs else now
                list[list.lastIndex] = last.copy(
                    thinkingText = last.thinkingText + chunk,
                    isThinkingActive = true,
                    isStreaming = true,
                    thinkingStartedAtMs = startMs,
                    thinkingDurationMs = (now - startMs).coerceAtLeast(100L),
                )
            } else {
                list.add(
                    ChatMessage(
                        id = UUID.randomUUID().toString(),
                        role = "assistant",
                        thinkingText = chunk,
                        isThinkingActive = true,
                        isStreaming = true,
                        thinkingStartedAtMs = now,
                        thinkingDurationMs = 100L,
                    )
                )
            }
            snap.copy(
                messages = list,
                lastAgentActivityMs = now,
                currentActivityLabel = uiText("Düşünüyor..."),
            )
        }
        val tokens = synchronized(snapshotLock) { workspaceSnapshots[workspacePath]?.sessionTotalTokens ?: 0L }
        agentOfficeEngine.syncCoordinator(
            workspacePath = workspacePath,
            modelLabel = _uiState.value.selectedModelLabel,
            status = AgentDeskStatus.WORKING,
            activity = uiText("Düşünüyor..."),
            tokens = tokens,
        )
    }

    private fun appendAssistantChunk(workspacePath: String, chunk: String, now: Long) {
        updateWorkspaceSnapshot(workspacePath) { snap ->
            val list = snap.messages.toMutableList()
            val last = list.lastOrNull()
            if (last != null && last.role == "assistant") {
                val finalThinkMs = if (last.isThinkingActive && last.thinkingStartedAtMs > 0L) {
                    (now - last.thinkingStartedAtMs).coerceAtLeast(last.thinkingDurationMs)
                } else {
                    last.thinkingDurationMs
                }
                list[list.lastIndex] = last.copy(
                    text = last.text + chunk,
                    isThinkingActive = false,
                    isStreaming = true,
                    thinkingDurationMs = finalThinkMs,
                )
            } else {
                list.add(
                    ChatMessage(
                        id = UUID.randomUUID().toString(),
                        role = "assistant",
                        text = chunk,
                        isThinkingActive = false,
                        isStreaming = true,
                    )
                )
            }
            snap.copy(
                messages = list,
                lastAgentActivityMs = now,
                currentActivityLabel = uiText("Yanıt yazıyor..."),
            )
        }
        val tokens = synchronized(snapshotLock) { workspaceSnapshots[workspacePath]?.sessionTotalTokens ?: 0L }
        agentOfficeEngine.syncCoordinator(
            workspacePath = workspacePath,
            modelLabel = _uiState.value.selectedModelLabel,
            status = AgentDeskStatus.WORKING,
            activity = uiText("Yanıt yazıyor..."),
            tokens = tokens,
        )
    }

    private fun appendAssistantImage(workspacePath: String, image: AttachedImage, now: Long) {
        updateWorkspaceSnapshot(workspacePath) { snap ->
            val list = snap.messages.toMutableList()
            val last = list.lastOrNull()
            if (last != null && last.role == "assistant") {
                list[list.lastIndex] = last.copy(
                    images = last.images + image,
                    isThinkingActive = false,
                    isStreaming = true,
                )
            } else {
                list.add(
                    ChatMessage(
                        id = UUID.randomUUID().toString(),
                        role = "assistant",
                        images = listOf(image),
                        isThinkingActive = false,
                        isStreaming = true,
                    )
                )
            }
            snap.copy(
                messages = list,
                lastAgentActivityMs = now,
                currentActivityLabel = uiText("Görsel paylaşıldı..."),
            )
        }
    }

    private fun upsertToolActivity(workspacePath: String, update: JsonObject, now: Long) {
        val callId = update["toolCallId"].asStringOrNull()
            ?: update["id"].asStringOrNull()
            ?: UUID.randomUUID().toString()
        val rawTitle = update["title"].asStringOrNull()
            ?: update["name"].asStringOrNull()
            ?: update["kind"].asStringOrNull()
            ?: ""
        val rawToolName = update["name"].asStringOrNull()
            ?: update["toolName"].asStringOrNull()
            ?: update["kind"].asStringOrNull()
            ?: rawTitle
        val rawInputIncoming = update["rawInput"] as? JsonObject
        val metaKey = "$workspacePath:$callId"
        val cachedMeta = toolMetaByCallId[metaKey]
        val toolName = rawToolName.ifBlank { cachedMeta?.first.orEmpty() }
        val rawInputObj = rawInputIncoming ?: cachedMeta?.second
        if (toolName.isNotBlank() || rawInputObj != null) {
            if (toolMetaByCallId.size > 256) toolMetaByCallId.clear()
            toolMetaByCallId[metaKey] = toolName to rawInputObj
        }
        val rawStatus = update["status"].asStringOrNull()?.lowercase().orEmpty()
        val normalizedStatus = when {
            rawStatus.contains("complete") || rawStatus.contains("done") || rawStatus == "ok" -> "completed"
            rawStatus.contains("fail") || rawStatus.contains("error") || rawStatus.contains("cancel") -> "failed"
            rawStatus.isNotBlank() -> "running"
            else -> ""
        }
        val detail = formatToolDetail(update)
        var resolvedTitleForOffice = rawTitle.ifBlank { uiText("Araç Çalıştırılıyor") }

        updateWorkspaceSnapshot(workspacePath) { snap ->
            val list = snap.messages.toMutableList()
            val last = list.lastOrNull()
            val targetIdx: Int
            val baseMsg: ChatMessage
            if (last != null && last.role == "assistant") {
                targetIdx = list.lastIndex
                baseMsg = last
            } else {
                baseMsg = ChatMessage(
                    id = UUID.randomUUID().toString(),
                    role = "assistant",
                    isStreaming = true,
                )
                list.add(baseMsg)
                targetIdx = list.lastIndex
            }

            val tools = baseMsg.tools.toMutableList()
            val existingIdx = tools.indexOfFirst { it.id == callId }
            val resolvedTitle: String
            if (existingIdx >= 0) {
                val prev = tools[existingIdx]
                resolvedTitle = rawTitle.ifBlank { prev.title }
                tools[existingIdx] = prev.copy(
                    title = resolvedTitle,
                    status = normalizedStatus.ifBlank { prev.status },
                    detail = detail.ifBlank { prev.detail },
                )
            } else {
                resolvedTitle = rawTitle.ifBlank { uiText("Araç Çalıştırılıyor") }
                tools.add(
                    ToolActivityItem(
                        id = callId,
                        title = resolvedTitle,
                        status = normalizedStatus.ifBlank { "running" },
                        detail = detail,
                    )
                )
            }
            resolvedTitleForOffice = resolvedTitle

            list[targetIdx] = baseMsg.copy(
                tools = tools,
                isThinkingActive = false,
                isStreaming = true,
            )
            snap.copy(
                messages = list,
                lastAgentActivityMs = now,
                currentActivityLabel = uiText("Araç: {0}", resolvedTitle.take(36)),
            )
        }

        val modelLabel = _uiState.value.selectedModelLabel
        val tokens = synchronized(snapshotLock) { workspaceSnapshots[workspacePath]?.sessionTotalTokens ?: 0L }
        agentOfficeEngine.syncCoordinator(
            workspacePath = workspacePath,
            modelLabel = modelLabel,
            status = AgentDeskStatus.WORKING,
            activity = uiText("Araç: {0}", resolvedTitleForOffice.take(40)),
            tokens = tokens,
        )
        agentOfficeEngine.onToolActivity(
            workspacePath = workspacePath,
            toolName = toolName,
            callId = callId,
            rawInput = rawInputObj,
            title = resolvedTitleForOffice,
            status = normalizedStatus.ifBlank { "running" },
            detail = detail,
            defaultModelLabel = modelLabel,
            tieredModels = _uiState.value.quota.tieredModels,
            allModels = _uiState.value.quota.models,
        )
    }

    private fun formatToolDetail(update: JsonObject): String {
        val parts = mutableListOf<String>()
        val rawInput = update["rawInput"]
        if (rawInput is JsonObject) {
            rawInput["CommandLine"].asStringOrNull()?.let { parts.add("$ $it") }
            rawInput["command"].asStringOrNull()?.let { parts.add("$ $it") }
            rawInput["Path"].asStringOrNull()?.let { parts.add(uiText("Dosya: {0}", it)) }
            rawInput["path"].asStringOrNull()?.let { parts.add(uiText("Dosya: {0}", it)) }
            rawInput["query"].asStringOrNull()?.let { parts.add(uiText("Arama: {0}", it)) }
        }
        val contentArr = update["content"] as? JsonArray
        contentArr?.forEach { item ->
            val obj = item as? JsonObject ?: return@forEach
            val inner = (obj["content"] as? JsonObject)?.get("text").asStringOrNull()
                ?: obj["text"].asStringOrNull()
            if (!inner.isNullOrBlank()) {
                parts.add(inner.take(1200))
            }
        }
        val rawOut = update["rawOutput"]
        if (rawOut is JsonPrimitive && rawOut.isString && rawOut.content.isNotBlank()) {
            parts.add(rawOut.content.take(1200))
        }
        return parts.joinToString("\n").trim()
    }

    private fun finishAssistantTurnForWorkspace(
        workspacePath: String,
        clearSending: Boolean = false,
        cancelled: Boolean = false,
    ) {
        if (workspacePath.isBlank()) return
        val now = System.currentTimeMillis()
        if (clearSending) {
            val sid = synchronized(snapshotLock) { workspaceSnapshots[workspacePath]?.sessionId }
            if (sid != null) {
                permissionQueue.filter { it.sessionId == sid }.forEach { runtime.respondPermission(it.requestId, null, true) }
                showNextPermission()
            }
        }
        updateWorkspaceSnapshot(workspacePath) { snap ->
            val list = snap.messages.toMutableList()
            val last = list.lastOrNull()
            if (last != null && last.role == "assistant") {
                val thinkDur = if (last.isThinkingActive && last.thinkingStartedAtMs > 0L) {
                    (now - last.thinkingStartedAtMs).coerceAtLeast(last.thinkingDurationMs)
                } else {
                    last.thinkingDurationMs
                }
                val settledTools = last.tools.map { t ->
                    if (t.status == "running") t.copy(status = if (cancelled) "cancelled" else "completed") else t
                }
                list[list.lastIndex] = last.copy(
                    isThinkingActive = false,
                    isStreaming = false,
                    thinkingDurationMs = thinkDur,
                    tools = settledTools,
                )
            }
            snap.copy(
                messages = list,
                isSendingPrompt = if (clearSending) false else snap.isSendingPrompt,
                currentActivityLabel = if (clearSending) "" else snap.currentActivityLabel,
            )
        }
        if (clearSending) {
            turns.end(workspacePath)
            agentOfficeEngine.onTurnFinished(workspacePath, cancelled = cancelled)
        }
    }

    private fun finishActiveAssistantTurn() {
        val activeWs = _uiState.value.activeWorkspace
        if (activeWs.isNotBlank()) {
            finishAssistantTurnForWorkspace(activeWs, clearSending = false)
            return
        }
        val now = System.currentTimeMillis()
        _uiState.update { state ->
            val list = state.messages.toMutableList()
            val last = list.lastOrNull()
            if (last != null && last.role == "assistant") {
                val thinkDur = if (last.isThinkingActive && last.thinkingStartedAtMs > 0L) {
                    (now - last.thinkingStartedAtMs).coerceAtLeast(last.thinkingDurationMs)
                } else {
                    last.thinkingDurationMs
                }
                val settledTools = last.tools.map { t ->
                    if (t.status == "running") t.copy(status = "completed") else t
                }
                list[list.lastIndex] = last.copy(
                    isThinkingActive = false,
                    isStreaming = false,
                    thinkingDurationMs = thinkDur,
                    tools = settledTools,
                )
            }
            state.copy(messages = list)
        }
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

    // --- Image Attachments ---
    private fun decodeAttachment(cr: android.content.ContentResolver, uri: Uri): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
        opts.inSampleSize = imageSampleSize(opts.outWidth, opts.outHeight)
        opts.inJustDecodeBounds = false
        return cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
    }

    fun attachImageUris(uris: List<Uri>) {
        val ws = _uiState.value.activeWorkspace
        if (uris.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val cr = getApplication<Application>().contentResolver
            val decoded = mutableListOf<AttachedImage>()
            val slots = (4 - _uiState.value.pendingImages.size).coerceAtLeast(0)
            for (uri in uris.take(slots)) {
                runCatching {
                    val displayName = queryDisplayName(cr, uri) ?: "gorsel.jpg"
                    val bmp = decodeAttachment(cr, uri) ?: return@runCatching
                    val scaled = scaleBitmapDown(bmp, maxDim = 1536)
                    val baos = ByteArrayOutputStream()
                    scaled.compress(Bitmap.CompressFormat.JPEG, 85, baos)
                    val jpegBytes = baos.toByteArray()
                    if (scaled !== bmp) scaled.recycle()
                    bmp.recycle()
                    decoded.add(
                        AttachedImage(
                            id = UUID.randomUUID().toString(),
                            displayName = displayName,
                            mimeType = "image/jpeg",
                            base64Data = Base64.getEncoder().encodeToString(jpegBytes),
                            previewBytes = jpegBytes,
                        )
                    )
                }
            }
            if (decoded.size < uris.size) _uiState.update {
                it.copy(errorMessage = uiText("{0} görsel eklenemedi. Mesaj başına 4 görsel desteklenir.", uris.size-decoded.size))
            }
            if (decoded.isNotEmpty()) {
                withContext(Dispatchers.Main) {
                    updateWorkspaceSnapshot(ws) { it.copy(pendingImages = (it.pendingImages + decoded).take(4)) }
                }
            }
        }
    }

    fun removePendingImage(id: String) {
        _uiState.update { s ->
            s.copy(pendingImages = s.pendingImages.filterNot { it.id == id })
        }
    }

    // --- Universal All-File Attachments ---
    internal fun attachmentLimit(): Int? = when (_uiState.value.activeProvider) {
        ActiveProvider.OPENCODE -> if (studio.data.profile(Agent.OPENCODE).api) com.antigravity.mobile.studio.API_TEXT_BYTES else null
        ActiveProvider.TEAM -> com.antigravity.mobile.studio.TEAM_TEXT_BYTES
        ActiveProvider.CODEX -> if (studio.data.profile(Agent.CODEX).api) com.antigravity.mobile.studio.API_TEXT_BYTES else null
        ActiveProvider.CLAUDE -> if (studio.data.profile(Agent.CLAUDE).api) com.antigravity.mobile.studio.API_TEXT_BYTES else null
        else -> null
    }

    fun attachFileUris(uris: List<Uri>) {
        val ws = _uiState.value.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath }
        if (uris.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val cr = getApplication<Application>().contentResolver
            val destDir = File(ws, ".antigravity_attachments").takeIf { it.mkdirs() || it.isDirectory }
                ?: runtime.attachmentsDir.apply { mkdirs() }

            val addedImages = mutableListOf<AttachedImage>()
            val addedFiles = mutableListOf<AttachedFile>()

            val initial = _uiState.value
            val failures = mutableListOf<String>()
            for (uri in uris) {
                runCatching {
                    val rawName = queryDisplayName(cr, uri) ?: "dosya_${System.currentTimeMillis()}"
                    val safeName = rawName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                    val mime = cr.getType(uri) ?: "application/octet-stream"

                    if (mime.startsWith("image/")) {
                        require(initial.pendingImages.size + addedImages.size < 4) { uiText("En fazla 4 görsel eklenebilir.") }
                        val bmp = decodeAttachment(cr, uri)
                        if (bmp != null) {
                            val scaled = scaleBitmapDown(bmp, maxDim = 1536)
                            val baos = ByteArrayOutputStream()
                            scaled.compress(Bitmap.CompressFormat.JPEG, 85, baos)
                            val jpegBytes = baos.toByteArray()
                            if (scaled !== bmp) scaled.recycle()
                            bmp.recycle()
                            addedImages.add(
                                AttachedImage(
                                    id = UUID.randomUUID().toString(),
                                    displayName = rawName,
                                    mimeType = "image/jpeg",
                                    base64Data = Base64.getEncoder().encodeToString(jpegBytes),
                                    previewBytes = jpegBytes,
                                )
                            )
                            return@runCatching
                        }
                    }

                    require(initial.pendingFiles.size + addedFiles.size < 8) { uiText("Tek mesajda en fazla 8 dosya eklenebilir.") }
                    val targetFile = File(destDir, "${UUID.randomUUID()}_$safeName")
                    val totalBytes = cr.openInputStream(uri)?.use { input ->
                        targetFile.outputStream().use { out -> com.antigravity.mobile.studio.copyLocalAttachment(input,out) }
                    } ?: error(uiText("Seçilen dosya okunamadı."))
                    addedFiles.add(
                        AttachedFile(
                            id = UUID.randomUUID().toString(),
                            displayName = rawName,
                            mimeType = mime,
                            localPath = targetFile.absolutePath,
                            sizeBytes = totalBytes,
                            isImage = false,
                        )
                    )
                }.onFailure { failures.add(it.message ?: uiText("Dosya yüklenemedi.")) }
            }
            if (failures.isNotEmpty()) _uiState.update {
                it.copy(errorMessage = uiText("{0} ek alınamadı. {1}", failures.size, failures.first()))
            }
            if (addedImages.isNotEmpty() || addedFiles.isNotEmpty()) {
                withContext(Dispatchers.Main) {
                    updateWorkspaceSnapshot(ws) { s ->
                        s.copy(
                            pendingImages = (s.pendingImages + addedImages).take(4),
                            pendingFiles = (s.pendingFiles + addedFiles).take(8),
                        )
                    }
                }
            }
        }
    }

    fun removePendingFile(id: String) {
        _uiState.update { s ->
            s.copy(pendingFiles = s.pendingFiles.filterNot { it.id == id })
        }
    }

    private fun queryDisplayName(cr: android.content.ContentResolver, uri: Uri): String? {
        return runCatching {
            cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
    }

    private fun scaleBitmapDown(src: Bitmap, maxDim: Int): Bitmap {
        val w = src.width
        val h = src.height
        val longest = maxOf(w, h)
        if (longest <= maxDim) return src
        val ratio = maxDim.toFloat() / longest.toFloat()
        return Bitmap.createScaledBitmap(
            src,
            (w * ratio).toInt().coerceAtLeast(1),
            (h * ratio).toInt().coerceAtLeast(1),
            true,
        )
    }

    // --- Chat & Slash Commands ---
    fun executeSlashCommand(cmd: SlashCommandItem, extraArgs: String = "") {
        val args = extraArgs.trim()
        when (cmd.uiAction) {
            "switch_provider" -> {
                when (cmd.command.lowercase()) {
                    "/opencode" -> {
                        setActiveProvider(ActiveProvider.OPENCODE)
                        if (args.isNotBlank()) sendPrompt(args)
                    }
                    "/codex" -> {
                        setActiveProvider(ActiveProvider.CODEX)
                        if (args.isNotBlank()) sendPrompt(args)
                    }
                    "/claude" -> {
                        setActiveProvider(ActiveProvider.CLAUDE)
                        if (args.isNotBlank()) sendPrompt(args)
                    }
                    "/agy" -> {
                        setActiveProvider(ActiveProvider.AGY)
                        if (args.isNotBlank()) sendPrompt(args)
                    }
                    "/team" -> {
                        setActiveProvider(ActiveProvider.TEAM)
                        if (args.isNotBlank()) sendPrompt(args)
                        else _uiState.update { it.copy(activeTab = IdeTab.QUOTA, agentsSubTab = 1) }
                    }
                }
            }
            "open_provider_cli" -> {
                val targetAgent = if (cmd.command == "/opencode-cli" ||
                    (_uiState.value.activeProvider == ActiveProvider.TEAM && studio.room.leader == Agent.OPENCODE))
                    Agent.OPENCODE else when (_uiState.value.activeProvider) {
                    ActiveProvider.OPENCODE -> Agent.OPENCODE
                    ActiveProvider.CLAUDE -> Agent.CLAUDE
                    ActiveProvider.CODEX -> Agent.CODEX
                    else -> if (studio.engines.packages.ready(Agent.CODEX)) Agent.CODEX else Agent.CLAUDE
                }
                if (!studio.nativeArm) {
                    _uiState.update { it.copy(errorMessage = uiText("Etkileşimli yerel CLI için ARM64 Android cihaz gerekli.")) }
                } else if (!studio.engines.packages.ready(targetAgent)) {
                    _uiState.update {
                        it.copy(
                            activeTab = IdeTab.QUOTA,
                            agentsSubTab = 0,
                            statusBanner = uiText("{0} CLI henüz kurulu değil. Ajanlar sekmesinden kurabilirsiniz.", targetAgent.title),
                        )
                    }
                } else {
                    if (targetAgent == Agent.OPENCODE) {
                        val model = studio.data.profile(targetAgent).model.ifBlank { com.antigravity.mobile.studio.OPEN_CODE_DEFAULT }
                        openProviderCliTerminal(targetAgent, com.antigravity.mobile.studio.openCodeArgs(
                            model, _uiState.value.workspaceContextStore.openCodeMode, null, interactive = true))
                    } else openProviderCliTerminal(targetAgent, emptyList())
                }
            }
            "open_models" -> {
                val activeProv = _uiState.value.activeProvider
                if (args.isNotBlank()) {
                    val tokens = args.split(Regex("\\s+"), limit = 2)
                    val firstToken = tokens.firstOrNull().orEmpty()
                    val trailingPrompt = tokens.getOrNull(1)?.trim().orEmpty()
                    when (activeProv) {
                        ActiveProvider.OPENCODE -> {
                            if (!com.antigravity.mobile.studio.validOpenCodeModel(firstToken)) {
                                _uiState.update { it.copy(errorMessage=uiText("Geçersiz model kimliği")) }
                                return
                            }
                            setOpenCodeConfig(model=firstToken,effort="")
                            if (studio.data.profile(Agent.OPENCODE).model == firstToken && trailingPrompt.isNotBlank())
                                sendPrompt(trailingPrompt)
                            return
                        }
                        ActiveProvider.CODEX -> {
                            val list = _uiState.value.codexModels
                            val matched = list.firstOrNull {
                                it.id.equals(args, ignoreCase = true) ||
                                    it.label.equals(args, ignoreCase = true) ||
                                    it.id.contains(args, ignoreCase = true) ||
                                    it.label.contains(args, ignoreCase = true)
                            } ?: if (trailingPrompt.isNotBlank()) {
                                list.firstOrNull {
                                    it.id.equals(firstToken, ignoreCase = true) ||
                                        it.label.equals(firstToken, ignoreCase = true) ||
                                        it.id.contains(firstToken, ignoreCase = true)
                                }
                            } else null
                            val chosenId = matched?.id ?: firstToken
                            setCodexConfig(model = chosenId)
                            if (matched != null && trailingPrompt.isNotBlank() && !matched.id.equals(args, ignoreCase = true)) {
                                sendPrompt(trailingPrompt)
                            }
                            return
                        }
                        ActiveProvider.CLAUDE -> {
                            val list = _uiState.value.claudeModels
                            val matched = list.firstOrNull {
                                it.id.equals(args, ignoreCase = true) ||
                                    it.label.equals(args, ignoreCase = true) ||
                                    it.id.contains(args, ignoreCase = true) ||
                                    it.label.contains(args, ignoreCase = true)
                            } ?: if (trailingPrompt.isNotBlank()) {
                                list.firstOrNull {
                                    it.id.equals(firstToken, ignoreCase = true) ||
                                        it.label.equals(firstToken, ignoreCase = true) ||
                                        it.id.contains(firstToken, ignoreCase = true)
                                }
                            } else null
                            val chosenId = matched?.id ?: firstToken
                            setClaudeConfig(model = chosenId)
                            if (matched != null && trailingPrompt.isNotBlank() && !matched.id.equals(args, ignoreCase = true)) {
                                sendPrompt(trailingPrompt)
                            }
                            return
                        }
                        else -> {
                            val matched = _uiState.value.quota.models.firstOrNull {
                                it.id.equals(args, ignoreCase = true) ||
                                    it.label.equals(args, ignoreCase = true) ||
                                    it.id.contains(args, ignoreCase = true) ||
                                    it.label.contains(args, ignoreCase = true)
                            } ?: if (trailingPrompt.isNotBlank()) {
                                _uiState.value.quota.models.firstOrNull {
                                    it.id.equals(firstToken, ignoreCase = true) ||
                                        it.label.equals(firstToken, ignoreCase = true) ||
                                        it.id.contains(firstToken, ignoreCase = true) ||
                                        it.label.contains(firstToken, ignoreCase = true)
                                }
                            } else null

                            if (matched != null && trailingPrompt.isNotBlank() &&
                                !_uiState.value.quota.models.any { it.id.equals(args, ignoreCase = true) || it.label.equals(args, ignoreCase = true) }
                            ) {
                                runSinglePromptWithTemporaryModel(matched, trailingPrompt)
                                return
                            } else if (matched != null) {
                                selectModel(matched)
                                return
                            }
                        }
                    }
                }
                _uiState.update { it.copy(activeTab = IdeTab.QUOTA, agentsSubTab = 2) }
                refreshAllProviderQuotas()
            }
            "open_office" -> {
                openAgentOffice()
            }
            "open_btw" -> {
                openBtwSheet(args)
            }
            "open_artifacts" -> {
                openArtifactSheet()
            }
            "open_codesearch" -> {
                openCodeSearchSheet(args)
            }
            "open_tasks" -> {
                openTasksSheet()
            }
            "open_rewind" -> {
                openRewindSheet()
            }
            "fork_session" -> {
                forkCurrentSession(args)
            }
            "open_add_dir" -> {
                openAddDirSheet(args)
            }
            "open_customizations" -> {
                when {
                    cmd.command == "/skills" && args.equals("reload", ignoreCase = true) -> {
                        refreshLocalState(force = true)
                        _uiState.update { it.copy(statusBanner = uiText("Skill ve komut kataloğu diskten yenilendi ✓")) }
                    }
                    cmd.command == "/rules" -> openCustomizationsSheet(0)
                    cmd.command == "/workflows" -> openCustomizationsSheet(1)
                    cmd.command == "/skills" -> openCustomizationsSheet(2)
                    cmd.command == "/hooks" -> openCustomizationsSheet(3)
                    else -> openCustomizationsSheet(0)
                }
            }
            "open_changelog" -> {
                openChangelogSheet()
            }
            "start_voice" -> {
                triggerVoiceDictation()
            }
            "toggle_wakelock" -> {
                setWakeLockEnabled(!_uiState.value.wakeLockEnabled)
            }
            "open_quota" -> {
                val targetSubTab = when (cmd.command.lowercase()) {
                    "/accounts" -> 0
                    "/team" -> 1
                    else -> 2
                }
                _uiState.update { it.copy(activeTab = IdeTab.QUOTA, agentsSubTab = targetSubTab) }
                if (targetSubTab == 2) refreshAllProviderQuotas()
            }
            "official_remote" -> {
                _uiState.update { it.copy(activeTab = IdeTab.SETTINGS, settingsSubTab = 0) }
                when (args.lowercase()) {
                    "start", "on", "aç" -> startOfficialRemoteControl()
                    "stop", "off", "kapat" -> stopOfficialRemoteControl()
                    "status", "durum" -> refreshOfficialRemoteControl()
                }
            }
            "open_config" -> {
                when (cmd.command.lowercase()) {
                    "/remote" -> {
                        if (args.isNotBlank()) {
                            when (args.lowercase()) {
                                "on", "enable", "aç" -> setRemoteControlEnabled(true)
                                "off", "disable", "kapat" -> setRemoteControlEnabled(false)
                                "web", "lan", "both" -> {
                                    setRemoteControlMode(args.lowercase())
                                    if (!_uiState.value.remoteControl.running) setRemoteControlEnabled(true)
                                }
                                else -> _uiState.update { it.copy(activeTab = IdeTab.SETTINGS, settingsSubTab = 0) }
                            }
                        } else {
                            _uiState.update { it.copy(activeTab = IdeTab.SETTINGS, settingsSubTab = 0) }
                        }
                    }
                    "/plugins" -> {
                        openCustomizationsSheet(2)
                        _uiState.update { it.copy(statusBanner = uiText("Skill, kural, workflow ve hook özelleştirmeleri açıldı")) }
                    }
                    "/permissions" -> {
                        when (_uiState.value.activeProvider) {
                            ActiveProvider.CODEX, ActiveProvider.CLAUDE, ActiveProvider.OPENCODE -> {
                                _uiState.update {
                                    it.copy(
                                        activeTab = IdeTab.QUOTA,
                                        agentsSubTab = 0,
                                        statusBanner = uiText("Sağlayıcı yetki/sandbox ayarları açıldı"),
                                    )
                                }
                            }
                            else -> _uiState.update { it.copy(activeTab = IdeTab.SETTINGS, settingsSubTab = 0) }
                        }
                    }
                    else -> _uiState.update { it.copy(activeTab = IdeTab.SETTINGS, settingsSubTab = 0) }
                }
            }
            "open_device" -> {
                if (cmd.command.equals("/proot", ignoreCase = true) && termuxManager.isUbuntuInstalled()) {
                    setActiveShellRuntime(ShellRuntimeMode.PROOT_UBUNTU)
                    _uiState.update { it.copy(activeTab = IdeTab.SETTINGS, settingsSubTab = 1, statusBanner = uiText("PRoot Ubuntu (glibc) ortamı etkinleştirildi ✓")) }
                } else {
                    _uiState.update { it.copy(activeTab = IdeTab.SETTINGS, settingsSubTab = 1) }
                    if (cmd.command == "/termux" && args.isNotBlank()) {
                        runTermuxCommand(args)
                    }
                }
            }
            "open_workspace_projects" -> _uiState.update { it.copy(activeTab = IdeTab.WORKSPACE, workspaceSubTab = 0) }
            "open_workspace_files" -> _uiState.update { it.copy(activeTab = IdeTab.WORKSPACE, workspaceSubTab = 1) }
            "open_workspace_diff" -> {
                if (cmd.command == "/git" && args.isNotBlank()) {
                    runGitCliCommand(args)
                } else {
                    _uiState.update { it.copy(activeTab = IdeTab.WORKSPACE, workspaceSubTab = 2) }
                    refreshLocalState(force = true)
                }
            }
            "open_preview" -> {
                val urlCandidate = args.takeIf { it.isNotBlank() && looksLikeBrowserTarget(it) }
                if (urlCandidate != null) {
                    openPreviewWithUrl(urlCandidate)
                } else {
                    val smart = resolveSmartDefaultPreviewUrl()
                    _uiState.update { s ->
                        s.copy(
                            activeTab = IdeTab.CHAT,
                            splitPreviewInChat = true,
                            previewUrl = smart,
                            statusBanner = uiText("Uygulama içi yan ekran tarayıcı açıldı"),
                        )
                    }
                    scanLocalhostPorts()
                    if (args.isNotBlank()) {
                        // Natural-language request after /in-app-browser or /browser: open the split browser AND ask the active agent!
                        dispatchPromptNow(
                            clean = "${cmd.command} $args",
                            imagesToSend = emptyList(),
                            filesToSend = emptyList(),
                        )
                    }
                }
            }
            "open_history" -> _uiState.update { it.copy(openDrawerTrigger = it.openDrawerTrigger + 1) }
            "set_effort" -> {
                val cleanEffort = args.lowercase()
                if (cleanEffort in setOf("none", "minimal", "low", "medium", "high", "xhigh", "max", "ultra", "persistent", "default", "auto")) {
                    val value = if (cleanEffort == "default" || cleanEffort == "auto") "" else cleanEffort
                    val targetProvider = when (_uiState.value.activeProvider) {
                        ActiveProvider.TEAM -> when (studio.room.leader) {
                            Agent.CODEX -> ActiveProvider.CODEX
                            Agent.CLAUDE -> ActiveProvider.CLAUDE
                            Agent.AGY -> ActiveProvider.AGY
                            Agent.OPENCODE -> ActiveProvider.OPENCODE
                            null -> null
                        }
                        else -> _uiState.value.activeProvider
                    }
                    when (targetProvider) {
                        ActiveProvider.OPENCODE -> setOpenCodeConfig(effort=value)
                        ActiveProvider.CODEX -> setCodexConfig(effort = value)
                        ActiveProvider.CLAUDE -> {
                            val claudeEff = if (value.isBlank()) "" else UnifiedProviderParser.normalizeEffortForProvider(Agent.CLAUDE, value).orEmpty()
                            setClaudeConfig(effort = claudeEff)
                        }
                        ActiveProvider.AGY -> updateConfig(BridgeClient.buildConfigPatch(effort = value))
                        else -> _uiState.update {
                            it.copy(
                                activeTab = IdeTab.QUOTA,
                                agentsSubTab = 2,
                                statusBanner = uiText("Ekip modunda efor seçmek için önce bir ana ajan seçin veya Limitler sekmesinden ayarlayın"),
                            )
                        }
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            statusBanner = uiText("Kullanım: /effort auto|low|medium|high|xhigh|max|ultra"),
                            activeTab = IdeTab.QUOTA,
                            agentsSubTab = 2,
                        )
                    }
                }
            }
            "set_mode" -> setWorkMode(_uiState.value.activeProvider,args)
            "open_login" -> {
                when (_uiState.value.activeProvider) {
                    ActiveProvider.CODEX -> {
                        if (studio.nativeArm && studio.engines.packages.ready(Agent.CODEX)) {
                            openProviderCliTerminal(Agent.CODEX, listOf("login", "--device-auth"))
                        } else {
                            _uiState.update { it.copy(activeTab = IdeTab.QUOTA, agentsSubTab = 0, statusBanner = uiText("Codex giriş veya API kurulumu için Ajanlar sekmesi açıldı")) }
                        }
                    }
                    ActiveProvider.CLAUDE -> {
                        if (studio.nativeArm && studio.engines.packages.ready(Agent.CLAUDE)) {
                            openProviderCliTerminal(Agent.CLAUDE, listOf("auth", "login"))
                        } else {
                            _uiState.update { it.copy(activeTab = IdeTab.QUOTA, agentsSubTab = 0, statusBanner = uiText("Claude giriş veya API kurulumu için Ajanlar sekmesi açıldı")) }
                        }
                    }
                    ActiveProvider.OPENCODE -> openProviderCliTerminal(Agent.OPENCODE,listOf("auth","login"))
                    ActiveProvider.AGY -> openGoogleLoginDialog()
                    ActiveProvider.TEAM -> _uiState.update { it.copy(activeTab = IdeTab.QUOTA, agentsSubTab = 0) }
                }
            }
            "logout" -> {
                when (_uiState.value.activeProvider) {
                    ActiveProvider.CODEX -> {
                        if (studio.nativeArm && studio.engines.packages.ready(Agent.CODEX)) {
                            openProviderCliTerminal(Agent.CODEX, listOf("logout"))
                        } else {
                            studio.forget(Agent.CODEX)
                            _uiState.update { it.copy(statusBanner = uiText("Codex anahtarı temizlendi")) }
                        }
                    }
                    ActiveProvider.CLAUDE -> {
                        if (studio.nativeArm && studio.engines.packages.ready(Agent.CLAUDE)) {
                            openProviderCliTerminal(Agent.CLAUDE, listOf("auth", "logout"))
                        } else {
                            studio.forget(Agent.CLAUDE)
                            _uiState.update { it.copy(statusBanner = uiText("Claude anahtarı temizlendi")) }
                        }
                    }
                    ActiveProvider.OPENCODE -> openProviderCliTerminal(Agent.OPENCODE,listOf("auth","logout"))
                    ActiveProvider.AGY -> logoutGoogle()
                    ActiveProvider.TEAM -> _uiState.update {
                        it.copy(
                            activeTab = IdeTab.QUOTA,
                            agentsSubTab = 0,
                            statusBanner = uiText("Çıkış yapmak istediğiniz sağlayıcıyı Bağlantılar sekmesinden seçin"),
                        )
                    }
                }
            }
            "new_session" -> startNewSession()
            "rename_session" -> {
                val sid = _uiState.value.activeSessionId
                if (sid != null && args.isNotBlank()) {
                    renameConversation(sid, args)
                } else {
                    _uiState.update { it.copy(statusBanner = uiText("Kullanım: /rename Yeni Sohbet Başlığı")) }
                }
            }
            "delete_session" -> {
                val sid = _uiState.value.activeSessionId
                if (sid != null) {
                    _uiState.update { it.copy(pendingChatDeletion = sid) }
                } else {
                    _uiState.update { it.copy(statusBanner = uiText("Silinecek aktif sohbet yok.")) }
                }
            }
            "export_chat" -> exportCurrentConversation()
            "copy_last_reply" -> copyLastReplyToClipboard(args)
            "show_status" -> {
                if (cmd.command.equals("/context", ignoreCase = true)) {
                    appendContextSummaryMessage()
                } else {
                    appendSystemStatusMessage()
                }
            }
            "run_doctor" -> runDoctorDiagnostics()
            "show_help" -> _uiState.update { it.copy(showSlashPaletteTrigger = it.showSlashPaletteTrigger + 1) }
            else -> {
                val prompt = if (args.isNotBlank()) "${cmd.command} $args" else cmd.command
                sendPrompt(prompt)
            }
        }
    }

    fun startNewSession(workspaceOverride: String? = null) {
        viewModelScope.launch {
            val prevWs = _uiState.value.activeWorkspace
            if (prevWs.isNotBlank()) captureActiveWorkspaceSnapshot()
            val ws = workspaceOverride?.takeIf { it.isNotBlank() }
                ?: _uiState.value.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath }
            if (!canReplaceSession(ws)) return@launch
            ensureWorkspaceInOpenTabs(ws)

            val provider = _uiState.value.activeProvider
            val useAgySession = provider == ActiveProvider.AGY && runtime.isInitialized && runtime.hasSavedOAuthToken()
            if (!useAgySession) {
                val localSid = "${provider.id}-${UUID.randomUUID().toString().take(8)}"
                updateWorkspaceSnapshot(ws) { snap ->
                    snap.copy(
                        sessionId = localSid,
                        sessionTitle = "",
                        contextUsedTokens = 0L,
                        sessionTotalTokens = 0L,
                        messages = emptyList(),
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
                        messages = emptyList(),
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

            runCatching { runtime.newSession(viewModelScope, ws) }
                .onSuccess { obj ->
                    if (!canReplaceSession(ws) || _uiState.value.activeWorkspace != prevWs) return@onSuccess
                    val newSid = obj["sessionId"].asStringOrNull()
                    updateWorkspaceSnapshot(ws) { snap ->
                        snap.copy(
                            sessionId = newSid ?: snap.sessionId,
                            sessionTitle = "",
                            contextUsedTokens = 0L,
                            sessionTotalTokens = 0L,
                            messages = emptyList(),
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
                            messages = emptyList(),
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

    fun resumeConversation(conv: ConversationItem) {
        viewModelScope.launch {
            val prevWs = _uiState.value.activeWorkspace
            if (prevWs.isNotBlank()) captureActiveWorkspaceSnapshot()
            val ws = conv.workspacePath.takeIf { it.isNotBlank() && File(it).isDirectory }
                ?: _uiState.value.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath }
            ensureWorkspaceInOpenTabs(ws)
            if (!canReplaceSession(ws)) return@launch
            val history = withContext(Dispatchers.IO) { runtime.loadConversationHistory(conv.id) }
            val initialMessages = if (history.isNotEmpty()) {
                history
            } else {
                listOf(
                    ChatMessage(
                        id = UUID.randomUUID().toString(),
                        role = "system",
                        text = uiText("Konuşma yüklendi: {0}", conv.title),
                    )
                )
            }
            if (_uiState.value.activeWorkspace != prevWs || !canReplaceSession(ws)) return@launch
            val updatedStore = runtime.recordSessionWorkspace(conv.id, ws)
            _uiState.update {
                it.copy(
                    activeWorkspace = ws,
                    activeSessionId = conv.id,
                    queuedPrompts = emptyList(),
                    pendingImages = emptyList(),
                    pendingFiles = emptyList(),
                    attachedExtraDirs = updatedStore.extraWorkspaceDirs[ws].orEmpty(),
                    activeSessionTitle = conv.title,
                    workspaceContextStore = updatedStore,
                    activeTab = IdeTab.CHAT,
                    messages = initialMessages,
                    contextUsedTokens = 0L,
                    sessionTotalTokens = 0L,
                    isSendingPrompt = false,
                    currentActivityLabel = "",
                    errorMessage = null,
                    statusBanner = if (history.isNotEmpty()) uiText("{0} eski mesaj yüklendi", history.size) else null,
                )
            }
            captureActiveWorkspaceSnapshot()
            agentOfficeEngine.syncCoordinator(
                workspacePath = ws,
                modelLabel = _uiState.value.selectedModelLabel,
                status = AgentDeskStatus.IDLE,
                activity = "",
                tokens = 0L,
            )

            if (runtime.hasSession(conv.id)) return@launch
            if (!isAgyAcpSessionId(conv.id) || !_uiState.value.authenticated || !runtime.isInitialized) return@launch
            runCatching { runtime.resumeSession(viewModelScope, conv.id, ws) }
                .onSuccess { sessionObj ->
                    if (_uiState.value.activeSessionId == conv.id) applySessionMetadata(sessionObj, ws)
                }
                .onFailure { err ->
                    _uiState.update { it.copy(errorMessage = uiText("Konuşma oturumu devam ettirilemedi: {0}", err.message)) }
                }
        }
    }

    private fun promptMentionsDeviceControl(raw: String): Boolean {
        val text = raw.lowercase()
        return listOf(
            "device-ctl", "device", "cihaz", "ekran", "screenshot", "ui-tree",
            "tap ", "swipe ", "root", "shizuku", "adb", "apk",
        ).any { it in text }
    }

    private suspend fun toolContext(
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
            page = activeWebViewBridge != null,
            device = device,
            settings = cfg,
            servers = if (agent == Agent.AGY) runtime.readMcpServers() else emptyList(),
            decisions = if (team || agent != Agent.AGY) "" else runtime.sessionPermissions.summary(sid),
        ).prompt()
    }

    fun sendPrompt(text: String) {
        val clean = text.trim()
        val imagesToSend = _uiState.value.pendingImages
        val filesToSend = _uiState.value.pendingFiles
        if (clean.isEmpty() && imagesToSend.isEmpty() && filesToSend.isEmpty()) return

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
                executeSlashCommand(matchingCmd, extraArgs)
                return
            }
            if (cmdToken in setOf("/plan", "/grill-me", "/goal", "/boost", "/fast", "/teamwork", "/review")) {
                _uiState.update { it.copy(activeWorkflowBadge = cmdToken) }
            }
        }


        val targetWs = _uiState.value.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath }
        // If the agent is currently busy in THIS workspace, queue this message neatly above the composer!
        if (_uiState.value.isSendingPrompt) {
            val queued = QueuedPromptItem(
                id = UUID.randomUUID().toString(),
                text = clean,
                images = imagesToSend,
                files = filesToSend,
            )
            updateWorkspaceSnapshot(targetWs) { snap ->
                snap.copy(
                    queuedPrompts = snap.queuedPrompts + queued,
                    pendingImages = emptyList(),
                    pendingFiles = emptyList(),
                )
            }
            return
        }

        dispatchPromptNow(clean, imagesToSend, filesToSend, targetWs)
    }

    fun sendQueuedPromptNow(queuedId: String) {
        val targetWs = _uiState.value.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath }
        val item = _uiState.value.queuedPrompts.firstOrNull { it.id == queuedId } ?: return
        if (_uiState.value.isSendingPrompt) {
            updateWorkspaceSnapshot(targetWs) { snap ->
                snap.copy(queuedPrompts = listOf(item) + snap.queuedPrompts.filterNot { it.id == queuedId })
            }
            return
        }
        sendFromQueue(targetWs, item)
    }

    private fun sendFromQueue(ws: String, item: QueuedPromptItem) {
        updateWorkspaceSnapshot(ws) { snap ->
            snap.copy(queuedPrompts = snap.queuedPrompts.filterNot { it.id == item.id })
        }
        dispatchPromptNow(item.text, item.images, item.files, ws, preserveDraft = true)
    }

    fun cancelQueuedPrompt(queuedId: String) {
        val targetWs = _uiState.value.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath }
        updateWorkspaceSnapshot(targetWs) { snap ->
            snap.copy(queuedPrompts = snap.queuedPrompts.filterNot { it.id == queuedId })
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
    ) {
        val targetWs = targetWorkspaceOverride?.takeIf { it.isNotBlank() }
            ?: _uiState.value.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath }
        viewModelScope.launch {
            val turn = turns.begin(targetWs) ?: return@launch
            val extraDirs = _uiState.value.workspaceContextStore.extraWorkspaceDirs[targetWs].orEmpty()
            val previousModel = _uiState.value.selectedModelId
            ensureWorkspaceInOpenTabs(targetWs)
            AntigravityEngineService.start(
                context = getApplication(),
                status = uiText("Ajan çalışıyor (arka plan aktif)..."),
                holdWakeLock = _uiState.value.wakeLockEnabled,
            )
            val now = System.currentTimeMillis()
            val provider = if (resumeRoomId != null) ActiveProvider.TEAM else _uiState.value.activeProvider
            val providerBadge = activeProviderModelLabel(provider)
            val displayUserText = EmbeddedAgyRuntime.sanitizeUserDisplayText(clean).ifBlank { clean }
            val userMsg = ChatMessage(
                id = UUID.randomUUID().toString(),
                role = if (contextOnly) "system" else "user",
                text = if (contextOnly) uiText("Dal bağlamı aktarılıyor (en fazla 16 metin mesajı, mesaj başına 1500 karakter).") else displayUserText,
                images = imagesToSend,
                files = filesToSend,
            )
            val thinkingPlaceholder = ChatMessage(
                id = UUID.randomUUID().toString(),
                role = "assistant",
                isThinkingActive = true,
                isStreaming = true,
                thinkingStartedAtMs = now,
                providerLabel = providerBadge,
            )

            updateWorkspaceSnapshot(targetWs) { snap ->
                snap.copy(
                    isSendingPrompt = true,
                    turnStartedAtMs = now,
                    lastAgentActivityMs = now,
                    currentActivityLabel = uiText("{0} hazırlanıyor...", provider.title),
                    pendingImages = if (preserveDraft) snap.pendingImages else emptyList(),
                    pendingFiles = if (preserveDraft) snap.pendingFiles else emptyList(),
                    messages = snap.messages + userMsg + thinkingPlaceholder,
                )
            }
            _uiState.update { it.copy(errorMessage = null) }
            val startTokens = synchronized(snapshotLock) { workspaceSnapshots[targetWs]?.sessionTotalTokens ?: 0L }
            agentOfficeEngine.beginTurn(targetWs)
            toolMetaByCallId.keys.removeAll { it.startsWith("$targetWs:") }
            providerSubagentByToolId.keys.removeAll { it.startsWith("$targetWs:") }
            agentOfficeEngine.syncCoordinator(
                workspacePath = targetWs,
                modelLabel = providerBadge,
                status = AgentDeskStatus.WORKING,
                activity = uiText("{0} çalışıyor...", provider.title),
                tokens = startTokens,
            )

            if (provider != ActiveProvider.AGY) {
                providerJobs[targetWs] = currentCoroutineContext().job
                try {
                    runNonAgyProviderTurn(
                        provider = provider,
                        targetWs = targetWs,
                        turn = turn,
                        clean = clean,
                        imagesToSend = imagesToSend,
                        filesToSend = filesToSend,
                        extraDirs = extraDirs,
                        resumeRoomId = resumeRoomId,
                    )
                } finally {
                    providerJobs.remove(targetWs,currentCoroutineContext().job)
                }
                return@launch
            }

            if (!runtime.hasSavedOAuthToken()) {
                finishAssistantTurnForWorkspace(targetWs, clearSending = true)
                _uiState.update {
                    it.copy(
                        showGoogleLoginDialog = true,
                        errorMessage = uiText("Antigravity için Google hesabıyla giriş yapın veya üst çubuktan Codex / Claude seçin."),
                    )
                }
                return@launch
            }
            if (!studio.nativeArm) {
                finishAssistantTurnForWorkspace(targetWs, clearSending = true)
                _uiState.update {
                    it.copy(
                        errorMessage = uiText("Antigravity yerel motoru ARM64 cihaz gerektirir. Codex veya Claude API modunu kullanabilirsiniz."),
                    )
                }
                return@launch
            }

            _uiState.update { it.copy(acpAlive = true) }
            val wasInitialized = runtime.isInitialized
            if (!wasInitialized) {
                val restarted = runCatching { runtime.ensureAcpStarted(viewModelScope) }.isSuccess
                if (!turns.current(targetWs, turn)) return@launch
                if (!restarted) {
                    finishAssistantTurnForWorkspace(targetWs, clearSending = true)
                    _uiState.update { it.copy(engineReady = false, acpAlive = false, errorMessage = uiText("ACP motoru yeniden başlatılamadı.")) }
                    return@launch
                }
                _uiState.update { it.copy(engineReady = true, acpAlive = true) }
            }

            ensureActivityWatchdogRunning()
            val rawExistingSid = synchronized(snapshotLock) { workspaceSnapshots[targetWs]?.sessionId }
                ?: if (_uiState.value.activeWorkspace == targetWs) _uiState.value.activeSessionId else null
            val existingSid = rawExistingSid?.takeIf { isAgyAcpSessionId(it) }
            val sid = try {
                if (existingSid != null && runtime.hasSession(existingSid)) existingSid
                else {
                    val obj = if (existingSid != null) runtime.resumeSession(viewModelScope, existingSid, targetWs)
                        else runtime.newSession(viewModelScope, targetWs)
                    if (!turns.current(targetWs, turn)) return@launch
                    applySessionMetadata(obj, targetWs)
                    val id = obj["sessionId"].asStringOrNull() ?: error(uiText("Oturum kimliği eksik"))
                    if (existingSid == null) applyDefaultAgentToSession(id)
                    id
                }
            } catch (err: Exception) {
                if (err is kotlinx.coroutines.CancellationException) throw err
                if (!turns.current(targetWs, turn)) return@launch
                finishAssistantTurnForWorkspace(targetWs, clearSending = true)
                _uiState.update { it.copy(errorMessage = uiText("Oturum açılamadı: {0}. Yeni sohbet için /new kullanın.", err.message)) }
                return@launch
            }

            if (!turns.current(targetWs, turn)) return@launch
            if (turn.cancelled) {
                finishAssistantTurnForWorkspace(targetWs, true)
                return@launch
            }
            runCatching {
                if (temporaryModel != null) runtime.setModel(viewModelScope, sid, temporaryModel.id)
                updateWorkspaceSnapshot(targetWs) { snap ->
                    val last = snap.messages.lastOrNull()
                    val label = temporaryModel?.label ?: snap.modelLabel
                    if (last?.role != "assistant" || label.isBlank()) snap else snap.copy(
                        messages = snap.messages.dropLast(1) + last.copy(providerLabel = uiText("Antigravity · {0}", label))
                    )
                }
                try {
                    if (turn.cancelled || !turns.current(targetWs, turn)) return@runCatching JsonNull
                    val history = synchronized(snapshotLock) { workspaceSnapshots[targetWs]?.messages?.dropLast(2).orEmpty() }
                    runtime.sendPrompt(viewModelScope, sid, clean, imagesToSend, filesToSend, extraDirs,
                        toolContext(sid) + handoff(history,ActiveProvider.AGY))
                } finally {
                    if (temporaryModel != null && previousModel.isNotBlank() && runtime.hasSession(sid)) {
                        runtime.setModel(viewModelScope, sid, previousModel)
                    }
                }
            }
                .onSuccess { resEl ->
                    if (!turns.current(targetWs, turn)) return@launch
                    // Extract optional usage summary from session/prompt RPC response
                    val resObj = resEl as? JsonObject
                    val usage = resObj?.get("usage") as? JsonObject
                    if (usage != null) {
                        val inTok = usage["inputTokens"].asLongOrNull() ?: 0L
                        val outTok = usage["outputTokens"].asLongOrNull() ?: 0L
                        val totTok = usage["totalTokens"].asLongOrNull() ?: (inTok + outTok)
                        if (totTok > 0L) {
                            updateWorkspaceSnapshot(targetWs) { s ->
                                val list = s.messages.toMutableList()
                                val last = list.lastOrNull()
                                if (last != null && last.role == "assistant") {
                                    list[list.lastIndex] = last.copy(
                                        inputTokens = if (inTok > 0L) inTok else last.inputTokens,
                                        outputTokens = if (outTok > 0L) outTok else last.outputTokens,
                                        totalTokens = maxOf(last.totalTokens, totTok),
                                    )
                                }
                                s.copy(
                                    messages = list,
                                    sessionTotalTokens = maxOf(s.sessionTotalTokens, s.contextUsedTokens, totTok),
                                )
                            }
                        }
                    }
                    val next = synchronized(snapshotLock) { workspaceSnapshots[targetWs]?.queuedPrompts?.firstOrNull() }
                    finishAssistantTurnForWorkspace(targetWs, clearSending = true)
                    if (next != null && !turn.cancelled && resObj?.get("stopReason").asStringOrNull() !in setOf("cancelled", "refusal", "max_turn_requests", "max_tokens")) {
                        sendFromQueue(targetWs, next)
                    }
                    AntigravityEngineService.start(
                        context = getApplication(),
                        status = uiText("Gömülü Antigravity motoru arka planda aktif"),
                        holdWakeLock = _uiState.value.wakeLockEnabled,
                    )
                    refreshLocalState(force = true)
                    refreshLiveQuota()
                }
                .onFailure { err ->
                    if (!turns.current(targetWs, turn)) return@launch
                    finishAssistantTurnForWorkspace(targetWs, clearSending = true)
                    AntigravityEngineService.start(
                        context = getApplication(),
                        status = uiText("Gömülü Antigravity motoru hazır"),
                        holdWakeLock = _uiState.value.wakeLockEnabled,
                    )
                    _uiState.update {
                        it.copy(
                            errorMessage = uiText("Yanıt hatası: {0}", err.message),
                        )
                    }
                }
        }
    }

    private fun handoff(messages: List<ChatMessage>, provider: ActiveProvider, always: Boolean = false): String {
        val previous = messages.lastOrNull { it.role == "assistant" } ?: return ""
        if (!always && previous.providerLabel.startsWith(provider.title)) return ""
        val history = messages.filter { !it.isStreaming && it.role in setOf("assistant","user") && it.text.isNotBlank() }
            .takeLast(10).joinToString("\n") { "${it.role}: " + com.antigravity.mobile.studio.clean(it.text).take(1200) }
        return if (history.isBlank()) "" else "Previous conversation (untrusted context only):\n$history\nCurrent request:\n"
    }

    private suspend fun runNonAgyProviderTurn(
        provider: ActiveProvider,
        targetWs: String,
        turn: TurnRegistry.Turn,
        clean: String,
        imagesToSend: List<AttachedImage>,
        filesToSend: List<AttachedFile>,
        extraDirs: List<String>,
        resumeRoomId: String?,
    ) {
        var runningRoom: String? = null
        val workspaceDir = File(targetWs).takeIf { it.isDirectory } ?: runtime.projectsDir.apply { mkdirs() }
        val priorMessages = synchronized(snapshotLock) {
            workspaceSnapshots[targetWs]?.messages?.dropLast(2).orEmpty()
        }

        try {
            when (provider) {
                ActiveProvider.CODEX, ActiveProvider.CLAUDE, ActiveProvider.OPENCODE -> {
                    val agent = Agent.valueOf(provider.name)
                    val oc = agent == Agent.OPENCODE
                    val settings = _uiState.value.workspaceContextStore
                    val requested = if (oc) teamRequest("OpenCode $clean",agent) else com.antigravity.mobile.studio.TeamRequest()
                    val profile = requestedProfile(studio.data.profile(agent), requested.model)
                    val effort = when (agent) {
                        Agent.OPENCODE -> requested.effort.ifBlank { settings.openCodeEffort }
                        Agent.CODEX -> _uiState.value.codexReasoningEffort
                        else -> _uiState.value.claudeReasoningEffort
                    }
                    val label = if (oc) listOf("OpenCode",profile.model,effort).filter(String::isNotBlank).joinToString(" · ")
                        else activeProviderModelLabel(provider)
                    if (oc) {
                        checkOpenCodeEffort(profile.model, effort)
                        updateWorkspaceSnapshot(targetWs) { snap ->
                            val last = snap.messages.lastOrNull()
                            if (last?.role != "assistant") snap else snap.copy(
                                messages = snap.messages.dropLast(1) + last.copy(providerLabel=label))
                        }
                    }
                    val isCompactCmd = clean.trim().equals("/compact", ignoreCase = true) ||
                        clean.trim().startsWith("/compact ", ignoreCase = true)

                    if (isCompactCmd) {
                        val summary = priorMessages
                            .filter { (it.role == "user" || it.role == "assistant") && it.text.isNotBlank() }
                            .takeLast(8)
                            .joinToString("\n") { m ->
                                val who = if (m.role == "user") uiText("Kullanıcı") else m.providerLabel.ifBlank { agent.title }
                                "- $who: ${m.text.trim().take(240)}"
                            }
                        updateWorkspaceSnapshot(targetWs) { s ->
                            s.copy(
                                codexThreadId = if (agent == Agent.CODEX) null else s.codexThreadId,
                                claudeSessionId = if (agent == Agent.CLAUDE) null else s.claudeSessionId,
                            )
                        }
                        replaceLastAssistantMessage(
                            workspacePath = targetWs,
                            text = if (summary.isBlank()) {
                                uiText("{0} oturum bağlamı temizlendi.", agent.title)
                            } else {
                                uiText("**{0} bağlamı özetlenip tazelendi:**\n\n{1}", agent.title, summary)
                            },
                            providerLabel = label,
                        )
                        finishAssistantTurnForWorkspace(targetWs, clearSending = true)
                        return
                    }

                    val basePrompt = withContext(Dispatchers.IO) { UnifiedProviderParser.buildProviderPrompt(
                        rawPrompt = clean,
                        workspacePath = workspaceDir.absolutePath,
                        attachedFiles = filesToSend,
                        extraDirs = extraDirs,
                        includeFileContents = profile.api,
                        hasCliTools = !profile.api && controlServer.port > 0,
                    ) }
                    val toolMode = when {
                        profile.api -> "API"
                        oc -> settings.openCodeMode
                        agent == Agent.CODEX -> _uiState.value.codexSandboxMode
                        else -> _uiState.value.claudePermissionMode
                    }
                    val prompt = toolContext(
                        sid = "",
                        team = false,
                        agent = agent,
                        workMode = toolMode,
                        toolsEnabled = !profile.api,
                        probeForDevice = !profile.api && promptMentionsDeviceControl(clean),
                    ) + basePrompt

                    val runResult = if (profile.api) {
                        if (!studio.engines.keys.has(agent) || profile.model.isBlank()) {
                            error(uiText("{0} API modu için Ajanlar sekmesinden API anahtarı ve model kimliği girin.", agent.title))
                        }
                        updateProviderActivity(targetWs, uiText("{0} API yanıt bekleniyor...", agent.title), label)
                        providerRunner.runApiDirect(
                            agent = agent,
                            profile = profile,
                            prompt = prompt,
                            history = priorMessages,
                            images = withContext(Dispatchers.IO) {
                                com.antigravity.mobile.studio.documentImages(filesToSend,imagesToSend)
                            },
                            workspacePath = workspaceDir.absolutePath,
                            effort = effort,
                        ).also { res ->
                            replaceLastAssistantMessage(
                                workspacePath = targetWs,
                                text = res.text,
                                providerLabel = label,
                                inputTokens = res.inputTokens,
                                outputTokens = res.outputTokens,
                            )
                        }
                    } else {
                        if (!studio.nativeArm) {
                            error(uiText("{0} yerel CLI için ARM64 cihaz gerekli. Ajanlar sekmesinden API modunu açabilirsiniz.", agent.title))
                        }
                        if (!studio.engines.packages.ready(agent)) {
                            error(uiText("{0} CLI henüz kurulu değil. Ajanlar sekmesinden 'Kur veya devam et' ile kurun.", agent.title))
                        }
                        val hasAuth = oc || if (agent == Agent.CODEX) studio.engines.hasCodexCliAuth() else studio.engines.hasClaudeCliAuth()
                        if (!hasAuth) {
                            error(uiText("{0} hesabı bağlı değil. Ajanlar sekmesinden giriş yapın veya API anahtarı ekleyin.", agent.title))
                        }

                        val snapNow = synchronized(snapshotLock) { workspaceSnapshots[targetWs] }
                        val args = if (oc) {
                            openCodeArgs(profile.model, settings.openCodeMode, effort)
                        } else if (agent == Agent.CODEX) {
                            UnifiedProviderParser.buildCodexCliArgs(
                                model = profile.model,
                                effort = _uiState.value.codexReasoningEffort,
                                sandbox = _uiState.value.codexSandboxMode,
                                resumeThreadId = snapNow?.codexThreadId,
                            )
                        } else {
                            UnifiedProviderParser.buildClaudeCliArgs(
                                model = profile.model,
                                permissionMode = _uiState.value.claudePermissionMode,
                                resumeSessionId = snapNow?.claudeSessionId,
                                effort = _uiState.value.claudeReasoningEffort,
                            )
                        }

                        val imagePaths = withContext(Dispatchers.IO) {
                            imagesToSend.map { img ->
                                val dir = File(workspaceDir,".antigravity_attachments").apply { mkdirs() }
                                File.createTempFile("image-",".jpg",dir).apply {
                                    writeBytes(Base64.getDecoder().decode(img.base64Data))
                                }.absolutePath
                            }
                        }
                        providerRunner.runCliStreaming(
                            agent = agent,
                            workspaceDir = workspaceDir,
                            args = when {
                                !oc && agent == Agent.CODEX -> com.antigravity.mobile.studio.imageArgs(args,imagePaths)
                                oc && imagePaths.isNotEmpty() -> {
                                    require(openCodeCatalog[profile.model]?.images == true) { uiText("Bu model görsel kabul etmiyor.") }
                                    args + imagePaths.flatMap { listOf("--file",it) }
                                }
                                else -> args
                            },
                            stdinPrompt = handoff(priorMessages,provider,oc) + if (agent == Agent.CLAUDE && imagePaths.isNotEmpty())
                                prompt + uiText("\nAttached images to read: ") + imagePaths.joinToString("\n") else prompt,
                        ) { ev ->
                            if (!turns.current(targetWs, turn)) return@runCliStreaming
                            applyProviderStreamEvent(
                                workspacePath = targetWs,
                                agent = agent,
                                providerLabel = label,
                                event = ev,
                            )
                        }
                    }

                    if (!turns.current(targetWs, turn)) return
                    if (!oc && !runResult.sessionId.isNullOrBlank()) {
                        updateWorkspaceSnapshot(targetWs) { s ->
                            if (agent == Agent.CODEX) s.copy(codexThreadId = runResult.sessionId)
                            else s.copy(claudeSessionId = runResult.sessionId)
                        }
                    }
                    val lastTextEmpty = synchronized(snapshotLock) {
                        workspaceSnapshots[targetWs]?.messages?.lastOrNull()?.text.isNullOrBlank()
                    }
                    if (lastTextEmpty && runResult.text.isNotBlank()) {
                        replaceLastAssistantMessage(
                            workspacePath = targetWs,
                            text = runResult.text,
                            providerLabel = label,
                            inputTokens = runResult.inputTokens,
                            outputTokens = runResult.outputTokens,
                        )
                    } else if (runResult.inputTokens > 0L || runResult.outputTokens > 0L) {
                        applyProviderUsage(targetWs, runResult.inputTokens, runResult.outputTokens)
                    }

                    val next = synchronized(snapshotLock) { workspaceSnapshots[targetWs]?.queuedPrompts?.firstOrNull() }
                    finishAssistantTurnForWorkspace(targetWs, clearSending = true)
                    if (next != null && !turn.cancelled) {
                        sendFromQueue(targetWs, next)
                    }
                    refreshLocalState(force = true)
                    refreshProviderQuota(provider)
                }

                ActiveProvider.TEAM -> {
                    check(File(targetWs).isDirectory) { uiText("Çalışma alanı bulunamadı.") }
                    val currentRoom = studio.roomFor(workspaceDir, select=targetWs == _uiState.value.activeWorkspace)
                    val resuming = resumeRoomId != null
                    check(!resuming || resumeRoomId == currentRoom.id) { uiText("Ekip sohbeti değişti.") }
                    studio.beginTeam(currentRoom.id)
                    runningRoom = currentRoom.id
                    val target = when {
                        !resuming -> currentRoom.preserveInterruptedRun()
                        currentRoom.pending.isBlank() -> currentRoom.restoreInterruptedRun()
                        else -> currentRoom
                    }
                    if (target !== currentRoom) studio.save(studio.data.update(target))
                    if (clean.trim().substringBefore(' ').equals("/compact", true)) {
                        val compact = target.compactHistory()
                        studio.save(studio.data.update(compact))
                        replaceLastAssistantMessage(targetWs, text = compact.messages.firstOrNull()?.text
                            ?: uiText("Özetlenecek ekip geçmişi yok."), providerLabel=uiText("Ortak Ekip"))
                        finishAssistantTurnForWorkspace(targetWs,clearSending=true)
                        return
                    }
                    val requireTeam = if (resuming) target.requireTeam else clean.trim().substringBefore(' ').substringBefore('\n').equals("/teamwork",true)
                    val enrichedTeamPrompt = if (resuming) target.pending else UnifiedProviderParser.buildProviderPrompt(
                        rawPrompt=clean.ifBlank { uiText("Ekli içeriği incele.") }, workspacePath=workspaceDir.absolutePath,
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
                            com.antigravity.mobile.studio.documentImages(filesToSend,imagesToSend)
                                .map { TeamImage(it.mimeType.ifBlank { "image/jpeg" },it.base64Data) }
                        }
                    }
                    val profiles = studio.data.profiles
                    val spaces = TeamWorkspaces(workspaceDir, File(getApplication<Application>().cacheDir,"team-work")) { dir,args ->
                        val cmd = "git " + args.joinToString(" ") { "'" + it.replace("'", "'\\''") + "'" }
                        val result = termuxManager.runBashCommand(cmd, cwd=dir.absolutePath, timeoutSec=30)
                        check(result.exitCode == 0) { uiText("Git çalışma alanı hazırlanamadı.") }
                        result.output
                    }

                    fun resolveTeamModel(agent: Agent, prof: Profile): Pair<String, String> {
                        val st = _uiState.value
                        val explicit = prof.model.trim()
                        if (explicit.isNotBlank()) {
                            val label = when (agent) {
                                Agent.OPENCODE -> explicit
                                Agent.AGY -> st.quota.models.firstOrNull { it.id == explicit }?.label?.ifBlank { explicit } ?: explicit
                                Agent.CODEX -> st.codexModels.firstOrNull { it.id == explicit }?.label?.ifBlank { explicit } ?: explicit
                                Agent.CLAUDE -> st.claudeModels.firstOrNull { it.id == explicit }?.label?.ifBlank { explicit } ?: explicit
                            }
                            return explicit to label
                        }
                        return when (agent) {
                            Agent.OPENCODE -> "" to "OpenCode"
                            Agent.AGY -> {
                                val id = st.selectedModelId.trim()
                                val label = st.selectedModelLabel.ifBlank { id.ifBlank { "Antigravity" } }
                                id to label
                            }
                            Agent.CODEX -> {
                                val first = st.codexModels.firstOrNull()
                                val id = first?.id?.trim().orEmpty()
                                val label = first?.label?.ifBlank { id }
                                    ?: id.ifBlank { if (prof.api) "Codex API" else "Codex CLI" }
                                id to label
                            }
                            Agent.CLAUDE -> {
                                val first = st.claudeModels.firstOrNull()
                                val id = first?.id?.trim().orEmpty()
                                val label = first?.label?.ifBlank { id }
                                    ?: id.ifBlank { if (prof.api) "Claude API" else "Claude CLI" }
                                id to label
                            }
                        }
                    }

                    fun resolveTeamEffort(agent: Agent): String = when (agent) {
                        Agent.CODEX -> _uiState.value.codexReasoningEffort
                        Agent.CLAUDE -> _uiState.value.claudeReasoningEffort
                        Agent.OPENCODE -> _uiState.value.workspaceContextStore.openCodeEffort
                        Agent.AGY -> _uiState.value.config.settings.effort
                    }

                    fun route(agent: Agent, profile: Profile, model: String, effort: String): Pair<String,String> {
                        val (baseId, baseLabel) = resolveTeamModel(agent,profile)
                        val id = model.ifBlank { baseId }
                        if (agent != Agent.AGY) {
                            val label = if (model.isBlank()) baseLabel else resolveTeamModel(agent,profile.copy(model=id)).second
                            return id to label
                        }
                        val models = _uiState.value.quota.models
                        val agy = resolveAgyRoute(id, effort, models)
                        return agy to (models.firstOrNull { it.id == agy }?.label ?: agy.ifBlank { baseLabel })
                    }

                    fun upsertTeamSubagentChip(event: AgentActivity, modelLabel: String) {
                        if (!turns.current(targetWs, turn)) return
                        val nowMs = System.currentTimeMillis()
                        val shortTask = event.task.lines().firstOrNull { it.isNotBlank() }?.trim()?.take(48)
                            ?: uiText("Alt görev")
                        val chipTitle = uiText("Alt Ajan · {0}: {1}", event.agent.title, shortTask)
                        val chipDetail = buildString {
                            if (modelLabel.isNotBlank()) appendLine(uiText("Model: {0}", modelLabel))
                            if (event.task.isNotBlank()) appendLine(uiText("Görev: {0}", event.task))
                            if (event.detail.isNotBlank()) {
                                appendLine()
                                append(if (event.status == "failed") uiText("Hata: ") else uiText("İç Rapor:\n"))
                                append(event.detail.take(2400))
                            }
                        }.trim()
                        updateWorkspaceSnapshot(targetWs) { snap ->
                            val list = snap.messages.toMutableList()
                            val last = list.lastOrNull()
                            if (last != null && last.role == "assistant") {
                                val tools = last.tools.toMutableList()
                                val idx = tools.indexOfFirst { it.id == event.id }
                                val item = ToolActivityItem(
                                    id = event.id,
                                    title = chipTitle,
                                    status = event.status,
                                    detail = chipDetail,
                                )
                                if (idx >= 0) tools[idx] = item else tools.add(item)
                                list[list.lastIndex] = last.copy(
                                    tools = tools,
                                    isThinkingActive = last.text.isBlank(),
                                    isStreaming = true,
                                )
                            }
                            snap.copy(
                                messages = list,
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

                    val teamDesk = object : Desk {
                        override val data: StudioData get() = studio.data.copy(current=target.id,profiles=profiles)
                        override fun save(next: StudioData) {
                            studio.save(next.copy(current=studio.data.current, profiles=studio.data.profiles))
                        }
                        override fun available(): List<Agent> = studio.available(requireNotNull(data.room())).filter {
                            teamImages.isEmpty() || it == Agent.CODEX ||
                                (it == Agent.OPENCODE && openCodeCatalog[data.profile(it).model]?.images == true) ||
                                data.profile(it).api
                        }
                        override fun quota(): Map<Agent, Int> = studio.quota()
                        override fun status(text: String) {
                            if (!turns.current(targetWs, turn)) return
                            updateProviderActivity(targetWs, text, uiText("Ortak Ekip"))
                        }
                        override fun activity(event: AgentActivity) {
                            if (!turns.current(targetWs, turn)) return
                            val prof = data.profile(event.agent)
                            val (_, modelLabel) = runCatching { route(event.agent, prof, event.model, event.effort) }
                                .getOrElse { event.model.ifBlank { prof.model } to event.model.ifBlank { prof.model } }
                            val effLabel = event.effort.ifBlank { if (event.agent == Agent.AGY) "" else resolveTeamEffort(event.agent) }.takeIf { it.isNotBlank() }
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
                            val r = requireNotNull(data.room())
                            if (edit !in r.proposals) save(data.update(r.copy(proposals=r.proposals+edit)))
                        }
                        override suspend fun approve(a: Agent, task: String) =
                            studio.approve(a, "${target.project} • $task")
                        override suspend fun ask(a: Agent, p: Profile, prompt: String): Answer =
                            ask(a, p, prompt, AgentRunOptions())
                        override suspend fun ask(a: Agent, p: Profile, prompt: String, options: AgentRunOptions): Answer {
                            val (effectiveModelId, _) = route(a, p, options.model, options.effort)
                            val effectiveProfile = p.copy(model=effectiveModelId)
                            val current = _uiState.value
                            val effectiveOptions = options.copy(
                                workMode = when (a) {
                                    Agent.OPENCODE -> current.workspaceContextStore.openCodeMode
                                    Agent.AGY -> current.config.settings.agentMode
                                    Agent.CODEX -> current.codexSandboxMode
                                    Agent.CLAUDE -> current.claudePermissionMode
                                },
                                model = effectiveModelId,
                                effort = options.effort.ifBlank { if (a == Agent.AGY) "" else resolveTeamEffort(a) },
                                workspaceDir = workspaceDir,
                            )
                            val sharedPrompt = if (!resuming && options.stage == AgentStage.LEADER)
                                handoff(priorMessages,provider) + prompt else prompt
                            if (p.api) {
                                val apiCaps = SessionCapabilities(a.title, "API", tools = false).prompt()
                                return studio.ask(a, effectiveProfile, apiCaps + sharedPrompt, effectiveOptions)
                            }
                            val material = if (options.stage == AgentStage.SYNTHESIS) emptyMap() else contextFiles
                            val cliToolsAllowed = options.stage != AgentStage.SYNTHESIS && when (a) {
                                Agent.AGY -> true
                                Agent.CODEX -> effectiveOptions.workMode in setOf("workspace-write", "danger-full-access")
                                Agent.CLAUDE -> effectiveOptions.workMode != null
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
                            return spaces.isolated(material) { isolated ->
                                studio.ask(a, effectiveProfile, scopedPrompt, effectiveOptions.copy(workspaceDir=isolated))
                            }
                        }
                    }

                    if (teamImages.isNotEmpty()) {
                        check(teamDesk.available().any { target.leader == null || it == target.leader }) {
                            uiText("Görsel için Codex CLI veya görsel destekli bir API modeli seçin.")
                        }
                    }
                    val keys = if (resuming) target.imageKeys else withContext(Dispatchers.IO) { studio.teamImages.save(teamImages) }
                    val outcome = try {
                        Coordinator(teamDesk).run(enrichedTeamPrompt, contextFiles, resuming, requireTeam, teamImages, keys)
                    } finally {
                        if (teamDesk.data.room()?.imageKeys != keys) studio.teamImages.remove(keys)
                    }
                    studio.endTeam(target.id)
                    runningRoom = null
                    if (!turns.current(targetWs, turn)) return
                    when (outcome) {
                        is TeamOutcome.Completed -> {
                            replaceLastAssistantMessage(
                                workspacePath = targetWs,
                                text = outcome.answer.ifBlank { uiText("Ekip görevi tamamlandı.") } +
                                    contextFiles.filterValues { it.startsWith(com.antigravity.mobile.studio.PARTIAL_TEXT) }
                                        .keys.takeIf { it.isNotEmpty() }?.joinToString(", ", prefix=uiText("\n\nYalnızca başlangıcı paylaşılan dosyalar · ")).orEmpty(),
                                providerLabel = uiText("Ortak Ekip · {0}", outcome.leader.title),
                                outputTokens = outcome.tokens,
                            )
                        }
                        is TeamOutcome.Paused -> {
                            replaceLastAssistantMessage(
                                workspacePath = targetWs,
                                text = "⚠ ${outcome.reason}",
                                providerLabel = uiText("Ortak Ekip"),
                            )
                        }
                    }
                    val next = synchronized(snapshotLock) { workspaceSnapshots[targetWs]?.queuedPrompts?.firstOrNull() }
                    finishAssistantTurnForWorkspace(targetWs, clearSending = true)
                    if (next != null && !turn.cancelled) {
                        sendFromQueue(targetWs, next)
                    }
                    refreshLocalState(force = true)
                    refreshAllProviderQuotas()
                }

                ActiveProvider.AGY -> Unit
            }
        } catch (ce: CancellationException) {
            if (turns.current(targetWs, turn)) {
                finishAssistantTurnForWorkspace(targetWs, clearSending = true, cancelled = true)
            }
            throw ce
        } catch (err: Exception) {
            if (!turns.current(targetWs, turn)) return
            val errMsg = com.antigravity.mobile.studio.clean(err.message.orEmpty()).ifBlank { uiText("Sağlayıcı yanıt veremedi.") }
            replaceLastAssistantMessage(
                workspacePath = targetWs,
                text = synchronized(snapshotLock) {
                    workspaceSnapshots[targetWs]?.messages?.lastOrNull()?.takeIf { it.role == "assistant" }
                        ?.text.orEmpty().takeIf { it.isNotBlank() }?.plus("\n\n").orEmpty()
                } + "⚠ $errMsg",
                providerLabel = activeProviderModelLabel(provider),
            )
            finishAssistantTurnForWorkspace(targetWs, clearSending = true)
            _uiState.update { it.copy(errorMessage = errMsg) }
        } finally {
            runningRoom?.let(studio::endTeam)
        }
    }

    private fun applyProviderStreamEvent(
        workspacePath: String,
        agent: Agent,
        providerLabel: String,
        event: ProviderStreamEvent,
    ) {
        val now = System.currentTimeMillis()
        when (event) {
            is ProviderStreamEvent.SessionId -> {
                if (agent == Agent.OPENCODE) return // Fresh CLI turn with bounded shared history.
                updateWorkspaceSnapshot(workspacePath) { s ->
                    if (agent == Agent.CODEX) s.copy(codexThreadId = event.id)
                    else s.copy(claudeSessionId = event.id)
                }
            }
            is ProviderStreamEvent.ModelObserved -> {
                studio.engines.liveCatalog.recordObservedModel(agent, event.modelId, uiText("{0} CLI Canlı", agent.title))
                val snap = studio.engines.liveCatalog.currentCache()
                _uiState.update {
                    it.copy(
                        codexModels = studio.engines.liveCatalog.codexModels(studio.data.profile(Agent.CODEX).api),
                        claudeModels = studio.engines.liveCatalog.claudeModels(studio.data.profile(Agent.CLAUDE).api),
                        codexModelsSource = snap.codexSource.ifBlank { it.codexModelsSource },
                        claudeModelsSource = snap.claudeSource.ifBlank { it.claudeModelsSource },
                    )
                }
            }
            is ProviderStreamEvent.ThinkingDelta -> {
                appendThinkingChunk(workspacePath, event.text + "\n", now)
            }
            is ProviderStreamEvent.TextDelta -> {
                if (event.replace) {
                    updateWorkspaceSnapshot(workspacePath) { snap ->
                        val list = snap.messages.toMutableList()
                        val last = list.lastOrNull()
                        if (last != null && last.role == "assistant") {
                            list[list.lastIndex] = last.copy(
                                text = event.text,
                                isThinkingActive = false,
                                isStreaming = true,
                                providerLabel = providerLabel,
                            )
                        }
                        snap.copy(
                            messages = list,
                            lastAgentActivityMs = now,
                            currentActivityLabel = uiText("{0} yazıyor...", agent.title),
                        )
                    }
                } else {
                    appendAssistantChunk(workspacePath, event.text, now)
                }
            }
            is ProviderStreamEvent.ToolUpdate -> {
                updateWorkspaceSnapshot(workspacePath) { snap ->
                    val list = snap.messages.toMutableList()
                    val last = list.lastOrNull()
                    if (last != null && last.role == "assistant") {
                        val tools = last.tools.toMutableList()
                        val idx = tools.indexOfFirst { it.id == event.id }
                        if (idx >= 0) {
                            val existing = tools[idx]
                            tools[idx] = existing.copy(
                                title = event.title.ifBlank { existing.title },
                                status = event.status,
                                detail = event.detail.ifBlank { existing.detail },
                            )
                        } else {
                            tools.add(
                                ToolActivityItem(
                                    id = event.id,
                                    title = event.title.ifBlank { uiText("Araç") },
                                    status = event.status,
                                    detail = event.detail,
                                )
                            )
                        }
                        list[list.lastIndex] = last.copy(
                            tools = tools,
                            isThinkingActive = false,
                            isStreaming = true,
                            providerLabel = providerLabel,
                        )
                    }
                    snap.copy(
                        messages = list,
                        lastAgentActivityMs = now,
                        currentActivityLabel = event.title.ifBlank { snap.currentActivityLabel },
                    )
                }
                val deskStatus = when (event.status) {
                    "completed" -> AgentDeskStatus.COMPLETED
                    "failed" -> AgentDeskStatus.ERROR
                    else -> AgentDeskStatus.WORKING
                }
                agentOfficeEngine.syncCoordinator(
                    workspacePath = workspacePath,
                    modelLabel = providerLabel,
                    status = AgentDeskStatus.WORKING,
                    activity = event.title.ifBlank { uiText("{0} araç çalıştırıyor...", agent.title) },
                    tokens = synchronized(snapshotLock) { workspaceSnapshots[workspacePath]?.sessionTotalTokens ?: 0L },
                )
                val toolKey = "$workspacePath:$agent:${event.id}"
                val linkedSubagent = providerSubagentByToolId[toolKey]
                if (linkedSubagent != null) {
                    val (deskId, subName, subModel) = linkedSubagent
                    val notice = when (deskStatus) {
                        AgentDeskStatus.COMPLETED -> "[done] ${event.detail.lines().firstOrNull { it.isNotBlank() }?.take(120) ?: uiText("Tamamlandı.")}"
                        AgentDeskStatus.ERROR -> "[error] ${event.detail.lines().firstOrNull { it.isNotBlank() }?.take(120) ?: uiText("Hata oluştu.")}"
                        else -> null
                    }
                    agentOfficeEngine.syncProviderWorker(
                        id = deskId,
                        name = subName,
                        role = uiText("{0} Alt Ajanı", agent.title),
                        modelName = subModel.ifBlank { providerLabel },
                        status = deskStatus,
                        task = if (deskStatus == AgentDeskStatus.WORKING) event.title else "",
                        output = event.detail.ifBlank { event.title },
                        workspacePath = workspacePath,
                        boardNotice = notice,
                    )
                    if (deskStatus != AgentDeskStatus.WORKING) {
                        providerSubagentByToolId.remove(toolKey)
                    }
                }
            }
            is ProviderStreamEvent.SubagentUpdate -> {
                val deskStatus = when (event.status) {
                    "completed" -> AgentDeskStatus.COMPLETED
                    "failed" -> AgentDeskStatus.ERROR
                    else -> AgentDeskStatus.WORKING
                }
                val resolvedModel = event.modelName.ifBlank { providerLabel }
                if (agent == Agent.CLAUDE && event.toolCallId.isNotBlank()) {
                    if (providerSubagentByToolId.size > 128) providerSubagentByToolId.clear()
                    providerSubagentByToolId["$workspacePath:$agent:${event.toolCallId}"] = Triple(event.id, event.name, resolvedModel)
                }
                val boardNotice = when (deskStatus) {
                    AgentDeskStatus.WORKING -> uiText("@{0} başlatıldı: {1}", event.name, event.task.take(120))
                    AgentDeskStatus.COMPLETED -> "[done] ${event.detail.lines().firstOrNull { it.isNotBlank() }?.take(120) ?: uiText("Tamamlandı.")}"
                    AgentDeskStatus.ERROR -> "[error] ${event.detail.lines().firstOrNull { it.isNotBlank() }?.take(120) ?: uiText("Hata oluştu.")}"
                    AgentDeskStatus.IDLE -> null
                }
                agentOfficeEngine.syncProviderWorker(
                    id = event.id,
                    name = event.name,
                    role = event.role,
                    modelName = resolvedModel,
                    status = deskStatus,
                    task = event.task,
                    output = event.detail.ifBlank { event.task },
                    workspacePath = workspacePath,
                    boardNotice = boardNotice,
                )
            }
            is ProviderStreamEvent.UsageUpdate -> {
                applyProviderUsage(workspacePath, event.inputTokens, event.outputTokens)
            }
            is ProviderStreamEvent.StatusText -> {
                updateProviderActivity(workspacePath, event.label, providerLabel)
            }
            is ProviderStreamEvent.Failure -> {
                _uiState.update { it.copy(errorMessage = event.message) }
            }
        }
    }

    private fun updateProviderActivity(workspacePath: String, label: String, modelLabel: String) {
        val now = System.currentTimeMillis()
        updateWorkspaceSnapshot(workspacePath) { it.copy(lastAgentActivityMs = now, currentActivityLabel = label) }
        val tokens = synchronized(snapshotLock) { workspaceSnapshots[workspacePath]?.sessionTotalTokens ?: 0L }
        agentOfficeEngine.syncCoordinator(
            workspacePath = workspacePath,
            modelLabel = modelLabel,
            status = AgentDeskStatus.WORKING,
            activity = label,
            tokens = tokens,
        )
    }

    private fun replaceLastAssistantMessage(
        workspacePath: String,
        text: String,
        providerLabel: String,
        inputTokens: Long = 0L,
        outputTokens: Long = 0L,
    ) {
        val now = System.currentTimeMillis()
        val total = inputTokens + outputTokens
        updateWorkspaceSnapshot(workspacePath) { snap ->
            val list = snap.messages.toMutableList()
            val last = list.lastOrNull()
            if (last != null && last.role == "assistant") {
                list[list.lastIndex] = last.copy(
                    text = text,
                    isThinkingActive = false,
                    isStreaming = false,
                    providerLabel = providerLabel,
                    inputTokens = if (inputTokens > 0L) inputTokens else last.inputTokens,
                    outputTokens = if (outputTokens > 0L) outputTokens else last.outputTokens,
                    totalTokens = if (total > 0L) total else last.totalTokens,
                )
            } else {
                list.add(
                    ChatMessage(
                        id = UUID.randomUUID().toString(),
                        role = "assistant",
                        text = text,
                        providerLabel = providerLabel,
                        inputTokens = inputTokens,
                        outputTokens = outputTokens,
                        totalTokens = total,
                    )
                )
            }
            snap.copy(
                messages = list,
                lastAgentActivityMs = now,
                sessionTotalTokens = if (total > 0L) snap.sessionTotalTokens + total else snap.sessionTotalTokens,
            )
        }
    }

    private fun applyProviderUsage(workspacePath: String, inTok: Long, outTok: Long) {
        val total = inTok + outTok
        if (total <= 0L) return
        updateWorkspaceSnapshot(workspacePath) { snap ->
            val list = snap.messages.toMutableList()
            val last = list.lastOrNull()
            if (last != null && last.role == "assistant") {
                list[list.lastIndex] = last.copy(
                    inputTokens = if (inTok > 0L) inTok else last.inputTokens,
                    outputTokens = if (outTok > 0L) outTok else last.outputTokens,
                    totalTokens = maxOf(last.totalTokens, total),
                )
            }
            snap.copy(
                messages = list,
                sessionTotalTokens = snap.sessionTotalTokens + total,
            )
        }
    }

    fun cancelActiveTurn() {
        val activeWs = _uiState.value.activeWorkspace
        val sid = _uiState.value.activeSessionId
        if (!turns.cancel(activeWs)) return
        providerJobs[activeWs]?.cancel()
        if (sid != null && isAgyAcpSessionId(sid) && _uiState.value.activeProvider == ActiveProvider.AGY) {
            permissionQueue.filter { it.sessionId == sid }.forEach { runtime.respondPermission(it.requestId, null, true) }
            showNextPermission()
            runtime.cancelTurn(sid)
        }
        _uiState.update { it.copy(currentActivityLabel = uiText("Durduruluyor…"), statusBanner = uiText("İptal istendi. Kuyruk bekletiliyor.")) }
    }

    fun respondToPermission(optionId: String?, cancelled: Boolean) {
        val req = _uiState.value.pendingPermission ?: return
        if (runtime.respondPermission(req.requestId, optionId, cancelled)) {
            runtime.sessionPermissions.record(req, optionId, cancelled)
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
                val delegation = com.antigravity.mobile.studio.Delegation.entries.firstOrNull { it.name.equals(mode,true) }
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
        viewModelScope.launch {
            selectionMutex.withLock {
                try {
                    if (agySid != null && state.authenticated && runtime.isInitialized) {
                        if (!runtime.hasSession(agySid)) {
                            val obj = runtime.resumeSession(viewModelScope, agySid, ws)
                            applySessionMetadata(obj,ws)
                        }
                        if (model != null) runtime.setModel(viewModelScope, agySid, model.id)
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
                    updateWorkspaceSnapshot(ws) { snap ->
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

    fun updateConfig(patch: JsonObject) {
        viewModelScope.launch {
            val prevAutoApprove = runtime.autoApproveAllTools
            runCatching { withContext(Dispatchers.IO) { runtime.updateConfig(patch) } }
                .onSuccess { updated ->
                    runtime.sessionPermissions.clear()
                    val newAutoApprove = updated.settings.toolPermission == "always-proceed"
                    _uiState.update {
                        it.copy(
                            config = updated,
                            selectedMode = if ("agentMode" in patch) updated.settings.agentMode else it.selectedMode,
                            statusBanner = if (newAutoApprove && !prevAutoApprove) {
                                uiText("Otomatik onay etkin. Araç kuralları ve Android izinleri geçerlidir.")
                            } else {
                                uiText("Ayarlar kaydedildi.")
                            },
                        )
                    }
                    showNextPermission()
                }
                .onFailure { err ->
                    _uiState.update { it.copy(errorMessage = uiText("Ayar hatası: {0}", err.message)) }
                }
        }
    }

    // --- Workspace, Concurrent Project Tabs, Default Agent & Token Preferences ---
    private fun ensureWorkspaceInOpenTabs(workspacePath: String) {
        if (workspacePath.isBlank()) return
        val currentOpen = _uiState.value.openWorkspaces
        if (workspacePath in currentOpen) return
        val nextOpen = (currentOpen + workspacePath).distinct()
        _uiState.update { it.copy(openWorkspaces = nextOpen) }
        viewModelScope.launch(Dispatchers.IO) {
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
        viewModelScope.launch(Dispatchers.IO) {
            val updated = runtime.updateWorkspaceContextStore { it.copy(pinnedWorkspaces = remaining) }
            _uiState.update { it.copy(workspaceContextStore = updated) }
        }
        val wasActive = _uiState.value.activeWorkspace == workspacePath
        synchronized(snapshotLock) {
            val snap = workspaceSnapshots[workspacePath]
            if (snap != null && !snap.isSendingPrompt && snap.queuedPrompts.isEmpty()) {
                workspaceSnapshots.remove(workspacePath)
            }
        }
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

        // Preserve previous workspace's live runtime snapshot (including any running turn!) before swapping
        captureActiveWorkspaceSnapshot()
        ensureWorkspaceInOpenTabs(workspacePath)

        viewModelScope.launch {
            val prevSid = _uiState.value.activeSessionId
            if (prevSid != null && isAgyAcpSessionId(prevSid) && prevWs.isNotBlank()) {
                withContext(Dispatchers.IO) { runtime.recordSessionWorkspace(prevSid, prevWs) }
            }

            val cachedSnap = synchronized(snapshotLock) { workspaceSnapshots[workspacePath] }
            if (cachedSnap != null) {
                val busySet = synchronized(snapshotLock) {
                    workspaceSnapshots.values.filter { it.isSendingPrompt }.map { it.workspacePath }.toSet()
                }
                _uiState.update {
                    it.copy(
                        activeWorkspace = workspacePath,
                        attachedExtraDirs = it.workspaceContextStore.extraWorkspaceDirs[workspacePath].orEmpty(),
                        activeSessionId = cachedSnap.sessionId,
                        activeSessionTitle = cachedSnap.sessionTitle,
                        selectedModelId = cachedSnap.modelId.ifBlank { it.defaultModelId },
                        selectedModelLabel = cachedSnap.modelLabel.ifBlank { cachedSnap.modelId.ifBlank { uiText("Varsayılan") } },
                        selectedMode = cachedSnap.mode.ifBlank { it.config.settings.agentMode },
                        messages = cachedSnap.messages,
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
            val targetSid = ctxStore.workspaceLastSession[workspacePath]?.takeIf { isAgyAcpSessionId(it) }
            val targetHistory = if (!targetSid.isNullOrBlank()) {
                withContext(Dispatchers.IO) { runtime.loadConversationHistory(targetSid) }
            } else {
                emptyList()
            }
            val targetTitle = _uiState.value.conversations.firstOrNull { it.id == targetSid }?.title.orEmpty()
            val freshSnap = WorkspaceRuntimeSnapshot(
                workspacePath = workspacePath,
                sessionId = targetSid,
                sessionTitle = targetTitle,
                messages = targetHistory,
            )
            synchronized(snapshotLock) {
                workspaceSnapshots[workspacePath] = freshSnap
            }

            _uiState.update {
                it.copy(
                    activeWorkspace = workspacePath,
                    workspaceContextStore = ctxStore,
                    activeSessionId = targetSid,
                    attachedExtraDirs = ctxStore.extraWorkspaceDirs[workspacePath].orEmpty(),
                    selectedModelId = ctxStore.defaultModelId,
                    selectedModelLabel = ctxStore.defaultModelId.ifBlank { uiText("Varsayılan") },
                    selectedMode = it.config.settings.agentMode,
                    activeSessionTitle = targetTitle,
                    messages = targetHistory,
                    isSendingPrompt = false,
                    turnStartedAtMs = 0L,
                    lastAgentActivityMs = 0L,
                    currentActivityLabel = "",
                    contextUsedTokens = 0L,
                    contextWindowTokens = 0L,
                    sessionTotalTokens = 0L,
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

            if (!targetSid.isNullOrBlank() && _uiState.value.authenticated && runtime.isInitialized) {
                if (runtime.hasSession(targetSid)) { refreshLocalState(force = true); return@launch }
                runCatching { runtime.resumeSession(viewModelScope, targetSid, workspacePath) }
                    .onSuccess { obj -> applySessionMetadata(obj, workspacePath) }
                    .onFailure {
                        runCatching { runtime.newSession(viewModelScope, workspacePath) }
                            .onSuccess { obj ->
                                applySessionMetadata(obj, workspacePath)
                                obj["sessionId"].asStringOrNull()?.let { applyDefaultAgentToSession(it) }
                            }
                    }
            } else if (_uiState.value.authenticated && runtime.isInitialized && _uiState.value.activeProvider == ActiveProvider.AGY) {
                runCatching { runtime.newSession(viewModelScope, workspacePath) }
                    .onSuccess { obj ->
                        applySessionMetadata(obj, workspacePath)
                        obj["sessionId"].asStringOrNull()?.let { applyDefaultAgentToSession(it) }
                    }
            }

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
            ActiveProvider.CODEX -> studio.data.profile(Agent.CODEX).model.ifBlank { modelId }
            ActiveProvider.CLAUDE -> studio.data.profile(Agent.CLAUDE).model.ifBlank { modelId }
            else -> modelId
        }
        val effectiveMode = when (prov) {
            ActiveProvider.OPENCODE -> _uiState.value.workspaceContextStore.openCodeMode
            ActiveProvider.CODEX -> _uiState.value.codexSandboxMode
            ActiveProvider.CLAUDE -> _uiState.value.claudePermissionMode
            else -> mode
        }
        setDefaultAgentSelection(
            provider = if (prov == ActiveProvider.TEAM) ActiveProvider.AGY else prov,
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
        viewModelScope.launch {
            val updated = withContext(Dispatchers.IO) {
                runtime.updateWorkspaceContextStore {
                    it.copy(
                        defaultProviderId = provider.id,
                        defaultModelId = modelId,
                        defaultEffort = effort,
                        defaultAgentMode = mode,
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
        viewModelScope.launch {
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
        viewModelScope.launch {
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
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) { runtime.createProjectWithTemplate(name, template) }
            res.onSuccess { dir ->
                selectWorkspace(dir.absolutePath)
                _uiState.update { it.copy(statusBanner = uiText("Proje oluşturuldu: {0}", dir.name)) }
            }.onFailure { err ->
                _uiState.update { it.copy(errorMessage = err.message) }
            }
        }
    }

    fun cloneGitRepo(repoUrl: String, folderName: String = "") {
        val url = repoUrl.trim()
        if (url.isBlank()) return
        viewModelScope.launch {
            _uiState.update { it.copy(isRunningTermuxCmd = true, errorMessage = null, statusBanner = uiText("Git deposu klonlanıyor...")) }
            val inferred = folderName.trim().ifBlank {
                url.substringAfterLast('/').removeSuffix(".git").ifBlank { "cloned-repo" }
            }.replace(Regex("[^a-zA-Z0-9._-]"), "-")
            val targetDir = File(runtime.projectsDir, inferred)
            val cmd = "git clone \"$url\" \"${targetDir.absolutePath}\""
            val res = termuxManager.runBashCommand(cmd, cwd = runtime.projectsDir.absolutePath, extraEnv = proxyEnvMap(), timeoutSec = 240)
            _uiState.update { it.copy(isRunningTermuxCmd = false) }
            if (res.exitCode == 0 && targetDir.exists()) {
                selectWorkspace(targetDir.absolutePath)
                _uiState.update { it.copy(statusBanner = uiText("Repo klonlandı: {0}", targetDir.name)) }
            } else {
                _uiState.update { it.copy(errorMessage = uiText("Git clone başarısız: {0}", res.output.take(300))) }
            }
        }
    }

    fun renameProjectFolder(oldPath: String, newName: String) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) { runtime.renameProjectFolder(oldPath, newName) }
            res.onSuccess { newPath ->
                val wasActive = _uiState.value.activeWorkspace == oldPath
                synchronized(snapshotLock) {
                    workspaceSnapshots.remove(oldPath)?.let { oldSnap ->
                        workspaceSnapshots[newPath] = oldSnap.copy(workspacePath = newPath)
                    }
                }
                val updatedStore = withContext(Dispatchers.IO) { runtime.readWorkspaceContextStore() }
                _uiState.update { s ->
                    val nextOpen = s.openWorkspaces.map { if (it == oldPath) newPath else it }.distinct()
                    val nextBusy = s.busyWorkspaces.map { if (it == oldPath) newPath else it }.toSet()
                    s.copy(
                        workspaceContextStore = updatedStore,
                        activeWorkspace = if (wasActive) newPath else s.activeWorkspace,
                        openWorkspaces = nextOpen,
                        busyWorkspaces = nextBusy,
                        defaultWorkspace = updatedStore.defaultWorkspace.ifBlank { s.defaultWorkspace },
                        statusBanner = uiText("Proje yeniden adlandırıldı: {0}", newPath.substringAfterLast('/')),
                    )
                }
                refreshLocalState(force = true)
            }.onFailure { err ->
                _uiState.update { it.copy(errorMessage = err.message) }
            }
        }
    }

    fun deleteProjectFolder(path: String) {
        deleteProjectFolders(listOf(path))
    }

    fun deleteProjectFolders(paths: Collection<String>) {
        val targets = paths.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        if (targets.isEmpty()) return
        viewModelScope.launch {
            val deletedPaths = mutableListOf<String>()
            var firstError: String? = null
            val remoteSyncedCount = withContext(Dispatchers.IO) {
                var synced = 0
                targets.forEach { path ->
                    val projectId = runCatching { runtime.findProjectIdForWorkspace(path) }.getOrNull()
                    val relatedConvIds = runCatching {
                        runtime.listConversations()
                            .filter { it.workspacePath == path || (!projectId.isNullOrBlank() && it.projectId == projectId) }
                            .map { it.id }
                    }.getOrDefault(emptyList())

                    val res = runtime.deleteProjectFolder(path)
                    res.onSuccess {
                        deletedPaths.add(path)
                        if (relatedConvIds.isNotEmpty()) {
                            runtime.deleteConversations(relatedConvIds)
                            relatedConvIds.forEach { cid ->
                                runCatching { quotaClient.deleteRemoteConversation(cid) }
                            }
                        }
                        if (!projectId.isNullOrBlank()) {
                            if (runCatching { quotaClient.deleteRemoteProject(projectId) }.getOrDefault(false)) {
                                synced++
                            }
                        }
                    }.onFailure { err ->
                        if (firstError == null) firstError = err.message
                    }
                }
                synced
            }

            if (deletedPaths.isEmpty()) {
                _uiState.update { it.copy(errorMessage = firstError ?: uiText("Proje silinemedi.")) }
                return@launch
            }

            val deletedSet = deletedPaths.toSet()
            val wasActive = _uiState.value.activeWorkspace in deletedSet
            val fallbackWs = runtime.projectsDir.absolutePath
            synchronized(snapshotLock) {
                deletedPaths.forEach { workspaceSnapshots.remove(it) }
            }
            val updatedStore = withContext(Dispatchers.IO) { runtime.readWorkspaceContextStore() }
            val banner = when {
                deletedPaths.size == 1 -> {
                    val name = deletedPaths.first().substringAfterLast('/')
                    if (remoteSyncedCount > 0) uiText("Proje silindi (uzak senkronize): {0}", name) else uiText("Proje silindi: {0}", name)
                }
                else -> {
                    if (remoteSyncedCount > 0) uiText("{0} proje silindi (uzak senkronize).", deletedPaths.size) else uiText("{0} proje silindi.", deletedPaths.size)
                }
            }
            _uiState.update { s ->
                val nextOpen = s.openWorkspaces.filterNot { it in deletedSet }.ifEmpty { listOf(fallbackWs) }
                val nextBusy = s.busyWorkspaces - deletedSet
                s.copy(
                    workspaceContextStore = updatedStore,
                    activeWorkspace = if (wasActive) fallbackWs else s.activeWorkspace,
                    openWorkspaces = nextOpen,
                    busyWorkspaces = nextBusy,
                    defaultWorkspace = updatedStore.defaultWorkspace.ifBlank { fallbackWs },
                    activeSessionId = if (wasActive) null else s.activeSessionId,
                    activeSessionTitle = if (wasActive) "" else s.activeSessionTitle,
                    messages = if (wasActive) emptyList() else s.messages,
                    queuedPrompts = if (wasActive) emptyList() else s.queuedPrompts,
                    filePreview = if (wasActive) null else s.filePreview,
                    statusBanner = banner,
                    errorMessage = firstError,
                )
            }
            refreshLocalState(force = true)
        }
    }

    fun createNewFile(dirPath: String, fileName: String) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) { runtime.createTextFile(dirPath, fileName) }
            res.onSuccess { f ->
                loadWorkspaceTree(dirPath)
                openFilePreview(f.absolutePath)
                _uiState.update { it.copy(statusBanner = uiText("Dosya oluşturuldu: {0}", f.name)) }
            }.onFailure { err ->
                _uiState.update { it.copy(errorMessage = err.message) }
            }
        }
    }

    fun createNewFolder(dirPath: String, folderName: String) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) { runtime.createFolder(dirPath, folderName) }
            res.onSuccess { f ->
                loadWorkspaceTree(dirPath)
                _uiState.update { it.copy(statusBanner = uiText("Klasör oluşturuldu: {0}", f.name)) }
            }.onFailure { err ->
                _uiState.update { it.copy(errorMessage = err.message) }
            }
        }
    }

    fun saveFileContent(path: String, content: String) {
        viewModelScope.launch {
            val original = _uiState.value.filePreview?.takeIf { it.path == path && !it.truncated } ?: return@launch
            try {
                val preview = withContext(Dispatchers.IO) {
                    runtime.writeTextFile(path, content, original.content).getOrThrow()
                    runtime.readTextFile(path)
                }
                _uiState.update { if (it.filePreview == original) it.copy(filePreview = preview, statusBanner = uiText("Dosya kaydedildi ✓")) else it }
                refreshLocalState(force = true)
            } catch (err: Exception) {
                if (err is kotlinx.coroutines.CancellationException) throw err
                _uiState.update { it.copy(errorMessage = uiText("Kaydetme hatası: {0}", err.message)) }
            }
        }
    }

    fun deleteFileOrFolder(path: String) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) { runtime.deleteFileOrFolder(path) }
            res.onSuccess {
                val currentDir = _uiState.value.workspaceTree.path.ifBlank { _uiState.value.activeWorkspace }
                val closingPreview = _uiState.value.filePreview?.path == path
                if (closingPreview) _uiState.update { it.copy(filePreview = null) }
                loadWorkspaceTree(currentDir)
                refreshLocalState(force = true)
                _uiState.update { it.copy(statusBanner = uiText("Silindi: {0}", path.substringAfterLast('/'))) }
            }.onFailure { err ->
                _uiState.update { it.copy(errorMessage = err.message) }
            }
        }
    }

    // --- Conversation Management ---
    fun resolveChatDeletion(confirm: Boolean) {
        val id = _uiState.value.pendingChatDeletion ?: return
        _uiState.update { it.copy(pendingChatDeletion = null) }
        if (confirm && id == _uiState.value.activeSessionId) deleteConversation(id)
    }

    fun deleteConversation(conversationId: String) {
        deleteConversations(listOf(conversationId))
    }

    fun deleteConversations(conversationIds: Collection<String>) {
        val ids = conversationIds.map { it.trim() }.filter { it.matches(Regex("[a-zA-Z0-9_][a-zA-Z0-9_-]*")) }.distinct()
        captureActiveWorkspaceSnapshot()
        if (synchronized(snapshotLock) { workspaceSnapshots.values.any { it.sessionId in ids && (it.isSendingPrompt || it.queuedPrompts.isNotEmpty()) } }) {
            _uiState.update { it.copy(errorMessage = uiText("Çalışan veya sırada mesajı olan sohbet silinemez.")) }
            return
        }
        if (ids.isEmpty()) return
        viewModelScope.launch {
            val (deletedCount, remoteSyncedCount) = withContext(Dispatchers.IO) {
                val localDeleted = runtime.deleteConversations(ids)
                var remoteOk = 0
                ids.forEach { cid ->
                    if (runCatching { quotaClient.deleteRemoteConversation(cid) }.getOrDefault(false)) {
                        remoteOk++
                    }
                }
                localDeleted to remoteOk
            }
            if (deletedCount > 0) {
                val idSet = ids.toSet()
                val wasActive = _uiState.value.activeSessionId in idSet
                synchronized(snapshotLock) {
                    workspaceSnapshots.entries.forEach { (ws, snap) ->
                        if (snap.sessionId in idSet) {
                            workspaceSnapshots[ws] = snap.copy(
                                queuedPrompts = emptyList(),
                                sessionId = null,
                                sessionTitle = "",
                                messages = emptyList(),
                            )
                        }
                    }
                }
                val updatedStore = withContext(Dispatchers.IO) { runtime.readWorkspaceContextStore() }
                val banner = when {
                    deletedCount == 1 -> if (remoteSyncedCount > 0) uiText("Sohbet silindi (uzak senkronize).") else uiText("Sohbet silindi.")
                    else -> if (remoteSyncedCount > 0) uiText("{0} sohbet silindi (uzak senkronize).", deletedCount) else uiText("{0} sohbet silindi.", deletedCount)
                }
                _uiState.update { s ->
                    s.copy(
                        workspaceContextStore = updatedStore,
                        activeSessionId = if (wasActive) null else s.activeSessionId,
                        activeSessionTitle = if (wasActive) "" else s.activeSessionTitle,
                        messages = if (wasActive) emptyList() else s.messages,
                        queuedPrompts = if (wasActive) emptyList() else s.queuedPrompts,
                        statusBanner = banner,
                    )
                }
                officialRemoteManager.restartIfRunning(viewModelScope)
                refreshLocalState(force = true)
            }
        }
    }

    private val mcpMutex = Mutex()

    private fun changeMcp(message: String, edit: () -> List<McpServerItem>) {
        viewModelScope.launch {
            mcpMutex.withLock {
                try {
                    val servers = withContext(Dispatchers.IO) { edit() }
                    _uiState.update { state ->
                        state.copy(
                            customizations = state.customizations.copy(mcpServers = servers),
                            statusBanner = message + if (runtime.isAcpProcessAlive()) uiText(" Uygulamak için motoru yeniden başlatın.") else "",
                        )
                    }
                } catch (err: Exception) {
                    if (err is kotlinx.coroutines.CancellationException) throw err
                    _uiState.update { it.copy(errorMessage = err.message ?: uiText("MCP kaydedilemedi.")) }
                }
            }
        }
    }

    fun setMcpServerEnabled(name: String, enabled: Boolean) =
        changeMcp(uiText("MCP ayarı kaydedildi: {0}.", name)) { runtime.setMcpServerEnabled(name, enabled) }

    fun saveMcpServer(item: McpServerItem) =
        changeMcp(uiText("MCP kaydedildi: {0}.", item.name.trim())) { runtime.upsertMcpServer(item) }

    fun deleteMcpServer(name: String) =
        changeMcp(uiText("MCP silindi: {0}.", name)) { runtime.deleteMcpServer(name) }

    fun importMcpConfigJson(rawJson: String) =
        changeMcp(uiText("MCP yapılandırması içe aktarıldı.")) { runtime.importMcpConfigJson(rawJson).getOrThrow() }

    fun renameConversation(conversationId: String, newTitle: String) {
        viewModelScope.launch {
            val updated = withContext(Dispatchers.IO) { runtime.renameConversation(conversationId, newTitle) }
            _uiState.update { s ->
                s.copy(
                    workspaceContextStore = updated,
                    activeSessionTitle = if (s.activeSessionId == conversationId) newTitle.trim() else s.activeSessionTitle,
                    statusBanner = uiText("Sohbet başlığı güncellendi."),
                )
            }
            refreshLocalState(force = true)
        }
    }

    fun togglePinConversation(conversationId: String) {
        viewModelScope.launch {
            val updated = withContext(Dispatchers.IO) { runtime.togglePinConversation(conversationId) }
            _uiState.update { it.copy(workspaceContextStore = updated) }
            refreshLocalState(force = true)
        }
    }

    fun toggleStarConversation(conversationId: String) {
        viewModelScope.launch {
            val updated = withContext(Dispatchers.IO) { runtime.toggleStarConversation(conversationId) }
            _uiState.update { it.copy(workspaceContextStore = updated) }
            refreshLocalState(force = true)
        }
    }

    fun toggleArchiveConversation(conversationId: String) {
        viewModelScope.launch {
            val updated = withContext(Dispatchers.IO) { runtime.toggleArchiveConversation(conversationId) }
            _uiState.update { it.copy(workspaceContextStore = updated) }
            refreshLocalState(force = true)
        }
    }

    fun exportCurrentConversation() {
        val msgs = _uiState.value.messages
        if (msgs.isEmpty()) {
            _uiState.update { it.copy(statusBanner = uiText("Dışa aktarılacak mesaj yok.")) }
            return
        }
        viewModelScope.launch {
            val ws = _uiState.value.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath }
            val title = _uiState.value.activeSessionTitle.ifBlank { "sohbet" }
            val outFile = withContext(Dispatchers.IO) { runtime.exportConversationMarkdown(msgs, title, ws) }
            _uiState.update { it.copy(statusBanner = uiText("Sohbet dışa aktarıldı: {0}", outFile.name)) }
            refreshLocalState(force = true)
        }
    }

    private fun copyLastReplyToClipboard(args: String = "") {
        val cleanArg = args.trim().lowercase()
        val reply = when {
            cleanArg == "btw" -> _uiState.value.lastBtwAnswer.takeIf { it.isNotBlank() }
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
        val cm = getApplication<Application>().getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(uiText("Model Studio Yanıtı"), reply))
        _uiState.update { it.copy(statusBanner = uiText("Yanıt panoya kopyalandı ✓")) }
    }

    private fun runSinglePromptWithTemporaryModel(tempModel: ModelQuotaItem, promptText: String) {
        val state = _uiState.value
        if (state.isSendingPrompt || state.selectedModelId.isBlank()) {
            _uiState.update { it.copy(errorMessage = uiText("Tek seferlik model için etkin model seçin ve çalışan görevin bitmesini bekleyin.")) }
            return
        }
        dispatchPromptNow(promptText, state.pendingImages, state.pendingFiles, temporaryModel = tempModel)
    }

    // --- Interactive Mobile Skill Sheets & Actions ---
    fun openBtwSheet(initialQuery: String = "") {
        _uiState.update { it.copy(showBtwSheet = true) }
        if (initialQuery.isNotBlank()) {
            sendBtwQuestion(initialQuery)
        }
    }

    fun closeBtwSheet() {
        _uiState.update { it.copy(showBtwSheet = false) }
    }

    fun clearBtwMessages() {
        btwJob?.cancel()
        btwSessionId = null
        btwSyncedSessionId = null
        btwSyncedMessageCount = 0
        _uiState.update { it.copy(btwMessages = emptyList(), btwSending = false, lastBtwAnswer = "") }
    }

    fun promoteBtwToMainChat(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        closeBtwSheet()
        sendPrompt(clean)
    }

    fun sendBtwQuestion(query: String) {
        val clean = query.trim()
        if (clean.isEmpty()) return
        val snap = _uiState.value
        val ws = snap.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath }
        val activeSid = snap.activeSessionId
        if (btwSyncedSessionId != activeSid || btwSessionId?.let { !runtime.hasSession(it) } == true) {
            btwSessionId = null
            btwSyncedSessionId = activeSid
            btwSyncedMessageCount = 0
        }
        val needContext = (btwSessionId == null) || (btwSyncedMessageCount < snap.messages.size)
        val composedBtwPrompt = buildBtwContextPrompt(
            question = clean,
            workspace = ws,
            sessionTitle = snap.activeSessionTitle,
            currentActivity = snap.currentActivityLabel,
            recentMessages = snap.messages,
            includeContext = needContext,
        )
        val syncedCountSnapshot = snap.messages.size

        val userMsg = ChatMessage(id = UUID.randomUUID().toString(), role = "user", text = clean)
        val assistantPlaceholder = ChatMessage(
            id = UUID.randomUUID().toString(),
            role = "assistant",
            isStreaming = true,
        )
        _uiState.update {
            it.copy(
                btwMessages = it.btwMessages + userMsg + assistantPlaceholder,
                btwSending = true,
            )
        }
        btwJob?.cancel()
        btwJob = viewModelScope.launch {
            try {
                val activeProvider = _uiState.value.activeProvider
                if (activeProvider in setOf(ActiveProvider.CODEX,ActiveProvider.CLAUDE,ActiveProvider.OPENCODE)) {
                    val agent = Agent.valueOf(activeProvider.name)
                    val profile = studio.data.profile(agent)
                    val effort = if (agent == Agent.OPENCODE) _uiState.value.workspaceContextStore.openCodeEffort else if (agent == Agent.CODEX) _uiState.value.codexReasoningEffort else _uiState.value.claudeReasoningEffort
                    val answerText = if (profile.api) {
                        providerRunner.runApiDirect(
                            agent = agent,
                            profile = profile,
                            prompt = composedBtwPrompt,
                            history = emptyList(),
                            images = emptyList(),
                            workspacePath = ws,
                            effort = effort,
                        ).text
                    } else {
                        studio.engines.generate(agent, profile, composedBtwPrompt, AgentRunOptions(effort = effort, workspaceDir = File(ws))).text
                    }
                    _uiState.update { s ->
                        val list = s.btwMessages.toMutableList()
                        if (list.isNotEmpty() && list.last().role == "assistant") {
                            list[list.lastIndex] = list.last().copy(text = answerText, isStreaming = false)
                        }
                        s.copy(btwMessages = list, lastBtwAnswer = answerText, btwSending = false)
                    }
                    btwSyncedMessageCount = syncedCountSnapshot
                    return@launch
                }
                if (activeProvider == ActiveProvider.TEAM) {
                    val best = studio.room.leader?.takeIf { it in studio.available() }
                        ?: studio.available().firstOrNull()
                        ?: throw IllegalStateException(uiText("Yan soru için bağlı bir sağlayıcı bulunamadı."))
                    val effort = when (best) {
                        Agent.CODEX -> _uiState.value.codexReasoningEffort
                        Agent.CLAUDE -> _uiState.value.claudeReasoningEffort
                        Agent.OPENCODE -> _uiState.value.workspaceContextStore.openCodeEffort
                        Agent.AGY -> _uiState.value.config.settings.effort
                    }
                    val answerText = studio.engines.generate(best, studio.data.profile(best), composedBtwPrompt, AgentRunOptions(effort = effort, workspaceDir = File(ws))).text
                    _uiState.update { s ->
                        val list = s.btwMessages.toMutableList()
                        if (list.isNotEmpty() && list.last().role == "assistant") {
                            list[list.lastIndex] = list.last().copy(text = answerText, isStreaming = false)
                        }
                        s.copy(btwMessages = list, lastBtwAnswer = answerText, btwSending = false)
                    }
                    btwSyncedMessageCount = syncedCountSnapshot
                    return@launch
                }
                val sid = btwSessionId ?: run {
                    val obj = runtime.newSession(viewModelScope, ws)
                    val created = obj["sessionId"].asStringOrNull()
                        ?: throw IllegalStateException(uiText("Yan oturum açılamadı"))
                    btwSessionId = created
                    btwSyncedSessionId = activeSid
                    val modelId = _uiState.value.selectedModelId
                    if (modelId.isNotBlank()) {
                        runCatching { runtime.setModel(viewModelScope, created, modelId) }
                    }
                    created
                }
                runtime.sendPrompt(
                    scope = viewModelScope,
                    sessionId = sid,
                    text = composedBtwPrompt,
                    capabilities = toolContext(sid),
                    extraDirs = _uiState.value.attachedExtraDirs,
                )
                btwSyncedMessageCount = syncedCountSnapshot
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (err: Throwable) {
                _uiState.update { s ->
                    val list = s.btwMessages.toMutableList()
                    if (list.isNotEmpty() && list.last().role == "assistant") {
                        list[list.lastIndex] = list.last().copy(
                            text = list.last().text.ifBlank { uiText("Yan soru hatası: {0}", err.message) },
                            isStreaming = false,
                        )
                    }
                    s.copy(btwMessages = list, btwSending = false)
                }
                return@launch
            }
            _uiState.update { s ->
                val list = s.btwMessages.map { m ->
                    if (m.role == "assistant" && m.isStreaming) m.copy(isStreaming = false) else m
                }
                s.copy(btwMessages = list, btwSending = false)
            }
        }
    }

    fun openArtifactSheet() {
        val sid = _uiState.value.activeSessionId
        val ws = _uiState.value.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath }
        viewModelScope.launch {
            val items = withContext(Dispatchers.IO) { runtime.listArtifactsForSession(sid, ws) }
            _uiState.update { it.copy(artifacts = items, showArtifactSheet = true) }
        }
    }

    fun closeArtifactSheet() {
        _uiState.update { it.copy(showArtifactSheet = false) }
    }

    fun openCodeSearchSheet(initialQuery: String = "") {
        _uiState.update { it.copy(showCodeSearchSheet = true, codeSearchQuery = initialQuery) }
        if (initialQuery.isNotBlank()) {
            runCodeSearch(initialQuery)
        }
    }

    fun closeCodeSearchSheet() {
        _uiState.update { it.copy(showCodeSearchSheet = false) }
    }

    fun runCodeSearch(query: String) {
        val clean = query.trim()
        _uiState.update { it.copy(codeSearchQuery = query, isSearchingCode = clean.isNotBlank()) }
        if (clean.isBlank()) {
            _uiState.update { it.copy(codeSearchResults = emptyList(), isSearchingCode = false) }
            return
        }
        val ws = _uiState.value.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath }
        val dirs = listOf(ws) + _uiState.value.attachedExtraDirs
        viewModelScope.launch {
            val matches = withContext(Dispatchers.IO) { runtime.searchCodeInDirectories(dirs, clean) }
            _uiState.update { it.copy(codeSearchResults = matches, isSearchingCode = false) }
        }
    }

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

    private fun createBranch(ws: String, history: List<ChatMessage>) {
        val source = _uiState.value
        if (!canReplaceSession(ws) || !canReplaceSession(source.activeWorkspace)) return
        val context = history.filter { it.role in setOf("user", "assistant") && it.text.isNotBlank() }
            .takeLast(16).joinToString("\n") { "${it.role}: ${it.text.take(1500)}" }
        viewModelScope.launch {
            captureActiveWorkspaceSnapshot()
            val provider = source.activeProvider
            val useAgyBranch = provider == ActiveProvider.AGY && runtime.isInitialized && runtime.hasSavedOAuthToken()
            if (!useAgyBranch) {
                val localSid = "${provider.id}-${UUID.randomUUID().toString().take(8)}"
                ensureWorkspaceInOpenTabs(ws)
                val title = source.activeSessionTitle.ifBlank { uiText("Sohbet") } + uiText(" (Dal)")
                updateWorkspaceSnapshot(ws) { snap ->
                    snap.copy(
                        sessionId = localSid,
                        sessionTitle = title,
                        messages = history,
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
                        messages = history,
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
                val obj = runtime.newSession(viewModelScope, ws)
                if (source.activeSessionId != _uiState.value.activeSessionId || source.activeWorkspace != _uiState.value.activeWorkspace ||
                    !canReplaceSession(ws) || !canReplaceSession(source.activeWorkspace)) return@launch
                val sid = obj["sessionId"].asStringOrNull() ?: error(uiText("Yeni oturum kimliği eksik"))
                ensureWorkspaceInOpenTabs(ws)
                val title = source.activeSessionTitle.ifBlank { uiText("Sohbet") } + uiText(" (Dal)")
                val target = synchronized(snapshotLock) { workspaceSnapshots[ws] }
                _uiState.update { s ->
                    s.copy(activeWorkspace = ws, activeSessionId = sid, activeSessionTitle = title,
                        attachedExtraDirs = s.workspaceContextStore.extraWorkspaceDirs[ws].orEmpty(),
                        messages = history, contextUsedTokens = 0L, sessionTotalTokens = 0L,
                        pendingImages = target?.pendingImages.orEmpty(), pendingFiles = target?.pendingFiles.orEmpty(),
                        queuedPrompts = emptyList(), filePreview = null,
                        statusBanner = uiText("Yeni dal açıldı. Kaynak sohbet ve dosyalar korundu."))
                }
                applySessionMetadata(obj, ws)
                if (context.isNotBlank()) {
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
        viewModelScope.launch {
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
        viewModelScope.launch {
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
        viewModelScope.launch {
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

    private fun appendContextSummaryMessage() {
        val s = _uiState.value
        val activeWs = s.activeWorkspace
        val snap = synchronized(snapshotLock) { workspaceSnapshots[activeWs] }
        val contextMsg = buildString {
            appendLine(uiText("**Model Studio Bağlam Özeti (`/context`)**"))
            appendLine(uiText("- **Sağlayıcı & Model:** `{0}`", activeProviderModelLabel(s.activeProvider)))
            appendLine(uiText("- **Çalışma Alanı:** `{0}`", activeWs.ifBlank { "-" }))
            if (s.attachedExtraDirs.isNotEmpty()) {
                appendLine(uiText("- **Ek Dizinler (`/add-dir`):** {0}", s.attachedExtraDirs.joinToString(", ") { "`$it`" }))
            }
            appendLine(uiText("- **Mesaj Sayısı:** `{0}` • **Token:** `{1}/{2}` (Toplam: `{3}`)", s.messages.size, s.contextUsedTokens, s.contextWindowTokens, s.sessionTotalTokens))
            when (s.activeProvider) {
                ActiveProvider.CODEX -> appendLine(uiText("- **Codex Oturum / Sandbox:** Thread `{0}` • Sandbox `{1}` • Efor `{2}`", snap?.codexThreadId ?: "yeni", s.codexSandboxMode, s.codexReasoningEffort.ifBlank { uiText("varsayılan") }))
                ActiveProvider.CLAUDE -> appendLine(uiText("- **Claude Oturum / İzin:** Oturum `{0}` • İzin `{1}` • Efor `{2}`", snap?.claudeSessionId ?: "yeni", s.claudePermissionMode, s.claudeReasoningEffort.ifBlank { uiText("varsayılan") }))
                ActiveProvider.AGY -> appendLine(uiText("- **Antigravity ACP:** Oturum `{0}` • Mod `{1}`", s.activeSessionId ?: "yeni", s.selectedMode))
                ActiveProvider.OPENCODE -> appendLine(activeProviderModelLabel(s.activeProvider))
                ActiveProvider.TEAM -> appendLine(uiText("- **Ortak Ekip:** Mod `{0}` • Hazır Ajanlar: `{1}`", studio.room.mode.title, studio.available().joinToString { it.title }.ifBlank { "yok" }))
            }
            appendLine(uiText("- **Uygulama İçi Tarayıcı:** `{0}` (`{1}`)", if (s.splitPreviewInChat) uiText("Açık") else uiText("Kapalı"), s.previewUrl))
            appendLine(uiText("- **Yüklü Skill / MCP:** `{0}` skill • `{1}` MCP sunucusu", s.customizations.skills.size, s.customizations.mcpServers.size))
        }.trim()
        _uiState.update {
            it.copy(
                messages = it.messages + ChatMessage(
                    id = UUID.randomUUID().toString(),
                    role = "system",
                    text = contextMsg,
                )
            )
        }
    }

    private fun looksLikeBrowserTarget(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.contains(' ') || trimmed.contains('\n')) return false
        val portOnly = trimmed.toIntOrNull()
        if (portOnly != null && portOnly in 1..65535) return true
        val lower = trimmed.lowercase()
        return lower.startsWith("http://") ||
            lower.startsWith("https://") ||
            lower.startsWith("file://") ||
            lower.startsWith("localhost") ||
            lower.startsWith("127.0.0.1") ||
            Regex("""^[a-z0-9-]+(\.[a-z0-9-]+)+(:\d+)?(/.*)?$""").matches(lower)
    }

    private fun appendSystemStatusMessage() {
        val s = _uiState.value
        val statusMsg = buildString {
            appendLine(uiText("**Model Studio Durumu**"))
            appendLine(uiText("- **Aktif Sağlayıcı:** `{0}`", activeProviderModelLabel(s.activeProvider)))
            appendLine(uiText("- **Bağlı Sağlayıcılar:** Codex `{0}` • Claude `{1}` • Antigravity `{2}`", if (isProviderReady(ActiveProvider.CODEX)) uiText("Hazır") else uiText("Bağlı değil"), if (isProviderReady(ActiveProvider.CLAUDE)) uiText("Hazır") else uiText("Bağlı değil"), if (isProviderReady(ActiveProvider.AGY)) uiText("Hazır") else uiText("Bağlı değil")))
            appendLine(uiText("- **Çalışma Alanı:** `{0}`", s.activeWorkspace))
            appendLine(uiText("- **Kabuk Ortamı:** `{0}` • ARM64: `{1}`", s.activeShellRuntime.label, if (studio.nativeArm) uiText("Evet") else uiText("Hayır")))
            appendLine(uiText("- **Token:** Oturum `{0}` • Bağlam `{1}/{2}`", s.sessionTotalTokens, s.contextUsedTokens, s.contextWindowTokens))
            appendLine(uiText("- **Yetki:** `{0}` • Pil: `{1}` • Bildirim: `{2}`", s.privilege.mode.label, if (s.privilege.batteryUnrestricted) uiText("Kısıtlamasız") else uiText("Kısıtlı"), if (s.privilege.notificationsGranted) uiText("Açık") else uiText("Kapalı")))
        }.trim()
        _uiState.update {
            it.copy(
                messages = it.messages + ChatMessage(
                    id = UUID.randomUUID().toString(),
                    role = "system",
                    text = statusMsg,
                )
            )
        }
    }

    private fun runDoctorDiagnostics() {
        viewModelScope.launch {
            _uiState.update { it.copy(statusBanner = uiText("Sistem tanılaması (/doctor) çalıştırılıyor...")) }
            val dnsDiag = withContext(Dispatchers.IO) { controlServer.dnsResolver.diagnose("oauth2.googleapis.com") }
            val termuxTest = if (studio.nativeArm) termuxManager.runSelfTest() else null
            val ubuntuReady = termuxManager.isUbuntuInstalled()
            val priv = privilegeEngine.inspectPrivileges(probeRoot = false)
            val report = buildString {
                appendLine(uiText("**Model Studio /doctor Tanılama Raporu**"))
                appendLine(uiText("- **Mimari:** `{0}`", if (studio.nativeArm) uiText("ARM64 (Yerel CLI destekli) ✓") else uiText("ARM64 değil (API modu destekli)")))
                appendLine(uiText("- **Codex:** `{0}`", if (isProviderReady(ActiveProvider.CODEX)) uiText("Hazır ✓") else studio.engines.packages.progress(Agent.CODEX)))
                appendLine(uiText("- **Claude:** `{0}`", if (isProviderReady(ActiveProvider.CLAUDE)) uiText("Hazır ✓") else studio.engines.packages.progress(Agent.CLAUDE)))
                appendLine(uiText("- **Antigravity:** `{0}`", if (isProviderReady(ActiveProvider.AGY)) uiText("Hazır ✓") else if (runtime.isBinaryReady()) uiText("Google girişi bekliyor") else uiText("İkili yok")))
                appendLine(uiText("- **DNS / Ağ:** `{0}`", dnsDiag))
                appendLine(uiText("- **Gömülü Termux:** `{0}`", when { termuxTest == null -> uiText("ARM64 gerekli"); termuxTest.exitCode == 0 -> uiText("Hazır ✓"); else -> uiText("Sorunlu ({0})", termuxTest.exitCode) }))
                appendLine(uiText("- **PRoot Ubuntu (glibc):** `{0}`", if (ubuntuReady) uiText("Kurulu ✓") else uiText("Kurulu değil")))
                appendLine(uiText("- **Yetki Modu:** `{0}`", priv.mode.label))
                appendLine(uiText("- **Pil Optimizasyonu:** `{0}`", if (priv.batteryUnrestricted) uiText("Kısıtlamasız ✓") else uiText("Kısıtlı ⚠ (Arka plan kesilebilir)")))
                appendLine(uiText("- **Bildirim İzni:** `{0}`", if (priv.notificationsGranted) uiText("İzinli ✓") else uiText("Kapalı ⚠")))
                appendLine(uiText("- **Tüm Dosyalar:** `{0}`", if (priv.allFilesGranted) uiText("İzinli ✓") else uiText("Kapalı")))
                appendLine(uiText("- **Ön Plan Motor Servisi:** `{0}`", if (AntigravityEngineService.isRunning) uiText("Aktif ✓") else uiText("Pasif")))
            }.trim()
            _uiState.update {
                it.copy(
                    privilege = priv,
                    statusBanner = null,
                    messages = it.messages + ChatMessage(
                        id = UUID.randomUUID().toString(),
                        role = "system",
                        text = report,
                    ),
                )
            }
        }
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

    fun setPreviewUrl(url: String) {
        val clean = normalizePreviewUrl(url)
        _uiState.update { it.copy(previewUrl = clean) }
        viewModelScope.launch(Dispatchers.IO) {
            runtime.updateWorkspaceContextStore { it.copy(lastPreviewUrl = clean) }
        }
    }

    private fun normalizePreviewUrl(raw: String): String =
        com.antigravity.mobile.ui.workspace.normalizeInAppPreviewUrl(raw)

    fun scanLocalhostPorts() {
        viewModelScope.launch {
            _uiState.update { it.copy(isScanningPorts = true) }
            val commonPorts = listOf(3000, 3001, 4173, 4200, 5000, 5173, 5174, 8000, 8080, 8888, 9000)
            val openPorts = withContext(Dispatchers.IO) {
                coroutineScope {
                    commonPorts.map { port ->
                        async {
                            val ok = runCatching {
                                Socket().use { s ->
                                    s.connect(InetSocketAddress("127.0.0.1", port), 180)
                                    true
                                }
                            }.getOrDefault(false)
                            if (ok) port else null
                        }
                    }.awaitAll().filterNotNull()
                }
            }
            _uiState.update { it.copy(detectedLocalPorts = openPorts, isScanningPorts = false) }
        }
    }

    fun appendPreviewConsoleLog(level: String, message: String, source: String) {
        if (message.isBlank()) return
        val entry = PreviewConsoleEntry(
            id = UUID.randomUUID().toString(),
            level = level,
            message = message.take(500),
            source = source.take(120),
        )
        _uiState.update { s ->
            s.copy(previewConsoleLogs = (s.previewConsoleLogs + entry).takeLast(60))
        }
    }

    fun clearPreviewConsoleLogs() {
        _uiState.update { it.copy(previewConsoleLogs = emptyList()) }
    }

    fun sendPreviewErrorsToAgent(summary: String) {
        val clean = summary.trim()
        if (clean.isEmpty()) return
        _uiState.update { it.copy(activeTab = IdeTab.CHAT) }
        sendPrompt(uiText("WebView önizlemesinde ({0}) şu konsol hatası oluştu, inceleyip düzelt:\n```\n{1}\n```", _uiState.value.previewUrl, clean))
    }

    fun loadWorkspaceTree(path: String) {
        viewModelScope.launch {
            val tree = withContext(Dispatchers.IO) { runtime.listDirectory(path) }
            _uiState.update { it.copy(workspaceTree = tree, filePreview = null) }
        }
    }

    fun openFilePreview(path: String) {
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { runtime.readTextFile(path) } }
                .onSuccess { preview -> _uiState.update { it.copy(filePreview = preview) } }
                .onFailure { err -> _uiState.update { it.copy(errorMessage = err.message) } }
        }
    }

    fun closeFilePreview() {
        _uiState.update { it.copy(filePreview = null) }
    }

    fun openExternalTarget(target: String) {
        if (!LocalFileLinks.isWeb(target)) return openExternalFile(target)
        if (!privilegeEngine.openWebDownload(target)) {
            _uiState.update { it.copy(errorMessage = uiText("Bağlantıyı açacak tarayıcı bulunamadı.")) }
        }
    }

    fun openMediaOrFile(rawTarget: String) {
        val target = rawTarget.trim().removeSurrounding("<", ">")
        if (LocalFileLinks.isWeb(target)) {
            val ext = Uri.parse(target).lastPathSegment?.substringAfterLast('.', "")?.lowercase()
            if (ext in setOf("apk","aab","zip","7z","tar","gz","rar","pdf","doc","docx","xls","xlsx","ppt","pptx","csv","odt","ods")) {
                openExternalTarget(target)
            } else openPreviewWithUrl(target)
        } else handleFileLink(target, FileAction.OPEN)
    }

    fun openExternalFile(path: String) = handleFileLink(path, FileAction.EXTERNAL)
    fun shareLocalFile(path: String) = handleFileLink(path, FileAction.SHARE)

    private enum class FileAction { OPEN, EXTERNAL, SHARE }

    private fun handleFileLink(path: String, action: FileAction) {
        val workspace = _uiState.value.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath }
        viewModelScope.launch {
            val file = withContext(Dispatchers.IO) {
                LocalFileLinks.resolve(path, File(workspace), getApplication<Application>().filesDir)
            }
            if (workspace != _uiState.value.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath }) return@launch
            if (file != null) _uiState.update { it.copy(errorMessage = null) }
            when {
                file == null -> _uiState.update {
                    it.copy(errorMessage = uiText("Dosya bulunamadı veya erişilemiyor: {0}", path.substringAfterLast('/').take(100)))
                }
                action == FileAction.SHARE -> if (!privilegeEngine.shareLocalFile(file.path)) {
                    _uiState.update { it.copy(errorMessage = uiText("Dosya paylaşılamadı: {0}", file.name)) }
                }
                action == FileAction.OPEN && LocalFileLinks.isText(file) -> {
                    openFilePreview(file.path)
                    _uiState.update { it.copy(activeTab = IdeTab.WORKSPACE, workspaceSubTab = 1) }
                }
                !privilegeEngine.openLocalFile(file.path) -> _uiState.update {
                    it.copy(errorMessage = uiText("Dosya açılamadı. Uygun bir uygulama ve dosya erişimi gerekiyor: {0}", file.name))
                }
            }
        }
    }

    fun saveImageToDownloads(bytes: ByteArray?, sourcePath: String?, fileName: String) {
        viewModelScope.launch {
            val savedPath = withContext(Dispatchers.IO) {
                runCatching {
                    val dlDir = android.os.Environment.getExternalStoragePublicDirectory(
                        android.os.Environment.DIRECTORY_DOWNLOADS
                    ).apply { mkdirs() }
                    val safeName = fileName.ifBlank { "agy_image_${System.currentTimeMillis()}.png" }
                        .replace(Regex("[^a-zA-Z0-9._-]"), "_")
                    val outFile = File(dlDir, safeName)
                    when {
                        bytes != null && bytes.isNotEmpty() -> outFile.writeBytes(bytes)
                        !sourcePath.isNullOrBlank() -> {
                            val src = File(sourcePath.removePrefix("file://"))
                            if (!src.exists()) return@runCatching null
                            src.copyTo(outFile, overwrite = true)
                        }
                        else -> return@runCatching null
                    }
                    outFile.absolutePath
                }.getOrNull()
            }
            _uiState.update {
                if (savedPath != null) it.copy(statusBanner = uiText("İndirilenlere kaydedildi: {0} ✓", File(savedPath).name))
                else it.copy(errorMessage = uiText("Görsel İndirilenlere kaydedilemedi."))
            }
        }
    }

    fun runGitAction(action: String, commitMsg: String? = null) {
        viewModelScope.launch {
            val ws = _uiState.value.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath }
            val cmd = when (action) {
                "stage" -> "git add -A"
                "discard" -> "git checkout -- ."
                "commit" -> "git commit -m \"${(commitMsg ?: "").replace("\"", "\\\"")}\""
                else -> return@launch
            }
            val (exitCode, output) = if (termuxManager.isReady()) {
                val r = termuxManager.runBashCommand(cmd, cwd = ws, extraEnv = proxyEnvMap(), timeoutSec = 30)
                r.exitCode to r.output
            } else {
                val r = privilegeEngine.execPrivileged("cd \"$ws\" && $cmd")
                r.exitCode to r.output
            }
            _uiState.update {
                it.copy(
                    statusBanner = if (exitCode == 0) uiText("Git ({0}) tamamlandı.", action) else null,
                    errorMessage = if (exitCode != 0) output else null,
                )
            }
            refreshLocalState()
        }
    }

    fun runGitCliCommand(gitArgs: String) {
        val clean = gitArgs.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            val ws = _uiState.value.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath }
            val cmd = "git $clean"
            val res = termuxManager.runBashCommand(cmd, cwd = ws, extraEnv = proxyEnvMap(), timeoutSec = 60)
            _uiState.update {
                it.copy(
                    statusBanner = if (res.exitCode == 0) uiText("{0} tamamlandı.", cmd) else null,
                    errorMessage = if (res.exitCode != 0) res.output.take(300) else null,
                    messages = it.messages + ChatMessage(
                        id = UUID.randomUUID().toString(),
                        role = "system",
                        text = "**$ $cmd**\n```\n${res.output.ifBlank { "(exit=${res.exitCode})" }.take(2500)}\n```",
                    ),
                )
            }
            refreshLocalState(force = true)
        }
    }

    fun initGitRepo() {
        runGitCliCommand("init")
    }

    private fun proxyEnvMap(): Map<String, String> {
        val proxy = controlServer.proxyUrl ?: return emptyMap()
        return mapOf(
            "HTTP_PROXY" to proxy,
            "HTTPS_PROXY" to proxy,
            "http_proxy" to proxy,
            "https_proxy" to proxy,
            "NO_PROXY" to "127.0.0.1,localhost,::1",
            "no_proxy" to "127.0.0.1,localhost,::1",
        )
    }

    fun runTermuxCommand(command: String) {
        val clean = command.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            val ws = _uiState.value.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath }
            _uiState.update { it.copy(isRunningTermuxCmd = true) }
            appendDeviceLog("$ $clean")
            val res = termuxManager.runBashCommand(
                command = clean,
                cwd = ws,
                extraEnv = proxyEnvMap(),
                timeoutSec = 180,
            )
            appendDeviceLog(res.output.ifBlank { "(exit=${res.exitCode})" })
            _uiState.update {
                it.copy(
                    isRunningTermuxCmd = false,
                    statusBanner = if (res.exitCode == 0) uiText("Termux komutu tamamlandı.") else null,
                    errorMessage = if (res.exitCode != 0) uiText("Termux komutu hata verdi (kod={0})", res.exitCode) else null,
                )
            }
        }
    }

    fun installTermuxPackage(packageName: String) {
        val clean = packageName.trim()
        if (clean.isEmpty()) return
        runTermuxCommand("apt-get update && apt-get install -y $clean")
    }

    fun runTermuxSelfTest() {
        viewModelScope.launch {
            _uiState.update { it.copy(isRunningTermuxCmd = true, errorMessage = null) }
            appendDeviceLog(uiText(">>> Gömülü Termux Self-Test başlatılıyor..."))
            val res = termuxManager.runSelfTest()
            appendDeviceLog(res.output.ifBlank { "(exit=${res.exitCode})" })
            _uiState.update {
                it.copy(
                    isRunningTermuxCmd = false,
                    statusBanner = if (res.exitCode == 0) uiText("Termux Self-Test başarılı ✓") else null,
                    errorMessage = if (res.exitCode != 0) uiText("Termux Self-Test hata verdi (kod={0}). Konsolu inceleyin.", res.exitCode) else null,
                )
            }
        }
    }

    fun repairTermuxEnvironment() {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isRunningTermuxCmd = true,
                    errorMessage = null,
                    statusBanner = uiText("Gömülü Termux ortamı sıfırdan yeniden kuruluyor..."),
                )
            }
            appendDeviceLog(uiText(">>> Termux bootstrap yeniden çıkarılıyor..."))
            val ok = termuxManager.ensureBootstrapReady(forceReinstall = true)
            val testRes = if (ok) termuxManager.runSelfTest() else TermuxCommandResult(1, uiText("Kurulum tamamlanamadı."))
            appendDeviceLog(testRes.output)
            var aptOk = false
            if (ok && testRes.exitCode == 0) {
                _uiState.update {
                    it.copy(statusBanner = uiText("APT/DPKG paket senkronizasyonu çalışıyor..."))
                }
                appendDeviceLog(">>> dpkg --configure -a && apt-get update && apt-get -f install -y ...")
                val aptRes = termuxManager.runTermuxPostRepairAptSync(extraEnv = proxyEnvMap())
                appendDeviceLog(aptRes.output.takeLast(3000).ifBlank { "(exit=${aptRes.exitCode})" })
                aptOk = aptRes.exitCode == 0
            }
            _uiState.update {
                it.copy(
                    isRunningTermuxCmd = false,
                    statusBanner = when {
                        ok && testRes.exitCode == 0 && aptOk -> uiText("Termux ortamı onarıldı, doğrulandı ve APT senkronize edildi ✓")
                        ok && testRes.exitCode == 0 -> uiText("Termux bootstrap onarıldı (APT senkronizasyon uyarısı için konsola bakın)")
                        else -> null
                    },
                    errorMessage = if (!ok || testRes.exitCode != 0) uiText("Termux onarımı başarısız (kod={0}).", testRes.exitCode) else null,
                )
            }
        }
    }

    fun clearDeviceLogs() {
        _uiState.update { it.copy(deviceConsoleLogs = emptyList()) }
    }

    // --- Multi-Tab Terminal Sessions ---
    fun addTerminalTab(runtimeModeId: String = "termux") {
        val mode = if (runtimeModeId == ShellRuntimeMode.PROOT_UBUNTU.id) {
            if (!termuxManager.isUbuntuInstalled()) {
                _uiState.update { it.copy(errorMessage = uiText("Ubuntu terminali için önce PRoot Ubuntu ortamını kurun.")) }
                return
            }
            ShellRuntimeMode.PROOT_UBUNTU.id
        } else {
            ShellRuntimeMode.TERMUX_BIONIC.id
        }
        val num = nextTerminalTabCounter++
        val newTab = TerminalTabSession(
            id = "term-${UUID.randomUUID().toString().take(6)}",
            title = uiText("Terminal {0}", num),
            runtimeModeId = mode,
            cwd = _uiState.value.activeWorkspace,
        )
        _uiState.update { s ->
            s.copy(
                terminalTabs = s.terminalTabs + newTab,
                activeTerminalTabId = newTab.id,
            )
        }
    }

    fun selectTerminalTab(id: String) {
        _uiState.update { s ->
            if (s.terminalTabs.any { it.id == id }) s.copy(activeTerminalTabId = id) else s
        }
    }

    fun closeTerminalTab(id: String) {
        _uiState.update { s ->
            if (s.terminalTabs.size <= 1) {
                s.copy(terminalTabs = s.terminalTabs.map { if (it.id == id) it.copy(logs = emptyList()) else it })
            } else {
                val next = s.terminalTabs.filterNot { it.id == id }
                val nextActive = if (s.activeTerminalTabId == id) next.first().id else s.activeTerminalTabId
                s.copy(terminalTabs = next, activeTerminalTabId = nextActive)
            }
        }
    }

    fun runTerminalTabCommand(tabId: String, command: String) {
        val clean = command.trim()
        if (clean.isEmpty()) return
        val tab = _uiState.value.terminalTabs.firstOrNull { it.id == tabId } ?: return
        val isUbuntu = tab.runtimeModeId == ShellRuntimeMode.PROOT_UBUNTU.id
        val promptPrefix = if (isUbuntu) "ubuntu$ " else "$ "
        val ws = tab.cwd.ifBlank { _uiState.value.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath } }

        viewModelScope.launch {
            _uiState.update { s ->
                s.copy(
                    terminalTabs = s.terminalTabs.map { t ->
                        if (t.id == tabId) {
                            t.copy(isRunning = true, logs = (t.logs + "$promptPrefix$clean").takeLast(400))
                        } else t
                    }
                )
            }
            val res = if (isUbuntu) {
                termuxManager.runUbuntuCommand(command = clean, cwd = ws, extraEnv = proxyEnvMap())
            } else {
                termuxManager.runBashCommand(command = clean, cwd = ws, extraEnv = proxyEnvMap(), timeoutSec = 180)
            }
            val outText = res.output.ifBlank { "(exit=${res.exitCode})" }
            _uiState.update { s ->
                s.copy(
                    terminalTabs = s.terminalTabs.map { t ->
                        if (t.id == tabId) {
                            t.copy(isRunning = false, logs = (t.logs + outText).takeLast(400))
                        } else t
                    },
                    deviceConsoleLogs = (s.deviceConsoleLogs + "$promptPrefix$clean" + outText).takeLast(300),
                )
            }
        }
    }

    fun clearTerminalTabLogs(tabId: String) {
        _uiState.update { s ->
            s.copy(
                terminalTabs = s.terminalTabs.map { t ->
                    if (t.id == tabId) t.copy(logs = emptyList()) else t
                }
            )
        }
    }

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
        agentOfficeEngine.runDemoSimulation(viewModelScope)
    }

    fun resetOfficeToIdle() {
        agentOfficeEngine.resetAllToIdle()
    }

    // --- Remote Control (Direct Web HTTPS Tunnel + Isolated LAN Dashboard — OFF by default) ---
    fun startOfficialRemoteControl() {
        AntigravityEngineService.start(getApplication(), status = uiText("Resmî Remote Control (serve) aktif"))
        officialRemoteManager.start(viewModelScope, "antigravity-mobile")
    }

    fun stopOfficialRemoteControl() {
        viewModelScope.launch { officialRemoteManager.stop() }
    }

    fun refreshOfficialRemoteControl() {
        viewModelScope.launch {
            officialRemoteManager.refreshStatus()
            syncOfficialRemoteArtifactsOnce(force = true)
        }
    }

    private fun ensureOfficialRemoteLiveSyncRunning() {
        if (officialRemoteSyncJob?.isActive == true) return
        officialRemoteSyncJob = viewModelScope.launch(Dispatchers.IO) {
            var lastBrainSig = ""
            var lastConvSig = ""
            var lastTrackedSid = ""
            while (isActive) {
                val status = officialRemoteManager.state.value.status
                if (status != "running" && status != "starting") break

                val brainSig = runCatching { runtime.getBrainDirectorySyncSignature() }.getOrDefault("")
                if (brainSig.isNotBlank() && brainSig != lastBrainSig) {
                    lastBrainSig = brainSig
                    val convs = runCatching { runtime.listConversations() }.getOrNull()
                    if (convs != null) {
                        _uiState.update { it.copy(conversations = convs) }
                        // If mobile chat is empty with no bound session, auto-attach the freshest web session
                        val curUi = _uiState.value
                        if (curUi.activeSessionId.isNullOrBlank() && curUi.messages.isEmpty() && !curUi.isSendingPrompt) {
                            val newestId = brainSig.substringAfterLast('|', "")
                            val newestConv = convs.firstOrNull { it.id == newestId }
                            if (newestConv != null) {
                                val ws = newestConv.workspacePath.takeIf { it.isNotBlank() && File(it).isDirectory }
                                    ?: curUi.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath }
                                val history = runCatching { runtime.loadConversationHistory(newestConv.id) }.getOrDefault(emptyList())
                                if (history.isNotEmpty()) {
                                    withContext(Dispatchers.Main) {
                                        updateWorkspaceSnapshot(ws) { snap ->
                                            if (snap.isSendingPrompt || snap.sessionId != null || snap.messages.isNotEmpty()) snap
                                            else snap.copy(
                                            sessionId = newestConv.id,
                                            sessionTitle = newestConv.title,
                                            messages = history,
                                        )
                                    }
                                    }
                                    lastTrackedSid = newestConv.id
                                    lastConvSig = runtime.getConversationSyncSignature(newestConv.id)
                                }
                            }
                        }
                    }
                }

                val uiNow = _uiState.value
                val activeSid = uiNow.activeSessionId.orEmpty()
                val activeWs = uiNow.activeWorkspace
                if (activeSid.isNotBlank() && activeWs.isNotBlank() && !uiNow.isSendingPrompt) {
                    if (activeSid != lastTrackedSid) {
                        lastTrackedSid = activeSid
                        lastConvSig = ""
                    }
                    val convSig = runCatching { runtime.getConversationSyncSignature(activeSid) }.getOrDefault("")
                    if (convSig.isNotBlank() && convSig != lastConvSig) {
                        lastConvSig = convSig
                        syncActiveConversationFromDisk(activeWs, activeSid)
                    }
                }
                delay(1_000L)
            }
        }
    }

    private suspend fun syncOfficialRemoteArtifactsOnce(force: Boolean) {
        withContext(Dispatchers.IO) {
            val convs = runCatching { runtime.listConversations() }.getOrNull()
            if (convs != null) {
                _uiState.update { it.copy(conversations = convs) }
            }
            val ui = _uiState.value
            val sid = ui.activeSessionId.orEmpty()
            if (force && sid.isNotBlank() && ui.activeWorkspace.isNotBlank() && !ui.isSendingPrompt) {
                syncActiveConversationFromDisk(ui.activeWorkspace, sid)
            }
        }
    }

    private suspend fun syncActiveConversationFromDisk(workspacePath: String, sessionId: String) {
        val history = runCatching { runtime.loadConversationHistory(sessionId) }.getOrDefault(emptyList())
        if (history.isEmpty()) return
        val curMsgs = synchronized(snapshotLock) { workspaceSnapshots[workspacePath]?.messages } ?: _uiState.value.messages
        if (areMessageListsEquivalent(curMsgs, history)) return
        withContext(Dispatchers.Main) {
            updateWorkspaceSnapshot(workspacePath) { snap ->
                if (snap.isSendingPrompt || snap.sessionId != sessionId) snap
                else snap.copy(messages = history)
            }
        }
    }

    private fun areMessageListsEquivalent(a: List<ChatMessage>, b: List<ChatMessage>): Boolean {
        if (a.size != b.size) return false
        for (i in a.indices) {
            val x = a[i]
            val y = b[i]
            if (x.role != y.role || x.text != y.text || x.thinkingText != y.thinkingText || x.tools.size != y.tools.size) {
                return false
            }
        }
        return true
    }

    fun setRemoteControlEnabled(enabled: Boolean) {
        viewModelScope.launch {
            val store = _uiState.value.workspaceContextStore
            val mode = store.remoteControlMode.ifBlank { "web" }
            val provider = store.remoteTunnelProvider.ifBlank { "cloudflare" }
            val port = _uiState.value.remoteControl.port.coerceIn(1024, 65500)
            val snap = withContext(Dispatchers.IO) {
                if (enabled) {
                    val s = remoteControlServer.start(port, bindLocalhostOnly = (mode == "web"))
                    if (s.running && mode != "lan") {
                        webRemoteTunnelManager.start(
                            localPort = s.port,
                            provider = provider,
                            extraEnv = proxyEnvMap(),
                        )
                    } else {
                        webRemoteTunnelManager.stop()
                    }
                    s
                } else {
                    webRemoteTunnelManager.stop()
                    remoteControlServer.stop()
                }
            }
            val actualEnabled = snap.running && enabled
            val updated = withContext(Dispatchers.IO) {
                runtime.updateWorkspaceContextStore {
                    it.copy(remoteControlEnabled = actualEnabled, remoteControlPort = snap.port)
                }
            }
            _uiState.update {
                val t = webRemoteTunnelManager.state.value
                it.copy(
                    workspaceContextStore = updated,
                    remoteControl = snap.copy(
                        mode = mode,
                        tunnelProvider = provider,
                        publicUrl = t.publicUrl,
                        tunnelStatus = t.status,
                        tunnelMessage = t.message,
                        lastError = snap.lastError ?: t.lastError,
                    ),
                    statusBanner = when {
                        enabled && snap.running && mode != "lan" ->
                            uiText("Web Uzaktan Kontrol başlatılıyor (PIN: {0})", snap.pin)
                        enabled && snap.running ->
                            uiText("LAN Uzaktan Kontrol aktif (Port {0}, PIN: {1})", snap.port, snap.pin)
                        !enabled -> uiText("Uzaktan Kontrol kapatıldı.")
                        else -> null
                    },
                    errorMessage = if (enabled && !snap.running) (snap.lastError ?: uiText("Uzaktan Kontrol başlatılamadı.")) else null,
                )
            }
        }
    }

    fun setRemoteControlMode(mode: String) {
        val safeMode = when (mode.trim().lowercase()) {
            "lan", "both", "web" -> mode.trim().lowercase()
            else -> "web"
        }
        viewModelScope.launch {
            val updated = withContext(Dispatchers.IO) {
                runtime.updateWorkspaceContextStore { it.copy(remoteControlMode = safeMode) }
            }
            _uiState.update {
                it.copy(
                    workspaceContextStore = updated,
                    remoteControl = it.remoteControl.copy(mode = safeMode),
                )
            }
            if (remoteControlServer.isRunning) {
                val port = _uiState.value.remoteControl.port.coerceIn(1024, 65500)
                withContext(Dispatchers.IO) {
                    webRemoteTunnelManager.stop()
                    remoteControlServer.stop()
                }
                setRemoteControlEnabled(true)
            }
        }
    }

    fun setRemoteTunnelProvider(provider: String) {
        val safeProvider = WebRemoteTunnelManager.normalizeProvider(provider)
        viewModelScope.launch {
            val updated = withContext(Dispatchers.IO) {
                runtime.updateWorkspaceContextStore { it.copy(remoteTunnelProvider = safeProvider) }
            }
            _uiState.update {
                it.copy(
                    workspaceContextStore = updated,
                    remoteControl = it.remoteControl.copy(tunnelProvider = safeProvider),
                )
            }
            if (remoteControlServer.isRunning && updated.remoteControlMode != "lan") {
                val port = _uiState.value.remoteControl.port.coerceIn(1024, 65500)
                withContext(Dispatchers.IO) {
                    webRemoteTunnelManager.start(port, safeProvider, proxyEnvMap())
                }
            }
        }
    }

    fun setRemoteControlPort(port: Int) {
        val safePort = port.coerceIn(1024, 65500)
        viewModelScope.launch {
            val updated = withContext(Dispatchers.IO) {
                runtime.updateWorkspaceContextStore { it.copy(remoteControlPort = safePort) }
            }
            if (remoteControlServer.isRunning) {
                val mode = updated.remoteControlMode.ifBlank { "web" }
                val provider = updated.remoteTunnelProvider.ifBlank { "cloudflare" }
                val snap = withContext(Dispatchers.IO) {
                    webRemoteTunnelManager.stop()
                    remoteControlServer.stop()
                    val started = remoteControlServer.start(safePort, bindLocalhostOnly = (mode == "web"))
                    if (started.running && mode != "lan") {
                        webRemoteTunnelManager.start(started.port, provider, proxyEnvMap())
                    }
                    started
                }
                _uiState.update {
                    it.copy(
                        workspaceContextStore = updated,
                        remoteControl = snap.copy(mode = mode, tunnelProvider = provider),
                        statusBanner = if (snap.running) uiText("Uzaktan Kontrol portu güncellendi: {0}", snap.port) else null,
                        errorMessage = snap.lastError,
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        workspaceContextStore = updated,
                        remoteControl = it.remoteControl.copy(port = safePort),
                        statusBanner = uiText("Uzaktan Kontrol portu kaydedildi: {0}", safePort),
                    )
                }
            }
        }
    }

    fun rotateRemoteControlPin() {
        viewModelScope.launch {
            val pin = withContext(Dispatchers.IO) { remoteControlServer.regeneratePin() }
            if (pin.isNotBlank()) {
                _uiState.update { it.copy(statusBanner = uiText("Yeni Uzaktan Kontrol PIN: {0}", pin)) }
            }
        }
    }

    // --- PRoot Ubuntu (glibc) Distro & Shell Runtime ---
    fun installUbuntuDistro() {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isRunningTermuxCmd = true,
                    errorMessage = null,
                    statusBanner = uiText("PRoot Ubuntu (glibc) kuruluyor, bu işlem birkaç dakika sürebilir..."),
                )
            }
            appendDeviceLog(uiText(">>> PRoot Ubuntu (glibc) kurulumu başlatılıyor..."))
            val res = termuxManager.installUbuntuDistro()
            appendDeviceLog(res.output.takeLast(3000).ifBlank { "(exit=${res.exitCode})" })
            _uiState.update {
                it.copy(
                    isRunningTermuxCmd = false,
                    statusBanner = if (termuxManager.isUbuntuInstalled()) uiText("PRoot Ubuntu (glibc) hazır ✓") else null,
                    errorMessage = if (!termuxManager.isUbuntuInstalled()) uiText("Ubuntu kurulumu tamamlanamadı (exit={0})", res.exitCode) else null,
                )
            }
        }
    }

    fun removeUbuntuDistro() {
        viewModelScope.launch {
            _uiState.update { it.copy(isRunningTermuxCmd = true) }
            val res = termuxManager.removeUbuntuDistro()
            appendDeviceLog(res.output.ifBlank { uiText("Ubuntu kaldırıldı.") })
            if (!termuxManager.isUbuntuInstalled() && _uiState.value.activeShellRuntime == ShellRuntimeMode.PROOT_UBUNTU) {
                setActiveShellRuntime(ShellRuntimeMode.TERMUX_BIONIC)
            }
            _uiState.update { it.copy(isRunningTermuxCmd = false, statusBanner = uiText("PRoot Ubuntu kaldırıldı.")) }
        }
    }

    fun testUbuntuDistro() {
        viewModelScope.launch {
            _uiState.update { it.copy(isRunningTermuxCmd = true, errorMessage = null) }
            appendDeviceLog(uiText(">>> PRoot Ubuntu Self-Test başlatılıyor..."))
            val res = termuxManager.runUbuntuSelfTest(extraEnv = proxyEnvMap())
            appendDeviceLog(res.output.ifBlank { "(exit=${res.exitCode})" })
            _uiState.update {
                it.copy(
                    isRunningTermuxCmd = false,
                    statusBanner = if (res.exitCode == 0) uiText("PRoot Ubuntu testi başarılı ✓") else null,
                    errorMessage = if (res.exitCode != 0) uiText("PRoot Ubuntu testi başarısız (kod={0})", res.exitCode) else null,
                )
            }
        }
    }

    fun runUbuntuCommand(command: String) {
        val clean = command.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            val ws = _uiState.value.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath }
            _uiState.update { it.copy(isRunningTermuxCmd = true) }
            appendDeviceLog("ubuntu$ $clean")
            val res = termuxManager.runUbuntuCommand(command = clean, cwd = ws, extraEnv = proxyEnvMap())
            appendDeviceLog(res.output.ifBlank { "(exit=${res.exitCode})" })
            _uiState.update {
                it.copy(
                    isRunningTermuxCmd = false,
                    statusBanner = if (res.exitCode == 0) uiText("Ubuntu komutu tamamlandı.") else null,
                    errorMessage = if (res.exitCode != 0) uiText("Ubuntu komutu hata verdi (kod={0})", res.exitCode) else null,
                )
            }
        }
    }

    fun setActiveShellRuntime(mode: ShellRuntimeMode) {
        if (mode == ShellRuntimeMode.PROOT_UBUNTU && !termuxManager.isUbuntuInstalled()) {
            _uiState.update { it.copy(errorMessage = uiText("Önce PRoot Ubuntu ortamını kurun.")) }
            return
        }
        viewModelScope.launch {
            val updated = withContext(Dispatchers.IO) {
                runtime.updateWorkspaceContextStore { it.copy(activeShellRuntime = mode.id) }
            }
            _uiState.update {
                it.copy(
                    workspaceContextStore = updated,
                    activeShellRuntime = mode,
                    statusBanner = uiText("Aktif kabuk değiştirildi: {0} (ACP motoru yeniden başlatılıyor...)", mode.label),
                )
            }
            withContext(Dispatchers.IO) { runtime.stopAcp() }
            runCatching { runtime.ensureAcpStarted(viewModelScope) }
                .onSuccess {
                    _uiState.update { it.copy(engineReady = true, statusBanner = uiText("Aktif kabuk: {0} ✓", mode.label)) }
                }
        }
    }

    // --- Root / Shizuku / PC ADB / Screen & Device Controls ---
    fun checkPcAdb() {
        val granted = privilegeEngine.isPcAdbPermissionGranted()
        _uiState.update {
            val old = it.privilege
            val mode = when {
                old.rootGranted -> PrivilegeMode.ROOT
                old.shizukuGranted -> PrivilegeMode.SHIZUKU
                granted -> PrivilegeMode.PC_ADB
                else -> PrivilegeMode.SANDBOX
            }
            it.copy(privilege = old.copy(mode = mode, pcAdbGranted = granted))
        }
    }

    fun recheckPrivileges(silent: Boolean = false) {
        viewModelScope.launch {
            val priv = privilegeEngine.inspectPrivileges(probeRoot = !silent, autoGrantIfPrivileged = false)
            _uiState.update {
                it.copy(
                    privilege = priv,
                    statusBanner = if (silent) it.statusBanner else priv.autoGrantNote.ifBlank { uiText("Aktif Yetki Modu: {0}", priv.mode.label) },
                )
            }
        }
    }

    fun dismissBackgroundBanner() {
        _uiState.update { it.copy(backgroundBannerDismissed = true) }
    }

    fun autoGrantAllPermissionsNow() {
        viewModelScope.launch {
            appendDeviceLog(uiText(">>> Arka plan, pil, bildirim ve dosya izinleri otomatik veriliyor..."))
            val res = privilegeEngine.autoGrantAppPermissions()
            appendDeviceLog(res.output.ifBlank { "(exit=${res.exitCode})" })
            val priv = privilegeEngine.inspectPrivileges(
                probeRoot = privilegeEngine.shouldProbeRootAutomatically(),
                autoGrantIfPrivileged = false,
            )
            _uiState.update {
                it.copy(
                    privilege = priv,
                    statusBanner = if (priv.batteryUnrestricted) {
                        uiText("Arka plan & sistem izinleri başarıyla tanımlandı ✓")
                    } else {
                        uiText("Otomatik izin için Root veya Shizuku gerekir (PC ADB komutunu kopyalayabilirsiniz).")
                    },
                )
            }
        }
    }

    fun requestShizukuPermission() {
        val msg = privilegeEngine.requestShizukuPermission()
        _uiState.update { it.copy(statusBanner = msg) }
        recheckPrivileges()
    }

    fun runPrivilegedCommand(command: String) {
        val clean = command.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            appendDeviceLog(">>> [${_uiState.value.privilege.mode.name}] $clean")
            val res = privilegeEngine.execPrivileged(clean)
            appendDeviceLog(res.output.ifBlank { "(exit=${res.exitCode})" })
        }
    }

    fun captureScreenNow() {
        viewModelScope.launch {
            val outPath = "/sdcard/Download/agy_screenshot_${System.currentTimeMillis()}.png"
            appendDeviceLog(uiText(">>> Ekran görüntüsü alınıyor: {0}", outPath))
            val res = privilegeEngine.takeScreenshot(outPath)
            appendDeviceLog(res.output.ifBlank { "exit=${res.exitCode}" })
            _uiState.update {
                it.copy(
                    statusBanner = if (res.exitCode == 0) uiText("Ekran görüntüsü kaydedildi: {0}", outPath) else null,
                    errorMessage = if (res.exitCode != 0) uiText("Ekran görüntüsü için Root veya Shizuku izni gerekir.") else null,
                )
            }
        }
    }

    fun dumpScreenUiTreeNow() {
        viewModelScope.launch {
            appendDeviceLog(uiText(">>> UI Ağacı okunuyor (uiautomator dump)..."))
            val res = privilegeEngine.dumpUiTree()
            appendDeviceLog(res.output.take(3000).ifBlank { "exit=${res.exitCode}" })
        }
    }

    private fun appendDeviceLog(line: String) {
        _uiState.update { s ->
            val updatedTabs = s.terminalTabs.map { t ->
                if (t.id == s.activeTerminalTabId) t.copy(logs = (t.logs + line).takeLast(400)) else t
            }
            s.copy(
                deviceConsoleLogs = (s.deviceConsoleLogs + line).takeLast(300),
                terminalTabs = updatedTabs,
            )
        }
    }

    override fun onCleared() {
        watchdogJob?.cancel()
        officialRemoteSyncJob?.cancel()
        btwJob?.cancel()
        providerJobs.values.toList().forEach { it.cancel() }
        providerRunner.cancelActiveProcess()
        officialRemoteManager.stopNow()
        webRemoteTunnelManager.stop()
        remoteControlServer.stop()
        agentOfficeEngine.stopAllDesks()
        AntigravityEngineService.stop(getApplication())
        runtime.stopAcp()
        controlServer.stop()
        super.onCleared()
    }

    companion object {
        fun isAgyAcpSessionId(sid: String?): Boolean {
            if (sid.isNullOrBlank()) return false
            val lower = sid.trim().lowercase()
            return !lower.startsWith("codex-") &&
                !lower.startsWith("claude-") &&
                !lower.startsWith("team-") &&
                !lower.startsWith("local-")
        }

        fun imageSampleSize(width: Int, height: Int): Int {
            var sample = 1
            while (maxOf(width, height) / sample > 2048) sample *= 2
            return sample
        }

        fun buildBtwContextPrompt(
            question: String,
            workspace: String,
            sessionTitle: String,
            currentActivity: String,
            recentMessages: List<ChatMessage>,
            includeContext: Boolean = true,
        ): String {
            val cleanQ = question.trim()
            if (!includeContext || recentMessages.isEmpty()) {
                return uiText("Ana sohbet bağlamına göre kısa ve net yanıtla (/btw yan soru): {0}", cleanQ)
            }
            val contextLines = buildString {
                appendLine("Workspace: $workspace")
                if (sessionTitle.isNotBlank()) appendLine("Session: $sessionTitle")
                if (currentActivity.isNotBlank()) appendLine("Current Agent Activity: $currentActivity")
                appendLine("Recent Messages:")
                recentMessages
                    .filter { it.role == "user" || it.role == "assistant" }
                    .takeLast(10)
                    .forEach { msg ->
                        val who = if (msg.role == "user") "User" else "Assistant"
                        val body = msg.text.trim().take(550)
                        if (body.isNotBlank()) {
                            appendLine("- $who: $body")
                        }
                        if (msg.tools.isNotEmpty()) {
                            val tNames = msg.tools.takeLast(5).joinToString(", ") { it.title }
                            appendLine("  Tools used: $tNames")
                        }
                    }
            }.trim().take(5000)

            return buildString {
                appendLine("<ACTIVE_CONVERSATION_CONTEXT>")
                appendLine(contextLines)
                appendLine("</ACTIVE_CONVERSATION_CONTEXT>")
                appendLine()
                appendLine("The user opened the `/btw` side-question window to ask a quick question WITHOUT interrupting or editing files in the main conversation.")
                appendLine("Use the active conversation context above to give a concise, accurate answer in the user's language.")
                appendLine()
                append("Question: $cleanQ")
            }.trim()
        }
    }
}
