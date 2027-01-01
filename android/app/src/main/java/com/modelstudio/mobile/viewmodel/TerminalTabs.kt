package com.modelstudio.mobile.viewmodel

import com.modelstudio.mobile.uiText
import com.modelstudio.mobile.data.*
import com.modelstudio.mobile.runtime.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID
import kotlinx.coroutines.*

internal class TerminalTabs(
    private val scope: CoroutineScope,
    private val _uiState: MutableStateFlow<IdeUiState>,
    private val defaultDirectory: String,
    private val ubuntuInstalled: () -> Boolean,
    private val execute: suspend (Boolean, String, String, TerminalPipe) -> TermuxCommandResult,
) {
    private val jobs = mutableMapOf<String, Job>()
    private val pipes = java.util.concurrent.ConcurrentHashMap<String, TerminalPipe>()

    fun stop(id: String) {
        pipes.remove(id)
        jobs[id]?.cancel()
    }

    fun input(id: String, line: String): Boolean = pipes[id]?.send(line) == true

    private var nextTerminalTabCounter = 2

    fun addTerminalTab(runtimeModeId: String = "termux") {
        val mode = if (runtimeModeId == ShellRuntimeMode.PROOT_UBUNTU.id) {
            if (!ubuntuInstalled()) {
                _uiState.update { it.copy(errorMessage = uiText("Ubuntu terminali için önce PRoot Ubuntu ortamını kurun.")) }
                return
            }
            ShellRuntimeMode.PROOT_UBUNTU.id
        } else {
            ShellRuntimeMode.TERMUX_BIONIC.id
        }
        val num = nextTerminalTabCounter++
        val newTab = TerminalTabSession(
            id = "term-${UUID.randomUUID().toString().take(6)}",
            title = uiText("Terminal {0}", num),
            runtimeModeId = mode,
            cwd = _uiState.value.activeWorkspace,
        )
        _uiState.update { s ->
            s.copy(
                terminalTabs = s.terminalTabs + newTab,
                activeTerminalTabId = newTab.id,
            )
        }
    }

    fun selectTerminalTab(id: String) {
        _uiState.update { s ->
            if (s.terminalTabs.any { it.id == id }) s.copy(activeTerminalTabId = id) else s
        }
    }

    fun closeTerminalTab(id: String) {
        pipes.remove(id)
        jobs.remove(id)?.cancel()
        _uiState.update { s ->
            if (s.terminalTabs.size <= 1) {
                s.copy(terminalTabs = s.terminalTabs.map { if (it.id == id) it.copy(logs = emptyList(), liveOutput = "", isRunning = false) else it })
            } else {
                val next = s.terminalTabs.filterNot { it.id == id }
                val nextActive = if (s.activeTerminalTabId == id) next.first().id else s.activeTerminalTabId
                s.copy(terminalTabs = next, activeTerminalTabId = nextActive)
            }
        }
    }

    fun runTerminalTabCommand(tabId: String, command: String) {
        val clean = command.trim()
        if (clean.isEmpty() || jobs.containsKey(tabId)) return
        val tab = _uiState.value.terminalTabs.firstOrNull { it.id == tabId } ?: return
        val ubuntu = tab.runtimeModeId == ShellRuntimeMode.PROOT_UBUNTU.id
        val line = (if (ubuntu) "ubuntu$ " else "$ ") + clean
        val ws = tab.cwd.ifBlank { _uiState.value.activeWorkspace.ifBlank { defaultDirectory } }
        lateinit var pipe: TerminalPipe
        pipe = TerminalPipe { chunk ->
            changeTab(tabId) { if (pipes[tabId] === pipe) it.copy(liveOutput = chunk) else it }
        }
        pipes[tabId] = pipe
        val job = scope.launch(start = CoroutineStart.LAZY) {
            changeTab(tabId) { it.copy(isRunning = true, logs = (it.logs + line).takeLast(400)) }
            try {
                val result = execute(ubuntu, clean, ws, pipe)
                ensureActive()
                val output = when {
                    result.output.isBlank() -> "(exit=${result.exitCode})"
                    result.exitCode != 0 -> result.output + "\n(exit=${result.exitCode})"
                    else -> result.output
                }
                _uiState.update { state ->
                    if (state.terminalTabs.none { it.id == tabId }) state else state.copy(
                        terminalTabs = state.terminalTabs.map { tab ->
                            if (tab.id == tabId) tab.copy(logs = boundedLogs(tab.logs + output)) else tab
                        },
                        deviceConsoleLogs = boundedLogs(state.deviceConsoleLogs + line + output, 300),
                    )
                }
            } catch (e: CancellationException) {
                if (jobs[tabId] === coroutineContext.job) changeTab(tabId) {
                    it.copy(logs = boundedLogs(it.logs + it.liveOutput + uiText("Durduruldu")))
                }
                throw e
            } catch (e: Exception) {
                changeTab(tabId) { it.copy(logs = (it.logs + e.message.orEmpty()).takeLast(400)) }
            } finally {
                pipes.remove(tabId, pipe)
                if (jobs.remove(tabId, coroutineContext.job)) changeTab(tabId) { it.copy(isRunning = false, liveOutput = "") }
            }
        }
        jobs[tabId] = job
        job.start()
    }

    private fun changeTab(tabId: String, change: (TerminalTabSession) -> TerminalTabSession) {
        _uiState.update { state ->
            state.copy(terminalTabs = state.terminalTabs.map { if (it.id == tabId) change(it) else it })
        }
    }

    fun clearTerminalTabLogs(tabId: String) = changeTab(tabId) { it.copy(logs = emptyList()) }
}

internal fun boundedLogs(entries: List<String>, limit: Int = 400): List<String> {
    var budget = 1_048_576
    val kept = ArrayList<String>()
    for (entry in entries.asReversed()) {
        if (budget == 0 || kept.size >= limit) break
        kept.add(entry.takeLast(budget))
        budget -= kept.last().length
    }
    return kept.asReversed()
}
