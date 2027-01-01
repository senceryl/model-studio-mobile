package com.modelstudio.mobile.studio

import com.modelstudio.mobile.data.ToolActivityItem
import com.modelstudio.mobile.uiText

/** Each isolated worker starts its own numbering. Only surface public operations,
 * never the JSON answer, session IDs, or child usage as parent events. */
internal class TeamCliFeed(
    private val agent: Agent,
    private val prefix: String,
    private val emit: (ToolActivityItem, Boolean) -> Unit,
) {
    private val decoder = CliTurnStream(agent)
    private var failure: String? = null

    fun accept(line: String) {
        if (confirmsCliSuccess(agent, line)) {
            failure = null
        }
        for (event in decoder.accept(line)) when (event) {
            is ProviderStreamEvent.ToolUpdate -> emit(
                ToolActivityItem("$prefix:${event.id}", "${agent.title} · ${event.title}", event.status, event.detail), false)
            is ProviderStreamEvent.SubagentUpdate -> emit(
                ToolActivityItem("$prefix:${event.toolCallId.ifBlank { event.id }}", "${agent.title} · ${event.name}",
                    event.status, event.detail.ifBlank { event.task }), true)
            is ProviderStreamEvent.Failure -> failure = event.message
            else -> Unit
        }
    }

    fun isCompleted(): Boolean = failure == null && !decoder.expectingCompletion

    fun checkFinished() {
        failure?.let { error(it) }
        check(!decoder.expectingCompletion) { uiText("{0} CLI çıktısı tamamlanmadan akış kesildi.", agent.title) }
    }
}
