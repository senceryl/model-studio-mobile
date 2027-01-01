package com.modelstudio.mobile.ui.auth

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.modelstudio.mobile.runtime.AccessPreset
import com.modelstudio.mobile.uiText
import com.modelstudio.mobile.viewmodel.IdeUiState
import com.modelstudio.mobile.viewmodel.IdeViewModel

private fun AccessPreset.label() = when (this) {
    AccessPreset.LIMITED -> uiText("Dar erişim")
    AccessPreset.BALANCED -> uiText("Dengeli")
    AccessPreset.WIDE -> uiText("Geniş erişim")
}

@Composable
private fun Presets(selected: AccessPreset?, select: (AccessPreset) -> Unit) {
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AccessPreset.entries.forEach { preset ->
            val active = selected == preset
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .semantics(mergeDescendants = true) {
                        role = Role.RadioButton
                        this.selected = active
                        contentDescription = preset.label()
                        stateDescription = if (active) uiText("Seçili") else uiText("Seçili değil")
                    }
                    .testTag("access-preset-${preset.name}")
                    .selectable(active, role = Role.RadioButton) { select(preset) },
                shape = MaterialTheme.shapes.large,
                color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
            ) {
                Row(Modifier.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    RadioButton(active, onClick = null)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(preset.label(), style = MaterialTheme.typography.titleMedium)
                        Text(when (preset) {
                            AccessPreset.LIMITED -> uiText("Codex salt okunur. Claude, Antigravity ve OpenCode planlama modunda. Otomatik görev devri kapalı.")
                            AccessPreset.BALANCED -> uiText("Proje dosyaları düzenlenebilir. Antigravity araçlar için, ekip görev devri için onay ister. OpenCode kendi izin kurallarını uygular.")
                            AccessPreset.WIDE -> uiText("Ajanlar onay almadan araç çalıştırabilir ve proje dışındaki dosyaları değiştirebilir. Otomatik görev devri açık. Yalnızca güvendiğiniz projelerde kullanın.")
                        }, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        Text(uiText("Bu seçim Android izinlerini, engelleme kurallarını veya ücretli API ayarlarını değiştirmez. Daha sonra Ayarlar bölümünden değiştirebilirsiniz."),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun FirstAccessScreen(vm: IdeViewModel, state: IdeUiState) {
    var selected by rememberSaveable { mutableStateOf(AccessPreset.WIDE) }
    val saving by vm.savingPreset.collectAsStateWithLifecycle()
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        BoxWithConstraints(Modifier.safeDrawingPadding().padding(16.dp), contentAlignment = Alignment.Center) {
            val wide = maxWidth >= 760.dp
            val intro: @Composable () -> Unit = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    com.modelstudio.mobile.ui.theme.StudioMark(Modifier.size(32.dp))
                    Text("Model Studio", style = MaterialTheme.typography.titleLarge)
                }
                Spacer(Modifier.height(14.dp))
                Text(uiText("Erişim profili seç"), style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.semantics { heading() }.testTag("first-access-heading"))
                LanguagePicker()
            }
            Row(Modifier.widthIn(max = 980.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                if (wide) Column(Modifier.width(296.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) { intro() }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (!wide) intro()
                    Presets(selected) { if (!saving) selected = it }
                    state.errorMessage?.let {
                        Text(it, color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    }
                    Button(onClick = { vm.applyAccessPreset(selected) }, enabled = !saving,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("first-access-continue")) {
                        Text(uiText("Devam Et") + " · " + selected.label())
                    }
                }
            }
        }
    }
}

@Composable
internal fun AccessDialog(vm: IdeViewModel, close: () -> Unit) {
    var selected by rememberSaveable { mutableStateOf<AccessPreset?>(null) }
    val saving by vm.savingPreset.collectAsStateWithLifecycle()
    AlertDialog(
        onDismissRequest = close,
        title = { Text(uiText("Erişim profili seç")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Presets(selected) { selected = it }
            }
        },
        confirmButton = {
            Button(enabled = selected != null && !saving, onClick = {
                selected?.let(vm::applyAccessPreset)
                close()
            }) { Text(uiText("Uygula")) }
        },
        dismissButton = { TextButton(onClick = close) { Text(uiText("İptal")) } },
    )
}
