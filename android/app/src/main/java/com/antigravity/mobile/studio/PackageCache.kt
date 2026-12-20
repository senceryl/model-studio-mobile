package com.antigravity.mobile.studio

import com.antigravity.mobile.uiText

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
    val digest = MessageDigest.getInstance("SHA-512")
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
    fun file(spec: Archive) = File(folder,id(spec)+".tgz")
    fun partial(spec: Archive) = File(folder,id(spec)+".part")

    suspend fun obtain(spec: Archive, status: (String)->Unit): File = mutex.withLock {
        folder.mkdirs()
        val archive = file(spec)
        val part = partial(spec)
        val ctx = currentCoroutineContext()
        fun valid(f:File) = matchesArchive(f,spec) { ctx.ensureActive() }
        if (valid(archive)) {
            status(uiText("Doğrulanmış yerel arşiv kullanılıyor…"))
            return@withLock archive
        }
        if (archive.exists()) check(archive.delete())
        if (!valid(part)) {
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
                            if (append) check(response.header("Content-Range")?.startsWith("bytes $start-")==true) {
                                uiText("Sunucunun bildirdiği dosya aralığı hatalı.")
                            }
                            val input = requireNotNull(response.body).byteStream()
                            FileOutputStream(part,append).use { out ->
                                val bytes = ByteArray(131072)
                                var total = if (append) start else 0L
                                while (true) {
                                    ensureActive()
                                    val n = input.read(bytes)
                                    if (n<0) break
                                    check(total+n<=300000000L) { uiText("CLI arşivi boyut sınırını aştı.") }
                                    out.write(bytes,0,n)
                                    if(total/1048576!=(total+n)/1048576) status(((total+n)/1048576).toString()+" MB indirildi")
                                    total+=n
                                }
                                out.fd.sync()
                            }
                        }
                    } finally { cancel.cancel() }
                }
                if (valid(part)) {
                    check(part.renameTo(archive))
                    return@withLock archive
                }
                check(part.delete())
                check(start>0 && attempt==0) { uiText("SHA-512 eşleşmedi. Hatalı indirme kaldırıldı.") }
            }
        }
        check(part.renameTo(archive))
        archive
    }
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
    fun recover() {
        if (!root.exists() && old.exists()) check(old.renameTo(root))
        if (verified() && old.exists()) com.antigravity.mobile.runtime.UbuntuArchive.discard(old)
    }
    fun activate() {
        marker(stage).writeText(manifest(stage))
        check(verified(stage))
        if (old.exists()) com.antigravity.mobile.runtime.UbuntuArchive.discard(old)
        if (root.exists()) check(root.renameTo(old))
        if (!stage.renameTo(root)) {
            old.renameTo(root)
            error(uiText("Paket etkinleştirilemedi."))
        }
        recover()
    }
}
