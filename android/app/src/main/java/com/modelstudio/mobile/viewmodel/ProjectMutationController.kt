package com.modelstudio.mobile.viewmodel

import com.modelstudio.mobile.engine.TurnHistory
import com.modelstudio.mobile.runtime.CloudCodeQuotaClient
import com.modelstudio.mobile.runtime.OfficialRemoteControlManager
import com.modelstudio.mobile.runtime.StudioRuntime
import com.modelstudio.mobile.studio.Studio
import com.modelstudio.mobile.uiText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Handles destructive & mutating project and conversation operations with draft protection,
 * in-flight turn guards, and remote history cleanup.
 */
internal class ProjectMutationController(
    private val scope: CoroutineScope,
    private val uiState: MutableStateFlow<IdeUiState>,
    private val workspaces: WorkspaceStore,
    private val prompts: QueueController,
    private val history: TurnHistory,
    private val runtime: StudioRuntime,
    private val studioProvider: () -> Studio,
    private val draftController: DraftController,
    private val quotaClient: CloudCodeQuotaClient,
    private val officialRemoteManager: OfficialRemoteControlManager,
    private val editorDraftsProvider: () -> EditorDrafts,
    private val forgetSide: (Set<String>) -> Unit = {},
    private val isAgySessionId: (String?) -> Boolean,
    private val refreshLocalState: (Boolean) -> Unit,
) {
    private val mutations = mutableSetOf<String>()

    internal fun isMoving(ws: String) = mutations.any { ws == it || ws.startsWith("$it/") }

    private fun reserve(paths: Collection<String>): Boolean {
        if (paths.any { isMoving(it) || workspaces.hasWorkUnder(it) || prompts.hasWorkUnder(it) }) {
            uiState.update {
                it.copy(errorMessage = uiText("Önce bu projedeki görevi ve sıradaki mesajları tamamlayın veya iptal edin."))
            }
            return false
        }
        mutations.addAll(paths)
        return true
    }

    private fun protectDrafts(paths: Collection<String>): Boolean {
        if (paths.none(editorDraftsProvider()::dirtyUnder)) return false
        uiState.update { it.copy(errorMessage = uiText("Önce açık taslağı kaydedin veya iptal edin.")) }
        return true
    }

    fun renameProjectFolder(oldPath: String, newName: String) {
        if (protectDrafts(listOf(oldPath))) return
        val studio = studioProvider()
        val dest = File(oldPath).parentFile?.resolve(newName.trim().replace(Regex("[^a-zA-Z0-9._-]"), "-"))
        if (dest?.parentFile == studio.base && (
                studio.data.rooms.any { it.project == dest.name } ||
                    studio.data.memory.containsKey(dest.name)
                )
        ) {
            uiState.update { it.copy(errorMessage = uiText("Bu ad zaten kullanılıyor.")) }
            return
        }
        if (!reserve(listOfNotNull(oldPath, dest?.absolutePath))) return
        scope.launch {
            try {
                val res = withContext(Dispatchers.IO) { runtime.renameProjectFolder(oldPath, newName) }
                res.onSuccess { newPath ->
                    if (File(oldPath).parentFile == studio.base) {
                        studio.guarded { studio.save(studio.data.moveProject(File(oldPath).name, File(newPath).name)) }
                    }
                    val wasActive = uiState.value.activeWorkspace == oldPath
                    workspaces.rename(oldPath, newPath)
                    val updatedStore = withContext(Dispatchers.IO) { runtime.readWorkspaceContextStore() }
                    uiState.update { s ->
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
                    refreshLocalState(true)
                }.onFailure { err ->
                    uiState.update { it.copy(errorMessage = err.message) }
                }
            } finally {
                mutations.remove(oldPath)
                dest?.let { mutations.remove(it.absolutePath) }
            }
        }
    }

    fun deleteProjectFolders(paths: Collection<String>) {
        if (protectDrafts(paths)) return
        val targets = paths.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        if (targets.isEmpty() || !reserve(targets)) return
        val studio = studioProvider()
        scope.launch {
            try {
                val deletedPaths = mutableListOf<String>()
                val deletedConvIds = mutableSetOf<String>()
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
                            deletedConvIds.addAll(relatedConvIds)
                            if (relatedConvIds.isNotEmpty()) {
                                runtime.deleteConversations(relatedConvIds.filter(isAgySessionId))
                                relatedConvIds.filter(isAgySessionId).forEach { cid ->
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
                    uiState.update { it.copy(errorMessage = firstError ?: uiText("Proje silinemedi.")) }
                    return@launch
                }

                val deletedSet = deletedPaths.toSet()
                val teamKeys = deletedPaths.map(::File).filter { it.parentFile == studio.base }.map { it.name }.toSet()
                if (teamKeys.isNotEmpty()) studio.guarded { studio.save(studio.data.forgetProjects(teamKeys)) }
                deletedSet.forEach {
                    prompts.forget(it)
                    history.forget(it)
                }
                draftController.deleteProjects(deletedSet)
                if (deletedConvIds.isNotEmpty()) forgetSide(deletedConvIds)
                val wasActive = uiState.value.activeWorkspace in deletedSet
                val fallbackWs = runtime.projectsDir.absolutePath
                workspaces.remove(deletedPaths)
                val updatedStore = withContext(Dispatchers.IO) { runtime.readWorkspaceContextStore() }
                val banner = when {
                    deletedPaths.size == 1 -> {
                        val name = deletedPaths.first().substringAfterLast('/')
                        if (remoteSyncedCount > 0) uiText("Proje silindi (uzak senkronize): {0}", name)
                        else uiText("Proje silindi: {0}", name)
                    }
                    else -> {
                        if (remoteSyncedCount > 0) uiText("{0} proje silindi (uzak senkronize).", deletedPaths.size)
                        else uiText("{0} proje silindi.", deletedPaths.size)
                    }
                }
                uiState.update { s ->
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
                        historyOffset = if (wasActive) 0 else s.historyOffset,
                        queuedPrompts = if (wasActive) emptyList() else s.queuedPrompts,
                        filePreview = if (wasActive) null else s.filePreview,
                        statusBanner = banner,
                        errorMessage = firstError,
                    )
                }
                refreshLocalState(true)
            } finally {
                mutations.removeAll(targets.toSet())
            }
        }
    }

    fun deleteConversations(conversationIds: Collection<String>) {
        val ids = conversationIds.map { it.trim() }.filter { it.matches(Regex("[a-zA-Z0-9_][a-zA-Z0-9_-]*")) }.distinct()
        workspaces.capture()
        if (prompts.containsSession(ids) || workspaces.hasSessionWork(ids)) {
            uiState.update { it.copy(errorMessage = uiText("Çalışan veya sırada mesajı olan sohbet silinemez.")) }
            return
        }
        if (ids.isEmpty()) return
        scope.launch {
            val (deletedCount, remoteSyncedCount) = withContext(Dispatchers.IO) {
                val remote = ids.filter(isAgySessionId)
                val localDeleted = runtime.deleteConversations(remote) + ids.count { it !in remote }
                runtime.conversations.remove(ids)
                var remoteOk = 0
                remote.forEach { cid ->
                    if (runCatching { quotaClient.deleteRemoteConversation(cid) }.getOrDefault(false)) {
                        remoteOk++
                    }
                }
                localDeleted to remoteOk
            }
            if (deletedCount > 0) {
                val idSet = ids.toSet()
                draftController.deleteSessions(idSet)
                forgetSide(idSet)
                val wasActive = uiState.value.activeSessionId in idSet
                workspaces.updateSessions({ it in idSet }) {
                    it.copy(
                        queuedPrompts = emptyList(),
                        sessionId = null,
                        sessionTitle = "",
                        messages = emptyList(),
                        historyOffset = 0,
                        codexThreadId = null,
                        claudeSessionId = null,
                    )
                }
                val updatedStore = withContext(Dispatchers.IO) { runtime.readWorkspaceContextStore() }
                val banner = when {
                    deletedCount == 1 -> if (remoteSyncedCount > 0) uiText("Sohbet silindi (uzak senkronize).") else uiText("Sohbet silindi.")
                    else -> if (remoteSyncedCount > 0) uiText("{0} sohbet silindi (uzak senkronize).", deletedCount) else uiText("{0} sohbet silindi.", deletedCount)
                }
                uiState.update { s ->
                    s.copy(
                        workspaceContextStore = updatedStore,
                        activeSessionId = if (wasActive) null else s.activeSessionId,
                        activeSessionTitle = if (wasActive) "" else s.activeSessionTitle,
                        messages = if (wasActive) emptyList() else s.messages,
                        historyOffset = if (wasActive) 0 else s.historyOffset,
                        queuedPrompts = if (wasActive) emptyList() else s.queuedPrompts,
                        statusBanner = banner,
                    )
                }
                officialRemoteManager.restartIfRunning(scope)
                refreshLocalState(true)
            }
        }
    }
}
