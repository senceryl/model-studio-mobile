package com.modelstudio.mobile.viewmodel

import com.modelstudio.mobile.data.ActiveProvider
import com.modelstudio.mobile.studio.StudioData

internal data class ContextReading(val count: Long, val limit: Long = MAX_CONTEXT, val estimated: Boolean = false) {
    val value get() = (if (estimated) "≈" else "") + count
    val capacity get() = limit.takeIf { it > 0 }?.toString() ?: "—"
}

internal fun IdeUiState.contextReading(data: StudioData): ContextReading {
    if (activeProvider == ActiveProvider.AGY && contextUsedTokens > 0)
        return ContextReading(contextUsedTokens, contextLimit(contextWindowTokens))
    val room = data.room()
    // The team rebuilds a bounded prompt every turn. Total spend includes helpers and is not a window size.
    val chars = if (activeProvider == ActiveProvider.TEAM && room != null && room.messages.isNotEmpty()) {
        data.summary(room).length.toLong()
    } else {
        // Earlier pages are a reading aid. Loading them must not inflate model occupancy.
        messages.asReversed().asSequence().filter { it.role == "user" || it.role == "assistant" }
            .take(10).sumOf { it.text.length.toLong() }
    }
    val count = when {
        activeProvider == ActiveProvider.TEAM -> (chars + 2) / 3
        contextUsedTokens > 0 -> contextUsedTokens
        else -> messages.estimateWindow()
    }
    return ContextReading(count, estimated = count > 0)
}
