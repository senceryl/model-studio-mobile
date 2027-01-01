package com.modelstudio.mobile.ui.settings

import com.modelstudio.mobile.uiText

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.modelstudio.mobile.data.BridgeClient
import com.modelstudio.mobile.viewmodel.IdeUiState
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

@Composable
internal fun PrivacyPreferences(
    state: IdeUiState,
    onUpdateConfig: (JsonObject) -> Unit,
) {
    val s = state.config.settings
    val opts = state.config.options
    var newTrustedPath by remember { mutableStateOf("") }
    var newAllowRule by remember { mutableStateOf("") }
    var newDenyRule by remember { mutableStateOf("") }
    val nonWorkspaceEnabled = (s.allowNonWorkspaceAccess as? JsonPrimitive)?.booleanOrNull
        ?: (s.allowNonWorkspaceAccess?.toString()?.contains("allow", ignoreCase = true) == true)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            OptionSection(
                title = uiText("Antigravity · Araç izin politikası"),
                subtitle = if (s.toolPermission == "always-proceed") {
                    uiText("Uygun araç istekleri otomatik onaylanır. Açık kurallar ve Android izinleri geçerlidir.")
                } else {
                    uiText("Araç istekleri için onay davranışını seçin.")
                },
                options = opts.toolPermission,
                selected = s.toolPermission,
                labelMapper = {
                    when (it) {
                        "always-proceed" -> uiText("Hepsine İzin Ver (Sorulmaz)")
                        "proceed-in-sandbox" -> uiText("Sandbox İçi")
                        "request-review" -> uiText("Onay İste")
                        "strict" -> uiText("Katı")
                        else -> it
                    }
                },
                onSelect = { onUpdateConfig(BridgeClient.buildConfigPatch(toolPermission = it)) },
            )
        }

        // Internet Access
        item {
            OptionSection(
                title = uiText("İnternet Erişim Politikası"),
                options = opts.internetAccess,
                selected = s.internetAccess,
                labelMapper = { when (it) {
                    "allow" -> uiText("İzin ver")
                    "deny" -> uiText("Engelle")
                    "ask" -> uiText("Onay iste")
                    else -> it
                } },
                onSelect = { onUpdateConfig(BridgeClient.buildConfigPatch(internetAccess = it)) },
            )
        }

        item {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                ConfigSwitchRow(
                    title = uiText("Terminal Sandbox"),
                    subtitle = uiText("Antigravity için yalıtım iste. Manuel terminal ve cihaz yetkileri ayrı yönetilir."),
                    checked = s.enableTerminalSandbox,
                    onCheckedChange = { onUpdateConfig(BridgeClient.buildConfigPatch(enableTerminalSandbox = it)) },
                )
                ConfigSwitchRow(
                    title = uiText("Workspace Dışı Erişim"),
                    subtitle = uiText("Çalışma alanı dışındaki dosya okumalarına izin ver"),
                    checked = nonWorkspaceEnabled,
                    onCheckedChange = { onUpdateConfig(BridgeClient.buildConfigPatch(allowNonWorkspaceAccess = it)) },
                )
            }
        }
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(uiText("Güvenilen Çalışma Alanları (trustedWorkspaces)"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    s.trustedWorkspaces.forEach { ws ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(ws, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
                            IconButton(onClick = {
                                onUpdateConfig(BridgeClient.buildConfigPatch(trustedWorkspaces = s.trustedWorkspaces - ws))
                            }) {
                                Icon(Icons.Default.Delete, contentDescription = uiText("Kaldır"))
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = newTrustedPath,
                            onValueChange = { newTrustedPath = it },
                            placeholder = { Text("/sdcard/Projeler/...") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        FilledIconButton(onClick = {
                            if (newTrustedPath.isNotBlank()) {
                                onUpdateConfig(BridgeClient.buildConfigPatch(trustedWorkspaces = s.trustedWorkspaces + newTrustedPath.trim()))
                                newTrustedPath = ""
                            }
                        }) {
                            Icon(Icons.Default.Add, contentDescription = uiText("Ekle"))
                        }
                    }
                }
            }
        }

        // Permission Rules (allow / deny)
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(uiText("Komut İzin Kuralları (permissions.allow / deny)"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text(uiText("İzinli Kurallar ({0})", s.permissions.allow.size), style = MaterialTheme.typography.labelMedium)
                    s.permissions.allow.forEach { rule ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(rule, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
                            IconButton(onClick = {
                                onUpdateConfig(BridgeClient.buildConfigPatch(allowRules = s.permissions.allow - rule))
                            }) {
                                Icon(Icons.Default.Delete, contentDescription = uiText("Sil"))
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = newAllowRule,
                            onValueChange = { newAllowRule = it },
                            placeholder = { Text("command(gradle)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        FilledIconButton(onClick = {
                            if (newAllowRule.isNotBlank()) {
                                onUpdateConfig(BridgeClient.buildConfigPatch(allowRules = s.permissions.allow + newAllowRule.trim()))
                                newAllowRule = ""
                            }
                        }) {
                            Icon(Icons.Default.Add, contentDescription = uiText("İzin Ekle"))
                        }
                    }

                    HorizontalDivider()
                    Text(uiText("Engelli Kurallar ({0})", s.permissions.deny.size), style = MaterialTheme.typography.labelMedium)
                    s.permissions.deny.forEach { rule ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(rule, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
                            IconButton(onClick = {
                                onUpdateConfig(BridgeClient.buildConfigPatch(denyRules = s.permissions.deny - rule))
                            }) {
                                Icon(Icons.Default.Delete, contentDescription = uiText("Sil"))
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = newDenyRule,
                            onValueChange = { newDenyRule = it },
                            placeholder = { Text("command(rm -rf)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        FilledIconButton(onClick = {
                            if (newDenyRule.isNotBlank()) {
                                onUpdateConfig(BridgeClient.buildConfigPatch(denyRules = s.permissions.deny + newDenyRule.trim()))
                                newDenyRule = ""
                            }
                        }) {
                            Icon(Icons.Default.Add, contentDescription = uiText("Engel Ekle"))
                        }
                    }
                }
            }
        }
    }
}
