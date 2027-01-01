package com.modelstudio.mobile.studio

import com.modelstudio.mobile.uiText

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.modelstudio.mobile.data.*
import com.modelstudio.mobile.runtime.StudioRuntime
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.security.KeyStore
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.*
import javax.crypto.spec.GCMParameterSpec
import kotlin.concurrent.thread
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal class SecretStore(context: Context) {
    private val prefs = context.getSharedPreferences("studio.keys",Context.MODE_PRIVATE)
    @Synchronized
    internal fun key(alias: String = "studio-api-v1"): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return store.getKey(alias,null) as? SecretKey ?: KeyGenerator.getInstance("AES","AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }
    fun has(a: Agent) = prefs.contains(a.name)
    fun save(a: Agent, value: String) {
        if (value.isBlank()) {
            check(prefs.edit().remove(a.name).commit())
            return
        }
        require(value.trim().all { it.code in 33..126 })
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key())
        cipher.updateAAD(a.name.toByteArray())
        val bytes = cipher.iv + cipher.doFinal(value.trim().toByteArray())
        check(prefs.edit().putString(a.name,Base64.getEncoder().encodeToString(bytes)).commit())
    }
    fun read(a: Agent): String {
        val bytes = Base64.getDecoder().decode(requireNotNull(prefs.getString(a.name,null)))
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,bytes,0,12))
        cipher.updateAAD(a.name.toByteArray())
        return String(cipher.doFinal(bytes,12,bytes.size-12),Charsets.UTF_8)
    }
}
internal data class Answer(val text: String, val cost: Long? = 0, val tokens: Long? = null, val incomplete: Boolean = false, val workspaceEdits: List<Edit> = emptyList())
internal fun apiAnswer(a: Agent, p: Profile, body: JsonObject): Answer {
    if (a == Agent.OPENCODE) {
        val answer = openCodeResponse(body)
        val truncated = ((body["choices"] as? JsonArray)?.firstOrNull() as? JsonObject)?.str("finish_reason") == "length"
        val usage = body["usage"] as? JsonObject
        if (usage?.get("prompt_tokens").asLongOrNull() == null || usage?.get("completion_tokens").asLongOrNull() == null)
            return Answer(answer.text, null, incomplete=truncated)
        return Answer(answer.text, p.cost(answer.inputTokens,answer.outputTokens),answer.inputTokens+answer.outputTokens,truncated)
    }
    val texts = if (a == Agent.CLAUDE) (body["content"] as? JsonArray).orEmpty()
        else (body["output"] as? JsonArray).orEmpty().flatMap {
            ((it as? JsonObject)?.get("content") as? JsonArray).orEmpty()
        }
    val result = texts.mapNotNull { (it as? JsonObject)?.str("text") }.joinToString("\n")
    val usage = body["usage"] as? JsonObject
    val input = usage?.get("input_tokens").asLongOrNull()
    val output = usage?.get("output_tokens").asLongOrNull()
    val incomplete = body.str("stop_reason") == "max_tokens" || body.str("status") == "incomplete"
    val answer = if (incomplete) uiText("Yanıt sınırında kesildi. Görevi küçültün.\n{0}", result) else result
    return if (input == null || output == null) Answer(answer,null, incomplete = incomplete)
        else Answer(answer,p.cost(input,output),input+output,incomplete)
}
private val rejectedModel = Regex("""(?i)The '([^']+)' model is not supported when using Codex with a ChatGPT account""")

internal fun readableCliError(message: String): String {
    val model = rejectedModel.find(message)?.groupValues?.get(1)
    return if (model != null) uiText("ChatGPT hesabıyla “{0}” kullanılamıyor. Codex model listesini yenileyip erişilebilir bir model seçin.", clean(model))
    else clean(message).take(360)
}

