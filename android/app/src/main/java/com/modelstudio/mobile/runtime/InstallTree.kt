package com.modelstudio.mobile.runtime

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

// Same-directory replacement keeps the live wrapper/receipt intact even on ENOSPC.
internal fun installText(target: File, text: String, executable: Boolean = false,
    prepare: (File) -> Unit = {}) {
    if (!Files.isSymbolicLink(target.toPath()) && target.isFile &&
        target.length() == text.toByteArray().size.toLong() && (!executable || target.canExecute()) &&
        target.readText() == text) return
    val tmp = File.createTempFile(".install-", ".tmp", requireNotNull(target.parentFile))
    try {
        tmp.outputStream().use { it.write(text.toByteArray()); it.fd.sync() }
        if (executable) check(tmp.setExecutable(true, false))
        prepare(tmp)
        Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } finally { tmp.delete() }
}

// Readers and publishers share the same lock, including different manager instances.
internal object InstallTree {
    @Synchronized fun recover(root: File, previous: File, valid: (File) -> Boolean) {
        if (!previous.isDirectory || Files.isSymbolicLink(previous.toPath())) return
        if (!root.exists()) {
            check(previous.renameTo(root))
        } else if (!valid(root) && valid(previous)) {
            // Keep an incomplete tree separate. Never traverse guest symlinks during rollback.
            val rejected = File(root.parentFile, root.name + ".rejected-" + java.util.UUID.randomUUID())
            check(root.renameTo(rejected))
            if (!previous.renameTo(root)) {
                check(rejected.renameTo(root))
                error("Rollback failed")
            }
            // An Ubuntu filesystem can contain user files. Only discard replaceable CLI files.
            if (previous.name.endsWith(".previous")) runCatching { UbuntuArchive.discard(rejected) }
        }
    }

    @Synchronized fun activate(root: File, previous: File, stage: File, valid: (File) -> Boolean,
        finish: () -> Unit = {}) {
        check(valid(stage))
        recover(root, previous, valid)
        if (previous.exists()) UbuntuArchive.discard(previous)
        val hadRoot = root.exists()
        if (hadRoot) check(root.renameTo(previous))
        try {
            check(stage.renameTo(root))
            check(valid(root))
            finish()
        } catch (failure: Throwable) {
            // If a rename itself fails, leave the previous directory available for next startup.
            if (!root.exists() || root.renameTo(stage)) {
                if (hadRoot && !previous.renameTo(root)) failure.addSuppressed(java.io.IOException("Rollback pending"))
            }
            throw failure
        }
    }
}
