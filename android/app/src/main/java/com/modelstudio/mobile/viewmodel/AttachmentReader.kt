package com.modelstudio.mobile.viewmodel

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import com.modelstudio.mobile.data.AttachedFile
import com.modelstudio.mobile.data.AttachedImage
import com.modelstudio.mobile.studio.importAttachment
import com.modelstudio.mobile.uiText
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal class AttachmentBatch {
    val images = mutableListOf<AttachedImage>()
    val files = mutableListOf<AttachedFile>()
    val failures = mutableListOf<String>()
    var committed = false
    fun discard() { files.forEach { File(it.localPath).delete() } }
    fun applyTo(draft: WorkspaceRuntimeSnapshot) = draft.copy(
        pendingImages = (draft.pendingImages + images).take(4),
        pendingFiles = (draft.pendingFiles + files).take(8),
    )
}

internal class AttachmentReader(private val cr: ContentResolver, private val fallback: File) {
    suspend fun read(ws: String, uris: List<Uri>, imagesOnly: Boolean, imageCount: Int, fileCount: Int, batch: AttachmentBatch) {
        for (uri in uris) {
            currentCoroutineContext().ensureActive()
            try {
                val name = (queryDisplayName(cr, uri) ?: if (imagesOnly) "gorsel.jpg" else "dosya_${System.currentTimeMillis()}").map { if (it.isISOControl() || it == '/' || it == '\\') '_' else it }.joinToString("").takeLast(200).ifBlank { "file" }
                val mime = if (imagesOnly) "image/jpeg" else cr.getType(uri) ?: "application/octet-stream"
                if (mime.startsWith("image/")) {
                    require(imageCount + batch.images.size < 4) { uiText("En fazla 4 görsel eklenebilir.") }
                    val image = image(uri, name)
                    if (image != null) {
                        batch.images.add(image)
                        continue
                    }
                    if (imagesOnly) error(uiText("Seçilen dosya okunamadı."))
                }
                require(fileCount + batch.files.size < 8) { uiText("Tek mesajda en fazla 8 dosya eklenebilir.") }
                batch.files.add(file(ws, uri, name, mime))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                batch.failures.add(e.message ?: uiText("Dosya yüklenemedi."))
            }
        }
    }

    private suspend fun file(ws: String, uri: Uri, name: String, mime: String): AttachedFile {
        val dir = com.modelstudio.mobile.studio.attachmentDirectory(File(ws),fallback)
        val context = currentCoroutineContext()
        val expected = cr.query(uri,arrayOf(OpenableColumns.SIZE),null,null,null)?.use {
            val index = it.getColumnIndex(OpenableColumns.SIZE)
            if (index >= 0 && it.moveToFirst() && !it.isNull(index)) it.getLong(index) else null
        }
        val target = cr.openInputStream(uri)?.use { input ->
            importAttachment(dir,name,expected,input) { context.ensureActive() }
        } ?: error(uiText("Seçilen dosya okunamadı."))
        return AttachedFile(UUID.randomUUID().toString(), name, mime, target.absolutePath, target.length())
    }

    private fun image(uri: Uri, name: String): AttachedImage? {
        val bitmap = decodeAttachment(cr, uri) ?: return null
        try {
            val scaled = scaleBitmapDown(bitmap, 1536)
            try {
                val bytes = ByteArrayOutputStream().use { out ->
                    check(scaled.compress(Bitmap.CompressFormat.JPEG, 85, out))
                    out.toByteArray()
                }
                return AttachedImage(UUID.randomUUID().toString(), name, "image/jpeg",
                    Base64.getEncoder().encodeToString(bytes), bytes)
            } finally {
                if (scaled !== bitmap) scaled.recycle()
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun decodeAttachment(cr: android.content.ContentResolver, uri: Uri): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
        opts.inSampleSize = imageSampleSize(opts.outWidth, opts.outHeight)
        opts.inJustDecodeBounds = false
        return cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
    }

    private fun queryDisplayName(cr: android.content.ContentResolver, uri: Uri): String? {
        return runCatching {
            cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
    }

    private fun scaleBitmapDown(src: Bitmap, maxDim: Int): Bitmap {
        val w = src.width
        val h = src.height
        val longest = maxOf(w, h)
        if (longest <= maxDim) return src
        val ratio = maxDim.toFloat() / longest.toFloat()
        return Bitmap.createScaledBitmap(
            src,
            (w * ratio).toInt().coerceAtLeast(1),
            (h * ratio).toInt().coerceAtLeast(1),
            true,
        )
    }

    companion object {
        fun imageSampleSize(width: Int, height: Int): Int {
            var sample = 1
            while (maxOf(width, height) / sample > 2048) sample *= 2
            return sample
        }
    }
}
