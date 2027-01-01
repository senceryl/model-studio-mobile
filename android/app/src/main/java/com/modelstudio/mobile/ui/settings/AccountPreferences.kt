package com.modelstudio.mobile.ui.settings

import com.modelstudio.mobile.uiText

import androidx.compose.runtime.*
import com.modelstudio.mobile.data.BridgeClient
import com.modelstudio.mobile.viewmodel.IdeUiState
import kotlinx.serialization.json.JsonObject

@Composable
internal fun AntigravityCreditPreference(
    state: IdeUiState,
    onUpdateConfig: (JsonObject) -> Unit,
) {
    ConfigSwitchRow(
        title = uiText("Google One AI Kredi Yedeği"),
        subtitle = uiText("Antigravity ana kotası bittiğinde Google One AI kredilerinden devam et"),
        checked = state.config.settings.useG1Credits,
        onCheckedChange = { onUpdateConfig(BridgeClient.buildConfigPatch(useG1Credits = it)) },
    )
}
