package com.antigravity.mobile.studio

import com.antigravity.mobile.uiText
import kotlinx.serialization.json.*
import com.antigravity.mobile.data.asLongOrNull
import okhttp3.Request

internal const val OPEN_CODE_DEFAULT = "opencode/deepseek-v4.1-flash-free"

internal fun validOpenCodeModel(id: String) = id.length in 3..160 && ".." !in id &&
    Regex("[A-Za-z0-9][A-Za-z0-9_.-]*/[A-Za-z0-9][A-Za-z0-9_./-]*").matches(id)

internal fun openCodeArgs(model: String, mode: String?, effort: String?, interactive: Boolean = false) = buildList {
    require(validOpenCodeModel(model)) { uiText("Geçersiz model kimliği") }
    if (!interactive) addAll(listOf("run", "--format", "json"))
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
    for (line in output.lineSequence()) {
        val event = runCatching { Json.parseToJsonElement(line) as? JsonObject }.getOrNull() ?: continue
        val part = event["part"] as? JsonObject
        when ((event["type"] as? JsonPrimitive)?.content) {
            "text" -> (part?.get("text") as? JsonPrimitive)?.contentOrNull?.let(messages::add)
            "step_finish" -> {
                val usage = part?.get("tokens") as? JsonObject
                (usage?.get("total") as? JsonPrimitive)?.longOrNull?.let { tokens = (tokens ?: 0L) + it }
            }
            "error" -> {
                val error = event["error"] as? JsonObject
                val message = ((error?.get("data") as? JsonObject)?.get("message") as? JsonPrimitive)?.contentOrNull
                error(clean(message.orEmpty()).take(360).ifBlank { uiText("OpenCode yanıt vermedi.") })
            }
        }
    }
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
        put("max_tokens",4096)
        if (!effort.isNullOrBlank()) put("reasoning_effort",effort)
        putJsonArray("messages") {
            if (system.isNotBlank()) addJsonObject { put("role","system"); put("content",system) }
            for ((role,text) in history) addJsonObject { put("role",role); put("content",clean(text).take(6000)) }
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
        inputTokens = usage?.get("prompt_tokens").asLongOrNull() ?: 0,
        outputTokens = usage?.get("completion_tokens").asLongOrNull() ?: 0)
}

internal fun openCodeEvents(line: String): List<ProviderStreamEvent> = buildList {
    val obj = runCatching { Json.parseToJsonElement(line) as? JsonObject }.getOrNull() ?: return@buildList
    obj.str("sessionID").takeIf { it.matches(Regex("ses_[a-zA-Z0-9_-]+")) }?.let { add(ProviderStreamEvent.SessionId(it)) }
    val part = obj["part"] as? JsonObject
    when (obj.str("type")) {
        "text" -> part?.str("text")?.let { add(ProviderStreamEvent.TextDelta(it + "\n")) }
        "step_finish" -> {
            val t = part?.get("tokens") as? JsonObject
            add(ProviderStreamEvent.UsageUpdate(t?.get("input").asLongOrNull() ?: 0,t?.get("output").asLongOrNull() ?: 0))
        }
        "tool_use" -> {
            val state = part?.get("state") as? JsonObject
            val id = part?.str("callID")?.takeIf(String::isNotBlank) ?: return@buildList
            val tool = part.str("tool").orEmpty()
            val status = when (state?.str("status")) { "error" -> "failed"; "completed" -> "completed"; else -> "running" }
            if (tool == "task") add(ProviderStreamEvent.SubagentUpdate(id,id,"OpenCode",status=status))
            else add(ProviderStreamEvent.ToolUpdate(id,tool,status))
        }
        "error" -> {
            val data = (obj["error"] as? JsonObject)?.get("data") as? JsonObject
            add(ProviderStreamEvent.Failure(clean(data?.str("message").orEmpty()).take(360).ifBlank { uiText("OpenCode yanıt vermedi.") }))
        }
    }
}
