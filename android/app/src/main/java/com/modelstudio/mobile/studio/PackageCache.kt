package com.modelstudio.mobile.studio

import com.modelstudio.mobile.uiText

import com.modelstudio.mobile.runtime.InstallTree
import com.modelstudio.mobile.runtime.installText
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.*

internal fun matchesArchive(file: File, spec: Archive, active: ()->Unit): Boolean {
    if (!file.isFile) return false
    val digest = MessageDigest.getInstance(spec.digestAlgorithm)
    val buf = ByteArray(131072)
    file.inputStream().use { input ->
        while (true) {
            active()
            val n = input.read(buf)
            if (n < 0) break
            digest.update(buf,0,n)
        }
    }
    return MessageDigest.isEqual(digest.digest(), Base64.getDecoder().decode(spec.hash))
}

internal class PackageCache(private val folder: File, private val client: OkHttpClient =
    OkHttpClient.Builder().readTimeout(60,TimeUnit.SECONDS).followSslRedirects(false).build()) {
    private val mutex = Mutex()
    private fun id(spec: Archive) = spec.hash.take(24).replace('/','_')
    fun file(spec: Archive) = File(folder,id(spec) + if (spec.url.endsWith(".gguf")) ".gguf" else ".tgz")
    fun partial(spec: Archive) = File(folder,id(spec)+".part")

    suspend fun obtain(spec: Archive, space: (Boolean) -> Unit = {}, status: (String)->Unit): File = mutex.withLock {
        folder.mkdirs()
        val archive = file(spec)
        val part = partial(spec)
        check(!java.nio.file.Files.isSymbolicLink(folder.toPath()))
        check(!java.nio.file.Files.isSymbolicLink(part.toPath()) && !java.nio.file.Files.isSymbolicLink(archive.toPath()))
        File(folder,part.name+".restart").delete()
        val ctx = currentCoroutineContext()
        fun valid(f:File) = matchesArchive(f,spec) { ctx.ensureActive() }
        if (valid(archive)) {
            space(true)
            status(uiText("Doğrulanmış yerel arşiv kullanılıyor…"))
            return@withLock archive
        }
        if (archive.exists()) check(archive.delete())
        if (!valid(part)) {
            space(false)
            repeat(2) { attempt ->
                ctx.ensureActive()
                val start = part.length()
                val request = Request.Builder().url(spec.url).header("Accept-Encoding","identity")
                if (start>0) request.header("Range","bytes=$start-")
                val call = client.newCall(request.build())
                status(if(start>0) uiText("İndirme sürdürülüyor…") else uiText("Paket indiriliyor…"))
                coroutineScope {
                    val cancel = launch(start=CoroutineStart.UNDISPATCHED) {
                        try { awaitCancellation() } finally { call.cancel() }
                    }
                    try {
                        call.execute().use { response ->
                            if (response.code==416 && start>0) return@use
                            check(response.code==200 || response.code==206) { uiText("İndirme hatası • HTTP ")+response.code }
                            val append = response.code==206
                            val body = requireNotNull(response.body)
                            val length = body.contentLength()
                            val range = if (append) parseRange(response.header("Content-Range"),start,length,spec.maxBytes) else null
                            check(length <= spec.maxBytes) { uiText("CLI arşivi boyut sınırını aştı.") }
                            // A server ignoring Range must not truncate our resumable prefix on failure.
                            val incoming = if (!append && start > 0) File(folder,part.name+".restart") else part
                            try {
                                val input = body.byteStream()
                                val offset = if (append) start else 0L
                                var total = offset
                                FileOutputStream(incoming,append).use { out ->
                                    val bytes = ByteArray(131072)
                                    while (true) {
                                        ensureActive()
                                        val n = input.read(bytes)
                                        if (n<0) break
                                        check(total + n <= spec.maxBytes) { uiText("CLI arşivi boyut sınırını aştı.") }
                                        if (range != null) check(total+n <= range.first)
                                        out.write(bytes,0,n)
                                        if(total/1048576!=(total+n)/1048576) status(((total+n)/1048576).toString()+" MB indirildi")
                                        total+=n
                                    }
                                    out.fd.sync()
                                }
                                ensureActive()
                                check((length < 0 || total-offset == length) &&
                                    (range == null || total == range.second)) {
                                    uiText("Sunucunun bildirdiği dosya aralığı hatalı.")
                                }
                                if (incoming != part) {
                                    check(valid(incoming)) { uiText("Paket özeti doğrulanamadı.") }
                                    check(incoming.renameTo(archive))
                                }
                            } finally {
                                if (incoming != part) incoming.delete()
                            }
                        }
                    } finally { cancel.cancel() }
                }
                ctx.ensureActive()
                if (archive.isFile) return@withLock archive
                if (valid(part)) {
                    check(part.renameTo(archive))
                    return@withLock archive
                }
                check(part.delete())
                check(start>0 && attempt==0) { uiText("Paket özeti doğrulanamadı.") }
            }
        }
        space(true)
        check(part.renameTo(archive))
        archive
    }
}

private fun parseRange(value: String?, start: Long, length: Long, maxBytes: Long): Pair<Long,Long> {
    val fields = Regex("bytes ([0-9]+)-([0-9]+)/([0-9]+)").matchEntire(value.orEmpty())?.groupValues
    val end = fields?.get(2)?.toLongOrNull()
    val total = fields?.get(3)?.toLongOrNull()
    check(fields?.get(1)?.toLongOrNull() == start && end != null && total != null &&
        end in start until total && total <= maxBytes && (length < 0 || length == end-start+1)) {
        uiText("Sunucunun bildirdiği dosya aralığı hatalı.")
    }
    return end+1 to total
}

internal class CliSlot(val root: File, private val spec: Archive) {
    val stage = File(root.parentFile,root.name+".stage")
    private val old = File(root.parentFile,root.name+".previous")
    private fun marker(folder:File) = File(folder,"verified.txt")
    private fun manifest(folder:File) = buildString {
        appendLine(spec.hash)
        for (path in spec.entries.values+"ca.pem") {
            val file = File(folder,path)
            check(file.isFile && file.length()>0 && (path=="ca.pem" || file.canExecute()))
            appendLine("$path "+file.length()+" "+file.lastModified())
        }
    }
    fun verified(folder:File=root) = runCatching {
        val f=marker(folder)
        f.isFile && f.length() in 1..4096 && f.readText()==manifest(folder)
    }.getOrDefault(false)
    fun recover() = InstallTree.recover(root,old) { verified(it) }
    fun ready() = synchronized(InstallTree) {
        runCatching { recover(); verified() }.getOrDefault(false)
    }
    fun activate() {
        installText(marker(stage),manifest(stage))
        InstallTree.activate(root,old,stage,{ verified(it) })
        runCatching { com.modelstudio.mobile.runtime.UbuntuArchive.discard(old) }
    }
}

// AGY has a dynamic manifest. Recover before a network lookup, including on offline startup.
internal fun localAgy(root: File): File? = synchronized(InstallTree) {
    fun verified(dir: File): Boolean = runCatching {
        val receipt = File(dir,"verified.txt")
        check(receipt.length() in 1..4096)
        val hash = receipt.readText().substringBefore('\n')
        check(Base64.getDecoder().decode(hash).size == 64)
        CliSlot(dir,Archive("",hash,mapOf("antigravity" to "bin/agy"))).verified()
    }.getOrDefault(false)
    runCatching {
        InstallTree.recover(root,File(root.parentFile,root.name+".previous"),::verified)
        File(root,"bin/agy").takeIf { verified(root) }
    }.getOrNull()
}
