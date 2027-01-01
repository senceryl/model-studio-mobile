package com.modelstudio.mobile.runtime

import com.modelstudio.mobile.uiText

import android.content.Context
import android.os.Environment
import android.system.Os
import com.modelstudio.mobile.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

sealed class EmbeddedRuntimeEvent {
    object StorageWarning : EmbeddedRuntimeEvent()
    data class AcpNotification(val method: String, val params: JsonObject, val turnKey: String?) : EmbeddedRuntimeEvent()
    data class PermissionRequest(val request: PermissionPromptRequest, val turnKey: String?) : EmbeddedRuntimeEvent()
    object LogLine : EmbeddedRuntimeEvent()
    data class ProcessExited(val code: Int) : EmbeddedRuntimeEvent()
}

/** Process-wide Model Studio project, filesystem and provider resources. */
class StudioRuntime(
    private val context: Context,
    private val controlServer: EmbeddedControlServer,
    private val privilegeEngine: DevicePrivilegeEngine,
    val termuxManager: EmbeddedTermuxManager,
) {
    val homeDir: File = File(context.filesDir, "home")
    val tmpDir: File = File(context.filesDir, "tmp")
    val binDir: File = File(context.filesDir, "bin")
    val projectsDir: File = File(homeDir, "projects")
    val cliDir: File = File(homeDir, ".gemini/antigravity-cli")
    val configDir: File = File(homeDir, ".gemini/config")
    val mcpConfigFile: File = File(configDir, "mcp_config.json")
    val settingsFile: File = File(cliDir, "settings.json")
    private val legacyContexts = File(cliDir, "mobile_workspace_contexts.json")
    val workspaceContextsFile = File(context.noBackupFilesDir, "studio/workspaces.json")
    val hasWorkspaceSettings get() = workspaceContextsFile.exists() || legacyContexts.exists()
    val attachmentsDir: File = File(homeDir, "attachments")
    val acpLogFile: File = File(context.filesDir, "acp.log")

    private val nativeLibDir: File = File(context.applicationInfo.nativeLibraryDir ?: File(context.filesDir, "native").absolutePath)
    private val bundledAgyBinary: File = File(nativeLibDir, "libagy.so")
    private val installedAgyRoot = File(context.filesDir, "engines/agy")
    private val agyBinary: File
        get() = com.modelstudio.mobile.studio.localAgy(installedAgyRoot) ?: bundledAgyBinary
    private val xdgOpenBinary: File = File(nativeLibDir, "libxdg_open.so")
    private val deviceCtlBinary: File = File(nativeLibDir, "libdevice_ctl.so")

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        prettyPrint = true
        encodeDefaults = true
    }

    private val _events = MutableSharedFlow<EmbeddedRuntimeEvent>(extraBufferCapacity = 256)
    val events: SharedFlow<EmbeddedRuntimeEvent> = _events.asSharedFlow()

    val agy by lazy {
        AntigravityClient(cliDir, homeDir, acpLogFile, { agyBinary }, ::prepareAntigravity, ::ensureAgentDefaults,
            ::readConfig, ::buildEnvironment, ::readWorkspaceContextStore, ::findNativeSwarmSkillPath, _events)
    }
    internal val conversations = ConversationDatabase(context)

    @Volatile
    var autoApproveAllTools: Boolean = false
        private set

    @Synchronized
    fun prepareSandbox() {
        listOf(homeDir, tmpDir, binDir, projectsDir, attachmentsDir).forEach { it.mkdirs() }
        termuxManager.ensureProotLibSymlinks()

        // Create clean symlinks pointing into installed/native binaries
        val agyLink = File(binDir, "agy")
        if (isBinaryReady()) {
            recreateSymlink(agyBinary, agyLink)
        } else {
            runCatching { if (agyLink.exists() || Os.lstat(agyLink.absolutePath) != null) agyLink.delete() }
        }
        recreateSymlink(xdgOpenBinary, File(binDir, "xdg-open"))
        recreateSymlink(xdgOpenBinary, File(binDir, "termux-open-url"))
        recreateSymlink(deviceCtlBinary, File(binDir, "device-ctl"))
        // Embedded Termux & PRoot Ubuntu shell shims backed by our isolated PRoot wrapper scripts
        val wrapper = termuxManager.writeTermuxShellWrapper()
        listOf(
            "termux-exec", "bash", "pkg", "apt", "apt-get", "dpkg", "git",
            "node", "npm", "npx", "python", "python3", "uv", "uvx",
        ).forEach { tool ->
            recreateSymlink(wrapper, File(binDir, tool))
        }
        val ubuntuWrapper = termuxManager.writeUbuntuShellWrapper()
        listOf("ubuntu-exec", "proot-ubuntu").forEach { tool ->
            recreateSymlink(ubuntuWrapper, File(binDir, tool))
        }
        writeBrowserCtlWrapper()
        writeScheduleCtlWrapper()
    }

    @Synchronized
    private fun prepareAntigravity() {
        prepareSandbox()
        cliDir.mkdirs()
        configDir.mkdirs()
        // Install built-in embedded-termux skill so agy knows it has full Termux & PRoot Ubuntu inside the app
        val termuxSkillDir = File(configDir, "skills/embedded-termux")
        termuxSkillDir.mkdirs()
        File(termuxSkillDir, "SKILL.md").writeText(
            """
            ---
            name: embedded-termux
            description: Write code, compile projects, run git, and install Termux ARM64 or standalone PRoot Ubuntu (glibc) packages directly inside the app's built-in Linux environment.
            ---

            # Embedded Termux ARM64 & Standalone PRoot Ubuntu Environment

            Your `run_command` shell automatically executes inside an isolated, app-private **Termux ARM64** environment (`/data/data/com.termux/files/usr`) or standalone top-level **PRoot Ubuntu 24.04 (glibc)** when selected by the user.
            - **Pre-installed tools:** `bash`, `git`, `curl`, `apt`, `pkg`, `dpkg`, `openssl`, `tar`, `unzip`, `grep`, `sed`, `gawk`, `coreutils`, `browser-ctl`, plus `device-ctl`.
            - **Installing Termux packages:** Run `pkg update -y && pkg install -y <package>` or `apt-get update && apt-get install -y <package>` (for example `python`, `nodejs`, `clang`, `openjdk-17`, `jq`, `ripgrep`, `make`, `cmake`).
            - **Standalone PRoot Ubuntu (`glibc`):** PRoot Ubuntu runs directly as a top-level PRoot instance (never nested inside Termux and never via `proot-distro`). To run glibc binaries, switch the active shell mode to PRoot Ubuntu (glibc) or invoke `ubuntu-exec` from outside a Termux PRoot session.
            - **Workspace files:** Both `${homeDir.absolutePath}/projects` and `/data/data/com.termux/files/home/projects` point to the exact same directory.
            - No external Termux app or Root is required for coding, running scripts, or installing packages.
            """.trimIndent() + "\n"
        )

        // Install built-in in-app-browser skill so agy knows how to inspect & control the WebView via browser-ctl
        val browserSkillDir = File(configDir, "skills/in-app-browser")
        browserSkillDir.mkdirs()
        File(browserSkillDir, "SKILL.md").writeText(
            """
            ---
            name: in-app-browser
            description: Open URLs, execute JavaScript, click/type DOM elements, inspect DOM text, capture screenshots, and read console logs inside the app's live WebView preview using browser-ctl.
            ---

            # In-App Browser Control (`browser-ctl`)

            The host Model Studio Mobile app provides `browser-ctl` in `${'$'}PATH`, connected to the live in-app WebView Preview panel:
            - `browser-ctl open <url>` — load a URL in the in-app WebView (e.g. `http://127.0.0.1:3000`)
            - `browser-ctl eval "<js>"` — evaluate JavaScript on the current page and print the result
            - `browser-ctl click "<css_selector>"` — click the first matching DOM element
            - `browser-ctl type "<css_selector>" "<text>"` — focus and type text into an input/textarea
            - `browser-ctl dom` (or `browser-ctl text`) — extract visible page text and interactive DOM elements
            - `browser-ctl screenshot [path]` — save a PNG screenshot of the live WebView viewport
            - `browser-ctl console` — read recent browser console logs (`LOG`, `WARN`, `ERROR`)
            """.trimIndent() + "\n"
        )

        // Install built-in device-control skill so agy knows how to use Root/Shizuku via device-ctl
        val skillDir = File(configDir, "skills/android-device-control")
        skillDir.mkdirs()
        val skillFile = File(skillDir, "SKILL.md")
        skillFile.writeText(
            """
            ---
            name: android-device-control
            description: Control the Android device screen, take screenshots, inspect UI trees, install APKs, and edit files across storage via Root or Shizuku ADB privileges using device-ctl.
            ---

            # Android Device Control (`device-ctl`)

            The host Model Studio Mobile app provides `device-ctl` in `${'$'}PATH`, backed by Root (`su`) or Shizuku ADB privileges:
            - `device-ctl status` — check active privilege mode (`ROOT`, `SHIZUKU`, or `SANDBOX`)
            - `device-ctl exec "<cmd>"` — execute privileged shell commands (edit `/sdcard` files, `logcat`, `pm`, `am`)
            - `device-ctl screenshot [path]` — capture screen PNG via `screencap -p`
            - `device-ctl tap <x> <y>` — tap coordinates on screen
            - `device-ctl swipe <x1> <y1> <x2> <y2> [ms]` — swipe gesture
            - `device-ctl text "<text>"` — type text
            - `device-ctl key <keycode>` — send Android keyevent (e.g. `KEYCODE_HOME`, `KEYCODE_BACK`)
            - `device-ctl ui-tree` — dump current screen UI XML via `uiautomator dump`
            - `device-ctl install <apk_path>` — install APK via `pm install -r`
            """.trimIndent() + "\n"
        )

        val scheduleSkillDir = File(configDir, "skills/android-automation")
        scheduleSkillDir.mkdirs()
        File(scheduleSkillDir, "SKILL.md").writeText(
            """
            ---
            name: android-automation
            description: List, inspect history, and directly create, update, pause, resume, or delete scheduled Model Studio automations bound to the current chat session using schedule-ctl.
            ---

            # Scheduled Automations (`schedule-ctl`)

            The host Model Studio Mobile app provides `schedule-ctl` in `${'$'}PATH`:
            - `schedule-ctl list` — list existing scheduled automations and their IDs
            - `schedule-ctl history` — inspect recent automation runs
            - `schedule-ctl create --name "<title>" --cron "<5-field>"|--in "<10m>"|--at "<ISO>" --prompt "<task>" [--provider codex|claude|agy|opencode] [--charging] [--network none|any|unmetered] [--standalone] [--preview]`
            - `schedule-ctl update <id> [--name ...] [--cron|--in|--at ...] [--prompt ...] [--charging true|false] [--network none|any|unmetered] [--preview]`
            - `schedule-ctl pause <id>` / `schedule-ctl resume <id>` / `schedule-ctl delete <id>`

            By default, `schedule-ctl create` applies immediately and binds the automation to the current chat session so scheduled runs continue in this conversation with its context. Pass `--standalone` only when an isolated background job without chat history is requested, or `--preview` to ask for UI confirmation first. Execute `schedule-ctl` directly without asking for a separate approval plan whenever the user asks to schedule/manage an automation or when you decide to schedule a follow-up check.
            """.trimIndent() + "\n"
        )

        writeOrchestratorPolicyRule()
    }

    fun findNativeSwarmSkillPath(): String? {
        val candidates = listOf(
            File(cliDir, "builtin/skills/native_swarm/SKILL.md"),
            File(configDir, "skills/native_swarm/SKILL.md"),
        )
        return candidates.firstOrNull { it.exists() && it.isFile }?.absolutePath
    }

    fun writeOrchestratorPolicyRule(
        store: WorkspaceContextStore = readWorkspaceContextStore(),
        tieredModels: TieredModelsSummary = TieredModelsSummary(),
        activeMainModelLabel: String = "",
        extraDirs: List<String> = emptyList(),
    ): File {
        // Remove legacy always-on global rule so it never consumes tokens on every local/Remote turn.
        val legacyRuleFile = File(configDir, "rules/orchestrator-policy.md")
        runCatching { if (legacyRuleFile.exists()) legacyRuleFile.delete() }

        val skillDir = File(configDir, "skills/orchestrator-policy")
        val skillFile = File(skillDir, "SKILL.md")
        if (!store.orchestratorPolicyEnabled) {
            runCatching { if (skillDir.exists()) skillDir.deleteRecursively() }
            return skillFile
        }

        runCatching {
            skillDir.mkdirs()
            skillFile.writeText(
                buildOrchestratorPolicySkillMarkdown(
                    store = store,
                    tieredModels = tieredModels,
                    activeMainModelLabel = activeMainModelLabel,
                    extraDirs = extraDirs,
                ),
                Charsets.UTF_8,
            )
        }
        return skillFile
    }

    private fun writeBrowserCtlWrapper(): File =
        writeCtlWrapper("browser-ctl", "/browser-ctl", "Usage: browser-ctl <open|eval|click|type|dom|text|screenshot|console> [args...]")

    private fun writeScheduleCtlWrapper(): File =
        writeCtlWrapper("schedule-ctl", "/schedule-ctl", "Usage: schedule-ctl <list|history|create|update|pause|resume|delete> [args...]")

    private fun writeCtlWrapper(name: String, endpoint: String, usage: String): File {
        binDir.mkdirs()
        val scriptFile = File(binDir, name)
        val termuxExecPath = File(binDir, "termux-exec").absolutePath.replace("'", "'\\''")
        val script = buildString {
            appendLine("#!/system/bin/sh")
            appendLine("if [ -z \"\$AGY_CTL_PORT\" ] || [ -z \"\$AGY_CTL_TOKEN\" ]; then")
            appendLine("  echo '$name: AGY_CTL_PORT/AGY_CTL_TOKEN is not configured' >&2")
            appendLine("  exit 1")
            appendLine("fi")
            appendLine("if [ \$# -lt 1 ]; then")
            appendLine("  echo '$usage' >&2")
            appendLine("  exit 1")
            appendLine("fi")
            appendLine("PAYLOAD=''")
            appendLine("FIRST=1")
            appendLine("for ARG in \"\$@\"; do")
            appendLine("  if [ \"\$FIRST\" -eq 1 ]; then")
            appendLine("    PAYLOAD=\"\$ARG\"")
            appendLine("    FIRST=0")
            appendLine("  else")
            appendLine("    PAYLOAD=\"\${PAYLOAD}")
            appendLine("\${ARG}\"")
            appendLine("  fi")
            appendLine("done")
            appendLine("CTL_CWD=\"\${PWD:-\$(pwd 2>/dev/null || true)}\"")
            appendLine("URL=\"http://127.0.0.1:\${AGY_CTL_PORT}$endpoint\"")
            appendLine("if command -v curl >/dev/null 2>&1; then")
            appendLine("  printf '%s' \"\$PAYLOAD\" | curl -sS --noproxy '*' --max-time 20 -X POST \\")
            appendLine("    -H \"X-Agy-Token: \${AGY_CTL_TOKEN}\" \\")
            appendLine("    -H \"X-Agy-Cwd: \${CTL_CWD}\" \\")
            appendLine("    -H 'Content-Type: text/plain; charset=utf-8' \\")
            appendLine("    --data-binary @- \"\$URL\"")
            appendLine("  exit \$?")
            appendLine("fi")
            appendLine("if [ -x '/data/data/com.termux/files/usr/bin/curl' ]; then")
            appendLine("  printf '%s' \"\$PAYLOAD\" | /data/data/com.termux/files/usr/bin/curl -sS --noproxy '*' --max-time 20 -X POST \\")
            appendLine("    -H \"X-Agy-Token: \${AGY_CTL_TOKEN}\" \\")
            appendLine("    -H \"X-Agy-Cwd: \${CTL_CWD}\" \\")
            appendLine("    -H 'Content-Type: text/plain; charset=utf-8' \\")
            appendLine("    --data-binary @- \"\$URL\"")
            appendLine("  exit \$?")
            appendLine("fi")
            appendLine("TERMUX_EXEC='$termuxExecPath'")
            appendLine("if [ -x \"\$TERMUX_EXEC\" ]; then")
            appendLine("  printf '%s' \"\$PAYLOAD\" | \"\$TERMUX_EXEC\" /data/data/com.termux/files/usr/bin/curl -sS --noproxy '*' --max-time 20 -X POST \\")
            appendLine("    -H \"X-Agy-Token: \${AGY_CTL_TOKEN}\" \\")
            appendLine("    -H \"X-Agy-Cwd: \${CTL_CWD}\" \\")
            appendLine("    -H 'Content-Type: text/plain; charset=utf-8' \\")
            appendLine("    --data-binary @- \"\$URL\"")
            appendLine("  exit \$?")
            appendLine("fi")
            appendLine("echo '$name: curl is not available in PATH' >&2")
            appendLine("exit 1")
        }
        if (runCatching { Os.lstat(scriptFile.absolutePath) }.isSuccess) {
            scriptFile.delete()
        }
        scriptFile.writeText(script, Charsets.UTF_8)
        runCatching { Os.chmod(scriptFile.absolutePath, 0x1ED) }
        return scriptFile
    }

    private fun recreateSymlink(target: File, link: File) {
        if (link.exists() || runCatching { Os.lstat(link.absolutePath) }.isSuccess) {
            link.delete()
        }
        runCatching { Os.symlink(target.absolutePath, link.absolutePath) }
    }

    fun controlEnvForProot(): Map<String, String> {
        controlServer.start()
        val env = linkedMapOf(
            "AGY_CTL_PORT" to controlServer.port.toString(),
            "AGY_CTL_TOKEN" to controlServer.token,
        )
        controlServer.proxyUrl?.let { proxy ->
            env["HTTP_PROXY"] = proxy
            env["HTTPS_PROXY"] = proxy
            env["http_proxy"] = proxy
            env["https_proxy"] = proxy
            env["NO_PROXY"] = "127.0.0.1,localhost,::1"
            env["no_proxy"] = "127.0.0.1,localhost,::1"
        }
        return env
    }

    private fun ensureAgyCaBundle(): File? {
        File(installedAgyRoot, "ca.pem").takeIf { it.isFile && it.length() > 0 }?.let { return it }
        val fallback = File(cliDir, "ca.pem")
        if (fallback.isFile && fallback.length() > 0) return fallback
        return runCatching {
            cliDir.mkdirs()
            val store = java.security.KeyStore.getInstance("AndroidCAStore").apply { load(null) }
            val encoder = java.util.Base64.getMimeEncoder(64, byteArrayOf(10))
            val tmp = File(cliDir, "ca.pem.tmp")
            tmp.bufferedWriter().use { writer ->
                store.aliases().asSequence().filter { it.startsWith("system:") }.forEach { alias ->
                    val cert = store.getCertificate(alias) ?: return@forEach
                    writer.appendLine("-----BEGIN CERTIFICATE-----")
                    writer.appendLine(encoder.encodeToString(cert.encoded))
                    writer.appendLine("-----END CERTIFICATE-----")
                }
            }
            if (tmp.length() > 0 && tmp.renameTo(fallback)) fallback else { tmp.delete(); null }
        }.getOrNull()
    }

    fun buildEnvironment(): Map<String, String> {
        controlServer.start()
        val ctxStore = readWorkspaceContextStore()
        val useUbuntu = ctxStore.activeShellRuntime == ShellRuntimeMode.PROOT_UBUNTU.id && termuxManager.isUbuntuInstalled()
        val activeShell = when {
            useUbuntu && termuxManager.ubuntuShScript.exists() -> termuxManager.ubuntuShScript.absolutePath
            File(binDir, "termux-sh").exists() -> File(binDir, "termux-sh").absolutePath
            else -> "/system/bin/sh"
        }
        val env = linkedMapOf(
            "HOME" to homeDir.absolutePath,
            "TMPDIR" to tmpDir.absolutePath,
            "PATH" to "${binDir.absolutePath}:/system/bin:/vendor/bin",
            "SHELL" to activeShell,
            "BROWSER" to File(binDir, "xdg-open").absolutePath,
            // The local ACP listener must also work without a reachable Android netd.
            // External HTTP(S) destinations are resolved by the authenticated local proxy.
            "GODEBUG" to "netdns=go",
            "AGY_CTL_PORT" to controlServer.port.toString(),
            "AGY_CTL_TOKEN" to controlServer.token,
        )
        // Go clients on devices with an APEX CA store may not find the system roots.
        ensureAgyCaBundle()?.let {
            env["SSL_CERT_FILE"] = it.absolutePath
        }
        env.putAll(termuxManager.buildEnvExtras())
        controlServer.proxyUrl?.let { proxy ->
            env["HTTP_PROXY"] = proxy
            env["HTTPS_PROXY"] = proxy
            env["http_proxy"] = proxy
            env["https_proxy"] = proxy
            env["NO_PROXY"] = "127.0.0.1,localhost,::1"
            env["no_proxy"] = "127.0.0.1,localhost,::1"
        }
        return env
    }

    fun isBinaryReady(): Boolean = agyBinary.isFile && agyBinary.canExecute()

    /** Builds a ProcessBuilder for `libagy.so <args>` with the sandboxed HOME/env (not started). */
    fun newAgyProcess(args: List<String>): ProcessBuilder {
        prepareAntigravity()
        ensureAgentDefaults()
        val pb = ProcessBuilder(listOf(agyBinary.absolutePath) + args)
        pb.directory(homeDir)
        pb.environment().putAll(buildEnvironment())
        pb.redirectErrorStream(true)
        return pb
    }

    // --- Direct Local Settings (/config) ---
    @Synchronized
    private fun ensureAgentDefaults() {
        cliDir.mkdirs()
        val existing = if (settingsFile.exists()) {
            requireNotNull(json.parseToJsonElement(settingsFile.readText()).asJsonObjectOrNull()) {
                uiText("settings.json geçersiz. Orijinal dosya korundu.")
            }
        } else JsonObject(emptyMap())
        val merged = withAgentDefaults(existing)
        if (merged != existing) writeConfigFile(settingsFile, merged)
    }

    private val appearance by lazy { context.getSharedPreferences("studio-appearance", 0) }

    /** Provider settings may be corrupt or absent. The rest of Studio remains usable. */
    fun studioConfig(): ConfigResponse = runCatching { readConfig() }.getOrElse {
        _events.tryEmit(EmbeddedRuntimeEvent.StorageWarning)
        ConfigResponse(settings = AntigravitySettings(
            colorScheme = appearance.getString("colorScheme","system") ?: "system",
            notifications = appearance.getBoolean("notifications", true)
        ))
    }

    @Synchronized
    fun readConfig(): ConfigResponse {
        val rawObj = try {
            val parsed = if (settingsFile.exists()) {
                requireNotNull(json.parseToJsonElement(settingsFile.readText()).asJsonObjectOrNull()) {
                    "settings.json root is not an object"
                }
            } else {
                JsonObject(emptyMap())
            }
            withAgentDefaults(parsed)
        } catch (e: Exception) {
            autoApproveAllTools = false
            throw IllegalStateException(uiText("settings.json geçersiz. Orijinal dosya korundu."), e)
        }

        val permsObj = rawObj["permissions"] as? JsonObject
        val settings = AntigravitySettings(
            model = rawObj["model"].asStringOrNull() ?: "",
            agentMode = savedAgyMode(rawObj["agentMode"].asStringOrNull()),
            toolPermission = rawObj["toolPermission"].asStringOrNull() ?: "request-review",
            effort = rawObj["effort"].asStringOrNull() ?: "",
            enableTerminalSandbox = rawObj["enableTerminalSandbox"].asBooleanOrNull() ?: false,
            allowNonWorkspaceAccess = rawObj["allowNonWorkspaceAccess"],
            internetAccess = rawObj["internetAccess"].asStringOrNull() ?: "allow",
            useG1Credits = rawObj["useG1Credits"].asBooleanOrNull() ?: false,
            colorScheme = appearance.getString("colorScheme", null)
                ?: rawObj["colorScheme"].asStringOrNull()?.takeIf { it in setOf("system", "dark", "light", "tokyo_night", "dracula") }
                ?: "system",
            notifications = if (appearance.contains("notifications")) appearance.getBoolean("notifications",true) else rawObj["notifications"].asBooleanOrNull() ?: true,
            trustedWorkspaces = (rawObj["trustedWorkspaces"] as? JsonArray)?.mapNotNull { it.asStringOrNull() }.orEmpty(),
            permissions = PermissionRules(
                allow = (permsObj?.get("allow") as? JsonArray)?.mapNotNull { it.asStringOrNull() }.orEmpty(),
                deny = (permsObj?.get("deny") as? JsonArray)?.mapNotNull { it.asStringOrNull() }.orEmpty(),
                ask = (permsObj?.get("ask") as? JsonArray)?.mapNotNull { it.asStringOrNull() }.orEmpty(),
            ),
        )
        autoApproveAllTools = settings.toolPermission == "always-proceed"
        return ConfigResponse(settings = settings)
    }

    @Synchronized
    fun updateConfig(patch: JsonObject): ConfigResponse {
        if ("colorScheme" in patch || "notifications" in patch) {
            val editor = appearance.edit()
            patch["colorScheme"].asStringOrNull()?.let { editor.putString("colorScheme", it) }
            patch["notifications"].asBooleanOrNull()?.let { editor.putBoolean("notifications", it) }
            check(editor.commit())
            val provider = patch - "colorScheme" - "notifications"
            return if (provider.isEmpty()) studioConfig() else updateConfig(JsonObject(provider))
        }
        cliDir.mkdirs()
        val current = if (settingsFile.exists()) {
            json.parseToJsonElement(settingsFile.readText()).asJsonObjectOrNull()?.toMutableMap()
                ?: error(uiText("settings.json geçersiz. Orijinal dosya korundu."))
        } else mutableMapOf()

        for ((k, v) in patch) {
            if (k == "permissions" && v is JsonObject) {
                val prev = (current["permissions"] as? JsonObject)?.toMutableMap() ?: mutableMapOf()
                v.forEach { (pk, pv) -> prev[pk] = pv }
                current["permissions"] = JsonObject(prev)
            } else if ((k == "model" || k == "effort") && v is JsonPrimitive && v.content.isEmpty()) {
                current.remove(k)
            } else {
                current[k] = v
            }
        }
        writeConfigFile(settingsFile, withAgentDefaults(JsonObject(current)))
        return readConfig()
    }

    fun listWorkspaces(): ProjectsResponse {
        projectsDir.mkdirs()
        val ctxStore = readWorkspaceContextStore()
        val list = linkedSetOf(projectsDir.absolutePath, homeDir.absolutePath)
        projectsDir.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") }?.forEach {
            list.add(it.absolutePath)
        }
        ctxStore.customWorkspaces.forEach { ws ->
            val f = File(ws)
            if (f.exists() && f.isDirectory) list.add(f.absolutePath)
        }
        val sdcard = Environment.getExternalStorageDirectory()
        if (sdcard != null && sdcard.exists()) {
            list.add(sdcard.absolutePath)
            val dl = File(sdcard, "Download")
            if (dl.exists()) list.add(dl.absolutePath)
        }
        return ProjectsResponse(
            homeDir = homeDir.absolutePath,
            activeWorkspace = projectsDir.absolutePath,
            projects = listOf(ProjectInfo("local-projects", uiText("Yerel Projeler"))),
            workspaces = list.toList(),
        )
    }

    fun isProtectedWorkspacePath(path: String): Boolean =
        isProtectedPath(path, homeDir.absolutePath, projectsDir.absolutePath)

    fun listProjectSummaries(): List<ProjectSummaryItem> {
        val workspaces = listWorkspaces().workspaces
        return workspaces.mapNotNull { ws ->
            val dir = File(ws)
            if (!dir.exists() || !dir.isDirectory) return@mapNotNull null
            val displayName = when (ws) {
                homeDir.absolutePath -> uiText("Ana Klasör (Home)")
                projectsDir.absolutePath -> uiText("Yerel Projeler")
                else -> dir.name.ifBlank { ws }
            }
            ProjectSummaryItem(
                path = ws,
                name = displayName,
                isProtected = isProtectedWorkspacePath(ws),
                isGitRepo = File(dir, ".git").exists(),
                fileCount = dir.listFiles()?.size ?: 0,
                lastModifiedMs = dir.lastModified(),
            )
        }
    }

    fun createProjectWithTemplate(name: String, template: String): Result<File> = runCatching {
        val clean = name.trim().replace(Regex("[^a-zA-Z0-9._-]"), "-")
        require(clean.isNotBlank() && clean != "." && clean != "..") { uiText("Geçersiz proje adı") }
        projectsDir.mkdirs()
        val dir = File(projectsDir, clean)
        // mkdir is an atomic claim. A duplicate name, sanitized alias or symlink must never
        // turn a template operation into an overwrite of an existing project.
        check(dir.mkdir()) { uiText("Bu ad zaten kullanılıyor.") }
        when (template.lowercase()) {
            "web" -> {
                File(dir, "index.html").writeText(
                    """
                    <!DOCTYPE html>
                    <html lang="${com.modelstudio.mobile.UiLanguage.current}">
                    <head>
                      <meta charset="UTF-8" />
                      <meta name="viewport" content="width=device-width, initial-scale=1.0" />
                      <title>$clean</title>
                      <link rel="stylesheet" href="style.css" />
                    </head>
                    <body>
                      <main class="card">
                        <h1>$clean</h1>
                        <p>${uiText("Model Studio web önizlemesi hazır.")}</p>
                        <button id="btn">${uiText("Tıkla")}</button>
                        <p id="out"></p>
                      </main>
                      <script src="app.js"></script>
                    </body>
                    </html>
                    """.trimIndent() + "\n",
                    Charsets.UTF_8,
                )
                File(dir, "style.css").writeText(
                    """
                    body { margin: 0; font-family: system-ui, sans-serif; background: #0f172a; color: #f8fafc; display: grid; place-items: center; min-height: 100vh; }
                    .card { background: #1e293b; padding: 24px; border-radius: 16px; max-width: 420px; width: 90%; box-shadow: 0 12px 32px rgba(0,0,0,.35); }
                    button { background: #3b82f6; color: white; border: 0; padding: 10px 18px; border-radius: 10px; font-weight: 600; cursor: pointer; }
                    """.trimIndent() + "\n",
                    Charsets.UTF_8,
                )
                File(dir, "app.js").writeText(
                    """
                    let count = 0;
                    document.getElementById('btn').addEventListener('click', () => {
                      count++;
                      document.getElementById('out').textContent = ${JsonPrimitive(uiText("Sayaç")+": ")} + count;
                    });
                    """.trimIndent() + "\n",
                    Charsets.UTF_8,
                )
            }
            "python" -> {
                File(dir, "main.py").writeText(
                    """
                    def main():
                        print("Merhaba $clean!")

                    if __name__ == "__main__":
                        main()
                    """.trimIndent() + "\n",
                    Charsets.UTF_8,
                )
                File(dir, "README.md").writeText("# $clean\n\nPython projesi.\n", Charsets.UTF_8)
            }
            "node" -> {
                File(dir, "package.json").writeText(
                    """
                    {
                      "name": "${clean.lowercase()}",
                      "version": "1.0.0",
                      "main": "index.js",
                      "scripts": {
                        "start": "node index.js"
                      }
                    }
                    """.trimIndent() + "\n",
                    Charsets.UTF_8,
                )
                File(dir, "index.js").writeText(
                    """
                    const http = require('http');
                    const port = process.env.PORT || 3000;
                    const server = http.createServer((req, res) => {
                      res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8' });
                      res.end('<h1>$clean</h1><p>Node.js sunucusu port ' + port + ' üzerinde çalışıyor.</p>');
                    });
                    server.listen(port, '127.0.0.1', () => {
                      console.log('Server running at http://127.0.0.1:' + port);
                    });
                    """.trimIndent() + "\n",
                    Charsets.UTF_8,
                )
                File(dir, "README.md").writeText("# $clean\n\nNode.js projesi.\n", Charsets.UTF_8)
            }
            else -> {
                val readme = File(dir, "README.md")
                if (!readme.exists()) {
                    readme.writeText("# $clean\n", Charsets.UTF_8)
                }
            }
        }
        dir
    }

    fun findProjectIdForWorkspace(workspacePath: String): String? {
        if (workspacePath.isBlank()) return null
        val normalized = runCatching { File(workspacePath).canonicalPath }.getOrDefault(workspacePath).trimEnd('/')
        val candidates = setOf(workspacePath.trimEnd('/'), normalized)

        val cacheFile = File(cliDir, "cache/projects.json")
        if (cacheFile.exists()) {
            runCatching {
                val root = json.parseToJsonElement(cacheFile.readText(Charsets.UTF_8))
                val obj = root.asJsonObjectOrNull() ?: return@runCatching
                val mapObj = (obj["projects"] as? JsonObject)
                    ?: (obj["workspaces"] as? JsonObject)
                    ?: obj
                mapObj.entries.forEach { (k, v) ->
                    val keyNorm = k.trimEnd('/')
                    val valObj = v as? JsonObject
                    val wsVal = valObj?.get("workspace")?.asStringOrNull()
                        ?: valObj?.get("workspace_path")?.asStringOrNull()
                        ?: valObj?.get("path")?.asStringOrNull()
                    if (keyNorm in candidates || wsVal?.trimEnd('/') in candidates) {
                        val pid = v.asStringOrNull()
                            ?: valObj?.get("project_id")?.asStringOrNull()
                            ?: valObj?.get("projectId")?.asStringOrNull()
                            ?: valObj?.get("id")?.asStringOrNull()
                            ?: valObj?.get("ID")?.asStringOrNull()
                        if (!pid.isNullOrBlank()) return pid
                    }
                }
            }
        }

        val convs = runCatching { listConversations() }.getOrDefault(emptyList())
        return convs.firstOrNull {
            it.workspacePath.trimEnd('/') in candidates && it.projectId.isNotBlank()
        }?.projectId
    }

    fun removeWorkspaceFromProjectsCache(workspacePath: String, projectId: String? = null) {
        val normalized = runCatching { File(workspacePath).canonicalPath }.getOrDefault(workspacePath).trimEnd('/')
        val candidates = setOf(workspacePath.trimEnd('/'), normalized)
        val cacheFile = File(cliDir, "cache/projects.json")
        if (cacheFile.exists()) {
            runCatching {
                val root = json.parseToJsonElement(cacheFile.readText(Charsets.UTF_8)).asJsonObjectOrNull()?.toMutableMap()
                    ?: return@runCatching
                var changed = false
                fun filterMap(map: MutableMap<String, JsonElement>): Boolean {
                    val toRemove = map.entries.filter { (k, v) ->
                        val valObj = v as? JsonObject
                        val wsVal = valObj?.get("workspace")?.asStringOrNull()
                            ?: valObj?.get("workspace_path")?.asStringOrNull()
                            ?: valObj?.get("path")?.asStringOrNull()
                        val pid = v.asStringOrNull()
                            ?: valObj?.get("project_id")?.asStringOrNull()
                            ?: valObj?.get("projectId")?.asStringOrNull()
                            ?: valObj?.get("id")?.asStringOrNull()
                        k.trimEnd('/') in candidates ||
                            wsVal?.trimEnd('/') in candidates ||
                            (!projectId.isNullOrBlank() && (k == projectId || pid == projectId))
                    }.map { it.key }
                    toRemove.forEach { map.remove(it) }
                    return toRemove.isNotEmpty()
                }
                for (nestedKey in listOf("projects", "workspaces")) {
                    val nested = (root[nestedKey] as? JsonObject)?.toMutableMap()
                    if (nested != null && filterMap(nested)) {
                        root[nestedKey] = JsonObject(nested)
                        changed = true
                    }
                }
                if (filterMap(root)) changed = true
                if (changed) {
                    cacheFile.writeText(json.encodeToString(JsonObject(root)) + "\n", Charsets.UTF_8)
                }
            }
        }
        if (!projectId.isNullOrBlank() && !projectId.contains('/') && !projectId.contains("..")) {
            val projectsStoreDir = File(cliDir, "projects")
            if (projectsStoreDir.exists() && projectsStoreDir.isDirectory) {
                projectsStoreDir.listFiles()?.forEach { f ->
                    if (f.name == projectId || f.name.startsWith("$projectId.")) {
                        runCatching { if (f.isDirectory) f.deleteRecursively() else f.delete() }
                    }
                }
            }
        }
    }

    fun deleteProjectFolder(path: String): Result<Unit> = runCatching {
        if (isProtectedWorkspacePath(path)) {
            throw IllegalArgumentException(uiText("Sistem veya kök klasör silinemez."))
        }
        val projectId = findProjectIdForWorkspace(path)
        val dir = File(path)
        if (dir.exists()) {
            val deleted = deleteTreeSafely(dir)
            if (!deleted) throw IllegalStateException(uiText("Klasör silinemedi: {0}", path))
        }
        conversations.move(path, null)
        removeWorkspaceFromProjectsCache(path, projectId)
        updateWorkspaceContextStore { cur ->
            remapWorkspaceContextStore(cur, path, null)
        }
    }

    fun renameProjectFolder(oldPath: String, newName: String): Result<String> = runCatching {
        if (isProtectedWorkspacePath(oldPath)) {
            throw IllegalArgumentException(uiText("Sistem veya kök klasör yeniden adlandırılamaz."))
        }
        val clean = newName.trim().replace(Regex("[^a-zA-Z0-9._-]"), "-")
        require(clean.isNotBlank() && clean != "." && clean != "..") { uiText("Geçersiz proje adı") }
        val oldDir = File(oldPath)
        require(oldDir.exists() && oldDir.isDirectory) { uiText("Proje klasörü bulunamadı") }
        val parent = oldDir.parentFile ?: projectsDir
        val newDir = File(parent, clean)
        require(!newDir.exists()) { uiText("Bu isimde bir klasör zaten var: {0}", clean) }
        val ok = oldDir.renameTo(newDir)
        require(ok) { uiText("Klasör yeniden adlandırılamadı") }
        try { conversations.move(oldPath, newDir.absolutePath) } catch (e: Exception) {
            check(newDir.renameTo(oldDir))
            throw e
        }
        updateWorkspaceContextStore { cur ->
            remapWorkspaceContextStore(cur, oldPath, newDir.absolutePath)
        }
        newDir.absolutePath
    }

    fun createTextFile(dirPath: String, fileName: String, content: String = ""): Result<File> = runCatching {
        val cleanName = fileName.trim()
        require(cleanName.isNotBlank() && !cleanName.contains('/') && !cleanName.contains('\\') && cleanName != "." && cleanName != "..") {
            uiText("Geçersiz dosya adı")
        }
        val dir = File(dirPath)
        require(dir.exists() && dir.isDirectory) { uiText("Klasör bulunamadı") }
        val target = File(dir, cleanName)
        require(!isProtectedWorkspacePath(target.path)) { uiText("Korunan yola yazılamaz") }
        require(!target.exists()) { uiText("Bu dosya zaten var: {0}", cleanName) }
        java.nio.file.Files.newBufferedWriter(target.toPath(), Charsets.UTF_8,
            java.nio.file.StandardOpenOption.CREATE_NEW, java.nio.file.StandardOpenOption.WRITE).use { it.write(content) }
        target
    }

    @Synchronized
    fun writeTextFile(path: String, content: String, original: String): Result<File> = runCatching {
        require(!isProtectedWorkspacePath(path)) { uiText("Korunan yola yazılamaz") }
        val target = File(path).canonicalFile
        val root = projectsDir.canonicalFile
        val project = if (target.toPath().startsWith(root.toPath()) && target != root)
            File(root, target.relativeTo(root).invariantSeparatorsPath.substringBefore('/')) else target.parentFile
        com.modelstudio.mobile.studio.ProjectFiles(requireNotNull(project)).transaction {
            saveEditedFile(target, original, content)
        }
        target
    }

    fun createFolder(dirPath: String, folderName: String): Result<File> = runCatching {
        val cleanName = folderName.trim()
        require(cleanName.isNotBlank() && !cleanName.contains('/') && !cleanName.contains('\\') && cleanName != "." && cleanName != "..") {
            uiText("Geçersiz klasör adı")
        }
        val dir = File(dirPath)
        require(dir.exists() && dir.isDirectory) { uiText("Üst klasör bulunamadı") }
        val target = File(dir, cleanName)
        require(!isProtectedWorkspacePath(target.path)) { uiText("Korunan yola yazılamaz") }
        require(!target.exists()) { uiText("Bu klasör zaten var: {0}", cleanName) }
        require(target.mkdir()) { uiText("Klasör oluşturulamadı") }
        target
    }

    fun deleteFileOrFolder(path: String): Result<Unit> = runCatching {
        require(!isProtectedWorkspacePath(path)) { uiText("Sistem veya kök klasör silinemez.") }
        val target = File(path)
        if (!target.exists()) return@runCatching
        val ok = deleteTreeSafely(target)
        require(ok) { uiText("Silinemedi: {0}", target.name) }
    }

    // --- Persistent Per-Workspace Context Store & Default Agent ---
    private val workspaceJournal = WorkspaceJournal(workspaceContextsFile, legacyContexts) {
        _events.tryEmit(EmbeddedRuntimeEvent.StorageWarning)
    }
    fun readWorkspaceContextStore() = workspaceJournal.read()
    fun updateWorkspaceContextStore(transform: (WorkspaceContextStore) -> WorkspaceContextStore) =
        workspaceJournal.update(transform)

    fun recordSessionWorkspace(sessionId: String, workspacePath: String): WorkspaceContextStore {
        if (sessionId.isBlank() || workspacePath.isBlank()) return readWorkspaceContextStore()
        return updateWorkspaceContextStore { cur ->
            cur.copy(
                workspaceLastSession = cur.workspaceLastSession + (workspacePath to sessionId),
                sessionToWorkspace = cur.sessionToWorkspace + (sessionId to workspacePath),
            )
        }
    }

    fun listConversations(): List<ConversationItem> {
        val ctxStore = readWorkspaceContextStore()
        val byId = linkedMapOf<String, ConversationItem>()
        agy.remoteSessions.forEach { item ->
            if (ctxStore.sessionToWorkspace[item.id]?.let { it == item.workspacePath } != false) byId[item.id] = item
        }
        val metaFile = File(cliDir, "cache/conversation_metadata.json")
        if (metaFile.exists()) {
            runCatching {
                val root = json.parseToJsonElement(metaFile.readText()).asJsonObjectOrNull()
                val convs = root?.get("conversations") as? JsonObject ?: return@runCatching
                convs.values.forEach { el ->
                    val obj = el as? JsonObject ?: return@forEach
                    if (obj["is_internal"].asBooleanOrNull() == true) return@forEach
                    val s = obj["summary"] as? JsonObject ?: return@forEach
                    val id = s["ID"].asStringOrNull() ?: return@forEach
                    val wsFromMeta = s["WorkspacePath"].asStringOrNull()
                        ?: s["Cwd"].asStringOrNull()
                        ?: ""
                    val rawTitle = s["Title"].asStringOrNull()?.ifBlank { null }
                        ?: s["Preview"].asStringOrNull()?.take(60)
                        ?: ""
                    val rawSummary = s["Preview"].asStringOrNull().orEmpty()
                    val cleanSummary = TranscriptCodec.sanitizeUserDisplayText(rawSummary).take(80)
                    val cleanTitle = TranscriptCodec.sanitizeConversationTitle(rawTitle, cleanSummary.ifBlank { id })
                    byId[id] = ConversationItem(
                        id = id,
                        title = cleanTitle,
                        summary = cleanSummary,
                        projectId = s["ProjectID"].asStringOrNull() ?: "",
                        workspacePath = ctxStore.sessionToWorkspace[id] ?: wsFromMeta,
                        updateTime = s["UpdatedAt"].asStringOrNull() ?: "",
                    )
                }
            }
        }

        // Also discover any conversation transcripts on disk not yet indexed in conversation_metadata.json
        // and refresh updateTime/preview when remote-control serve writes newer transcript lines.
        val brainDir = File(cliDir, "brain")
        brainDir.listFiles()?.filter { it.isDirectory }?.forEach { dir ->
            val id = dir.name
            val logFile = archive.findTranscriptFile(id) ?: return@forEach
            val isoMod = runCatching {
                java.time.Instant.ofEpochMilli(logFile.lastModified()).toString()
            }.getOrDefault("")
            val existing = byId[id]
            if (existing != null) {
                if (isoMod.isNotBlank() && isoMod > existing.updateTime) {
                    byId[id] = existing.copy(updateTime = isoMod)
                }
                return@forEach
            }
            val history = runCatching {
                logFile.useLines { parseTranscriptLines(it) }
            }.getOrDefault(emptyList())
            val firstUser = history.firstOrNull { it.role == "user" }?.text?.take(60)?.trim()
            if (!firstUser.isNullOrBlank()) {
                byId[id] = ConversationItem(
                    id = id,
                    title = firstUser,
                    summary = history.lastOrNull()?.text?.take(80)?.trim().orEmpty().ifBlank { firstUser },
                    workspacePath = ctxStore.sessionToWorkspace[id].orEmpty(),
                    updateTime = isoMod,
                )
            }
        }

        runCatching { conversations.list() }.onFailure { _events.tryEmit(EmbeddedRuntimeEvent.StorageWarning) }
            .getOrDefault(emptyList()).forEach { chat ->
                val old = byId[chat.id]
                if (old == null || old.updateTime < chat.updateTime) byId[chat.id] = chat
            }
        return byId.values.filterNot { it.id.startsWith("team-") }.map { item ->
            val customTitle = ctxStore.conversationCustomTitles[item.id]
            val cleanTitle = TranscriptCodec.sanitizeConversationTitle(
                item.title,
                TranscriptCodec.sanitizeConversationTitle(item.summary, item.id),
            )
            item.copy(
                title = customTitle?.takeIf { it.isNotBlank() } ?: cleanTitle,
                pinned = item.id in ctxStore.pinnedConversationIds,
                starred = item.id in ctxStore.starredConversationIds,
                archived = item.id in ctxStore.archivedConversationIds,
            )
        }.sortedWith(
            compareByDescending<ConversationItem> { it.pinned }
                .thenByDescending { it.updateTime }
        )
    }

    fun deleteConversation(conversationId: String): Boolean =
        deleteConversations(listOf(conversationId)) > 0

    fun deleteConversations(conversationIds: Collection<String>): Int {
        val validIds = conversationIds.asSequence()
            .map { it.trim() }
            .filter { it.isNotBlank() && it.matches(Regex("[a-zA-Z0-9_][a-zA-Z0-9_-]*")) }
            .distinct()
            .toList()
        if (validIds.isEmpty()) return 0

        // 1. Let agy CLI prune its own internal conversation store & lock/db entries when available.
        runCatching {
            if (isBinaryReady()) {
                val args = buildList {
                    add("--app_data_dir=antigravity-cli")
                    add("conversations")
                    add("clean")
                    add("--yes")
                    addAll(validIds)
                }
                val proc = newAgyProcess(args).start()
                val finished = proc.waitFor(8L, TimeUnit.SECONDS)
                if (!finished) proc.destroyForcibly()
            }
        }

        agy.forget(validIds)
        val idSet = validIds.toSet()

        // 2. Ensure brain/ directories, SQLite/protobuf conversation files, annotations, and metadata caches are fully removed.
        validIds.forEach { cid ->
            val brainConvDir = File(cliDir, "brain/$cid")
            if (brainConvDir.exists()) {
                runCatching { deleteTreeSafely(brainConvDir) }
            }
            listOf(
                File(cliDir, "conversations/$cid.pb"),
                File(cliDir, "conversations/$cid.db"),
                File(cliDir, "conversations/$cid.db-wal"),
                File(cliDir, "conversations/$cid.db-shm"),
                File(cliDir, "annotations/$cid.pbtxt"),
            ).forEach { f ->
                if (f.exists()) {
                    runCatching { f.delete() }
                }
            }
        }

        val metaFile = File(cliDir, "cache/conversation_metadata.json")
        if (metaFile.exists()) {
            runCatching {
                val root = json.parseToJsonElement(metaFile.readText(Charsets.UTF_8)).asJsonObjectOrNull()?.toMutableMap()
                    ?: return@runCatching
                val convs = (root["conversations"] as? JsonObject)?.toMutableMap()
                if (convs != null) {
                    val keysToRemove = convs.entries.filter { (k, el) ->
                        k in idSet || ((el as? JsonObject)?.get("summary") as? JsonObject)
                            ?.get("ID").asStringOrNull() in idSet
                    }.map { it.key }
                    if (keysToRemove.isNotEmpty()) {
                        keysToRemove.forEach { convs.remove(it) }
                        root["conversations"] = JsonObject(convs)
                        metaFile.writeText(json.encodeToString(JsonObject(root)) + "\n", Charsets.UTF_8)
                    }
                }
            }
        }

        val lastConvsFile = File(cliDir, "cache/last_conversations.json")
        if (lastConvsFile.exists()) {
            runCatching {
                val parsed = json.parseToJsonElement(lastConvsFile.readText(Charsets.UTF_8))
                val obj = parsed.asJsonObjectOrNull()?.toMutableMap()
                if (obj != null) {
                    val removedKeys = obj.entries.filter { (k, v) ->
                        k in idSet || v.asStringOrNull() in idSet
                    }.map { it.key }
                    if (removedKeys.isNotEmpty()) {
                        removedKeys.forEach { obj.remove(it) }
                        lastConvsFile.writeText(json.encodeToString(JsonObject(obj)) + "\n", Charsets.UTF_8)
                    }
                }
            }
        }

        updateWorkspaceContextStore { cur ->
            cur.copy(
                workspaceLastSession = cur.workspaceLastSession.filterValues { it !in idSet },
                sessionToWorkspace = cur.sessionToWorkspace - idSet,
                pinnedConversationIds = cur.pinnedConversationIds - idSet,
                starredConversationIds = cur.starredConversationIds - idSet,
                archivedConversationIds = cur.archivedConversationIds - idSet,
                conversationCustomTitles = cur.conversationCustomTitles - idSet,
            )
        }
        return validIds.size
    }

    fun renameConversation(conversationId: String, newTitle: String): WorkspaceContextStore {
        val clean = newTitle.trim()
        return updateWorkspaceContextStore { cur ->
            val updatedTitles = if (clean.isBlank()) {
                cur.conversationCustomTitles - conversationId
            } else {
                cur.conversationCustomTitles + (conversationId to clean)
            }
            cur.copy(conversationCustomTitles = updatedTitles)
        }
    }

    fun togglePinConversation(conversationId: String): WorkspaceContextStore {
        return updateWorkspaceContextStore { cur ->
            val next = if (conversationId in cur.pinnedConversationIds) {
                cur.pinnedConversationIds - conversationId
            } else {
                cur.pinnedConversationIds + conversationId
            }
            cur.copy(pinnedConversationIds = next)
        }
    }

    fun toggleStarConversation(conversationId: String): WorkspaceContextStore {
        return updateWorkspaceContextStore { cur ->
            val next = if (conversationId in cur.starredConversationIds) {
                cur.starredConversationIds - conversationId
            } else {
                cur.starredConversationIds + conversationId
            }
            cur.copy(starredConversationIds = next)
        }
    }

    fun toggleArchiveConversation(conversationId: String): WorkspaceContextStore {
        return updateWorkspaceContextStore { cur ->
            val next = if (conversationId in cur.archivedConversationIds) {
                cur.archivedConversationIds - conversationId
            } else {
                cur.archivedConversationIds + conversationId
            }
            cur.copy(archivedConversationIds = next)
        }
    }

    fun exportConversationMarkdown(
        messages: List<ChatMessage>,
        title: String,
        workspacePath: String,
    ): File {
        val targetDir = File(workspacePath).takeIf { it.exists() && it.isDirectory } ?: projectsDir.apply { mkdirs() }
        val safeTitle = title.ifBlank { "sohbet" }.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(32)
        val outFile = File(targetDir, "chat_${safeTitle}_${System.currentTimeMillis()}.md")
        val content = buildString {
            appendLine("# ${title.ifBlank { uiText("Antigravity Sohbeti") }}")
            appendLine()
            appendLine(uiText("- **Çalışma Alanı:** `{0}`", workspacePath))
            appendLine(uiText("- **Tarih:** {0}", java.time.Instant.now()))
            appendLine()
            appendLine("---")
            appendLine()
            messages.forEach { msg ->
                val roleLabel = when (msg.role) {
                    "user" -> uiText("Kullanıcı")
                    "assistant" -> uiText("Asistan")
                    else -> uiText("Sistem")
                }
                appendLine("## $roleLabel")
                val summaries = msg.steps.filter { it.kind == StepKind.THINKING && it.summary.isNotBlank() }
                if (summaries.isNotEmpty()) {
                    appendLine(uiText("### İşlem özeti"))
                    summaries.forEach { step ->
                        ActivityLog.visible(step.summary).lineSequence().forEach { appendLine("> $it") }
                    }
                    appendLine()
                }
                if (msg.tools.isNotEmpty()) {
                    msg.tools.forEach { t ->
                        appendLine(uiText("- Araç `{0}` ({1})", t.title, t.status))
                    }
                    appendLine()
                }
                if (msg.text.isNotBlank()) {
                    appendLine(msg.text.trim())
                    appendLine()
                }
            }
        }
        outFile.writeText(content, Charsets.UTF_8)
        return outFile
    }

    private val archive = TranscriptArchive(cliDir)
    fun getConversationSyncSignature(conversationId: String) = archive.getConversationSyncSignature(conversationId)
    fun getBrainDirectorySyncSignature() = archive.getBrainDirectorySyncSignature()
    fun loadConversationHistory(conversationId: String) = conversations.load(conversationId)?.messages
        ?.takeIf { it.isNotEmpty() } ?: archive.loadConversationHistory(conversationId)
    fun remoteHistory(id: String) = archive.loadConversationHistory(id)

    private val mcp = McpRepository(mcpConfigFile, json)
    fun readMcpServers() = mcp.readMcpServers()
    fun upsertMcpServer(item: McpServerItem) = mcp.upsertMcpServer(item)
    fun setMcpServerEnabled(name: String, enabled: Boolean) = mcp.setMcpServerEnabled(name, enabled)
    fun deleteMcpServer(name: String) = mcp.deleteMcpServer(name)
    fun importMcpConfigJson(rawJson: String) = mcp.importMcpConfigJson(rawJson)
    private fun writeConfigFile(file: File, obj: JsonObject) = durableConfig(file, json.encodeToString(obj) + "\n")

    private val index by lazy { WorkspaceIndex(configDir, cliDir) }
    fun scanSkills(workspaceDir: String?) = index.scanSkills(workspaceDir)
    fun buildCommandCatalog(skills: List<SkillItem>, workspaceDir: String? = null) =
        index.buildCommandCatalog(skills, workspaceDir)
    fun listArtifactsForSession(sessionId: String?, workspaceDir: String) =
        index.listArtifactsForSession(sessionId, workspaceDir)
    fun searchCodeInDirectories(dirs: List<String>, query: String, maxResults: Int = 150) =
        index.searchCodeInDirectories(dirs, query, maxResults)
    fun listCustomizationDocs(workspaceDir: String?) = index.listCustomizationDocs(workspaceDir)
    fun listDirectory(path: String) = index.listDirectory(path)
    fun readTextFile(path: String, maxBytes: Int = 256 * 1024) = index.readTextFile(path, maxBytes)

    private fun hasGitDirectory(workspacePath: String): Boolean {
        var cur: File? = File(workspacePath)
        var depth = 0
        while (cur != null && depth < 8) {
            if (File(cur, ".git").exists()) return true
            if (cur.absolutePath == homeDir.absolutePath || cur.parentFile == null) break
            cur = cur.parentFile
            depth++
        }
        return false
    }

    suspend fun getGitDiffIfAvailable(workspacePath: String): GitDiffResponse {
        // Fast path: skip spawning proot/shell entirely if no .git exists in this workspace tree
        if (!hasGitDirectory(workspacePath)) {
            return GitDiffResponse(isGitRepo = false)
        }
        val sep1 = "__AGY_GIT_STATUS__"
        val sep2 = "__AGY_GIT_DIFF__"
        val combinedCmd =
            "b=\$(git rev-parse --abbrev-ref HEAD 2>/dev/null) || exit 1; " +
                "printf '%s\\n$sep1\\n' \"\$b\"; " +
                "git status --porcelain=v1 2>/dev/null; " +
                "printf '\\n$sep2\\n'; " +
                "git diff --no-ext-diff --no-color --unified=3 2>/dev/null"
        val (code, out) = if (termuxManager.isReady()) {
            val r = termuxManager.runBashCommand(combinedCmd, cwd = workspacePath, timeoutSec = 20)
            r.exitCode to r.output
        } else {
            val quotedPath = "'" + workspacePath.replace("'", "'\\''") + "'"
            val r = privilegeEngine.execPrivileged("cd $quotedPath || exit 1; $combinedCmd")
            r.exitCode to r.output
        }
        if (code != 0 || !out.contains(sep1)) {
            return GitDiffResponse(isGitRepo = false)
        }
        val branch = out.substringBefore(sep1).trim()
        val afterStatus = out.substringAfter(sep1)
        val statusOut = afterStatus.substringBefore(sep2)
        val diffOut = afterStatus.substringAfter(sep2, "").trimStart('\n')
        val files = statusOut.lines().filter { it.length >= 4 }.map {
            GitChangedFile(status = it.substring(0, 2).trim(), path = it.substring(3).trim())
        }
        return GitDiffResponse(
            isGitRepo = true,
            branch = branch,
            files = files,
            diff = diffOut,
        )
    }

    companion object {
        private val transcriptJson = Json { ignoreUnknownKeys = true; isLenient = true }

        fun parseMcpConfigJson(rawJson: String): List<McpServerItem> {
            val root = runCatching { transcriptJson.parseToJsonElement(rawJson).asJsonObjectOrNull() }.getOrNull()
                ?: return emptyList()
            val servers = (root["mcpServers"] as? JsonObject) ?: return emptyList()
            return servers.entries.mapNotNull { (name, el) ->
                val obj = el as? JsonObject ?: return@mapNotNull null
                val url = obj["url"].asStringOrNull() ?: obj["serverUrl"].asStringOrNull() ?: ""
                val command = obj["command"].asStringOrNull() ?: ""
                val args = (obj["args"] as? JsonArray)?.mapNotNull { it.asStringOrNull() }.orEmpty()
                val env = (obj["env"] as? JsonObject)?.mapNotNull { (k, v) ->
                    v.asStringOrNull()?.let { k to it }
                }?.toMap().orEmpty()
                val headers = (obj["headers"] as? JsonObject)?.mapNotNull { (k, v) ->
                    v.asStringOrNull()?.let { k to it }
                }?.toMap().orEmpty()
                val disabled = obj["disabled"].asBooleanOrNull() ?: false
                val transport = if (url.isNotBlank()) "http" else "stdio"
                val summary = if (transport == "http") {
                    "HTTP • $url"
                } else {
                    val cmdLine = (listOf(command) + args).filter { it.isNotBlank() }.joinToString(" ")
                    "Stdio • $cmdLine"
                }
                McpServerItem(
                    name = name,
                    status = if (disabled) uiText("Devre dışı ({0})", summary) else summary,
                    enabled = !disabled,
                    transport = transport,
                    url = url,
                    command = command,
                    args = args,
                    env = env,
                    headers = headers,
                )
            }.sortedBy { it.name.lowercase() }
        }

        fun supportsAdditionalDirectories(init: JsonElement): Boolean {
            val agent = (init as? JsonObject)?.get("agentCapabilities") as? JsonObject ?: return false
            val session = (agent["sessionCapabilities"] ?: agent["session_capabilities"]) as? JsonObject ?: return false
            return (session["additionalDirectories"] ?: session["additional_directories"]) is JsonObject
        }

        fun buildSessionParams(cwd: String, sessionId: String?, dirs: List<String>): JsonObject = buildJsonObject {
            if (sessionId != null) put("sessionId", sessionId)
            put("cwd", cwd)
            putJsonArray("mcpServers") {}
            if (dirs.isNotEmpty()) putJsonArray("additionalDirectories") {
                dirs.forEach { add(JsonPrimitive(it)) }
            }
        }

        fun saveEditedFile(target: File, original: String, content: String) {
            val bytes = original.toByteArray()
            require(target.isFile && target.length() == bytes.size.toLong() && target.readBytes().contentEquals(bytes)) {
                uiText("Dosya başka bir işlem tarafından değiştirildi. Taslağınızı kopyalayıp dosyayı yeniden açın.")
            }
            val temp = File.createTempFile(".edit-", ".tmp", target.parentFile)
            try {
                temp.outputStream().use { out ->
                    out.write(content.toByteArray())
                    out.fd.sync()
                }
                val permissions = java.nio.file.Files.getFileAttributeView(target.toPath(), java.nio.file.attribute.PosixFileAttributeView::class.java)
                if (permissions != null) java.nio.file.Files.setPosixFilePermissions(temp.toPath(), permissions.readAttributes().permissions())
                require(target.isFile && target.length() == bytes.size.toLong() && target.readBytes().contentEquals(bytes)) {
                    uiText("Dosya başka bir işlem tarafından değiştirildi. Taslağınızı kopyalayıp dosyayı yeniden açın.")
                }
                java.nio.file.Files.move(temp.toPath(), target.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            } finally {
                temp.delete()
            }
        }

        fun validateMcpImport(root: JsonObject): JsonObject {
            val incoming = (root["mcpServers"] ?: root) as? JsonObject
            require(!incoming.isNullOrEmpty()) { uiText("MCP sunucu listesi boş veya geçersiz.") }
            val checked = linkedMapOf<String, JsonElement>()
            for ((key, value) in incoming) {
                val name = key.trim()
                require(name.isNotEmpty() && name !in checked && value is JsonObject) { uiText("Geçersiz MCP adı veya tanımı: {0}", key) }
                val fields = listOf("command", "url", "serverUrl").filter { it in value }
                val field = fields.singleOrNull()
                val endpoint = field?.let { value[it] as? JsonPrimitive }
                require(endpoint != null && endpoint.isString && endpoint.content.isNotBlank()) { uiText("{0} için tek bir komut veya URL girin.", name) }
                if (field != "command") {
                    val uri = runCatching { java.net.URI(endpoint.content) }.getOrNull()
                    require(uri?.scheme?.lowercase() in setOf("http", "https") && !uri?.host.isNullOrBlank()) { uiText("{0} için HTTP(S) adresi geçersiz.", name) }
                }
                fun validString(el: JsonElement) = el is JsonPrimitive && el.isString
                value["args"]?.let { require(it is JsonArray && it.all(::validString)) { uiText("{0} için args metin dizisi olmalı.", name) } }
                for (k in listOf("env", "headers")) value[k]?.let {
                    require(it is JsonObject && it.values.all(::validString)) { uiText("{0} için {1} metin değerleri içermeli.", name, k) }
                }
                checked[name] = value
            }
            return JsonObject(checked)
        }

        fun mergeMcpServer(previous: JsonObject, item: McpServerItem): JsonObject {
            val extra = previous - setOf("command", "args", "url", "serverUrl", "env", "headers", "disabled")
            val next = buildMcpServerJson(item).toMutableMap()
            if ("serverUrl" in previous && "url" in next) next["serverUrl"] = next.remove("url") ?: JsonNull
            return JsonObject(extra + next)
        }

        fun buildMcpServerJson(item: McpServerItem): JsonObject = buildJsonObject {
            val isHttp = item.transport.equals("http", ignoreCase = true) || item.url.isNotBlank()
            if (isHttp) {
                put("url", item.url.trim())
                if (item.headers.isNotEmpty()) {
                    putJsonObject("headers") {
                        item.headers.forEach { (k, v) -> if (k.isNotBlank()) put(k.trim(), v) }
                    }
                }
            } else {
                put("command", item.command.trim())
                if (item.args.isNotEmpty()) {
                    putJsonArray("args") {
                        item.args.forEach { add(JsonPrimitive(it)) }
                    }
                }
                if (item.env.isNotEmpty()) {
                    putJsonObject("env") {
                        item.env.forEach { (k, v) -> if (k.isNotBlank()) put(k.trim(), v) }
                    }
                }
            }
            if (!item.enabled) {
                put("disabled", true)
            }
        }

        val MOBILE_UNSUPPORTED_SKILLS = setOf(
            "chrome-devtools",
            "a11y-debugging",
            "cookie-debugging",
            "debug-optimize-lcp",
            "memory-leak-debugging",
            "troubleshooting",
            "swarm_monitor",
            "swarm_pane",
            "ui-plugin-navigation",
            "mcp-app-development",
            "android-device-hub",
            "compose-preview",
        )

        fun buildOrchestratorPolicyMarkdown(
            store: WorkspaceContextStore,
            tieredModels: TieredModelsSummary = TieredModelsSummary(),
            activeMainModelLabel: String = "",
            extraDirs: List<String> = emptyList(),
        ): String = PromptPolicy.buildOrchestratorPolicyMarkdown(store, tieredModels, activeMainModelLabel, extraDirs)

        fun buildOrchestratorPolicySkillMarkdown(
            store: WorkspaceContextStore,
            tieredModels: TieredModelsSummary = TieredModelsSummary(),
            activeMainModelLabel: String = "",
            extraDirs: List<String> = emptyList(),
        ): String = PromptPolicy.buildOrchestratorPolicySkillMarkdown(store, tieredModels, activeMainModelLabel, extraDirs)

        fun enrichPromptForSwarmAndPolicy(
            rawPrompt: String,
            store: WorkspaceContextStore,
            @Suppress("UNUSED_PARAMETER")
            nativeSwarmSkillPath: String?,
        ): String = PromptPolicy.enrichPromptForSwarmAndPolicy(rawPrompt, store, nativeSwarmSkillPath)

        fun enrichPromptForMobileSkills(
            rawPrompt: String,
            store: WorkspaceContextStore,
            nativeSwarmSkillPath: String?,
            sessionBrainDir: String? = null,
        ): String = PromptPolicy.enrichPromptForMobileSkills(rawPrompt, store, nativeSwarmSkillPath, sessionBrainDir)

        // Files.walkFileTree does not follow symbolic links unless explicitly requested.
        fun deleteTreeSafely(file: File): Boolean {
            java.nio.file.Files.walkFileTree(file.toPath(), object : java.nio.file.SimpleFileVisitor<java.nio.file.Path>() {
                override fun visitFile(path: java.nio.file.Path, attrs: java.nio.file.attribute.BasicFileAttributes): java.nio.file.FileVisitResult {
                    java.nio.file.Files.delete(path)
                    return java.nio.file.FileVisitResult.CONTINUE
                }
                override fun postVisitDirectory(path: java.nio.file.Path, exc: java.io.IOException?): java.nio.file.FileVisitResult {
                    if (exc != null) throw exc
                    java.nio.file.Files.delete(path)
                    return java.nio.file.FileVisitResult.CONTINUE
                }
            })
            return true
        }

        fun isProtectedPath(path: String, homePath: String, projectsPath: String): Boolean {
            if (path.isBlank()) return true
            val norm = runCatching { File(path).canonicalPath }.getOrElse { path.trimEnd('/', '\\') }
            val normHome = runCatching { File(homePath).canonicalPath }.getOrElse { homePath.trimEnd('/', '\\') }
            val normProj = runCatching { File(projectsPath).canonicalPath }.getOrElse { projectsPath.trimEnd('/', '\\') }
            val config = File(normHome, ".gemini").path
            if (norm == config || norm.startsWith(config + File.separator)) return true
            val protectedExact = setOf(
                "/",
                "/sdcard",
                "/storage",
                "/storage/emulated",
                "/storage/emulated/0",
                "/storage/emulated/0/Download",
                "/sdcard/Download",
                "/data",
                "/system",
                normHome,
                normProj,
            )
            if (norm in protectedExact) return true
            // Only allow deleting folders/files inside projectsDir or homeDir (excluding home/projects roots themselves)
            val insideProjects = norm.startsWith("$normProj${File.separator}") || norm.startsWith("$normProj/")
            val insideHome = norm.startsWith("$normHome${File.separator}") || norm.startsWith("$normHome/")
            return !(insideProjects || insideHome)
        }

        fun remapWorkspaceContextStore(
            store: WorkspaceContextStore,
            oldPath: String,
            newPath: String?,
        ): WorkspaceContextStore {
            fun remap(path: String): String? = when {
                path == oldPath -> newPath
                path.startsWith("$oldPath/") -> newPath?.plus(path.removePrefix(oldPath))
                else -> path
            }
            return store.copy(
                workspaceLastSession = store.workspaceLastSession.mapNotNull { (path,id) ->
                    remap(path)?.let { it to id }
                }.toMap(),
                sessionToWorkspace = store.sessionToWorkspace.mapNotNull { (id,path) ->
                    remap(path)?.let { id to it }
                }.toMap(),
                defaultWorkspace = remap(store.defaultWorkspace).orEmpty(),
                customWorkspaces = store.customWorkspaces.mapNotNull(::remap).distinct(),
                pinnedWorkspaces = store.pinnedWorkspaces.mapNotNull(::remap).distinct(),
                extraWorkspaceDirs = store.extraWorkspaceDirs.mapNotNull { (root, dirs) ->
                    remap(root)?.let { it to dirs.mapNotNull(::remap).distinct() }
                }.toMap(),
            )
        }

        fun sanitizeUserDisplayText(raw: String) = TranscriptCodec.sanitizeUserDisplayText(raw)
        fun extractUserRequestText(raw: String) = TranscriptCodec.extractUserRequestText(raw)
        fun parseTranscriptLines(lines: Sequence<String>) = TranscriptCodec.parseTranscriptLines(lines)

        fun parseModelsCliOutput(stdout: String): List<ModelQuotaItem> {
            val regex = Regex("^([a-z0-9][a-z0-9._-]+)\\s{2,}(.+)$")
            return stdout.lines().mapNotNull { line ->
                val clean = line.replace("\r", "").trim()
                if (clean.isEmpty() || clean.startsWith("ERROR:") || clean.contains("Fetching available models")) {
                    return@mapNotNull null
                }
                val match = regex.find(clean) ?: return@mapNotNull null
                ModelQuotaItem(
                    id = match.groupValues[1].trim(),
                    label = match.groupValues[2].trim(),
                )
            }
        }

        val BUILTIN_SLASH_COMMANDS = listOf(
            // Sağlayıcı & Model
            SlashCommandItem("/opencode", "Sağlayıcı", "OpenCode", "switch_provider", false),
            SlashCommandItem("/codex", "Sağlayıcı", "Aktif sağlayıcıyı OpenAI Codex'e geçir", "switch_provider", false),
            SlashCommandItem("/claude", "Sağlayıcı", "Aktif sağlayıcıyı Anthropic Claude'a geçir", "switch_provider", false),
            SlashCommandItem("/agy", "Sağlayıcı", "Aktif sağlayıcıyı Google Antigravity'ye geçir", "switch_provider", false),
            SlashCommandItem("/team", "Sağlayıcı", "Çoklu ajan Ortak Ekip moduna geç veya ekip ayarlarını aç", "switch_provider", false),
            SlashCommandItem("/opencode-cli", "Sağlayıcı", "OpenCode CLI terminalini aç", "open_provider_cli", false),
            SlashCommandItem("/cli", "Sağlayıcı", "Aktif sağlayıcının doğrudan etkileşimli CLI terminalini aç", "open_provider_cli", false),
            SlashCommandItem("/accounts", "Sağlayıcı", "Codex, Claude ve Antigravity bağlantı ve hesaplarını yönet", "open_quota", false),
            SlashCommandItem("/model", "Model", "Aktif modeli seç veya tek seferlik çalıştır (/model <ad> [soru])", "open_models", true),
            SlashCommandItem("/effort", "Model", "Akıl yürütme eforunu ayarla (low/medium/high/xhigh/max)", "set_effort", true),
            SlashCommandItem("/mode", "Model", "Ajan veya sandbox modunu değiştir", "set_mode", true),
            // Akış
            SlashCommandItem("/plan", "Akış", "Kodlamadan önce adım adım uygulama planı oluştur", "send_prompt", true),
            SlashCommandItem("/fast", "Akış", "Ön planlama yapmadan doğrudan hızlı uygula", "send_prompt", true),
            SlashCommandItem("/goal", "Akış", "Hedef tamamen doğrulanana kadar kesintisiz çalış", "send_prompt", true),
            SlashCommandItem("/boost", "Akış", "Derin düşünme ve çok yönlü doğrulama modu", "send_prompt", true),
            SlashCommandItem("/grill-me", "Akış", "Tasarım kararlarını netleştirmek için tek tek soru-cevap", "send_prompt", true),
            SlashCommandItem("/teamwork", "Akış", "Çoklu alt ajan ekibiyle paralel çalış", "send_prompt", true),
            SlashCommandItem("/office", "Akış", "Ajan görevlerini ve ortak panoyu aç", "open_office", false),
            SlashCommandItem("/in-app-browser", "Akış", "Uygulama içi yan ekran WebView tarayıcısını aç (/in-app-browser [url])", "open_preview", true),
            SlashCommandItem("/browser", "Akış", "Uygulama içi WebView önizlemesini veya URL'yi aç", "open_preview", true),
            SlashCommandItem("/learn", "Akış", "Öğrenilen kuralları ve çözümü kalıcı hale getir", "send_prompt", true),
            // Konuşma
            SlashCommandItem("/new", "Konuşma", "Bu çalışma alanında yeni sohbet başlat", "new_session", false),
            SlashCommandItem("/clear", "Konuşma", "Mevcut sohbeti temizleyip yeni oturum aç", "new_session", false),
            SlashCommandItem("/fork", "Konuşma", "Mevcut sohbeti yeni paralel bir oturuma dallandır (/branch)", "fork_session", true),
            SlashCommandItem("/rewind", "Konuşma", "Sohbeti önceki bir mesaja geri sar (/undo)", "open_rewind", false),
            SlashCommandItem("/resume", "Konuşma", "Önceki sohbetleri ve proje bağlamlarını aç (/switch)", "open_history", false),
            SlashCommandItem("/history", "Konuşma", "Sohbet geçmişi ve proje menüsünü aç", "open_history", false),
            SlashCommandItem("/rename", "Konuşma", "Aktif sohbeti yeniden adlandır (/rename <başlık>)", "rename_session", true),
            SlashCommandItem("/delete", "Konuşma", "Aktif sohbeti kalıcı olarak sil", "delete_session", false),
            SlashCommandItem("/compact", "Konuşma", "Bağlam penceresini özetleyerek yer aç", "send_prompt", true),
            SlashCommandItem("/context", "Konuşma", "Aktif bağlam, token ve çalışma alanı durumunu göster", "show_status", false),
            SlashCommandItem("/btw", "Konuşma", "Ana sohbeti bölmeden izole yan soru penceresi aç", "open_btw", true),
            SlashCommandItem("/voice", "Konuşma", "Mikrofonla sesli dikte başlat (/record)", "start_voice", false),
            SlashCommandItem("/export", "Konuşma", "Sohbeti Markdown (.md) olarak çalışma alanına aktar", "export_chat", false),
            SlashCommandItem("/copy", "Konuşma", "Son yanıtı, n. yanıtı veya /btw cevabını kopyala (/copy [n|btw])", "copy_last_reply", true),
            // Kod & Web
            SlashCommandItem("/projects", "Kod & Web", "Projeler yönetim sekmesini aç", "open_workspace_projects", false),
            SlashCommandItem("/files", "Kod & Web", "Proje dosya gezgini ve düzenleyicisini aç", "open_workspace_files", false),
            SlashCommandItem("/add-dir", "Kod & Web", "Aktif sohbete ek çalışma alanı klasörü bağla", "open_add_dir", true),
            SlashCommandItem("/artifact", "Kod & Web", "Plan, rapor ve görsel artifact'ları incele ve onayla", "open_artifacts", false),
            SlashCommandItem("/diff", "Kod & Web", "Git değişiklikleri ve diff görünümünü aç", "open_workspace_diff", false),
            SlashCommandItem("/git", "Kod & Web", "Git durumunu aç veya komut çalıştır (/git status)", "open_workspace_diff", true),
            SlashCommandItem("/preview", "Kod & Web", "Canlı WebView önizlemesini aç (/preview 5173)", "open_preview", true),
            SlashCommandItem("/review", "Kod & Web", "Değişiklikler için kapsamlı kod incelemesi iste", "send_prompt", false),
            SlashCommandItem("/codesearch", "Kod & Web", "Çalışma alanında anlık kod ve metin araması aç (/cs)", "open_codesearch", true),
            // Ortam
            SlashCommandItem("/tasks", "Ortam", "Arka plan görevleri, alt ajanlar, kuyruk ve portları izle", "open_tasks", false),
            SlashCommandItem("/schedule", "Ortam", "Tek seferlik veya tekrarlı görev planla", "open_automations", false),
            SlashCommandItem("/handoff", "Ortam", "Telefon ↔ PC/VPS oturum devri paketini dışa/içe aktar", "open_handoff", false),
            SlashCommandItem("/checkpoint", "Kod & Web", "Ajan değişikliği öncesi Git kontrol noktası oluştur", "git_checkpoint", false),
            SlashCommandItem("/termux", "Ortam", "Gömülü Termux terminalini aç veya komut çalıştır", "open_device", true),
            SlashCommandItem("/proot", "Ortam", "PRoot Ubuntu (glibc) ortam yönetimi ve kabuk seçici", "open_device", false),
            SlashCommandItem("/wakelock", "Ortam", "Arka plan WakeLock (CPU uyanık tutma) kilidini aç/kapat", "toggle_wakelock", false),
            SlashCommandItem("/remote-control", "Ortam", "Resmî uzaktan kontrol paneli (start, stop, status)", "official_remote", true),
            SlashCommandItem("/status", "Ortam", "Motor, model, kota, kabuk ve izin özetini göster", "show_status", false),
            SlashCommandItem("/doctor", "Ortam", "Ağ/DNS, Termux, PRoot ve arka plan izinlerini tanıla", "run_doctor", false),
            // Kota
            SlashCommandItem("/usage", "Kota", "5 saatlik ve haftalık kota durumunu görüntüle", "open_quota", false),
            SlashCommandItem("/quota", "Kota", "Model limitleri ve grup kotalarını aç", "open_quota", false),
            SlashCommandItem("/credits", "Kota", "Google One AI kredi ve yedek sıfırlamaları", "open_quota", false),
            // Özelleştirme
            SlashCommandItem("/config", "Özelleştirme", "Tüm CLI ve ajan ayarlarını görsel panelde düzenle", "open_config", false),
            SlashCommandItem("/settings", "Özelleştirme", "/config ayarlar panelinin kısayolu", "open_config", false),
            SlashCommandItem("/mcp", "Özelleştirme", "MCP sunucuları ve entegrasyonları yönet", "open_config", false),
            SlashCommandItem("/skills", "Özelleştirme", "Yüklü skill'leri incele veya yenile (/skills reload)", "open_customizations", true),
            SlashCommandItem("/agents", "Özelleştirme", "Varsayılan ajan ve model ayarlarını aç", "open_models", false),
            SlashCommandItem("/plugins", "Özelleştirme", "Yüklü eklenti ve özelleştirmeleri görüntüle (/plugin)", "open_config", true),
            SlashCommandItem("/hooks", "Özelleştirme", "Çalışma alanı hook kurallarını incele", "open_customizations", false),
            SlashCommandItem("/rules", "Özelleştirme", "Proje ve genel ajan kurallarını incele", "open_customizations", false),
            SlashCommandItem("/workflows", "Özelleştirme", "Tanımlı iş akışlarını (workflows) görüntüle ve çalıştır", "open_customizations", false),
            SlashCommandItem("/agy-customizations", "Özelleştirme", "Mobil uyumlu kural, skill ve workflow oluşturma rehberi", "send_prompt", true),
            // Güvenlik
            SlashCommandItem("/permissions", "Güvenlik", "Araç izin politikası ve komut kuralları", "open_config", false),
            // Hesap & Yardım
            SlashCommandItem("/help", "Hesap", "Tüm slash komutlarını ve açıklamalarını aç", "show_help", false),
            SlashCommandItem("/changelog", "Hesap", "Uygulama sürüm notlarını görüntüle", "open_changelog", false),
            SlashCommandItem("/antigravity-guide", "Hesap", "Antigravity kullanım ve ayar rehberi", "send_prompt", true),
            SlashCommandItem("/login", "Hesap", "Google OAuth tarayıcı girişini başlat", "open_login", false),
            SlashCommandItem("/logout", "Hesap", "Google hesabından çıkış yap", "logout", false),
        )
    }
}
