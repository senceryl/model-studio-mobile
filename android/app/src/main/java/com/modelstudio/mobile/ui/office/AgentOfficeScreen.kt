package com.modelstudio.mobile.ui.office

import com.modelstudio.mobile.uiText
import com.modelstudio.mobile.engine.Phase

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.modelstudio.mobile.data.AgentDeskItem
import com.modelstudio.mobile.data.AgentDeskStatus
import com.modelstudio.mobile.data.OfficeBoardMessage
import com.modelstudio.mobile.ui.theme.IdeIcons
import com.modelstudio.mobile.ui.theme.IdeSemanticColors
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.PI
import kotlin.math.sin

@Composable
internal fun ActivityWave(running: Boolean, modifier: Modifier = Modifier) {
    val phase = if (running) {
        rememberInfiniteTransition(label = "activity").animateFloat(
            initialValue = 0f, targetValue = (PI * 2).toFloat(),
            animationSpec = infiniteRepeatable(tween(3000, easing = LinearEasing)),
            label = "phase")
    } else null
    val accent = MaterialTheme.colorScheme.primary
    val ink = MaterialTheme.colorScheme.onSurface
    Canvas(modifier) {
        val time = phase?.value ?: 0f
        val path = Path()
        repeat(9) { strand ->
            path.reset()
            for (i in 0..100) {
                val x = i / 100f
                val envelope = sin(PI.toFloat() * x)
                val y = sin(10f * x + strand * .27f + time) * envelope * (.44f - strand * .024f)
                val py = size.height * (.5f + y * if (running) 1f else .52f)
                if (i == 0) path.moveTo(0f, py) else path.lineTo(x * size.width, py)
            }
            drawPath(path, if (strand == 8) ink else accent, alpha = .96f - .074f * strand,
                style = Stroke(width = 1.35.dp.toPx(), cap = StrokeCap.Round))
        }
    }
}

@Composable
fun InlineAgentOfficePanel(
    desks: List<AgentDeskItem>,
    boardMessages: List<OfficeBoardMessage>,
    onExpand: () -> Unit,
    onCollapse: () -> Unit,
) {

    val current = desks.firstOrNull { it.status == AgentDeskStatus.WORKING }
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier
                    .weight(1f)
                    .heightIn(min = 56.dp)
                    .semantics(mergeDescendants = true) {
                        role = Role.Button
                        liveRegion = LiveRegionMode.Polite
                        contentDescription = current?.name ?: uiText("Ajanlar")
                        stateDescription = current?.currentTask?.takeIf { it.isNotBlank() } ?: uiText("Beklemede")
                    }
                    .testTag("inline-agent-office")
                    .clickable(onClick = onExpand),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ActivityWave(current != null, Modifier.size(54.dp, 36.dp))
                Column {
                    Text(current?.name ?: uiText("Ajanlar"), style = MaterialTheme.typography.titleSmall)
                    Text(current?.currentTask?.takeIf { it.isNotBlank() } ?: boardMessages.lastOrNull()?.text ?: uiText("Beklemede"),
                        maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            IconButton(onClick = onCollapse) { Icon(Icons.Default.Close, uiText("Gizle")) }
        }
    }
}

