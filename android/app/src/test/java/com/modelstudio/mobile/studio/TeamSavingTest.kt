package com.modelstudio.mobile.studio

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class TeamSavingTest {
    @get:Rule val temp = TemporaryFolder()
    private val change = Edit("src/a.txt", null, "结果 ✓", "Codex")
    private val room = Room("first", "demo")
    private fun Room.canSave(write: Boolean = true) = canAutoSave(proposals, listOf(change), write)

    @Test fun permissionIsIndependentOfDelegation() {
        for (mode in Delegation.entries) for (enabled in listOf(true,false)) {
            val current = room.copy(mode = mode, team = enabled)
            assertTrue(current.canSave())
            assertFalse(current.canSave(false))
        }
        for (agent in Agent.entries) {
            assertFalse(agent.allowsTeamWrite("plan"))
            assertFalse(agent.allowsTeamWrite("read-only"))
            assertFalse(agent.allowsTeamWrite("unknown"))
        }
        assertTrue(Agent.CODEX.allowsTeamWrite("workspace-write"))
        assertTrue(Agent.CODEX.allowsTeamWrite("danger-full-access"))
        assertTrue(Agent.CLAUDE.allowsTeamWrite("acceptEdits"))
        assertTrue(Agent.CLAUDE.allowsTeamWrite("bypassPermissions"))
        assertTrue(Agent.AGY.allowsTeamWrite("accept-edits"))
        assertTrue(Agent.AGY.allowsTeamWrite("auto"))
        assertTrue(Agent.OPENCODE.allowsTeamWrite("build"))
        assertTrue(Agent.OPENCODE.allowsTeamWrite("auto"))
    }

    @Test fun noAutoSaveForInterruptedConflictingOrNonProjectWork() {
        assertFalse(room.copy(pending = "retry").canSave())
        assertFalse(room.copy(board = listOf(TeamTask("1",Agent.AGY,"x",status="failed"))).canSave())
        assertFalse(room.copy(project = ".home").canSave())
        assertFalse(room.copy(project = ".projects").canSave())
        assertFalse(room.copy(proposals = listOf(change.copy(after="older"))).canSave())
        assertTrue(room.copy(proposals = listOf(change.copy(path="unrelated"))).canSave())
    }

    @Test fun existingFileNeedsVisibleBaselineAndConcurrentEditWins() {
        val files = ProjectFiles(temp.newFolder())
        val history = TeamChanges(files, File(temp.root,"undo"))
        files.apply(change.copy(after="önce"))
        assertTrue(runCatching { history.apply(listOf(change)) }.isFailure)
        val reviewed = files.forReview(change)
        assertEquals("önce", reviewed.before)
        files.apply(reviewed.copy(after="user"))
        assertTrue(runCatching { history.apply(listOf(reviewed)) }.isFailure)
        assertEquals("user", files.read(change.path))
        history.apply(listOf(files.forReview(change)))
        assertEquals(change.after, files.read(change.path))
        history.undo()
        assertEquals("user", files.read(change.path))
    }

    @Test fun duplicateSaveAndRetryDoNotLoseUndo() {
        val files = ProjectFiles(temp.newFolder())
        val history = TeamChanges(files,File(temp.root,"undo"))
        history.apply(listOf(change))
        history.apply(listOf(change))
        assertEquals(change.after,files.read(change.path))
        history.undo()
        assertNull(files.readIfPresent(change.path))
    }

    @Test fun cliOnlyChangesSurviveWorktreeCleanup() = runBlocking {
        val root = temp.newFolder()
        val spaces = TeamWorkspaces(root,temp.newFolder()) { _,_ -> error("unexpected git") }
        val originals = mapOf("a.txt" to "old","large" to PARTIAL_TEXT+"...")
        File(root,"a.txt").writeText("old")
        val edits = spaces.isolated(originals) { cwd ->
            File(cwd,"a.txt").writeText("new")
            File(cwd,"large").writeText("incomplete")
            File(cwd,"result.txt").writeText("new file")
            File(cwd,"scratch").writeText("scratch")
            File(cwd,".env").writeText("hidden")
            spaces.collectEdits(cwd, originals, Agent.OPENCODE, "result.txt .env")
        }
        assertEquals(setOf("a.txt","result.txt"), edits.map { it.path }.toSet())
        val files = ProjectFiles(root)
        val history = TeamChanges(files,File(temp.root,"undo"))
        history.apply(edits)
        assertEquals("new",files.read("a.txt"))
        assertEquals("new file",files.read("result.txt"))
        history.undo()
        assertEquals("old",files.read("a.txt"))
        assertNull(files.readIfPresent("result.txt"))
    }

    @Test fun malformedOrUnsafeEditsAreReported() {
        val result = parseReply("""{"edits":[{"path":"./ok.kt","content":"new"},{"path":"../bad","content":"no"}]}""",mapOf("ok.kt" to "old"),"Claude")
        assertTrue(result.skippedEdits)
        assertEquals("old",result.edits.single().before)
        assertTrue(parseReply("""{"edits":[{"path":"a","content":"${"中".repeat(22000)}"}]}""",emptyMap(),"a").skippedEdits)
    }
}
