package com.modelstudio.mobile.studio

import com.modelstudio.mobile.uiText

import com.modelstudio.mobile.data.AttachedFile
import com.modelstudio.mobile.data.AttachedImage
import com.modelstudio.mobile.data.ChatMessage
import com.modelstudio.mobile.data.asBooleanOrNull
import com.modelstudio.mobile.data.asJsonArrayOrNull
import com.modelstudio.mobile.data.asJsonObjectOrNull
import com.modelstudio.mobile.data.asLongOrNull
import com.modelstudio.mobile.data.asStringOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal sealed interface ProviderStreamEvent {
    data class SessionId(val id: String) : ProviderStreamEvent
    data class ModelObserved(val modelId: String) : ProviderStreamEvent
    /** Public summary or commentary. Empty text means activity only. */
    data class ThinkingDelta(val text: String) : ProviderStreamEvent
    data class TextDelta(val text: String, val replace: Boolean = false) : ProviderStreamEvent
    data class ToolUpdate(
        val id: String,
        val title: String,
        val status: String, // "running" | "completed" | "failed"
        val detail: String = "",
    ) : ProviderStreamEvent
    data class SubagentUpdate(
        val id: String,
        val toolCallId: String = "",
        val name: String,
        val role: String = uiText("Alt Ajan"),
        val modelName: String = "",
        val status: String, // "running" | "completed" | "failed"
        val task: String = "",
        val detail: String = "",
    ) : ProviderStreamEvent
    data class UsageUpdate(
        val inputTokens: Long,
        val outputTokens: Long,
        val costMicroUsd: Long? = null,
        val turnTotal: Boolean = false,
    ) : ProviderStreamEvent
    data class StatusText(val label: String) : ProviderStreamEvent
    data class Failure(val message: String) : ProviderStreamEvent
}

internal fun ProviderStreamEvent.UsageUpdate.windowAfter(previous: Long): Long =
    if (!turnTotal && inputTokens > 0) inputTokens + outputTokens else previous

internal data class ProviderRunResult(
    val text: String,
    val sessionId: String? = null,
    val inputTokens: Long = 0L,
    val outputTokens: Long = 0L,
    val costMicroUsd: Long? = null,
    val incomplete: Boolean = false,
    // Last inference only. The other counters describe work across the turn.
    val windowTokens: Long = inputTokens + outputTokens,
)

internal object UnifiedProviderParser {
    fun normalizeEffortForProvider(agent: Agent, raw: String): String? {
        val clean = raw.trim().lowercase()
        if (clean.isBlank() || clean in setOf("default", "auto", "varsayilan", "standart", "standard")) return null
        return when (agent) {
            Agent.CODEX, Agent.OPENCODE -> clean.takeIf { it.matches(Regex("[a-z0-9_-]{1,24}")) }
            Agent.CLAUDE -> when (clean) {
                "low", "medium", "high", "max" -> clean
                "xhigh" -> "high"
                else -> null
            }
            Agent.AGY -> clean.takeIf { it in setOf("minimal", "low", "medium", "high", "xhigh", "max") }
        }
    }

    fun buildCodexCliArgs(
        model: String,
        effort: String,
        sandbox: String,
        resumeThreadId: String?,
        prootSafe: Boolean = true,
    ): List<String> {
        val safeModel = model.trim().takeIf { it.matches(Regex("[A-Za-z0-9_][A-Za-z0-9_:./-]*")) }
        val safeEffort = effort.trim().lowercase().takeIf {
            it.matches(Regex("[a-z0-9_-]{1,24}")) && it !in setOf("default", "auto", "varsayilan")
        }
        // Preserve the selected security boundary, including inside PRoot.
        val effectiveSandbox = sandbox.trim().lowercase().takeIf {
            it in setOf("read-only", "workspace-write", "danger-full-access")
        } ?: "read-only"

        val base = if (!resumeThreadId.isNullOrBlank()) {
            mutableListOf("exec", "resume", resumeThreadId.trim(), "--json", "--skip-git-repo-check")
        } else {
            mutableListOf("exec", "--json", "--skip-git-repo-check", "--sandbox", effectiveSandbox)
        }
        if (prootSafe) {
            base.add("-c")
            base.add("sandbox_mode=\"$effectiveSandbox\"")
            // `codex exec` runs non-interactively (no TUI), so approval prompts must always be disabled.
            base.add("-c")
            base.add("approval_policy=\"never\"")
            base.add("-c")
            base.add("features.use_linux_sandbox_bwrap=false")
            // Regular chat can delegate. Team runs use the separate, approval-aware coordinator.
            base.add("-c")
            base.add("features.multi_agent=true")
        }
        if (safeModel != null) {
            base.add("--model")
            base.add(safeModel)
        }
        if (safeEffort != null) {
            base.add("-c")
            base.add("model_reasoning_effort=\"$safeEffort\"")
        }
        base.add("-")
        return base
    }

    fun buildClaudeCliArgs(
        model: String,
        permissionMode: String,
        resumeSessionId: String?,
        effort: String = "",
    ): List<String> {
        val safeModel = model.trim().takeIf { it.matches(Regex("[A-Za-z0-9_][A-Za-z0-9_:./-]*")) }
        val safePerm = permissionMode.trim().takeIf {
            it in setOf("default", "acceptEdits", "plan", "bypassPermissions")
        }
        val safeEffort = normalizeEffortForProvider(Agent.CLAUDE, effort)
        val args = mutableListOf("-p", "--output-format", "stream-json", "--verbose", "--include-partial-messages")
        if (safeModel != null) {
            args.add("--model")
            args.add(safeModel)
        }
        if (safeEffort != null) {
            args.add("--effort")
            args.add(safeEffort)
        }
        if (safePerm != null) {
            args.add("--permission-mode")
            args.add(safePerm)
        }
        if (!resumeSessionId.isNullOrBlank()) {
            args.add("--resume")
            args.add(resumeSessionId.trim())
        }
        return args
    }

