package com.modelstudio.mobile.ui.chat

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.modelstudio.mobile.data.ActivityLog
import com.modelstudio.mobile.data.ActivityStep
import com.modelstudio.mobile.data.ChatMessage
import com.modelstudio.mobile.data.StepKind
import com.modelstudio.mobile.ui.theme.IdeIcons
import com.modelstudio.mobile.ui.theme.IdeSemanticColors
import com.modelstudio.mobile.uiText
import kotlinx.coroutines.delay

private const val STEP_PAGE = 12
private const val DETAIL_PAGE = 2400

/** Both feeds render the same event projection. Only expanded rows read tool output. */
@Composable
internal fun ActivityTimeline(message: ChatMessage, compact: Boolean = false) {
    val timeline = remember(message.steps, message.tools, message.isStreaming,
        message.isThinkingActive, message.thinkingDurationMs, message.thinkingStartedAtMs,
        message.thinkingText.isNotBlank()) { message.turnTimeline() }
    if (timeline.rows.isEmpty()) return

    val sections = remember(timeline) { timeline.sections() }
    var limit by rememberSaveable(message.id) { mutableIntStateOf(if (compact) 4 else 10) }
    val first = (sections.size - limit).coerceAtLeast(0)
    if (first > 0) TextButton(onClick = { limit += 10 }) {
        Text(uiText("Önceki adımları göster ({0})", first))
    }
    for (index in first until sections.size) {
        val section = sections[index]
        key(message.id, index) {
            if (section.update.isNotBlank()) {
                SelectionContainer {
                    Text(section.update, style = if (compact) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface)
                }
            }
            if (section.calls.rows.isNotEmpty()) CallGroup(section.calls, compact)
        }
    }
}

