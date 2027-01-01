package com.modelstudio.mobile.viewmodel

import androidx.compose.runtime.*
import com.modelstudio.mobile.data.FilePreviewResponse

/** Main-thread owned. No Activity, editor View or large saved-instance Bundle. */
internal class EditorDrafts(
    private val checkpoint: (String, String, String) -> Unit = { _, _, _ -> },
) {
    private val open = mutableStateMapOf<String, EditorDraft>()
    fun find(path: String) = open[path]
    fun start(file: FilePreviewResponse): EditorDraft {
        require(!file.truncated)
        return open.getOrPut(file.path) { EditorDraft(file.path, file.content, checkpoint) }
    }
    fun restore(file: FilePreviewResponse, saved: EditorSnapshot) {
        if (file.path !in open && (file.truncated || saved.text != file.content)) {
            open[file.path] = EditorDraft(file.path, saved.baseline, checkpoint, saved.text)
        }
    }
    fun discard(draft: EditorDraft) {
        if (!draft.saving && open[draft.path] === draft) {
            open.remove(draft.path)
            checkpoint(draft.path, "", "")
        }
    }
    fun dirtyUnder(path: String) = open.values.any {
        (it.dirty || it.saving) && (it.path == path || it.path.startsWith(path.trimEnd('/') + "/"))
    }
    fun paths() = open.values.filter { it.dirty }.map { it.path }
}

internal class EditorDraft(
    val path: String, original: String,
    private val checkpoint: (String, String, String) -> Unit,
    initial: String = original,
) {
    var baseline by mutableStateOf(original)
        private set
    private var current by mutableStateOf(initial)
    var text: String
        get() = current
        set(value) {
            current = value
            checkpoint(path, baseline, value)
        }
    var saving by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
    var line = 0
    var column = 0
    val dirty get() = text != baseline
    fun begin(): String? {
        if (saving || !dirty) return null
        error = null
        saving = true
        return text
    }
    fun finish(written: String?, failure: String? = null) {
        if (written != null) {
            baseline = written
            checkpoint(path, baseline, current)
        }
        saving = false
        error = failure
    }
}
