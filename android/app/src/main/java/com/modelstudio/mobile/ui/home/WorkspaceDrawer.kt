package com.modelstudio.mobile.ui.home

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.modelstudio.mobile.data.ConversationItem
import com.modelstudio.mobile.ui.theme.IdeIcons
import com.modelstudio.mobile.ui.theme.IdeSemanticColors
import com.modelstudio.mobile.uiText

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun WorkspaceContextDrawerCard(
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
        modifier = Modifier
            .fillMaxWidth()
            .testTag("drawer-ws-$projectName"),
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .semantics(mergeDescendants = true) {
                        selected = isSelected || isActive
                        role = Role.Button
                        contentDescription = projectName
                        if (isDefault) stateDescription = uiText("Varsayılan")
                    }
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
                    modifier = Modifier.size(36.dp),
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
                        modifier = Modifier.size(36.dp),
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
internal fun DrawerConversationRow(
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
                    else -> Color.Transparent
                }
            )
            .heightIn(min = 48.dp)
            .semantics(mergeDescendants = true) {
                selected = if (selectionMode) isSelected else isCurrent
                role = Role.Button
                if (conv.pinned) stateDescription = uiText("Sabitlenmiş")
            }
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
            contentDescription = if (conv.pinned) uiText("Sabitlenmiş") else null,
            tint = when {
                isCurrent -> MaterialTheme.colorScheme.primary
                conv.pinned -> IdeSemanticColors.QuotaMid
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.size(13.dp),
        )
        if (conv.providerId.isNotBlank()) {
            Text(com.modelstudio.mobile.data.ActiveProvider.fromId(conv.providerId)?.title ?: conv.providerId,
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, maxLines = 1)
        }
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
                contentDescription = uiText("Yıldızlı"),
                tint = IdeSemanticColors.QuotaMid,
                modifier = Modifier.size(12.dp),
            )
        }
        Box {
            IconButton(
                onClick = { showMenu = true },
                modifier = Modifier.size(32.dp),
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
internal fun OpenProjectTabsStrip(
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
    val pulseAlpha = if (busyWorkspaces.isEmpty()) null else {
        rememberInfiniteTransition(label = "ws_busy").animateFloat(
            initialValue = .4f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse),
            label = "busy dot",
        )
    }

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
        modifier = Modifier
            .fillMaxWidth()
            .testTag("project-tabs-strip"),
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
                val label = workspaceLabel(ws)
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
                    modifier = Modifier.clip(RoundedCornerShape(10.dp)),
                ) {
                    Row(
                        modifier = Modifier.padding(
                            start = 4.dp,
                            end = if (openWorkspaces.size > 1) 4.dp else 4.dp,
                            top = 2.dp,
                            bottom = 2.dp,
                        ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .semantics(mergeDescendants = true) {
                                    selected = isSelected
                                    role = Role.Tab
                                    contentDescription = label
                                    if (isBusy) stateDescription = uiText("Çalışıyor")
                                }
                                .testTag("project-tab-$label")
                                .clickable(role = Role.Tab) { onSelectWorkspace(ws) }
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            if (isBusy) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .alpha(pulseAlpha?.value ?: 1f)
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
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.widthIn(max = 128.dp),
                            )
                        }
                        if (openWorkspaces.size > 1) {
                            IconButton(
                                onClick = { onCloseWorkspaceTab(ws) },
                                modifier = Modifier.size(22.dp).testTag("project-tab-close-$label"),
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
                        .semantics {
                            role = Role.Button
                            contentDescription = uiText("Proje Sekmesi Ekle")
                        }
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
internal fun quotaColor(pct: Int) = when {
    pct >= 50 -> IdeSemanticColors.QuotaHigh
    pct >= 20 -> IdeSemanticColors.QuotaMid
    else -> IdeSemanticColors.QuotaLow
}
