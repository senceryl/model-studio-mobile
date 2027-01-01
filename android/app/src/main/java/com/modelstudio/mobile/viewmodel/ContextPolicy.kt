package com.modelstudio.mobile.viewmodel

import com.modelstudio.mobile.data.ChatMessage
import com.modelstudio.mobile.data.updateReply

// Local to this runner. Only confirmed, resumable sessions can use a short reminder.
// Keep the full policy available for fresh sessions, policy changes and stale retries.
internal class SessionHints {
    private val confirmed = LinkedHashMap<String, String>()

    @Synchronized fun select(key: String?, full: String): String =
        if (key == null || confirmed[key] != full) full
        else "[MS_CAPABILITIES] Same tools, mode and restrictions. Recheck grants before use. [/MS_CAPABILITIES]\n"

    @Synchronized fun confirm(key: String?, full: String) {
        if (key == null) return
        confirmed[key] = full
        if (confirmed.size > 48) confirmed.remove(confirmed.keys.first())
    }
}

internal fun List<ChatMessage>.withPromptSize(instructions: String, delegation: String, attachments: Int = 0) = updateReply {
    it.copy(attachmentChars = attachments, instructionChars = instructions.length, delegationChars = delegation.length)
}

internal fun String.modelLog(maxChars: Int): String {
    if (length <= maxChars) return this
    val tail = maxChars / 3
    val head = maxChars / 4
    val middle = substring(head, length - tail).lineSequence()
        .filter { importantLog.containsMatchIn(it) }.distinct()
        .map { it.take(480) }.take(24).joinToString("\n").take(maxChars - tail - head - 32)
    return take(head) + "\n[…]\n" + middle + "\n[…]\n" + takeLast(tail)
}

private val importantLog = Regex("error|exception|failed|failure|warning|denied|exit code|hata|timeout|fatal|assert", RegexOption.IGNORE_CASE)