    fun parseCodexStreamLine(line: String): List<ProviderStreamEvent> =
        obj(line)?.let { codexEvents(it) }.orEmpty()

    internal fun codexEvents(root: JsonObject): List<ProviderStreamEvent> {
        val type = root.str("type")
        val events = mutableListOf<ProviderStreamEvent>()

        when (type) {
            "thread.started" -> {
                val tid = root.str("thread_id").ifBlank { root.str("threadId") }
                if (tid.validStreamId()) events.add(ProviderStreamEvent.SessionId(tid))
            }
            "turn.started" -> {
                events.add(ProviderStreamEvent.StatusText(uiText("Codex yanıt hazırlıyor...")))
            }
            "item.started", "item.updated", "item.completed" -> {
                val item = root["item"].asJsonObjectOrNull() ?: return events
                val itemType = item.str("type")
                val itemId = item.str("id").ifBlank { "codex-item-${itemType.hashCode()}" }
                val rawStatus = item.str("status")
                val mappedStatus = when {
                    item["error"].asJsonObjectOrNull() != null || item.str("error").isNotBlank() -> "failed"
                    rawStatus.lowercase() in setOf("failed", "error", "cancelled", "canceled", "declined") -> "failed"
                    type == "item.completed" || rawStatus.equals("completed", ignoreCase = true) -> "completed"
                    else -> "running"
                }

                when (itemType) {
                    "reasoning" -> {
                        // The CLI's reasoning item carries a user-visible summary.
                        // Never fall back to raw_content, encrypted_content or reasoning_content.
                        val summary = if (type == "item.completed") {
                            if ("summary" in item) item["summary"].publicSummary() else cliDetail(item.str("text"))
                        } else ""
                        events.add(ProviderStreamEvent.ThinkingDelta(summary))
                        events.add(ProviderStreamEvent.StatusText(uiText("Codex düşünüyor...")))
                    }
                    "agent_message" -> {
                        val txt = item.str("text")
                        if (item.str("phase") == "commentary") {
                            if (type == "item.completed" && txt.isNotBlank())
                                events.add(ProviderStreamEvent.ThinkingDelta(cliDetail(txt)))
                        } else if (txt.isNotBlank()) {
                            events.add(ProviderStreamEvent.TextDelta(txt, replace = true))
                            events.add(ProviderStreamEvent.StatusText(uiText("Codex yazıyor...")))
                        }
                    }
                    "command_execution" -> {
                        val cmd = cliDetail(item.str("command")).ifBlank { "komut" }
                        val out = item.str("aggregated_output").ifBlank { item.str("output") }
                        val exitCode = item["exit_code"].asLongOrNull()
                        val detail = buildString {
                            append("$ ").append(cmd)
                            if (exitCode != null) append(uiText(" (çıkış: {0})", exitCode))
                            if (out.isNotBlank()) {
                                append("\n").append(clean(out).takeLast(1200))
                            }
                        }
                        val status = if (exitCode != null && exitCode != 0L) "failed" else mappedStatus
                        events.add(ProviderStreamEvent.ToolUpdate(itemId, uiText("Komut: {0}", cmd.take(64)), status, detail))
                        events.add(ProviderStreamEvent.StatusText(uiText("Komut: {0}", cmd.take(48))))
                    }
                    "file_change" -> {
                        val changesArr = item["changes"].asJsonArrayOrNull()
                        val summary = changesArr?.mapNotNull { el ->
                            val c = el.asJsonObjectOrNull() ?: return@mapNotNull null
                            val p = cliDetail(c.str("path"))
                            val k = cliDetail(c.str("kind")).take(32)
                            if (p.isNotBlank()) "${k.ifBlank { "edit" }}: $p" else null
                        }?.joinToString("\n").orEmpty()
                        val title = summary.take(64).substringBefore('\n').ifBlank { uiText("Dosya değişikliği") }
                        events.add(ProviderStreamEvent.ToolUpdate(itemId, uiText("Dosya: {0}", title), mappedStatus, summary.take(1200)))
                        events.add(ProviderStreamEvent.StatusText(uiText("Dosya düzenleniyor...")))
                    }
                    "mcp_tool_call" -> {
                        val server = cliDetail(item.str("server")).take(48)
                        val tool = cliDetail(item.str("tool")).take(80).ifBlank { "mcp" }
                        val title = if (server.isNotBlank()) "MCP $server/$tool" else "MCP: $tool"
                        val detail = item["error"].asJsonObjectOrNull()?.str("message").orEmpty()
                            .ifBlank { item.str("error") }.ifBlank { item.str("result") }
                            .ifBlank {
                                item["result"].asJsonObjectOrNull()?.get("content").asJsonArrayOrNull()
                                    ?.mapNotNull { it.asJsonObjectOrNull()?.str("text") }?.joinToString("\n").orEmpty()
                            }
                        events.add(ProviderStreamEvent.ToolUpdate(itemId, title, mappedStatus, clean(detail).take(1200)))
                        events.add(ProviderStreamEvent.StatusText(title))
                    }
                    "web_search" -> {
                        val query = cliDetail(item.str("query")).ifBlank { uiText("Web araması") }
                        events.add(ProviderStreamEvent.ToolUpdate(itemId, uiText("Web: {0}", query.take(60)), mappedStatus, query))
                        events.add(ProviderStreamEvent.StatusText(uiText("Web aranıyor...")))
                    }
                    "todo_list" -> {
                        val itemsArr = item["items"].asJsonArrayOrNull()
                        val detail = itemsArr?.mapNotNull { el ->
                            val t = el.asJsonObjectOrNull() ?: return@mapNotNull null
                            val done = t["completed"].asBooleanOrNull() == true
                            val text = t.str("text")
                            if (text.isNotBlank()) "${if (done) "[x]" else "[ ]"} $text" else null
                        }?.joinToString("\n").orEmpty()
                        if (detail.isNotBlank()) {
                            events.add(ProviderStreamEvent.ToolUpdate(itemId, uiText("Plan listesi"), mappedStatus, cliDetail(detail)))
                        }
                    }
                    "collab_tool_call" -> {
                        val collabTool = cliDetail(item.str("tool")).take(64)
                        val prompt = cliDetail(item.str("prompt"))
                        val receiverIds = item["receiver_thread_ids"].asJsonArrayOrNull()
                            ?.mapNotNull { it.asStringOrNull()?.takeIf { s -> s.isNotBlank() } }
                            .orEmpty()
                        val agentStates = item["agents_states"].asJsonObjectOrNull()
                        val title = when (collabTool) {
                            "spawn_agent" -> uiText("Alt Ajan Başlat: {0}", prompt.take(48).ifBlank { uiText("Codex Alt Ajan") })
                            "wait" -> uiText("Alt Ajan Bekleniyor")
                            "close_agent" -> uiText("Alt Ajan Kapatılıyor")
                            else -> uiText("İş birliği aracı: {0}", collabTool)
                        }
                        events.add(ProviderStreamEvent.ToolUpdate(itemId, title, mappedStatus, clean(prompt).take(1200)))
                        events.add(ProviderStreamEvent.StatusText(title))
                        if (agentStates != null && agentStates.isNotEmpty()) {
                            agentStates.entries.forEach { (agentKey, stateEl) ->
                                if (agentKey.isBlank()) return@forEach
                                val stObj = stateEl.asJsonObjectOrNull()
                                val stRaw = stObj?.str("status").orEmpty().lowercase()
                                val stMsg = stObj?.str("message").orEmpty()
                                val subStatus = when {
                                    stRaw in setOf("not_found", "notfound", "pending_init") -> return@forEach
                                    stRaw.contains("fail") || stRaw.contains("error") -> "failed"
                                    stRaw.contains("complete") || stRaw.contains("done") || stRaw == "closed" -> "completed"
                                    collabTool == "close_agent" && mappedStatus == "completed" -> "completed"
                                    stRaw in setOf("running", "working", "in_progress") -> "running"
                                    else -> return@forEach
                                }
                                events.add(
                                    ProviderStreamEvent.SubagentUpdate(
                                        id = "codex-sub-$agentKey",
                                        toolCallId = itemId,
                                        name = "Codex • ${agentKey.take(8)}",
                                        role = uiText("Codex Alt Ajanı"),
                                        status = subStatus,
                                        task = prompt.take(160),
                                        detail = clean(stMsg.ifBlank { prompt }).take(1200),
                                    )
                                )
                            }
                        } else if (collabTool == "spawn_agent" && mappedStatus == "completed") {
                            // A pending, failed or empty spawn response is not a child thread.
                            for (targetId in receiverIds.distinct()) {
                                events.add(ProviderStreamEvent.SubagentUpdate(
                                    id = "codex-sub-$targetId",
                                    toolCallId = itemId,
                                    name = "Codex • ${targetId.take(8)}",
                                    role = uiText("Codex Alt Ajanı"),
                                    status = "running",
                                    task = prompt.take(160),
                                    detail = clean(prompt).take(1200),
                                ))
                            }
                        }
                    }
                }
            }
            "turn.completed" -> {
                val usage = root["usage"].asJsonObjectOrNull()
                if (usage != null) {
                    val inTok = usage["input_tokens"].asLongOrNull() ?: 0L
                    val outTok = usage["output_tokens"].asLongOrNull() ?: 0L
                    if (inTok > 0L || outTok > 0L) {
                        events.add(ProviderStreamEvent.UsageUpdate(inTok, outTok))
                    }
                }
            }
            "turn.failed" -> events.add(ProviderStreamEvent.Failure(cliStreamError(root, Agent.CODEX)))
            "error" -> {
                val msg = cliStreamError(root, Agent.CODEX)
                val transient = msg.contains("reconnecting", ignoreCase = true) ||
                    msg.contains("retrying", ignoreCase = true)
                if (transient) {
                    events.add(ProviderStreamEvent.StatusText(msg.take(120)))
                } else {
                    events.add(ProviderStreamEvent.Failure(msg))
                }
            }
        }
        return events
    }

