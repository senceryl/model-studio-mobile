package com.modelstudio.mobile.viewmodel

import com.modelstudio.mobile.runtime.StudioRuntime
import com.modelstudio.mobile.uiText
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

internal class ProjectFilesController(
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<IdeUiState>,
    private val runtime: StudioRuntime,
    private val recovery: EditorRecovery,
    private val refresh: () -> Unit,
) {
    val drafts = EditorDrafts(recovery::update)
    private var previewVersion = 0L
    private var treeVersion = 0L

    fun loadWorkspaceTree(path: String) {
        val request = ++treeVersion
        val owner = state.value.activeWorkspace
        scope.launch {
            val result = runCatching { withContext(Dispatchers.IO) { runtime.listDirectory(path) } }
            if (!isActive || request != treeVersion || owner != state.value.activeWorkspace) return@launch
            result.onSuccess { tree -> state.update { it.copy(workspaceTree = tree) } }
                .onFailure { err -> state.update { it.copy(errorMessage = err.message) } }
        }
    }

    fun openFilePreview(path: String, jumpLine: Int? = null) {
        val request = ++previewVersion
        val owner = state.value.activeWorkspace
        val restore = drafts.find(path) == null
        scope.launch {
            val result = runCatching { withContext(Dispatchers.IO) {
                val file = runtime.readTextFile(path)
                file to if (restore) runCatching { recovery.read(file.path) } else null
            } }
            if (!isActive || request != previewVersion || owner != state.value.activeWorkspace) return@launch
            result.onSuccess { (preview, saved) ->
                val prior = drafts.find(preview.path)
                if (prior != null && !prior.dirty) drafts.discard(prior)
                saved?.onSuccess { snapshot ->
                    if (snapshot != null) {
                        if (snapshot.text == preview.content && !preview.truncated) recovery.update(preview.path, "", "")
                        else drafts.restore(preview, snapshot)
                    }
                }?.onFailure {
                    state.update { it.copy(errorMessage = uiText("Taslak kaydedilemedi. Depolama alanını kontrol edin.")) }
                }
                state.update { s ->
                    val tab = EditorTabItem(preview.path, preview.name)
                    val updatedTabs = if (s.openEditorTabs.any { it.path == preview.path }) {
                        s.openEditorTabs
                    } else {
                        (s.openEditorTabs + tab).takeLast(MAX_EDITOR_TABS)
                    }
                    s.copy(
                        filePreview = preview,
                        openEditorTabs = updatedTabs,
                        pendingEditorJumpLine = jumpLine,
                    )
                }
            }
                .onFailure { err -> state.update { it.copy(errorMessage = err.message) } }
        }
    }

    fun consumePendingJumpLine() {
        state.update { if (it.pendingEditorJumpLine == null) it else it.copy(pendingEditorJumpLine = null) }
    }

    fun setEditorFontSize(sizeSp: Float) {
        val clamped = sizeSp.coerceIn(10f, 24f)
        state.update { it.copy(editorFontSizeSp = clamped) }
    }

    fun closeEditorTab(path: String) {
        val current = state.value
        val remaining = current.openEditorTabs.filterNot { it.path == path }
        val wasActive = current.filePreview?.path == path
        if (!wasActive) {
            state.update { it.copy(openEditorTabs = remaining) }
            return
        }
        val nextTab = remaining.lastOrNull()
        state.update { it.copy(openEditorTabs = remaining, filePreview = if (nextTab == null) null else it.filePreview) }
        if (nextTab != null) {
            openFilePreview(nextTab.path)
        } else {
            previewVersion++
        }
    }

    fun closeOtherEditorTabs(keepPath: String) {
        state.update { s ->
            val kept = s.openEditorTabs.filter { it.path == keepPath || drafts.find(it.path)?.dirty == true }
            s.copy(openEditorTabs = kept)
        }
    }

    fun closeFilePreview() {
        previewVersion++
        state.update { it.copy(filePreview = null, pendingEditorJumpLine = null) }
    }

    fun createNewFile(dirPath: String, fileName: String) {
        scope.launch {
            val owner = state.value.activeWorkspace
            val res = withContext(Dispatchers.IO) { runtime.createTextFile(dirPath, fileName) }
            if (owner != state.value.activeWorkspace) return@launch
            res.onSuccess { f ->
                loadWorkspaceTree(dirPath)
                openFilePreview(f.absolutePath)
                state.update { it.copy(statusBanner = uiText("Dosya oluşturuldu: {0}", f.name)) }
            }.onFailure { err ->
                state.update { it.copy(errorMessage = err.message) }
            }
        }
    }

    fun createNewFolder(dirPath: String, folderName: String) {
        scope.launch {
            val owner = state.value.activeWorkspace
            val res = withContext(Dispatchers.IO) { runtime.createFolder(dirPath, folderName) }
            if (owner != state.value.activeWorkspace) return@launch
            res.onSuccess { f ->
                loadWorkspaceTree(dirPath)
                state.update { it.copy(statusBanner = uiText("Klasör oluşturuldu: {0}", f.name)) }
            }.onFailure { err ->
                state.update { it.copy(errorMessage = err.message) }
            }
        }
    }

    fun saveFileContent(draft: EditorDraft, close: Boolean) {
        val owner = state.value.activeWorkspace
        val original = state.value.filePreview ?: return
        if (original.path != draft.path || original.truncated || drafts.find(draft.path) !== draft) return
        val request = previewVersion
        val content = draft.begin() ?: return
        val base = draft.baseline
        fun current() = owner == state.value.activeWorkspace && request == previewVersion &&
            state.value.filePreview?.path == original.path
        scope.launch {
            try {
                val saved = withContext(Dispatchers.IO) {
                    val size = content.toByteArray().size
                    require(size <= 256 * 1024 && '\u0000' !in content) { uiText("Düzenleme sınırı 256 KB. Yalnızca metin kaydedilebilir.") }
                    runtime.writeTextFile(draft.path, content, base).getOrThrow()
                    original.copy(content = content, size = size.toLong())
                }
                draft.finish(content)
                if (!current()) return@launch
                state.update { it.copy(filePreview = saved, statusBanner = uiText("Dosya kaydedildi ✓")) }
                if (close && !draft.dirty) {
                    drafts.discard(draft)
                    closeFilePreview()
                }
                refresh()
            } catch (err: CancellationException) {
                draft.finish(null)
                throw err
            } catch (err: Exception) {
                draft.finish(null, uiText("Kaydetme hatası: {0}", err.message))
                if (current()) openFilePreview(draft.path)
            }
        }
    }

    fun deleteFileOrFolder(path: String) {
        if (drafts.dirtyUnder(path)) {
            state.update { it.copy(errorMessage = uiText("Önce açık taslağı kaydedin veya iptal edin.")) }
            return
        }
        scope.launch {
            val owner = state.value.activeWorkspace
            val res = withContext(Dispatchers.IO) { runtime.deleteFileOrFolder(path) }
            if (owner != state.value.activeWorkspace) return@launch
            res.onSuccess {
                val currentDir = state.value.workspaceTree.path.ifBlank { state.value.activeWorkspace }
                previewVersion++
                state.value.filePreview?.path?.let {
                    if (it == path || it.startsWith(path.trimEnd('/') + "/")) closeFilePreview()
                }
                state.update { s ->
                    s.copy(
                        openEditorTabs = s.openEditorTabs.filterNot { tab ->
                            tab.path == path || tab.path.startsWith(path.trimEnd('/') + "/")
                        }
                    )
                }
                loadWorkspaceTree(currentDir)
                refresh()
                state.update { it.copy(statusBanner = uiText("Silindi: {0}", path.substringAfterLast('/'))) }
            }.onFailure { err ->
                state.update { it.copy(errorMessage = err.message) }
            }
        }
    }

    private companion object {
        const val MAX_EDITOR_TABS = 12
    }
}
