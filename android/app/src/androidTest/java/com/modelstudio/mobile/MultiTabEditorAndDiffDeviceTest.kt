package com.modelstudio.mobile

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.modelstudio.mobile.data.FilePreviewResponse
import com.modelstudio.mobile.ui.theme.StudioTheme
import com.modelstudio.mobile.ui.workspace.EditorTabBar
import com.modelstudio.mobile.ui.workspace.StudioEditor
import com.modelstudio.mobile.viewmodel.EditorDrafts
import com.modelstudio.mobile.viewmodel.EditorTabItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class MultiTabEditorAndDiffDeviceTest {
    @get:Rule
    val ui = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun editorTabBarSwitchesTabsAndClosesRequestedTab() {
        val drafts = EditorDrafts()
        val tabs = listOf(
            EditorTabItem("/ws/A.kt", "A.kt"),
            EditorTabItem("/ws/B.kt", "B.kt"),
            EditorTabItem("/ws/C.kt", "C.kt"),
        )
        var selected = "/ws/A.kt"
        var closed = ""
        var closedOthers = false

        ui.setContent {
            StudioTheme("dark") {
                EditorTabBar(
                    tabs = tabs,
                    activePath = "/ws/A.kt",
                    drafts = drafts,
                    onSelect = { selected = it },
                    onClose = { closed = it },
                    onCloseOthers = { closedOthers = true },
                )
            }
        }
        ui.onNodeWithTag("editor-tab-A.kt")
            .assertIsSelected()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
        ui.onNodeWithTag("editor-tab-B.kt").performClick()
        ui.onNodeWithTag("editor-tab-close-C.kt").performClick()
        ui.onNodeWithTag("editor-close-other-tabs").performClick()
        ui.runOnIdle {
            assertEquals("/ws/B.kt", selected)
            assertEquals("/ws/C.kt", closed)
            assertTrue(closedOthers)
        }
    }

    @Test
    fun studioEditorZoomControlsAdjustFontSize() {
        val drafts = EditorDrafts()
        val file = FilePreviewResponse("/ws/App.kt", "App.kt", 12, false, "fun main(){}")
        val fontSize = androidx.compose.runtime.mutableFloatStateOf(14f)
        ui.setContent {
            StudioTheme("tokyo_night") {
                StudioEditor(
                    file = file,
                    drafts = drafts,
                    proposal = null,
                    close = {},
                    save = { _, _ -> },
                    mention = {},
                    fontSizeSp = fontSize.floatValue,
                    onFontSizeChange = { fontSize.floatValue = it },
                )
            }
        }
        ui.onNodeWithTag("editor-zoom-in").performClick()
        ui.runOnIdle { assertEquals(15f, fontSize.floatValue) }
        ui.onNodeWithTag("editor-zoom-out").performClick()
        ui.runOnIdle { assertEquals(14f, fontSize.floatValue) }
    }

    @Test
    fun studioEditorOpensFindBarOnSearchToggle() {
        val drafts = EditorDrafts()
        val file = FilePreviewResponse("/ws/App.py", "App.py", 12, false, "print('hi')")
        ui.setContent {
            StudioTheme("light") {
                StudioEditor(file = file, drafts = drafts, proposal = null, close = {}, save = { _, _ -> }, mention = {})
            }
        }
        ui.onNodeWithTag("editor-search").performClick()
        ui.onNodeWithTag("editor-find-input").assertExists()
    }

    @Test
    fun studioEditorRendersMultiTabBarWhenMultipleFilesOpen() {
        val drafts = EditorDrafts()
        val file = FilePreviewResponse("/ws/Main.kt", "Main.kt", 10, false, "val x = 1")
        ui.setContent {
            StudioTheme("dracula") {
                StudioEditor(
                    file = file,
                    drafts = drafts,
                    proposal = null,
                    close = {},
                    save = { _, _ -> },
                    mention = {},
                    openTabs = listOf(
                        EditorTabItem("/ws/Main.kt", "Main.kt"),
                        EditorTabItem("/ws/Second.kt", "Second.kt"),
                    ),
                )
            }
        }
        ui.onNodeWithTag("editor-tab-bar").assertExists()
        ui.onNodeWithTag("editor-tab-Second.kt").assertExists()
    }

    @Test
    fun studioEditorMentionsCurrentFileInChat() {
        val drafts = EditorDrafts()
        val file = FilePreviewResponse("/ws/Demo.ts", "Demo.ts", 10, false, "export {}")
        var mentioned = ""
        ui.setContent {
            StudioTheme("dark") {
                StudioEditor(
                    file = file,
                    drafts = drafts,
                    proposal = null,
                    close = {},
                    save = { _, _ -> },
                    mention = { mentioned = it },
                )
            }
        }
        ui.onNodeWithTag("editor-mention").performClick()
        ui.runOnIdle { assertEquals("/ws/Demo.ts", mentioned) }
    }
}
