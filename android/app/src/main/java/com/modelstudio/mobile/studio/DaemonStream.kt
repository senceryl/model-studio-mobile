package com.modelstudio.mobile.studio

import com.modelstudio.mobile.runtime.CliRun
import com.modelstudio.mobile.uiText
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Both initial consumption and reconnect use the same decoder. Rebuild from
// sequence zero into an empty placeholder rather than appending to a checkpoint.
internal suspend fun CliRun.replay(file: File, emit: (Agent, ProviderStreamEvent) -> Unit): ProviderRunResult =
    withContext(Dispatchers.IO) {
        var agent: Agent? = null
        var decoder: CliTurnStream? = null
        val text = StringBuilder()
        var session: String? = null
        var lastStep = 0L
        var input = 0L
        var output = 0L
        var failure: String? = null
        var stderr = ""
        val code = follow(file) { record ->
            when (record.kind) {
                "agent" -> {
                    val selected = Agent.valueOf(record.payload)
                    agent = selected
                    decoder = CliTurnStream(selected)
                }
                "err" -> stderr = record.payload
                "large" -> emit(requireNotNull(agent), ProviderStreamEvent.StatusText(
                    uiText("{0} büyük çıktı satırını özetledi...", requireNotNull(agent).title)))
                "out" -> {
                    val selected = requireNotNull(agent)
                    if (confirmsCliSuccess(selected, record.payload)) failure = null
                    val events = decodeEvents(selected, requireNotNull(decoder), record.payload)
                    for (item in events) {
                        when (item) {
                            is ProviderStreamEvent.TextDelta -> {
                                if (item.replace) text.setLength(0)
                                check(text.length + item.text.length <= 16 * 1024 * 1024)
                                text.append(item.text)
                            }
                            is ProviderStreamEvent.SessionId -> session = item.id
                            is ProviderStreamEvent.Failure -> failure = item.message
                            is ProviderStreamEvent.UsageUpdate -> {
                                lastStep = item.windowAfter(lastStep)
                                input = usageTotal(selected, input, item.inputTokens)
                                output = usageTotal(selected, output, item.outputTokens)
                            }
                            else -> Unit
                        }
                        emit(selected, item)
                    }
                }
            }
        }
        val selected = requireNotNull(agent)
        checkCliResult(selected, code, text.toString(), failure, stderr)
        check(!requireNotNull(decoder).expectingCompletion) { uiText("{0} CLI çıktısı tamamlanmadan akış kesildi.", selected.title) }
        check(text.isNotBlank()) { uiText("{0} CLI yanıt vermedi.", selected.title) }
        ProviderRunResult(text = text.toString(), sessionId = session, inputTokens = input, outputTokens = output,
            windowTokens = lastStep)
    }

internal suspend fun CliRun.teamOutput(agent: Agent, builder: ProcessBuilder, prompt: String, feed: TeamCliFeed?): String {
    val log = start(builder, prompt, agent.name)
    val out = StringBuilder()
    var stderr = ""
    val exit = follow(log) { record ->
        if (record.kind == "err") stderr = record.payload
        if (record.kind == "out") {
            feed?.accept(record.payload)
            check(out.length < 32 * 1024 * 1024)
            out.appendLine(record.payload)
        }
    }
    check(exit == 0) { cliFailure(exit, out.toString(), stderr) }
    return out.toString()
}

private fun decodeEvents(agent: Agent, decoder: CliTurnStream, payload: String): List<ProviderStreamEvent> =
    if (agent == Agent.AGY) listOf(ProviderStreamEvent.TextDelta(payload + "\n")) else decoder.accept(payload)

private fun usageTotal(agent: Agent, value: Long, incoming: Long) = when {
    agent == Agent.OPENCODE -> value + incoming
    incoming > 0 -> incoming
    else -> value
}
