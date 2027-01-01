package com.modelstudio.mobile.runtime

import com.modelstudio.mobile.data.ChatMessage
import com.modelstudio.mobile.engine.HandoffMessage
import com.modelstudio.mobile.engine.HandoffPayload
import com.modelstudio.mobile.engine.SessionHandoffCodec
import java.io.File
import java.util.UUID

/**
 * Exports and imports sanitized, integrity-verified session handoff bundles
 * for transferring work seamlessly between Model Studio on Android and a remote PC/VPS.
 */
internal object SessionHandoffManager {
    // Up to 120 messages of 32k UTF-16 code units, allowing for JSON escaping.
    const val MAX_FILE_BYTES = 24 * 1024 * 1024
    const val MAX_CLIPBOARD_CHARS = 180_000

    fun readFile(input: java.io.InputStream): String {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(32768)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            require(output.size() + count <= MAX_FILE_BYTES)
            output.write(buffer, 0, count)
        }
        return output.toByteArray().decodeToString(throwOnInvalidSequence = true)
    }

    fun exportBundle(
        sessionId: String?,
        title: String,
        workspacePath: String,
        gitBranch: String,
        gitCommit: String,
        providerId: String,
        modelId: String,
        effort: String,
        messages: List<ChatMessage>,
        nowMs: Long = System.currentTimeMillis(),
    ): String {
        val safeMessages = messages.takeLast(120).map { msg ->
            HandoffMessage(
                role = msg.role,
                text = SecretRedactor.redact(msg.text).take(32_000),
                timestampMs = nowMs,
            )
        }
        val payload = HandoffPayload(
            sessionId = sessionId?.takeIf { it.isNotBlank() } ?: "handoff-${UUID.randomUUID().toString().take(8)}",
            title = SecretRedactor.redact(title.ifBlank { "Model Studio Session" }).take(120),
            workspaceName = File(workspacePath).name.ifBlank { "workspace" },
            gitBranch = gitBranch.take(80),
            gitCommit = gitCommit.take(40),
            providerId = providerId,
            modelId = modelId.take(120),
            effort = effort.take(32),
            exportedAtMs = nowMs,
            messages = safeMessages,
        )
        return SessionHandoffCodec.encode(payload)
    }

    fun importBundle(rawJson: String): Pair<HandoffPayload, List<ChatMessage>> {
        require(rawJson.length <= MAX_FILE_BYTES && rawJson.toByteArray().size <= MAX_FILE_BYTES)
        val payload = SessionHandoffCodec.decodeAndVerify(rawJson.trim())
        require(payload.sessionId.isNotBlank() && payload.sessionId.length <= 512 && payload.title.length <= 512)
        require(payload.messages.size <= 120 && payload.messages.all { it.text.length <= 32_000 })
        val messages = payload.messages.mapIndexed { idx, item ->
            ChatMessage(
                id = "handoff-${payload.sessionId}-$idx",
                role = if (item.role in setOf("user", "assistant", "system")) item.role else "assistant",
                text = SecretRedactor.redact(item.text),
            )
        }
        return payload to messages
    }
}
