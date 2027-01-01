package com.modelstudio.mobile.ui.settings

import com.modelstudio.mobile.uiText

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.modelstudio.mobile.data.TerminalTabSession
import com.modelstudio.mobile.runtime.ShellRuntimeMode
import com.modelstudio.mobile.runtime.UbuntuDistroStatus
import com.modelstudio.mobile.ui.theme.IdeIcons
import com.modelstudio.mobile.ui.theme.IdeSemanticColors
import com.modelstudio.mobile.viewmodel.IdeUiState

@Composable
internal fun ShellPreferences(
    pty: com.modelstudio.mobile.runtime.PtySessions,
    state: IdeUiState,
    onAddTerminalTab: (String) -> Unit,
    onSelectTerminalTab: (String) -> Unit,
    onCloseTerminalTab: (String) -> Unit,
    onRunTerminalTabCommand: (String, String) -> Unit,
    onStop: (String) -> Unit,
    onInput: (String, String) -> Boolean,
    onClearTerminalTabLogs: (String) -> Unit,
    onClearLogs: () -> Unit,
) {
    val inputs = remember { mutableStateMapOf<String, String>() }
    val terminalTabInput = inputs[state.activeTerminalTabId].orEmpty()
    val termux = state.termux
    val ubuntu = state.ubuntu
    val activeTerminalTab = remember(state.terminalTabs, state.activeTerminalTabId) {
        state.terminalTabs.firstOrNull { it.id == state.activeTerminalTabId }
            ?: state.terminalTabs.firstOrNull()
            ?: TerminalTabSession(id = "term-1", title = "Terminal 1", runtimeModeId = "termux")
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(IdeIcons.Terminal, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text(uiText("Çoklu Terminal & Cihaz Konsolu"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (activeTerminalTab.isRunning) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            }
                            TextButton(
                                onClick = {
                                    onClearTerminalTabLogs(activeTerminalTab.id)
                                    onClearLogs()
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            ) {
                                Text(uiText("Temizle"), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }

                    // Tab Strip: Terminal 1 (Termux), Terminal 2 (Ubuntu), + Termux, + Ubuntu
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        state.terminalTabs.forEach { tab ->
                            val isSelected = tab.id == activeTerminalTab.id
                            val isUbuntuTab = tab.runtimeModeId == ShellRuntimeMode.PROOT_UBUNTU.id
                            val runtimeShort = if (isUbuntuTab) "Ubuntu" else "Termux"
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                },
                                border = BorderStroke(
                                    width = if (isSelected) 1.dp else 0.75.dp,
                                    color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                ),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { onSelectTerminalTab(tab.id) },
                            ) {
                                Row(
                                    modifier = Modifier.padding(start = 8.dp, end = if (state.terminalTabs.size > 1) 4.dp else 8.dp, top = 5.dp, bottom = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    if (tab.isRunning) {
                                        Box(
                                            modifier = Modifier
                                                .size(7.dp)
                                                .clip(CircleShape)
                                                .background(IdeSemanticColors.QuotaHigh),
                                        )
                                    }
                                    Text(
                                        text = "${tab.title} ($runtimeShort)",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (state.terminalTabs.size > 1) {
                                        IconButton(
                                            onClick = { onCloseTerminalTab(tab.id) },
                                            modifier = Modifier.size(18.dp),
                                        ) {
                                            Icon(
                                                Icons.Default.Close,
                                                contentDescription = uiText("Terminali Kapat"),
                                                modifier = Modifier.size(12.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        AssistChip(
                            onClick = { onAddTerminalTab(ShellRuntimeMode.TERMUX_BIONIC.id) },
                            label = { Text(uiText("+ Termux"), style = MaterialTheme.typography.labelSmall) },
                        )
                        AssistChip(
                            onClick = { onAddTerminalTab(ShellRuntimeMode.PROOT_UBUNTU.id) },
                            enabled = ubuntu.status == UbuntuDistroStatus.READY,
                            label = { Text(uiText("+ Ubuntu"), style = MaterialTheme.typography.labelSmall) },
                        )
                    }

                    PtyPanel(pty, activeTerminalTab, state.activeWorkspace)
                    // Active Terminal Tab Runtime Badge & Command Bar
                    val isUbuntuActive = activeTerminalTab.runtimeModeId == ShellRuntimeMode.PROOT_UBUNTU.id
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (!activeTerminalTab.isRunning) Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (isUbuntuActive) {
                                MaterialTheme.colorScheme.tertiaryContainer
                            } else {
                                MaterialTheme.colorScheme.secondaryContainer
                            },
                        ) {
                            Text(
                                text = if (isUbuntuActive) uiText("Ubuntu glibc") else uiText("Termux Bionic"),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (isUbuntuActive) {
                                    MaterialTheme.colorScheme.onTertiaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSecondaryContainer
                                },
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                            )
                        }
                        if (activeTerminalTab.isRunning) {
                            var input by remember(activeTerminalTab.id) { mutableStateOf("") }
                            OutlinedTextField(input, { input = it }, Modifier.weight(1f), singleLine = true,
                                label = { Text("stdin") })
                            IconButton({ if (input.isNotEmpty() && onInput(activeTerminalTab.id, input)) input = "" }) {
                                Icon(Icons.AutoMirrored.Filled.Send, uiText("Gönder"))
                            }
                            TextButton({ onInput(activeTerminalTab.id, "") }) { Text("EOF") }
                            IconButton({ onStop(activeTerminalTab.id) }) {
                                Icon(Icons.Default.Close, uiText("Durdur"))
                            }
                        } else {
                            OutlinedTextField(
                                value = terminalTabInput,
                                onValueChange = { inputs[activeTerminalTab.id] = it },
                                placeholder = {
                                    Text(
                                        if (isUbuntuActive) uiText("ubuntu$ komut...") else uiText("$ komut..."),
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                keyboardActions = KeyboardActions(
                                    onSend = {
                                        val c = terminalTabInput.trim()
                                        if (c.isNotEmpty() && !activeTerminalTab.isRunning) {
                                            inputs.remove(activeTerminalTab.id)
                                            onRunTerminalTabCommand(activeTerminalTab.id, c)
                                        }
                                    },
                                ),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f),
                            )
                            FilledIconButton(
                                enabled = !activeTerminalTab.isRunning && terminalTabInput.isNotBlank(),
                                onClick = {
                                    val c = terminalTabInput.trim()
                                    if (c.isNotEmpty()) {
                                        inputs.remove(activeTerminalTab.id)
                                        onRunTerminalTabCommand(activeTerminalTab.id, c)
                                    }
                                },
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = uiText("Çalıştır"))
                            }
                        }
                    }
                    // Active Terminal Tab Console Output
                    val consoleLines = remember(activeTerminalTab.logs, state.deviceConsoleLogs, state.terminalTabs) {
                        if (activeTerminalTab.logs.isNotEmpty()) {
                            activeTerminalTab.logs
                        } else if (activeTerminalTab.id == state.terminalTabs.firstOrNull()?.id && state.deviceConsoleLogs.isNotEmpty()) {
                            state.deviceConsoleLogs
                        } else {
                            emptyList()
                        }
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 210.dp, max = 420.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(IdeSemanticColors.CodeSurface)
                            .verticalScroll(rememberScrollState())
                            .horizontalScroll(rememberScrollState())
                            .padding(12.dp),
                    ) {
                        Text(
                            text = if (consoleLines.isEmpty()) {
                                if (isUbuntuActive) {
                                    uiText("PRoot Ubuntu ({0}) hazır — komut çalıştırın...", activeTerminalTab.title)
                                } else {
                                    uiText("Gömülü Termux ({0}) ve cihaz çıktıları burada görünür...", activeTerminalTab.title)
                                }
                            } else {
                                consoleLines.joinToString("\n") + if (activeTerminalTab.liveOutput.isEmpty()) "" else "\n" + activeTerminalTab.liveOutput
                            },
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = androidx.compose.ui.graphics.Color(0xFFF6F4ED),
                        )
                    }
                }
            }
        }
    }
}
