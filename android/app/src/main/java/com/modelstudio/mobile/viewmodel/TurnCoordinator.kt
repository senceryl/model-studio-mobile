package com.modelstudio.mobile.viewmodel

import com.modelstudio.mobile.engine.TurnHistory
import com.modelstudio.mobile.data.finishActivity
import com.modelstudio.mobile.data.updateReply

/** Main dispatcher owns transitions. A delayed provider may only close its own turn. */
internal class TurnCoordinator(
    private val registry: TurnRegistry,
    private val store: WorkspaceStore,
    private val history: TurnHistory,
    private val queue: QueueController,
    private val dismissPermissions: (String) -> Unit,
    private val ended: (String, Boolean) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    fun finish(ws: String, turn: TurnRegistry.Turn, success: Boolean): Boolean {
        if (!registry.end(ws, turn)) return false
        val cancelled = turn.cancelled
        val completed = success && !cancelled
        val now = clock()
        val current = store.current(ws)
        turn.session?.let(dismissPermissions)
        if (current.sessionId == turn.session) store.update(ws) { snapshot ->
            val outcome = when {
                cancelled -> "cancelled"
                completed -> "completed"
                else -> "failed"
            }
            val messages = snapshot.messages.updateReply { it.finishActivity(now, outcome) }
            snapshot.copy(messages = messages, isSendingPrompt = false, currentActivityLabel = "")
        }
        turn.historyId?.let { history.finish(it, turn.outcome(success)) }
        queue.settle(ws, completed && current.sessionId == turn.session)
        ended(ws, cancelled)
        return completed && current.sessionId == turn.session
    }
}
