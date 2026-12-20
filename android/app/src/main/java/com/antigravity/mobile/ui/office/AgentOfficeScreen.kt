package com.antigravity.mobile.ui.office

import com.antigravity.mobile.uiText

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antigravity.mobile.data.AgentDeskItem
import com.antigravity.mobile.data.AgentDeskStatus
import com.antigravity.mobile.data.OfficeBoardMessage
import com.antigravity.mobile.ui.theme.IdeIcons
import com.antigravity.mobile.ui.theme.IdeSemanticColors
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.PI
import kotlin.math.sin

private data class CatOfficeAnimPhases(
    val breathPhase: Float,
    val typingPhase: Float,
    val glowPhase: Float,
    val tailPhase: Float,
)

@Composable
private fun rememberCatOfficeAnimPhases(label: String): CatOfficeAnimPhases {
    val infiniteTransition = rememberInfiniteTransition(label = label)
    val breathPhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "${label}_breath",
    )
    val typingPhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 360, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "${label}_typing",
    )
    val glowPhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "${label}_glow",
    )
    val tailPhase by infiniteTransition.animateFloat(
        initialValue = -1f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "${label}_tail",
    )
    return CatOfficeAnimPhases(
        breathPhase = breathPhase,
        typingPhase = typingPhase,
        glowPhase = glowPhase,
        tailPhase = tailPhase,
    )
}

/**
 * Compact live animated cat office strip embedded directly inside ChatScreen whenever
 * subagents/swarm workers are active or toggled open. Pure read-only visualization synced
 * to the Coordinator and automatically spawned workers without leaving the chat.
 */
@Composable
fun InlineAgentOfficePanel(
    desks: List<AgentDeskItem>,
    boardMessages: List<OfficeBoardMessage>,
    onExpand: () -> Unit,
    onCollapse: () -> Unit,
) {
    val phases = rememberCatOfficeAnimPhases("inline_cat_office")
    val orderedDesks = remember(desks) {
        desks.sortedByDescending { it.isCoordinator }
    }
    val workingCount = remember(desks) { desks.count { !it.isCoordinator && it.status == AgentDeskStatus.WORKING } }
    val latestBoard = boardMessages.lastOrNull()

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = Color(0xFF14121E),
        border = BorderStroke(
            width = 1.dp,
            color = if (workingCount > 0) Color(0xFF22D3EE).copy(alpha = 0.55f) else Color(0xFF2D2A42),
        ),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Canvas(
                modifier = Modifier
                    .matchParentSize()
                    .clip(RoundedCornerShape(16.dp)),
            ) {
                drawStudioRoomBackdrop(glowPhase = phases.glowPhase)
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                // Strip Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(
                            IdeIcons.Pets,
                            contentDescription = null,
                            tint = Color(0xFFFBBF24),
                            modifier = Modifier.size(15.dp),
                        )
                        Text(
                            text = uiText("Canlı Ajan Ofisi"),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFF1F5F9),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (workingCount > 0) {
                                Color(0xFF22D3EE).copy(alpha = 0.2f)
                            } else {
                                Color(0xFF27243A)
                            },
                        ) {
                            Text(
                                text = uiText("{0} aktif alt ajan", workingCount),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (workingCount > 0) Color(0xFF22D3EE) else Color(0xFF94A3B8),
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        TextButton(
                            onClick = onExpand,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier.height(26.dp),
                        ) {
                            Icon(
                                IdeIcons.OpenInNew,
                                contentDescription = uiText("Tam Ekran Aç"),
                                tint = Color(0xFF93C5FD),
                                modifier = Modifier.size(13.dp),
                            )
                            Spacer(Modifier.width(3.dp))
                            Text(
                                text = uiText("Büyüt"),
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFF93C5FD),
                            )
                        }
                        IconButton(
                            onClick = onCollapse,
                            modifier = Modifier.size(26.dp),
                        ) {
                            Icon(
                                Icons.Default.KeyboardArrowUp,
                                contentDescription = uiText("Ofisi Gizle"),
                                tint = Color(0xFFCBD5E1),
                                modifier = Modifier.size(17.dp),
                            )
                        }
                    }
                }

                // Horizontally scrollable compact animated cat desks (Coordinator + live workers)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    orderedDesks.forEach { desk ->
                        InlineCatDeskMiniCard(
                            desk = desk,
                            phases = phases,
                            onClick = onExpand,
                        )
                    }
                }

                // Latest shared board ticker line
                if (latestBoard != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0x9912101C))
                            .clickable(onClick = onExpand)
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            IdeIcons.Chat,
                            contentDescription = null,
                            tint = Color(0xFFC4B5FD),
                            modifier = Modifier.size(12.dp),
                        )
                        Text(
                            text = "${latestBoard.sender}: ${latestBoard.text.replace("\n", " ").trim()}",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFFCBD5E1),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun InlineCatDeskMiniCard(
    desk: AgentDeskItem,
    phases: CatOfficeAnimPhases,
    onClick: () -> Unit,
) {
    val catColor = remember(desk.catColorHex) { safeCatColor(desk.catColorHex) }
    val statusColor = statusAccentColor(desk.status)
    val borderColor = when {
        desk.isCoordinator -> Color(0xFFFBBF24).copy(alpha = 0.75f)
        desk.status == AgentDeskStatus.WORKING -> Color(0xFF22D3EE).copy(alpha = 0.75f)
        desk.status == AgentDeskStatus.ERROR -> IdeSemanticColors.QuotaLow.copy(alpha = 0.75f)
        desk.status == AgentDeskStatus.COMPLETED -> IdeSemanticColors.QuotaHigh.copy(alpha = 0.65f)
        else -> Color(0xFF2E2B42)
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = Color(0xE01A1829),
        border = BorderStroke(if (desk.isCoordinator) 1.25.dp else 1.dp, borderColor),
        modifier = Modifier
            .width(if (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp >= 600) 210.dp else 150.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
    ) {
        Column(
            modifier = Modifier.padding(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(58.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF131120)),
            ) {
                drawCatDeskScene(
                    catColor = catColor,
                    status = desk.status,
                    isCoordinator = desk.isCoordinator,
                    breathPhase = phases.breathPhase,
                    typingPhase = phases.typingPhase,
                    glowPhase = phases.glowPhase,
                    tailPhase = phases.tailPhase,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (desk.isCoordinator) {
                    Icon(
                        Icons.Default.Star,
                        contentDescription = uiText("Yönetici Ajan"),
                        tint = Color(0xFFFBBF24),
                        modifier = Modifier.size(12.dp),
                    )
                }
                Text(
                    text = desk.name,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFFF1F5F9),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(statusColor),
                )
            }

            // Model chip
            ModelBadgePill(
                modelName = desk.modelName.ifBlank { if (desk.isCoordinator) uiText("Aktif Model") else uiText("Otomatik") },
                compact = true,
            )
        }
    }
}

