package com.antigravity.mobile.ui.auth

import androidx.compose.foundation.Image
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.antigravity.mobile.R
import com.antigravity.mobile.runtime.AccessPreset
import com.antigravity.mobile.uiText
import com.antigravity.mobile.viewmodel.IdeUiState
import com.antigravity.mobile.viewmodel.IdeViewModel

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
                modifier = Modifier.fillMaxWidth().selectable(active, role = Role.RadioButton) { select(preset) },
                shape = MaterialTheme.shapes.large,
                color = if (active) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer,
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
    Surface(Modifier.fillMaxSize()) {
        Box(Modifier.safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 580.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Image(painterResource(R.drawable.model_studio_logo), null, Modifier.size(60.dp))
                Text("Model Studio", style = MaterialTheme.typography.headlineMedium)
                AuthorCredit()
                StartControls(state.privilege.pcAdbGranted, vm::checkPcAdb)
                Text(uiText("Erişim profili seç"), style = MaterialTheme.typography.titleLarge)
                Presets(selected) { if (!saving) selected = it }
                state.errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Button(onClick = { vm.applyAccessPreset(selected) }, enabled = !saving, modifier = Modifier.fillMaxWidth()) {
                    Text(uiText("Devam Et") + " · " + selected.label())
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
