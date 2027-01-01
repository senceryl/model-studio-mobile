package com.modelstudio.mobile.ui.chat

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.modelstudio.mobile.UiLanguage
import com.modelstudio.mobile.uiText
import java.util.Locale

private val wakePrefix = Regex("""^(?:model\s+)?(?:studio|stüdyo|estudio|工作室)(?:[\s,:.!?，。]+|$)""", RegexOption.IGNORE_CASE)
internal fun wakeDraft(text: String): String? {
    val phrase = text.trim()
    val match = wakePrefix.find(phrase) ?: return null
    return phrase.substring(match.value.length).trim().takeIf { it.isNotBlank() }
}

internal fun speechLocaleTag(uiLang: String): String = when (uiLang.trim().lowercase(Locale.ROOT).substringBefore('-')) {
    "tr" -> "tr-TR"
    "de" -> "de-DE"
    "es" -> "es-ES"
    "zh" -> "zh-CN"
    else -> "en-US"
}

internal fun findPreferredRecognitionService(context: Context): ComponentName? = runCatching {
    val intent = Intent(RecognitionService.SERVICE_INTERFACE)
    @Suppress("DEPRECATION")
    val services = context.packageManager.queryIntentServices(intent, 0).orEmpty()
    val preferred = services
        .mapNotNull { it.serviceInfo }
        .filter { !it.packageName.contains("macrodroid", ignoreCase = true) }
        .sortedByDescending { info ->
            when {
                info.packageName.contains("googlequicksearchbox", true) -> 4
                info.packageName.contains("google", true) -> 3
                info.packageName.contains("samsung", true) -> 2
                info.packageName.contains("huawei", true) -> 1
                else -> 0
            }
        }
        .firstOrNull() ?: return@runCatching null
    ComponentName(preferred.packageName, preferred.name)
}.getOrNull()

private enum class DictationMode {
    ON_DEVICE,
    SERVICE,
}

/** Foreground speech dictation into draft only. Never auto-sends to any provider. */
private class DictationListener(
    context: Context,
    private val mode: DictationMode,
    private val requireWakeWord: () -> Boolean,
    private val onDraft: (String) -> Unit,
    private val onPartial: (String) -> Unit,
    private val onError: (String) -> Unit,
) : RecognitionListener {
    private val recognizer: SpeechRecognizer = when (mode) {
        DictationMode.ON_DEVICE -> if (Build.VERSION.SDK_INT >= 31) {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        } else {
            SpeechRecognizer.createSpeechRecognizer(context)
        }
        DictationMode.SERVICE -> {
            val preferred = findPreferredRecognitionService(context)
            if (preferred != null) SpeechRecognizer.createSpeechRecognizer(context, preferred)
            else SpeechRecognizer.createSpeechRecognizer(context)
        }
    }
    private val main = Handler(Looper.getMainLooper())
    private var stopped = false
    private val localeTag = speechLocaleTag(UiLanguage.current)
    private val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, localeTag)
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        if (mode == DictationMode.ON_DEVICE) {
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        }
    }
    private val restart = Runnable {
        if (!stopped) {
            runCatching { recognizer.startListening(intent) }
                .onFailure { onError(uiText("Ses tanıma başlatılamadı.")) }
        }
    }

    init {
        recognizer.setRecognitionListener(this)
        main.post(restart)
    }

    fun release() {
        stopped = true
        main.removeCallbacks(restart)
        runCatching { recognizer.cancel() }
        runCatching { recognizer.destroy() }
    }

    override fun onResults(results: Bundle?) {
        if (stopped) return
        onPartial("")
        val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
        if (spoken.isNotBlank()) {
            val accepted = if (requireWakeWord()) wakeDraft(spoken) else spoken
            if (!accepted.isNullOrBlank()) onDraft(accepted)
        }
        main.postDelayed(restart, 450L)
    }

    override fun onPartialResults(partialResults: Bundle?) {
        if (stopped) return
        val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
        onPartial(partial)
    }

    override fun onError(error: Int) {
        if (stopped) return
        onPartial("")
        if (error in setOf(
                SpeechRecognizer.ERROR_NO_MATCH,
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
            )
        ) {
            main.postDelayed(restart, 650L)
            return
        }
        val msg = when (error) {
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> uiText("Mikrofon izni gerekli.")
            SpeechRecognizer.ERROR_AUDIO -> uiText("Mikrofon ses kaydı alınamadı.")
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                uiText("Ses tanıma için ağ bağlantısı veya çevrimdışı dil paketi gerekli.")
            else -> uiText("Sesli dikte kullanılamıyor. Mikrofon iznini ve konuşma servisini kontrol edin.")
        }
        onError(msg)
    }

    override fun onReadyForSpeech(params: Bundle?) = Unit
    override fun onBeginningOfSpeech() = Unit
    override fun onRmsChanged(rmsdB: Float) = Unit
    override fun onBufferReceived(buffer: ByteArray?) = Unit
    override fun onEndOfSpeech() = Unit
    override fun onEvent(eventType: Int, params: Bundle?) = Unit
}

