package com.modelstudio.mobile.ui.chat

import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.unit.dp
import java.io.ByteArrayInputStream
import java.util.Locale

private const val MATH_ROOT = "https://math.modelstudio.invalid/"
private val mathAsset = Regex("""(?:katex\.min\.(?:js|css)|fonts/KaTeX_[a-zA-Z0-9_-]+\.woff2)""")
private val inlineFormula = Regex("""\\\((.+?)\\\)|(?<![\\$])\$(?![\d\s$])([^\n$]+?)\$(?!\$)""")

internal fun hasInlineMath(text: String) = text.length <= 8192 && !text.contains('`') &&
    !text.contains("](") && inlineFormula.containsMatchIn(text)

internal fun mathMarkup(text: String, block: Boolean): String {
    fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    if (block) return "<span class='formula'>" + escape(text) + "</span>"
    return buildString {
        var offset = 0
        for (match in inlineFormula.findAll(text)) {
            append(escape(text.substring(offset, match.range.first)))
            append("<span class='formula'>")
            append(escape(match.groupValues[1].ifBlank { match.groupValues[2] }))
            append("</span>")
            offset = match.range.last + 1
        }
        append(escape(text.substring(offset)))
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun LocalMath(source: String, color: Color, display: Boolean = true) {
    if (source.length > 8192) {
        Text(source, color = color)
        return
    }
    val page = remember(source, color, display) {
        val ink = String.format(Locale.ROOT, "#%06x", color.toArgb() and 0xffffff)
        val body = mathMarkup(source, display)
        """<!doctype html><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
           <meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'self' 'unsafe-inline'; script-src 'self' 'unsafe-inline'; font-src 'self'">
           <link rel="stylesheet" href="katex.min.css">
           <style>body{color:$ink;margin:0;font:15px/1.55 sans-serif}main{white-space:pre-wrap;padding:4px 0;overflow-wrap:anywhere}.katex-display{margin:.35em 0;overflow:auto}</style>
           <script src="katex.min.js"></script><main>$body</main>
           <script>if(window.katex) for(const el of document.querySelectorAll('.formula')) {
             katex.render(el.textContent,el,{displayMode:$display,throwOnError:false,trust:false,maxExpand:300,maxSize:12});
           }</script>"""
    }
    var height by remember { mutableIntStateOf(if (display) 74 else 40) }
    AndroidView(
        modifier = Modifier.fillMaxWidth().height(height.dp),
        factory = { context ->
            WebView(context).apply {
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
                settings.apply {
                    allowFileAccess = false
                    allowContentAccess = false
                    blockNetworkLoads = true
                    javaScriptEnabled = true
                }
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                        if (request.url.scheme == "data") return null
                        val url = request.url.toString()
                        val path = url.removePrefix(MATH_ROOT)
                        if (!url.startsWith(MATH_ROOT) || !mathAsset.matches(path)) return WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(byteArrayOf()))
                        val mime = when (path.substringAfterLast('.')) {
                            "js" -> "application/javascript"
                            "css" -> "text/css"
                            else -> "font/woff2"
                        }
                        return WebResourceResponse(mime, null, context.assets.open("math/$path"))
                    }
                    override fun onPageFinished(view: WebView, url: String) {
                        view.evaluateJavascript("Math.ceil(document.querySelector('main').getBoundingClientRect().height)") {
                            height = ((it.toIntOrNull() ?: 66) + 4).coerceIn(32, 460)
                        }
                    }
                }
            }
        },
        onRelease = { it.stopLoading(); it.destroy() },
        update = {
            if (it.tag != page) {
                it.tag = page
                it.loadDataWithBaseURL(MATH_ROOT, page, "text/html", "UTF-8", null)
            }
        },
    )
}
