package com.modelstudio.mobile.studio

import com.modelstudio.mobile.data.ActiveProvider
import com.modelstudio.mobile.data.ModelQuotaItem
import com.modelstudio.mobile.data.ProviderQuotaState
import kotlin.math.roundToInt

/** Only the live inputs the team needs. Read once per scheduling decision. */
internal data class StudioContext(
    val workspace: String,
    val busy: Boolean,
    val selectedModel: String,
    val models: List<ModelQuotaItem>,
    val providers: Map<ActiveProvider, ProviderQuotaState>,
) {
    fun quota(model: String): Map<Agent, Int> = buildMap {
        fun lowest(provider: ActiveProvider) = providers[provider]?.groups.orEmpty().asSequence()
            .flatMap { it.buckets.asSequence() }
            .mapNotNull { it.remainingFraction?.takeIf(Double::isFinite) }
            .minOrNull()

        fun record(agent: Agent, fraction: Double?) {
            if (fraction != null) put(agent, (fraction.coerceIn(0.0, 1.0) * 100).roundToInt())
        }

        val id = model.ifBlank { selectedModel }
        val remaining = models.find { it.id == id }?.remainingFraction?.takeIf(Double::isFinite)
        record(Agent.AGY, remaining ?: lowest(ActiveProvider.AGY))
        record(Agent.CODEX, lowest(ActiveProvider.CODEX))
        record(Agent.CLAUDE, lowest(ActiveProvider.CLAUDE))
    }
}

internal class StudioCallbacks(
    val refreshFiles: () -> Unit = {},
    val refreshQuota: () -> Unit,
    val refreshModels: () -> Unit,
    val afterAgyInstall: (authenticated: Boolean) -> Unit,
    val bringAppToFront: () -> Unit = {},
)
