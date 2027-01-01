package com.modelstudio.mobile.viewmodel

import android.app.Application
import com.modelstudio.mobile.data.*
import com.modelstudio.mobile.runtime.AntigravityClient
import com.modelstudio.mobile.runtime.needsSignIn
import com.modelstudio.mobile.runtime.StudioEngineService
import com.modelstudio.mobile.uiText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

/** Only this transport starts ACP or requests a Google sign-in for a chat turn. */
internal class AcpTurns(
    private val application: Application,
    private val scope: CoroutineScope,
    private val client: AntigravityClient,
    private val nativeArm: Boolean,
    private val _uiState: MutableStateFlow<IdeUiState>,
    private val workspaces: WorkspaceStore,
    private val turns: TurnRegistry,
    private val prompts: QueueController,
    private val providers: ProviderTurns,
    private val ensureActivityWatchdogRunning: () -> Unit,
    private val applySessionMetadata: (JsonObject, String?) -> Unit,
    private val applyDefaultAgentToSession: suspend (String) -> Unit,
    private val completeTurn: (String, TurnRegistry.Turn, Boolean) -> Unit,
    private val refreshLiveQuota: () -> Unit,
) : TurnHandler {
    override suspend fun execute(request: TurnRequest) {
        with(request) {
            val session = requireNotNull(turn.session)
            fun ownsTurn() = turns.current(targetWs, turn) && !turn.finishing && !turn.cancelled
            if (!client.hasSavedOAuthToken()) {
                completeTurn(targetWs, turn, false)
                _uiState.update {
                    it.copy(
                        showGoogleLoginDialog = true,
                        errorMessage = uiText("Antigravity için Google hesabıyla giriş yapın veya üst çubuktan Codex / Claude seçin."),
                    )
                }
                return
            }
            if (!nativeArm) {
                completeTurn(targetWs, turn, false)
                _uiState.update {
                    it.copy(
                        errorMessage = uiText("Antigravity yerel motoru ARM64 cihaz gerektirir. Codex veya Claude API modunu kullanabilirsiniz."),
                    )
                }
                return
            }

            _uiState.update { it.copy(acpAlive = true) }
            val wasInitialized = client.isAcpProcessAlive()
            if (!wasInitialized) {
                val launch = runCatching { client.ensureAcpStarted(scope) }
                if (!ownsTurn()) return
                if (launch.isFailure) {
                    completeTurn(targetWs, turn, false)
                    _uiState.update { it.copy(engineReady = false, acpAlive = false, errorMessage = uiText("ACP başlatma hatası: {0}", launch.exceptionOrNull()?.message)) }
                    return
                }
                _uiState.update { it.copy(engineReady = true, acpAlive = true) }
            }

            ensureActivityWatchdogRunning()
            if (turn.cancelled || turn.session != workspaces.current(targetWs).sessionId) return
            val existingSid = turn.session?.takeIf(::isAcpId)
            var fellBackToFreshSession = false
            val sid = try {
                if (existingSid != null && client.hasSession(existingSid)) existingSid
                else {
                    val obj = if (existingSid != null) {
                        try {
                            client.resumeSession(scope, existingSid, targetWs)
                        } catch (resumeErr: Exception) {
                            if (resumeErr is kotlinx.coroutines.CancellationException || resumeErr.needsSignIn()) throw resumeErr
                            // Stale/pruned ACP session IDs must not permanently block long projects:
                            // transparently open a fresh ACP session and carry handoff context forward.
                            fellBackToFreshSession = true
                            client.newSession(scope, targetWs)
                        }
                    } else client.newSession(scope, targetWs)
                    if (!ownsTurn() ||
                        turn.session != workspaces.current(targetWs).sessionId) return
                    applySessionMetadata(obj, targetWs)
                    val id = obj["sessionId"].asStringOrNull() ?: error(uiText("Oturum kimliği eksik"))
                    turn.session = id
                    if (session != id) prompts.rebind(targetWs, provider.id, session, id)
                    if (existingSid == null || fellBackToFreshSession) {
                        applyDefaultAgentToSession(id)
                    }
                    id
                }
            } catch (err: Exception) {
                if (err is kotlinx.coroutines.CancellationException) throw err
                if (!ownsTurn()) return
                completeTurn(targetWs, turn, false)
                _uiState.update { it.acpFailure(err, uiText("Oturum açılamadı: {0}. Yeni sohbet için /new kullanın.", err.message)) }
                return
            }

            if (!ownsTurn()) return
            var fullHints = ""
            val hintKey = "agy:$sid:" + (turnModel?.id ?: workspaces.current(targetWs).modelId)
            runCatching {
                if (turnModel != null) client.setModel(scope, sid, turnModel.id)
                workspaces.update(targetWs) { snap ->
                    val label = turnModel?.label ?: snap.modelLabel
                    if (label.isBlank()) snap else snap.copy(messages = snap.messages.updateReply {
                        it.copy(providerLabel = uiText("Antigravity · {0}", label))
                    })
                }
                try {
                    if (!ownsTurn()) return@runCatching JsonNull
                    val history = if (request.summary.isNotBlank()) emptyList()
                        else workspaces.current(targetWs).messages.beforeCurrentPrompt().contextTail()
                    val summaryFromTail = history.firstOrNull { it.id.endsWith("-context") }?.text.orEmpty()
                    val nonSummaryHistory = history.filterNot { it.id.endsWith("-context") }
                    val freshSession = existingSid == null || fellBackToFreshSession
                    val briefBlock = briefPrefix(request.summary, summaryFromTail, freshSession)
                    fullHints = providers.toolContext(sid)
                    val instructions = providers.hints.select(if (freshSession) null else hintKey, fullHints)
                    val delegate = delegation?.promptFor(clean).orEmpty()
                    workspaces.update(targetWs) { it.copy(messages = it.messages.withPromptSize(instructions, delegate)) }
                    val context = instructions + delegate +
                        briefBlock +
                        providers.handoff(nonSummaryHistory, ActiveProvider.AGY, freshSession) + history.resumeContext(clean)
                    if (!ownsTurn()) return
                    var attachmentChars = 0
                    val response = client.sendPrompt(scope, sid, clean, imagesToSend, filesToSend, extraDirs, context,
                        turnKey = turn.key, measureAttachment = { attachmentChars += it })
                    if (attachmentChars > 0 && ownsTurn()) workspaces.update(targetWs) {
                        it.copy(messages = it.messages.withPromptSize(instructions, delegate, attachmentChars))
                    }
                    response
                } finally {
                    if (turns.current(targetWs,turn) && !turn.finishing && turnModel != null &&
                        previousModel.isNotBlank() && client.hasSession(sid)) {
                        kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                            runCatching {
                                kotlinx.coroutines.withTimeoutOrNull(3000) { client.setModel(scope, sid, previousModel) }
                            }
                        }
                    }
                }
            }
                .onSuccess { resEl ->
                    if (!ownsTurn()) return
                    // Extract optional usage summary from session/prompt RPC response
                    val resObj = resEl as? JsonObject
                    val usage = resObj?.get("usage") as? JsonObject
                    if (usage != null) {
                        val inTok = usage["inputTokens"].asLongOrNull() ?: 0L
                        val outTok = usage["outputTokens"].asLongOrNull() ?: 0L
                        val totTok = usage["totalTokens"].asLongOrNull() ?: (inTok + outTok)
                        if (totTok > 0L) {
                            workspaces.update(targetWs) { s ->
                                s.withReportedUsage(inTok, outTok, totTok)
                            }
                        }
                    }
                    val stopReason = resObj?.get("stopReason").asStringOrNull()
                    val hitLimit = stopReason in setOf("max_turn_requests", "max_tokens")
                    val success = !turn.cancelled && stopReason !in setOf("cancelled", "refusal", "max_turn_requests", "max_tokens")
                    if (hitLimit) {
                        _uiState.update {
                            if (it.activeWorkspace == targetWs) {
                                it.copy(statusBanner = uiText("Yanıt sınırında duraklatıldı. Kaldığın yerden devam et ile sürdürebilirsiniz."))
                            } else it
                        }
                    }
                    if (success) providers.hints.confirm(hintKey, fullHints)
                    if (success && providers.continueDelegation(delegation, targetWs, turn, clean, imagesToSend, filesToSend, extraDirs)) return
                    completeTurn(targetWs, turn, success)
                    StudioEngineService.start(
                        context = application,
                        status = uiText("Gömülü Antigravity motoru arka planda aktif"),
                        holdWakeLock = _uiState.value.wakeLockEnabled,
                    )
                    refreshLiveQuota()
                }
                .onFailure { err ->
                    if (err is kotlinx.coroutines.CancellationException) throw err
                    if (!ownsTurn()) return
                    completeTurn(targetWs, turn, false)
                    StudioEngineService.start(
                        context = application,
                        status = uiText("Gömülü Antigravity motoru hazır"),
                        holdWakeLock = _uiState.value.wakeLockEnabled,
                    )
                    _uiState.update { it.acpFailure(err, uiText("Yanıt hatası: {0}", err.message)) }
                }
        }
    }
}

internal fun IdeUiState.acpFailure(error: Throwable, fallback: String): IdeUiState {
    if (!error.needsSignIn()) return copy(errorMessage = fallback)
    val active = activeProvider == ActiveProvider.AGY
    return copy(authenticated = false, pendingAuthUrl = null,
        showGoogleLoginDialog = active || showGoogleLoginDialog,
        errorMessage = if (active) uiText("Antigravity oturumu sona erdi. Google hesabınızla yeniden giriş yapın.") else errorMessage)
}