    fun parseClaudeStreamLine(line: String): List<ProviderStreamEvent> =
        obj(line)?.let { claudeEvents(it) }.orEmpty()

    internal fun claudeEvents(root: JsonObject): List<ProviderStreamEvent> {
        if (root.hasParentTool()) return emptyList()
        val type = root.str("type")
        val events = mutableListOf<ProviderStreamEvent>()

        val sid = root.str("session_id").ifBlank { root.str("sessionId") }
        if (sid.validStreamId()) {
            events.add(ProviderStreamEvent.SessionId(sid))
        }

        when (type) {
            "stream_event" -> events.addAll(claudePartialEvent(root))
            "system" -> {
                val subtype = root.str("subtype")
                if (subtype == "init") {
                    val initModel = root.str("model")
                    if (initModel.isNotBlank()) {
                        events.add(ProviderStreamEvent.ModelObserved(cliDetail(initModel).take(160)))
                    }
                    events.add(ProviderStreamEvent.StatusText(uiText("Claude oturumu hazır...")))
                }
            }
            "assistant" -> {
                val msg = root["message"].asJsonObjectOrNull()
                val content = msg?.get("content").asJsonArrayOrNull()
                content?.forEach { el ->
                    val block = el.asJsonObjectOrNull() ?: return@forEach
                    when (block.str("type")) {
                        "thinking", "redacted_thinking" -> {
                            events.add(ProviderStreamEvent.ThinkingDelta(block["summary"].publicSummary()))
                            events.add(ProviderStreamEvent.StatusText(uiText("Claude düşünüyor...")))
                        }
                        "tool_use" -> {
                            val id = block.str("id").ifBlank { "claude-tool-${block.str("name").hashCode()}" }
                            val name = cliDetail(block.str("name")).take(80).ifBlank { "tool" }
                            val inputObj = block["input"].asJsonObjectOrNull()
                            val summary = inputObj?.let { inp ->
                                inp.str("description").ifBlank {
                                    inp.str("command").ifBlank {
                                        inp.str("file_path").ifBlank {
                                            inp.str("path").ifBlank {
                                                inp.str("pattern").ifBlank {
                                                    inp.str("query")
                                                }
                                            }
                                        }
                                    }
                                }
                            }.orEmpty()
                            val title = if (summary.isNotBlank()) "$name: ${cliDetail(summary).take(54)}" else name
                            val detail = cliDetail(summary).take(1200)
                            events.add(ProviderStreamEvent.ToolUpdate(id, title, "running", detail))
                            events.add(ProviderStreamEvent.StatusText(title))
                            if (block.str("id").isNotBlank() && !inputObj?.str("prompt").isNullOrBlank() &&
                                (name.equals("Agent", true) || name.equals("Task", true))) {
                                val subName = inputObj.str("description")
                                    .ifBlank { inputObj.str("subagent_type") }
                                    .ifBlank { uiText("Claude Alt Ajan") }
                                val subRole = inputObj.str("subagent_type").ifBlank { uiText("Claude Alt Ajanı") }
                                val subModel = inputObj.str("model")
                                val subTask = inputObj.str("prompt").ifBlank { subName }
                                events.add(
                                    ProviderStreamEvent.SubagentUpdate(
                                        id = "claude-sub-$id",
                                        toolCallId = id,
                                        name = cliDetail(subName).take(36),
                                        role = cliDetail(subRole).take(28),
                                        modelName = cliDetail(subModel).take(80),
                                        status = "running",
                                        task = cliDetail(subTask).take(160),
                                        detail = clean(subTask).take(1200),
                                    )
                                )
                            }
                        }
                        "text" -> {
                            val txt = block.str("text")
                            if (txt.isNotBlank()) {
                                events.add(ProviderStreamEvent.TextDelta(txt, replace = false))
                                events.add(ProviderStreamEvent.StatusText(uiText("Claude yazıyor...")))
                            }
                        }
                    }
                }
                val usage = msg?.get("usage").asJsonObjectOrNull()
                if (usage != null) {
                    val inTok = (usage["input_tokens"].asLongOrNull() ?: 0L) +
                        (usage["cache_read_input_tokens"].asLongOrNull() ?: 0L) +
                        (usage["cache_creation_input_tokens"].asLongOrNull() ?: 0L)
                    val outTok = usage["output_tokens"].asLongOrNull() ?: 0L
                    if (inTok > 0L || outTok > 0L) {
                        events.add(ProviderStreamEvent.UsageUpdate(inTok, outTok))
                    }
                }
            }
            "user" -> {
                val msg = root["message"].asJsonObjectOrNull()
                val content = msg?.get("content").asJsonArrayOrNull()
                content?.forEach { el ->
                    val block = el.asJsonObjectOrNull() ?: return@forEach
                    if (block.str("type") == "tool_result") {
                        val toolUseId = block.str("tool_use_id")
                        val isErr = block["is_error"].asBooleanOrNull() == true
                        val resContent = block["content"]
                        val resText = resContent.asStringOrNull()
                            ?: resContent.asJsonArrayOrNull()?.mapNotNull {
                                it.asJsonObjectOrNull()?.str("text")
                            }?.joinToString("\n")
                            ?: ""
                        if (toolUseId.isNotBlank()) {
                            events.add(
                                ProviderStreamEvent.ToolUpdate(
                                    id = toolUseId,
                                    title = "",
                                    status = if (isErr) "failed" else "completed",
                                    detail = clean(resText).takeLast(1200),
                                )
                            )
                        }
                    }
                }
            }
            "result" -> {
                val isErr = root["is_error"].asBooleanOrNull() == true || root.str("subtype").startsWith("error")
                val resText = root.str("result")
                val usage = root["usage"].asJsonObjectOrNull()
                if (usage != null) {
                    val inTok = (usage["input_tokens"].asLongOrNull() ?: 0L) +
                        (usage["cache_read_input_tokens"].asLongOrNull() ?: 0L) +
                        (usage["cache_creation_input_tokens"].asLongOrNull() ?: 0L)
                    val outTok = usage["output_tokens"].asLongOrNull() ?: 0L
                    if (inTok > 0L || outTok > 0L) {
                        events.add(ProviderStreamEvent.UsageUpdate(inTok, outTok, turnTotal = true))
                    }
                }
                if (isErr) {
                    events.add(ProviderStreamEvent.Failure(cliStreamError(root, Agent.CLAUDE)))
                } else if (resText.isNotBlank()) {
                    events.add(ProviderStreamEvent.TextDelta(resText, replace = true))
                }
            }
            "error" -> events.add(ProviderStreamEvent.Failure(cliStreamError(root, Agent.CLAUDE)))
        }
        return events
    }

