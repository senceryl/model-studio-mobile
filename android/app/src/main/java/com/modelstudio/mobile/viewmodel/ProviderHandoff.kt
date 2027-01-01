package com.modelstudio.mobile.viewmodel

import com.modelstudio.mobile.data.*
import com.modelstudio.mobile.studio.clean
import com.modelstudio.mobile.uiText

// Stored identities are independent of UI locale and selected model. Older
// versions only persisted the display label, so support those transcripts too.
internal fun ChatMessage.originProvider(): ActiveProvider? {
    ActiveProvider.fromId(originId)?.let { return it }
    val label = providerLabel.trim()
    return ActiveProvider.entries.firstOrNull { label.startsWith(it.title, true) || label.startsWith(it.id, true) }
        ?: when {
            label.startsWith("Gemini", true) -> ActiveProvider.AGY
            label.startsWith("Ortak Ekip", true) || label.startsWith("共同团队") -> ActiveProvider.TEAM
            else -> null
        }
}

internal fun List<ChatMessage>.transferSource(destination: ActiveProvider): ActiveProvider? {
    val last = asReversed().firstOrNull {
        it.role == "assistant" && !it.isStreaming && it.turnOutcome !in setOf("failed", "cancelled") &&
            (it.text.isNotBlank() || it.compactSummary.isNotBlank())
    } ?: return null
    return last.originProvider()?.takeUnless { it == destination }
}

internal fun transferTranscript(messages: List<ChatMessage>): String = clean(buildString {
    val seenPaths = mutableSetOf<String>()
    val outputs = mutableMapOf<String, Int>()
    val tail = messages.contextTail()
    tail.forEachIndexed { index, message ->
        if (message.role !in setOf("user", "assistant") || message.isStreaming) return@forEachIndexed
        appendLine(message.role + ": " + message.text)
        message.files.forEach { if (seenPaths.add(it.localPath)) appendLine(it.localPath) }
        message.tools.forEach {
            val detail = it.detail
            val previous = if (detail.length > 128) outputs.putIfAbsent(detail, outputs.size + 1) else null
            val body = when {
                previous != null -> "[same as output #$previous]"
                detail.length <= 128 -> detail
                else -> "[#${outputs.size}] " + detail.modelLog(when {
                    index >= tail.size - 4 -> 6000
                    index >= tail.size - 16 -> 2400
                    else -> 900
                })
            }
            appendLine("Tool [${it.status}] ${it.title} $body")
        }
    }
})

internal fun transferPages(before: WorkspaceRuntimeSnapshot, saved: com.modelstudio.mobile.runtime.SavedChat?): List<ChatMessage> {
    if (before.historyOffset == 0) return before.messages
    check(saved != null && saved.workspace == before.workspacePath && saved.id == before.sessionId &&
        saved.messages.getOrNull(before.historyOffset)?.id == before.messages.firstOrNull()?.id) {
        uiText("Sohbet geçmişi doğrulanamadı. Sohbeti yeniden açın.")
    }
    return saved.messages.take(before.historyOffset) + before.messages
}

internal fun providerFailure(provider: ActiveProvider, error: Throwable): String {
    val raw = clean(error.message.orEmpty()).trim()
    if (raw.isNotEmpty() && !raw.matches(Regex("(?i)check fail(?:e)?d[.!]?"))) return raw
    val point = error.stackTrace.firstOrNull { it.className.startsWith("com.modelstudio.mobile.") }
    val stage = point?.let { " (${it.className.substringAfterLast('.').take(48)}.${it.methodName.take(32)}:${it.lineNumber})" }.orEmpty()
    return uiText("{0} işlemi tamamlanamadı. Ajanlar bölümünde kurulumu ve hesabı kontrol edip yeniden deneyin.", provider.title) + stage
}
