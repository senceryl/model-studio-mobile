package com.modelstudio.mobile.viewmodel

import com.modelstudio.mobile.data.*
import com.modelstudio.mobile.studio.Agent
import com.modelstudio.mobile.studio.DelegationBridge
import com.modelstudio.mobile.studio.ModelDirective
import com.modelstudio.mobile.studio.TeamTask

internal fun interface TurnHandler {
    suspend fun execute(request: TurnRequest)
}

internal data class TurnRequest(
    val provider: ActiveProvider,
    val targetWs: String,
    val turn: TurnRegistry.Turn,
    val clean: String,
    val imagesToSend: List<AttachedImage>,
    val filesToSend: List<AttachedFile>,
    val extraDirs: List<String>,
    val resumeRoomId: String?,
    val directive: ModelDirective?,
    val parent: Agent?,
    val delegation: DelegationBridge?,
    val planned: List<TeamTask> = emptyList(),

    val turnModel: ModelQuotaItem? = null,
    val previousModel: String = "",
    val summary: String = "",
    val summaryOnly: Boolean = false,
)

internal fun isAcpId(sid: String?): Boolean {
    if (sid.isNullOrBlank()) return false
    val lower = sid.trim().lowercase()
    return !lower.startsWith("codex-") &&
        !lower.startsWith("claude-") &&
        !lower.startsWith("opencode-") &&
        !lower.startsWith("team-") &&
        !lower.startsWith("local-")
}
