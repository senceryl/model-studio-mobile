package com.antigravity.mobile.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

@Serializable
data class HealthStatus(
    val ok: Boolean = false,
    val service: String = "",
    val version: String = "",
    val activeWorkspace: String = "",
    val activeSessionId: String? = null,
    val acpInitialized: Boolean = false,
)

@Serializable
data class AuthStatus(
    val authenticated: Boolean = false,
    val source: String = "",
    val name: String = "",
    val email: String = "",
    val planName: String = "",
)

@Serializable
data class LoginStartResponse(
    val ok: Boolean = false,
    val authUrl: String? = null,
    val output: String? = null,
)

@Serializable
data class UserPlanSummary(
    val name: String = "",
    val email: String = "",
    val planName: String = "",
    val teamsTier: String = "",
)

@Serializable
data class CreditsSummary(
    val availablePromptCredits: Int? = null,
    val availableFlowCredits: Int? = null,
    val monthlyPromptCredits: Int? = null,
    val monthlyFlowCredits: Int? = null,
    val googleOneAiCredits: Long? = null,
    val minimumUsableAiCredits: Long? = null,
)

@Serializable
data class ModelQuotaItem(
    val id: String = "",
    val label: String = "",
    val tagTitle: String = "",
    val tagDescription: String = "",
    val supportsImages: Boolean = true,
    val remainingFraction: Double? = null,
    val resetTime: String? = null,
    val shortTermFraction: Double? = null,
    val shortTermResetTime: String? = null,
    val weeklyFraction: Double? = null,
    val weeklyResetTime: String? = null,
    val family: String = "",
    val availabilityState: String = "",
    val availabilityExplanation: String = "",
)

@Serializable
data class QuotaBucket(
    val bucketId: String = "",
    val displayName: String = "",
    val description: String = "",
    val window: String = "", // Normalized: "5h", "daily", "weekly", or raw
    val windowLabel: String = "",
    val remainingFraction: Double? = null,
    val remainingAmount: Long? = null,
    val resetTime: String? = null,
    val disabled: Boolean = false,
    val synthesized: Boolean = false,
)

@Serializable
data class QuotaGroupSummary(
    val displayName: String = "",
    val description: String = "",
    val buckets: List<QuotaBucket> = emptyList(),
)

@Serializable
data class BankedQuotaResetItem(
    val resetId: String = "",
    val displayLabel: String = "",
    val expireTime: String? = null,
    val claimable: Boolean = false,
    val ineligibleReason: String = "",
    val remainingCount: Int = 0,
    val bucketIds: List<String> = emptyList(),
)

@Serializable
data class TieredModelsSummary(
    val proId: String = "",
    val proLabel: String = "",
    val flashId: String = "",
    val flashLabel: String = "",
    val flashLiteId: String = "",
    val flashLiteLabel: String = "",
)

@Serializable
data class QuotaAndModelsResponse(
    val source: String = "",
    val user: UserPlanSummary = UserPlanSummary(),
    val credits: CreditsSummary = CreditsSummary(),
    val models: List<ModelQuotaItem> = emptyList(),
    val groups: List<QuotaGroupSummary> = emptyList(),
    val bankedResets: List<BankedQuotaResetItem> = emptyList(),
    val tieredModels: TieredModelsSummary = TieredModelsSummary(),
    val summaryDescription: String = "",
    val rawSummaryDebug: String = "",
    val lastUpdatedMs: Long = 0L,
)

data class ModelTierOption(
    val tierLabel: String,
    val model: ModelQuotaItem,
)

data class ModelFamilyGroup(
    val baseName: String,
    val family: String,
    val variants: List<ModelTierOption>,
    val primaryModel: ModelQuotaItem,
)

@Serializable
data class ModelSelection(
    val provider: ActiveProvider = ActiveProvider.AGY,
    val modelId: String = "",
    val effort: String = "",
    val mode: String = "",
)

@Serializable
data class ProviderQuotaState(
    val provider: ActiveProvider,
    val connected: Boolean = false,
    val connectionLabel: String = "",
    val account: String = "",
    val plan: String = "",
    val groups: List<QuotaGroupSummary> = emptyList(),
    val models: List<ModelQuotaItem> = emptyList(),
    val source: String = "",
    val updatedAtMs: Long = 0L,
    val refreshing: Boolean = false,
    val error: String? = null,
)

