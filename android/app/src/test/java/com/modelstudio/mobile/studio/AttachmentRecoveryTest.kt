package com.modelstudio.mobile.studio

import com.modelstudio.mobile.data.AttachedFile
import com.modelstudio.mobile.data.AttachedImage
import java.io.File
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AttachmentRecoveryTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun localStreamUsesLongCountsAndBoundedChunks() {
        var left = Int.MAX_VALUE.toLong() + 32
        val stream = object : InputStream() {
            override fun read() = error("unexpected single byte")
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                require(len <= 65536)
                if (left == 0L) return -1
                val n = minOf(len.toLong(),left).toInt()
                left -= n
                return n
            }
        }
        val sink = object : java.io.OutputStream() {
            override fun write(b: Int) = error("unexpected single byte")
            override fun write(b: ByteArray, off: Int, len: Int) = Unit
        }
        assertEquals(Int.MAX_VALUE.toLong()+32,copyLocalAttachment(stream,sink))
    }

    @Test fun shortReadPermissionLossAndCancellationLeaveNoPublishedFile() {
        val dir=temp.newFolder()
        val data=ByteArray(150_000) { it.toByte() }
        assertTrue(runCatching { importAttachment(dir,"sample.pdf",200_000L,data.inputStream()) }.isFailure)
        for (failure in listOf(SecurityException("denied"), CancellationException("stop"))) {
            var reads=0
            assertSame(failure,runCatching {
                importAttachment(dir,"sample.zip",null,data.inputStream()) { if (++reads==2) throw failure }
            }.exceptionOrNull())
            assertTrue(dir.listFiles().orEmpty().isEmpty())
        }
        val file=importAttachment(dir,"x".repeat(300)+".pdf",null,data.inputStream())
        assertTrue(file.name.endsWith(".pdf"))
        assertArrayEquals(data,file.readBytes())
    }

    @Test fun unavailableWorkspaceUsesFallbackDirectory() {
        val base=temp.newFolder()
        File(base,".antigravity_attachments").writeText("existing")
        val fallback=temp.newFolder()
        assertEquals(fallback,attachmentDirectory(base,fallback))
        assertEquals("existing",File(base,".antigravity_attachments").readText())
    }

    @Test fun limitsAreAppliedToUtf8BytesAndApiDoesNotSendPrivateAttachmentPaths() {
        val root=temp.newFolder()
        val file=temp.newFile("text.txt")
        for (length in listOf(63999,64000,64001,127999,128000,128001)) {
            file.writeText("ü".repeat(length/2)+"x".repeat(length%2))
            val item=AttachedFile("id",file.name,"text/plain",file.absolutePath,file.length())
            val text=teamAttachments(ProjectFiles(root),emptySet(),listOf(item)).values.single()
            assertEquals(length>64000,text.startsWith(PARTIAL_TEXT))
            assertTrue(text.toByteArray().size<=64000)
            assertFalse(text.contains('\uFFFD'))
            val api=runCatching { UnifiedProviderParser.buildProviderPrompt("read",root.path,listOf(item),includeFileContents=true) }
            assertEquals(length<=128000,api.isSuccess)
            if (api.isSuccess) assertFalse(api.getOrThrow().contains(file.absolutePath))
            assertTrue(UnifiedProviderParser.buildProviderPrompt("read",root.path,listOf(item)).contains(file.absolutePath))
        }
    }

    @Test fun projectBoardAndChatUseSameDocumentPreview() {
        val root=temp.newFolder()
        val zip=File(root,"notes.zip")
        ZipOutputStream(zip.outputStream()).use {
            it.putNextEntry(ZipEntry("data.csv"))
            it.write("item,total\napple,12".toByteArray())
            it.closeEntry()
            it.putNextEntry(ZipEntry("media.bin"))
            it.write(kotlin.random.Random(2).nextBytes(140_000))
            it.closeEntry()
        }
        val project=ProjectFiles(root)
        assertTrue(zip.name in project.list())
        val item=AttachedFile("zip",zip.name,"application/zip",zip.absolutePath,zip.length())
        val board=teamAttachments(project,setOf(zip.name),emptyList())
        assertEquals(board,teamAttachments(project,emptySet(),listOf(item)))
        assertEquals(board,teamAttachments(project,setOf(zip.name),listOf(item)))
        assertTrue(board.values.single().contains("apple,12"))
    }

    @Test fun boardPdfsUseVisualSlotsAndCannotDisplacePhotosSilently() {
        val root=temp.newFolder()
        File(root,"brief.pdf").writeBytes(ByteArray(160000))
        val project=ProjectFiles(root)
        assertTrue("brief.pdf" in project.list())
        val docs=projectDocuments(project,setOf("brief.pdf"))
        assertEquals(DocumentKind.PDF,docs.single().kind())
        val images=List(4) { AttachedImage("$it","photo.jpg","image/jpeg","AA==",byteArrayOf(0)) }
        assertThrows(IllegalArgumentException::class.java) { documentImages(docs,images) }
    }

    @Test fun interruptedImagesSurviveNewStoreAndOldCacheIsReadable() {
        val dir=temp.newFolder()
        val legacy=temp.newFolder()
        val photo=TeamImage("image/jpeg","YQ==")
        val first=TeamImages(legacy).save(listOf(photo))
        val next=TeamImages(dir,legacy).save(List(4){photo})
        val room=Room("a","project",pending="read",imageKeys=first).preserveInterruptedRun()
            .copy(pending="read again",imageKeys=next)
        val restored=studioJson.decodeFromString<StudioData>(studioJson.encodeToString(StudioData(listOf(room),"a")))
        assertEquals((first+next).toSet(),restored.retainedImages())
        val reopened=TeamImages(dir,legacy)
        assertEquals(List(4){photo},reopened.load(next))
        assertEquals(listOf(photo),reopened.load(first))
        assertThrows(IllegalArgumentException::class.java) { reopened.save(List(5){photo}) }
        File(dir,next.first()).writeText("image/jpeg\nbroken")
        assertThrows(IllegalArgumentException::class.java) { reopened.load(next) }
    }
}
