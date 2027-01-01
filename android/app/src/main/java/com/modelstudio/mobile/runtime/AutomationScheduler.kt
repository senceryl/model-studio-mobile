package com.modelstudio.mobile.runtime

import com.modelstudio.mobile.engine.CronExpression
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.modelstudio.mobile.uiText
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

@Serializable
data class ScheduledAutomation(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val cron: String,
    val workspace: String,
    val providerId: String = "codex",
    val prompt: String,
    val enabled: Boolean = true,
    val requireCharging: Boolean = false,
    val catchUp: Boolean = false,
    val lastRunMs: Long = 0L,
    val lastStatus: String = "",
    val nextRunMs: Long = 0L,
    val onceAtMs: Long = 0L,
    val model: String = "",
    val effort: String = "",
    val requireNetwork: String = "none",
    val sessionId: String = "",
    val sessionTitle: String = "",
)

@Serializable
data class AutomationRunRecord(
    val taskId: String,
    val taskName: String,
    val startedAtMs: Long,
    val status: String,
    val summary: String,
    val runId: String = UUID.randomUUID().toString(),
)

@Serializable
internal data class AutomationStoreData(
    val tasks: List<ScheduledAutomation> = emptyList(),
    val history: List<AutomationRunRecord> = emptyList(),
)

