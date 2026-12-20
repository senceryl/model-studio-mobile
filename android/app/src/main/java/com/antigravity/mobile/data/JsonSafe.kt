package com.antigravity.mobile.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/**
 * Null-safe kotlinx.serialization JSON accessors.
 *
 * Unlike `.jsonPrimitive`, `.jsonObject`, and `.jsonArray`, these helpers NEVER throw
 * `IllegalArgumentException` when a backend payload returns an unexpected JSON node type
 * (e.g., `JsonArray` instead of `JsonPrimitive`, `JsonNull`, etc.).
 */
fun JsonElement?.asJsonObjectOrNull(): JsonObject? = this as? JsonObject

fun JsonElement?.asJsonArrayOrNull(): JsonArray? = this as? JsonArray

fun JsonElement?.asJsonPrimitiveOrNull(): JsonPrimitive? =
    if (this is JsonPrimitive && this !is JsonNull) this else null

fun JsonElement?.asStringOrNull(): String? = asJsonPrimitiveOrNull()?.contentOrNull

fun JsonElement?.asBooleanOrNull(): Boolean? = asJsonPrimitiveOrNull()?.booleanOrNull

fun JsonElement?.asIntOrNull(): Int? = asJsonPrimitiveOrNull()?.intOrNull

fun JsonElement?.asLongOrNull(): Long? = asJsonPrimitiveOrNull()?.longOrNull

fun JsonElement?.asDoubleOrNull(): Double? = asJsonPrimitiveOrNull()?.doubleOrNull

fun JsonElement?.asStringList(): List<String> = when (this) {
    null, is JsonNull -> emptyList()
    is JsonPrimitive -> contentOrNull?.trim()?.takeIf { it.isNotBlank() }?.let { listOf(it) } ?: emptyList()
    is JsonArray -> mapNotNull { it.asFirstNonBlankString() }
    is JsonObject -> {
        val candidate = listOf("id", "modelId", "model_id", "name", "value")
            .firstNotNullOfOrNull { key -> this[key].asStringOrNull()?.trim()?.takeIf { it.isNotBlank() } }
        if (candidate != null) listOf(candidate) else emptyList()
    }
}

fun JsonElement?.asFirstNonBlankString(): String? = when (this) {
    null, is JsonNull -> null
    is JsonPrimitive -> contentOrNull?.trim()?.takeIf { it.isNotBlank() }
    is JsonArray -> firstNotNullOfOrNull { it.asFirstNonBlankString() }
    is JsonObject -> listOf("id", "modelId", "model_id", "name", "value")
        .firstNotNullOfOrNull { key -> this[key].asStringOrNull()?.trim()?.takeIf { it.isNotBlank() } }
}
