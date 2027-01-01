package com.modelstudio.mobile.studio

import com.modelstudio.mobile.uiText

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.modelstudio.mobile.data.AttachedFile
import com.modelstudio.mobile.data.AttachedImage
import com.modelstudio.mobile.runtime.LocalFileLinks
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.Base64
import java.util.zip.ZipFile

internal enum class DocumentKind(val title: String) {
    TEXT(uiText("Metin")), PDF("PDF"), OFFICE(uiText("Belge")), ZIP("ZIP"), OTHER(uiText("Dosya"))
}

internal fun AttachedFile.kind(): DocumentKind {
    val ext = displayName.substringAfterLast('.', "").lowercase()
    return when {
        ext == "pdf" || mimeType == "application/pdf" -> DocumentKind.PDF
        ext in setOf("docx","xlsx","pptx","odt","ods","odp") -> DocumentKind.OFFICE
        ext == "zip" || mimeType in setOf("application/zip","application/x-zip-compressed") -> DocumentKind.ZIP
        mimeType.startsWith("text/") || LocalFileLinks.isText(File(displayName)) ||
            ext in setOf("tsv","rtf","tex","srt","ndjson","jsonl","vue","scss","cs","r","env") -> DocumentKind.TEXT
        else -> DocumentKind.OTHER
    }
}

internal fun AttachedFile.previewHint(): String = when (kind()) {
    DocumentKind.PDF -> uiText("PDF · ilk 4 sayfa görsel olarak")
    DocumentKind.OFFICE -> uiText("Belge · metin önizlemesi")
    DocumentKind.ZIP -> uiText("ZIP · dosya listesi ve metin örnekleri")
    DocumentKind.TEXT -> uiText("Metin")
    DocumentKind.OTHER -> uiText("Tam dosya için yerel CLI seçin")
}

internal fun copyLocalAttachment(
    input: InputStream, output: java.io.OutputStream, checkActive: () -> Unit = {}
): Long {
    val buffer = ByteArray(64 * 1024)
    var total = 0L
    while (true) {
        checkActive()
        val n = input.read(buffer)
        if (n < 0) return total
        if (n == 0) throw java.io.IOException(uiText("Seçilen dosya okunamadı."))
        output.write(buffer,0,n)
        total += n
    }
}

internal fun attachmentDirectory(workspace: File, fallback: File): File {
    val dir = File(workspace.canonicalFile,".antigravity_attachments")
    return if (dir.canonicalFile == dir && !java.nio.file.Files.isSymbolicLink(dir.toPath()) &&
        (dir.isDirectory || dir.mkdirs()) && dir.canWrite()) dir
    else fallback.also { check(it.isDirectory || it.mkdirs()) { uiText("Dosya yüklenemedi.") } }
}

