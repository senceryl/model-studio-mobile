package com.modelstudio.mobile

import com.modelstudio.mobile.data.*
import com.modelstudio.mobile.ui.chat.*
import com.modelstudio.mobile.viewmodel.*
import org.junit.Assert.*
import org.junit.Test

class QuickActionAndSpeechTest {
    private val reply = ChatMessage("reply-1", "assistant", "bitti")
    private val state = IdeUiState(activeWorkspace = "A", draftWorkspace = "A", activeSessionId = "S",
        draftSession = "S", activeProvider = ActiveProvider.CODEX, messages = listOf(reply))
    private val request = PermissionPromptRequest("r1", "Read file", "project/README.md", listOf(
        PermissionOption("approve", "once", "allow_once"), PermissionOption("all", "always", "allow_always")
    ), sessionId = "S")

    @Test fun repliesAreBoundToProviderWorkspaceSessionAndMessage() {
        val target = requireNotNull(QuickTarget.from(state))
        assertEquals(ActiveProvider.CODEX, target.provider)
        assertNotEquals(target, QuickTarget.from(state.copy(activeProvider = ActiveProvider.CLAUDE)))
        assertNotEquals(target, QuickTarget.from(state.copy(activeWorkspace = "B", draftWorkspace = "B")))
        assertNotEquals(target, QuickTarget.from(state.copy(activeSessionId = "T", draftSession = "T")))
        assertNotEquals(target, QuickTarget.from(state.copy(messages = listOf(reply.copy(id = "new")))))
    }

    @Test fun busyDraftOrUnfinishedTurnCannotBeRepliedTo() {
        val invalid = listOf(state.copy(draftText = "existing"), state.copy(isSendingPrompt = true),
            state.copy(errorMessage = "failed"), state.copy(activeSessionId = null),
            state.copy(activeWorkspace = "new workspace"), state.copy(messages = emptyList()),
            state.copy(importingAttachments = setOf("A")), state.copy(messages = listOf(reply.copy(isStreaming = true))),
            state.copy(messages = listOf(reply.copy(role = "tool"))), state.copy(messages = listOf(reply.copy(text = ""))))
        invalid.forEach { assertNull(QuickTarget.from(it)) }
    }

    @Test fun permissionCanOnlyAuthorizeSingleUnambiguousCall() {
        assertEquals("approve", singleGrant(request))
        assertNull(singleGrant(request.copy(options = request.options.drop(1))))
        assertNull(singleGrant(request.copy(options = request.options + request.options.first())))
        assertNull(singleGrant(request.copy(detail = " ")))
        assertNull(singleGrant(request.copy(detail = "a".repeat(250))))
        assertNull(singleGrant(request.copy(detail = "a\u202eb")))
        assertNull(singleGrant(request.copy(detail = "Bearer ABCDEFGHIJKLMNOP")))
        assertNotEquals(QuickTarget.from(state), QuickTarget.from(state.copy(pendingPermission = request)))
        assertEquals(request, QuickTarget.from(state.copy(pendingPermission = request, isSendingPrompt = true))?.permission)
    }

    @Test fun wakeWordIsAnExplicitLeadingWordOnly() {
        assertEquals("yardım", wakeDraft("Model Studio, yardım"))
        assertEquals("nasılsın", wakeDraft("Stüdyo nasılsın"))
        assertEquals("qué hora es", wakeDraft("Estudio qué hora es"))
        assertEquals("今天", wakeDraft("工作室，今天"))
        assertNull(wakeDraft("the studio is open"))
        assertNull(wakeDraft("studios"))
        assertNull(wakeDraft("studio"))
    }

    @Test fun readerSplitsAtBoundariesAndSkipsFencedSnippets() {
        val message = "Bir iki 😊 üç dört. ".repeat(47).trim()
        val chunks = speechChunks(message, 13)
        assertTrue(chunks.all { it.length <= 13 && it.isNotEmpty() && !it.last().isHighSurrogate() })
        assertEquals(message, chunks.joinToString(""))
        assertEquals("önce   sonra", speechChunks("önce ```js\nwindow.alert(1)\n``` sonra").single())
        assertTrue(speechChunks("   ").isEmpty())
    }

    @Test fun formulasAreEscapedAndCurrencyIsNotAMathBlock() {
        assertTrue(hasInlineMath("Denklem: \$x^2 + 1\$"))
        assertTrue(hasInlineMath("Örnek: \\(A+B\\)"))
        assertFalse(hasInlineMath("\$3 and \$4"))
        assertFalse(hasInlineMath("`\$x\$`"))
        assertFalse(hasInlineMath("[link](https://example.invalid) \$x\$"))
        assertEquals("A <span class='formula'>x &lt; y</span>.", mathMarkup("A \$x < y\$.", false))
        assertFalse(mathMarkup("</span><script>", true).contains("<script>"))
        assertTrue(mathMarkup("x&y", true).contains("x&amp;y"))
    }
}
