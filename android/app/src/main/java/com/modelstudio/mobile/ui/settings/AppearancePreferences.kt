package com.modelstudio.mobile.ui.settings

import com.modelstudio.mobile.uiText

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.modelstudio.mobile.data.BridgeClient
import com.modelstudio.mobile.viewmodel.IdeUiState
import kotlinx.serialization.json.JsonObject

@Composable
internal fun AppearancePreferences(
    state: IdeUiState,
    onUpdateConfig: (JsonObject) -> Unit,
    onToggleShowTokenUsage: (Boolean) -> Unit,
) {
    val s = state.config.settings
    val opts = state.config.options
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            OptionSection(
                title = uiText("Görünüm"),
                options = opts.colorScheme,
                selected = s.colorScheme,
                labelMapper = { when (it) {
                    "system" -> uiText("Sistem")
                    "dark" -> uiText("Koyu")
                    "light" -> uiText("Aydınlık")
                    "tokyo_night" -> "Tokyo Night"
                    "dracula" -> "Dracula"
                    else -> it
                } },
                onSelect = { onUpdateConfig(BridgeClient.buildConfigPatch(colorScheme = it)) },
            )
        }

        item { com.modelstudio.mobile.ui.auth.LanguagePicker() }
        item {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                ConfigSwitchRow(
                    title = uiText("Token Kullanımını Göster"),
                    subtitle = uiText("Sohbette bağlam ve harcanan token sayacını göster"),
                    checked = state.showTokenUsage,
                    onCheckedChange = onToggleShowTokenUsage,
                )
            }
        }
        item {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                ConfigSwitchRow(
                    title = uiText("Bildirimler"),
                    subtitle = uiText("Görev tamamlandığında bildirim göster"),
                    checked = s.notifications,
                    onCheckedChange = { onUpdateConfig(BridgeClient.buildConfigPatch(notifications = it)) },
                )
            }
        }
        item { com.modelstudio.mobile.ui.auth.AuthorCredit() }
    }
}
