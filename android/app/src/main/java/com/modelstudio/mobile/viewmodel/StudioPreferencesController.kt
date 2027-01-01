package com.modelstudio.mobile.viewmodel

import com.modelstudio.mobile.data.*
import com.modelstudio.mobile.runtime.*
import com.modelstudio.mobile.uiText
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonObject

internal class StudioPreferencesController(
    private val scope: CoroutineScope,
    private val _uiState: MutableStateFlow<IdeUiState>,
    private val runtime: StudioRuntime,
    private val biometricGuard: BiometricPrivilegeGuard,
    private val showNextPermission: () -> Unit,
) {
    fun setBiometricGuardEnabled(enabled: Boolean) {
        scope.launch(Dispatchers.IO) {
            if ((enabled && !biometricGuard.isDeviceBiometricCapable()) ||
                (!enabled && !biometricGuard.authorize("policy_change", "disable"))) {
                _uiState.update { it.copy(errorMessage = uiText("İşlem için cihaz onayı gerekli.")) }
                return@launch
            }
            biometricGuard.setBiometricRequired(enabled)
            _uiState.update {
                it.copy(
                    biometricGuardEnabled = enabled,
                    statusBanner = if (enabled) uiText("Biyometrik onay kapısı etkinleştirildi ✓")
                    else uiText("Biyometrik onay kapısı kapatıldı"),
                )
            }
        }
    }

    fun readSecurityAuditLog() = biometricGuard.auditLog.read()

    fun clearSecurityAuditLog() {
        scope.launch(Dispatchers.IO) {
            if (biometricGuard.authorize("clear_audit", "")) {
                biometricGuard.auditLog.clear()
                _uiState.update { it.copy(statusBanner = uiText("Güvenlik denetim günlüğü temizlendi.")) }
            }
        }
    }

    fun updateConfig(patch: JsonObject) {
        scope.launch {
            val prevAutoApprove = runtime.autoApproveAllTools
            runCatching { withContext(Dispatchers.IO) { runtime.updateConfig(patch) } }
                .onSuccess { updated ->
                    runtime.agy.sessionPermissions.clear()
                    val newAutoApprove = updated.settings.toolPermission == "always-proceed"
                    _uiState.update {
                        it.copy(
                            config = updated,
                            selectedMode = if ("agentMode" in patch) updated.settings.agentMode else it.selectedMode,
                            statusBanner = if (newAutoApprove && !prevAutoApprove) {
                                uiText("Otomatik onay etkin. Araç kuralları ve Android izinleri geçerlidir.")
                            } else {
                                uiText("Ayarlar kaydedildi.")
                            },
                        )
                    }
                    showNextPermission()
                }
                .onFailure { err ->
                    if (err is CancellationException) throw err
                    _uiState.update { it.copy(errorMessage = uiText("Ayar hatası: {0}", err.message)) }
                }
        }
    }
}
