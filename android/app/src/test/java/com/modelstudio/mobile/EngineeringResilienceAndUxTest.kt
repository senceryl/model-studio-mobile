package com.modelstudio.mobile

import com.modelstudio.mobile.data.ActiveProvider
import com.modelstudio.mobile.data.ModelQuotaItem
import com.modelstudio.mobile.data.ProviderModelGroup
import com.modelstudio.mobile.data.ProviderModelVariant
import com.modelstudio.mobile.data.requestsContinuation
import com.modelstudio.mobile.runtime.EmbeddedControlServer
import com.modelstudio.mobile.studio.Agent
import com.modelstudio.mobile.studio.LiveModelParsers
import com.modelstudio.mobile.studio.ProviderStreamEvent
import com.modelstudio.mobile.studio.TeamCliFeed
import com.modelstudio.mobile.studio.UnifiedProviderParser
import com.modelstudio.mobile.studio.clean
import com.modelstudio.mobile.studio.readCliRecordsResilient
import com.modelstudio.mobile.ui.chat.detectSpeechLocale
import com.modelstudio.mobile.ui.chat.normalizeForSpeech
import com.modelstudio.mobile.ui.chat.speechLocaleTag
import com.modelstudio.mobile.ui.models.filterGroupedModels
import com.modelstudio.mobile.ui.preview.ORIGIN
import com.modelstudio.mobile.ui.preview.previewDocument
import com.modelstudio.mobile.viewmodel.isStaleCliSessionError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.StringReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList

