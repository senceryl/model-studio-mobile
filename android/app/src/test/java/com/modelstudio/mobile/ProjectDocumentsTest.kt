package com.modelstudio.mobile

import com.modelstudio.mobile.runtime.ProjectDocuments
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class ProjectDocumentsTest {
    @get:Rule val folder = TemporaryFolder()
    private val docs get() = ProjectDocuments(folder.root)
    private fun create() = folder.newFolder("home", "projects", "örnek")

    @Test fun unicodeTreeIsReadOnlyWithinNamedRoot() {
        val file = File(create(), "çalışma.kt").apply { writeText("val x=7") }
        val id = "projects/örnek/çalışma.kt"
        assertEquals(file.canonicalFile, docs.resolve(id))
        assertTrue(docs.childOf("projects", id))
        assertTrue(docs.childOf("projects/örnek", id))
        assertFalse(docs.childOf(id, id))
        assertFalse(docs.childOf(id, "projects"))
        assertFalse(docs.childOf("projects", "projects"))
    }

    @Test fun metadataAndCredentialsAreNotExposed() {
        val dir = create()
        for (name in listOf(".git", ".env", "token.json", "x.JKS", "id_ed25519", "prod.pem", "KEYSTORE.properties", "local.properties")) {
            File(dir, name).writeText("not shared")
            assertTrue(runCatching { docs.resolve("projects/örnek/$name") }.isFailure)
        }
    }

    @Test fun malformedAndEscapedDocumentIdsFailClosed() {
        create()
        val path = folder.newFile("private.txt")
        for (id in listOf("", "home", path.absolutePath, "projects/", "projects//örnek", "projects/../..",
                "projects/../../private.txt", "projects/örnek/..", "projects\\örnek", "projects/örnek/\u0000")) {
            assertTrue(id, runCatching { docs.resolve(id) }.isFailure)
        }
    }

    @Test fun symlinksAreNotListedOrOpenedWhereSupported() {
        val link = File(create(), "read.txt")
        val target = folder.newFile("unrelated.txt")
        val made = runCatching { Files.createSymbolicLink(link.toPath(), target.toPath()) }.isSuccess
        if (made) assertFalse(docs.childOf("projects", "projects/örnek/read.txt"))
        else assertFalse(docs.childOf("projects", "projects/örnek/../../unrelated.txt"))
    }
}
