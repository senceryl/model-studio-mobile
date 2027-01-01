package com.modelstudio.mobile.ui.chat

import android.content.Context
import android.media.AudioAttributes
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.widget.Toast
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.modelstudio.mobile.UiLanguage
import com.modelstudio.mobile.uiText
import java.util.Locale

internal fun speechChunks(message: String, limit: Int = 3000): List<String> {
    require(limit >= 2)
    val clean = message.replace(Regex("(?s)\u0060{3}.*?\u0060{3}"), " ").trim().ifEmpty { message.trim() }
    return buildList {
        var start = 0
        while (start < clean.length) {
            var end = minOf(start + limit, clean.length)
            if (end < clean.length) {
                val space = clean.lastIndexOfAny(charArrayOf('\n', ' ', '.', '!', '?'), end - 1)
                if (space > start + limit / 2) end = space + 1
                if (Character.isHighSurrogate(clean[end - 1])) end--
            }
            add(clean.substring(start, end))
            start = end
        }
    }
}

/** Strips Markdown syntax so TTS reads clean natural prose without reading punctuation symbols aloud. */
internal fun normalizeForSpeech(message: String): String {
    val noFences = message.replace(Regex("(?s)\u0060{3}.*?\u0060{3}"), " ")
    val cleaned = noFences
        .replace(Regex("!\\[([^\\]]*)]\\([^)]*\\)"), "$1")
        .replace(Regex("\\[([^\\]]+)]\\([^)]*\\)"), "$1")
        .replace(Regex("https?://\\S+"), " ")
        .replace(Regex("(?m)^\\s{0,3}#{1,6}\\s+"), "")
        .replace(Regex("(?m)^\\s*[-*+]\\s+"), "")
        .replace(Regex("(?m)^\\s*>+\\s?"), "")
        .replace(Regex("(?m)^\\s*\\|[-:|\\s]+\\|\\s*$"), "")
        .replace("|", " ")
        .replace(Regex("[*_~`]+"), "")
        .replace(Regex("\\s{2,}"), " ")
        .trim()
    return cleaned.ifEmpty { message.trim() }
}

internal fun detectSpeechLocale(text: String, uiLangTag: String): Locale {
    val primary = Locale.forLanguageTag(uiLangTag.ifBlank { "tr" })
    val sample = text.take(600)
    if (sample.any { it in "çğıöşüÇĞİÖŞÜ" }) return Locale.forLanguageTag("tr-TR")
    if (sample.any { it in '\u4E00'..'\u9FFF' }) return Locale.SIMPLIFIED_CHINESE
    return when (primary.language.lowercase(Locale.ROOT)) {
        "tr" -> Locale.forLanguageTag("tr-TR")
        "de" -> Locale.GERMANY
        "es" -> Locale.forLanguageTag("es-ES")
        "zh" -> Locale.SIMPLIFIED_CHINESE
        else -> Locale.US
    }
}

internal enum class VoiceSelectionResult {
    EXACT_MATCH,
    FALLBACK_LANGUAGE,
    UNAVAILABLE,
}

internal fun pickBestVoice(voices: Collection<Voice>, preferred: Locale): Voice? {
    val valid = voices.filter { voice ->
        runCatching {
            val features = voice.features
            features == null || TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in features
        }.getOrDefault(true)
    }
    val matching = valid.filter { it.locale.language.equals(preferred.language, ignoreCase = true) }
    val offlineMatch = matching
        .filter { !it.isNetworkConnectionRequired }
        .maxByOrNull { (if (it.locale.country.equals(preferred.country, true)) 1000 else 0) + it.quality }
    if (offlineMatch != null) return offlineMatch
    return matching.maxByOrNull { (if (it.locale.country.equals(preferred.country, true)) 1000 else 0) + it.quality }
}

/**
 * Shared process-scoped TTS controller so scrolling a LazyColumn never kills active playback,
 * and tapping another message cleanly switches audio without leaking TextToSpeech instances.
 */
internal object ReadAloudController {
    private val main = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var generation = 0
    var activeKey by mutableStateOf<String?>(null)
        private set