internal fun cliFailure(code: Int, stdout: String, stderr: String): String {
    val lines = (stdout.lineSequence() + stderr.lineSequence()).map { it.trim() }.filter { it.isNotEmpty() }
    var error = ""
    var plain = ""
    for (line in lines) {
        if (!line.startsWith("{")) {
            plain = line
            continue
        }
        val event = obj(line) ?: continue
        val nested = event["error"] as? JsonObject
        val detail = nested?.str("message").orEmpty().ifBlank {
            if (event.str("type") in setOf("error", "turn.failed")) event.str("message")
            else event.str("error")
        }
        if (detail.isNotBlank()) error = detail
    }
    return readableCliError(error.ifBlank { plain }).ifBlank { "CLI ($code)" }
}

internal fun codexAnswer(output: String): Answer {
    var message = ""
    var failure = ""
    var tokens: Long? = null
    for (line in output.lineSequence()) {
        val e = obj(line) ?: continue
        when (e.str("type")) {
            "item.completed" -> {
                val item = e["item"] as? JsonObject ?: continue
                if (item.str("type") == "agent_message") message = item.str("text").ifBlank {message}
            }
            "turn.completed" -> (e["usage"] as? JsonObject)?.let {
                tokens = (it["input_tokens"].asLongOrNull() ?: 0) + (it["output_tokens"].asLongOrNull() ?: 0)
            }
            "turn.failed","error" -> failure = (e["error"] as? JsonObject)?.str("message") ?: e.str("message")
        }
    }
    check(message.isNotBlank()) { readableCliError(failure).ifBlank { uiText("Codex yanıtı alınamadı.") } }
    return Answer(message,tokens=tokens)
}
internal fun claudeCliAnswer(output: String): Answer {
    var message = ""
    var failure = ""
    var tokens: Long? = null
    for (line in output.lineSequence()) {
        val e = obj(line) ?: continue
        when (e.str("type")) {
            "result" -> {
                val res = e.str("result")
                if (e["is_error"].asBooleanOrNull() == true) {
                    failure = res.ifBlank { failure }
                } else if (res.isNotBlank()) {
                    message = res
                }
                (e["usage"] as? JsonObject)?.let { u ->
                    val tot = (u["input_tokens"].asLongOrNull() ?: 0L) + (u["output_tokens"].asLongOrNull() ?: 0L)
                    if (tot > 0L) tokens = tot
                }
            }
            "assistant" -> {
                val msg = e["message"] as? JsonObject
                val content = msg?.get("content") as? JsonArray
                val chunk = content.orEmpty().mapNotNull { el ->
                    val b = el as? JsonObject ?: return@mapNotNull null
                    if (b.str("type") == "text") b.str("text").takeIf { it.isNotBlank() } else null
                }.joinToString("\n")
                if (chunk.isNotBlank()) message = if (message.isBlank()) chunk else "$message\n$chunk"
            }
            "error" -> failure = (e["error"] as? JsonObject)?.str("message") ?: e.str("message")
        }
    }
    if (message.isBlank()) {
        val single = obj(output.trim())
        if (single != null) {
            val res = single.str("result")
            if (single["is_error"].asBooleanOrNull() == true) failure = res
            else if (res.isNotBlank()) message = res
        } else if (failure.isBlank() && output.trim().isNotBlank() && !output.trim().startsWith("{")) {
            message = output.trim()
        }
    }
    check(message.isNotBlank()) { clean(failure.take(360)).ifBlank { uiText("Claude CLI yanıtı alınamadı.") } }
    return Answer(message, tokens = tokens)
}

internal fun requestedProfile(profile: Profile, model: String): Profile {
    if (model.isBlank()) return profile
    require(model.matches(Regex("[A-Za-z0-9_][A-Za-z0-9_:./-]{0,159}"))) { uiText("Geçersiz model kimliği") }
    require(!profile.api || model == profile.model) {
        uiText("Bu API modeli için fiyat doğrulanmadı. Modeli ve fiyatı profilinizde ayarlayın.")
    }
    return profile.copy(model=model)
}

internal fun teamAgyArgs(mode: String?): List<String> = when (mode) {
    "default" -> emptyList()
    "auto", "accept-edits" -> listOf("--mode", mode)
    else -> listOf("--mode", "plan")
}

