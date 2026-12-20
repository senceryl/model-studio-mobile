package com.antigravity.mobile.studio

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.antigravity.mobile.data.ActiveProvider
import com.antigravity.mobile.data.ModelQuotaItem
import com.antigravity.mobile.data.ProviderModelGroup
import com.antigravity.mobile.data.ProviderModelVariant
import com.antigravity.mobile.uiText
import com.antigravity.mobile.viewmodel.IdeUiState
import com.antigravity.mobile.viewmodel.IdeViewModel
import java.util.Locale

internal fun Studio.openCodeChoices(api: Boolean) = if (api) {
    openCodeCatalog.filterValues { it.api }.keys.toList()
} else openCodeModels.ifEmpty { openCodeCatalog.filterValues { !it.api }.keys.toList() }

internal fun formatOpenCodeModelLabel(id: String): String {
    val raw = id.trim().substringAfter('/')
    if (raw.isBlank()) return id.trim().ifBlank { "OpenCode" }
    val normalized = raw.replace(Regex("(?i)^qwen(\\d)"), "qwen-$1")
    return normalized.split('-').filter { it.isNotBlank() }.joinToString(" ") { part ->
        when (val lower = part.lowercase(Locale.ROOT)) {
            "deepseek" -> "DeepSeek"
            "minimax" -> "MiniMax"
            "glm" -> "GLM"
            "vl" -> "VL"
            "hy4" -> "HY4"
            "subq" -> "SubQ"
            "gpt" -> "GPT"
            "kimi" -> "Kimi"
            "qwen" -> "Qwen"
            "nemotron" -> "Nemotron"
            "mimo" -> "MiMo"
            else -> if (lower.startsWith("v") && lower.length > 1 && lower[1].isDigit()) {
                "V" + lower.drop(1)
            } else {
                lower.replaceFirstChar { it.titlecase(Locale.ROOT) }
            }
        }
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

@Composable
internal fun OpenCodeSelections(s: Studio, state: IdeUiState, vm: IdeViewModel) {
    val p = s.data.profile(Agent.OPENCODE)
    val effort = state.workspaceContextStore.openCodeEffort
    val enabled = s.idle && !s.teamActive && !state.isSendingPrompt
    val supported = openCodeCatalog[p.model]?.efforts.orEmpty()
        .sortedBy { LiveModelParsers.effortSortOrder(it) }
    Text(
        text = "${formatOpenCodeModelLabel(p.model)} (${p.model})",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (supported.isNotEmpty() || effort.isNotBlank()) {
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = uiText("Seviye:"),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            (listOf("") + supported).forEach { id ->
                FilterChip(
                    selected = effort == id,
                    enabled = enabled,
                    onClick = { vm.setOpenCodeConfig(effort = id) },
                    label = {
                        Text(if (id.isBlank()) uiText("Otomatik") else LiveModelParsers.formatEffortTierLabel(id))
                    },
                )
            }
        }
    }
}
