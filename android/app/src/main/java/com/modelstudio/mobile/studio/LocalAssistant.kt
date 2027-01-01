package com.modelstudio.mobile.studio

import android.content.Context
import android.os.Build
import com.modelstudio.mobile.runtime.InstallTree
import com.modelstudio.mobile.runtime.UbuntuArchive
import com.modelstudio.mobile.uiText
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Base64

/** No shell, account credentials or project files. Downloads occur only in install(). */
internal class LocalAssistant(context: Context) {
    private val root = File(context.noBackupFilesDir, "local-inference")
    private val stage = File(root, "runtime.stage")
    private val runtime = File(root, "runtime")
    private val previous = File(root, "runtime.previous")
    private val cache = PackageCache(File(root, "download"))
    private val model = cache.file(OfflineModel.model)
    private val lock = Mutex()
    val supported = Build.VERSION.SDK_INT >= 28 && "arm64-v8a" in Build.SUPPORTED_ABIS

    private fun complete(dir: File) = dir.isDirectory && !Files.isSymbolicLink(dir.toPath()) &&
        OfflineModel.entries.keys.all { File(dir, it).let { f -> f.isFile && f.canExecute() && !Files.isSymbolicLink(f.toPath()) } }

    suspend fun ready(): Boolean = withContext(Dispatchers.IO) {
        if (Files.isSymbolicLink(root.toPath())) return@withContext false
        InstallTree.recover(runtime, previous, ::complete)
        model.length() == OfflineModel.model.maxBytes && complete(runtime)
    }

    private suspend fun verify(dir: File) {
        val ctx = currentCoroutineContext()
        check(dir.list()?.toSet() == OfflineModel.entries.keys)
        for ((file, sha) in OfflineModel.entries) {
            val part = File(dir, file)
            check(!Files.isSymbolicLink(part.toPath()) && part.isFile)
            val digest = MessageDigest.getInstance("SHA-256")
            val bytes = ByteArray(131072)
            part.inputStream().use { input ->
                while (true) {
                    ctx.ensureActive()
                    val n = input.read(bytes)
                    if (n < 0) break
                    digest.update(bytes, 0, n)
                }
            }
            check(Base64.getEncoder().encodeToString(digest.digest()) == OfflineModel.pin(sha)) { uiText("Paket özeti doğrulanamadı.") }
        }
    }

    suspend fun install(status: (String) -> Unit) = lock.withLock {
        withContext(Dispatchers.IO) {
            check(supported)
            check(!Files.isSymbolicLink(root.toPath()) && (root.isDirectory || root.mkdirs()))
            val needed = if (model.length() == OfflineModel.model.maxBytes) 360_000_000L else 1_100_000_000L
            check(root.usableSpace > needed) { uiText("Kurulum için en az 1,1 GB boş alan gerekli.") }
            val archive = cache.obtain(OfflineModel.runtime) { status("llama.cpp · $it") }
            UbuntuArchive.discard(stage)
            try {
                status(uiText("Arşiv açılıyor…"))
                extractCli(archive, OfflineModel.runtime, stage) { ensureActive() }
                verify(stage)
                check(process(stage, listOf("--version")).contains("13810"))
                cache.obtain(OfflineModel.model) { status("Qwen · $it") }
                ensureActive()
                InstallTree.activate(runtime, previous, stage, ::complete)
                UbuntuArchive.discard(previous)
                archive.delete()
            } finally { UbuntuArchive.discard(stage) }
            Unit
        }
    }

    suspend fun remove() = lock.withLock {
        withContext(Dispatchers.IO) { UbuntuArchive.discard(root) }
    }

    suspend fun answer(message: String): String = lock.withLock {
        withContext(Dispatchers.IO) {
            check(supported && ready())
            require(message.isNotBlank() && message.toByteArray().size <= 3000)
            verify(runtime)
            check(!Files.isSymbolicLink(requireNotNull(model.parentFile).toPath()) &&
                !Files.isSymbolicLink(model.toPath()) && matchesArchive(model, OfflineModel.model) { ensureActive() }) {
                uiText("Paket özeti doğrulanamadı.")
            }
            val input = File.createTempFile("question-", ".txt", root)
            try {
                input.writeText(message.replace("\u0000", " "))
                val output = process(runtime, OfflineModel.arguments(model, input))
                output.trim().removeSuffix("[end of text]").trim()
                    .ifEmpty { error(uiText("Ajan yanıtı tamamlanamadı.")) }
            } finally { input.delete() }
        }
    }

    private suspend fun process(dir: File, args: List<String>): String = coroutineScope {
        val command = ProcessBuilder(listOf(File(dir, "llama-completion").absolutePath) + args)
            .directory(dir).redirectErrorStream(true)
        command.environment().apply {
            clear()
            put("LD_LIBRARY_PATH", dir.absolutePath)
            put("HOME", root.absolutePath)
            put("TMPDIR", root.absolutePath)
            put("PATH", "/system/bin")
        }
        val proc = command.start()
        val cancel = launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
            try { awaitCancellation() } finally { if (proc.isAlive) proc.destroyForcibly() }
        }
        try {
            proc.outputStream.close()
            val result = proc.inputStream.bufferedReader().use { reader ->
                buildString {
                    val buffer = CharArray(1024)
                    while (true) {
                        val n = reader.read(buffer)
                        if (n < 0) break
                        check(length + n <= 65536)
                        append(buffer, 0, n)
                    }
                }
            }
            check(runInterruptible { proc.waitFor() } == 0) { uiText("Yerel model çalıştırılamadı. Belleği ve kurulumu kontrol edin.") }
            result
        } finally { cancel.cancel() }
    }
}
