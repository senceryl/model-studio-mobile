package com.modelstudio.mobile.engine

import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

enum class Phase { RUNNING, COMPLETED, PAUSED, CANCELLED, INTERRUPTED }

@Serializable
data class TurnRecord(
    val id: String,
    val workspace: String,
    val provider: String,
    val started: Long,
    val phase: Phase,
    val ended: Long? = null,
)

/** Keeps metadata only. No message bodies, command lines or model output. Main-thread writer. */
class TurnHistory(private val clock: () -> Long = System::currentTimeMillis) {
    private val state = MutableStateFlow<List<TurnRecord>>(emptyList())
    val records = state.asStateFlow()

    fun restore(saved: List<TurnRecord>) {
        val older = saved.map {
            if (it.phase == Phase.RUNNING) it.copy(phase = Phase.INTERRUPTED) else it
        }
        state.value = (state.value + older).distinctBy { it.id }.take(100)
    }

    fun start(ws: String, provider: String): String {
        val record = TurnRecord(UUID.randomUUID().toString(), ws, provider, clock(), Phase.RUNNING)
        state.value = (listOf(record) + state.value).take(100)
        return record.id
    }

    fun finish(id: String, phase: Phase) {
        require(phase != Phase.RUNNING)
        state.value = state.value.map {
            if (it.id == id && it.phase == Phase.RUNNING) it.copy(phase = phase, ended = clock()) else it
        }
    }

    fun forget(ws: String) { state.value = state.value.filterNot { it.workspace == ws } }
}

class HistoryJournal(private val file: File) {
    fun read(): List<TurnRecord> {
        if (!file.exists()) return emptyList()
        require(file.length() in 1..1_048_576)
        return Json.decodeFromString<List<TurnRecord>>(file.readText()).take(100)
    }

    fun write(records: List<TurnRecord>) = atomicWrite(file, Json.encodeToString(records), 1_048_576)
}
