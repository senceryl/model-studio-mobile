package com.modelstudio.mobile.studio

import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RecoveryTest {
    @get:Rule val temp = TemporaryFolder()
    private val files by lazy { ProjectFiles(temp.newFolder()) }
    private val journal get() = File(temp.root, "undo")
    private fun restart() = TeamChanges(ProjectFiles(files.root),journal)
    private val a = Edit("a.txt",null,"one","Codex")
    private val b = Edit("b.txt",null,"two","OpenCode")
    private val next = a.copy(before="one",after="three")
    private fun marker(suffix: String, vararg batch: Edit) =
        File(journal.path + suffix).apply { writeText(studioJson.encodeToString(batch.toList())) }

    @Test fun halfWrittenBatchRestoresOldBytesAndPriorUndo() {
        restart().apply(listOf(a))
        val pending = marker(".pending",next,b)
        files.apply(next)
        restart().recover()
        restart().recover()
        assertFalse(pending.exists())
        assertEquals("one",files.read(a.path))
        assertNull(files.readIfPresent(b.path))
        restart().undo()
        assertNull(files.readIfPresent(a.path))
    }

    @Test fun completeBytesSurviveDeathBeforeJournalPromotion() {
        marker(".pending",a,b)
        files.apply(a)
        files.apply(b)
        restart().recover()
        assertEquals(listOf(a.path,b.path),restart().paths())
        assertEquals("two",files.read(b.path))
        restart().undo()
        assertNull(files.readIfPresent(b.path))
        assertNull(files.readIfPresent(a.path))
    }

    @Test fun interruptedUndoFinishesOnce() {
        restart().apply(listOf(a,b))
        marker(".undoing",a,b)
        files.removeCreated(b)
        restart().recover()
        assertNull(files.readIfPresent(a.path))
        assertFalse(journal.exists())
        restart().apply(listOf(b))
        restart().recover()
        assertEquals("two",files.read(b.path))
    }

    @Test fun recoveryChecksEveryPathBeforeRollingBack() {
        val pending = marker(".pending",a,b)
        files.apply(a)
        files.apply(b.copy(after="edited"))
        assertTrue(runCatching { restart().recover() }.isFailure)
        assertTrue(pending.isFile)
        assertEquals("one",files.read(a.path))
        assertEquals("edited",files.read(b.path))
        assertTrue(runCatching { restart().apply(listOf(next)) }.isFailure)
        assertEquals("one",files.read(a.path))
    }

    @Test fun damagedMarkerIsNeverDiscarded() {
        val pending = marker(".pending",a)
        pending.writeText("[")
        assertTrue(runCatching { restart().apply(listOf(b)) }.isFailure)
        assertEquals("[",pending.readText())
        assertNull(files.readIfPresent(b.path))
    }

    @Test fun threeInterruptedTasksSurviveRestartAndRejection() {
        var r = Room("room","demo",proposals=listOf(a))
        repeat(4) { i ->
            r = r.copy(pending="task$i",board=listOf(TeamTask("1",Agent.AGY,"test",status="running")))
                .preserveInterruptedRun()
        }
        r = studioJson.decodeFromString<Room>(studioJson.encodeToString(r)).resolveProposals(setOf(a))
        for (i in 3 downTo 1) {
            r = r.restoreInterruptedRun()
            assertEquals("task$i",r.pending)
            assertEquals("failed",r.board.single().status)
            assertTrue(r.proposals.isEmpty())
            r = r.withoutRun()
        }
        assertNull(r.interruptedRun)
        assertTrue(r.olderRuns.isEmpty())
    }

    @Test fun shutdownClosesConcurrentProcessesAndRejectsLateStart() {
        val registry = CliProcesses()
        // Local git waits for stdin. No network or account is used.
        fun child() = ProcessBuilder("git","hash-object","--stdin").start()
        val first=child()
        val second=child()
        val late=child()
        try {
            registry.track(first)
            registry.track(second)
            registry.close()
            registry.close()
            assertTrue(runCatching { registry.track(late) }.exceptionOrNull() is kotlinx.coroutines.CancellationException)
            for (p in listOf(first,second,late)) assertTrue(p.waitFor(5,TimeUnit.SECONDS))
        } finally {
            listOf(first,second,late).forEach(::terminate)
        }
    }
}
