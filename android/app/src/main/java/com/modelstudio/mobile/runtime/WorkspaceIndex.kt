package com.modelstudio.mobile.runtime

import com.modelstudio.mobile.data.*
import com.modelstudio.mobile.uiText
import kotlinx.serialization.json.Json
import java.io.File

internal class WorkspaceIndex(private val configDir: File, private val cliDir: File) {
    private val transcriptJson = Json { ignoreUnknownKeys = true; isLenient = true }
    fun scanSkills(workspaceDir: String?): List<SkillItem> {
        val roots = mutableListOf(
            "global" to File(configDir, "skills"),
            "builtin" to File(cliDir, "builtin/skills"),
        )
        if (!workspaceDir.isNullOrBlank()) {
            roots.add("workspace" to File(workspaceDir, ".agents/skills"))
        }
        val found = mutableListOf<SkillItem>()
        for ((scope, dir) in roots) {
            dir.listFiles()?.filter { it.isDirectory }?.forEach { sub ->
                val md = File(sub, "SKILL.md")
                if (md.exists()) {
                    val text = runCatching { md.readText() }.getOrDefault("")
                    val name = Regex("^name:\\s*(.+)$", RegexOption.MULTILINE).find(text)?.groupValues?.get(1)?.trim() ?: sub.name
                    if (name.lowercase() !in StudioRuntime.MOBILE_UNSUPPORTED_SKILLS && sub.name.lowercase() !in StudioRuntime.MOBILE_UNSUPPORTED_SKILLS) {
                        val desc = Regex("^description:\\s*(?:>-\\s*\\n\\s*)?(.+)$", RegexOption.MULTILINE).find(text)?.groupValues?.get(1)?.trim().orEmpty()
                        found.add(SkillItem(name = name, description = desc, scope = scope, path = md.absolutePath))
                    }
                }
            }
        }
        return found
    }

    fun buildCommandCatalog(skills: List<SkillItem>, workspaceDir: String? = null): List<SlashCommandItem> {
        val seen = StudioRuntime.BUILTIN_SLASH_COMMANDS.map { it.command.lowercase() }.toMutableSet()
        val custom = mutableListOf<SlashCommandItem>()
        skills.filter {
            it.scope != "builtin" && it.name.lowercase() !in StudioRuntime.MOBILE_UNSUPPORTED_SKILLS
        }.forEach {
            val cmd = "/${it.name}"
            if (seen.add(cmd.lowercase())) {
                custom.add(
                    SlashCommandItem(
                        command = cmd,
                        category = "Skill",
                        description = "[${it.scope}] ${it.description.ifBlank { uiText("Özel beceri") }}",
                        uiAction = "send_prompt",
                        hasArgs = true,
                    )
                )
            }
        }
        val workflowRoots = mutableListOf(
            "global" to File(configDir, "workflows"),
            "global" to File(cliDir, "workflows"),
        )
        if (!workspaceDir.isNullOrBlank()) {
            workflowRoots.add("workspace" to File(workspaceDir, ".agents/workflows"))
        }
        for ((scope, dir) in workflowRoots) {
            dir.listFiles()?.filter { it.isFile && it.extension.equals("md", ignoreCase = true) }?.forEach { md ->
                val cmd = "/${md.nameWithoutExtension}"
                if (seen.add(cmd.lowercase())) {
                    val desc = runCatching {
                        md.useLines { lines ->
                            lines.firstOrNull { it.startsWith("description:") }?.substringAfter("description:")?.trim()
                        }
                    }.getOrNull().orEmpty()
                    custom.add(
                        SlashCommandItem(
                            command = cmd,
                            category = "Workflow",
                            description = "[$scope] ${desc.ifBlank { uiText("Özel iş akışı") }}",
                            uiAction = "send_prompt",
                            hasArgs = true,
                        )
                    )
                }
            }
        }
        return StudioRuntime.BUILTIN_SLASH_COMMANDS + custom
    }

