package com.modelstudio.mobile.runtime

import com.modelstudio.mobile.data.*
import com.modelstudio.mobile.uiText
import java.io.File

internal object PromptPolicy {
    fun buildOrchestratorPolicyMarkdown(
        store: WorkspaceContextStore,
        tieredModels: TieredModelsSummary = TieredModelsSummary(),
        activeMainModelLabel: String = "",
        extraDirs: List<String> = emptyList(),
    ): String {
        val rawPolicy = store.subagentModelPolicy.trim().lowercase().ifBlank { "auto" }
        val policy = if (rawPolicy in setOf("auto", "inherit", "pro", "flash", "flash_lite")) rawPolicy else "auto"
        val maxWorkers = store.orchestratorMaxWorkers.coerceIn(1, 8)
        val invokeModelParam = when (policy) {
            "inherit" -> "inherit"
            "pro" -> "pro"
            "flash" -> "flash"
            "flash_lite" -> "flash_lite"
            else -> "auto"
        }
        val forbidDowngrade = policy == "inherit" || policy == "pro"

        return buildString {
            appendLine("# Orchestrator & Subagent Policy")
            appendLine()
            appendLine("- **Subagent Model Policy:** `$policy`")
            if (activeMainModelLabel.isNotBlank()) {
                appendLine("- **Active Main / Coordinator Model:** `$activeMainModelLabel`")
            }
            if (policy == "auto") {
                appendLine("- **`invoke_subagent` `Model` parameter:** Choose the best tier (`inherit`, `pro`, `flash`, or `flash_lite`) based on task complexity.")
            } else {
                appendLine("- **`invoke_subagent` `Model` parameter:** Always pass `Model: \"$invokeModelParam\"`.")
            }
            if (forbidDowngrade) {
                appendLine("- **Strict Model Guard:** NEVER pass `Model: \"flash\"` or `Model: \"flash_lite\"` when invoking subagents under this policy.")
            }
            if (tieredModels.proLabel.isNotBlank() || tieredModels.flashLabel.isNotBlank() || tieredModels.flashLiteLabel.isNotBlank()) {
                appendLine("- **Resolved Backend Tier Mapping:**")
                if (tieredModels.proLabel.isNotBlank()) appendLine("  - `pro` -> `${tieredModels.proLabel}` (`${tieredModels.proId}`)")
                if (tieredModels.flashLabel.isNotBlank()) appendLine("  - `flash` -> `${tieredModels.flashLabel}` (`${tieredModels.flashId}`)")
                if (tieredModels.flashLiteLabel.isNotBlank()) appendLine("  - `flash_lite` -> `${tieredModels.flashLiteLabel}` (`${tieredModels.flashLiteId}`)")
            }
            appendLine("- **Max Concurrent Workers:** At most `$maxWorkers` concurrent workers at a time.")
            if (store.orchestratorUseVerifier) {
                appendLine("- **Verifier Requirement:** REQUIRED — assign a dedicated verifier/reviewer worker via `invoke_subagent` to validate builds/tests/changes before declaring the mission complete.")
            } else {
                appendLine("- **Verifier Requirement:** Optional — verify directly unless the user requests an independent verifier.")
            }
            if (store.orchestratorAutoParallel) {
                appendLine("- **Auto-Parallelization:** ENABLED — proactively split independent multi-file or multi-module work across parallel `invoke_subagent` workers.")
            } else {
                appendLine("- **Auto-Parallelization:** On-demand — spawn parallel `invoke_subagent` workers when explicitly requested (`/teamwork`) or when tasks clearly benefit from parallel execution.")
            }
            if (extraDirs.isNotEmpty()) {
                appendLine("- **Attached Extra Directories (`/add-dir`):**")
                extraDirs.forEach { dir -> appendLine("  - `$dir`") }
            }
        }.trimEnd() + "\n"
    }

    fun buildOrchestratorPolicySkillMarkdown(
        store: WorkspaceContextStore,
        tieredModels: TieredModelsSummary = TieredModelsSummary(),
        activeMainModelLabel: String = "",
        extraDirs: List<String> = emptyList(),
    ): String {
        val rawPolicy = store.subagentModelPolicy.trim().lowercase().ifBlank { "auto" }
        val policy = if (rawPolicy in setOf("auto", "inherit", "pro", "flash", "flash_lite")) rawPolicy else "auto"
        val maxWorkers = store.orchestratorMaxWorkers.coerceIn(1, 8)
        val verifierTag = if (store.orchestratorUseVerifier) "required" else "optional"
        val parallelTag = if (store.orchestratorAutoParallel) "auto-parallel" else "on-demand"
        val body = buildOrchestratorPolicyMarkdown(
            store = store,
            tieredModels = tieredModels,
            activeMainModelLabel = activeMainModelLabel,
            extraDirs = extraDirs,
        )
        return buildString {
            appendLine("---")
            appendLine("name: orchestrator-policy")
            appendLine("description: Subagent & orchestrator preferences (model=$policy, maxWorkers=$maxWorkers, verifier=$verifierTag, mode=$parallelTag). Consult only when calling invoke_subagent or /teamwork.")
            appendLine("---")
            appendLine()
            append(body)
        }
    }

