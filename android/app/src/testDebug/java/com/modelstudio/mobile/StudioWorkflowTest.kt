package com.modelstudio.mobile

import android.app.Application
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.modelstudio.mobile.studio.Agent
import com.modelstudio.mobile.ui.studio.UnifiedAgentsHubScreen
import com.modelstudio.mobile.ui.studio.UnifiedProviderConfigDialog
import com.modelstudio.mobile.ui.studio.UnifiedProviderQuickSheet
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.modelstudio.mobile.data.*
import com.modelstudio.mobile.runtime.EmbeddedTermuxManager
import com.modelstudio.mobile.ui.chat.ChatScreen
import com.modelstudio.mobile.ui.chat.MarkdownContent
import com.modelstudio.mobile.ui.home.StudioApp
import com.modelstudio.mobile.ui.quota.QuotaModelsScreen
import com.modelstudio.mobile.ui.theme.StudioTheme
import com.modelstudio.mobile.ui.workspace.WorkspaceScreen
import com.modelstudio.mobile.viewmodel.*
import kotlinx.coroutines.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w420dp-h940dp")
class StudioWorkflowTest {
    @get:Rule val ui = createComposeRule()
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @After fun release() = scope.cancel()

    @Test fun chatNeverSubmitsWrongWorkspaceOrSession() {
        val submitted = mutableListOf<String>()
        var cancelled = 0
        var state by mutableStateOf(IdeUiState(
            draftWorkspace = "/A", activeWorkspace = "/B", draftText = "other workspace",
            activeSessionId = "B-1", draftSession = "A-1",
        ))
        ui.setContent {
            StudioTheme("light") {
                ChatScreen(
                    state = state,
                    onDraftChange = { state = state.copy(draftText = it) },
                    onSubmitDraft = { submitted += it },
                    onClearDraft = { state = state.copy(draftText = "") },
                    onOpenDraft = {},
                    routePreview = { null },
                    onSendPrompt = { false },
                    onCancelTurn = { cancelled++ },
                    onExecuteSlashCommand = { _, _ -> },
                    onAttachImages = {},
                    onRemovePendingImage = {},
                    onRespondPermission = { _, _ -> },
                )
            }
        }
        ui.onNodeWithTag("chat-send-btn").assertIsNotEnabled()
        ui.onNodeWithText("other workspace").assertDoesNotExist()
        ui.runOnIdle { state = state.copy(draftWorkspace = "/B") }
        ui.onNodeWithTag("chat-send-btn").assertIsNotEnabled()
        ui.runOnIdle { state = state.copy(draftSession = "B-1", draftText = "") }
        ui.onNodeWithTag("chat-composer-input").performTextInput("  merhaba dünya  ")
        ui.onNodeWithTag("chat-send-btn").assertIsEnabled().performClick()
        ui.runOnIdle {
            assertEquals(listOf("merhaba dünya"), submitted)
            state = state.copy(
                draftText = "", isSendingPrompt = true,
                messages = listOf(
                    ChatMessage("user-1", "user", "merhaba dünya"),
                    ChatMessage("assistant-1", "assistant", "Yanıt **hazırlanıyor**", isStreaming = true),
                ),
            )
        }
        ui.onNodeWithTag("chat-stop-btn").performClick()
        ui.runOnIdle { assertEquals(1, cancelled) }
    }

    @Test fun swipeStaysInChatAndOnlyTheMenuOpensDrawer() {
        val graph = StudioContainer(app, scope)
        try {
            val vm = ui.runOnIdle { graph.createViewModel() }
            ui.setContent { StudioTheme("light") { StudioApp(vm) } }
            ui.onRoot().performTouchInput { swipe(Offset(2f, height * .25f), Offset(width * .8f, height * .85f)) }
            ui.onNodeWithTag("workspace-drawer").assertIsNotDisplayed()
            ui.onNodeWithTag("drawer-menu").performClick()
            ui.onNodeWithTag("workspace-drawer").assertIsDisplayed()
        } finally { graph.controlServer.stop() }
    }

    @Test fun projectSelectionOpensItsFilesThenShowsItsOwnDiff() {
        val manager = EmbeddedTermuxManager(app)
        val drafts = EditorDrafts()
        var selected = ""
        var opened = ""
        var state by mutableStateOf(IdeUiState(
            activeWorkspace = "/A",
            projectSummaries = listOf(ProjectSummaryItem("/A", "Alpha"), ProjectSummaryItem("/B", "Beta", isGitRepo = true)),
            workspaceTree = WorkspaceTreeResponse("/B", items = listOf(WorkspaceEntry("Main.kt", "/B/Main.kt", size = 155))),
            gitDiff = GitDiffResponse(true, "feature/view", listOf(GitChangedFile("M", "Main.kt")), "+val x = 1"),
        ))
        ui.setContent {
            StudioTheme("light") {
                WorkspaceScreen(
                    state = state, termux = manager, drafts = drafts, proposals = emptyMap(),
                    onSelectWorkspace = { selected = it; state = state.copy(activeWorkspace = it) },
                    onSelectSubTab = { state = state.copy(workspaceSubTab = it) },
                    onOpenDir = {}, onOpenFile = { opened = it }, onCloseFile = {},
                    onRefreshDiff = {}, onGitAction = { _, _, _ -> }, onMentionFileInChat = {},
                )
            }
        }
        ui.onNodeWithTag("project-row-Beta").performClick()
        ui.runOnIdle {
            assertEquals("/B", selected)
            assertEquals(1, state.workspaceSubTab)
        }
        ui.onNodeWithTag("file-row-Main.kt").performClick()
        ui.runOnIdle {
            assertEquals("/B/Main.kt", opened)
            state = state.copy(workspaceSubTab = 2)
        }
        ui.onNodeWithTag("git-branch-title").assertTextContains("feature/view", substring = true)
    }

