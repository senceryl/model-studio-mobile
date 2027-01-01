package com.modelstudio.mobile.studio

import com.modelstudio.mobile.uiText

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.serialization.encodeToString

/** Write the rollback record before changing any source file. Keep it across process death. */
internal class TeamChanges(private val files: ProjectFiles, private val journal: File) {
    private fun read(): List<Edit> = if (!journal.isFile) emptyList()
        else studioJson.decodeFromString<List<Edit>>(journal.readText())

    private val staging = File(journal.path + ".pending")
    private val undoing = File(journal.path + ".undoing")

    private fun record(edits: List<Edit>, destination: File) {
        if (edits.isEmpty()) {
            Files.deleteIfExists(destination.toPath())
            return
        }
        val dir = requireNotNull(journal.parentFile)
        dir.mkdirs()
        val tmp = File.createTempFile("undo", ".tmp", dir)
        try {
            tmp.outputStream().use {
                it.write(studioJson.encodeToString(edits).toByteArray())
                it.fd.sync()
            }
            Files.move(tmp.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally { tmp.delete() }
    }

    private fun reverse(edit: Edit) {
        if (edit.before == null) files.removeCreated(edit)
        else files.apply(edit.copy(before = edit.after, after = edit.before))
    }

    private fun commit() {
        Files.move(staging.toPath(),journal.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING)
    }

    // The last completed undo journal stays intact until all new bytes are verified.
    // Validate the entire batch before recovery touches a single project file.
    fun recover() = files.transaction {
        val reversing = undoing.isFile
        val marker = if (reversing) undoing else staging
        if (!marker.isFile) return@transaction
        val edits = studioJson.decodeFromString<List<Edit>>(marker.readText())
        require(edits.isNotEmpty())
        val applied = edits.filter { edit ->
            val current = files.readIfPresent(edit.path)
            check(current == edit.before || current == edit.after) {
                uiText("Çakışma • {0} sonradan değişti. Geri alma durduruldu.", edit.path)
            }
            current == edit.after
        }
        if (!reversing && applied.size == edits.size) {
            commit()
        } else {
            applied.asReversed().forEach(::reverse)
            if (reversing) Files.deleteIfExists(journal.toPath())
            Files.deleteIfExists(marker.toPath())
        }
        Unit
    }

    fun paths() = files.transaction { read().map { it.path } }

    fun apply(proposals: List<Edit>) = files.transaction {
        recover()
        require(proposals.isNotEmpty()) { uiText("Kaydedilecek değişiklik yok.") }
        val edits = mergeTeamEdits(proposals).filter { edit ->
            val current = files.readIfPresent(edit.path)
            check(current == edit.before || current == edit.after) {
                uiText("Çakışma • {0} değişti. Önerileri yenileyin.", edit.path)
            }
            current != edit.after
        }
        // A retry after a successful disk write must preserve the original undo journal.
        if (edits.isEmpty()) return@transaction
        record(edits, staging)
        try {
            edits.forEach(files::apply)
            edits.forEach { check(files.readIfPresent(it.path) == it.after) {
                uiText("Kayıt doğrulanamadı • {0}", it.path)
            } }
            commit()
        } catch (ex: Exception) {
            recover()
            throw ex
        }
    }

    fun undo() = files.transaction {
        if (undoing.isFile) return@transaction recover()
        recover()
        val edits = read()
        check(edits.isNotEmpty()) { uiText("Geri alınacak kayıt bulunamadı.") }
        // Conflicts before an explicit undo must not leave a pending recovery.
        for (edit in edits) {
            val current = files.readIfPresent(edit.path)
            check(current == edit.before || current == edit.after) {
                uiText("Çakışma • {0} sonradan değişti. Geri alma durduruldu.", edit.path)
            }
        }
        record(edits, undoing)
        recover()
    }
}
