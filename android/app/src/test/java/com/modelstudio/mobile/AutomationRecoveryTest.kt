package com.modelstudio.mobile

import com.modelstudio.mobile.runtime.*
import com.modelstudio.mobile.studio.Agent
import com.modelstudio.mobile.viewmodel.automationTarget
import kotlinx.coroutines.*
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.crypto.KeyGenerator

class AutomationRecoveryTest {
    @get:Rule val folder = TemporaryFolder()
    private val file get() = File(folder.root, "tasks")
    private var now = 1_700_000_000_000L
    private val key = KeyGenerator.getInstance("AES").generateKey()
    private val cipher = AesGcmMessageCipher { key }
    private fun scheduler() = AutomationScheduler(file, cipher, clock = { now })
    private fun task() = ScheduledAutomation("daily", "daily", "* * * * *",
        folder.root.canonicalPath, "agy", "private task")

    @Test fun oneShotSurvivesRestartAndCannotReplayAfterItsClaim() = runBlocking {
        val once = task().copy(cron = "", onceAtMs = now + 45_000, catchUp = true,
            providerId = "codex", model = "fixture", effort = "high")
        scheduler().upsert(once)
        val s = scheduler()
        assertTrue(s.dueTasks().isEmpty())
        assertFalse(s.execute(once.id, once.onceAtMs) { error("early") })
        now = once.onceAtMs + 600_000
        assertEquals(once.onceAtMs, s.dueTasks().single().nextRunMs)
        assertTrue(s.execute(once.id, once.onceAtMs) {
            assertEquals("fixture", it.model)
            assertEquals("high", it.effort)
            assertEquals("codex", it.providerId)
            assertTrue(s.dueTasks().isEmpty())
            assertEquals("RUNNING", s.history.value.single().status)
            "success"
        })
        val fresh = scheduler()
        val saved = fresh.tasks.value.single()
        assertFalse(saved.enabled)
        assertEquals(0L, saved.nextRunMs)
        assertEquals("COMPLETED", saved.lastStatus)
        assertFalse(fresh.execute(once.id, once.onceAtMs) { error("replay") })
        assertEquals(1, fresh.history.value.size)
    }

    @Test fun cancelledOneShotLeavesNoRunningMarkerOrFutureAlarm() = runBlocking {
        val s = scheduler()
        val task = s.upsert(task().copy(cron = "", onceAtMs = now + 1000))
        now = task.onceAtMs
        val running = CompletableDeferred<Unit>()
        val job = launch { s.execute(task.id, now) { running.complete(Unit); awaitCancellation() } }
        running.await()
        job.cancelAndJoin()
        val fresh = scheduler()
        assertEquals("CANCELLED", fresh.tasks.value.single().lastStatus)
        assertEquals("CANCELLED", fresh.history.value.single().status)
        assertTrue(fresh.dueTasks().isEmpty())
        assertFalse(fresh.tasks.value.single().enabled)
        assertEquals(0L, fresh.tasks.value.single().nextRunMs)
    }

    @Test fun chargingOneShotCanBeDeletedWhileRunningWithoutRestoringTheTask() = runBlocking {
        var charging = false
        val s = AutomationScheduler(file, cipher, clock = { now }, isCharging = { charging })
        val task = s.upsert(task().copy(cron = "", onceAtMs = now + 5000, requireCharging = true))
        now = task.onceAtMs
        assertTrue(s.dueTasks().isEmpty())
        assertFalse(s.execute(task.id, now) { error("requires charging") })
        charging = true
        assertEquals(task.id, s.dueTasks().single().id)
        val running = CompletableDeferred<Unit>()
        val job = launch { s.execute(task.id, now) { running.complete(Unit); awaitCancellation() } }
        running.await()
        s.delete(task.id)
        job.cancelAndJoin()
        val fresh = scheduler()
        assertTrue(fresh.tasks.value.isEmpty())
        assertEquals("CANCELLED", fresh.history.value.single().status)
    }

    @Test fun pastAndExpiredOneShotAreRejected() = runBlocking {
        val s = scheduler()
        for (time in listOf(-1L, now - 1, now)) {
            assertTrue(runCatching { s.upsert(task().copy(cron = "", onceAtMs = time)) }.isFailure)
        }
        assertTrue(s.tasks.value.isEmpty())
        val trigger = s.upsert(task().copy(cron = "", onceAtMs = now + 10))
        now = trigger.onceAtMs + 600_000
        assertFalse(s.execute(trigger.id, trigger.onceAtMs) { error("missed") })
        assertEquals("MISSED", s.history.value.single().status)
        assertTrue(runCatching { s.setEnabled(trigger.id, true) }.isFailure)
        assertFalse(s.tasks.value.single().enabled)
    }

    @Test fun deferredInitializationPreservesEncryptedTasksAndDoesNotReplayInterruptedWork() = runBlocking {
        val task = scheduler().upsert(task())
        val alarms = mutableListOf<Long?>()
        val fresh = AutomationScheduler(file, cipher, clock = { now }, loadImmediately = false, alarm = { alarms += it })
        assertTrue(alarms.isEmpty())
        assertTrue(fresh.tasks.value.isEmpty())
        fresh.reschedule()
        assertEquals(task, fresh.tasks.value.single())
        assertEquals(task.nextRunMs, alarms.last())
        assertTrue(fresh.execute(task.id, null) {
            fresh.ensureLoaded()
            fresh.reschedule()
            assertEquals("RUNNING", fresh.history.value.single().status)
            "ok"
        })
        assertEquals("COMPLETED", scheduler().history.value.single().status)
    }

