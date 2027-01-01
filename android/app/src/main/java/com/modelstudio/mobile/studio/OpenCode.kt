package com.modelstudio.mobile.studio

import com.modelstudio.mobile.uiText
import kotlinx.serialization.json.*
import com.modelstudio.mobile.data.asLongOrNull
import okhttp3.Request

internal const val OPEN_CODE_DEFAULT = "opencode/deepseek-v4.1-flash-free"

internal fun validOpenCodeModel(id: String) = id.length in 3..160 && ".." !in id &&
    Regex("[A-Za-z0-9][A-Za-z0-9_.-]*/[A-Za-z0-9][A-Za-z0-9_./-]*").matches(id)

internal fun openCodeArgs(model: String, mode: String?, effort: String?, interactive: Boolean = false) = buildList {
    require(validOpenCodeModel(model)) { uiText("Geçersiz model kimliği") }
    if (!interactive) addAll(listOf("run", "--format", "json", "--print-logs", "--log-level", "ERROR"))
    addAll(listOf("--pure", "--model", model, "--agent", if (mode in setOf("auto","build")) "build" else "plan"))
    if (!interactive && mode == "auto") add("--auto")
    if (!interactive && !effort.isNullOrBlank()) {
        checkOpenCodeEffort(model,effort)
        addAll(listOf("--variant", effort))
    }
}

// OpenCode emits newline-delimited JSON. Do not show reasoning or tool arguments as replies.
internal fun openCodeAnswer(output: String): Answer {
    val messages = mutableListOf<String>()
    var tokens: Long? = null
    val records = CliTurnStream(Agent.OPENCODE)
    for (line in output.lineSequence()) {
        val event = obj(line) ?: continue
        val part = event["part"] as? JsonObject
        for (update in records.openCodeFrame(event)) {
            when (update) {
                is ProviderStreamEvent.TextDelta -> messages.add(update.text.removeSuffix("\n"))
                is ProviderStreamEvent.UsageUpdate -> {
                    val usage = part?.get("tokens") as? JsonObject
                    val total = usage?.get("total").asLongOrNull()
                        ?: (update.inputTokens + update.outputTokens).takeIf { it > 0 }
                    if (total != null) tokens = (tokens ?: 0L) + total
                }
                is ProviderStreamEvent.Failure -> error(update.message)
                else -> Unit
            }
        }
    }
    check(!records.expectingCompletion) { uiText("{0} CLI çıktısı tamamlanmadan akış kesildi.", Agent.OPENCODE.title) }
    val text = messages.joinToString("\n").trim()
    check(text.isNotBlank()) { uiText("OpenCode yanıt vermedi.") }
    return Answer(text,tokens=tokens)
}

internal fun checkOpenCodeEffort(model: String, effort: String?) {
    require(effort.isNullOrBlank() || effort in openCodeCatalog[model]?.efforts.orEmpty()) {
        uiText("Bu sağlayıcıda istenen efor desteklenmiyor: {0}", effort) + " · " + model
    }
}

internal fun openCodeRequest(request: Request.Builder, key: String, model: String, effort: String?,
    system: String, prompt: String, images: List<TeamImage>, history: List<Pair<String,String>> = emptyList()): JsonObject {
    val spec = openCodeCatalog[model]
    require(spec != null && spec.api) { uiText("OpenCode API bu modeli desteklemiyor: {0}", model) }
    checkOpenCodeEffort(model, effort)
    require(images.isEmpty() || spec.images) { uiText("Bu model görsel kabul etmiyor.") }
    request.url("https://opencode.ai/inference/openai/v1/chat/completions").header("Authorization", "Bearer $key")
    return buildJsonObject {
        put("model",model.substringAfter('/'))
        put("max_tokens",16384)
        if (!effort.isNullOrBlank()) put("reasoning_effort",effort)
        putJsonArray("messages") {
            if (system.isNotBlank()) addJsonObject { put("role","system"); put("content",system) }
            for ((role,text) in history) addJsonObject { put("role",role); put("content",clean(text).take(12000)) }
            addJsonObject {
                put("role","user")
                if (images.isEmpty()) put("content",prompt) else putJsonArray("content") {
                    addJsonObject { put("type","text"); put("text",prompt) }
                    for (image in images) addJsonObject {
                        put("type","image_url")
                        putJsonObject("image_url") { put("url","data:${image.mime};base64,${image.data}") }
                    }
                }
            }
        }
    }
}

