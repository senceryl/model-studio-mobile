package com.modelstudio.mobile.viewmodel

import com.modelstudio.mobile.data.*
import com.modelstudio.mobile.engine.Phase
import com.modelstudio.mobile.runtime.ChatJournal
import com.modelstudio.mobile.runtime.SavedChat
import kotlinx.coroutines.*

/** Main dispatcher owns the write slots. Only immutable snapshots cross to SQLite. */
internal class TurnPersistence(
    private val scope: CoroutineScope,
    private val database: ChatJournal,
    private val store: WorkspaceStore,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val warn: () -> Unit,
) {
    private class Slot(val provider: ActiveProvider, val queue: String?, val initial: SavedChat) {
        val from = (initial.messages.size - 1).coerceAtLeast(0)
        var writer: Job? = null
    }
    private val slots = mutableMapOf<String, Slot>()

    private fun read(ws: String, provider: ActiveProvider): SavedChat {
        val s = store.current(ws)
        val title = s.sessionTitle.ifBlank { s.messages.firstOrNull { it.role == "user" }?.text?.trim()?.take(72).orEmpty() }
        return SavedChat(requireNotNull(s.sessionId),ws,provider.id,title.ifBlank { provider.title },
            s.messages,s.contextUsedTokens,s.contextWindowTokens,s.sessionTotalTokens,s.codexThreadId,s.claudeSessionId,historyOffset = s.historyOffset)
    }

    suspend fun begin(ws: String, turn: TurnRegistry.Turn, provider: ActiveProvider, queue: String?, previous: String? = null): Boolean {
        val first = read(ws, provider).copy(historySourceId = previous?.takeIf { it != turn.session })
        val slot = Slot(provider, queue, first)
        slots[turn.key] = slot
        val initial = scope.async(io) {
            runCatching { database.checkpoint(first,turn.key,queue,Phase.RUNNING,true,0) }
        }
        slot.writer = initial
        if (initial.await().isFailure) {
            slots.remove(turn.key)
            warn()
            return false
        }
        if (slots[turn.key] !== slot || turn.cancelled) return false
        slot.writer = scope.launch {
            var last = first
            while (isActive) {
                delay(1000)
                if (turn.session == null || store.current(ws).sessionId != turn.session) break
                val next = read(ws, provider)
                if (next.messages === last.messages && next.id == last.id && next.used == last.used && next.spent == last.spent &&
                    next.capacity == last.capacity && next.codex == last.codex && next.claude == last.claude) continue
                last = next
                try {
                    withContext(io) { database.checkpoint(next,turn.key,queue,Phase.RUNNING,false,slot.from) }
                } catch (e: CancellationException) { throw e } catch (_: Exception) { warn(); break }
            }
        }
        return true
    }

    fun finish(ws: String, turn: TurnRegistry.Turn, success: Boolean, settled: (Boolean) -> Unit) {
        val slot = slots.remove(turn.key) ?: return settled(success)
        val ownsSession = turn.session != null && store.current(ws).sessionId == turn.session
        if (!ownsSession) {
            slot.writer?.cancel()
            warn()
            settled(false)
            return
        }
        val phase = turn.outcome(success)
        val outcome = when {
            turn.cancelled -> "cancelled"
            success -> "completed"
            else -> "failed"
        }
        val now = System.currentTimeMillis()
        val snapshot = read(ws, slot.provider)
        val chat = snapshot.copy(messages = snapshot.messages.updateReply { it.finishActivity(now, outcome) })
        scope.launch {
            // A cancelled SQLite statement can still commit. Join before the terminal write.
            slot.writer?.cancelAndJoin()
            val saved = withContext(io) {
                runCatching { database.checkpoint(chat,turn.key,slot.queue,phase,false,slot.from) }.isSuccess
            }
            if (!saved) warn()
            settled(success && saved)
        }
    }
}
