package com.antigravity.mobile.data

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Shared helper for constructing structured Antigravity config JSON patches.
 */
object BridgeClient {
    fun buildConfigPatch(
        agentMode: String? = null,
        toolPermission: String? = null,
        effort: String? = null,
        model: String? = null,
        enableTerminalSandbox: Boolean? = null,
        allowNonWorkspaceAccess: Boolean? = null,
        internetAccess: String? = null,
        useG1Credits: Boolean? = null,
        colorScheme: String? = null,
        notifications: Boolean? = null,
        trustedWorkspaces: List<String>? = null,
        allowRules: List<String>? = null,
        denyRules: List<String>? = null,
        askRules: List<String>? = null,
    ): JsonObject = buildJsonObject {
        agentMode?.let { put("agentMode", it) }
        toolPermission?.let { put("toolPermission", it) }
        effort?.let { put("effort", it) }
        model?.let { put("model", it) }
        enableTerminalSandbox?.let { put("enableTerminalSandbox", it) }
        allowNonWorkspaceAccess?.let { put("allowNonWorkspaceAccess", it) }
        internetAccess?.let { put("internetAccess", it) }
        useG1Credits?.let { put("useG1Credits", it) }
        colorScheme?.let { put("colorScheme", it) }
        notifications?.let { put("notifications", it) }
        trustedWorkspaces?.let { list ->
            putJsonArray("trustedWorkspaces") { list.forEach { add(JsonPrimitive(it)) } }
        }
        if (allowRules != null || denyRules != null || askRules != null) {
            putJsonObject("permissions") {
                allowRules?.let { list -> putJsonArray("allow") { list.forEach { add(JsonPrimitive(it)) } } }
                denyRules?.let { list -> putJsonArray("deny") { list.forEach { add(JsonPrimitive(it)) } } }
                askRules?.let { list -> putJsonArray("ask") { list.forEach { add(JsonPrimitive(it)) } } }
            }
        }
    }
}
