package com.modelstudio.mobile.viewmodel

import com.modelstudio.mobile.uiText
import com.modelstudio.mobile.data.*
import com.modelstudio.mobile.runtime.*
import com.modelstudio.mobile.engine.TurnRecord
import com.modelstudio.mobile.studio.LiveModelParsers
import com.modelstudio.mobile.studio.ProviderModelItem

enum class IdeTab(private val rawLabel: String) {
    CHAT("Sohbet"),
    WORKSPACE("Projeler"),
    QUOTA("Ajanlar"),
    SETTINGS("Ayarlar");

    val label: String get() = com.modelstudio.mobile.uiText(rawLabel)
}

data class EditorTabItem(
    val path: String,
    val name: String,
)

data class IdeUiState(
    val turnHistory: List<TurnRecord> = emptyList(),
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
    val loadingAgyModels: Boolean = false,
    val isRefreshingProviderModels: Boolean = false,
    val showGoogleLoginDialog: Boolean = false,
    val showSlashPaletteTrigger: Int = 0,
    val focusComposerTrigger: Int = 0,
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
    val commands: List<SlashCommandItem> = StudioRuntime.BUILTIN_SLASH_COMMANDS,
    val customizations: CustomizationsResponse = CustomizationsResponse(),
    val projects: ProjectsResponse = ProjectsResponse(),
    val projectSummaries: List<ProjectSummaryItem> = emptyList(),
    val activeWorkspace: String = "",
    val openWorkspaces: List<String> = emptyList(),
    val busyWorkspaces: Set<String> = emptySet(),
    val defaultWorkspace: String = "",
    val defaultProvider: ActiveProvider = ActiveProvider.TEAM,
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
    val historyOffset: Int = 0,
    val historyLoading: Boolean = false,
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
    val openEditorTabs: List<EditorTabItem> = emptyList(),
    val editorFontSizeSp: Float = 14f,
    val pendingEditorJumpLine: Int? = null,
    val gitDiff: GitDiffResponse = GitDiffResponse(),
    val gitBranches: List<String> = emptyList(),
    val gitLogSummary: String = "",
    val lastGitCheckpointRef: String = "",
    val biometricGuardEnabled: Boolean = false,
    val preAgentGitCheckpointEnabled: Boolean = true,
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
    val draftWorkspace: String = "",
    val draftSession: String? = null,
    val draftText: String = "",
    val otherDrafts: List<String?> = emptyList(),
    val importingAttachments: Set<String> = emptySet(),
    val officialRemote: OfficialRemoteSnapshot = OfficialRemoteSnapshot(),
    val showSchedule: Boolean = false,
    val scheduleInput: String = "",
    val scheduleBusy: Boolean = false,
    val scheduleError: String = "",
    val schedulePreview: com.modelstudio.mobile.runtime.ScheduleProposal? = null,
    val btwOwner: String = "",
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
    val draftReady get() = activeWorkspace.isNotBlank() && activeWorkspace == draftWorkspace && activeSessionId == draftSession
    val activeModes get() = agySessionModes[activeSessionId] ?: AgySessionModes()
    val officeDesks get() = allOfficeDesks.filter { it.workspacePath == activeWorkspace || it.workspacePath.isBlank() }
    val officeBoardMessages get() = allOfficeMessages.filter { it.workspacePath == activeWorkspace || it.workspacePath.isBlank() }
    val liveOfficeDesks get() = officeDesks.filter {
        !it.id.startsWith("demo-") && (it.isCoordinator || it.status == AgentDeskStatus.WORKING)
    }
    val isOfficeSwarmRunning get() = liveOfficeDesks.any { !it.isCoordinator }
}

/** Project settings do not render token-by-token conversation data. */
internal fun IdeUiState.forVisibleScreen(): IdeUiState =
    if (activeTab != IdeTab.SETTINGS || showRewindSheet || showBtwSheet || showAgentOffice) this
    else copy(messages = emptyList(), currentActivityLabel = "", lastAgentActivityMs = 0L,
        contextUsedTokens = 0L, contextWindowTokens = 0L, sessionTotalTokens = 0L)

internal fun IdeUiState.canRestoreDraft(workspace: String) =
    activeWorkspace == workspace && activeProvider == ActiveProvider.AGY && authenticated &&
        activeSessionId == null && !isSendingPrompt && messages.isEmpty() &&
        pendingFiles.isEmpty() && pendingImages.isEmpty() && queuedPrompts.isEmpty()
