package com.antigravity.mobile.ui.settings

import com.antigravity.mobile.uiText

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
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
import com.antigravity.mobile.data.BridgeClient
import com.antigravity.mobile.runtime.CloudCodeQuotaClient
import com.antigravity.mobile.runtime.OfficialRemoteSnapshot
import com.antigravity.mobile.ui.theme.IdeIcons
import com.antigravity.mobile.ui.theme.IdeSemanticColors
import com.antigravity.mobile.viewmodel.IdeUiState
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

@Composable
fun ConfigScreen(
    state: IdeUiState,
    onUpdateConfig: (JsonObject) -> Unit,
    workModePanel: @Composable () -> Unit,
    onToggleMcp: (String, Boolean) -> Unit,
    onSaveMcp: (com.antigravity.mobile.data.McpServerItem) -> Unit = {},
    onDeleteMcp: (String) -> Unit = {},
    onImportMcpJson: (String) -> Unit = {},
    onToggleShowTokenUsage: (Boolean) -> Unit = {},
    onSetDefaultAgentNow: () -> Unit = {},
    onToggleWakeLock: (Boolean) -> Unit = {},
    onToggleRemoteControl: (Boolean) -> Unit = {},
    onUpdateRemoteControlPort: (Int) -> Unit = {},
    onRotateRemoteControlPin: () -> Unit = {},
    onSetRemoteControlMode: (String) -> Unit = {},
    onSetRemoteTunnelProvider: (String) -> Unit = {},
    onOpenUrl: (String) -> Unit = {},
    onStartOfficialRemote: () -> Unit = {},
    onStopOfficialRemote: () -> Unit = {},
    onRefreshOfficialRemote: () -> Unit = {},
    onUpdateOrchestratorPolicy: (
        enabled: Boolean,
        policy: String,
        customModelId: String,
        maxWorkers: Int,
        useVerifier: Boolean,
        autoParallel: Boolean,
    ) -> Unit = { _, _, _, _, _, _ -> },
    onLogout: () -> Unit,
    onLogin: () -> Unit,
) {
    val s = state.config.settings
    val opts = state.config.options
    val rc = state.remoteControl
    val clipboard = LocalClipboardManager.current
    var newTrustedPath by remember { mutableStateOf("") }
    var newAllowRule by remember { mutableStateOf("") }
    var newDenyRule by remember { mutableStateOf("") }
    var remotePortInput by remember(rc.port) { mutableStateOf(rc.port.toString()) }
    var copiedValue by remember { mutableStateOf<String?>(null) }
    var showMcpEditorDialog by remember { mutableStateOf(false) }
    var editingMcpItem by remember { mutableStateOf<com.antigravity.mobile.data.McpServerItem?>(null) }
    var showMcpJsonDialog by remember { mutableStateOf(false) }

    LaunchedEffect(copiedValue) {
        if (copiedValue != null) {
            delay(2000L)
            copiedValue = null
        }
    }

    val nonWorkspaceEnabled = (s.allowNonWorkspaceAccess as? JsonPrimitive)?.booleanOrNull
        ?: (s.allowNonWorkspaceAccess?.toString()?.contains("allow", ignoreCase = true) == true)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text(
                text = uiText("Model Studio Ayarları (/config)"),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = uiText("Tema, MCP sunucuları, uzaktan kontrol, güvenlik ve sağlayıcı ayarları."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        item { com.antigravity.mobile.ui.auth.LanguagePicker() }

        // Prominent LAN Remote Control Card (OFF by default!)
        item {
            val statusLabel = when {
                !rc.lastError.isNullOrBlank() && !rc.running -> uiText("Hata")
                rc.running -> uiText("Aktif")
                else -> uiText("Kapalı")
            }
            val statusColor = when {
                !rc.lastError.isNullOrBlank() && !rc.running -> MaterialTheme.colorScheme.error
                rc.running -> IdeSemanticColors.QuotaHigh
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(
                    1.dp,
                    if (rc.running) IdeSemanticColors.QuotaHigh.copy(alpha = 0.55f)
                    else MaterialTheme.colorScheme.outlineVariant,
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                IdeIcons.Language,
                                contentDescription = null,
                                tint = if (rc.running) IdeSemanticColors.QuotaHigh else MaterialTheme.colorScheme.primary,
                            )
                            Column {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = uiText("Uzaktan Kontrol (Web & LAN Remote)"),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = statusColor.copy(alpha = 0.16f),
                                    ) {
                                        Text(
                                            text = statusLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = statusColor,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                        )
                                    }
                                    if (rc.running) {
                                        Text(
                                            text = uiText("Aktif istemci: {0}", rc.connectedClients),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                        Switch(
                            checked = rc.enabled || rc.running,
                            onCheckedChange = onToggleRemoteControl,
                        )
                    }

                    // Mode selector: Web (Internet) | Web + LAN | LAN only
                    Text(uiText("Erişim Modu"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf(
                            "web" to uiText("Web (İnternet)"),
                            "both" to "Web + LAN",
                            "lan" to uiText("Sadece LAN"),
                        ).forEach { (id, label) ->
                            FilterChip(
                                selected = rc.mode == id,
                                onClick = { onSetRemoteControlMode(id) },
                                label = { Text(label) },
                            )
                        }
                    }

                    if (rc.mode != "lan") {
                        Text(uiText("Web Tünel Sağlayıcısı"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf(
                                "cloudflare" to uiText("Cloudflare (Önerilen)"),
                                "pinggy" to uiText("Pinggy (Port 443)"),
                                "localhost_run" to "localhost.run",
                            ).forEach { (id, label) ->
                                FilterChip(
                                    selected = rc.tunnelProvider == id,
                                    onClick = { onSetRemoteTunnelProvider(id) },
                                    label = { Text(label) },
                                )
                            }
                        }
                    }

                    // Port configuration row (collapsed feel; needed for local bind / LAN)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        OutlinedTextField(
                            value = remotePortInput,
                            onValueChange = { v -> remotePortInput = v.filter { it.isDigit() }.take(5) },
                            label = { Text(uiText("Yerel Port (varsayılan 8787)")) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f),
                        )
                        FilledTonalButton(
                            onClick = {
                                val parsed = remotePortInput.toIntOrNull()
                                if (parsed != null && parsed in 1024..65500) {
                                    onUpdateRemoteControlPort(parsed)
                                }
                            },
                            enabled = remotePortInput.toIntOrNull()?.let { it in 1024..65500 && it != rc.port } == true,
                        ) {
                            Text(uiText("Uygula"))
                        }
                    }

                    // Active Web HTTPS URL + LAN URLs + 6-digit PIN
                    if (rc.running) {
                        if (rc.mode != "lan") {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = if (rc.publicUrl.isNotBlank()) IdeSemanticColors.QuotaHigh.copy(alpha = 0.12f)
                                else MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(
                                    1.dp,
                                    if (rc.publicUrl.isNotBlank()) IdeSemanticColors.QuotaHigh.copy(alpha = 0.5f)
                                    else MaterialTheme.colorScheme.outlineVariant,
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = uiText("Web Uzaktan Erişim Adresi (HTTPS)"),
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                        )
                                        Text(
                                            text = when (rc.tunnelStatus) {
                                                "installing" -> uiText("İndiriliyor...")
                                                "connecting" -> uiText("Bağlanıyor...")
                                                "connected" -> uiText("Web Aktif ✓")
                                                "error" -> uiText("Hata")
                                                else -> uiText("Hazır")
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = if (rc.publicUrl.isNotBlank()) IdeSemanticColors.QuotaHigh
                                            else MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                    if (rc.publicUrl.isNotBlank()) {
                                        Text(
                                            text = rc.publicUrl,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            FilledTonalButton(
                                                onClick = {
                                                    clipboard.setText(AnnotatedString(rc.publicUrl))
                                                    copiedValue = rc.publicUrl
                                                },
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                            ) {
                                                Text(if (copiedValue == rc.publicUrl) uiText("Kopyalandı") else uiText("Kopyala"), style = MaterialTheme.typography.labelSmall)
                                            }
                                            OutlinedButton(
                                                onClick = {
                                                    val combo = uiText("{0} (PIN: {1})", rc.publicUrl, rc.pin)
                                                    clipboard.setText(AnnotatedString(combo))
                                                    copiedValue = combo
                                                },
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                            ) {
                                                Text(if (copiedValue?.startsWith(rc.publicUrl) == true && copiedValue != rc.publicUrl) uiText("Kopyalandı") else "URL+PIN", style = MaterialTheme.typography.labelSmall)
                                            }
                                            OutlinedButton(
                                                onClick = { onOpenUrl(rc.publicUrl) },
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                            ) {
                                                Text(uiText("Aç"), style = MaterialTheme.typography.labelSmall)
                                            }
                                        }
                                    } else if (rc.tunnelMessage.isNotBlank()) {
                                        Text(
                                            text = rc.tunnelMessage,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }

                        if (rc.mode != "web") {
                            if (rc.urls.isNotEmpty()) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(uiText("Yerel Ağ (LAN) Adresleri:"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                                    rc.urls.forEach { url ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                                .padding(horizontal = 10.dp, vertical = 6.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = url,
                                                style = MaterialTheme.typography.bodySmall,
                                                fontFamily = FontFamily.Monospace,
                                                modifier = Modifier.weight(1f),
                                            )
                                            TextButton(
                                                onClick = {
                                                    clipboard.setText(AnnotatedString(url))
                                                    copiedValue = url
                                                },
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                            ) {
                                                Icon(
                                                    if (copiedValue == url) Icons.Default.Check else IdeIcons.ContentCopy,
                                                    contentDescription = uiText("URL Kopyala"),
                                                    modifier = Modifier.size(15.dp),
                                                )
                                                Spacer(Modifier.width(4.dp))
                                                Text(if (copiedValue == url) uiText("Kopyalandı") else uiText("Kopyala"), style = MaterialTheme.typography.labelSmall)
                                            }
                                        }
                                    }
                                }
                            } else {
                                Text(
                                    text = uiText("Aktif Wi-Fi/LAN IPv4 adresi tespit edilemedi — cihazın Wi-Fi veya Hotspot'a bağlı olduğundan emin olun."),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = IdeSemanticColors.QuotaMid,
                                )
                            }
                        }

                        // 6-digit PIN row + PIN Yenile
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column {
                                    Text(uiText("6 Haneli Erişim PIN Kodu"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(
                                        text = rc.pin.ifBlank { "------" },
                                        style = MaterialTheme.typography.titleLarge,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    OutlinedButton(
                                        onClick = {
                                            if (rc.pin.isNotBlank()) {
                                                clipboard.setText(AnnotatedString(rc.pin))
                                                copiedValue = rc.pin
                                            }
                                        },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    ) {
                                        Icon(
                                            if (copiedValue == rc.pin) Icons.Default.Check else IdeIcons.ContentCopy,
                                            contentDescription = uiText("PIN Kopyala"),
                                            modifier = Modifier.size(15.dp),
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Text(if (copiedValue == rc.pin) uiText("Kopyalandı") else "PIN", style = MaterialTheme.typography.labelSmall)
                                    }
                                    FilledTonalButton(
                                        onClick = onRotateRemoteControlPin,
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    ) {
                                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(uiText("PIN Yenile"), style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }
                    }

                    if (!rc.lastError.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.errorContainer,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = uiText("Hata: {0}", rc.lastError),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(10.dp),
                            )
                        }
                    }

                    // Warning & troubleshooting guide
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                text = uiText("Güvenlik & Bağlantı Notları"),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = uiText("• Varsayılan olarak kapalıdır; yalnızca güvendiğiniz yerel Wi-Fi ağında açın (tüm API çağrıları 6 haneli PIN + hız sınırlamasıyla korunur).\n") +
                                    uiText("• Otel/kampüs/kurumsal Wi-Fi ağlarında AP İstemci İzolasyonu (Client Isolation) cihazların birbirine erişimini engelleyebilir.\n") +
                                    uiText("• Seçilen port doluysa sunucu otomatik olarak bir sonraki boş porta ({0}..{1}) geçer.\n", rc.port, (rc.port + 8).coerceAtMost(65500)) +
                                    uiText("• Ekran kapalıyken bağlantının kopmaması için WakeLock (Arka Plan Kilidi) açık tutulması önerilir."),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        item { workModePanel() }

        // Tool Permission
        item {
            OptionChipSection(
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
            OptionChipSection(
                title = uiText("İnternet Erişim Politikası (internetAccess)"),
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

        // Color Scheme
        item {
            OptionChipSection(
                title = uiText("Renk Şeması (colorScheme)"),
                options = opts.colorScheme,
                selected = s.colorScheme,
                labelMapper = { when (it) {
                    "system" -> uiText("Sistem")
                    "dark" -> uiText("Koyu")
                    "light" -> uiText("Aydınlık")
                    else -> it
                } },
                onSelect = { onUpdateConfig(BridgeClient.buildConfigPatch(colorScheme = it)) },
            )
        }

        // Switches
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(uiText("Arayüz, Güvenlik & Kredi Anahtarları"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    ConfigSwitchRow(
                        title = uiText("WakeLock (Arka Plan Kilidi)"),
                        subtitle = if (state.wakeLockHeld) {
                            uiText("Aktif (tutuluyor ✓) — ekran kapalıyken CPU & Wi-Fi uyanık kalır")
                        } else {
                            uiText("Ekran kapalıyken ajan ve PRoot görevlerinin kesilmesini önler")
                        },
                        checked = state.wakeLockEnabled,
                        onCheckedChange = onToggleWakeLock,
                    )
                    ConfigSwitchRow(
                        title = uiText("Token Kullanımını Göster"),
                        subtitle = uiText("Sohbette bağlam ve harcanan token sayacını göster"),
                        checked = state.showTokenUsage,
                        onCheckedChange = onToggleShowTokenUsage,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(uiText("Varsayılan Ajan"), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            val defModelLbl = when (state.defaultProvider) {
                                com.antigravity.mobile.data.ActiveProvider.OPENCODE -> state.defaultModelId
                                com.antigravity.mobile.data.ActiveProvider.CODEX ->
                                    state.codexModels.firstOrNull { it.id == state.defaultModelId }?.label ?: state.defaultModelId
                                com.antigravity.mobile.data.ActiveProvider.CLAUDE ->
                                    state.claudeModels.firstOrNull { it.id == state.defaultModelId }?.label ?: state.defaultModelId
                                else ->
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
                    HorizontalDivider()
                    ConfigSwitchRow(
                        title = uiText("Terminal Sandbox (enableTerminalSandbox)"),
                        subtitle = uiText("Komutları izole sandbox içinde çalıştır"),
                        checked = s.enableTerminalSandbox,
                        onCheckedChange = { onUpdateConfig(BridgeClient.buildConfigPatch(enableTerminalSandbox = it)) },
                    )
                    ConfigSwitchRow(
                        title = uiText("Workspace Dışı Erişim (allowNonWorkspaceAccess)"),
                        subtitle = uiText("Çalışma alanı dışındaki dosya okumalarına izin ver"),
                        checked = nonWorkspaceEnabled,
                        onCheckedChange = { onUpdateConfig(BridgeClient.buildConfigPatch(allowNonWorkspaceAccess = it)) },
                    )
                    ConfigSwitchRow(
                        title = uiText("Bildirimler (notifications)"),
                        subtitle = uiText("Görev tamamlandığında bildirim göster"),
                        checked = s.notifications,
                        onCheckedChange = { onUpdateConfig(BridgeClient.buildConfigPatch(notifications = it)) },
                    )
                }
            }
        }

        // Orchestrator & Subagent Model Control (/swarm)
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            IdeIcons.Pets,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = uiText("Alt Ajan & Orkestratör Kontrolü"),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                        )
                    }

                    ConfigSwitchRow(
                        title = uiText("Alt Ajan Politikasını Etkinleştir (Skill)"),
                        subtitle = if (state.orchestratorPolicyEnabled) {
                            uiText("Açık: Mesajlara eklenmez; yalnızca alt ajan gerektiğinde skill olarak okunur.")
                        } else {
                            uiText("Kapalı (Önerilen): CLI varsayılanı kullanılır, mesajlara veya Remote'a ekstra token eklenmez.")
                        },
                        checked = state.orchestratorPolicyEnabled,
                        onCheckedChange = { enabled ->
                            onUpdateOrchestratorPolicy(
                                enabled,
                                state.subagentModelPolicy,
                                state.subagentCustomModelId,
                                state.orchestratorMaxWorkers,
                                state.orchestratorUseVerifier,
                                state.orchestratorAutoParallel,
                            )
                        },
                    )

                    if (state.orchestratorPolicyEnabled) {
                        HorizontalDivider()

                        val tm = state.quota.tieredModels
                        val proChipLabel = if (tm.proLabel.isNotBlank()) uiText("Pro ({0})", tm.proLabel) else "Pro"

                        Text(
                            text = uiText("Alt Ajan Modeli (CLI Destekli Seçenekler)"),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf(
                                "auto" to uiText("Otomatik"),
                                "inherit" to uiText("Ana Model (inherit)"),
                                "pro" to proChipLabel,
                                "flash" to "Flash",
                                "flash_lite" to "Flash Lite",
                            ).forEach { (id, label) ->
                                FilterChip(
                                    selected = state.subagentModelPolicy == id ||
                                        (id == "auto" && state.subagentModelPolicy !in setOf("auto", "inherit", "pro", "flash", "flash_lite")),
                                    onClick = {
                                        onUpdateOrchestratorPolicy(
                                            true,
                                            id,
                                            "",
                                            state.orchestratorMaxWorkers,
                                            state.orchestratorUseVerifier,
                                            state.orchestratorAutoParallel,
                                        )
                                    },
                                    label = { Text(label) },
                                )
                            }
                        }

                        Text(
                            text = uiText("Maksimum Paralel Alt Ajan"),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf(2, 3, 4, 6, 8).forEach { count ->
                                FilterChip(
                                    selected = state.orchestratorMaxWorkers == count,
                                    onClick = {
                                        onUpdateOrchestratorPolicy(
                                            true,
                                            state.subagentModelPolicy,
                                            state.subagentCustomModelId,
                                            count,
                                            state.orchestratorUseVerifier,
                                            state.orchestratorAutoParallel,
                                        )
                                    },
                                    label = { Text("$count") },
                                )
                            }
                        }

                        HorizontalDivider()

                        ConfigSwitchRow(
                            title = uiText("Otomatik Doğrulayıcı (Verifier) Ajan"),
                            subtitle = uiText("İşçiler bitirdikten sonra doğrulayıcı alt ajan çalıştır"),
                            checked = state.orchestratorUseVerifier,
                            onCheckedChange = { enabled ->
                                onUpdateOrchestratorPolicy(
                                    true,
                                    state.subagentModelPolicy,
                                    state.subagentCustomModelId,
                                    state.orchestratorMaxWorkers,
                                    enabled,
                                    state.orchestratorAutoParallel,
                                )
                            },
                        )
                        ConfigSwitchRow(
                            title = uiText("Çoklu Görevde Otomatik Paralelleştir"),
                            subtitle = uiText("Büyük görevlerde orkestratörün alt ajan açmasını teşvik et (skill içinde)"),
                            checked = state.orchestratorAutoParallel,
                            onCheckedChange = { enabled ->
                                onUpdateOrchestratorPolicy(
                                    true,
                                    state.subagentModelPolicy,
                                    state.subagentCustomModelId,
                                    state.orchestratorMaxWorkers,
                                    state.orchestratorUseVerifier,
                                    enabled,
                                )
                            },
                        )

                        val activeSubagentDesc = when (state.subagentModelPolicy) {
                            "inherit" -> uiText("Alt ajanlar aktif ana modeli ({0}) devralır; Flash'a düşürülmez.", state.selectedModelLabel)
                            "pro" -> uiText("Alt ajanlar Pro katmanını ({0}) kullanır; Flash'a düşürülmez.", tm.proLabel.ifBlank { "pro" })
                            "flash" -> uiText("Alt ajanlar hızlı görevler için Flash katmanını ({0}) kullanır.", tm.flashLabel.ifBlank { "flash" })
                            "flash_lite" -> uiText("Alt ajanlar hafif görevler için Flash Lite ({0}) kullanır.", tm.flashLiteLabel.ifBlank { "flash_lite" })
                            else -> uiText("Otomatik: Antigravity CLI, görevin karmaşıklığına göre uygun alt ajan katmanını (inherit / pro / flash / flash_lite) kendisi seçer.")
                        }
                        Text(
                            text = activeSubagentDesc,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        // Trusted Workspaces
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

        // MCP Servers (~/.gemini/config/mcp_config.json)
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

        // Provider-Specific: Antigravity Section
        item {
            Text(
                text = uiText("Antigravity'ye Özel Ayarlar"),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ConfigSwitchRow(
                        title = uiText("Google One AI Kredi Yedeği (useG1Credits)"),
                        subtitle = uiText("Antigravity ana kotası bittiğinde Google One AI kredilerinden devam et"),
                        checked = s.useG1Credits,
                        onCheckedChange = { onUpdateConfig(BridgeClient.buildConfigPatch(useG1Credits = it)) },
                    )
                }
            }
        }
        item {
            OfficialRemoteControlCard(
                snap = state.officialRemote,
                onStart = onStartOfficialRemote,
                onStop = onStopOfficialRemote,
                onRefresh = onRefreshOfficialRemote,
                onOpenUrl = onOpenUrl,
            )
        }

        // Account Actions
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(uiText("Google Hesabı (Antigravity)"), fontWeight = FontWeight.Bold)
                        Text(
                            state.quota.user.email.ifBlank { if (state.authenticated) uiText("Bağlı (OAuth)") else uiText("Giriş yapılmadı") },
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    if (state.authenticated) {
                        OutlinedButton(onClick = onLogout) { Text(uiText("Çıkış Yap")) }
                    } else {
                        Button(onClick = onLogin) { Text(uiText("Google ile Giriş")) }
                    }
                }
            }
        }
        item { com.antigravity.mobile.ui.auth.AuthorCredit() }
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
                            com.antigravity.mobile.data.McpServerItem(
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

@Composable
private fun OptionChipSection(
    title: String,
    options: List<String>,
    selected: String,
    subtitle: String? = null,
    labelMapper: (String) -> String = { it.ifBlank { uiText("Otomatik") } },
    onSelect: (String) -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                options.forEach { opt ->
                    FilterChip(
                        selected = selected == opt,
                        onClick = { onSelect(opt) },
                        label = { Text(labelMapper(opt)) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ConfigSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
