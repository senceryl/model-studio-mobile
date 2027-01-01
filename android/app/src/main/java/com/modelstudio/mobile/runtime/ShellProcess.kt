package com.modelstudio.mobile.runtime

import com.modelstudio.mobile.uiText
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class TerminalPipe(val preview: (String) -> Unit) {
    private val lines = java.util.concurrent.LinkedBlockingQueue<String>(16)
    fun send(line: String) = line.length <= 8192 && lines.offer(line)
    internal fun writeTo(process: Process) = thread(name = "studio-shell-input", isDaemon = true) {
        try {
            process.outputStream.bufferedWriter().use { writer ->
                while (true) {
                    val line = lines.take()
                    if (line.isEmpty()) break
                    writer.write(line)
                    writer.newLine()
                    writer.flush()
                }
            }
        } catch (_: InterruptedException) {
            // The process ended before another line arrived.
        } catch (_: java.io.IOException) {
            // The command closed its own input.
        }
    }
}

/** Called from the shell's IO dispatcher. Bound the retained output even for a single long line. */
internal suspend fun collectShellProcess(process: Process, timeoutSec: Long, pipe: TerminalPipe? = null): TermuxCommandResult {
    val output = StringBuffer()
    val writer = pipe?.writeTo(process)
    val revision = java.util.concurrent.atomic.AtomicLong()
    val stream = process.inputStream
    val reader = thread(name = "studio-shell-output", isDaemon = true) {
        try {
            stream.bufferedReader().use { input ->
                val chars = CharArray(8192)
                while (true) {
                    val n = input.read(chars)
                    if (n < 0) break
                    output.append(chars, 0, n)
                    revision.incrementAndGet()
                    if (output.length > 1_048_576) output.delete(0, output.length - 1_048_576)
                }
            }
        } catch (_: java.io.IOException) {
            // Cancellation and timeout close the pipe.
        }
    }
    try {
        if (pipe == null) runCatching { process.outputStream.close() }
        var shown = 0L
        var last = 0L
        val started = System.nanoTime()
        val timeout = TimeUnit.SECONDS.toNanos(timeoutSec.coerceAtLeast(1))
        while (process.isAlive) {
            if (System.nanoTime() - started >= timeout) {
                return TermuxCommandResult(124, output.toString() + uiText("\n[Zaman aşımı: {0}s]", timeoutSec))
            }
            val next = revision.get()
            if (pipe != null && next != shown && (shown == 0L || System.nanoTime() - last >= 125_000_000)) {
                pipe.preview(synchronized(output) { output.substring((output.length - 32768).coerceAtLeast(0)) })
                last = System.nanoTime()
                shown = next
            }
            delay(40)
        }
        currentCoroutineContext().ensureActive()
        runInterruptible { reader.join(2000) }
        val exitCode = runInterruptible {
            DevicePrivilegeEngine.waitForProcessExit(process, 2L) ?: 1
        }
        return TermuxCommandResult(exitCode, output.toString().trimEnd())
    } finally {
        writer?.interrupt()
        if (process.isAlive) runCatching { process.destroyForcibly() }
        runCatching { stream.close() }
        runCatching { process.errorStream.close() }
    }
}
