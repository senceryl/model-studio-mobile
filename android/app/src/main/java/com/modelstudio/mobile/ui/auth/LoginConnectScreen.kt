package com.modelstudio.mobile.ui.auth

import com.modelstudio.mobile.uiText

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.modelstudio.mobile.runtime.PrivilegeMode
import com.modelstudio.mobile.ui.theme.IdeIcons
import com.modelstudio.mobile.viewmodel.IdeUiState

@Composable
fun LoginConnectScreen(
    state: IdeUiState,
    nativeArm: Boolean = true,
    onStartGoogleLogin: () -> Unit,
    onCancelGoogleLogin: () -> Unit = {},
    onOpenAuthUrl: (String) -> Unit,
    onRestartEngine: () -> Unit,
    installed: Boolean = true,
    installStatus: String = "",
    installError: String = "",
    onInstall: () -> Unit = {},
    onRecheckRoot: () -> Unit,
    onCheckAdb: () -> Unit,
    onRequestShizuku: () -> Unit,
    onOpenShizuku: () -> Unit,
    onOpenAllFiles: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Spacer(Modifier.height(16.dp))
        Text(
            text = "Model Studio",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
        )
        AuthorCredit()
        StartControls(state.privilege.pcAdbGranted, onCheckAdb)
        Text(
            text = uiText("Antigravity CLI ilk kurulumda indirilir. Google girişi tarayıcıda açılır."),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (!state.errorMessage.isNullOrBlank()) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                Text(
                    text = state.errorMessage,
                    modifier = Modifier.padding(12.dp),
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
        } else if (!state.statusBanner.isNullOrBlank()) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                Text(
                    text = state.statusBanner,
                    modifier = Modifier.padding(12.dp),
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }

        // 1. Embedded Engine Status & Google Sign-In
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        ) {
            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(
                        if (state.engineReady) Icons.Default.CheckCircle else Icons.Default.Refresh,
                        contentDescription = null,
                    )
                    Text(
                        text = when {
                            !nativeArm -> uiText("ARM64 Cihaz Gerekli")
                            installStatus.isNotBlank() -> installStatus
                            !installed -> uiText("Antigravity CLI Kur")
                            state.startingEngine -> uiText("Gömülü Antigravity Motoru Başlatılıyor...")
                            state.engineReady -> uiText("Gömülü Antigravity Motoru Hazır")
                            else -> uiText("Motor Başlatılamadı")
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                }

                Text(
                    text = if (!nativeArm) {
                        uiText("Antigravity yerel motoru (libagy.so) yalnızca ARM64 Android cihazlarda çalışır. Bu cihazda Codex veya Claude API modunu kullanabilirsiniz.")
                    } else {
                        uiText("Tek tıkla Google hesabınızla giriş yapın; yetkilendirme uygulama içi sekmede açılır ve onay sonrası otomatik olarak Model Studio ekranına döner.")
                    },
                    style = MaterialTheme.typography.bodySmall,
                )

                if (state.networkStatus.isNotBlank()) {
                    Text(
                        text = uiText("Ağ & DNS Köprüsü: {0}", state.networkStatus),
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                    )
                }

                Button(
                    onClick = onStartGoogleLogin,
                    enabled = nativeArm && installed && installStatus.isBlank() && !state.startingEngine && !state.authenticating,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (state.authenticating) uiText("Tarayıcıda Giriş Bekleniyor...") else uiText("Google ile Giriş Yap"))
                }

                if (state.authenticating) {
                    val ctx = LocalContext.current
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (!state.pendingAuthUrl.isNullOrBlank()) {
                            OutlinedButton(
                                onClick = { onOpenAuthUrl(state.pendingAuthUrl) },
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(uiText("Sayfayı Tekrar Aç"))
                            }
                            OutlinedButton(
                                onClick = {
                                    runCatching {
                                        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        cm?.setPrimaryClip(ClipData.newPlainText(uiText("Giriş bağlantısı"), state.pendingAuthUrl))
                                    }
                                },
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(uiText("Bağlantıyı Kopyala"))
                            }
                        }
                        OutlinedButton(
                            onClick = onCancelGoogleLogin,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(uiText("Girişi İptal Et"))
                        }
                    }
                }

                if (nativeArm && !state.authenticating && !state.startingEngine) {
                    if (installStatus.isNotBlank()) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (installError.isNotBlank()) Text(installError, color = MaterialTheme.colorScheme.error)
                    OutlinedButton(onClick = onInstall, enabled = installStatus.isBlank(), modifier = Modifier.fillMaxWidth()) {
                        Text(if (installed) uiText("Antigravity CLI güncelle / onar") else uiText("Antigravity CLI Kur"))
                    }
                }
                if (installed && nativeArm && installStatus.isBlank() && !state.engineReady && !state.startingEngine) {
                    OutlinedButton(onClick = onRestartEngine, modifier = Modifier.fillMaxWidth()) {
                        Text(uiText("Gömülü Motoru Yeniden Başlat"))
                    }
                }
            }
        }

        // 2. Device Privileges (Root / Shizuku / All Files)
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(IdeIcons.Security, contentDescription = null)
                    Text(uiText("Cihaz Kontrol Yetkileri (Root / Shizuku)"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                }
                Text(
                    text = uiText("Aktif Yetki: {0}", state.privilege.mode.label),
                    fontWeight = FontWeight.SemiBold,
                    color = if (state.privilege.mode != PrivilegeMode.SANDBOX) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = uiText("Ajanın ekran kontrolü (tıklama/ekran görüntüsü), APK kurulumu ve cihaz geneli dosya düzenlemesi yapabilmesi için Root veya Shizuku (ADB) izni verebilirsiniz."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onRecheckRoot, modifier = Modifier.weight(1f)) {
                        Text(if (state.privilege.rootGranted) uiText("Root Aktif ✓") else uiText("Root İste"))
                    }
                    OutlinedButton(
                        onClick = if (state.privilege.shizukuRunning) onRequestShizuku else onOpenShizuku,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            when {
                                state.privilege.shizukuGranted -> uiText("Shizuku Aktif ✓")
                                state.privilege.shizukuRunning -> uiText("Shizuku İzni Ver")
                                else -> uiText("Shizuku Aç")
                            }
                        )
                    }
                }
                if (!state.privilege.allFilesGranted) {
                    FilledTonalButton(onClick = onOpenAllFiles, modifier = Modifier.fillMaxWidth()) {
                        Icon(IdeIcons.FolderOpen, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(uiText("Tüm Dosyalara Erişim İzni Ver (/sdcard)"))
                    }
                }
            }
        }
    }
}