@Composable
private fun CallGroup(timeline: TurnTimeline, compact: Boolean) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    var visibleCount by rememberSaveable { mutableIntStateOf(STEP_PAGE) }
    val scheme = MaterialTheme.colorScheme
    val inset = if (compact) 6.dp else 10.dp
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = if (expanded) scheme.surfaceContainerLow else Color.Transparent,
        shape = RoundedCornerShape(12.dp),
    ) {
        Column {
            TimelineHeader(timeline, compact, expanded) { expanded = !expanded }
            if (expanded) {
                Column(Modifier.padding(start = inset, end = inset, bottom = 6.dp)) {
                    HorizontalDivider(color = scheme.outlineVariant)
                    val skipped = (timeline.rows.size - visibleCount).coerceAtLeast(0)
                    if (skipped > 0) {
                        TextButton(onClick = { visibleCount += STEP_PAGE }) {
                            Text(uiText("{0} adım daha göster", minOf(skipped, STEP_PAGE)))
                        }
                    }
                    for (index in skipped..timeline.rows.lastIndex) {
                        val row = timeline.rows[index]
                        key(row.step.id, row.occurrence) {
                            StepRow(row, index > skipped, index < timeline.rows.lastIndex, compact)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TimelineHeader(timeline: TurnTimeline, compact: Boolean, expanded: Boolean, toggle: () -> Unit) {
    val running = timeline.running
    val accent = statusInk(timeline.status)
    val tools = timeline.rows.count { it.step.kind == StepKind.TOOL }
    val workers = timeline.rows.count { it.step.kind == StepKind.AGENT && it.tool != null }
    val latest = running ?: timeline.rows.last().step
    val title = buildList {
        if (tools > 0) add(uiText("{0} araç çağrısı", tools))
        if (workers > 0) add(uiText("{0} alt ajan", workers))
        add(latest.label())
    }.joinToString("  ·  ")
    val issue = when {
        timeline.failures > 0 -> uiText("{0} hata", timeline.failures)
        timeline.status in setOf("interrupted", "cancelled") -> statusName(timeline.status)
        else -> null
    }
    val preview = if (!expanded && latest.id == "call:plan") latest.summary else ""

    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .disclosure(expanded, toggle)
            .padding(horizontal = if (expanded) 10.dp else 2.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 9.dp),
    ) {
        if (running != null) {
            CircularProgressIndicator(Modifier.size(16.dp), color = accent, strokeWidth = 2.dp)
        } else {
            Icon(statusIcon(timeline.status), statusName(timeline.status), Modifier.size(17.dp), tint = accent)
        }
        Column(Modifier.weight(1f)) {
            Text(title, color = if (running == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium, maxLines = if (compact) 1 else 2, overflow = TextOverflow.Ellipsis)
            if (issue != null) {
                Text(issue, color = if (timeline.failures > 0) MaterialTheme.colorScheme.error else accent,
                    style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            } else if (preview.isNotBlank()) {
                Text(preview, style = MaterialTheme.typography.bodySmall, maxLines = if (compact) 1 else 2,
                    overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        HeaderDuration(timeline)
        Chevron(expanded)
    }
}

// Isolate the single clock from both transcript composition and all of its expanded rows.
@Composable
private fun HeaderDuration(timeline: TurnTimeline) {
    val running = timeline.running
    val now = if (running != null) {
        val time by produceState(System.currentTimeMillis(), running.id) {
            while (true) {
                value = System.currentTimeMillis()
                delay(1_000)
            }
        }
        time
    } else 0L
    val elapsed = timeline.elapsedMs(now)
    if (elapsed > 0L) {
        Text(elapsedLabel(elapsed), style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}

@Composable
private fun StepRow(row: TimelineRow, before: Boolean, after: Boolean, compact: Boolean) {
    val step = row.step
    val scheme = MaterialTheme.colorScheme
    val line = scheme.outlineVariant
    val ink = statusInk(step.status)
    val canExpand = !row.tool?.detail.isNullOrBlank() || step.summary.isNotBlank()
    var expanded by rememberSaveable(step.id, row.occurrence) { mutableStateOf(false) }
    val showDetails = canExpand && expanded
    val state = statusName(step.status)
    val title = step.label()
    val padding = if (compact) 24.dp else 30.dp

    Column(Modifier.fillMaxWidth().drawBehind {
        val x = if (layoutDirection == LayoutDirection.Ltr) 9.dp.toPx() else size.width - 9.dp.toPx()
        val y = 24.dp.toPx()
        val gap = 12.dp.toPx()
        if (before) drawLine(line, Offset(x, 0f), Offset(x, y - gap), 1.dp.toPx())
        if (after) drawLine(line, Offset(x, y + gap), Offset(x, size.height), 1.dp.toPx())
    }) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp))
                .then(if (canExpand) Modifier.disclosure(expanded) { expanded = !expanded }
                    else Modifier.semantics(mergeDescendants = true) {}),
        ) {
            Box(Modifier.width(18.dp).height(48.dp), contentAlignment = Alignment.Center) {
                Icon(step.icon(), null, Modifier.size(16.dp), tint = ink)
            }
            Spacer(Modifier.width(padding - 18.dp))
            Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                Text(title, style = MaterialTheme.typography.labelMedium, color = scheme.onSurface,
                    maxLines = if (showDetails || !canExpand) Int.MAX_VALUE else 1, overflow = TextOverflow.Ellipsis)
                val info = if (step.durationMs > 0L) "$state · ${elapsedLabel(step.durationMs)}" else state
                Text(info, style = MaterialTheme.typography.labelSmall, color = ink)
                if (!showDetails && step.summary.isNotBlank()) {
                    Text(step.summary.trim(), style = MaterialTheme.typography.bodySmall,
                        maxLines = if (compact) 1 else 3, overflow = TextOverflow.Ellipsis,
                        color = scheme.onSurfaceVariant)
                }
            }
            if (canExpand) {
                Box(Modifier.height(48.dp).padding(start = 6.dp), contentAlignment = Alignment.Center) {
                    Chevron(expanded)
                }
            }
        }
        if (showDetails) {
            Column(Modifier.fillMaxWidth().padding(start = padding, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val detail = remember(row.tool?.detail) {
                    row.tool?.detail?.let { ActivityLog.visible(it, 65536).trim() }.orEmpty()
                }
                // Never launch links, embeds, or actions from a provider summary.
                val summary = step.summary.trim()
                if (summary.isNotEmpty() && !detail.startsWith(summary)) {
                    SelectionContainer {
                        Text(summary, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                    }
                }
                if (detail.isNotEmpty()) ToolOutput(detail, step.kind == StepKind.AGENT)
            }
        }
    }
}

@Composable
private fun ToolOutput(detail: String, report: Boolean) {
    var pageSize by rememberSaveable { mutableIntStateOf(DETAIL_PAGE) }
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = RoundedCornerShape(10.dp)) {
        Column(Modifier.fillMaxWidth().padding(10.dp)) {
            SelectionContainer {
                Text(detail.take(pageSize), style = if (report) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodySmall,
                    lineHeight = if (report) 21.sp else 18.sp, color = MaterialTheme.colorScheme.onSurface,
                    fontFamily = if (report) FontFamily.Default else FontFamily.Monospace)
            }
            if (detail.length > pageSize) {
                TextButton(onClick = { pageSize += DETAIL_PAGE }) { Text(uiText("Devamını göster")) }
            }
        }
    }
}

private fun Modifier.disclosure(expanded: Boolean, toggle: () -> Unit): Modifier {
    val state = if (expanded) uiText("Açık") else uiText("Kapalı")
    val action = if (expanded) uiText("Ayrıntıları gizle") else uiText("Ayrıntıları göster")
    return semantics { stateDescription = state }.clickable(role = Role.Button, onClickLabel = action, onClick = toggle)
}

@Composable
private fun Chevron(expanded: Boolean) {
    val angle = animateFloatAsState(if (expanded) 180f else 0f, tween(180), label = "step disclosure")
    Icon(Icons.Default.KeyboardArrowDown, null, Modifier.size(18.dp).graphicsLayer { rotationZ = angle.value },
        tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

private fun elapsedLabel(ms: Long): String = when {
    ms < 1_000L -> uiText("<1 sn")
    ms < 60_000L -> uiText("{0} sn", ms / 1_000L)
    else -> uiText("{0} dk {1} sn", ms / 60_000L, ms / 1_000L % 60)
}

private fun ActivityStep.label(): String = title.ifBlank {
    when (kind) {
        StepKind.PREPARING -> uiText("Hazırlık")
        StepKind.THINKING -> if (status == "running") uiText("Düşünüyor...") else uiText("Düşünme adımları")
        StepKind.TOOL -> uiText("Araç")
        StepKind.AGENT -> uiText("Alt ajan")
        StepKind.WRITING -> if (status == "running") uiText("Yanıt yazıyor...") else uiText("Yanıt")
        StepKind.WAITING -> if (status == "running") uiText("Bekliyor") else uiText("Bekleme")
    }
}

private fun ActivityStep.icon(): ImageVector = when (kind) {
    StepKind.PREPARING -> IdeIcons.Bolt
    StepKind.THINKING -> IdeIcons.AutoAwesome
    StepKind.TOOL -> IdeIcons.Terminal
    StepKind.AGENT -> IdeIcons.Hub
    StepKind.WRITING -> IdeIcons.Chat
    StepKind.WAITING -> IdeIcons.Schedule
}

private fun statusIcon(status: String): ImageVector = when (status) {
    "failed" -> IdeIcons.ErrorOutline
    "cancelled", "interrupted" -> Icons.Default.Close
    else -> Icons.Default.CheckCircle
}

private fun statusName(status: String) = when (status) {
    "running" -> uiText("Çalışıyor")
    "failed" -> uiText("Hata")
    "cancelled" -> uiText("İptal edildi")
    "interrupted" -> uiText("Kesildi")
    else -> uiText("Tamamlandı")
}

@Composable
private fun statusInk(status: String): Color = when (status) {
    "running" -> MaterialTheme.colorScheme.primary
    "failed" -> MaterialTheme.colorScheme.error
    "cancelled", "interrupted" -> IdeSemanticColors.QuotaMid
    else -> IdeSemanticColors.QuotaHigh
}
