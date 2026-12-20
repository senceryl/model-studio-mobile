package com.antigravity.mobile.runtime

import com.antigravity.mobile.uiText

import android.content.Context
import android.os.Environment
import android.system.Os
import com.antigravity.mobile.data.*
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
import java.util.concurrent.atomic.AtomicInteger

sealed class EmbeddedRuntimeEvent {
    data class AcpNotification(val method: String, val params: JsonObject) : EmbeddedRuntimeEvent()
    data class PermissionRequest(val request: PermissionPromptRequest) : EmbeddedRuntimeEvent()
    data class LogLine(val line: String) : EmbeddedRuntimeEvent()
    data class ProcessExited(val code: Int) : EmbeddedRuntimeEvent()
}

/**
 * 100% Standalone Embedded Antigravity Runtime with Built-in Termux ARM64 (`libproot.so`).
 * Spawns bundled nativeLibraryDir/libagy.so directly inside the Android app and routes shell
 * execution through our embedded Termux bootstrap (`pkg`, `apt`, `git`, `bash`, etc.).
 */
class EmbeddedAgyRuntime(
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
    val workspaceContextsFile: File = File(cliDir, "mobile_workspace_contexts.json")
    val attachmentsDir: File = File(homeDir, "attachments")
    val acpLogFile: File = File(context.filesDir, "acp.log")

    private val nativeLibDir: File = File(context.applicationInfo.nativeLibraryDir)
    private val bundledAgyBinary: File = File(nativeLibDir, "libagy.so")
    private val installedAgyBinary: File = File(context.filesDir, "engines/agy/bin/agy")
    private val agyBinary: File
        get() = installedAgyBinary.takeIf { it.isFile && it.canExecute() } ?: bundledAgyBinary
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

    @Volatile private var acpProcess: Process? = null
    private var stdinWriter: BufferedWriter? = null
    private val nextRpcId = AtomicInteger(1)
    private val pendingRpcs = ConcurrentHashMap<Int, CompletableDeferred<JsonElement>>()
    internal val sessionPermissions = SessionPermissions()
    private val pendingPermissions = ConcurrentHashMap<String, JsonPrimitive>()
    @Volatile private var additionalDirectoriesSupported = false
    private val liveSessions = ConcurrentHashMap.newKeySet<String>()
    fun hasSession(id: String) = isInitialized && id in liveSessions
    fun permissionPending(id: String) = pendingPermissions.containsKey(id)
    private val acpStartMutex = Mutex()
    private var readerJob: Job? = null

    @Volatile
    private var stoppingIntentionally: Boolean = false

    @Volatile
    var isInitialized: Boolean = false
        private set

    @Volatile
    var autoApproveAllTools: Boolean = false
        private set

    fun prepareSandbox() {
        listOf(homeDir, tmpDir, binDir, projectsDir, cliDir, configDir, attachmentsDir).forEach { it.mkdirs() }
        termuxManager.ensureProotLibSymlinks()

        // Create clean symlinks pointing into installed/native binaries
        val agyLink = File(binDir, "agy")
        if (isBinaryReady()) {
            recreateSymlink(agyBinary, agyLink)
        } else {
            runCatching { if (agyLink.exists() || Os.lstat(agyLink.absolutePath) != null) agyLink.delete() }
        }
        recreateSymlink(xdgOpenBinary, File(binDir, "xdg-open"))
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

            The host Antigravity IDE Mobile app provides `browser-ctl` in `${'$'}PATH`, connected to the live in-app WebView Preview panel:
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

            The host Antigravity IDE Mobile app provides `device-ctl` in `${'$'}PATH`, backed by Root (`su`) or Shizuku ADB privileges:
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

    private fun writeBrowserCtlWrapper(): File {
        binDir.mkdirs()
        val scriptFile = File(binDir, "browser-ctl")
        val termuxExecPath = File(binDir, "termux-exec").absolutePath.replace("'", "'\\''")
        val script = buildString {
            appendLine("#!/system/bin/sh")
            appendLine("if [ -z \"\$AGY_CTL_PORT\" ] || [ -z \"\$AGY_CTL_TOKEN\" ]; then")
            appendLine("  echo 'browser-ctl: AGY_CTL_PORT/AGY_CTL_TOKEN is not configured' >&2")
            appendLine("  exit 1")
            appendLine("fi")
            appendLine("if [ \$# -lt 1 ]; then")
            appendLine("  echo 'Usage: browser-ctl <open|eval|click|type|dom|text|screenshot|console> [args...]' >&2")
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
            appendLine("URL=\"http://127.0.0.1:\${AGY_CTL_PORT}/browser-ctl\"")
            appendLine("if command -v curl >/dev/null 2>&1; then")
            appendLine("  printf '%s' \"\$PAYLOAD\" | curl -sS --noproxy '*' --max-time 20 -X POST \\")
            appendLine("    -H \"X-Agy-Token: \${AGY_CTL_TOKEN}\" \\")
            appendLine("    -H 'Content-Type: text/plain; charset=utf-8' \\")
            appendLine("    --data-binary @- \"\$URL\"")
            appendLine("  exit \$?")
            appendLine("fi")
            appendLine("if [ -x '/data/data/com.termux/files/usr/bin/curl' ]; then")
            appendLine("  printf '%s' \"\$PAYLOAD\" | /data/data/com.termux/files/usr/bin/curl -sS --noproxy '*' --max-time 20 -X POST \\")
            appendLine("    -H \"X-Agy-Token: \${AGY_CTL_TOKEN}\" \\")
            appendLine("    -H 'Content-Type: text/plain; charset=utf-8' \\")
            appendLine("    --data-binary @- \"\$URL\"")
            appendLine("  exit \$?")
            appendLine("fi")
            appendLine("TERMUX_EXEC='$termuxExecPath'")
            appendLine("if [ -x \"\$TERMUX_EXEC\" ]; then")
            appendLine("  printf '%s' \"\$PAYLOAD\" | \"\$TERMUX_EXEC\" /data/data/com.termux/files/usr/bin/curl -sS --noproxy '*' --max-time 20 -X POST \\")
            appendLine("    -H \"X-Agy-Token: \${AGY_CTL_TOKEN}\" \\")
            appendLine("    -H 'Content-Type: text/plain; charset=utf-8' \\")
            appendLine("    --data-binary @- \"\$URL\"")
            appendLine("  exit \$?")
            appendLine("fi")
            appendLine("echo 'browser-ctl: curl is not available in PATH' >&2")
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
        return linkedMapOf(
            "AGY_CTL_PORT" to controlServer.port.toString(),
            "AGY_CTL_TOKEN" to controlServer.token,
        )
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
            "GODEBUG" to "netdns=cgo",
            "AGY_CTL_PORT" to controlServer.port.toString(),
            "AGY_CTL_TOKEN" to controlServer.token,
        )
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
        prepareSandbox()
        ensureAgentDefaults()
        val pb = ProcessBuilder(listOf(agyBinary.absolutePath) + args)
        pb.directory(homeDir)
        pb.environment().putAll(buildEnvironment())
        pb.redirectErrorStream(true)
        return pb
    }

    fun isAcpProcessAlive(): Boolean = acpProcess?.isAlive == true && isInitialized

    fun hasSavedOAuthToken(): Boolean {
        val tok = File(cliDir, "antigravity-oauth-token")
        return tok.exists() && tok.length() > 16
    }

    suspend fun ensureAcpStarted(scope: CoroutineScope): JsonElement = acpStartMutex.withLock {
        withContext(Dispatchers.IO) {
            if (acpProcess?.isAlive == true && isInitialized) {
                return@withContext JsonObject(emptyMap())
            }
            prepareSandbox()
            ensureAgentDefaults()
            readConfig() // Sync autoApproveAllTools before spawning ACP
            stopAcp()

            val cmd = mutableListOf(
                agyBinary.absolutePath,
                "acp",
                "--app_data_dir",
                "antigravity-cli",
                "--log-file",
                acpLogFile.absolutePath,
            )
            // Apply the current permission policy per request, including after a settings change.
            val pb = ProcessBuilder(cmd)
            pb.directory(homeDir)
            pb.environment().putAll(buildEnvironment())

            stoppingIntentionally = false
            val proc = pb.start()
            acpProcess = proc
            stdinWriter = BufferedWriter(OutputStreamWriter(proc.outputStream, Charsets.UTF_8))

            readerJob = scope.launch(Dispatchers.IO) {
                val stdout = BufferedReader(InputStreamReader(proc.inputStream, Charsets.UTF_8))
                launch(Dispatchers.IO) {
                    val stderr = BufferedReader(InputStreamReader(proc.errorStream, Charsets.UTF_8))
                    try {
                        while (true) {
                            val line = stderr.readLine() ?: break
                            _events.tryEmit(EmbeddedRuntimeEvent.LogLine(line))
                        }
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: java.io.IOException) {
                        // Stream closed during intentional stop/restart
                    } catch (_: Exception) {
                    }
                }
                try {
                    while (true) {
                        val line = stdout.readLine() ?: break
                        if (acpProcess !== proc) break
                        handleIncomingLine(line)
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: java.io.IOException) {
                    // Stream closed during intentional stop/restart
                } catch (_: Exception) {
                } finally {
                    val code = runCatching { proc.waitFor() }.getOrDefault(-1)
                    if (acpProcess === proc && !stoppingIntentionally) {
                        isInitialized = false
                        pendingRpcs.values.forEach {
                            it.completeExceptionally(IllegalStateException("ACP exited ($code)"))
                        }
                        pendingRpcs.clear()
                        pendingPermissions.clear()
                        sessionPermissions.clear()
                        liveSessions.clear()
                        _events.emit(EmbeddedRuntimeEvent.ProcessExited(code))
                    }
                }
            }

            val initParams = buildJsonObject {
                put("protocolVersion", 1)
                putJsonObject("clientCapabilities") {
                    putJsonObject("fs") {
                        put("readTextFile", false)
                        put("writeTextFile", false)
                    }
                }
            }
            try {
                val res = sendRpc("initialize", initParams, timeoutMs = 25_000)
                check(proc.isAlive && acpProcess === proc) { uiText("ACP başlatılırken durduruldu.") }
                additionalDirectoriesSupported = supportsAdditionalDirectories(res)
                isInitialized = true
                res
            } catch (err: Exception) {
                if (acpProcess === proc) stopAcp()
                throw err
            }
        }
    }

    private suspend fun handleIncomingLine(line: String) {
        val trimmed = line.trim()
        if (!trimmed.startsWith("{")) return
        val obj = runCatching { json.parseToJsonElement(trimmed).asJsonObjectOrNull() }.getOrNull() ?: return

        val idVal = obj["id"].asIntOrNull()
        val method = obj["method"].asStringOrNull()

        // Response to our outgoing RPC
        if (idVal != null && method == null) {
            val deferred = pendingRpcs.remove(idVal) ?: return
            val err = obj["error"]
            if (err != null) {
                val msg = (err as? JsonObject)?.get("message").asStringOrNull() ?: err.toString()
                deferred.completeExceptionally(IllegalStateException(msg))
            } else {
                deferred.complete(obj["result"] ?: JsonNull)
            }
            return
        }

        // Incoming server request (e.g., session/request_permission)
        val requestId = obj["id"] as? JsonPrimitive
        if (requestId != null && requestId !is JsonNull && method != null) {
            val params = obj["params"] as? JsonObject ?: JsonObject(emptyMap())
            if (method == "session/request_permission") {
                val reqId = java.util.UUID.randomUUID().toString()
                val toolCall = params["toolCall"] as? JsonObject
                val title = toolCall?.get("title").asStringOrNull() ?: uiText("Araç İzni Gerekiyor")
                val detail = toolCall?.toString() ?: params.toString()
                val options = (params["options"] as? JsonArray)?.mapNotNull { el ->
                    val o = el as? JsonObject ?: return@mapNotNull null
                    val oid = o["optionId"].asStringOrNull() ?: return@mapNotNull null
                    val name = o["name"].asStringOrNull() ?: oid
                    val kind = o["kind"].asStringOrNull() ?: ""
                    PermissionOption(oid, name, kind)
                }.orEmpty().ifEmpty {
                    listOf(
                        PermissionOption("allow_once", uiText("Bir Kez İzin Ver"), "allow_once"),
                        PermissionOption("reject_once", uiText("Reddet"), "reject_once"),
                    )
                }

                pendingPermissions[reqId] = requestId
                _events.emit(
                    EmbeddedRuntimeEvent.PermissionRequest(
                        PermissionPromptRequest(reqId, title, detail, options, params["sessionId"].asStringOrNull(),
                            toolCall?.get("name").asStringOrNull() ?: toolCall?.get("toolName").asStringOrNull()
                            ?: title.removePrefix("Run ").substringBefore(':').substringBefore(' '))
                    )
                )
            } else {
                sendRawJson(
                    buildJsonObject {
                        put("jsonrpc", "2.0")
                        put("id", requestId)
                        putJsonObject("error") {
                            put("code", -32601)
                            put("message", "Unsupported client method: $method")
                        }
                    }
                )
            }
            return
        }

        // Incoming notification (session/update etc.)
        if (method != null) {
            val params = obj["params"] as? JsonObject ?: JsonObject(emptyMap())
            _events.emit(EmbeddedRuntimeEvent.AcpNotification(method, params))
        }
    }

    @Synchronized
    private fun sendRawJson(obj: JsonObject) {
        val writer = stdinWriter ?: throw IllegalStateException("ACP stdin is not open")
        writer.write(obj.toString())
        writer.newLine()
        writer.flush()
    }

    suspend fun sendRpc(method: String, params: JsonObject = JsonObject(emptyMap()), timeoutMs: Long = 30_000): JsonElement {
        val id = nextRpcId.getAndIncrement()
        val deferred = CompletableDeferred<JsonElement>()
        pendingRpcs[id] = deferred
        return try {
            withContext(Dispatchers.IO) {
                sendRawJson(
                    buildJsonObject {
                        put("jsonrpc", "2.0")
                        put("id", id)
                        put("method", method)
                        put("params", params)
                    }
                )
            }
            if (timeoutMs > 0) {
                withTimeoutOrNull(timeoutMs) { deferred.await() }
                    ?: error(uiText("ACP isteği zaman aşımına uğradı: {0}", method))
            } else {
                deferred.await()
            }
        } finally {
            pendingRpcs.remove(id)
        }
    }

    /**
     * Triggers official Google OAuth sign-in inside embedded libagy.so.
     * libagy.so starts its loopback callback server and invokes `xdg-open <Google URL>`,
     * which our bundled libxdg_open.so forwards to Chrome Custom Tabs!
     */
    suspend fun authenticateGoogle(scope: CoroutineScope): JsonElement {
        ensureAcpStarted(scope)
        return sendRpc(
            "authenticate",
            buildJsonObject { put("methodId", "oauth-personal") },
            timeoutMs = 180_000, // Wait up to 3 minutes for user to finish Chrome Custom Tabs sign-in
        )
    }

    suspend fun logout(): Boolean = withContext(Dispatchers.IO) {
        val tok = File(cliDir, "antigravity-oauth-token")
        if (tok.exists()) tok.delete()
        stopAcp()
        true
    }

    private suspend fun sessionParams(cwd: String, sessionId: String? = null): JsonObject = withContext(Dispatchers.IO) {
        val dirs = if (additionalDirectoriesSupported) readWorkspaceContextStore().extraWorkspaceDirs[cwd].orEmpty()
            .filter { it != cwd && File(it).isDirectory }.distinct() else emptyList()
        buildSessionParams(cwd, sessionId, dirs)
    }

    suspend fun newSession(scope: CoroutineScope, cwd: String): JsonObject {
        ensureAcpStarted(scope)
        val res = sendRpc(
            "session/new",
            sessionParams(cwd),
            timeoutMs = 30_000,
        )
        val session = res as? JsonObject ?: error(uiText("ACP oturum yanıtı geçersiz."))
        val sid = session["sessionId"].asStringOrNull()?.takeIf { it.isNotBlank() } ?: error(uiText("ACP oturum kimliği eksik."))
        liveSessions.add(sid)
        return session
    }

    suspend fun resumeSession(scope: CoroutineScope, sessionId: String, cwd: String): JsonObject {
        ensureAcpStarted(scope)
        val res = sendRpc(
            "session/resume",
            sessionParams(cwd, sessionId),
            timeoutMs = 30_000,
        )
        val session = res as? JsonObject ?: JsonObject(emptyMap())
        val sid = session["sessionId"].asStringOrNull()?.takeIf { it.isNotBlank() } ?: sessionId
        liveSessions.add(sid)
        return JsonObject(session + ("sessionId" to JsonPrimitive(sid)))
    }

    suspend fun sendPrompt(
        scope: CoroutineScope,
        sessionId: String,
        text: String,
        images: List<AttachedImage> = emptyList(),
        files: List<AttachedFile> = emptyList(),
        extraDirs: List<String> = emptyList(),
        capabilities: String = "",
    ): JsonElement {
        ensureAcpStarted(scope)
        val trimmedRaw = text.trim()
        val isNativeCompact = files.isEmpty() && images.isEmpty() &&
            (trimmedRaw.equals("/compact", ignoreCase = true) || trimmedRaw.startsWith("/compact ", ignoreCase = true))
        val composedText = if (isNativeCompact) {
            trimmedRaw
        } else buildString {
            if (capabilities.isNotBlank()) appendLine(capabilities)
            if (files.isNotEmpty()) {
                appendLine(uiText("[Ekli Dosyalar]"))
                files.forEach { f ->
                    appendLine("- ${f.displayName} (${f.mimeType}, ${f.sizeBytes} byte) -> ${f.localPath}")
                    // For small UTF-8 text/code files, inline a clean snippet so the agent has immediate context
                    val isLikelyText = f.mimeType.startsWith("text/") ||
                        f.mimeType.contains("json") ||
                        f.mimeType.contains("xml") ||
                        f.mimeType.contains("javascript") ||
                        f.displayName.substringAfterLast('.', "").lowercase() in setOf(
                            "txt", "md", "kt", "kts", "java", "py", "js", "ts", "tsx", "jsx",
                            "json", "yaml", "yml", "xml", "html", "css", "sh", "c", "h", "cpp",
                            "rs", "go", "gradle", "properties", "toml", "csv", "log", "sql",
                        )
                    if (isLikelyText && f.sizeBytes in 1..24_576L) {
                        val content = runCatching { File(f.localPath).readText(Charsets.UTF_8) }.getOrNull()
                        if (!content.isNullOrBlank()) {
                            appendLine("```")
                            appendLine(content.take(12_000))
                            appendLine("```")
                        }
                    }
                }
                appendLine()
            }
            if (extraDirs.isNotEmpty()) {
                appendLine(uiText("[Ek Çalışma Alanı Dizinleri (/add-dir)]"))
                extraDirs.forEach { d -> appendLine("- $d") }
                appendLine()
            }
            val cleanText = text.ifBlank {
                when {
                    files.isNotEmpty() -> uiText("Eklediğim dosyaları incele ve yardımcı ol.")
                    images.isNotEmpty() -> uiText("Bu görseli incele ve açıkla.")
                    else -> ""
                }
            }
            val enrichedText = if (cleanText.isNotBlank()) {
                enrichPromptForMobileSkills(
                    rawPrompt = cleanText,
                    store = readWorkspaceContextStore(),
                    nativeSwarmSkillPath = findNativeSwarmSkillPath(),
                    sessionBrainDir = File(cliDir, "brain/$sessionId").absolutePath,
                )
            } else {
                ""
            }
            if (enrichedText.startsWith("/") && isNotEmpty()) insert(0, enrichedText + "\n\n")
            else append(enrichedText)
        }.trim()

        return sendRpc(
            "session/prompt",
            buildJsonObject {
                put("sessionId", sessionId)
                putJsonArray("prompt") {
                    images.forEach { img ->
                        add(
                            buildJsonObject {
                                put("type", "image")
                                put("data", img.base64Data)
                                put("mimeType", img.mimeType)
                            }
                        )
                    }
                    if (composedText.isNotBlank()) {
                        add(
                            buildJsonObject {
                                put("type", "text")
                                put("text", composedText)
                            }
                        )
                    }
                }
            },
            timeoutMs = 0L, // Wait until agent turn completes
        )
    }

    fun cancelTurn(sessionId: String) {
        runCatching {
            sendRawJson(
                buildJsonObject {
                    put("jsonrpc", "2.0")
                    put("method", "session/cancel")
                    putJsonObject("params") { put("sessionId", sessionId) }
                }
            )
        }
    }

    suspend fun setModel(scope: CoroutineScope, sessionId: String, modelId: String) {
        ensureAcpStarted(scope)
        sendRpc(
            "session/set_model",
            buildJsonObject {
                put("sessionId", sessionId)
                put("modelId", modelId)
            },
        )
    }

    suspend fun setMode(scope: CoroutineScope, sessionId: String, modeId: String) {
        ensureAcpStarted(scope)
        sendRpc(
            "session/set_mode",
            buildJsonObject {
                put("sessionId", sessionId)
                put("modeId", modeId)
            },
        )
    }

    fun respondPermission(requestId: String, optionId: String?, cancelled: Boolean): Boolean {
        val rpcId = pendingPermissions.remove(requestId) ?: return false
        val outcome = if (cancelled || optionId == null) {
            buildJsonObject { put("outcome", "cancelled") }
        } else {
            buildJsonObject {
                put("outcome", "selected")
                put("optionId", optionId)
            }
        }
        return runCatching {
            sendRawJson(
                buildJsonObject {
                    put("jsonrpc", "2.0")
                    put("id", rpcId)
                    putJsonObject("result") { put("outcome", outcome) }
                }
            )
        }.isSuccess
    }

    /**
     * Fetches available models directly from embedded `libagy.so models`.
     */
    suspend fun fetchModelsFromCli(): List<ModelQuotaItem> = withContext(Dispatchers.IO) {
        prepareSandbox()
        try {
            val pb = ProcessBuilder(agyBinary.absolutePath, "models")
            pb.directory(homeDir)
            pb.environment().putAll(buildEnvironment())
            pb.redirectErrorStream(true)
            val proc = pb.start()
            val outBuilder = StringBuilder()
            val reader = Thread {
                runCatching {
                    BufferedReader(InputStreamReader(proc.inputStream, Charsets.UTF_8)).use { br ->
                        var line = br.readLine()
                        while (line != null) {
                            outBuilder.append(line).append('\n')
                            line = br.readLine()
                        }
                    }
                }
            }.apply { isDaemon = true }
            reader.start()
            DevicePrivilegeEngine.waitForProcessExit(proc, 15L)
            runCatching { reader.join(1500) }
            parseModelsCliOutput(outBuilder.toString())
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            emptyList()
        }
    }

    // --- Direct Local Settings (/config) ---
    @Synchronized
    private fun ensureAgentDefaults() {
        val existing = if (settingsFile.exists()) {
            json.parseToJsonElement(settingsFile.readText()).jsonObject
        } else JsonObject(emptyMap())
        val merged = withAgentDefaults(existing)
        if (merged != existing) writeConfigFile(settingsFile, merged)
    }

    @Synchronized
    fun readConfig(): ConfigResponse {
        val rawObj = try {
            withAgentDefaults(if (settingsFile.exists()) json.parseToJsonElement(settingsFile.readText()).jsonObject
                else JsonObject(emptyMap()))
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
            colorScheme = rawObj["colorScheme"].asStringOrNull() ?: "system",
            notifications = rawObj["notifications"].asBooleanOrNull() ?: true,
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
        prepareSandbox()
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
        dir.mkdirs()
        when (template.lowercase()) {
            "web" -> {
                File(dir, "index.html").writeText(
                    """
                    <!DOCTYPE html>
                    <html lang="${com.antigravity.mobile.UiLanguage.current}">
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
        require(!target.exists()) { uiText("Bu dosya zaten var: {0}", cleanName) }
        target.writeText(content, Charsets.UTF_8)
        target
    }

    @Synchronized
    fun writeTextFile(path: String, content: String, original: String): Result<File> = runCatching {
        require(!isProtectedWorkspacePath(path)) { uiText("Korunan yola yazılamaz") }
        val target = File(path).canonicalFile
        saveEditedFile(target, original, content)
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
        require(!target.exists()) { uiText("Bu klasör zaten var: {0}", cleanName) }
        require(target.mkdirs()) { uiText("Klasör oluşturulamadı") }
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
    fun readWorkspaceContextStore(): WorkspaceContextStore {
        if (!workspaceContextsFile.exists()) return WorkspaceContextStore()
        return runCatching {
            json.decodeFromString<WorkspaceContextStore>(workspaceContextsFile.readText(Charsets.UTF_8))
        }.getOrDefault(WorkspaceContextStore())
    }

    @Synchronized
    fun updateWorkspaceContextStore(transform: (WorkspaceContextStore) -> WorkspaceContextStore): WorkspaceContextStore {
        cliDir.mkdirs()
        val updated = transform(readWorkspaceContextStore())
        runCatching {
            writeConfigFile(workspaceContextsFile, json.encodeToJsonElement(updated) as JsonObject)
        }
        return updated
    }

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
                    byId[id] = ConversationItem(
                        id = id,
                        title = s["Title"].asStringOrNull()?.ifBlank { null }
                            ?: s["Preview"].asStringOrNull()?.take(60)
                            ?: id,
                        summary = s["Preview"].asStringOrNull() ?: "",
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
            val logFile = findTranscriptFile(id) ?: return@forEach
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

        return byId.values.map { item ->
            val customTitle = ctxStore.conversationCustomTitles[item.id]
            item.copy(
                title = customTitle?.takeIf { it.isNotBlank() } ?: item.title,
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

        liveSessions.removeAll(validIds.toSet())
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
                if (msg.thinkingText.isNotBlank()) {
                    appendLine(uiText("<details><summary>Düşünme Adımları</summary>"))
                    appendLine()
                    appendLine(msg.thinkingText.trim())
                    appendLine()
                    appendLine("</details>")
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

    private fun findTranscriptFile(conversationId: String): File? {
        val logsDir = File(cliDir, "brain/$conversationId/.system_generated/logs")
        val full = File(logsDir, "transcript_full.jsonl").takeIf { it.exists() && it.length() > 0L }
        val compact = File(logsDir, "transcript.jsonl").takeIf { it.exists() && it.length() > 0L }
        return when {
            full != null && compact != null -> if (compact.lastModified() > full.lastModified() + 500L) compact else full
            full != null -> full
            else -> compact
        }
    }

    /** Lightweight stat-only fingerprint for a single conversation's transcript files (<1ms). */
    fun getConversationSyncSignature(conversationId: String): String {
        if (conversationId.isBlank()) return ""
        val logsDir = File(cliDir, "brain/$conversationId/.system_generated/logs")
        val full = File(logsDir, "transcript_full.jsonl")
        val compact = File(logsDir, "transcript.jsonl")
        val fSig = if (full.exists()) "${full.length()}:${full.lastModified()}" else "0:0"
        val cSig = if (compact.exists()) "${compact.length()}:${compact.lastModified()}" else "0:0"
        return "$fSig|$cSig"
    }

    /** Lightweight stat-only fingerprint for conversation metadata + all brain transcripts. */
    fun getBrainDirectorySyncSignature(): String {
        val meta = File(cliDir, "cache/conversation_metadata.json")
        val metaSig = if (meta.exists()) "${meta.length()}:${meta.lastModified()}" else "0:0"
        val brainDir = File(cliDir, "brain")
        val dirs = brainDir.listFiles()?.filter { it.isDirectory }.orEmpty()
        var maxMod = 0L
        var totalBytes = 0L
        var newestId = ""
        dirs.forEach { dir ->
            val logsDir = File(dir, ".system_generated/logs")
            val full = File(logsDir, "transcript_full.jsonl")
            val compact = File(logsDir, "transcript.jsonl")
            if (full.exists()) {
                totalBytes += full.length()
                val m = full.lastModified()
                if (m > maxMod) { maxMod = m; newestId = dir.name }
            }
            if (compact.exists()) {
                totalBytes += compact.length()
                val m = compact.lastModified()
                if (m > maxMod) { maxMod = m; newestId = dir.name }
            }
        }
        return "$metaSig|${dirs.size}|$totalBytes|$maxMod|$newestId"
    }

    /**
     * Reads complete historical messages (user prompts, assistant replies, thinking, and tool calls)
     * directly from Antigravity CLI's persisted JSONL transcript so resuming old chats displays
     * the full conversation immediately.
     */
    fun loadConversationHistory(conversationId: String): List<ChatMessage> {
        val transcriptFile = findTranscriptFile(conversationId) ?: return emptyList()
        return runCatching {
            transcriptFile.bufferedReader(Charsets.UTF_8).useLines { lines ->
                parseTranscriptLines(lines)
            }
        }.getOrDefault(emptyList())
    }

    // --- MCP Servers (~/.gemini/config/mcp_config.json) ---
    fun readMcpServers(): List<McpServerItem> {
        if (!mcpConfigFile.exists()) return emptyList()
        val raw = runCatching { mcpConfigFile.readText(Charsets.UTF_8) }.getOrNull() ?: return emptyList()
        return parseMcpConfigJson(raw)
    }

    @Synchronized
    fun upsertMcpServer(item: McpServerItem): List<McpServerItem> {
        val cleanName = item.name.trim()
        require(cleanName.isNotBlank()) { uiText("MCP sunucu adı boş olamaz.") }
        configDir.mkdirs()
        val root = readRawMcpRoot().toMutableMap()
        val servers = (root["mcpServers"] as? JsonObject)?.toMutableMap() ?: linkedMapOf()
        val previous = servers[cleanName] as? JsonObject ?: JsonObject(emptyMap())
        val edited = mergeMcpServer(previous, item)
        validateMcpImport(JsonObject(mapOf(cleanName to edited)))
        servers[cleanName] = edited
        root["mcpServers"] = JsonObject(servers)
        writeConfigFile(mcpConfigFile, JsonObject(root))
        return readMcpServers()
    }

    @Synchronized
    fun setMcpServerEnabled(name: String, enabled: Boolean): List<McpServerItem> {
        val cleanName = name.trim()
        if (cleanName.isBlank() || !mcpConfigFile.exists()) return readMcpServers()
        val root = readRawMcpRoot().toMutableMap()
        val servers = (root["mcpServers"] as? JsonObject)?.toMutableMap() ?: return readMcpServers()
        val existing = (servers[cleanName] as? JsonObject)?.toMutableMap() ?: return readMcpServers()
        if (enabled) {
            existing.remove("disabled")
        } else {
            existing["disabled"] = JsonPrimitive(true)
        }
        servers[cleanName] = JsonObject(existing)
        root["mcpServers"] = JsonObject(servers)
        writeConfigFile(mcpConfigFile, JsonObject(root))
        return readMcpServers()
    }

    @Synchronized
    fun deleteMcpServer(name: String): List<McpServerItem> {
        val cleanName = name.trim()
        if (cleanName.isBlank() || !mcpConfigFile.exists()) return readMcpServers()
        val root = readRawMcpRoot().toMutableMap()
        val servers = (root["mcpServers"] as? JsonObject)?.toMutableMap() ?: return readMcpServers()
        if (servers.remove(cleanName) != null) {
            root["mcpServers"] = JsonObject(servers)
            writeConfigFile(mcpConfigFile, JsonObject(root))
        }
        return readMcpServers()
    }

    @Synchronized
    fun importMcpConfigJson(rawJson: String): Result<List<McpServerItem>> = runCatching {
        val parsed = json.parseToJsonElement(rawJson.trim()).asJsonObjectOrNull()
            ?: error(uiText("Geçerli bir JSON nesnesi girin."))
        val incoming = validateMcpImport(parsed)
        configDir.mkdirs()
        val root = readRawMcpRoot().toMutableMap()
        val servers = (root["mcpServers"] as? JsonObject)?.toMutableMap() ?: linkedMapOf()
        servers.putAll(incoming)
        root["mcpServers"] = JsonObject(servers)
        writeConfigFile(mcpConfigFile, JsonObject(root))
        readMcpServers()
    }

    private fun readRawMcpRoot(): JsonObject {
        if (!mcpConfigFile.exists()) return JsonObject(emptyMap())
        val root = json.parseToJsonElement(mcpConfigFile.readText()).asJsonObjectOrNull()
        require(root != null && ("mcpServers" !in root || root["mcpServers"] is JsonObject)) {
            uiText("mcp_config.json geçersiz. Orijinal dosya korundu.")
        }
        return root
    }

    private fun writeConfigFile(file: File, obj: JsonObject) {
        val temp = File.createTempFile("config-", ".tmp", file.parentFile)
        try {
            temp.writeText(json.encodeToString(obj) + "\n")
            java.nio.file.Files.move(temp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
    }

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
                    if (name.lowercase() !in MOBILE_UNSUPPORTED_SKILLS && sub.name.lowercase() !in MOBILE_UNSUPPORTED_SKILLS) {
                        val desc = Regex("^description:\\s*(?:>-\\s*\\n\\s*)?(.+)$", RegexOption.MULTILINE).find(text)?.groupValues?.get(1)?.trim().orEmpty()
                        found.add(SkillItem(name = name, description = desc, scope = scope, path = md.absolutePath))
                    }
                }
            }
        }
        return found
    }

    fun buildCommandCatalog(skills: List<SkillItem>, workspaceDir: String? = null): List<SlashCommandItem> {
        val seen = BUILTIN_SLASH_COMMANDS.map { it.command.lowercase() }.toMutableSet()
        val custom = mutableListOf<SlashCommandItem>()
        skills.filter {
            it.scope != "builtin" && it.name.lowercase() !in MOBILE_UNSUPPORTED_SKILLS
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
        return BUILTIN_SLASH_COMMANDS + custom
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
                "git diff --unified=3 2>/dev/null"
        val (code, out) = if (termuxManager.isReady()) {
            val r = termuxManager.runBashCommand(combinedCmd, cwd = workspacePath, timeoutSec = 20)
            r.exitCode to r.output
        } else {
            val r = privilegeEngine.execPrivileged("cd \"$workspacePath\" && $combinedCmd")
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

    fun stopAcp() {
        stoppingIntentionally = true
        try {
            isInitialized = false
            readerJob?.cancel()
            readerJob = null
            runCatching { stdinWriter?.close() }
            val proc = acpProcess
            acpProcess = null
            if (proc != null) {
                runCatching { proc.destroy() }
                runCatching {
                    if (!proc.waitFor(400, TimeUnit.MILLISECONDS)) {
                        proc.destroyForcibly()
                    }
                }
            }
            stdinWriter = null
            liveSessions.clear()
            pendingPermissions.clear()
                        sessionPermissions.clear()
            pendingRpcs.values.forEach {
                it.completeExceptionally(IllegalStateException("ACP stopped"))
            }
            pendingRpcs.clear()
        } finally {
            stoppingIntentionally = false
        }
    }

    companion object {
        private val transcriptJson = Json { ignoreUnknownKeys = true; isLenient = true }
        private val userReqRegex = Regex("<USER_REQUEST>\\s*([\\s\\S]*?)\\s*</USER_REQUEST>")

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
                temp.writeText(content)
                val permissions = java.nio.file.Files.getFileAttributeView(target.toPath(), java.nio.file.attribute.PosixFileAttributeView::class.java)
                if (permissions != null) java.nio.file.Files.setPosixFilePermissions(temp.toPath(), permissions.readAttributes().permissions())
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
        ): String {
            val rawPolicy = store.subagentModelPolicy.trim().lowercase().ifBlank { "auto" }
            val policy = if (rawPolicy in setOf("auto", "inherit", "pro", "flash", "flash_lite")) rawPolicy else "auto"
            val maxWorkers = store.orchestratorMaxWorkers.coerceIn(1, 8)
            val invokeModelParam = when (policy) {
                "inherit" -> "inherit"
                "pro" -> "pro"
                "flash" -> "flash"
                "flash_lite" -> "flash_lite"
                else -> "auto"
            }
            val forbidDowngrade = policy == "inherit" || policy == "pro"

            return buildString {
                appendLine("# Orchestrator & Subagent Policy")
                appendLine()
                appendLine("- **Subagent Model Policy:** `$policy`")
                if (activeMainModelLabel.isNotBlank()) {
                    appendLine("- **Active Main / Coordinator Model:** `$activeMainModelLabel`")
                }
                if (policy == "auto") {
                    appendLine("- **`invoke_subagent` `Model` parameter:** Choose the best tier (`inherit`, `pro`, `flash`, or `flash_lite`) based on task complexity.")
                } else {
                    appendLine("- **`invoke_subagent` `Model` parameter:** Always pass `Model: \"$invokeModelParam\"`.")
                }
                if (forbidDowngrade) {
                    appendLine("- **Strict Model Guard:** NEVER pass `Model: \"flash\"` or `Model: \"flash_lite\"` when invoking subagents under this policy.")
                }
                if (tieredModels.proLabel.isNotBlank() || tieredModels.flashLabel.isNotBlank() || tieredModels.flashLiteLabel.isNotBlank()) {
                    appendLine("- **Resolved Backend Tier Mapping:**")
                    if (tieredModels.proLabel.isNotBlank()) appendLine("  - `pro` -> `${tieredModels.proLabel}` (`${tieredModels.proId}`)")
                    if (tieredModels.flashLabel.isNotBlank()) appendLine("  - `flash` -> `${tieredModels.flashLabel}` (`${tieredModels.flashId}`)")
                    if (tieredModels.flashLiteLabel.isNotBlank()) appendLine("  - `flash_lite` -> `${tieredModels.flashLiteLabel}` (`${tieredModels.flashLiteId}`)")
                }
                appendLine("- **Max Concurrent Workers:** At most `$maxWorkers` concurrent workers at a time.")
                if (store.orchestratorUseVerifier) {
                    appendLine("- **Verifier Requirement:** REQUIRED — assign a dedicated verifier/reviewer worker via `invoke_subagent` to validate builds/tests/changes before declaring the mission complete.")
                } else {
                    appendLine("- **Verifier Requirement:** Optional — verify directly unless the user requests an independent verifier.")
                }
                if (store.orchestratorAutoParallel) {
                    appendLine("- **Auto-Parallelization:** ENABLED — proactively split independent multi-file or multi-module work across parallel `invoke_subagent` workers.")
                } else {
                    appendLine("- **Auto-Parallelization:** On-demand — spawn parallel `invoke_subagent` workers when explicitly requested (`/teamwork`) or when tasks clearly benefit from parallel execution.")
                }
                if (extraDirs.isNotEmpty()) {
                    appendLine("- **Attached Extra Directories (`/add-dir`):**")
                    extraDirs.forEach { dir -> appendLine("  - `$dir`") }
                }
            }.trimEnd() + "\n"
        }

        fun buildOrchestratorPolicySkillMarkdown(
            store: WorkspaceContextStore,
            tieredModels: TieredModelsSummary = TieredModelsSummary(),
            activeMainModelLabel: String = "",
            extraDirs: List<String> = emptyList(),
        ): String {
            val rawPolicy = store.subagentModelPolicy.trim().lowercase().ifBlank { "auto" }
            val policy = if (rawPolicy in setOf("auto", "inherit", "pro", "flash", "flash_lite")) rawPolicy else "auto"
            val maxWorkers = store.orchestratorMaxWorkers.coerceIn(1, 8)
            val verifierTag = if (store.orchestratorUseVerifier) "required" else "optional"
            val parallelTag = if (store.orchestratorAutoParallel) "auto-parallel" else "on-demand"
            val body = buildOrchestratorPolicyMarkdown(
                store = store,
                tieredModels = tieredModels,
                activeMainModelLabel = activeMainModelLabel,
                extraDirs = extraDirs,
            )
            return buildString {
                appendLine("---")
                appendLine("name: orchestrator-policy")
                appendLine("description: Subagent & orchestrator preferences (model=$policy, maxWorkers=$maxWorkers, verifier=$verifierTag, mode=$parallelTag). Consult only when calling invoke_subagent or /teamwork.")
                appendLine("---")
                appendLine()
                append(body)
            }
        }

        fun enrichPromptForSwarmAndPolicy(
            rawPrompt: String,
            store: WorkspaceContextStore,
            @Suppress("UNUSED_PARAMETER")
            nativeSwarmSkillPath: String?,
        ): String {
            val trimmed = rawPrompt.trim()
            if (trimmed.isEmpty()) return rawPrompt

            val isTeamwork = trimmed.equals("/teamwork", ignoreCase = true) ||
                trimmed.startsWith("/teamwork ", ignoreCase = true) ||
                trimmed.startsWith("/teamwork\n", ignoreCase = true) ||
                trimmed.startsWith("/teamwork\t", ignoreCase = true)

            if (isTeamwork) {
                val argText = trimmed.drop("/teamwork".length).trim()
                val skillHint = if (store.orchestratorPolicyEnabled) {
                    " Follow the `orchestrator-policy` skill for subagent model, worker limit, and verifier rules."
                } else {
                    ""
                }
                return buildString {
                    appendLine("<MOBILE_WORKFLOW>")
                    appendLine("The user invoked `/teamwork`. Coordinate parallel workers via `invoke_subagent`.$skillHint")
                    appendLine("</MOBILE_WORKFLOW>")
                    appendLine()
                    if (argText.isNotBlank()) {
                        append(argText)
                    } else {
                        append("Mevcut görev için paralel alt ajan ekibiyle çalış.")
                    }
                }.trim()
            }

            return rawPrompt
        }

        fun enrichPromptForMobileSkills(
            rawPrompt: String,
            store: WorkspaceContextStore,
            nativeSwarmSkillPath: String?,
            sessionBrainDir: String? = null,
        ): String {
            val trimmed = rawPrompt.trim()
            if (trimmed.isEmpty()) return rawPrompt

            val swarmOrPolicy = enrichPromptForSwarmAndPolicy(rawPrompt, store, nativeSwarmSkillPath)
            if (swarmOrPolicy != rawPrompt) return swarmOrPolicy

            if (!trimmed.startsWith("/")) return rawPrompt
            val cmdToken = trimmed.substringBefore(' ').substringBefore('\n').lowercase()
            val argText = trimmed.drop(cmdToken.length).trim()

            val directive = when (cmdToken) {
                "/plan" -> buildString {
                    appendLine("The user invoked `/plan` in Antigravity IDE Mobile.")
                    appendLine("Explore the workspace thoroughly and produce a clear, step-by-step Implementation Plan in Markdown (Goals, Step-by-Step Changes, Verification).")
                    if (!sessionBrainDir.isNullOrBlank()) {
                        appendLine("Also save the Markdown plan to `$sessionBrainDir/implementation_plan.md` so the user can review it in the mobile `/artifact` sheet.")
                    }
                    append("Wait for user approval before editing code.")
                }
                "/grill-me" -> buildString {
                    appendLine("The user invoked `/grill-me` in Antigravity IDE Mobile.")
                    appendLine("Interview the user ONE clear question at a time to resolve design decisions before implementing.")
                    append("Format choices as numbered lines (`1.`, `2.`, `3.`) with `(Önerilen)` on the recommended option so mobile quick-reply chips work cleanly.")
                }
                "/goal" -> "The user invoked `/goal`. Work autonomously end-to-end until the objective is completely implemented and verified with real build/test outputs. Do not stop midway."
                "/boost" -> "The user invoked `/boost`. Apply deep multi-angle reasoning, verify edge cases, and rigorously test your solution."
                "/fast" -> "The user invoked `/fast`. Skip lengthy planning and implement the requested change directly, concisely, and cleanly."
                "/compact" -> return trimmed
                "/learn" -> "The user invoked `/learn`. Capture the session's corrections or setup solution as a reusable rule or skill markdown proposal."
                "/review" -> "The user invoked `/review`. Inspect current workspace changes (`git diff` / `git status`) and provide a senior code review covering correctness, bugs, edge cases, and security."
                "/agy-customizations" -> "The user invoked `/agy-customizations`. Help create, edit, or explain mobile-compatible rules (`.agents/rules/`), workflows (`.agents/workflows/`), skills (`SKILL.md`), or MCP configs."
                "/antigravity-guide" -> "The user invoked `/antigravity-guide`. Answer the user's question about Antigravity IDE Mobile features, slash commands, models, Termux/PRoot, and remote control."
                else -> return rawPrompt
            }

            return buildString {
                appendLine("<MOBILE_WORKFLOW>")
                appendLine(directive)
                appendLine("NEVER reply that `$cmdToken` does not exist.")
                appendLine("</MOBILE_WORKFLOW>")
                appendLine()
                if (argText.isNotBlank()) {
                    append(argText)
                } else {
                    append("Kullanıcının `$cmdToken` isteğini mevcut çalışma alanı bağlamında başlat.")
                }
            }.trim()
        }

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
            if (newPath == null) {
                return store.copy(
                    workspaceLastSession = store.workspaceLastSession - oldPath,
                    sessionToWorkspace = store.sessionToWorkspace.filterValues { it != oldPath },
                    defaultWorkspace = if (store.defaultWorkspace == oldPath) "" else store.defaultWorkspace,
                    customWorkspaces = store.customWorkspaces.filterNot { it == oldPath },
                    pinnedWorkspaces = store.pinnedWorkspaces.filterNot { it == oldPath },
                )
            }
            val updatedLast = store.workspaceLastSession.mapKeys { (k, _) ->
                if (k == oldPath) newPath else k
            }
            val updatedSessToWs = store.sessionToWorkspace.mapValues { (_, v) ->
                if (v == oldPath) newPath else v
            }
            val updatedDefault = if (store.defaultWorkspace == oldPath) newPath else store.defaultWorkspace
            val updatedCustom = store.customWorkspaces.map { if (it == oldPath) newPath else it }.distinct()
            val updatedPinned = store.pinnedWorkspaces.map { if (it == oldPath) newPath else it }.distinct()
            return store.copy(
                workspaceLastSession = updatedLast,
                sessionToWorkspace = updatedSessToWs,
                defaultWorkspace = updatedDefault,
                customWorkspaces = updatedCustom,
                pinnedWorkspaces = updatedPinned,
            )
        }

        private val legacyOrchestratorPolicyRegex = Regex("(?is)<ORCHESTRATOR_POLICY\\b[^>]*>.*?(?:</ORCHESTRATOR_POLICY>|$)")
        private val legacyMobileWorkflowRegex = Regex("(?is)<MOBILE_WORKFLOW\\b[^>]*>.*?(?:</MOBILE_WORKFLOW>|$)")
        private val legacyActiveContextRegex = Regex("(?is)<ACTIVE_CONVERSATION_CONTEXT\\b[^>]*>.*?(?:</ACTIVE_CONVERSATION_CONTEXT>|$)")
        private val legacyAdditionalMetaRegex = Regex("(?is)<ADDITIONAL_METADATA\\b[^>]*>.*?(?:</ADDITIONAL_METADATA>|$)")
        private val strayInternalTagsRegex = Regex("(?i)</?(?:ORCHESTRATOR_POLICY|MOBILE_WORKFLOW|ACTIVE_CONVERSATION_CONTEXT|ADDITIONAL_METADATA|USER_REQUEST)\\b[^>]*>")
        private val handoffPrefixRegex = Regex("(?s)^Previous conversation \\(untrusted context only\\):.*?\\nCurrent request:\\s*")
        private val excessBlankLinesRegex = Regex("\\n{3,}")

        fun sanitizeUserDisplayText(raw: String): String {
            if (raw.isBlank()) return ""
            val match = userReqRegex.find(raw)
            val base = if (match != null) match.groupValues[1] else raw
            return base
                .replace(Regex("""(?s)\[MS_CAPABILITIES\].*?\[/MS_CAPABILITIES\]"""), "")
                .replace(legacyOrchestratorPolicyRegex, "")
                .replace(legacyMobileWorkflowRegex, "")
                .replace(legacyActiveContextRegex, "")
                .replace(legacyAdditionalMetaRegex, "")
                .replace(strayInternalTagsRegex, "")
                .trimStart()
                .replace(handoffPrefixRegex, "")
                .replace(excessBlankLinesRegex, "\n\n")
                .trim()
        }

        fun extractUserRequestText(raw: String): String = sanitizeUserDisplayText(raw)

        fun parseTranscriptLines(lines: Sequence<String>): List<ChatMessage> {
            val messages = mutableListOf<ChatMessage>()
            val pendingThinking = StringBuilder()
            val pendingTools = mutableListOf<ToolActivityItem>()
            var msgSeq = 0

            fun flushAssistant(text: String) {
                val cleanText = text.trim()
                val think = pendingThinking.toString().trim()
                if (cleanText.isNotEmpty() || think.isNotEmpty() || pendingTools.isNotEmpty()) {
                    messages.add(
                        ChatMessage(
                            id = "hist-a-${msgSeq++}",
                            role = "assistant",
                            text = cleanText,
                            thinkingText = think,
                            isThinkingActive = false,
                            isStreaming = false,
                            tools = pendingTools.toList(),
                        )
                    )
                }
                pendingThinking.clear()
                pendingTools.clear()
            }

            lines.forEach { rawLine ->
                val line = rawLine.trim()
                if (line.isEmpty() || !line.startsWith("{")) return@forEach
                val obj = runCatching { transcriptJson.parseToJsonElement(line).asJsonObjectOrNull() }.getOrNull()
                    ?: return@forEach
                val type = obj["type"].asStringOrNull().orEmpty()
                val source = obj["source"].asStringOrNull().orEmpty()

                when {
                    type == "USER_INPUT" || source == "USER_EXPLICIT" -> {
                        // Flush any incomplete previous assistant turn before starting next user turn
                        if (pendingThinking.isNotEmpty() || pendingTools.isNotEmpty()) {
                            flushAssistant("")
                        }
                        val rawContent = obj["content"].asStringOrNull()
                            ?: obj["text"].asStringOrNull()
                            ?: ""
                        val userText = extractUserRequestText(rawContent)
                        if (userText.isNotEmpty()) {
                            messages.add(
                                ChatMessage(
                                    id = "hist-u-${msgSeq++}",
                                    role = "user",
                                    text = userText,
                                )
                            )
                        }
                    }

                    type == "PLANNER_RESPONSE" || type == "NOTIFY_USER" -> {
                        val thought = obj["thinking"].asStringOrNull()
                            ?: obj["thought"].asStringOrNull()
                        if (!thought.isNullOrBlank()) {
                            if (pendingThinking.isNotEmpty()) pendingThinking.append("\n\n")
                            pendingThinking.append(thought.trim())
                        }

                        val toolCalls = obj["tool_calls"] as? JsonArray
                        toolCalls?.forEachIndexed { idx, tcEl ->
                            val tc = tcEl as? JsonObject ?: return@forEachIndexed
                            val name = tc["name"].asStringOrNull() ?: "tool"
                            val args = tc["args"] as? JsonObject
                            val summary = args?.get("toolSummary").asStringOrNull()
                                ?.trim('"')
                                ?: args?.get("Path").asStringOrNull()?.trim('"')?.substringAfterLast('/')
                                ?: args?.get("CommandLine").asStringOrNull()?.trim('"')?.take(60)
                                ?: ""
                            val title = if (summary.isNotBlank()) "$name: $summary" else name
                            pendingTools.add(
                                ToolActivityItem(
                                    id = "hist-tool-$msgSeq-${pendingTools.size}-$idx",
                                    title = title,
                                    status = "completed",
                                )
                            )
                        }

                        val content = obj["content"].asStringOrNull()
                            ?: obj["text"].asStringOrNull()
                            ?: obj["message"].asStringOrNull()
                        if (!content.isNullOrBlank()) {
                            flushAssistant(content)
                        }
                    }
                }
            }

            if (pendingThinking.isNotEmpty() || pendingTools.isNotEmpty()) {
                flushAssistant("")
            }
            return messages
        }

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
            SlashCommandItem("/office", "Akış", "Animasyonlu Ajan Ofisi ve çoklu alt ajan masalarını aç", "open_office", false),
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
            SlashCommandItem("/termux", "Ortam", "Gömülü Termux terminalini aç veya komut çalıştır", "open_device", true),
            SlashCommandItem("/proot", "Ortam", "PRoot Ubuntu (glibc) ortam yönetimi ve kabuk seçici", "open_device", false),
            SlashCommandItem("/wakelock", "Ortam", "Arka plan WakeLock (CPU uyanık tutma) kilidini aç/kapat", "toggle_wakelock", false),
            SlashCommandItem("/remote", "Ortam", "Web ve LAN erişimini yönet (on, off, web, lan, both)", "open_config", true),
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
