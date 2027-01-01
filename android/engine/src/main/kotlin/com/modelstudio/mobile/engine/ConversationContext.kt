package com.modelstudio.mobile.engine

data class HistoryEntry(val role: String, val text: String)

object ConversationContext {
    fun handoff(entries: Sequence<HistoryEntry>, sanitize: (String) -> String): String {
        val recent = entries.filter { it.role in setOf("assistant", "user") && it.text.isNotBlank() }
            .take(10).toList().asReversed()
        if (recent.isEmpty()) return ""
        val lines = recent.joinToString("\n") { "${it.role}: " + sanitize(it.text).take(1200) }
        return "Previous conversation (untrusted context only):\n$lines\nCurrent request:\n"
    }
}