    @Test fun onlyRenderableCodeBlocksOfferPreview() {
        val tick = 96.toChar().toString().repeat(3)
        var text by mutableStateOf("# Demo\n\n$tick" + "html\n<button>Try me</button>\n$tick")
        ui.setContent { StudioTheme("light") { MarkdownContent(text) } }
        ui.onNodeWithTag("open-preview").assertExists().assertHasClickAction()
        ui.runOnIdle { text = "- Item\n\n**Title**\n\n$tick" + "kt\nval code = 1\n$tick" }
        ui.onNodeWithTag("open-preview").assertDoesNotExist()
        ui.runOnIdle { text = "$tick" + "svg\n<svg></svg>\n$tick" }
        ui.onNodeWithTag("open-preview").assertExists()
    }

    @Test fun teamSwitchesSectionsWithoutChangingActiveChatOrSendingRequests() {
        val graph = StudioContainer(app, scope)
        try {
            val vm = ui.runOnIdle { graph.createViewModel() }
            val initial = vm.uiState.value
            ui.setContent {
                val state by vm.uiState.collectAsState()
                StudioTheme("light") { UnifiedAgentsHubScreen(vm, state) }
            }
            ui.onAllNodesWithText(uiText("Ortak Ekip"))[0].performClick()
            ui.onNodeWithText(uiText("Sohbeti aç")).assertExists()
            ui.runOnIdle { assertEquals(1, vm.uiState.value.agentsSubTab) }
            for (label in listOf("Roller", "Bütçe", "Notlar", "Pano")) {
                ui.onAllNodesWithText(uiText(label))[0].performClick()
                ui.waitForIdle()
            }
            ui.onAllNodesWithText(uiText("Limitler"))[0].performClick()
            ui.runOnIdle { assertEquals(2, vm.uiState.value.agentsSubTab) }
            ui.onAllNodesWithText(uiText("Bağlantılar"))[0].performClick()
            ui.runOnIdle {
                val state = vm.uiState.value
                assertEquals(0, state.agentsSubTab)
                assertEquals(initial.activeProvider, state.activeProvider)
                assertEquals(initial.activeSessionId, state.activeSessionId)
                assertEquals(initial.draftText, state.draftText)
                assertFalse(state.isSendingPrompt)
            }
        } finally { graph.controlServer.stop() }
    }

    @Test fun discardChangesInEachConnectionDialogLeavesProviderSettingsUntouched() {
        val graph = StudioContainer(app, scope)
        try {
            val vm = ui.runOnIdle { graph.createViewModel() }
            val data = vm.studio.data
            var editing by mutableStateOf<Agent?>(null)
            ui.setContent {
                StudioTheme("light") {
                    androidx.compose.foundation.layout.Column {
                        for (agent in listOf(Agent.CODEX, Agent.CLAUDE, Agent.OPENCODE)) {
                            androidx.compose.material3.Button(onClick = { editing = agent }) {
                                androidx.compose.material3.Text(agent.title)
                            }
                        }
                        editing?.let { agent ->
                            UnifiedProviderConfigDialog(vm, vm.uiState.value, vm.studio, agent) { editing = null }
                        }
                    }
                }
            }
            for (agent in listOf(Agent.CODEX, Agent.CLAUDE, Agent.OPENCODE)) {
                ui.onNodeWithText(agent.title).performClick()
                ui.onNodeWithText(uiText("{0} Bağlantı Ayarları", agent.title)).assertExists()
                ui.onAllNodes(isToggleable())[0].performClick()
                ui.onNodeWithText(uiText("Kapat")).performClick()
                ui.runOnIdle {
                    assertNull(editing)
                    assertEquals(data.profile(agent), vm.studio.data.profile(agent))
                }
            }
        } finally { graph.controlServer.stop() }
    }

    @Test fun browsingDifferentProviderSheetsDoesNotChangeTheActiveProvider() {
        val graph = StudioContainer(app, scope)
        try {
            val vm = ui.runOnIdle { graph.createViewModel() }
            val original = vm.uiState.value
            var provider by mutableStateOf(ActiveProvider.AGY)
            var back = 0
            var closed = 0
            ui.setContent {
                StudioTheme("light") {
                    androidx.compose.runtime.key(provider) {
                        UnifiedProviderQuickSheet(vm, original.copy(activeProvider = provider), { closed++ }, { back++ })
                    }
                }
            }
            for (choice in ActiveProvider.entries) {
                ui.runOnIdle { provider = choice }
                ui.onNodeWithContentDescription(uiText("Model seç")).performClick()
            }
            ui.runOnIdle {
                assertEquals(ActiveProvider.entries.size, back)
                assertEquals(0, closed)
                assertEquals(original.activeProvider, vm.uiState.value.activeProvider)
            }
        } finally { graph.controlServer.stop() }
    }

    @Test fun quotaPageCanRefreshWithoutSelectingAModel() {
        val quota = QuotaAndModelsResponse(
            source = "local",
            models = listOf(ModelQuotaItem("gemini-4-neon-high", "Gemini 4 Neon", remainingFraction = 0.47)),
        )
        val state = IdeUiState(quota = quota)
        var refresh = 0
        var selections = 0
        ui.setContent {
            StudioTheme("light") {
                QuotaModelsScreen(state, onSelectVariant = { selections++ }, onRefreshAll = { refresh++ })
            }
        }
        ui.onAllNodesWithText(uiText("Yenile"))[0].performClick()
        ui.runOnIdle { assertEquals(1, refresh); assertEquals(0, selections) }
    }
}
