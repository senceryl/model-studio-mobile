package com.modelstudio.mobile.studio

import com.modelstudio.mobile.uiText

import com.modelstudio.mobile.data.AttachedFile
import java.io.File
import java.util.UUID
import kotlinx.serialization.json.*

internal const val TEAM_TEXT_BYTES = 64_000
internal const val API_TEXT_BYTES = 128_000
internal val TEAM_FILE_HINT get() = uiText("Ekip · Komut boyutu nedeniyle toplam 0,064 MB (64 KB) metin paylaşılır. Büyük dosyaların başlangıcı gönderilir.")
internal val API_FILE_HINT get() = uiText("API · Model bağlamı için toplam 0,128 MB (128 KB) metin ve belge önizlemesi.")

internal fun readApiAttachment(file: File, remaining: Int): String {
    require(file.isFile && file.length() <= remaining) { API_FILE_HINT }
    val data = file.inputStream().use { it.prefix(remaining + 1) }
    require(data.size <= remaining) { API_FILE_HINT }
    val text = runCatching { data.decodeToString(throwOnInvalidSequence = true) }.getOrNull()
    require(text != null && '\u0000' !in text) { uiText("API için UTF-8 metin veya desteklenen bir görsel seçin.") }
    return text
}

internal fun StudioData.retainedImages(): Set<String> = rooms.flatMap { room ->
    room.imageKeys + room.interruptedRun?.imageKeys.orEmpty() + room.olderRuns.flatMap { it.imageKeys }
}.toSet()

internal class TeamImages(private val dir: File, private val legacy: File? = null) {
    private fun entry(key: String): File {
        require(key.matches(Regex("[a-f0-9-]{36}")))
        return File(dir,key)
    }
    private fun validate(images: List<TeamImage>) {
        require(images.size <= 4 && images.sumOf { it.data.length.toLong() } <= 24_000_000 &&
            images.all { it.mime in setOf("image/png","image/jpeg","image/webp","image/gif") &&
                it.data.isNotBlank() && it.data.length % 4 == 0 &&
                it.data.all { c -> c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c in "+/=" } }) {
            uiText("Ekipte en fazla 4 görsel ve toplam 18 MB desteklenir.")
        }
    }
    fun save(images: List<TeamImage>): List<String> {
        validate(images)
        if (images.isEmpty()) return emptyList()
        dir.mkdirs()
        val keys = mutableListOf<String>()
        try {
            for (img in images) {
                val key = UUID.randomUUID().toString()
                keys.add(key)
                entry(key).outputStream().use {
                    it.write((img.mime + "\n" + img.data).toByteArray())
                    it.fd.sync()
                }
            }
            return keys
        } catch (e: Exception) {
            remove(keys)
            throw e
        }
    }
    fun load(keys: List<String>): List<TeamImage> {
        require(keys.size <= 4) { uiText("Ekipte en fazla 4 görsel ve toplam 18 MB desteklenir.") }
        var remaining = 24_000_000L
        return keys.map { key ->
            val file = entry(key).takeIf { it.isFile } ?: legacy?.let { File(it,key) }
            check(file != null && file.isFile && file.length() in 1..(remaining+16)) {
                uiText("Görsel önbellekte bulunamadı. Görevi kapatıp görseli yeniden ekleyin.")
            }
            val raw = file.readText()
            val data = raw.substringAfter('\n',"")
            remaining -= data.length
            TeamImage(raw.substringBefore('\n'),data)
        }.also(::validate)
    }
    fun remove(keys: List<String>) {
        keys.forEach { key -> runCatching {
            entry(key).delete()
            legacy?.let { File(it,key).delete() }
        } }
    }
}

internal const val PARTIAL_TEXT = "[PARTIAL PREVIEW: beginning only. Do not infer missing content or propose edits.]"

private data class TeamPart(val path: String, val file: File?, val preview: String? = null) {
    val length = file?.length() ?: requireNotNull(preview).toByteArray().size.toLong()