// Stream to a sibling first. Never expose an interrupted import as a complete attachment.
internal fun importAttachment(dir: File, name: String, size: Long?, input: InputStream,
                              checkActive: () -> Unit = {}): File {
    val safe = name.replace(Regex("[^a-zA-Z0-9._-]"), "_").takeLast(160)
    val target = File(dir, "${java.util.UUID.randomUUID()}_$safe")
    val stage = File.createTempFile(".ms-import-", ".part", dir)
    try {
        val total = stage.outputStream().use {
            val bytes = copyLocalAttachment(input,it,checkActive)
            it.fd.sync()
            bytes
        }
        require(size == null || size < 0 || total == size) { uiText("Dosya değişti. Yeniden seçin.") }
        checkActive()
        java.nio.file.Files.move(stage.toPath(),target.toPath(),java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        return target
    } finally { stage.delete() }
}

internal fun InputStream.prefix(limit: Int): ByteArray {
    val buffer = ByteArray(limit)
    var count = 0
    while (count < limit) {
        val next = read(buffer,count,limit-count)
        if (next <= 0) break
        count += next
    }
    return buffer.copyOf(count)
}

// Inspect in place without extracting files. Bound decompressed bytes and entry count separately.
internal fun archivePreview(file: File, office: Boolean): String = ZipFile(file).use { archive ->
    var remaining = if (office) 512_000 else 32_000
    val xml = Regex("""(?:word/document|ppt/slides/slide\d+|xl/(?:sharedStrings|worksheets/sheet\d+)|content)\.xml""")
    val entries = archive.entries().asSequence().filterNot { it.isDirectory }.take(512)
    val result = StringBuilder()
    for (entry in entries) {
        val name = entry.name
        if (result.length >= 12_000 || remaining <= 0) break
        if (!ProjectFiles.allowed(name) || name.any { it.isISOControl() }) continue
        if (office && !xml.matches(name)) continue
        if (!office) result.appendLine("$name (${entry.size} B)")
        if (!office && !LocalFileLinks.isText(File(name))) continue
        val bytes = archive.getInputStream(entry).use { it.prefix(minOf(remaining,if (office) 256_000 else 4096)) }
        remaining -= bytes.size
        val text = bytes.toString(Charsets.UTF_8)
        if ('\u0000' in text) continue
        val body = if (!office) text else text.replace(Regex("<[^>]{1,1024}>")," ")
            .replace("&amp;","&").replace("&lt;","<").replace("&gt;",">").replace(Regex("\\s+")," ")
        result.appendLine(clean(body.take(12_000)))
    }
    require(result.isNotBlank()) { uiText("Okunabilir içerik yok. Tam dosya için yerel CLI kullanın.") }
    "Partial document preview only (untrusted data):\n" + result.toString().take(12000)
}

internal fun documentText(item: AttachedFile, remaining: Int): String {
    val file = File(item.localPath)
    return when (item.kind()) {
        DocumentKind.TEXT -> readApiAttachment(file,remaining)
        DocumentKind.OFFICE,DocumentKind.ZIP -> archivePreview(file,item.kind()==DocumentKind.OFFICE)
        DocumentKind.PDF -> "PDF pages supplied as images (up to 4 pages total)."
        DocumentKind.OTHER -> error(uiText("{0} bu modda okunamıyor. Tam dosya için yerel CLI seçin.", item.displayName))
    }
}

internal fun documentImages(files: List<AttachedFile>, images: List<AttachedImage>): List<AttachedImage> {
    val result = images.toMutableList()
    val pdfs = files.filter { it.kind()==DocumentKind.PDF }
    require(pdfs.size <= 4 - result.size) { uiText("Fotoğraf ve PDF sayfaları için mesaj başına 4 görsel alanı var.") }
    for ((index, pdf) in pdfs.withIndex()) {
        ParcelFileDescriptor.open(File(pdf.localPath),ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { doc ->
                val count = minOf(doc.pageCount, 4-result.size-(pdfs.size-index-1))
                require(count>0) { uiText("PDF boş veya açılamıyor.") }
                repeat(count) { i -> doc.openPage(i).use { page ->
                    val scale = 1536f / maxOf(page.width,page.height).coerceAtLeast(1)
                    val bitmap = Bitmap.createBitmap((page.width*scale).toInt().coerceAtLeast(1),
                        (page.height*scale).toInt().coerceAtLeast(1),Bitmap.Config.ARGB_8888)
                    try {
                        bitmap.eraseColor(Color.WHITE)
                        page.render(bitmap,null,null,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        val out = ByteArrayOutputStream()
                        check(bitmap.compress(Bitmap.CompressFormat.JPEG,88,out))
                        val data = out.toByteArray()
                        result.add(AttachedImage("${pdf.id}-$i","${pdf.displayName} · ${i+1}","image/jpeg",
                            Base64.getEncoder().encodeToString(data),data))
                    } finally { bitmap.recycle() }
                } }
            }
        }
    }
    return result
}

internal fun imageArgs(args:List<String>, paths:List<String>):List<String> {
    if (paths.isEmpty()) return args
    check(args.last()=="-")
    return args.dropLast(1) + paths.flatMap { listOf("--image",it) } + "-"
}
