package com.modelstudio.mobile

import com.modelstudio.mobile.data.SlashCommandItem
import com.modelstudio.mobile.runtime.AcpSessions
import com.modelstudio.mobile.runtime.WorkspaceJournal
import com.modelstudio.mobile.viewmodel.IdeTab
import com.modelstudio.mobile.viewmodel.IdeUiState
import com.modelstudio.mobile.viewmodel.SlashCommandCallbacks
import com.modelstudio.mobile.viewmodel.SlashCommandRouter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AcpAndRouterSafetyTest {
    @Test
    fun acpSessionsHandlesMalformedNonObjectPayloadsWithoutThrowing() = runTest {
        val sessions = AcpSessions(
            rpc = { method, _ ->
                when (method) {
                    "session/fork" -> JsonArray(emptyList())
                    "session/list" -> JsonPrimitive("not-an-object")
                    else -> buildJsonObject {}
                }
            },
            current = { true },
        )
        sessions.initialize(
            buildJsonObject {
                putJsonObject("agentCapabilities") {
                    put("loadSession", JsonArray(emptyList()))
                    putJsonObject("sessionCapabilities") {
                        putJsonObject("fork") {}
                        putJsonObject("list") {}
                    }
                }
            }
        )
        assertNull(sessions.fork(buildJsonObject { put("sessionId", "s1") }))
        assertTrue(sessions.sync("/ws/demo"))
        assertTrue(sessions.remote.isEmpty())
    }

    @Test
    fun workspaceJournalSurvivesNonObjectJsonWithoutCrashing() {
        val dir = java.nio.file.Files.createTempDirectory("ws-journal-safe").toFile()
        try {
            val file = File(dir, "workspace.json")
            file.writeText("[1, 2, 3]")
            var warned = false
            val journal = WorkspaceJournal(file, warn = { warned = true })
            val store = journal.read()
            assertTrue(warned)
            assertEquals("", store.defaultWorkspace)
            // Corrupt file must NOT be overwritten on update
            journal.update { it.copy(defaultWorkspace = "/new") }
            assertEquals("[1, 2, 3]", file.readText())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun slashCommandRouterRoutesScheduleHandoffCheckpointAndPreview() {
        val state = MutableStateFlow(IdeUiState(activeSessionId = "s1"))
        val scheduleArgs = mutableListOf<String>()
        val sideArgs = mutableListOf<String>()
        val prompts = mutableListOf<String>()
        var openedHandoff = false
        var checkpointed = false
        var previewOpenedUrl = ""
        var dispatchedPrompt = ""
        var doctorRan = false

        val router = SlashCommandRouter(
            uiState = state,
            callbacks = SlashCommandCallbacks(
                executeProviderCommand = { _, _ -> },
                openAgentOffice = {},
                openBtwSheet = { sideArgs += it },
                openArtifactSheet = {},
                openCodeSearchSheet = {},
                openTasksSheet = {},
                openRewindSheet = {},
                forkCurrentSession = {},
                openAddDirSheet = {},
                refreshLocalState = {},
                openCustomizationsSheet = {},
                openChangelogSheet = {},
                triggerVoiceDictation = {},
                setWakeLockEnabled = {},
                refreshAllProviderQuotas = {},
                startOfficialRemoteControl = {},
                stopOfficialRemoteControl = {},
                refreshOfficialRemoteControl = {},
                isUbuntuInstalled = { false },
                setActiveShellRuntime = {},
                runTermuxCommand = {},
                runGitCliCommand = {},
                openPreviewWithUrl = { previewOpenedUrl = it },
                resolveSmartDefaultPreviewUrl = { "http://127.0.0.1:5173" },
                scanLocalhostPorts = {},
                dispatchPromptNow = { dispatchedPrompt = it },
                startNewSession = {},
                renameConversation = { _, _ -> },
                exportCurrentConversation = {},
                copyLastReplyToClipboard = {},
                appendContextSummaryMessage = {},
                appendSystemStatusMessage = {},
                runDoctorDiagnostics = { doctorRan = true },
                sendPrompt = { prompts += it; true },
                openAutomations = { scheduleArgs += it },
                openHandoff = { openedHandoff = true },
                createGitCheckpoint = { checkpointed = true },
            ),
        )

        val schedule = SlashCommandItem("/schedule", "Ortam", "Cron", "open_automations", true)
        val btw = SlashCommandItem("/btw", "Chat", "Question", "open_btw", true)
        val compact = SlashCommandItem("/compact", "Chat", "Summary", "send_prompt", true)
        val original = state.value
        router.execute(schedule)
        router.execute(schedule, " 10m Check project ")
        router.execute(schedule, "0 9 * * 1-5 Weekly checks")
        router.execute(btw, "  help me  ")
        router.execute(btw)
        assertEquals(listOf("", "10m Check project", "0 9 * * 1-5 Weekly checks"), scheduleArgs)
        assertEquals(listOf("help me", ""), sideArgs)
        assertTrue(prompts.isEmpty())
        assertEquals(original, state.value)
        router.execute(compact)
        router.execute(compact, "  recent decisions  ")
        assertEquals(listOf("/compact", "/compact recent decisions"), prompts)
        router.execute(SlashCommandItem("/handoff", "Ortam", "Handoff", "open_handoff", false))
        router.execute(SlashCommandItem("/checkpoint", "Kod & Web", "Checkpoint", "git_checkpoint", false))
        router.execute(SlashCommandItem("/preview", "Kod & Web", "Preview", "open_preview", true), "5173")
        router.execute(SlashCommandItem("/browser", "Akış", "Browser", "open_preview", true), "inspect login button")
        router.execute(SlashCommandItem("/doctor", "Ortam", "Doctor", "run_doctor", false))
        router.execute(SlashCommandItem("/files", "Kod & Web", "Files", "open_workspace_files", false))

        assertTrue(openedHandoff)
        assertTrue(checkpointed)
        assertEquals("5173", previewOpenedUrl)
        assertEquals("/browser inspect login button", dispatchedPrompt)
        assertTrue(doctorRan)
        assertEquals(IdeTab.WORKSPACE, state.value.activeTab)
        assertEquals(1, state.value.workspaceSubTab)
        assertFalse(state.value.showSlashPaletteTrigger > 0)
    }
}
