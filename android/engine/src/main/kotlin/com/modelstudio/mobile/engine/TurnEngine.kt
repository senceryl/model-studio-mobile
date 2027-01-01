package com.modelstudio.mobile.engine

import java.util.concurrent.ConcurrentHashMap

/**
 * One lease per workspace. An old callback cannot release the replacement lease.
 * Binding an upstream session does not change the local attempt identity.
 */
open class TurnEngine<P : Any, T : Attempt<P>>(private val create: (P, String?) -> T) {
    private val active = ConcurrentHashMap<String, T>()
    fun begin(workspace: String, provider: P, session: String?): T? {
        require(workspace.isNotBlank())
        val attempt = create(provider, session)
        return if (active.putIfAbsent(workspace, attempt) == null) attempt else null
    }
    fun owner(workspace: String) = active[workspace]?.provider
    fun paths(provider: P) = active.entries.filter { it.value.provider == provider }.map { it.key }
    fun current(workspace: String, turn: T) = active[workspace] === turn
    fun cancel(workspace: String): Boolean {
        val attempt = active[workspace] ?: return false
        attempt.cancelled = true
        return true
    }
    fun entries() = active.toMap()
    fun accepts(ws: String, provider: P, session: String?, key: String?) = active[ws]?.let {
        !it.cancelled && !it.delegating && it.provider == provider && it.session == session && it.key == key
    } == true
    fun end(workspace: String, expected: T) = active.remove(workspace, expected)
    fun clear() = active.clear()
}

open class Attempt<P>(val provider: P, @Volatile var session: String?) {
    val key = java.util.UUID.randomUUID().toString()
    @Volatile var cancelled = false
    @Volatile var delegating = false
    var historyId: String? = null
    fun outcome(success: Boolean) = when {
        cancelled -> Phase.CANCELLED
        success -> Phase.COMPLETED
        else -> Phase.PAUSED
    }
}