    fun read(limit: Int): String {
        val partial = length > limit
        val room = if (partial) limit - PARTIAL_TEXT.length - 1 else limit
        require(room > 0) { uiText("Her dosyadan bir bölüm paylaşmak için daha az dosya seçin.") }
        val data = (file?.inputStream() ?: requireNotNull(preview).byteInputStream()).use {
            it.prefix(if (partial) room else length.toInt() + 1)
        }
        require(if (partial) data.size == room else data.size.toLong() == length) { uiText("Dosya değişti. Yeniden seçin.") }
        // Leave an incomplete UTF-8 character at the preview boundary unread.
        val buffer = java.nio.CharBuffer.allocate(data.size)
        val decoded = Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(data), buffer, !partial)
        require(!decoded.isError) { "UTF-8 metin gerekli: $path" }
        buffer.flip()
        val text = buffer.toString()
        require(clean(text) == text && '\u0000' !in text) { uiText("İkili veya gizli bilgi içeren dosya: {0}", path) }
        return if (partial) "$PARTIAL_TEXT\n$text" else text
    }
}

internal fun projectDocuments(project: ProjectFiles, selected: Set<String>): List<AttachedFile> =
    selected.mapNotNull { path ->
        val file = project.teamSource(path)
        AttachedFile(path,path,"application/octet-stream",file.absolutePath,file.length()).takeIf {
            it.kind() in setOf(DocumentKind.PDF,DocumentKind.OFFICE,DocumentKind.ZIP)
        }
    }

internal fun teamAttachments(project: ProjectFiles, selected: Set<String>, attachments: List<AttachedFile>): Map<String,String> {
    val parts = linkedMapOf<String,TeamPart>()
    val documents = projectDocuments(project,selected)
    for (path in selected - documents.map { it.id }.toSet()) parts[path] = TeamPart(path,project.teamSource(path))
    for (item in documents + attachments) {
        val file = File(item.localPath)
        val name = item.displayName
        require(file.isFile && ProjectFiles.allowed(name)) { uiText("Ek okunamıyor veya paylaşıma kapalı: {0}", name) }
        val actual = file.canonicalFile
        val relative = if (actual.startsWith(project.root) && actual.parentFile?.name != ".antigravity_attachments")
            actual.relativeTo(project.root).invariantSeparatorsPath else null
        if (relative != null && relative in selected && item !in documents) continue
        val text = item.kind() == DocumentKind.TEXT
        val preferred = if (text) relative ?: name else "$name.preview.txt"
        var path = preferred
        var i = 2
        while (path in parts) path = "ek-${i++}/$preferred"
        require(ProjectFiles.allowed(path)) { uiText("Bu yol paylaşıma kapalı: {0}", path) }
        parts[path] = if (text) TeamPart(path,file) else TeamPart(path,null,documentText(item,TEAM_TEXT_BYTES))
    }
    // Keep small files whole and divide only the remaining space among larger files.
    val result = mutableMapOf<String,String>()
    var remaining = TEAM_TEXT_BYTES
    parts.values.sortedBy { it.length }.forEachIndexed { i, part ->
        val value = part.read(remaining / (parts.size-i))
        remaining -= value.toByteArray().size
        result[part.path] = value
    }
    return parts.keys.associateWith { result.getValue(it) }
}

internal fun teamInput(question: String, images: List<TeamImage>, claude: Boolean) = buildJsonArray {
    addJsonObject {
        put("role", "user")
        putJsonArray("content") {
            images.forEach { img -> addJsonObject {
                if (claude) {
                    put("type","image")
                    putJsonObject("source") {
                        put("type","base64")
                        put("media_type",img.mime)
                        put("data",img.data)
                    }
                } else {
                    put("type","input_image")
                    put("image_url","data:${img.mime};base64,${img.data}")
                }
            } }
            addJsonObject {
                put("type",if (claude) "text" else "input_text")
                put("text",question)
            }
        }
    }
}