private fun detectDictationMode(context: Context): DictationMode? {
    val onDevice = Build.VERSION.SDK_INT >= 31 && runCatching {
        SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
    }.getOrDefault(false)
    return when {
        onDevice -> DictationMode.ON_DEVICE
        findPreferredRecognitionService(context) != null ||
            runCatching { SpeechRecognizer.isRecognitionAvailable(context) }.getOrDefault(false) -> DictationMode.SERVICE
        else -> null
    }
}

@Composable
private fun DictationSessionEffect(
    mode: DictationMode,
    retryNonce: Int,
    requireWakeWord: () -> Boolean,
    onDraft: (String) -> Unit,
    onPartial: (String) -> Unit,
    onError: (String) -> Unit,
    onStop: () -> Unit,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, mode, retryNonce) {
        val listener = runCatching {
            DictationListener(
                context = context,
                mode = mode,
                requireWakeWord = requireWakeWord,
                onDraft = onDraft,
                onPartial = onPartial,
                onError = onError,
            )
        }.getOrElse {
            onError(uiText("Sesli dikte kullanılamıyor. Mikrofon iznini ve konuşma servisini kontrol edin."))
            null
        }
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_PAUSE) onStop() }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            listener?.release()
        }
    }
}

@Composable
private fun DictationStatusBar(
    listening: Boolean,
    wakeMode: Boolean,
    partialText: String,
    errorText: String?,
    onToggleWakeMode: () -> Unit,
    onRetry: () -> Unit,
    onStop: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val label = when {
            errorText != null -> errorText
            partialText.isNotBlank() -> partialText
            listening && wakeMode -> uiText("Dinleniyor. “Studio” deyip mesajınızı söyleyin. Yalnızca taslağa eklenir.")
            listening -> uiText("Dinleniyor… Konuşmanız yalnızca taslağa eklenir.")
            else -> uiText("Mikrofon izni bekleniyor")
        }
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            color = if (errorText != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (errorText != null) {
            TextButton(onClick = onRetry) { Text(uiText("Yeniden Dene")) }
        } else if (listening) {
            FilterChip(
                selected = wakeMode,
                onClick = onToggleWakeMode,
                label = { Text("Studio", style = MaterialTheme.typography.labelSmall) },
            )
        }
        TextButton(onClick = onStop) { Text(if (errorText != null) uiText("Kapat") else uiText("Durdur")) }
    }
}

@Composable
internal fun LocalDictation(active: Boolean, stop: () -> Unit, append: (String) -> Unit) {
    if (!active) return
    val context = LocalContext.current
    val updatedAppend by rememberUpdatedState(append)
    var listening by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var partialText by remember { mutableStateOf("") }
    var wakeMode by remember { mutableStateOf(false) }
    var retryNonce by remember { mutableIntStateOf(0) }
    val updatedWakeMode by rememberUpdatedState(wakeMode)
    val mode = remember(context) { detectDictationMode(context) }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        listening = granted
        errorText = if (granted) null else uiText("Mikrofon izni gerekli.")
    }

    LaunchedEffect(mode, retryNonce) {
        if (mode == null) {
            listening = false
            errorText = uiText("Sesli dikte kullanılamıyor. Mikrofon iznini ve konuşma servisini kontrol edin.")
        } else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            listening = true
            errorText = null
        } else {
            launcher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    if (listening && errorText == null && mode != null) {
        DictationSessionEffect(
            mode = mode,
            retryNonce = retryNonce,
            requireWakeWord = { updatedWakeMode },
            onDraft = { updatedAppend(it) },
            onPartial = { partialText = it },
            onError = { msg -> errorText = msg; listening = false },
            onStop = stop,
        )
    }

    DictationStatusBar(
        listening = listening,
        wakeMode = wakeMode,
        partialText = partialText,
        errorText = errorText,
        onToggleWakeMode = { wakeMode = !wakeMode },
        onRetry = { errorText = null; retryNonce++ },
        onStop = stop,
    )
}