@Composable
fun AgentOfficeScreen(
    history: List<com.modelstudio.mobile.engine.TurnRecord>,
    desks: List<AgentDeskItem>,
    boardMessages: List<OfficeBoardMessage>,
    activeWorkspace: String,
    onRunDemo: () -> Unit,
    onResetIdle: () -> Unit,
    onClose: () -> Unit = {},
) {

    var selectedTab by remember { mutableIntStateOf(0) }
    var selectedDeskId by remember { mutableStateOf<String?>(null) }
    val working = desks.count { it.status == AgentDeskStatus.WORKING }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose, modifier = Modifier.testTag("office-close")) { Icon(Icons.Default.Close, uiText("Kapat")) }
            Text(uiText("Ajanlar"), Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            Box {
                var menu by remember { mutableStateOf(false) }
                IconButton(onClick = { menu = true }) { Icon(IdeIcons.MoreVert, uiText("Menü")) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text(uiText("Demo")) }, onClick = { menu = false; onRunDemo() })
                    DropdownMenuItem(text = { Text(uiText("Sıfırla")) }, onClick = { menu = false; onResetIdle() })
                }
            }
        }
        TabRow(selectedTabIndex = selectedTab, containerColor = MaterialTheme.colorScheme.background) {
            Tab(selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text(uiText("Görevler")) })
            Tab(selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text(uiText("Ortak Pano ({0})", boardMessages.size)) })
        }
        if (selectedTab == 0) {
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(18.dp)) {
                item {
                    Text(activeWorkspace.substringAfterLast('/').ifBlank { uiText("Çalışma Alanı") },
                        style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(uiText("{0} aktif ajan", working) + "  ·  " + formatOfficeTokens(desks.sumOf { it.tokenCount }) + " token",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    ActivityWave(working > 0, Modifier.fillMaxWidth().height(104.dp))
                }
                items(desks, key = { "desk_" + it.id }) { desk ->
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    val expanded = selectedDeskId == desk.id
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .semantics(mergeDescendants = true) {
                                role = Role.Button
                                selected = expanded
                                contentDescription = "${desk.name}: ${statusDisplayLabel(desk)}"
                            }
                            .testTag("office-desk-${desk.id}")
                            .clickable { selectedDeskId = if (expanded) null else desk.id }
                            .padding(vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(IdeIcons.Hub, null, tint = statusAccentColor(desk.status))
                        Column(Modifier.weight(1f)) {
                            Text(desk.name, style = MaterialTheme.typography.titleSmall)
                            Text(desk.currentTask.ifBlank { desk.modelName.ifBlank { desk.role } },
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        Text(statusDisplayLabel(desk), style = MaterialTheme.typography.labelMedium, color = statusAccentColor(desk.status))
                    }
                    androidx.compose.animation.AnimatedVisibility(visible = expanded) {
                        ReadOnlyDeskInspector(desk)
                    }
                }

                val recent = history.filter { it.workspace == activeWorkspace }.take(12)
                if (recent.isNotEmpty()) {
                    item(key = "turn_history") {
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(uiText("Son çalışmalar"), style = MaterialTheme.typography.titleMedium)
                                recent.forEach { entry ->
                                    val time = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT)
                                        .format(java.util.Date(entry.started))
                                    val label = when (entry.phase) {
                                        Phase.RUNNING -> uiText("Çalışıyor")
                                        Phase.PAUSED -> uiText("Durakladı")
                                        Phase.CANCELLED -> uiText("İptal edildi")
                                        Phase.INTERRUPTED -> uiText("Kesildi")
                                        Phase.COMPLETED -> uiText("Tamamlandı")
                                    }
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text("$time · ${entry.provider}", style = MaterialTheme.typography.bodyMedium)
                                        Text(label, style = MaterialTheme.typography.labelLarge)
                                    }
                                }
                            }
                        }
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
                            .background(statusColor),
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
                                    tint = MaterialTheme.colorScheme.primary,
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
                        AgentDeskStatus.IDLE -> uiText("Beklemede")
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
                        .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                        .verticalScroll(rememberScrollState())
                        .padding(10.dp),
                ) {
                    SelectionContainer {
                        Text(
                            text = desk.latestOutput.ifBlank { uiText("Henüz çıktı yok.") },
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = if (desk.status == AgentDeskStatus.ERROR) {
                                IdeSemanticColors.QuotaLow
                            } else {
                                MaterialTheme.colorScheme.onSurface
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
    val colorBySender = desks.associate { it.name.lowercase(Locale.ROOT) to statusAccentColor(it.status) }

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

@Composable
private fun statusAccentColor(status: AgentDeskStatus): Color = when (status) {
    AgentDeskStatus.WORKING -> MaterialTheme.colorScheme.primary
    AgentDeskStatus.COMPLETED -> IdeSemanticColors.QuotaHigh
    AgentDeskStatus.ERROR -> IdeSemanticColors.QuotaLow
    AgentDeskStatus.IDLE -> MaterialTheme.colorScheme.onSurfaceVariant
}

private fun statusDisplayLabel(desk: AgentDeskItem): String = when (desk.status) {
    AgentDeskStatus.IDLE -> uiText("Beklemede")
    AgentDeskStatus.WORKING -> uiText("Çalışıyor")
    AgentDeskStatus.COMPLETED -> uiText("Tamamlandı")
    AgentDeskStatus.ERROR -> uiText("Hata")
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
