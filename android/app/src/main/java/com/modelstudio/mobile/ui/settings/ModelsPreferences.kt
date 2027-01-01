package com.modelstudio.mobile.ui.settings

import com.modelstudio.mobile.uiText

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.modelstudio.mobile.viewmodel.IdeUiState

@Composable
internal fun ModelsPreferences(
    state: IdeUiState,
    workModePanel: @Composable () -> Unit,
    onSetDefaultAgentNow: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(uiText("Varsayılan Ajan"), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        val defModelLbl = when (state.defaultProvider) {
                            com.modelstudio.mobile.data.ActiveProvider.OPENCODE -> state.defaultModelId
                            com.modelstudio.mobile.data.ActiveProvider.CODEX ->
                                state.codexModels.firstOrNull { it.id == state.defaultModelId }?.label ?: state.defaultModelId
                            com.modelstudio.mobile.data.ActiveProvider.CLAUDE ->
                                state.claudeModels.firstOrNull { it.id == state.defaultModelId }?.label ?: state.defaultModelId
                            com.modelstudio.mobile.data.ActiveProvider.TEAM -> uiText("Otomatik")
                            com.modelstudio.mobile.data.ActiveProvider.AGY ->
                                state.quota.models.firstOrNull { it.id == state.defaultModelId }?.label ?: state.selectedModelLabel
                        }
                        val defEff = state.defaultEffort.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
                        Text(
                            text = uiText("{0} · {1}{3} • Mod: {2}", state.defaultProvider.title, defModelLbl.ifBlank { uiText("Varsayılan") }, state.defaultAgentMode, defEff),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    FilledTonalButton(onClick = onSetDefaultAgentNow) {
                        Text(uiText("Şimdikini Kaydet"))
                    }
                }
            }
        }
        item { workModePanel() }
    }
}
