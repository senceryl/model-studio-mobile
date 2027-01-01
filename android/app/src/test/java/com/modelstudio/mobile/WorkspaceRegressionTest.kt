package com.modelstudio.mobile

import com.modelstudio.mobile.data.*
import com.modelstudio.mobile.runtime.*
import com.modelstudio.mobile.studio.Agent
import com.modelstudio.mobile.studio.StudioContext
import com.modelstudio.mobile.studio.ProviderStreamEvent
import com.modelstudio.mobile.viewmodel.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.TimeUnit

class WorkspaceRegressionTest {
    @Test fun gitOutputKeepsStreamingAssistantAtTail() = runTest {
        val assistant = ChatMessage(id = "reply", role = "assistant", isStreaming = true)
        val ui = MutableStateFlow(IdeUiState(activeWorkspace = "one", activeSessionId = "a",
            isSendingPrompt = true, messages = listOf(assistant)))
        val store = WorkspaceStore(ui)
        assertTrue(store.hasSessionWork(listOf("a")))
        val git = GitController(this, ui, store, java.io.File("projects"),
            { _, _, _ -> TermuxCommandResult(0, "output") }, {}, {})
        git.cli("status")
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("system", "assistant"), ui.value.messages.map { it.role })
        assertEquals(assistant, ui.value.messages.last())
    }

    @Test fun gitOutputFollowsOriginalSession() = runTest {
        val ui = MutableStateFlow(IdeUiState(activeWorkspace = "one", activeSessionId = "a"))
        val store = WorkspaceStore(ui)
        store.capture()
        val result = CompletableDeferred<TermuxCommandResult>()
        val git = GitController(this, ui, store, java.io.File("projects"),
            { _, cwd, _ -> assertEquals("one", cwd); result.await() },
            { fail("Unexpected refresh") }, { fail("Unexpected selection") })
        git.cli("status")
        testScheduler.runCurrent()
        ui.value = IdeUiState(activeWorkspace = "two", activeSessionId = "b")
        result.complete(TermuxCommandResult(0, "output"))
        testScheduler.advanceUntilIdle()
        assertTrue(ui.value.messages.isEmpty())
        assertTrue(store.current("one").messages.single().text.contains("output"))
    }

    @Test fun gitCommitPreservesLiteralMessage() = runTest {
        val ui = MutableStateFlow(IdeUiState(activeWorkspace = "one"))
        val message = "it's \"quoted\" \$HOME and \$(echo test)"
        var actual = ""
        val git = GitController(this, ui, WorkspaceStore(ui), java.io.File("projects"),
            { cmd, _, _ ->
                // Use stdin so Windows command-line parsing cannot consume literal quotes.
            val shell = ProcessBuilder("sh", "-s").start()
            shell.outputStream.bufferedWriter().use { it.write("printf %s " + cmd.removePrefix("git commit -m ") + "\n") }
                actual = shell.inputStream.bufferedReader().use { it.readText() }
                assertEquals(0, shell.waitFor())
                TermuxCommandResult(0, "")
            }, {}, {})
        git.action("commit", message)
        testScheduler.advanceUntilIdle()
        assertEquals(message, actual)
    }

    @Test fun teamQuotaUsesSelectedModelAndLowestValidWindow() {
        val buckets = listOf(Double.NaN, 0.9, 0.25).map { QuotaBucket(remainingFraction = it) }
        val provider = ProviderQuotaState(ActiveProvider.CODEX, groups = listOf(QuotaGroupSummary(buckets = buckets)))
        val context = StudioContext(
            "project", false, "m", listOf(ModelQuotaItem(id = "m", remainingFraction = 0.62)),
            mapOf(ActiveProvider.CODEX to provider)
        )
        assertEquals(mapOf(Agent.AGY to 62, Agent.CODEX to 25), context.quota(""))
        assertEquals(mapOf(Agent.CODEX to 25), context.quota("unknown"))
    }

    @Test fun acpExitOnlySettlesAcpOwners() {
        val turns = TurnRegistry()
        val codex = requireNotNull(turns.begin("a", ActiveProvider.CODEX))
        turns.begin("b", ActiveProvider.AGY)
        turns.begin("c", ActiveProvider.TEAM)
        turns.paths(ActiveProvider.AGY).forEach { turns.end(it, turns.entries().getValue(it)) }
        assertTrue(turns.current("a", codex))
        assertEquals(ActiveProvider.TEAM, turns.owner("c"))
        assertNull(turns.owner("b"))
        assertFalse(IdeViewModel.isAgyAcpSessionId("opencode-123"))
    }

    @Test fun backgroundEventsStayInTheirWorkspace() {
        val ui = MutableStateFlow(IdeUiState(activeWorkspace = "one", activeSessionId = "a"))
        val store = WorkspaceStore(ui)
        store.capture()
        store.update("two") { it.copy(sessionId = "b", isSendingPrompt = true, currentActivityLabel = "working") }
        assertEquals("two", store.resolve("b"))
        assertNull(store.resolve("foreign"))
        assertEquals(setOf("two"), ui.value.busyWorkspaces)
        assertFalse(ui.value.isSendingPrompt)
        assertEquals("", ui.value.currentActivityLabel)
        store.closeIdle("two")
        assertNotNull(store["two"])
        store.update("two") { it.copy(isSendingPrompt = false) }
        store.closeIdle("two")
        assertNull(store["two"])
        assertTrue(ui.value.busyWorkspaces.isEmpty())
    }

    @Test fun activeDraftKeepsProviderHandlesAndIgnoresStaleSession() {
        val ui = MutableStateFlow(IdeUiState(activeWorkspace = "one", activeSessionId = "old"))
        val store = WorkspaceStore(ui)
        store.update("one") { it.copy(codexThreadId = "codex", claudeSessionId = "claude") }
        ui.value = ui.value.copy(activeSessionId = "new")
        assertNull(store.resolve("old"))
        assertEquals("one", store.resolve("new"))
        store.capture()
        assertEquals("codex", store["one"]?.codexThreadId)
        assertEquals("claude", store["one"]?.claudeSessionId)
    }

    @Test fun concurrentUpdatesDoNotLoseActivityOrUsage() = runBlocking {
        val ui = MutableStateFlow(IdeUiState(activeWorkspace = "project"))
        val store = WorkspaceStore(ui)
        coroutineScope {
            repeat(4) {
                launch(Dispatchers.Default) {
                    repeat(250) { store.update("project") { it.copy(sessionTotalTokens = it.sessionTotalTokens + 1) } }
                }
            }
        }
        assertEquals(1000L, store["project"]?.sessionTotalTokens)
        assertEquals(1000L, ui.value.sessionTotalTokens)
    }

    @Test fun openCodeDeltasAndFinalUsageAreCountedOnce() {
        val ui = MutableStateFlow(IdeUiState(activeWorkspace = "p", sessionTotalTokens = 100L,
            messages = listOf(ChatMessage("reply","assistant"))))
        val store = WorkspaceStore(ui)
        val office = AgentOfficeEngine()
        val text = ConversationTranscript(store, office)
        val stream = ProviderStreamPresenter(store, ui, text, office) { _, _ -> }
        repeat(2) { stream.accept("p", Agent.OPENCODE, "oc", ProviderStreamEvent.UsageUpdate(4, 3)) }
        assertEquals(114L, ui.value.sessionTotalTokens)
        text.applyProviderUsage("p", 8, 6)
        text.replaceLastAssistantMessage("p", "answer", "oc", 8, 6)
        assertEquals(114L, ui.value.sessionTotalTokens)
        assertEquals(14L, ui.value.messages.single().totalTokens)
    }

    @Test fun repeatedUsageAndCorrectionsReplaceOnlyOneTurn() {
        val base = WorkspaceRuntimeSnapshot("a", sessionTotalTokens = 200L,
            messages = listOf(ChatMessage("m", "assistant")))
        val first = base.withUsage(50, 10)
        assertEquals(first, first.withUsage(50, 10))
        val corrected = first.withUsage(48, 12).withUsage(0, 20)
        assertEquals(268L, corrected.sessionTotalTokens)
        assertEquals(48L, corrected.messages.single().inputTokens)
    }

    @Test fun terminalTabsOwnTheirJobsAndRejectDuplicates() = runTest {
        val ui = MutableStateFlow(IdeUiState(activeWorkspace = "a"))
        val release = CompletableDeferred<Unit>()
        var calls = 0
        val tabs = TerminalTabs(this, ui, "home", { true }) { _, cmd, ws, _ ->
            calls++
            release.await()
            TermuxCommandResult(0, "$ws/$cmd")
        }
        tabs.runTerminalTabCommand("term-1", "first")
        tabs.runTerminalTabCommand("term-1", "duplicate")
        tabs.addTerminalTab()
        val second = ui.value.activeTerminalTabId
        tabs.runTerminalTabCommand(second, "second")
        testScheduler.runCurrent()
        assertEquals(2, calls)
        tabs.closeTerminalTab("term-1")
        release.complete(Unit)
        testScheduler.runCurrent()
        val remaining = ui.value.terminalTabs.single()
        assertEquals(second, remaining.id)
        assertEquals("a/second", remaining.logs.last())
        assertFalse(remaining.isRunning)
        assertFalse(ui.value.deviceConsoleLogs.contains("a/first"))
    }

    @Test fun terminalFailureAllowsNextCommand() = runTest {
        val ui = MutableStateFlow(IdeUiState())
        val tabs = TerminalTabs(this, ui, "home", { false }) { _, cmd, _, _ ->
            if (cmd == "fail") error("failure")
            TermuxCommandResult(0, cmd)
        }
        tabs.runTerminalTabCommand("term-1","fail")
        testScheduler.runCurrent()
        assertFalse(ui.value.terminalTabs.single().isRunning)
        tabs.runTerminalTabCommand("term-1","retry")
        testScheduler.runCurrent()
        assertEquals("retry",ui.value.terminalTabs.single().logs.last())
    }

    @Test fun cancellingShellKillsOwnedProcess() = runBlocking {
        val child = ProcessBuilder("sleep", "15").start()
        try {
            val task = launch(start = CoroutineStart.UNDISPATCHED) { collectShellProcess(child, 30) }
            task.cancelAndJoin()
            assertTrue(child.waitFor(2, TimeUnit.SECONDS))
        } finally {
            child.destroyForcibly()
        }
    }

    @Test fun shellOutputIsBoundedEvenWithoutLineBreaks() = runBlocking {
        val child = ProcessBuilder("head", "-c", "1200000", "/dev/zero").start()
        val result = collectShellProcess(child, 10)
        assertEquals(0, result.exitCode)
        assertEquals(1_048_576, result.output.length)
    }
}
