package com.modelstudio.mobile.studio

import com.modelstudio.mobile.data.asJsonArrayOrNull
import com.modelstudio.mobile.data.asJsonObjectOrNull
import com.modelstudio.mobile.data.asStringOrNull
import com.modelstudio.mobile.uiText
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.io.Reader

/** One decoder per process. A replay identifier has no meaning outside this turn. */
internal class CliTurnStream(private val agent: Agent) {
    private val recent = linkedMapOf<String, Unit>()
    private val tools = linkedMapOf<String, ProviderStreamEvent.ToolUpdate>()
    private var streamedText = false
    private var streamedMessage = ""
    private var session = ""
    private var lastFailure: String? = null
    private var lastThinking = false
    private var lastStatus = ""
    private var ended = false

    var expectingCompletion = false
        private set

    private fun seen(key: String): Boolean {
        if (recent.put(key, Unit) != null) return true
        if (recent.size > 1024) recent.remove(recent.keys.first())
        return false
    }

    fun accept(line: String): List<ProviderStreamEvent> {
        if (ended || !line.trimStart().startsWith('{')) return emptyList()
        val root = obj(line) ?: return emptyList()
        val type = root.str("type")
        val events = when (agent) {
            Agent.CODEX -> {
                if (type in setOf("turn.started", "item.started", "item.updated", "item.completed")) expectingCompletion = true
                if (type == "turn.completed") {
                    expectingCompletion = false
                    ended = true
                }
                val item = root["item"].asJsonObjectOrNull()
                val id = item?.str("id").orEmpty()
                if (id.isNotBlank() && type.startsWith("item.")) {
                    if ("final:$id" in recent) return emptyList()
                    if (type == "item.completed") seen("final:$id")
                }
                UnifiedProviderParser.codexEvents(root)
            }
            Agent.CLAUDE -> {
                // Child conversations have independent message/session/usage streams. The
                // parent tool_use and tool_result are the authoritative lifecycle here.
                if (root.hasParentTool()) return emptyList()
                val uuid = root.str("uuid")
                if (uuid.isNotEmpty() && seen("uuid:$uuid")) return emptyList()
                claudeEvents(root)
            }
            Agent.OPENCODE -> openCodeFrame(root)
            Agent.AGY -> emptyList()
        }
        return events.filter { event ->
            when (event) {
                is ProviderStreamEvent.SessionId -> {
                    if (session.isNotEmpty()) false else { session = event.id; true }
                }
                is ProviderStreamEvent.ToolUpdate -> {
                    lastThinking = false
                    val old = tools[event.id]
                    if (old == event || (old != null && old.status != "running" && event.status == "running")) false
                    else {
                        tools[event.id] = event
                        if (tools.size > 256) tools.remove(tools.keys.first())
                        true
                    }
                }
                is ProviderStreamEvent.ThinkingDelta -> {
                    val show = !lastThinking || event.text.isNotEmpty()
                    lastThinking = true
                    show
                }
                is ProviderStreamEvent.TextDelta -> { lastThinking = false; true }
                is ProviderStreamEvent.StatusText -> {
                    val show = lastStatus != event.label
                    lastStatus = event.label
                    show
                }
                is ProviderStreamEvent.Failure -> {
                    val show = lastFailure != event.message
                    lastFailure = event.message
                    show
                }
                else -> true
            }
        }
    }

    internal fun openCodeFrame(root: JsonObject): List<ProviderStreamEvent> {
        val type = root.str("type")
        val id = root["part"].asJsonObjectOrNull()?.str("id").orEmpty()
        // OpenCode emits one text or usage record per part. Tool status can change.
        if (id.isNotEmpty() && type in setOf("text", "step_finish") && seen("$type:$id")) return emptyList()
        if (type == "step_start") expectingCompletion = true
        if (type == "step_finish") expectingCompletion = false
        return openCodeEvents(root)
    }

    private fun claudeEvents(root: JsonObject): List<ProviderStreamEvent> {
        val type = root.str("type")
        if (type == "result") {
            expectingCompletion = false
            ended = true
        }
        if (type == "assistant") expectingCompletion = true
        if (type == "stream_event") {
            expectingCompletion = true
            val inner = root["event"].asJsonObjectOrNull() ?: return emptyList()
            if (inner.str("type") == "message_start") {
                streamedMessage = inner["message"].asJsonObjectOrNull()?.str("id").orEmpty()
                streamedText = false
            }
        }
        val events = UnifiedProviderParser.claudeEvents(root)
        if (type == "stream_event" && events.any { it is ProviderStreamEvent.TextDelta }) streamedText = true
        if (type != "assistant") return events
        val id = root["message"].asJsonObjectOrNull()?.str("id").orEmpty()
        val streamed = streamedText && (id.isEmpty() || streamedMessage.isEmpty() || id == streamedMessage)
        // The same block appears as deltas, an assistant snapshot, then in the
        // authoritative result. Keep the tool/usage portion of the snapshot.
        return if (streamed) events.filterNot { it is ProviderStreamEvent.TextDelta } else events
    }
}

