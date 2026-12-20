package com.antigravity.mobile.ui.home

import com.antigravity.mobile.uiText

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
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import com.antigravity.mobile.R
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.antigravity.mobile.data.ActiveProvider
import com.antigravity.mobile.data.AgentDeskStatus
import com.antigravity.mobile.data.BridgeClient
import com.antigravity.mobile.data.ConversationItem
import com.antigravity.mobile.data.ModelQuotaItem
import com.antigravity.mobile.runtime.CloudCodeQuotaClient
import com.antigravity.mobile.studio.Edit
import com.antigravity.mobile.studio.UnifiedAgentsHubScreen
import com.antigravity.mobile.studio.UnifiedCliTerminalOverlay
import com.antigravity.mobile.studio.UnifiedProposalEditorDialog
import com.antigravity.mobile.studio.UnifiedProviderQuickSheet
import com.antigravity.mobile.ui.auth.LoginConnectScreen
import com.antigravity.mobile.ui.chat.AddDirSheet
import com.antigravity.mobile.ui.chat.ArtifactViewerSheet
import com.antigravity.mobile.ui.chat.BtwSideQuestionSheet
import com.antigravity.mobile.ui.chat.ChangelogSheet
import com.antigravity.mobile.ui.chat.ChatScreen
import com.antigravity.mobile.ui.chat.CodeSearchSheet
import com.antigravity.mobile.ui.chat.CustomizationsInspectorSheet
import com.antigravity.mobile.ui.chat.KeyboardAwareBottomDialog
import com.antigravity.mobile.ui.chat.RewindConversationSheet
import com.antigravity.mobile.ui.chat.TasksMonitorSheet
import com.antigravity.mobile.ui.device.DeviceBuildScreen
import com.antigravity.mobile.ui.office.AgentOfficeScreen
import com.antigravity.mobile.ui.quota.GroupedModelCard
import com.antigravity.mobile.ui.quota.QuotaGroupCard
import com.antigravity.mobile.ui.quota.QuotaModelsScreen
import com.antigravity.mobile.ui.settings.ConfigScreen
import com.antigravity.mobile.ui.theme.IdeIcons
import com.antigravity.mobile.ui.theme.IdeSemanticColors
import com.antigravity.mobile.ui.workspace.WebPreviewPanel
import com.antigravity.mobile.ui.workspace.WorkspaceScreen
import com.antigravity.mobile.viewmodel.IdeTab
import com.antigravity.mobile.viewmodel.IdeUiState
import com.antigravity.mobile.viewmodel.IdeViewModel
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AntigravityIdeApp(viewModel: IdeViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val imeVisible = WindowInsets.ime.getBottom(density) > 0
    val isPreviewActive = (state.activeTab == IdeTab.CHAT && state.splitPreviewInChat) ||
        (state.activeTab == IdeTab.WORKSPACE && state.workspaceSubTab == 3)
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
    LaunchedEffect(state.activeWorkspace, studio.idle) {
        reviewProposal = null
        showBatchProposalsDialog = false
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

    LaunchedEffect(state.openDrawerTrigger) {
        if (state.openDrawerTrigger > 0) {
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

    val drafts = remember { mutableMapOf<Pair<String, String?>, androidx.compose.runtime.MutableState<String>>() }
    val draftKey = state.activeWorkspace to state.activeSessionId
    val draft = remember(draftKey) { drafts.getOrPut(draftKey) { mutableStateOf("") } }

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
                com.antigravity.mobile.studio.Agent.CODEX -> ActiveProvider.CODEX
                com.antigravity.mobile.studio.Agent.CLAUDE -> ActiveProvider.CLAUDE
                com.antigravity.mobile.studio.Agent.AGY -> ActiveProvider.AGY
                com.antigravity.mobile.studio.Agent.OPENCODE -> ActiveProvider.OPENCODE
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
                conv.summary.contains(drawerSearchQuery, ignoreCase = true)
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
    val workspaceConvMap = convsByWorkspace.first
    val unassignedConvs = convsByWorkspace.second

    val defaultAgentLabel = remember(state.defaultModelId, state.quota.models, state.defaultAgentMode) {
        val m = state.quota.models.firstOrNull { it.id == state.defaultModelId }?.label
            ?: state.selectedModelLabel
        "$m • ${state.defaultAgentMode}"
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = drawerState.isOpen || !isPreviewActive,
        drawerContent = {
            ModalDrawerSheet(
                modifier = Modifier.width(316.dp),
                drawerContainerColor = MaterialTheme.colorScheme.surface,
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    LazyColumn(
                        modifier = Modifier.weight(1f).padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        // Drawer Header + Default Agent Quick Launch
                        item(key = "drawer_header") {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Image(
                                        painter = painterResource(R.drawable.model_studio_logo),
                                        contentDescription = "Model Studio",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(28.dp)
                                            .clip(RoundedCornerShape(8.dp)),
                                    )
                                    Text("Model Studio", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                                }
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                ) {
                                    Text(
                                        text = state.privilege.mode.name,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.tertiary,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    )
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                            Icon(Icons.Default.Star, contentDescription = null, tint = IdeSemanticColors.QuotaMid, modifier = Modifier.size(14.dp))
                                            Text(uiText("Aktif Sağlayıcı"), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                        }
                                        Text(
                                            text = activeProviderPillLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.widthIn(max = 155.dp),
                                        )
                                    }
                                    Button(
                                        onClick = {
                                            scope.launch { drawerState.close() }
                                            viewModel.startNewSession(state.activeWorkspace)
                                            viewModel.selectTab(IdeTab.CHAT)
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(uiText("Bu Alanda Yeni Sohbet"))
                                    }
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

                    com.antigravity.mobile.ui.auth.AuthorCredit()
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
                            val connectedCount = listOf(ActiveProvider.CODEX, ActiveProvider.CLAUDE, ActiveProvider.AGY, ActiveProvider.OPENCODE)
                                .count { viewModel.isProviderReady(it) }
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
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                CenterAlignedTopAppBar(
                    colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                    ),
                    navigationIcon = {
                        IconButton(onClick = { scope.launch { drawerState.open() } }) {
                            Icon(Icons.Default.Menu, contentDescription = uiText("Menü"))
                        }
                    },
                    title = {
                        if (state.activeTab == IdeTab.CHAT) {
                            Surface(
                                onClick = { showModelQuickSheet = true },
                                shape = RoundedCornerShape(20.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(7.dp)
                                            .clip(CircleShape)
                                            .background(
                                                when {
                                                    activeEffectivePct != null -> quotaColor(activeEffectivePct)
                                                    activeProviderReady -> IdeSemanticColors.QuotaHigh
                                                    else -> IdeSemanticColors.QuotaMid
                                                }
                                            ),
                                    )
                                    Text(
                                        text = activeProviderPillLabel,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false).widthIn(max = 340.dp),
                                    )
                                    val topBadge = when {
                                        active5hPct != null && activeWkPct != null -> uiText("5s %{0} • Haftalık %{1}", active5hPct, activeWkPct)
                                        active5hPct != null -> uiText("5s %{0}", active5hPct)
                                        activeWkPct != null -> uiText("Haftalık %{0}", activeWkPct)
                                        activeEffectivePct != null -> "%$activeEffectivePct"
                                        else -> ""
                                    }
                                    if (topBadge.isNotBlank()) {
                                        Text(
                                            text = topBadge,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = quotaColor(activeEffectivePct ?: active5hPct ?: activeWkPct ?: 100),
                                        )
                                    }
                                    Icon(
                                        Icons.Default.KeyboardArrowDown,
                                        contentDescription = uiText("Sağlayıcı ve Model Değiştir"),
                                        modifier = Modifier.size(16.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        } else {
                            Text(
                                text = when (state.activeTab) {
                                    IdeTab.WORKSPACE -> state.activeWorkspace.substringAfterLast('/').ifBlank { uiText("Projeler") }
                                    IdeTab.QUOTA -> uiText("Ajanlar & Bağlantılar")
                                    IdeTab.SETTINGS -> uiText("Ayarlar")
                                    IdeTab.CHAT -> "Model Studio"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    },
                    actions = {
                        // 1-tap WakeLock quick toggle
                        IconButton(
                            onClick = { viewModel.setWakeLockEnabled(!state.wakeLockEnabled) },
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(
                                IdeIcons.LockClock,
                                contentDescription = if (state.wakeLockEnabled) uiText("WakeLock Açık (Kapat)") else uiText("WakeLock Kapalı (Aç)"),
                                tint = if (state.wakeLockEnabled || state.wakeLockHeld) {
                                    IdeSemanticColors.QuotaHigh
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                                },
                                modifier = Modifier.size(20.dp),
                            )
                        }

                        // 1-tap Ajan Ofisi (Live Auto-Tracked Coordinator & Subagents) toggle/expand button
                        val activeOfficeDesks = state.liveOfficeDesks.count { !it.isCoordinator }
                        IconButton(
                            onClick = {
                                if (state.activeTab == IdeTab.CHAT && state.isOfficeSwarmRunning && !state.showInlineOffice) {
                                    viewModel.toggleInlineOffice()
                                } else {
                                    viewModel.openAgentOffice()
                                }
                            },
                            modifier = Modifier.size(36.dp),
                        ) {
                            BadgedBox(
                                badge = {
                                    if (activeOfficeDesks > 0) {
                                        Badge(containerColor = IdeSemanticColors.QuotaHigh) {
                                            if (activeOfficeDesks > 0) {
                                                Text(activeOfficeDesks.toString())
                                            }
                                        }
                                    }
                                },
                            ) {
                                Icon(
                                    IdeIcons.Pets,
                                    contentDescription = uiText("Ajan Ofisi"),
                                    tint = if (state.isOfficeSwarmRunning) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }

                        when (state.activeTab) {
                            IdeTab.CHAT -> {
                                IconButton(
                                    onClick = { viewModel.toggleSplitPreviewInChat() },
                                    modifier = Modifier.size(36.dp),
                                ) {
                                    Icon(
                                        IdeIcons.Splitscreen,
                                        contentDescription = uiText("Bölünmüş Önizleme"),
                                        tint = if (state.splitPreviewInChat) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                                IconButton(
                                    onClick = { viewModel.startNewSession() },
                                    modifier = Modifier.size(36.dp),
                                ) {
                                    Icon(Icons.Default.Edit, contentDescription = uiText("Yeni Sohbet"), modifier = Modifier.size(20.dp))
                                }
                            }
                            IdeTab.QUOTA -> {
                                IconButton(
                                    onClick = {
                                        viewModel.refreshProviderModels(forceProbe = true)
                                        viewModel.refreshAllProviderQuotas()
                                    },
                                    modifier = Modifier.size(36.dp),
                                ) {
                                    Icon(Icons.Default.Refresh, contentDescription = uiText("Yenile"), modifier = Modifier.size(20.dp))
                                }
                            }
                            else -> {}
                        }
                    },
                )
            },
            bottomBar = {
                if (!imeVisible) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        tonalElevation = 0.dp,
                    ) {
                        IdeTab.entries.forEach { tab ->
                            val icon = when (tab) {
                                IdeTab.CHAT -> IdeIcons.Chat
                                IdeTab.WORKSPACE -> IdeIcons.Code
                                IdeTab.QUOTA -> IdeIcons.DataUsage
                                IdeTab.SETTINGS -> IdeIcons.Tune
                            }
                            NavigationBarItem(
                                selected = state.activeTab == tab,
                                onClick = { viewModel.selectTab(tab) },
                                icon = { Icon(icon, contentDescription = tab.label) },
                                label = { Text(tab.label, maxLines = 1) },
                            )
                        }
                    }
                }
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
                if (state.openWorkspaces.isNotEmpty() && (state.activeTab == IdeTab.CHAT || state.activeTab == IdeTab.WORKSPACE)) {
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

                // Guided Background Execution Permission Banner (for non-root or missing battery/notification permissions)
                if ((!state.privilege.batteryUnrestricted || !state.privilege.notificationsGranted) && !state.backgroundBannerDismissed) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                IdeIcons.Security,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(16.dp),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = uiText("Arka plan izinleri eksik — ajan uzun görevlerde durdurulabilir."),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                )
                                Row(
                                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    if (state.privilege.rootGranted || state.privilege.shizukuGranted) {
                                        TextButton(
                                            onClick = { viewModel.autoGrantAllPermissionsNow() },
                                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                            modifier = Modifier.height(26.dp),
                                        ) {
                                            Text(uiText("Otomatik Ver"), style = MaterialTheme.typography.labelSmall)
                                        }
                                    } else {
                                        if (!state.privilege.batteryUnrestricted) {
                                            TextButton(
                                                onClick = { viewModel.privilegeEngine.openBatteryOptimizationSettings() },
                                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                                modifier = Modifier.height(26.dp),
                                            ) {
                                                Text(uiText("Pil İzni Ver"), style = MaterialTheme.typography.labelSmall)
                                            }
                                        }
                                        if (!state.privilege.notificationsGranted) {
                                            TextButton(
                                                onClick = { viewModel.privilegeEngine.openNotificationSettings() },
                                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                                modifier = Modifier.height(26.dp),
                                            ) {
                                                Text(uiText("Bildirim İzni"), style = MaterialTheme.typography.labelSmall)
                                            }
                                        }
                                    }
                                }
                            }
                            IconButton(
                                onClick = { viewModel.dismissBackgroundBanner() },
                                modifier = Modifier.size(26.dp),
                            ) {
                                Icon(Icons.Default.Close, contentDescription = uiText("Gizle"), modifier = Modifier.size(15.dp))
                            }
                        }
                    }
                }

                val bannerText = state.errorMessage ?: state.statusBanner
                if (!bannerText.isNullOrBlank()) {
                    val isErr = state.errorMessage != null
                    Surface(
                        color = if (isErr) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                bannerText,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isErr) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(onClick = { viewModel.dismissBanner() }, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Default.Close, contentDescription = uiText("Kapat"), modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    when (state.activeTab) {
                        IdeTab.CHAT -> {
                            val chatPane: @Composable () -> Unit = {
                                ChatScreen(
                                    draft = draft,
                                    state = state,
                                    onSendPrompt = { viewModel.sendPrompt(it) },
                                    onCancelTurn = { viewModel.cancelActiveTurn() },
                                    onSendQueuedNow = { viewModel.sendQueuedPromptNow(it) },
                                    onCancelQueued = { viewModel.cancelQueuedPrompt(it) },
                                    onExecuteSlashCommand = { cmd, args -> viewModel.executeSlashCommand(cmd, args) },
                                    onAttachImages = { viewModel.attachImageUris(it) },
                                    onRemovePendingImage = { viewModel.removePendingImage(it) },
                                    attachmentLimit = viewModel.attachmentLimit(),
                                    onAttachFiles = { viewModel.attachFileUris(it) },
                                    onRemovePendingFile = { viewModel.removePendingFile(it) },
                                    onToggleShowTokenUsage = { viewModel.setShowTokenUsage(it) },
                                    onRespondPermission = { opt, cancel -> viewModel.respondToPermission(opt, cancel) },
                                    agentActivityLabel = state.currentActivityLabel,
                                    turnStartedAtMs = state.turnStartedAtMs,
                                    lastAgentActivityMs = state.lastAgentActivityMs,
                                    acpAlive = state.acpAlive,
                                    onRestartEngine = { viewModel.restartEngineAndResume() },
                                    onStopEngine = { viewModel.stopEngineOnly() },
                                    onSoftReconnectEngine = { viewModel.softReconnectEngine() },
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
                                    onSelectProvider = { viewModel.setActiveProvider(it) },
                                    onCheckAdb = viewModel::checkPcAdb,
                                    onOpenProviderSetup = {
                                        viewModel.setAgentsSubTab(0)
                                        viewModel.selectTab(IdeTab.QUOTA)
                                    },
                                    pendingProposals = studio.edits,
                                    onReviewProposal = { reviewProposal = it },
                                    onOpenBatchProposals = { showBatchProposalsDialog = true },
                                )
                            }
                            if (!state.splitPreviewInChat) {
                                chatPane()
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
                                    if (maxWidth >= 600.dp) {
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
                            onCloseFile = { viewModel.closeFilePreview() },
                            onCreateFile = { dir, name -> viewModel.createNewFile(dir, name) },
                            onCreateFolder = { dir, name -> viewModel.createNewFolder(dir, name) },
                            onSaveFile = { path, content -> viewModel.saveFileContent(path, content) },
                            onDeleteFileOrFolder = { path -> viewModel.deleteFileOrFolder(path) },
                            onRefreshDiff = { viewModel.refreshLocalState() },
                            onGitAction = { action, _, msg -> viewModel.runGitAction(action, msg) },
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
                        IdeTab.SETTINGS -> Column(modifier = Modifier.fillMaxSize()) {
                            TabRow(selectedTabIndex = state.settingsSubTab, containerColor = MaterialTheme.colorScheme.background) {
                                Tab(selected = state.settingsSubTab == 0, onClick = { viewModel.setSettingsSubTab(0) }, text = { Text(uiText("Genel & /config")) })
                                Tab(selected = state.settingsSubTab == 1, onClick = { viewModel.setSettingsSubTab(1) }, text = { Text(uiText("Termux, PRoot & Cihaz")) })
                            }
                            if (state.settingsSubTab == 0) {
                                ConfigScreen(
                                    state = state,
                                    onUpdateConfig = { viewModel.applySettings(it) },
                                    workModePanel = { com.antigravity.mobile.studio.WorkModePanel(viewModel,state) },
                                    onToggleMcp = { name, enabled -> viewModel.setMcpServerEnabled(name, enabled) },
                                    onSaveMcp = { viewModel.saveMcpServer(it) },
                                    onDeleteMcp = { viewModel.deleteMcpServer(it) },
                                    onImportMcpJson = { viewModel.importMcpConfigJson(it) },
                                    onToggleShowTokenUsage = { viewModel.setShowTokenUsage(it) },
                                    onSetDefaultAgentNow = { viewModel.setDefaultAgent() },
                                    onToggleWakeLock = { viewModel.setWakeLockEnabled(it) },
                                    onToggleRemoteControl = { viewModel.setRemoteControlEnabled(it) },
                                    onUpdateRemoteControlPort = { viewModel.setRemoteControlPort(it) },
                                    onRotateRemoteControlPin = { viewModel.rotateRemoteControlPin() },
                                    onSetRemoteControlMode = { viewModel.setRemoteControlMode(it) },
                                    onSetRemoteTunnelProvider = { viewModel.setRemoteTunnelProvider(it) },
                                    onOpenUrl = { viewModel.privilegeEngine.openGoogleAuthInBrowser(it) },
                                    onStartOfficialRemote = { viewModel.startOfficialRemoteControl() },
                                    onStopOfficialRemote = { viewModel.stopOfficialRemoteControl() },
                                    onRefreshOfficialRemote = { viewModel.refreshOfficialRemoteControl() },
                                    onUpdateOrchestratorPolicy = { en, p, cm, mw, uv, ap ->
                                        viewModel.updateOrchestratorPolicy(en, p, cm, mw, uv, ap)
                                    },
                                    onLogout = { viewModel.logoutGoogle() },
                                    onLogin = { viewModel.openGoogleLoginDialog() },
                                )
                            } else if (!studio.nativeArm) {
                                Text(
                                    uiText("Yerel Termux / PRoot Ubuntu terminali için ARM64 Android cihaz gerekli."),
                                    modifier = Modifier.padding(20.dp),
                                )
                            } else {
                                DeviceBuildScreen(
                                    state = state,
                                    pcAdbCommand = viewModel.privilegeEngine.buildPcAdbGrantCommand(),
                                    onRecheckPrivileges = { viewModel.recheckPrivileges() },
                                    onAutoGrantPermissions = { viewModel.autoGrantAllPermissionsNow() },
                                    onRequestShizuku = { viewModel.requestShizukuPermission() },
                                    onOpenShizuku = { viewModel.privilegeEngine.openShizukuApp() },
                                    onOpenAllFiles = { viewModel.privilegeEngine.openAllFilesSettings() },
                                    onOpenBatterySettings = { viewModel.privilegeEngine.openBatteryOptimizationSettings() },
                                    onOpenAppDetailsSettings = { viewModel.privilegeEngine.openAppDetailsSettings() },
                                    onOpenNotificationSettings = { viewModel.privilegeEngine.openNotificationSettings() },
                                    onOpenDeveloperOptions = { viewModel.privilegeEngine.openDeveloperOptions() },
                                    onCaptureScreen = { viewModel.captureScreenNow() },
                                    onDumpUiTree = { viewModel.dumpScreenUiTreeNow() },
                                    onRunShellCommand = { viewModel.runPrivilegedCommand(it) },
                                    onRunTermuxCommand = { viewModel.runTermuxCommand(it) },
                                    onInstallTermuxPackage = { viewModel.installTermuxPackage(it) },
                                    onRunTermuxSelfTest = { viewModel.runTermuxSelfTest() },
                                    onRepairTermux = { viewModel.repairTermuxEnvironment() },
                                    onInstallUbuntu = { viewModel.installUbuntuDistro() },
                                    onRemoveUbuntu = { viewModel.removeUbuntuDistro() },
                                    onTestUbuntu = { viewModel.testUbuntuDistro() },
                                    onRunUbuntuCommand = { viewModel.runUbuntuCommand(it) },
                                    onSelectShellRuntime = { viewModel.setActiveShellRuntime(it) },
                                    onToggleWakeLock = { viewModel.setWakeLockEnabled(it) },
                                    onAddTerminalTab = { viewModel.addTerminalTab(it) },
                                    onSelectTerminalTab = { viewModel.selectTerminalTab(it) },
                                    onCloseTerminalTab = { viewModel.closeTerminalTab(it) },
                                    onRunTerminalTabCommand = { tabId, cmd -> viewModel.runTerminalTabCommand(tabId, cmd) },
                                    onClearTerminalTabLogs = { viewModel.clearTerminalTabLogs(it) },
                                    onClearLogs = { viewModel.clearDeviceLogs() },
                                )
                            }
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
        ModalBottomSheet(onDismissRequest = { showModelQuickSheet = false }) {
            UnifiedProviderQuickSheet(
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
                        onRestartEngine = { viewModel.bootstrapStandalone(silentWhenNotAuthed = false) },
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
        UnifiedCliTerminalOverlay(studio)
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
        com.antigravity.mobile.studio.TeamMergeDialog(studio) { showBatchProposalsDialog = false }
    }

    if (state.showBtwSheet) {
        KeyboardAwareBottomDialog(onDismissRequest = { viewModel.closeBtwSheet() }) {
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun WorkspaceContextDrawerCard(
    workspacePath: String,
    homeDir: String,
    isActive: Boolean,
    isDefault: Boolean,
    isProtected: Boolean,
    isSelected: Boolean,
    selectionMode: Boolean,
    selectedConversationIds: Set<String>,
    activeSessionId: String?,
    conversations: List<ConversationItem>,
    onSelectWorkspace: () -> Unit,
    onLongPressWorkspace: () -> Unit,
    onSetDefaultWorkspace: () -> Unit,
    onNewChatInWorkspace: () -> Unit,
    onRenameWorkspace: () -> Unit,
    onDeleteWorkspace: () -> Unit,
    onOpenConversation: (ConversationItem) -> Unit,
    onLongPressConversation: (ConversationItem) -> Unit,
    onTogglePinConversation: (ConversationItem) -> Unit,
    onToggleStarConversation: (ConversationItem) -> Unit,
    onToggleArchiveConversation: (ConversationItem) -> Unit,
    onRenameConversation: (ConversationItem) -> Unit,
    onDeleteConversation: (ConversationItem) -> Unit,
) {
    val projectName = remember(workspacePath, homeDir) {
        when (workspacePath) {
            homeDir -> uiText("Ana Klasör (Home)")
            "$homeDir/projects" -> uiText("Yerel Projeler")
            else -> workspacePath.substringAfterLast('/').ifBlank { workspacePath }
        }
    }
    val displayPath = remember(workspacePath, homeDir) {
        if (homeDir.isNotBlank() && workspacePath.startsWith(homeDir)) {
            "~" + workspacePath.removePrefix(homeDir)
        } else {
            workspacePath
        }
    }
    var showWsMenu by remember { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(14.dp),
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
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .combinedClickable(
                        onClick = onSelectWorkspace,
                        onLongClick = if (!isProtected) onLongPressWorkspace else null,
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (selectionMode && !isProtected) {
                    Checkbox(
                        checked = isSelected,
                        onCheckedChange = { onLongPressWorkspace() },
                        modifier = Modifier.size(20.dp),
                    )
                }
                Icon(
                    if (isActive) IdeIcons.FolderOpen else IdeIcons.Folder,
                    contentDescription = null,
                    tint = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(
                            text = projectName,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (isDefault) {
                            Text(
                                text = uiText("Varsayılan"),
                                style = MaterialTheme.typography.labelSmall,
                                color = IdeSemanticColors.QuotaMid,
                            )
                        }
                    }
                    Text(
                        text = displayPath,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(
                    onClick = onNewChatInWorkspace,
                    modifier = Modifier.size(28.dp),
                ) {
                    Icon(
                        Icons.Default.Add,
                        contentDescription = uiText("Bu alanda yeni bağlam"),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                }
                Box {
                    IconButton(
                        onClick = { showWsMenu = true },
                        modifier = Modifier.size(28.dp),
                    ) {
                        Icon(
                            IdeIcons.MoreVert,
                            contentDescription = uiText("Proje işlemleri"),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    DropdownMenu(expanded = showWsMenu, onDismissRequest = { showWsMenu = false }) {
                        DropdownMenuItem(
                            text = { Text(uiText("Varsayılan Yap")) },
                            onClick = {
                                showWsMenu = false
                                onSetDefaultWorkspace()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(uiText("Yeni Sohbet")) },
                            onClick = {
                                showWsMenu = false
                                onNewChatInWorkspace()
                            },
                        )
                        if (!isProtected) {
                            DropdownMenuItem(
                                text = { Text(uiText("Yeniden Adlandır")) },
                                onClick = {
                                    showWsMenu = false
                                    onRenameWorkspace()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(uiText("Sil"), color = MaterialTheme.colorScheme.error) },
                                onClick = {
                                    showWsMenu = false
                                    onDeleteWorkspace()
                                },
                            )
                        }
                    }
                }
            }

            // Conversations belonging to this specific workspace
            if (conversations.isNotEmpty()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    conversations.take(6).forEach { conv ->
                        DrawerConversationRow(
                            conv = conv,
                            isCurrent = conv.id == activeSessionId,
                            isSelected = conv.id in selectedConversationIds,
                            selectionMode = selectionMode,
                            onOpen = { onOpenConversation(conv) },
                            onLongPress = { onLongPressConversation(conv) },
                            onTogglePin = { onTogglePinConversation(conv) },
                            onToggleStar = { onToggleStarConversation(conv) },
                            onToggleArchive = { onToggleArchiveConversation(conv) },
                            onRename = { onRenameConversation(conv) },
                            onDelete = { onDeleteConversation(conv) },
                        )
                    }
                }
            } else if (isActive) {
                Text(
                    text = uiText("Bu çalışma alanı için aktif bağlam hazır"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                    modifier = Modifier.padding(start = 26.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DrawerConversationRow(
    conv: ConversationItem,
    isCurrent: Boolean,
    isSelected: Boolean = false,
    selectionMode: Boolean = false,
    onOpen: () -> Unit,
    onLongPress: () -> Unit = {},
    onTogglePin: () -> Unit,
    onToggleStar: () -> Unit,
    onToggleArchive: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    var showMenu by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(
                when {
                    isSelected -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f)
                    isCurrent -> MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                    else -> androidx.compose.ui.graphics.Color.Transparent
                }
            )
            .combinedClickable(
                onClick = onOpen,
                onLongClick = onLongPress,
            )
            .padding(start = 8.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (selectionMode) {
            Checkbox(
                checked = isSelected,
                onCheckedChange = { onLongPress() },
                modifier = Modifier.size(18.dp),
            )
        }
        Icon(
            if (conv.pinned) IdeIcons.PushPin else IdeIcons.Chat,
            contentDescription = null,
            tint = when {
                isCurrent -> MaterialTheme.colorScheme.primary
                conv.pinned -> IdeSemanticColors.QuotaMid
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.size(13.dp),
        )
        Text(
            text = conv.title.ifBlank { conv.id },
            style = MaterialTheme.typography.bodySmall,
            fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (conv.starred) {
            Icon(
                Icons.Default.Star,
                contentDescription = null,
                tint = IdeSemanticColors.QuotaMid,
                modifier = Modifier.size(12.dp),
            )
        }
        Box {
            IconButton(
                onClick = { showMenu = true },
                modifier = Modifier.size(24.dp),
            ) {
                Icon(
                    IdeIcons.MoreVert,
                    contentDescription = uiText("Sohbet işlemleri"),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                    modifier = Modifier.size(14.dp),
                )
            }
            DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                DropdownMenuItem(
                    text = { Text(if (conv.pinned) uiText("Sabitlemeyi Kaldır") else uiText("Sabitle")) },
                    onClick = {
                        showMenu = false
                        onTogglePin()
                    },
                )
                DropdownMenuItem(
                    text = { Text(if (conv.starred) uiText("Yıldızı Kaldır") else uiText("Yıldızla")) },
                    onClick = {
                        showMenu = false
                        onToggleStar()
                    },
                )
                DropdownMenuItem(
                    text = { Text(uiText("Yeniden Adlandır")) },
                    onClick = {
                        showMenu = false
                        onRename()
                    },
                )
                DropdownMenuItem(
                    text = { Text(if (conv.archived) uiText("Arşivden Çıkar") else uiText("Arşivle")) },
                    onClick = {
                        showMenu = false
                        onToggleArchive()
                    },
                )
                DropdownMenuItem(
                    text = { Text(uiText("Sil"), color = MaterialTheme.colorScheme.error) },
                    onClick = {
                        showMenu = false
                        onDelete()
                    },
                )
            }
        }
    }
}

@Composable
private fun QuickModelAndQuotaSheet(
    state: IdeUiState,
    onSelectModel: (ModelQuotaItem) -> Unit,
    onSetDefaultModel: (ModelQuotaItem) -> Unit,
    onSelectMode: (String) -> Unit,
    onRefreshQuota: () -> Unit,
    onOpenFullQuota: () -> Unit,
) {
    val groupedModels = remember(state.quota.models) {
        CloudCodeQuotaClient.groupModelsByFamily(state.quota.models)
    }
    var expandedBase by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 580.dp)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(uiText("Model, Seviye & Kullanım"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Row {
                    IconButton(onClick = onRefreshQuota) {
                        Icon(Icons.Default.Refresh, contentDescription = uiText("Yenile"))
                    }
                    TextButton(onClick = onOpenFullQuota) {
                        Text(uiText("Tüm Limitler"))
                    }
                }
            }
        }

        // Agent Mode quick switch
        item {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                com.antigravity.mobile.runtime.workModes.getValue(com.antigravity.mobile.data.ActiveProvider.AGY).forEach { (id, label) ->
                    FilterChip(
                        enabled = state.activeModes.supports(id),
                        selected = state.selectedMode == id,
                        onClick = { onSelectMode(id) },
                        label = { Text(label) },
                    )
                }
            }
        }

        // Compact 5h & Weekly Quota overview right inside the sheet
        items(state.quota.groups, key = { it.displayName }) { grp ->
            QuotaGroupCard(grp)
        }

        item {
            Text(
                uiText("Model & Seviye Seç (dokununca Low/Medium/High açılır)"),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        items(groupedModels, key = { "qfam_${it.baseName}" }) { fam ->
            val selectedVariant = fam.variants.firstOrNull {
                it.model.id == state.selectedModelId || it.model.label == state.selectedModelLabel
            }
            GroupedModelCard(
                familyGroup = fam,
                selectedModelId = state.selectedModelId,
                selectedModelLabel = state.selectedModelLabel,
                defaultModelId = state.defaultModelId,
                expanded = expandedBase == fam.baseName || selectedVariant != null,
                onHeaderClick = {
                    if (fam.variants.size <= 1) {
                        onSelectModel(fam.primaryModel)
                    } else {
                        expandedBase = if (expandedBase == fam.baseName) null else fam.baseName
                        if (selectedVariant == null) {
                            onSelectModel(fam.primaryModel)
                        }
                    }
                },
                onSelectVariant = onSelectModel,
                onSetDefault = onSetDefaultModel,
            )
        }

        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun OpenProjectTabsStrip(
    openWorkspaces: List<String>,
    allWorkspaces: List<String>,
    activeWorkspace: String,
    busyWorkspaces: Set<String>,
    homeDir: String,
    onSelectWorkspace: (String) -> Unit,
    onOpenWorkspaceTab: (String) -> Unit,
    onCloseWorkspaceTab: (String) -> Unit,
    onGoToProjects: () -> Unit,
) {
    var showAddMenu by remember { mutableStateOf(false) }
    val pulseTransition = rememberInfiniteTransition(label = "ws_busy_pulse")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(700),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "ws_busy_dot_alpha",
    )

    fun workspaceLabel(path: String): String = when (path) {
        homeDir -> "Home"
        "$homeDir/projects" -> uiText("Projeler")
        else -> path.substringAfterLast('/').ifBlank { path }
    }

    val unpinnedWorkspaces = remember(allWorkspaces, openWorkspaces) {
        val openSet = openWorkspaces.toSet()
        allWorkspaces.filterNot { it in openSet }
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 10.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            openWorkspaces.forEach { ws ->
                val isSelected = ws == activeWorkspace
                val isBusy = ws in busyWorkspaces
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainer
                    },
                    border = BorderStroke(
                        width = if (isSelected) 1.dp else 0.75.dp,
                        color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                    ),
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onSelectWorkspace(ws) },
                ) {
                    Row(
                        modifier = Modifier.padding(start = 8.dp, end = if (openWorkspaces.size > 1) 4.dp else 8.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        if (isBusy) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .alpha(pulseAlpha)
                                    .clip(CircleShape)
                                    .background(IdeSemanticColors.QuotaHigh),
                            )
                        } else {
                            Icon(
                                if (isSelected) IdeIcons.FolderOpen else IdeIcons.Folder,
                                contentDescription = null,
                                tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(13.dp),
                            )
                        }
                        Text(
                            text = workspaceLabel(ws),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 128.dp),
                        )
                        if (openWorkspaces.size > 1) {
                            IconButton(
                                onClick = { onCloseWorkspaceTab(ws) },
                                modifier = Modifier.size(18.dp),
                            ) {
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = uiText("Sekmeyi Kapat"),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(12.dp),
                                )
                            }
                        }
                    }
                }
            }

            Box {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { showAddMenu = true },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Icon(
                            Icons.Default.Add,
                            contentDescription = uiText("Proje Sekmesi Ekle"),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp),
                        )
                        if (openWorkspaces.size == 1) {
                            Text(
                                text = uiText("Proje"),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
                DropdownMenu(
                    expanded = showAddMenu,
                    onDismissRequest = { showAddMenu = false },
                ) {
                    if (unpinnedWorkspaces.isNotEmpty()) {
                        unpinnedWorkspaces.take(10).forEach { ws ->
                            DropdownMenuItem(
                                text = { Text(workspaceLabel(ws), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                leadingIcon = { Icon(IdeIcons.Folder, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                onClick = {
                                    showAddMenu = false
                                    onOpenWorkspaceTab(ws)
                                },
                            )
                        }
                        HorizontalDivider()
                    }
                    DropdownMenuItem(
                        text = { Text(uiText("Tüm Projeleri Yönet...")) },
                        leadingIcon = { Icon(IdeIcons.CreateNewFolder, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        onClick = {
                            showAddMenu = false
                            onGoToProjects()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun quotaColor(pct: Int) = when {
    pct >= 50 -> IdeSemanticColors.QuotaHigh
    pct >= 20 -> IdeSemanticColors.QuotaMid
    else -> IdeSemanticColors.QuotaLow
}