    fun listArtifactsForSession(sessionId: String?, workspaceDir: String): List<ArtifactFileItem> {
        val found = mutableListOf<ArtifactFileItem>()
        val seenPaths = mutableSetOf<String>()
        val imageExts = setOf("png", "jpg", "jpeg", "webp", "gif")
        val textExts = setOf("md", "txt", "json", "diff", "log")

        fun scanDir(dir: File, maxDepth: Int, depth: Int = 0) {
            if (!dir.exists() || !dir.isDirectory || depth > maxDepth) return
            dir.listFiles()?.forEach { f ->
                val nameLow = f.name.lowercase()
                if (nameLow.startsWith(".")) return@forEach
                if (f.isDirectory) {
                    if (depth < maxDepth && nameLow !in setOf(".git", "build", "node_modules", ".gradle")) {
                        scanDir(f, maxDepth, depth + 1)
                    }
                } else if (f.isFile && seenPaths.add(f.absolutePath)) {
                    val ext = f.extension.lowercase()
                    if (ext in imageExts || ext in textExts) {
                        val isImg = ext in imageExts
                        val preview = if (!isImg && f.length() <= 256 * 1024L) {
                            runCatching { f.readText(Charsets.UTF_8) }.getOrDefault("")
                        } else {
                            ""
                        }
                        found.add(
                            ArtifactFileItem(
                                name = f.name,
                                path = f.absolutePath,
                                isImage = isImg,
                                sizeBytes = f.length(),
                                lastModifiedMs = f.lastModified(),
                                contentPreview = preview,
                            )
                        )
                    }
                }
            }
        }

        if (!sessionId.isNullOrBlank()) {
            scanDir(File(cliDir, "brain/$sessionId"), maxDepth = 1)
        }
        val wsDir = File(workspaceDir)
        if (wsDir.exists() && wsDir.isDirectory) {
            wsDir.listFiles()?.filter {
                it.isFile && it.extension.equals("md", ignoreCase = true) &&
                    (it.name.contains("plan", ignoreCase = true) ||
                        it.name.contains("artifact", ignoreCase = true) ||
                        it.name.contains("walkthrough", ignoreCase = true) ||
                        it.name.contains("report", ignoreCase = true))
            }?.forEach { f ->
                if (seenPaths.add(f.absolutePath)) {
                    val preview = if (f.length() <= 256 * 1024L) {
                        runCatching { f.readText(Charsets.UTF_8) }.getOrDefault("")
                    } else ""
                    found.add(
                        ArtifactFileItem(
                            name = f.name,
                            path = f.absolutePath,
                            isImage = false,
                            sizeBytes = f.length(),
                            lastModifiedMs = f.lastModified(),
                            contentPreview = preview,
                        )
                    )
                }
            }
        }
        return found.sortedByDescending { it.lastModifiedMs }
    }

    fun searchCodeInDirectories(
        dirs: List<String>,
        query: String,
        maxResults: Int = 150,
    ): List<CodeSearchMatch> {
        val cleanQuery = query.trim()
        if (cleanQuery.isBlank()) return emptyList()
        val results = mutableListOf<CodeSearchMatch>()
        val skipDirs = setOf(".git", "build", "node_modules", ".gradle", ".idea", "dist", "out", "__pycache__")
        val binaryExts = setOf(
            "png", "jpg", "jpeg", "webp", "gif", "ico", "so", "apk", "jar", "zip",
            "tar", "gz", "ttf", "otf", "woff", "woff2", "mp3", "mp4", "pdf", "exe",
        )

        for (rootPath in dirs.distinct()) {
            val root = File(rootPath)
            if (!root.exists() || !root.isDirectory) continue
            val rootPrefix = root.absolutePath.trimEnd('/', '\\')
            fun walk(dir: File, depth: Int) {
                if (results.size >= maxResults || depth > 8) return
                dir.listFiles()?.forEach { f ->
                    if (results.size >= maxResults) return@forEach
                    if (f.isDirectory) {
                        if (f.name !in skipDirs && !f.name.startsWith(".")) {
                            walk(f, depth + 1)
                        }
                    } else if (f.isFile && f.length() in 1L..512_000L) {
                        if (f.extension.lowercase() in binaryExts) return@forEach
                        val rel = f.absolutePath.removePrefix(rootPrefix).trimStart('/', '\\')
                        runCatching {
                            f.bufferedReader(Charsets.UTF_8).useLines { lines ->
                                var lineNo = 0
                                for (line in lines) {
                                    lineNo++
                                    if (line.indexOf('\u0000') >= 0) break
                                    if (line.contains(cleanQuery, ignoreCase = true)) {
                                        results.add(
                                            CodeSearchMatch(
                                                filePath = f.absolutePath,
                                                relativePath = rel,
                                                lineNumber = lineNo,
                                                lineText = line.trim().take(240),
                                            )
                                        )
                                        if (results.size >= maxResults) break
                                    }
                                }
                            }
                        }
                    }
                }
            }
            walk(root, 0)
        }
        return results
    }