    fun enrichPromptForSwarmAndPolicy(
        rawPrompt: String,
        store: WorkspaceContextStore,
        @Suppress("UNUSED_PARAMETER")
        nativeSwarmSkillPath: String?,
    ): String {
        val trimmed = rawPrompt.trim()
        if (trimmed.isEmpty()) return rawPrompt

        val isTeamwork = trimmed.equals("/teamwork", ignoreCase = true) ||
            trimmed.startsWith("/teamwork ", ignoreCase = true) ||
            trimmed.startsWith("/teamwork\n", ignoreCase = true) ||
            trimmed.startsWith("/teamwork\t", ignoreCase = true)

        if (isTeamwork) {
            val argText = trimmed.drop("/teamwork".length).trim()
            val skillHint = if (store.orchestratorPolicyEnabled) {
                " Follow the `orchestrator-policy` skill for subagent model, worker limit, and verifier rules."
            } else {
                ""
            }
            return buildString {
                appendLine("<MOBILE_WORKFLOW>")
                appendLine("The user invoked `/teamwork`. Coordinate parallel workers via `invoke_subagent`.$skillHint")
                appendLine("</MOBILE_WORKFLOW>")
                appendLine()
                if (argText.isNotBlank()) {
                    append(argText)
                } else {
                    append("Mevcut görev için paralel alt ajan ekibiyle çalış.")
                }
            }.trim()
        }

        return rawPrompt
    }

    fun enrichPromptForMobileSkills(
        rawPrompt: String,
        store: WorkspaceContextStore,
        nativeSwarmSkillPath: String?,
        sessionBrainDir: String? = null,
    ): String {
        val trimmed = rawPrompt.trim()
        if (trimmed.isEmpty()) return rawPrompt

        val swarmOrPolicy = enrichPromptForSwarmAndPolicy(rawPrompt, store, nativeSwarmSkillPath)
        if (swarmOrPolicy != rawPrompt) return swarmOrPolicy

        if (!trimmed.startsWith("/")) return rawPrompt
        val cmdToken = trimmed.substringBefore(' ').substringBefore('\n').lowercase()
        val argText = trimmed.drop(cmdToken.length).trim()

        val directive = when (cmdToken) {
            "/plan" -> buildString {
                appendLine("The user invoked `/plan` in Model Studio Mobile.")
                appendLine("Explore the workspace thoroughly and produce a clear, step-by-step Implementation Plan in Markdown (Goals, Step-by-Step Changes, Verification).")
                if (!sessionBrainDir.isNullOrBlank()) {
                    appendLine("Also save the Markdown plan to `$sessionBrainDir/implementation_plan.md` so the user can review it in the mobile `/artifact` sheet.")
                }
                append("Wait for user approval before editing code.")
            }
            "/grill-me" -> buildString {
                appendLine("The user invoked `/grill-me` in Model Studio Mobile.")
                appendLine("Interview the user ONE clear question at a time to resolve design decisions before implementing.")
                append("Format choices as numbered lines (`1.`, `2.`, `3.`) with `(Önerilen)` on the recommended option so mobile quick-reply chips work cleanly.")
            }
            "/goal" -> "The user invoked `/goal`. Work autonomously end-to-end until the objective is completely implemented and verified with real build/test outputs. Do not stop midway."
            "/boost" -> "The user invoked `/boost`. Apply deep multi-angle reasoning, verify edge cases, and rigorously test your solution."
            "/fast" -> "The user invoked `/fast`. Skip lengthy planning and implement the requested change directly, concisely, and cleanly."
            "/compact" -> return trimmed
            "/learn" -> "The user invoked `/learn`. Capture the session's corrections or setup solution as a reusable rule or skill markdown proposal."
            "/review" -> "The user invoked `/review`. Inspect current workspace changes (`git diff` / `git status`) and provide a senior code review covering correctness, bugs, edge cases, and security."
            "/agy-customizations" -> "The user invoked `/agy-customizations`. Help create, edit, or explain mobile-compatible rules (`.agents/rules/`), workflows (`.agents/workflows/`), skills (`SKILL.md`), or MCP configs."
            "/antigravity-guide" -> "The user invoked `/antigravity-guide`. Answer the user's question about Model Studio Mobile features, slash commands, models, Termux/PRoot, and remote control."
            else -> return rawPrompt
        }

        return buildString {
            appendLine("<MOBILE_WORKFLOW>")
            appendLine(directive)
            appendLine("NEVER reply that `$cmdToken` does not exist.")
            appendLine("</MOBILE_WORKFLOW>")
            appendLine()
            if (argText.isNotBlank()) {
                append(argText)
            } else {
                append("Kullanıcının `$cmdToken` isteğini mevcut çalışma alanı bağlamında başlat.")
            }
        }.trim()
    }
}
