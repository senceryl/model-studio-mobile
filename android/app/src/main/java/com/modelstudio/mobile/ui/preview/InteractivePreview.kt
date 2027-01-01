package com.modelstudio.mobile.ui.preview

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.*
import android.widget.FrameLayout
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.modelstudio.mobile.uiText
import java.io.ByteArrayInputStream
import java.io.File
import java.net.URI

private const val HOST = "preview.modelstudio.invalid"
internal const val ORIGIN = "https://$HOST"
private const val MAX_ASSET = 4 * 1024 * 1024
private val types = mapOf(
    "css" to "text/css", "js" to "text/javascript", "mjs" to "text/javascript",
    "svg" to "image/svg+xml", "png" to "image/png", "jpg" to "image/jpeg",
    "jpeg" to "image/jpeg", "gif" to "image/gif", "webp" to "image/webp",
    "woff" to "font/woff", "woff2" to "font/woff2", "ico" to "image/x-icon",
)

internal fun previewable(language: String, code: String): Boolean {
    val tag = language.trim().substringBefore(' ').lowercase()
    return tag in setOf("html", "htm", "html5", "svg", "text/html", "image/svg+xml") ||
        (tag.isBlank() && code.trimStart().let { it.startsWith("<!doctype html", true) ||
            it.startsWith("<html", true) || it.startsWith("<svg", true) })
}

// Only explicit editor previews may request relative static assets. A chat block has no disk access.
internal class PreviewAssets(private val file: String, private val workspace: String) {
    fun resolve(url: String): Pair<String, File>? = runCatching {
        if (file.isBlank() || workspace.isBlank()) return null
        val uri = URI(url)
        if (uri.scheme != "https" || uri.rawAuthority != HOST) return null
        val path = uri.path?.removePrefix("/") ?: return null
        if (path.isEmpty() || path.split('/').any { it.isEmpty() || it.startsWith('.') } ||
            '\\' in path || path.any(Char::isISOControl)) return null
        val root = File(workspace).canonicalFile
        val parent = File(file).canonicalFile.parentFile ?: return null
        if (!root.isDirectory || !parent.toPath().startsWith(root.toPath())) return null
        val target = File(parent, path)
        if (target.canonicalFile != target || !target.isFile || target.length() !in 1L..MAX_ASSET.toLong()) return null
        val type = types[target.extension.lowercase()] ?: return null
        type to target
    }.getOrNull()
}

private val headTagRegex = Regex("""(?i)<head(?:\s[^>]*)?>""")
private val doctypeTagRegex = Regex("""(?i)^\s*<!doctype\s+html[^>]*>""")

// The script frame gets a unique opaque origin, no DOM bridge, no top navigation or popup rights.
// Escape the complete attribute so even a literal closing iframe tag stays inside the sandbox.
internal fun previewDocument(source: String): String {
    // srcdoc in Android WebView can inherit the synthetic data: URL used by
    // loadDataWithBaseURL. Pin its first base URL inside <head> (or right after doctype)
    // so older WebView/Chromium HTML5 parsers never discard a duplicate doctype or misplaced <base>.
    val baseTag = """<base href="$ORIGIN/">"""
    val headMatch = headTagRegex.find(source)
    val doctypeMatch = if (headMatch == null) doctypeTagRegex.find(source) else null
    val framed = when {
        headMatch != null -> source.substring(0, headMatch.range.last + 1) + baseTag + source.substring(headMatch.range.last + 1)
        doctypeMatch != null -> source.substring(0, doctypeMatch.range.last + 1) + baseTag + source.substring(doctypeMatch.range.last + 1)
        else -> "<!doctype html>$baseTag$source"
    }
    val content = framed.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;")
    return """<!doctype html><html><head>
        <meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
        <meta http-equiv="Content-Security-Policy" content="default-src 'none'; frame-src 'self' about:; script-src 'unsafe-inline' $ORIGIN; style-src 'unsafe-inline' $ORIGIN; img-src data: blob: $ORIGIN; font-src data: $ORIGIN; media-src data: blob:; object-src 'none'; base-uri $ORIGIN; form-action 'none'; connect-src 'none'">
        <style>html,body,iframe{margin:0;border:0;width:100%;height:100%;position:absolute;background:white}</style></head>
        <body><iframe sandbox="allow-scripts" referrerpolicy="no-referrer" srcdoc="$content"></iframe></body></html>"""
}

@Composable
internal fun PreviewButton(
    language: String, code: String, file: String = "", workspace: String = "",
) {
    if (!previewable(language, code)) return
    var snapshot by remember(file) { mutableStateOf<String?>(null) }
    TextButton(onClick = { snapshot = code }, modifier = Modifier.testTag("open-preview")) {
        Icon(Icons.Default.PlayArrow, null, Modifier.size(18.dp))
        Text(uiText("Önizle"), maxLines = 1)
    }
    snapshot?.let { PreviewDialog(it, file, workspace) { snapshot = null } }
}

