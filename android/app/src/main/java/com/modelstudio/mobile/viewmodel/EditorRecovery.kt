package com.modelstudio.mobile.viewmodel

import com.modelstudio.mobile.studio.ChatDraft
import com.modelstudio.mobile.studio.ChatDrafts
import com.modelstudio.mobile.studio.DraftId
import kotlinx.coroutines.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
internal data class EditorSnapshot(val baseline: String, val text: String)

/** Dedicated encrypted directory and key, independent of conversation deletion. */
internal class EditorRecovery(
    private val scope: CoroutineScope,
    private val storage: ChatDrafts,
    private val warn: () -> Unit,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val jobs = mutableMapOf<String, Job>()
    private fun id(path: String) = DraftId(path, "editor")

    fun read(path: String): EditorSnapshot? {
        val data = storage.read(id(path)).text
        return if (data.isEmpty()) null else Json.decodeFromString<EditorSnapshot>(data)
    }

    fun update(path: String, baseline: String, text: String) {
        val key = id(path)
        val version = storage.reserve(key)
        jobs.remove(path)?.cancel()
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                if (text != baseline) delay(350)
                withContext(io) {
                    val payload = if (text == baseline) "" else Json.encodeToString(EditorSnapshot(baseline, text))
                    storage.write(key, version, ChatDraft(payload))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (storage.current(key, version)) warn()
            } finally {
                jobs.remove(path, coroutineContext.job)
            }
        }
        jobs[path] = job
        job.start()
    }
}
