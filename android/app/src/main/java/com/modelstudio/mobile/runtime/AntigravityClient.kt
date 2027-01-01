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

/** Antigravity owns the ACP process, Google session and protocol events exclusively. */
class AntigravityClient internal constructor(
    private val cliDir: File,
    private val homeDir: File,
    private val acpLogFile: File,
    private val binary: () -> File,
    private val prepareSandbox: () -> Unit,
    private val ensureAgentDefaults: () -> Unit,
    private val readConfig: () -> ConfigResponse,
    private val buildEnvironment: () -> Map<String, String>,
    private val readWorkspaceContextStore: () -> WorkspaceContextStore,
    private val findNativeSwarmSkillPath: () -> String?,
    private val _events: MutableSharedFlow<EmbeddedRuntimeEvent>,
) {
    private val json = Json { isLenient = true }
    @Volatile private var sessions: AcpSessions? = null
    internal val remoteSessions get() = sessions?.remote.orEmpty()
    internal fun forget(ids: Collection<String>) {
        liveSessions.removeAll(ids.toSet())
        sessions?.forget(ids)
    }
    internal suspend fun syncSessions(cwd: String) = sessions?.sync(cwd) == true
    internal suspend fun forkSession(id: String, cwd: String): JsonObject? {
        val directory = sessions ?: return null
        val result = directory.fork(sessionParams(cwd, id)) ?: return null
        check(sessions === directory)
        liveSessions.add(requireNotNull(result["sessionId"].asStringOrNull()))
        return result
    }

    internal suspend fun loadRemote(id: String, cwd: String): List<ChatMessage> {
        val directory = sessions ?: return emptyList()
        if (directory.remote.none { it.id == id && it.workspacePath == cwd }) return emptyList()
        val result = directory.restore(id, sessionParams(cwd, id), true)
        check(sessions === directory)
        liveSessions.add(id)
        return result.second
    }
    @Volatile private var acpProcess: Process? = null
    @Volatile private var stdinWriter: BufferedWriter? = null
    @Volatile private var googleAuthMethod: String? = null
    @Volatile private var signedInThisProcess = false
    @Volatile private var authenticationRequired = false
    private val exchange = AcpExchange(::sendRawJson)
    private val promptKeys get() = exchange.promptKeys
    internal val sessionPermissions = SessionPermissions()
    private val pendingPermissions = ConcurrentHashMap<String, JsonPrimitive>()
    @Volatile private var additionalDirectoriesSupported = false
    private val liveSessions get() = exchange.liveSessions
    fun hasSession(id: String) = isInitialized && id in liveSessions
    fun permissionPending(id: String) = pendingPermissions.containsKey(id)
    private val acpStartMutex = Mutex()
    private val signInMutex = Mutex()
    private var readerJob: Job? = null

    @Volatile
    private var stoppingIntentionally: Boolean = false

    @Volatile
    var isInitialized: Boolean = false
        private set

    fun isAcpProcessAlive(): Boolean = acpProcess?.isAlive == true && isInitialized

    fun hasSavedOAuthToken(): Boolean {
        if (authenticationRequired) return false
        if (signedInThisProcess) return true
        val tok = File(cliDir, "antigravity-oauth-token")
        if (!tok.isFile || tok.length() <= 16L) return false
        val body = runCatching { tok.readText(Charsets.UTF_8).trim() }.getOrDefault("")
        return body.length > 16 && body != "{}"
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

            val executable = binary()
            check(executable.isFile && executable.canExecute()) {
                uiText("Önce Antigravity CLI paketini kurun veya onarın.")
            }
            val cmd = listOf(
                executable.absolutePath,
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

            val failureDetail = java.util.concurrent.atomic.AtomicReference("")
            readerJob = scope.launch(Dispatchers.IO) {
                val stdout = BufferedReader(InputStreamReader(proc.inputStream, Charsets.UTF_8))
                launch(Dispatchers.IO) {
                    val stderr = BufferedReader(InputStreamReader(proc.errorStream, Charsets.UTF_8))
                    try {
                        while (true) {
                            val message = stderr.readLine() ?: break
                            if (message.contains("error", true) || message.contains("fatal", true) ||
                                message.contains("denied", true) || message.contains("unknown flag", true)) {
                                failureDetail.set(SecretRedactor.redact(message.take(512)).substringBefore("http").take(180))
                            }
                            _events.tryEmit(EmbeddedRuntimeEvent.LogLine)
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
                    // An EOF or a reader failure is a disconnect even if the CLI is still running.
                    val code = runCatching {
                        if (!proc.waitFor(300, TimeUnit.MILLISECONDS)) proc.destroyForcibly()
                        DevicePrivilegeEngine.waitForProcessExit(proc, 2L) ?: -1
                    }.getOrDefault(-1)
                    if (acpProcess === proc && !stoppingIntentionally) {
                        isInitialized = false
                        sessions = null
                        exchange.disconnect("ACP exited ($code) " + failureDetail.get())
                        pendingPermissions.clear()
                        sessionPermissions.clear()
                        _events.emit(EmbeddedRuntimeEvent.ProcessExited(code))
                    }
                }
            }

            val initParams = buildJsonObject {
                put("protocolVersion", 1)
                putJsonObject("clientInfo") {
                    put("name", "model-studio")
                    put("version", com.modelstudio.mobile.BuildConfig.VERSION_NAME)
                }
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
                val init = res.asJsonObjectOrNull() ?: error("Invalid ACP initialize response")
                require((init["protocolVersion"].asIntOrNull() ?: 1) == 1) { "Unsupported ACP protocol" }
                googleAuthMethod = googleMethod(init)
                additionalDirectoriesSupported = StudioRuntime.supportsAdditionalDirectories(res)
                sessions = AcpSessions({ method, params ->
                    val timeout = if (method == "session/load" || method == "session/resume") 120_000L else 30_000L
                    sendRpc(method, params, timeoutMs = timeout)
                }, { acpProcess === proc && proc.isAlive }).also { it.initialize(res) }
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
            exchange.reply(idVal, obj)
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
                            ?: title.removePrefix("Run ").substringBefore(':').substringBefore(' ')),
                        params["sessionId"].asStringOrNull()?.let(promptKeys::get)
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
            if (method == "session/update" && sessions?.intercept(params) == true) return
            _events.emit(EmbeddedRuntimeEvent.AcpNotification(method, params, params["sessionId"].asStringOrNull()?.let(promptKeys::get)))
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
        val origin = acpProcess
        return try {
            exchange.sendRpc(method, params, timeoutMs)
        } catch (err: AcpFailure) {
            if (origin === acpProcess && err.needsSignIn()) {
                authenticationRequired = true
                signedInThisProcess = false
            }
            throw err
        }
    }

    /**
     * Triggers official Google OAuth sign-in inside embedded libagy.so.
     * libagy.so starts its loopback callback server and invokes `xdg-open <Google URL>`,
     * which our bundled libxdg_open.so forwards to Chrome Custom Tabs!
     */
    suspend fun authenticateGoogle(scope: CoroutineScope): JsonElement = signInMutex.withLock {
        ensureAcpStarted(scope)
        val proc = checkNotNull(acpProcess)
        val authId = googleAuthMethod ?: error(uiText("Antigravity CLI güncelle / onar"))
        try {
            val result = sendRpc("authenticate", buildJsonObject { put("methodId", authId) }, timeoutMs = 0L)
            currentCoroutineContext().ensureActive()
            check(acpProcess === proc && proc.isAlive) { uiText("ACP başlatılırken durduruldu.") }
            signedInThisProcess = true
            authenticationRequired = false
            result
        } catch (cancel: CancellationException) {
            // ACP does not define a cancellation method for authenticate. Close that login's
            // callback listener before the next attempt. Never touch a replacement process.
            withContext(NonCancellable + Dispatchers.IO) {
                acpStartMutex.withLock {
                    if (acpProcess === proc && promptKeys.isEmpty()) stopAcp()
                }
            }
            throw cancel
        }
    }

    suspend fun logout(): Boolean = withContext(Dispatchers.IO) {
        val tok = File(cliDir, "antigravity-oauth-token")
        signedInThisProcess = false
        authenticationRequired = true
        stopAcp()
        val staleFiles = listOf(
            File(cliDir, "cache/acp-auth-state.json"),
            File(cliDir, "jetski-cli-oauth-token"),
        )
        staleFiles.forEach { file -> runCatching { if (file.exists()) file.delete() } }
        if (tok.exists() && !tok.delete()) return@withContext false
        true
    }

    private suspend fun sessionParams(cwd: String, sessionId: String? = null): JsonObject = withContext(Dispatchers.IO) {
        val dirs = if (additionalDirectoriesSupported) readWorkspaceContextStore().extraWorkspaceDirs[cwd].orEmpty()
            .filter { it != cwd && File(it).isDirectory }.distinct() else emptyList()
        StudioRuntime.buildSessionParams(cwd, sessionId, dirs)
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
        val directory = checkNotNull(sessions)
        val result = directory.restore(sessionId, sessionParams(cwd, sessionId))
        check(sessions === directory)
        liveSessions.add(sessionId)
        return result.first
    }

    suspend fun sendPrompt(
        scope: CoroutineScope,
        sessionId: String,
        text: String,
        images: List<AttachedImage> = emptyList(),
        files: List<AttachedFile> = emptyList(),
        extraDirs: List<String> = emptyList(),
        capabilities: String = "",
        turnKey: String? = null,
        measureAttachment: (Int) -> Unit = {},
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
                val excerpts = mutableMapOf<String, String>()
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
                            val previous = excerpts.putIfAbsent(content, f.localPath)
                            if (previous != null) {
                                appendLine("[Same content as $previous]")
                                return@forEach
                            }
                            appendLine("```")
                            val excerpt = content.take(12_000)
                            measureAttachment(excerpt.length)
                            appendLine(excerpt)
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
                StudioRuntime.enrichPromptForMobileSkills(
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

        if (turnKey != null) check(promptKeys.putIfAbsent(sessionId, turnKey) == null)
        try {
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
        } finally {
            if (turnKey != null) promptKeys.remove(sessionId, turnKey)
        }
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
            val pb = ProcessBuilder(binary().absolutePath, "models")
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
            StudioRuntime.parseModelsCliOutput(outBuilder.toString())
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            emptyList()
        }
    }

    @Synchronized
    fun stopAcp() {
        stoppingIntentionally = true
        try {
            isInitialized = false
            googleAuthMethod = null
            readerJob?.cancel()
            readerJob = null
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
            runCatching { stdinWriter?.close() }
            sessions = null
            stdinWriter = null
            pendingPermissions.clear()
            sessionPermissions.clear()
            exchange.disconnect("ACP stopped")
        } finally {
            stoppingIntentionally = false
        }
    }
}

internal fun googleMethod(init: JsonObject): String? {
    val advertised = init["authMethods"] as? JsonArray ?: return "oauth-personal"
    val methods = advertised.mapNotNull { it.asJsonObjectOrNull()?.get("id").asStringOrNull() }
    return listOf("oauth-personal", "google-oauth", "oauth-google").firstOrNull { it in methods }
}