/**
 * Full-screen live auto-tracked Agent Office view.
 * Automatically visualizes the Coordinator + any subagents/swarm workers spawned by libagy.so
 * in the active project, with read-only inspection, shared message board, and a 0-token Demo animation.
 */
@Composable
fun AgentOfficeScreen(
    desks: List<AgentDeskItem>,
    boardMessages: List<OfficeBoardMessage>,
    activeWorkspace: String,
    onRunDemo: () -> Unit,
    onResetIdle: () -> Unit,
    onClose: () -> Unit = {},
) {
    var selectedTab by remember { mutableIntStateOf(0) } // 0 = Ofis Odası, 1 = Ortak Pano
    var selectedDeskId by remember { mutableStateOf<String?>(null) }

    val coordinatorDesk = remember(desks) { desks.firstOrNull { it.isCoordinator } }
    val workerDesks = remember(desks) { desks.filterNot { it.isCoordinator } }

    val activeDesk = remember(desks, selectedDeskId) {
        desks.firstOrNull { it.id == selectedDeskId } ?: coordinatorDesk ?: desks.firstOrNull()
    }
    LaunchedEffect(desks) {
        if (selectedDeskId == null || desks.none { it.id == selectedDeskId }) {
            selectedDeskId = (coordinatorDesk ?: desks.firstOrNull())?.id
        }
    }

    val workingCount = remember(desks) { desks.count { !it.isCoordinator && it.status == AgentDeskStatus.WORKING } }
    val totalTokens = remember(desks) { desks.sumOf { it.tokenCount } }
    val anyActiveOrDone = remember(desks) { desks.any { it.status != AgentDeskStatus.IDLE } }
    val workspaceName = remember(activeWorkspace) {
        activeWorkspace.substringAfterLast('/').ifBlank { uiText("Çalışma Alanı") }
    }

    val phases = rememberCatOfficeAnimPhases("cat_office_full")

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        // Top Header Bar
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.size(34.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    IdeIcons.Pets,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = uiText("Ajan Ofisi"),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (workingCount > 0) {
                                        IdeSemanticColors.QuotaHigh.copy(alpha = 0.2f)
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHigh
                                    },
                                ) {
                                    Text(
                                        text = uiText("{0} aktif alt ajan", workingCount),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (workingCount > 0) {
                                            IdeSemanticColors.QuotaHigh
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                    )
                                }
                            }
                            Text(
                                text = uiText("{1} • {0} token • Otomatik canlı takip", formatOfficeTokens(totalTokens), workspaceName),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        FilledTonalButton(
                            onClick = onRunDemo,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            modifier = Modifier.height(32.dp),
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(3.dp))
                            Text(uiText("Demo"), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                        }
                        if (anyActiveOrDone) {
                            IconButton(
                                onClick = onResetIdle,
                                modifier = Modifier.size(32.dp),
                            ) {
                                Icon(
                                    Icons.Default.Refresh,
                                    contentDescription = uiText("Uyku Moduna Sıfırla"),
                                    modifier = Modifier.size(17.dp),
                                )
                            }
                        }
                        IconButton(
                            onClick = onClose,
                            modifier = Modifier.size(34.dp),
                        ) {
                            Icon(Icons.Default.Close, contentDescription = uiText("Kapat"), modifier = Modifier.size(18.dp))
                        }
                    }
                }

                // Sub-tabs: Ofis Odası | Ortak Pano
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        leadingIcon = {
                            Icon(IdeIcons.Pets, contentDescription = null, modifier = Modifier.size(15.dp))
                        },
                        label = { Text(uiText("Ofis Odası")) },
                        modifier = Modifier.weight(1f),
                    )
                    FilterChip(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        leadingIcon = {
                            Icon(IdeIcons.Chat, contentDescription = null, modifier = Modifier.size(15.dp))
                        },
                        label = {
                            Text(
                                text = uiText("Ortak Pano ({0})", boardMessages.size),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        if (selectedTab == 0) {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // 1. Cozy 2.5D Cat Studio Room (Prominent Coordinator + Auto-Spawned Workers)
                item(key = "cat_studio_room") {
                    OfficeStudioRoomContainer(
                        coordinatorDesk = coordinatorDesk,
                        workerDesks = workerDesks,
                        selectedDeskId = activeDesk?.id,
                        phases = phases,
                        onSelectDesk = { deskId -> selectedDeskId = deskId },
                        onRunDemo = onRunDemo,
                    )
                }

                // 2. Read-Only Selected Desk Inspector Card
                if (activeDesk != null) {
                    item(key = "inspector_${activeDesk.id}") {
                        ReadOnlyDeskInspector(desk = activeDesk)
                    }
                }

                item(key = "office_bottom_spacer") { Spacer(Modifier.height(16.dp)) }
            }
        } else {
            OfficeSharedBoardTab(
                boardMessages = boardMessages,
                desks = desks,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun OfficeStudioRoomContainer(
    coordinatorDesk: AgentDeskItem?,
    workerDesks: List<AgentDeskItem>,
    selectedDeskId: String?,
    phases: CatOfficeAnimPhases,
    onSelectDesk: (String) -> Unit,
    onRunDemo: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = Color(0xFF14121E),
        border = BorderStroke(1.dp, Color(0xFF2D2A42)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Canvas(
                modifier = Modifier
                    .matchParentSize()
                    .clip(RoundedCornerShape(22.dp)),
            ) {
                drawStudioRoomBackdrop(glowPhase = phases.glowPhase)
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Studio Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(Color(0xFFFBBF24)),
                        )
                        Text(
                            text = uiText("STÜDYO ODASI • CANLI OTOMATİK TAKİP"),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFE2D9F3),
                            letterSpacing = 0.7.sp,
                        )
                    }
                    Text(
                        text = uiText("{0} ajan", (if (coordinatorDesk != null) 1 else 0) + workerDesks.size),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF9E96B8),
                    )
                }

                // Prominent Coordinator Desk Card
                if (coordinatorDesk != null) {
                    CoordinatorDeskCard(
                        desk = coordinatorDesk,
                        selected = coordinatorDesk.id == selectedDeskId,
                        phases = phases,
                        onClick = { onSelectDesk(coordinatorDesk.id) },
                    )
                }

                // Sub-Agents / Swarm Workers Section
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = uiText("Alt Ajanlar / Swarm İşçileri ({0})", workerDesks.size),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFFD8D0EE),
                    )
                    Text(
                        text = uiText("Otomatik atanır"),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF94A3B8),
                    )
                }

                if (workerDesks.isEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0xB31A1829),
                        border = BorderStroke(1.dp, Color(0xFF2E2B42)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                IdeIcons.Pets,
                                contentDescription = null,
                                tint = Color(0xFFFBBF24).copy(alpha = 0.8f),
                                modifier = Modifier.size(26.dp),
                            )
                            Text(
                                text = uiText("Henüz aktif alt ajan yok (0 Token • Beklemede)"),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFFE2E8F0),
                            )
                            Text(
                                text = uiText("Sohbette /swarm yazdığınızda veya Yönetici Ajan alt ajan başlattığında kedi işçiler burada otomatik belirir."),
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFF94A3B8),
                            )
                            TextButton(
                                onClick = onRunDemo,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(uiText("Demo Animasyonu İzle (0 Token)"), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                } else {
                    val rows = remember(workerDesks) { workerDesks.chunked(2) }
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        rows.forEach { rowDesks ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                rowDesks.forEach { desk ->
                                    CatAgentDeskCard(
                                        desk = desk,
                                        selected = desk.id == selectedDeskId,
                                        phases = phases,
                                        onClick = { onSelectDesk(desk.id) },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                if (rowDesks.size == 1) {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CoordinatorDeskCard(
    desk: AgentDeskItem,
    selected: Boolean,
    phases: CatOfficeAnimPhases,
    onClick: () -> Unit,
) {
    val catColor = remember(desk.catColorHex) { safeCatColor(desk.catColorHex) }
    val statusAccent = statusAccentColor(desk.status)
    val borderColor = when {
        selected -> Color(0xFFFBBF24)
        desk.status == AgentDeskStatus.WORKING -> Color(0xFF22D3EE).copy(alpha = 0.85f)
        else -> Color(0xFFFBBF24).copy(alpha = 0.5f)
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = if (selected) Color(0xF2242038) else Color(0xE61D1A30),
        border = BorderStroke(if (selected) 1.8.dp else 1.25.dp, borderColor),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Coordinator Cat Scene
            Canvas(
                modifier = Modifier
                    .width(126.dp)
                    .height(106.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF131120)),
            ) {
                drawCatDeskScene(
                    catColor = catColor,
                    status = desk.status,
                    isCoordinator = true,
                    breathPhase = phases.breathPhase,
                    typingPhase = phases.typingPhase,
                    glowPhase = phases.glowPhase,
                    tailPhase = phases.tailPhase,
                )
            }

            // Coordinator Info + Model Chip + Live Activity
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = Color(0xFFFBBF24).copy(alpha = 0.2f),
                        border = BorderStroke(0.75.dp, Color(0xFFFBBF24).copy(alpha = 0.6f)),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Icon(
                                Icons.Default.Star,
                                contentDescription = null,
                                tint = Color(0xFFFBBF24),
                                modifier = Modifier.size(12.dp),
                            )
                            Text(
                                text = uiText("Yönetici Ajan"),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFFFDE68A),
                            )
                        }
                    }
                }

                Text(
                    text = desk.name.ifBlank { uiText("Yönetici") },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFFF8FAFC),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                // Active Model Chip
                ModelBadgePill(
                    modelName = desk.modelName.ifBlank { uiText("Aktif Sohbet Modeli") },
                    compact = false,
                )

                // Live Status Pill
                StatusBadgePill(
                    label = statusDisplayLabel(desk),
                    color = statusAccent,
                )

                val activityText = desk.currentTask.ifBlank { desk.latestOutput }
                    .trim()
                    .replace("\n", " ")
                if (activityText.isNotBlank()) {
                    Text(
                        text = activityText,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFFCBD5E1),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun CatAgentDeskCard(
    desk: AgentDeskItem,
    selected: Boolean,
    phases: CatOfficeAnimPhases,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val catColor = remember(desk.catColorHex) { safeCatColor(desk.catColorHex) }
    val statusAccent = statusAccentColor(desk.status)
    val borderColor = when {
        selected -> Color(0xFFFBBF24)
        desk.status == AgentDeskStatus.WORKING -> Color(0xFF22D3EE).copy(alpha = 0.75f)
        desk.status == AgentDeskStatus.ERROR -> IdeSemanticColors.QuotaLow.copy(alpha = 0.75f)
        desk.status == AgentDeskStatus.COMPLETED -> IdeSemanticColors.QuotaHigh.copy(alpha = 0.65f)
        else -> Color(0xFF2E2B42)
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (selected) Color(0xEB221F35) else Color(0xD91A1829),
        border = BorderStroke(if (selected) 1.75.dp else 1.dp, borderColor),
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
    ) {
        Column(
            modifier = Modifier.padding(9.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // Animated 2.5D Cat + Desk + Monitor Scene
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(106.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF131120)),
            ) {
                drawCatDeskScene(
                    catColor = catColor,
                    status = desk.status,
                    isCoordinator = desk.isCoordinator,
                    breathPhase = phases.breathPhase,
                    typingPhase = phases.typingPhase,
                    glowPhase = phases.glowPhase,
                    tailPhase = phases.tailPhase,
                )
            }

            // Agent Name + Role
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = desk.name,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFF1F5F9),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(catColor),
                    )
                }
                Text(
                    text = desk.role.ifBlank { uiText("Alt Ajan") },
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFF9CA3AF),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            // Worker Model Chip
            ModelBadgePill(
                modelName = desk.modelName.ifBlank { uiText("Yönetici Modeli") },
                compact = true,
            )

            // Status Pill
            StatusBadgePill(
                label = statusDisplayLabel(desk),
                color = statusAccent,
            )

            // Output or Task Preview Snippet
            val snippet = when (desk.status) {
                AgentDeskStatus.COMPLETED -> desk.latestOutput.ifBlank { desk.currentTask }
                AgentDeskStatus.ERROR -> desk.latestOutput.ifBlank { uiText("Görev hata ile sonlandı") }
                AgentDeskStatus.WORKING -> desk.currentTask.ifBlank { uiText("Kod üzerinde çalışıyor...") }
                AgentDeskStatus.IDLE -> ""
            }.trim().replace("\n", " ")

            if (snippet.isNotBlank()) {
                Text(
                    text = snippet,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFFCBD5E1),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ModelBadgePill(
    modelName: String,
    compact: Boolean,
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = Color(0xFF232946),
        border = BorderStroke(0.75.dp, Color(0xFF4F5D95).copy(alpha = 0.6f)),
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = if (compact) 6.dp else 8.dp,
                vertical = if (compact) 2.dp else 3.dp,
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                IdeIcons.AutoAwesome,
                contentDescription = null,
                tint = Color(0xFF93C5FD),
                modifier = Modifier.size(if (compact) 11.dp else 13.dp),
            )
            Text(
                text = modelName,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = Color(0xFFDBEAFE),
                maxLines = if (compact) 2 else 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun StatusBadgePill(
    label: String,
    color: Color,
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = color.copy(alpha = 0.16f),
        border = BorderStroke(0.75.dp, color.copy(alpha = 0.45f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(color),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = color,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ReadOnlyDeskInspector(
    desk: AgentDeskItem,
) {
    var copiedOutput by remember(desk.id) { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    val catColor = remember(desk.catColorHex) { safeCatColor(desk.catColorHex) }
    val statusColor = statusAccentColor(desk.status)

    LaunchedEffect(copiedOutput) {
        if (copiedOutput) {
            delay(1800)
            copiedOutput = false
        }
    }

    val updatedTime = remember(desk.updatedAtMs) {
        formatOfficeTime(desk.updatedAtMs)
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Inspector Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Box(
                        modifier = Modifier
                            .size(12.dp)
                            .clip(CircleShape)
                            .background(catColor),
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (desk.isCoordinator) {
                                Icon(
                                    Icons.Default.Star,
                                    contentDescription = uiText("Yönetici Ajan"),
                                    tint = Color(0xFFFBBF24),
                                    modifier = Modifier.size(15.dp),
                                )
                            }
                            Text(
                                text = "${desk.name} • ${desk.role.ifBlank { if (desk.isCoordinator) uiText("Yönetici") else uiText("Alt Ajan") }}",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            text = buildString {
                                append(desk.modelName.ifBlank { uiText("Otomatik model") })
                                append(uiText(" • {0} token", formatOfficeTokens(desk.tokenCount)))
                                if (updatedTime.isNotBlank()) append(" • $updatedTime")
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                StatusBadgePill(
                    label = when (desk.status) {
                        AgentDeskStatus.IDLE -> uiText("Uyuyor")
                        AgentDeskStatus.WORKING -> uiText("Çalışıyor")
                        AgentDeskStatus.COMPLETED -> uiText("Tamamlandı")
                        AgentDeskStatus.ERROR -> uiText("Hata")
                    },
                    color = statusColor,
                )
            }

            // Active Task Box (Read-Only)
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = if (desk.isCoordinator) uiText("Yönetici Aktivitesi") else uiText("Atanan Görev (Otomatik)"),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    SelectionContainer {
                        Text(
                            text = desk.currentTask.ifBlank { uiText("Beklemede — yeni bir görev veya /swarm komutu başladığında burada canlı görünür.") },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }

            // Full Scrollable Read-Only Output
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = uiText("Canlı Çıktı / Detay (Salt Okunur)"),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (desk.latestOutput.isNotBlank()) {
                        TextButton(
                            onClick = {
                                clipboard.setText(AnnotatedString(desk.latestOutput))
                                copiedOutput = true
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier.height(26.dp),
                        ) {
                            Icon(
                                if (copiedOutput) Icons.Default.Check else IdeIcons.ContentCopy,
                                contentDescription = null,
                                modifier = Modifier.size(13.dp),
                                tint = if (copiedOutput) IdeSemanticColors.QuotaHigh else MaterialTheme.colorScheme.primary,
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = if (copiedOutput) uiText("Kopyalandı") else uiText("Kopyala"),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 68.dp, max = 190.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(IdeSemanticColors.CodeSurface)
                        .verticalScroll(rememberScrollState())
                        .padding(10.dp),
                ) {
                    SelectionContainer {
                        Text(
                            text = desk.latestOutput.ifBlank { uiText("Henüz çıktı yok — ajan uyku modunda (0 token).") },
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = if (desk.status == AgentDeskStatus.ERROR) {
                                IdeSemanticColors.QuotaLow
                            } else {
                                Color(0xFFE2E8F0)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OfficeSharedBoardTab(
    boardMessages: List<OfficeBoardMessage>,
    desks: List<AgentDeskItem>,
    modifier: Modifier = Modifier,
) {
    val colorBySender = remember(desks) {
        desks.associate { it.name.lowercase(Locale.ROOT) to safeCatColor(it.catColorHex) }
    }

    if (boardMessages.isEmpty()) {
        Column(
            modifier = modifier.padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                IdeIcons.Chat,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.65f),
                modifier = Modifier.size(40.dp),
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = uiText("Ortak pano henüz boş"),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = uiText("Sohbette /swarm veya alt ajan çalıştığında ajanların birbiriyle paylaştığı mesajlar burada kronolojik olarak görünür."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    } else {
        LazyColumn(
            modifier = modifier,
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(boardMessages, key = { it.id }) { msg ->
                val senderColor = colorBySender[msg.sender.lowercase(Locale.ROOT)] ?: MaterialTheme.colorScheme.primary
                val timeLabel = remember(msg.timestampMs) { formatOfficeTime(msg.timestampMs) }
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(9.dp)
                                        .clip(CircleShape)
                                        .background(senderColor),
                                )
                                Text(
                                    text = msg.sender.ifBlank { uiText("Sistem") },
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = senderColor,
                                )
                            }
                            if (timeLabel.isNotBlank()) {
                                Text(
                                    text = timeLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        SelectionContainer {
                            Text(
                                text = msg.text,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
            item(key = "board_bottom_spacer") { Spacer(Modifier.height(14.dp)) }
        }
    }
}

private fun DrawScope.drawStudioRoomBackdrop(glowPhase: Float) {
    drawRect(
        brush = Brush.verticalGradient(
            colors = listOf(
                Color(0xFF171425),
                Color(0xFF12101C),
                Color(0xFF1A1626),
            ),
        ),
    )

    val lampPulse = 0.14f + 0.04f * sin(glowPhase * 2f * PI.toFloat())
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                Color(0xFFFFC875).copy(alpha = lampPulse),
                Color(0xFFFF9E44).copy(alpha = lampPulse * 0.4f),
                Color.Transparent,
            ),
            center = Offset(size.width * 0.18f, size.height * 0.08f),
            radius = size.width * 0.65f,
        ),
        radius = size.width * 0.65f,
        center = Offset(size.width * 0.18f, size.height * 0.08f),
    )

    val winW = (size.width * 0.24f).coerceAtMost(96f)
    val winH = (size.height * 0.22f).coerceIn(22f, 44f)
    val winLeft = size.width - winW - 18f
    val winTop = 10f
    drawRoundRect(
        color = Color(0xFF232946).copy(alpha = 0.65f),
        topLeft = Offset(winLeft, winTop),
        size = Size(winW, winH),
        cornerRadius = CornerRadius(8f, 8f),
    )
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                Color(0xFF8AB4F8).copy(alpha = 0.22f),
                Color.Transparent,
            ),
            center = Offset(winLeft + winW * 0.7f, winTop + winH * 0.35f),
            radius = winW * 1.4f,
        ),
        radius = winW * 1.4f,
        center = Offset(winLeft + winW * 0.7f, winTop + winH * 0.35f),
    )
    drawLine(
        color = Color(0xFF393E5E).copy(alpha = 0.7f),
        start = Offset(winLeft + winW / 2f, winTop),
        end = Offset(winLeft + winW / 2f, winTop + winH),
        strokeWidth = 2f,
    )
    drawLine(
        color = Color(0xFF393E5E).copy(alpha = 0.7f),
        start = Offset(winLeft, winTop + winH * 0.52f),
        end = Offset(winLeft + winW, winTop + winH * 0.52f),
        strokeWidth = 2f,
    )

    val gridColor = Color(0xFF3A3556).copy(alpha = 0.26f)
    val stepY = 34f
    var y = 48f
    while (y < size.height) {
        drawLine(
            color = gridColor,
            start = Offset(0f, y),
            end = Offset(size.width, y),
            strokeWidth = 1f,
        )
        y += stepY
    }
    val cols = 8
    val cx = size.width / 2f
    for (i in 0..cols) {
        val topX = (size.width / cols) * i
        val bottomX = cx + (topX - cx) * 1.38f
        drawLine(
            color = gridColor,
            start = Offset(topX, 40f),
            end = Offset(bottomX, size.height),
            strokeWidth = 1f,
        )
    }
}

private fun DrawScope.drawCatDeskScene(
    catColor: Color,
    status: AgentDeskStatus,
    isCoordinator: Boolean,
    breathPhase: Float,
    typingPhase: Float,
    glowPhase: Float,
    tailPhase: Float,
) {
    val w = size.width
    val h = size.height
    val cx = w * 0.5f

    // 1. Floor shadow
    drawOval(
        color = Color.Black.copy(alpha = 0.36f),
        topLeft = Offset(w * 0.1f, h * 0.78f),
        size = Size(w * 0.8f, h * 0.18f),
    )

    // 2. Ambient monitor glow
    val monitorGlowColor = when (status) {
        AgentDeskStatus.WORKING -> Color(0xFF22D3EE)
        AgentDeskStatus.COMPLETED -> Color(0xFF34D399)
        AgentDeskStatus.ERROR -> Color(0xFFF87171)
        AgentDeskStatus.IDLE -> if (isCoordinator) Color(0xFFFBBF24) else Color(0xFF64748B)
    }
    val glowAlpha = when (status) {
        AgentDeskStatus.WORKING -> 0.24f + 0.12f * sin(glowPhase * 2f * PI.toFloat())
        AgentDeskStatus.COMPLETED -> 0.24f
        AgentDeskStatus.ERROR -> 0.22f + 0.14f * sin(glowPhase * 4f * PI.toFloat())
        AgentDeskStatus.IDLE -> if (isCoordinator) 0.14f else 0.08f
    }
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                monitorGlowColor.copy(alpha = glowAlpha),
                Color.Transparent,
            ),
            center = Offset(cx, h * 0.38f),
            radius = w * 0.48f,
        ),
        radius = w * 0.48f,
        center = Offset(cx, h * 0.38f),
    )

    // 3. Cat Tail
    val tailBaseX = cx + w * 0.17f
    val tailBaseY = h * 0.64f
    val tailSway = if (status == AgentDeskStatus.IDLE) tailPhase * 3.5f else tailPhase * 9.5f
    val tailPath = Path().apply {
        moveTo(tailBaseX, tailBaseY)
        quadraticTo(
            tailBaseX + w * 0.11f + tailSway * 0.5f,
            tailBaseY - h * 0.09f,
            tailBaseX + w * 0.09f + tailSway,
            tailBaseY - h * 0.24f,
        )
    }
    drawPath(
        path = tailPath,
        color = catColor.copy(alpha = 0.9f),
        style = Stroke(width = (h * 0.048f).coerceIn(3.5f, 5.5f), cap = StrokeCap.Round),
    )

    // 4. Stylized Cat Avatar
    val headRadius = (minOf(w, h) * 0.17f).coerceIn(8.5f, 19f)
    val headBobY = when (status) {
        AgentDeskStatus.WORKING -> (typingPhase - 0.5f) * (headRadius * 0.22f)
        AgentDeskStatus.COMPLETED -> -(headRadius * 0.14f) - breathPhase * (headRadius * 0.12f)
        AgentDeskStatus.IDLE -> (headRadius * 0.35f) + breathPhase * (headRadius * 0.12f)
        AgentDeskStatus.ERROR -> -(headRadius * 0.06f) + (typingPhase - 0.5f) * (headRadius * 0.14f)
    }
    val headCenterX = cx - w * 0.04f
    val headCenterY = h * 0.43f + headBobY

    // Torso
    drawOval(
        color = catColor.copy(alpha = 0.92f),
        topLeft = Offset(headCenterX - headRadius * 1.15f, headCenterY + headRadius * 0.55f),
        size = Size(headRadius * 2.3f, headRadius * 1.6f),
    )

    // Pointy Ears
    val earSpread = if (status == AgentDeskStatus.ERROR) 1.12f else 1.0f
    val leftEar = Path().apply {
        moveTo(headCenterX - headRadius * 0.85f, headCenterY - headRadius * 0.25f)
        lineTo(headCenterX - headRadius * 0.95f * earSpread, headCenterY - headRadius * 1.38f)
        lineTo(headCenterX - headRadius * 0.18f, headCenterY - headRadius * 0.82f)
        close()
    }
    val rightEar = Path().apply {
        moveTo(headCenterX + headRadius * 0.85f, headCenterY - headRadius * 0.25f)
        lineTo(headCenterX + headRadius * 0.95f * earSpread, headCenterY - headRadius * 1.38f)
        lineTo(headCenterX + headRadius * 0.18f, headCenterY - headRadius * 0.82f)
        close()
    }
    drawPath(leftEar, color = catColor)
    drawPath(rightEar, color = catColor)

    // Inner pink ears
    val innerEarColor = Color(0xFFF9A8D4).copy(alpha = 0.72f)
    val leftInnerEar = Path().apply {
        moveTo(headCenterX - headRadius * 0.72f, headCenterY - headRadius * 0.42f)
        lineTo(headCenterX - headRadius * 0.78f * earSpread, headCenterY - headRadius * 1.08f)
        lineTo(headCenterX - headRadius * 0.34f, headCenterY - headRadius * 0.76f)
        close()
    }
    val rightInnerEar = Path().apply {
        moveTo(headCenterX + headRadius * 0.72f, headCenterY - headRadius * 0.42f)
        lineTo(headCenterX + headRadius * 0.78f * earSpread, headCenterY - headRadius * 1.08f)
        lineTo(headCenterX + headRadius * 0.34f, headCenterY - headRadius * 0.76f)
        close()
    }
    drawPath(leftInnerEar, color = innerEarColor)
    drawPath(rightInnerEar, color = innerEarColor)

    // Golden Crown on Coordinator Cat!
    if (isCoordinator) {
        val crownBaseY = headCenterY - headRadius * 0.92f
        val crownW = headRadius * 0.92f
        val crownH = headRadius * 0.52f
        val crownPath = Path().apply {
            moveTo(headCenterX - crownW * 0.5f, crownBaseY)
            lineTo(headCenterX - crownW * 0.55f, crownBaseY - crownH * 0.85f)
            lineTo(headCenterX - crownW * 0.18f, crownBaseY - crownH * 0.4f)
            lineTo(headCenterX, crownBaseY - crownH)
            lineTo(headCenterX + crownW * 0.18f, crownBaseY - crownH * 0.4f)
            lineTo(headCenterX + crownW * 0.55f, crownBaseY - crownH * 0.85f)
            lineTo(headCenterX + crownW * 0.5f, crownBaseY)
            close()
        }
        drawPath(crownPath, color = Color(0xFFFBBF24))
    }

    // Cat Head
    drawCircle(
        color = catColor,
        radius = headRadius,
        center = Offset(headCenterX, headCenterY),
    )

    // Eyes by status
    val eyeY = headCenterY - headRadius * 0.08f
    val eyeDx = headRadius * 0.38f
    val eyeR = (headRadius * 0.2f).coerceIn(1.8f, 3.6f)
    when (status) {
        AgentDeskStatus.IDLE -> {
            drawArc(
                color = Color(0xFF1E1B2E),
                startAngle = 20f,
                sweepAngle = 140f,
                useCenter = false,
                topLeft = Offset(headCenterX - eyeDx - eyeR * 1.2f, eyeY - eyeR * 0.5f),
                size = Size(eyeR * 2.4f, eyeR * 1.6f),
                style = Stroke(width = (eyeR * 0.55f).coerceAtLeast(1.3f), cap = StrokeCap.Round),
            )
            drawArc(
                color = Color(0xFF1E1B2E),
                startAngle = 20f,
                sweepAngle = 140f,
                useCenter = false,
                topLeft = Offset(headCenterX + eyeDx - eyeR * 1.2f, eyeY - eyeR * 0.5f),
                size = Size(eyeR * 2.4f, eyeR * 1.6f),
                style = Stroke(width = (eyeR * 0.55f).coerceAtLeast(1.3f), cap = StrokeCap.Round),
            )
        }
        AgentDeskStatus.COMPLETED -> {
            drawArc(
                color = Color(0xFF1E1B2E),
                startAngle = 200f,
                sweepAngle = 140f,
                useCenter = false,
                topLeft = Offset(headCenterX - eyeDx - eyeR * 1.2f, eyeY - eyeR * 0.5f),
                size = Size(eyeR * 2.4f, eyeR * 1.6f),
                style = Stroke(width = (eyeR * 0.6f).coerceAtLeast(1.4f), cap = StrokeCap.Round),
            )
            drawArc(
                color = Color(0xFF1E1B2E),
                startAngle = 200f,
                sweepAngle = 140f,
                useCenter = false,
                topLeft = Offset(headCenterX + eyeDx - eyeR * 1.2f, eyeY - eyeR * 0.5f),
                size = Size(eyeR * 2.4f, eyeR * 1.6f),
                style = Stroke(width = (eyeR * 0.6f).coerceAtLeast(1.4f), cap = StrokeCap.Round),
            )
        }
        AgentDeskStatus.ERROR -> {
            drawCircle(Color.White, radius = eyeR * 1.1f, center = Offset(headCenterX - eyeDx, eyeY))
            drawCircle(Color.White, radius = eyeR * 1.1f, center = Offset(headCenterX + eyeDx, eyeY))
            drawCircle(Color(0xFF111827), radius = eyeR * 0.55f, center = Offset(headCenterX - eyeDx, eyeY))
            drawCircle(Color(0xFF111827), radius = eyeR * 0.55f, center = Offset(headCenterX + eyeDx, eyeY))
        }
        AgentDeskStatus.WORKING -> {
            drawCircle(Color(0xFF0F172A), radius = eyeR, center = Offset(headCenterX - eyeDx, eyeY))
            drawCircle(Color(0xFF0F172A), radius = eyeR, center = Offset(headCenterX + eyeDx, eyeY))
            drawCircle(Color(0xFF67E8F9), radius = eyeR * 0.38f, center = Offset(headCenterX - eyeDx + 0.8f, eyeY - 0.8f))
            drawCircle(Color(0xFF67E8F9), radius = eyeR * 0.38f, center = Offset(headCenterX + eyeDx + 0.8f, eyeY - 0.8f))
        }
    }

    // Nose & Whiskers
    drawCircle(
        color = Color(0xFFF472B6),
        radius = (headRadius * 0.13f).coerceAtLeast(1.4f),
        center = Offset(headCenterX, headCenterY + headRadius * 0.22f),
    )
    val whiskerColor = Color(0xFFE2E8F0).copy(alpha = 0.5f)
    drawLine(whiskerColor, Offset(headCenterX - headRadius * 0.55f, headCenterY + headRadius * 0.16f), Offset(headCenterX - headRadius * 1.18f, headCenterY + headRadius * 0.06f), 1.1f)
    drawLine(whiskerColor, Offset(headCenterX - headRadius * 0.55f, headCenterY + headRadius * 0.32f), Offset(headCenterX - headRadius * 1.14f, headCenterY + headRadius * 0.42f), 1.1f)
    drawLine(whiskerColor, Offset(headCenterX + headRadius * 0.55f, headCenterY + headRadius * 0.16f), Offset(headCenterX + headRadius * 1.18f, headCenterY + headRadius * 0.06f), 1.1f)
    drawLine(whiskerColor, Offset(headCenterX + headRadius * 0.55f, headCenterY + headRadius * 0.32f), Offset(headCenterX + headRadius * 1.14f, headCenterY + headRadius * 0.42f), 1.1f)

    // 5. 2.5D Studio Desk Surface
    val deskTopY = h * 0.65f
    val deskBottomY = h * 0.84f
    val deskTopPath = Path().apply {
        moveTo(w * 0.14f, deskTopY)
        lineTo(w * 0.86f, deskTopY)
        lineTo(w * 0.94f, deskBottomY)
        lineTo(w * 0.06f, deskBottomY)
        close()
    }
    drawPath(deskTopPath, color = Color(0xFF3E302C))
    drawRoundRect(
        color = Color(0xFF281E1B),
        topLeft = Offset(w * 0.06f, deskBottomY),
        size = Size(w * 0.88f, h * 0.07f),
        cornerRadius = CornerRadius(3f, 3f),
    )

    // 6. Keyboard + Cat Paws
    val kbW = w * 0.36f
    val kbH = (h * 0.065f).coerceIn(4f, 7f)
    val kbLeft = headCenterX - kbW * 0.5f
    val kbTop = deskTopY + (deskBottomY - deskTopY) * 0.42f
    drawRoundRect(
        color = Color(0xFF1F2437),
        topLeft = Offset(kbLeft, kbTop),
        size = Size(kbW, kbH),
        cornerRadius = CornerRadius(2f, 2f),
    )
    val pawR = (headRadius * 0.25f).coerceIn(2.6f, 4.6f)
    val leftPawY = if (status == AgentDeskStatus.WORKING) kbTop - 1f - typingPhase * (pawR * 0.95f) else kbTop + 1f
    val rightPawY = if (status == AgentDeskStatus.WORKING) kbTop - 1f - (1f - typingPhase) * (pawR * 0.95f) else kbTop + 1f
    drawCircle(catColor, radius = pawR, center = Offset(headCenterX - kbW * 0.24f, leftPawY))
    drawCircle(catColor, radius = pawR, center = Offset(headCenterX + kbW * 0.24f, rightPawY))

    // 7. Glowing Monitor
    val monW = w * 0.30f
    val monH = h * 0.31f
    val monLeft = w * 0.60f
    val monTop = deskTopY - monH + 4f
    drawRect(
        color = Color(0xFF475569),
        topLeft = Offset(monLeft + monW * 0.42f, monTop + monH - 1f),
        size = Size(monW * 0.16f, (h * 0.07f).coerceIn(4f, 8f)),
    )
    drawRoundRect(
        color = Color(0xFF1E293B),
        topLeft = Offset(monLeft, monTop),
        size = Size(monW, monH),
        cornerRadius = CornerRadius(4f, 4f),
    )
    val screenBg = when (status) {
        AgentDeskStatus.WORKING -> Color(0xFF0E293B)
        AgentDeskStatus.COMPLETED -> Color(0xFF0B2E24)
        AgentDeskStatus.ERROR -> Color(0xFF3B1219)
        AgentDeskStatus.IDLE -> Color(0xFF131824)
    }
    drawRoundRect(
        color = screenBg,
        topLeft = Offset(monLeft + 2f, monTop + 2f),
        size = Size((monW - 4f).coerceAtLeast(2f), (monH - 4f).coerceAtLeast(2f)),
        cornerRadius = CornerRadius(2.5f, 2.5f),
    )

    when (status) {
        AgentDeskStatus.WORKING -> {
            val lineColors = listOf(Color(0xFF22D3EE), Color(0xFF34D399), Color(0xFFA78BFA))
            for (i in 0..2) {
                val frac = ((glowPhase + i * 0.31f) % 1f).coerceIn(0.25f, 0.92f)
                val ly = monTop + monH * (0.26f + i * 0.23f)
                drawLine(
                    color = lineColors[i],
                    start = Offset(monLeft + 4.5f, ly),
                    end = Offset(monLeft + 4.5f + (monW - 10f).coerceAtLeast(2f) * frac, ly),
                    strokeWidth = (monH * 0.07f).coerceIn(1.5f, 2.2f),
                    cap = StrokeCap.Round,
                )
            }
            for (s in 0..2) {
                val p = (glowPhase + s * 0.33f) % 1f
                val sparkX = monLeft + monW * (0.22f + s * 0.28f)
                val sparkY = monTop - 3f - p * (h * 0.15f)
                val sparkAlpha = (1f - p).coerceIn(0f, 1f)
                drawCircle(
                    color = if (s == 1) Color(0xFF34D399).copy(alpha = sparkAlpha) else Color(0xFF22D3EE).copy(alpha = sparkAlpha),
                    radius = (2.2f - p).coerceAtLeast(0.8f),
                    center = Offset(sparkX, sparkY),
                )
            }
        }
        AgentDeskStatus.COMPLETED -> {
            drawRoundRect(
                color = Color(0xFF34D399).copy(alpha = 0.72f),
                topLeft = Offset(monLeft - 1.5f, monTop - 1.5f),
                size = Size(monW + 3f, monH + 3f),
                cornerRadius = CornerRadius(5f, 5f),
                style = Stroke(width = 1.6f),
            )
            val checkPath = Path().apply {
                moveTo(monLeft + monW * 0.30f, monTop + monH * 0.52f)
                lineTo(monLeft + monW * 0.45f, monTop + monH * 0.67f)
                lineTo(monLeft + monW * 0.72f, monTop + monH * 0.35f)
            }
            drawPath(
                path = checkPath,
                color = Color(0xFF34D399),
                style = Stroke(width = 2.2f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }
        AgentDeskStatus.ERROR -> {
            val alertAlpha = 0.55f + 0.45f * sin(glowPhase * 4f * PI.toFloat())
            drawRoundRect(
                color = Color(0xFFF87171).copy(alpha = alertAlpha),
                topLeft = Offset(monLeft - 1.5f, monTop - 1.5f),
                size = Size(monW + 3f, monH + 3f),
                cornerRadius = CornerRadius(5f, 5f),
                style = Stroke(width = 1.8f),
            )
            val mx = monLeft + monW * 0.5f
            drawLine(
                color = Color(0xFFF87171),
                start = Offset(mx, monTop + monH * 0.25f),
                end = Offset(mx, monTop + monH * 0.58f),
                strokeWidth = 2.2f,
                cap = StrokeCap.Round,
            )
            drawCircle(
                color = Color(0xFFF87171),
                radius = 1.5f,
                center = Offset(mx, monTop + monH * 0.73f),
            )
        }
        AgentDeskStatus.IDLE -> {
            drawCircle(
                color = Color(0xFF64748B).copy(alpha = 0.45f + 0.25f * breathPhase),
                radius = 2f,
                center = Offset(monLeft + monW * 0.5f, monTop + monH * 0.5f),
            )
        }
    }

    // 8. Floating animated "zZz" when IDLE
    if (status == AgentDeskStatus.IDLE) {
        val zColor = Color(0xFFC4B5FD)
        val zScale = (headRadius / 15f).coerceIn(0.6f, 1.1f)
        drawVectorZ(
            topLeft = Offset(headCenterX + headRadius * 0.85f, headCenterY - headRadius * 0.95f - breathPhase * 4.5f),
            boxSize = 5.5f * zScale,
            color = zColor.copy(alpha = 0.45f + 0.4f * (1f - breathPhase)),
        )
        drawVectorZ(
            topLeft = Offset(headCenterX + headRadius * 1.25f, headCenterY - headRadius * 1.48f - breathPhase * 7.5f),
            boxSize = 7.2f * zScale,
            color = zColor.copy(alpha = 0.35f + 0.5f * breathPhase),
        )
    }

    // 9. Cozy coffee mug on desk
    val mugW = (w * 0.06f).coerceIn(4.5f, 8.5f)
    val mugH = (h * 0.085f).coerceIn(5.5f, 9.5f)
    drawRoundRect(
        color = Color(0xFFE2E8F0),
        topLeft = Offset(w * 0.14f, deskTopY + 2.5f),
        size = Size(mugW, mugH),
        cornerRadius = CornerRadius(1.8f, 1.8f),
    )
}

private fun DrawScope.drawVectorZ(
    topLeft: Offset,
    boxSize: Float,
    color: Color,
) {
    val path = Path().apply {
        moveTo(topLeft.x, topLeft.y)
        lineTo(topLeft.x + boxSize, topLeft.y)
        lineTo(topLeft.x, topLeft.y + boxSize)
        lineTo(topLeft.x + boxSize, topLeft.y + boxSize)
    }
    drawPath(
        path = path,
        color = color,
        style = Stroke(width = 1.4f, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
}

@Composable
private fun statusAccentColor(status: AgentDeskStatus): Color = when (status) {
    AgentDeskStatus.WORKING -> Color(0xFF22D3EE)
    AgentDeskStatus.COMPLETED -> IdeSemanticColors.QuotaHigh
    AgentDeskStatus.ERROR -> IdeSemanticColors.QuotaLow
    AgentDeskStatus.IDLE -> Color(0xFF94A3B8)
}

private fun statusDisplayLabel(desk: AgentDeskItem): String = when (desk.status) {
    AgentDeskStatus.IDLE -> if (desk.tokenCount == 0L) uiText("0 Token • Uyuyor") else uiText("{0} • Uyuyor", formatOfficeTokens(desk.tokenCount))
    AgentDeskStatus.WORKING -> uiText("Çalışıyor")
    AgentDeskStatus.COMPLETED -> uiText("Tamamlandı")
    AgentDeskStatus.ERROR -> uiText("Hata")
}

private fun safeCatColor(hex: Long): Color {
    val argb = if ((hex ushr 24) == 0L) (hex or 0xFF000000L) else hex
    return Color(argb.toInt())
}

private fun formatOfficeTokens(count: Long): String = when {
    count >= 1_000_000L -> String.format(Locale.US, "%.1fM", count / 1_000_000.0)
    count >= 1_000L -> String.format(Locale.US, "%.1fK", count / 1_000.0)
    else -> count.toString()
}

private fun formatOfficeTime(epochMs: Long): String {
    if (epochMs <= 0L) return ""
    return runCatching {
        val zdt = Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault())
        DateTimeFormatter.ofPattern("HH:mm:ss", Locale.forLanguageTag("tr-TR")).format(zdt)
    }.getOrDefault("")
}
