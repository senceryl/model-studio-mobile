package com.antigravity.mobile.viewmodel

/** Main-thread ownership of each ACP turn. Stale completions cannot settle a newer turn. */
internal class TurnRegistry {
    class Turn { var cancelled = false }
    private val active = mutableMapOf<String, Turn>()

    fun begin(workspace: String): Turn? {
        if (workspace in active) return null
        return Turn().also { active[workspace] = it }
    }

    fun current(workspace: String, turn: Turn) = active[workspace] === turn
    fun cancel(workspace: String): Boolean {
        val turn = active[workspace] ?: return false
        turn.cancelled = true
        return true
    }

    fun end(workspace: String) { active.remove(workspace) }
    fun clear() = active.clear()
}
