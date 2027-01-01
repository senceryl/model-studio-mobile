package com.modelstudio.mobile.ui.settings

import com.modelstudio.mobile.uiText

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.modelstudio.mobile.viewmodel.IdeUiState

@Composable
internal fun ExtensionsPreferences(
    state: IdeUiState,
    onToggleMcp: (String, Boolean) -> Unit,
    onSaveMcp: (com.modelstudio.mobile.data.McpServerItem) -> Unit,
    onDeleteMcp: (String) -> Unit,
    onImportMcpJson: (String) -> Unit,
) {
    var showMcpEditorDialog by remember { mutableStateOf(false) }
    var editingMcpItem by remember { mutableStateOf<com.modelstudio.mobile.data.McpServerItem?>(null) }
    var showMcpJsonDialog by remember { mutableStateOf(false) }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(uiText("MCP Sunucuları (mcp_config.json)"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            Text(
                                uiText("Stdio ve HTTP sunucularını yönetin. Değişiklikleri uygulamak için görevler bitince motoru yeniden başlatın."),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(
                                onClick = { showMcpJsonDialog = true },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Text("JSON", style = MaterialTheme.typography.labelSmall)
                            }
                            FilledTonalButton(
                                onClick = {
                                    editingMcpItem = null
                                    showMcpEditorDialog = true
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(uiText("Ekle"), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }

                    if (state.customizations.mcpServers.isEmpty()) {
                        Text(
                            uiText("Henüz MCP sunucusu tanımlı değil. Stdio (command/args) veya HTTP (url) sunucusu ekleyin."),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        state.customizations.mcpServers.forEach { mcp ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        Text(mcp.name, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace)
                                        Text(
                                            mcp.status.ifBlank { if (mcp.enabled) uiText("Aktif") else uiText("Devre dışı") },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        IconButton(
                                            onClick = {
                                                editingMcpItem = mcp
                                                showMcpEditorDialog = true
                                            },
                                        ) {
                                            Icon(Icons.Default.Edit, contentDescription = uiText("Düzenle"))
                                        }
                                        IconButton(onClick = { onDeleteMcp(mcp.name) }) {
                                            Icon(Icons.Default.Delete, contentDescription = uiText("Sil"))
                                        }
                                        Switch(
                                            checked = mcp.enabled,
                                            onCheckedChange = { onToggleMcp(mcp.name, it) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Installed Skills
        item {
            Text(uiText("Yüklü Skill'ler ({0})", state.customizations.skills.size), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
        items(state.customizations.skills) { skill ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text(skill.name, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                        Text(skill.scope, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                    if (skill.description.isNotBlank()) {
                        Text(skill.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }

    if (showMcpEditorDialog) {
        val initial = editingMcpItem
        var name by remember(initial) { mutableStateOf(initial?.name.orEmpty()) }
        var transport by remember(initial) { mutableStateOf(initial?.transport?.ifBlank { "stdio" } ?: "stdio") }
        var command by remember(initial) { mutableStateOf(initial?.command.orEmpty()) }
        var argsText by remember(initial) { mutableStateOf(initial?.args?.joinToString("\n").orEmpty()) }
        var url by remember(initial) { mutableStateOf(initial?.url.orEmpty()) }
        var headerKey by remember(initial) { mutableStateOf(initial?.headers?.keys?.firstOrNull().orEmpty()) }
        var headerVal by remember(initial) { mutableStateOf(initial?.headers?.values?.firstOrNull().orEmpty()) }
        var enabled by remember(initial) { mutableStateOf(initial?.enabled ?: true) }

        AlertDialog(
            onDismissRequest = { showMcpEditorDialog = false },
            title = { Text(if (initial == null) uiText("MCP Sunucusu Ekle") else uiText("MCP Sunucusunu Düzenle")) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text(uiText("Sunucu Adı (ör. sqlite-helper)")) },
                        singleLine = true,
                        enabled = initial == null,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = transport == "stdio",
                            onClick = { transport = "stdio" },
                            label = { Text("Stdio") },
                        )
                        FilterChip(
                            selected = transport == "http",
                            onClick = { transport = "http" },
                            label = { Text("Streamable HTTP") },
                        )
                    }
                    if (transport == "http") {
                        OutlinedTextField(
                            value = url,
                            onValueChange = { url = it },
                            label = { Text(uiText("Endpoint URL (https://.../mcp)")) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = headerKey,
                            onValueChange = { headerKey = it },
                            label = { Text(uiText("İlk başlık (diğerleri korunur)")) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = headerVal,
                            onValueChange = { headerVal = it },
                            label = { Text(uiText("Header Değeri (opsiyonel)")) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        OutlinedTextField(
                            value = command,
                            onValueChange = { command = it },
                            label = { Text(uiText("Komut (npx, python3, uvx...)")) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = argsText,
                            onValueChange = { argsText = it },
                            label = { Text(uiText("Her satıra bir argüman")) },
                            maxLines = 4,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            },
            confirmButton = {
                val canSave = name.isNotBlank() &&
                    if (transport == "http") url.isNotBlank() else command.isNotBlank()
                Button(
                    onClick = {
                        val parsedArgs = if (argsText.isEmpty()) emptyList() else argsText.lines()
                        val parsedHeaders = initial?.headers.orEmpty().toMutableMap()
                        initial?.headers?.keys?.firstOrNull()?.let { parsedHeaders.remove(it) }
                        if (headerKey.isNotBlank()) parsedHeaders[headerKey.trim()] = headerVal.trim()
                        onSaveMcp(
                            com.modelstudio.mobile.data.McpServerItem(
                                name = name.trim(),
                                enabled = enabled,
                                transport = transport,
                                url = if (transport == "http") url.trim() else "",
                                env = initial?.env.orEmpty(),
                                command = command.trim(),
                                args = parsedArgs,
                                headers = parsedHeaders,
                            )
                        )
                        showMcpEditorDialog = false
                    },
                    enabled = canSave,
                ) { Text(uiText("Kaydet")) }
            },
            dismissButton = {
                TextButton(onClick = { showMcpEditorDialog = false }) { Text(uiText("İptal")) }
            },
        )
    }

    if (showMcpJsonDialog) {
        var rawJson by remember {
            mutableStateOf(
                """{
  "mcpServers": {
    "sqlite-helper": {
      "command": "npx",
      "args": ["-y", "mcp-sqlite"]
    }
  }
}"""
            )
        }
        AlertDialog(
            onDismissRequest = { showMcpJsonDialog = false },
            title = { Text(uiText("mcp_config.json İçe Aktar")) },
            text = {
                OutlinedTextField(
                    value = rawJson,
                    onValueChange = { rawJson = it },
                    label = { Text("MCP JSON") },
                    minLines = 6,
                    maxLines = 12,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onImportMcpJson(rawJson)
                        showMcpJsonDialog = false
                    },
                    enabled = rawJson.isNotBlank(),
                ) { Text(uiText("İçe Aktar")) }
            },
            dismissButton = {
                TextButton(onClick = { showMcpJsonDialog = false }) { Text(uiText("İptal")) }
            },
        )
    }
}
