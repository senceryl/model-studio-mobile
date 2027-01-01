package com.modelstudio.mobile.viewmodel

import com.modelstudio.mobile.data.CodeSearchMatch
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

internal class CodeSearchController(
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<IdeUiState>,
    private val fallback: String,
    private val find: suspend (List<String>, String) -> List<CodeSearchMatch>,
) {
    private var job: Job? = null
    fun open(initial: String) {
        state.update { it.copy(showCodeSearchSheet = true) }
        run(initial)
    }

    fun close() {
        job?.cancel()
        state.update { it.copy(showCodeSearchSheet = false, isSearchingCode = false) }
    }

    fun run(query: String) {
        job?.cancel()
        val clean = query.trim()
        val owner = state.value
        val dirs = listOf(owner.activeWorkspace.ifBlank { fallback }) + owner.attachedExtraDirs
        state.update { it.copy(codeSearchQuery = query, codeSearchResults = emptyList(), isSearchingCode = clean.isNotBlank()) }
        if (clean.isBlank()) return
        job = scope.launch {
            val result = runCatching { find(dirs, clean) }
            ensureActive()
            state.update {
                if (it.activeWorkspace != owner.activeWorkspace || it.attachedExtraDirs != owner.attachedExtraDirs)
                    it.copy(isSearchingCode = false)
                else it.copy(codeSearchResults = result.getOrDefault(emptyList()), isSearchingCode = false,
                    errorMessage = result.exceptionOrNull()?.message ?: it.errorMessage)
            }
        }
    }
}
