package com.modelstudio.mobile.ui.workspace

import com.modelstudio.mobile.uiText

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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.modelstudio.mobile.data.ProjectSummaryItem
import com.modelstudio.mobile.data.WorkspaceEntry
import com.modelstudio.mobile.runtime.BrowserControlBridge
import com.modelstudio.mobile.ui.theme.IdeIcons
import com.modelstudio.mobile.ui.theme.IdeSemanticColors
import com.modelstudio.mobile.viewmodel.IdeUiState
import com.modelstudio.mobile.viewmodel.EditorDraft
import com.modelstudio.mobile.viewmodel.EditorDrafts
import com.modelstudio.mobile.studio.Edit

@Composable
internal fun WorkspaceScreen(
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
    onOpenFileAtLine: (String, Int) -> Unit = { path, _ -> onOpenFile(path) },
    onCloseFile: () -> Unit,
    onCloseEditorTab: (String) -> Unit = {},
    onCloseOtherEditorTabs: (String) -> Unit = {},
    onEditorFontSizeChange: (Float) -> Unit = {},
    onConsumeEditorJumpLine: () -> Unit = {},
    onOpenProjectSearch: () -> Unit = {},
    onCreateFile: (String, String) -> Unit = { _, _ -> },
    onCreateFolder: (String, String) -> Unit = { _, _ -> },
    termux: com.modelstudio.mobile.runtime.EmbeddedTermuxManager,
    drafts: EditorDrafts,
    proposals: Map<String, Edit>,
    onSaveFile: (EditorDraft, Boolean) -> Unit = { _, _ -> },
    onDeleteFileOrFolder: (String) -> Unit = {},
    onRefreshDiff: () -> Unit,
    onGitAction: (String, String?, String?) -> Unit,
    onCreateGitCheckpoint: () -> Unit = {},
    onRestoreGitCheckpoint: () -> Unit = {},
    onRefreshGitMetadata: () -> Unit = {},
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
    onSendPrompt: (String) -> Boolean = { false },
    onCancelTurn: () -> Unit = {},
    onOpenFullChat: () -> Unit = {},
    onExpandOffice: () -> Unit = {},
) {
    val subTab = state.workspaceSubTab.coerceIn(0, 3)

    Column(modifier = Modifier.fillMaxSize()) {
        com.modelstudio.mobile.ui.theme.SectionPicker(
            listOf(uiText("Projeler"), uiText("Dosyalar"), "Git · ${state.gitDiff.files.size}", uiText("Önizleme")),
            subTab,
        ) { index ->
            onSelectSubTab(index)
            if (index == 2) onRefreshDiff()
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
                onOpenFileAtLine = onOpenFileAtLine,
                onCloseFile = onCloseFile,
                onCloseEditorTab = onCloseEditorTab,
                onCloseOtherEditorTabs = onCloseOtherEditorTabs,
                onEditorFontSizeChange = onEditorFontSizeChange,
                onConsumeEditorJumpLine = onConsumeEditorJumpLine,
                onOpenProjectSearch = onOpenProjectSearch,
                onCreateFile = onCreateFile,
                onCreateFolder = onCreateFolder,
                termux = termux,
                drafts = drafts,
                proposals = proposals,
                onSaveFile = onSaveFile,
                onDeleteFileOrFolder = onDeleteFileOrFolder,
                onMentionFileInChat = onMentionFileInChat,
            )
            2 -> GitDiffSubTab(
                state = state,
                onRefreshDiff = {
                    onRefreshDiff()
                    onRefreshGitMetadata()
                },
                onGitAction = onGitAction,
                onCreateCheckpoint = onCreateGitCheckpoint,
                onRestoreCheckpoint = onRestoreGitCheckpoint,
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
                        if (com.modelstudio.mobile.ui.theme.horizontalPreview(maxWidth.value)) {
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
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = searchQuery, onValueChange = { searchQuery = it },
                    placeholder = { Text(uiText("Proje ara"), maxLines = 1) },
                    leadingIcon = { Icon(Icons.Default.Search, null) }, singleLine = true,
                    shape = RoundedCornerShape(16.dp), modifier = Modifier.weight(1f))
                Box {
                    var create by remember { mutableStateOf(false) }
                    FilledIconButton(onClick = { create = true }, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Default.Add, uiText("Yeni Proje"))
                    }
                    DropdownMenu(create, onDismissRequest = { create = false }) {
                        DropdownMenuItem(text = { Text(uiText("Yeni Proje")) },
                            onClick = { create = false; showNewDialog = true })
                        DropdownMenuItem(text = { Text(uiText("Git Clone")) },
                            onClick = { create = false; showCloneDialog = true })
                    }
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

                var menu by remember { mutableStateOf(false) }
                fun toggle() {
                    if (!proj.isProtected) selectedPaths = if (isSelected) selectedPaths - proj.path else selectedPaths + proj.path
                }
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                    .background(when {
                        isSelected -> MaterialTheme.colorScheme.errorContainer
                        isActive -> MaterialTheme.colorScheme.surfaceContainerHigh
                        else -> MaterialTheme.colorScheme.surfaceContainerLow
                    })
                    .heightIn(min = 56.dp)
                    .semantics(mergeDescendants = true) {
                        role = Role.Button
                        selected = isSelected || isActive
                        contentDescription = proj.name
                        if (isDefault) stateDescription = uiText("Varsayılan")
                    }
                    .testTag("project-row-${proj.name}")
                    .combinedClickable(onClick = {
                        if (inSelectionMode) toggle() else onOpenFilesForProject(proj.path)
                    }, onLongClick = { toggle() }).padding(horizontal = 12.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (inSelectionMode && !proj.isProtected) Checkbox(isSelected, onCheckedChange = null)
                    else Icon(if (isActive) IdeIcons.FolderOpen else IdeIcons.Folder,
                        if (isActive) uiText("Aktif") else null,
                        tint = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    Column(Modifier.weight(1f)) {
                        Text((if (isDefault) "★ " else "") + proj.name, style = MaterialTheme.typography.titleMedium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(displayPath, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(4.dp))
                        Text((if (proj.isGitRepo) "Git   ·   " else "") + uiText("{0} öğe • {1} sohbet", proj.fileCount, convCount),
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (!inSelectionMode) {
                        IconButton(onClick = { onNewChatInWorkspace(proj.path) }) { Icon(IdeIcons.Chat, uiText("Yeni Sohbet")) }
                        Box {
                            IconButton(onClick = { menu = true }) { Icon(IdeIcons.MoreVert, uiText("Menü")) }
                            DropdownMenu(menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(text = { Text(uiText("Projeyi seç")) }, onClick = { menu = false; onSelectWorkspace(proj.path) })
                                DropdownMenuItem(text = { Text(uiText("Varsayılan yap")) }, onClick = { menu = false; onSetDefaultWorkspace(proj.path) })
                                if (!proj.isProtected) {
                                    DropdownMenuItem(text = { Text(uiText("Adlandır")) }, onClick = { menu = false; renameTarget = proj })
                                    DropdownMenuItem(text = { Text(uiText("Sil"), color = MaterialTheme.colorScheme.error) },
                                        onClick = { menu = false; deleteTarget = proj })
                                }
                            }
                        }
                    }
                }
            }
            if (filtered.isEmpty()) item { Text(uiText("Sonuç bulunamadı"), Modifier.padding(16.dp)) }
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
    onOpenFileAtLine: (String, Int) -> Unit,
    onCloseFile: () -> Unit,
    onCloseEditorTab: (String) -> Unit,
    onCloseOtherEditorTabs: (String) -> Unit,
    onEditorFontSizeChange: (Float) -> Unit,
    onConsumeEditorJumpLine: () -> Unit,
    onOpenProjectSearch: () -> Unit,
    onCreateFile: (String, String) -> Unit,
    onCreateFolder: (String, String) -> Unit,
    termux: com.modelstudio.mobile.runtime.EmbeddedTermuxManager,
    drafts: EditorDrafts,
    proposals: Map<String, Edit>,
    onSaveFile: (EditorDraft, Boolean) -> Unit,
    onDeleteFileOrFolder: (String) -> Unit,
    onMentionFileInChat: (String) -> Unit,
) {
    val preview = state.filePreview
    val currentDir = state.workspaceTree.path.ifBlank { state.activeWorkspace }
    var showCreateFileDialog by remember { mutableStateOf(false) }
    var showCreateFolderDialog by remember { mutableStateOf(false) }
    var deleteEntryTarget by remember { mutableStateOf<WorkspaceEntry?>(null) }

    if (preview != null) {
        key(preview.path) {
            StudioEditor(
                file = preview,
                drafts = drafts,
                proposal = proposals[preview.path],
                close = onCloseFile,
                save = onSaveFile,
                mention = onMentionFileInChat,
                termux = termux,
                workspace = state.activeWorkspace,
                openTabs = state.openEditorTabs,
                onSelectTab = onOpenFile,
                onCloseTab = onCloseEditorTab,
                onCloseOtherTabs = onCloseOtherEditorTabs,
                onOpenLspTarget = onOpenFileAtLine,
                colorSchemeName = state.config.settings.colorScheme,
                fontSizeSp = state.editorFontSizeSp,
                onFontSizeChange = onEditorFontSizeChange,
                pendingJumpLine = state.pendingEditorJumpLine,
                onConsumeJumpLine = onConsumeEditorJumpLine,
            )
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
                IconButton(onClick = onOpenProjectSearch) {
                    Icon(Icons.Default.Search, contentDescription = uiText("Proje içi ara"))
                }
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
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                drafts.paths().filter { it.startsWith(state.activeWorkspace.trimEnd('/') + "/") }.forEach { path ->
                    TextButton({ onOpenFile(path) }) { Text("● " + path.removePrefix(state.activeWorkspace)) }
                }
            }
            HorizontalDivider()
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(state.workspaceTree.items, key = { it.path }) { item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .semantics(mergeDescendants = true) {
                                role = Role.Button
                                contentDescription = item.name
                                stateDescription = if (item.isDirectory) uiText("Klasör") else formatFileSize(item.size)
                            }
                            .testTag("file-row-${item.name}")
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
    onCreateCheckpoint: () -> Unit,
    onRestoreCheckpoint: () -> Unit,
    onInitGitRepo: () -> Unit,
    onRunGitCommand: (String) -> Unit,
) {
    var commitMessage by androidx.compose.runtime.saveable.rememberSaveable(state.activeWorkspace) { mutableStateOf("") }
    var split by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var showBranchDialog by remember { mutableStateOf(false) }
    var showLog by remember { mutableStateOf(false) }
    val lines = remember(state.gitDiff.diff) { state.gitDiff.diff.takeIf { it.isNotBlank() }?.lines().orEmpty() }
    val pairs = remember(lines, split) { if (split) splitPatch(lines) else emptyList() }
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
                            modifier = Modifier.semantics { heading() }.testTag("git-branch-title"),
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (state.gitDiff.isGitRepo) {
                                TextButton(onClick = { showBranchDialog = true }) { Text(uiText("Dallar")) }
                                TextButton(onClick = { showLog = !showLog }) { Text(uiText("Geçmiş")) }
                            }
                            IconButton(onClick = onRefreshDiff) {
                                Icon(Icons.Default.Refresh, contentDescription = uiText("Yenile"))
                            }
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
                            OutlinedButton(onClick = { onGitAction("unstage", null, null) }) { Text(uiText("Unstage")) }
                            OutlinedButton(onClick = { onGitAction("discard", null, null) }) { Text(uiText("Geri Al")) }
                            OutlinedButton(onClick = { onGitAction("pull", null, null) }) { Text("git pull") }
                            OutlinedButton(onClick = { onGitAction("push", null, null) }) { Text("git push") }
                            OutlinedButton(onClick = { onGitAction("fetch", null, null) }) { Text("git fetch") }
                            OutlinedButton(onClick = { onGitAction("stash", null, null) }) { Text("stash") }
                            OutlinedButton(onClick = { onGitAction("stash_pop", null, null) }) { Text("stash pop") }
                            OutlinedButton(onClick = onCreateCheckpoint) { Text(uiText("Kontrol Noktası")) }
                            if (state.lastGitCheckpointRef.isNotBlank()) {
                                OutlinedButton(onClick = onRestoreCheckpoint) { Text(uiText("Noktayı Geri Yükle")) }
                            }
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
                        if (showLog && state.gitLogSummary.isNotBlank()) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = state.gitLogSummary,
                                    fontFamily = FontFamily.Monospace,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(10.dp),
                                )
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
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(f.status, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.primary)
                Text(
                    f.path,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { onGitAction("stage", f.path, null) }) {
                    Text("+", style = MaterialTheme.typography.labelMedium)
                }
                TextButton(onClick = { onGitAction("unstage", f.path, null) }) {
                    Text("-", style = MaterialTheme.typography.labelMedium)
                }
            }
        }

        if (lines.isNotEmpty()) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(uiText("Yan yana"), Modifier.weight(1f))
                    Switch(checked = split, onCheckedChange = { split = it })
                }
            }
            if (!split) items(lines) { DiffLine(it) }
            else items(pairs) { pair ->
                if (pair.shared) DiffLine(pair.left.orEmpty())
                else Row(Modifier.fillMaxWidth()) {
                    Box(Modifier.weight(1f)) { pair.left?.let { DiffLine(it) } }
                    Spacer(Modifier.width(2.dp))
                    Box(Modifier.weight(1f)) { pair.right?.let { DiffLine(it) } }
                }
            }
        }
    }

    if (showBranchDialog) {
        var newBranch by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showBranchDialog = false },
            title = { Text(uiText("Git Dalları")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.gitBranches.forEach { branch ->
                        val active = branch == state.gitDiff.branch
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    showBranchDialog = false
                                    if (!active) onGitAction("checkout", null, branch)
                                }
                                .padding(vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = (if (active) "● " else "") + branch,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                            )
                        }
                    }
                    HorizontalDivider()
                    OutlinedTextField(
                        value = newBranch,
                        onValueChange = { newBranch = it },
                        label = { Text(uiText("Yeni dal adı")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (newBranch.isNotBlank()) {
                            onGitAction("create_branch", null, newBranch.trim())
                            showBranchDialog = false
                        }
                    },
                    enabled = newBranch.isNotBlank(),
                ) { Text(uiText("Oluştur")) }
            },
            dismissButton = {
                TextButton(onClick = { showBranchDialog = false }) { Text(uiText("Kapat")) }
            },
        )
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
    bytes >= 1024L * 1024L -> String.format(java.util.Locale.getDefault(), "%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> String.format(java.util.Locale.getDefault(), "%.1f KB", bytes / 1024.0)
    else -> uiText("{0} B", bytes)
}
