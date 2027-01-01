package com.modelstudio.mobile.viewmodel

import com.modelstudio.mobile.runtime.*
import com.modelstudio.mobile.uiText
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

internal class DeviceActions(
    private val scope: CoroutineScope,
    private val _uiState: MutableStateFlow<IdeUiState>,
    private val privilegeEngine: DevicePrivilegeEngine,
) {
    fun checkPcAdb() {
        val granted = privilegeEngine.isPcAdbPermissionGranted()
        _uiState.update {
            val old = it.privilege
            val mode = when {
                old.rootGranted -> PrivilegeMode.ROOT
                old.shizukuGranted -> PrivilegeMode.SHIZUKU
                privilegeEngine.wireless?.online == true -> PrivilegeMode.WIRELESS
                granted -> PrivilegeMode.PC_ADB
                else -> PrivilegeMode.SANDBOX
            }
            it.copy(privilege = old.copy(mode = mode, pcAdbGranted = granted))
        }
    }

    fun recheckPrivileges(silent: Boolean = false) {
        scope.launch {
            val priv = privilegeEngine.inspectPrivileges(probeRoot = !silent, autoGrantIfPrivileged = false)
            _uiState.update {
                it.copy(
                    privilege = priv,
                    statusBanner = if (silent) it.statusBanner else priv.autoGrantNote.ifBlank { uiText("Aktif Yetki Modu: {0}", priv.mode.label) },
                )
            }
        }
    }

    fun dismissBackgroundBanner() {
        _uiState.update { it.copy(backgroundBannerDismissed = true) }
    }

    fun autoGrantAllPermissionsNow() {
        scope.launch {
            appendDeviceLog(uiText(">>> Arka plan, pil, bildirim ve dosya izinleri otomatik veriliyor..."))
            val res = privilegeEngine.autoGrantAppPermissions()
            appendDeviceLog(res.output.ifBlank { "(exit=${res.exitCode})" })
            val priv = privilegeEngine.inspectPrivileges(
                probeRoot = privilegeEngine.shouldProbeRootAutomatically(),
                autoGrantIfPrivileged = false,
            )
            _uiState.update {
                it.copy(
                    privilege = priv,
                    statusBanner = if (priv.batteryUnrestricted) {
                        uiText("Arka plan & sistem izinleri başarıyla tanımlandı ✓")
                    } else {
                        uiText("Otomatik izin için Root veya Shizuku gerekir (PC ADB komutunu kopyalayabilirsiniz).")
                    },
                )
            }
        }
    }

    fun requestShizukuPermission() {
        val msg = privilegeEngine.requestShizukuPermission()
        _uiState.update { it.copy(statusBanner = msg) }
        recheckPrivileges()
    }

    fun runPrivilegedCommand(command: String) {
        val clean = command.trim()
        if (clean.isEmpty()) return
        scope.launch {
            appendDeviceLog(">>> [${_uiState.value.privilege.mode.name}] $clean")
            val res = privilegeEngine.execPrivileged(clean)
            appendDeviceLog(res.output.ifBlank { "(exit=${res.exitCode})" })
        }
    }

    fun captureScreenNow() {
        scope.launch {
            val outPath = "/sdcard/Download/agy_screenshot_${System.currentTimeMillis()}.png"
            appendDeviceLog(uiText(">>> Ekran görüntüsü alınıyor: {0}", outPath))
            val res = privilegeEngine.takeScreenshot(outPath)
            appendDeviceLog(res.output.ifBlank { "exit=${res.exitCode}" })
            _uiState.update {
                it.copy(
                    statusBanner = if (res.exitCode == 0) uiText("Ekran görüntüsü kaydedildi: {0}", outPath) else null,
                    errorMessage = if (res.exitCode != 0) res.output.take(200) else null,
                )
            }
        }
    }

    fun dumpScreenUiTreeNow() {
        scope.launch {
            appendDeviceLog(uiText(">>> UI Ağacı okunuyor (uiautomator dump)..."))
            val res = privilegeEngine.dumpUiTree()
            appendDeviceLog(res.output.take(3000).ifBlank { "exit=${res.exitCode}" })
        }
    }

    fun appendDeviceLog(raw: String) {
        val line = com.modelstudio.mobile.runtime.SecretRedactor.redact(raw.take(8192))
        _uiState.update { s ->
            val updatedTabs = s.terminalTabs.map { t ->
                if (t.id == s.activeTerminalTabId) t.copy(logs = boundedLogs(t.logs + line)) else t
            }
            s.copy(
                deviceConsoleLogs = boundedLogs(s.deviceConsoleLogs + line, 300),
                terminalTabs = updatedTabs,
            )
        }
    }
}
