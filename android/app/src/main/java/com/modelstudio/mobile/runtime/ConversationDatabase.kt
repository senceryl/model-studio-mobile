package com.modelstudio.mobile.runtime

import android.content.Context
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.modelstudio.mobile.data.*
import com.modelstudio.mobile.engine.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Instant
import java.util.Base64
import kotlinx.serialization.json.Json

internal data class SavedChat(
    val id: String, val workspace: String, val provider: String, val title: String,
    val messages: List<ChatMessage>, val used: Long, val capacity: Long, val spent: Long,
    val codex: String?, val claude: String?, val interrupted: Boolean = false,
    val historyOffset: Int = 0,
    val historySourceId: String? = null,
)

internal object MessageCodec {
    private val json = Json { ignoreUnknownKeys = true }
    fun encode(message: ChatMessage) = json.encodeToString(message.forStorage()).toByteArray()
    fun decode(bytes: ByteArray): ChatMessage =
        json.decodeFromString<ChatMessage>(bytes.decodeToString()).afterRestore()

    // No attachment or preview decoding when validating a stale page cursor.
    @kotlinx.serialization.Serializable
    private data class Identity(val id: String)
    fun identity(bytes: ByteArray): String = json.decodeFromString<Identity>(bytes.decodeToString()).id
}

internal fun interface ChatJournal {
    fun checkpoint(chat: SavedChat, key: String, queueId: String?, phase: Phase, first: Boolean, from: Int)
}

