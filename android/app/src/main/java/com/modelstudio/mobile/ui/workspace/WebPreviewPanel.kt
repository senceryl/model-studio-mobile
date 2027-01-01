package com.modelstudio.mobile.ui.workspace

import com.modelstudio.mobile.uiText

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.modelstudio.mobile.data.PreviewConsoleEntry
import com.modelstudio.mobile.runtime.BrowserControlBridge
import com.modelstudio.mobile.ui.theme.IdeIcons
import com.modelstudio.mobile.ui.theme.IdeSemanticColors
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.io.FileOutputStream

private const val DESKTOP_USER_AGENT =
    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"

internal fun normalizeInAppPreviewUrl(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return "http://127.0.0.1:3000"
    val lower = trimmed.lowercase()
    if (lower.startsWith("http://about:") || lower.startsWith("https://about:")) {
        return "http://127.0.0.1:3000"
    }
    val portOnly = trimmed.toIntOrNull()
    if (portOnly != null && portOnly in 1..65535) return "http://127.0.0.1:$portOnly"
    if (lower.startsWith("http://") || lower.startsWith("https://") || lower.startsWith("file://") ||
        lower.startsWith("about:") || lower.startsWith("data:")
    ) return trimmed
    val isLocal = lower.startsWith("localhost") ||
        lower.startsWith("127.") ||
        lower.startsWith("10.") ||
        lower.startsWith("192.168.") ||
        lower.startsWith("172.")
    return if (isLocal) "http://$trimmed" else "https://$trimmed"
}