internal fun teamClaudeMode(mode: String?) =
    mode?.takeIf { it in setOf("plan", "default", "acceptEdits", "bypassPermissions") } ?: "dontAsk"

internal fun teamClaudeArgs(model: String, effort: String?, mode: String? = null): List<String> {
    val args = mutableListOf(
        "-p",
        "--output-format",
        "stream-json", "--verbose",
        "--permission-mode",
        teamClaudeMode(mode),
    )
    if (mode == null) {
        args.addAll(listOf("--tools", ""))
    }
    val safeModel = model.trim().takeIf { it.matches(Regex("[A-Za-z0-9_][A-Za-z0-9_:./-]*")) }
    if (safeModel != null) {
        args.addAll(listOf("--model", safeModel))
    }
    if (!effort.isNullOrBlank()) {
        args.addAll(listOf("--effort", effort))
    }
    return args
}

internal fun teamCodexArgs(model: String, effort: String?, mode: String? = null): List<String> {
    val sandbox = mode?.takeIf { it in setOf("workspace-write", "danger-full-access") } ?: "read-only"
    val shellEnabled = sandbox != "read-only"
    val args = mutableListOf(
        "exec",
        "--json",
        "--ephemeral",
        "--sandbox", sandbox,
        "-c", "sandbox_mode=\"$sandbox\"",
        "-c", "approval_policy=\"never\"",
        "-c", "features.shell_tool=$shellEnabled",
        "-c", "features.multi_agent=false",
        "-c",
        "features.use_linux_sandbox_bwrap=false",
        "--skip-git-repo-check",
    )
    if (model.isNotBlank()) args.addAll(listOf("--model", model))
    if (effort != null) args.addAll(listOf("-c", "model_reasoning_effort=\"$effort\""))
    return args
}

