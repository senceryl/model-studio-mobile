package com.antigravity.mobile.studio

import com.antigravity.mobile.uiText

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.serialization.encodeToString

/** Write the rollback record before changing any source file. Keep it across process death. */
internal class TeamChanges(private val files: ProjectFiles, private val journal: File) {
    private fun read(): List<Edit> = if (!journal.isFile) emptyList()
        else studioJson.decodeFromString<List<Edit>>(journal.readText())

    private fun record(edits: List<Edit>) {
        if (edits.isEmpty()) {
            Files.deleteIfExists(journal.toPath())
            return
        }
        val dir = requireNotNull(journal.parentFile)
        dir.mkdirs()
        val tmp = File.createTempFile("undo", ".tmp", dir)
        try {
            tmp.writeText(studioJson.encodeToString(edits))
            Files.move(tmp.toPath(), journal.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally { tmp.delete() }
    }

    private fun reverse(edit: Edit) {
        if (edit.before == null) files.removeCreated(edit)
        else files.apply(edit.copy(before = edit.after, after = edit.before))
    }

    fun paths() = read().map { it.path }

    fun apply(proposals: List<Edit>) = files.transaction {
        val edits = mergeTeamEdits(proposals).filter { it.before != it.after }
        require(edits.isNotEmpty()) { uiText("Kaydedilecek değişiklik yok.") }
        for (edit in edits) {
            check(files.readIfPresent(edit.path) == edit.before) { uiText("Çakışma • {0} değişti. Önerileri yenileyin.", edit.path) }
        }
        val previous = read()
        record(edits)
        val saved = mutableListOf<Edit>()
        try {
            edits.forEach { files.apply(it); saved.add(it) }
        } catch (ex: Exception) {
            saved.asReversed().forEach(::reverse)
            record(previous)
            throw ex
        }
    }

    fun undo() = files.transaction {
        val edits = read()
        check(edits.isNotEmpty()) { uiText("Geri alınacak kayıt bulunamadı.") }
        val pending = edits.filter {
            val current = files.readIfPresent(it.path)
            check(current == it.before || current == it.after) { uiText("Çakışma • {0} sonradan değişti. Geri alma durduruldu.", it.path) }
            current == it.after
        }
        val reversed = mutableListOf<Edit>()
        try {
            pending.asReversed().forEach { reverse(it); reversed.add(it) }
            record(emptyList())
        } catch (ex: Exception) {
            reversed.asReversed().forEach { files.apply(it) }
            throw ex
        }
    }
}
