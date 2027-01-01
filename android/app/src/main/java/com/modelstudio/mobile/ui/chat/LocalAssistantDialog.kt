package com.modelstudio.mobile.ui.chat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.modelstudio.mobile.runtime.SecretRedactor
import com.modelstudio.mobile.studio.LocalAssistant
import com.modelstudio.mobile.uiText
import kotlinx.coroutines.*

private enum class LocalAction { INSTALL, GENERATE, REMOVE }

@Composable
internal fun LocalAssistantDialog(model: LocalAssistant, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    var ready by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var answer by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var task by remember { mutableStateOf<Job?>(null) }
    var confirm by remember { mutableStateOf(false) }
    val busy = task != null
    LaunchedEffect(model) { ready = runCatching { model.ready() }.getOrDefault(false) }

    fun execute(action: LocalAction) {
        if (busy) return
        error = ""
        task = scope.launch(start = CoroutineStart.LAZY) {
            try {
                when (action) {
                    LocalAction.INSTALL -> model.install { status = it }
                    LocalAction.REMOVE -> { model.remove(); answer = "" }
                    LocalAction.GENERATE -> { answer = ""; answer = model.answer(query) }
                }
                ready = model.ready()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                error = SecretRedactor.redact(failure.message.orEmpty()).substringBefore("https://").take(220)
                    .ifBlank { uiText("Yerel model çalıştırılamadı. Belleği ve kurulumu kontrol edin.") }
            } finally { status = ""; task = null }
        }
        task?.start()
    }

    Dialog(close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().imePadding().padding(18.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(uiText("Yerel asistan"), style = MaterialTheme.typography.headlineSmall)
                    TextButton(onClick = close) { Text(uiText("Kapat")) }
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Qwen2.5 0.5B · llama.cpp", color = MaterialTheme.colorScheme.primary)
                    Text(uiText("Her soru cihazda bağımsız işlenir. Proje dosyaları, ekler ve sohbet geçmişi kullanılmaz. Küçük modeller yanlış bilgi verebilir."),
                        style = MaterialTheme.typography.bodyMedium)
                    if (!model.supported) {
                        Text(uiText("Bu özellik için ARM64 ve Android 9 veya üzeri gerekli."), color = MaterialTheme.colorScheme.error)
                    } else if (!ready) {
                        Text(uiText("Bir defalık indirme • {0} MB. Kurulumdan sonra çevrimdışı çalışır.", 581))
                        Button({ execute(LocalAction.INSTALL) }, enabled = !busy) { Text(uiText("İndir ve doğrula")) }
                    } else {
                        LocalPrompt(query, { query = it }, busy) { execute(LocalAction.GENERATE) }
                    }
                    LocalRunStatus(busy, status, error, ready, { task?.cancel() }, { execute(LocalAction.INSTALL) })
                    if (answer.isNotEmpty()) {
                        HorizontalDivider()
                        SelectionContainer { Text(answer) }
                        ReadAloud(answer)
                    }
                    if (model.supported && !busy) {
                        TextButton({ confirm = true }) { Text(uiText("Modeli ve indirmeleri kaldır")) }
                    }
                }
            }
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(uiText("Modeli ve indirmeleri kaldır")) },
        text = { Text(uiText("Yerel asistanı tekrar kullanmak için modeli yeniden indirmeniz gerekir.")) },
        confirmButton = { TextButton({ confirm = false; execute(LocalAction.REMOVE) }) { Text(uiText("Kaldır")) } },
        dismissButton = { TextButton({ confirm = false }) { Text(uiText("İptal")) } },
    )
}

@Composable
private fun LocalPrompt(text: String, edit: (String) -> Unit, busy: Boolean, run: () -> Unit) {
    val length = text.toByteArray().size
    OutlinedTextField(text, edit, Modifier.fillMaxWidth().testTag("local-query"), enabled = !busy,
        minLines = 2, maxLines = 8, isError = length > 3000, supportingText = { Text("$length / 3000 B") },
        label = { Text(uiText("Yerel asistana sor")) })
    Button(run, enabled = !busy && text.isNotBlank() && length <= 3000) { Text(uiText("Cihazda yanıtla")) }
}

@Composable
private fun LocalRunStatus(busy: Boolean, status: String, error: String, ready: Boolean, cancel: () -> Unit, repair: () -> Unit) {
    if (busy) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        if (status.isNotEmpty()) Text(status)
        TextButton(cancel) { Text(uiText("İptal")) }
    }
    if (error.isNotBlank()) {
        Text(error, color = MaterialTheme.colorScheme.error)
        if (ready) TextButton(repair, enabled = !busy) { Text(uiText("Onar")) }
    }
}
