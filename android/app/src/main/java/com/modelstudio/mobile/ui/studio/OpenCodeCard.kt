package com.modelstudio.mobile.ui.studio

import com.modelstudio.mobile.studio.*

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.modelstudio.mobile.data.ActiveProvider
import com.modelstudio.mobile.data.ModelQuotaItem
import com.modelstudio.mobile.data.ProviderModelGroup
import com.modelstudio.mobile.data.ProviderModelVariant
import com.modelstudio.mobile.uiText
import com.modelstudio.mobile.viewmodel.IdeUiState
import com.modelstudio.mobile.viewmodel.IdeViewModel
import java.util.Locale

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
