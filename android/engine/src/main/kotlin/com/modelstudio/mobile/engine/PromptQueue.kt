package com.modelstudio.mobile.engine

import com.modelstudio.mobile.data.QueuedPromptItem
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Base64
import kotlinx.serialization.json.Json

typealias Queues = Map<String, List<QueuedPromptItem>>

/** A workspace owns one turn. The journal keeps its prompt until successful completion. */
class PromptQueue(initial: Queues = emptyMap()) {
    private val pending = initial.mapValues { (_, items) ->
        items.map { it.copy(needsReview = true) }
    }.toMutableMap()
    private val running = mutableMapOf<String, QueuedPromptItem>()
    init { require(valid(initial)) }

    fun visible(ws: String) = pending[ws].orEmpty()
    fun snapshot(): Queues = pending.toMutableMap().apply {
        running.forEach { (ws, item) -> put(ws, listOf(item) + get(ws).orEmpty()) }
    }

    fun add(ws: String, item: QueuedPromptItem): Boolean {
        val next = visible(ws) + item
        if (!valid(snapshot() + (ws to (listOfNotNull(running[ws]) + next)))) return false
        pending[ws] = next
        return true
    }

    fun remove(ws: String, id: String) {
        val rest = visible(ws).filterNot { it.id == id }
        if (rest.isEmpty()) pending.remove(ws) else pending[ws] = rest
    }

    fun prioritize(ws: String, id: String) {
        val item = visible(ws).firstOrNull { it.id == id && !it.needsReview } ?: return
        pending[ws] = listOf(item) + visible(ws).filterNot { it.id == id }
    }

    fun claim(ws: String, provider: String, session: String?, manualId: String? = null): QueuedPromptItem? {
        if (ws in running) return null
        val item = if (manualId == null) visible(ws).firstOrNull() else visible(ws).find { it.id == manualId }
        if (item == null || item.providerId != provider || item.sessionId != session) return null
        if (manualId == null && item.needsReview) return null
        remove(ws, item.id)
        running[ws] = item
        return item
    }

    fun settle(ws: String, success: Boolean) {
        val item = running.remove(ws)
        if (!success) {
            val held = listOfNotNull(item) + visible(ws)
            if (held.isNotEmpty()) pending[ws] = held.map { it.copy(needsReview = true) }
        }
    }

    fun rebind(ws: String, provider: String, before: String, after: String) {
        pending[ws] = visible(ws).map { item ->
            if (item.providerId == provider && item.sessionId == before && !item.needsReview) item.copy(sessionId = after) else item
        }.ifEmpty { return }
    }

    fun bindDraft(ws: String, provider: String, session: String) {
        pending[ws]?.let { items ->
            pending[ws] = items.map {
                if (!it.needsReview && it.providerId == provider && it.sessionId == null) it.copy(sessionId = session) else it
            }
        }
    }

    fun forget(ws: String) {
        pending.remove(ws)
        running.remove(ws)
    }

    companion object {
        fun valid(queues: Queues): Boolean {
            val ids = mutableSetOf<String>()
            var bytes = 0L
            for ((ws, items) in queues) {
                if (ws.isBlank() || items.size !in 1..50) return false
                for (p in items) {
                    if (p.providerId.isBlank() || p.id.isBlank() || !ids.add(p.id) || ids.size > 200) return false
                    if (p.text.length > 100_000 || p.images.size > 4 || p.files.size > 8) return false
                    bytes += p.text.length * 4L + p.images.sumOf { it.base64Data.length.toLong() }
                    if (bytes > 32L * 1024 * 1024) return false
                }
            }
            return true
        }
    }
}

interface QueueStorage {
    fun read(): Queues
    fun write(queues: Queues)
}

class QueueJournal(private val file: File) : QueueStorage {
    private val json = Json { encodeDefaults = true }
    override fun read(): Queues {
        if (!file.exists()) return emptyMap()
        require(file.length() in 1..MAX_BYTES)
        val saved = json.decodeFromString<Queues>(file.readText())
        require(PromptQueue.valid(saved))
        return saved.mapValues { (_, items) ->
            items.map { p -> p.copy(images = p.images.map { image ->
                image.copy(previewBytes = Base64.getDecoder().decode(image.base64Data))
            }) }
        }
    }

    override fun write(queues: Queues) {
        require(PromptQueue.valid(queues))
        if (queues.isEmpty()) {
            Files.deleteIfExists(file.toPath())
            return
        }
        atomicWrite(file, json.encodeToString(queues), MAX_BYTES)
    }

    private companion object { const val MAX_BYTES = 40L * 1024 * 1024 }
}

internal fun atomicWrite(file: File, data: String, limit: Long) {
    val dir = requireNotNull(file.parentFile)
    if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Cannot create queue directory")
    val tmp = File.createTempFile("queue", ".tmp", dir)
    try {
        tmp.outputStream().use { out ->
            out.write(data.toByteArray())
            require(out.channel.size() <= limit)
            out.fd.sync()
        }
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } finally {
        tmp.delete()
    }
}
