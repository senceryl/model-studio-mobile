package com.modelstudio.mobile.viewmodel

import com.modelstudio.mobile.data.*
import com.modelstudio.mobile.runtime.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ProviderHandoffTest {
    private val codex = ChatMessage("a", "assistant", "decision", providerLabel = "Codex · demo")
    private val target = ActiveProvider.AGY

    @Test fun transferWorksInBothDirectionsAndAcrossAllProviders() {
        for (from in ActiveProvider.entries) for (to in ActiveProvider.entries) {
            val source = codex.copy(originId = from.id)
            assertEquals(from.takeUnless { it == to }, listOf(source).transferSource(to))
            assertEquals(from, MessageCodec.decode(MessageCodec.encode(source)).originProvider())
        }
        assertEquals(ActiveProvider.CODEX, listOf(codex).transferSource(target))
        assertEquals(target, listOf(codex, codex.copy(originId = "agy")).transferSource(ActiveProvider.CODEX))
        assertNull(emptyList<ChatMessage>().transferSource(target))
    }

    @Test fun pagesIncludeOldDecisionsLongPathsAndToolResults() = runBlocking {
        val key = "example" + "-password-1234"
        val long = ChatMessage("b", "user", "x".repeat(1500) + " app/src/Fix.kt password=$key")
        val recent = (1..14).map { codex.copy(id = it.toString(), text = "recent $it") }
        val old = codex.copy(tools = listOf(ToolActivityItem("t", "test", "done", "passed 17")))
        val page = WorkspaceRuntimeSnapshot("/ws", "sid", messages = recent, historyOffset = 2)
        val stored = SavedChat("sid", "/ws", "codex", "", listOf(old, long) + recent, 0, 0, 0, null, null)
        val all = transferPages(page, stored)
        val brief = summarizeWindow(transferTranscript(all), "") {
            assertTrue("decision" in it && "app/src/Fix.kt" in it && "passed 17" in it)
            assertFalse(key in it)
            "decision and app/src/Fix.kt"
        }
        assertTrue("Fix.kt" in brief)
        assertTrue(runCatching { transferPages(page, stored.copy(workspace = "/other")) }.isFailure)
        assertTrue(runCatching { transferPages(page, stored.copy(id = "other")) }.isFailure)
        assertTrue(runCatching { transferPages(page, stored.copy(messages = recent)) }.isFailure)
    }

    @Test fun smallerProviderWindowRetriesOnlyExplicitSizeErrors() = runBlocking {
        val result = summarizeWindow("a".repeat(25000) + "retained-42", "") {
            if (it.length > 8000) error("context_length_exceeded")
            if ("retained-42" in it) "retained-42" else "part"
        }
        assertEquals("retained-42", result)
        var calls = 0
        val failed = runCatching {
            summarizeWindow("b".repeat(25000), "") { calls++; error("offline") }
        }
        assertTrue(failed.isFailure)
        assertEquals(1, calls)
    }

    @Test fun returnTripMergesPreviousSummaryAndNewDecisionOnly() {
        val saved = codex.copy(id = "new", compactSummary = "previous brief", automaticCompact = true,
            text = "new decision", originId = "agy")
        val prompt = ChatMessage("u", "user", "new question")
        val carry = transferTranscript(listOf(codex.copy(text = "already summarized"), prompt, saved))
        assertTrue("previous brief" in carry && "new decision" in carry)
        assertFalse("already summarized" in carry)
        assertEquals(1, Regex("new question").findAll(carry).count())
    }

    @Test fun failedReplyDoesNotBecomeTransferSource() {
        val failed = codex.copy(originId = "agy", turnOutcome = "failed")
        assertEquals(ActiveProvider.CODEX, listOf(codex, failed).transferSource(target))
        assertNull(listOf(failed).transferSource(target))
    }

    @Test fun receiptLossDoesNotAuthorizeDuplicateExecution() {
        verifyReceipt(CLI_ACCEPTED, false)
        verifyReceipt(null, true)
        for (code in listOf(null, CLI_BUSY, CLI_STORAGE, CLI_DUPLICATE)) {
            val error = runCatching { verifyReceipt(code, false) }.exceptionOrNull()
            assertTrue(error is IllegalStateException)
            assertNotEquals("Check failed.", error?.message)
        }
        assertTrue(runCatching { verifyReceipt(CLI_INVALID, false) }.exceptionOrNull() is CliNotStarted)
    }

    @Test fun genericCheckBecomesActionable() {
        for (text in listOf("Check failed.", "check faild")) {
            val result = providerFailure(ActiveProvider.CODEX, IllegalStateException(text))
            assertTrue("Codex" in result)
            assertFalse(result.contains(text, true))
        }
    }
}
