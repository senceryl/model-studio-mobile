package com.modelstudio.mobile

import com.modelstudio.mobile.runtime.LspWire
import com.modelstudio.mobile.runtime.fileUriToPath
import com.modelstudio.mobile.runtime.hints
import com.modelstudio.mobile.ui.workspace.TextMateRegistry
import com.modelstudio.mobile.viewmodel.GitController
import com.modelstudio.mobile.viewmodel.SlashCommandRouter
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException

class EditorAndGitExpandedTest {
    @Test
    fun textMateRegistryMapsCommonLanguages() {
        assertEquals("source.kotlin", TextMateRegistry.scopeForFile("MainActivity.kt"))
        assertEquals("source.kotlin", TextMateRegistry.scopeForFile("build.gradle.kts"))
        assertEquals("source.ts", TextMateRegistry.scopeForFile("App.tsx"))
        assertEquals("source.ts", TextMateRegistry.scopeForFile("index.mjs"))
        assertEquals("source.python", TextMateRegistry.scopeForFile("train.py"))
        assertEquals("source.json", TextMateRegistry.scopeForFile("package.json"))
        assertEquals("source.yaml", TextMateRegistry.scopeForFile("ci.yml"))
        assertEquals("source.shell", TextMateRegistry.scopeForFile("build.sh"))
        assertEquals("text.html.markdown", TextMateRegistry.scopeForFile("README.md"))
        assertEquals("source.cpp", TextMateRegistry.scopeForFile("studio_pty.c"))
        assertEquals("source.rust", TextMateRegistry.scopeForFile("lib.rs"))
        assertEquals("source.go", TextMateRegistry.scopeForFile("main.go"))
        assertEquals("text.xml", TextMateRegistry.scopeForFile("AndroidManifest.xml"))
        assertEquals("source.css", TextMateRegistry.scopeForFile("styles.css"))
        assertNull(TextMateRegistry.scopeForFile("unknown.bin"))
    }

    @Test
    fun textMateThemeSelectionMatchesColorScheme() {
        assertEquals("tokyo-night", TextMateRegistry.themeIdForScheme("tokyo_night", true))
        assertEquals("dracula", TextMateRegistry.themeIdForScheme("dracula", true))
        assertEquals("studio-light", TextMateRegistry.themeIdForScheme("light", false))
        assertEquals("studio-dark", TextMateRegistry.themeIdForScheme("dark", true))
        assertEquals("studio-light", TextMateRegistry.themeIdForScheme("system", false))
        assertEquals("studio-dark", TextMateRegistry.themeIdForScheme("system", true))
    }

    @Test
    fun lspHintsExtractCrossFileDefinitionPathAndDiagnosticSeverity() {
        val defJson = Json.parseToJsonElement(
            """[{"uri":"file:///workspace/src/Helper.kt","range":{"start":{"line":41,"character":4}}}]"""
        )
        val defs = hints("definition", defJson, "file:///workspace/src/Main.kt")
        assertEquals(1, defs.size)
        assertNull(defs[0].line)
        assertEquals(41, defs[0].targetLine)
        assertNotNull(defs[0].targetPath)
        assertTrue(defs[0].targetPath.orEmpty().endsWith("Helper.kt"))

        val diagJson = Json.parseToJsonElement(
            """[{"severity":1,"message":"Unresolved ref","range":{"start":{"line":9,"character":0}}},{"severity":2,"message":"Unused var","range":{"start":{"line":12,"character":0}}}]"""
        )
        val diags = hints("diagnostics", diagJson, "file:///workspace/src/Main.kt")
        assertEquals(2, diags.size)
        assertTrue(diags[0].label.startsWith("[E] 10"))
        assertTrue(diags[1].label.startsWith("[W] 13"))
        assertEquals(1, diags[0].severity)
        assertEquals(2, diags[1].severity)
    }

    @Test(expected = IOException::class)
    fun lspWireRejectsNonObjectJsonPayloadGracefully() {
        val payload = "[1,2,3]"
        val framed = "Content-Length: ${payload.length}\r\n\r\n$payload".toByteArray()
        LspWire.read(ByteArrayInputStream(framed))
    }

    @Test
    fun fileUriToPathHandlesValidAndNonFileUris() {
        assertNotNull(fileUriToPath("file:///tmp/demo.kt"))
        assertNull(fileUriToPath("https://example.com/a.kt"))
    }

    @Test
    fun gitBranchNameValidatorBlocksInjectionAndBadRefs() {
        assertTrue(GitController.isValidBranchName("main"))
        assertTrue(GitController.isValidBranchName("feature/multi-tab-editor"))
        assertTrue(GitController.isValidBranchName("release-7.0.0"))
        assertFalse(GitController.isValidBranchName(""))
        assertFalse(GitController.isValidBranchName("--force"))
        assertFalse(GitController.isValidBranchName("a..b"))
        assertFalse(GitController.isValidBranchName("foo@{1}"))
        assertFalse(GitController.isValidBranchName("branch.lock"))
        assertFalse(GitController.isValidBranchName("main; rm -rf /"))
    }

    @Test
    fun slashRouterBrowserTargetDetectionWorks() {
        assertTrue(SlashCommandRouter.looksLikeBrowserTarget("5173"))
        assertTrue(SlashCommandRouter.looksLikeBrowserTarget("http://127.0.0.1:3000"))
        assertTrue(SlashCommandRouter.looksLikeBrowserTarget("https://example.com/docs"))
        assertTrue(SlashCommandRouter.looksLikeBrowserTarget("localhost:8080"))
        assertFalse(SlashCommandRouter.looksLikeBrowserTarget("open the login page and test form"))
        assertFalse(SlashCommandRouter.looksLikeBrowserTarget("99999"))
    }
}
