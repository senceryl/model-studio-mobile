package com.modelstudio.mobile.viewmodel

import com.modelstudio.mobile.data.*
import com.modelstudio.mobile.runtime.*
import com.modelstudio.mobile.uiText
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonObject

internal class TerminalHost(
    private val application: android.app.Application,
    private val scope: CoroutineScope,
    private val _uiState: MutableStateFlow<IdeUiState>,
    private val runtime: StudioRuntime,
    private val controlServer: EmbeddedControlServer,
    private val appendDeviceLog: (String) -> Unit,
    private val acpBusy: () -> Boolean,
    private val reconnect: () -> Unit,
) {
    private val termuxManager get() = runtime.termuxManager
    fun proxyEnvMap(): Map<String, String> {
        val env = linkedMapOf<String, String>()
        env.putAll(runtime.controlEnvForProot())
        env["BROWSER"] = java.io.File(termuxManager.appDataDir, "files/proot-bin/xdg-open").absolutePath
        return env
    }

    internal val pty by lazy { com.modelstudio.mobile.runtime.PtySessions(application, scope, termuxManager, ::proxyEnvMap) }
    val tabs by lazy {
        TerminalTabs(scope, _uiState, runtime.projectsDir.absolutePath, termuxManager::isUbuntuInstalled) { ubuntu, cmd, ws, pipe ->
            if (ubuntu) termuxManager.runUbuntuCommand(cmd, ws, proxyEnvMap(), pipe = pipe)
            else termuxManager.runBashCommand(cmd, ws, proxyEnvMap(), timeoutSec = 180, pipe = pipe)
        }
    }
    val shell by lazy {
        ShellController(scope, _uiState, termuxManager, runtime.projectsDir.absolutePath,
            ::proxyEnvMap, appendDeviceLog, ::setActiveShellRuntime)
    }

    fun setActiveShellRuntime(mode: ShellRuntimeMode) {
        if (mode == ShellRuntimeMode.PROOT_UBUNTU && !termuxManager.isUbuntuInstalled()) {
            _uiState.update { it.copy(errorMessage = uiText("Önce PRoot Ubuntu ortamını kurun.")) }
            return
        }
        if (acpBusy()) {
            _uiState.update { it.copy(errorMessage = uiText("Önce etkin Antigravity yanıtını durdurun.")) }
            return
        }
        scope.launch {
            try {
                val updated = withContext(Dispatchers.IO) {
                    runtime.updateWorkspaceContextStore { it.copy(activeShellRuntime = mode.id) }
                }
                _uiState.update {
                    it.copy(workspaceContextStore = updated, activeShellRuntime = mode,
                        statusBanner = uiText("Aktif kabuk: {0} ✓", mode.label))
                }
                if (runtime.agy.isAcpProcessAlive() && !acpBusy()) reconnect()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(errorMessage = uiText("Ayar hatası: {0}", e.message)) }
            }
        }
    }
}
