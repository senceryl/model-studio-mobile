package com.modelstudio.mobile

import com.modelstudio.mobile.runtime.*
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StorageRecoveryTest {
    @get:Rule val root = TemporaryFolder()

    @Test fun legacyWorkspaceAndUnknownKeysSurviveAndBackupIsReadable() {
        val file = root.newFile().apply { writeText("""{"defaultWorkspace":"original","future":1}""") }
        var warnings = 0
        val journal = WorkspaceJournal(file) { warnings++ }
        assertFalse(journal.read().remoteInBackground)
        journal.update { it.copy(defaultWorkspace = "new") }
        assertTrue(file.readText().contains("\"future\":1"))
        file.writeText("{")
        assertEquals("original",journal.read().defaultWorkspace)
        assertTrue(warnings > 0)
        journal.update { it.copy(showTokenUsage = false) }
        assertEquals("original",journal.read().defaultWorkspace)
        assertFalse(journal.read().showTokenUsage)
    }

    @Test fun brokenWorkspaceAndMcpAreNeverOverwrittenByDefaults() {
        val file = root.newFile().apply { writeText("partial") }
        val journal = WorkspaceJournal(file) {}
        journal.update { it.copy(defaultWorkspace = "discard") }
        assertEquals("partial",file.readText())
        val mcp = McpRepository(file,Json)
        assertTrue(mcp.importMcpConfigJson("""{"mcpServers":{"sample":{"command":"echo"}}}""").isFailure)
        assertEquals("partial",file.readText())
    }

    @Test fun unreadableFullTranscriptFallsBackToCompact() {
        val dir = root.newFolder("brain","id",".system_generated","logs")
        dir.resolve("transcript.jsonl").writeText("""{"type":"USER_INPUT","content":"saved"}""")
        dir.resolve("transcript_full.jsonl").writeText("{")
        val archive = TranscriptArchive(root.root)
        assertEquals("saved",archive.loadConversationHistory("id").single().text)
        assertTrue(archive.loadConversationHistory("../brain/id").isEmpty())
    }
}