@Composable
private fun PreviewDialogToolbar(
    file: String,
    size: PreviewSize,
    onSelectSize: (PreviewSize) -> Unit,
    onReload: () -> Unit,
    onClose: () -> Unit,
) {
    var chooseSize by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClose, Modifier.testTag("close-preview")) { Icon(Icons.Default.Close, uiText("Kapat")) }
        Column(Modifier.weight(1f)) {
            Text(
                file.substringAfterLast('/').ifBlank { uiText("Önizleme") },
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(uiText("Çevrimdışı · JavaScript açık"), style = MaterialTheme.typography.labelSmall)
        }
        Box {
            TextButton({ chooseSize = true }, Modifier.testTag("preview-size")) { Text(size.label) }
            DropdownMenu(chooseSize, { chooseSize = false }) {
                PreviewSize.entries.forEach { choice ->
                    DropdownMenuItem(text = { Text(choice.label) }, onClick = {
                        chooseSize = false
                        onSelectSize(choice)
                    })
                }
            }
        }
        IconButton(onReload, Modifier.testTag("reload-preview")) {
            Icon(Icons.Default.Refresh, uiText("Yenile"))
        }
    }
}

@Composable
private fun FitPreviewWebView(document: String, assets: PreviewAssets, onCrash: () -> Unit) {
    AndroidView(
        factory = { context ->
            val container = FrameLayout(context).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                clipChildren = true
                clipToPadding = true
            }
            val wv = WebView(context).apply {
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                setBackgroundColor(android.graphics.Color.WHITE)
                setupPreview(assets, onCrash)
                loadDataWithBaseURL("$ORIGIN/", document, "text/html", "UTF-8", null)
            }
            container.addView(wv)
            container.tag = wv
            container
        },
        modifier = Modifier.fillMaxSize().clipToBounds(),
        onRelease = { container ->
            (container.tag as? WebView)?.apply {
                stopLoading()
                destroy()
            }
        },
        update = {},
    )
}

@Composable
private fun PreviewDialog(code: String, file: String, workspace: String, close: () -> Unit) {
    var restart by remember { mutableIntStateOf(0) }
    var size by remember { mutableStateOf(PreviewSize.FIT) }
    var error by remember { mutableStateOf(false) }
    val document = remember(code) { previewDocument(code) }
    val assets = remember(file, workspace) { PreviewAssets(file, workspace) }
    Dialog(close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().testTag("interactive-preview")) {
            Column(Modifier.safeDrawingPadding()) {
                PreviewDialogToolbar(
                    file = file,
                    size = size,
                    onSelectSize = { choice -> error = false; size = choice },
                    onReload = { error = false; restart++ },
                    onClose = close,
                )
                Box(
                    Modifier
                        .fillMaxSize()
                        .clipToBounds()
                        .graphicsLayer {
                            clip = true
                            compositingStrategy = CompositingStrategy.Offscreen
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    if (error) Text(uiText("Önizleme durdu. Yeniden yükleyin."))
                    else key(restart, size) {
                        if (size != PreviewSize.FIT) DisplayPreview(size, document, assets) { error = true }
                        else FitPreviewWebView(document, assets) { error = true }
                    }
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
internal fun WebView.setupPreview(assets: PreviewAssets, crashed: () -> Unit) {
    settings.apply {
        allowContentAccess = false
        allowFileAccess = false
        blockNetworkLoads = true
        javaScriptCanOpenWindowsAutomatically = false
        setSupportMultipleWindows(false)
        domStorageEnabled = false
        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        setGeolocationEnabled(false)
        mediaPlaybackRequiresUserGesture = true
        javaScriptEnabled = true
    }
    CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
    setDownloadListener { _, _, _, _, _ -> }
    webChromeClient = object : WebChromeClient() {
        override fun onPermissionRequest(request: PermissionRequest) = request.deny()
        override fun onConsoleMessage(message: ConsoleMessage) = true
    }
    webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
            request.url.toString() !in setOf("about:srcdoc", "about:blank")
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            crashed()
            return true
        }
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            // loadDataWithBaseURL uses a synthetic data: request on some WebView versions.
            // These schemes are decoded inside WebView and remain subject to the document CSP.
            when (request.url.scheme) {
                "data", "about", "blob" -> return null
            }
            val resource = if (!request.isForMainFrame && request.method == "GET") assets.resolve(request.url.toString()) else null
            if (resource != null) {
                val (mime, file) = resource
                val stream = runCatching { file.inputStream() }.getOrNull()
                val charset = if (mime.startsWith("text/") || mime == "image/svg+xml") "UTF-8" else null
                if (stream != null) return WebResourceResponse(mime, charset, 200, "OK",
                    mapOf("Cache-Control" to "no-store", "Access-Control-Allow-Origin" to "null",
                        "X-Content-Type-Options" to "nosniff"), stream)
            }
            return WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden", emptyMap(), ByteArrayInputStream(byteArrayOf()))
        }
    }
}
