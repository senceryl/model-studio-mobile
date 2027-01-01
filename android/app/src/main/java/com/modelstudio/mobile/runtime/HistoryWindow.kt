package com.modelstudio.mobile.runtime

/**
 * Positions count complete messages, never SQL chunks. The first two records are
 * always available together even if a user attachment exceeds the page budget.
 */
internal class HistoryWindow(private val end: Int) {
    companion object {
        const val MAX_MESSAGES = 48
        const val SOFT_BYTES = 2L * 1024 * 1024
    }

    init { require(end >= 0) }

    var start = end
        private set
    private var bytes = 0L

    fun include(position: Int, length: Long): Boolean {
        require(length > 0 && position >= 0 && position == start - 1)
        val count = end - start
        if (count >= MAX_MESSAGES || (count >= 2 && length > SOFT_BYTES - bytes)) return false
        bytes += length.coerceAtMost(SOFT_BYTES)
        start = position
        return true
    }
}

/** Map a visible suffix to its absolute range. Never let a page replace earlier positions. */
internal class TranscriptRange(val offset: Int, val size: Int) {
    init {
        require(size >= 0 && offset >= 0 && offset <= Int.MAX_VALUE - size)
    }

    val end = offset + size

    fun position(index: Int): Int {
        require(index in 0..size)
        return offset + index
    }

    fun appendFrom(stored: Int): Int {
        check(stored in offset..end && (offset == 0 || stored > offset)) { "Stale chat history" }
        return stored - offset
    }

    fun updateFrom(stored: Int, from: Int): Int {
        check(position(from) <= stored && stored <= end) { "Invalid checkpoint suffix" }
        return from
    }
}