internal class Engines(context: Context, private val runtime: StudioRuntime) {
    val packages = Packages(runtime.termuxManager) { runtime.controlEnvForProot() }
    val processes = CliProcesses()
    val keys = SecretStore(context)
    val scratch = File(context.cacheDir,"studio-runtime").apply { mkdirs() }
    val liveCatalog = LiveModelCatalog(context, this)
    private val codexAccount = File(packages.accountDir(Agent.CODEX),".codex/auth.json")
    private val client = OkHttpClient.Builder().followRedirects(false).retryOnConnectionFailure(false)
        .callTimeout(0,TimeUnit.SECONDS).readTimeout(0,TimeUnit.SECONDS).build()
    fun refreshConnections() = client.connectionPool.evictAll()
    fun hasCodexCliAuth(): Boolean {
        if (!codexAccount.isFile || codexAccount.length() <= 2L) return false
        val raw = runCatching { codexAccount.readText(Charsets.UTF_8) }.getOrNull() ?: return false
        val root = obj(raw) ?: return false
        if (root.str("OPENAI_API_KEY").isNotBlank()) return true
        val tokens = root["tokens"] as? JsonObject
        if (tokens != null && listOf("access_token", "id_token", "refresh_token").any { tokens.str(it).isNotBlank() }) {
            return true
        }
        return root.str("access_token").isNotBlank() || root.str("refresh_token").isNotBlank()
    }
    fun hasOpenCodeCliAuth(): Boolean {
        val dir = packages.accountDir(Agent.OPENCODE)
        val candidates = listOf(
            File(dir, ".local/share/opencode/auth.json"),
            File(dir, ".config/opencode/auth.json"),
        )
        return candidates.any { file ->
            file.isFile && file.length() > 2L && runCatching {
                obj(file.readText(Charsets.UTF_8))?.isNotEmpty() == true
            }.getOrDefault(false)
        }
    }
    fun hasClaudeCliAuth(): Boolean {
        val dir = packages.accountDir(Agent.CLAUDE)
        val claudeJsonRaw = runCatching {
            File(dir, ".claude.json").takeIf { it.isFile && it.length() > 2L }?.readText(Charsets.UTF_8)
        }.getOrNull()
        val credentialFiles = listOf(
            File(dir, ".claude/.credentials.json"),
            File(dir, ".claude/credentials.json"),
            File(dir, ".config/claude/credentials.json"),
            File(dir, ".config/claude-code/auth.json"),
        )
        val credRaw = credentialFiles.firstOrNull { it.isFile && it.length() > 2L }?.let { file ->
            runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
        }
        return ClaudeQuotaParser.parseAccountFiles(claudeJsonRaw, credRaw).connected
    }
    fun ready(a: Agent, p: Profile) = when {
        p.api -> (a in setOf(Agent.CODEX,Agent.CLAUDE) || (a == Agent.OPENCODE && openCodeCatalog[p.model]?.api == true)) && keys.has(a)
        a == Agent.OPENCODE -> validOpenCodeModel(p.model) && packages.ready(a)
        a == Agent.AGY -> runtime.isBinaryReady() && runtime.agy.hasSavedOAuthToken()
        a == Agent.CODEX -> packages.ready(a) && hasCodexCliAuth()
        a == Agent.CLAUDE -> packages.ready(a) && hasClaudeCliAuth()
        else -> false
    }
    suspend fun generate(a: Agent, p: Profile, question: String, options: AgentRunOptions = AgentRunOptions(),
                         feed: TeamCliFeed? = null): Answer = withContext(Dispatchers.IO) {
        val effectiveProfile = requestedProfile(p, options.model)
        if ((a == Agent.OPENCODE || options.stage == AgentStage.SUBAGENT) && options.effort.isNotBlank() && a != Agent.AGY) {
            require(UnifiedProviderParser.normalizeEffortForProvider(a,options.effort) == options.effort) {
                uiText("Bu sağlayıcıda istenen efor desteklenmiyor: {0}", options.effort)
            }
        }
        if (effectiveProfile.api) return@withContext paid(a, effectiveProfile, question, options)
        val cwd = options.workspaceDir?.takeIf { it.isDirectory } ?: File(scratch, a.name).apply { mkdirs() }
        require(options.images.isEmpty() || a == Agent.CODEX || (a == Agent.OPENCODE && openCodeCatalog[effectiveProfile.model]?.images == true)) {
            uiText("Görsel için Codex CLI veya görsel destekli bir API modeli seçin.")
        }
        val safeModel = effectiveProfile.model.trim().takeIf { it.matches(Regex("[A-Za-z0-9_][A-Za-z0-9_:./-]*")) }
        val modelArgs = if (safeModel != null) listOf("--model", safeModel) else emptyList()
        val safeEffort = UnifiedProviderParser.normalizeEffortForProvider(a, options.effort)
        val pb = when (a) {
            Agent.OPENCODE -> {
                val args = openCodeArgs(effectiveProfile.model, options.workMode, safeEffort).toMutableList()
                for (img in options.images) {
                    val file = File.createTempFile("team-", "." + img.mime.substringAfter('/'), cwd)
                    file.writeBytes(android.util.Base64.decode(img.data, android.util.Base64.DEFAULT))
                    args.addAll(listOf("--file", file.absolutePath))
                }
                packages.launch(a, cwd, args)
            }
            Agent.CODEX -> {
                val args = teamCodexArgs(effectiveProfile.model, safeEffort, options.workMode).toMutableList()
                options.images.forEach { img ->
                    val file = File.createTempFile("team-", "."+img.mime.substringAfter('/'), cwd)
                    file.writeBytes(android.util.Base64.decode(img.data, android.util.Base64.DEFAULT))
                    args.addAll(listOf("--image", file.absolutePath))
                }
                args.add("-")
                packages.launch(a, cwd, args)
            }
            Agent.CLAUDE -> {
                val args = teamClaudeArgs(effectiveProfile.model, safeEffort, options.workMode)
                packages.launch(a, cwd, args)
            }
            Agent.AGY -> {
                check(question.toByteArray().size < 110000) { uiText("Bağlam çok büyük. Daha az dosya seçin.") }
                runtime.newAgyProcess(teamAgyArgs(options.workMode) + listOf("--print-timeout", "0") + modelArgs + listOf("-p", question))
                    .directory(cwd).redirectErrorStream(false)
            }
        }
        val daemon = coroutineContext[com.modelstudio.mobile.runtime.CliRun]
        val output = if (daemon != null) daemon.teamOutput(a, pb, if (a == Agent.AGY) "" else question, feed)
            else runCli(pb, if (a != Agent.AGY) question else null,
            idleTimeoutNs = if (a == Agent.AGY) 0L else DEFAULT_CLI_IDLE_TIMEOUT_NS, feed = feed, processes = processes)
        feed?.checkFinished()
        when (a) {
            Agent.OPENCODE -> openCodeAnswer(output)
            Agent.CODEX -> codexAnswer(output)
            Agent.CLAUDE -> claudeCliAnswer(output)
            Agent.AGY -> Answer(output.trim())
        }
    }

