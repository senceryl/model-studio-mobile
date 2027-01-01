package com.modelstudio.mobile.viewmodel

import com.modelstudio.mobile.data.*
import com.modelstudio.mobile.runtime.*
import com.modelstudio.mobile.studio.*
import com.modelstudio.mobile.uiText
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

internal class ProviderCommands(
    private val _uiState: MutableStateFlow<IdeUiState>,
    private val studio: Studio,
    private val setActiveProvider: (ActiveProvider) -> Unit,
    private val sendPrompt: (String) -> Unit,
    private val openProviderCliTerminal: (Agent, List<String>) -> Unit,
    private val configure: (ActiveProvider, String?, String?) -> Unit,
    private val runSinglePromptWithTemporaryModel: (ModelQuotaItem, String) -> Unit,
    private val selectModel: (ModelQuotaItem) -> Unit,
    private val refreshAllProviderQuotas: () -> Unit,
    private val setWorkMode: (ActiveProvider, String) -> Unit,
    private val openGoogleLoginDialog: () -> Unit,
    private val logoutGoogle: () -> Unit,
) {
    fun execute(cmd: SlashCommandItem, args: String) {
        when (cmd.uiAction) {
            "switch_provider" -> {
                when (cmd.command.lowercase()) {
                    "/opencode" -> {
                        setActiveProvider(ActiveProvider.OPENCODE)
                        if (args.isNotBlank()) sendPrompt(args)
                    }
                    "/codex" -> {
                        setActiveProvider(ActiveProvider.CODEX)
                        if (args.isNotBlank()) sendPrompt(args)
                    }
                    "/claude" -> {
                        setActiveProvider(ActiveProvider.CLAUDE)
                        if (args.isNotBlank()) sendPrompt(args)
                    }
                    "/agy" -> {
                        setActiveProvider(ActiveProvider.AGY)
                        if (args.isNotBlank()) sendPrompt(args)
                    }
                    "/team" -> {
                        setActiveProvider(ActiveProvider.TEAM)
                        if (args.isNotBlank()) sendPrompt(args)
                        else _uiState.update { it.copy(activeTab = IdeTab.QUOTA, agentsSubTab = 1) }
                    }
                }
            }
            "open_provider_cli" -> {
                val targetAgent = if (cmd.command == "/opencode-cli" ||
                    (_uiState.value.activeProvider == ActiveProvider.TEAM && studio.room.leader == Agent.OPENCODE))
                    Agent.OPENCODE else when (_uiState.value.activeProvider) {
                    ActiveProvider.OPENCODE -> Agent.OPENCODE
                    ActiveProvider.CLAUDE -> Agent.CLAUDE
                    ActiveProvider.CODEX -> Agent.CODEX
                    else -> if (studio.engines.packages.ready(Agent.CODEX)) Agent.CODEX else Agent.CLAUDE
                }
                if (!studio.nativeArm) {
                    _uiState.update { it.copy(errorMessage = uiText("Etkileşimli yerel CLI için ARM64 Android cihaz gerekli.")) }
                } else if (!studio.engines.packages.ready(targetAgent)) {
                    _uiState.update {
                        it.copy(
                            activeTab = IdeTab.QUOTA,
                            agentsSubTab = 0,
                            statusBanner = uiText("{0} CLI henüz kurulu değil. Ajanlar sekmesinden kurabilirsiniz.", targetAgent.title),
                        )
                    }
                } else {
                    if (targetAgent == Agent.OPENCODE) {
                        val model = studio.data.profile(targetAgent).model.ifBlank { com.modelstudio.mobile.studio.OPEN_CODE_DEFAULT }
                        openProviderCliTerminal(targetAgent, com.modelstudio.mobile.studio.openCodeArgs(
                            model, _uiState.value.workspaceContextStore.openCodeMode, null, interactive = true))
                    } else openProviderCliTerminal(targetAgent, emptyList())
                }
            }
            "open_models" -> {
                val activeProv = _uiState.value.activeProvider
                if (args.isNotBlank()) {
                    val tokens = args.split(Regex("\\s+"), limit = 2)
                    val firstToken = tokens.firstOrNull().orEmpty()
                    val trailingPrompt = tokens.getOrNull(1)?.trim().orEmpty()
                    when (activeProv) {
                        ActiveProvider.OPENCODE -> {
                            if (!com.modelstudio.mobile.studio.validOpenCodeModel(firstToken)) {
                                _uiState.update { it.copy(errorMessage=uiText("Geçersiz model kimliği")) }
                                return
                            }
                            configure(activeProv, firstToken, "")
                            if (studio.data.profile(Agent.OPENCODE).model == firstToken && trailingPrompt.isNotBlank())
                                sendPrompt(trailingPrompt)
                            return
                        }
                        ActiveProvider.CODEX, ActiveProvider.CLAUDE -> {
                            val list = if (activeProv == ActiveProvider.CODEX) _uiState.value.codexModels else _uiState.value.claudeModels
                            val exact = list.firstOrNull { it.id.equals(args,true) || it.label.equals(args,true) }
                            val matched = exact ?: list.firstOrNull {
                                it.id.equals(firstToken,true) || it.label.equals(firstToken,true)
                            } ?: list.firstOrNull { it.id.contains(firstToken,true) || it.label.contains(firstToken,true) }
                            configure(activeProv, matched?.id ?: firstToken, null)
                            if (matched != null && exact == null && trailingPrompt.isNotBlank()) sendPrompt(trailingPrompt)
                            return
                        }
                        else -> {
                            val matched = _uiState.value.quota.models.firstOrNull {
                                it.id.equals(args, ignoreCase = true) ||
                                    it.label.equals(args, ignoreCase = true) ||
                                    it.id.contains(args, ignoreCase = true) ||
                                    it.label.contains(args, ignoreCase = true)
                            } ?: if (trailingPrompt.isNotBlank()) {
                                _uiState.value.quota.models.firstOrNull {
                                    it.id.equals(firstToken, ignoreCase = true) ||
                                        it.label.equals(firstToken, ignoreCase = true) ||
                                        it.id.contains(firstToken, ignoreCase = true) ||
                                        it.label.contains(firstToken, ignoreCase = true)
                                }
                            } else null

                            if (matched != null && trailingPrompt.isNotBlank() &&
                                !_uiState.value.quota.models.any { it.id.equals(args, ignoreCase = true) || it.label.equals(args, ignoreCase = true) }
                            ) {
                                runSinglePromptWithTemporaryModel(matched, trailingPrompt)
                                return
                            } else if (matched != null) {
                                selectModel(matched)
                                return
                            }
                        }
                    }
                }
                _uiState.update { it.copy(activeTab = IdeTab.QUOTA, agentsSubTab = 2) }
                refreshAllProviderQuotas()
            }
            "set_effort" -> {
                val cleanEffort = args.lowercase()
                if (cleanEffort in setOf("none", "minimal", "low", "medium", "high", "xhigh", "max", "ultra", "persistent", "default", "auto")) {
                    val value = if (cleanEffort == "default" || cleanEffort == "auto") "" else cleanEffort
                    val targetProvider = when (_uiState.value.activeProvider) {
                        ActiveProvider.TEAM -> when (studio.room.leader) {
                            Agent.CODEX -> ActiveProvider.CODEX
                            Agent.CLAUDE -> ActiveProvider.CLAUDE
                            Agent.AGY -> ActiveProvider.AGY
                            Agent.OPENCODE -> ActiveProvider.OPENCODE
                            null -> null
                        }
                        else -> _uiState.value.activeProvider
                    }
                    when (targetProvider) {
                        ActiveProvider.OPENCODE -> configure(ActiveProvider.OPENCODE,null,value)
                        ActiveProvider.CODEX -> configure(ActiveProvider.CODEX,null,value)
                        ActiveProvider.CLAUDE -> {
                            val claudeEff = if (value.isBlank()) "" else UnifiedProviderParser.normalizeEffortForProvider(Agent.CLAUDE, value).orEmpty()
                            configure(ActiveProvider.CLAUDE,null,claudeEff)
                        }
                        ActiveProvider.AGY -> configure(ActiveProvider.AGY,null,value)
                        else -> _uiState.update {
                            it.copy(
                                activeTab = IdeTab.QUOTA,
                                agentsSubTab = 2,
                                statusBanner = uiText("Ekip modunda efor seçmek için önce bir ana ajan seçin veya Limitler sekmesinden ayarlayın"),
                            )
                        }
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            statusBanner = uiText("Kullanım: /effort auto|low|medium|high|xhigh|max|ultra"),
                            activeTab = IdeTab.QUOTA,
                            agentsSubTab = 2,
                        )
                    }
                }
            }
            "set_mode" -> setWorkMode(_uiState.value.activeProvider,args)
            "open_login" -> {
                when (_uiState.value.activeProvider) {
                    ActiveProvider.CODEX -> {
                        if (studio.nativeArm && studio.engines.packages.ready(Agent.CODEX)) {
                            val loginArgs = if (args.contains("device", ignoreCase = true) || args.contains("cihaz", ignoreCase = true)) {
                                listOf("login", "--device-auth")
                            } else {
                                listOf("login")
                            }
                            openProviderCliTerminal(Agent.CODEX, loginArgs)
                        } else {
                            _uiState.update { it.copy(activeTab = IdeTab.QUOTA, agentsSubTab = 0, statusBanner = uiText("Codex giriş veya API kurulumu için Ajanlar sekmesi açıldı")) }
                        }
                    }
                    ActiveProvider.CLAUDE -> {
                        if (studio.nativeArm && studio.engines.packages.ready(Agent.CLAUDE)) {
                            openProviderCliTerminal(Agent.CLAUDE, listOf("auth", "login"))
                        } else {
                            _uiState.update { it.copy(activeTab = IdeTab.QUOTA, agentsSubTab = 0, statusBanner = uiText("Claude giriş veya API kurulumu için Ajanlar sekmesi açıldı")) }
                        }
                    }
                    ActiveProvider.OPENCODE -> {
                        if (studio.nativeArm && studio.engines.packages.ready(Agent.OPENCODE)) {
                            openProviderCliTerminal(Agent.OPENCODE, listOf("auth", "login"))
                        } else {
                            _uiState.update { it.copy(activeTab = IdeTab.QUOTA, agentsSubTab = 0, statusBanner = uiText("OpenCode giriş veya API kurulumu için Ajanlar sekmesi açıldı")) }
                        }
                    }
                    ActiveProvider.AGY -> openGoogleLoginDialog()
                    ActiveProvider.TEAM -> _uiState.update { it.copy(activeTab = IdeTab.QUOTA, agentsSubTab = 0) }
                }
            }
            "logout" -> {
                when (_uiState.value.activeProvider) {
                    ActiveProvider.CODEX -> {
                        if (studio.nativeArm && studio.engines.packages.ready(Agent.CODEX)) {
                            openProviderCliTerminal(Agent.CODEX, listOf("logout"))
                        } else {
                            studio.forget(Agent.CODEX)
                            _uiState.update { it.copy(statusBanner = uiText("Codex anahtarı temizlendi")) }
                        }
                    }
                    ActiveProvider.CLAUDE -> {
                        if (studio.nativeArm && studio.engines.packages.ready(Agent.CLAUDE)) {
                            openProviderCliTerminal(Agent.CLAUDE, listOf("auth", "logout"))
                        } else {
                            studio.forget(Agent.CLAUDE)
                            _uiState.update { it.copy(statusBanner = uiText("Claude anahtarı temizlendi")) }
                        }
                    }
                    ActiveProvider.OPENCODE -> {
                        if (studio.nativeArm && studio.engines.packages.ready(Agent.OPENCODE)) {
                            openProviderCliTerminal(Agent.OPENCODE, listOf("auth", "logout"))
                        } else {
                            studio.forget(Agent.OPENCODE)
                            _uiState.update { it.copy(statusBanner = uiText("OpenCode anahtarı temizlendi")) }
                        }
                    }
                    ActiveProvider.AGY -> logoutGoogle()
                    ActiveProvider.TEAM -> _uiState.update {
                        it.copy(
                            activeTab = IdeTab.QUOTA,
                            agentsSubTab = 0,
                            statusBanner = uiText("Çıkış yapmak istediğiniz sağlayıcıyı Bağlantılar sekmesinden seçin"),
                        )
                    }
                }
            }
        }
    }
}
