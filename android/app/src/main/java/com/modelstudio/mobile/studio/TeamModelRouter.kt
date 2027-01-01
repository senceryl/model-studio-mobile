package com.modelstudio.mobile.studio

import com.modelstudio.mobile.data.ModelQuotaItem

/** Frozen at the start of a team turn so catalog refreshes cannot reroute a later wave. */
internal class TeamModelRouter(
    private val agyModels: List<ModelQuotaItem>,
    private val agyId: String,
    private val agyLabel: String,
    private val codex: List<ProviderModelItem>,
    private val claude: List<ProviderModelItem>,
    private val efforts: Map<Agent, String>,
) {
    fun effort(agent: Agent) = efforts[agent].orEmpty()

    fun route(agent: Agent, profile: Profile, model: String, effort: String): Pair<String, String> {
        val requested = model.trim().ifBlank { profile.model.trim() }
        if (agent == Agent.AGY) {
            val id = resolveAgyRoute(requested.ifBlank { agyId.trim() }, effort, agyModels)
            val label = agyModels.firstOrNull { it.id == id }?.label.orEmpty()
            return id to label.ifBlank { id.ifBlank { agyLabel.ifBlank { agent.title } } }
        }
        if (agent == Agent.OPENCODE) return requested to requested.ifBlank { agent.title }
        val catalog = if (agent == Agent.CODEX) codex else claude
        val selected = if (requested.isBlank()) catalog.firstOrNull() else catalog.find { it.id == requested }
        val id = requested.ifBlank { selected?.id.orEmpty().trim() }
        val fallback = agent.title + if (profile.api) " API" else " CLI"
        return id to selected?.label.orEmpty().ifBlank { id.ifBlank { fallback } }
    }
}
