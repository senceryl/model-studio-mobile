package com.modelstudio.mobile

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.inputmethod.EditorInfo
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.unit.dp
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.viewinterop.AndroidView
import com.modelstudio.mobile.runtime.PtySession
import com.modelstudio.mobile.ui.chat.LocalMath
import com.modelstudio.mobile.ui.home.StudioApp
import com.modelstudio.mobile.ui.preview.DisplayPreview
import com.modelstudio.mobile.ui.preview.PreviewSize
import com.modelstudio.mobile.ui.preview.PreviewAssets
import com.modelstudio.mobile.ui.preview.previewDocument
import com.modelstudio.mobile.ui.preview.setupPreview
import com.modelstudio.mobile.ui.settings.NativeTerminalView
import com.modelstudio.mobile.viewmodel.StudioContainer
import kotlinx.coroutines.*
import org.junit.*
import org.junit.Assert.*
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class InteractiveDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    @After fun cleanup() = scope.cancel()

    private fun pixel(view: android.view.View): Int {
        val area = ui.runOnIdle {
            val p = IntArray(2)
            view.getLocationInWindow(p)
            val x = p[0] + view.width / 2
            val y = p[1] + view.height / 2
            Rect(x, y, x + 2, y + 2)
        }
        val image = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        val latch = CountDownLatch(1)
        var result = -1
        PixelCopy.request(ui.activity.window, area, image, { result = it; latch.countDown() }, Handler(Looper.getMainLooper()))
        return if (latch.await(2, TimeUnit.SECONDS) && result == PixelCopy.SUCCESS) image.getPixel(0, 0) else Color.TRANSPARENT
    }

    private fun js(view: WebView, script: String): String {
        val response = AtomicReference("")
        val latch = CountDownLatch(1)
        ui.runOnUiThread { view.evaluateJavascript(script) { response.set(it); latch.countDown() } }
        if (!latch.await(5, TimeUnit.SECONDS)) return ""
        return response.get()
    }

    @Test fun htmlClickUsesProjectCssWithoutEscapingFrame() {
        val dir = File(ui.activity.cacheDir, "interactive-test").apply { mkdirs() }
        val page = File(dir, "index.html")
        val style = File(dir, "test.css")
        style.writeText("body { background: #124599; height: 100vh; margin: 0 } body.clicked { background:#11bb33 }")
        val markup = """<link rel="stylesheet" href="test.css"><body onclick="this.className='clicked'"></body>"""
        page.writeText("unsaved draft must override this page")
        val assets = PreviewAssets(page.path, dir.path)
        val root = "https://preview.modelstudio.invalid/"
        assertEquals(style.canonicalPath, assets.resolve(root + "test.css")?.second?.canonicalPath)
        val lastConsole = AtomicReference("")
        val seenRequests = java.util.Collections.synchronizedList(mutableListOf<String>())
        lateinit var web: WebView
        try {
            ui.setContent {
                AndroidView(
                    modifier = Modifier.fillMaxSize().testTag("test-preview"),
                    factory = { context -> WebView(context).apply {
                        web = this
                        setupPreview(assets) { fail("Preview renderer exited") }
                        val delegateClient = webViewClient
                        webViewClient = object : android.webkit.WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView, request: android.webkit.WebResourceRequest): Boolean =
                                delegateClient.shouldOverrideUrlLoading(view, request)
                            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean =
                                delegateClient.onRenderProcessGone(view, detail)
                            override fun shouldInterceptRequest(view: WebView, request: android.webkit.WebResourceRequest): android.webkit.WebResourceResponse? {
                                val resp = delegateClient.shouldInterceptRequest(view, request)
                                seenRequests.add("${request.method} ${request.url} main=${request.isForMainFrame} -> ${resp?.statusCode ?: "null"}")
                                return resp
                            }
                        }
                        webChromeClient = object : android.webkit.WebChromeClient() {
                            override fun onConsoleMessage(message: android.webkit.ConsoleMessage): Boolean {
                                lastConsole.set(message.message().take(200))
                                return true
                            }
                        }
                        loadDataWithBaseURL("https://preview.modelstudio.invalid/", previewDocument(markup), "text/html", "UTF-8", null)
                    } },
                    onRelease = { it.destroy() },
                    update = {},
                )
            }
            try {
                ui.waitUntil(40000) { val c = pixel(web); Color.blue(c) > 130 && Color.red(c) < 60 }
            } catch (e: Throwable) {
                val rect = js(web, "JSON.stringify(document.querySelector('iframe')?.getBoundingClientRect())")
                throw AssertionError(
                    "Expected project CSS, saw #${pixel(web).toUInt().toString(16)}. console=${lastConsole.get()} rect=$rect reqs=${seenRequests.joinToString(" | ")}",
                    e,
                )
            }
            assertEquals("true", js(web, "document.querySelector('iframe').contentDocument === null"))
            ui.runOnIdle {
                assertTrue(web.settings.blockNetworkLoads)
                assertFalse(web.settings.allowFileAccess)
                assertFalse(web.settings.allowContentAccess)
            }
            ui.onNodeWithTag("test-preview").performTouchInput { click(center) }
            ui.waitUntil(15000) { val c = pixel(web); Color.green(c) > 165 && Color.red(c) < 60 }
        } finally {
            page.delete()
            style.delete()
            dir.delete()
        }
    }

    @Test fun desktopViewportDrawsAndForwardsTouchToItsOwnHtml() {
        val page = previewDocument(
            """<style>body { background:#124599; height:100vh; margin:0 }
            @media(max-width:1100px) { body { background:#ff0000 } }</style>
            <body onclick="this.style.background='#11bb33'"></body>""",
        )
        val failed = java.util.concurrent.atomic.AtomicBoolean(false)
        ui.setContent {
            androidx.compose.foundation.layout.Box(
                Modifier.fillMaxSize(),
                contentAlignment = androidx.compose.ui.Alignment.Center,
            ) {
                DisplayPreview(PreviewSize.DESKTOP, page, PreviewAssets("", "")) { failed.set(true) }
            }
        }
        val root = ui.runOnIdle { ui.activity.window.decorView }
        ui.waitUntil(40000) {
            assertFalse("Virtual display or browser creation failed", failed.get())
            val c = pixel(root)
            Color.blue(c) > 130 && Color.red(c) < 60
        }
        ui.onNodeWithTag("preview-display").performTouchInput { click(center) }
        ui.waitUntil(15000) { val c = pixel(root); Color.green(c) > 165 && Color.red(c) < 60 }
    }

    @Test fun nativeImeCommitsTurkishTextExactlyOnce() {
        val session = PtySession(scope) {
            val binary = File(ui.activity.applicationInfo.nativeLibraryDir, "libstudio_pty.so")
            val script = File(ui.activity.cacheDir, "input-echo.sh").apply { writeText("read -r line\necho result=${ '$' }line\n") }
            ProcessBuilder(binary.path, script.path).redirectErrorStream(true).start()
        }
        try {
            lateinit var term: NativeTerminalView
            ui.setContent {
                AndroidView({ NativeTerminalView(it, session).also { view -> term = view } }, Modifier.fillMaxSize())
            }
            ui.runOnIdle {
                val connection = term.onCreateInputConnection(EditorInfo())
                connection.setComposingText("ça", 1)
                connection.setComposingText("çağrı", 1)
                connection.commitText("çağrıÖİ", 1)
                connection.finishComposingText()
                connection.performEditorAction(EditorInfo.IME_ACTION_DONE)
            }
            ui.waitUntil(25000) { session.terminal.snapshot().text().contains("[exit ") }
            val output = session.terminal.snapshot().text()
            assertTrue(output, output.contains("[exit 0]"))
            assertEquals(output, 1, output.lines().count { it == "result=çağrıÖİ" })
        } finally { ui.runOnIdle { session.close() } }
    }

    @Test fun diagonalDownwardScrollNeverOpensDrawerButMenuDoes() {
        val graph = StudioContainer(ui.activity.application, scope)
        try {
            val vm = ui.runOnIdle { graph.createViewModel() }
            ui.setContent {
                MaterialTheme {
                    // Exercise the collapsible layout even on landscape tablets with a permanent library.
                    androidx.compose.foundation.layout.Box(Modifier.widthIn(max = 670.dp)) { StudioApp(vm) }
                }
            }
            val menu = ui.onNodeWithTag("drawer-menu")
            menu.assertIsDisplayed()
            ui.onRoot().performTouchInput {
                swipe(Offset(2f, height * .20f), Offset(width * .85f, height * .82f), 410)
            }
            ui.waitForIdle()
            ui.onNodeWithTag("workspace-drawer").assertIsNotDisplayed()
            menu.performClick()
            ui.waitForIdle()
            ui.onNodeWithTag("workspace-drawer").assertIsDisplayed()
        } finally { graph.controlServer.stop() }
    }

    @Test fun offlineMathProducesKatexLayout() {
        ui.setContent { LocalMath("\\frac{1}{2}", androidx.compose.ui.graphics.Color.Black) }
        fun find(v: android.view.View): WebView? {
            if (v is WebView) return v
            if (v is android.view.ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i))?.let { return it }
            return null
        }
        val web = ui.runOnIdle { requireNotNull(find(ui.activity.window.decorView)) }
        ui.waitUntil(40000) { js(web, "document.querySelectorAll('.katex-html').length") == "1" }
    }

    @Test fun studioPtyExecutesArbitraryArgvInsideRealTty() {
        val binary = File(ui.activity.applicationInfo.nativeLibraryDir, "libstudio_pty.so")
        assertTrue("libstudio_pty.so missing", binary.canExecute())
        val proc = ProcessBuilder(
            binary.path,
            "/system/bin/sh",
            "-c",
            "test -t 0 && test -t 1 && echo PTY_ARGV_OK",
        ).redirectErrorStream(true).start()
        try {
            assertTrue(proc.waitFor(8, TimeUnit.SECONDS))
            val out = proc.inputStream.bufferedReader().readText()
            assertEquals(out, 0, proc.exitValue())
            assertTrue(out, out.contains("PTY_ARGV_OK"))
        } finally {
            proc.destroyForcibly()
        }
    }

    @Test fun speechServicesDiscoveryIsSafeOnDevice() {
        val preferred = com.modelstudio.mobile.ui.chat.findPreferredRecognitionService(ui.activity)
        // Must never select a trampoline package like MacroDroid
        if (preferred != null) {
            assertFalse(preferred.packageName.contains("macrodroid", ignoreCase = true))
        }
        val latch = CountDownLatch(1)
        var statusCode = -1
        lateinit var tts: android.speech.tts.TextToSpeech
        ui.runOnUiThread {
            tts = android.speech.tts.TextToSpeech(ui.activity.applicationContext) { code ->
                statusCode = code
                latch.countDown()
            }
        }
        try {
            assertTrue("TTS initialization timed out", latch.await(10, TimeUnit.SECONDS))
            // TTS engines may report SUCCESS even when specific languages are missing; verify engines list is queryable.
            val engines = runCatching { tts.engines.orEmpty() }.getOrDefault(emptyList())
            assertTrue("Expected statusCode SUCCESS or non-empty engines list (status=$statusCode)", statusCode == android.speech.tts.TextToSpeech.SUCCESS || engines.isNotEmpty())
        } finally {
            ui.runOnUiThread { runCatching { tts.shutdown() } }
        }
    }
}
