package com.modelstudio.mobile.ui.workspace

import com.modelstudio.mobile.uiText

import androidx.compose.animation.core.RepeatMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.modelstudio.mobile.data.AgentDeskItem
import com.modelstudio.mobile.data.AgentDeskStatus
import com.modelstudio.mobile.data.ChatMessage
import com.modelstudio.mobile.data.ActiveProvider
import com.modelstudio.mobile.ui.chat.ActivityTimeline
import com.modelstudio.mobile.ui.theme.IdeIcons
import com.modelstudio.mobile.ui.theme.IdeSemanticColors
import com.modelstudio.mobile.viewmodel.IdeUiState

/**
 * Self-contained live agent movements panel designed for split-screen preview
 * inside `Projeler -> Önizleme`, allowing the user to watch live tool calls,
 * thinking steps, subagent status, and replies while interacting with the WebView.
 */
@Composable
fun SplitAgentFeedPane(
    onOpenFile: (String)->Unit,
    state: IdeUiState,
    activeAgentLabel: String = "",
    onSendPrompt: (String) -> Boolean,
    onCancelTurn: () -> Unit,
    onOpenFullChat: () -> Unit,
    onExpandOffice: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var inputText by remember { mutableStateOf("") }
    // Anchor a growing final turn at the bottom. When the user scrolls up, the
    // keyed rows stay put without a scrollToItem on every incoming token.
    val listState = key(state.activeWorkspace, state.activeSessionId) { rememberLazyListState() }
    val recentMessages = remember(state.messages) { state.messages.takeLast(30).asReversed() }

    val pulseAlpha = if (state.isSendingPrompt) {
        val transition = rememberInfiniteTransition(label = "split_feed_pulse")
        transition.animateFloat(
            initialValue = 0.35f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(tween(750), RepeatMode.Reverse),
            label = "split_feed_alpha",
        )
    } else null

    fun submitMiniPrompt() {
        val trimmed = inputText.trim()
        if (trimmed.isNotEmpty()) {
            if (onSendPrompt(trimmed)) inputText = ""
        }
    }

    val statusDotColor = when {
        state.activeProvider == ActiveProvider.AGY && !state.acpAlive -> IdeSemanticColors.QuotaLow
        state.isSendingPrompt -> IdeSemanticColors.QuotaHigh
        else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        modifier = modifier.fillMaxSize(),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // 1. Compact Header (Live status dot + model + activity + Tam Sohbet)
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .graphicsLayer { alpha = pulseAlpha?.value ?: 1f }
                                    .clip(CircleShape)
                                    .background(statusDotColor),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    Text(
                                        text = activeAgentLabel.ifBlank { state.selectedModelLabel.ifBlank { uiText("Ajan") } },
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    if (state.isSendingPrompt) {
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = IdeSemanticColors.QuotaHigh.copy(alpha = 0.16f),
                                        ) {
                                            Text(
                                                text = uiText("Canlı"),
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = IdeSemanticColors.QuotaHigh,
                                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = state.currentActivityLabel.ifBlank {
                                        if (state.isSendingPrompt) uiText("Ajan yanıt hazırlıyor...") else uiText("Hazır — değişiklikleri canlı izleyin")
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        FilledTonalButton(
                            onClick = onOpenFullChat,
                            contentPadding = PaddingValues(horizontal = 9.dp, vertical = 0.dp),
                            modifier = Modifier.height(28.dp),
                        ) {
                            Icon(IdeIcons.Chat, contentDescription = null, modifier = Modifier.size(13.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(uiText("Tam Sohbet"), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                        }
                    }

                    // 2. Compact live subagent badges (when subagents/swarm workers exist)
                    if (state.isOfficeSwarmRunning) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            state.liveOfficeDesks.forEach { desk ->
                                SplitDeskMiniBadge(
                                    desk = desk,
                                    onClick = onExpandOffice,
                                )
                            }
                        }
                    }
                }
            }

            // 3. Auto-Scrolling Live Movement & Tool Activity Feed
            if (recentMessages.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            IdeIcons.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                            modifier = Modifier.size(24.dp),
                        )
                        Text(
                            text = uiText("Ajan hareketleri burada canlı akacak"),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = uiText("Önizlemeyi izlerken aşağıdan doğrudan talimat verebilirsiniz."),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    reverseLayout = true,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.Bottom),
                ) {
                    items(recentMessages, key = { it.id }) { msg ->
                        SplitFeedMessageItem(msg, state.activeWorkspace, onOpenFile)
                    }
                }
            }

            // 4. Compact Bottom Mini-Composer (Send / Stop)
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    OutlinedTextField(
                        value = inputText,
                        onValueChange = { inputText = it },
                        placeholder = {
                            Text(
                                text = if (state.isSendingPrompt) uiText("Sıraya komut ekle...") else uiText("Ajana talimat ver..."),
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodySmall,
                        shape = RoundedCornerShape(14.dp),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { submitMiniPrompt() }),
                        modifier = Modifier.weight(1f),
                    )
                    if (state.isSendingPrompt) {
                        IconButton(
                            onClick = onCancelTurn,
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.errorContainer),
                        ) {
                            Icon(
                                IdeIcons.StopCircle,
                                contentDescription = uiText("Ajanı Durdur"),
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    val canSend = inputText.isNotBlank()
                    IconButton(
                        onClick = { submitMiniPrompt() },
                        enabled = canSend,
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(
                                if (canSend) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.surfaceContainerHighest,
                            ),
                    ) {
                        Icon(
                            IdeIcons.ArrowUpward,
                            contentDescription = uiText("Gönder"),
                            tint = if (canSend) MaterialTheme.colorScheme.onPrimary
                            else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SplitDeskMiniBadge(
    desk: AgentDeskItem,
    onClick: () -> Unit,
) {
    val statusColor = when (desk.status) {
        AgentDeskStatus.WORKING -> MaterialTheme.colorScheme.primary
        AgentDeskStatus.COMPLETED -> IdeSemanticColors.QuotaHigh
        AgentDeskStatus.ERROR -> IdeSemanticColors.QuotaLow
        AgentDeskStatus.IDLE -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = 0.75.dp,
            color = if (desk.status == AgentDeskStatus.WORKING) statusColor.copy(alpha = 0.6f)
            else MaterialTheme.colorScheme.outlineVariant,
        ),
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                if (desk.isCoordinator) Icons.Default.Star else IdeIcons.Hub,
                contentDescription = null,
                tint = statusColor,
                modifier = Modifier.size(12.dp),
            )
            Text(
                text = desk.name,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(statusColor),
            )
        }
    }
}

@Composable
private fun SplitFeedMessageItem(msg: ChatMessage, workspace:String, open:(String)->Unit) {
    if (com.modelstudio.mobile.ui.chat.hasLink(msg.text) && msg.role in setOf("user","system")) {
        com.modelstudio.mobile.ui.chat.MarkdownContent(msg.text,workspacePath=workspace,onLinkClick=open)
        return
    }
    when (msg.role) {
        "user" -> {
            if (msg.text.isNotBlank()) {
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                    Surface(
                        color = IdeSemanticColors.UserBubbleBg,
                        shape = RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp, bottomStart = 14.dp, bottomEnd = 4.dp),
                        modifier = Modifier.widthIn(max = 280.dp),
                    ) {
                        Text(
                            text = msg.text,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        )
                    }
                }
            }
        }
        "system" -> {
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text(
                        text = msg.text,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }
        }
        else -> {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                ActivityTimeline(msg, compact = true)

                // Assistant reply text
                if (msg.text.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (!msg.isStreaming && com.modelstudio.mobile.ui.chat.hasLink(msg.text)) {
                            com.modelstudio.mobile.ui.chat.MarkdownContent(msg.text,Modifier.padding(10.dp),
                                workspacePath=workspace,onLinkClick=open)
                        } else SelectionContainer {
                            Text(
                                text = msg.text.trim(),
                                style = MaterialTheme.typography.bodySmall,
                                lineHeight = 18.sp,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