private val safeSessionId = Regex("[a-zA-Z0-9_][a-zA-Z0-9_.:-]{0,255}")
internal fun String.validStreamId() = matches(safeSessionId)

internal fun JsonObject.hasParentTool() = str("parent_tool_use_id").isNotBlank() || str("parentToolUseId").isNotBlank()

/** Only provider-visible summary fields. Do not serialize the containing model event. */
internal fun JsonElement?.publicSummary(): String = cliDetail(
    asStringOrNull() ?: asJsonArrayOrNull()?.mapNotNull { element ->
        element.asStringOrNull() ?: element.asJsonObjectOrNull()?.takeIf {
            it.str("type") in setOf("summary_text", "text")
        }?.str("text")
    }?.joinToString("\n").orEmpty()
)

private val ansiEscape = Regex("""\x1B\[[0-?]*[ -/]*[@-~]""")
internal fun cliDetail(value: String): String = clean(ansiEscape.replace(value, "")).take(4096)

internal fun cliStreamError(root: JsonObject, agent: Agent): String {
    val nested = root["error"].asJsonObjectOrNull()
    val reason = nested?.get("data").asJsonObjectOrNull()?.str("message").orEmpty()
        .ifBlank { nested?.str("message").orEmpty() }
        .ifBlank { root.str("error") }
        .ifBlank { root.str("message") }
        .ifBlank { root["errors"].asJsonArrayOrNull()?.firstNotNullOfOrNull { it.asStringOrNull() }.orEmpty() }
        .ifBlank { root.str("result") }
    return readableCliError(cliDetail(reason)).ifBlank { uiText("{0} CLI yanıt vermedi.", agent.title) }
}

internal fun claudePartialEvent(root: JsonObject): List<ProviderStreamEvent> {
    val event = root["event"].asJsonObjectOrNull() ?: return emptyList()
    val part = when (event.str("type")) {
        "content_block_start" -> event["content_block"]
        "content_block_delta" -> event["delta"]
        "error" -> return listOf(ProviderStreamEvent.Failure(cliStreamError(event, Agent.CLAUDE)))
        else -> null
    }.asJsonObjectOrNull() ?: return emptyList()
    return when (part.str("type")) {
        "text", "text_delta" -> part.str("text").takeIf { it.isNotEmpty() }
            ?.let { listOf(ProviderStreamEvent.TextDelta(it)) }.orEmpty()
        "thinking", "redacted_thinking", "thinking_delta" -> listOf(ProviderStreamEvent.ThinkingDelta(""))
        "tool_use" -> {
            val id = part.str("id").ifBlank { return emptyList() }
            val tool = cliDetail(part.str("name")).take(80).ifBlank { "tool" }
            listOf(ProviderStreamEvent.ToolUpdate(id, tool, "running"))
        }
        else -> emptyList()
    }
}

/** BufferedReader.readLine() can allocate an entire unbounded CLI record before validation. */
internal inline fun Reader.readCliRecords(limit: Int = 2 * 1024 * 1024, emit: (String) -> Unit) {
    val chunk = CharArray(8192)
    val line = StringBuilder()
    while (true) {
        val count = read(chunk)
        if (count < 0) break
        var start = 0
        for (i in 0..count) {
            if (i != count && chunk[i] != '\n') continue
            if (line.length + i - start > limit) throw CliRecordTooLarge()
            line.append(chunk, start, i - start)
            if (i != count) {
                emit(line.toString().removeSuffix("\r"))
                line.setLength(0)
            }
            start = i + 1
        }
    }
    if (line.isNotEmpty()) emit(line.toString().removeSuffix("\r"))
}

/**
 * Resilient variant for live long-running CLI streams: caps memory per line at [limit],
 * drains oversized single-line payloads (such as huge build logs) cleanly, and keeps the
 * process stream alive instead of aborting the turn.
 */
internal inline fun Reader.readCliRecordsResilient(
    limit: Int = 4 * 1024 * 1024,
    onOversized: () -> Unit = {},
    emit: (String) -> Unit,
) {
    val chunk = CharArray(8192)
    val line = StringBuilder()
    var skipping = false
    while (true) {
        val count = read(chunk)
        if (count < 0) break
        var start = 0
        for (i in 0..count) {
            if (i != count && chunk[i] != '\n') continue
            if (!skipping) {
                val segLen = i - start
                if (line.length + segLen > limit) {
                    skipping = true
                    line.setLength(0)
                    onOversized()
                } else {
                    line.append(chunk, start, segLen)
                }
            }
            if (i != count) {
                if (!skipping) {
                    emit(line.toString().removeSuffix("\r"))
                    line.setLength(0)
                } else {
                    skipping = false
                }
            }
            start = i + 1
        }
    }
    if (!skipping && line.isNotEmpty()) emit(line.toString().removeSuffix("\r"))
}

internal class CliRecordTooLarge : Exception()
