package com.antigravity.mobile.runtime

import com.antigravity.mobile.uiText

import com.antigravity.mobile.data.ActiveProvider
import com.antigravity.mobile.data.AgentDefaults
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*

data class WorkMode(val id: String, val label: String)

internal val workModes = mapOf(
    ActiveProvider.AGY to listOf(
        WorkMode("auto","Otomatik"), WorkMode("default","Standart"),
        WorkMode("accept-edits","Düzenleme"), WorkMode("plan","Planlama"),
    ),
    ActiveProvider.CODEX to listOf(
        WorkMode("read-only","Salt okunur"), WorkMode("workspace-write","Proje yazma"),
        WorkMode("danger-full-access","Tam erişim (PRoot)"),
    ),
    ActiveProvider.CLAUDE to listOf(
        WorkMode("default","Standart"), WorkMode("acceptEdits","Düzenleme"),
        WorkMode("plan","Planlama"), WorkMode("bypassPermissions","İzinleri atla"),
    ),
    ActiveProvider.OPENCODE to listOf(
        WorkMode("auto","Otomatik"), WorkMode("build","Düzenleme"), WorkMode("plan","Planlama"),
    ),
    ActiveProvider.TEAM to listOf(
        WorkMode("off","Kapalı"), WorkMode("controlled","Kontrollü"),
        WorkMode("ask","Onaylı"), WorkMode("auto","Otomatik"),
    ),
)

internal fun workModeId(provider: ActiveProvider, raw: String): String? {
    val key = raw.trim().lowercase()
    val candidate = when (key) {
        "otomatik" -> "auto"
        "kontrollü", "kontrollu" -> "controlled"
        "onaylı", "onayli" -> "ask"
        "bypass" -> "bypassPermissions"
        "accept-edits", "acceptedits" -> if (provider == ActiveProvider.AGY) "accept-edits" else "acceptEdits"
        else -> key
    }
    return workModes.getValue(provider).firstOrNull {
        it.id.equals(candidate,true) || it.label.equals(key,true) || uiText(it.label).equals(key,true)
    }?.id
}

internal fun savedAgyMode(raw: String?) = when {
    raw == null -> AgentDefaults.ANTIGRAVITY
    raw.isBlank() -> "default"
    else -> workModeId(ActiveProvider.AGY,raw) ?: "default"
}

internal val AUTO_UNAVAILABLE get() = uiText("Bu oturum Otomatik modu desteklemiyor. Antigravity için uyumlu bir terminal korumalı alanı ve hesap desteği gerekiyor. Mevcut mod korunuyor.")

data class AgySessionModes(
    val current: String? = null,
    val offered: Set<String>? = null,
    val rejected: Set<String> = emptySet(),
) {
    fun supports(id: String) = id !in rejected && (offered == null || id in offered || id == current)

    companion object {
        fun from(session: JsonObject): AgySessionModes {
            val modes = session["modes"] as? JsonObject ?: return AgySessionModes()
            val current = (modes["currentModeId"] as? JsonPrimitive)?.contentOrNull?.let(::savedAgyMode)
            val offered = (modes["availableModes"] as? JsonArray)?.mapNotNull {
                val id = ((it as? JsonObject)?.get("id") as? JsonPrimitive)?.contentOrNull
                    ?: (it as? JsonPrimitive)?.contentOrNull
                id?.let { raw -> workModeId(ActiveProvider.AGY,raw) }
            }?.toSet()
            return AgySessionModes(current,offered)
        }
    }
}

internal data class ModeResult(val state: AgySessionModes, val warning: String? = null)

// A missing list is an older ACP server. Try the RPC once, but never turn a refused
// request into an approval or downgrade a planning session to a writable mode.
internal suspend fun applyAgyMode(
    session: AgySessionModes, requested: String, send: suspend (String) -> Unit,
): ModeResult {
    require(workModeId(ActiveProvider.AGY,requested) == requested)
    if (session.current == requested) return ModeResult(session)
    if (!session.supports(requested)) return ModeResult(session,
        if (requested == "auto") AUTO_UNAVAILABLE else uiText("Seçilen mod bu oturumda kullanılamıyor."))
    try {
        send(requested)
    } catch (e: CancellationException) {
        throw e
    } catch (e: IllegalStateException) {
        val msg = e.message.orEmpty()
        if (requested != "auto" || !Regex("(?i)unavailable|not available|unsupported|not supported|invalid (agent )?mode|unknown mode|terminal sandbox|invalid params").containsMatchIn(msg)) throw e
        return ModeResult(session.copy(rejected=session.rejected + requested), AUTO_UNAVAILABLE)
    }
    return ModeResult(session.copy(current=requested))
}

// Only fill missing entries. Keep saved modes, explicit false values and provider-specific keys.
internal fun withAgentDefaults(raw: JsonObject): JsonObject = buildJsonObject {
    put("agentMode", AgentDefaults.ANTIGRAVITY)
    put("toolPermission", AgentDefaults.TOOL_PERMISSION)
    put("allowNonWorkspaceAccess", true)
    put("internetAccess", "allow")
    raw.forEach { (key, value) -> put(key, value) }
}
