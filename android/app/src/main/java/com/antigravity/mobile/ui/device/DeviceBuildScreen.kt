package com.antigravity.mobile.ui.device

import com.antigravity.mobile.uiText

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.antigravity.mobile.data.TerminalTabSession
import com.antigravity.mobile.runtime.PrivilegeMode
import com.antigravity.mobile.runtime.ShellRuntimeMode
import com.antigravity.mobile.runtime.TermuxStatus
import com.antigravity.mobile.runtime.UbuntuDistroStatus
import com.antigravity.mobile.ui.theme.IdeIcons
import com.antigravity.mobile.ui.theme.IdeSemanticColors
import com.antigravity.mobile.viewmodel.IdeUiState
import kotlinx.coroutines.delay

@Composable
fun DeviceBuildScreen(
    state: IdeUiState,
    pcAdbCommand: String = "",
    onRecheckPrivileges: () -> Unit,
    onAutoGrantPermissions: () -> Unit = {},
    onRequestShizuku: () -> Unit,
    onOpenShizuku: () -> Unit,
    onOpenAllFiles: () -> Unit,
    onOpenBatterySettings: () -> Unit = {},
    onOpenAppDetailsSettings: () -> Unit = {},
    onOpenNotificationSettings: () -> Unit = {},
    onOpenDeveloperOptions: () -> Unit,
    onCaptureScreen: () -> Unit,
    onDumpUiTree: () -> Unit,
    onRunShellCommand: (String) -> Unit,
    onRunTermuxCommand: (String) -> Unit,
    onInstallTermuxPackage: (String) -> Unit,
    onRunTermuxSelfTest: () -> Unit = {},
    onRepairTermux: () -> Unit = {},
    onInstallUbuntu: () -> Unit = {},
    onRemoveUbuntu: () -> Unit = {},
    onTestUbuntu: () -> Unit = {},
    onRunUbuntuCommand: (String) -> Unit = {},
    onSelectShellRuntime: (ShellRuntimeMode) -> Unit = {},
    onToggleWakeLock: (Boolean) -> Unit = {},
    onAddTerminalTab: (String) -> Unit = {},
    onSelectTerminalTab: (String) -> Unit = {},
    onCloseTerminalTab: (String) -> Unit = {},
    onRunTerminalTabCommand: (String, String) -> Unit = { _, _ -> },
    onClearTerminalTabLogs: (String) -> Unit = {},
    onClearLogs: () -> Unit = {},
) {
    var termuxInput by remember { mutableStateOf("") }
    var ubuntuInput by remember { mutableStateOf("") }
    var showRemoveUbuntuDialog by remember { mutableStateOf(false) }
    var shellInput by remember { mutableStateOf("") }
    var terminalTabInput by remember { mutableStateOf("") }
    var copiedAdbCmd by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    val priv = state.privilege
    val termux = state.termux
    val ubuntu = state.ubuntu
    val activeTerminalTab = remember(state.terminalTabs, state.activeTerminalTabId) {
        state.terminalTabs.firstOrNull { it.id == state.activeTerminalTabId }
            ?: state.terminalTabs.firstOrNull()
            ?: TerminalTabSession(id = "term-1", title = "Terminal 1", runtimeModeId = "termux")
    }

    LaunchedEffect(copiedAdbCmd) {
        if (copiedAdbCmd) {
            delay(2000)
            copiedAdbCmd = false
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1. Embedded Termux Environment & Package Manager Card
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(IdeIcons.Terminal, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text(uiText("Gömülü Termux (ARM64 + pkg/apt)"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        }
                        if (state.isRunningTermuxCmd || termux.status == TermuxStatus.EXTRACTING) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        }
                    }

                    Text(
                        text = termux.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (termux.status == TermuxStatus.READY) IdeSemanticColors.QuotaHigh else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.Medium,
                    )

                    if (termux.selfTestPassed != null) {
                        Text(
                            text = if (termux.selfTestPassed) {
                                uiText("✓ Self-Test Başarılı: {0}", termux.selfTestDetail)
                            } else {
                                uiText("✗ Self-Test Hatası: {0}", termux.selfTestDetail)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = if (termux.selfTestPassed) IdeSemanticColors.QuotaHigh else MaterialTheme.colorScheme.error,
                        )
                    }

                    if (termux.status == TermuxStatus.EXTRACTING) {
                        LinearProgressIndicator(
                            progress = { (termux.progressPercent / 100f).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(4.dp)),
                        )
                    }

                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilledTonalButton(
                            onClick = onRunTermuxSelfTest,
                            enabled = !state.isRunningTermuxCmd && termux.status != TermuxStatus.EXTRACTING,
                        ) {
                            Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(uiText("Termux Test Et"))
                        }
                        OutlinedButton(
                            onClick = onRepairTermux,
                            enabled = !state.isRunningTermuxCmd && termux.status != TermuxStatus.EXTRACTING,
                        ) {
                            Icon(Icons.Default.Build, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(uiText("Onar / Yeniden Kur"))
                        }
                    }

                    Text(
                        text = uiText("Onar / Yeniden Kur işlemi bootstrap'i tazeler ve ardından otomatik olarak `dpkg --configure -a && apt-get update && apt-get -f install` çalıştırarak paket sistemini senkronize eder."),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    Text(
                        text = uiText("Ajan sohbette otomatik olarak bu Termux kabuğunu kullanır. İsterseniz buradan tek dokunuşla paket kurabilir veya komut çalıştırabilirsiniz:"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf(
                            "python" to "Python",
                            "nodejs" to "Node.js",
                            "clang" to "Clang C/C++",
                            "openjdk-17" to "Java 17",
                            "jq" to "jq",
                        ).forEach { (pkg, label) ->
                            AssistChip(
                                onClick = { onInstallTermuxPackage(pkg) },
                                enabled = !state.isRunningTermuxCmd && termux.status == TermuxStatus.READY,
                                label = { Text("+ $label") },
                            )
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = termuxInput,
                            onValueChange = { termuxInput = it },
                            placeholder = { Text(uiText("Termux komutu (ör: pkg install -y python)")) },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f),
                        )
                        FilledIconButton(
                            enabled = !state.isRunningTermuxCmd && termuxInput.isNotBlank(),
                            onClick = {
                                val c = termuxInput
                                termuxInput = ""
                                onRunTermuxCommand(c)
                            },
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = uiText("Termux'ta Çalıştır"))
                        }
                    }
                }
            }
        }

        // 1.5 PRoot Ubuntu (glibc) Distro & Active Shell Runtime Card
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(IdeIcons.Language, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text(uiText("PRoot Ubuntu (glibc) & Kabuk"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        }
                        if (ubuntu.status == UbuntuDistroStatus.INSTALLING) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        }
                    }

                    Text(
                        text = ubuntu.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (ubuntu.status == UbuntuDistroStatus.READY) IdeSemanticColors.QuotaHigh else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.Medium,
                    )

                    if (ubuntu.selfTestPassed != null) {
                        Text(
                            text = if (ubuntu.selfTestPassed) "✓ ${ubuntu.selfTestDetail}" else "✗ ${ubuntu.selfTestDetail}",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = if (ubuntu.selfTestPassed) IdeSemanticColors.QuotaHigh else MaterialTheme.colorScheme.error,
                        )
                    }

                    Text(uiText("Ajanın Varsayılan Kabuk Ortamı:"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = state.activeShellRuntime == ShellRuntimeMode.TERMUX_BIONIC,
                            onClick = { onSelectShellRuntime(ShellRuntimeMode.TERMUX_BIONIC) },
                            label = { Text(ShellRuntimeMode.TERMUX_BIONIC.label) },
                        )
                        FilterChip(
                            selected = state.activeShellRuntime == ShellRuntimeMode.PROOT_UBUNTU,
                            onClick = { onSelectShellRuntime(ShellRuntimeMode.PROOT_UBUNTU) },
                            enabled = ubuntu.status == UbuntuDistroStatus.READY,
                            label = { Text(ShellRuntimeMode.PROOT_UBUNTU.label) },
                        )
                    }

                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (ubuntu.status != UbuntuDistroStatus.READY) {
                            Button(
                                onClick = onInstallUbuntu,
                                enabled = !state.isRunningTermuxCmd && termux.status == TermuxStatus.READY && ubuntu.status != UbuntuDistroStatus.INSTALLING,
                            ) {
                                Text(uiText("Ubuntu Kur (PRoot)"))
                            }
                        } else {
                            FilledTonalButton(
                                onClick = onTestUbuntu,
                                enabled = !state.isRunningTermuxCmd,
                            ) {
                                Text(uiText("Ubuntu Test Et"))
                            }
                            OutlinedButton(
                                onClick = { showRemoveUbuntuDialog = true },
                                enabled = !state.isRunningTermuxCmd,
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                            ) {
                                Text(uiText("Ubuntu Kaldır"))
                            }
                        }
                    }

                    if (ubuntu.status == UbuntuDistroStatus.READY) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = ubuntuInput,
                                onValueChange = { ubuntuInput = it },
                                placeholder = { Text(uiText("Ubuntu komutu (ör: apt update && python3 --version)")) },
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f),
                            )
                            FilledIconButton(
                                enabled = !state.isRunningTermuxCmd && ubuntuInput.isNotBlank(),
                                onClick = {
                                    val c = ubuntuInput
                                    ubuntuInput = ""
                                    onRunUbuntuCommand(c)
                                },
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = uiText("Ubuntu'da Çalıştır"))
                            }
                        }
                    }
                }
            }
        }

        // 1.8 WakeLock (Arka Plan CPU Kilidi) Kontrol Kartı
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(
                    1.dp,
                    if (state.wakeLockEnabled) IdeSemanticColors.QuotaHigh.copy(alpha = 0.5f)
                    else MaterialTheme.colorScheme.outlineVariant,
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(
                            IdeIcons.LockClock,
                            contentDescription = null,
                            tint = if (state.wakeLockEnabled) IdeSemanticColors.QuotaHigh else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(22.dp),
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = uiText("WakeLock (Arka Plan Kilidi)"),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                )
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = if (state.wakeLockHeld) {
                                        IdeSemanticColors.QuotaHigh.copy(alpha = 0.2f)
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHigh
                                    },
                                ) {
                                    Text(
                                        text = when {
                                            state.wakeLockHeld -> uiText("Tutuluyor ✓")
                                            state.wakeLockEnabled -> uiText("Etkin")
                                            else -> uiText("Kapalı")
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (state.wakeLockHeld || state.wakeLockEnabled) {
                                            IdeSemanticColors.QuotaHigh
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                    )
                                }
                            }
                            Text(
                                text = if (state.wakeLockEnabled) {
                                    uiText("Ekran kapalıyken CPU & Wi-Fi uyanık tutulur; uzun ajan/PRoot görevleri kesilmez.")
                                } else {
                                    uiText("Pil tasarrufu modu — ekran kapanınca uzun görevler Doze nedeniyle duraklayabilir.")
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Switch(
                        checked = state.wakeLockEnabled,
                        onCheckedChange = onToggleWakeLock,
                    )
                }
            }
        }

        // 2. Active Privilege Status (Root, Shizuku, PC ADB & Background Permissions)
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
                                color = androidx.compose.ui.graphics.Color(0xFFE8ECF4),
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

        // 3. Screen & System Control Actions (also available to agy via `device-ctl`)
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(uiText("Ekran & Sistem Kontrolleri (device-ctl)"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text(
                        text = uiText("Bu kontroller hem buradan hem de sohbette ajanın `device-ctl` komutuyla otomatik olarak kullanılabilir."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(onClick = onCaptureScreen) {
                            Icon(IdeIcons.Screenshot, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text(uiText("Ekran Görüntüsü"))
                        }
                        FilledTonalButton(onClick = onDumpUiTree) {
                            Icon(IdeIcons.AccountTree, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text(uiText("UI Ağacını Oku"))
                        }
                        OutlinedButton(onClick = { onRunShellCommand("logcat -d -t 40") }) {
                            Text(uiText("Son Logcat"))
                        }
                        OutlinedButton(onClick = { onRunShellCommand("pm list packages -3 | head -n 25") }) {
                            Text(uiText("Yüklü Uygulamalar"))
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = shellInput,
                            onValueChange = { shellInput = it },
                            placeholder = { Text(uiText("Yetkili sistem komutu (ör: ls -la /sdcard)")) },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f),
                        )
                        FilledIconButton(
                            onClick = {
                                if (shellInput.isNotBlank()) {
                                    val c = shellInput
                                    shellInput = ""
                                    onRunShellCommand(c)
                                }
                            },
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = uiText("Çalıştır"))
                        }
                    }
                }
            }
        }

        // 4. Multi-Tab Terminal Pages (Termux & PRoot Ubuntu Concurrent Consoles)
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(IdeIcons.Terminal, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text(uiText("Çoklu Terminal & Cihaz Konsolu"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (activeTerminalTab.isRunning) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            }
                            TextButton(
                                onClick = {
                                    onClearTerminalTabLogs(activeTerminalTab.id)
                                    onClearLogs()
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            ) {
                                Text(uiText("Temizle"), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }

                    // Tab Strip: Terminal 1 (Termux), Terminal 2 (Ubuntu), + Termux, + Ubuntu
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        state.terminalTabs.forEach { tab ->
                            val isSelected = tab.id == activeTerminalTab.id
                            val isUbuntuTab = tab.runtimeModeId == ShellRuntimeMode.PROOT_UBUNTU.id
                            val runtimeShort = if (isUbuntuTab) "Ubuntu" else "Termux"
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                },
                                border = BorderStroke(
                                    width = if (isSelected) 1.dp else 0.75.dp,
                                    color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                ),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { onSelectTerminalTab(tab.id) },
                            ) {
                                Row(
                                    modifier = Modifier.padding(start = 8.dp, end = if (state.terminalTabs.size > 1) 4.dp else 8.dp, top = 5.dp, bottom = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    if (tab.isRunning) {
                                        Box(
                                            modifier = Modifier
                                                .size(7.dp)
                                                .clip(CircleShape)
                                                .background(IdeSemanticColors.QuotaHigh),
                                        )
                                    }
                                    Text(
                                        text = "${tab.title} ($runtimeShort)",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (state.terminalTabs.size > 1) {
                                        IconButton(
                                            onClick = { onCloseTerminalTab(tab.id) },
                                            modifier = Modifier.size(18.dp),
                                        ) {
                                            Icon(
                                                Icons.Default.Close,
                                                contentDescription = uiText("Terminali Kapat"),
                                                modifier = Modifier.size(12.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        AssistChip(
                            onClick = { onAddTerminalTab(ShellRuntimeMode.TERMUX_BIONIC.id) },
                            label = { Text(uiText("+ Termux"), style = MaterialTheme.typography.labelSmall) },
                        )
                        AssistChip(
                            onClick = { onAddTerminalTab(ShellRuntimeMode.PROOT_UBUNTU.id) },
                            enabled = ubuntu.status == UbuntuDistroStatus.READY,
                            label = { Text(uiText("+ Ubuntu"), style = MaterialTheme.typography.labelSmall) },
                        )
                    }

                    // Active Terminal Tab Runtime Badge & Command Bar
                    val isUbuntuActive = activeTerminalTab.runtimeModeId == ShellRuntimeMode.PROOT_UBUNTU.id
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (isUbuntuActive) {
                                MaterialTheme.colorScheme.tertiaryContainer
                            } else {
                                MaterialTheme.colorScheme.secondaryContainer
                            },
                        ) {
                            Text(
                                text = if (isUbuntuActive) uiText("Ubuntu glibc") else uiText("Termux Bionic"),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (isUbuntuActive) {
                                    MaterialTheme.colorScheme.onTertiaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSecondaryContainer
                                },
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                            )
                        }
                        OutlinedTextField(
                            value = terminalTabInput,
                            onValueChange = { terminalTabInput = it },
                            placeholder = {
                                Text(
                                    if (isUbuntuActive) uiText("ubuntu$ komut...") else uiText("$ komut..."),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(
                                onSend = {
                                    val c = terminalTabInput.trim()
                                    if (c.isNotEmpty() && !activeTerminalTab.isRunning) {
                                        terminalTabInput = ""
                                        onRunTerminalTabCommand(activeTerminalTab.id, c)
                                    }
                                },
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f),
                        )
                        FilledIconButton(
                            enabled = !activeTerminalTab.isRunning && terminalTabInput.isNotBlank(),
                            onClick = {
                                val c = terminalTabInput.trim()
                                if (c.isNotEmpty()) {
                                    terminalTabInput = ""
                                    onRunTerminalTabCommand(activeTerminalTab.id, c)
                                }
                            },
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = uiText("Çalıştır"))
                        }
                    }

                    // Active Terminal Tab Console Output
                    val consoleLines = remember(activeTerminalTab.logs, state.deviceConsoleLogs, state.terminalTabs) {
                        if (activeTerminalTab.logs.isNotEmpty()) {
                            activeTerminalTab.logs
                        } else if (activeTerminalTab.id == state.terminalTabs.firstOrNull()?.id && state.deviceConsoleLogs.isNotEmpty()) {
                            state.deviceConsoleLogs
                        } else {
                            emptyList()
                        }
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 210.dp, max = 420.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(IdeSemanticColors.CodeSurface)
                            .verticalScroll(rememberScrollState())
                            .horizontalScroll(rememberScrollState())
                            .padding(12.dp),
                    ) {
                        Text(
                            text = if (consoleLines.isEmpty()) {
                                if (isUbuntuActive) {
                                    uiText("PRoot Ubuntu ({0}) hazır — komut çalıştırın...", activeTerminalTab.title)
                                } else {
                                    uiText("Gömülü Termux ({0}) ve cihaz çıktıları burada görünür...", activeTerminalTab.title)
                                }
                            } else {
                                consoleLines.joinToString("\n")
                            },
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = androidx.compose.ui.graphics.Color(0xFFE8ECF4),
                        )
                    }
                }
            }
        }
    }

    if (showRemoveUbuntuDialog) {
        AlertDialog(
            onDismissRequest = { showRemoveUbuntuDialog = false },
            title = { Text(uiText("PRoot Ubuntu Kaldırılsın mı?")) },
            text = { Text(uiText("Kurulu PRoot Ubuntu rootfs ve içindeki paketler silinecek. Gömülü Termux etkilenmez.")) },
            confirmButton = {
                Button(
                    onClick = {
                        showRemoveUbuntuDialog = false
                        onRemoveUbuntu()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) { Text(uiText("Kaldır")) }
            },
            dismissButton = {
                TextButton(onClick = { showRemoveUbuntuDialog = false }) { Text(uiText("İptal")) }
            },
        )
    }
}
