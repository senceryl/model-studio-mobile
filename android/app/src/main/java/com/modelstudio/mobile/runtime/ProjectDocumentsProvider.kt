package com.modelstudio.mobile.runtime

import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import android.webkit.MimeTypeMap
import com.modelstudio.mobile.R
import com.modelstudio.mobile.uiText
import java.io.File
import java.io.FileNotFoundException
import java.nio.file.Files
import java.nio.file.LinkOption

/** The Android picker grants read access to the selected project documents only. */
internal class ProjectDocuments(private val files: File) {
    private val root get() = File(files.canonicalFile, "home/projects")
    private val restricted = setOf("local.properties", "signing.properties", "credentials.json", "id_rsa", "id_ed25519",
        "google-services.json", "auth.json", "token.json", "keystore.properties", "secrets.json")
    private val privateExtensions = setOf("jks", "keystore", "p12", "pfx", "pem", "key")

    fun resolve(id: String): File {
        val base = root
        if (id != ROOT_ID && !id.startsWith("$ROOT_ID/")) invalid()
        if (base.canonicalFile != base || !base.isDirectory) invalid()
        if (id == ROOT_ID) return base
        var current = base
        for (part in id.removePrefix("$ROOT_ID/").split('/')) {
            if (!allowed(part)) invalid()
            current = File(current, part)
            if (Files.isSymbolicLink(current.toPath())) invalid()
        }
        if (current.canonicalFile != current || !current.canRead()) invalid()
        if (!current.isDirectory && !Files.isRegularFile(current.toPath(), LinkOption.NOFOLLOW_LINKS)) invalid()
        return current
    }

    private fun allowed(part: String) = part.isNotBlank() && !part.startsWith('.') && !part.contains('\\') &&
        part.none(Char::isISOControl) && part.lowercase() !in restricted &&
        part.substringAfterLast('.', "").lowercase() !in privateExtensions

    fun childOf(parent: String, child: String): Boolean = runCatching {
        val dir = resolve(parent)
        dir.isDirectory && child != parent && resolve(child).toPath().startsWith(dir.toPath())
    }.getOrDefault(false)

    private fun invalid(): Nothing = throw FileNotFoundException("Project document unavailable")

    companion object { const val ROOT_ID = "projects" }
}

class ProjectDocumentsProvider : DocumentsProvider() {
    private val docs by lazy { ProjectDocuments(requireNotNull(context).filesDir) }
    private val rootId = ProjectDocuments.ROOT_ID
    private val docFields = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
        Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS)
    private val rootFields = arrayOf(Root.COLUMN_ROOT_ID, Root.COLUMN_DOCUMENT_ID, Root.COLUMN_TITLE, Root.COLUMN_ICON, Root.COLUMN_FLAGS)

    override fun onCreate() = true

    override fun queryRoots(projection: Array<out String>?): Cursor {
        val cursor = MatrixCursor(projection ?: rootFields)
        if (runCatching { docs.resolve(rootId) }.isSuccess) {
            cursor.newRow().add(Root.COLUMN_ROOT_ID, rootId).add(Root.COLUMN_DOCUMENT_ID, rootId)
                .add(Root.COLUMN_TITLE, requireNotNull(context).getString(R.string.app_name))
                .add(Root.COLUMN_ICON, R.mipmap.ic_launcher).add(Root.COLUMN_FLAGS, Root.FLAG_LOCAL_ONLY or Root.FLAG_SUPPORTS_IS_CHILD)
        }
        return cursor
    }

    override fun queryDocument(documentId: String, projection: Array<out String>?) =
        MatrixCursor(projection ?: docFields).also { add(it, documentId, docs.resolve(documentId)) }

    override fun queryChildDocuments(parentDocumentId: String, projection: Array<out String>?, sortOrder: String?): Cursor {
        val cursor = MatrixCursor(projection ?: docFields)
        val parent = docs.resolve(parentDocumentId)
        if (!parent.isDirectory) throw FileNotFoundException()
        parent.list().orEmpty().sorted().forEach { name ->
            val id = "$parentDocumentId/$name"
            val file = runCatching { docs.resolve(id) }.getOrNull()
            if (file != null) add(cursor, id, file)
        }
        return cursor
    }

    override fun isChildDocument(parentDocumentId: String, documentId: String) = docs.childOf(parentDocumentId, documentId)

    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
        signal?.throwIfCanceled()
        if (mode != "r") throw FileNotFoundException("Read only")
        val file = docs.resolve(documentId)
        if (!file.isFile) throw FileNotFoundException()
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    private fun add(cursor: MatrixCursor, id: String, file: File) {
        val mime = if (file.isDirectory) Document.MIME_TYPE_DIR else
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "application/octet-stream"
        cursor.newRow().add(Document.COLUMN_DOCUMENT_ID, id)
            .add(Document.COLUMN_DISPLAY_NAME, if (id == rootId) uiText("Yerel Projeler") else file.name)
            .add(Document.COLUMN_MIME_TYPE, mime)
            .add(Document.COLUMN_SIZE, file.takeIf { it.isFile }?.length())
            .add(Document.COLUMN_LAST_MODIFIED, file.lastModified())
            .add(Document.COLUMN_FLAGS, 0)
    }
}
