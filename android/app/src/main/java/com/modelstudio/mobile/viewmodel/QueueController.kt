package com.modelstudio.mobile.viewmodel

import com.modelstudio.mobile.data.QueuedPromptItem
import com.modelstudio.mobile.engine.PromptQueue
import com.modelstudio.mobile.engine.QueueStorage
import com.modelstudio.mobile.engine.Queues
import com.modelstudio.mobile.uiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Mutations and UI callbacks run on Main. Only immutable snapshots cross to the IO writer. */
internal class QueueController(
    scope: CoroutineScope,
    private val journal: QueueStorage,
    private val publish: (String, List<QueuedPromptItem>) -> Unit,
    private val warn: (String) -> Unit,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val onSessionBound: (String, String?, String) -> Unit = { _, _, _ -> },
) {
    private data class Write(val version: Long, val queues: Queues)
    private val writes = Channel<Write>(Channel.CONFLATED)
    private val completed = MutableStateFlow(0L)
    private var version = 0L
    private var queue: PromptQueue? = null
    private var storageFailed = false

    init {
        scope.launch {
            val restored = try {
                withContext(io) { PromptQueue(journal.read()) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                warn(uiText("Mesaj kuyruğu okunamadı. Kayıt korunuyor, otomatik gönderim kapalı."))
                return@launch
            }
            queue = restored
            restored.snapshot().forEach { (ws, items) -> publish(ws, items) }
            for (snapshot in writes) {
                try {
                    withContext(io) { journal.write(snapshot.queues) }
                    storageFailed = false
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    storageFailed = true
                    warn(uiText("Mesaj kuyruğu diske yazılamadı. Otomatik gönderim durdu."))
                } finally {
                    completed.value = snapshot.version
                }
            }
        }
    }

    // A newer full snapshot also satisfies waiters for any conflated intermediate writes.
    suspend fun checkpoint(): Boolean {
        while (completed.value < version) {
            val requested = version
            completed.first { it >= requested }
        }
        return queue != null && !storageFailed
    }

    private fun changed(ws: String, q: PromptQueue) {
        publish(ws, q.visible(ws))
        writes.trySend(Write(++version, q.snapshot()))
    }

    fun enqueue(ws: String, item: QueuedPromptItem): Boolean {
        val q = queue
        if (q == null || !q.add(ws, item)) {
            warn(uiText("Kuyruk hazır değil veya sınır doldu. Mesajı yeniden deneyin."))
            return false
        }
        changed(ws, q)
        return true
    }

    fun rebind(ws: String, provider: String, before: String, after: String) {
        onSessionBound(ws, before, after)
        val q = queue ?: return
        q.rebind(ws, provider, before, after)
        changed(ws, q)
    }

    fun bindDraft(ws: String, provider: String, session: String) {
        onSessionBound(ws, null, session)
        val q = queue ?: return
        if (q.visible(ws).none { it.sessionId == null }) return
        q.bindDraft(ws, provider, session)
        changed(ws, q)
    }

    fun remove(ws: String, id: String) = queue?.let { it.remove(ws, id); changed(ws, it) }
    fun forget(ws: String) = queue?.let { it.forget(ws); changed(ws, it) }
    fun prioritize(ws: String, id: String) = queue?.let { it.prioritize(ws, id); changed(ws, it) }
    fun hasWorkUnder(path: String) = queue?.snapshot()?.keys?.any { it == path || it.startsWith("$path/") } ?: true
    fun containsSession(ids: Collection<String>) = queue?.snapshot()?.values?.any { list ->
        list.any { it.sessionId in ids }
    } ?: true

    fun claim(ws: String, provider: String, session: String?, id: String?): QueuedPromptItem? {
        if (storageFailed && id == null) return null
        val q = queue ?: return null
        val item = q.claim(ws, provider, session, id) ?: return null
        publish(ws, q.visible(ws))
        return item
    }

    fun settle(ws: String, success: Boolean) {
        val q = queue ?: return
        if (ws !in q.snapshot()) return
        q.settle(ws, success)
        changed(ws, q)
    }
}
