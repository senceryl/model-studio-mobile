package com.modelstudio.mobile.viewmodel

import com.modelstudio.mobile.data.*
import kotlinx.coroutines.flow.MutableStateFlow

internal data class WorkspaceRuntimeSnapshot(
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
    val historyOffset: Int = 0,
)

/** A snapshot and the visible projection are committed under the same lock.
 * The UI flow can also change outside this class, so retry on a competing update.
 * Transformations must be pure. */
internal class WorkspaceStore(private val state: MutableStateFlow<IdeUiState>) {
    private val snapshots = mutableMapOf<String, WorkspaceRuntimeSnapshot>()

    @Synchronized operator fun get(ws: String) = snapshots[ws]
    @Synchronized fun current(ws: String): WorkspaceRuntimeSnapshot {
        val ui = state.value
        return if (ui.activeWorkspace == ws) snapshot(ui, snapshots[ws])
            else snapshots[ws] ?: WorkspaceRuntimeSnapshot(workspacePath = ws)
    }

    @Synchronized fun capture() {
        val current = state.value
        val ws = current.activeWorkspace
        if (ws.isNotBlank()) snapshots[ws] = snapshot(current, snapshots[ws])
    }

    private fun snapshot(state: IdeUiState, existing: WorkspaceRuntimeSnapshot?) =
        WorkspaceRuntimeSnapshot(
            workspacePath = state.activeWorkspace,
            sessionId = state.activeSessionId,
            sessionTitle = state.activeSessionTitle,
            modelId = state.selectedModelId, modelLabel = state.selectedModelLabel, mode = state.selectedMode,
            messages = state.messages, historyOffset = state.historyOffset,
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

    @Synchronized fun update(ws: String, transform: (WorkspaceRuntimeSnapshot) -> WorkspaceRuntimeSnapshot) {
        if (ws.isBlank()) return
        while (true) {
            val ui = state.value
            val previous = snapshots[ws]
            val current = if (ui.activeWorkspace == ws) snapshot(ui, previous)
                else previous ?: WorkspaceRuntimeSnapshot(workspacePath = ws)
            val next = transform(current)
            val busySet = busyPaths().toMutableSet()
            if (next.isSendingPrompt) busySet.add(ws) else busySet.remove(ws)
            val projected = if (ui.activeWorkspace == ws) {
                ui.copy(
                    activeSessionId = next.sessionId,
                    activeSessionTitle = next.sessionTitle,
                    messages = next.messages, historyOffset = next.historyOffset,
                    isSendingPrompt = next.isSendingPrompt,
                    turnStartedAtMs = next.turnStartedAtMs,
                    lastAgentActivityMs = next.lastAgentActivityMs,
                    currentActivityLabel = next.currentActivityLabel,
                    contextUsedTokens = next.contextUsedTokens,
                    contextWindowTokens = next.contextWindowTokens,
                    sessionTotalTokens = next.sessionTotalTokens,
                    queuedPrompts = next.queuedPrompts,
                    pendingImages = next.pendingImages,
                    pendingFiles = next.pendingFiles,
                    busyWorkspaces = busySet,
                )
            } else {
                ui.copy(busyWorkspaces = busySet)
            }

            snapshots[ws] = next
            if (state.compareAndSet(ui, projected)) return
            if (previous == null) snapshots.remove(ws) else snapshots[ws] = previous
        }
    }

    @Synchronized fun resolve(session: String?): String? {
        val ui = state.value
        if (session.isNullOrBlank() || session == ui.activeSessionId) return ui.activeWorkspace.ifBlank { null }
        return snapshots.values.firstOrNull { it.sessionId == session && it.workspacePath != ui.activeWorkspace }?.workspacePath
    }

    @Synchronized fun busyPaths() = snapshots.values.filter { it.isSendingPrompt }.map { it.workspacePath }.toSet()
    @Synchronized fun knownWorkspaces(): Set<String> =
        (snapshots.keys + state.value.activeWorkspace).filter { it.isNotBlank() }.toSet()
    @Synchronized fun hasWork(ws: String) = current(ws).let { it.isSendingPrompt || it.queuedPrompts.isNotEmpty() }
    @Synchronized fun hasWorkUnder(path: String) =
        (snapshots.keys + state.value.activeWorkspace).any { (it == path || it.startsWith("$path/")) && hasWork(it) }
    @Synchronized fun hasSessionWork(ids: Collection<String>): Boolean {
        val ui = state.value
        if (ui.activeSessionId in ids && (ui.isSendingPrompt || ui.queuedPrompts.isNotEmpty())) return true
        return snapshots.values.any {
            it.workspacePath != ui.activeWorkspace && it.sessionId in ids &&
                (it.isSendingPrompt || it.queuedPrompts.isNotEmpty())
        }
    }
    @Synchronized fun closeIdle(ws: String) { if (!hasWork(ws)) snapshots.remove(ws) }
    @Synchronized fun put(snapshot: WorkspaceRuntimeSnapshot) { snapshots[snapshot.workspacePath] = snapshot }
    @Synchronized fun remove(paths: Collection<String>) { paths.forEach(snapshots::remove) }
    @Synchronized fun rename(from: String, to: String) {
        snapshots.remove(from)?.let { snapshots[to] = it.copy(workspacePath = to) }
    }
    @Synchronized fun updateSessions(match: (String?) -> Boolean, change: (WorkspaceRuntimeSnapshot) -> WorkspaceRuntimeSnapshot) {
        snapshots.entries.forEach { if (match(it.value.sessionId)) it.setValue(change(it.value)) }
    }
}