    fun listCustomizationDocs(workspaceDir: String?): List<CustomizationDocItem> {
        val items = mutableListOf<CustomizationDocItem>()
        val seen = mutableSetOf<String>()

        fun addMarkdownDir(dir: File, scope: String, kind: String) {
            if (!dir.exists() || !dir.isDirectory) return
            dir.listFiles()?.filter { it.isFile && it.extension.equals("md", ignoreCase = true) }?.forEach { md ->
                if (seen.add("$kind:${md.absolutePath}")) {
                    val content = runCatching { md.readText(Charsets.UTF_8) }.getOrDefault("")
                    val desc = content.lineSequence()
                        .firstOrNull { it.startsWith("description:", ignoreCase = true) }
                        ?.substringAfter(":")?.trim().orEmpty()
                    items.add(
                        CustomizationDocItem(
                            name = md.nameWithoutExtension,
                            scope = scope,
                            kind = kind,
                            path = md.absolutePath,
                            description = desc,
                            content = content.take(16_000),
                        )
                    )
                }
            }
        }

        addMarkdownDir(File(configDir, "rules"), "global", "rule")
        addMarkdownDir(File(cliDir, "rules"), "global", "rule")
        if (!workspaceDir.isNullOrBlank()) {
            addMarkdownDir(File(workspaceDir, ".agents/rules"), "workspace", "rule")
        }

        addMarkdownDir(File(configDir, "workflows"), "global", "workflow")
        addMarkdownDir(File(cliDir, "workflows"), "global", "workflow")
        if (!workspaceDir.isNullOrBlank()) {
            addMarkdownDir(File(workspaceDir, ".agents/workflows"), "workspace", "workflow")
        }

        scanSkills(workspaceDir).forEach { sk ->
            if (seen.add("skill:${sk.path}")) {
                val content = runCatching { File(sk.path).readText(Charsets.UTF_8) }.getOrDefault("")
                items.add(
                    CustomizationDocItem(
                        name = sk.name,
                        scope = sk.scope,
                        kind = "skill",
                        path = sk.path,
                        description = sk.description,
                        content = content.take(16_000),
                    )
                )
            }
        }

        val settingsFile = File(cliDir, "settings.json")
        if (settingsFile.exists()) {
            runCatching {
                val obj = transcriptJson.parseToJsonElement(settingsFile.readText()).asJsonObjectOrNull()
                val hooksObj = obj?.get("hooks")
                if (hooksObj != null) {
                    items.add(
                        CustomizationDocItem(
                            name = "settings.json hooks",
                            scope = "global",
                            kind = "hook",
                            path = settingsFile.absolutePath,
                            description = uiText("Aktif hook yapılandırması"),
                            content = hooksObj.toString(),
                        )
                    )
                }
            }
        }
        return items
    }

    fun listDirectory(path: String): WorkspaceTreeResponse {
        val dir = File(path)
        val entries = dir.listFiles()?.map { f ->
            WorkspaceEntry(
                name = f.name,
                path = f.absolutePath,
                isDirectory = f.isDirectory,
                size = if (f.isDirectory) 0L else f.length(),
                ignored = f.name == ".git" || f.name == "build" || f.name == "node_modules",
            )
        }?.sortedWith(compareByDescending<WorkspaceEntry> { it.isDirectory }.thenBy { it.name.lowercase() })
            .orEmpty()
        return WorkspaceTreeResponse(
            path = dir.absolutePath,
            parent = dir.parentFile?.absolutePath,
            items = entries,
        )
    }

    fun readTextFile(path: String, maxBytes: Int = 256 * 1024): FilePreviewResponse {
        val file = File(path)
        val size = file.length()
        val truncated = size > maxBytes
        val bytes = file.inputStream().use { inp ->
            val buf = ByteArray(minOf(size, maxBytes.toLong()).toInt())
            var offset = 0
            while (offset < buf.size) {
                val n = inp.read(buf, offset, buf.size - offset)
                if (n <= 0) break
                offset += n
            }
            buf.copyOf(offset)
        }
        require(0.toByte() !in bytes && (truncated || bytes.contentEquals(String(bytes, Charsets.UTF_8).toByteArray()))) {
            uiText("Bu dosya UTF-8 metni değil. Harici bir uygulamayla açın.")
        }
        return FilePreviewResponse(
            path = file.absolutePath,
            name = file.name,
            size = size,
            truncated = truncated,
            content = String(bytes, Charsets.UTF_8),
        )
    }
}
