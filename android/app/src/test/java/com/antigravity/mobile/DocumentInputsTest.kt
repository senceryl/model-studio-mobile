package com.antigravity.mobile.studio

import com.antigravity.mobile.data.AttachedFile
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DocumentInputsTest {
    @get:Rule val temp = TemporaryFolder()
    private fun attach(f: File) = AttachedFile("1", f.name, "application/octet-stream", f.path, f.length())

    @Test fun nonTextFilesStreamUnchanged() {
        for (size in listOf(63_999,64_001,127_999,128_001,8_000_000)) {
            val bytes = ByteArray(size) { it.toByte() }
            val pdf = temp.newFile("doc-$size.pdf")
            assertEquals(size.toLong(),pdf.outputStream().use { copyLocalAttachment(bytes.inputStream(),it) })
            assertArrayEquals(bytes,pdf.readBytes())
            assertEquals(DocumentKind.PDF,attach(pdf).kind())
            assertTrue(documentText(attach(pdf),1).contains("PDF"))
        }
    }

    @Test fun officeAndZipDoNotUseRawFileLengthOrExtractPaths() {
        for (ext in listOf("docx","pptx","xlsx","odt","ods","odp","zip")) {
            val file = temp.newFile("sample.$ext")
            ZipOutputStream(file.outputStream()).use { z ->
                fun entry(name: String, data:ByteArray) {
                    z.putNextEntry(ZipEntry(name)); z.write(data); z.closeEntry()
                }
                entry("media/banner.bin",kotlin.random.Random(1).nextBytes(250_000))
                entry("../escape.txt","skip-this".toByteArray())
                entry("credentials.txt","skip-this".toByteArray())
                val part = when (ext) {
                    "docx" -> "word/document.xml"
                    "xlsx" -> "xl/worksheets/sheet1.xml"
                    "pptx" -> "ppt/slides/slide1.xml"
                    "zip" -> "policy.txt"
                    else -> "content.xml"
                }
                entry(part,"<p>INVENTORY</p>".toByteArray())
                entry("catalog.csv","item,qty\nA,4".toByteArray())
            }
            assertTrue(file.length() > API_TEXT_BYTES)
            val preview = documentText(attach(file),API_TEXT_BYTES)
            assertTrue(preview.contains("INVENTORY"))
            assertFalse(preview.contains("skip-this"))
            assertFalse(File(temp.root,"escape.txt").exists())
            val team = teamAttachments(ProjectFiles(temp.root),emptySet(),listOf(attach(file)))
            assertTrue(team.values.single().contains("INVENTORY"))
        }
    }

    @Test fun largeTextIsPreviewedWithoutBreakingUtf8OrAllowingPartialEdits() {
        val project = ProjectFiles(temp.root)
        val f = temp.newFile("large.csv").apply { writeText("stok\n"+"ç🍎".repeat(50000)) }
        val other = temp.newFile("report.txt").apply { writeText("row\n".repeat(50000)) }
        assertTrue("large.csv" in project.list())
        val result = teamAttachments(project,setOf(f.name),listOf(attach(other)))
        assertTrue(result.values.sumOf { it.toByteArray().size } <= TEAM_TEXT_BYTES)
        assertTrue(result.values.all { it.startsWith(PARTIAL_TEXT) && '\uFFFD' !in it && it.length > 10000 })
        val reply = parseReply("""{"edits":[{"path":"large.csv","content":"cut"}]}""",result,"test")
        assertTrue(reply.edits.isEmpty())
        assertEquals(300005L,f.length())
    }

    @Test fun imageIsPassedToCodexBeforeStdin() {
        val args = imageArgs(listOf("exec","--json","-"),listOf("/tmp/photo 1.jpg","/tmp/photo2.jpg"))
        assertEquals(listOf("exec","--json","--image","/tmp/photo 1.jpg","--image","/tmp/photo2.jpg","-"),args)
    }
}
