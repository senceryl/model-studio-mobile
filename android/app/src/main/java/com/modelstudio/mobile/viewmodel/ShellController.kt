package com.modelstudio.mobile.viewmodel

import com.modelstudio.mobile.uiText
import com.modelstudio.mobile.data.*
import com.modelstudio.mobile.runtime.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.*

internal class ShellController(
    private val scope: CoroutineScope,
    private val _uiState: MutableStateFlow<IdeUiState>,
    private val termuxManager: EmbeddedTermuxManager,
    private val defaultDirectory: String,
    private val proxyEnvMap: () -> Map<String, String>,
    private val appendDeviceLog: (String) -> Unit,
    private val setActiveShellRuntime: (ShellRuntimeMode) -> Unit,
) {
    private fun launchCommand(command: suspend () -> Unit) {
        if (_uiState.value.isRunningTermuxCmd) return
        _uiState.update { it.copy(isRunningTermuxCmd = true, errorMessage = null) }
        scope.launch {
            try {
                command()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(errorMessage = e.message) }
            } finally {
                _uiState.update { it.copy(isRunningTermuxCmd = false) }
            }
        }
    }

    fun runTermuxCommand(command: String) {
        val clean = command.trim()
        if (clean.isEmpty()) return
        launchCommand {
            val ws = _uiState.value.activeWorkspace.ifBlank { defaultDirectory }
            appendDeviceLog("$ $clean")
            val res = termuxManager.runBashCommand(
                command = clean,
                cwd = ws,
                extraEnv = proxyEnvMap(),
                timeoutSec = 180,
            )
            appendDeviceLog(res.output.ifBlank { "(exit=${res.exitCode})" })
            _uiState.update {
                it.copy(
                    statusBanner = if (res.exitCode == 0) uiText("Termux komutu tamamlandı.") else null,
                    errorMessage = if (res.exitCode != 0) uiText("Termux komutu hata verdi (kod={0})", res.exitCode) else null,
                )
            }
        }
    }

    fun installTermuxPackage(packageName: String) {
        val clean = packageName.trim()
        if (clean.isEmpty()) return
        runTermuxCommand("apt-get update && apt-get install -y $clean")
    }

    fun runTermuxSelfTest() {
        launchCommand {
            appendDeviceLog(uiText(">>> Gömülü Termux Self-Test başlatılıyor..."))
            val res = termuxManager.runSelfTest()
            appendDeviceLog(res.output.ifBlank { "(exit=${res.exitCode})" })
            _uiState.update {
                it.copy(
                    statusBanner = if (res.exitCode == 0) uiText("Termux Self-Test başarılı ✓") else null,
                    errorMessage = if (res.exitCode != 0) uiText("Termux Self-Test hata verdi (kod={0}). Konsolu inceleyin.", res.exitCode) else null,
                )
            }
        }
    }

    fun repairTermuxEnvironment() {
        launchCommand {
            _uiState.update {
                it.copy(
                    errorMessage = null,
                    statusBanner = uiText("Gömülü Termux ortamı sıfırdan yeniden kuruluyor..."),
                )
            }
            appendDeviceLog(uiText(">>> Termux bootstrap yeniden çıkarılıyor..."))
            val ok = termuxManager.ensureBootstrapReady(forceReinstall = true)
            val testRes = if (ok) termuxManager.runSelfTest() else TermuxCommandResult(1, uiText("Kurulum tamamlanamadı."))
            appendDeviceLog(testRes.output)
            var aptOk = false
            if (ok && testRes.exitCode == 0) {
                _uiState.update {
                    it.copy(statusBanner = uiText("APT/DPKG paket senkronizasyonu çalışıyor..."))
                }
                appendDeviceLog(">>> dpkg --configure -a && apt-get update && apt-get -f install -y ...")
                val aptRes = termuxManager.runTermuxPostRepairAptSync(extraEnv = proxyEnvMap())
                appendDeviceLog(aptRes.output.takeLast(3000).ifBlank { "(exit=${aptRes.exitCode})" })
                aptOk = aptRes.exitCode == 0
            }
            _uiState.update {
                it.copy(
                    statusBanner = when {
                        ok && testRes.exitCode == 0 && aptOk -> uiText("Termux ortamı onarıldı, doğrulandı ve APT senkronize edildi ✓")
                        ok && testRes.exitCode == 0 -> uiText("Termux bootstrap onarıldı (APT senkronizasyon uyarısı için konsola bakın)")
                        else -> null
                    },
                    errorMessage = if (!ok || testRes.exitCode != 0) uiText("Termux onarımı başarısız (kod={0}).", testRes.exitCode) else null,
                )
            }
        }
    }

    fun installUbuntuDistro() {
        launchCommand {
            _uiState.update {
                it.copy(
                    errorMessage = null,
                    statusBanner = uiText("PRoot Ubuntu (glibc) kuruluyor, bu işlem birkaç dakika sürebilir..."),
                )
            }
            appendDeviceLog(uiText(">>> PRoot Ubuntu (glibc) kurulumu başlatılıyor..."))
            val res = termuxManager.installUbuntuDistro()
            appendDeviceLog(res.output.takeLast(3000).ifBlank { "(exit=${res.exitCode})" })
            _uiState.update {
                it.copy(
                    statusBanner = if (termuxManager.isUbuntuInstalled()) uiText("PRoot Ubuntu (glibc) hazır ✓") else null,
                    errorMessage = if (!termuxManager.isUbuntuInstalled()) uiText("Ubuntu kurulumu tamamlanamadı (exit={0})", res.exitCode) else null,
                )
            }
        }
    }

    fun removeUbuntuDistro() {
        launchCommand {
            val res = termuxManager.removeUbuntuDistro()
            appendDeviceLog(res.output.ifBlank { uiText("Ubuntu kaldırıldı.") })
            if (!termuxManager.isUbuntuInstalled() && _uiState.value.activeShellRuntime == ShellRuntimeMode.PROOT_UBUNTU) {
                setActiveShellRuntime(ShellRuntimeMode.TERMUX_BIONIC)
            }
            _uiState.update { it.copy(statusBanner = uiText("PRoot Ubuntu kaldırıldı.")) }
        }
    }

    fun testUbuntuDistro() {
        launchCommand {
            appendDeviceLog(uiText(">>> PRoot Ubuntu Self-Test başlatılıyor..."))
            val res = termuxManager.runUbuntuSelfTest(extraEnv = proxyEnvMap())
            appendDeviceLog(res.output.ifBlank { "(exit=${res.exitCode})" })
            _uiState.update {
                it.copy(
                    statusBanner = if (res.exitCode == 0) uiText("PRoot Ubuntu testi başarılı ✓") else null,
                    errorMessage = if (res.exitCode != 0) uiText("PRoot Ubuntu testi başarısız (kod={0})", res.exitCode) else null,
                )
            }
        }
    }

    fun runUbuntuCommand(command: String) {
        val clean = command.trim()
        if (clean.isEmpty()) return
        launchCommand {
            val ws = _uiState.value.activeWorkspace.ifBlank { defaultDirectory }
            appendDeviceLog("ubuntu$ $clean")
            val res = termuxManager.runUbuntuCommand(command = clean, cwd = ws, extraEnv = proxyEnvMap())
            appendDeviceLog(res.output.ifBlank { "(exit=${res.exitCode})" })
            _uiState.update {
                it.copy(
                    statusBanner = if (res.exitCode == 0) uiText("Ubuntu komutu tamamlandı.") else null,
                    errorMessage = if (res.exitCode != 0) uiText("Ubuntu komutu hata verdi (kod={0})", res.exitCode) else null,
                )
            }
        }
    }
}
