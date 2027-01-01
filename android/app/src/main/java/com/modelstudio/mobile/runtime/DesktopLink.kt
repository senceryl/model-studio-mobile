package com.modelstudio.mobile.runtime

import android.net.LocalServerSocket
import android.net.LocalSocket
import android.system.Os
import android.system.OsConstants
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Semaphore

internal data class DesktopPair(val port: Int, val socket: String, val code: String) {
    val command get() = "adb forward tcp:$port localabstract:$socket"
    val url get() = "http://127.0.0.1:$port/"
}

/** An ephemeral local socket, reachable from the computer through an explicit adb forward. */
internal class DesktopLink(
    private val scope: CoroutineScope,
    private val page: () -> String,
    private val snapshot: () -> DesktopSnapshot?,
) {
    private val _pair = MutableStateFlow<DesktopPair?>(null)
    val pair = _pair.asStateFlow()
    private val _proposal = MutableStateFlow<String?>(null)
    val proposal = _proposal.asStateFlow()
    @Volatile private var bound: DesktopSession? = null
    private var listener: LocalServerSocket? = null
    private val clients = ConcurrentHashMap.newKeySet<LocalSocket>()
    private var worker: Job? = null

    @Synchronized
    fun start(): Boolean {
        val session = snapshot()?.session ?: return false
        stop()
        val random = SecureRandom()
        val name = "modelstudio-" + java.util.UUID.randomUUID().toString().take(12)
        val server = runCatching { LocalServerSocket(name) }.getOrNull() ?: return false
        val key = buildString { repeat(20) { append(random.nextInt(10)) } }
        val invite = DesktopPair(15000 + random.nextInt(13000), name, key)
        bound = session
        listener = server
        _pair.value = invite
        val channel = DesktopChannel(invite.port, key, page, {
            snapshot()?.takeIf { _pair.value === invite && it.session == session }
        }, { propose(invite, it) })
        worker = scope.launch(Dispatchers.IO) {
            try { serve(server, invite, channel) }
            finally { synchronized(this@DesktopLink) { if (server === listener) stop() } }
        }
        return true
    }

    private suspend fun serve(server: LocalServerSocket, invite: DesktopPair, channel: DesktopChannel) = coroutineScope {
        val slots = Semaphore(4)
        while (isActive && _pair.value === invite) {
            val socket = try { server.accept() } catch (_: java.io.IOException) { break }
            if (!slots.tryAcquire()) {
                runCatching { socket.close() }
                continue
            }
            clients.add(socket)
            launch(Dispatchers.IO) {
                runCatching {
                    if (_pair.value !== invite || socket.peerCredentials.uid !in setOf(0, 2000, android.os.Process.myUid())) return@runCatching
                    socket.soTimeout = 4000
                    channel.handle(socket.inputStream, socket.outputStream)
                }
            }.invokeOnCompletion {
                runCatching { socket.close() }
                clients.remove(socket)
                slots.release()
            }
        }
    }

    @Synchronized fun stop() {
        _pair.value = null
        _proposal.value = null
        bound = null
        listener?.let { server ->
            runCatching { Os.shutdown(server.fileDescriptor, OsConstants.SHUT_RDWR) }
            runCatching { server.close() }
        }
        listener = null
        clients.forEach { runCatching { it.close() } }
        worker?.cancel()
        worker = null
    }

    @Synchronized fun checkSession(session: DesktopSession?) {
        if (bound != null && bound != session) stop()
    }

    @Synchronized fun takeProposal(current: DesktopSession?): String? {
        val message = _proposal.value
        _proposal.value = null
        return message?.takeIf { current != null && current == bound }
    }

    @Synchronized private fun propose(invite: DesktopPair, text: String): Boolean {
        if (_pair.value !== invite || bound != snapshot()?.session || _proposal.value != null) return false
        _proposal.value = text
        return true
    }
}
