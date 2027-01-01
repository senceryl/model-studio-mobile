package com.modelstudio.mobile

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.modelstudio.mobile.data.AgentDeskItem
import com.modelstudio.mobile.data.AgentDeskStatus
import com.modelstudio.mobile.data.PermissionOption
import com.modelstudio.mobile.data.PermissionPromptRequest
import com.modelstudio.mobile.data.SlashCommandItem
import com.modelstudio.mobile.ui.chat.PermissionApprovalSheet
import com.modelstudio.mobile.ui.chat.SlashCommandPaletteSheet
import com.modelstudio.mobile.ui.home.OpenProjectTabsStrip
import com.modelstudio.mobile.ui.office.AgentOfficeScreen
import com.modelstudio.mobile.ui.office.InlineAgentOfficePanel
import com.modelstudio.mobile.ui.theme.StudioTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ChatOverlaysAndOfficeDeviceTest {
    @get:Rule
    val ui = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun slashPaletteFiltersAndSelectsScheduleCommand() {
        val commands = listOf(
            SlashCommandItem("/schedule", "Ortam", "Cron otomasyonları", "open_automations", false),
            SlashCommandItem("/handoff", "Ortam", "Oturum devri", "open_handoff", false),
        )
        var selected = ""
        ui.setContent {
            StudioTheme("dark") {
                SlashCommandPaletteSheet(commands = commands, onSelect = { selected = it.command })
            }
        }
        ui.onNodeWithTag("slash-search-input").performTextInput("schedule")
        ui.onNodeWithTag("slash-item-/schedule").performClick()
        ui.runOnIdle { assertEquals("/schedule", selected) }
    }

    @Test
    fun permissionApprovalSheetApprovesAndCancels() {
        var chosenId: String? = null
        var cancelled = false
        val req = PermissionPromptRequest(
            requestId = "r1",
            sessionId = "s1",
            title = "Run shell command",
            detail = "gradle test",
            options = listOf(PermissionOption("allow_once", "Allow once", "allow_once")),
        )
        ui.setContent {
            StudioTheme("dark") {
                PermissionApprovalSheet(request = req) { id, isCancel ->
                    chosenId = id
                    cancelled = isCancel
                }
            }
        }
        ui.onNodeWithTag("permission-approval-sheet").assertExists()
        ui.onNodeWithText(uiText("Bir Kez İzin Ver")).performClick()
        ui.runOnIdle {
            assertEquals("allow_once", chosenId)
            assertEquals(false, cancelled)
        }
    }

    @Test
    fun inlineAgentOfficePanelExpandsOnClick() {
        var expanded = false
        val desks = listOf(
            AgentDeskItem(id = "coord", name = "Coordinator", role = "Lead", status = AgentDeskStatus.WORKING, currentTask = "Auditing code"),
        )
        ui.setContent {
            StudioTheme("dark") {
                InlineAgentOfficePanel(desks = desks, boardMessages = emptyList(), onExpand = { expanded = true }, onCollapse = {})
            }
        }
        ui.onNodeWithTag("inline-agent-office").performClick()
        ui.runOnIdle { assertTrue(expanded) }
    }

    @Test
    fun agentOfficeScreenExpandsDeskAndCloses() {
        var closed = false
        val desks = listOf(
            AgentDeskItem(id = "d1", name = "Codex Worker", role = "Coder", status = AgentDeskStatus.WORKING, currentTask = "Writing tests"),
        )
        ui.setContent {
            StudioTheme("tokyo_night") {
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
        ui.onNodeWithTag("office-desk-d1").performClick()
        ui.onNodeWithTag("office-close").performClick()
        ui.runOnIdle { assertTrue(closed) }
    }

    @Test
    fun openProjectTabsStripSwitchesActiveWorkspace() {
        var selected = "/home/projects/alpha"
        ui.setContent {
            StudioTheme("light") {
                OpenProjectTabsStrip(
                    openWorkspaces = listOf("/home/projects/alpha", "/home/projects/beta"),
                    allWorkspaces = listOf("/home/projects/alpha", "/home/projects/beta"),
                    activeWorkspace = "/home/projects/alpha",
                    busyWorkspaces = setOf("/home/projects/beta"),
                    homeDir = "/home",
                    onSelectWorkspace = { selected = it },
                    onOpenWorkspaceTab = {},
                    onCloseWorkspaceTab = {},
                    onGoToProjects = {},
                )
            }
        }
        ui.onNodeWithTag("project-tabs-strip").assertExists()
        ui.onNodeWithText("beta").performClick()
        ui.runOnIdle { assertEquals("/home/projects/beta", selected) }
    }
}
