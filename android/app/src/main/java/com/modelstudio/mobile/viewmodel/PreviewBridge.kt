package com.modelstudio.mobile.viewmodel

import com.modelstudio.mobile.runtime.BrowserControlBridge
import com.modelstudio.mobile.uiText
import kotlinx.coroutines.delay
import java.lang.ref.WeakReference

/** The bridge lives as long as the engine. The actual WebView belongs to the Activity. */
internal class PreviewBridge(
    private val normalize: (String) -> String,
    private val open: (String) -> Unit,
    private val console: () -> String,
) : BrowserControlBridge {
    @Volatile private var ref = WeakReference<BrowserControlBridge>(null)
    val activeWebViewBridge get() = ref.get()
    fun attach(bridge: BrowserControlBridge?) { ref = WeakReference(bridge) }
    fun detach(bridge: BrowserControlBridge) {
        if (activeWebViewBridge === bridge) attach(null)
    }

    override suspend fun openUrl(url: String): String {
        val clean = normalize(url)
        open(clean)
        var bridge = activeWebViewBridge
        if (bridge == null) {
            var waited = 0
            while (bridge == null && waited < 5000) {
                delay(100L)
                waited += 100
                bridge = activeWebViewBridge
            }
        }
        if (bridge == null) {
            return uiText("OK: Yan ekran tarayıcı açıldı ({0}). Sayfa yükleniyor.", clean)
        }
        return bridge.openUrl(clean)
    }

    override suspend fun evalJs(script: String): String {
        val bridge = activeWebViewBridge
            ?: return uiText("ERROR: WebView önizleme paneli açık değil. Önce 'browser-ctl open <url>' çağırın veya Önizleme sekmesini açın.")
        return bridge.evalJs(script)
    }

    override suspend fun clickSelector(selector: String): String {
        val bridge = activeWebViewBridge
            ?: return uiText("ERROR: WebView önizleme paneli açık değil. Önce 'browser-ctl open <url>' çağırın.")
        return bridge.clickSelector(selector)
    }

    override suspend fun typeSelector(selector: String, text: String): String {
        val bridge = activeWebViewBridge
            ?: return uiText("ERROR: WebView önizleme paneli açık değil. Önce 'browser-ctl open <url>' çağırın.")
        return bridge.typeSelector(selector, text)
    }

    override suspend fun dumpDom(): String {
        val bridge = activeWebViewBridge
            ?: return uiText("ERROR: WebView önizleme paneli açık değil. Önce 'browser-ctl open <url>' çağırın.")
        return bridge.dumpDom()
    }

    override suspend fun captureScreenshot(outputPath: String): String {
        val bridge = activeWebViewBridge
            ?: return uiText("ERROR: WebView önizleme paneli açık değil. Önce 'browser-ctl open <url>' çağırın.")
        return bridge.captureScreenshot(outputPath)
    }

    override fun getConsoleLogs(): String {
        activeWebViewBridge?.let { return it.getConsoleLogs() }
        return console()
    }
}
