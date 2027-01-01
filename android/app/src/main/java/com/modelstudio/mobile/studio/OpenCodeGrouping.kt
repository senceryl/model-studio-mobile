package com.modelstudio.mobile.studio

import com.modelstudio.mobile.data.ActiveProvider
import com.modelstudio.mobile.data.ModelQuotaItem
import com.modelstudio.mobile.data.ProviderModelGroup
import com.modelstudio.mobile.data.ProviderModelVariant
import com.modelstudio.mobile.uiText
import java.util.Locale

internal fun Studio.openCodeChoices(api: Boolean) = if (api) {
    openCodeCatalog.filterValues { it.api }.keys.toList()
} else openCodeModels.ifEmpty { openCodeCatalog.filterValues { !it.api }.keys.toList() }

private val modelCasing = mapOf(
    "deepseek" to "DeepSeek",
    "minimax" to "MiniMax",
    "glm" to "GLM",
    "vl" to "VL",
    "hy4" to "HY4",
    "subq" to "SubQ",
    "gpt" to "GPT",
    "kimi" to "Kimi",
    "qwen" to "Qwen",
    "nemotron" to "Nemotron",
    "mimo" to "MiMo",
)

internal fun formatOpenCodeModelLabel(id: String): String {
    val raw = id.trim().substringAfter('/')
    if (raw.isBlank()) return id.trim().ifBlank { "OpenCode" }
    val normalized = raw.replace(Regex("(?i)^qwen(\\d)"), "qwen-$1")
    return normalized.split('-').filter { it.isNotBlank() }.joinToString(" ") { part ->
        val lower = part.lowercase(Locale.ROOT)
        modelCasing[lower] ?: lower.replaceFirstChar { it.titlecase(Locale.ROOT) }
    }
}

internal fun buildOpenCodeModelGroups(
    modelIds: List<String>,
    isApiMode: Boolean,
): List<ProviderModelGroup> {
    val modeTag = if (isApiMode) "API" else "CLI"
    return modelIds.distinct().map { id ->
        val spec = openCodeCatalog[id]
        val baseName = formatOpenCodeModelLabel(id)
        val desc = "$id • $modeTag"
        val supportsImages = spec?.images == true
        val sortedEfforts = spec?.efforts.orEmpty()
            .map { it.trim().lowercase(Locale.ROOT) }
            .filter { it.isNotBlank() }
            .distinct()
            .sortedBy { LiveModelParsers.effortSortOrder(it) }
        val autoVariant = ProviderModelVariant(
            provider = ActiveProvider.OPENCODE,
            modelId = id,
            effort = "",
            tierLabel = if (sortedEfforts.isEmpty()) uiText("Standart") else uiText("Otomatik"),
            model = ModelQuotaItem(
                id = id,
                label = baseName,
                tagTitle = if (id == OPEN_CODE_DEFAULT) uiText("Önerilen") else "",
                tagDescription = desc,
                supportsImages = supportsImages,
                family = ActiveProvider.OPENCODE.id,
            ),
        )
        val variants = if (sortedEfforts.isEmpty()) {
            listOf(autoVariant)
        } else {
            listOf(autoVariant) + sortedEfforts.map { eff ->
                val tierLbl = LiveModelParsers.formatEffortTierLabel(eff)
                ProviderModelVariant(
                    provider = ActiveProvider.OPENCODE,
                    modelId = id,
                    effort = eff,
                    tierLabel = tierLbl,
                    model = ModelQuotaItem(
                        id = id,
                        label = "$baseName ($tierLbl)",
                        tagTitle = if (id == OPEN_CODE_DEFAULT) uiText("Önerilen") else "",
                        tagDescription = desc,
                        supportsImages = supportsImages,
                        family = ActiveProvider.OPENCODE.id,
                    ),
                )
            }
        }
        ProviderModelGroup(
            provider = ActiveProvider.OPENCODE,
            baseName = baseName,
            family = ActiveProvider.OPENCODE.id,
            variants = variants,
            primaryVariant = autoVariant,
        )
    }
}