data class ProviderModelVariant(
    val provider: ActiveProvider,
    val modelId: String,
    val effort: String,
    val tierLabel: String,
    val model: ModelQuotaItem,
)

data class ProviderModelGroup(
    val provider: ActiveProvider,
    val baseName: String,
    val family: String,
    val variants: List<ProviderModelVariant>,
    val primaryVariant: ProviderModelVariant,
)

@Serializable
enum class ActiveProvider(val id: String, private val rawLabel: String) {
    CODEX("codex", "Codex"),
    CLAUDE("claude", "Claude"),
    AGY("agy", "Antigravity"),
    OPENCODE("opencode", "OpenCode"),
    TEAM("team", "Ortak Ekip");

    val title: String get() = com.antigravity.mobile.uiText(rawLabel)

    companion object {
        fun fromId(raw: String?): ActiveProvider? = when (raw?.trim()?.lowercase()) {
            "codex", "openai" -> CODEX
            "claude", "anthropic" -> CLAUDE
            "agy", "antigravity", "google" -> AGY
            "opencode" -> OPENCODE
            "team", "ekip", "auto" -> TEAM
            else -> null
        }
    }
}

object AgentDefaults {
    const val ANTIGRAVITY = "accept-edits"
    const val TOOL_PERMISSION = "always-proceed"
    const val CODEX = "danger-full-access"
    const val CLAUDE = "bypassPermissions"
}

@Serializable
data class WorkspaceContextStore(
    val workspaceLastSession: Map<String, String> = emptyMap(),
    val sessionToWorkspace: Map<String, String> = emptyMap(),
    val defaultWorkspace: String = "",
    val defaultModelId: String = "",
    val defaultAgentMode: String = AgentDefaults.ANTIGRAVITY,
    val showTokenUsage: Boolean = true,
    val pinnedConversationIds: Set<String> = emptySet(),
    val starredConversationIds: Set<String> = emptySet(),
    val archivedConversationIds: Set<String> = emptySet(),
    val conversationCustomTitles: Map<String, String> = emptyMap(),
    val activeShellRuntime: String = "termux", // "termux" | "ubuntu"
    val lastPreviewUrl: String = "http://127.0.0.1:3000",
    val customWorkspaces: List<String> = emptyList(),
    val wakeLockEnabled: Boolean = true,
    val remoteControlEnabled: Boolean = false,
    val remoteControlPort: Int = 8787,
    val pinnedWorkspaces: List<String> = emptyList(),
    val orchestratorPolicyEnabled: Boolean = true,
    val subagentModelPolicy: String = "auto", // "auto" | "inherit" | "pro" | "flash" | "flash_lite"
    val subagentCustomModelId: String = "",
    val subagentCustomModelLabel: String = "",
    val extraWorkspaceDirs: Map<String, List<String>> = emptyMap(),
    val remoteControlMode: String = "web", // "web" | "both" | "lan"
    val remoteTunnelProvider: String = "cloudflare", // "cloudflare" | "pinggy" | "localhost_run"
    val orchestratorMaxWorkers: Int = 4,
    val orchestratorUseVerifier: Boolean = false,
    val orchestratorAutoParallel: Boolean = true,
    val activeProviderId: String = "",
    val codexReasoningEffort: String = "",
    val codexSandboxMode: String = AgentDefaults.CODEX,
    val claudeReasoningEffort: String = "",
    val claudePermissionMode: String = AgentDefaults.CLAUDE,
    val defaultProviderId: String = "",
    val defaultEffort: String = "",
    val defaultTeamMode: String = "auto",
    val openCodeMode: String = "auto",
    val openCodeEffort: String = "",
)

@Serializable
enum class AgentDeskStatus {
    IDLE,
    WORKING,
    COMPLETED,
    ERROR,
}

@Serializable
data class AgentDeskItem(
    val id: String,
    val name: String,
    val role: String,
    val catColorHex: Long,
    val status: AgentDeskStatus = AgentDeskStatus.IDLE,
    val currentTask: String = "",
    val latestOutput: String = "",
    val tokenCount: Long = 0L,
    val workspacePath: String = "",
    val updatedAtMs: Long = System.currentTimeMillis(),
    val modelName: String = "",
    val isCoordinator: Boolean = false,
)

