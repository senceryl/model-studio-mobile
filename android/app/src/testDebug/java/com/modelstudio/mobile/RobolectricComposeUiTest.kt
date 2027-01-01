package com.modelstudio.mobile

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import com.modelstudio.mobile.data.AgentDeskItem
import com.modelstudio.mobile.data.AgentDeskStatus
import com.modelstudio.mobile.data.ConversationItem
import com.modelstudio.mobile.data.FilePreviewResponse
import com.modelstudio.mobile.data.PermissionOption
import com.modelstudio.mobile.data.PermissionPromptRequest
import com.modelstudio.mobile.data.SlashCommandItem
import com.modelstudio.mobile.runtime.AutomationScheduler
import com.modelstudio.mobile.ui.chat.PermissionApprovalSheet
import com.modelstudio.mobile.ui.chat.SlashCommandPaletteSheet
import com.modelstudio.mobile.ui.home.OpenProjectTabsStrip
import com.modelstudio.mobile.ui.office.AgentOfficeScreen
import com.modelstudio.mobile.ui.office.InlineAgentOfficePanel
import com.modelstudio.mobile.ui.settings.AutomationsPreferences
import com.modelstudio.mobile.ui.settings.ConfigSwitchRow
import com.modelstudio.mobile.ui.settings.OptionSection
import com.modelstudio.mobile.ui.settings.PreferencesPage
import com.modelstudio.mobile.ui.settings.RemotePreferences
import com.modelstudio.mobile.ui.settings.SettingsHub
import com.modelstudio.mobile.ui.theme.StudioFrame
import com.modelstudio.mobile.ui.theme.StudioTheme
import com.modelstudio.mobile.ui.workspace.EditorTabBar
import com.modelstudio.mobile.viewmodel.EditorDrafts
import com.modelstudio.mobile.viewmodel.EditorTabItem
import com.modelstudio.mobile.viewmodel.IdeTab
import com.modelstudio.mobile.viewmodel.IdeUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RobolectricComposeUiTest {
    @get:Rule
    val ui = createComposeRule()

    @Test
    fun studioFrameAdaptsNavigationAndAnnouncesSemantics() {
        var width by mutableIntStateOf(360)
        var ime by mutableStateOf(true)
        var activeTab by mutableStateOf(IdeTab.CHAT)
        val state = IdeUiState(
            activeTab = IdeTab.CHAT,
            activeSessionId = "s1",
            activeWorkspace = "/demo/project",
            conversations = listOf(
                ConversationItem(id = "s1", title = "Pinned Session", workspacePath = "/demo/project", pinned = true)
            ),
        )
        ui.setContent {
            StudioTheme("tokyo_night") {
                Box(Modifier.requiredWidth(width.dp)) {
                    StudioFrame(state.copy(activeTab = activeTab), { activeTab = it }, {}, {}, {}, ime) {}
                }
            }
        }
        ui.onNodeWithTag("nav-tab-CHAT").assertDoesNotExist()
        ui.runOnIdle { ime = false }
        ui.onNodeWithTag("nav-tab-CHAT")
            .assertIsSelected()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
        ui.onNodeWithTag("nav-tab-SETTINGS").performClick()
        ui.runOnIdle { assertEquals(IdeTab.SETTINGS, activeTab) }

        ui.runOnIdle {
            activeTab = IdeTab.CHAT
            width = 1100
        }
        ui.onNodeWithTag("library-conv-s1").assertIsSelected()
        ui.onNodeWithContentDescription(uiText("Sabitlenmiş")).assertExists()
    }

    @Test
    fun editorTabBarDisplaysTabsDirtyStateAndCloseCallbacks() {
        val drafts = EditorDrafts()
        val f1 = FilePreviewResponse("/ws/Main.kt", "Main.kt", 10, false, "fun a(){}")
        val f2 = FilePreviewResponse("/ws/Util.kt", "Util.kt", 10, false, "fun b(){}")
        val f3 = FilePreviewResponse("/ws/Test.kt", "Test.kt", 10, false, "fun c(){}")
        val d1 = drafts.start(f1)
        d1.text = "fun a(){ println(1) }"
        var selectedPath = f1.path
        var closedPath = ""
        var closedOthers = false

        ui.setContent {
            StudioTheme("dracula") {
                EditorTabBar(
                    tabs = listOf(
                        EditorTabItem(f1.path, f1.name),
                        EditorTabItem(f2.path, f2.name),
                        EditorTabItem(f3.path, f3.name),
                    ),
                    activePath = f1.path,
                    drafts = drafts,
                    onSelect = { selectedPath = it },
                    onClose = { closedPath = it },
                    onCloseOthers = { closedOthers = true },
                )
            }
        }
        ui.onNodeWithTag("editor-tab-Main.kt")
            .assertIsSelected()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
        ui.onNodeWithTag("editor-tab-Util.kt").performClick()
        assertEquals(f2.path, selectedPath)
        ui.onNodeWithTag("editor-tab-close-Test.kt").performClick()
        assertEquals(f3.path, closedPath)
        ui.onNodeWithTag("editor-close-other-tabs").performClick()
        assertTrue(closedOthers)
    }

    @Test
    fun optionSectionAndConfigSwitchRowExposeAccessibleRoles() {
        var chosen by mutableStateOf("dark")
        var checked by mutableStateOf(false)
        ui.setContent {
            MaterialTheme {
                Column {
                    OptionSection(
                        title = "Theme",
                        options = listOf("dark", "light", "tokyo_night", "dracula"),
                        selected = chosen,
                        onSelect = { chosen = it },
                    )
                    ConfigSwitchRow(
                        title = "Biometric Gate",
                        subtitle = "Require fingerprint",
                        checked = checked,
                        onCheckedChange = { checked = it },
                    )
                }
            }
        }
        ui.onNodeWithTag("option-dark")
            .assertIsSelected()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
        ui.onNodeWithTag("option-dracula").performClick()
        assertEquals("dracula", chosen)
        ui.onNodeWithText("Biometric Gate").performClick()
        assertTrue(checked)
    }

    @Test
    fun settingsHubFiltersAndOpensAutomationsPage() {
        var openedPage: PreferencesPage? = null
        ui.setContent {
            StudioTheme("light") {
                SettingsHub(openEnvironment = false, consumeShortcut = {}) { page ->
                    openedPage = page
                    Text("Detail-${page.name}")
                }
            }
        }
        ui.onNodeWithTag("settings-search").performTextInput("Cron")
        ui.onNodeWithTag("settings-item-AUTOMATIONS").performClick()
        ui.runOnIdle { assertEquals(PreferencesPage.AUTOMATIONS, openedPage) }
    }

    @Test
    fun slashCommandPaletteFiltersCommandsAndDispatchesSelection() {
        val commands = listOf(
            SlashCommandItem("/schedule", "Ortam", "Cron otomasyonları", "open_automations", false),
            SlashCommandItem("/handoff", "Ortam", "Oturum devri", "open_handoff", false),
            SlashCommandItem("/checkpoint", "Kod & Web", "Git kontrol noktası", "git_checkpoint", false),
        )
        var picked: SlashCommandItem? = null
        ui.setContent {
            StudioTheme("dark") {
                SlashCommandPaletteSheet(commands = commands, onSelect = { picked = it })
            }
        }
        ui.onNodeWithTag("slash-search-input").performTextInput("handoff")
        ui.onAllNodesWithTag("slash-item-/handoff").assertCountEquals(1)
        ui.onNodeWithTag("slash-item-/handoff").performClick()
        assertEquals("/handoff", picked?.command)
    }

    @Test
    fun automationsPreferencesCreatesTogglesAndRunsCronTask() {
        val dir = Files.createTempDirectory("robo-auto").toFile()
        try {
            val key = javax.crypto.KeyGenerator.getInstance("AES").generateKey()
            val scheduler = AutomationScheduler(File(dir, "automations.json"), com.modelstudio.mobile.runtime.AesGcmMessageCipher { key })
            var ranTaskName = ""
            ui.setContent {
                StudioTheme("dark") {
                    AutomationsPreferences(
                        scheduler = scheduler,
                        activeWorkspace = "/ws/demo",
                        activeProviderId = "codex",
                        onUpsert = { scheduler.upsert(it) },
                        onToggle = { id, en -> scheduler.setEnabled(id, en) },
                        onDelete = { scheduler.delete(it) },
                        onRunNow = { ranTaskName = it.name },
                    )
                }
            }
            ui.onNodeWithTag("automation-add-btn").performClick()
            ui.onNodeWithTag("automation-name-input").performTextInput("Nightly Tests")
            ui.onNodeWithTag("automation-prompt-input").performTextInput("Run unit tests")
            ui.onNodeWithTag("automation-save-btn").performClick()
            ui.runOnIdle { assertEquals(1, scheduler.tasks.value.size) }
            ui.onNodeWithText(uiText("Şimdi Çalıştır")).performClick()
            ui.runOnIdle { assertEquals("Nightly Tests", ranTaskName) }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun permissionApprovalSheetApprovesAndCancels() {
        var chosen: String? = null
        val req = PermissionPromptRequest(
            requestId = "req-1",
            sessionId = "s-1",
            title = "Run gradle test",
            detail = "./gradlew test",
            options = listOf(PermissionOption("allow_once", "Allow once", "allow_once")),
        )
        ui.setContent {
            StudioTheme("dark") {
                PermissionApprovalSheet(request = req) { id, _ -> chosen = id }
            }
        }
        ui.onNodeWithTag("permission-approval-sheet").assertExists()
        ui.onNodeWithText(uiText("Bir Kez İzin Ver")).performClick()
        assertEquals("allow_once", chosen)
    }

    @Test
    fun inlineAndFullAgentOfficeRenderAccessibleDesks() {
        var expanded = false
        var closed = false
        val desks = listOf(
            AgentDeskItem(id = "coord", name = "Coordinator", role = "Lead", status = AgentDeskStatus.WORKING, currentTask = "Auditing"),
        )
        ui.setContent {
            StudioTheme("tokyo_night") {
                Column {
                    InlineAgentOfficePanel(desks = desks, boardMessages = emptyList(), onExpand = { expanded = true }, onCollapse = {})
                    AgentOfficeScreen(
                        history = emptyList(),
                        desks = desks,
                        boardMessages = emptyList(),
                        activeWorkspace = "/ws/app",
                        onRunDemo = {},
                        onResetIdle = {},
                        onClose = { closed = true },
                    )
                }
            }
        }
        ui.onNodeWithTag("inline-agent-office").performClick()
        ui.onNodeWithTag("office-desk-coord").performClick()
        ui.onNodeWithTag("office-close").performClick()
        assertTrue(expanded)
        assertTrue(closed)
    }

    @Test
    fun openProjectTabsStripAndRemoteHandoffWork() {
        var selectedWs = "/home/projects/a"
        val exported = java.util.concurrent.atomic.AtomicBoolean(false)
        ui.setContent {
            StudioTheme("dark") {
                Column {
                    OpenProjectTabsStrip(
                        openWorkspaces = listOf("/home/projects/a", "/home/projects/b"),
                        allWorkspaces = listOf("/home/projects/a", "/home/projects/b"),
                        activeWorkspace = "/home/projects/a",
                        busyWorkspaces = emptySet(),
                        homeDir = "/home",
                        onSelectWorkspace = { selectedWs = it },
                        onOpenWorkspaceTab = {},
                        onCloseWorkspaceTab = {},
                        onGoToProjects = {},
                    )
                    RemotePreferences(
                        state = IdeUiState(),
                        onToggleBackground = {},
                        onOpenUrl = {},
                        onStartOfficialRemote = {},
                        onStopOfficialRemote = {},
                        onRefreshOfficialRemote = {},
                        onExportHandoff = {
                            exported.set(true)
                            """{"payload":{"schemaVersion":1}}"""
                        },
                        onImportHandoff = {},
                    )
                }
            }
        }
        ui.onNodeWithTag("project-tab-b").performClick()
        assertEquals("/home/projects/b", selectedWs)
        ui.onNodeWithText(uiText("Oturumu Dışa Aktar ve Kopyala")).performClick()
        ui.waitUntil(10_000) {
            exported.get() && ui.onAllNodesWithText(uiText("Devir Paketi Kopyalandı ✓")).fetchSemanticsNodes().isNotEmpty()
        }
    }
}