class EngineeringResilienceAndUxTest {
    @Test
    fun embeddedControlServerHandlesHighConcurrencyWithoutStarvingOpenUrl() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val opened = CopyOnWriteArrayList<String>()
        val server = EmbeddedControlServer(scope, onOpenUrl = { opened += it })
        val loopback = InetAddress.getByName("127.0.0.1")
        val proxyAuth = "Basic " + Base64.getEncoder().encodeToString("agy:${server.token}".toByteArray())
        val sockets = mutableListOf<Socket>()
        val peers = mutableListOf<Socket>()
        server.start()
        try {
            ServerSocket(0, 64, loopback).use { listener ->
                listener.soTimeout = 5000
                // Open 24 concurrent CONNECT tunnels (exceeding the legacy 16-connection cap).
                repeat(24) {
                    val client = Socket(loopback, server.port).apply { soTimeout = 4000 }
                    sockets += client
                    val req = "CONNECT 127.0.0.1:${listener.localPort} HTTP/1.1\r\nProxy-Authorization: $proxyAuth\r\n\r\n"
                    client.getOutputStream().write(req.toByteArray())
                    client.getOutputStream().flush()
                    peers += listener.accept().apply { soTimeout = 4000 }
                    val statusLine = client.getInputStream().bufferedReader().readLine().orEmpty()
                    assertTrue("Tunnel #$it failed: $statusLine", statusLine.contains("200"))
                }

                // Control endpoint /open-url must still succeed immediately while all 24 tunnels stay open.
                val targetUrl = "https://accounts.google.com/o/oauth2/v2/auth?client_id=test"
                val bytes = targetUrl.toByteArray(Charsets.UTF_8)
                Socket(loopback, server.port).use { ctl ->
                    ctl.soTimeout = 4000
                    val req = "POST /open-url HTTP/1.1\r\n" +
                        "X-Agy-Token: ${server.token}\r\n" +
                        "Content-Length: ${bytes.size}\r\n\r\n$targetUrl"
                    ctl.getOutputStream().write(req.toByteArray(Charsets.UTF_8))
                    ctl.getOutputStream().flush()
                    val status = ctl.getInputStream().bufferedReader().readLine().orEmpty()
                    assertTrue("Expected 200 OK under tunnel load, got: $status", status.contains("200"))
                }
                assertEquals(listOf(targetUrl), opened.toList())
            }
        } finally {
            sockets.forEach { runCatching { it.close() } }
            peers.forEach { runCatching { it.close() } }
            server.stop()
            scope.cancel()
        }
    }

    @Test
    fun authUrlAndDeviceCodeExtractionHandlesOsc8BoxFramesAndMultipleCodeFormats() {
        val mixedTerminal = buildString {
            appendLine("\u001b]8;;https://docs.anthropic.com/welcome\u0007Docs\u001b]8;;\u0007")
            appendLine("│ Open this URL in your browser: │")
            appendLine("│ https://claude.ai/oauth/authorize?code=true&client_id=abc │")
            appendLine("│ &state=xyz12345&redirect_uri=http://localhost:54321 │")
        }
        val url = LiveModelParsers.extractAuthUrlFromTerminal(mixedTerminal)
        assertEquals(
            "https://claude.ai/oauth/authorize?code=true&client_id=abc&state=xyz12345&redirect_uri=http://localhost:54321",
            url,
        )

        val codexMultiline = "Enter this one-time code:\n\n  ABCD-1234\n"
        assertEquals("ABCD-1234", LiveModelParsers.extractDeviceCodeFromTerminal(codexMultiline))

        val boxedCode = "│  WXYZ-98765  │\n"
        assertEquals("WXYZ-98765", LiveModelParsers.extractDeviceCodeFromTerminal(boxedCode))

        val fiveByFive = "  AB12C-DE34F  \n"
        assertEquals("AB12C-DE34F", LiveModelParsers.extractDeviceCodeFromTerminal(fiveByFive))
    }

    @Test
    fun filterGroupedModelsSearchesCleanlyAcrossGroupedFamilies() {
        val agyGroup = ProviderModelGroup(
            provider = ActiveProvider.AGY,
            baseName = "Gemini 3.1 Pro",
            family = "Gemini",
            variants = listOf(
                ProviderModelVariant(ActiveProvider.AGY, "gemini-3.1-pro-low", "low", "Low", ModelQuotaItem("gemini-3.1-pro-low", "Gemini 3.1 Pro (Low)")),
                ProviderModelVariant(ActiveProvider.AGY, "gemini-3.1-pro-high", "high", "High", ModelQuotaItem("gemini-3.1-pro-high", "Gemini 3.1 Pro (High)")),
            ),
            primaryVariant = ProviderModelVariant(ActiveProvider.AGY, "gemini-3.1-pro-high", "high", "High", ModelQuotaItem("gemini-3.1-pro-high", "Gemini 3.1 Pro (High)")),
        )
        val codexGroup = ProviderModelGroup(
            provider = ActiveProvider.CODEX,
            baseName = "GPT-5.4",
            family = "GPT-5",
            variants = listOf(
                ProviderModelVariant(ActiveProvider.CODEX, "gpt-5.4", "xhigh", "XHigh", ModelQuotaItem("gpt-5.4", "GPT-5.4")),
            ),
            primaryVariant = ProviderModelVariant(ActiveProvider.CODEX, "gpt-5.4", "xhigh", "XHigh", ModelQuotaItem("gpt-5.4", "GPT-5.4")),
        )

        val byTier = filterGroupedModels(listOf(agyGroup, codexGroup), "xhigh")
        assertEquals(setOf(ActiveProvider.CODEX), byTier.keys)
        assertEquals("GPT-5.4", byTier.getValue(ActiveProvider.CODEX).single().baseName)

        val byProviderAndModel = filterGroupedModels(listOf(agyGroup, codexGroup), "antigravity gemini")
        assertEquals(setOf(ActiveProvider.AGY), byProviderAndModel.keys)
        assertEquals(2, byProviderAndModel.getValue(ActiveProvider.AGY).single().variants.size)
    }

    @Test
    fun resilientCliReaderSkipsOversizedLineWithoutAbortingStream() {
        val huge = "x".repeat(12000)
        val payload = "{\"type\":\"turn.started\"}\n$huge\n{\"type\":\"turn.completed\"}\n"
        val emitted = mutableListOf<String>()
        var oversizedCount = 0
        StringReader(payload).readCliRecordsResilient(limit = 4096, onOversized = { oversizedCount++ }) {
            emitted.add(it)
        }
        assertEquals(1, oversizedCount)
        assertEquals(listOf("{\"type\":\"turn.started\"}", "{\"type\":\"turn.completed\"}"), emitted)
    }

    @Test
    fun transientReconnectErrorRecoversCleanlyUponTurnCompletion() {
        val reconnectEvents = UnifiedProviderParser.parseCodexStreamLine("""{"type":"error","message":"Reconnecting... 1/5"}""")
        assertTrue(reconnectEvents.single() is ProviderStreamEvent.StatusText)

        val feed = TeamCliFeed(Agent.CODEX, "worker") { _, _ -> }
        feed.accept("""{"type":"turn.started"}""")
        feed.accept("""{"type":"error","message":"temporary transport error"}""")
        feed.accept("""{"type":"turn.completed"}""")
        assertTrue(feed.isCompleted())
        feed.checkFinished()
    }

    @Test
    fun continuationRecognizerSupportsAllLanguagesAndExtendedInstructions() {
        listOf(
            "Kaldığın yerden devam et, testleri de tamamla",
            "Devam et ve derlemeyi bitir",
            "Continue and finish the remaining files",
            "Please resume from where you left off",
            "Bitte weitermachen",
            "Continuar con los cambios",
            "继续完成剩下的部分",
        ).forEach { phrase ->
            assertTrue("Expected continuation match: $phrase", phrase.requestsContinuation())
        }
        listOf(
            "devam etme",
            "don't continue",
            "neden devam et dedin?",
            "kaldığın yerden sil",
            "tamam",
        ).forEach { phrase ->
            assertFalse("Unexpected continuation match: $phrase", phrase.requestsContinuation())
        }
    }

    @Test
    fun secretRedactorPreservesNormalCodeWhileMaskingRealSecrets() {
        val safeCode = """
            val key = item.id
            val password = ""
            const token = true
            val apiKey = config.key
        """.trimIndent()
        assertEquals(safeCode, clean(safeCode))

        assertFalse(clean("Authorization: Bearer secret_token_12345").contains("secret_token_12345"))
        assertFalse(clean("password=dynamic_secret").contains("dynamic_secret"))
        assertFalse(clean("""api_key="my_super_secret_value_99"""").contains("my_super_secret_value_99"))
        assertFalse(clean("sk-proj-" + "1234567890abcdef").contains("1234567890abcdef"))
        assertFalse(clean("https://alice:hunter2@git.example.com/repo").contains("hunter2"))
    }

    @Test
    fun staleCliSessionErrorDetectsExpiredThreadsOnly() {
        assertTrue(isStaleCliSessionError("Error: session abc-123 not found"))
        assertTrue(isStaleCliSessionError("Could not resume thread: rollout file is corrupt or missing"))
        assertTrue(isStaleCliSessionError("No conversation found with session ID xyz"))
        assertFalse(isStaleCliSessionError("HTTP 429 rate limit exceeded"))
        assertFalse(isStaleCliSessionError("Connection reset by peer"))
    }

    @Test
    fun speechNormalizationLocaleDetectionAndPreviewHeadInjectionWorkCleanly() {
        val md = "## Başlık\n**Merhaba** [Model Studio](https://example.invalid) `kod`\n```kt\nval x = 1\n```\nSon cümle."
        val spoken = normalizeForSpeech(md)
        assertTrue(spoken.contains("Başlık"))
        assertTrue(spoken.contains("Merhaba"))
        assertTrue(spoken.contains("Model Studio"))
        assertFalse(spoken.contains("**"))
        assertFalse(spoken.contains("https://"))
        assertFalse(spoken.contains("val x = 1"))

        assertEquals("tr", detectSpeechLocale("Merhaba dünya, çağrı", "en").language)
        assertEquals("zh", detectSpeechLocale("你好世界", "en").language)
        assertEquals("tr-TR", speechLocaleTag("tr"))
        assertEquals("en-US", speechLocaleTag("en"))
        assertEquals("de-DE", speechLocaleTag("de"))
        assertEquals("es-ES", speechLocaleTag("es"))
        assertEquals("zh-CN", speechLocaleTag("zh"))

        val html = "<!DOCTYPE html><html><head><link rel=\"stylesheet\" href=\"previewcheck.css\"></head><body>Hi</body></html>"
        val doc = previewDocument(html)
        assertTrue(doc.contains("sandbox=\"allow-scripts\""))
        assertFalse(doc.contains("allow-same-origin"))
        assertTrue(doc.contains("connect-src 'none'"))
        assertTrue(doc.contains("&lt;head&gt;&lt;base href=&quot;$ORIGIN/&quot;&gt;&lt;link"))
    }
}
