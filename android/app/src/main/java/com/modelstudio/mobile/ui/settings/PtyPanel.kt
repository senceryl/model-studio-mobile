package com.modelstudio.mobile.ui.settings

import android.annotation.SuppressLint
import android.webkit.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.modelstudio.mobile.data.TerminalTabSession
import com.modelstudio.mobile.runtime.*
import com.modelstudio.mobile.uiText
import java.io.ByteArrayInputStream

private const val origin = "https://studio.invalid/pty/"
private class LocalTerminal(private val session: PtySession, private val view: WebView) {
    private var released = false
    private val render: (String) -> Unit = { view.evaluateJavascript("feed('$it')", null) }
    @JavascriptInterface fun input(text: String) = session.input(text)
    @JavascriptInterface fun resize(rows: Int, cols: Int) = session.resize(rows, cols)
    @JavascriptInterface fun ready(rows: Int, cols: Int) {
        view.post { if (!released) { resize(rows, cols); session.attach(render) } }
    }
    fun release() { released = true; session.detach(render) }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun PtyPanel(pool: PtySessions, tab: TerminalTabSession, workspace: String) {
    var visible by rememberSaveable(tab.id) { mutableStateOf(false) }
    FilledTonalButton({ visible = true }, Modifier.fillMaxWidth()) {
        Text("PTY · " + tab.title + "  ↗")
    }
    if (!visible) return
    var native by rememberSaveable(tab.id) { mutableStateOf(true) }
    val session = remember(tab.id) {
        pool.open(tab.id, tab.runtimeModeId == ShellRuntimeMode.PROOT_UBUNTU.id, tab.cwd.ifBlank { workspace })
    }
    Dialog({ visible = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.systemBarsPadding().imePadding()) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton({ visible = false }) { Text(uiText("Geri")) }
                    TextButton({ native = !native }) { Text(if (native) "xterm.js" else uiText("Yerel terminal")) }
                    TextButton({ pool.close(tab.id); visible = false }) { Text(uiText("Durdur")) }
                }
                if (native) {
                    AndroidView(
                        factory = { NativeTerminalView(it, session) },
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        update = { it.contentDescription = uiText("Yerel terminal") },
                    )
                } else AndroidView(factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.allowContentAccess = false
                        settings.allowFileAccess = false
                        settings.blockNetworkLoads = true
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(v: WebView, req: WebResourceRequest) = true
                            override fun shouldInterceptRequest(v: WebView, req: WebResourceRequest): WebResourceResponse {
                                val name = req.url.toString().removePrefix(origin)
                                val mime = when (name) {
                                    "index.html" -> "text/html"
                                    "xterm.css" -> "text/css"
                                    "xterm.js", "addon-fit.js", "terminal.js" -> "application/javascript"
                                    else -> return WebResourceResponse("text/plain","UTF-8",ByteArrayInputStream(byteArrayOf()))
                                }
                                return WebResourceResponse(mime, "UTF-8", ctx.assets.open("pty/$name"))
                            }
                        }
                        val bridge = LocalTerminal(session, this)
                        tag = bridge
                        addJavascriptInterface(bridge, "Studio")
                        loadUrl(origin + "index.html")
                    }
                }, modifier = Modifier.weight(1f).fillMaxWidth(), onRelease = {
                    (it.tag as LocalTerminal).release()
                    it.removeJavascriptInterface("Studio")
                    it.destroy()
                })
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    for ((label, seq) in listOf("Esc" to "\u001b", "Tab" to "\t", "^C" to "\u0003",
                        "^D" to "\u0004", "^Z" to "\u001a", "←" to "\u001b[D", "↑" to "\u001b[A",
                        "↓" to "\u001b[B", "→" to "\u001b[C", "↵" to "\r")) {
                        TextButton({
                            val key = if (session.terminal.applicationCursor) seq.replace("\u001b[", "\u001bO") else seq
                            session.input(key)
                        }) { Text(label) }
                    }
                }
            }
        }
    }
}
