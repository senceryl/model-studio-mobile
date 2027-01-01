package com.modelstudio.mobile.viewmodel

import com.modelstudio.mobile.data.ActiveProvider
import com.modelstudio.mobile.data.SlashCommandItem
import com.modelstudio.mobile.runtime.ShellRuntimeMode
import com.modelstudio.mobile.uiText
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

internal data class SlashCommandCallbacks(
    val executeProviderCommand: (SlashCommandItem, String) -> Unit,
    val openAgentOffice: () -> Unit,
    val openBtwSheet: (String) -> Unit,
    val openArtifactSheet: () -> Unit,
    val openCodeSearchSheet: (String) -> Unit,
    val openTasksSheet: () -> Unit,
    val openRewindSheet: () -> Unit,
    val forkCurrentSession: (String) -> Unit,
    val openAddDirSheet: (String) -> Unit,
    val refreshLocalState: (Boolean) -> Unit,
    val openCustomizationsSheet: (Int) -> Unit,
    val openChangelogSheet: () -> Unit,
    val triggerVoiceDictation: () -> Unit,
    val setWakeLockEnabled: (Boolean) -> Unit,
    val refreshAllProviderQuotas: () -> Unit,
    val startOfficialRemoteControl: () -> Unit,
    val stopOfficialRemoteControl: () -> Unit,
    val refreshOfficialRemoteControl: () -> Unit,
    val isUbuntuInstalled: () -> Boolean,
    val setActiveShellRuntime: (ShellRuntimeMode) -> Unit,
    val runTermuxCommand: (String) -> Unit,
    val runGitCliCommand: (String) -> Unit,
    val openPreviewWithUrl: (String) -> Unit,
    val resolveSmartDefaultPreviewUrl: () -> String,
    val scanLocalhostPorts: () -> Unit,
    val dispatchPromptNow: (String) -> Unit,
    val startNewSession: () -> Unit,
    val renameConversation: (String, String) -> Unit,
    val exportCurrentConversation: () -> Unit,
    val copyLastReplyToClipboard: (String) -> Unit,
    val appendContextSummaryMessage: () -> Unit,
    val appendSystemStatusMessage: () -> Unit,
    val runDoctorDiagnostics: () -> Unit,
    val sendPrompt: (String) -> Boolean,
    val openAutomations: (String) -> Unit = {},
    val openHandoff: () -> Unit = {},
    val createGitCheckpoint: () -> Unit = {},
)

/**
 * Decoupled slash-command router for chat commands.
 */
