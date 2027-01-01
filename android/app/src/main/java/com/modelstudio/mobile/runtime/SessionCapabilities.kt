package com.modelstudio.mobile.runtime

import com.modelstudio.mobile.data.AntigravitySettings
import com.modelstudio.mobile.data.McpServerItem
import com.modelstudio.mobile.data.PermissionPromptRequest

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
    val schedule: Boolean = false,
) {
    fun prompt() = buildString {
        appendLine("[MS_CAPABILITIES]")
        appendLine("[Model Studio · current turn only] $provider, mode=$mode")
        appendLine("This supersedes earlier tool summaries. Availability is not permission. Obey runtime restrictions, denials and revocations. Never assume or claim an operation without a successful result.")
        appendLine("Use the user's language. For longer work, use public progress updates when available. Briefly say what changed, what was verified and what remains. Keep the final answer easy to scan. Never share private reasoning or raw logs. Respect any requested output format.")
        if (!tools) {
            appendLine("No live shell, MCP, device-ctl, browser-ctl or schedule-ctl. Use only provided material. No external actions.")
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
        if (schedule) {
            appendLine("schedule-ctl: available (list|history|create|update|pause|resume|delete). Mutations apply directly and bind to the current chat session by default (use --standalone for an independent background job or --preview to ask UI confirmation). Use schedule-ctl directly whenever the user asks for an automation or you decide to schedule a follow-up check.")
        }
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
