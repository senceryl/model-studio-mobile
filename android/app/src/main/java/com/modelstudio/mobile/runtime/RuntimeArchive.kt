package com.modelstudio.mobile.runtime

import android.content.Context
import com.modelstudio.mobile.uiText
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** Bundled and downloadable bootstraps can differ. Both inputs have immutable, pinned digests. */
internal enum class RuntimeArchive(val asset: String, private val source: String, private val sha: String, private val bundled: String = sha) {
    TERMUX(
        "termux-bootstrap-aarch64.zip",
        "https://github.com/termux/termux-packages/releases/download/bootstrap-2026.12.27-r1%2Bapt.android-7/bootstrap-aarch64.zip",
        "92cdf1e22687cf116b5d8faac6748c47afc3ebd29ec3d7e8c7502a107aa46554",
        "bfc249a54d1aedbc69319c4d5b40324be6da3a6b19362c0bc2cf487a8b46e9d9",
    ),
    UBUNTU(
        "ubuntu-arm64.tgz",
        "https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release/ubuntu-base-24.04.5-base-arm64.tar.gz",
        "a91d5a93010193712d346d761372b7c9db6dfcf093893161c64ca107f05914f2",
    );

    fun available(context: Context): Boolean = runCatching {
        context.assets.open(asset).use { true }
    }.getOrDefault(false)

    suspend fun verified(context: Context): () -> InputStream {
        val local = try { context.assets.open(asset) } catch (_: FileNotFoundException) { null }
        if (local != null) {
            check(local.use { matches(it, bundled) }) { uiText("Paket özeti doğrulanamadı.") }
            return { context.assets.open(asset) }
        }
        val target = File(context.cacheDir, sha)
        if (target.isFile && target.inputStream().use { matches(it, sha) }) return { target.inputStream() }
        val tmp = File.createTempFile("runtime-", ".part", context.cacheDir)
        try {
            val client = OkHttpClient.Builder().followSslRedirects(false).connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS).build()
            val call = client.newCall(Request.Builder().url(source).build())
            call.execute().use { response ->
                check(response.isSuccessful) { uiText("İndirme hatası • HTTP ") + response.code }
                requireNotNull(response.body).byteStream().use { input ->
                    tmp.outputStream().use { output ->
                        val buf = ByteArray(131072)
                        var total = 0L
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val count = input.read(buf)
                            if (count == -1) break
                            total += count
                            check(total <= 64L * 1024 * 1024)
                            output.write(buf, 0, count)
                        }
                        output.fd.sync()
                    }
                }
            }
            check(tmp.inputStream().use { matches(it, sha) }) { uiText("Paket özeti doğrulanamadı.") }
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            return { target.inputStream() }
        } finally {
            tmp.delete()
        }
    }

    private suspend fun matches(input: InputStream, expected: String): Boolean {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(131072)
        while (true) {
            currentCoroutineContext().ensureActive()
            val count = input.read(buf)
            if (count == -1) break
            digest.update(buf, 0, count)
        }
        return digest.digest().joinToString("") { "%02x".format(it) } == expected
    }
}
