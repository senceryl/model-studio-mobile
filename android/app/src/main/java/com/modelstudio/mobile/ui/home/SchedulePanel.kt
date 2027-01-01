package com.modelstudio.mobile.ui.home

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.modelstudio.mobile.runtime.ScheduleMutationAction
import com.modelstudio.mobile.ui.settings.AutomationsPreferences
import com.modelstudio.mobile.uiText
import com.modelstudio.mobile.viewmodel.IdeUiState
import com.modelstudio.mobile.viewmodel.IdeViewModel
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun SchedulePanel(vm: IdeViewModel, state: IdeUiState) {
    var input by remember { mutableStateOf(state.scheduleInput) }
    LaunchedEffect(state.scheduleInput) { input = state.scheduleInput }
    val proposal = state.schedulePreview
    val fmt = remember { DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault()) }
    Dialog(onDismissRequest = vm::closeSchedule) {
        Surface(shape = MaterialTheme.shapes.large) {
            Column(
                Modifier.fillMaxWidth().fillMaxHeight(.92f).imePadding().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("/schedule", style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = vm::closeSchedule) { Text(uiText("Kapat")) }
                }
                if (state.scheduleError.isNotBlank()) Text(state.scheduleError, color = MaterialTheme.colorScheme.error)
                if (state.scheduleBusy) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    TextButton(onClick = vm::closeSchedule) { Text(uiText("İptal")) }
                } else if (proposal == null) {
                    OutlinedTextField(input, { input = it }, modifier = Modifier.fillMaxWidth(), maxLines = 3,
                        placeholder = { Text(uiText("10m Projeyi kontrol et")) })
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        Button(onClick = { vm.openSchedule(input) }, enabled = input.isNotBlank()) { Text(uiText("Önizleme")) }
                    }
                    Box(Modifier.weight(1f)) {
                        AutomationsPreferences(vm.automationScheduler, state.activeWorkspace, state.activeProvider.id,
                            vm::upsertAutomation, vm::toggleAutomation, vm::deleteAutomation, vm::runAutomationNow, vm::cancelAutomation)
                    }
                } else {
                    val task = proposal.task
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(actionLabel(proposal.action), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        Text(task.name, style = MaterialTheme.typography.titleMedium)
                        Text(if (task.onceAtMs > 0) fmt.format(Instant.ofEpochMilli(task.onceAtMs)) else task.cron)
                        Text(listOf(task.providerId, task.model, task.effort).filter(String::isNotBlank).joinToString(" · "))
                        Text(shortWorkspacePath(task.workspace), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (task.sessionId.isNotBlank()) {
                            val label = task.sessionTitle.ifBlank { task.sessionId.take(12) }
                            Text(uiText("Bağlı sohbet: {0}", label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        }
                        if (task.requireCharging) Text(uiText("Yalnızca şarjdayken"))
                        if (task.requireNetwork == "any") Text(uiText("İnternet bağlantısı gerekli"))
                        if (task.requireNetwork == "unmetered") Text(uiText("Yalnızca Wi-Fi bağlantısında"))
                        if (task.prompt.trim() != task.name.trim()) Text(task.prompt)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, androidx.compose.ui.Alignment.End)) {
                        TextButton(onClick = { vm.editSchedule() }) { Text(uiText("Geri")) }
                        Button(onClick = vm::confirmSchedule) { Text(confirmLabel(proposal.action)) }
                    }
                }
            }
        }
    }
}

private fun shortWorkspacePath(path: String): String {
    val marker = "/files/home/"
    val idx = path.indexOf(marker)
    return if (idx >= 0) "~/" + path.substring(idx + marker.length) else path
}

private fun actionLabel(action: ScheduleMutationAction): String = when (action) {
    ScheduleMutationAction.CREATE -> uiText("Yeni Zamanlanmış Görev")
    ScheduleMutationAction.UPDATE -> uiText("Görevi Güncelle")
    ScheduleMutationAction.PAUSE -> uiText("Görevi Duraklat")
    ScheduleMutationAction.RESUME -> uiText("Görevi Sürdür")
    ScheduleMutationAction.DELETE -> uiText("Görevi Sil")
}

private fun confirmLabel(action: ScheduleMutationAction): String = when (action) {
    ScheduleMutationAction.CREATE, ScheduleMutationAction.UPDATE -> uiText("Kaydet")
    ScheduleMutationAction.PAUSE -> uiText("Duraklat")
    ScheduleMutationAction.RESUME -> uiText("Sürdür")
    ScheduleMutationAction.DELETE -> uiText("Sil")
}