@Serializable
data class OfficeBoardMessage(
    val id: String,
    val sender: String,
    val text: String,
    val timestampMs: Long = System.currentTimeMillis(),
    val workspacePath: String = "",
)

@Serializable
data class RemoteControlSnapshot(
    val enabled: Boolean = false,
    val running: Boolean = false,
    val port: Int = 8787,
    val pin: String = "",
    val urls: List<String> = emptyList(),
    val connectedClients: Int = 0,
    val lastError: String? = null,
    val mode: String = "web",
    val tunnelProvider: String = "cloudflare",
    val publicUrl: String = "",
    val tunnelStatus: String = "idle", // "idle" | "installing" | "connecting" | "connected" | "error"
    val tunnelMessage: String = "",
)

data class ArtifactFileItem(
    val name: String,
    val path: String,
    val isImage: Boolean,
    val sizeBytes: Long,
    val lastModifiedMs: Long,
    val contentPreview: String = "",
)

data class CodeSearchMatch(
    val filePath: String,
    val relativePath: String,
    val lineNumber: Int,
    val lineText: String,
)

data class CustomizationDocItem(
    val name: String,
    val scope: String,
    val kind: String, // "rule" | "workflow" | "skill" | "hook"
    val path: String,
    val description: String = "",
    val content: String = "",
)

@Serializable
data class TerminalTabSession(
    val id: String,
    val title: String,
    val runtimeModeId: String = "termux",
    val cwd: String = "",
    val logs: List<String> = emptyList(),
    val isRunning: Boolean = false,
)

@Serializable
data class ProjectSummaryItem(
    val path: String,
    val name: String,
    val isProtected: Boolean = false,
    val isGitRepo: Boolean = false,
    val fileCount: Int = 0,
    val lastModifiedMs: Long = 0L,
)

data class PreviewConsoleEntry(
    val id: String,
    val level: String, // "ERROR", "WARN", "LOG"
    val message: String,
    val source: String = "",
    val timestampMs: Long = System.currentTimeMillis(),
)

@Serializable
data class PermissionRules(
    val allow: List<String> = emptyList(),
    val deny: List<String> = emptyList(),
    val ask: List<String> = emptyList(),
)

@Serializable
data class AntigravitySettings(
    val model: String = "",
    val agentMode: String = AgentDefaults.ANTIGRAVITY,
    val toolPermission: String = AgentDefaults.TOOL_PERMISSION,
    val effort: String = "",
    val enableTerminalSandbox: Boolean = false,
    val allowNonWorkspaceAccess: JsonElement? = kotlinx.serialization.json.JsonPrimitive(true),
    val internetAccess: String = "allow",
    val useG1Credits: Boolean = false,
    val colorScheme: String = "system",
    val notifications: Boolean = true,
    val trustedWorkspaces: List<String> = emptyList(),
    val permissions: PermissionRules = PermissionRules(),
)

@Serializable
data class ConfigOptionsMeta(
    val agentMode: List<String> = listOf("auto", "default", "accept-edits", "plan"),
    val toolPermission: List<String> = listOf("always-proceed", "proceed-in-sandbox", "request-review", "strict"),
    val effort: List<String> = listOf("", "low", "medium", "high", "xhigh", "max"),
    val internetAccess: List<String> = listOf("allow", "ask", "deny"),
    val colorScheme: List<String> = listOf("system", "dark", "light", "tokyo night", "dracula"),
)

@Serializable
data class ConfigResponse(
    val settings: AntigravitySettings = AntigravitySettings(),
    val options: ConfigOptionsMeta = ConfigOptionsMeta(),
)

@Serializable
data class SlashCommandItem(
    val command: String = "",
    val category: String = "",
    val description: String = "",
    val uiAction: String = "send_prompt",
    val hasArgs: Boolean = false,
)

@Serializable
data class CommandsResponse(
    val commands: List<SlashCommandItem> = emptyList(),
)

@Serializable
data class ProjectInfo(
    val id: String = "",
    val name: String = "",
)

@Serializable
data class ProjectsResponse(
    val homeDir: String = "",
    val activeWorkspace: String = "",
    val projects: List<ProjectInfo> = emptyList(),
    val workspaces: List<String> = emptyList(),
)

@Serializable
data class ConversationItem(
    val id: String = "",
    val title: String = "",
    val summary: String = "",
    val runState: String = "RUN_STATE_IDLE",
    val projectId: String = "",
    val workspacePath: String = "",
    val pinned: Boolean = false,
    val starred: Boolean = false,
    val archived: Boolean = false,
    val tags: List<String> = emptyList(),
    val updateTime: String = "",
)

