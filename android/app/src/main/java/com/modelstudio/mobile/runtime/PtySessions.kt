package com.modelstudio.mobile.runtime

import android.content.Context
import android.util.Base64
import com.modelstudio.mobile.terminal.TerminalBuffer
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import java.io.DataOutputStream
import java.io.File

internal class PtySessions(
    context: Context, private val scope: CoroutineScope, private val manager: EmbeddedTermuxManager,
    private val env: () -> Map<String,String>,
) {
    private val binary = File(context.applicationInfo.nativeLibraryDir ?: File(context.filesDir, "native").absolutePath, "libstudio_pty.so")
    private val sessions = java.util.concurrent.ConcurrentHashMap<String, PtySession>()
    fun open(id: String, ubuntu: Boolean, cwd: String) = sessions.computeIfAbsent(id) {
        PtySession(scope) {
            if (ubuntu) {
                check(manager.isUbuntuInstalled()) { "Ubuntu unavailable" }
            } else {
                check(manager.ensureBootstrapReady()) { "Termux unavailable" }
            }
            manager.ensureProotLibSymlinks()
            val script = if (ubuntu) manager.ubuntuShScript else manager.termuxShScript
            ProcessBuilder(binary.absolutePath, script.absolutePath).apply {
                directory(File(cwd).takeIf { it.isDirectory } ?: manager.homeDir)
                environment().putAll(manager.buildEnvExtras())
                environment().putAll(env())
                redirectErrorStream(true)
            }.start()
        }
    }
    fun close(id: String) { sessions.remove(id)?.close() }
    fun closeAll() { sessions.keys.toList().forEach(::close) }
}

internal class PtySession(
    scope: CoroutineScope,
    private val onRawChunk: ((ByteArray) -> Unit)? = null,
    private val onExit: ((Int) -> Unit)? = null,
    start: suspend () -> Process,
) {
    private val frames = Channel<ByteArray>(256)
    private val history = ArrayDeque<ByteArray>()
    private var bytes = 0
    val terminal = TerminalBuffer()
    private var repaint: (() -> Unit)? = null
    fun watch(callback: () -> Unit) { repaint = callback }
    fun unwatch(callback: () -> Unit) { if (repaint === callback) repaint = null }
    private var display: ((String) -> Unit)? = null
    // View callbacks and replay buffer are confined to Main. Backpressure is bounded at 1 MiB.
    private val chunks = Channel<ByteArray>(64)
    private val renderer = scope.launch(Dispatchers.Default) {
        for (chunk in chunks) {
            terminal.feed(chunk)
            withContext(Dispatchers.Main.immediate) { publish(chunk) }
        }
    }
    private fun terminate(p: Process) {
        runCatching { if (p.isAlive) p.destroyForcibly() }
        runCatching { p.inputStream.close() }
        runCatching { p.outputStream.close() }
    }
    private val job = scope.launch(Dispatchers.IO) {
        var guard: Job? = null
        try {
            val p = start()
            guard = launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
                try { awaitCancellation() } finally { terminate(p) }
            }
            ensureActive()
            val sender = launch(Dispatchers.IO) {
                try {
                    DataOutputStream(p.outputStream).use { output ->
                        for (frame in frames) {
                            output.write(frame)
                            output.flush()
                        }
                    }
                } catch (_: java.io.IOException) { p.destroy() }
            }
            val buf = ByteArray(16384)
            while (isActive) {
                val n = p.inputStream.read(buf)
                if (n <= 0) break
                val copy = buf.copyOf(n)
                runCatching { onRawChunk?.invoke(copy) }
                chunks.send(copy)
            }
            sender.cancel()
            ensureActive()
            val code = runInterruptible { p.waitFor() }
            chunks.send(("\r\n[exit " + code + "]").toByteArray())
            runCatching { onExit?.invoke(code) }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            chunks.trySend(("\r\n[PTY] " + e.message).toByteArray())
            runCatching { onExit?.invoke(-1) }
        } finally { frames.close(); chunks.close(); guard?.cancel() }
    }
    private fun publish(chunk: ByteArray) {
        history.addLast(chunk)
        bytes += chunk.size
        while (bytes > 524288) bytes -= history.removeFirst().size
        repaint?.invoke()
        display?.invoke(Base64.encodeToString(chunk, Base64.NO_WRAP))
    }
    fun attach(callback: (String) -> Unit) {
        display = callback
        history.forEach { callback(Base64.encodeToString(it, Base64.NO_WRAP)) }
    }
    fun detach(callback: (String) -> Unit) { if (display === callback) display = null }
    @Synchronized fun input(text: String) {
        val data = text.toByteArray()
        var offset = 0
        while (offset < data.size) {
            val n = minOf(16384, data.size - offset)
            val frame = ByteArray(n + 2)
            frame[0] = (n shr 8).toByte()
            frame[1] = n.toByte()
            data.copyInto(frame, 2, offset, offset + n)
            if (frames.trySend(frame).isFailure) return
            offset += n
        }
    }
    fun resize(rows: Int, cols: Int) {
        terminal.resize(rows, cols)
        if (rows in 1..1000 && cols in 1..2000) frames.trySend(byteArrayOf(0,0,
            (rows shr 8).toByte(),rows.toByte(),(cols shr 8).toByte(),cols.toByte()))
    }
    fun close() { repaint = null; display = null; job.cancel(); renderer.cancel(); frames.close() }
}
