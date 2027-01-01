package com.modelstudio.mobile.runtime

import com.modelstudio.mobile.data.AgentDefaults
import com.modelstudio.mobile.data.BridgeClient
import com.modelstudio.mobile.data.WorkspaceContextStore

enum class AccessPreset(
    val agy: String, val tools: String, val internet: String, val codex: String,
    val claude: String, val team: String, val openCode: String,
) {
    LIMITED("plan", "strict", "deny", "read-only", "plan", "off", "plan"),
    BALANCED("accept-edits", "request-review", "ask", "workspace-write", "acceptEdits", "ask", "build"),
    WIDE(AgentDefaults.ANTIGRAVITY, AgentDefaults.TOOL_PERMISSION, "allow",
        AgentDefaults.CODEX, AgentDefaults.CLAUDE, "auto", "auto");

    fun config() = BridgeClient.buildConfigPatch(
        agentMode = agy, toolPermission = tools, internetAccess = internet,
        allowNonWorkspaceAccess = this == WIDE, enableTerminalSandbox = this == LIMITED,
    )

    fun store(old: WorkspaceContextStore) = old.copy(
        defaultAgentMode = agy, codexSandboxMode = codex, claudePermissionMode = claude,
        defaultTeamMode = team, openCodeMode = openCode, orchestratorPolicyEnabled = this == WIDE,
        orchestratorAutoParallel = this == WIDE, orchestratorUseVerifier = false,
    )
}

internal fun needsAccessSetup(saved: Boolean?, existing: Boolean): Boolean = saved ?: !existing
