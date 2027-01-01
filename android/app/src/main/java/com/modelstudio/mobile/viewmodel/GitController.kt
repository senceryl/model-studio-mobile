package com.modelstudio.mobile.viewmodel

import com.modelstudio.mobile.data.ChatMessage
import com.modelstudio.mobile.runtime.TermuxCommandResult
import com.modelstudio.mobile.uiText
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal class GitController(
    private val scope: CoroutineScope,
    private val ui: MutableStateFlow<IdeUiState>,
    private val store: WorkspaceStore,
    private val projects: File,
    private val execute: suspend (String, String, Long) -> TermuxCommandResult,
    private val refresh: () -> Unit,
    private val select: (String) -> Unit,
) {
    private fun argument(value: String) = "'" + value.replace("'", "'\\''") + "'"

    private suspend fun run(command: String, cwd: String, timeout: Long) = try {
        execute(command, cwd, timeout)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        TermuxCommandResult(1, e.message ?: e.javaClass.simpleName)
    }

    fun clone(repoUrl: String, folderName: String) {
        val url = repoUrl.trim()
        val origin = ui.value
        if (url.isBlank() || origin.isRunningTermuxCmd) return
        val name = folderName.trim().ifBlank {
            url.trimEnd('/').substringAfterLast('/').removeSuffix(".git")
        }.replace(Regex("[^a-zA-Z0-9._-]"), "-")
        val target = File(projects, name.takeUnless { it in setOf("", ".", "..") } ?: "cloned-repo")
        ui.update { it.copy(isRunningTermuxCmd = true, errorMessage = null, statusBanner = uiText("Git deposu klonlanıyor...")) }
        scope.launch {
            val result = try {
                run("git clone -- " + argument(url) + " " + argument(target.absolutePath), projects.absolutePath, 240)
            } finally {
                ui.update { it.copy(isRunningTermuxCmd = false, statusBanner = null) }
            }
            if (result.exitCode == 0 && target.isDirectory) {
                val now = ui.value
                if (now.activeWorkspace == origin.activeWorkspace && now.activeSessionId == origin.activeSessionId) {
                    select(target.absolutePath)
                } else refresh()
                ui.update { it.copy(statusBanner = uiText("Repo klonlandı: {0}", target.name)) }
            } else {
                ui.update { it.copy(errorMessage = uiText("Git clone başarısız: {0}", result.output.take(300))) }
            }
        }
    }

    fun action(action: String, message: String?, targetPath: String? = null) {
        val cleanPath = targetPath?.trim()?.takeIf { it.isNotBlank() }
        val command = when (action) {
            "stage" -> if (cleanPath != null) "git add -- " + argument(cleanPath) else "git add -A"
            "unstage" -> if (cleanPath != null) "git reset HEAD -- " + argument(cleanPath) else "git reset HEAD"
            "discard" -> if (cleanPath != null) "git checkout -- " + argument(cleanPath) else "git checkout -- ."
            "commit" -> "git commit -m " + argument(message.orEmpty())
            "push" -> "git push"
            "pull" -> "git pull --ff-only"
            "fetch" -> "git fetch --all --prune"
            "stash" -> if (!message.isNullOrBlank()) "git stash push -u -m " + argument(message) else "git stash push -u"
            "stash_pop" -> "git stash pop"
            "checkout" -> {
                val branch = message?.trim().orEmpty()
                if (!isValidBranchName(branch)) return
                "git checkout " + argument(branch)
            }
            "create_branch" -> {
                val branch = message?.trim().orEmpty()
                if (!isValidBranchName(branch)) return
                "git checkout -b " + argument(branch)
            }
            else -> return
        }
        submit(command, action)
    }

    fun refreshMetadata() {
        val workspace = ui.value.activeWorkspace
        if (workspace.isBlank()) return
        scope.launch {
            val branchesRes = run("git branch --format='%(refname:short)'", workspace, 15)
            val logRes = run("git log -n 12 --oneline --decorate", workspace, 15)
            ui.update { s ->
                if (s.activeWorkspace != workspace) s else s.copy(
                    gitBranches = if (branchesRes.exitCode == 0) {
                        branchesRes.output.lines().map { it.trim() }.filter { it.isNotBlank() }
                    } else s.gitBranches,
                    gitLogSummary = if (logRes.exitCode == 0) logRes.output.trim() else s.gitLogSummary,
                )
            }
        }
    }

    /**
     * Creates a lightweight non-destructive pre-agent Git checkpoint using `git stash create`
     * stored under a dedicated ref, so user edits can be inspected or restored even if an agent fails.
     */
    fun createCheckpoint(label: String = "pre-agent") {
        val workspace = ui.value.activeWorkspace
        if (workspace.isBlank()) return
        scope.launch {
            val safeLabel = label.replace(Regex("[^a-zA-Z0-9._-]"), "-").take(40).ifBlank { "checkpoint" }
            val cmd = "ref=\$(git stash create \"model-studio-$safeLabel\" 2>/dev/null); " +
                "if [ -n \"\$ref\" ]; then git update-ref refs/model-studio/checkpoints/latest \"\$ref\" && printf '%s' \"\$ref\"; " +
                "else git rev-parse --short HEAD 2>/dev/null; fi"
            val result = run(cmd, workspace, 20)
            val ref = result.output.trim().lineSequence().lastOrNull().orEmpty()
            if (result.exitCode == 0 && ref.isNotBlank()) {
                ui.update { s ->
                    if (s.activeWorkspace != workspace) s else s.copy(
                        lastGitCheckpointRef = ref,
                        statusBanner = uiText("Git kontrol noktası oluşturuldu: {0}", ref.take(10)),
                    )
                }
            }
        }
    }

    fun restoreLastCheckpoint() {
        val ref = ui.value.lastGitCheckpointRef.trim()
        if (ref.isBlank() || !ref.matches(Regex("[0-9a-fA-F]{7,40}"))) return
        submit("git stash apply " + argument(ref), "checkpoint_restore")
    }

    companion object {
        internal fun isValidBranchName(name: String): Boolean {
            if (name.isBlank() || name.length > 120) return false
            if (name.startsWith("-") || name.contains("..") || name.contains("@{") || name.endsWith(".lock")) return false
            return name.matches(Regex("[A-Za-z0-9._/-]+"))
        }
    }

    fun cli(arguments: String) {
        if (arguments.isNotBlank()) submit("git " + arguments.trim(), null)
    }

    private fun submit(command: String, action: String?) {
        val origin = ui.value
        val workspace = origin.activeWorkspace
        val session = origin.activeSessionId
        scope.launch {
            val result = run(command, workspace.ifBlank { projects.absolutePath }, if (action == null) 60 else 30)
            val ok = result.exitCode == 0
            val message = if (action == null) ChatMessage(
                id = UUID.randomUUID().toString(), role = "system",
                text = "**$ $command**\n```\n" + result.output.ifBlank { "(exit=" + result.exitCode + ")" }.take(2500) + "\n```",
            ) else null
            if (message != null && workspace.isNotBlank()) store.update(workspace) {
                when {
                    it.sessionId != session -> it
                    // Streaming events update the final assistant message in place.
                    it.isSendingPrompt && it.messages.lastOrNull()?.role == "assistant" ->
                        it.copy(messages = it.messages.toMutableList().apply { add(lastIndex, message) })
                    else -> it.copy(messages = it.messages + message)
                }
            }
            ui.update {
                if (it.activeWorkspace != workspace || it.activeSessionId != session) it
                else it.copy(
                    messages = if (message != null && workspace.isBlank()) it.messages + message else it.messages,
                    statusBanner = when {
                        !ok -> null
                        action == null -> uiText("{0} tamamlandı.", command)
                        else -> uiText("Git ({0}) tamamlandı.", action)
                    },
                    errorMessage = if (ok) null else result.output.take(300),
                )
            }
            if (ui.value.activeWorkspace == workspace) refresh()
        }
    }
}