    private suspend fun paid(a: Agent, p: Profile, question: String, options: AgentRunOptions = AgentRunOptions()): Answer {
        require(a in setOf(Agent.CODEX,Agent.CLAUDE,Agent.OPENCODE))
        val claude = a == Agent.CLAUDE
        val key = keys.read(a)
        val safeEffort = UnifiedProviderParser.normalizeEffortForProvider(a, options.effort)
        val request = Request.Builder()
        val body = if (a == Agent.OPENCODE) openCodeRequest(request,key,p.model,options.effort,
            options.systemPrompt,question,options.images) else buildJsonObject {
            put("model", p.model)
            if (claude) {
                request.url("https://api.anthropic.com/v1/messages").header("x-api-key", key).header("anthropic-version", "2023-06-01")
                put("max_tokens", 16384)
                if (options.systemPrompt.isNotBlank()) put("system", options.systemPrompt)
                if (safeEffort != null) {
                    putJsonObject("output_config") { put("effort", safeEffort) }
                }
                put("messages", teamInput(question,options.images,true))
            } else {
                request.url("https://api.openai.com/v1/responses").header("Authorization", "Bearer $key")
                put("input", teamInput(question,options.images,false))
                if (options.systemPrompt.isNotBlank()) put("instructions", options.systemPrompt)
                if (safeEffort != null) {
                    putJsonObject("reasoning") { put("effort", safeEffort) }
                }
                put("max_output_tokens", 16384)
                put("store", false)
            }
        }
        val call = client.newCall(request.post(body.toString().toRequestBody("application/json".toMediaType())).build())
        return suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: java.io.IOException) { cont.resumeWithException(e) }
                override fun onResponse(call: Call, response: Response) {
                    val answer = try {
                        response.use {
                            ApiRateLimitStore.record(a, it.headers)
                            if (!it.isSuccessful) throw HttpFailure(it.code)
                            val data = obj(it.body?.string().orEmpty()) ?: error(uiText("Geçersiz API yanıtı"))
                            apiAnswer(a, p, data)
                        }
                    } catch (e: Exception) { cont.resumeWithException(e); return }
                    cont.resume(answer)
                }
            })
        }
    }
}

internal class HttpFailure(val code: Int) : Exception("HTTP $code • " + when(code) {
    401,403 -> uiText("API anahtarını ve yetkiyi kontrol edin.")
    429 -> uiText("Kota veya hız sınırı.")
    400,404 -> uiText("Model kimliğini ve istek ayarlarını kontrol edin.")
    else -> uiText("Sağlayıcı isteği tamamlayamadı.")
})

internal class CliProcesses {
    private val active = mutableSetOf<Process>()
    private var closed = false

    fun track(proc: Process) {
        synchronized(this) {
            if (!closed) {
                active.add(proc)
                return
            }
        }
        terminate(proc)
        throw kotlinx.coroutines.CancellationException("CLI lifecycle ended")
    }

    fun release(proc: Process) {
        synchronized(this) { active.remove(proc) }
        terminate(proc)
    }

    fun cancelAll() = synchronized(this) { active.toList().also { active.clear() } }.forEach(::terminate)

    fun close() {
        val pending = synchronized(this) {
            closed = true
            active.toList().also { active.clear() }
        }
        pending.forEach(::terminate)
    }
}

