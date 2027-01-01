package com.modelstudio.mobile.ui.settings

import com.modelstudio.mobile.uiText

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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.modelstudio.mobile.ui.theme.IdeIcons

@Composable
internal fun ToolsPreferences(
    onCaptureScreen: () -> Unit,
    onDumpUiTree: () -> Unit,
    onRunShellCommand: (String) -> Unit,
) {
    var shellInput by remember { mutableStateOf("") }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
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
    }
}
