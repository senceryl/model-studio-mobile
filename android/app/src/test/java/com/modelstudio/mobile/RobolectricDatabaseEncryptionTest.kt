package com.modelstudio.mobile

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.modelstudio.mobile.data.ChatMessage
import com.modelstudio.mobile.data.QueuedPromptItem
import com.modelstudio.mobile.engine.Phase
import com.modelstudio.mobile.runtime.AesGcmMessageCipher
import com.modelstudio.mobile.runtime.ConversationDatabase
import com.modelstudio.mobile.runtime.PassthroughMessageCipher
import com.modelstudio.mobile.runtime.SavedChat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import javax.crypto.KeyGenerator

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RobolectricDatabaseEncryptionTest {
    @Test
    fun conversationDatabaseEncryptsBlobsAtRestInRealSqlite() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val dbFile = File(ctx.noBackupFilesDir, "conversations.db")
        dbFile.delete()
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val cipher = AesGcmMessageCipher { key }
        val db = ConversationDatabase(ctx, cipher)
        try {
            val secretPhrase = "ULTRA_SECRET_CONVERSATION_PAYLOAD_9911"
            val chat = SavedChat(
                id = "chat-enc-1",
                workspace = "/ws/enc",
                provider = "codex",
                title = "Encrypted chat",
                messages = listOf(ChatMessage(id = "m1", role = "user", text = secretPhrase)),
                used = 10,
                capacity = 100,
                spent = 10,
                codex = "thr-1",
                claude = null,
            )
            // Run initial queue-v1 migration (verifies no SortedMap/TreeMap serialization crash) before writing
            assertTrue(db.read().isEmpty())
            db.checkpoint(chat, key = "attempt-1", queueId = null, phase = Phase.COMPLETED, first = true, from = 0)
            db.write(mapOf("/ws/enc" to listOf(QueuedPromptItem(id = "q-enc-1", text = "SECRET_QUEUE_ITEM_8822", providerId = "codex"))))

            val rawDbBytes = dbFile.readBytes().decodeToString()
            assertFalse("Raw DB must not contain plaintext message", rawDbBytes.contains(secretPhrase))
            assertFalse("Raw DB must not contain plaintext queue item", rawDbBytes.contains("SECRET_QUEUE_ITEM_8822"))

            val restored = db.load("chat-enc-1")
            assertNotNull(restored)
            assertEquals(secretPhrase, restored?.messages?.firstOrNull()?.text)
            val restoredQueue = db.read()
            assertEquals("SECRET_QUEUE_ITEM_8822", restoredQueue["/ws/enc"]?.firstOrNull()?.text)

            // Rebinding chat ID during an active attempt re-encrypts parts under the new AAD cleanly
            db.checkpoint(
                chat.copy(messages = chat.messages + ChatMessage(id = "m2", role = "assistant", text = "Step 1")),
                key = "attempt-2",
                queueId = null,
                phase = Phase.RUNNING,
                first = true,
                from = 1,
            )
            db.checkpoint(
                chat.copy(
                    id = "chat-enc-rebound",
                    messages = chat.messages + ChatMessage(id = "m2", role = "assistant", text = "Step 1 done"),
                ),
                key = "attempt-2",
                queueId = null,
                phase = Phase.COMPLETED,
                first = false,
                from = 1,
            )
            val rebound = db.load("chat-enc-rebound")
            assertNotNull(rebound)
            assertEquals(2, rebound?.messages?.size)
            assertEquals(secretPhrase, rebound?.messages?.get(0)?.text)
            assertEquals("Step 1 done", rebound?.messages?.get(1)?.text)
        } finally {
            db.close()
            dbFile.delete()
        }
    }

    @Test
    fun conversationDatabaseReadsLegacyPlaintextRowsAfterEnablingEncryption() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val dbFile = File(ctx.noBackupFilesDir, "conversations.db")
        dbFile.delete()
        val legacyDb = ConversationDatabase(ctx, PassthroughMessageCipher)
        val chat = SavedChat(
            id = "chat-legacy-1",
            workspace = "/ws/legacy",
            provider = "claude",
            title = "Legacy",
            messages = listOf(ChatMessage(id = "lm1", role = "user", text = "Plaintext before upgrade")),
            used = 5,
            capacity = 100,
            spent = 5,
            codex = null,
            claude = "cs-1",
        )
        try {
            legacyDb.checkpoint(chat, key = "leg-1", queueId = null, phase = Phase.COMPLETED, first = true, from = 0)
            legacyDb.read()
            legacyDb.write(mapOf("/ws/legacy" to listOf(QueuedPromptItem(id = "queued", text = "v1 prompt", providerId = "claude"))))
            legacyDb.writableDatabase.execSQL("UPDATE chats SET title='Legacy'")
            legacyDb.writableDatabase.version = 1
            legacyDb.close()
            val failed = ConversationDatabase(ctx, AesGcmMessageCipher { error("locked") })
            assertTrue(runCatching { failed.writableDatabase }.isFailure)
            failed.close()

            val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
            val encryptedDb = ConversationDatabase(ctx, AesGcmMessageCipher { key })
            try {
                val restored = encryptedDb.load("chat-legacy-1")
                assertNotNull(restored)
                assertEquals("Plaintext before upgrade", restored?.messages?.firstOrNull()?.text)
                assertEquals("Legacy", encryptedDb.list().single().title)
                assertEquals(2, encryptedDb.readableDatabase.version)
                assertEquals("v1 prompt", encryptedDb.read()["/ws/legacy"]?.single()?.text)
                for (query in listOf("SELECT body FROM parts", "SELECT body FROM pending", "SELECT title FROM chats")) {
                    encryptedDb.readableDatabase.rawQuery(query, null).use {
                        assertTrue(it.moveToFirst())
                        assertTrue(com.modelstudio.mobile.runtime.MessageCipher.hasMagicHeader(it.getBlob(0)))
                    }
                }
            } finally {
                encryptedDb.close()
            }
        } finally {
            dbFile.delete()
        }
    }
}
