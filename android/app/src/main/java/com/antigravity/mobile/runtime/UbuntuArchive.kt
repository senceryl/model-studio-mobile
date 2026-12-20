package com.antigravity.mobile.runtime

import com.antigravity.mobile.uiText

import java.io.*
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import java.nio.file.Files

// Only the pinned Ubuntu Base image. Links are created last so no write follows a guest symlink.
internal object UbuntuArchive {
    private const val digest = "a91d5a93010193712d346d761372b7c9db6dfcf093893161c64ca107f05914f2"

    fun extract(open: () -> InputStream, root: File, link: (File,String) -> Unit,
                active: () -> Unit = {}) {
        val buf = ByteArray(131072)
        val hash = MessageDigest.getInstance("SHA-256")
        open().use { input ->
            while (true) {
                active()
                val n = input.read(buf)
                if (n == -1) break
                hash.update(buf,0,n)
            }
        }
        check(hash.digest().joinToString("") { "%02x".format(it) } == digest) { uiText("Ubuntu paketi bozuk. APK’yı doğrulayın.") }
        check(root.mkdir()) { uiText("Ubuntu için boş bir geçici klasör oluşturulamadı.") }
        fun target(path: String): File {
            require(!path.startsWith('/') && ".." !in path.split('/'))
            // Windows JVM test hosts reserve colons for drive letters and alternate streams.
            return File(root,if(File.separatorChar == 92.toChar()) path.replace(':','_') else path)
        }
        val links = mutableListOf<Pair<File,String>>()
        val hard = mutableListOf<Pair<File,File>>()
        DataInputStream(GZIPInputStream(open(),65536)).use { input ->
            val h = ByteArray(512)
            fun field(offset: Int, length: Int) = String(h,offset,length,Charsets.UTF_8).substringBefore('\u0000')
            while (true) {
                active()
                input.readFully(h)
                if (h[0].toInt()==0) break
                val file = target(field(0,100))
                val size = field(124,12).trim().toLong(8)
                require(size in 0..100000000L)
                val regular = when (h[156].toInt().toChar()) {
                    '0','\u0000' -> true
                    '5' -> { check(file.mkdirs() || file.isDirectory);false }
                    '1' -> { hard.add(file to target(field(157,100)));false }
                    '2' -> { links.add(file to field(157,100));false }
                    'x','g' -> false // time metadata in this pinned archive
                    else -> error(uiText("Ubuntu arşiv türü desteklenmiyor."))
                }
                var left = size
                (if (regular) file.outputStream() else null).use { output ->
                    while (left>0) {
                        active()
                        val n = minOf(buf.size.toLong(),left).toInt()
                        input.readFully(buf,0,n)
                        output?.write(buf,0,n)
                        left -= n
                    }
                }
                if (regular && field(100,8).trim().toInt(8) and 73 != 0) check(file.setExecutable(true))
                input.readFully(buf,0,((512-size%512)%512).toInt())
            }
        }
        hard.forEach { (file,source) -> source.copyTo(file);if(source.canExecute()) check(file.setExecutable(true)) }
        links.forEach { (file,path) -> link(file,path) }
        check(listOf("bash","env","script","stty").all { File(root,"usr/bin/$it").canExecute() })
    }

    // Never traverse absolute or dangling guest symlinks while removing a failed staging tree.
    fun discard(file: File) {
        if (!Files.isSymbolicLink(file.toPath()) && file.isDirectory) file.listFiles()?.forEach(::discard)
        if (file.exists() || Files.isSymbolicLink(file.toPath())) check(file.delete()) { uiText("Geçici dosya silinemedi: ")+file.name }
    }
}
