package com.modelstudio.mobile.studio

import com.modelstudio.mobile.data.AttachedFile
import com.modelstudio.mobile.data.AttachedImage
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal data class DraftId(val workspace: String, val session: String?)
internal data class ChatDraft(val text: String = "", val files: List<AttachedFile> = emptyList(),
    val images: List<AttachedImage> = emptyList(), val missing: Int = 0) {
    val empty get() = text.isEmpty() && files.isEmpty() && images.isEmpty()
}

@Serializable private data class Ref(val id: String, val name: String, val mime: String,
    val path: String = "", val size: Long = 0, val modified: Long = 0)
@Serializable private data class Manifest(val session: String?, val text: String,
    val files: List<Ref>, val images: List<Ref>)

// Only the manifest publishes a revision. An older write cannot win against a send or deletion.
internal class ChatDrafts(private val root: File, private val fallback: File, key: () -> SecretKey) {
    private val secret by lazy(key)
    private val revisions = mutableMapOf<DraftId,Long>()
    private fun token(value: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray()))
    private fun folder(ws: String) = File(root,token(ws))
    private fun name(sid: String?) = sid?.let(::token) ?: "new"
    private fun file(id: DraftId) = File(folder(id.workspace),name(id.session)+".draft")
    private fun photo(id: DraftId, image: String) = File(folder(id.workspace),name(id.session)+"."+token(image)+".photo")
    private fun aad(file: File) = ("v1/"+file.parentFile?.name+"/"+file.name).toByteArray()
    private fun encrypt(file: File, data: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,secret)
        cipher.updateAAD(aad(file))
        return cipher.iv + cipher.doFinal(data)
    }
    private fun decrypt(file: File): ByteArray {
        val bytes = file.readBytes()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,secret,GCMParameterSpec(128,bytes,0,12))
        cipher.updateAAD(aad(file))
        return cipher.doFinal(bytes,12,bytes.size-12)
    }
    private fun publish(id: DraftId, revision: Long, target: File, data: ByteArray) {
        val dir = requireNotNull(target.parentFile)
        dir.mkdirs()
        val temp = File.createTempFile("saving-", ".part", dir)
        try {
            temp.outputStream().use { it.write(encrypt(target,data)); it.fd.sync() }
            synchronized(this) {
                if (revisions[id] == revision) Files.move(temp.toPath(),target.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING)
            }
        } finally { temp.delete() }
    }

    @Synchronized fun reserve(id: DraftId): Long {
        require(id.workspace.isNotBlank())
        return ((revisions[id] ?: 0L)+1).also { revisions[id]=it }
    }
    @Synchronized fun current(id: DraftId, version: Long) = revisions[id] == version

    private fun prune(id: DraftId, keep: Set<File>) {
        folder(id.workspace).listFiles()?.filter { it.name.startsWith(name(id.session)+".") &&
            it.name.endsWith(".photo") && it !in keep }?.forEach { it.delete() }
    }
    @Synchronized fun discard(id: DraftId) {
        reserve(id)
        Files.deleteIfExists(file(id).toPath())
        prune(id,emptySet())
    }
    @Synchronized fun deleteProject(ws: String) {
        revisions.keys.filter { it.workspace == ws }.forEach { reserve(it) }
        folder(ws).listFiles()?.filter { it.extension in setOf("draft","photo") }?.forEach { Files.deleteIfExists(it.toPath()) }
    }
    @Synchronized fun deleteSessions(ids: Set<String>) {
        revisions.keys.filter { it.session in ids }.forEach { reserve(it) }
        val tokens = ids.map(::token).toSet()
        root.listFiles()?.forEach { dir ->
            dir.listFiles()?.filter { it.name.substringBefore('.') in tokens && it.extension in setOf("draft","photo") }
                ?.forEach { Files.deleteIfExists(it.toPath()) }
        }
    }
    private fun owned(id: DraftId, file: File): Boolean {
        val dir = File(File(id.workspace).canonicalFile,".antigravity_attachments")
        return file.isFile && file.absoluteFile == file.canonicalFile &&
            (file.parentFile == dir || file.parentFile == fallback.canonicalFile)
    }
    fun write(id: DraftId, revision: Long, draft: ChatDraft) {
        if (!current(id,revision)) return
        if (draft.empty) {
            synchronized(this) { if (current(id,revision)) discard(id) }
            return
        }
        val pictures = draft.images.map {
            val blob = photo(id,it.id)
            if (!blob.isFile) publish(id,revision,blob,it.previewBytes)
            Ref(it.id,it.displayName,it.mimeType)
        }
        val refs = draft.files.map {
            val f = File(it.localPath)
            Ref(it.id,it.displayName,it.mimeType,it.localPath,it.sizeBytes,f.lastModified())
        }
        val bytes = studioJson.encodeToString(Manifest(id.session,draft.text,refs,pictures)).toByteArray()
        publish(id,revision,file(id),bytes)
        synchronized(this) {
            if (current(id,revision)) prune(id,pictures.map { photo(id,it.id) }.toSet())
        }
    }
    private fun decode(f: File) = studioJson.decodeFromString<Manifest>(String(decrypt(f),Charsets.UTF_8))
    fun sessions(ws: String): List<String?> = folder(ws).listFiles().orEmpty()
        .filter { it.extension == "draft" }.sortedByDescending { it.lastModified() }
        .mapNotNull { f -> runCatching { decode(f) }.getOrNull() }.map { it.session }

    fun read(id: DraftId): ChatDraft {
        val target = file(id)
        if (!target.isFile) return ChatDraft()
        val d = decode(target)
        require(d.session == id.session)
        val files = d.files.mapNotNull {
            val f = File(it.path)
            if (runCatching { owned(id,f) && f.length()==it.size && f.lastModified()==it.modified }.getOrDefault(false))
                AttachedFile(it.id,it.name,it.mime,it.path,it.size) else null
        }
        val images = d.images.mapNotNull {
            val data = runCatching { decrypt(photo(id,it.id)) }.getOrNull() ?: return@mapNotNull null
            AttachedImage(it.id,it.name,it.mime,Base64.getEncoder().encodeToString(data),data)
        }
        return ChatDraft(d.text,files,images,d.files.size + d.images.size - files.size - images.size)
    }
}