internal suspend fun runCli(
    pb: ProcessBuilder,
    input: String?,
    idleTimeoutNs: Long = DEFAULT_CLI_IDLE_TIMEOUT_NS,
    feed: TeamCliFeed? = null,
    processes: CliProcesses = CliProcesses(),
): String = withContext(Dispatchers.IO) {
    ensureActive()
    val proc = pb.start()
    processes.track(proc)
    val out = StringBuffer()
    val err = StringBuffer()
    val lastActivityNs = AtomicLong(System.nanoTime())
    val readError = java.util.concurrent.atomic.AtomicReference<Exception?>(null)
    fun shouldRetainTeamLine(line: String, currentSize: Int): Boolean {
        if (currentSize <= 2 * 1024 * 1024) return true
        val trimmed = line.trimStart()
        if (!trimmed.startsWith('{')) return currentSize <= 12 * 1024 * 1024
        val event = obj(trimmed) ?: return false
        return when (event.str("type")) {
            "turn.completed", "turn.failed", "error", "result", "assistant", "text", "step_finish" -> true
            "item.completed" -> (event["item"] as? JsonObject)?.str("type") == "agent_message"
            else -> false
        }
    }
    fun drain(stream: java.io.InputStream, target: StringBuffer) = thread(isDaemon = true) {
        try {
            stream.reader(Charsets.UTF_8).use { reader ->
                reader.readCliRecordsResilient(limit = 4 * 1024 * 1024) { line ->
                    lastActivityNs.set(System.nanoTime())
                    if (target === out) {
                        feed?.accept(line)
                        if (feed == null || shouldRetainTeamLine(line, target.length)) {
                            if (target.length + line.length <= 16 * 1024 * 1024) {
                                target.append(line).append('\n')
                            }
                        }
                    } else {
                        if (openCodeQuotaDenied(line)) error(openCodeQuotaMessage())
                        if ("level=ERROR" !in line) target.append(line).append('\n')
                        if (target.length > 500000) target.delete(0, target.length - 350000)
                    }
                }
            }
        } catch (e: Exception) { readError.compareAndSet(null, e) }
    }
    fun checkStream() {
        val err = readError.get() ?: return
        if (err is CliRecordTooLarge) error(uiText("{0} CLI yanıtı boyut sınırını aştı.", "Model Studio"))
        throw err
    }
    val stdout = drain(proc.inputStream,out)
    val stderr = drain(proc.errorStream,err)
    try {
        thread(isDaemon=true) {
            runCatching { proc.outputStream.bufferedWriter().use { if (input != null) it.write(input) } }
        }
        while (proc.isAlive) {
            checkStream()
            ensureActive()
            delay(100)
            check(!shouldTimeoutCliTurn(lastActivityNs.get(), System.nanoTime(), idleTimeoutNs)) {
                val idleMin = (idleTimeoutNs / 60_000_000_000L).coerceAtLeast(1L)
                uiText("CLI uzun süre çıktı üretmediği için zaman aşımına uğradı ({0} dk sessiz)", idleMin)
            }
        }
        ensureActive()
        val code = proc.waitFor()
        stdout.join(3000)
        stderr.join(2000)
        checkStream()
        if (stdout.isAlive) {
            if (code == 0 && (feed == null || feed.isCompleted()) && out.isNotEmpty()) {
                runCatching { proc.inputStream.close() }
            } else {
                error(uiText("{0} CLI çıktısı tamamlanmadan akış kesildi.", "Model Studio"))
            }
        }
        check(code == 0) {
            if (code == 139) uiText("CLI • SIGSEGV (139). ARM64 uyumluluğunu kontrol edin.")
            else cliFailure(code, out.toString(), err.toString())
        }
        out.toString()
    } finally {
        processes.release(proc)
    }
}

internal fun terminate(proc: Process) {
    runCatching { if (proc.isAlive) proc.destroyForcibly() }.onFailure { runCatching { proc.destroy() } }
    runCatching { proc.inputStream.close() }
    runCatching { proc.errorStream.close() }
    runCatching { proc.outputStream.close() }
}
