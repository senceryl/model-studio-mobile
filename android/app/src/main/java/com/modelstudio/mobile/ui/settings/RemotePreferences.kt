package com.modelstudio.mobile.ui.settings

import com.modelstudio.mobile.uiText

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.modelstudio.mobile.ui.theme.IdeIcons
import com.modelstudio.mobile.ui.theme.IdeSemanticColors
import com.modelstudio.mobile.viewmodel.IdeUiState
import kotlinx.coroutines.delay

@Composable
internal fun RemotePreferences(
    state: IdeUiState,
    onToggleBackground: (Boolean) -> Unit,
    onOpenUrl: (String) -> Unit,
    onStartOfficialRemote: () -> Unit,
    onStopOfficialRemote: () -> Unit,
    onRefreshOfficialRemote: () -> Unit,
    desktop: com.modelstudio.mobile.runtime.DesktopLink? = null,
    onExportHandoff: () -> String = { "" },
    onImportHandoff: (String) -> Unit = {},
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text(uiText("Arka planda çalıştır"), modifier = Modifier.weight(1f))
                Switch(checked = state.workspaceContextStore.remoteInBackground, onCheckedChange = onToggleBackground)
            }
        }
        if (desktop != null) item { DesktopShareCard(desktop) }
        item {
            OfficialRemoteControlCard(
                snap = state.officialRemote,
                onStart = onStartOfficialRemote,
                onStop = onStopOfficialRemote,
                onRefresh = onRefreshOfficialRemote,
                onOpenUrl = onOpenUrl,
            )
        }
        item { HandoffCard(onExportHandoff, onImportHandoff) }
    }
}

@Composable
private fun HandoffCard(onExportHandoff: () -> String, onImportHandoff: (String) -> Unit) {
    var showImportDialog by remember { mutableStateOf(false) }
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                uiText("Telefon ↔ PC/VPS Oturum Devri (Handoff)"),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
            Text(
                uiText("Sohbeti doğrulama özetiyle birlikte JSON olarak aktarın. Bilinen anahtarlar maskelenir. Paylaşmadan önce içeriği inceleyin."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            HandoffActions(onExportHandoff, onImportHandoff) { showImportDialog = true }
        }
    }
    if (showImportDialog) ImportDialog(onImportHandoff) { showImportDialog = false }
}

@Composable
private fun ImportDialog(onImportHandoff: (String) -> Unit, close: () -> Unit) {
    var raw by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { close() },
        title = { Text(uiText("Oturum Devri Paketini İçe Aktar")) },
        text = {
            OutlinedTextField(
                value = raw,
                onValueChange = { raw = it },
                label = { Text(uiText("Handoff JSON")) },
                minLines = 4,
                maxLines = 8,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            Button(
                onClick = {
                    onImportHandoff(raw)
                    close()
                },
                enabled = raw.isNotBlank(),
            ) { Text(uiText("İçe Aktar")) }
        },
        dismissButton = {
            TextButton(onClick = { close() }) { Text(uiText("İptal")) }
        },
    )
}
