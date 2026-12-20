package com.antigravity.mobile.ui.auth

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.antigravity.mobile.UiLanguage
import com.antigravity.mobile.runtime.DevicePrivilegeEngine
import com.antigravity.mobile.uiText

@Composable
internal fun AuthorCredit() {
    Text("by Sencer Yalçıner", Modifier.fillMaxWidth().padding(vertical = 6.dp),
        style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun LanguagePicker() {
    var open by remember { mutableStateOf(false) }
    val context = LocalContext.current
    Box {
        OutlinedButton(onClick = { open = true }) {
            Text(uiText("Dil") + " · " + UiLanguage.choices.getValue(UiLanguage.current) + " ▾")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for ((code, label) in UiLanguage.choices) {
                DropdownMenuItem(text = { Text(if (code == UiLanguage.current) "✓ $label" else label) },
                    onClick = { UiLanguage.select(context, code); open = false })
            }
        }
    }
}

@Composable
internal fun StartControls(granted: Boolean, check: () -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        LanguagePicker()
        FilledTonalButton(onClick = { check(); open = true }) {
            Text(if (granted) "PC ADB ✓" else uiText("PC ile ADB izni"))
        }
    }
    if (!open) return
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    var checked by remember { mutableStateOf(false) }
    val command = remember(context.packageName) { DevicePrivilegeEngine.pcAdbSetup(context.packageName) }
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(uiText("PC ile ADB izni")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(uiText("İsteğe bağlı. Bu izinler güvenli sistem ayarlarını değiştirmeye ve tanılama bilgilerini okumaya yarar. Ekran kontrolü için Root veya Shizuku gerekir."))
                Text(uiText("1. Geliştirici seçeneklerinden USB hata ayıklamayı açın. Yalnızca güvendiğiniz bilgisayarı bağlayıp cihazdaki anahtarı onaylayın."))
                Text(uiText("2. PC’de Android Platform Tools ile adb devices çalıştırın. Yalnızca bu cihaz device olarak görünüyorsa aşağıdaki komutları sırayla çalıştırın."))
                Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surfaceVariant) {
                    SelectionContainer { Text(command, Modifier.padding(12.dp), fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall) }
                }
                OutlinedButton(onClick = { clipboard.setText(AnnotatedString(command)); copied = true }) {
                    Text(if (copied) uiText("Kopyalandı") else uiText("Komutları kopyala"))
                }
                Text(when {
                    granted -> uiText("İki izin de etkin.")
                    checked -> uiText("İzinler eksik. PC’deki hata mesajını ve USB onayını kontrol edin.")
                    else -> uiText("İzin bekleniyor")
                }, color = MaterialTheme.colorScheme.primary)
            }
        },
        confirmButton = { Button(onClick = { check(); checked = true }) { Text(uiText("Kontrol et")) } },
        dismissButton = { TextButton(onClick = { open = false }) { Text(uiText("Kapat")) } },
    )
}
