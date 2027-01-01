package com.modelstudio.mobile

import com.modelstudio.mobile.runtime.*
import com.modelstudio.mobile.viewmodel.IdeUiState
import com.modelstudio.mobile.viewmodel.acpFailure
import com.modelstudio.mobile.data.ActiveProvider
import com.modelstudio.mobile.ui.preview.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PreviewAndAcpTest {
    @get:Rule val folder = TemporaryFolder()
    private val root = "https://preview.modelstudio.invalid/"

    @Test fun previewIsExplicitAndSandboxed() {
        for (tag in listOf("HTML", "htm", "html5", "svg", "text/html")) assertTrue(previewable(tag, ""))
        assertTrue(previewable("", "<!DOCTYPE html>"))
        assertFalse(previewable("kt", "<html>"))
        assertFalse(previewable("javascript", "alert(1)"))
        val doc = previewDocument("</iframe><script src=\"https://bad.invalid/\"></script>&lt;")
        assertTrue(doc.contains("sandbox=\"allow-scripts\""))
        assertFalse(doc.contains("allow-same-origin"))
        assertFalse(doc.contains("<script"))
        assertTrue(doc.contains("connect-src 'none'"))
        assertTrue(doc.contains("&amp;lt;"))
    }

    @Test fun chatCannotReadLocalFilesAndEditorChecksPathsAndExtensions() {
        val dir = folder.newFolder("project").canonicalFile
        val file = File(dir, "index.html").apply { writeText("Hello") }
        val assets = PreviewAssets(file.path, dir.path)
        File(dir, "main.js").writeText("x")
        File(dir, ".hidden.js").writeText("secret")
        File(dir, "credentials.json").writeText("private")
        File(dir.parent, "outer.js").writeText("x")
        assertEquals("text/javascript", assets.resolve(root + "main.js?v=2")?.first)
        assertNull(PreviewAssets("", "").resolve(root + "main.js"))
        listOf("%2E%2E/outer.js", "../outer.js", ".hidden.js", "credentials.json", "index.html",
            "main.js%00", "/main.js", "a%5cmain.js").forEach { assertNull(it, assets.resolve(root + it)) }
        assertNull(assets.resolve("https://evil.invalid/main.js"))
        assertNull(assets.resolve("file:///" + file.path))
        assertNull(assets.resolve("https://evil@preview.modelstudio.invalid/main.js"))
    }

    @Test fun expiredAcpSessionAsksForGoogleOnlyWhenAntigravityIsVisible() {
        val signed = IdeUiState(activeProvider = ActiveProvider.AGY, authenticated = true,
            pendingAuthUrl = "https://old.invalid", draftText = "unsent")
        val expired = AcpFailure(-32000, "Authentication required")
        val next = signed.acpFailure(expired, "fallback")
        assertTrue(expired.needsSignIn())
        assertFalse(next.authenticated)
        assertNull(next.pendingAuthUrl)
        assertTrue(next.showGoogleLoginDialog)
        assertEquals("unsent", next.draftText)
        val codex = signed.copy(activeProvider = ActiveProvider.CODEX, showGoogleLoginDialog = false)
        val background = codex.acpFailure(expired, "fallback")
        assertFalse(background.showGoogleLoginDialog)
        assertEquals(codex.errorMessage, background.errorMessage)
        val other = signed.acpFailure(AcpFailure(-32601, "Unsupported method"), "fallback")
        assertEquals(signed.copy(errorMessage = "fallback"), other)
    }

    @Test fun acpNeverGuessesAnApiKeyLogin() {
        fun auth(vararg ids: String) = googleMethod(buildJsonObject {
            putJsonArray("authMethods") { ids.forEach { add(buildJsonObject { put("id", it) }) } }
        })
        assertEquals("oauth-personal", auth("gemini-api-key", "oauth-personal"))
        assertEquals("google-oauth", auth("google-oauth"))
        assertNull(auth("gemini-api-key", "agent-platform"))
        assertEquals("oauth-personal", googleMethod(JsonObject(emptyMap())))
    }
}