/** One process-wide helper. Never let the platform delete an unreadable database. */
internal class ConversationDatabase(
    context: Context,
    private val cipher: MessageCipher = KeystoreMessageCipherFactory.create(marker = File(context.noBackupFilesDir, "chat.key-present")),
) : SQLiteOpenHelper(
    context, File(context.noBackupFilesDir, "conversations.db").path, null, 2,
    DatabaseErrorHandler { throw android.database.sqlite.SQLiteDatabaseCorruptException() }
), QueueStorage, ChatJournal {
    private val legacy = QueueJournal(File(context.noBackupFilesDir, "pending-prompts-v1.json"))
    private val json = Json { encodeDefaults = true }
    private fun partAad(position: Int): ByteArray = "part:v1:$position".toByteArray(Charsets.UTF_8)
    private fun pendingAad(queueId: String): ByteArray = "pending:v1:$queueId".toByteArray(Charsets.UTF_8)
    override fun onConfigure(db: SQLiteDatabase) { db.setForeignKeyConstraintsEnabled(true) }
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE chats(id TEXT PRIMARY KEY, workspace TEXT NOT NULL, provider TEXT NOT NULL, title TEXT, updated INTEGER, used INTEGER, capacity INTEGER, spent INTEGER, codex TEXT, claude TEXT, phase TEXT)")
        db.execSQL("CREATE TABLE attempts(id TEXT PRIMARY KEY, chat TEXT REFERENCES chats(id) ON DELETE CASCADE ON UPDATE CASCADE, phase TEXT, queue_id TEXT, tokens INTEGER)")
        db.execSQL("CREATE TABLE parts(chat TEXT REFERENCES chats(id) ON DELETE CASCADE ON UPDATE CASCADE, position INTEGER, part INTEGER, body BLOB NOT NULL, PRIMARY KEY(chat,position,part))")
        db.execSQL("CREATE TABLE pending(id TEXT, workspace TEXT, ordinal INTEGER, part INTEGER, body BLOB, PRIMARY KEY(id,part))")
        db.execSQL("CREATE TABLE migrations(name TEXT PRIMARY KEY)")
        db.execSQL("CREATE INDEX by_workspace ON chats(workspace,updated)")
        db.execSQL("CREATE INDEX by_chat ON attempts(chat)")
        db.execSQL("CREATE INDEX delivered ON attempts(queue_id,phase)")
        createV2Indices(db)
    }

    private fun createV2Indices(db: SQLiteDatabase) {
        db.execSQL("CREATE INDEX IF NOT EXISTS by_provider ON chats(workspace,provider,updated DESC)")
        db.execSQL("CREATE INDEX IF NOT EXISTS by_receipt ON attempts(queue_id,phase)")
    }

    private fun titleAad(id: String) = "title:v2:$id".toByteArray()
    private fun decodeTitle(id: String, body: ByteArray?) =
        body?.let { cipher.decrypt(titleAad(id), it).decodeToString() }.orEmpty()

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // SQLiteOpenHelper runs upgrades in one transaction, including user_version.
        for (version in oldVersion until newVersion) when (version) {
            1 -> {
                createV2Indices(db)
                migrateV1(db)
            }
            else -> error("No migration for version $version")
        }
    }

    private fun migrateV1(db: SQLiteDatabase) {
        // Change one logical record at a time. Never concatenate an entire conversation.
        val titles = db.rawQuery("SELECT id,CAST(title AS BLOB) FROM chats WHERE title IS NOT NULL", null).use { rows ->
            buildList { while (rows.moveToNext()) add(rows.getString(0) to rows.getBlob(1)) }
        }
        for ((id, data) in titles) {
            if (!cipher.isEncrypted(data)) {
                db.execSQL("UPDATE chats SET title=? WHERE id=?", arrayOf(cipher.encrypt(titleAad(id), data), id))
            }
        }
        for (pending in listOf(false, true)) {
            val table = if (pending) "pending" else "parts"
            val key = if (pending) "id" else "chat"
            val field = if (pending) "ordinal" else "position"
            val records = db.rawQuery("SELECT $key,$field FROM $table WHERE part=0 AND substr(body,1,8)<>X'4D53454E43310001'", null).use { rows ->
                buildList { while (rows.moveToNext()) add(rows.getString(0) to rows.getInt(1)) }
            }
            for ((id, pos) in records) {
                val whereClause = "$key=? AND $field=?"
                val args = arrayOf(id, pos.toString())
                val buffer = ByteArrayOutputStream()
                db.rawQuery("SELECT body,part FROM $table WHERE $whereClause ORDER BY part", args).use { parts ->
                    while (parts.moveToNext()) {
                        check(parts.getInt(1) == parts.position)
                        buffer.write(parts.getBlob(0))
                    }
                }
                val data = buffer.toByteArray()
                val aad = if (pending) pendingAad(id) else partAad(pos)
                val sealed = cipher.encrypt(aad, data)
                check(cipher.decrypt(aad, sealed).contentEquals(data))
                val ws = if (pending) db.rawQuery("SELECT workspace FROM pending WHERE id=? LIMIT 1", arrayOf(id)).use {
                    check(it.moveToFirst())
                    it.getString(0)
                } else null
                db.delete(table, whereClause, args)
                chunks(sealed) { n, bytes ->
                    if (pending) db.execSQL("INSERT OR ABORT INTO pending VALUES(?,?,?,?,?)", arrayOf(id, ws, pos, n, bytes))
                    else db.execSQL("INSERT OR ABORT INTO main.parts VALUES(?,?,?,?)", arrayOf(id, pos, n, bytes))
                }
            }
        }
    }
    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)
        db.execSQL("UPDATE chats SET phase='INTERRUPTED' WHERE phase='RUNNING'")
        db.execSQL("UPDATE attempts SET phase='INTERRUPTED' WHERE phase='RUNNING'")
    }
    private fun <T> transaction(block: SQLiteDatabase.() -> T): T {
        val db = writableDatabase
        db.beginTransaction()
        return try { db.block().also { db.setTransactionSuccessful() } } finally { db.endTransaction() }
    }

    // Keep each result below Android's CursorWindow limit, including image-bearing prompts.
    private fun chunks(bytes: ByteArray, save: (Int, ByteArray) -> Unit) {
        val size = 128 * 1024
        for (i in bytes.indices step size) save(i / size, bytes.copyOfRange(i, minOf(bytes.size, i + size)))
    }
    private fun SQLiteDatabase.saveQueue(queues: Queues) {
        require(PromptQueue.valid(queues))
        execSQL("DELETE FROM pending")
        queues.forEach { (ws, items) -> items.forEachIndexed { index, item ->
            val sealed = cipher.encrypt(pendingAad(item.id), json.encodeToString(item).toByteArray())
            chunks(sealed) { part, body ->
                execSQL("INSERT INTO pending SELECT ?,?,?,?,? WHERE NOT EXISTS (SELECT 1 FROM attempts WHERE queue_id=? AND phase='COMPLETED')",
                    arrayOf(item.id, ws, index, part, body, item.id))
            }
        } }
    }
    override fun write(queues: Queues) = transaction { saveQueue(queues) }
    override fun read(): Queues = transaction {
        val migrate = rawQuery("SELECT 1 FROM migrations WHERE name='queue-v1'", null).use { !it.moveToFirst() }
        val old = if (migrate) legacy.read() else emptyMap()
        if (migrate) saveQueue(old)
        val result = linkedMapOf<String, MutableList<QueuedPromptItem>>()
        rawQuery("SELECT id,workspace,part,body FROM pending ORDER BY workspace,ordinal,part", null).use { c ->
            val buffer = ByteArrayOutputStream()
            var ws = ""
            var currentId = ""
            fun flush() {
                if (buffer.size() == 0) return
                val plain = cipher.decrypt(pendingAad(currentId), buffer.toByteArray())
                val p = json.decodeFromString<QueuedPromptItem>(plain.decodeToString())
                result.getOrPut(ws) { mutableListOf() }.add(p.copy(images = p.images.map {
                    it.copy(previewBytes = Base64.getDecoder().decode(it.base64Data))
                }))
                buffer.reset()
            }
            while (c.moveToNext()) {
                if (c.getInt(2) == 0) {
                    flush()
                    currentId = c.getString(0)
                    ws = c.getString(1)
                }
                buffer.write(c.getBlob(3))
            }
            flush()
        }
        check(PromptQueue.valid(result))
        if (migrate) {
            check(json.encodeToString<Queues>(result) == json.encodeToString<Queues>(old.toSortedMap()))
            execSQL("INSERT INTO migrations VALUES('queue-v1')")
        }
        result
    }

    override fun checkpoint(chat: SavedChat, key: String, queueId: String?, phase: Phase, first: Boolean, from: Int) = transaction {
        val prior = rawQuery("SELECT chat,phase FROM attempts WHERE id=?", arrayOf(key)).use {
            if (!it.moveToFirst()) null else it.getString(0) to it.getString(1)
        }
        check(if (first) prior == null else prior?.second == "RUNNING")
        if (prior != null) {
            // A retry may have started since this writer was scheduled. Only the
            // newest receipt can still advance the tail or rebind a session.
            check(rawQuery("SELECT id FROM attempts WHERE chat=? ORDER BY rowid DESC LIMIT 1", arrayOf(prior.first)).use {
                it.moveToFirst() && it.getString(0) == key
            })
        }
        if (prior != null && prior.first != chat.id) {
            check(workspaceOf(prior.first) == chat.workspace)
            execSQL("UPDATE chats SET id=? WHERE id=? AND workspace=?", arrayOf(chat.id, prior.first, chat.workspace))
        }
        execSQL("INSERT OR IGNORE INTO chats(id,workspace,provider) VALUES(?,?,?)", arrayOf(chat.id,chat.workspace,chat.provider))
        check(workspaceOf(chat.id) == chat.workspace)
        val range = TranscriptRange(chat.historyOffset, chat.messages.size)
        val stored = messageCount(chat.id)
        val start = if (first) beginAppend(chat, range, stored) else range.updateFrom(stored, from)
        execSQL("UPDATE chats SET provider=?,title=?,updated=?,used=?,capacity=?,spent=?,codex=?,claude=?,phase=? WHERE id=?",
            arrayOf<Any?>(chat.provider,cipher.encrypt(titleAad(chat.id),chat.title.toByteArray()),System.currentTimeMillis(),chat.used,chat.capacity,chat.spent,chat.codex,chat.claude,phase.name,chat.id))
        execSQL("INSERT OR REPLACE INTO attempts VALUES(?,?,?,?,?)",
            arrayOf<Any?>(key,chat.id,phase.name,queueId,chat.messages.getOrNull(chat.messages.replyIndex())?.totalTokens ?: 0L))
        // Re-save the mutable part of the turn, including system messages inserted
        // before the assistant while git, permission or tool events were arriving.
        if (!first) execSQL("DELETE FROM parts WHERE chat=? AND position>=?", arrayOf<Any>(chat.id,range.position(start)))
        for (i in start until chat.messages.size) {
            val pos = range.position(i)
            val sealed = cipher.encrypt(partAad(pos), MessageCodec.encode(chat.messages[i]))
            chunks(sealed) { n, bytes ->
                execSQL("INSERT INTO parts VALUES(?,?,?,?)", arrayOf(chat.id, pos, n, bytes))
            }
        }
        if (phase == Phase.COMPLETED && queueId != null) execSQL("DELETE FROM pending WHERE id=?", arrayOf(queueId))
    }

    private fun SQLiteDatabase.workspaceOf(id: String): String? =
        rawQuery("SELECT workspace FROM chats WHERE id=?", arrayOf(id)).use {
            if (it.moveToFirst()) it.getString(0) else null
        }

    private fun SQLiteDatabase.messageCount(id: String): Int =
        rawQuery("SELECT COALESCE(MAX(position),-1)+1 FROM parts WHERE chat=?", arrayOf(id)).use {
            check(it.moveToFirst())
            val count = it.getLong(0)
            check(count in 0L..Int.MAX_VALUE.toLong())
            count.toInt()
        }

    private fun SQLiteDatabase.beginAppend(chat: SavedChat, range: TranscriptRange, stored: Int): Int {
        val source = chat.historySourceId?.takeIf { it != chat.id }
        if (source != null) {
            // Switching provider can fork a chat. Never overwrite an occupied team room
            // or import a page belonging to a different workspace.
            check(stored == 0)
            val origin = workspaceOf(source)
            check(origin == null || origin == chat.workspace)
            if (range.offset > 0) {
                check(origin == chat.workspace)
                verifySuffix(source, chat, range, messageCount(source))
                execSQL("INSERT OR ABORT INTO parts(chat,position,part,body) SELECT ?,position,part,body FROM parts WHERE chat=? AND position<?",
                    arrayOf<Any>(chat.id, source, range.offset))
                check(messageCount(chat.id) == range.offset)
            }
            return 0
        }
        return verifySuffix(chat.id, chat, range, stored)
    }

    private fun SQLiteDatabase.verifySuffix(id: String, chat: SavedChat, range: TranscriptRange, count: Int): Int {
        val index = range.appendFrom(count)
        if (index > 0) {
            check(messageId(id, count - 1) == chat.messages[index - 1].id)
            if (index > 1 && range.offset > 0) {
                check(messageId(id, range.offset) == chat.messages.first().id)
            }
        }
        return index
    }

    fun latest(ws: String, provider: String): SavedChat? = recent(ws, provider, paged = false)
    fun latestPage(ws: String, provider: String): SavedChat? = recent(ws, provider, paged = true)

    private fun recent(ws: String, provider: String, paged: Boolean): SavedChat? = transaction {
        val id = rawQuery(
            "SELECT id FROM chats WHERE workspace=? AND provider=? ORDER BY updated DESC,rowid DESC LIMIT 1",
            arrayOf(ws, provider)).use { if (it.moveToFirst()) it.getString(0) else null }
            ?: return@transaction null
        readChat(id, paged)
    }

    fun load(id: String): SavedChat? = transaction { readChat(id, paged = false) }
    fun loadPage(id: String): SavedChat? = transaction { readChat(id, paged = true) }

    fun earlierPage(id: String, workspace: String, before: Int, firstMessageId: String): SavedChat? = transaction {
        if (before <= 0 || workspaceOf(id) != workspace || before >= messageCount(id) ||
            messageId(id, before) != firstMessageId) return@transaction null
        readChat(id, paged = true, end = before)
    }

    private fun SQLiteDatabase.readChat(id: String, paged: Boolean, end: Int = messageCount(id)): SavedChat? {
        val saved = rawQuery("SELECT workspace,provider,title,used,capacity,spent,codex,claude,phase FROM chats WHERE id=?", arrayOf(id)).use {
            if (!it.moveToFirst()) return null
            SavedChat(id,it.getString(0),it.getString(1),decodeTitle(id,it.getBlob(2)),emptyList(),it.getLong(3),
                it.getLong(4),it.getLong(5),it.getString(6),it.getString(7),it.getString(8) == "INTERRUPTED")
        }
        val start = if (paged) pageStart(id, end) else 0
        val messages = mutableListOf<ChatMessage>()
        forEachMessage(id, start, end, entireChat = !paged) { messages.add(MessageCodec.decode(it)) }
        return saved.copy(messages = messages, historyOffset = start)
    }

    private fun SQLiteDatabase.pageStart(id: String, end: Int): Int {
        val window = HistoryWindow(end)
        rawQuery("SELECT p.position,SUM(length(p.body)) FROM parts p WHERE p.chat=? AND p.position<? GROUP BY p.position ORDER BY p.position DESC LIMIT ?",
            arrayOf(id,end.toString(),HistoryWindow.MAX_MESSAGES.toString())).use {
            while (it.moveToNext()) {
                if (!window.include(it.getInt(0), it.getLong(1))) break
            }
        }
        check(end == 0 || window.start < end)
        return window.start
    }

    private fun SQLiteDatabase.messageId(id: String, position: Int): String {
        var key: String? = null
        forEachMessage(id, position, position + 1) { key = MessageCodec.identity(it) }
        return checkNotNull(key)
    }

    private fun SQLiteDatabase.forEachMessage(
        id: String, start: Int, end: Int, entireChat: Boolean = false, consume: (ByteArray) -> Unit,
    ) {
        val cursor = if (entireChat) {
            rawQuery("SELECT position,part,body FROM parts WHERE chat=? ORDER BY position,part", arrayOf(id))
        } else {
            rawQuery("SELECT p.position,p.part,p.body FROM parts p WHERE chat=? AND position>=? AND position<? ORDER BY position,part",
                arrayOf(id,start.toString(),end.toString()))
        }
        cursor.use {
            val buffer = ByteArrayOutputStream()
            var position = start
            var part = 0
            fun flush() {
                if (part == 0) return
                val plain = cipher.decrypt(partAad(position), buffer.toByteArray())
                consume(plain)
                buffer.reset()
                position++
                part = 0
            }
            while (it.moveToNext()) {
                if (it.getInt(1) == 0) flush()
                check(it.getInt(0) == position && it.getInt(1) == part) { "Incomplete message" }
                buffer.write(it.getBlob(2))
                part++
            }
            flush()
            check(position == end) { "Incomplete transcript" }
        }
    }

    fun list(): List<ConversationItem> = writableDatabase.rawQuery(
        "SELECT id,workspace,title,updated,phase,provider FROM chats ORDER BY updated DESC",null).use {
        buildList {
            while (it.moveToNext()) add(ConversationItem(id=it.getString(0),workspacePath=it.getString(1),
                providerId=it.getString(5),title=decodeTitle(it.getString(0),it.getBlob(2)),updateTime=Instant.ofEpochMilli(it.getLong(3)).toString(),runState=it.getString(4)))
        }
    }
    fun remove(ids: Collection<String>) = transaction {
        ids.sumOf { delete("chats","id=?",arrayOf(it)) }
    }
    fun move(from: String, to: String?) = transaction {
        val where = "workspace=? OR substr(workspace,1,length(?)+1)=?||'/'"
        if (to == null) execSQL("DELETE FROM chats WHERE $where",arrayOf(from,from,from))
        else execSQL("UPDATE chats SET workspace=?||substr(workspace,length(?)+1) WHERE $where",arrayOf(to,from,from,from,from))
    }
}