@Serializable
data class ConversationsResponse(
    val source: String = "",
    val conversations: List<ConversationItem> = emptyList(),
)

@Serializable
data class SessionResponse(
    val sessionId: String? = null,
    val cwd: String? = null,
)

@Serializable
data class WorkspaceEntry(
    val name: String = "",
    val path: String = "",
    val isDirectory: Boolean = false,
    val size: Long = 0,
    val ignored: Boolean = false,
)

@Serializable
data class WorkspaceTreeResponse(
    val path: String = "",
    val parent: String? = null,
    val items: List<WorkspaceEntry> = emptyList(),
)

@Serializable
data class FilePreviewResponse(
    val path: String = "",
    val name: String = "",
    val size: Long = 0,
    val truncated: Boolean = false,
    val content: String = "",
)

@Serializable
data class GitChangedFile(
    val status: String = "",
    val path: String = "",
)

@Serializable
data class GitDiffResponse(
    val isGitRepo: Boolean = false,
    val branch: String = "",
    val files: List<GitChangedFile> = emptyList(),
    val diff: String = "",
)

@Serializable
data class AdbDeviceInfo(
    val serial: String = "",
    val state: String = "",
    val detail: String = "",
)

@Serializable
data class PrivilegeStatus(
    val mode: String = "standard",
    val rootGranted: Boolean = false,
    val rootDetail: String = "",
    val adbDevices: List<AdbDeviceInfo> = emptyList(),
    val hasTermuxOpen: Boolean = false,
)

@Serializable
data class ActionResult(
    val ok: Boolean = false,
    val output: String? = null,
    val method: String? = null,
    val error: String? = null,
)

@Serializable
data class SkillItem(
    val name: String = "",
    val description: String = "",
    val scope: String = "",
    val path: String = "",
)

@Serializable
data class McpServerItem(
    val name: String = "",
    val status: String = "",
    val enabled: Boolean = true,
    val transport: String = "stdio", // "stdio" | "http"
    val url: String = "",
    val command: String = "",
    val args: List<String> = emptyList(),
    val env: Map<String, String> = emptyMap(),
    val headers: Map<String, String> = emptyMap(),
)

@Serializable
data class CustomizationsResponse(
    val skills: List<SkillItem> = emptyList(),
    val mcpServers: List<McpServerItem> = emptyList(),
)

data class BridgeEvent(
    val event: String,
    val data: String,
)

data class ToolActivityItem(
    val id: String,
    val title: String,
    val status: String = "running", // "running", "completed", "failed"
    val detail: String = "",
)

data class AttachedImage(
    val id: String,
    val displayName: String,
    val mimeType: String,
    val base64Data: String,
    val previewBytes: ByteArray,
)

data class AttachedFile(
    val id: String,
    val displayName: String,
    val mimeType: String,
    val localPath: String,
    val sizeBytes: Long,
    val isImage: Boolean = false,
)

data class QueuedPromptItem(
    val id: String,
    val text: String,
    val images: List<AttachedImage> = emptyList(),
    val files: List<AttachedFile> = emptyList(),
    val createdAtMs: Long = System.currentTimeMillis(),
)

data class ChatMessage(
    val id: String,
    val role: String, // "user", "assistant", "tool", "system"
    val text: String = "",
    val thinkingText: String = "",
    val isThinkingActive: Boolean = false,
    val thinkingStartedAtMs: Long = 0L,
    val thinkingDurationMs: Long = 0L,
    val isStreaming: Boolean = false,
    val tools: List<ToolActivityItem> = emptyList(),
    val images: List<AttachedImage> = emptyList(),
    val files: List<AttachedFile> = emptyList(),
    val inputTokens: Long = 0L,
    val outputTokens: Long = 0L,
    val totalTokens: Long = 0L,
    val toolTitle: String? = null,
    val isExpanded: Boolean = false,
    val providerLabel: String = "",
)

data class PermissionOption(
    val optionId: String,
    val name: String,
    val kind: String = "",
)

data class PermissionPromptRequest(
    val requestId: String,
    val title: String,
    val detail: String,
    val options: List<PermissionOption>,
    val sessionId: String? = null,
    val toolName: String = "",
)
