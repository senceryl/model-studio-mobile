package com.modelstudio.mobile.studio

import com.modelstudio.mobile.data.AttachedFile
import com.modelstudio.mobile.data.AttachedImage
import java.io.File
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ChatDraftsTest {
    @get:Rule val temp = TemporaryFolder()
    private val root get() = File(temp.root, "private")
    private val fallback get() = File(temp.root, "attachments").canonicalFile
    private val id get() = DraftId(temp.root.canonicalPath, "chat1")
    private val key = SecretKeySpec(ByteArray(32) { it.toByte() }, "AES")
    private fun restart() = ChatDrafts(root, fallback) { key }
    private fun ChatDrafts.save(k: DraftId, d: ChatDraft) = write(k, reserve(k), d)
    private val bytes = "private picture data".toByteArray()
    private val image = AttachedImage("photo", "image.jpg", "image/jpeg", "", bytes)
    private fun attachment(f: File) = AttachedFile("doc", f.name, "text/plain", f.path, f.length())

    @Test fun restartSeparatesProjectsChatsAndNewChat() {
        val other = id.copy(workspace = temp.newFolder().canonicalPath)
        val fresh = id.copy(session = null)
        val store = restart()
        store.save(id, ChatDraft("first"))
        store.save(other, ChatDraft("other"))
        store.save(fresh, ChatDraft("fresh"))
        val restored = restart()
        assertEquals("first", restored.read(id).text)
        assertEquals("other", restored.read(other).text)
        assertEquals("fresh", restored.read(fresh).text)
        assertEquals(setOf(null, "chat1"), restored.sessions(id.workspace).toSet())
        assertTrue(restored.read(id.copy(session = "new")).empty)
    }

    @Test fun restartRecoversEncryptedPhotoAndOwnedDocument() {
        val dir = File(id.workspace, ".antigravity_attachments").apply { mkdirs() }
        val f = File(dir, "document.txt").apply { writeText("unchanged") }
        restart().save(id, ChatDraft("private text", listOf(attachment(f)), listOf(image)))
        root.walk().filter { it.isFile }.forEach {
            val data = String(it.readBytes())
            assertFalse("private text" in data || "private picture data" in data || f.name in data)
        }
        val restored = restart().read(id)
        assertEquals("private text", restored.text)
        assertArrayEquals(bytes, restored.images.single().previewBytes)
        assertArrayEquals(bytes, java.util.Base64.getDecoder().decode(restored.images.single().base64Data))
        assertEquals(attachment(f), restored.files.single())
    }

    @Test fun missingChangedAndUnownedFilesNeverReattach() {
        fallback.mkdirs()
        val f = File(fallback, "test").apply { writeText("original") }
        val outside = temp.newFile().canonicalFile
        restart().save(id, ChatDraft("keep", listOf(attachment(f), attachment(outside)), listOf(image)))
        assertEquals(1, restart().read(id).files.size)
        f.appendText("changed")
        root.walk().single { it.extension == "photo" }.delete()
        val d = restart().read(id)
        assertEquals(3, d.missing)
        assertTrue(d.files.isEmpty() && d.images.isEmpty())
        assertEquals("keep", d.text)
    }

    @Test fun emptyCommitInvalidatesPendingWriteAndRemovesPhoto() {
        val store = restart()
        val d = ChatDraft("pending", images = listOf(image))
        store.save(id, d)
        val delayed = store.reserve(id)
        store.save(id, ChatDraft())
        store.write(id, delayed, d)
        assertTrue(restart().read(id).empty)
        assertFalse(root.walk().any { it.isFile })
    }

    @Test fun interruptedReplacementKeepsCommittedVersionAndRejectsSwappedCiphertext() {
        restart().save(id, ChatDraft("committed"))
        val file = root.walk().single { it.extension == "draft" }
        File(file.parentFile, "saving-123.part").writeText("incomplete")
        assertEquals("committed", restart().read(id).text)
        val other = id.copy(session = "other")
        restart().save(other, ChatDraft("second"))
        val dest = root.walk().single { it.extension == "draft" && it != file }
        file.copyTo(dest, overwrite = true)
        assertTrue(runCatching { restart().read(other) }.isFailure)
        assertEquals(listOf("chat1"), restart().sessions(id.workspace))
    }

    @Test fun projectAndSessionDeletionInvalidateOutstandingSaves() {
        val other = id.copy(workspace = temp.newFolder().canonicalPath, session = "other")
        val store = restart()
        store.save(id, ChatDraft("one"))
        store.save(other, ChatDraft("two"))
        val delayed = store.reserve(id)
        store.deleteSessions(setOf("chat1"))
        store.write(id, delayed, ChatDraft("stale"))
        assertTrue(restart().read(id).empty)
        assertEquals("two", restart().read(other).text)
        val late = store.reserve(other)
        store.deleteProject(other.workspace)
        store.write(other, late, ChatDraft("late"))
        assertTrue(restart().read(other).empty)
    }

    @Test fun sendClearsComposerAndNextDraftSurvivesLateSave() {
        val store = restart()
        val sent = ChatDraft("queued", images = listOf(image))
        store.save(id, sent)
        val late = store.reserve(id)
        store.save(id, ChatDraft())
        assertTrue(restart().sessions(id.workspace).isEmpty())
        store.save(id, ChatDraft("next"))
        store.write(id, late, sent)
        assertEquals(ChatDraft("next"), restart().read(id))
    }

    @Test fun discardDuringEncryptionPreventsPublication() {
        lateinit var store: ChatDrafts
        store = ChatDrafts(root, fallback) {
            store.discard(id)
            key
        }
        store.save(id, ChatDraft("late", images = listOf(image)))
        assertTrue(restart().read(id).empty)
        assertFalse(root.walk().any { it.isFile })
    }

    @Test fun removingOneAttachmentKeepsTheOthersAfterRestart() {
        val store = restart()
        val second = image.copy(id = "second")
        store.save(id, ChatDraft("retain", images = listOf(image, second)))
        store.save(id, ChatDraft("retain", images = listOf(second)))
        assertEquals("second", restart().read(id).images.single().id)
        assertEquals(1, root.walk().count { it.extension == "photo" })
    }
}
