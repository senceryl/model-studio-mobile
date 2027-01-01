package com.modelstudio.mobile.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.PersistableBundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.modelstudio.mobile.runtime.SessionHandoffManager
import com.modelstudio.mobile.uiText
import kotlinx.coroutines.*

private fun copySmallBundle(context: Context, text: String): Boolean {
    if (text.length > SessionHandoffManager.MAX_CLIPBOARD_CHARS) return false
    return runCatching {
        val clip = ClipData.newPlainText("Model Studio", text)
        clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
        requireNotNull(context.getSystemService(ClipboardManager::class.java)).setPrimaryClip(clip)
        true
    }.getOrDefault(false)
}

@Composable
internal fun HandoffActions(export: () -> String, receive: (String) -> Unit, paste: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var bundle by remember { mutableStateOf<String?>(null) }
    var feedback by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    val failure = uiText("JSON dosyası işlenemedi. Dosya boyutunu ve erişim iznini kontrol edin.")
    fun process(block: suspend () -> Unit) {
        working = true
        scope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { feedback = failure }
            finally { working = false }
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val saved = bundle
        bundle = null
        if (uri != null) process {
            withContext(Dispatchers.IO) { saveBundle(context, uri, requireNotNull(saved)) }
            feedback = uiText("JSON dosyası kaydedildi.")
        }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) process {
            val text = withContext(Dispatchers.IO) {
                requireNotNull(context.contentResolver.openInputStream(uri)).use(SessionHandoffManager::readFile)
            }
            feedback = ""
            receive(text)
        }
    }
    fun send(toFile: Boolean) = process {
        val text = withContext(Dispatchers.Default) { export() }
        if (text.isNotBlank()) {
            if (!toFile && copySmallBundle(context, text)) feedback = uiText("Devir Paketi Kopyalandı ✓")
            else {
                feedback = ""
                bundle = text
                save.launch("model-studio.json")
            }
        }
    }
    HandoffButtons(!working, { send(false) }, { send(true) }, paste) {
        process { open.launch(arrayOf("application/json", "text/plain")) }
    }
    if (feedback.isNotEmpty()) Text(feedback, style = MaterialTheme.typography.labelSmall)
}

private fun saveBundle(context: Context, uri: Uri, text: String) {
    requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).bufferedWriter().use { it.write(text) }
}

@Composable
private fun HandoffButtons(enabled: Boolean, copy: () -> Unit, save: () -> Unit, paste: () -> Unit, open: () -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalButton(onClick = copy, enabled = enabled) { Text(uiText("Oturumu Dışa Aktar ve Kopyala")) }
        OutlinedButton(onClick = paste, enabled = enabled) { Text(uiText("Paketten İçe Aktar")) }
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = save, enabled = enabled) { Text(uiText("JSON olarak kaydet")) }
        OutlinedButton(onClick = open, enabled = enabled) { Text(uiText("JSON dosyasından aç")) }
    }
}
