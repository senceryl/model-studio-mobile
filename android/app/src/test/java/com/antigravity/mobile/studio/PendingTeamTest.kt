package com.antigravity.mobile.studio

import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test

class PendingTeamTest {
    private val leader = Agent.CODEX
    private val room = Room(
        id = "r1",
        project = "demo",
        title = "Görev",
        leader = leader,
        team = true,
        mode = Delegation.AUTO,
        paid = true,
        limit = "2",
        spent = 500,
        pending = "Fix Bearer abcdef123456 issue",
        pendingFiles = mapOf("notes.txt" to "safe context", "bad.txt" to "token=xyz987"),
        imageKeys = listOf("11111111-1111-1111-1111-111111111111", "../bad"),
        draftAnswer = "Draft Bearer abcdef123456",
        requireTeam = true,
        board = listOf(
            TeamTask("a", Agent.CLAUDE, "Check code", status = "completed", report = "Partial Bearer abcdef123456 done"),
            TeamTask("b", Agent.AGY, "Run tests", status = "running"),
            TeamTask("c", Agent.OPENCODE, "Error task", status = "failed", report = "token=xyz987 failed"),
        ),
        messages = listOf(Entry("Sen", "Fix issue")),
        proposals = listOf(
            Edit("src/A.kt", "old", "new", "Codex"),
            Edit("../escape.kt", null, "x", "Codex"),
            Edit("src/secret.kt", null, "Bearer abcdef123456", "Codex"),
            Edit("src/partial.kt", PARTIAL_TEXT + "\nold", "new", "Codex"),
        ),
        finalReview = false,
        failed = setOf(leader),
        attached = setOf("notes.txt"),
    )

    @Test fun preserveKeepsHistorySnapshotsRunAndClearsActiveState() {
        val preserved = room.preserveInterruptedRun()
        assertEquals(room.id, preserved.id)
        assertEquals(room.project, preserved.project)
        assertEquals(room.title, preserved.title)
        assertEquals(room.messages.first(), preserved.messages.first())
        val appended = preserved.messages.drop(room.messages.size)
        assertTrue(appended.isNotEmpty())
        val joined = appended.joinToString("\n") { it.text }
        assertTrue(joined.contains("Draft [gizli]"))
        assertTrue(joined.contains("Partial [gizli]"))
        assertTrue(joined.contains("Run tests"))
        assertTrue(joined.contains("Error task"))
        assertTrue(joined.contains("Başarısız ajanlar: Codex"))
        assertFalse(joined.contains("abcdef123456"))
        assertFalse(joined.contains("xyz987"))
        assertEquals(listOf(Edit("src/A.kt", "old", "new", "Codex")), preserved.proposals)
        assertEquals("", preserved.pending)
        assertFalse(preserved.finalReview)
        assertTrue(preserved.board.isEmpty())
        assertEquals("", preserved.draftAnswer)
        assertTrue(preserved.pendingFiles.isEmpty())
        assertTrue(preserved.imageKeys.isEmpty())
        assertFalse(preserved.requireTeam)
        assertTrue(preserved.failed.isEmpty())
        assertEquals(0L, preserved.runTokens)
        assertEquals(0L, preserved.runCost)
        assertEquals("2", preserved.limit)
        assertEquals(500L, preserved.spent)
        assertTrue(preserved.paid)
        assertEquals(leader, preserved.leader)
        val json = studioJson.encodeToString(preserved)
        assertTrue(json.contains("interruptedRun"))
        assertFalse(json.contains("abcdef123456"))
        assertFalse(json.contains("xyz987"))
    }

