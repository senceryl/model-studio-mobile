package com.modelstudio.mobile.viewmodel

import com.modelstudio.mobile.uiText
import com.modelstudio.mobile.data.*
import com.modelstudio.mobile.runtime.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class PreviewController(
    private val scope: CoroutineScope,
    private val _uiState: MutableStateFlow<IdeUiState>,
    private val saveUrl: (String) -> Unit,
) {
    private val saveLock = Mutex()
    private var scan: Job? = null

    fun resolveSmartDefaultPreviewUrl(): String {
        val current = normalizePreviewUrl(_uiState.value.previewUrl)
        val lower = current.lowercase()
        val isGenericDefault = current.isBlank() ||
            current == "http://127.0.0.1:3000" ||
            lower == "about:blank" ||
            lower.startsWith("https://about:") ||
            lower.startsWith("http://about:")
        if (!isGenericDefault) return current
        val openPort = _uiState.value.detectedLocalPorts.firstOrNull()
        if (openPort != null) return "http://127.0.0.1:$openPort"
        val ws = _uiState.value.activeWorkspace
        if (ws.isNotBlank()) {
            val indexHtml = File(ws, "index.html")
            if (indexHtml.isFile) return "file://${indexHtml.absolutePath}"
        }
        return "http://127.0.0.1:3000"
    }

    fun toggleSplitPreviewInChat() {
        val turningOn = !_uiState.value.splitPreviewInChat
        if (turningOn) {
            val smart = resolveSmartDefaultPreviewUrl()
            _uiState.update { it.copy(splitPreviewInChat = true, previewUrl = smart) }
            scanLocalhostPorts()
        } else {
            _uiState.update { it.copy(splitPreviewInChat = false) }
        }
    }

    fun setPreviewSplitEnabled(enabled: Boolean) {
        _uiState.update { it.copy(previewSplitEnabled = enabled) }
    }

    fun cyclePreviewSplitRatio() {
        _uiState.update { s ->
            val next = when {
                s.previewSplitRatio < 0.45f -> 0.5f
                s.previewSplitRatio < 0.56f -> 0.62f
                else -> 0.38f
            }
            s.copy(previewSplitRatio = next)
        }
    }

    fun openPreviewWithUrl(url: String) {
        setPreviewUrl(url)
        _uiState.update { s ->
            if (s.activeTab == IdeTab.CHAT) {
                s.copy(splitPreviewInChat = true)
            } else {
                s.copy(activeTab = IdeTab.WORKSPACE, workspaceSubTab = 3, previewSplitEnabled = true)
            }
        }
        scanLocalhostPorts()
    }

    fun setPreviewUrl(url: String) {
        val clean = normalizePreviewUrl(url)
        _uiState.update { it.copy(previewUrl = clean) }
        scope.launch(Dispatchers.IO) {
            saveLock.withLock { if (_uiState.value.previewUrl == clean) saveUrl(clean) }
        }
    }

    fun normalizePreviewUrl(raw: String): String =
        com.modelstudio.mobile.ui.workspace.normalizeInAppPreviewUrl(raw)

    fun scanLocalhostPorts() {
        if (scan?.isActive == true) return
        scan = scope.launch {
            _uiState.update { it.copy(isScanningPorts = true) }
            val commonPorts = listOf(3000, 3001, 4173, 4200, 5000, 5173, 5174, 8000, 8080, 8888, 9000)
            val openPorts = withContext(Dispatchers.IO) {
                coroutineScope {
                    commonPorts.map { port ->
                        async {
                            val ok = runCatching {
                                Socket().use { s ->
                                    s.connect(InetSocketAddress("127.0.0.1", port), 180)
                                    true
                                }
                            }.getOrDefault(false)
                            if (ok) port else null
                        }
                    }.awaitAll().filterNotNull()
                }
            }
            _uiState.update { it.copy(detectedLocalPorts = openPorts, isScanningPorts = false) }
        }
    }

    fun appendPreviewConsoleLog(level: String, message: String, source: String) {
        if (message.isBlank()) return
        val entry = PreviewConsoleEntry(
            id = UUID.randomUUID().toString(),
            level = level,
            message = message.take(500),
            source = source.take(120),
        )
        _uiState.update { s ->
            s.copy(previewConsoleLogs = (s.previewConsoleLogs + entry).takeLast(60))
        }
    }

    fun clearPreviewConsoleLogs() {
        _uiState.update { it.copy(previewConsoleLogs = emptyList()) }
    }
}