internal fun openCodeResponse(body: JsonObject): ProviderRunResult {
    val choice = (body["choices"] as? JsonArray)?.firstOrNull() as? JsonObject
    val text = ((choice?.get("message") as? JsonObject)?.get("content") as? JsonPrimitive)?.contentOrNull
    check(!text.isNullOrBlank()) { uiText("OpenCode yanıt vermedi.") }
    val usage = body["usage"] as? JsonObject
    return ProviderRunResult(
        if (choice.str("finish_reason") == "length") uiText("Yanıt sınırında kesildi. Görevi küçültün.\n{0}",text) else text,
        incomplete = choice.str("finish_reason") == "length",
        inputTokens = usage?.get("prompt_tokens").asLongOrNull() ?: 0,
        outputTokens = usage?.get("completion_tokens").asLongOrNull() ?: 0)
}

internal fun openCodeEvents(line: String): List<ProviderStreamEvent> =
    obj(line)?.let { openCodeEvents(it) }.orEmpty()

internal fun openCodeEvents(obj: JsonObject): List<ProviderStreamEvent> = buildList {
    obj.str("sessionID").takeIf { it.matches(Regex("ses_[a-zA-Z0-9_-]+")) }?.let { add(ProviderStreamEvent.SessionId(it)) }
    val part = obj["part"] as? JsonObject
    when (obj.str("type")) {
        "text" -> part?.str("text")?.takeIf { it.isNotEmpty() }?.let { add(ProviderStreamEvent.TextDelta(it + "\n")) }
        "reasoning" -> part?.get("summary").publicSummary().takeIf { it.isNotBlank() }
            ?.let { add(ProviderStreamEvent.ThinkingDelta(it)) }
        "step_finish" -> {
            val t = part?.get("tokens") as? JsonObject
            val cache = t?.get("cache") as? JsonObject
            val input = (t?.get("input").asLongOrNull() ?: 0) + (cache?.get("read").asLongOrNull() ?: 0) +
                (cache?.get("write").asLongOrNull() ?: 0)
            add(ProviderStreamEvent.UsageUpdate(input, t?.get("output").asLongOrNull() ?: 0))
        }
        "tool_use" -> {
            val state = part?.get("state") as? JsonObject
            val id = part?.str("callID")?.takeIf(String::isNotBlank) ?: return@buildList
            val tool = cliDetail(part.str("tool")).take(80)
            val status = when (state?.str("status")) {
                "error", "failed", "cancelled", "canceled" -> "failed"
                "completed" -> "completed"
                else -> "running"
            }
            val title = cliDetail(state?.str("title").orEmpty()).take(120)
            val output = cliDetail(state?.str("error").orEmpty().ifBlank { state?.str("output").orEmpty() }).take(1200)
            if (tool == "task") {
                add(ProviderStreamEvent.SubagentUpdate(id, id, "OpenCode", status=status, task=title, detail=output))
            } else {
                add(ProviderStreamEvent.ToolUpdate(id, if (title.isBlank()) tool else "$tool · $title", status, output))
            }
        }
        "error" -> add(ProviderStreamEvent.Failure(cliStreamError(obj,Agent.OPENCODE)))
    }
}

// Only explicit terminal entitlement errors qualify. Rate limits, network
// retries and long silent reasoning phases must not terminate healthy work.
internal fun openCodeQuotaDenied(line: String): Boolean =
    line.contains("level=ERROR") && line.contains("message=\"stream error\"") &&
        line.contains("AI_APICallError: Free usage limit reached", ignoreCase = true)

internal fun openCodeQuotaMessage() = uiText("OpenCode ücretsiz kullanım kotası doldu. Başka bir model seçin veya kotanın yenilenmesini bekleyin.")
