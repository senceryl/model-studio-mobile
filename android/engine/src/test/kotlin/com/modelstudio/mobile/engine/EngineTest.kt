package com.modelstudio.mobile.engine

import com.modelstudio.mobile.data.AttachedImage
import com.modelstudio.mobile.data.QueuedPromptItem
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class EngineTest {
    private fun item(id: String) = QueuedPromptItem(id, "question", providerId = "codex", sessionId = "one")

    @Test fun ownerAndTurnAreCheckedBeforeRemoval() {
        val q = PromptQueue()
        assertTrue(q.add("a", item("1")))
        assertTrue(q.add("a", item("2")))
        assertNull(q.claim("b","codex","one"))
        assertNull(q.claim("a","claude","one"))
        assertNull(q.claim("a","codex","two"))
        assertEquals("1", q.claim("a","codex","one")?.id)
        assertNull(q.claim("a","codex","one"))
        assertEquals(2, q.snapshot().getValue("a").size)
        q.settle("a", true)
        assertEquals("2", q.claim("a","codex","one")?.id)
        q.settle("a", true)
        assertTrue(q.snapshot().isEmpty())
    }

    @Test fun failedAndRestoredTurnsRequireReview() {
        val q = PromptQueue()
        q.add("a", item("1"))
        q.claim("a","codex","one")
        q.settle("a", false)
        assertNull(q.claim("a","codex","one"))
        assertNull(q.claim("a","claude","one","1"))
        assertNotNull(q.claim("a","codex","one","1"))
        val restored = PromptQueue(q.snapshot())
        assertNull(restored.claim("a","codex","one"))
        assertNotNull(restored.claim("a","codex","one","1"))
    }

    @Test fun boundedAndDeduplicated() {
        val q = PromptQueue()
        repeat(50) { assertTrue(q.add("a", item("$it"))) }
        assertFalse(q.add("a", item("51")))
        assertFalse(q.add("b", item("1")))
        assertFalse(q.add("b", item("52").copy(text="x".repeat(100001))))
        q.prioritize("a","25")
        assertEquals("25", q.visible("a").first().id)
    }

    @Test fun journalSurvivesRestartAndCorruptionIsNotOverwritten() {
        val dir = Files.createTempDirectory("queue").toFile()
        try {
            val file = dir.resolve("journal")
            val journal = QueueJournal(file)
            val img = AttachedImage("i","x","image/jpeg","AQI=",byteArrayOf(1,2))
            journal.write(mapOf("a" to listOf(item("x").copy(images = listOf(img)))))
            assertArrayEquals(img.previewBytes, journal.read().getValue("a").single().images.single().previewBytes)
            journal.write(emptyMap())
            assertTrue(journal.read().isEmpty())
            file.writeText("{")
            assertTrue(runCatching { journal.read() }.isFailure)
            assertEquals("{", file.readText())
        } finally { dir.deleteRecursively() }
    }

    @Test fun transportCapabilitiesStaySeparate() {
        val r = RuntimeRegistry.studio
        assertTrue(r.resolve("codex").capabilities.resume)
        assertFalse(r.resolve("codex", true).capabilities.fileEditing)
        assertTrue(r.resolve("opencode").capabilities.requiresHistory)
        assertTrue(runCatching { r.resolve("team", true) }.isFailure)
    }

    @Test fun taskOrderingAndBadPlans() {
        val graph = TaskGraph(listOf(TaskNode("a",emptyList()), TaskNode("b",listOf("a")), TaskNode("c",emptyList())))
        assertEquals(listOf("a","c"), graph.ready(emptySet(),emptySet()))
        assertEquals(listOf("b"), graph.ready(setOf("a"),setOf("c")))
        assertTrue(runCatching { TaskGraph(listOf(TaskNode("a", listOf("b")))) }.isFailure)
        assertTrue(runCatching { TaskGraph(listOf(TaskNode("a", listOf("a")))) }.isFailure)
        assertTrue(runCatching { TaskGraph(List(9) { TaskNode("$it", emptyList()) }) }.isFailure)
    }

    @Test fun deviceLimits() {
        val budget = DeviceBudget(false,false,false,8)
        assertEquals(2, budget.workers)
        assertEquals(1, budget.copy(powerSave = true).workers)
        assertEquals(1, budget.copy(lowMemory = true).workers)
        assertEquals(1, budget.copy(thermalPressure = true).workers)
    }

    @Test fun retryOnlyBeforeConnection() = kotlinx.coroutines.test.runTest {
        var tries = 0
        val result = connectWithRecovery {
            if (++tries < 3) throw java.net.ConnectException()
            "ok"
        }
        assertEquals("ok", result)
        assertEquals(3, tries)
        tries = 0
        runCatching { connectWithRecovery { tries++; throw java.net.SocketTimeoutException() } }
        assertEquals(1, tries)
        tries = 0
        runCatching { connectWithRecovery { tries++; throw java.net.UnknownHostException() } }
        assertEquals(3, tries)
    }

    @Test fun turnHistoryPreservesNewerEventsAndMarksInterrupted() {
        val history = TurnHistory { 1L }
        val id = history.start("a", "claude")
        val saved = history.records.value
        val next = TurnHistory { 2L }
        val latest = next.start("b","codex")
        next.restore(saved)
        next.finish(latest,Phase.COMPLETED)
        next.finish(id,Phase.COMPLETED)
        assertEquals(listOf(Phase.COMPLETED,Phase.INTERRUPTED), next.records.value.map { it.phase })
        next.forget("a")
        assertEquals(1, next.records.value.size)
    }

    @Test fun contextIsBoundedOrderedAndRedacted() {
        val recent = (12 downTo 1).asSequence().map { HistoryEntry("user", "secret-$it!") }
        val text = ConversationContext.handoff(recent) { it.replace("secret","clean") }
        assertFalse(text.contains("secret"))
        assertFalse(text.contains("clean-2!"))
        assertTrue(text.indexOf("clean-3!") in 1 until text.indexOf("clean-12!"))
    }

    @Test fun draftBindingCannotMoveRestoredMessages() {
        val q = PromptQueue()
        q.add("a", item("1").copy(sessionId = null))
        val restored = PromptQueue(q.snapshot())
        restored.bindDraft("a","codex","two")
        assertNull(restored.visible("a").first().sessionId)
        q.bindDraft("a","codex","two")
        assertNotNull(q.claim("a","codex","two"))
    }
}