    fun buildProviderPrompt(
        rawPrompt: String,
        workspacePath: String,
        attachedFiles: List<AttachedFile> = emptyList(),
        extraDirs: List<String> = emptyList(),
        includeFileContents: Boolean = false,
        hasCliTools: Boolean = false,
        measureAttachment: (Int) -> Unit = {},
    ): String {
        val trimmed = rawPrompt.trim()
        val cmdToken = if (trimmed.startsWith("/")) trimmed.substringBefore(' ').substringBefore('\n').lowercase() else ""
        val argText = if (cmdToken.isNotBlank()) trimmed.drop(cmdToken.length).trim() else trimmed

        val workflowPrefix = when (cmdToken) {
            "/plan" -> uiText("Önce kod tabanını incele ve adım adım Markdown uygulama planı oluştur (Hedefler, Değişiklikler, Doğrulama). Kullanıcı onayından önce kod değiştirme.")
            "/grill-me" -> uiText("Tasarım kararlarını netleştirmek için kullanıcıya tek seferde bir net soru sor. Seçenekleri numaralı (1., 2., 3.) ve önerileni (Önerilen) şeklinde ver.")
            "/goal" -> uiText("Hedef tamamen uygulanıp test edilene kadar uçtan uca otonom çalış.")
            "/boost" -> uiText("Derin analiz yap, uç durumları ve güvenliği kontrol et, çözümü kapsamlı doğrula.")
            "/fast" -> uiText("Uzun planlamayı atla ve istenen değişikliği doğrudan, temiz ve hızlı şekilde uygula.")
            "/review" -> uiText("Çalışma alanındaki mevcut değişiklikleri (git status / git diff) incele; hata, risk, güvenlik ve test açısından senior kod incelemesi sun.")
            "/learn" -> uiText("Bu oturumdaki düzeltmeleri veya kurulum çözümünü yeniden kullanılabilir bir kural/skill önerisi olarak özetle.")
            "/teamwork" -> uiText("Görevi bağımsız alt parçalara böl, her parça için somut analiz ve doğrulama yaparak kapsamlı yanıt ver.")
            "/agy-customizations" -> uiText("Kullanıcının mevcut kurallar, skill'ler, workflow'lar ve MCP özelleştirmelerini incele ve rehberlik et.")
            "/antigravity-guide" -> uiText("Model Studio / Antigravity mobil IDE özellikleri, slash komutları, çoklu sağlayıcılar ve kısayollar hakkında rehberlik et.")
            else -> ""
        }

        val mentionsBrowser = hasCliTools && (
            cmdToken in setOf("/in-app-browser", "/browser", "/preview", "/web") ||
                trimmed.contains("browser", ignoreCase = true) ||
                trimmed.contains("tarayıcı", ignoreCase = true) ||
                trimmed.contains("önizleme", ignoreCase = true) ||
                trimmed.contains("webview", ignoreCase = true) ||
                trimmed.contains("localhost", ignoreCase = true)
            )
        val mentionsDevice = hasCliTools && (
            trimmed.contains("device-ctl", ignoreCase = true) ||
                trimmed.contains("device", ignoreCase = true) ||
                trimmed.contains("cihaz", ignoreCase = true) ||
                trimmed.contains("ekran", ignoreCase = true) ||
                trimmed.contains("screenshot", ignoreCase = true) ||
                trimmed.contains("ui-tree", ignoreCase = true) ||
                trimmed.contains("tap ", ignoreCase = true) ||
                trimmed.contains("swipe ", ignoreCase = true) ||
                trimmed.contains("root", ignoreCase = true) ||
                trimmed.contains("shizuku", ignoreCase = true) ||
                trimmed.contains("adb", ignoreCase = true) ||
                trimmed.contains("apk", ignoreCase = true)
            )
        val mentionsSchedule = hasCliTools && (
            trimmed.contains("schedule-ctl", ignoreCase = true) ||
                trimmed.contains("otomasyon", ignoreCase = true) ||
                trimmed.contains("zamanla", ignoreCase = true) ||
                trimmed.contains("cron", ignoreCase = true) ||
                trimmed.contains("schedule", ignoreCase = true) ||
                trimmed.contains("automation", ignoreCase = true)
            )

        return buildString {
            if (workflowPrefix.isNotBlank()) {
                appendLine(workflowPrefix)
                appendLine()
            }
            if (mentionsBrowser) {
                appendLine("Uygulama içi bölünmüş ekran tarayıcı aracı (`browser-ctl`) PATH içinde hazırdır:")
                appendLine("- `browser-ctl open <url>` (yan ekranda canlı WebView açar ve sayfayı yükler)")
                appendLine("- `browser-ctl dom` (sayfa metni/DOM okur), `browser-ctl eval <js>`, `browser-ctl click <css>`, `browser-ctl type <css> <metin>`, `browser-ctl screenshot`, `browser-ctl console`")
                appendLine(uiText("Kullanıcı tarayıcı veya canlı önizleme açmanı istediğinde doğrudan `browser-ctl open <url>` komutunu çalıştır."))
                appendLine()
            }
            if (mentionsDevice) {
                appendLine("Android cihaz kontrol aracı (`device-ctl`) PATH içinde hazırdır (Root veya Shizuku izni varsa):")
                appendLine("- `device-ctl status` (aktif Root/Shizuku yetkisini kontrol eder)")
                appendLine("- `device-ctl screenshot [yol]` (ekran görüntüsü alır), `device-ctl ui-tree` (UI ağacını döker), `device-ctl tap <x> <y>`, `device-ctl swipe <x1> <y1> <x2> <y2> [ms]`, `device-ctl text \"<metin>\"`, `device-ctl key <keycode>`, `device-ctl exec \"<komut>\"`, `device-ctl install <apk>`")
                appendLine("Kullanıcı cihaz kontrolü veya ekran işlemi istediğinde önce `device-ctl status` ile yetkiyi doğrulayıp gerçek komut sonucunu raporla.")
                appendLine()
            }
            if (mentionsSchedule) {
                appendLine("Zamanlanmış otomasyon aracı (`schedule-ctl`) PATH içinde hazırdır:")
                appendLine("- `schedule-ctl list` / `schedule-ctl history`")
                appendLine("- `schedule-ctl create --name \"<ad>\" --cron \"<5-alan>\"|--in \"10m\"|--at \"<ISO>\" --prompt \"<görev>\" [--charging] [--network none|any|unmetered]`")
                appendLine("- `schedule-ctl update <id> [...]`, `schedule-ctl pause <id>`, `schedule-ctl resume <id>`, `schedule-ctl delete <id>`")
                appendLine("Değişiklik komutları doğrulama sonrası kullanıcı onay önizlemesini açar.")
                appendLine()
            }
            if (extraDirs.isNotEmpty()) {
                appendLine(uiText("Ek çalışma alanı dizinleri: {0}", extraDirs.joinToString(", ")))
                appendLine()
            }
            if (attachedFiles.isNotEmpty()) {
                appendLine(uiText("Ekli dosyalar:"))
                var remaining = API_TEXT_BYTES
                val seen = mutableMapOf<String, String>()
                attachedFiles.forEach { f ->
                    appendLine(if (includeFileContents) "- ${f.displayName}" else "- ${f.displayName} (${f.localPath})")
                    if (includeFileContents && !f.isImage) {
                        val content = documentText(f, API_TEXT_BYTES)
                        val previous = seen.putIfAbsent(content, f.displayName)
                        if (previous != null) {
                            appendLine("[Same content as $previous]")
                            return@forEach
                        }
                        remaining -= content.toByteArray().size
                        require(remaining >= 0) { API_FILE_HINT }
                        appendLine("```")
                        val safe = clean(content)
                        measureAttachment(safe.length)
                        appendLine(safe)
                        appendLine("```")
                    }
                }
                appendLine()
            }
            if (workflowPrefix.isNotBlank()) {
                append(argText.ifBlank { uiText("Mevcut çalışma alanı ({0}) için bu isteği başlat.", workspacePath) })
            } else {
                append(trimmed)
            }
        }.trim()
    }
}

