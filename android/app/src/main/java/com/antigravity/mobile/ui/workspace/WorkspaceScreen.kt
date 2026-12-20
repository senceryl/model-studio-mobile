package com.antigravity.mobile.ui.workspace

import com.antigravity.mobile.uiText

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.antigravity.mobile.data.ProjectSummaryItem
import com.antigravity.mobile.data.WorkspaceEntry
import com.antigravity.mobile.runtime.BrowserControlBridge
import com.antigravity.mobile.ui.theme.IdeIcons
import com.antigravity.mobile.ui.theme.IdeSemanticColors
import com.antigravity.mobile.viewmodel.IdeUiState

@Composable
fun WorkspaceScreen(
    state: IdeUiState,
    activeAgentLabel: String = "",
    onSelectSubTab: (Int) -> Unit = {},
    onSelectWorkspace: (String) -> Unit = {},
    onSetDefaultWorkspace: (String) -> Unit = {},
    onNewChatInWorkspace: (String) -> Unit = {},
    onCreateProjectWithTemplate: (String, String) -> Unit = { _, _ -> },
    onCloneGitRepo: (String, String) -> Unit = { _, _ -> },
    onRenameProject: (String, String) -> Unit = { _, _ -> },
    onDeleteProject: (String) -> Unit = {},
    onDeleteProjects: (List<String>) -> Unit = {},
    onOpenDir: (String) -> Unit,
    onOpenFile: (String) -> Unit,
    onCloseFile: () -> Unit,
    onCreateFile: (String, String) -> Unit = { _, _ -> },
    onCreateFolder: (String, String) -> Unit = { _, _ -> },
    onSaveFile: (String, String) -> Unit = { _, _ -> },
    onDeleteFileOrFolder: (String) -> Unit = {},
    onRefreshDiff: () -> Unit,
    onGitAction: (String, String?, String?) -> Unit,
    onInitGitRepo: () -> Unit = {},
    onRunGitCommand: (String) -> Unit = {},
    onMentionFileInChat: (String) -> Unit,
    onPreviewUrlChange: (String) -> Unit = {},
    onScanPorts: () -> Unit = {},
    onPreviewConsoleLog: (String, String, String) -> Unit = { _, _, _ -> },
    onClearPreviewConsoleLogs: () -> Unit = {},
    onSendPreviewErrorToAgent: (String) -> Unit = {},
    onOpenExternalUrl: (String) -> Unit = {},
    onRegisterBrowserBridge: (BrowserControlBridge?) -> Unit = {},
    onUnregisterBrowserBridge: (BrowserControlBridge) -> Unit = {},
    onTogglePreviewSplit: () -> Unit = {},
    onCyclePreviewSplitRatio: () -> Unit = {},
    onSendPrompt: (String) -> Unit = {},
    onCancelTurn: () -> Unit = {},
    onOpenFullChat: () -> Unit = {},
    onExpandOffice: () -> Unit = {},
) {
    val subTab = state.workspaceSubTab.coerceIn(0, 3)

    Column(modifier = Modifier.fillMaxSize()) {
        ScrollableTabRow(
            selectedTabIndex = subTab,
            edgePadding = 8.dp,
            containerColor = MaterialTheme.colorScheme.background,
        ) {
            Tab(
                selected = subTab == 0,
                onClick = { onSelectSubTab(0) },
                text = { Text(uiText("Projeler ({0})", state.projectSummaries.size)) },
            )
            Tab(
                selected = subTab == 1,
                onClick = { onSelectSubTab(1) },
                text = { Text(uiText("Dosyalar")) },
            )
            Tab(
                selected = subTab == 2,
                onClick = {
                    onSelectSubTab(2)
                    onRefreshDiff()
                },
                text = { Text(uiText("Git & Diff ({0})", state.gitDiff.files.size)) },
            )
            Tab(
                selected = subTab == 3,
                onClick = { onSelectSubTab(3) },
                text = { Text(uiText("Önizleme")) },
            )
        }

        when (subTab) {
            0 -> ProjectsSubTab(
                state = state,
                onSelectWorkspace = onSelectWorkspace,
                onSetDefaultWorkspace = onSetDefaultWorkspace,
                onNewChatInWorkspace = onNewChatInWorkspace,
                onCreateProjectWithTemplate = onCreateProjectWithTemplate,
                onCloneGitRepo = onCloneGitRepo,
                onRenameProject = onRenameProject,
                onDeleteProject = onDeleteProject,
                onDeleteProjects = onDeleteProjects,
                onOpenFilesForProject = { ws ->
                    onSelectWorkspace(ws)
                    onSelectSubTab(1)
                },
            )
            1 -> FilesSubTab(
                state = state,
                onOpenDir = onOpenDir,
                onOpenFile = onOpenFile,
                onCloseFile = onCloseFile,
                onCreateFile = onCreateFile,
                onCreateFolder = onCreateFolder,
                onSaveFile = onSaveFile,
                onDeleteFileOrFolder = onDeleteFileOrFolder,
                onMentionFileInChat = onMentionFileInChat,
            )
            2 -> GitDiffSubTab(
                state = state,
                onRefreshDiff = onRefreshDiff,
                onGitAction = onGitAction,
                onInitGitRepo = onInitGitRepo,
                onRunGitCommand = onRunGitCommand,
            )
            3 -> {
                val previewPanel: @Composable (Boolean) -> Unit = { splitActive ->
                    WebPreviewPanel(
                        url = state.previewUrl,
                        activeWorkspace = state.activeWorkspace,
                        detectedPorts = state.detectedLocalPorts,
                        isScanningPorts = state.isScanningPorts,
                        consoleLogs = state.previewConsoleLogs,
                        onUrlChange = onPreviewUrlChange,
                        onScanPorts = onScanPorts,
                        onConsoleLog = onPreviewConsoleLog,
                        onClearConsoleLogs = onClearPreviewConsoleLogs,
                        onSendErrorToAgent = onSendPreviewErrorToAgent,
                        onOpenExternal = onOpenExternalUrl,
                        onRegisterBrowserBridge = onRegisterBrowserBridge,
                        onUnregisterBrowserBridge = onUnregisterBrowserBridge,
                        isSplitMode = splitActive,
                        onToggleSplitMode = onTogglePreviewSplit,
                        onCycleSplitRatio = if (splitActive) onCyclePreviewSplitRatio else null,
                    )
                }
                if (!state.previewSplitEnabled) {
                    previewPanel(false)
                } else {
                    val ratio = state.previewSplitRatio.coerceIn(0.3f, 0.7f)
                    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                        if (maxWidth >= 600.dp) {
                            Row(modifier = Modifier.fillMaxSize()) {
                                SplitAgentFeedPane(
                                    onOpenFile = onOpenFile,
                                    state = state,
                                    activeAgentLabel = activeAgentLabel,
                                    onSendPrompt = onSendPrompt,
                                    onCancelTurn = onCancelTurn,
                                    onOpenFullChat = onOpenFullChat,
                                    onExpandOffice = onExpandOffice,
                                    modifier = Modifier.weight(1f - ratio).fillMaxHeight(),
                                )
                                VerticalDivider()
                                Box(modifier = Modifier.weight(ratio).fillMaxHeight()) {
                                    previewPanel(true)
                                }
                            }
                        } else {
                            Column(modifier = Modifier.fillMaxSize()) {
                                Box(modifier = Modifier.weight(ratio).fillMaxWidth()) {
                                    previewPanel(true)
                                }
                                HorizontalDivider()
                                SplitAgentFeedPane(
                                    onOpenFile = onOpenFile,
                                    state = state,
                                    activeAgentLabel = activeAgentLabel,
                                    onSendPrompt = onSendPrompt,
                                    onCancelTurn = onCancelTurn,
                                    onOpenFullChat = onOpenFullChat,
                                    onExpandOffice = onExpandOffice,
                                    modifier = Modifier.weight(1f - ratio).fillMaxWidth(),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ProjectsSubTab(
    state: IdeUiState,
    onSelectWorkspace: (String) -> Unit,
    onSetDefaultWorkspace: (String) -> Unit,
    onNewChatInWorkspace: (String) -> Unit,
    onCreateProjectWithTemplate: (String, String) -> Unit,
    onCloneGitRepo: (String, String) -> Unit,
    onRenameProject: (String, String) -> Unit,
    onDeleteProject: (String) -> Unit,
    onDeleteProjects: (List<String>) -> Unit,
    onOpenFilesForProject: (String) -> Unit,
) {
    var searchQuery by remember { mutableStateOf("") }
    var showNewDialog by remember { mutableStateOf(false) }
    var showCloneDialog by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<ProjectSummaryItem?>(null) }
    var deleteTarget by remember { mutableStateOf<ProjectSummaryItem?>(null) }
    var selectedPaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showBulkDeleteDialog by remember { mutableStateOf(false) }

    val filtered = remember(state.projectSummaries, searchQuery) {
        if (searchQuery.isBlank()) state.projectSummaries
        else state.projectSummaries.filter {
            it.name.contains(searchQuery, ignoreCase = true) ||
                it.path.contains(searchQuery, ignoreCase = true)
        }
    }
    val selectableFiltered = remember(filtered) { filtered.filterNot { it.isProtected }.map { it.path } }
    val inSelectionMode = selectedPaths.isNotEmpty()

    LaunchedEffect(state.projectSummaries) {
        val valid = state.projectSummaries.filterNot { it.isProtected }.map { it.path }.toSet()
        val pruned = selectedPaths.intersect(valid)
        if (pruned.size != selectedPaths.size) selectedPaths = pruned
    }

    val convCountByWs = remember(state.conversations) {
        state.conversations.groupingBy { it.workspacePath }.eachCount()
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (inSelectionMode) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = uiText("{0} proje seçildi", selectedPaths.size),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            val allSelected = selectableFiltered.isNotEmpty() && selectableFiltered.all { it in selectedPaths }
                            TextButton(
                                onClick = {
                                    selectedPaths = if (allSelected) emptySet() else selectableFiltered.toSet()
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            ) {
                                Text(if (allSelected) uiText("Temizle") else uiText("Tümü"), style = MaterialTheme.typography.labelSmall)
                            }
                            TextButton(
                                onClick = { selectedPaths = emptySet() },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            ) {
                                Text(uiText("İptal"), style = MaterialTheme.typography.labelSmall)
                            }
                            Button(
                                onClick = { showBulkDeleteDialog = true },
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(uiText("Sil"), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text(uiText("Proje veya klasör ara...")) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { showNewDialog = true },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Icon(IdeIcons.CreateNewFolder, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(uiText("Yeni Proje"))
                }
                FilledTonalButton(
                    onClick = { showCloneDialog = true },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Icon(IdeIcons.Code, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(uiText("Git Clone"))
                }
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(filtered, key = { it.path }) { proj ->
                val isActive = proj.path == state.activeWorkspace
                val isDefault = proj.path == state.defaultWorkspace
                val isSelected = proj.path in selectedPaths
                val convCount = convCountByWs[proj.path] ?: 0
                val displayPath = if (state.projects.homeDir.isNotBlank() && proj.path.startsWith(state.projects.homeDir)) {
                    "~" + proj.path.removePrefix(state.projects.homeDir)
                } else proj.path

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = when {
                        isSelected -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f)
                        isActive -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                        else -> MaterialTheme.colorScheme.surfaceContainer
                    },
                    border = BorderStroke(
                        width = if (isSelected || isActive) 1.5.dp else 1.dp,
                        color = when {
                            isSelected -> MaterialTheme.colorScheme.error
                            isActive -> MaterialTheme.colorScheme.primary
                            else -> MaterialTheme.colorScheme.outlineVariant
                        },
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .combinedClickable(
                            onClick = {
                                if (inSelectionMode) {
                                    if (!proj.isProtected) {
                                        selectedPaths = if (isSelected) selectedPaths - proj.path else selectedPaths + proj.path
                                    }
                                } else {
                                    onSelectWorkspace(proj.path)
                                }
                            },
                            onLongClick = {
                                if (!proj.isProtected) {
                                    selectedPaths = if (isSelected) selectedPaths - proj.path else selectedPaths + proj.path
                                }
                            },
                        ),
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (inSelectionMode && !proj.isProtected) {
                                Checkbox(
                                    checked = isSelected,
                                    onCheckedChange = {
                                        selectedPaths = if (it) selectedPaths + proj.path else selectedPaths - proj.path
                                    },
                                    modifier = Modifier.size(24.dp),
                                )
                            }
                            Icon(
                                if (isActive) IdeIcons.FolderOpen else IdeIcons.Folder,
                                contentDescription = null,
                                tint = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        proj.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (isDefault) {
                                        Text(uiText("★ Varsayılan"), style = MaterialTheme.typography.labelSmall, color = IdeSemanticColors.QuotaMid)
                                    }
                                    if (proj.isGitRepo) {
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = MaterialTheme.colorScheme.secondaryContainer,
                                        ) {
                                            Text(
                                                "Git",
                                                style = MaterialTheme.typography.labelSmall,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                            )
                                        }
                                    }
                                }
                                Text(
                                    displayPath,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    uiText("{0} öğe • {1} sohbet", proj.fileCount, convCount),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(onClick = { onSetDefaultWorkspace(proj.path) }) {
                                Icon(
                                    Icons.Default.Star,
                                    contentDescription = uiText("Varsayılan yap"),
                                    tint = if (isDefault) IdeSemanticColors.QuotaMid else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilledTonalButton(onClick = { onOpenFilesForProject(proj.path) }) {
                                Text(uiText("Dosyaları Aç"))
                            }
                            OutlinedButton(onClick = { onNewChatInWorkspace(proj.path) }) {
                                Text(uiText("Yeni Sohbet"))
                            }
                            if (!proj.isProtected) {
                                OutlinedButton(onClick = { renameTarget = proj }) {
                                    Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(uiText("Adlandır"))
                                }
                                OutlinedButton(
                                    onClick = { deleteTarget = proj },
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                                ) {
                                    Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(uiText("Sil"))
                                }
                            }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }

    if (showNewDialog) {
        NewProjectDialog(
            onDismiss = { showNewDialog = false },
            onCreate = { name, template ->
                showNewDialog = false
                onCreateProjectWithTemplate(name, template)
            },
        )
    }

    if (showCloneDialog) {
        GitCloneDialog(
            onDismiss = { showCloneDialog = false },
            onClone = { url, folder ->
                showCloneDialog = false
                onCloneGitRepo(url, folder)
            },
        )
    }

    renameTarget?.let { proj ->
        RenameInputDialog(
            title = uiText("Projeyi Yeniden Adlandır"),
            initialValue = proj.name,
            label = uiText("Yeni klasör adı"),
            onDismiss = { renameTarget = null },
            onConfirm = { newName ->
                renameTarget = null
                onRenameProject(proj.path, newName)
            },
        )
    }

    deleteTarget?.let { proj ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(uiText("Projeyi Sil")) },
            text = { Text(uiText("\"{0}\" klasörü ve içindeki tüm dosyalar kalıcı olarak silinecek:\n{1}", proj.name, proj.path)) },
            confirmButton = {
                Button(
                    onClick = {
                        deleteTarget = null
                        onDeleteProject(proj.path)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) {
                    Text(uiText("Kalıcı Olarak Sil"))
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text(uiText("İptal")) }
            },
        )
    }

    if (showBulkDeleteDialog && selectedPaths.isNotEmpty()) {
        val targets = selectedPaths.toList()
        AlertDialog(
            onDismissRequest = { showBulkDeleteDialog = false },
            title = { Text(uiText("Seçili Projeleri Sil")) },
            text = { Text(uiText("{0} proje klasörü, bağlı sohbet kayıtları ve uzak kayıtlar kalıcı olarak silinecek.", targets.size)) },
            confirmButton = {
                Button(
                    onClick = {
                        showBulkDeleteDialog = false
                        selectedPaths = emptySet()
                        onDeleteProjects(targets)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) {
                    Text(uiText("Hepsini Sil ({0})", targets.size))
                }
            },
            dismissButton = {
                TextButton(onClick = { showBulkDeleteDialog = false }) { Text(uiText("İptal")) }
            },
        )
    }
}

@Composable
private fun FilesSubTab(
    state: IdeUiState,
    onOpenDir: (String) -> Unit,
    onOpenFile: (String) -> Unit,
    onCloseFile: () -> Unit,
    onCreateFile: (String, String) -> Unit,
    onCreateFolder: (String, String) -> Unit,
    onSaveFile: (String, String) -> Unit,
    onDeleteFileOrFolder: (String) -> Unit,
    onMentionFileInChat: (String) -> Unit,
) {
    val preview = state.filePreview
    val currentDir = state.workspaceTree.path.ifBlank { state.activeWorkspace }
    var showCreateFileDialog by remember { mutableStateOf(false) }
    var showCreateFolderDialog by remember { mutableStateOf(false) }
    var deleteEntryTarget by remember { mutableStateOf<WorkspaceEntry?>(null) }

    if (preview != null) {
        var isEditing by remember(preview.path, preview.content, preview.truncated) { mutableStateOf(false) }
        var draftContent by remember(preview.path, preview.content) { mutableStateOf(preview.content) }

        Column(modifier = Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    IconButton(onClick = onCloseFile) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = uiText("Geri"))
                    }
                    Column {
                        Text(preview.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            uiText("{0} byte", preview.size) + if (preview.truncated) uiText(" (kısmi)") else "",
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (isEditing) {
                        Button(onClick = {
                            if (draftContent == preview.content) isEditing = false
                            else onSaveFile(preview.path, draftContent)
                        }) {
                            Icon(IdeIcons.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(uiText("Kaydet"))
                        }
                        OutlinedButton(onClick = {
                            draftContent = preview.content
                            isEditing = false
                        }) {
                            Text(uiText("İptal"))
                        }
                    } else {
                        if (!preview.truncated) {
                            OutlinedButton(onClick = { isEditing = true }) {
                                Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(uiText("Düzenle"))
                            }
                        }
                        FilledTonalButton(onClick = { onMentionFileInChat(preview.path) }) {
                            Text(uiText("Ajanla Düzenle"))
                        }
                    }
                }
            }

            if (isEditing) {
                OutlinedTextField(
                    value = draftContent,
                    onValueChange = { draftContent = it },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            } else {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(IdeSemanticColors.CodeSurface)
                        .verticalScroll(rememberScrollState())
                        .horizontalScroll(rememberScrollState())
                        .padding(12.dp),
                ) {
                    val numbered = remember(preview.content) {
                        preview.content.lines().mapIndexed { idx, line ->
                            "${(idx + 1).toString().padStart(4)} | $line"
                        }.joinToString("\n")
                    }
                    Text(
                        text = numbered,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = androidx.compose.ui.graphics.Color(0xFFE8ECF4),
                    )
                }
            }
        }
    } else {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = currentDir,
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { showCreateFileDialog = true }) {
                    Icon(IdeIcons.NoteAdd, contentDescription = uiText("Yeni Dosya"))
                }
                IconButton(onClick = { showCreateFolderDialog = true }) {
                    Icon(IdeIcons.CreateNewFolder, contentDescription = uiText("Yeni Klasör"))
                }
                IconButton(onClick = { onOpenDir(currentDir) }) {
                    Icon(Icons.Default.Refresh, contentDescription = uiText("Yenile"))
                }
                state.workspaceTree.parent?.let { parentPath ->
                    TextButton(onClick = { onOpenDir(parentPath) }) {
                        Text(uiText("Üst"))
                    }
                }
            }
            HorizontalDivider()
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(state.workspaceTree.items, key = { it.path }) { item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                if (item.isDirectory) onOpenDir(item.path) else onOpenFile(item.path)
                            }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            if (item.isDirectory) IdeIcons.Folder else IdeIcons.Description,
                            contentDescription = null,
                            tint = if (item.isDirectory) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.name,
                                fontWeight = if (item.isDirectory) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (!item.isDirectory) {
                                Text(
                                    formatFileSize(item.size),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        IconButton(
                            onClick = { deleteEntryTarget = item },
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(
                                Icons.Default.Delete,
                                contentDescription = uiText("Sil"),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    HorizontalDivider()
                }
            }
        }
    }

    if (showCreateFileDialog) {
        RenameInputDialog(
            title = uiText("Yeni Dosya Oluştur"),
            initialValue = "",
            label = uiText("Dosya adı (ör: main.py)"),
            onDismiss = { showCreateFileDialog = false },
            onConfirm = { name ->
                showCreateFileDialog = false
                onCreateFile(currentDir, name)
            },
        )
    }

    if (showCreateFolderDialog) {
        RenameInputDialog(
            title = uiText("Yeni Klasör Oluştur"),
            initialValue = "",
            label = uiText("Klasör adı"),
            onDismiss = { showCreateFolderDialog = false },
            onConfirm = { name ->
                showCreateFolderDialog = false
                onCreateFolder(currentDir, name)
            },
        )
    }

    deleteEntryTarget?.let { entry ->
        AlertDialog(
            onDismissRequest = { deleteEntryTarget = null },
            title = { Text(uiText("Silmeyi Onayla")) },
            text = { Text(uiText("\"{0}\" silinecek. Bu işlem geri alınamaz.", entry.name)) },
            confirmButton = {
                Button(
                    onClick = {
                        deleteEntryTarget = null
                        onDeleteFileOrFolder(entry.path)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) {
                    Text(uiText("Sil"))
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteEntryTarget = null }) { Text(uiText("İptal")) }
            },
        )
    }
}

@Composable
private fun GitDiffSubTab(
    state: IdeUiState,
    onRefreshDiff: () -> Unit,
    onGitAction: (String, String?, String?) -> Unit,
    onInitGitRepo: () -> Unit,
    onRunGitCommand: (String) -> Unit,
) {
    var commitMessage by remember { mutableStateOf("") }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            if (state.gitDiff.isGitRepo) uiText("Dal: {0}", state.gitDiff.branch) else uiText("Bu klasör bir Git reposu değil"),
                            fontWeight = FontWeight.Bold,
                        )
                        IconButton(onClick = onRefreshDiff) {
                            Icon(Icons.Default.Refresh, contentDescription = uiText("Yenile"))
                        }
                    }
                    if (!state.gitDiff.isGitRepo) {
                        Button(onClick = onInitGitRepo) {
                            Text(uiText("git init ile Repo Başlat"))
                        }
                    } else {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(onClick = { onGitAction("stage", null, null) }) { Text(uiText("Tümünü Stage")) }
                            OutlinedButton(onClick = { onGitAction("discard", null, null) }) { Text(uiText("Geri Al")) }
                            OutlinedButton(onClick = { onRunGitCommand("pull") }) { Text("git pull") }
                            OutlinedButton(onClick = { onRunGitCommand("status") }) { Text("git status") }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = commitMessage,
                                onValueChange = { commitMessage = it },
                                placeholder = { Text(uiText("Commit mesajı...")) },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            Button(onClick = {
                                if (commitMessage.isNotBlank()) {
                                    onGitAction("commit", null, commitMessage)
                                    commitMessage = ""
                                }
                            }) {
                                Text(uiText("Commit"))
                            }
                        }
                    }
                }
            }
        }

        items(state.gitDiff.files) { f ->
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(f.status, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.primary)
                Text(f.path, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
            }
        }

        if (state.gitDiff.diff.isNotBlank()) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(IdeSemanticColors.CodeSurface)
                        .horizontalScroll(rememberScrollState())
                        .padding(10.dp),
                ) {
                    state.gitDiff.diff.lines().take(350).forEach { line ->
                        val bg = when {
                            line.startsWith("+") && !line.startsWith("+++") -> IdeSemanticColors.DiffAddBg
                            line.startsWith("-") && !line.startsWith("---") -> IdeSemanticColors.DiffDelBg
                            else -> androidx.compose.ui.graphics.Color.Transparent
                        }
                        val fg = when {
                            line.startsWith("+") && !line.startsWith("+++") -> IdeSemanticColors.DiffAddText
                            line.startsWith("-") && !line.startsWith("---") -> IdeSemanticColors.DiffDelText
                            line.startsWith("@@") -> MaterialTheme.colorScheme.primary
                            else -> androidx.compose.ui.graphics.Color(0xFFE8ECF4)
                        }
                        Text(
                            text = line,
                            color = fg,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.fillMaxWidth().background(bg),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NewProjectDialog(
    onDismiss: () -> Unit,
    onCreate: (String, String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var template by remember { mutableStateOf("empty") }
    val templates = listOf(
        "empty" to uiText("Boş"),
        "web" to uiText("Web (HTML/JS)"),
        "python" to "Python",
        "node" to "Node.js",
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(uiText("Yeni Proje Oluştur")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(uiText("Proje adı")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(uiText("Şablon:"), style = MaterialTheme.typography.labelMedium)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    templates.forEach { (id, label) ->
                        FilterChip(
                            selected = template == id,
                            onClick = { template = id },
                            label = { Text(label) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { if (name.isNotBlank()) onCreate(name, template) },
                enabled = name.isNotBlank(),
            ) { Text(uiText("Oluştur")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(uiText("İptal")) } },
    )
}

@Composable
private fun GitCloneDialog(
    onDismiss: () -> Unit,
    onClone: (String, String) -> Unit,
) {
    var repoUrl by remember { mutableStateOf("") }
    var folderName by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(uiText("Git Deposunu Klonla")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = repoUrl,
                    onValueChange = { repoUrl = it },
                    label = { Text(uiText("Repo URL (https://...)")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = folderName,
                    onValueChange = { folderName = it },
                    label = { Text(uiText("Klasör adı (isteğe bağlı)")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { if (repoUrl.isNotBlank()) onClone(repoUrl, folderName) },
                enabled = repoUrl.isNotBlank(),
            ) { Text(uiText("Klonla")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(uiText("İptal")) } },
    )
}

@Composable
private fun RenameInputDialog(
    title: String,
    initialValue: String,
    label: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var value by remember(initialValue) { mutableStateOf(initialValue) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                label = { Text(label) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            Button(
                onClick = { if (value.isNotBlank()) onConfirm(value) },
                enabled = value.isNotBlank(),
            ) { Text(uiText("Kaydet")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(uiText("İptal")) } },
    )
}

private fun formatFileSize(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> String.format("%.1f KB", bytes / 1024.0)
    else -> uiText("{0} B", bytes)
}
