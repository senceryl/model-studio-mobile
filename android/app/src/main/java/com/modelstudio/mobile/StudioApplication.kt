package com.modelstudio.mobile

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.serialization.json.Json
import com.modelstudio.mobile.data.asJsonObjectOrNull
import com.modelstudio.mobile.data.asJsonPrimitiveOrNull
import java.util.Locale

class StudioApplication : Application() {
    // A single process owner. Notification actions must never bootstrap a new engine.
    private val processScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate
    )
    private val graph = lazy { com.modelstudio.mobile.viewmodel.StudioContainer(this, processScope) }
    private val container by graph
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_RUNNING_LOW) {
            UiLanguage.trimMemory()
            if (graph.isInitialized()) container.controlServer.dnsResolver.trimCache()
        }
    }
    private val shared = lazy { container.createViewModel() }
    internal val engine get() = shared.value
    internal var activeActions: QuickActions? = null
    internal val localAssistant by lazy { com.modelstudio.mobile.studio.LocalAssistant(this) }
    internal fun stopRunningEngine() {
        if (shared.isInitialized()) engine.stopEngineOnly()
    }

    override fun onCreate() {
        super.onCreate()
        UiLanguage.initialize(this)
        com.modelstudio.mobile.ui.chat.recordInstalledVersion(this)
    }
}

internal fun parseCatalog(data: String): Map<String,String> = runCatching {
    Json.parseToJsonElement(data).asJsonObjectOrNull().orEmpty().mapNotNull { (key,value) ->
        value.asJsonPrimitiveOrNull()?.takeIf { it.isString }?.content?.let { key to it }
    }.toMap()
}.getOrDefault(emptyMap())

internal object UiLanguage {
    val choices = linkedMapOf("tr" to "Türkçe", "en" to "English", "zh" to "简体中文", "de" to "Deutsch", "es" to "Español")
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
            catalogs[language] = runCatching {
                context.assets.open("i18n/$language.json").bufferedReader().use { parseCatalog(it.readText()) }
            }.getOrDefault(emptyMap())
        }
        if (persist) context.getSharedPreferences("studio-ui", 0).edit().putString("language", language).apply()
        selection = language
    }

    fun trimMemory() { catalogs.keys.filter { it != current }.forEach(catalogs::remove) }

    fun lookup(source: String) = catalogs[current]?.get(source) ?: source
}

// Only UI templates are keys. Never reinterpret a filename, user message or a CLI response.
private val slot = Regex("""\{(\d+)\}""")
internal fun renderUi(template: String, args: Array<out Any?>): String =
    if (args.isEmpty()) template else slot.replace(template) { match ->
        val index = match.groupValues[1].toIntOrNull()
        if (index != null && index in args.indices) args[index].toString() else match.value }

internal fun uiText(source: String, vararg args: Any?) = renderUi(UiLanguage.lookup(source), args)