/** Persist each claim before invoking the provider. Interrupted work is never replayed blindly. */
internal class AutomationScheduler(
    private val file: File,
    private val cipher: MessageCipher,
    private val clock: () -> Long = System::currentTimeMillis,
    private val isCharging: () -> Boolean = { false },
    private val network: () -> String = { "unmetered" },
    private val alarm: (Long?) -> Unit = {},
    loadImmediately: Boolean = true,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val aad = "model-studio:automation:v1".toByteArray()
    private val lock = Any()
    private val executing = Mutex()
    private val _tasks = MutableStateFlow<List<ScheduledAutomation>>(emptyList())
    val tasks = _tasks.asStateFlow()
    private val _history = MutableStateFlow<List<AutomationRunRecord>>(emptyList())
    val history = _history.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()
    private var locked = !loadImmediately
    private var suspended = false

    init { if (loadImmediately) load() }

    fun ensureLoaded() = synchronized(lock) {
        if (locked) load()
    }

    private fun next(task: ScheduledAutomation, after: Long): Long =
        if (!task.enabled) 0L else if (task.onceAtMs > 0) task.onceAtMs else requireNotNull(CronExpression.parse(task.cron).nextTriggerAfter(after)) {
            uiText("Bu zamanlama için geçerli bir tarih bulunamadı.")
        }

    private fun write(store: AutomationStoreData) {
        val bytes = cipher.encrypt(aad, json.encodeToString(store).toByteArray())
        check(cipher.isEncrypted(bytes))
        durableBytes(file, bytes)
    }

    private fun load() = synchronized(lock) {
        try {
            val bytes = if (file.exists()) file.readBytes() else null
            val store = if (bytes == null) AutomationStoreData() else
                json.decodeFromString<AutomationStoreData>(cipher.decrypt(aad, bytes).decodeToString())
            check(store.tasks.distinctBy { it.id }.size == store.tasks.size)
            val now = clock()
            val normalized = store.tasks.map { task ->
                val due = when {
                    !task.enabled -> 0L
                    task.nextRunMs > 0 -> task.nextRunMs
                    else -> next(task, now)
                }
                task.copy(nextRunMs = due, lastStatus = interrupted(task.lastStatus))
            }
            val records = store.history.takeLast(50).map { it.copy(status = interrupted(it.status)) }
            val recovered = AutomationStoreData(normalized, records)
            if (bytes != null && (!cipher.isEncrypted(bytes) || recovered != store)) write(recovered)
            _tasks.value = normalized
            _history.value = records
            _error.value = null
            locked = false
            arm()
        } catch (e: Exception) {
            locked = true
            _error.value = uiText("Görev deposu açılamadı. Kayıtlar korundu. Kilidi açıp tekrar deneyin.")
        }
    }

    private fun interrupted(status: String) = if (status == "QUEUED" || status == "RUNNING") "INTERRUPTED" else status

    private fun commit(tasks: List<ScheduledAutomation>, records: List<AutomationRunRecord> = _history.value) {
        check(!locked) { _error.value.orEmpty() }
        val snapshot = AutomationStoreData(tasks, records.takeLast(50))
        try {
            write(snapshot)
        } catch (e: Exception) {
            val message = uiText("Görev kaydedilemedi. Cihaz kilidini ve boş alanı kontrol edin.")
            _error.value = message
            throw IllegalStateException(message, e)
        }
        _tasks.value = snapshot.tasks
        _history.value = snapshot.history
        _error.value = null
        arm()
    }

    private fun arm() {
        val now = clock()
        val due = if (locked || suspended) null else _tasks.value.filter { it.enabled && it.nextRunMs > 0 }
            .minOfOrNull { if (it.nextRunMs <= now) now + 60_000 else it.nextRunMs }
        runCatching { alarm(due) }.onFailure { _error.value = uiText("Arka plan zamanlaması başlatılamadı.") }
    }

    fun reschedule(clockChanged: Boolean = false) = synchronized(lock) {
        suspended = false
        if (locked) load()
        if (!locked && clockChanged && _tasks.value.isNotEmpty()) {
            val now = clock()
            commit(_tasks.value.map { it.copy(nextRunMs = next(it, maxOf(now, it.lastRunMs))) })
        } else arm()
    }

    fun stopTicker() = synchronized(lock) {
        suspended = true
        arm()
    }

    fun upsert(task: ScheduledAutomation): ScheduledAutomation = synchronized(lock) {
        require(task.id.isNotBlank() && task.name.isNotBlank() && task.workspace.isNotBlank() && task.providerId.isNotBlank())
        require(task.prompt.isNotBlank() && task.prompt.length <= 8000)
        if (task.onceAtMs == 0L) CronExpression.parse(task.cron)
        else require(task.onceAtMs > clock()) { uiText("Gelecekte bir zaman seçin.") }
        require(task.model.length <= 200 && task.effort.length <= 48)
        val net = task.requireNetwork.trim().lowercase().ifBlank { "none" }
        require(net in setOf("none", "any", "unmetered")) { uiText("Geçersiz ağ koşulu.") }
        val normalized = task.copy(name = task.name.trim().take(80), cron = task.cron.trim(),
            prompt = task.prompt.trim(), requireNetwork = net, nextRunMs = next(task, clock()))
        suspended = false
        commit(_tasks.value.filterNot { it.id == task.id } + normalized)
        normalized
    }

    fun setEnabled(id: String, enabled: Boolean) = synchronized(lock) {
        suspended = false
        commit(_tasks.value.map { task ->
            if (task.id != id) task else {
                require(!enabled || task.onceAtMs == 0L || task.onceAtMs > clock()) { uiText("Gelecekte bir zaman seçin.") }
                task.copy(enabled = enabled).let { it.copy(nextRunMs = next(it, clock())) }
            }
        })
    }

    fun delete(id: String) = synchronized(lock) {
        commit(_tasks.value.filterNot { it.id == id })
    }

    fun rebindSession(workspace: String, before: String, after: String): Int = synchronized(lock) {
        if (locked || before.isBlank() || after.isBlank() || before == after) return@synchronized 0
        var rebound = 0
        val updated = _tasks.value.map { task ->
            if (task.sessionId == before && (workspace.isBlank() || task.workspace == workspace)) {
                rebound++
                task.copy(sessionId = after)
            } else {
                task
            }
        }
        if (rebound > 0) commit(updated)
        rebound
    }

    private fun networkReady(required: String): Boolean = when (required.lowercase()) {
        "", "none" -> true
        "any" -> network() in setOf("any", "unmetered")
        "unmetered" -> network() == "unmetered"
        else -> false
    }

    fun dueTasks(nowMs: Long = clock()): List<ScheduledAutomation> = synchronized(lock) {
        if (locked || suspended) return emptyList()
        _tasks.value.filter {
            it.enabled && it.nextRunMs in 1L..nowMs &&
                (!it.requireCharging || isCharging()) &&
                networkReady(it.requireNetwork)
        }
    }

    private fun record(task: ScheduledAutomation, entry: AutomationRunRecord, nextMs: Long) {
        val tasks = _tasks.value.map {
            if (it.id != task.id) it else it.copy(enabled = it.enabled && it.onceAtMs == 0L, lastRunMs = entry.startedAtMs, lastStatus = entry.status, nextRunMs = nextMs)
        }
        commit(tasks, _history.value.filterNot { it.runId == entry.runId } + entry)
    }

    private fun claim(id: String, scheduled: Long?): Pair<ScheduledAutomation, AutomationRunRecord>? = synchronized(lock) {
        val task = _tasks.value.firstOrNull { it.id == id } ?: return null
        val now = clock()
        if (locked || (scheduled != null && (suspended || !task.enabled || task.nextRunMs != scheduled || scheduled > now))) return null
        if (task.requireCharging && !isCharging()) {
            if (scheduled == null) error(uiText("Bu görev için cihaz şarjda olmalı."))
            return null
        }
        if (!networkReady(task.requireNetwork)) {
            if (scheduled == null) {
                error(
                    if (task.requireNetwork == "unmetered") uiText("Bu görev için Wi-Fi bağlantısı gerekli.")
                    else uiText("Bu görev için internet bağlantısı gerekli.")
                )
            }
            return null
        }
        val missed = scheduled != null && now - scheduled >= 300_000L && !task.catchUp
        val entry = AutomationRunRecord(task.id, task.name, now, if (missed) "MISSED" else "QUEUED", "")
        record(task, entry, when {
            task.onceAtMs > 0 -> 0L
            scheduled == null -> task.nextRunMs
            else -> next(task, now)
        })
        if (missed) null else task to entry
    }

    private fun update(entry: AutomationRunRecord, status: String, summary: String = "") = synchronized(lock) {
        val changed = entry.copy(status = status, summary = SecretRedactor.redact(summary.take(12_000)).take(8000))
        val tasks = _tasks.value.map {
            if (it.id != entry.taskId || it.lastRunMs != entry.startedAtMs) it else it.copy(lastStatus = status)
        }
        commit(tasks, _history.value.map { if (it.runId == entry.runId) changed else it })
    }

    suspend fun execute(id: String, scheduled: Long?, runner: suspend (ScheduledAutomation) -> String): Boolean =
        executing.withLock {
            val (task, entry) = withContext(NonCancellable + Dispatchers.IO) { claim(id, scheduled) } ?: return@withLock false
            try {
                withContext(Dispatchers.IO) { update(entry, "RUNNING") }
                val result = runner(task)
                withContext(Dispatchers.IO) { update(entry, "COMPLETED", result) }
                true
            } catch (e: CancellationException) {
                withContext(NonCancellable + Dispatchers.IO) { update(entry, "CANCELLED") }
                throw e
            } catch (e: Exception) {
                withContext(Dispatchers.IO) { update(entry, "FAILED", e.message.orEmpty()) }
                false
            }
        }
}
