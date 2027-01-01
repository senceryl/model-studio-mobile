package com.modelstudio.mobile.viewmodel

import android.app.Application
import android.net.Uri
import android.os.Environment
import com.modelstudio.mobile.data.ActiveProvider
import com.modelstudio.mobile.data.ChatMessage
import com.modelstudio.mobile.runtime.DevicePrivilegeEngine
import com.modelstudio.mobile.runtime.EmbeddedControlServer
import com.modelstudio.mobile.runtime.EmbeddedTermuxManager
import com.modelstudio.mobile.runtime.LocalFileLinks
import com.modelstudio.mobile.runtime.StudioEngineService
import com.modelstudio.mobile.runtime.StudioRuntime
import com.modelstudio.mobile.studio.Agent
import com.modelstudio.mobile.studio.Studio
import com.modelstudio.mobile.uiText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * Handles `/context`, `/status`, `/doctor` diagnostics, file/media link routing,
 * and exporting images to the public Downloads directory.
 */
internal class DiagnosticsController(
    private val application: Application,
    private val scope: CoroutineScope,
    private val uiState: MutableStateFlow<IdeUiState>,
    private val workspaces: WorkspaceStore,
    private val runtime: StudioRuntime,
    private val studioProvider: () -> Studio,
    private val controlServer: EmbeddedControlServer,
    private val termuxManager: EmbeddedTermuxManager,
    private val privilegeEngine: DevicePrivilegeEngine,
    private val activeProviderModelLabel: (ActiveProvider) -> String,
    private val isProviderReady: (ActiveProvider) -> Boolean,
    private val openPreviewWithUrl: (String) -> Unit,
    private val openFilePreview: (String) -> Unit,
) {
    private enum class FileAction { OPEN, EXTERNAL, SHARE }

    fun appendContextSummaryMessage() {
        val s = uiState.value
        val studio = studioProvider()
        val activeWs = s.activeWorkspace
        val snap = workspaces[activeWs]
        val contextMsg = buildString {
            appendLine(uiText("**Model Studio Bağlam Özeti (`/context`)**"))
            appendLine(uiText("- **Sağlayıcı & Model:** `{0}`", activeProviderModelLabel(s.activeProvider)))
            appendLine(uiText("- **Çalışma Alanı:** `{0}`", activeWs.ifBlank { "-" }))
            if (s.attachedExtraDirs.isNotEmpty()) {
                appendLine(uiText("- **Ek Dizinler (`/add-dir`):** {0}", s.attachedExtraDirs.joinToString(", ") { "`$it`" }))
            }
            val reading = s.contextReading(studio.data)
            appendLine(
                uiText(
                    "- **Mesaj Sayısı:** `{0}` • **Token:** `{1}/{2}` (Toplam: `{3}`)",
                    s.messages.size,
                    reading.value,
                    reading.capacity,
                    s.sessionTotalTokens,
                )
            )
            when (s.activeProvider) {
                ActiveProvider.CODEX -> appendLine(
                    uiText(
                        "- **Codex Oturum / Sandbox:** Thread `{0}` • Sandbox `{1}` • Efor `{2}`",
                        snap?.codexThreadId ?: "yeni",
                        s.codexSandboxMode,
                        s.codexReasoningEffort.ifBlank { uiText("varsayılan") },
                    )
                )
                ActiveProvider.CLAUDE -> appendLine(
                    uiText(
                        "- **Claude Oturum / İzin:** Oturum `{0}` • İzin `{1}` • Efor `{2}`",
                        snap?.claudeSessionId ?: "yeni",
                        s.claudePermissionMode,
                        s.claudeReasoningEffort.ifBlank { uiText("varsayılan") },
                    )
                )
                ActiveProvider.AGY -> appendLine(
                    uiText("- **Antigravity ACP:** Oturum `{0}` • Mod `{1}`", s.activeSessionId ?: "yeni", s.selectedMode)
                )
                ActiveProvider.OPENCODE -> appendLine(activeProviderModelLabel(s.activeProvider))
                ActiveProvider.TEAM -> appendLine(
                    uiText(
                        "- **Ortak Ekip:** Mod `{0}` • Hazır Ajanlar: `{1}`",
                        studio.room.mode.title,
                        studio.available().joinToString { it.title }.ifBlank { "yok" },
                    )
                )
            }
            appendLine(
                uiText(
                    "- **Uygulama İçi Tarayıcı:** `{0}` (`{1}`)",
                    if (s.splitPreviewInChat) uiText("Açık") else uiText("Kapalı"),
                    s.previewUrl,
                )
            )
            appendLine(
                uiText(
                    "- **Yüklü Skill / MCP:** `{0}` skill • `{1}` MCP sunucusu",
                    s.customizations.skills.size,
                    s.customizations.mcpServers.size,
                )
            )
        }.trim()
        uiState.update {
            it.copy(
                messages = it.messages + ChatMessage(
                    id = UUID.randomUUID().toString(),
                    role = "system",
                    text = contextMsg,
                )
            )
        }
    }

    fun appendSystemStatusMessage() {
        val s = uiState.value
        val studio = studioProvider()
        val reading = s.contextReading(studio.data)
        val statusMsg = buildString {
            appendLine(uiText("**Model Studio Durumu**"))
            appendLine(uiText("- **Aktif Sağlayıcı:** `{0}`", activeProviderModelLabel(s.activeProvider)))
            appendLine(
                uiText(
                    "- **Bağlı Sağlayıcılar:** Codex `{0}` • Claude `{1}` • Antigravity `{2}`",
                    if (isProviderReady(ActiveProvider.CODEX)) uiText("Hazır") else uiText("Bağlı değil"),
                    if (isProviderReady(ActiveProvider.CLAUDE)) uiText("Hazır") else uiText("Bağlı değil"),
                    if (isProviderReady(ActiveProvider.AGY)) uiText("Hazır") else uiText("Bağlı değil"),
                )
            )
            appendLine(uiText("- **Çalışma Alanı:** `{0}`", s.activeWorkspace))
            appendLine(
                uiText(
                    "- **Kabuk Ortamı:** `{0}` • ARM64: `{1}`",
                    s.activeShellRuntime.label,
                    if (studio.nativeArm) uiText("Evet") else uiText("Hayır"),
                )
            )
            appendLine(
                uiText(
                    "- **Token:** Oturum `{0}` • Bağlam `{1}/{2}`",
                    s.sessionTotalTokens,
                    reading.value,
                    reading.capacity,
                )
            )
            appendLine(
                uiText(
                    "- **Yetki:** `{0}` • Pil: `{1}` • Bildirim: `{2}`",
                    s.privilege.mode.label,
                    if (s.privilege.batteryUnrestricted) uiText("Kısıtlamasız") else uiText("Kısıtlı"),
                    if (s.privilege.notificationsGranted) uiText("Açık") else uiText("Kapalı"),
                )
            )
        }.trim()
        uiState.update {
            it.copy(
                messages = it.messages + ChatMessage(
                    id = UUID.randomUUID().toString(),
                    role = "system",
                    text = statusMsg,
                )
            )
        }
    }

    fun runDoctorDiagnostics() {
        val studio = studioProvider()
        scope.launch {
            uiState.update { it.copy(statusBanner = uiText("Sistem tanılaması (/doctor) çalıştırılıyor...")) }
            val dnsDiag = withContext(Dispatchers.IO) { controlServer.dnsResolver.diagnose("oauth2.googleapis.com") }
            val termuxTest = if (studio.nativeArm) termuxManager.runSelfTest() else null
            val ubuntuReady = termuxManager.isUbuntuInstalled()
            val priv = privilegeEngine.inspectPrivileges(probeRoot = false)
            val report = buildString {
                appendLine(uiText("**Model Studio /doctor Tanılama Raporu**"))
                appendLine(
                    uiText(
                        "- **Mimari:** `{0}`",
                        if (studio.nativeArm) uiText("ARM64 (Yerel CLI destekli) ✓") else uiText("ARM64 değil (API modu destekli)"),
                    )
                )
                appendLine(
                    uiText(
                        "- **Codex:** `{0}`",
                        if (isProviderReady(ActiveProvider.CODEX)) uiText("Hazır ✓") else studio.engines.packages.progress(Agent.CODEX),
                    )
                )
                appendLine(
                    uiText(
                        "- **Claude:** `{0}`",
                        if (isProviderReady(ActiveProvider.CLAUDE)) uiText("Hazır ✓") else studio.engines.packages.progress(Agent.CLAUDE),
                    )
                )
                appendLine(
                    uiText(
                        "- **Antigravity:** `{0}`",
                        if (isProviderReady(ActiveProvider.AGY)) uiText("Hazır ✓")
                        else if (runtime.isBinaryReady()) uiText("Google girişi bekliyor") else uiText("İkili yok"),
                    )
                )
                appendLine(uiText("- **DNS / Ağ:** `{0}`", dnsDiag))
                appendLine(
                    uiText(
                        "- **Gömülü Termux:** `{0}`",
                        when {
                            termuxTest == null -> uiText("ARM64 gerekli")
                            termuxTest.exitCode == 0 -> uiText("Hazır ✓")
                            else -> uiText("Sorunlu ({0})", termuxTest.exitCode)
                        },
                    )
                )
                appendLine(uiText("- **PRoot Ubuntu (glibc):** `{0}`", if (ubuntuReady) uiText("Kurulu ✓") else uiText("Kurulu değil")))
                appendLine(uiText("- **Yetki Modu:** `{0}`", priv.mode.label))
                appendLine(
                    uiText(
                        "- **Pil Optimizasyonu:** `{0}`",
                        if (priv.batteryUnrestricted) uiText("Kısıtlamasız ✓") else uiText("Kısıtlı ⚠ (Arka plan kesilebilir)"),
                    )
                )
                appendLine(uiText("- **Bildirim İzni:** `{0}`", if (priv.notificationsGranted) uiText("İzinli ✓") else uiText("Kapalı ⚠")))
                appendLine(uiText("- **Tüm Dosyalar:** `{0}`", if (priv.allFilesGranted) uiText("İzinli ✓") else uiText("Kapalı")))
                appendLine(
                    uiText(
                        "- **Ön Plan Motor Servisi:** `{0}`",
                        if (StudioEngineService.isRunning) uiText("Aktif ✓") else uiText("Pasif"),
                    )
                )
            }.trim()
            uiState.update {
                it.copy(
                    privilege = priv,
                    statusBanner = null,
                    messages = it.messages + ChatMessage(
                        id = UUID.randomUUID().toString(),
                        role = "system",
                        text = report,
                    ),
                )
            }
        }
    }

    fun openExternalTarget(target: String) {
        if (!LocalFileLinks.isWeb(target)) return openExternalFile(target)
        if (!privilegeEngine.openWebDownload(target)) {
            uiState.update { it.copy(errorMessage = uiText("Bağlantıyı açacak tarayıcı bulunamadı.")) }
        }
    }

    fun openMediaOrFile(rawTarget: String) {
        val target = rawTarget.trim().removeSurrounding("<", ">")
        if (LocalFileLinks.isWeb(target)) {
            val ext = Uri.parse(target).lastPathSegment?.substringAfterLast('.', "")?.lowercase()
            if (ext in DOWNLOADABLE_EXTS) {
                openExternalTarget(target)
            } else {
                openPreviewWithUrl(target)
            }
        } else {
            handleFileLink(target, FileAction.OPEN)
        }
    }

    fun openExternalFile(path: String) = handleFileLink(path, FileAction.EXTERNAL)
    fun shareLocalFile(path: String) = handleFileLink(path, FileAction.SHARE)

    private fun handleFileLink(path: String, action: FileAction) {
        val workspace = uiState.value.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath }
        scope.launch {
            val file = withContext(Dispatchers.IO) {
                LocalFileLinks.resolve(path, File(workspace), application.filesDir)
            }
            if (workspace != uiState.value.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath }) return@launch
            if (file != null) uiState.update { it.copy(errorMessage = null) }
            when {
                file == null -> uiState.update {
                    it.copy(errorMessage = uiText("Dosya bulunamadı veya erişilemiyor: {0}", path.substringAfterLast('/').take(100)))
                }
                action == FileAction.SHARE -> if (!privilegeEngine.shareLocalFile(file.path)) {
                    uiState.update { it.copy(errorMessage = uiText("Dosya paylaşılamadı: {0}", file.name)) }
                }
                action == FileAction.OPEN && LocalFileLinks.isText(file) -> {
                    openFilePreview(file.path)
                    uiState.update { it.copy(activeTab = IdeTab.WORKSPACE, workspaceSubTab = 1) }
                }
                !privilegeEngine.openLocalFile(file.path) -> uiState.update {
                    it.copy(errorMessage = uiText("Dosya açılamadı. Uygun bir uygulama ve dosya erişimi gerekiyor: {0}", file.name))
                }
            }
        }
    }

    fun saveImageToDownloads(bytes: ByteArray?, sourcePath: String?, fileName: String) {
        scope.launch {
            val savedPath = withContext(Dispatchers.IO) {
                runCatching {
                    val dlDir = Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_DOWNLOADS
                    ).apply { mkdirs() }
                    val safeName = fileName.ifBlank { "agy_image_${System.currentTimeMillis()}.png" }
                        .replace(Regex("[^a-zA-Z0-9._-]"), "_")
                    val outFile = File(dlDir, safeName)
                    when {
                        bytes != null && bytes.isNotEmpty() -> outFile.writeBytes(bytes)
                        !sourcePath.isNullOrBlank() -> {
                            val src = File(sourcePath.removePrefix("file://"))
                            if (!src.exists()) return@runCatching null
                            src.copyTo(outFile, overwrite = true)
                        }
                        else -> return@runCatching null
                    }
                    outFile.absolutePath
                }.getOrNull()
            }
            uiState.update {
                if (savedPath != null) it.copy(statusBanner = uiText("İndirilenlere kaydedildi: {0} ✓", File(savedPath).name))
                else it.copy(errorMessage = uiText("Görsel İndirilenlere kaydedilemedi."))
            }
        }
    }

    private companion object {
        val DOWNLOADABLE_EXTS = setOf(
            "apk", "aab", "zip", "7z", "tar", "gz", "rar",
            "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "csv", "odt", "ods",
        )
    }
}
