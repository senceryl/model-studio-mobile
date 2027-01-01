package com.modelstudio.mobile.ui.home

import androidx.compose.ui.platform.testTag

import com.modelstudio.mobile.viewmodel.forVisibleScreen
import com.modelstudio.mobile.viewmodel.sideKey
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.flow.distinctUntilChanged

import com.modelstudio.mobile.uiText
import androidx.compose.runtime.saveable.rememberSaveable
import com.modelstudio.mobile.studio.conversation
import com.modelstudio.mobile.viewmodel.contextReading
import com.modelstudio.mobile.ui.chat.formatCompactTokens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.semantics.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import com.modelstudio.mobile.ui.theme.*
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.modelstudio.mobile.data.ActiveProvider
import com.modelstudio.mobile.data.ConversationItem
import com.modelstudio.mobile.data.ModelQuotaItem
import com.modelstudio.mobile.runtime.CloudCodeQuotaClient
import com.modelstudio.mobile.studio.Edit
import com.modelstudio.mobile.ui.studio.UnifiedAgentsHubScreen
import com.modelstudio.mobile.ui.studio.UnifiedCliTerminalOverlay
import com.modelstudio.mobile.ui.studio.UnifiedProposalEditorDialog
import com.modelstudio.mobile.ui.models.ModelPicker
import com.modelstudio.mobile.ui.auth.LoginConnectScreen
import com.modelstudio.mobile.ui.chat.AddDirSheet
import com.modelstudio.mobile.ui.chat.ArtifactViewerSheet
import com.modelstudio.mobile.ui.chat.BtwSideQuestionSheet
import com.modelstudio.mobile.ui.chat.ChangelogSheet
import com.modelstudio.mobile.ui.chat.ChatScreen
import com.modelstudio.mobile.ui.chat.CodeSearchSheet
import com.modelstudio.mobile.ui.chat.CustomizationsInspectorSheet
import com.modelstudio.mobile.ui.chat.KeyboardAwareBottomDialog
import com.modelstudio.mobile.ui.chat.RewindConversationSheet
import com.modelstudio.mobile.ui.chat.TasksMonitorSheet
import com.modelstudio.mobile.ui.office.AgentOfficeScreen
import com.modelstudio.mobile.ui.quota.GroupedModelCard
import com.modelstudio.mobile.ui.quota.QuotaGroupCard
import com.modelstudio.mobile.ui.settings.SettingsRoute
import com.modelstudio.mobile.ui.workspace.WebPreviewPanel
import com.modelstudio.mobile.ui.workspace.WorkspaceScreen
import com.modelstudio.mobile.viewmodel.IdeTab
import com.modelstudio.mobile.viewmodel.IdeUiState
import com.modelstudio.mobile.viewmodel.IdeViewModel
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudioApp(viewModel: IdeViewModel) {
    val initialState = remember(viewModel) { viewModel.currentVisibleState() }
    val state by remember(viewModel) {
        // StateFlow conflates intermediate frames. Persistence and tool events still see every delta.
        viewModel.uiState.map { it.forVisibleScreen() }.distinctUntilChanged()
            .transform { emit(it); if (it.isSendingPrompt) kotlinx.coroutines.delay(48) }
    }.collectAsStateWithLifecycle(initialState)
    val desktopPair by viewModel.desktop.pair.collectAsStateWithLifecycle()
    val desktopProposal by viewModel.desktop.proposal.collectAsStateWithLifecycle()
    desktopProposal?.let { text ->
        com.modelstudio.mobile.ui.settings.DesktopDraft(text, state.draftReady,
            viewModel::acceptDesktopDraft, { viewModel.desktop.takeProposal(null) })
    }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    LaunchedEffect(drawerState.isOpen, state.activeWorkspace, state.authenticated, state.acpAlive) {
        if (drawerState.isOpen && state.authenticated && state.acpAlive) {
            while (true) {
                viewModel.syncAgySessions(silent = true)
                kotlinx.coroutines.delay(30000)
            }
        }
    }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val imeVisible = WindowInsets.ime.getBottom(density) > 0
    var newProjectName by remember { mutableStateOf("") }
    var drawerSearchQuery by remember { mutableStateOf("") }
    var showArchivedConvs by remember { mutableStateOf(false) }
    var renameProjectTarget by remember { mutableStateOf<String?>(null) }
    var deleteProjectTarget by remember { mutableStateOf<String?>(null) }
    var renameConvTarget by remember { mutableStateOf<ConversationItem?>(null) }
    var deleteConvTarget by remember { mutableStateOf<ConversationItem?>(null) }
    var selectedDrawerWorkspaces by remember { mutableStateOf<Set<String>>(emptySet()) }
    var selectedDrawerConversations by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showBulkDeleteDrawerDialog by remember { mutableStateOf(false) }
    var showModelQuickSheet by remember { mutableStateOf(false) }
    var reviewProposal by remember { mutableStateOf<Edit?>(null) }
    var showBatchProposalsDialog by remember { mutableStateOf(false) }
    val inDrawerSelectionMode = selectedDrawerWorkspaces.isNotEmpty() || selectedDrawerConversations.isNotEmpty()
    val studio = viewModel.studio
    val studioRevision = studio.revision
    val teamRoom = studio.room
    val showUndo = state.activeProvider == ActiveProvider.TEAM && studio.idle && !studio.teamActive
    val undoFiles by produceState(emptyList<String>(), teamRoom.id, studioRevision, showUndo) {
        value = emptyList()
        if (showUndo) value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            studio.undoPathsFor(teamRoom)
        }
    }
    var undoRequest by remember(teamRoom.id) { mutableStateOf(emptyList<String>()) }
    if (undoRequest.isNotEmpty() && showUndo && undoRequest == undoFiles) {
        AlertDialog(onDismissRequest = { undoRequest = emptyList() },
            title = { Text(uiText("Geri alınsın mı?")) },
            text = { Text(undoRequest.joinToString("\n")) },
            confirmButton = { TextButton(enabled = !studio.hasWork(), onClick = {
                undoRequest = emptyList()
                studio.undoLast()
            }) { Text(uiText("Geri al")) } },
            dismissButton = { TextButton(onClick = { undoRequest = emptyList() }) { Text(uiText("Vazgeç")) } })
    }
    LaunchedEffect(state.activeWorkspace, state.activeProvider, studio.room.id) {
        reviewProposal = null
        showBatchProposalsDialog = false
    }
    LaunchedEffect(state.activeWorkspace, studio.idle) {
        if (studio.idle) viewModel.syncStudioProjectForWorkspace(state.activeWorkspace)
    }

    LaunchedEffect(drawerState.isClosed) {
        if (drawerState.isClosed && inDrawerSelectionMode) {
            selectedDrawerWorkspaces = emptySet()
            selectedDrawerConversations = emptySet()
        }
    }
    LaunchedEffect(state.projects.workspaces, state.conversations) {
        val validWs = state.projects.workspaces.toSet()
        val validConvs = state.conversations.map { it.id }.toSet()
        val nextWs = selectedDrawerWorkspaces.intersect(validWs)
        val nextConvs = selectedDrawerConversations.intersect(validConvs)
        if (nextWs.size != selectedDrawerWorkspaces.size) selectedDrawerWorkspaces = nextWs
        if (nextConvs.size != selectedDrawerConversations.size) selectedDrawerConversations = nextConvs
    }

    LaunchedEffect(state.focusComposerTrigger) {
        if (state.focusComposerTrigger > 0 && drawerState.isOpen) drawerState.close()
    }
    var consumedDrawerEvent by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(state.openDrawerTrigger) {
        if (state.openDrawerTrigger > 0 && consumedDrawerEvent != state.openDrawerTrigger) {
            consumedDrawerEvent = state.openDrawerTrigger
            drawerState.open()
        }
    }

    val activeProviderReady = remember(studioRevision, state.activeProvider, state.authenticated) {
        viewModel.isProviderReady(state.activeProvider)
    }
    val activeProviderPillLabel = remember(
        state.workspaceContextStore.openCodeEffort,
        studioRevision,
        state.activeProvider,
        state.selectedModelLabel,
        state.codexReasoningEffort,
        state.claudeReasoningEffort,
        studio.data,
    ) {
        viewModel.activeProviderModelLabel(state.activeProvider)
    }

    // Extract active 5h and weekly quota percentages for ANY active provider (Antigravity, Codex, Claude, or Team leader)
    val activeQuotaSummary = remember(
        state.activeProvider,
        state.providerQuotas,
        state.quota.groups,
        state.quota.models,
        state.selectedModelId,
        state.selectedModelLabel,
        studio.data,
    ) {
        val targetProv = when (state.activeProvider) {
            ActiveProvider.TEAM -> when (studio.room.leader) {
                com.modelstudio.mobile.studio.Agent.CODEX -> ActiveProvider.CODEX
                com.modelstudio.mobile.studio.Agent.CLAUDE -> ActiveProvider.CLAUDE
                com.modelstudio.mobile.studio.Agent.AGY -> ActiveProvider.AGY
                com.modelstudio.mobile.studio.Agent.OPENCODE -> ActiveProvider.OPENCODE
                null -> null
            }
            else -> state.activeProvider
        }
        when (targetProv) {
            ActiveProvider.AGY -> {
                val exactModel = state.quota.models.firstOrNull {
                    it.id == state.selectedModelId || it.label == state.selectedModelLabel
                }
                val is3p = CloudCodeQuotaClient.isThirdPartyModel(state.selectedModelLabel, state.selectedModelId)
                val grp = state.quota.groups.firstOrNull {
                    if (is3p) !it.displayName.contains("Gemini", ignoreCase = true) && !it.displayName.contains("Genel", ignoreCase = true)
                    else it.displayName.contains("Gemini", ignoreCase = true)
                }
                val bWk = grp?.buckets?.firstOrNull { it.window == "weekly" }
                val b5h = grp?.buckets?.firstOrNull { it.window == "5h" }

                val pct5h = (exactModel?.shortTermFraction ?: b5h?.takeIf { !it.disabled }?.remainingFraction)
                    ?.let { (it * 100.0).roundToInt().coerceIn(0, 100) }
                val pctWk = (exactModel?.weeklyFraction ?: bWk?.remainingFraction)
                    ?.let { (it * 100.0).roundToInt().coerceIn(0, 100) }
                val effectivePct = exactModel?.remainingFraction?.let { (it * 100.0).roundToInt().coerceIn(0, 100) }
                    ?: when {
                        pctWk != null && (pctWk <= 0 || b5h?.disabled == true) -> pctWk
                        pct5h != null && pctWk != null -> minOf(pct5h, pctWk)
                        pct5h != null -> pct5h
                        else -> pctWk
                    }
                Triple(effectivePct, pct5h, pctWk)
            }
            ActiveProvider.CODEX, ActiveProvider.CLAUDE -> {
                val q = state.providerQuotas[targetProv]
                val buckets = q?.groups?.flatMap { it.buckets }.orEmpty()
                val b5h = buckets.firstOrNull { it.window == "5h" }
                val bWk = buckets.firstOrNull { it.window == "weekly" }
                val pct5h = b5h?.takeIf { !it.disabled }?.remainingFraction?.let { (it * 100.0).roundToInt().coerceIn(0, 100) }
                val pctWk = bWk?.remainingFraction?.let { (it * 100.0).roundToInt().coerceIn(0, 100) }
                val fallbackAny = buckets.mapNotNull { it.remainingFraction }.minOrNull()?.let { (it * 100.0).roundToInt().coerceIn(0, 100) }
                val effectivePct = when {
                    pctWk != null && pctWk <= 0 -> pctWk
                    pct5h != null && pctWk != null -> minOf(pct5h, pctWk)
                    pct5h != null -> pct5h
                    pctWk != null -> pctWk
                    else -> fallbackAny
                }
                Triple(effectivePct, pct5h, pctWk)
            }
            else -> Triple<Int?, Int?, Int?>(null, null, null)
        }
    }
    val activeEffectivePct = activeQuotaSummary.first
    val active5hPct = activeQuotaSummary.second
    val activeWkPct = activeQuotaSummary.third

    val convsByWorkspace = remember(state.conversations, state.projects.workspaces, drawerSearchQuery, showArchivedConvs) {
        val wsSet = state.projects.workspaces.toSet()
        val mapped = linkedMapOf<String, MutableList<ConversationItem>>()
        state.projects.workspaces.forEach { mapped[it] = mutableListOf() }
        val unassigned = mutableListOf<ConversationItem>()
        state.conversations.filter { conv ->
            val archiveOk = showArchivedConvs || !conv.archived
            val queryOk = drawerSearchQuery.isBlank() ||
                conv.title.contains(drawerSearchQuery, ignoreCase = true) ||
                conv.summary.contains(drawerSearchQuery, ignoreCase = true) ||
                conv.providerId.contains(drawerSearchQuery, ignoreCase = true) ||
                (ActiveProvider.fromId(conv.providerId)?.title?.contains(drawerSearchQuery, ignoreCase = true) == true)
            archiveOk && queryOk
        }.forEach { conv ->
            val target = conv.workspacePath
            if (target.isNotBlank() && target in wsSet) {
                mapped.getOrPut(target) { mutableListOf() }.add(conv)
            } else {
                unassigned.add(conv)
            }
        }
        mapped to unassigned
    }
    val teamChats = remember(studio.data, state.activeWorkspace) {
        studio.data.rooms.filter { it.project == studio.room.project && it.messages.isNotEmpty() }
            .map { it.conversation(state.activeWorkspace) }
    }
    var showContext by rememberSaveable { mutableStateOf(false) }
    val reading = remember(state.messages, state.activeProvider, state.contextUsedTokens, state.contextWindowTokens, studio.data) {
        state.contextReading(studio.data)
    }
    val workspaceConvMap = convsByWorkspace.first
    val unassignedConvs = convsByWorkspace.second

    val defaultAgentLabel = remember(state.defaultModelId, state.quota.models, state.defaultAgentMode) {
        val m = state.quota.models.firstOrNull { it.id == state.defaultModelId }?.label
            ?: state.selectedModelLabel
        "$m • ${state.defaultAgentMode}"
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        // A diagonal scroll or editor pan must never open the drawer.
        gesturesEnabled = drawerState.isOpen,
        drawerContent = {
            ModalDrawerSheet(
                modifier = Modifier.width(316.dp).testTag("workspace-drawer"),
                drawerContainerColor = MaterialTheme.colorScheme.surface,
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    LazyColumn(
                        modifier = Modifier.weight(1f).padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        item(key = "drawer_header") {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                StudioMark(Modifier.size(30.dp))
                                Text(uiText("Sohbetler"), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                                if (state.authenticated && state.acpAlive) IconButton({ viewModel.syncAgySessions() }) {
                                    Icon(Icons.Default.Refresh, uiText("Oturumları eşitle"))
                                }
                                FilledIconButton(onClick = {
                                    scope.launch { drawerState.close() }
                                    viewModel.startNewSession(state.activeWorkspace)
                                    viewModel.selectTab(IdeTab.CHAT)
                                }) { Icon(Icons.Default.Add, uiText("Yeni Sohbet")) }
                            }
                        }

                        if (!showArchivedConvs && !inDrawerSelectionMode) {
                            items(teamChats.filter { it.title.contains(drawerSearchQuery, true) }, key = { it.id }) { item ->
                                TextButton(onClick = {
                                    viewModel.resumeConversation(item)
                                    scope.launch { drawerState.close() }
                                }, modifier = Modifier.fillMaxWidth()) {
                                    Text(item.title, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                        // Workspaces & Their Isolated Conversation Contexts
                        item(key = "ws_header") {
                            Text(
                                uiText("Çalışma Alanları & Bağlamlar"),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                            )
                            OutlinedTextField(
                                value = drawerSearchQuery,
                                onValueChange = { drawerSearchQuery = it },
                                placeholder = { Text(uiText("Sohbet ara...")) },
                                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(top = 6.dp),
                            ) {
                                OutlinedTextField(
                                    value = newProjectName,
                                    onValueChange = { newProjectName = it },
                                    placeholder = { Text(uiText("Yeni proje klasörü...")) },
                                    singleLine = true,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.weight(1f),
                                )
                                FilledTonalIconButton(onClick = {
                                    if (newProjectName.isNotBlank()) {
                                        viewModel.createNewProjectFolder(newProjectName)
                                        newProjectName = ""
                                    }
                                }) {
                                    Icon(IdeIcons.CreateNewFolder, contentDescription = uiText("Oluştur"))
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                FilterChip(
                                    selected = showArchivedConvs,
                                    onClick = { showArchivedConvs = !showArchivedConvs },
                                    label = { Text(uiText("Arşivlenenleri Göster"), style = MaterialTheme.typography.labelSmall) },
                                )
                            }
                            if (inDrawerSelectionMode) {
                                val totalSelected = selectedDrawerWorkspaces.size + selectedDrawerConversations.size
                                val visibleConvIds = (workspaceConvMap.values.flatMap { it.take(6) } + unassignedConvs.take(20)).map { it.id }.toSet()
                                val selectableWsPaths = state.projects.workspaces.filter { ws ->
                                    val prot = state.projectSummaries.firstOrNull { it.path == ws }?.isProtected
                                        ?: (ws == state.projects.homeDir || ws == "${state.projects.homeDir}/projects")
                                    !prot
                                }.toSet()
                                val allSelected = visibleConvIds.all { it in selectedDrawerConversations } &&
                                    selectableWsPaths.all { it in selectedDrawerWorkspaces }
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
                                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(
                                            text = uiText("{0} seçildi", totalSelected),
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                                            TextButton(
                                                onClick = {
                                                    if (allSelected) {
                                                        selectedDrawerWorkspaces = emptySet()
                                                        selectedDrawerConversations = emptySet()
                                                    } else {
                                                        selectedDrawerWorkspaces = selectableWsPaths
                                                        selectedDrawerConversations = visibleConvIds
                                                    }
                                                },
                                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                            ) {
                                                Text(if (allSelected) uiText("Temizle") else uiText("Tümü"), style = MaterialTheme.typography.labelSmall)
                                            }
                                            TextButton(
                                                onClick = {
                                                    selectedDrawerWorkspaces = emptySet()
                                                    selectedDrawerConversations = emptySet()
                                                },
                                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                            ) {
                                                Text(uiText("İptal"), style = MaterialTheme.typography.labelSmall)
                                            }
                                            Button(
                                                onClick = { showBulkDeleteDrawerDialog = true },
                                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                            ) {
                                                Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(14.dp))
                                                Spacer(Modifier.width(3.dp))
                                                Text(uiText("Sil"), style = MaterialTheme.typography.labelSmall)
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        items(state.projects.workspaces, key = { "ws_$it" }) { ws ->
                            val isActive = ws == state.activeWorkspace
                            val isDefaultWs = ws == state.defaultWorkspace
                            val wsConvs = workspaceConvMap[ws].orEmpty()
                            val isProtected = state.projectSummaries.firstOrNull { it.path == ws }?.isProtected
                                ?: (ws == state.projects.homeDir || ws == "${state.projects.homeDir}/projects")
                            val toggleWsSelection = {
                                if (!isProtected) {
                                    selectedDrawerWorkspaces = if (ws in selectedDrawerWorkspaces) {
                                        selectedDrawerWorkspaces - ws
                                    } else {
                                        selectedDrawerWorkspaces + ws
                                    }
                                }
                            }
                            val toggleConvSelection: (ConversationItem) -> Unit = { conv ->
                                selectedDrawerConversations = if (conv.id in selectedDrawerConversations) {
                                    selectedDrawerConversations - conv.id
                                } else {
                                    selectedDrawerConversations + conv.id
                                }
                            }
                            WorkspaceContextDrawerCard(
                                workspacePath = ws,
                                homeDir = state.projects.homeDir,
                                isActive = isActive,
                                isDefault = isDefaultWs,
                                isProtected = isProtected,
                                isSelected = ws in selectedDrawerWorkspaces,
                                selectionMode = inDrawerSelectionMode,
                                selectedConversationIds = selectedDrawerConversations,
                                activeSessionId = state.activeSessionId,
                                conversations = wsConvs,
                                onSelectWorkspace = {
                                    if (inDrawerSelectionMode) {
                                        toggleWsSelection()
                                    } else {
                                        viewModel.selectWorkspace(ws)
                                        viewModel.selectTab(IdeTab.CHAT)
                                        scope.launch { drawerState.close() }
                                    }
                                },
                                onLongPressWorkspace = toggleWsSelection,
                                onSetDefaultWorkspace = { viewModel.setDefaultWorkspace(ws) },
                                onNewChatInWorkspace = {
                                    viewModel.startNewSession(ws)
                                    viewModel.selectTab(IdeTab.CHAT)
                                    scope.launch { drawerState.close() }
                                },
                                onRenameWorkspace = { renameProjectTarget = ws },
                                onDeleteWorkspace = { deleteProjectTarget = ws },
                                onOpenConversation = { conv ->
                                    if (inDrawerSelectionMode) {
                                        toggleConvSelection(conv)
                                    } else {
                                        viewModel.resumeConversation(conv)
                                        scope.launch { drawerState.close() }
                                    }
                                },
                                onLongPressConversation = toggleConvSelection,
                                onTogglePinConversation = { viewModel.togglePinConversation(it.id) },
                                onToggleStarConversation = { viewModel.toggleStarConversation(it.id) },
                                onToggleArchiveConversation = { viewModel.toggleArchiveConversation(it.id) },
                                onRenameConversation = { renameConvTarget = it },
                                onDeleteConversation = { deleteConvTarget = it },
                            )
                        }

                        if (unassignedConvs.isNotEmpty()) {
                            item(key = "other_convs_header") {
                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.outlineVariant,
                                    modifier = Modifier.padding(vertical = 4.dp),
                                )
                                Text(
                                    uiText("Diğer Sohbetler ({0})", unassignedConvs.size),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 4.dp),
                                )
                            }
                            items(unassignedConvs.take(20), key = { "uconv_${it.id}" }) { conv ->
                                val isCurrent = conv.id == state.activeSessionId
                                val isSelected = conv.id in selectedDrawerConversations
                                val toggleConvSelection = {
                                    selectedDrawerConversations = if (isSelected) {
                                        selectedDrawerConversations - conv.id
                                    } else {
                                        selectedDrawerConversations + conv.id
                                    }
                                }
                                DrawerConversationRow(
                                    conv = conv,
                                    isCurrent = isCurrent,
                                    isSelected = isSelected,
                                    selectionMode = inDrawerSelectionMode,
                                    onOpen = {
                                        if (inDrawerSelectionMode) {
                                            toggleConvSelection()
                                        } else {
                                            viewModel.resumeConversation(conv)
                                            scope.launch { drawerState.close() }
                                        }
                                    },
                                    onLongPress = toggleConvSelection,
                                    onTogglePin = { viewModel.togglePinConversation(conv.id) },
                                    onToggleStar = { viewModel.toggleStarConversation(conv.id) },
                                    onToggleArchive = { viewModel.toggleArchiveConversation(conv.id) },
                                    onRename = { renameConvTarget = conv },
                                    onDelete = { deleteConvTarget = conv },
                                )
                            }
                        }
                    }

                    com.modelstudio.mobile.ui.auth.AuthorCredit()
                    // Bottom Account & Dual 5h + Weekly Quota Quick Footer
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                scope.launch { drawerState.close() }
                                viewModel.selectTab(IdeTab.QUOTA)
                            }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            val connectedCount = remember(studioRevision, state.authenticated, studio.data.profiles) {
                                ActiveProvider.entries.count { it != ActiveProvider.TEAM && viewModel.isProviderReady(it) }
                            }
                            Text(
                                text = uiText("Sağlayıcılar & Ajanlar"),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = if (connectedCount > 0) uiText("{0} sağlayıcı bağlı • Yönet", connectedCount) else uiText("Codex, Claude, Antigravity ve OpenCode ile sohbet edin."),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (active5hPct != null || activeWkPct != null || activeEffectivePct != null) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            ) {
                                val badgeText = when {
                                    active5hPct != null && activeWkPct != null -> uiText("5s %{0} • Haftalık %{1}", active5hPct, activeWkPct)
                                    active5hPct != null -> uiText("5s: %{0}", active5hPct)
                                    activeWkPct != null -> uiText("Haftalık %{0}", activeWkPct)
                                    else -> "%$activeEffectivePct"
                                }
                                Text(
                                    text = badgeText,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = quotaColor(activeEffectivePct ?: active5hPct ?: activeWkPct ?: 100),
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }
                }
            }
        },
    ) {
        StudioFrame(state.copy(conversations = (teamChats + state.conversations).distinctBy { it.id }), viewModel::selectTab, { viewModel.startNewSession() },
            { viewModel.resumeConversation(it) }, { scope.launch { drawerState.open() } }, imeVisible) { libraryVisible ->
            Scaffold(
                contentWindowInsets = WindowInsets.navigationBars.only(WindowInsetsSides.Bottom),
                containerColor = MaterialTheme.colorScheme.background,
                topBar = {
                    TopAppBar(
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                        navigationIcon = {
                            if (!libraryVisible) IconButton(onClick = { scope.launch { drawerState.open() } }, modifier = Modifier.testTag("drawer-menu")) {
                                Icon(Icons.Default.Menu, uiText("Menü"))
                            }
                        },
                        title = {
                            if (state.activeTab == IdeTab.CHAT) {
                                Row(Modifier.clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow).clickable { showModelQuickSheet = true }.heightIn(min = 48.dp).padding(horizontal = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(activeProviderPillLabel, Modifier.weight(1f, fill = false),
                                        style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Icon(Icons.Default.KeyboardArrowDown, uiText("Sağlayıcı ve Model Değiştir"), Modifier.size(18.dp))
                                }
                            } else {
                                val label = if (state.activeTab == IdeTab.WORKSPACE)
                                    state.activeWorkspace.substringAfterLast('/').ifBlank { state.activeTab.label }
                                else state.activeTab.label
                                Text(label, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        },
                        actions = {
                            if (desktopPair != null) TextButton(onClick = viewModel.desktop::stop) { Text(uiText("PC • Durdur")) }
                            if (state.activeTab == IdeTab.CHAT) {
                                TextButton(onClick = {
                                    if (state.showBtwSheet) viewModel.closeBtwSheet() else viewModel.openBtwSheet()
                                }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                                    Text(if (state.btwSending) "/btw…" else "/btw")
                                }
                                if (state.showTokenUsage && (state.sessionTotalTokens > 0 || reading.count > 0)) {
                                    Box {
                                        var visible by remember { mutableStateOf(false) }
                                        TextButton(onClick = { visible = true }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                                            Icon(IdeIcons.DataUsage, uiText("Token Kullanımını Göster"), Modifier.size(16.dp))
                                            Text((if (reading.estimated) " ≈" else " ") + formatCompactTokens(reading.count),
                                                style = MaterialTheme.typography.labelMedium)
                                        }
                                        DropdownMenu(expanded = visible, onDismissRequest = { visible = false }) {
                                            DropdownMenuItem(text = { Text(uiText("Bağlam kullanımı")) },
                                                onClick = { visible = false; showContext = true })
                                            if (state.sessionTotalTokens > 0) Text(uiText("Harcanan: {0} token", state.sessionTotalTokens), Modifier.padding(16.dp))
                                            Text(uiText("Bağlam: {0}", reading.value + if (reading.limit > 0) " / ${reading.limit}" else " token"), Modifier.padding(16.dp))
                                            if (reading.estimated) Text(uiText("Metin bağlamı tahminidir. Sağlayıcı kesin kullanım bildirmedi."),
                                                Modifier.widthIn(max = 260.dp).padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall)
                                            DropdownMenuItem(text = { Text(uiText("Token göstergesini gizle")) },
                                                onClick = { viewModel.setShowTokenUsage(false); visible = false })
                                        }
                                    }
                                }
                                IconButton(onClick = { viewModel.startNewSession() }) {
                                    Icon(Icons.Default.Edit, uiText("Yeni Sohbet"))
                                }
                                Box {
                                    var chatMenuOpen by remember { mutableStateOf(false) }
                                    IconButton(onClick = { chatMenuOpen = true }) {
                                        Icon(IdeIcons.MoreVert, uiText("Menü"))
                                    }
                                    DropdownMenu(expanded = chatMenuOpen, onDismissRequest = { chatMenuOpen = false }) {
                                        DropdownMenuItem(text = { Text(uiText("Bölünmüş Önizleme")) },
                                            leadingIcon = { Icon(IdeIcons.Splitscreen, null) },
                                            trailingIcon = { if (state.splitPreviewInChat) Icon(Icons.Default.Check, null) },
                                            onClick = { chatMenuOpen = false; viewModel.toggleSplitPreviewInChat() })
                                        DropdownMenuItem(text = { Text(uiText("Ajan Ofisi")) },
                                            leadingIcon = { Icon(IdeIcons.Hub, null) },
                                            onClick = {
                                                chatMenuOpen = false
                                                if (state.isOfficeSwarmRunning && !state.showInlineOffice) viewModel.toggleInlineOffice()
                                                else viewModel.openAgentOffice()
                                            })
                                    }
                                }
                            } else if (state.activeTab == IdeTab.QUOTA) {
                                IconButton(onClick = { viewModel.openAgentOffice() }) {
                                    Icon(IdeIcons.Hub, uiText("Ajan Ofisi"))
                                }
                                IconButton(enabled = !state.isRefreshingProviderModels, onClick = {
                                    viewModel.refreshProviderModels(forceProbe = true)
                                    viewModel.refreshAllProviderQuotas()
                                }) { Icon(Icons.Default.Refresh, uiText("Yenile")) }
                            }
                        },
                    )
                },
            ) { innerPadding ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .consumeWindowInsets(innerPadding)
                        .imePadding(),
                ) {
                    // Sleek Open Project Tabs Strip (concurrent multi-project switching with live pulsing busy dot)
                    if (state.openWorkspaces.size > 1 && (state.activeTab == IdeTab.CHAT || state.activeTab == IdeTab.WORKSPACE)) {
                        OpenProjectTabsStrip(
                            openWorkspaces = state.openWorkspaces,
                            allWorkspaces = state.projects.workspaces,
                            activeWorkspace = state.activeWorkspace,
                            busyWorkspaces = state.busyWorkspaces,
                            homeDir = state.projects.homeDir,
                            onSelectWorkspace = { viewModel.selectWorkspace(it) },
                            onOpenWorkspaceTab = { viewModel.openWorkspaceInNewTab(it) },
                            onCloseWorkspaceTab = { viewModel.closeOpenWorkspaceTab(it) },
                            onGoToProjects = {
                                viewModel.selectTab(IdeTab.WORKSPACE)
                                viewModel.setWorkspaceSubTab(0)
                            },
                        )
                    }

                    LaunchedEffect(state.statusBanner, state.errorMessage) {
                        if (state.errorMessage == null && !state.statusBanner.isNullOrBlank()) {
                            kotlinx.coroutines.delay(3500)
                            viewModel.dismissBanner()
                        }
                    }
                    val bannerText = state.errorMessage ?: state.statusBanner
                    if (!bannerText.isNullOrBlank()) {
                        val error = state.errorMessage != null
                        Surface(Modifier.align(Alignment.CenterHorizontally).widthIn(max = 720.dp).padding(horizontal = 12.dp),
                            shape = RoundedCornerShape(14.dp),
                            color = if (error) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainerHigh) {
                            Row(Modifier.padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(bannerText, style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.weight(1f, fill = false).heightIn(max = 96.dp).verticalScroll(rememberScrollState()))
                                IconButton(onClick = { viewModel.dismissBanner() }) {
                                    Icon(Icons.Default.Close, uiText("Kapat"), Modifier.size(16.dp))
                                }
                            }
                        }
                    }

                    Box(modifier = Modifier.weight(1f).fillMaxWidth().studioEntrance(state.activeTab)) {
                        when (state.activeTab) {
                            IdeTab.CHAT -> {
                                val mainChat: @Composable () -> Unit = {
                                    ChatScreen(
                                    onDraftChange = { viewModel.editDraft(state.activeWorkspace, state.activeSessionId, it) },
                                    onSubmitDraft = { viewModel.sendPrompt(it, true) },
                                    onClearDraft = { viewModel.clearDraft() },
                                    onOpenDraft = { viewModel.openDraft(it) },
                                        routePreview = { viewModel.previewRoute(it, state) },
                                        state = if (state.draftReady) state else state.copy(pendingImages = emptyList(), pendingFiles = emptyList()),
                                        onSendPrompt = { viewModel.sendPrompt(it) },
                                        onLoadEarlier = viewModel::loadEarlierMessages,
                                        onCancelTurn = { viewModel.cancelActiveTurn() },
                                        onSendQueuedNow = { viewModel.sendQueuedPromptNow(it) },
                                        onCancelQueued = { viewModel.cancelQueuedPrompt(it) },
                                        onExecuteSlashCommand = { cmd, args -> viewModel.executeSlashCommand(cmd, args) },
                                        onAttachImages = { viewModel.attachImageUris(it) },
                                        onRemovePendingImage = { viewModel.removePendingImage(it) },
                                        attachmentLimit = viewModel.attachmentLimit(),
                                        onAttachFiles = { viewModel.attachFileUris(it) },
                                        onRemovePendingFile = { viewModel.removePendingFile(it) },
                                        onRespondPermission = { opt, cancel -> viewModel.respondToPermission(opt, cancel) },
                                        agentActivityLabel = state.currentActivityLabel,
                                        turnStartedAtMs = state.turnStartedAtMs,
                                        lastAgentActivityMs = state.lastAgentActivityMs,
                                        acpAlive = state.acpAlive,
                                        onRestartEngine = { viewModel.refreshChatEngine(true) },
                                        onStopEngine = { if (state.activeProvider == ActiveProvider.AGY) viewModel.stopEngineOnly() else viewModel.cancelActiveTurn() },
                                        onSoftReconnectEngine = { viewModel.refreshChatEngine(false) },
                                        windowLabel = uiText("Bağlam: {0}", reading.value + " / 512k"),
                                        onWindowDetails = { showContext = true },
                                        onOpenPreviewUrl = { viewModel.openPreviewWithUrl(it) },
                                        officeDesks = state.liveOfficeDesks,
                                        officeBoardMessages = state.officeBoardMessages,
                                        showInlineOffice = state.showInlineOffice && state.isOfficeSwarmRunning,
                                        onToggleInlineOffice = { viewModel.toggleInlineOffice() },
                                        onExpandOffice = { viewModel.openAgentOffice() },
                                        onClearWorkflowBadge = { viewModel.clearActiveWorkflowBadge() },
                                        onOpenArtifacts = { viewModel.openArtifactSheet() },
                                        onOpenMediaOrFile = { viewModel.openMediaOrFile(it) },
                                        onOpenExternalFile = { viewModel.openExternalFile(it) },
                                        onShareFile = { viewModel.shareLocalFile(it) },
                                        onSaveImageToDownloads = { bytes, path, name -> viewModel.saveImageToDownloads(bytes, path, name) },
                                        activeProviderReady = activeProviderReady,
                                        onOpenProviderSetup = {
                                            viewModel.setAgentsSubTab(0)
                                            viewModel.selectTab(IdeTab.QUOTA)
                                        },
                                        pendingProposals = if (studio.teamActive) emptyList() else studio.edits,
                                        undoFiles = if (showUndo) undoFiles else emptyList(),
                                        onUndoTeam = { undoRequest = undoFiles },
                                        onReviewProposal = { reviewProposal = it },
                                        onOpenBatchProposals = { showBatchProposalsDialog = true },
                                    )
                                }
                                val chatPane: @Composable () -> Unit = {
                                    if (!state.showBtwSheet || state.btwOwner != state.sideKey()) mainChat()
                                    else BoxWithConstraints(Modifier.fillMaxSize()) {
                                        val panel: @Composable () -> Unit = {
                                            Surface(Modifier.fillMaxSize(), tonalElevation = 3.dp) {
                                                BtwSideQuestionSheet(
                                                    messages = state.btwMessages,
                                                    onLinkClick = {
                                                        viewModel.closeBtwSheet()
                                                        viewModel.openMediaOrFile(it)
                                                    },
                                                    sending = state.btwSending,
                                                    lastAnswer = state.lastBtwAnswer,
                                                    activeWorkspace = state.activeWorkspace,
                                                    contextMessageCount = state.messages.size,
                                                    onSendQuestion = { viewModel.sendBtwQuestion(it) },
                                                    onClear = { viewModel.clearBtwMessages() },
                                                    onSendToMainChat = { viewModel.promoteBtwToMainChat(it) },
                                                    onClose = { viewModel.closeBtwSheet() },
                                                )
                                            }
                                        }
                                        if (maxWidth >= 680.dp) Row(Modifier.fillMaxSize()) {
                                            Box(Modifier.weight(1f)) { mainChat() }
                                            Box(Modifier.fillMaxWidth(.43f).widthIn(max = 460.dp)) { panel() }
                                        } else Column(Modifier.fillMaxSize()) {
                                            Box(Modifier.weight(1f)) { mainChat() }
                                            Box(Modifier.fillMaxHeight(.44f)) { panel() }
                                        }
                                    }
                                }
                                if (!state.splitPreviewInChat || state.showBtwSheet) {
                                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                                        Box(Modifier.widthIn(max = if (state.showBtwSheet) 1500.dp else 816.dp).fillMaxSize()) { chatPane() }
                                    }
                                } else {
                                    val ratio = state.previewSplitRatio.coerceIn(0.3f, 0.7f)
                                    val previewPane: @Composable () -> Unit = {
                                        WebPreviewPanel(
                                            url = state.previewUrl,
                                            activeWorkspace = state.activeWorkspace,
                                            detectedPorts = state.detectedLocalPorts,
                                            isScanningPorts = state.isScanningPorts,
                                            consoleLogs = state.previewConsoleLogs,
                                            onUrlChange = { viewModel.setPreviewUrl(it) },
                                            onScanPorts = { viewModel.scanLocalhostPorts() },
                                            onConsoleLog = { lvl, msg, src -> viewModel.appendPreviewConsoleLog(lvl, msg, src) },
                                            onClearConsoleLogs = { viewModel.clearPreviewConsoleLogs() },
                                            onSendErrorToAgent = { viewModel.sendPreviewErrorsToAgent(it) },
                                            onOpenExternal = viewModel::openExternalTarget,
                                            onRegisterBrowserBridge = { viewModel.registerBrowserBridge(it) },
                                            onUnregisterBrowserBridge = { viewModel.unregisterBrowserBridge(it) },
                                            isSplitMode = true,
                                            onToggleSplitMode = { viewModel.toggleSplitPreviewInChat() },
                                            onCycleSplitRatio = { viewModel.cyclePreviewSplitRatio() },
                                        )
                                    }
                                    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                                        if (com.modelstudio.mobile.ui.theme.horizontalPreview(maxWidth.value)) {
                                            Row(modifier = Modifier.fillMaxSize()) {
                                                Box(modifier = Modifier.weight(1f - ratio).fillMaxHeight()) {
                                                    chatPane()
                                                }
                                                VerticalDivider()
                                                Box(modifier = Modifier.weight(ratio).fillMaxHeight()) {
                                                    previewPane()
                                                }
                                            }
                                        } else {
                                            Column(modifier = Modifier.fillMaxSize()) {
                                                Box(modifier = Modifier.weight(ratio).fillMaxWidth().heightIn(min = 200.dp)) {
                                                    previewPane()
                                                }
                                                HorizontalDivider()
                                                Box(modifier = Modifier.weight(1f - ratio).fillMaxWidth()) {
                                                    chatPane()
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            IdeTab.WORKSPACE -> WorkspaceScreen(
                                state = state,
                                activeAgentLabel = activeProviderPillLabel,
                                onSelectSubTab = { viewModel.setWorkspaceSubTab(it) },
                                onSelectWorkspace = { viewModel.selectWorkspace(it) },
                                onSetDefaultWorkspace = { viewModel.setDefaultWorkspace(it) },
                                onNewChatInWorkspace = { ws ->
                                    viewModel.startNewSession(ws)
                                    viewModel.selectTab(IdeTab.CHAT)
                                },
                                onCreateProjectWithTemplate = { name, tpl -> viewModel.createNewProjectFolder(name, tpl) },
                                onCloneGitRepo = { url, folder -> viewModel.cloneGitRepo(url, folder) },
                                onRenameProject = { oldPath, newName -> viewModel.renameProjectFolder(oldPath, newName) },
                                onDeleteProject = { path -> viewModel.deleteProjectFolder(path) },
                                onDeleteProjects = { paths -> viewModel.deleteProjectFolders(paths) },
                                onOpenDir = { viewModel.loadWorkspaceTree(it) },
                                onOpenFile = { viewModel.openMediaOrFile(it) },
                                onOpenFileAtLine = { path, line ->
                                    viewModel.openFilePreview(path, jumpLine = line)
                                    viewModel.setWorkspaceSubTab(1)
                                },
                                onCloseFile = { viewModel.closeFilePreview() },
                                onCloseEditorTab = { viewModel.closeEditorTab(it) },
                                onCloseOtherEditorTabs = { viewModel.closeOtherEditorTabs(it) },
                                onEditorFontSizeChange = { viewModel.setEditorFontSize(it) },
                                onConsumeEditorJumpLine = { viewModel.consumeEditorJumpLine() },
                                onOpenProjectSearch = { viewModel.openCodeSearchSheet("") },
                                onCreateFile = { dir, name -> viewModel.createNewFile(dir, name) },
                                onCreateFolder = { dir, name -> viewModel.createNewFolder(dir, name) },
                                termux = viewModel.termuxManager,
                                drafts = viewModel.editorDrafts,
                                proposals = teamRoom.proposals.associateBy { studio.proposalPath(it.path) },
                                onSaveFile = viewModel::saveFileContent,
                                onDeleteFileOrFolder = { path -> viewModel.deleteFileOrFolder(path) },
                                onRefreshDiff = { viewModel.refreshLocalState() },
                                onGitAction = { action, path, msg -> viewModel.runGitAction(action, msg, path) },
                                onCreateGitCheckpoint = { viewModel.createGitCheckpoint("manual") },
                                onRestoreGitCheckpoint = { viewModel.restoreLastGitCheckpoint() },
                                onRefreshGitMetadata = { viewModel.refreshGitMetadata() },
                                onInitGitRepo = { viewModel.initGitRepo() },
                                onRunGitCommand = { viewModel.runGitCliCommand(it) },
                                onMentionFileInChat = { filePath ->
                                    viewModel.selectTab(IdeTab.CHAT)
                                    viewModel.sendPrompt(uiText("Bu dosyayı incele ve düzenlememe yardımcı ol: @{0}", filePath))
                                },
                                onPreviewUrlChange = { viewModel.setPreviewUrl(it) },
                                onScanPorts = { viewModel.scanLocalhostPorts() },
                                onPreviewConsoleLog = { lvl, msg, src -> viewModel.appendPreviewConsoleLog(lvl, msg, src) },
                                onClearPreviewConsoleLogs = { viewModel.clearPreviewConsoleLogs() },
                                onSendPreviewErrorToAgent = { viewModel.sendPreviewErrorsToAgent(it) },
                                onOpenExternalUrl = viewModel::openExternalTarget,
                                onRegisterBrowserBridge = { viewModel.registerBrowserBridge(it) },
                                onUnregisterBrowserBridge = { viewModel.unregisterBrowserBridge(it) },
                                onTogglePreviewSplit = { viewModel.setPreviewSplitEnabled(!state.previewSplitEnabled) },
                                onCyclePreviewSplitRatio = { viewModel.cyclePreviewSplitRatio() },
                                onSendPrompt = { viewModel.sendPrompt(it) },
                                onCancelTurn = { viewModel.cancelActiveTurn() },
                                onOpenFullChat = { viewModel.selectTab(IdeTab.CHAT) },
                                onExpandOffice = { viewModel.openAgentOffice() },
                            )
                            IdeTab.QUOTA -> UnifiedAgentsHubScreen(
                                viewModel = viewModel,
                                state = state,
                            )
                            IdeTab.SETTINGS -> SettingsRoute(viewModel, state)
                        }
                    }
                }
            }
        }
    }

    // Full-screen Animated Agent Office Overlay
    AnimatedVisibility(
        visible = state.showAgentOffice,
        enter = fadeIn(),
        exit = fadeOut(),
    ) {
        BackHandler(enabled = state.showAgentOffice) {
            viewModel.closeAgentOffice()
        }
        Surface(
            color = MaterialTheme.colorScheme.background,
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding(),
        ) {
            AgentOfficeScreen(
                history = state.turnHistory,
                desks = state.officeDesks,
                boardMessages = state.officeBoardMessages,
                activeWorkspace = state.activeWorkspace,
                onRunDemo = { viewModel.runOfficeDemo() },
                onResetIdle = { viewModel.resetOfficeToIdle() },
                onClose = { viewModel.closeAgentOffice() },
            )
        }
    }

    // Unified Provider & Model Quick Control Sheet (Codex / Claude / Antigravity / Team)
    if (showModelQuickSheet) {
        ModalBottomSheet(sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            onDismissRequest = { showModelQuickSheet = false }) {
            ModelPicker(
                viewModel = viewModel,
                state = state,
                onClose = { showModelQuickSheet = false },
            )
        }
    }

    // Optional Google OAuth Login Overlay (ONLY opened when user explicitly chooses Google Sign-In)
    if (state.showGoogleLoginDialog) {
        BackHandler { viewModel.closeGoogleLoginDialog() }
        Surface(
            color = MaterialTheme.colorScheme.background,
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding(),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = { viewModel.closeGoogleLoginDialog() }) {
                        Icon(Icons.Default.Close, contentDescription = uiText("Kapat"), modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(uiText("Model Studio'ya Dön"))
                    }
                }
                Box(modifier = Modifier.weight(1f)) {
                    LoginConnectScreen(
                        state = state,
                        nativeArm = studio.nativeArm,
                        onStartGoogleLogin = { viewModel.startGoogleSignIn() },
                        onCancelGoogleLogin = { viewModel.cancelGoogleSignIn() },
                        onOpenAuthUrl = { viewModel.privilegeEngine.openGoogleAuthInBrowser(it) },
                        onRestartEngine = viewModel::softReconnectEngine,
                        installed = remember(studioRevision, state.engineReady) { viewModel.runtime.isBinaryReady() },
                        onInstall = viewModel::installOrRepairAgy,
                        installStatus = studio.busy,
                        installError = studio.error,
                        onRecheckRoot = { viewModel.recheckPrivileges() },
                        onCheckAdb = viewModel::checkPcAdb,
                        onRequestShizuku = { viewModel.requestShizukuPermission() },
                        onOpenShizuku = { viewModel.privilegeEngine.openShizukuApp() },
                        onOpenAllFiles = { viewModel.privilegeEngine.openAllFilesSettings() },
                    )
                }
            }
        }
    }

    // Interactive CLI Terminal Overlay (Codex / Claude login & direct CLI)
    if (studio.console != null) {
        UnifiedCliTerminalOverlay(studio) { viewModel.privilegeEngine.openGoogleAuthInBrowser(it) }
    }

    // Team Delegation Approval Dialog
    studio.permission?.let { (agent, task) ->
        AlertDialog(
            onDismissRequest = { studio.respond(false) },
            title = { Text(uiText("{0} alt görevi alsın mı?", agent.title)) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(task)
                    Text(
                        uiText("İlgili görev özeti ve seçili dosyalar bu sağlayıcıya gönderilecek."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (studio.data.profile(agent).api) {
                        Text(uiText("Ücretli API kullanılacak"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.tertiary)
                    }
                }
            },
            confirmButton = { Button(onClick = { studio.respond(true) }) { Text(uiText("İzin Ver")) } },
            dismissButton = { TextButton(onClick = { studio.respond(false) }) { Text(uiText("Reddet")) } },
        )
    }

    reviewProposal?.let { edit ->
        UnifiedProposalEditorDialog(s = studio, edit = edit, onClose = { reviewProposal = null })
    }

    if (showBatchProposalsDialog && studio.edits.isNotEmpty()) {
        com.modelstudio.mobile.ui.studio.TeamMergeDialog(studio) { showBatchProposalsDialog = false }
    }

    LaunchedEffect(state.activeSessionId, state.activeWorkspace, state.btwOwner) {
        if (state.btwOwner.isNotEmpty() && state.btwOwner != state.sideKey()) viewModel.detachSide()
    }
    if (showContext) ContextPanel(state, reading, studio.data.room()?.board.orEmpty().sumOf { it.report.length.toLong() }) {
        showContext = false
    }
    if (state.showSchedule) SchedulePanel(viewModel, state)

    if (state.showArtifactSheet) {
        ModalBottomSheet(onDismissRequest = { viewModel.closeArtifactSheet() }) {
            ArtifactViewerSheet(
                artifacts = state.artifacts,
                workspacePath = state.activeWorkspace,
                onLinkClick = {
                    viewModel.closeArtifactSheet()
                    viewModel.openMediaOrFile(it)
                },
                onApprovePlan = {
                    viewModel.closeArtifactSheet()
                    viewModel.sendPrompt(uiText("Planı onaylıyorum, uygulamaya geçebilirsin."))
                },
                onAskAboutArtifact = { art ->
                    viewModel.closeArtifactSheet()
                    viewModel.sendPrompt(uiText("Bu artifact dosyasını incele ve yorumla: {0}", art.path))
                },
                onClose = { viewModel.closeArtifactSheet() },
            )
        }
    }

    if (state.showCodeSearchSheet) {
        KeyboardAwareBottomDialog(onDismissRequest = { viewModel.closeCodeSearchSheet() }) {
            CodeSearchSheet(
                query = state.codeSearchQuery,
                results = state.codeSearchResults,
                searching = state.isSearchingCode,
                onSearch = { viewModel.runCodeSearch(it) },
                onOpenFile = { path ->
                    viewModel.closeCodeSearchSheet()
                    viewModel.openMediaOrFile(path)
                },
                onAskAgent = { q ->
                    viewModel.closeCodeSearchSheet()
                    viewModel.sendPrompt(uiText("Çalışma alanında şunu ara ve analiz et: {0}", q))
                },
                onClose = { viewModel.closeCodeSearchSheet() },
            )
        }
    }

    if (state.showTasksSheet) {
        ModalBottomSheet(onDismissRequest = { viewModel.closeTasksSheet() }) {
            TasksMonitorSheet(
                state = state,
                onCancelTurn = { viewModel.cancelActiveTurn() },
                onCancelQueued = { viewModel.cancelQueuedPrompt(it) },
                onOpenOffice = {
                    viewModel.closeTasksSheet()
                    viewModel.openAgentOffice()
                },
                onClose = { viewModel.closeTasksSheet() },
            )
        }
    }

    if (state.showRewindSheet) {
        ModalBottomSheet(onDismissRequest = { viewModel.closeRewindSheet() }) {
            RewindConversationSheet(
                messages = state.messages,
                onRewindTo = { viewModel.rewindToMessage(it) },
                onClose = { viewModel.closeRewindSheet() },
            )
        }
    }

    if (state.showAddDirSheet) {
        KeyboardAwareBottomDialog(onDismissRequest = { viewModel.closeAddDirSheet() }) {
            AddDirSheet(
                activeWorkspace = state.activeWorkspace,
                attachedDirs = state.attachedExtraDirs,
                availableWorkspaces = state.projects.workspaces,
                onAddDir = { viewModel.addExtraWorkspaceDir(it) },
                onRemoveDir = { viewModel.removeExtraWorkspaceDir(it) },
                onClose = { viewModel.closeAddDirSheet() },
            )
        }
    }

    if (state.showCustomizationsSheet) {
        ModalBottomSheet(onDismissRequest = { viewModel.closeCustomizationsSheet() }) {
            CustomizationsInspectorSheet(
                initialTab = state.customizationsSheetTab,
                docs = state.customizationDocs,
                onRunSlashPrompt = { cmd ->
                    viewModel.closeCustomizationsSheet()
                    viewModel.sendPrompt(cmd)
                },
                onReloadSkills = {
                    viewModel.refreshLocalState(force = true)
                    viewModel.openCustomizationsSheet(state.customizationsSheetTab)
                },
                onClose = { viewModel.closeCustomizationsSheet() },
            )
        }
    }

    if (state.showChangelogSheet) {
        ModalBottomSheet(onDismissRequest = { viewModel.closeChangelogSheet() }) {
            ChangelogSheet(
                onClose = { viewModel.closeChangelogSheet() },
            )
        }
    }

    renameProjectTarget?.let { oldPath ->
        var value by remember(oldPath) { mutableStateOf(oldPath.substringAfterLast('/')) }
        AlertDialog(
            onDismissRequest = { renameProjectTarget = null },
            title = { Text(uiText("Projeyi Yeniden Adlandır")) },
            text = {
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    label = { Text(uiText("Yeni klasör adı")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        renameProjectTarget = null
                        viewModel.renameProjectFolder(oldPath, value)
                    },
                    enabled = value.isNotBlank(),
                ) { Text(uiText("Kaydet")) }
            },
            dismissButton = { TextButton(onClick = { renameProjectTarget = null }) { Text(uiText("İptal")) } },
        )
    }

    deleteProjectTarget?.let { targetPath ->
        AlertDialog(
            onDismissRequest = { deleteProjectTarget = null },
            title = { Text(uiText("Projeyi Sil")) },
            text = { Text(uiText("\"{0}\" klasörü ve içindeki tüm dosyalar kalıcı olarak silinecek.", targetPath.substringAfterLast('/'))) },
            confirmButton = {
                Button(
                    onClick = {
                        deleteProjectTarget = null
                        viewModel.deleteProjectFolder(targetPath)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) { Text(uiText("Sil")) }
            },
            dismissButton = { TextButton(onClick = { deleteProjectTarget = null }) { Text(uiText("İptal")) } },
        )
    }

    renameConvTarget?.let { conv ->
        var value by remember(conv.id) { mutableStateOf(conv.title) }
        AlertDialog(
            onDismissRequest = { renameConvTarget = null },
            title = { Text(uiText("Sohbeti Yeniden Adlandır")) },
            text = {
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    label = { Text(uiText("Sohbet başlığı")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        renameConvTarget = null
                        viewModel.renameConversation(conv.id, value)
                    },
                    enabled = value.isNotBlank(),
                ) { Text(uiText("Kaydet")) }
            },
            dismissButton = { TextButton(onClick = { renameConvTarget = null }) { Text(uiText("İptal")) } },
        )
    }

    if (state.pendingChatDeletion != null) {
        AlertDialog(
            onDismissRequest = { viewModel.resolveChatDeletion(false) },
            title = { Text(uiText("Bu sohbet silinsin mi?")) },
            text = { Text(uiText("Sohbet cihazdan silinir ve uzak kopyanın silinmesi istenir. Bu işlem geri alınamaz.")) },
            confirmButton = {
                TextButton(onClick = { viewModel.resolveChatDeletion(true) }) {
                    Text(uiText("Sil"), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { viewModel.resolveChatDeletion(false) }) { Text(uiText("İptal")) } },
        )
    }

    deleteConvTarget?.let { conv ->
        AlertDialog(
            onDismissRequest = { deleteConvTarget = null },
            title = { Text(uiText("Sohbeti Sil")) },
            text = { Text(uiText("\"{0}\" sohbeti kalıcı olarak silinecek.", conv.title.ifBlank { conv.id })) },
            confirmButton = {
                Button(
                    onClick = {
                        deleteConvTarget = null
                        viewModel.deleteConversation(conv.id)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) { Text(uiText("Sil")) }
            },
            dismissButton = { TextButton(onClick = { deleteConvTarget = null }) { Text(uiText("İptal")) } },
        )
    }

    if (showBulkDeleteDrawerDialog && inDrawerSelectionMode) {
        val wsTargets = selectedDrawerWorkspaces.toList()
        val convTargets = selectedDrawerConversations.toList()
        val summary = buildList {
            if (wsTargets.isNotEmpty()) add(uiText("{0} proje", wsTargets.size))
            if (convTargets.isNotEmpty()) add(uiText("{0} sohbet", convTargets.size))
        }.joinToString(uiText(" ve "))
        AlertDialog(
            onDismissRequest = { showBulkDeleteDrawerDialog = false },
            title = { Text(uiText("Seçilenleri Sil")) },
            text = { Text(uiText("{0} kalıcı olarak silinecek.", summary)) },
            confirmButton = {
                Button(
                    onClick = {
                        showBulkDeleteDrawerDialog = false
                        selectedDrawerWorkspaces = emptySet()
                        selectedDrawerConversations = emptySet()
                        if (convTargets.isNotEmpty()) viewModel.deleteConversations(convTargets)
                        if (wsTargets.isNotEmpty()) viewModel.deleteProjectFolders(wsTargets)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) { Text(uiText("Hepsini Sil")) }
            },
            dismissButton = { TextButton(onClick = { showBulkDeleteDrawerDialog = false }) { Text(uiText("İptal")) } },
        )
    }
}

    // Drawer cards, conversation rows, and open project tabs live in WorkspaceDrawer.kt