@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
@Composable
fun WebPreviewPanel(
    url: String,
    activeWorkspace: String,
    detectedPorts: List<Int>,
    isScanningPorts: Boolean,
    consoleLogs: List<PreviewConsoleEntry>,
    onUrlChange: (String) -> Unit,
    onScanPorts: () -> Unit,
    onConsoleLog: (level: String, message: String, source: String) -> Unit,
    onClearConsoleLogs: () -> Unit,
    onSendErrorToAgent: (String) -> Unit,
    onOpenExternal: (String) -> Unit,
    onRegisterBrowserBridge: (BrowserControlBridge?) -> Unit = {},
    onUnregisterBrowserBridge: (BrowserControlBridge) -> Unit = {},
    isSplitMode: Boolean = false,
    onToggleSplitMode: (() -> Unit)? = null,
    onCycleSplitRatio: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var urlInput by remember(url) { mutableStateOf(url) }
    var desktopMode by remember { mutableStateOf(false) }
    var zoomPercent by remember { mutableIntStateOf(100) }
    var showToolbarExtras by remember(isSplitMode) { mutableStateOf(!isSplitMode) }
    var showConsole by remember { mutableStateOf(false) }
    var showDomTools by remember { mutableStateOf(true) }
    var jsCommandInput by remember { mutableStateOf("") }
    var isRunningDomTool by remember { mutableStateOf(false) }
    var loadProgress by remember { mutableIntStateOf(100) }
    var canGoBack by remember { mutableStateOf(false) }
    var canGoForward by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var lastLoadedUrl by remember { mutableStateOf("") }
    var webViewEpoch by remember { mutableIntStateOf(0) }
    var appliedDesktopMode by remember { mutableStateOf(false) }
    var lastLoadError by remember { mutableStateOf<String?>(null) }

    val latestOnRegister by rememberUpdatedState(onRegisterBrowserBridge)
    val latestOnUnregister by rememberUpdatedState(onUnregisterBrowserBridge)
    val latestConsoleLogs by rememberUpdatedState(consoleLogs)
    val latestOnUrlChange by rememberUpdatedState(onUrlChange)

    val browserBridge = remember {
        WebViewBrowserControlBridge(
            getWebView = { webViewRef },
            onNavigate = { target ->
                urlInput = target
                lastLoadedUrl = target
                lastLoadError = null
                latestOnUrlChange(target)
            },
            getLogs = { latestConsoleLogs },
        )
    }

    val indexHtmlPath = remember(activeWorkspace) {
        if (activeWorkspace.isBlank()) null
        else File(activeWorkspace, "index.html").takeIf { it.exists() && it.isFile }?.absolutePath
    }
    val errorCount = remember(consoleLogs) { consoleLogs.count { it.level == "ERROR" } }

    DisposableEffect(Unit) {
        onDispose {
            latestOnUnregister(browserBridge)
            webViewRef?.apply {
                stopLoading()
                destroy()
            }
            webViewRef = null
        }
    }

    LaunchedEffect(webViewRef) {
        if (webViewRef != null) {
            latestOnRegister(browserBridge)
        }
    }

    LaunchedEffect(url, webViewRef) {
        val wv = webViewRef ?: return@LaunchedEffect
        if (url.isNotBlank() && url != lastLoadedUrl) {
            lastLoadedUrl = url
            wv.loadUrl(url)
        }
    }

    LaunchedEffect(desktopMode, zoomPercent, webViewRef) {
        val wv = webViewRef ?: return@LaunchedEffect
        wv.settings.apply {
            useWideViewPort = desktopMode
            loadWithOverviewMode = desktopMode
            textZoom = zoomPercent.coerceIn(70, 160)
        }
        val modeChanged = desktopMode != appliedDesktopMode
        if (modeChanged) {
            appliedDesktopMode = desktopMode
            wv.settings.userAgentString = if (desktopMode) DESKTOP_USER_AGENT else null
            if (lastLoadedUrl.isNotEmpty() || url.isNotBlank()) {
                wv.reload()
            }
        }
    }

    fun executeJsCommand() {
        val cmd = jsCommandInput.trim()
        if (cmd.isEmpty() || isRunningDomTool) return
        jsCommandInput = ""
        scope.launch {
            isRunningDomTool = true
            try {
                val res = browserBridge.evalJs(cmd)
                onConsoleLog("LOG", "JS> $cmd => $res", "devtools")
            } finally {
                isRunningDomTool = false
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Compact Chrome-style Top URL Bar & Collapsible Extras Strip
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    IconButton(
                        onClick = { webViewRef?.goBack() },
                        enabled = canGoBack,
                        modifier = Modifier.size(30.dp),
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = uiText("Geri"),
                            modifier = Modifier.size(16.dp),
                        )
                    }

                    // Sleek compact ~34dp pill BasicTextField URL bar
                    Surface(
                        shape = RoundedCornerShape(17.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .weight(1f)
                            .height(34.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 10.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            if (urlInput.isEmpty()) {
                                Text(
                                    text = "http://127.0.0.1:3000",
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            BasicTextField(
                                value = urlInput,
                                onValueChange = { urlInput = it },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurface,
                                ),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                                keyboardActions = KeyboardActions(onGo = { onUrlChange(urlInput) }),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }

                    IconButton(
                        onClick = {
                            if (urlInput.trim() != url) {
                                onUrlChange(urlInput)
                            } else {
                                webViewRef?.reload()
                            }
                        },
                        modifier = Modifier.size(30.dp),
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = uiText("Yenile / Git"), modifier = Modifier.size(16.dp))
                    }

                    IconButton(
                        onClick = { showToolbarExtras = !showToolbarExtras },
                        modifier = Modifier.size(30.dp),
                    ) {
                        Icon(
                            IdeIcons.Tune,
                            contentDescription = uiText("Tarayıcı Araçları"),
                            tint = if (showToolbarExtras) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp),
                        )
                    }

                    IconButton(
                        onClick = { showConsole = !showConsole },
                        modifier = Modifier.size(30.dp),
                    ) {
                        BadgedBox(
                            badge = {
                                if (errorCount > 0) {
                                    Badge { Text(errorCount.toString()) }
                                }
                            }
                        ) {
                            Icon(
                                IdeIcons.Terminal,
                                contentDescription = uiText("JS Konsol & DOM"),
                                tint = if (showConsole) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }

                    if (onToggleSplitMode != null) {
                        IconButton(
                            onClick = onToggleSplitMode,
                            modifier = Modifier.size(30.dp),
                        ) {
                            Icon(
                                if (isSplitMode) IdeIcons.Fullscreen else IdeIcons.Splitscreen,
                                contentDescription = uiText("Bölünmüş / Tam Ekran"),
                                tint = if (isSplitMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }

                // Collapsible Secondary Tools Strip (Ports, Mobile/Desktop, Zoom, Ratio, External)
                AnimatedVisibility(visible = showToolbarExtras) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (canGoForward) {
                            AssistChip(
                                onClick = { webViewRef?.goForward() },
                                label = { Text(uiText("İleri"), style = MaterialTheme.typography.labelSmall) },
                                leadingIcon = {
                                    Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(14.dp))
                                },
                            )
                        }

                        // Mobile / Desktop mode toggle chip
                        FilterChip(
                            selected = desktopMode,
                            onClick = { desktopMode = !desktopMode },
                            label = {
                                Text(
                                    text = if (desktopMode) uiText("Masaüstü") else uiText("Mobil"),
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    if (desktopMode) IdeIcons.DesktopWindows else IdeIcons.PhoneAndroid,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp),
                                )
                            },
                        )

                        // Compact Zoom control pill (- / 100% / +)
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.height(32.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .clickable(enabled = zoomPercent > 70) {
                                            zoomPercent = (zoomPercent - 15).coerceAtLeast(70)
                                        }
                                        .padding(horizontal = 8.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = "−",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = if (zoomPercent > 70) MaterialTheme.colorScheme.onSurface
                                        else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .clickable { zoomPercent = 100 }
                                        .padding(horizontal = 4.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = "%$zoomPercent",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .clickable(enabled = zoomPercent < 160) {
                                            zoomPercent = (zoomPercent + 15).coerceAtMost(160)
                                        }
                                        .padding(horizontal = 8.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = "+",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = if (zoomPercent < 160) MaterialTheme.colorScheme.onSurface
                                        else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                                    )
                                }
                            }
                        }

                        if (isSplitMode && onCycleSplitRatio != null) {
                            AssistChip(
                                onClick = onCycleSplitRatio,
                                label = { Text(uiText("Oran ⇅"), style = MaterialTheme.typography.labelSmall) },
                                leadingIcon = {
                                    Icon(IdeIcons.Splitscreen, contentDescription = null, modifier = Modifier.size(14.dp))
                                },
                            )
                        }

                        AssistChip(
                            onClick = onScanPorts,
                            enabled = !isScanningPorts,
                            label = { Text(if (isScanningPorts) uiText("Taranıyor...") else uiText("Port Tara"), style = MaterialTheme.typography.labelSmall) },
                            leadingIcon = {
                                Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(14.dp))
                            },
                        )

                        if (indexHtmlPath != null) {
                            AssistChip(
                                onClick = {
                                    val fileUrl = "file://$indexHtmlPath"
                                    urlInput = fileUrl
                                    onUrlChange(fileUrl)
                                },
                                label = { Text("index.html", style = MaterialTheme.typography.labelSmall) },
                                leadingIcon = {
                                    Icon(IdeIcons.Description, contentDescription = null, modifier = Modifier.size(14.dp))
                                },
                            )
                        }

                        val mergedPorts = remember(detectedPorts) {
                            (detectedPorts + listOf(3000, 5173, 8080, 8000, 4200)).distinct()
                        }
                        mergedPorts.forEach { port ->
                            val isLive = port in detectedPorts
                            FilterChip(
                                selected = url.contains(":$port"),
                                onClick = {
                                    val target = "http://127.0.0.1:$port"
                                    urlInput = target
                                    onUrlChange(target)
                                },
                                label = {
                                    Text(
                                        text = if (isLive) uiText(":{0} • Açık", port) else ":$port",
                                        color = if (isLive) IdeSemanticColors.QuotaHigh else MaterialTheme.colorScheme.onSurface,
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                },
                            )
                        }

                        AssistChip(
                            onClick = { onOpenExternal(url) },
                            label = { Text(uiText("Dış Tarayıcı"), style = MaterialTheme.typography.labelSmall) },
                            leadingIcon = {
                                Icon(IdeIcons.OpenInNew, contentDescription = null, modifier = Modifier.size(14.dp))
                            },
                        )
                    }
                }
            }
        }

        if (loadProgress in 1..99) {
            LinearProgressIndicator(
                progress = { loadProgress / 100f },
                modifier = Modifier.fillMaxWidth().height(2.dp),
            )
        }

        // Embedded Chrome-grade WebView (auto-recovers on renderer crash via webViewEpoch)
        val surfaceBgArgb = MaterialTheme.colorScheme.surface.toArgb()
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clipToBounds()
                .graphicsLayer {
                    clip = true
                    compositingStrategy = CompositingStrategy.Offscreen
                },
        ) {
            key(webViewEpoch) {
                AndroidView(
                    modifier = Modifier
                        .fillMaxSize()
                        .clipToBounds(),
                    factory = { ctx ->
                        val container = FrameLayout(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT,
                            )
                            clipChildren = true
                            clipToPadding = true
                            setBackgroundColor(surfaceBgArgb)
                        }
                        val wv = WebView(ctx).apply {
                            layoutParams = FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT,
                            )
                            setBackgroundColor(android.graphics.Color.WHITE)
                            isFocusable = true
                            isFocusableInTouchMode = true
                            setOnTouchListener { v, event ->
                                v.parent?.requestDisallowInterceptTouchEvent(true)
                                if (event.action == MotionEvent.ACTION_DOWN && !v.hasFocus()) {
                                    v.requestFocusFromTouch()
                                }
                                false
                            }

                            runCatching {
                                val cm = CookieManager.getInstance()
                                cm.setAcceptCookie(true)
                                cm.setAcceptThirdPartyCookies(this, true)
                            }

                            settings.apply {
                                javaScriptEnabled = true
                                domStorageEnabled = true
                                databaseEnabled = true
                                allowFileAccess = true
                                allowContentAccess = true
                                mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                                mediaPlaybackRequiresUserGesture = false
                                javaScriptCanOpenWindowsAutomatically = true
                                setSupportMultipleWindows(false)
                                useWideViewPort = desktopMode
                                loadWithOverviewMode = desktopMode
                                textZoom = zoomPercent.coerceIn(70, 160)
                                setSupportZoom(true)
                                builtInZoomControls = true
                                displayZoomControls = false
                                if (desktopMode) {
                                    userAgentString = DESKTOP_USER_AGENT
                                }
                            }
                            appliedDesktopMode = desktopMode

                            setDownloadListener { target, _, _, _, _ ->
                                if (target != null && com.modelstudio.mobile.runtime.LocalFileLinks.isWeb(target)) {
                                    onOpenExternal(target)
                                } else lastLoadError = uiText("Bu indirme adresi desteklenmiyor.")
                            }
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                ): Boolean {
                                    val scheme = request?.url?.scheme?.lowercase().orEmpty()
                                    if (scheme in setOf("http", "https", "file", "about", "data", "blob", "")) {
                                        return false
                                    }
                                    return super.shouldOverrideUrlLoading(view, request)
                                }

                                override fun onPageStarted(view: WebView?, pageUrl: String?, favicon: Bitmap?) {
                                    lastLoadError = null
                                    pageUrl?.let {
                                        urlInput = it
                                        lastLoadedUrl = it
                                    }
                                    canGoBack = view?.canGoBack() ?: false
                                    canGoForward = view?.canGoForward() ?: false
                                }

                                override fun onPageFinished(view: WebView?, pageUrl: String?) {
                                    loadProgress = 100
                                    canGoBack = view?.canGoBack() ?: false
                                    canGoForward = view?.canGoForward() ?: false
                                    browserBridge.notifyPageFinished(pageUrl.orEmpty())
                                }

                                override fun onReceivedError(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                    error: WebResourceError?,
                                ) {
                                    if (request?.isForMainFrame == true) {
                                        val desc = error?.description?.toString().orEmpty()
                                        lastLoadError = "${request.url}: $desc"
                                        browserBridge.notifyPageFinished(request.url?.toString().orEmpty())
                                        onConsoleLog(
                                            "ERROR",
                                            uiText("Sayfa yüklenemedi ({0}): {1}", error?.errorCode, desc),
                                            request.url?.toString().orEmpty(),
                                        )
                                    }
                                }

                                override fun onRenderProcessGone(
                                    view: WebView?,
                                    detail: RenderProcessGoneDetail?,
                                ): Boolean {
                                    onConsoleLog(
                                        "ERROR",
                                        uiText("WebView işleyici süreci sonlandı (crash={0}) — tarayıcı yenileniyor", detail?.didCrash() == true),
                                        "renderer",
                                    )
                                    if (webViewRef == view) {
                                        webViewRef = null
                                    }
                                    runCatching { view?.destroy() }
                                    lastLoadedUrl = ""
                                    webViewEpoch += 1
                                    return true
                                }
                            }

                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                    loadProgress = newProgress
                                }

                                override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                                    val cm = consoleMessage ?: return false
                                    val lvl = when (cm.messageLevel()) {
                                        ConsoleMessage.MessageLevel.ERROR -> "ERROR"
                                        ConsoleMessage.MessageLevel.WARNING -> "WARN"
                                        else -> "LOG"
                                    }
                                    onConsoleLog(lvl, cm.message(), "${cm.sourceId()}:${cm.lineNumber()}")
                                    return false
                                }
                            }

                            webViewRef = this
                            latestOnRegister(browserBridge)
                            val initialUrl = url.ifBlank { urlInput }
                            if (initialUrl.isNotBlank()) {
                                lastLoadedUrl = initialUrl
                                loadUrl(initialUrl)
                            }
                        }
                        container.addView(wv)
                        container
                    },
                )
            }
        }

        AnimatedVisibility(visible = !lastLoadError.isNullOrBlank()) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = uiText("Bağlantı kurulamadı"),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                    FilledTonalButton(
                        onClick = {
                            lastLoadError = null
                            webViewRef?.reload()
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                        modifier = Modifier.height(28.dp),
                    ) {
                        Text(uiText("Yeniden Dene"), style = MaterialTheme.typography.labelSmall)
                    }
                    if (indexHtmlPath != null) {
                        OutlinedButton(
                            onClick = {
                                lastLoadError = null
                                val target = "file://$indexHtmlPath"
                                urlInput = target
                                onUrlChange(target)
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                            modifier = Modifier.height(28.dp),
                        ) {
                            Text("index.html", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            lastLoadError = null
                            val target = "https://www.google.com"
                            urlInput = target
                            onUrlChange(target)
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                        modifier = Modifier.height(28.dp),
                    ) {
                        Text("Google", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }

        // Collapsible JS Console, DOM Inspector & Error Forwarder
        AnimatedVisibility(visible = showConsole) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 160.dp, max = if (showDomTools) 300.dp else 220.dp),
            ) {
                Column(modifier = Modifier.fillMaxSize().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                uiText("WebView Konsol ({0})", consoleLogs.size),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                            )
                            FilterChip(
                                selected = showDomTools,
                                onClick = { showDomTools = !showDomTools },
                                label = { Text(uiText("JS / DOM"), style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.height(26.dp),
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (consoleLogs.any { it.level == "ERROR" }) {
                                FilledTonalButton(
                                    onClick = {
                                        val errSummary = consoleLogs
                                            .filter { it.level == "ERROR" }
                                            .takeLast(5)
                                            .joinToString("\n") { "[${it.level}] ${it.message} (${it.source})" }
                                        onSendErrorToAgent(errSummary)
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                    modifier = Modifier.height(28.dp),
                                ) {
                                    Text(uiText("Ajana Gönder"), style = MaterialTheme.typography.labelSmall)
                                }
                            }
                            TextButton(
                                onClick = onClearConsoleLogs,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                modifier = Modifier.height(28.dp),
                            ) {
                                Text(uiText("Temizle"), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }

                    // Toggleable JS / DOM Araç Çubuğu
                    AnimatedVisibility(visible = showDomTools) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                FilledTonalButton(
                                    onClick = {
                                        if (isRunningDomTool) return@FilledTonalButton
                                        scope.launch {
                                            isRunningDomTool = true
                                            try {
                                                val dom = browserBridge.dumpDom()
                                                onConsoleLog("LOG", "DOM> ${dom.take(600)}", "dom-dump")
                                            } finally {
                                                isRunningDomTool = false
                                            }
                                        }
                                    },
                                    enabled = !isRunningDomTool && webViewRef != null,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                    modifier = Modifier.height(30.dp),
                                ) {
                                    Icon(IdeIcons.Code, contentDescription = null, modifier = Modifier.size(14.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(uiText("DOM Oku"), style = MaterialTheme.typography.labelSmall)
                                }

                                FilledTonalButton(
                                    onClick = {
                                        if (isRunningDomTool) return@FilledTonalButton
                                        scope.launch {
                                            isRunningDomTool = true
                                            try {
                                                val baseDir = if (activeWorkspace.isNotBlank() && File(activeWorkspace).exists()) {
                                                    File(activeWorkspace)
                                                } else {
                                                    context.cacheDir
                                                }
                                                val targetFile = File(baseDir, "preview-${System.currentTimeMillis()}.png")
                                                val res = browserBridge.captureScreenshot(targetFile.absolutePath)
                                                onConsoleLog("LOG", "SHOT> $res", "screenshot")
                                            } finally {
                                                isRunningDomTool = false
                                            }
                                        }
                                    },
                                    enabled = !isRunningDomTool && webViewRef != null,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                    modifier = Modifier.height(30.dp),
                                ) {
                                    Icon(IdeIcons.Screenshot, contentDescription = null, modifier = Modifier.size(14.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(uiText("Ekran Görüntüsü"), style = MaterialTheme.typography.labelSmall)
                                }
                            }

                            // 1-line JS Command Runner
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                OutlinedTextField(
                                    value = jsCommandInput,
                                    onValueChange = { jsCommandInput = it },
                                    placeholder = {
                                        Text(
                                            uiText("JS Komut Çalıştır (ör: document.title)"),
                                            style = MaterialTheme.typography.labelSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                    singleLine = true,
                                    textStyle = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                    keyboardActions = KeyboardActions(onDone = { executeJsCommand() }),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.weight(1f),
                                )
                                FilledTonalIconButton(
                                    onClick = { executeJsCommand() },
                                    enabled = jsCommandInput.isNotBlank() && !isRunningDomTool && webViewRef != null,
                                    modifier = Modifier.size(38.dp),
                                ) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = uiText("JS Çalıştır"), modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }

                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(IdeSemanticColors.CodeSurface)
                            .padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (consoleLogs.isEmpty()) {
                            item(key = "console_empty") {
                                Text(
                                    uiText("Henüz konsol mesajı veya hata yok."),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFF94A3B8),
                                )
                            }
                        } else {
                            items(consoleLogs, key = { it.id }) { entry ->
                                val color = when (entry.level) {
                                    "ERROR" -> IdeSemanticColors.QuotaLow
                                    "WARN" -> IdeSemanticColors.QuotaMid
                                    else -> Color(0xFFE2E8F0)
                                }
                                Text(
                                    text = "[${entry.level}] ${entry.message}",
                                    color = color,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    maxLines = 4,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private class WebViewBrowserControlBridge(
    private val getWebView: () -> WebView?,
    private val onNavigate: (String) -> Unit,
    private val getLogs: () -> List<PreviewConsoleEntry>,
) : BrowserControlBridge {
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile
    private var pendingPageLoad: CompletableDeferred<String>? = null

    fun notifyPageFinished(url: String) {
        pendingPageLoad?.let { d ->
            if (!d.isCompleted) d.complete(url)
        }
    }

    override suspend fun openUrl(url: String): String {
        val raw = url.trim()
        if (raw.isEmpty()) return uiText("ERROR: URL is empty")
        val normalized = normalizeInAppPreviewUrl(raw)
        val loadSignal = CompletableDeferred<String>()
        pendingPageLoad = loadSignal
        val deferred = CompletableDeferred<String>()
        mainHandler.post {
            val wv = getWebView()
            if (wv == null) {
                deferred.complete(uiText("ERROR: WebPreview is not active"))
            } else {
                try {
                    onNavigate(normalized)
                    wv.loadUrl(normalized)
                    deferred.complete("OK")
                } catch (e: Throwable) {
                    deferred.complete("ERROR: ${e.message ?: uiText("loadUrl failed")}")
                }
            }
        }
        val startStatus = withTimeoutOrNull(5_000L) { deferred.await() } ?: uiText("ERROR: openUrl timed out")
        if (!startStatus.startsWith("OK")) return startStatus
        val loadedUrl = withTimeoutOrNull(4_000L) { loadSignal.await() }
        return if (!loadedUrl.isNullOrBlank()) {
            uiText("OK: loaded {0}", loadedUrl)
        } else {
            uiText("OK: navigated to {0}", normalized)
        }
    }

    override suspend fun evalJs(script: String): String {
        val deferred = CompletableDeferred<String>()
        mainHandler.post {
            val wv = getWebView()
            if (wv == null) {
                deferred.complete(uiText("ERROR: WebPreview is not active"))
            } else {
                try {
                    wv.evaluateJavascript(script) { rawResult ->
                        if (!deferred.isCompleted) {
                            deferred.complete(unwrapJsValue(rawResult))
                        }
                    }
                } catch (e: Throwable) {
                    if (!deferred.isCompleted) {
                        deferred.complete("ERROR: ${e.message ?: uiText("evaluateJavascript failed")}")
                    }
                }
            }
        }
        return withTimeoutOrNull(12_000L) { deferred.await() } ?: uiText("ERROR: evalJs timed out")
    }

    override suspend fun clickSelector(selector: String): String {
        val quoted = JSONObject.quote(selector)
        val js = """
            (function() {
              try {
                var sel = $quoted;
                var el = document.querySelector(sel);
                if (!el) return "ERROR: selector not found: " + sel;
                if (el.scrollIntoView) el.scrollIntoView({block: "center", inline: "center"});
                if (el.focus) el.focus();
                el.click();
                return "OK: clicked " + sel + " (" + (el.tagName || "").toLowerCase() + ")";
              } catch (e) {
                return "ERROR: " + (e && e.message ? e.message : String(e));
              }
            })();
        """.trimIndent()
        return evalJs(js)
    }

    override suspend fun typeSelector(selector: String, text: String): String {
        if (com.modelstudio.mobile.runtime.BrowserPrivacyGuard.isSensitiveSelector(selector)) {
            return "ERROR: Blocked typing into sensitive password/payment selector"
        }
        val quotedSel = JSONObject.quote(selector)
        val quotedText = JSONObject.quote(text)
        val guardFn = com.modelstudio.mobile.runtime.BrowserPrivacyGuard.DOM_SENSITIVE_CHECK_JS
        val js = """
            (function() {
              try {
                $guardFn
                var sel = $quotedSel;
                var val = $quotedText;
                var el = document.querySelector(sel);
                if (!el) return "ERROR: selector not found: " + sel;
                if (__msIsSensitive(el)) return "ERROR: Blocked typing into sensitive credential field";
                if (el.scrollIntoView) el.scrollIntoView({block: "center", inline: "center"});
                if (el.focus) el.focus();
                var proto = el instanceof HTMLTextAreaElement ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
                var desc = proto ? Object.getOwnPropertyDescriptor(proto, "value") : null;
                if (desc && desc.set && (el instanceof HTMLInputElement || el instanceof HTMLTextAreaElement)) {
                  desc.set.call(el, val);
                } else if ("value" in el) {
                  el.value = val;
                } else {
                  el.textContent = val;
                }
                el.dispatchEvent(new Event("input", {bubbles: true}));
                el.dispatchEvent(new Event("change", {bubbles: true}));
                return "OK: typed " + val.length + " chars into " + sel;
              } catch (e) {
                return "ERROR: " + (e && e.message ? e.message : String(e));
              }
            })();
        """.trimIndent()
        return evalJs(js)
    }

    override suspend fun dumpDom(): String {
        val guardFn = com.modelstudio.mobile.runtime.BrowserPrivacyGuard.DOM_SENSITIVE_CHECK_JS
        val js = """
            (function() {
              try {
                $guardFn
                var nodes = Array.prototype.slice.call(
                  document.querySelectorAll('a,button,input,textarea,select,[role="button"]')
                ).slice(0, 60);
                var items = nodes.map(function(el) {
                  var tag = (el.tagName || "").toLowerCase();
                  var id = el.id ? ("#" + el.id) : "";
                  var name = el.getAttribute("name") || "";
                  var type = el.getAttribute("type") || "";
                  var sensitive = __msIsSensitive(el);
                  var rawLabel = sensitive
                    ? "[REDACTED]"
                    : (el.innerText || el.value || el.getAttribute("aria-label") || el.getAttribute("placeholder") || "");
                  var label = rawLabel.replace(/\s+/g, " ").trim().slice(0, 80);
                  return {tag: tag, id: id, name: name, type: type, sensitive: sensitive, text: label};
                });
                var bodyText = document.body ? (document.body.innerText || "").replace(/\s+\n/g, "\n").trim().slice(0, 4000) : "";
                return JSON.stringify({
                  url: location.href,
                  title: document.title || "",
                  interactiveCount: items.length,
                  interactive: items,
                  text: bodyText
                });
              } catch (e) {
                return JSON.stringify({error: String(e)});
              }
            })();
        """.trimIndent()
        return evalJs(js)
    }

    override suspend fun captureScreenshot(outputPath: String): String {
        val targetPath = outputPath.trim()
        if (targetPath.isEmpty()) return uiText("ERROR: outputPath is empty")

        val bitmapDeferred = CompletableDeferred<Pair<Bitmap?, String?>>()
        mainHandler.post {
            val wv = getWebView()
            if (wv == null) {
                bitmapDeferred.complete(null to uiText("ERROR: WebPreview is not active"))
            } else if (wv.width <= 0 || wv.height <= 0) {
                bitmapDeferred.complete(null to uiText("ERROR: WebView has zero size ({0}x{1})", wv.width, wv.height))
            } else {
                try {
                    val bmp = Bitmap.createBitmap(wv.width, wv.height, Bitmap.Config.ARGB_8888)
                    val canvas = AndroidCanvas(bmp)
                    wv.draw(canvas)
                    bitmapDeferred.complete(bmp to null)
                } catch (e: Throwable) {
                    bitmapDeferred.complete(null to "ERROR: ${e.message ?: uiText("bitmap capture failed")}")
                }
            }
        }

        val captureResult = withTimeoutOrNull(10_000L) { bitmapDeferred.await() }
            ?: return uiText("ERROR: screenshot capture timed out")
        val bmp = captureResult.first ?: return (captureResult.second ?: uiText("ERROR: capture failed"))

        return withContext(Dispatchers.IO) {
            try {
                val outFile = File(targetPath)
                outFile.parentFile?.mkdirs()
                FileOutputStream(outFile).use { fos ->
                    bmp.compress(Bitmap.CompressFormat.PNG, 100, fos)
                }
                uiText("OK: saved {0} ({1}x{2})", outFile.absolutePath, bmp.width, bmp.height)
            } catch (e: Throwable) {
                uiText("ERROR: failed writing screenshot: {0}", e.message)
            } finally {
                bmp.recycle()
            }
        }
    }

    override fun getConsoleLogs(): String {
        val logs = getLogs()
        if (logs.isEmpty()) return "(no console logs)"
        return logs.takeLast(50).joinToString("\n") { entry ->
            val src = if (entry.source.isNotBlank()) " (${entry.source})" else ""
            "[${entry.level}] ${entry.message}$src"
        }
    }

    private fun unwrapJsValue(raw: String?): String {
        if (raw == null) return "null"
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed == "null" || trimmed == "undefined") return trimmed
        return runCatching {
            val parsed = JSONTokener(trimmed).nextValue()
            when (parsed) {
                is String -> parsed
                else -> trimmed
            }
        }.getOrDefault(trimmed)
    }
}
