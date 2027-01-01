package com.modelstudio.mobile.viewmodel

import com.modelstudio.mobile.data.*
import com.modelstudio.mobile.runtime.*
import com.modelstudio.mobile.studio.Agent
import com.modelstudio.mobile.studio.ClaudeQuotaClient
import com.modelstudio.mobile.studio.Studio
import com.modelstudio.mobile.uiText
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex

internal class ProviderQuotas(
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<IdeUiState>,
    private val studio: Studio,
    private val runtime: StudioRuntime,
    private val quotaClient: CloudCodeQuotaClient,
    private val modelList: () -> List<ModelQuotaItem>,
    private val accountEpoch: () -> Long,
    private val isProviderReady: (ActiveProvider) -> Boolean,
) {
    private val claudeQuotaClient by lazy { ClaudeQuotaClient(studio.engines) }
    private val quotaRefreshMutex = Mutex()
    private val codexQuotaMutex = Mutex()
    private val claudeQuotaMutex = Mutex()

    fun refreshAllProviderQuotas() {
        refreshProviderQuota(ActiveProvider.OPENCODE)
        refreshProviderQuota(ActiveProvider.AGY)
        refreshProviderQuota(ActiveProvider.CODEX)
        refreshProviderQuota(ActiveProvider.CLAUDE)
    }

    fun refreshProviderQuota(provider: ActiveProvider) {
        when (provider) {
            ActiveProvider.AGY -> {
                if (state.value.authenticated || runtime.agy.hasSavedOAuthToken()) {
                    refreshLiveQuota()
                } else {
                    state.update { s ->
                        s.copy(
                            providerQuotas = s.providerQuotas + (
                                ActiveProvider.AGY to ProviderQuotaState(
                                    provider = ActiveProvider.AGY,
                                    connected = false,
                                    connectionLabel = if (studio.nativeArm) uiText("Google hesabı bağlı değil") else uiText("ARM64 cihaz gerekli"),
                                    source = uiText("Bağlı değil"),
                                    updatedAtMs = System.currentTimeMillis(),
                                )
                            )
                        )
                    }
                }
            }
            ActiveProvider.CODEX -> {
                scope.launch {
                    if (!codexQuotaMutex.tryLock()) return@launch
                    try {
                        state.update { s ->
                            val cur = s.providerQuotas[ActiveProvider.CODEX]
                                ?: ProviderQuotaState(provider = ActiveProvider.CODEX)
                            s.copy(providerQuotas = s.providerQuotas + (ActiveProvider.CODEX to cur.copy(refreshing = true)))
                        }
                        val revision = studio.accountVersion(Agent.CODEX)
                        val prof = studio.data.profile(Agent.CODEX)
                        val qState = try {
                            studio.engines.liveCatalog.refreshCodexLiveQuota(prof)
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (e: Throwable) {
                            val prev = state.value.providerQuotas[ActiveProvider.CODEX]
                                ?: ProviderQuotaState(provider = ActiveProvider.CODEX)
                            prev.copy(refreshing = false, error = com.modelstudio.mobile.studio.clean(e.message.orEmpty()).take(160))
                        }
                        if (revision != studio.accountVersion(Agent.CODEX) || prof != studio.data.profile(Agent.CODEX)) {
                            state.update { current -> current.copy(providerQuotas = current.providerQuotas - ActiveProvider.CODEX) }
                            return@launch
                        }
                        val snap = studio.engines.liveCatalog.currentCache()
                        val codexModelsNow = studio.engines.liveCatalog.codexModels(prof.api)
                        state.update { s ->
                            s.copy(
                                codexModels = codexModelsNow,
                                codexModelsSource = snap.codexSource.ifBlank { s.codexModelsSource },
                                providerQuotas = s.providerQuotas + (ActiveProvider.CODEX to qState.copy(refreshing = false)),
                            )
                        }
                    } finally {
                        codexQuotaMutex.unlock()
                    }
                }
            }
            ActiveProvider.CLAUDE -> {
                scope.launch {
                    if (!claudeQuotaMutex.tryLock()) return@launch
                    val revision = studio.accountVersion(Agent.CLAUDE)
                    try {
                        val prof = studio.data.profile(Agent.CLAUDE)
                        val qState = withContext(Dispatchers.IO) {
                            claudeQuotaClient.readStatus(prof)
                        }
                        if (revision != studio.accountVersion(Agent.CLAUDE) || prof != studio.data.profile(Agent.CLAUDE)) return@launch
                        state.update { s ->
                            s.copy(
                                providerQuotas = s.providerQuotas + (ActiveProvider.CLAUDE to qState.copy(refreshing = false)),
                            )
                        }
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (e: Exception) {
                        if (revision != studio.accountVersion(Agent.CLAUDE)) return@launch
                        state.update { current ->
                            val failed = ProviderQuotaState(provider = ActiveProvider.CLAUDE,
                                refreshing = false, error = com.modelstudio.mobile.studio.clean(e.message.orEmpty()).take(160))
                            current.copy(providerQuotas = current.providerQuotas + (ActiveProvider.CLAUDE to failed))
                        }
                    } finally {
                        claudeQuotaMutex.unlock()
                    }
                }
            }
            ActiveProvider.OPENCODE -> {
                val p = studio.data.profile(Agent.OPENCODE)
                val quota = ProviderQuotaState(provider, connected=isProviderReady(provider),
                    connectionLabel=if (p.api) "API" else "CLI", source="OpenCode", updatedAtMs=System.currentTimeMillis())
                state.update { it.copy(providerQuotas=it.providerQuotas + (provider to quota)) }
            }
            ActiveProvider.TEAM -> refreshAllProviderQuotas()
        }
    }

    fun refreshLiveQuota() {
        if (!state.value.authenticated && !runtime.agy.hasSavedOAuthToken()) return
        scope.launch {
            val epoch = accountEpoch()
            if (!quotaRefreshMutex.tryLock()) return@launch
            try {
                state.update { s ->
                    val curAgy = s.providerQuotas[ActiveProvider.AGY]
                        ?: ProviderQuotaState(provider = ActiveProvider.AGY, connected = true)
                    s.copy(
                        isRefreshingQuota = true,
                        providerQuotas = s.providerQuotas + (ActiveProvider.AGY to curAgy.copy(refreshing = true)),
                    )
                }
                val response = try {
                    quotaClient.fetchLiveQuota(modelList())
                } catch (ce: kotlinx.coroutines.CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    null
                }
                if (epoch != accountEpoch()) return@launch
                val catalog = modelList()
                val live = if (response == null || catalog.isEmpty()) response
                    else response.copy(models = mergeModelsPreservingQuota(catalog, response.models))
                state.update { s ->
                    if (live != null && s.authenticated) {
                        val chosenId = s.selectedModelId.ifBlank { live.models.firstOrNull()?.id.orEmpty() }
                        val chosenLabel = live.models.firstOrNull { it.id == chosenId }?.label
                            ?: s.selectedModelLabel
                        launch(Dispatchers.IO) {
                            runCatching {
                                runtime.writeOrchestratorPolicyRule(
                                    store = s.workspaceContextStore,
                                    tieredModels = live.tieredModels,
                                    activeMainModelLabel = chosenLabel,
                                    extraDirs = s.attachedExtraDirs,
                                )
                            }
                        }
                        val agyState = ProviderQuotaState(
                            provider = ActiveProvider.AGY,
                            connected = true,
                            connectionLabel = "Google Antigravity (ACP)",
                            account = live.user.email.ifBlank { live.user.name },
                            plan = live.user.planName,
                            groups = live.groups,
                            models = live.models,
                            source = uiText("Google CloudCode Canlı"),
                            updatedAtMs = live.lastUpdatedMs,
                            refreshing = false,
                        )
                        s.copy(
                            quota = live,
                            providerQuotas = s.providerQuotas + (ActiveProvider.AGY to agyState),
                            selectedModelId = chosenId,
                            selectedModelLabel = chosenLabel,
                            isRefreshingQuota = false,
                        )
                    } else {
                        val prevAgy = s.providerQuotas[ActiveProvider.AGY]
                            ?: ProviderQuotaState(provider = ActiveProvider.AGY, connected = s.authenticated)
                        s.copy(
                            isRefreshingQuota = false,
                            providerQuotas = s.providerQuotas + (ActiveProvider.AGY to prevAgy.copy(refreshing = false)),
                        )
                    }
                }
            } finally {
                quotaRefreshMutex.unlock()
                if (epoch != accountEpoch() && state.value.authenticated) refreshLiveQuota()
            }
        }
    }

    fun claimBankedQuotaReset(resetId: String) {
        scope.launch {
            state.update { it.copy(isRefreshingQuota = true, errorMessage = null) }
            val epoch = accountEpoch()
            val ok = quotaClient.claimBankedReset(resetId)
            if (epoch != accountEpoch()) return@launch
            if (ok) {
                state.update { it.copy(statusBanner = uiText("Yedek kota sıfırlaması uygulandı!")) }
                refreshLiveQuota()
            } else {
                state.update {
                    it.copy(
                        isRefreshingQuota = false,
                        errorMessage = uiText("Yedek kota sıfırlaması şu an kullanılamıyor."),
                    )
                }
            }
        }
    }
}

internal fun mergeModelsPreservingQuota(
    fresh: List<ModelQuotaItem>,
    previous: List<ModelQuotaItem>,
): List<ModelQuotaItem> {
    val prevById = previous.associateBy { it.id }
    val prevByLabel = previous.associateBy { it.label }
    return fresh.map { m ->
        val old = prevById[m.id] ?: prevByLabel[m.label]
        m.copy(
            remainingFraction = m.remainingFraction ?: old?.remainingFraction,
            resetTime = m.resetTime ?: old?.resetTime,
            shortTermFraction = m.shortTermFraction ?: old?.shortTermFraction,
            shortTermResetTime = m.shortTermResetTime ?: old?.shortTermResetTime,
            weeklyFraction = m.weeklyFraction ?: old?.weeklyFraction,
            weeklyResetTime = m.weeklyResetTime ?: old?.weeklyResetTime,
            family = m.family.ifBlank { old?.family.orEmpty() },
            availabilityState = m.availabilityState.ifBlank { old?.availabilityState.orEmpty() },
            availabilityExplanation = m.availabilityExplanation.ifBlank { old?.availabilityExplanation.orEmpty() },
            tagTitle = m.tagTitle.ifBlank { old?.tagTitle.orEmpty() },
            tagDescription = m.tagDescription.ifBlank { old?.tagDescription.orEmpty() },
        )
    }
}