internal class SlashCommandRouter(
    private val uiState: MutableStateFlow<IdeUiState>,
    private val callbacks: SlashCommandCallbacks,
) {
    fun execute(cmd: SlashCommandItem, extraArgs: String = "") {
        val args = extraArgs.trim()
        when (cmd.uiAction) {
            "switch_provider", "open_provider_cli", "open_models", "set_effort",
            "set_mode", "open_login", "logout" -> callbacks.executeProviderCommand(cmd, args)
            "open_office" -> callbacks.openAgentOffice()
            "open_btw" -> callbacks.openBtwSheet(args)
            "open_artifacts" -> callbacks.openArtifactSheet()
            "open_codesearch" -> callbacks.openCodeSearchSheet(args)
            "open_tasks" -> callbacks.openTasksSheet()
            "open_rewind" -> callbacks.openRewindSheet()
            "fork_session" -> callbacks.forkCurrentSession(args)
            "open_add_dir" -> callbacks.openAddDirSheet(args)
            "open_automations" -> callbacks.openAutomations(args)
            "open_handoff" -> callbacks.openHandoff()
            "git_checkpoint" -> callbacks.createGitCheckpoint()
            "open_customizations" -> handleCustomizations(cmd, args)
            "open_changelog" -> callbacks.openChangelogSheet()
            "start_voice" -> callbacks.triggerVoiceDictation()
            "toggle_wakelock" -> callbacks.setWakeLockEnabled(!uiState.value.wakeLockEnabled)
            "open_quota" -> {
                val targetSubTab = when (cmd.command.lowercase()) {
                    "/accounts" -> 0
                    "/team" -> 1
                    else -> 2
                }
                uiState.update { it.copy(activeTab = IdeTab.QUOTA, agentsSubTab = targetSubTab) }
                if (targetSubTab == 2) callbacks.refreshAllProviderQuotas()
            }
            "official_remote" -> {
                uiState.update { it.copy(activeTab = IdeTab.SETTINGS, settingsSubTab = 0) }
                when (args.lowercase()) {
                    "start", "on", "aç" -> callbacks.startOfficialRemoteControl()
                    "stop", "off", "kapat" -> callbacks.stopOfficialRemoteControl()
                    "status", "durum" -> callbacks.refreshOfficialRemoteControl()
                }
            }
            "open_config" -> handleOpenConfig(cmd)
            "open_device" -> handleOpenDevice(cmd, args)
            "open_workspace_projects" -> uiState.update { it.copy(activeTab = IdeTab.WORKSPACE, workspaceSubTab = 0) }
            "open_workspace_files" -> uiState.update { it.copy(activeTab = IdeTab.WORKSPACE, workspaceSubTab = 1) }
            "open_workspace_diff" -> {
                if (cmd.command == "/git" && args.isNotBlank()) {
                    callbacks.runGitCliCommand(args)
                } else {
                    uiState.update { it.copy(activeTab = IdeTab.WORKSPACE, workspaceSubTab = 2) }
                    callbacks.refreshLocalState(true)
                }
            }
            "open_preview" -> handleOpenPreview(cmd, args)
            "open_history" -> uiState.update { it.copy(openDrawerTrigger = it.openDrawerTrigger + 1) }
            "new_session" -> callbacks.startNewSession()
            "rename_session" -> {
                val sid = uiState.value.activeSessionId
                if (sid != null && args.isNotBlank()) {
                    callbacks.renameConversation(sid, args)
                } else {
                    uiState.update { it.copy(statusBanner = uiText("Kullanım: /rename Yeni Sohbet Başlığı")) }
                }
            }
            "delete_session" -> {
                val sid = uiState.value.activeSessionId
                if (sid != null) {
                    uiState.update { it.copy(pendingChatDeletion = sid) }
                } else {
                    uiState.update { it.copy(statusBanner = uiText("Silinecek aktif sohbet yok.")) }
                }
            }
            "export_chat" -> callbacks.exportCurrentConversation()
            "copy_last_reply" -> callbacks.copyLastReplyToClipboard(args)
            "show_status" -> {
                if (cmd.command.equals("/context", ignoreCase = true)) {
                    callbacks.appendContextSummaryMessage()
                } else {
                    callbacks.appendSystemStatusMessage()
                }
            }
            "run_doctor" -> callbacks.runDoctorDiagnostics()
            "show_help" -> uiState.update { it.copy(showSlashPaletteTrigger = it.showSlashPaletteTrigger + 1) }
            else -> {
                val prompt = if (args.isNotBlank()) "${cmd.command} $args" else cmd.command
                callbacks.sendPrompt(prompt)
            }
        }
    }

    private fun handleCustomizations(cmd: SlashCommandItem, args: String) {
        when {
            cmd.command == "/skills" && args.equals("reload", ignoreCase = true) -> {
                callbacks.refreshLocalState(true)
                uiState.update { it.copy(statusBanner = uiText("Skill ve komut kataloğu diskten yenilendi ✓")) }
            }
            cmd.command == "/rules" -> callbacks.openCustomizationsSheet(0)
            cmd.command == "/workflows" -> callbacks.openCustomizationsSheet(1)
            cmd.command == "/skills" -> callbacks.openCustomizationsSheet(2)
            cmd.command == "/hooks" -> callbacks.openCustomizationsSheet(3)
            else -> callbacks.openCustomizationsSheet(0)
        }
    }

    private fun handleOpenConfig(cmd: SlashCommandItem) {
        when (cmd.command.lowercase()) {
            "/plugins" -> {
                callbacks.openCustomizationsSheet(2)
                uiState.update { it.copy(statusBanner = uiText("Skill, kural, workflow ve hook özelleştirmeleri açıldı")) }
            }
            "/permissions" -> {
                when (uiState.value.activeProvider) {
                    ActiveProvider.CODEX, ActiveProvider.CLAUDE, ActiveProvider.OPENCODE -> {
                        uiState.update {
                            it.copy(
                                activeTab = IdeTab.QUOTA,
                                agentsSubTab = 0,
                                statusBanner = uiText("Sağlayıcı yetki/sandbox ayarları açıldı"),
                            )
                        }
                    }
                    else -> uiState.update { it.copy(activeTab = IdeTab.SETTINGS, settingsSubTab = 0) }
                }
            }
            else -> uiState.update { it.copy(activeTab = IdeTab.SETTINGS, settingsSubTab = 0) }
        }
    }

    private fun handleOpenDevice(cmd: SlashCommandItem, args: String) {
        if (cmd.command.equals("/proot", ignoreCase = true) && callbacks.isUbuntuInstalled()) {
            callbacks.setActiveShellRuntime(ShellRuntimeMode.PROOT_UBUNTU)
            uiState.update {
                it.copy(
                    activeTab = IdeTab.SETTINGS,
                    settingsSubTab = 1,
                    statusBanner = uiText("PRoot Ubuntu (glibc) ortamı etkinleştirildi ✓"),
                )
            }
        } else {
            uiState.update { it.copy(activeTab = IdeTab.SETTINGS, settingsSubTab = 1) }
            if (cmd.command == "/termux" && args.isNotBlank()) {
                callbacks.runTermuxCommand(args)
            }
        }
    }

    private fun handleOpenPreview(cmd: SlashCommandItem, args: String) {
        val urlCandidate = args.takeIf { it.isNotBlank() && looksLikeBrowserTarget(it) }
        if (urlCandidate != null) {
            callbacks.openPreviewWithUrl(urlCandidate)
        } else {
            val smart = callbacks.resolveSmartDefaultPreviewUrl()
            uiState.update { s ->
                s.copy(
                    activeTab = IdeTab.CHAT,
                    splitPreviewInChat = true,
                    previewUrl = smart,
                    statusBanner = uiText("Uygulama içi yan ekran tarayıcı açıldı"),
                )
            }
            callbacks.scanLocalhostPorts()
            if (args.isNotBlank()) {
                callbacks.dispatchPromptNow("${cmd.command} $args")
            }
        }
    }

    companion object {
        fun looksLikeBrowserTarget(raw: String): Boolean {
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.contains(' ') || trimmed.contains('\n')) return false
            val portOnly = trimmed.toIntOrNull()
            if (portOnly != null && portOnly in 1..65535) return true
            val lower = trimmed.lowercase()
            return lower.startsWith("http://") ||
                lower.startsWith("https://") ||
                lower.startsWith("file://") ||
                lower.startsWith("localhost") ||
                lower.startsWith("127.0.0.1") ||
                Regex("""^[a-z0-9-]+(\.[a-z0-9-]+)+(:\d+)?(/.*)?$""").matches(lower)
        }
    }
}
