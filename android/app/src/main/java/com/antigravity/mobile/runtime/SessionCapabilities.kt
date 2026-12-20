package com.antigravity.mobile.runtime

import com.antigravity.mobile.data.AntigravitySettings
import com.antigravity.mobile.data.McpServerItem
import com.antigravity.mobile.data.PermissionPromptRequest

// No command arguments, header values, credentials or server URLs enter model context.
internal class SessionPermissions {
    private val choices = linkedMapOf<Pair<String,String>,String>()
    @Synchronized fun clear() = choices.clear()
    @Synchronized fun record(req: PermissionPromptRequest, optionId: String?, cancelled: Boolean) {
        val sid = req.sessionId?.takeIf { it.isNotBlank() } ?: return
        val tool = req.toolName.takeIf { it.matches(Regex("[A-Za-z0-9_.:-]{1,90}")) } ?: return
        val choice = req.options.firstOrNull { it.optionId == optionId }
        val kind = choice?.kind?.ifBlank { choice.optionId }
        val key = sid to tool
        choices[key] = when {
            cancelled -> "cancelled"
            kind == "allow_always" -> "approved for matching requests in this session"
            kind == "allow_once" -> "one call only, no continuing approval"
            else -> "denied, do not retry without new approval"
        }
        if (choices.size > 128) choices.remove(choices.keys.first())
    }
    @Synchronized fun summary(sid: String) = choices.filterKeys { it.first == sid }.entries
        .joinToString("; ") { "${it.key.second}: ${it.value}" }
}

internal data class SessionCapabilities(
    val provider: String,
    val mode: String,
    val tools: Boolean,
    val browser: Boolean = false,
    val page: Boolean = false,
    val device: String? = null,
    val settings: AntigravitySettings? = null,
    val servers: List<McpServerItem> = emptyList(),
    val decisions: String = "",
) {
    fun prompt() = buildString {
        appendLine("[MS_CAPABILITIES]")
        appendLine("[Model Studio · current turn only] $provider, mode=$mode")
        appendLine("This supersedes earlier tool summaries. Availability is not permission. Obey runtime restrictions, denials and revocations. Never assume or claim an operation without a successful result.")
        if (!tools) {
            appendLine("No live shell, MCP, device-ctl or browser-ctl. Use only provided material. No external actions.")
            appendLine("[/MS_CAPABILITIES]")
            return@buildString
        }
        appendLine("Use only tools actually listed by this session. Request approval for unapproved actions. Never infer device privileges from CLI mode.")
        appendLine("device-ctl: " + (device?.let { "$it currently granted by Android. Recheck device-ctl status before use." }
            ?: "unavailable or no current Android grant. Do not use."))
        appendLine("browser-ctl: " + when {
            !browser -> "unavailable"
            page -> "preview attached; verify current page before use"
            else -> "open only; DOM unavailable until preview attaches"
        })
        if (settings != null) {
            appendLine("Approval policy=${settings.toolPermission}; internet=${settings.internetAccess}. Deny overrides approvals.")
            fun rules(values: List<String>) = values.filter { it.matches(Regex("[A-Za-z0-9_.*:-]{1,90}")) }.take(32)
            appendLine("Tool rules (partial, check actual permissions) deny=${rules(settings.permissions.deny)}, ask=${rules(settings.permissions.ask)}, allow=${rules(settings.permissions.allow)}")
            if (decisions.isNotEmpty()) appendLine("Previous decisions for this session only: $decisions")
            val safe = servers.filter { it.name.matches(Regex("[A-Za-z0-9_.-]{1,64}")) }.take(48)
            appendLine("MCP configured only, NOT confirmed connected or authorized: ${safe.filter { it.enabled }.map { it.name }}")
            appendLine("MCP disabled, do not use: ${safe.filterNot { it.enabled }.map { it.name }}")
        } else appendLine("MCP: only provider-reported live tools; no app MCP grants inherited.")
        appendLine("Stop on missing tools, revoked grants or connection failure and explain the limitation.")
        appendLine("[/MS_CAPABILITIES]")
    }
}
