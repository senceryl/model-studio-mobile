package com.modelstudio.mobile

import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.modelstudio.mobile.data.*
import com.modelstudio.mobile.ui.theme.StudioFrame
import com.modelstudio.mobile.ui.workspace.StudioEditor
import com.modelstudio.mobile.viewmodel.*
import io.github.rosemoe.sora.widget.CodeEditor
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class StudioInteractionTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val file = FilePreviewResponse("/demo/Test.java", "Test.java", 3, false, "abc")

    private fun findEditor(view: View): CodeEditor? {
        if (view is CodeEditor) return view
        if (view is ViewGroup) for (i in 0 until view.childCount)
            findEditor(view.getChildAt(i))?.let { return it }
        return null
    }

    @Test fun soraDraftSurvivesViewRecreationAndFailedSave() {
        val drafts = EditorDrafts()
        val restoration = StateRestorationTester(ui)
        var closed = false
        restoration.setContent {
            MaterialTheme {
                StudioEditor(file, drafts, null, { closed = true }, { draft, _ ->
                    draft.begin()
                    draft.finish(null, "disk conflict")
                }, {})
            }
        }
        ui.onNodeWithTag("editor-edit").performClick()
        ui.runOnIdle { requireNotNull(findEditor(ui.activity.window.decorView)).setText("edited") }
        ui.onNodeWithTag("editor-save").performClick()
        ui.onNodeWithText("disk conflict").assertExists()
        restoration.emulateSavedInstanceStateRestore()
        ui.runOnIdle {
            assertEquals("edited", findEditor(ui.activity.window.decorView)?.text.toString())
            ui.activity.onBackPressedDispatcher.onBackPressed()
        }
        ui.onNodeWithText(uiText("Düzenlemeye dön")).performClick()
        ui.onNodeWithTag("editor-back").performClick()
        ui.onNodeWithText(uiText("Taslağı sil")).performClick()
        ui.runOnIdle {
            assertTrue(closed)
            assertNull(drafts.find(file.path))
        }
    }

    @Test fun truncatedPreviewIsReadOnly() {
        val drafts = EditorDrafts()
        ui.setContent { StudioEditor(file.copy(truncated = true), drafts, null, {}, { _, _ -> }, {}) }
        ui.onNodeWithTag("editor-edit").assertDoesNotExist()
        ui.runOnIdle { assertFalse(requireNotNull(findEditor(ui.activity.window.decorView)).isEditable) }
    }

    @Test fun narrowKeyboardHidesNavigationAndWideLibraryAnnouncesState() {
        var width by mutableIntStateOf(340)
        var ime by mutableStateOf(true)
        val state = IdeUiState(activeSessionId = "a", conversations = listOf(
            ConversationItem(id = "a", title = "Pinned demo", pinned = true)))
        ui.setContent {
            Box(Modifier.requiredWidth(width.dp)) {
                StudioFrame(state, {}, {}, {}, {}, ime) {}
            }
        }
        ui.onNodeWithText(IdeTab.CHAT.label).assertDoesNotExist()
        ui.runOnIdle { ime = false }
        ui.onNodeWithText(IdeTab.CHAT.label).assertIsSelected()
        ui.runOnIdle { width = 1050 }
        ui.onNodeWithText("Pinned demo").assertIsSelected()
        ui.onNodeWithContentDescription(uiText("Sabitlenmiş")).assertExists()
    }
}
