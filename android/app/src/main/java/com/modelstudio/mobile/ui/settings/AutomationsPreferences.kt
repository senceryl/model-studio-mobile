package com.modelstudio.mobile.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.FilterChip
import com.modelstudio.mobile.data.ActiveProvider
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.modelstudio.mobile.engine.CronExpression
import com.modelstudio.mobile.runtime.AutomationScheduler
import com.modelstudio.mobile.runtime.ScheduledAutomation
import com.modelstudio.mobile.uiText
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun AutomationsPreferences(
    scheduler: AutomationScheduler,
    activeWorkspace: String,
    activeProviderId: String,
    onUpsert: (ScheduledAutomation) -> Unit,
    onToggle: (String, Boolean) -> Unit,
    onDelete: (String) -> Unit,
    onRunNow: (ScheduledAutomation) -> Unit,
    onCancelRun: (String) -> Unit = {},
) {
    val tasks by scheduler.tasks.collectAsState()
    val history by scheduler.history.collectAsState()
    val storageError by scheduler.error.collectAsState()
    var showCreate by remember { mutableStateOf(false) }
    val fmt = remember { DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault()) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("automations-preferences"),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        uiText("Zamanlanmış Otomasyonlar (Cron)"),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.semantics { heading() },
                    )
                    Text(
                        uiText("Proje denetimi, test çalıştırma veya periyodik özetler için cron tabanlı ajan görevleri tanımlayın."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    storageError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    FilledTonalButton(
                        onClick = { showCreate = true },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("automation-add-btn"),
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(uiText("Yeni Zamanlanmış Görev"))
                    }
                }
            }
        }

        if (tasks.isEmpty()) {
            item {
                Text(
                    uiText("Henüz zamanlanmış görev yok."),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            items(tasks, key = { it.id }) { task ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("automation-card-${task.id}"),
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .semantics(mergeDescendants = true) {
                                        contentDescription = "${task.name} (${task.cron})"
                                        stateDescription = if (task.enabled) uiText("Aktif") else uiText("Pasif")
                                    },
                            ) {
                                val shortPath = task.workspace.indexOf("/files/home/").let { idx ->
                                    if (idx >= 0) "~/" + task.workspace.substring(idx + "/files/home/".length) else task.workspace
                                }
                                Text(task.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                Text(
                                    "${task.timeLabel(fmt)} · ${task.providerId} ${task.model}\n$shortPath",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                if (task.sessionId.isNotBlank()) {
                                    Text(
                                        uiText("Bağlı sohbet: {0}", task.sessionTitle.ifBlank { task.sessionId.take(12) }),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.secondary,
                                    )
                                }
                            }
                            Switch(
                                enabled = task.canToggle(),
                                checked = task.enabled,
                                onCheckedChange = { onToggle(task.id, it) },
                                modifier = Modifier.semantics {
                                    role = Role.Switch
                                    contentDescription = task.name
                                },
                            )
                        }
                        if (task.prompt.trim() != task.name.trim()) {
                            Text(
                                task.prompt,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 3,
                            )
                        }
                        if (task.nextRunMs > 0L) {
                            Text(
                                uiText("Sonraki çalışma: {0}", fmt.format(Instant.ofEpochMilli(task.nextRunMs))),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        networkLabel(task.requireNetwork)?.let { label ->
                            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (task.lastStatus in setOf("QUEUED", "RUNNING")) {
                            TextButton(onClick = { onCancelRun(task.id) }) { Text(uiText("Durdur")) }
                        }
                        if (task.lastStatus.isNotBlank()) {
                            Text(
                                uiText("Son durum: {0}", task.lastStatus),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(
                                onClick = { onRunNow(task) },
                                enabled = task.lastStatus !in setOf("QUEUED", "RUNNING"),
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null)
                                Spacer(Modifier.width(4.dp))
                                Text(uiText("Şimdi Çalıştır"))
                            }
                            IconButton(
                                onClick = { onDelete(task.id) },
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = uiText("Sil"))
                            }
                        }
                    }
                }
            }
        }

        if (history.isNotEmpty()) {
            item {
                HorizontalDivider()
                Text(
                    uiText("Son Çalışma Geçmişi ({0})", history.size),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(top = 8.dp).semantics { heading() },
                )
            }
            items(history.reversed(), key = { it.runId }) { run ->
                Text(
                    text = "[${run.status}] ${run.taskName} · ${fmt.format(Instant.ofEpochMilli(run.startedAtMs))}\n${run.summary}",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    if (showCreate) {
        CreateAutomationDialog(
            activeWorkspace = activeWorkspace,
            activeProviderId = activeProviderId,
            onDismiss = { showCreate = false },
            onSave = {
                onUpsert(it)
                showCreate = false
            },
        )
    }
}

@Composable
private fun CreateAutomationDialog(
    activeWorkspace: String,
    activeProviderId: String,
    onDismiss: () -> Unit,
    onSave: (ScheduledAutomation) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var cron by remember { mutableStateOf("0 9 * * 1-5") }
    var prompt by remember { mutableStateOf("") }
    var requireCharging by remember { mutableStateOf(false) }
    var requireNetwork by remember { mutableStateOf("none") }
    var catchUp by remember { mutableStateOf(false) }
    var provider by remember { mutableStateOf(activeProviderId.takeUnless { it == "team" }.orEmpty()) }
    val folder = remember { activeWorkspace }
    val cronValid = remember(cron) { CronExpression.isValid(cron) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(uiText("Yeni Zamanlanmış Görev")) },
        text = {
            CreateAutomationForm(
                folder = folder,
                provider = provider,
                name = name,
                cron = cron,
                cronValid = cronValid,
                prompt = prompt,
                requireCharging = requireCharging,
                requireNetwork = requireNetwork,
                catchUp = catchUp,
                onProvider = { provider = it },
                onName = { name = it },
                onCron = { cron = it },
                onPrompt = { prompt = it.take(8000) },
                onCharging = { requireCharging = it },
                onNetwork = { requireNetwork = it },
                onCatchUp = { catchUp = it },
            )
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        ScheduledAutomation(
                            name = name, cron = cron, workspace = folder, providerId = provider,
                            catchUp = catchUp, prompt = prompt, requireCharging = requireCharging, requireNetwork = requireNetwork,
                        )
                    )
                },
                enabled = folder.isNotBlank() && provider.isNotBlank() && name.isNotBlank() && prompt.isNotBlank() && cronValid,
                modifier = Modifier.testTag("automation-save-btn"),
            ) { Text(uiText("Kaydet")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(uiText("İptal")) } },
    )
}

@Composable
private fun CreateAutomationForm(
    folder: String,
    provider: String,
    name: String,
    cron: String,
    cronValid: Boolean,
    prompt: String,
    requireCharging: Boolean,
    requireNetwork: String,
    catchUp: Boolean,
    onProvider: (String) -> Unit,
    onName: (String) -> Unit,
    onCron: (String) -> Unit,
    onPrompt: (String) -> Unit,
    onCharging: (Boolean) -> Unit,
    onNetwork: (String) -> Unit,
    onCatchUp: (Boolean) -> Unit,
) {
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(folder, style = MaterialTheme.typography.labelSmall)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ActiveProvider.entries.filterNot { it == ActiveProvider.TEAM }.forEach { agent ->
                FilterChip(provider == agent.id, { onProvider(agent.id) }, { Text(agent.title) })
            }
        }
        Text(uiText("Görev ayrı çalışır. Sohbet taslağı ve ekleri gönderilmez. API kullanımı ücretli olabilir."), style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(value = name, onValueChange = onName, label = { Text(uiText("Görev adı")) }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("automation-name-input"))
        OutlinedTextField(value = cron, onValueChange = onCron, label = { Text(uiText("Cron ifadesi (ör: 0 9 * * 1-5 veya @daily)")) }, isError = !cronValid, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("automation-cron-input"))
        OutlinedTextField(value = prompt, onValueChange = onPrompt, label = { Text(uiText("Ajan istemi")) }, minLines = 2, maxLines = 4, modifier = Modifier.fillMaxWidth().testTag("automation-prompt-input"))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text(uiText("Yalnızca şarjdayken çalıştır"), style = MaterialTheme.typography.bodySmall)
            Switch(checked = requireCharging, onCheckedChange = onCharging)
        }
        NetworkConditionSelector(requireNetwork, onNetwork)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(uiText("5 dakikadan fazla gecikirse bir kez çalıştır"), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            Switch(checked = catchUp, onCheckedChange = onCatchUp)
        }
    }
}

private fun ScheduledAutomation.timeLabel(fmt: DateTimeFormatter) =
    if (onceAtMs > 0) fmt.format(Instant.ofEpochMilli(onceAtMs)) else cron

private fun ScheduledAutomation.canToggle() = onceAtMs == 0L || onceAtMs > System.currentTimeMillis()

private fun networkLabel(mode: String): String? = when (mode) {
    "unmetered" -> uiText("Yalnızca Wi-Fi bağlantısında")
    "any" -> uiText("İnternet bağlantısı gerekli")
    else -> null
}

@Composable
private fun NetworkConditionSelector(selected: String, onSelect: (String) -> Unit) {
    Text(uiText("Ağ koşulu"), style = MaterialTheme.typography.labelSmall)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(selected == "none", { onSelect("none") }, { Text(uiText("Fark etmez")) })
        FilterChip(selected == "any", { onSelect("any") }, { Text(uiText("İnternet")) })
        FilterChip(selected == "unmetered", { onSelect("unmetered") }, { Text(uiText("Yalnızca Wi-Fi")) })
    }
}
