package com.modelstudio.mobile.runtime

import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.LinkOption

internal fun hasUbuntuMount(root: String, entries: Sequence<String>): Boolean = entries.any { line ->
    val field = line.split(' ', limit = 6).getOrNull(4) ?: error("Invalid mountinfo")
    val point = field.replace("\\040", " ").replace("\\134", "\\")
    point == root || point.startsWith("$root/")
}

// The native supervisor holds a shared POSIX lease during private mounts.
// /proc/self/mountinfo alone cannot see another process's private namespace.
internal inline fun <T> File.withUbuntuMutation(block: () -> T): T {
    val root = canonicalPath
    check(!Files.isSymbolicLink(toPath()))
    return RandomAccessFile(File(parentFile, ".ubuntu-use"), "rw").use { file ->
        val lock = checkNotNull(file.channel.tryLock()) { "Ubuntu is busy" }
        try {
            File("/proc/self/mountinfo").useLines { lines ->
                val points = lines.toList()
                check(points.isNotEmpty() && !hasUbuntuMount(root, points.asSequence()) &&
                    !hasUbuntuMount(absolutePath, points.asSequence())) { "Ubuntu mount is active" }
            }
            block()
        } finally {
            lock.release()
        }
    }
}

internal fun prepareGuestDirs(root: File, app: File) {
    if (!root.isDirectory || Files.isSymbolicLink(root.toPath())) return
    val alias = "/data/data/" + app.name
    for (path in listOf("root", "proc", "dev", "tmp", app.absolutePath, alias)) {
        var dir = root
        for (name in path.split('/').filter(String::isNotEmpty)) {
            dir = File(dir, name)
            if (!Files.isDirectory(dir.toPath(), LinkOption.NOFOLLOW_LINKS) && !dir.mkdir()) break
        }
    }
}
