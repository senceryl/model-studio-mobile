package com.modelstudio.mobile

import com.modelstudio.mobile.data.*
import com.modelstudio.mobile.viewmodel.*
import com.modelstudio.mobile.runtime.MessageCodec
import com.modelstudio.mobile.runtime.WorkspaceJournal
import com.modelstudio.mobile.studio.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class CoreMigrationTest {
    private val models = listOf(
        ModelChoice(Agent.CODEX,"gpt-6.3-astra","GPT 6.3 Astra",true,listOf("low","high")),
        ModelChoice(Agent.CLAUDE,"claude-sonnet-4-6","Claude Sonnet 4.6"),
        ModelChoice(Agent.OPENCODE,"partner/orbit-2.1","Orbit 2.1"),
        ModelChoice(Agent.AGY,"gemini-neon","Gemini Neon")
    )

    @Test fun sameIntentAcrossLanguagesAndCatalogs() {
        assertEquals(TeamRequest("gpt-6.3-astra","low"),modelDirective("GPT 6.3 low ile tekrar dene", models)?.request)
        assertEquals(Agent.CLAUDE,modelDirective("Run Sonnet 4.6 as a worker: review",models)?.agent)
        assertEquals("partner/orbit-2.1",modelDirective("Orbit 2.1 çalıştır",models)?.request?.model)
        assertEquals("gemini-neon",modelDirective("please use Gemini Neon",models)?.request?.model)
    }
    @Test fun ambiguousNamesNeverSelectDefaultOrParent() {
        val choices = models + ModelChoice(Agent.OPENCODE,"outside/gpt-6.3-x","GPT 6.3 X")
        assertThrows(IllegalArgumentException::class.java) { modelDirective("GPT 6.3 dene",choices,Agent.CODEX) }
        assertEquals("gpt-6.3-astra",modelDirective("Codex GPT 6.3 dene",choices)?.request?.model)
    }
    @Test fun exactIdOutranksAnotherProvidersLabel() {
        val choices = models + ModelChoice(Agent.AGY,"other","partner/orbit-2.1")
        assertEquals(Agent.OPENCODE,modelDirective("partner/orbit-2.1 çalışsın",choices)?.agent)
    }
    @Test fun quotationsAndNegationsAreInert() {
        listOf("GPT 6.3 çalıştırma", "Don't run GPT 6.3", "> Run Orbit 2.1", "“Orbit 2.1 çalıştır”").forEach {
            assertNull(modelDirective(it, models))
        }
    }
    @Test fun interruptedStreamRestoresOnlyVisibleState() {
        val input = ChatMessage("abc","assistant","partial",thinkingText="discard",isStreaming=true,
            isThinkingActive=true,tools=listOf(ToolActivityItem("a","operation")),totalTokens=45,
            images=listOf(AttachedImage("i","a","image/png","YQ==")))
        val saved = MessageCodec.decode(MessageCodec.encode(input))
        assertFalse(saved.isStreaming || saved.isThinkingActive)
        assertEquals("interrupted",saved.tools.single().status)
        assertEquals("",saved.thinkingText)
        assertEquals(45L,saved.totalTokens)
        assertEquals("partial",saved.text)
        assertArrayEquals(byteArrayOf(97),saved.images.single().previewBytes)
    }
    @Test fun repeatedUsageEventsDoNotChargeContextOrDoubleCount() {
        val snap = WorkspaceRuntimeSnapshot("w",messages=listOf(ChatMessage("id","assistant")),
            contextUsedTokens=52000,sessionTotalTokens=100)
        val result = snap.withReportedUsage(20,4,24).withReportedUsage(20,4,24).withReportedUsage(10,0,10)
        assertEquals(124L,result.sessionTotalTokens)
        assertEquals(52000L,result.contextUsedTokens)
        assertEquals(24L,result.messages.last().totalTokens)
    }
    @Test fun retryKeepsThePreviousTask() {
        assertEquals("analiz et",trialTask("GPT 6.3 low ile tekrar dene","analiz et"))
        assertNotEquals("/new",trialTask("GPT 6.3 low ile tekrar dene","/new"))
    }
    @Test fun projectRenamePreservesRoomsAndNotesWithoutMerging() {
        val original = StudioData(listOf(Room("a","alpha"),Room("b","beta")), "a").note("alpha","memo")
        val moved = original.moveProject("alpha","new")
        assertEquals("new", moved.room()?.project)
        assertEquals(listOf("memo"),moved.memory["new"])
        assertFalse("alpha" in moved.memory)
        assertThrows(IllegalArgumentException::class.java) { moved.moveProject("new","beta") }
        val kept = moved.forgetProjects(setOf("new"))
        assertEquals("b", kept.current)
        assertTrue(kept.memory.isEmpty())
        assertNotNull(kept.forgetProjects(setOf("beta")).room())
    }
    @Test fun workspaceImportPreservesLegacyAndUnknownFields() {
        val dir = Files.createTempDirectory("migrate").toFile()
        try {
            val old = File(dir,"old")
            val dest = File(dir,"studio/current")
            old.writeText("""{"activeProviderId":"codex","extra":42}""")
            val journal = WorkspaceJournal(dest,old) { fail() }
            assertEquals("codex",journal.read().activeProviderId)
            assertTrue(dest.readText().contains("\"extra\":42"))
            journal.update { it.copy(activeProviderId="claude") }
            assertEquals("claude",WorkspaceJournal(dest,old) { fail() }.read().activeProviderId)
            assertTrue(old.readText().contains("codex"))
        } finally { dir.deleteRecursively() }
    }
    @Test fun damagedWorkspaceIsNotOverwritten() {
        val dir = Files.createTempDirectory("migrate").toFile()
        try {
            val old = File(dir,"old").apply { writeText("{") }
            val target = File(dir,"new")
            var warnings = 0
            val journal = WorkspaceJournal(target,old) { warnings++ }
            journal.read()
            journal.update { it }
            assertEquals(2,warnings)
            assertFalse(target.exists())
            assertEquals("{",old.readText())
        } finally { dir.deleteRecursively() }
    }
}
