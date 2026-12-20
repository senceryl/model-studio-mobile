package com.antigravity.mobile.runtime

import java.io.File
import java.net.URLDecoder

/** Paths in an agent response may use the embedded Linux shell's bind mounts. */
internal object LocalFileLinks {
    private val location = Regex(""":\d+(?::\d+)?$""")
    private val scheme = Regex("""^[a-zA-Z][a-zA-Z0-9+.-]*:""")
    private val textExtensions = setOf(
        "md", "txt", "kt", "kts", "java", "py", "js", "ts", "tsx", "jsx", "json", "yaml", "yml",
        "xml", "css", "sh", "c", "h", "cpp", "rs", "go", "gradle", "properties", "toml", "csv",
        "log", "sql", "html", "htm", "dart", "swift", "ini", "conf", "lua", "rb", "php", "diff", "patch",
    )

    fun isText(file: File) = file.extension.lowercase() in textExtensions ||
        file.name.lowercase() in setOf("readme", "license", "dockerfile", "makefile", ".gitignore")

    fun isWeb(target: String) = target.startsWith("http://", true) || target.startsWith("https://", true)

    fun resolve(raw: String, workspace: File, filesDir: File): File? {
        val value = raw.trim().removeSurrounding("<", ">").removeSurrounding("`")
        val path = when {
            value.startsWith("file://localhost/", true) -> value.drop("file://localhost".length)
            value.startsWith("file:///", true) -> value.drop("file://".length)
            value.startsWith("file:/", true) && !value.startsWith("file://", true) -> value.drop(5)
            value.startsWith("sandbox:/", true) -> value.drop(8)
            scheme.containsMatchIn(value) && !File(value).isAbsolute -> return null
            else -> value
        }
        val stripped = path.substringBefore('#').substringBefore('?').replace(location, "")
        // Decode only once. A literal '+' is valid in a filename and is not a space.
        val decoded = runCatching { URLDecoder.decode(stripped.replace("+", "%2B"), "UTF-8") }.getOrDefault(stripped)
        val base = filesDir.canonicalFile
        val appRoot = base.parentFile
        // PRoot does not bind /mnt/data to Android. The two guests have distinct output folders.
        val guestRoots = listOf("ubuntu/rootfs/mnt/data", "termux/rootfs/mnt/data", "termux/usr/tmp")
        fun guestOutput(root: String, relative: String): File? {
            val dir = File(base, root)
            val file = runCatching { File(dir, relative).canonicalFile }.getOrNull() ?: return null
            return file.takeIf { it.startsWith(dir) && it.isFile && it.canRead() }
        }
        for (name in linkedSetOf(path, stripped, decoded)) {
            if (name.isBlank() || name.any { it.isISOControl() }) continue
            val candidate = when {
                name.startsWith("/mnt/data/") -> {
                    val relative = name.removePrefix("/mnt/data/")
                    guestOutput(guestRoots[0], relative) ?: guestOutput(guestRoots[1], relative) ?: continue
                }
                name.startsWith("/data/data/com.termux/files/usr/tmp/") ->
                    guestOutput(guestRoots[2], name.removePrefix("/data/data/com.termux/files/usr/tmp/")) ?: continue
                name.startsWith("/data/user/0/com.termux/files/home/") ->
                    File(filesDir,"home/" + name.removePrefix("/data/user/0/com.termux/files/home/"))
                name.startsWith("/root/") -> File(filesDir, "home/" + name.removePrefix("/root/"))
                name.startsWith("~/") -> File(filesDir, "home/" + name.removePrefix("~/"))
                name.startsWith("/data/data/com.termux/files/home/") ->
                    File(filesDir, "home/" + name.removePrefix("/data/data/com.termux/files/home/"))
                name.startsWith("/tmp/") -> {
                    val relative = name.removePrefix("/tmp/")
                    guestOutput("termux/tmp", relative)
                        ?: guestOutput(guestRoots[2], relative)
                        ?: File(name).takeIf { runCatching { it.canonicalFile.startsWith(base) }.getOrDefault(false) }
                        ?: continue
                }
                File(name).isAbsolute -> File(name)
                else -> File(workspace, name)
            }
            val file = runCatching { candidate.canonicalFile.takeIf { it.isFile && it.canRead() } }.getOrNull() ?: continue
            // Never forward private app state (session files, auth/config stores) from a chat link.
            if (appRoot != null && file.startsWith(appRoot)) {
                val permitted = file.startsWith(File(base, "home")) || file.startsWith(File(base, "termux/tmp")) ||
                    file.startsWith(File(base, "tmp")) || file.startsWith(File(appRoot, "cache")) ||
                    guestRoots.any { file.startsWith(File(base, it)) }
                if (!permitted || file.relativeTo(appRoot).invariantSeparatorsPath.split('/').any {
                    it in setOf(".gemini", ".codex", ".claude", ".ssh", ".gnupg", ".aws")
                }) continue
            }
            return file
        }
        return null
    }
}
