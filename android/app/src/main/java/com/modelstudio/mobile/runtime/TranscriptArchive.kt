package com.modelstudio.mobile.runtime

import com.modelstudio.mobile.data.ChatMessage
import java.io.File

internal class TranscriptArchive(private val cliDir: File) {
    fun findTranscriptFile(conversationId: String): File? {
        if (conversationId.isBlank() || conversationId in setOf(".", "..") || '/' in conversationId) return null
        val logsDir = File(cliDir, "brain/$conversationId/.system_generated/logs")
        val full = File(logsDir, "transcript_full.jsonl").takeIf { it.exists() && it.length() > 0L }
        val compact = File(logsDir, "transcript.jsonl").takeIf { it.exists() && it.length() > 0L }
        return when {
            full != null && compact != null -> if (compact.lastModified() > full.lastModified() + 500L) compact else full
            full != null -> full
            else -> compact
        }
    }

    /** Lightweight stat-only fingerprint for a single conversation's transcript files (<1ms). */
    fun getConversationSyncSignature(conversationId: String): String {
        if (conversationId.isBlank()) return ""
        val logsDir = File(cliDir, "brain/$conversationId/.system_generated/logs")
        val full = File(logsDir, "transcript_full.jsonl")
        val compact = File(logsDir, "transcript.jsonl")
        val fSig = if (full.exists()) "${full.length()}:${full.lastModified()}" else "0:0"
        val cSig = if (compact.exists()) "${compact.length()}:${compact.lastModified()}" else "0:0"
        return "$fSig|$cSig"
    }

    /** Lightweight stat-only fingerprint for conversation metadata + all brain transcripts. */
    fun getBrainDirectorySyncSignature(): String {
        val meta = File(cliDir, "cache/conversation_metadata.json")
        val metaSig = if (meta.exists()) "${meta.length()}:${meta.lastModified()}" else "0:0"
        val brainDir = File(cliDir, "brain")
        val dirs = brainDir.listFiles()?.filter { it.isDirectory }.orEmpty()
        var maxMod = 0L
        var totalBytes = 0L
        var newestId = ""
        dirs.forEach { dir ->
            val logsDir = File(dir, ".system_generated/logs")
            val full = File(logsDir, "transcript_full.jsonl")
            val compact = File(logsDir, "transcript.jsonl")
            if (full.exists()) {
                totalBytes += full.length()
                val m = full.lastModified()
                if (m > maxMod) { maxMod = m; newestId = dir.name }
            }
            if (compact.exists()) {
                totalBytes += compact.length()
                val m = compact.lastModified()
                if (m > maxMod) { maxMod = m; newestId = dir.name }
            }
        }
        return "$metaSig|${dirs.size}|$totalBytes|$maxMod|$newestId"
    }

    /**
     * Reads complete historical messages (user prompts, assistant replies, thinking, and tool calls)
     * directly from Antigravity CLI's persisted JSONL transcript so resuming old chats displays
     * the full conversation immediately.
     */
    fun loadConversationHistory(conversationId: String): List<ChatMessage> {
        val transcriptFile = findTranscriptFile(conversationId) ?: return emptyList()
        fun read(file: File) = runCatching {
            file.useLines(Charsets.UTF_8) { StudioRuntime.parseTranscriptLines(it) }
        }.getOrDefault(emptyList())
        val primary = read(transcriptFile)
        if (primary.isNotEmpty()) return primary
        val other = if (transcriptFile.name == "transcript.jsonl") "transcript_full.jsonl" else "transcript.jsonl"
        return read(File(transcriptFile.parentFile, other))
    }
}