// Silence during builds and tool calls is not a failure. Cancellation still terminates the process group.
internal const val DEFAULT_CLI_IDLE_TIMEOUT_NS: Long = 0L

internal fun shouldTimeoutCliTurn(
    lastActivityNs: Long,
    nowNs: Long,
    idleTimeoutNs: Long,
): Boolean = idleTimeoutNs > 0L && (nowNs - lastActivityNs) > idleTimeoutNs

internal fun checkCliResult(agent: Agent, exit: Int, text: String, failure: String?, stderr: String) {
    if (exit == 139) error(uiText("{0} CLI çöktü (SIGSEGV 139). Cihaz ARM64 uyumluluğunu kontrol edin.", agent.title))
    if (!failure.isNullOrBlank()) error(clean(failure).take(400))
    if (exit != 0) error(clean(stderr).trim().takeLast(360).ifBlank { uiText("{0} CLI çıkış kodu {1}", agent.title, exit) })
    if (agent == Agent.OPENCODE && text.isBlank()) error(uiText("OpenCode yanıt vermedi."))
}

internal fun confirmsCliSuccess(agent: Agent, line: String): Boolean {
    val event = obj(line) ?: return false
    return when (agent) {
        Agent.CODEX -> event.str("type") == "turn.completed"
        Agent.CLAUDE -> event.str("type") == "result" && event["is_error"].asBooleanOrNull() == false
        else -> false
    }
}

