package com.modelstudio.mobile

import android.app.Application
import android.app.AlarmManager
import android.os.BatteryManager
import androidx.test.core.app.ApplicationProvider
import com.modelstudio.mobile.data.ChatMessage
import com.modelstudio.mobile.engine.Phase
import com.modelstudio.mobile.runtime.*
import com.modelstudio.mobile.viewmodel.*
import kotlinx.coroutines.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import javax.crypto.KeyGenerator

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RobolectricPersistenceTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val dbFile get() = File(app.noBackupFilesDir, "conversations.db")
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val cipher = AesGcmMessageCipher { key }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @After fun tearDown() {
        scope.cancel()
        android.database.sqlite.SQLiteDatabase.deleteDatabase(dbFile)
    }

    private fun chat(agent: String, count: Int = 3) = SavedChat(
        id = "session-$agent", workspace = "/private/$agent", provider = agent, title = "Turkish İĞ $agent",
        messages = List(count) { ChatMessage("m$it", if (it % 2 == 0) "user" else "assistant", "$agent satır $it") },
        used = 42, capacity = 9000, spent = 35, codex = if (agent == "codex") "thread" else null,
        claude = if (agent == "claude") "remote" else null,
    )

    @Test fun bothProviderHistoriesReopenWithAllPagesAfterColdStart() {
        val chats = listOf(chat("codex", 147), chat("claude", 145))
        ConversationDatabase(app, cipher).use { db ->
            chats.forEach { db.checkpoint(it, it.id, null, Phase.COMPLETED, true, 0) }
        }
        ConversationDatabase(app, AesGcmMessageCipher { key }).use { db ->
            assertEquals(setOf("codex", "claude"), db.list().map { it.providerId }.toSet())
            chats.forEach { source ->
                assertEquals(source.title, db.list().first { it.id == source.id }.title)
                assertEquals(source.messages, db.load(source.id)?.messages)
                assertNull(db.latest(source.workspace, "agy"))
                var page = requireNotNull(db.latestPage(source.workspace, source.provider))
                val all = page.messages.toMutableList()
                while (page.historyOffset > 0) {
                    assertNull(db.earlierPage(source.id, "/other", page.historyOffset, page.messages.first().id))
                    assertNull(db.earlierPage(source.id, source.workspace, page.historyOffset, "stale"))
                    page = requireNotNull(db.earlierPage(source.id, source.workspace, page.historyOffset, page.messages.first().id))
                    all.addAll(0, page.messages)
                }
                assertEquals(source.messages, all)
            }
            db.move("/private/codex", "/new")
            assertNotNull(db.latest("/new", "codex"))
            db.remove(listOf(chats.first().id))
            assertEquals("claude", db.list().single().providerId)
        }
    }

    @Test fun wrongKeyDoesNotOverwriteRecoverableHistory() {
        val saved = chat("codex")
        ConversationDatabase(app, cipher).use { it.checkpoint(saved, "receipt", null, Phase.COMPLETED, true, 0) }
        val other = AesGcmMessageCipher { KeyGenerator.getInstance("AES").generateKey() }
        ConversationDatabase(app, other).use { db ->
            assertTrue(runCatching { db.load(saved.id) }.isFailure)
            assertTrue(runCatching { db.list() }.isFailure)
        }
        ConversationDatabase(app, cipher).use { db -> assertEquals(saved.messages, db.load(saved.id)?.messages) }
    }

    @Test fun damagedBodyIsDetectedAndUnrelatedThreadStillOpens() {
        val saved = chat("claude")
        val valid = chat("codex")
        ConversationDatabase(app, cipher).use { db ->
            for (record in listOf(saved, valid)) db.checkpoint(record, record.id, null, Phase.COMPLETED, true, 0)
            val raw = db.writableDatabase.rawQuery("SELECT body FROM parts WHERE chat=? AND position=0", arrayOf(saved.id)).use {
                assertTrue(it.moveToFirst())
                it.getBlob(0)
            }
            raw[raw.lastIndex] = (raw.last().toInt() xor 1).toByte()
            db.writableDatabase.execSQL("UPDATE parts SET body=? WHERE chat=? AND position=0", arrayOf(raw, saved.id))
            assertTrue(runCatching { db.load(saved.id) }.isFailure)
            assertEquals(valid.messages, db.load(valid.id)?.messages)
        }
    }

    @Test fun scheduledBackgroundAppendCheckpointsCleanlyWithFirstTrue() {
        val initial = chat("codex", count = 2)
        ConversationDatabase(app, cipher).use { db ->
            db.checkpoint(initial, "turn-1", null, Phase.COMPLETED, true, 0)
            val saved = requireNotNull(db.load(initial.id))
            val now = 1_798_778_100_000L
            val appended = saved.messages + listOf(
                ChatMessage(id = "sched-u", role = "user", text = "⏰ Kontrol et", createdAtMs = now),
                ChatMessage(id = "sched-a", role = "assistant", text = "Kontrol edildi", providerLabel = "Codex", originId = "codex", createdAtMs = now),
            )
            // Fresh UUID with first=false must fail (requires an existing RUNNING attempt); first=true appends cleanly.
            assertTrue(runCatching {
                db.checkpoint(saved.copy(messages = appended), "sched-bad", null, Phase.COMPLETED, false, saved.messages.size)
            }.isFailure)
            db.checkpoint(saved.copy(messages = appended, spent = saved.spent + 12L), "sched-ok", null, Phase.COMPLETED, true, 0)
            val reloaded = requireNotNull(db.load(initial.id))
            assertEquals(4, reloaded.messages.size)
            assertEquals("⏰ Kontrol et", reloaded.messages[2].text)
            assertEquals(now, reloaded.messages[2].createdAtMs)
            assertEquals("Kontrol edildi", reloaded.messages[3].text)
            assertEquals(saved.spent + 12L, reloaded.spent)
        }
    }

    @Test fun lockedKeystoreRetriesAfterUnlockWithoutCleartext() {
        var locked = true
        val lockedCipher = AesGcmMessageCipher { if (locked) error("Device locked") else key }
        ConversationDatabase(app, lockedCipher).use { db ->
            val saved = chat("claude")
            assertTrue(runCatching { db.checkpoint(saved, "request", null, Phase.COMPLETED, true, 0) }.isFailure)
            assertTrue(db.list().isEmpty())
            assertFalse(dbFile.readBytes().decodeToString().contains(saved.title))
            locked = false
            db.checkpoint(saved, "request", null, Phase.COMPLETED, true, 0)
            assertEquals(saved.messages, db.load(saved.id)?.messages)
        }
    }

    @Test fun chargeConditionUsesSystemBatteryAndAlarmIsRemovedWhenDisabled() {
        var clock = 1_700_000_000_000L
        val battery = shadowOf(requireNotNull(app.getSystemService(BatteryManager::class.java)))
        val alarms = shadowOf(requireNotNull(app.getSystemService(AlarmManager::class.java)))
        val alarm = AutomationAlarm(app)
        val scheduler = AutomationScheduler(File(app.noBackupFilesDir, "test-alarm"), cipher, clock = { clock },
            isCharging = alarm::charging, alarm = alarm::set)
        val task = scheduler.upsert(ScheduledAutomation(name = "A", cron = "* * * * *", workspace = "/A",
            prompt = "test", requireCharging = true))
        assertNotNull(alarms.peekNextScheduledAlarm())
        clock = task.nextRunMs
        battery.setIsCharging(false)
        assertTrue(scheduler.dueTasks().isEmpty())
        battery.setIsCharging(true)
        assertEquals(task, scheduler.dueTasks().single())
        scheduler.setEnabled(task.id, false)
        assertTrue(scheduler.dueTasks().isEmpty())
        assertNull(alarms.peekNextScheduledAlarm())
    }

    @Test fun launcherAndAuthorizationActionsPreserveTabStateAndDraftIdentity() {
        val container = StudioContainer(app, scope)
        val vm = container.createViewModel()
        try {
            vm.selectTab(IdeTab.SETTINGS)
            vm.setSettingsSubTab(900)
            assertEquals(1, vm.uiState.value.settingsSubTab)
            vm.setWorkspaceSubTab(-10)
            assertEquals(0, vm.uiState.value.workspaceSubTab)
            val before = vm.uiState.value
            vm.focusComposer()
            val focused = vm.uiState.value
            assertEquals(IdeTab.CHAT, focused.activeTab)
            assertEquals(before.focusComposerTrigger + 1, focused.focusComposerTrigger)
            assertEquals(before.draftText, focused.draftText)
            assertEquals(before.activeSessionId, focused.activeSessionId)
            vm.focusComposer()
            assertEquals(focused.focusComposerTrigger + 1, vm.uiState.value.focusComposerTrigger)
            vm.respondToPermission(null, true)
            assertNull(vm.uiState.value.pendingPermission)
            vm.cancelGoogleSignIn()
            assertFalse(vm.uiState.value.authenticating)
            assertFalse(vm.sendPrompt("  ", submitDraft = true))
            vm.screenVisible(false)
            vm.screenVisible(true)
        } finally { container.controlServer.stop() }
    }
}
