package com.modelstudio.mobile.ui.settings

import com.modelstudio.mobile.uiText
import kotlinx.coroutines.launch

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.modelstudio.mobile.runtime.ShellRuntimeMode
import com.modelstudio.mobile.runtime.TermuxStatus
import com.modelstudio.mobile.runtime.UbuntuDistroStatus
import com.modelstudio.mobile.ui.theme.IdeIcons
import com.modelstudio.mobile.ui.theme.IdeSemanticColors
import com.modelstudio.mobile.viewmodel.IdeUiState

@Composable
internal fun EnvironmentPreferences(
    state: IdeUiState,
    onRunTermuxCommand: (String) -> Unit,
    onInstallTermuxPackage: (String) -> Unit,
    onRunTermuxSelfTest: () -> Unit,
    onRepairTermux: () -> Unit,
    onInstallUbuntu: () -> Unit,
    onRemoveUbuntu: () -> Unit,
    onTestUbuntu: () -> Unit,
    onRunUbuntuCommand: (String) -> Unit,
    onSelectShellRuntime: (ShellRuntimeMode) -> Unit,
) {
    var termuxInput by remember { mutableStateOf("") }
    var ubuntuInput by remember { mutableStateOf("") }
    var showRemoveUbuntuDialog by remember { mutableStateOf(false) }
    val termux = state.termux
    val ubuntu = state.ubuntu
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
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

                    UbuntuEnginePicker()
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

@Composable
private fun UbuntuEnginePicker() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val file = remember(context) { java.io.File(context.filesDir, "ubuntu-engine") }
    var choice by remember { mutableStateOf("auto") }
    var busy by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(file) {
        choice = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { file.readText().trim() }.getOrDefault("auto")
        }
        busy = false
    }
    Text(uiText("Ubuntu çalışma motoru"), style = MaterialTheme.typography.labelMedium)
    val labels = listOf("auto" to uiText("Otomatik · Root varsa Chroot, yoksa PRoot"),
        "chroot" to uiText("Chroot (Root gerekli)"), "proot" to "PRoot")
    labels.forEach { (value, label) ->
        FilterChip(selected = choice == value, enabled = !busy, onClick = {
            busy = true
            scope.launch {
                error = !kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching { com.modelstudio.mobile.runtime.durableConfig(file, value) }.isSuccess
                }
                if (!error) choice = value
                busy = false
            }
        }, label = { Text(label) })
    }
    Text(if (error) uiText("Ayar kaydedilemedi.") else
        uiText("Yeni oturumlarda uygulanır. Chroot başlatılamazsa PRoot kullanılır."),
        style = MaterialTheme.typography.bodySmall)
}
