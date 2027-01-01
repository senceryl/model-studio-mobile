package com.modelstudio.mobile.ui.settings

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.modelstudio.mobile.uiText
import com.modelstudio.mobile.viewmodel.IdeViewModel
import com.modelstudio.mobile.viewmodel.IdeUiState

@Composable
internal fun SettingsRoute(viewModel: IdeViewModel, state: IdeUiState) {
    SettingsHub(state.settingsSubTab == 1, { viewModel.setSettingsSubTab(0) }) { page ->
        if (page.device && !viewModel.studio.nativeArm) {
            Text(uiText("Yerel Termux / PRoot Ubuntu terminali için ARM64 Android cihaz gerekli."))
            return@SettingsHub
        }
        when (page) {
            PreferencesPage.APPEARANCE -> AppearancePreferences(
                state = state,
                onUpdateConfig = { viewModel.applySettings(it) },
                onToggleShowTokenUsage = { viewModel.setShowTokenUsage(it) },
            )
            PreferencesPage.REMOTE -> RemotePreferences(
                desktop = viewModel.desktop,
                state = state,
                onToggleBackground = viewModel::setBackgroundRemote,
                onOpenUrl = { viewModel.privilegeEngine.openGoogleAuthInBrowser(it) },
                onStartOfficialRemote = { viewModel.startOfficialRemoteControl() },
                onStopOfficialRemote = { viewModel.stopOfficialRemoteControl() },
                onRefreshOfficialRemote = { viewModel.refreshOfficialRemoteControl() },
                onExportHandoff = { viewModel.exportSessionHandoff() },
                onImportHandoff = { viewModel.importSessionHandoff(it) },
            )
            PreferencesPage.MODELS -> ModelsPreferences(
                state = state,
                workModePanel = { com.modelstudio.mobile.ui.studio.WorkModePanel(viewModel,state) },
                onSetDefaultAgentNow = { viewModel.setDefaultAgent() },
            )
            PreferencesPage.TEAM -> TeamPreferences(
                onManageTeam = {
                    viewModel.setAgentsSubTab(1)
                    viewModel.selectTab(com.modelstudio.mobile.viewmodel.IdeTab.QUOTA)
                },
                state = state,
                onUpdateOrchestratorPolicy = { en, p, cm, mw, uv, ap ->
                    viewModel.updateOrchestratorPolicy(en, p, cm, mw, uv, ap)
                },
            )
            PreferencesPage.AUTOMATIONS -> AutomationsPreferences(
                scheduler = viewModel.automationScheduler,
                activeWorkspace = state.activeWorkspace,
                activeProviderId = state.activeProvider.id,
                onUpsert = viewModel::upsertAutomation,
                onToggle = viewModel::toggleAutomation,
                onDelete = viewModel::deleteAutomation,
                onRunNow = viewModel::runAutomationNow,
                onCancelRun = viewModel::cancelAutomation,
            )
            PreferencesPage.PRIVACY -> PrivacyPreferences(
                state = state,
                onUpdateConfig = { viewModel.applySettings(it) },
            )
            PreferencesPage.EXTENSIONS -> ExtensionsPreferences(
                state = state,
                onToggleMcp = { name, enabled -> viewModel.setMcpServerEnabled(name, enabled) },
                onSaveMcp = { viewModel.saveMcpServer(it) },
                onDeleteMcp = { viewModel.deleteMcpServer(it) },
                onImportMcpJson = { viewModel.importMcpConfigJson(it) },
            )
            PreferencesPage.ACCOUNT -> com.modelstudio.mobile.ui.studio.UnifiedConnectionsTab(
                viewModel, state, viewModel.studio
            )
            PreferencesPage.ENVIRONMENT -> EnvironmentPreferences(
                state = state,
                onRunTermuxCommand = { viewModel.runTermuxCommand(it) },
                onInstallTermuxPackage = { viewModel.installTermuxPackage(it) },
                onRunTermuxSelfTest = { viewModel.runTermuxSelfTest() },
                onRepairTermux = { viewModel.repairTermuxEnvironment() },
                onInstallUbuntu = { viewModel.installUbuntuDistro() },
                onRemoveUbuntu = { viewModel.removeUbuntuDistro() },
                onTestUbuntu = { viewModel.testUbuntuDistro() },
                onRunUbuntuCommand = { viewModel.runUbuntuCommand(it) },
                onSelectShellRuntime = { viewModel.setActiveShellRuntime(it) },
            )
            PreferencesPage.POWER -> PowerPreferences(
                state = state,
                onToggleWakeLock = { viewModel.setWakeLockEnabled(it) },
            )
            PreferencesPage.PERMISSIONS -> PermissionsPreferences(
                wireless = viewModel.wireless,
                state = state,
                pcAdbCommand = viewModel.privilegeEngine.buildPcAdbGrantCommand(),
                biometricCapable = viewModel.biometricGuard.isDeviceBiometricCapable(),
                auditEntries = viewModel.readSecurityAuditLog(),
                onToggleBiometricGuard = viewModel::setBiometricGuardEnabled,
                onClearAuditLog = viewModel::clearSecurityAuditLog,
                onRecheckPrivileges = { viewModel.recheckPrivileges() },
                onAutoGrantPermissions = { viewModel.autoGrantAllPermissionsNow() },
                onRequestShizuku = { viewModel.requestShizukuPermission() },
                onOpenShizuku = { viewModel.privilegeEngine.openShizukuApp() },
                onOpenAllFiles = { viewModel.privilegeEngine.openAllFilesSettings() },
                onOpenBatterySettings = { viewModel.privilegeEngine.openBatteryOptimizationSettings() },
                onOpenAppDetailsSettings = { viewModel.privilegeEngine.openAppDetailsSettings() },
                onOpenNotificationSettings = { viewModel.privilegeEngine.openNotificationSettings() },
                onOpenDeveloperOptions = { viewModel.privilegeEngine.openDeveloperOptions() },
            )
            PreferencesPage.TOOLS -> ToolsPreferences(
                onCaptureScreen = { viewModel.captureScreenNow() },
                onDumpUiTree = { viewModel.dumpScreenUiTreeNow() },
                onRunShellCommand = { viewModel.runPrivilegedCommand(it) },
            )
            PreferencesPage.SHELL -> ShellPreferences(
                pty = viewModel.pty,
                state = state,
                onAddTerminalTab = { viewModel.addTerminalTab(it) },
                onSelectTerminalTab = { viewModel.selectTerminalTab(it) },
                onCloseTerminalTab = { viewModel.closeTerminalTab(it) },
                onRunTerminalTabCommand = { tabId, cmd -> viewModel.runTerminalTabCommand(tabId, cmd) },
                onStop = viewModel::stopTerminal,
                onInput = viewModel::terminalInput,
                onClearTerminalTabLogs = { viewModel.clearTerminalTabLogs(it) },
                onClearLogs = { viewModel.clearDeviceLogs() },
            )
        }
    }
}
