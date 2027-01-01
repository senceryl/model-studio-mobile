package com.modelstudio.mobile

import com.modelstudio.mobile.data.FilePreviewResponse
import com.modelstudio.mobile.runtime.*
import com.modelstudio.mobile.studio.teamDiff
import com.modelstudio.mobile.studio.ChatDrafts
import kotlinx.coroutines.test.StandardTestDispatcher
import com.modelstudio.mobile.ui.theme.*
import com.modelstudio.mobile.ui.workspace.splitPatch
import com.modelstudio.mobile.viewmodel.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class EditorRegressionTest {
    private val file = FilePreviewResponse("/one/a.kt", "a.kt", 3, false, "old")

    @Test fun encryptedRecoveryKeepsNewestEditAndClearsAfterSave() = runTest {
        val root = java.nio.file.Files.createTempDirectory("editor-recovery").toFile()
        try {
            val key = javax.crypto.spec.SecretKeySpec(ByteArray(32) { it.toByte() }, "AES")
            fun restart() = EditorRecovery(this, ChatDrafts(root, root) { key }, { fail() }, StandardTestDispatcher(testScheduler))
            val recovery = restart()
            recovery.update(file.path, "old", "obsolete")
            recovery.update(file.path, "old", "private draft")
            testScheduler.advanceUntilIdle()
            assertEquals(EditorSnapshot("old", "private draft"), restart().read(file.path))
            assertFalse(root.walk().filter { it.isFile }.any { "private draft" in it.readText() })
            recovery.update(file.path, "private draft", "private draft")
            testScheduler.advanceUntilIdle()
            assertNull(restart().read(file.path))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun partialPreviewCannotEnterEditor() {
        assertThrows(IllegalArgumentException::class.java) { EditorDrafts().start(file.copy(truncated = true)) }
    }

    @Test fun reopenRetainsDraftAndIsolatesMatchingNames() {
        val drafts = EditorDrafts()
        val a = drafts.start(file)
        a.text = "changed"
        val b = drafts.start(file.copy(path = "/two/a.kt"))
        assertSame(a, drafts.start(file.copy(content = "external")))
        assertEquals("old", b.text)
        assertTrue(drafts.dirtyUnder("/one"))
        assertFalse(drafts.dirtyUnder("/on"))
        assertFalse(drafts.dirtyUnder("/two"))
        drafts.discard(a)
        assertNull(drafts.find(file.path))
    }

    @Test fun saveNeverClobbersNewKeystrokesOrDuplicatesWrites() {
        val drafts = EditorDrafts()
        val draft = drafts.start(file)
        draft.text = "first"
        val writing = draft.begin()
        draft.text = "second"
        assertNull(draft.begin())
        drafts.discard(draft)
        assertSame(draft, drafts.find(file.path))
        draft.finish(writing)
        assertEquals("first", draft.baseline)
        assertEquals("second", draft.text)
        assertTrue(draft.dirty)
        draft.finish(draft.begin())
        assertFalse(draft.dirty)
    }

    @Test fun failedSaveKeepsOriginalAndAllowsRetry() {
        val draft = EditorDrafts().start(file)
        draft.text = "unsaved"
        draft.begin()
        draft.finish(null, "conflict")
        assertEquals("old", draft.baseline)
        assertEquals("conflict", draft.error)
        assertEquals("unsaved", draft.begin())
        assertNull(draft.error)
    }

    @Test fun splitPatchKeepsContextAndExtraLinesAcrossFiles() {
        val rows = splitPatch(listOf("--- a", "+++ b", "@@", "-1", "-2", "+x", " same", "+last", "diff --git c", "--- c"))
        assertTrue(rows[0].shared)
        assertEquals("-1", rows[3].left)
        assertEquals("+x", rows[3].right)
        assertNull(rows[4].right)
        assertEquals(rows[5].left, rows[5].right)
        assertEquals("+last", rows[6].right)
        assertTrue(rows.last().shared)
    }

    @Test fun noHiddenLineCap() {
        val rows = splitPatch(teamDiff("", (1..450).joinToString("\n", postfix = "\n")).lines())
        assertEquals(450, rows.count { it.right != null })
        assertTrue(rows.any { it.right == "+450" })
    }

    @Test fun adaptiveThresholdsAndKeyboard() {
        assertFalse(horizontalPreview(599.99f))
        assertTrue(horizontalPreview(600f))
        assertTrue(studioLayout(679.9f, true, true, false).bottom)
        assertFalse(studioLayout(679.9f, true, true, true).bottom)
        assertTrue(studioLayout(680f, true, true, true).rail)
        assertFalse(studioLayout(1049.99f, true, false, false).library)
        assertTrue(studioLayout(1050f, true, false, false).library)
        assertFalse(studioLayout(1050f, true, true, false).library)
        assertFalse(studioLayout(1050f, false, false, false).library)
    }

    @Test fun limitedProfileRequestsIsolation() {
        assertTrue(AccessPreset.LIMITED.config().getValue("enableTerminalSandbox").jsonPrimitive.boolean)
    }

    @Test fun streamIsIsolatedAfterStop() = runTest {
        val state = MutableStateFlow(IdeUiState())
        lateinit var pipe: TerminalPipe
        val tabs = TerminalTabs(this, state, "home", { true }) { _, _, _, channel ->
            pipe = channel
            pipe.preview("working")
            awaitCancellation()
        }
        tabs.runTerminalTabCommand("term-1", "job")
        testScheduler.runCurrent()
        assertEquals("working", state.value.terminalTabs.single().liveOutput)
        assertTrue(tabs.input("term-1", "hello"))
        tabs.stop("term-1")
        testScheduler.runCurrent()
        pipe.preview("stale")
        assertFalse(tabs.input("term-1", "late"))
        assertFalse(state.value.terminalTabs.single().isRunning)
        assertEquals("", state.value.terminalTabs.single().liveOutput)
        assertTrue(state.value.terminalTabs.single().logs.contains("working"))
    }

    @Test fun logsBoundCharactersAsWellAsEntries() {
        assertEquals(400, boundedLogs(List(800) { "a" }).size)
        val lines = boundedLogs(listOf("a".repeat(1_048_576), "last"))
        assertEquals(1_048_576, lines.sumOf { it.length })
        assertEquals("last", lines.last())
    }
}
