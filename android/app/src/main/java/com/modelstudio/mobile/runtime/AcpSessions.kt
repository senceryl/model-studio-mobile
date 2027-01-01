package com.modelstudio.mobile.runtime

import com.modelstudio.mobile.data.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import java.util.concurrent.ConcurrentHashMap

internal class AcpFailure(val code: Int?, message: String) : IllegalStateException(message)

internal class AcpSessions(
    private val rpc: suspend (String, JsonObject) -> JsonElement,
    private val current: () -> Boolean,
) {
    private val lanes = Array(16) { Mutex() }
    private val unsupported = ConcurrentHashMap.newKeySet<String>()
    private val replay = ConcurrentHashMap<String, MutableList<ChatMessage>>()
    private val metadata = ConcurrentHashMap<String, JsonObject>()
    private val listing = Mutex()
    @Volatile var remote: List<ConversationItem> = emptyList()
        private set
    @Volatile private var caps = JsonObject(emptyMap())
    private val methods get() = caps["sessionCapabilities"] as? JsonObject
    private val canLoad get() = caps["loadSession"].asBooleanOrNull() == true

    fun initialize(result: JsonElement) {
        caps = (result as? JsonObject)?.get("agentCapabilities") as? JsonObject ?: JsonObject(emptyMap())
    }
    fun forget(ids: Collection<String>) {
        ids.forEach(metadata::remove)
        remote = remote.filterNot { it.id in ids }
    }

    private suspend fun call(name: String, params: JsonObject): JsonElement {
        check(current())
        if (name in unsupported) throw AcpFailure(-32601, name)
        try { return rpc(name, params).also { check(current()) } }
        catch (e: AcpFailure) {
            if (e.code == -32601) unsupported.add(name)
            throw e
        }
    }

    suspend fun fork(params: JsonObject): JsonObject? {
        if (methods?.get("fork") !is JsonObject || "session/fork" in unsupported) return null
        val result = try { call("session/fork", params).asJsonObjectOrNull() ?: return null }
        catch (e: AcpFailure) {
            if (e.code == -32601) return null
            throw e
        }
        val id = result["sessionId"].asStringOrNull()
        require(!id.isNullOrBlank() && id != params["sessionId"].asStringOrNull())
        metadata[id] = result
        return result
    }

    suspend fun sync(cwd: String): Boolean = listing.withLock {
        if (methods?.get("list") !is JsonObject || "session/list" in unsupported) return false
        val found = linkedMapOf<String, ConversationItem>()
        val cursors = mutableSetOf<String>()
        var cursor: String? = null
        do {
            val page = try {
                call("session/list", buildJsonObject {
                    put("cwd", cwd)
                    cursor?.let { put("cursor", it) }
                }).asJsonObjectOrNull() ?: break
            } catch (e: AcpFailure) {
                if (e.code == -32601) return false
                throw e
            }
            for (entry in page["sessions"] as? JsonArray ?: break) {
                val item = entry as? JsonObject ?: continue
                val id = item["sessionId"].asStringOrNull() ?: continue
                if (!id.matches(Regex("[a-zA-Z0-9_-]{1,180}")) || item["cwd"].asStringOrNull() != cwd) continue
                val cleanTitle = TranscriptCodec.sanitizeConversationTitle(item["title"].asStringOrNull().orEmpty(), id)
                found[id] = ConversationItem(id, title = cleanTitle,
                    workspacePath = cwd, updateTime = item["updatedAt"].asStringOrNull().orEmpty())
            }
            cursor = page["nextCursor"].asStringOrNull()?.takeIf { it.isNotBlank() }
        } while (cursor != null && cursors.add(cursor) && cursors.size < 100)
        check(current())
        remote = remote.filterNot { it.workspacePath == cwd } + found.values
        true
    }

    // During load ACP replays prior turns. Never forward these into a running response.
    fun intercept(params: JsonObject): Boolean {
        val id = params["sessionId"].asStringOrNull() ?: return false
        val entries = replay[id] ?: return false
        val update = params["update"] as? JsonObject ?: return true
        val role = when (update["sessionUpdate"].asStringOrNull()) {
            "agent_message_chunk" -> "assistant"
            "user_message_chunk" -> "user"
            else -> return true
        }
        val text = (update["content"] as? JsonObject)?.get("text").asStringOrNull() ?: return true
        val last = entries.lastOrNull()
        if (last?.role == role) entries[entries.lastIndex] = last.copy(text = (last.text + text).take(128000))
        else if (entries.size < 500) entries.add(ChatMessage(id = "acp-$id-" + entries.size, role = role, text = text.take(128000)))
        return true
    }

    suspend fun restore(id: String, params: JsonObject, history: Boolean = false): Pair<JsonObject, List<ChatMessage>> =
        lanes[id.hashCode() and 15].withLock {
            if (!history) metadata[id]?.let { return it to emptyList() }
            val messages = mutableListOf<ChatMessage>()
            suspend fun load(): JsonElement {
                replay[id] = messages
                return try { call("session/load", params) } finally { replay.remove(id) }
            }
            val result = if (history || canLoad && methods?.get("resume") !is JsonObject) {
                check(canLoad) { "ACP session/load unavailable" }
                load()
            } else try { call("session/resume", params) }
            catch (e: AcpFailure) {
                if (e.code != -32601 || !canLoad) throw e
                load()
            }
            val session = (result as? JsonObject).orEmpty()
            require((session["sessionId"].asStringOrNull() ?: id) == id)
            val response = JsonObject(session + ("sessionId" to JsonPrimitive(id)))
            metadata[id] = response
            response to messages
        }
}

internal fun Throwable.needsSignIn() = this is AcpFailure && code == -32000