    @Test fun backgroundTargetHasNoChatInputs() {
        val saved = task()
        val target = automationTarget(saved)
        assertEquals(Agent.AGY, target.agent)
        assertEquals(folder.root.canonicalFile, target.folder)
        assertEquals("private task", target.prompt)
        for (invalid in listOf(saved.copy(providerId = "unknown"), saved.copy(providerId = "team"),
            saved.copy(workspace = File(folder.root, "gone").path))) {
            assertTrue(runCatching { automationTarget(invalid) }.isFailure)
        }
    }

    @Test fun duplicateTriggersExecuteOnceAndOnlyAfterPersistentClaim() = runBlocking {
        val scheduler = scheduler()
        val due = scheduler.upsert(task()).nextRunMs
        now = due
        var calls = 0
        val jobs = List(3) { async {
            scheduler.execute("daily", due) {
                calls++
                assertEquals("RUNNING", scheduler.history.value.single().status)
                assertTrue(scheduler.dueTasks().isEmpty())
                delay(20)
                "done"
            }
        } }
        assertEquals(1, jobs.awaitAll().count { it })
        assertEquals(1, calls)
        assertEquals("COMPLETED", scheduler.history.value.single().status)
        assertEquals("done", scheduler().history.value.single().summary)
    }

    @Test fun skipCatchupAndManualRunRespectNextOccurrence() = runBlocking {
        val first = scheduler()
        now = first.upsert(task()).nextRunMs + 400_000
        val restored = scheduler()
        val due = restored.dueTasks().single().nextRunMs
        assertFalse(restored.execute("daily", due) { fail("late"); "late" })
        assertEquals("MISSED", restored.history.value.last().status)
        val next = restored.upsert(task().copy(catchUp = true)).nextRunMs
        now = next + 800_000
        assertTrue(restored.execute("daily", next) { "one" })
        val saved = restored.tasks.value.single().nextRunMs
        assertTrue(saved > now)
        assertFalse(restored.execute("daily", null) { error("offline") })
        assertEquals(saved, restored.tasks.value.single().nextRunMs)
        assertEquals("FAILED", restored.history.value.last().status)
    }

    @Test fun cancellationDoesNotReportSuccess() = runBlocking {
        val s = scheduler()
        s.upsert(task())
        val running = CompletableDeferred<Unit>()
        val job = launch { s.execute("daily", null) { running.complete(Unit); awaitCancellation() } }
        running.await()
        job.cancelAndJoin()
        assertEquals("CANCELLED", scheduler().history.value.single().status)
    }

    @Test fun plaintextUpgradeIsAtomicAndRecoversInterruptedRuns() {
        val old = AutomationStoreData(listOf(task().copy(lastStatus = "RUNNING")),
            listOf(AutomationRunRecord("daily", "daily", now, "QUEUED", "x")))
        file.writeText(Json.encodeToString(old))
        val raw = file.readBytes()
        val broken = AutomationScheduler(file, AesGcmMessageCipher { error("locked") })
        assertNotNull(broken.error.value)
        assertTrue(runCatching { broken.upsert(task()) }.isFailure)
        assertArrayEquals(raw, file.readBytes())
        val fixed = scheduler()
        assertEquals("INTERRUPTED", fixed.history.value.single().status)
        assertTrue(MessageCipher.hasMagicHeader(file.readBytes()))
        assertEquals("private task", scheduler().tasks.value.single().prompt)
        assertFalse(file.readText().contains("private task"))
    }

    @Test fun failedSaveNeverPublishesInvalidState() {
        val failing = AutomationScheduler(file, AesGcmMessageCipher { error("device locked") })
        assertTrue(runCatching { failing.upsert(task()) }.isFailure)
        assertTrue(failing.tasks.value.isEmpty())
        assertFalse(file.exists())
        assertNotNull(failing.error.value)
    }

    @Test fun alarmCancelsOnStopAndUnknownChargingBlocksRuns() = runBlocking {
        val signals = mutableListOf<Long?>()
        val s = AutomationScheduler(file, cipher, clock = { now }, alarm = { signals.add(it) })
        val saved = s.upsert(task().copy(requireCharging = true))
        assertEquals(saved.nextRunMs, signals.last())
        now = saved.nextRunMs
        assertTrue(s.dueTasks().isEmpty())
        assertTrue(runCatching { s.execute(saved.id, null) { "unexpected" } }.isFailure)
        s.stopTicker()
        assertNull(signals.last())
        s.reschedule()
        assertNotNull(signals.last())
        s.delete("daily")
        assertNull(signals.last())
    }

    @Test fun networkConditionsGateDueAndManualExecution() = runBlocking {
        var net = "none"
        val s = AutomationScheduler(file, cipher, clock = { now }, network = { net })
        val anyTask = s.upsert(task().copy(id = "any-net", requireNetwork = "any"))
        val wifiTask = s.upsert(task().copy(id = "wifi-net", requireNetwork = "unmetered"))
        assertTrue(runCatching { s.upsert(task().copy(id = "bad-net", requireNetwork = "satellite")) }.isFailure)
        now = maxOf(anyTask.nextRunMs, wifiTask.nextRunMs)

        assertTrue(s.dueTasks().isEmpty())
        assertTrue(runCatching { s.execute("any-net", null) { "unexpected" } }.isFailure)
        assertTrue(runCatching { s.execute("wifi-net", null) { "unexpected" } }.isFailure)

        net = "any"
        assertEquals(listOf("any-net"), s.dueTasks().map { it.id })
        assertTrue(runCatching { s.execute("wifi-net", null) { "unexpected" } }.isFailure)

        net = "unmetered"
        assertEquals(setOf("any-net", "wifi-net"), s.dueTasks().map { it.id }.toSet())
        assertTrue(s.execute("wifi-net", wifiTask.nextRunMs) { "ran on wifi" })
        assertEquals("COMPLETED", scheduler().tasks.value.first { it.id == "wifi-net" }.lastStatus)
    }
}
