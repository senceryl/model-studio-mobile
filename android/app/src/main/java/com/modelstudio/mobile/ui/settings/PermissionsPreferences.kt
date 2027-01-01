package com.modelstudio.mobile.ui.settings

import com.modelstudio.mobile.uiText

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.modelstudio.mobile.runtime.PrivilegeMode
import com.modelstudio.mobile.ui.theme.IdeIcons
import com.modelstudio.mobile.ui.theme.IdeSemanticColors
import com.modelstudio.mobile.viewmodel.IdeUiState
import kotlinx.coroutines.delay

@Composable
internal fun PermissionsPreferences(
    wireless: com.modelstudio.mobile.runtime.WirelessAdb,
    state: IdeUiState,
    pcAdbCommand: String,
    biometricCapable: Boolean = false,
    auditEntries: List<com.modelstudio.mobile.runtime.SecurityAuditEntry> = emptyList(),
    onToggleBiometricGuard: (Boolean) -> Unit = {},
    onClearAuditLog: () -> Unit = {},
    onRecheckPrivileges: () -> Unit,
    onAutoGrantPermissions: () -> Unit,
    onRequestShizuku: () -> Unit,
    onOpenShizuku: () -> Unit,
    onOpenAllFiles: () -> Unit,
    onOpenBatterySettings: () -> Unit,
    onOpenAppDetailsSettings: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onOpenDeveloperOptions: () -> Unit,
) {
    var copiedAdbCmd by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    val priv = state.privilege
    LaunchedEffect(copiedAdbCmd) {
        if (copiedAdbCmd) {
            delay(2000)
            copiedAdbCmd = false
        }
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item { WirelessCard(wireless, onOpenDeveloperOptions) }
        item { NavigationCard() }
        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .semantics(mergeDescendants = true) {
                                role = Role.Switch
                                contentDescription = uiText("Biyometrik / Ekran Kilidi Onayı")
                                stateDescription = if (state.biometricGuardEnabled) uiText("Açık") else uiText("Kapalı")
                            }
                            .testTag("biometric-guard-row"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                uiText("Biyometrik / Ekran Kilidi Onayı"),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                if (biometricCapable) {
                                    uiText("Root, Shizuku ve device-ctl eylemlerinden önce cihaz biyometrisi veya PIN doğrulaması iste (5 dk geçerli).")
                                } else {
                                    uiText("Cihazda biyometri/ekran kilidi algılanmadı; açıldığında yalnızca etkileşimli onay sağlanırsa çalışır.")
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = state.biometricGuardEnabled,
                            onCheckedChange = onToggleBiometricGuard,
                        )
                    }
                    if (auditEntries.isNotEmpty()) {
                        HorizontalDivider()
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                uiText("Güvenlik Denetim Günlüğü ({0})", auditEntries.size),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            TextButton(onClick = onClearAuditLog) { Text(uiText("Temizle")) }
                        }
                        auditEntries.takeLast(8).reversed().forEach { entry ->
                            Text(
                                text = "[${entry.outcome}] ${entry.action} · ${entry.detail}",
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = if (priv.mode != PrivilegeMode.SANDBOX) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                ),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(IdeIcons.Security, contentDescription = null)
                        Text(uiText("Yetki & Arka Plan Merkezi (Root / Shizuku / PC ADB)"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }
                    Text(uiText("Aktif Mod: {0}", priv.mode.label), fontWeight = FontWeight.SemiBold)
                    Text(
                        text = uiText("• Root: {0}\n", if (priv.rootGranted) uiText("Aktif ({0})", priv.rootDetail) else uiText("Yok")) +
                            uiText("• Shizuku (ADB): {0}\n", when { priv.shizukuGranted -> uiText("Yetkili ✓"); priv.shizukuRunning -> uiText("Çalışıyor (İzin bekliyor)"); priv.shizukuInstalled -> uiText("Kurulu (Başlatılmamış)"); else -> uiText("Kurulu değil") }) +
                            uiText("• PC ADB İzinleri: {0}\n", if (priv.pcAdbGranted) uiText("Tanımlı ✓") else uiText("Verilmedi")) +
                            uiText("• Arka Plan / Pil Kısıtlaması: {0}\n", if (priv.batteryUnrestricted) uiText("Kısıtlamasız ✓ (Arka planda aktif)") else uiText("Kısıtlı — pil optimizasyonunu kapatın")) +
                            uiText("• Bildirim İzni (Ön Plan Servisi): {0}\n", if (priv.notificationsGranted) uiText("İzinli ✓") else uiText("İzin bekleniyor")) +
                            uiText("• Tüm Dosyalar (/sdcard): {0}", if (priv.allFilesGranted) uiText("İzinli ✓") else uiText("İzin verilmedi")),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(onClick = onRecheckPrivileges) {
                            Text(uiText("Yetkileri Kontrol Et"))
                        }
                        if (priv.rootGranted || priv.shizukuGranted) {
                            FilledTonalButton(onClick = onAutoGrantPermissions) {
                                Text(uiText("Tüm İzinleri Otomatik Ver"))
                            }
                        }
                        FilledTonalButton(onClick = if (priv.shizukuRunning) onRequestShizuku else onOpenShizuku) {
                            Text(if (priv.shizukuRunning) uiText("Shizuku İzni İste") else uiText("Shizuku Aç / Kur"))
                        }
                        if (!priv.batteryUnrestricted) {
                            OutlinedButton(onClick = onOpenBatterySettings) {
                                Text(uiText("Pil Optimizasyonunu Kapat"))
                            }
                        }
                        if (!priv.notificationsGranted) {
                            OutlinedButton(onClick = onOpenNotificationSettings) {
                                Text(uiText("Bildirim İzni"))
                            }
                        }
                        OutlinedButton(onClick = onOpenAppDetailsSettings) {
                            Text(uiText("Uygulama Ayarları (OEM Pil/Oto-Başlat)"))
                        }
                        OutlinedButton(onClick = onOpenAllFiles) {
                            Text(uiText("Dosya İzni"))
                        }
                        OutlinedButton(onClick = onOpenDeveloperOptions) {
                            Text(uiText("Geliştirici Ayarları"))
                        }
                    }
                }
            }
        }

        // 2.5 PC ADB One-Command Permission Grant Card
        if (pcAdbCommand.isNotBlank()) {
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(IdeIcons.Code, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Text(uiText("PC ile ADB İzni Verme"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            }
                            if (priv.pcAdbGranted) {
                                Text(uiText("✓ Aktif"), style = MaterialTheme.typography.labelSmall, color = IdeSemanticColors.QuotaHigh, fontWeight = FontWeight.Bold)
                            }
                        }
                        Text(
                            text = uiText("Root veya Shizuku olmadan, telefonunuzu USB veya Kablosuz Hata Ayıklama ile PC'ye bağlayıp şu komutu çalıştırarak arka plan, pil, bildirim ve dosya izinlerini tek seferde verebilirsiniz:"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(IdeSemanticColors.CodeSurface)
                                .horizontalScroll(rememberScrollState())
                                .padding(10.dp),
                        ) {
                            Text(
                                text = pcAdbCommand,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = androidx.compose.ui.graphics.Color(0xFFF6F4ED),
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(pcAdbCommand))
                                    copiedAdbCmd = true
                                },
                            ) {
                                Icon(
                                    if (copiedAdbCmd) Icons.Default.Check else IdeIcons.ContentCopy,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(if (copiedAdbCmd) uiText("Kopyalandı ✓") else uiText("ADB Komutunu Kopyala"))
                            }
                            OutlinedButton(onClick = onRecheckPrivileges) {
                                Text(uiText("Doğrula"))
                            }
                        }
                    }
                }
            }
        }
    }
}
