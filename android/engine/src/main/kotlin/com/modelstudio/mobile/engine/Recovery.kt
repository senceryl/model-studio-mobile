package com.modelstudio.mobile.engine

import java.net.ConnectException
import java.net.UnknownHostException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

/** Retry only connection establishment. A response timeout may follow a billable request. */
suspend fun <T> connectWithRecovery(block: suspend () -> T): T {
    val delays = longArrayOf(500, 1500)
    var attempt = 0
    while (true) {
        currentCoroutineContext().ensureActive()
        try {
            return block()
        } catch (e: Exception) {
            if (e !is ConnectException && e !is UnknownHostException) throw e
            if (attempt == delays.size) throw e
            delay(delays[attempt++])
        }
    }
}
