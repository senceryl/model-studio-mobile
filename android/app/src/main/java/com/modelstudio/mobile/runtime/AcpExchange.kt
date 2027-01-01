package com.modelstudio.mobile.runtime

import com.modelstudio.mobile.data.asStringOrNull
import com.modelstudio.mobile.data.asJsonObjectOrNull
import com.modelstudio.mobile.uiText
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** Per-process RPC correlation. The transport is injected for cancellation and disconnect tests. */
internal class AcpExchange(
    private val sendRawJson: (JsonObject) -> Unit,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val nextRpcId = AtomicInteger(1)
    private val pendingRpcs = ConcurrentHashMap<Int, CompletableDeferred<JsonElement>>()
    val promptKeys = ConcurrentHashMap<String, String>()
    val liveSessions = ConcurrentHashMap.newKeySet<String>()

    fun disconnect(reason: String) {
        liveSessions.clear()
        promptKeys.clear()
        pendingRpcs.forEach { (id, rpc) ->
            if (pendingRpcs.remove(id, rpc)) rpc.completeExceptionally(IllegalStateException(reason))
        }
    }

    fun reply(idVal: Int, obj: JsonObject) {
        val deferred = pendingRpcs.remove(idVal) ?: return
        val err = obj["error"]
        if (err != null && err !is JsonNull) {
            val error = err as? JsonObject
            val reason = error?.get("data").asJsonObjectOrNull()?.get("message").asStringOrNull()
            val msg = SecretRedactor.redact(listOfNotNull(error?.get("message").asStringOrNull(),
                reason).distinct().joinToString(" · ").ifBlank { "ACP error" }).take(480)
            deferred.completeExceptionally(AcpFailure(((err as? JsonObject)?.get("code") as? JsonPrimitive)?.intOrNull, msg))
        } else {
            deferred.complete(obj["result"] ?: JsonNull)
        }
    }

    suspend fun sendRpc(method: String, params: JsonObject = JsonObject(emptyMap()), timeoutMs: Long = 30_000): JsonElement {
        val id = nextRpcId.getAndIncrement()
        val deferred = CompletableDeferred<JsonElement>()
        pendingRpcs[id] = deferred
        return try {
            withContext(dispatcher) {
                sendRawJson(
                    buildJsonObject {
                        put("jsonrpc", "2.0")
                        put("id", id)
                        put("method", method)
                        put("params", params)
                    }
                )
            }
            if (timeoutMs > 0) {
                withTimeoutOrNull(timeoutMs) { deferred.await() }
                    ?: error(uiText("ACP isteği zaman aşımına uğradı: {0}", method))
            } else {
                deferred.await()
            }
        } finally {
            pendingRpcs.remove(id)
        }
    }
}
