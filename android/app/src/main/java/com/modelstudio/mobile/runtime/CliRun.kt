package com.modelstudio.mobile.runtime

import android.content.Context
import com.modelstudio.mobile.uiText
import android.content.Intent
import android.net.LocalSocket
import android.net.LocalSocketAddress
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.*
import kotlinx.serialization.json.Json

internal fun cliPrefix(workspace: String, session: String, key: String): String {
    val bytes = listOf(workspace, session, key).joinToString("\u0000").toByteArray()
    return MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(java.util.Locale.ROOT, it) } + "-"
}

internal class CliRun(
    private val app: Context,
    private val workspace: String,
    private val session: String,
    private val runKey: String,
    private val wake: Boolean,
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<CliRun>

    private val root get() = app.cliRoot()
    private val prefix by lazy { cliPrefix(workspace, session, runKey) }
    fun files() = root.listFiles().orEmpty().filter {
        it.name.startsWith(prefix) && it.extension == "jsonl" && runFileName.matches(it.nameWithoutExtension)
    }.sortedBy { it.lastModified() }

    fun acknowledge() {
        files().forEach { log ->
            // Also covers cancellation between the start acknowledgement
            // and the first read, and sibling workers on a cancelled team.
            runCatching { command("stop", log.nameWithoutExtension) }
            log.delete()
        }
    }

    private fun socket() = LocalSocket().apply {
        try {
            connect(LocalSocketAddress(cliSocketName(), LocalSocketAddress.Namespace.ABSTRACT))
            check(peerCredentials.uid == android.os.Process.myUid()) {
                uiText("CLI servis kimliği doğrulanamadı. Uygulamayı yeniden başlatın.")
            }
            // A connected backlog alone does not prove the daemon is alive.
            // Retry only this handshake, never a command after transmission.
            soTimeout = 2000
            if (inputStream.read() != CLI_READY) throw java.io.EOFException()
            soTimeout = 20000
        } catch (e: Exception) {
            close()
            throw e
        }
    }

    private fun command(op: String, id: String): Boolean = socket().use {
        val output = DataOutputStream(it.outputStream)
        output.writeUTF(op)
        output.writeUTF(id)
        output.flush()
        DataInputStream(it.inputStream).readBoolean()
    }

    // Retry connection only. A lost acknowledgement after writing the command
    // must never cause a second execution of a potentially mutating task.
    private suspend fun connect(): LocalSocket {
        try {
            app.startForegroundService(Intent(app, CliDaemon::class.java))
        } catch (_: IllegalStateException) {
            throw CliNotStarted()
        }
        val deadline = android.os.SystemClock.elapsedRealtime() + 12000L
        while (android.os.SystemClock.elapsedRealtime() < deadline) {
            try { return socket() } catch (_: java.io.IOException) { delay(100) }
        }
        return socket()
    }

    suspend fun start(pb: ProcessBuilder, input: String, agent: String): File {
        val spec = LaunchCli(pb.command(), requireNotNull(pb.directory()).path, pb.environment(), input, agent, wake)
        val bytes = Json.encodeToString(spec).toByteArray()
        require(bytes.size <= MAX_REQUEST) { uiText("CLI isteği çok büyük. Ekleri azaltın.") }
        val id = prefix + UUID.randomUUID()
        val file = File(root, "$id.jsonl")
        val socket = try {
            connect()
        } catch (_: java.io.IOException) {
            throw CliNotStarted()
        } catch (_: SecurityException) {
            throw CliNotStarted()
        }
        socket.use {
            currentCoroutineContext().ensureActive()
            val output = DataOutputStream(it.outputStream)
            output.writeUTF("start")
            output.writeUTF(id)
            output.writeInt(bytes.size)
            output.write(bytes)
            output.flush()
            val receipt = runCatching { DataInputStream(it.inputStream).readUnsignedByte() }.getOrNull()
            verifyReceipt(receipt, file.isFile)
        }
        return file
    }

    suspend fun follow(file: File, event: (CliRecord) -> Unit): Int {
        val id = file.nameWithoutExtension
        require(id.startsWith(prefix) && runFileName.matches(id))
        val journal = CliJournal(id, journalCipher(root))
        var missing = 0
        var lastCheck = 0L
        var exit = false
        try {
            file.inputStream().use { source ->
                val tail = CliTail(source)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val line = tail.next()
                    if (line == null) {
                        val now = android.os.SystemClock.elapsedRealtime()
                        if (now - lastCheck > 1500) {
                            lastCheck = now
                            if (runCatching { command("status", id) }.getOrDefault(false)) missing = 0
                            else check(++missing < 3) { "CLI daemon stopped" }
                        }
                        delay(90)
                        continue
                    }
                    missing = 0
                    val record = journal.decode(line)
                    if (record.kind == "exit") {
                        exit = true
                        return record.payload.toInt()
                    }
                    event(record)
                }
            }
        } finally {
            if (!exit) runCatching { command("stop", id) }
        }
    }
}

internal const val CLI_ACCEPTED = 1
internal const val CLI_BUSY = 2
internal const val CLI_INVALID = 3
internal const val CLI_STORAGE = 4
internal const val CLI_DUPLICATE = 5
internal class CliNotStarted : java.io.IOException(uiText("CLI servisi başlatılamadı."))

internal fun verifyReceipt(receipt: Int?, journal: Boolean) {
    when (receipt) {
        CLI_ACCEPTED -> Unit
        CLI_INVALID -> throw CliNotStarted()
        CLI_BUSY -> error(uiText("CLI servisi meşgul. Çalışan bir görev bitince yeniden deneyin."))
        CLI_STORAGE -> error(uiText("CLI günlüğü oluşturulamadı. Depolama alanını kontrol edin."))
        CLI_DUPLICATE -> error(uiText("CLI görevi zaten kayıtlı. Sohbeti yeniden açın."))
        else -> if (!journal) error(uiText("CLI başlatma onayı alınamadı. Yeniden göndermeden önce görev durumunu kontrol edin."))
    }
}