internal class UnifiedProviderRunner(
    private val engines: Engines,
) {
    private val apiClient = OkHttpClient.Builder()
        .followRedirects(false)
        .retryOnConnectionFailure(false)
        .callTimeout(0, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .build()

    fun refreshConnections() {
        apiClient.connectionPool.evictAll()
        engines.refreshConnections()
    }

    fun cancelActiveProcess() = engines.processes.cancelAll()
    fun closeProcesses() = engines.processes.close()

    suspend fun runCliStreaming(
        agent: Agent,
        workspaceDir: File,
        args: List<String>,
        stdinPrompt: String,
        idleTimeoutNs: Long = DEFAULT_CLI_IDLE_TIMEOUT_NS,
        onEvent: (ProviderStreamEvent) -> Unit,
    ): ProviderRunResult = withContext(Dispatchers.IO) {
        ensureActive()
        val pb = engines.packages.launch(agent, workspaceDir, args, tty = false)
            .redirectErrorStream(false)
        val daemon = coroutineContext[com.modelstudio.mobile.runtime.CliRun]
        if (daemon != null) {
            val log = try {
                daemon.start(pb, stdinPrompt, agent.name)
            } catch (_: com.modelstudio.mobile.runtime.CliNotStarted) {
                onEvent(ProviderStreamEvent.StatusText(uiText("CLI yerel süreçte devam ediyor.")))
                null
            }
            if (log != null) return@withContext daemon.replay(log) { _, event -> onEvent(event) }
            ensureActive()
        }
        val proc = pb.start()
        engines.processes.track(proc)

        val stderrBuf = StringBuffer()
        val decoder = CliTurnStream(agent)
        val readError = AtomicReference<Throwable?>(null)
        val capturedSessionId = AtomicReference<String?>(null)
        val accumulatedText = StringBuffer()
        val lastStep = AtomicLong(0L)
        val inputTokens = AtomicLong(0L)
        val outputTokens = AtomicLong(0L)
        val streamError = AtomicReference<String?>(null)
        val lastActivityNs = AtomicLong(System.nanoTime())

        val stderrThread = thread(isDaemon = true) {
            runCatching {
                proc.errorStream.reader(Charsets.UTF_8).use { reader ->
                    val buffer = CharArray(8192)
                    while (true) {
                        val count = reader.read(buffer)
                        if (count < 0) break
                        lastActivityNs.set(System.nanoTime())
                        stderrBuf.append(buffer, 0, count)
                        if (stderrBuf.length > 200_000) stderrBuf.delete(0, stderrBuf.length - 100_000)
                    }
                }
            }
        }

        val stdinThread = thread(isDaemon = true) {
            runCatching {
                proc.outputStream.bufferedWriter(Charsets.UTF_8).use { writer ->
                    writer.write(stdinPrompt)
                    writer.flush()
                }
            }
        }

        val stdoutThread = thread(isDaemon = true) {
            runCatching {
                proc.inputStream.reader(Charsets.UTF_8).use { reader ->
                    reader.readCliRecordsResilient(
                        limit = 4 * 1024 * 1024,
                        onOversized = {
                            onEvent(ProviderStreamEvent.StatusText(uiText("{0} büyük çıktı satırını özetledi...", agent.title)))
                        },
                    ) { line ->
                        lastActivityNs.set(System.nanoTime())
                        if (confirmsCliSuccess(agent, line)) {
                            streamError.set(null)
                        }
                        decoder.accept(line).forEach { ev ->
                            when (ev) {
                                is ProviderStreamEvent.SessionId -> capturedSessionId.set(ev.id)
                                is ProviderStreamEvent.TextDelta -> {
                                    if (ev.replace) accumulatedText.setLength(0)
                                    if (accumulatedText.length + ev.text.length <= 16 * 1024 * 1024) {
                                        accumulatedText.append(ev.text)
                                    }
                                }
                                is ProviderStreamEvent.UsageUpdate -> {
                                    lastStep.set(ev.windowAfter(lastStep.get()))
                                    if (agent == Agent.OPENCODE) {
                                        inputTokens.addAndGet(ev.inputTokens)
                                        outputTokens.addAndGet(ev.outputTokens)
                                    } else if (ev.inputTokens > 0L) inputTokens.set(ev.inputTokens)
                                    if (agent != Agent.OPENCODE && ev.outputTokens > 0L) outputTokens.set(ev.outputTokens)
                                }
                                is ProviderStreamEvent.Failure -> streamError.set(ev.message)
                                else -> Unit
                            }
                            onEvent(ev)
                        }
                    }
                }
            }.onFailure { readError.set(it) }
        }

        fun checkReader() {
            val failure = readError.get() ?: return
            if (failure is CliRecordTooLarge) error(uiText("{0} CLI yanıtı boyut sınırını aştı.", agent.title))
            error(uiText("{0} CLI akışı okunamadı.", agent.title))
        }
        try {
            while (proc.isAlive) {
                ensureActive()
                checkReader()
                delay(80L)
                if (shouldTimeoutCliTurn(lastActivityNs.get(), System.nanoTime(), idleTimeoutNs)) {
                    val idleMin = (idleTimeoutNs / 60_000_000_000L).coerceAtLeast(1L)
                    error(uiText("{0} CLI uzun süre çıktı üretmediği için zaman aşımına uğradı ({1} dk sessiz).", agent.title, idleMin))
                }
            }
            ensureActive()
            val exitCode = proc.waitFor()
            stdoutThread.join(5000L)
            stderrThread.join(3000L)
            stdinThread.join(500L)

            ensureActive()
            checkReader()
            val finalText = accumulatedText.toString()
            if (stdoutThread.isAlive) {
                // Background child processes spawned by the CLI can inherit stdout even after
                // the main turn completed cleanly with exit code 0.
                if (exitCode == 0 && !decoder.expectingCompletion && finalText.isNotBlank()) {
                    runCatching { proc.inputStream.close() }
                } else {
                    error(uiText("{0} CLI çıktısı tamamlanmadan akış kesildi.", agent.title))
                }
            }
            val errMsg = streamError.get()

            checkCliResult(agent,exitCode,finalText,errMsg,stderrBuf.toString())
            check(!decoder.expectingCompletion) { uiText("{0} CLI çıktısı tamamlanmadan akış kesildi.", agent.title) }
            check(finalText.isNotBlank()) { uiText("{0} CLI yanıt vermedi.", agent.title) }
            ProviderRunResult(
                text = finalText,
                sessionId = capturedSessionId.get(),
                inputTokens = inputTokens.get(),
                outputTokens = outputTokens.get(),
                windowTokens = lastStep.get(),
            )
        } finally {
            engines.processes.release(proc)
        }
    }

    suspend fun runApiDirect(
        agent: Agent,
        profile: Profile,
        prompt: String,
        history: List<ChatMessage>,
        images: List<AttachedImage>,
        workspacePath: String,
        effort: String = "",
    ): ProviderRunResult = withContext(Dispatchers.IO) {
        require(agent in setOf(Agent.CODEX,Agent.CLAUDE,Agent.OPENCODE))
        require(profile.model.isNotBlank()) { uiText("{0} için önce API model kimliğini ayarlayın.", agent.title) }
        require(engines.keys.has(agent)) { uiText("{0} API anahtarı kayıtlı değil.", agent.title) }

        val key = engines.keys.read(agent)
        val safeEffort = UnifiedProviderParser.normalizeEffortForProvider(agent, effort)
        val systemText = "You are ${agent.title} inside Model Studio mobile IDE. Active workspace: $workspacePath. Answer concisely in the user's language using Markdown."
        val recentHistory = history
            .filter { (it.role == "user" || it.role == "assistant") && it.text.isNotBlank() && !it.isStreaming }
            .takeLast(12)

        val requestBuilder = Request.Builder()
        val bodyJson = if (agent == Agent.OPENCODE) {
            openCodeRequest(requestBuilder,key,profile.model,effort,systemText,prompt,
                images.map { TeamImage(it.mimeType.ifBlank { "image/jpeg" },it.base64Data) },
                recentHistory.map { it.role to it.text })
        } else if (agent == Agent.CLAUDE) {
            requestBuilder
                .url("https://api.anthropic.com/v1/messages")
                .header("x-api-key", key)
                .header("anthropic-version", "2023-06-01")
            buildJsonObject {
                put("model", profile.model)
                put("max_tokens", 16384)
                put("system", systemText)
                if (safeEffort != null) {
                    putJsonObject("output_config") { put("effort", safeEffort) }
                }
                putJsonArray("messages") {
                    recentHistory.forEach { msg ->
                        addJsonObject {
                            put("role", if (msg.role == "user") "user" else "assistant")
                            put("content", clean(msg.text).take(12000))
                        }
                    }
                    addJsonObject {
                        put("role", "user")
                        if (images.isEmpty()) {
                            put("content", prompt)
                        } else {
                            putJsonArray("content") {
                                images.forEach { img ->
                                    addJsonObject {
                                        put("type", "image")
                                        putJsonObject("source") {
                                            put("type", "base64")
                                            put("media_type", img.mimeType.ifBlank { "image/jpeg" })
                                            put("data", img.base64Data)
                                        }
                                    }
                                }
                                addJsonObject {
                                    put("type", "text")
                                    put("text", prompt)
                                }
                            }
                        }
                    }
                }
            }
        } else {
            requestBuilder
                .url("https://api.openai.com/v1/responses")
                .header("Authorization", "Bearer $key")
            buildJsonObject {
                put("model", profile.model)
                put("instructions", systemText)
                if (safeEffort != null) {
                    putJsonObject("reasoning") { put("effort", safeEffort) }
                }
                put("max_output_tokens", 16384)
                put("store", false)
                putJsonArray("input") {
                    recentHistory.forEach { msg ->
                        addJsonObject {
                            put("role", if (msg.role == "user") "user" else "assistant")
                            put("content", clean(msg.text).take(12000))
                        }
                    }
                    addJsonObject {
                        put("role", "user")
                        if (images.isEmpty()) {
                            put("content", prompt)
                        } else {
                            putJsonArray("content") {
                                addJsonObject {
                                    put("type", "input_text")
                                    put("text", prompt)
                                }
                                images.forEach { img ->
                                    val mime = img.mimeType.ifBlank { "image/jpeg" }
                                    addJsonObject {
                                        put("type", "input_image")
                                        put("image_url", "data:$mime;base64,${img.base64Data}")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        val request = requestBuilder
            .post(bodyJson.toString().toRequestBody("application/json".toMediaType()))
            .build()
        val responseJson = com.modelstudio.mobile.engine.connectWithRecovery {
            val call = apiClient.newCall(request)
            suspendCancellableCoroutine<JsonObject> { cont ->
                cont.invokeOnCancellation { call.cancel() }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: java.io.IOException) {
                        cont.resumeWithException(e)
                    }

                    override fun onResponse(call: Call, response: Response) {
                        try {
                            response.use { res ->
                                ApiRateLimitStore.record(agent, res.headers)
                                if (!res.isSuccessful) {
                                    cont.resumeWithException(HttpFailure(res.code))
                                    return
                                }
                                val parsed = obj(res.body?.string().orEmpty())
                                if (parsed == null) {
                                    cont.resumeWithException(IllegalStateException(uiText("Geçersiz API yanıtı")))
                                    return
                                }
                                cont.resume(parsed)
                            }
                        } catch (e: Exception) {
                            cont.resumeWithException(e)
                        }
                    }
                })
            }
        }

        if (agent == Agent.OPENCODE) return@withContext openCodeResponse(responseJson)
        val texts = if (agent == Agent.CLAUDE) {
            responseJson["content"].asJsonArrayOrNull().orEmpty()
        } else {
            responseJson["output"].asJsonArrayOrNull().orEmpty().flatMap {
                it.asJsonObjectOrNull()?.get("content").asJsonArrayOrNull().orEmpty()
            }
        }
        val text = texts.mapNotNull { it.asJsonObjectOrNull()?.str("text")?.takeIf { t -> t.isNotBlank() } }
            .joinToString("\n")
            .ifBlank { uiText("Boş yanıt alındı.") }

        val usage = responseJson["usage"].asJsonObjectOrNull()
        val inTok = (usage?.get("input_tokens").asLongOrNull() ?: 0L) +
            (usage?.get("cache_read_input_tokens").asLongOrNull() ?: 0L) +
            (usage?.get("cache_creation_input_tokens").asLongOrNull() ?: 0L)
        val outTok = usage?.get("output_tokens").asLongOrNull() ?: 0L
        val cost = if (profile.rate(false) != null && profile.rate(true) != null && (inTok > 0L || outTok > 0L)) {
            runCatching { profile.cost(inTok, outTok) }.getOrNull()
        } else null

        ProviderRunResult(
            text = text,
            inputTokens = inTok,
            outputTokens = outTok,
            costMicroUsd = cost,
            incomplete = responseJson.str("status") == "incomplete" || responseJson.str("stop_reason") == "max_tokens",
        )
    }
}