    fun stop() {
        generation++
        activeKey = null
        val old = tts
        tts = null
        runCatching { old?.stop(); old?.shutdown() }
    }

    fun toggle(context: Context, key: String, text: String) {
        if (activeKey == key) {
            stop()
        } else {
            play(context.applicationContext, key, text)
        }
    }

    private fun fail(context: Context, message: String) {
        stop()
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    }

    private fun play(context: Context, key: String, text: String) {
        stop()
        val request = generation
        val spoken = normalizeForSpeech(text)
        if (spoken.isBlank()) {
            fail(context, uiText("Sesli okunacak metin bulunamadı."))
            return
        }
        activeKey = key
        initEngine(context, request, spoken, enginePackage = null, triedPackages = emptySet())
    }

    private fun initEngine(
        context: Context,
        request: Int,
        spoken: String,
        enginePackage: String?,
        triedPackages: Set<String>,
    ) {
        runCatching {
            val listener = TextToSpeech.OnInitListener { status ->
                main.post {
                    if (generation != request) return@post
                    if (status != TextToSpeech.SUCCESS) {
                        tryNextOrFail(context, request, spoken, enginePackage, triedPackages)
                        return@post
                    }
                    runCatching { speakWithInitializedEngine(context, request, spoken, enginePackage, triedPackages) }
                        .onFailure { tryNextOrFail(context, request, spoken, enginePackage, triedPackages) }
                }
            }
            val instance = if (enginePackage.isNullOrBlank()) {
                TextToSpeech(context, listener)
            } else {
                TextToSpeech(context, listener, enginePackage)
            }
            tts = instance
        }.onFailure {
            tryNextOrFail(context, request, spoken, enginePackage, triedPackages)
        }
    }

    private fun tryNextOrFail(
        context: Context,
        request: Int,
        spoken: String,
        currentPackage: String?,
        triedPackages: Set<String>,
    ) {
        val current = tts
        val availableEngines = runCatching {
            current?.engines.orEmpty().map { it.name }.filter { it.isNotBlank() }
        }.getOrDefault(emptyList())
        val nextTried = triedPackages + listOfNotNull(currentPackage, runCatching { current?.defaultEngine }.getOrNull())
        val nextEngine = availableEngines
            .sortedByDescending { pkg ->
                when {
                    pkg.contains("google", true) -> 3
                    pkg.contains("samsung", true) -> 2
                    pkg.contains("huawei", true) -> 1
                    else -> 0
                }
            }
            .firstOrNull { it !in nextTried }

        runCatching { current?.stop(); current?.shutdown() }
        tts = null

        if (nextEngine != null && generation == request) {
            initEngine(context, request, spoken, nextEngine, nextTried)
        } else if (generation == request) {
            fail(context, uiText("Sesli okuma motoru başlatılamadı. Cihaz TTS ayarlarını kontrol edin."))
        }
    }

