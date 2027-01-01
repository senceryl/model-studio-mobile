package com.modelstudio.mobile

import com.modelstudio.mobile.data.ChatMessage
import com.modelstudio.mobile.runtime.AutomationScheduler
import com.modelstudio.mobile.runtime.ScheduledAutomation
import com.modelstudio.mobile.runtime.SessionHandoffManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AutomationAndHandoffTest {
    private val key = javax.crypto.KeyGenerator.getInstance("AES").generateKey()
    private val cipher = com.modelstudio.mobile.runtime.AesGcmMessageCipher { key }
    @Test
    fun automationSchedulerPersistsEvaluatesDueAndRecordsRedactedRuns() {
        val dir = java.nio.file.Files.createTempDirectory("auto-sched-test").toFile()
        try {
            val file = File(dir, "automations.json")
            var now = 1_700_000_000_000L
            var charging = false
            val scheduler = AutomationScheduler(file, cipher, clock = { now }, isCharging = { charging })

            val saved = scheduler.upsert(
                ScheduledAutomation(
                    id = "daily-audit",
                    name = "Daily Health Check",
                    cron = "*/5 * * * *",
                    workspace = "/projects/app",
                    providerId = "codex",
                    prompt = "Run unit tests and summarize failures",
                    requireCharging = true,
                )
            )
            assertTrue(saved.nextRunMs > now)
            assertTrue(scheduler.dueTasks(now).isEmpty())

            // Advance past next trigger while NOT charging -> skipped
            now = saved.nextRunMs + 1000L
            assertTrue(scheduler.dueTasks(now).isEmpty())

            // Plug in charger -> due!
            charging = true
            val due = scheduler.dueTasks(now)
            assertEquals(1, due.size)
            assertEquals("daily-audit", due.first().id)

            kotlinx.coroutines.runBlocking {
                scheduler.execute("daily-audit", saved.nextRunMs) { "Used key sk-proj-1234567890abcdef successfully" }
            }
            assertFalse(file.readText().contains("Run unit tests"))
            val history = scheduler.history.value
            assertEquals(1, history.size)
            assertFalse(history[0].summary.contains("sk-proj-"))
            assertTrue(history[0].summary.contains("[REDACTED]"))

            // Reload from disk into a fresh scheduler instance
            val reloaded = AutomationScheduler(file, cipher, clock = { now }, isCharging = { true })
            assertEquals(1, reloaded.tasks.value.size)
            assertEquals("COMPLETED", reloaded.tasks.value.first().lastStatus)
            assertEquals(1, reloaded.history.value.size)

            reloaded.setEnabled("daily-audit", false)
            assertFalse(reloaded.tasks.value.first().enabled)
            assertEquals(0L, reloaded.tasks.value.first().nextRunMs)

            reloaded.delete("daily-audit")
            assertTrue(reloaded.tasks.value.isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun automationSchedulerRejectsInvalidCronExpression() {
        val dir = java.nio.file.Files.createTempDirectory("auto-bad-cron").toFile()
        try {
            val scheduler = AutomationScheduler(File(dir, "a.json"), cipher)
            scheduler.upsert(ScheduledAutomation(name = "Bad", cron = "not a cron", workspace = "/w", prompt = "hi"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun sessionHandoffRedactsSecretsAndRoundTripsCleanly() {
        val messages = listOf(
            ChatMessage(id = "1", role = "user", text = "Test with OPENAI_API_KEY=sk-proj-1234567890abcdefghij"),
            ChatMessage(id = "2", role = "assistant", text = "Checked ghp_" + "1234567890".repeat(3) + " and fixed build."),
        )
        val bundle = SessionHandoffManager.exportBundle(
            sessionId = "sid-77",
            title = "Bearer mysecrettokenvalue999 Fix",
            workspacePath = "/data/projects/demo-app",
            gitBranch = "feature/r8",
            gitCommit = "deadbeef",
            providerId = "claude",
            modelId = "claude-opus-4-7",
            effort = "high",
            messages = messages,
        )
        assertFalse(bundle.contains("sk-proj-"))
        assertFalse(bundle.contains("ghp_12345"))
        assertFalse(bundle.contains("mysecrettokenvalue999"))
        assertTrue(bundle.contains("[REDACTED]"))

        val (payload, restored) = SessionHandoffManager.importBundle(bundle)
        assertEquals("sid-77", payload.sessionId)
        assertEquals("demo-app", payload.workspaceName)
        assertEquals("feature/r8", payload.gitBranch)
        assertEquals("claude", payload.providerId)
        assertEquals(2, restored.size)
        assertEquals("user", restored[0].role)
        assertEquals("assistant", restored[1].role)
    }

    @Test fun largeHandoffsUseTheFilePathAndRejectMalformedInput() {
        val bundle = SessionHandoffManager.exportBundle(
            "sid", "title", "/local/project", "", "", "codex", "test", "auto",
            (1..9).map { ChatMessage("$it", "user", "ğ".repeat(24_000)) },
        )
        assertTrue(bundle.length > SessionHandoffManager.MAX_CLIPBOARD_CHARS)
        val text = SessionHandoffManager.readFile(bundle.byteInputStream())
        assertEquals(bundle, text)
        assertEquals(9, SessionHandoffManager.importBundle(text).second.size)
        val malformed = byteArrayOf(0xC3.toByte(), 0x28)
        assertTrue(runCatching { SessionHandoffManager.readFile(malformed.inputStream()) }.isFailure)
        val original = SessionHandoffManager.importBundle(text).first
        val envelope = com.modelstudio.mobile.engine.SessionHandoffCodec.encode(
            original.copy(messages = List(121) { original.messages[0].copy(text = "too many") }),
        )
        assertTrue(runCatching { SessionHandoffManager.importBundle(envelope) }.isFailure)
    }
}