    @Test fun restoreRetriesSnapshotAfterLaterMessagesWithoutOverwritingLaterState() {
        val preserved = room.preserveInterruptedRun()
        val later = preserved.copy(
            leader = Agent.CLAUDE,
            messages = preserved.messages + Entry("Sen", "Later question"),
            limit = "10",
            spent = 900,
            paid = false,
            runTokens = 77,
            runCost = 88,
            proposals = listOf(Edit("src/Later.kt", null, "later", "Claude")),
            mail = listOf(TeamMessage("Sen", Agent.CLAUDE, "later note")),
        )
        val decoded = studioJson.decodeFromString<Room>(studioJson.encodeToString(later))
        assertNotNull(decoded.interruptedRun)
        val restored = decoded.restoreInterruptedRun()
        assertEquals("Fix [gizli]", restored.pending)
        assertEquals(Agent.CLAUDE, restored.leader)
        assertEquals(later.messages, restored.messages)
        assertEquals("10", restored.limit)
        assertEquals(900L, restored.spent)
        assertFalse(restored.paid)
        assertEquals(77L, restored.runTokens)
        assertEquals(88L, restored.runCost)
        assertEquals(later.mail, restored.mail)
        assertTrue(restored.requireTeam)
        assertFalse(restored.finalReview)
        assertEquals(setOf(leader), restored.failed)
        assertEquals(3, restored.board.size)
        assertEquals(listOf("completed", "failed", "failed"), restored.board.map { it.status })
        assertEquals("Draft [gizli]", restored.draftAnswer)
        assertEquals(listOf("notes.txt"), restored.pendingFiles.keys.toList())
        assertEquals("safe context", restored.pendingFiles["notes.txt"])
        assertEquals(listOf("11111111-1111-1111-1111-111111111111"), restored.imageKeys)
        assertTrue(restored.proposals.any { it.path == "src/A.kt" })
        assertTrue(restored.proposals.any { it.path == "src/Later.kt" })
        assertFalse(restored.proposals.any { it.path == "../escape.kt" })
        assertFalse(restored.proposals.any { it.path == "src/secret.kt" })
        assertFalse(restored.proposals.any { it.path == "src/partial.kt" })
        assertNull(restored.interruptedRun)
        assertEquals(restored, restored.restoreInterruptedRun())
    }

    @Test fun preserveKeepsFinalReviewPendingForRetry() {
        val review = Room(
            id = "review",
            project = "demo",
            pending = "Son inceleme",
            finalReview = true,
            draftAnswer = "draft",
            board = listOf(TeamTask("a", leader, "done", status = "completed", report = "report")),
        )
        val preserved = review.preserveInterruptedRun()
        assertEquals("", preserved.pending)
        assertFalse(preserved.finalReview)
        assertTrue(preserved.board.isEmpty())
        val restored = preserved.restoreInterruptedRun()
        assertEquals("Son inceleme", restored.pending)
        assertTrue(restored.finalReview)
        assertEquals(listOf("a"), restored.board.map { it.id })
        assertEquals(preserved.messages, restored.messages)
    }

    @Test fun preserveIsIdempotentAndSnapshotRoundTripsWithoutRecursion() {
        val once = room.preserveInterruptedRun()
        assertSame(once, once.preserveInterruptedRun())
        val decoded = studioJson.decodeFromString<Room>(studioJson.encodeToString(once))
        assertEquals(once, decoded)
        val restored = decoded.restoreInterruptedRun()
        assertEquals("Fix [gizli]", restored.pending)
    }

    @Test fun noPendingPreserveAndNoSnapshotRestoreAreNoOps() {
        val idle = Room(
            id = "idle",
            project = "demo",
            proposals = listOf(Edit("../bad", null, "x", "x")),
        )
        assertSame(idle, idle.preserveInterruptedRun())
        assertSame(idle, idle.restoreInterruptedRun())
    }

    @Test fun retryNeverRestoresRejectedProposalsOrOverwritesAnActiveTurn() {
        val saved = room.preserveInterruptedRun()
        val after = saved.resolveProposals(saved.proposals.toSet())
        assertTrue(after.restoreInterruptedRun().proposals.isEmpty())
        val active = after.copy(pending="another turn")
        assertSame(active, active.restoreInterruptedRun())
    }
}