    private fun speakWithInitializedEngine(
        context: Context,
        request: Int,
        spoken: String,
        enginePackage: String?,
        triedPackages: Set<String>,
    ) {
        val engine = tts ?: return fail(context, uiText("Sesli okuma motoru başlatılamadı. Cihaz TTS ayarlarını kontrol edin."))
        runCatching {
            engine.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
        }
        val preferredLocale = detectSpeechLocale(spoken, UiLanguage.current)
        val selection = configureLanguageOrVoice(engine, preferredLocale, allowFallback = false)

        if (selection == VoiceSelectionResult.UNAVAILABLE) {
            // Before falling back to a different language, check if another installed TTS engine supports this language.
            val currentPkg = enginePackage ?: runCatching { engine.defaultEngine }.getOrNull()
            val nextTried = triedPackages + listOfNotNull(currentPkg)
            val otherEngine = runCatching { engine.engines.orEmpty().map { it.name } }.getOrDefault(emptyList())
                .sortedByDescending { if (it.contains("google", true)) 2 else 0 }
                .firstOrNull { it.isNotBlank() && it !in nextTried }
            if (otherEngine != null) {
                runCatching { engine.stop(); engine.shutdown() }
                tts = null
                initEngine(context, request, spoken, otherEngine, nextTried)
                return
            }
            // No installed engine supports this exact language: gracefully fall back to the best available voice.
            val fallbackResult = configureLanguageOrVoice(engine, preferredLocale, allowFallback = true)
            if (fallbackResult == VoiceSelectionResult.UNAVAILABLE) {
                fail(context, uiText("Sesli okuma motoru başlatılamadı. Cihaz TTS ayarlarını kontrol edin."))
                return
            }
            Toast.makeText(context, uiText("Bu dil için ses paketi yok, varsayılan ses kullanılıyor."), Toast.LENGTH_SHORT).show()
        }

        val maxLen = runCatching { TextToSpeech.getMaxSpeechInputLength() }.getOrDefault(3000).coerceIn(200, 3000)
        val chunks = speechChunks(spoken, maxLen)
        if (chunks.isEmpty()) {
            stop()
            return
        }

        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onDone(utteranceId: String?) {
                if (utteranceId == chunks.lastIndex.toString()) {
                    main.post { if (request == generation) stop() }
                }
            }
            @Deprecated("Callback on older engines")
            override fun onError(utteranceId: String?) {
                main.post {
                    if (request == generation) {
                        fail(context, uiText("Sesli okuma sırasında hata oluştu."))
                    }
                }
            }
            override fun onError(utteranceId: String?, errorCode: Int) {
                main.post {
                    if (request == generation) {
                        fail(context, uiText("Sesli okuma sırasında hata oluştu."))
                    }
                }
            }
        })

        for ((id, chunk) in chunks.withIndex()) {
            val mode = if (id == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            if (engine.speak(chunk, mode, null, id.toString()) == TextToSpeech.ERROR) {
                tryNextOrFail(context, request, spoken, enginePackage, triedPackages)
                return
            }
        }
    }

    private fun configureLanguageOrVoice(
        engine: TextToSpeech,
        preferred: Locale,
        allowFallback: Boolean,
    ): VoiceSelectionResult {
        val voices = runCatching { engine.voices.orEmpty() }.getOrDefault(emptyList())
        val exactVoice = pickBestVoice(voices, preferred)
        if (exactVoice != null && runCatching { engine.setVoice(exactVoice) == TextToSpeech.SUCCESS }.getOrDefault(false)) {
            return VoiceSelectionResult.EXACT_MATCH
        }
        val langSupport = runCatching { engine.setLanguage(preferred) }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
        if (langSupport >= TextToSpeech.LANG_AVAILABLE) {
            return VoiceSelectionResult.EXACT_MATCH
        }
        if (!allowFallback) return VoiceSelectionResult.UNAVAILABLE

        val fallbacks = listOf(Locale.getDefault(), Locale.US, Locale.ENGLISH)
        for (loc in fallbacks) {
            val fbVoice = pickBestVoice(voices, loc)
            if (fbVoice != null && runCatching { engine.setVoice(fbVoice) == TextToSpeech.SUCCESS }.getOrDefault(false)) {
                return VoiceSelectionResult.FALLBACK_LANGUAGE
            }
            val code = runCatching { engine.setLanguage(loc) }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
            if (code >= TextToSpeech.LANG_AVAILABLE) {
                return VoiceSelectionResult.FALLBACK_LANGUAGE
            }
        }
        val defaultVoice = runCatching { engine.defaultVoice }.getOrNull() ?: voices.firstOrNull()
        if (defaultVoice != null && runCatching { engine.setVoice(defaultVoice) == TextToSpeech.SUCCESS }.getOrDefault(false)) {
            return VoiceSelectionResult.FALLBACK_LANGUAGE
        }
        return VoiceSelectionResult.UNAVAILABLE
    }
}

@Composable
internal fun ReadAloud(text: String, key: String = text.hashCode().toString()) {
    val context = LocalContext.current.applicationContext
    val speaking = ReadAloudController.activeKey == key
    TextButton(onClick = { ReadAloudController.toggle(context, key, text) }) {
        Text(if (speaking) uiText("Durdur") else uiText("Sesli oku"), maxLines = 1)
    }
}
