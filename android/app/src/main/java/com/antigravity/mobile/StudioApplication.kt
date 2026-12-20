package com.antigravity.mobile

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.Locale

class StudioApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        UiLanguage.initialize(this)
        com.antigravity.mobile.ui.chat.recordInstalledVersion(this)
    }
}

internal object UiLanguage {
    val choices = linkedMapOf("tr" to "Türkçe", "en" to "English", "zh" to "简体中文")
    private var selection by mutableStateOf("tr")
    val current get() = selection
    private val catalogs = java.util.concurrent.ConcurrentHashMap<String, Map<String, String>>()

    fun resolve(saved: String?, system: String): String =
        saved?.takeIf(choices::containsKey) ?: system.takeIf(choices::containsKey) ?: "en"

    fun initialize(context: Context) {
        val saved = context.getSharedPreferences("studio-ui", 0).getString("language", null)
        select(context, resolve(saved, Locale.getDefault().language), persist = false)
    }

    fun select(context: Context, language: String, persist: Boolean = true) {
        require(language in choices)
        if (language != "tr" && !catalogs.containsKey(language)) {
            val data = context.assets.open("i18n/$language.json").bufferedReader().use { it.readText() }
            catalogs[language] = Json.parseToJsonElement(data).jsonObject.mapValues { it.value.jsonPrimitive.content }
        }
        if (persist) context.getSharedPreferences("studio-ui", 0).edit().putString("language", language).apply()
        selection = language
    }

    fun lookup(source: String) = catalogs[current]?.get(source) ?: source
}

// Only UI templates are keys. Never reinterpret a filename, user message or a CLI response.
private val slot = Regex("""\{(\d+)\}""")
internal fun renderUi(template: String, args: Array<out Any?>): String =
    if (args.isEmpty()) template else slot.replace(template) { args[it.groupValues[1].toInt()].toString() }

internal fun uiText(source: String, vararg args: Any?) = renderUi(UiLanguage.lookup(source), args)
