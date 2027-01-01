package com.modelstudio.mobile.studio

import com.modelstudio.mobile.uiText

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

/**
 * The coordinator exchanges JSON proposals. Only explicitly selected snapshots
 * are materialized, including local changes not in HEAD. Never check out arbitrary
 * repository content, execute its hooks, or reuse an agent's working directory.
 */
internal class TeamWorkspaces(
    private val root: File,
    private val cacheDir: File,
    private val git: suspend (File, List<String>) -> String,
) {
    suspend fun <T> isolated(snapshots: Map<String, String>, action: suspend (File) -> T): T =
        withContext(Dispatchers.IO) {
            val cache = cacheDir.canonicalFile
            require(!cache.toPath().startsWith(root.canonicalFile.toPath()))
            check(cache.isDirectory || cache.mkdirs()) { uiText("Geçici çalışma alanı oluşturulamadı.") }
            val session = Files.createTempDirectory(cache.toPath(), "team-").toFile()
            val tree = File(session, "work")
            val gitOptions = listOf("-c", "core.hooksPath=/dev/null", "worktree")
            val repo = File(root, ".git").exists()
            try {
                val cwd = if (repo) {
                    try {
                        git(root, gitOptions + listOf("add", "--detach", "--no-checkout", tree.path, "HEAD"))
                        check(tree.isDirectory && tree.canonicalFile == tree)
                        tree
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // Git may be unavailable on first launch or HEAD may be unborn.
                        // Never give the agent a partially initialized worktree.
                        snapshotsDir(session)
                    }
                } else snapshotsDir(session)
                val files = ProjectFiles(cwd)
                for ((path, text) in snapshots) {
                    currentCoroutineContext().ensureActive()
                    require(clean(text) == text) { uiText("Dosyada olası gizli bilgi bulundu.") }
                    files.apply(Edit(path, null, text, "Ekip"))
                }
                currentCoroutineContext().ensureActive()
                action(cwd)
            } finally {
                withContext(NonCancellable) {
                    if (repo && File(tree, ".git").isFile) {
                        runCatching { git(root, gitOptions + listOf("remove", "--force", tree.path)) }
                    }
                    // Kotlin File.deleteRecursively may follow symlinks created by a CLI.
                    runCatching {
                        Files.walkFileTree(session.toPath(), object : SimpleFileVisitor<Path>() {
                            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                                runCatching { Files.deleteIfExists(file) }
                                return FileVisitResult.CONTINUE
                            }

                            override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                                runCatching { Files.deleteIfExists(dir) }
                                return FileVisitResult.CONTINUE
                            }
                        })
                    }
                }
            }
        }

    // Recover text the CLI wrote only in its disposable working directory.
    // New scratch files are excluded unless the reply explicitly names them.
    fun collectEdits(cwd: File, snapshots: Map<String, String>, agent: Agent, answer: String): List<Edit> {
        require(cwd.canonicalFile == cwd.absoluteFile && cwd.isDirectory) { uiText("Geçici çalışma alanı oluşturulamadı.") }
        val files = ProjectFiles(cwd)
        return (snapshots.keys + files.list()).asSequence().mapNotNull { path ->
            val before = snapshots[path]
            if (before?.startsWith(PARTIAL_TEXT) == true) return@mapNotNull null
            if (before == null && (!answer.contains(path) ||
                !Regex("""(?<![\p{L}\p{N}_./-])${Regex.escape(path)}(?![\p{L}\p{N}_/-])""").containsMatchIn(answer))) return@mapNotNull null
            val content = runCatching { files.read(path) }.getOrNull() ?: return@mapNotNull null
            if (content == before || clean(content) != content) return@mapNotNull null
            Edit(path, before, content, agent.title)
        }.take(9).toList() // ninth item signals overflow, never commit a truncated batch
    }

    private fun snapshotsDir(parent: File): File =
        Files.createDirectory(File(parent, "snapshot").toPath()).toFile()
}
