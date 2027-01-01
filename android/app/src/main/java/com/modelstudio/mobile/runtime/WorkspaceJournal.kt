package com.modelstudio.mobile.runtime

import com.modelstudio.mobile.data.WorkspaceContextStore
import com.modelstudio.mobile.data.asJsonObjectOrNull
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.serialization.json.*

internal fun durableConfig(file: File, text: String) = durableBytes(file, text.toByteArray())

internal fun durableBytes(file: File, data: ByteArray) {
    val dir = requireNotNull(file.parentFile)
    check(dir.isDirectory || dir.mkdirs())
    val temp = File.createTempFile("config-", ".tmp", dir)
    try {
        temp.outputStream().use { out ->
            out.write(data)
            out.fd.sync()
        }
        Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } finally {
        temp.delete()
    }
}

/** Preserve unknown fields and refuse to turn a broken file into an empty workspace. */
internal class WorkspaceJournal(private val file: File, private val legacy: File? = null, private val warn: () -> Unit) {
    private val backup = File(file.path + ".bak")
    private val format = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private fun raw(source: File): JsonObject? = runCatching {
        require(source.length() in 1..MAX_BYTES)
        val obj = format.parseToJsonElement(source.readText()).asJsonObjectOrNull() ?: return@runCatching null
        format.decodeFromJsonElement<WorkspaceContextStore>(obj)
        obj
    }.getOrNull()

    private fun migrate() {
        val old = legacy ?: return
        if (file.exists() || backup.exists()) return
        val bak = File(old.path + ".bak")
        if (!old.exists() && !bak.exists()) return
        val original = requireNotNull(raw(old) ?: raw(bak)) { "Unreadable workspace settings" }
        durableConfig(file, original.toString())
        check(raw(file) == original)
    }

    @Synchronized fun read(): WorkspaceContextStore {
        try { migrate() } catch (_: Exception) {
            warn()
            return WorkspaceContextStore()
        }
        val obj = raw(file) ?: raw(backup)?.also { warn() }
        if (obj == null && (file.exists() || backup.exists())) warn()
        return obj?.let { format.decodeFromJsonElement<WorkspaceContextStore>(it) } ?: WorkspaceContextStore()
    }

    @Synchronized fun update(transform: (WorkspaceContextStore) -> WorkspaceContextStore): WorkspaceContextStore {
        try { migrate() } catch (_: Exception) {
            warn()
            return WorkspaceContextStore()
        }
        val primary = raw(file)
        val previous = primary ?: raw(backup)
        if (previous == null && (file.exists() || backup.exists())) {
            warn()
            return WorkspaceContextStore()
        }
        val old = previous?.let { format.decodeFromJsonElement<WorkspaceContextStore>(it) } ?: WorkspaceContextStore()
        val next = transform(old)
        try {
            val encoded = requireNotNull(format.encodeToJsonElement(next).asJsonObjectOrNull()) {
                "Encoded workspace store is not a JSON object"
            }
            val text = JsonObject(previous.orEmpty() + encoded).toString()
            require(text.toByteArray().size <= MAX_BYTES)
            if (primary != null) durableConfig(backup, primary.toString())
            durableConfig(file, text)
            return next
        } catch (_: Exception) {
            warn()
            return old
        }
    }
    private companion object { const val MAX_BYTES = 16L * 1024 * 1024 }
}
