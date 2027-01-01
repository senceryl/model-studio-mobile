package com.modelstudio.mobile.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.modelstudio.mobile.runtime.DesktopLink
import com.modelstudio.mobile.uiText

@Composable
internal fun DesktopShareCard(link: DesktopLink) {
    val pair by link.pair.collectAsStateWithLifecycle()
    var failed by remember { mutableStateOf(false) }
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(uiText("Masaüstünde canlı sohbet"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(uiText("Son 30 mesajın metni bağlı bilgisayarda görünür. Taslak önerilerini telefonda onaylarsınız. Sohbet değişince veya uygulama arka plana geçince paylaşım kapanır."),
                style = MaterialTheme.typography.bodySmall)
            val active = pair
            if (active != null) {
                Text(uiText("Güvendiğiniz bilgisayarda komutu çalıştırıp adresi açın. Eşleştirme kodunu kimseyle paylaşmayın."))
                SelectionContainer {
                    Text(active.command + "\n" + active.url, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium)
                }
                Text(active.code.chunked(4).joinToString(" "), fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                OutlinedButton(onClick = link::stop) { Text(uiText("Paylaşımı durdur")) }
            } else {
                if (failed) Text(uiText("Önce bir sohbet açın ve yeniden deneyin."), color = MaterialTheme.colorScheme.error)
                Button(onClick = { failed = !link.start() }) { Text(uiText("Bu sohbeti paylaş")) }
            }
        }
    }
}

@Composable
internal fun DesktopDraft(text: String, ready: Boolean, accept: () -> Unit, decline: () -> Unit) {
    AlertDialog(
        onDismissRequest = decline,
        title = { Text(uiText("Bilgisayardan taslak önerisi")) },
        text = { Text(text, Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState())) },
        confirmButton = { TextButton(accept, enabled = ready) { Text(uiText("Taslağa ekle")) } },
        dismissButton = { TextButton(decline) { Text(uiText("Reddet")) } },
    )
}
