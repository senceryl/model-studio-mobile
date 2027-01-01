package com.modelstudio.mobile.runtime

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.Base64
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
internal data class CliRecord(val sequence: Long, val kind: String, val payload: String)

internal class CliJournal(private val id: String, private val cipher: MessageCipher) {
    private var next = 0L

    @Synchronized fun append(output: OutputStream, kind: String, text: String) {
        val data = cipher.encrypt("$id/$next/$kind".toByteArray(), text.toByteArray())
        val frame = CliRecord(next, kind, Base64.getEncoder().encodeToString(data))
        output.write((Json.encodeToString(frame) + "\n").toByteArray())
        output.flush()
        next++
    }

    fun decode(line: String): CliRecord {
        val frame = Json.decodeFromString<CliRecord>(line)
        require(frame.sequence == next)
        val raw = Base64.getDecoder().decode(frame.payload)
        require(cipher.isEncrypted(raw))
        val plain = cipher.decrypt("$id/$next/${frame.kind}".toByteArray(), raw)
        next++
        return frame.copy(payload = plain.decodeToString())
    }
}

// A reader may reach the live writer in the middle of a record. Only an LF
// commits a frame. Keep the partial bytes, including across temporary EOFs.
internal class CliTail(private val input: InputStream) {
    private val buffer = ByteArray(32768)
    private val frame = ByteArrayOutputStream()
    private var start = 0
    private var end = 0

    fun next(): String? {
        while (true) {
            if (start >= end) {
                start = 0
                end = input.read(buffer)
                if (end <= 0) return null
            }
            val from = start
            while (start < end && buffer[start] != 10.toByte()) start++
            frame.write(buffer, from, start - from)
            check(frame.size() <= 24 * 1024 * 1024)
            if (start < end) {
                start++
                return frame.toString("UTF-8").also { frame.reset() }
            }
        }
    }
}

internal fun journalCipher(root: File) = KeystoreMessageCipherFactory.create(
    "model-studio-cli-v1", File(root, ".key-present")
)
