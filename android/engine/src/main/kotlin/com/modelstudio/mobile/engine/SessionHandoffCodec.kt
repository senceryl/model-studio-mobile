package com.modelstudio.mobile.engine

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.MessageDigest

@Serializable
data class HandoffMessage(
    val role: String,
    val text: String,
    val timestampMs: Long = 0L,
)

@Serializable
data class HandoffPayload(
    val schemaVersion: Int = 1,
    val sessionId: String,
    val title: String,
    val workspaceName: String,
    val gitBranch: String = "",
    val gitCommit: String = "",
    val providerId: String,
    val modelId: String = "",
    val effort: String = "",
    val exportedAtMs: Long,
    val messages: List<HandoffMessage>,
)

@Serializable
data class HandoffEnvelope(
    val payload: HandoffPayload,
    val sha256: String,
)

/**
 * Deterministic, integrity-checked serializer for Phone <-> PC/VPS session handoff bundles.
 */
object SessionHandoffCodec {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = false }

    fun digest(payload: HandoffPayload): String {
        val raw = json.encodeToString(payload).toByteArray(Charsets.UTF_8)
        val hash = MessageDigest.getInstance("SHA-256").digest(raw)
        return hash.joinToString("") { "%02x".format(it) }
    }

    fun encode(payload: HandoffPayload): String {
        require(payload.schemaVersion == 1) { "Unsupported handoff schema version: ${payload.schemaVersion}" }
        require(payload.sessionId.isNotBlank()) { "Session ID is required for handoff" }
        val envelope = HandoffEnvelope(payload = payload, sha256 = digest(payload))
        return json.encodeToString(envelope)
    }

    fun decodeAndVerify(rawJson: String): HandoffPayload {
        val envelope = json.decodeFromString<HandoffEnvelope>(rawJson)
        require(envelope.payload.schemaVersion == 1) { "Unsupported handoff schema version: ${envelope.payload.schemaVersion}" }
        val expected = digest(envelope.payload)
        require(expected.equals(envelope.sha256, ignoreCase = true)) {
            "Handoff bundle integrity check failed (SHA-256 mismatch)"
        }
        return envelope.payload
    }
}
