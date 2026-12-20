package com.antigravity.mobile.ui.chat

import com.antigravity.mobile.uiText

import android.app.Activity
import com.antigravity.mobile.studio.kind
import com.antigravity.mobile.studio.previewHint
import com.antigravity.mobile.studio.DocumentKind
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import com.antigravity.mobile.R
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.io.File
import com.antigravity.mobile.data.ActiveProvider
import com.antigravity.mobile.data.AgentDeskItem
import com.antigravity.mobile.data.AttachedFile
import com.antigravity.mobile.data.AttachedImage
import com.antigravity.mobile.data.ChatMessage
import com.antigravity.mobile.data.OfficeBoardMessage
import com.antigravity.mobile.data.PermissionPromptRequest
import com.antigravity.mobile.data.QueuedPromptItem
import com.antigravity.mobile.data.SlashCommandItem
import com.antigravity.mobile.data.ToolActivityItem
import com.antigravity.mobile.runtime.EmbeddedAgyRuntime
import com.antigravity.mobile.runtime.TermuxStatus
import com.antigravity.mobile.studio.Edit
import com.antigravity.mobile.ui.office.InlineAgentOfficePanel
import com.antigravity.mobile.ui.theme.IdeIcons
import com.antigravity.mobile.ui.theme.IdeSemanticColors
import com.antigravity.mobile.viewmodel.IdeUiState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    state: IdeUiState,
    draft: androidx.compose.runtime.MutableState<String>,
    onSendPrompt: (String) -> Unit,
    onCancelTurn: () -> Unit,
    onSendQueuedNow: (String) -> Unit = {},
    onCancelQueued: (String) -> Unit = {},
    onExecuteSlashCommand: (SlashCommandItem, String) -> Unit,
    onAttachImages: (List<Uri>) -> Unit,
    onRemovePendingImage: (String) -> Unit,
    onAttachFiles: (List<Uri>) -> Unit = {},
    attachmentLimit: Int? = null,
    onRemovePendingFile: (String) -> Unit = {},
    onToggleShowTokenUsage: (Boolean) -> Unit = {},
    onRespondPermission: (String?, Boolean) -> Unit,
    agentActivityLabel: String = "",
    turnStartedAtMs: Long = 0L,
    lastAgentActivityMs: Long = 0L,
    acpAlive: Boolean = true,
    onRestartEngine: () -> Unit = {},
    onStopEngine: () -> Unit = {},
    onSoftReconnectEngine: () -> Unit = {},
    onOpenPreviewUrl: (String) -> Unit = {},
    officeDesks: List<AgentDeskItem> = emptyList(),
    officeBoardMessages: List<OfficeBoardMessage> = emptyList(),
    showInlineOffice: Boolean = false,
    onToggleInlineOffice: () -> Unit = {},
    onExpandOffice: () -> Unit = {},
    onClearWorkflowBadge: () -> Unit = {},
    onOpenArtifacts: () -> Unit = {},
    onOpenMediaOrFile: (String) -> Unit = {},
    onOpenExternalFile: (String) -> Unit = {},
    onShareFile: (String) -> Unit = {},
    onSaveImageToDownloads: (ByteArray?, String?, String) -> Unit = { _, _, _ -> },
    activeProviderReady: Boolean = true,
    onSelectProvider: (ActiveProvider) -> Unit = {},
    onOpenProviderSetup: () -> Unit = {},
    onCheckAdb: () -> Unit = {},
    pendingProposals: List<Edit> = emptyList(),
    onReviewProposal: (Edit) -> Unit = {},
    onOpenBatchProposals: () -> Unit = {},
) {
    var inputText by draft
    var showSlashSheet by remember { mutableStateOf(false) }
    var lightboxImage by remember { mutableStateOf<ImagePreviewTarget?>(null) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    val showScrollToBottom by remember {
        derivedStateOf {
            val total = listState.layoutInfo.totalItemsCount
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            total > 2 && lastVisible < total - 2
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 4),
        onResult = { uris -> if (uris.isNotEmpty()) onAttachImages(uris) },
    )

    val allFilesPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
        onResult = { uris -> if (uris.isNotEmpty()) onAttachFiles(uris) },
    )

    val speechLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
        onResult = { res ->
            if (res.resultCode == Activity.RESULT_OK) {
                val spoken = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim()
                if (!spoken.isNullOrBlank()) {
                    inputText = if (inputText.isBlank()) spoken else "${inputText.trimEnd()} $spoken"
                }
            }
        },
    )

    fun launchSpeechDictation() {
        runCatching {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PROMPT, uiText("Model Studio sesli dikte (/voice)..."))
            }
            speechLauncher.launch(intent)
        }
    }

    LaunchedEffect(state.voiceDictationTrigger) {
        if (state.voiceDictationTrigger > 0) {
            launchSpeechDictation()
        }
    }

    val filteredInlineCommands = remember(inputText, state.commands) {
        if (inputText.startsWith("/") && !inputText.contains(" ")) {
            val prefix = state.commands.filter { it.command.startsWith(inputText, ignoreCase = true) }
            val sub = if (inputText.length > 1) {
                val q = inputText.removePrefix("/")
                state.commands.filter {
                    !it.command.startsWith(inputText, ignoreCase = true) &&
                        (it.command.contains(q, ignoreCase = true) || it.description.contains(q, ignoreCase = true))
                }
            } else emptyList()
            (prefix + sub).take(8)
        } else emptyList()
    }

    LaunchedEffect(state.showSlashPaletteTrigger) {
        if (state.showSlashPaletteTrigger > 0) {
            showSlashSheet = true
        }
    }

    // Allow sending even while agent is busy (it queues cleanly above the composer!)
    fun submitInput() {
        val trimmed = inputText.trim()
        if (trimmed.isNotEmpty() || state.pendingImages.isNotEmpty() || state.pendingFiles.isNotEmpty()) {
            inputText = ""
            onSendPrompt(trimmed)
        }
    }

    // Always jump directly to the bottom when switching/opening a conversation
    LaunchedEffect(state.activeSessionId, state.messages.isEmpty()) {
        if (state.messages.isNotEmpty()) {
            listState.scrollToItem(state.messages.lastIndex)
        }
    }

    // Smooth auto-scroll on new messages or streaming growth when near bottom
    val lastMsgLength = state.messages.lastOrNull()?.let { it.text.length + it.thinkingText.length + it.tools.size * 10 } ?: 0
    LaunchedEffect(state.messages.size, lastMsgLength) {
        if (state.messages.isNotEmpty()) {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            val nearBottom = state.messages.size <= 2 || lastVisible >= state.messages.lastIndex - 2
            if (nearBottom) {
                listState.scrollToItem(state.messages.lastIndex)
            }
        }
    }

    // Keep the latest message visible right above the typing box whenever the soft keyboard opens
    val imeBottom = WindowInsets.ime.getBottom(LocalDensity.current)
    LaunchedEffect(imeBottom) {
        if (imeBottom > 0 && state.messages.isNotEmpty()) {
            listState.scrollToItem(state.messages.lastIndex)
        }
    }

    Column(
        modifier = Modifier.fillMaxSize(),
    ) {
        // Subtle live progress strip ONLY while embedded Termux is extracting on first launch
        AnimatedVisibility(visible = state.termux.status == TermuxStatus.EXTRACTING) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = state.termux.message,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = "%${state.termux.progressPercent}",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    LinearProgressIndicator(
                        progress = { (state.termux.progressPercent / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)),
                    )
                }
            }
        }

        // Optional Live Token Usage Strip (toggleable from here or Settings)
        AnimatedVisibility(
            visible = state.showTokenUsage && (state.contextUsedTokens > 0L || state.sessionTotalTokens > 0L || state.contextWindowTokens > 0L),
        ) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val ctxText = buildString {
                        if (state.contextWindowTokens > 0L) {
                            val pct = ((state.contextUsedTokens * 100L) / state.contextWindowTokens.coerceAtLeast(1L)).coerceIn(0L, 100L)
                            append(uiText("Bağlam: {0} / {1} (%{2})", formatCompactTokens(state.contextUsedTokens), formatCompactTokens(state.contextWindowTokens), pct))
                        } else if (state.contextUsedTokens > 0L) {
                            append(uiText("Bağlam: {0}", formatCompactTokens(state.contextUsedTokens)))
                        }
                        if (state.sessionTotalTokens > 0L) {
                            if (isNotEmpty()) append(" • ")
                            append(uiText("Harcanan: {0} token", formatCompactTokens(state.sessionTotalTokens)))
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(
                            IdeIcons.DataUsage,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(13.dp),
                        )
                        Text(
                            text = ctxText,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(
                        onClick = { onToggleShowTokenUsage(false) },
                        modifier = Modifier.size(22.dp),
                    ) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = uiText("Token göstergesini gizle"),
                            modifier = Modifier.size(13.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        // Live Auto-Tracked Inline Agent Office Animation Strip (auto-hides while typing in split-screen so messages stay visible)
        val imeBottomPx = WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current)
        AnimatedVisibility(
            visible = showInlineOffice && officeDesks.isNotEmpty() && !(state.splitPreviewInChat && imeBottomPx > 0),
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            InlineAgentOfficePanel(
                desks = officeDesks,
                boardMessages = officeBoardMessages,
                onExpand = onExpandOffice,
                onCollapse = onToggleInlineOffice,
            )
        }

        // 1. Main Chat Area or Unified Model Studio Welcome Screen
        if (state.messages.isEmpty()) {
            val welcomeAccount = when (state.activeProvider) {
                ActiveProvider.AGY -> state.quota.user.name
                ActiveProvider.CODEX -> state.providerQuotas[ActiveProvider.CODEX]?.account?.substringBefore('@').orEmpty()
                ActiveProvider.CLAUDE -> state.providerQuotas[ActiveProvider.CLAUDE]?.account?.substringBefore('@').orEmpty()
                ActiveProvider.OPENCODE, ActiveProvider.TEAM -> ""
            }
            WelcomeEmptyState(
                workspaceName = state.activeWorkspace.substringAfterLast('/').ifBlank { uiText("Yerel Projeler") },
                userName = welcomeAccount,
                activeProvider = state.activeProvider,
                activeProviderReady = activeProviderReady,
                onSelectProvider = onSelectProvider,
                onOpenProviderSetup = onOpenProviderSetup,
                adbGranted = state.privilege.pcAdbGranted,
                wideAccess = (state.config.settings.toolPermission == "always-proceed" &&
                    (state.config.settings.allowNonWorkspaceAccess as? kotlinx.serialization.json.JsonPrimitive)?.content == "true") ||
                    state.codexSandboxMode == "danger-full-access" || state.claudePermissionMode == "bypassPermissions",
                onCheckAdb = onCheckAdb,
                onPickSuggestion = { prompt -> onSendPrompt(prompt) },
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
        } else {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.Bottom),
                ) {
                    items(state.messages, key = { it.id }) { msg ->
                        when (msg.role) {
                            "user" -> UserMessageBubble(
                                msg = msg,
                                onPreviewImage = { lightboxImage = it },
                                onOpenFile = onOpenMediaOrFile,
                            )
                            "system" -> SystemMessagePill(msg.text,onOpenMediaOrFile)
                            else -> AssistantTurnView(
                                msg = msg,
                                activeWorkspace = state.activeWorkspace,
                                showTokenUsage = state.showTokenUsage,
                                onOpenPreviewUrl = onOpenPreviewUrl,
                                onOpenMediaOrFile = onOpenMediaOrFile,
                                onOpenExternalFile = onOpenExternalFile,
                                onShareFile = onShareFile,
                                onPreviewImage = { lightboxImage = it },
                            )
                        }
                    }
                    val lastAssistant = state.messages.lastOrNull { it.role == "assistant" && !it.isStreaming && it.text.isNotBlank() }
                    val quickOptions = if (!state.isSendingPrompt && lastAssistant != null) {
                        extractQuickReplyOptions(lastAssistant.text, state.activeWorkflowBadge)
                    } else {
                        emptyList()
                    }
                    if (lastAssistant != null && quickOptions.isNotEmpty()) {
                        item(key = "quick_replies_${lastAssistant.id}") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                quickOptions.forEach { (label, payload) ->
                                    AssistChip(
                                        onClick = {
                                            if (payload == "__OPEN_ARTIFACTS__") {
                                                onOpenArtifacts()
                                            } else {
                                                onSendPrompt(payload)
                                            }
                                        },
                                        label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                                    )
                                }
                            }
                        }
                    }
                }

                androidx.compose.animation.AnimatedVisibility(
                    visible = showScrollToBottom,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 10.dp),
                ) {
                    SmallFloatingActionButton(
                        onClick = {
                            scope.launch {
                                if (state.messages.isNotEmpty()) {
                                    listState.animateScrollToItem(state.messages.lastIndex)
                                }
                            }
                        },
                        shape = CircleShape,
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                    ) {
                        Icon(
                            Icons.Default.KeyboardArrowDown,
                            contentDescription = uiText("En alta in"),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }

        // 2. Inline / slash command autocomplete overlay
        AnimatedVisibility(visible = filteredInlineCommands.isNotEmpty()) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp),
            ) {
                Column {
                    filteredInlineCommands.forEachIndexed { idx, cmd ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (cmd.hasArgs) {
                                        inputText = "${cmd.command} "
                                    } else {
                                        inputText = ""
                                        onExecuteSlashCommand(cmd, "")
                                    }
                                }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(cmd.command, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium)
                                Text(uiText(cmd.description), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Text(uiText(cmd.category), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        }
                        if (idx < filteredInlineCommands.lastIndex) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        }
                    }
                }
            }
        }

        // 3. Queued Messages Waiting Above Composer (user can Send Now or Cancel!)
        AnimatedVisibility(visible = state.queuedPrompts.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                state.queuedPrompts.forEach { queued ->
                    QueuedPromptBanner(
                        item = queued,
                        agentBusy = state.isSendingPrompt,
                        onSendNow = { onSendQueuedNow(queued.id) },
                        onCancel = { onCancelQueued(queued.id) },
                    )
                }
            }
        }

        if (attachmentLimit != null || state.pendingFiles.isNotEmpty()) {
            val used = state.pendingFiles.filter { it.kind()==DocumentKind.TEXT }.sumOf { it.sizeBytes }
            val onlyDocs = state.pendingFiles.isNotEmpty() && state.pendingFiles.none { it.kind()==DocumentKind.TEXT }
            val hint = when {
                onlyDocs && attachmentLimit != null && state.pendingFiles.none { it.kind()==DocumentKind.PDF } ->
                    uiText("Belge önizlemesi · Tam dosyayı incelemek için yerel CLI seçin.")
                onlyDocs && attachmentLimit != null -> uiText("PDF ve fotoğraflar toplam 4 görsel alanını paylaşır. Ekipte bellek için en fazla 18 MB.")
                else -> when (attachmentLimit) {
                com.antigravity.mobile.studio.TEAM_TEXT_BYTES -> com.antigravity.mobile.studio.TEAM_FILE_HINT + uiText(" Bellek için toplam 4 görsel, en fazla 18 MB.")
                com.antigravity.mobile.studio.API_TEXT_BYTES -> com.antigravity.mobile.studio.API_FILE_HINT
                else -> uiText("Yerel dosya yolu paylaşılır.")
                }
            }
            Column(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=3.dp)) {
                Text(if (state.pendingFiles.isEmpty()) hint else uiText("{0}/8 dosya · {1} · {2}", state.pendingFiles.size, formatCompactBytes(state.pendingFiles.sumOf { it.sizeBytes }), hint),
                    style=MaterialTheme.typography.labelSmall, color=MaterialTheme.colorScheme.onSurfaceVariant)
                if (attachmentLimit != null && used > attachmentLimit) {
                    Text(if (attachmentLimit == com.antigravity.mobile.studio.TEAM_TEXT_BYTES)
                        uiText("Metnin başlangıcı paylaşılacak. Tam dosya için yerel CLI seçin.")
                        else uiText("Metin API sınırını aşıyor. Daha az dosya veya yerel CLI seçin."),
                        style=MaterialTheme.typography.labelSmall, color=MaterialTheme.colorScheme.primary)
                }
                if (used > 0 && attachmentLimit != null) LinearProgressIndicator(
                    progress = { (used.toFloat()/attachmentLimit).coerceIn(0f,1f) },
                    modifier = Modifier.fillMaxWidth().height(3.dp))
            }
        }

        // 3.5 Pending Image & File Attachments Strip
        AnimatedVisibility(visible = state.pendingImages.isNotEmpty() || state.pendingFiles.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                state.pendingImages.forEach { img ->
                    PendingImageThumbnail(
                        image = img,
                        onRemove = { onRemovePendingImage(img.id) },
                    )
                }
                state.pendingFiles.forEach { file ->
                    PendingFileChip(
                        file = file,
                        preview = attachmentLimit != null,
                        onOpen = { onOpenMediaOrFile(file.localPath) },
                        onRemove = { onRemovePendingFile(file.id) },
                    )
                }
            }
        }

        // 3.8 Live Agent Activity & Stall Detection Bar (visible while agent is working or engine stopped)
        AnimatedVisibility(
            visible = state.activeWorkflowBadge.isNotBlank(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = uiText("Aktif Mod: {0}", state.activeWorkflowBadge),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Icon(
                            Icons.Default.Close,
                            contentDescription = uiText("Modu Temizle"),
                            modifier = Modifier.size(14.dp).clickable { onClearWorkflowBadge() },
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }

        // 3.7 Pending File Proposals from Multi-Agent Team Mode
        AnimatedVisibility(visible = pendingProposals.isNotEmpty()) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = uiText("Bekleyen Dosya Önerileri ({0})", pendingProposals.size),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        if (pendingProposals.size > 1) {
                            TextButton(
                                onClick = onOpenBatchProposals,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                modifier = Modifier.height(28.dp),
                            ) {
                                Text(uiText("Birlikte Kaydet"), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        pendingProposals.forEach { edit ->
                            AssistChip(
                                onClick = { onReviewProposal(edit) },
                                label = { Text("${edit.by} · ${edit.path}", style = MaterialTheme.typography.labelSmall) },
                            )
                        }
                    }
                }
            }
        }

        val showAcpStoppedWarning = state.activeProvider == ActiveProvider.AGY && state.authenticated && !acpAlive
        AnimatedVisibility(
            visible = state.isSendingPrompt || showAcpStoppedWarning,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            AgentActivityStatusStrip(
                isSendingPrompt = state.isSendingPrompt,
                agentActivityLabel = agentActivityLabel,
                turnStartedAtMs = turnStartedAtMs,
                lastAgentActivityMs = lastAgentActivityMs,
                acpAlive = if (state.activeProvider == ActiveProvider.AGY) acpAlive else true,
                onCancelTurn = onCancelTurn,
                onRestartEngine = onRestartEngine,
                onStopEngine = onStopEngine,
                onSoftReconnectEngine = onSoftReconnectEngine,
            )
        }

        // 4. Floating Pill Composer (All Files + Photos + Slash + Queue-friendly Send + Stop!)
        Surface(
            color = IdeSemanticColors.ComposerBg,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            shape = RoundedCornerShape(26.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 4.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                // Universal All-Files Attach button (PDF, code, zip, apk, txt, images, etc.)
                IconButton(
                    onClick = { allFilesPickerLauncher.launch(arrayOf("*/*")) },
                    modifier = Modifier.size(38.dp),
                ) {
                    Icon(
                        Icons.Default.Add,
                        contentDescription = uiText("Herhangi Bir Dosya Ekle"),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp),
                    )
                }

                // Image quick-picker button
                IconButton(
                    onClick = {
                        photoPickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    modifier = Modifier.size(38.dp),
                ) {
                    Icon(
                        IdeIcons.AddPhotoAlternate,
                        contentDescription = uiText("Görsel Ekle"),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }

                // Slash command palette button
                IconButton(
                    onClick = { showSlashSheet = true },
                    modifier = Modifier.size(38.dp),
                ) {
                    Icon(
                        IdeIcons.AutoAwesome,
                        contentDescription = uiText("Slash Komutları"),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(19.dp),
                    )
                }

                // Voice dictation button (/voice)
                IconButton(
                    onClick = { launchSpeechDictation() },
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(
                        IdeIcons.Mic,
                        contentDescription = uiText("Sesli Dikte (/voice)"),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }

                // Clean borderless input field with hardware + soft-keyboard Enter-to-Send
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 42.dp, max = 132.dp)
                        .padding(horizontal = 4.dp, vertical = 10.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (inputText.isEmpty()) {
                        val placeholderText = when {
                            state.isSendingPrompt -> uiText("Sıraya mesaj ekle...")
                            state.activeProvider == ActiveProvider.OPENCODE -> uiText("OpenCode’a sor...")
                            state.activeProvider == ActiveProvider.CODEX -> uiText("Codex'e sor...")
                            state.activeProvider == ActiveProvider.CLAUDE -> uiText("Claude'a sor...")
                            state.activeProvider == ActiveProvider.AGY -> uiText("Antigravity'ye sor...")
                            else -> uiText("Ortak Ekibe görev ver...")
                        }
                        Text(
                            text = placeholderText,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        )
                    }
                    BasicTextField(
                        value = inputText,
                        onValueChange = { updated ->
                            // Soft keyboards in multiline fields often insert a single trailing '\n' on Enter
                            if (updated.length == inputText.length + 1 &&
                                updated.endsWith("\n") &&
                                updated.dropLast(1) == inputText
                            ) {
                                submitInput()
                            } else {
                                inputText = updated
                            }
                        },
                        textStyle = MaterialTheme.typography.bodyLarge.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        keyboardOptions = KeyboardOptions(
                            imeAction = ImeAction.Send,
                            capitalization = KeyboardCapitalization.Sentences,
                        ),
                        keyboardActions = KeyboardActions(
                            onSend = { submitInput() },
                        ),
                        maxLines = 5,
                        modifier = Modifier
                            .fillMaxWidth()
                            .onPreviewKeyEvent { ev ->
                                if (ev.type == KeyEventType.KeyDown &&
                                    (ev.key == Key.Enter || ev.key == Key.NumPadEnter) &&
                                    !ev.isShiftPressed
                                ) {
                                    submitInput()
                                    true
                                } else {
                                    false
                                }
                            },
                    )
                }

                // Always allow Send (queues above composer while agent is busy) + Stop button when busy
                val canSend = inputText.isNotBlank() || state.pendingImages.isNotEmpty() || state.pendingFiles.isNotEmpty()
                if (state.isSendingPrompt) {
                    IconButton(
                        onClick = onCancelTurn,
                        modifier = Modifier
                            .padding(bottom = 2.dp)
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.errorContainer),
                    ) {
                        Icon(
                            IdeIcons.Stop,
                            contentDescription = uiText("Ajanı Durdur"),
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Spacer(Modifier.width(2.dp))
                }
                IconButton(
                    onClick = { submitInput() },
                    enabled = canSend,
                    modifier = Modifier
                        .padding(bottom = 2.dp)
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(
                            if (canSend) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.surfaceContainerHighest
                        ),
                ) {
                    Icon(
                        IdeIcons.ArrowUpward,
                        contentDescription = if (state.isSendingPrompt) uiText("Sıraya Ekle") else uiText("Gönder"),
                        tint = if (canSend) MaterialTheme.colorScheme.onPrimary
                        else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }

    if (showSlashSheet) {
        ModalBottomSheet(onDismissRequest = { showSlashSheet = false }) {
            SlashCommandPaletteSheet(
                commands = state.commands,
                onSelect = { cmd ->
                    showSlashSheet = false
                    val prefillInPalette = cmd.hasArgs && (
                        cmd.uiAction == "send_prompt" ||
                            cmd.command in setOf("/rename", "/effort", "/mode", "/git", "/termux")
                        )
                    if (prefillInPalette) {
                        inputText = "${cmd.command} "
                    } else {
                        onExecuteSlashCommand(cmd, "")
                    }
                },
            )
        }
    }

    state.pendingPermission?.let { req ->
        ModalBottomSheet(onDismissRequest = { onRespondPermission(null, true) }) {
            PermissionApprovalSheet(
                request = req,
                onChoose = onRespondPermission,
            )
        }
    }

    lightboxImage?.let { target ->
        ImageLightboxDialog(
            target = target,
            onSaveToDownloads = onSaveImageToDownloads,
            onOpenExternal = onOpenExternalFile,
            onShare = onShareFile,
            onDismiss = { lightboxImage = null },
        )
    }
}

@Composable
private fun WelcomeEmptyState(
    workspaceName: String,
    userName: String,
    activeProvider: ActiveProvider,
    activeProviderReady: Boolean,
    onSelectProvider: (ActiveProvider) -> Unit,
    onOpenProviderSetup: () -> Unit,
    adbGranted: Boolean,
    wideAccess: Boolean,
    onCheckAdb: () -> Unit,
    onPickSuggestion: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val suggestions = remember(activeProvider, com.antigravity.mobile.UiLanguage.current) {
        listOf(
            Triple(uiText("Projeyi İncele"), uiText("Bu çalışma alanındaki dosyaları ve mimariyi özetle"), IdeIcons.Code),
            Triple(uiText("Hata Ayıkla"), uiText("Projedeki olası hataları bul ve düzelt"), IdeIcons.BugReport),
            Triple(uiText("Plan Oluştur"), uiText("/plan Yeni bir özellik için adım adım plan yap"), Icons.Default.Build),
            Triple(uiText("Kod İncelemesi"), "/review", IdeIcons.Security),
        )
    }

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = Color(0xFF0B0C10),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
            modifier = Modifier.size(62.dp),
        ) {
            Image(
                painter = painterResource(R.drawable.model_studio_logo),
                contentDescription = "Model Studio",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Spacer(Modifier.height(14.dp))
        Text(
            text = if (userName.isNotBlank()) uiText("Merhaba {0}", userName) else "Model Studio",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
        )
        com.antigravity.mobile.ui.auth.AuthorCredit()
        com.antigravity.mobile.ui.auth.StartControls(adbGranted, onCheckAdb)
        if (wideAccess && !activeProviderReady) {
            Text(uiText("Bazı ajanlar onay istemeden proje dışındaki dosyaları değiştirebilir. İzinleri Ayarlar bölümünden daraltabilirsiniz."),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.padding(bottom = 8.dp))
        }
        Text(
            text = uiText("Codex, Claude, Antigravity ve OpenCode ile sohbet edin."),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(IdeIcons.FolderOpen, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                Text(workspaceName, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        Spacer(Modifier.height(16.dp))

        // Quick 4-way Provider Switcher Chips
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ActiveProvider.entries.forEach { prov ->
                FilterChip(
                    selected = activeProvider == prov,
                    onClick = { onSelectProvider(prov) },
                    label = { Text(prov.title, style = MaterialTheme.typography.labelMedium) },
                )
            }
        }

        if (!activeProviderReady) {
            Spacer(Modifier.height(8.dp))
            FilledTonalButton(onClick = onOpenProviderSetup) {
                Text(uiText("{0} Bağlantısını Kur / Giriş Yap", activeProvider.title))
            }
        }

        Spacer(Modifier.height(20.dp))

        // 2x2 Suggestion Grid
        Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            suggestions.chunked(2).forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    rowItems.forEach { (title, prompt, icon) ->
                        SuggestionCard(
                            title = title,
                            icon = icon,
                            onClick = { onPickSuggestion(prompt) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SuggestionCard(
    title: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun UserMessageBubble(
    msg: ChatMessage,
    onPreviewImage: (ImagePreviewTarget) -> Unit = {},
    onOpenFile: (String) -> Unit = {},
) {
    val clipboard = LocalClipboardManager.current
    var copiedUserMsg by remember(msg.id) { mutableStateOf(false) }

    LaunchedEffect(copiedUserMsg) {
        if (copiedUserMsg) {
            delay(2000L)
            copiedUserMsg = false
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (msg.images.isNotEmpty()) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.horizontalScroll(rememberScrollState()),
            ) {
                msg.images.forEach { img ->
                    val bmp = remember(img.id) {
                        BitmapFactory.decodeByteArray(img.previewBytes, 0, img.previewBytes.size)?.asImageBitmap()
                    }
                    if (bmp != null) {
                        Image(
                            bitmap = bmp,
                            contentDescription = img.displayName,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(120.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .clickable {
                                    onPreviewImage(ImagePreviewTarget(title = img.displayName, bytes = img.previewBytes))
                                },
                        )
                    }
                }
            }
        }

        if (msg.files.isNotEmpty()) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.horizontalScroll(rememberScrollState()),
            ) {
                msg.files.forEach { f ->
                    Surface(
                        onClick = { onOpenFile(f.localPath) },
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                IdeIcons.Description,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = f.displayName,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.widthIn(max = 160.dp),
                            )
                        }
                    }
                }
            }
        }

        val displayText = remember(msg.text) {
            EmbeddedAgyRuntime.sanitizeUserDisplayText(msg.text).ifBlank { msg.text.trim() }
        }
        if (displayText.isNotBlank()) {
            Surface(
                color = IdeSemanticColors.UserBubbleBg,
                shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 6.dp),
                modifier = Modifier.widthIn(max = 310.dp),
            ) {
                if (hasLink(displayText)) {
                    MarkdownContent(displayText,modifier=Modifier.padding(horizontal=15.dp,vertical=11.dp),onLinkClick=onOpenFile)
                } else SelectionContainer {
                    Text(
                        text = displayText,
                        style = MaterialTheme.typography.bodyLarge,
                        lineHeight = 22.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 15.dp, vertical = 11.dp),
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (copiedUserMsg) {
                    Text(
                        text = uiText("Kopyalandı"),
                        style = MaterialTheme.typography.labelSmall,
                        color = IdeSemanticColors.QuotaHigh,
                    )
                }
                IconButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(displayText))
                        copiedUserMsg = true
                    },
                    modifier = Modifier.size(28.dp),
                ) {
                    Icon(
                        if (copiedUserMsg) Icons.Default.Check else IdeIcons.ContentCopy,
                        contentDescription = uiText("Mesajı Kopyala"),
                        modifier = Modifier.size(15.dp),
                        tint = if (copiedUserMsg) IdeSemanticColors.QuotaHigh else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                    )
                }
            }
        }
    }
}

@Composable
private fun SystemMessagePill(text: String, open: (String)->Unit) {
    val hasMarkdown = hasLink(text) || text.contains("**") || text.contains("`") || text.contains("\n- ")
    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer,
            shape = RoundedCornerShape(16.dp),
            modifier = if (hasMarkdown) Modifier.fillMaxWidth() else Modifier,
        ) {
            if (hasMarkdown) {
                Box(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                    MarkdownContent(markdown = text, onLinkClick = open)
                }
            } else {
                Text(
                    text = text,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
    }
}

private val LOCALHOST_URL_REGEX = Regex(
    """https?://(?:localhost|127\.0\.0\.1)(?::\d+)?(?:/[^\s)\]`"'<>]*)?""",
    RegexOption.IGNORE_CASE,
)

private fun extractLocalPreviewUrl(text: String): String? {
    val raw = LOCALHOST_URL_REGEX.find(text)?.value ?: return null
    return raw.trimEnd('.', ',', ';', '!', '?', ':', ')')
}

@Composable
private fun AssistantTurnView(
    msg: ChatMessage,
    activeWorkspace: String = "",
    showTokenUsage: Boolean = true,
    onOpenPreviewUrl: (String) -> Unit = {},
    onOpenMediaOrFile: (String) -> Unit = {},
    onOpenExternalFile: (String) -> Unit = {},
    onShareFile: (String) -> Unit = {},
    onPreviewImage: (ImagePreviewTarget) -> Unit = {},
) {
    val clipboard = LocalClipboardManager.current
    var copiedReply by remember { mutableStateOf(false) }
    val detectedLocalUrl = remember(msg.text) {
        if (msg.text.contains("localhost", ignoreCase = true) || msg.text.contains("127.0.0.1")) {
            extractLocalPreviewUrl(msg.text)
        } else null
    }
    val localFilesDir = androidx.compose.ui.platform.LocalContext.current.filesDir
    val detectedMedia by produceState(ExtractedLocalMedia(emptyList(),emptyList()),msg.text,activeWorkspace,msg.isStreaming) {
        if (!msg.isStreaming) value=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            extractMentionedLocalMedia(msg.text,activeWorkspace,localFilesDir)
        }
    }

    LaunchedEffect(copiedReply) {
        if (copiedReply) {
            delay(1800)
            copiedReply = false
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (msg.providerLabel.isNotBlank()) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Text(
                    text = msg.providerLabel,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        }

        // 1. Collapsible "Düşünüyor..." Pill (collapsed by default!)
        if (msg.isThinkingActive || msg.thinkingText.isNotBlank()) {
            ThinkingDisclosurePill(
                thinkingText = msg.thinkingText,
                isActive = msg.isThinkingActive,
                startedAtMs = msg.thinkingStartedAtMs,
                durationMs = msg.thinkingDurationMs,
            )
        }

        // 2. Compact Collapsible Tool Activity Chips
        if (msg.tools.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                msg.tools.forEach { tool ->
                    ToolActivityChip(tool)
                }
            }
        }

        // 2.5 Images sent directly via ACP image chunks
        if (msg.images.isNotEmpty()) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.horizontalScroll(rememberScrollState()),
            ) {
                msg.images.forEach { img ->
                    val bmp = remember(img.id) {
                        BitmapFactory.decodeByteArray(img.previewBytes, 0, img.previewBytes.size)?.asImageBitmap()
                    }
                    if (bmp != null) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier
                                .widthIn(max = 260.dp)
                                .heightIn(max = 220.dp)
                                .clickable {
                                    onPreviewImage(ImagePreviewTarget(title = img.displayName, bytes = img.previewBytes))
                                },
                        ) {
                            Image(
                                bitmap = bmp,
                                contentDescription = img.displayName,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }
            }
        }

        // 3. Main Assistant Response (Rich Markdown, clickable links + inline Markdown images)
        if (msg.text.isNotBlank()) {
            MarkdownContent(
                markdown = msg.text,
                modifier = Modifier.fillMaxWidth(),
                workspacePath = activeWorkspace,
                onLinkClick = onOpenMediaOrFile,
                onImageClick = { alt, path ->
                    onPreviewImage(ImagePreviewTarget(title = alt, filePath = path))
                },
            )
        }

        // 3.2 Auto-detected local image previews mentioned in text/tool paths (outside ![alt](src))
        if (detectedMedia.images.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                detectedMedia.images.forEach { imgFile ->
                    val bmp = remember(imgFile.absolutePath) {
                        runCatching {
                            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            BitmapFactory.decodeFile(imgFile.absolutePath, opts)
                            val maxDim = maxOf(opts.outWidth, opts.outHeight)
                            val sample = if (maxDim > 1200) (maxDim / 1200).coerceAtLeast(1) else 1
                            BitmapFactory.decodeFile(
                                imgFile.absolutePath,
                                BitmapFactory.Options().apply { inSampleSize = sample },
                            )?.asImageBitmap()
                        }.getOrNull()
                    }
                    if (bmp != null) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onPreviewImage(ImagePreviewTarget(title = imgFile.name, filePath = imgFile.absolutePath))
                                },
                        ) {
                            Column {
                                Image(
                                    bitmap = bmp,
                                    contentDescription = imgFile.name,
                                    contentScale = ContentScale.FillWidth,
                                    modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp),
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = imgFile.name,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text(
                                            text = uiText("Önizle"),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        Text(
                                            text = uiText("Dışta Aç"),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.secondary,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.clickable { onOpenExternalFile(imgFile.absolutePath) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 3.3 Auto-detected local non-image files (PDF, APK, code, HTML, video, etc.)
        if (detectedMedia.files.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                detectedMedia.files.forEach { f ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                IdeIcons.Description,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = f.name,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.widthIn(max = 140.dp).clickable { onOpenMediaOrFile(f.absolutePath) },
                            )
                            TextButton(
                                onClick = { onOpenMediaOrFile(f.absolutePath) },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                modifier = Modifier.heightIn(min=48.dp),
                            ) {
                                Text(uiText("Aç"), style = MaterialTheme.typography.labelSmall)
                            }
                            TextButton(
                                onClick = { onShareFile(f.absolutePath) },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                modifier = Modifier.heightIn(min=48.dp),
                            ) {
                                Text(uiText("Paylaş"), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        }

        // 3.5 1-tap Localhost Preview Chip when reply mentions http://localhost:... or http://127.0.0.1:...
        if (detectedLocalUrl != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalButton(
                    onClick = { onOpenPreviewUrl(detectedLocalUrl) },
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    modifier = Modifier.height(32.dp),
                ) {
                    Icon(
                        IdeIcons.Visibility,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = uiText("Önizlemede Aç"),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Text(
                    text = detectedLocalUrl,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
        }

        // 4. Subtle Copy Action Row on completed responses
        if (!msg.isStreaming && msg.text.isNotBlank()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                IconButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(msg.text))
                        copiedReply = true
                    },
                    modifier = Modifier.size(32.dp),
                ) {
                    Icon(
                        if (copiedReply) Icons.Default.Check else IdeIcons.ContentCopy,
                        contentDescription = uiText("Yanıtı Kopyala"),
                        modifier = Modifier.size(16.dp),
                        tint = if (copiedReply) IdeSemanticColors.QuotaHigh else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (copiedReply) {
                    Text(uiText("Kopyalandı"), style = MaterialTheme.typography.labelSmall, color = IdeSemanticColors.QuotaHigh)
                }
                if (showTokenUsage && msg.totalTokens > 0L) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = uiText("{0} token", formatCompactTokens(msg.totalTokens)),
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                    )
                }
            }
        }
    }
}

@Composable
private fun ThinkingDisclosurePill(
    thinkingText: String,
    isActive: Boolean,
    startedAtMs: Long,
    durationMs: Long,
) {
    var expanded by remember { mutableStateOf(false) }
    var elapsedSec by remember(startedAtMs, durationMs) {
        mutableLongStateOf((durationMs / 1000L).coerceAtLeast(0L))
    }

    LaunchedEffect(isActive, startedAtMs) {
        if (isActive && startedAtMs > 0L) {
            while (true) {
                elapsedSec = ((System.currentTimeMillis() - startedAtMs) / 1000L).coerceAtLeast(0L)
                delay(500)
            }
        } else {
            elapsedSec = (durationMs / 1000L).coerceAtLeast(0L)
        }
    }

    val pulseAlpha = if (isActive) {
        val transition = rememberInfiniteTransition(label = "think_pulse")
        transition.animateFloat(
            initialValue = 0.45f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(tween(750), RepeatMode.Reverse),
            label = "think_alpha",
        ).value
    } else 1f

    val label = when {
        isActive && elapsedSec > 0 -> uiText("Düşünüyor... ({0}s)", elapsedSec)
        isActive -> uiText("Düşünüyor...")
        elapsedSec > 0 -> uiText("Düşünme adımları ({0}s)", elapsedSec)
        else -> uiText("Düşünme adımları")
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Surface(
            onClick = { if (thinkingText.isNotBlank()) expanded = !expanded },
            shape = RoundedCornerShape(14.dp),
            color = IdeSemanticColors.ThinkingBg,
            border = BorderStroke(1.dp, IdeSemanticColors.ThinkingBorder),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    IdeIcons.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(15.dp).alpha(pulseAlpha),
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.alpha(if (isActive) pulseAlpha else 1f),
                )
                if (thinkingText.isNotBlank()) {
                    Icon(
                        if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                        contentDescription = if (expanded) uiText("Gizle") else uiText("Düşünme adımlarını göster"),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = expanded && thinkingText.isNotBlank(),
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = IdeSemanticColors.ThinkingBg,
                border = BorderStroke(1.dp, IdeSemanticColors.ThinkingBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = thinkingText.trim(),
                    style = MaterialTheme.typography.bodySmall,
                    lineHeight = 19.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }
    }
}

@Composable
private fun ToolActivityChip(tool: ToolActivityItem) {
    var expanded by remember(tool.id) { mutableStateOf(false) }
    val isSubagent = tool.id.startsWith("team-sub-") || tool.title.startsWith("Alt Ajan")

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Surface(
            onClick = { if (tool.detail.isNotBlank()) expanded = !expanded },
            shape = RoundedCornerShape(12.dp),
            color = if (isSubagent) MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
            else MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(
                1.dp,
                if (isSubagent) MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)
                else MaterialTheme.colorScheme.outlineVariant,
            ),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when (tool.status) {
                    "running" -> CircularProgressIndicator(
                        modifier = Modifier.size(13.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    "failed" -> Icon(
                        IdeIcons.ErrorOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(15.dp),
                    )
                    "cancelled" -> Icon(
                        Icons.Default.Close,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(15.dp),
                    )
                    else -> Icon(
                        if (isSubagent) IdeIcons.Pets else Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = IdeSemanticColors.QuotaHigh,
                        modifier = Modifier.size(15.dp),
                    )
                }
                Text(
                    text = tool.title,
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (tool.detail.isNotBlank()) {
                    Icon(
                        if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }
        }

        AnimatedVisibility(visible = expanded && tool.detail.isNotBlank()) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = IdeSemanticColors.CodeSurface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = tool.detail,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = androidx.compose.ui.graphics.Color(0xFFCBD5E1),
                    modifier = Modifier.padding(10.dp),
                )
            }
        }
    }
}

@Composable
private fun AgentActivityStatusStrip(
    isSendingPrompt: Boolean,
    agentActivityLabel: String,
    turnStartedAtMs: Long,
    lastAgentActivityMs: Long,
    acpAlive: Boolean,
    onCancelTurn: () -> Unit,
    onRestartEngine: () -> Unit,
    onStopEngine: () -> Unit,
    onSoftReconnectEngine: () -> Unit,
) {
    val fallbackStartMs = remember(isSendingPrompt) {
        if (isSendingPrompt) System.currentTimeMillis() else 0L
    }
    var nowMs by remember(isSendingPrompt) { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(isSendingPrompt, turnStartedAtMs, lastAgentActivityMs) {
        while (isSendingPrompt) {
            nowMs = System.currentTimeMillis()
            delay(1000L)
        }
    }

    val effectiveStartMs = if (turnStartedAtMs > 0L) turnStartedAtMs else fallbackStartMs
    val effectiveLastActivityMs = if (lastAgentActivityMs > 0L) lastAgentActivityMs else effectiveStartMs
    val totalElapsedSec = if (isSendingPrompt) ((nowMs - effectiveStartMs) / 1000L).coerceAtLeast(0L) else 0L
    val idleSec = if (isSendingPrompt) ((nowMs - effectiveLastActivityMs) / 1000L).coerceAtLeast(0L) else 0L
    val isStalled = (isSendingPrompt && idleSec >= 90L) || !acpAlive

    val pulseTransition = rememberInfiniteTransition(label = "agent_activity_pulse")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(tween(750), RepeatMode.Reverse),
        label = "agent_activity_alpha",
    )

    val containerColor = when {
        !acpAlive -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f)
        isSendingPrompt && idleSec >= 90L -> IdeSemanticColors.QuotaMid.copy(alpha = 0.14f)
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val borderColor = when {
        !acpAlive -> MaterialTheme.colorScheme.error.copy(alpha = 0.65f)
        isSendingPrompt && idleSec >= 90L -> IdeSemanticColors.QuotaMid.copy(alpha = 0.55f)
        else -> MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
    }
    val accentColor = when {
        !acpAlive -> MaterialTheme.colorScheme.error
        isSendingPrompt && idleSec >= 90L -> IdeSemanticColors.QuotaMid
        else -> MaterialTheme.colorScheme.primary
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .alpha(if (isSendingPrompt) pulseAlpha else 1f)
                        .clip(CircleShape)
                        .background(accentColor),
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(
                        text = when {
                            !acpAlive && !isSendingPrompt -> uiText("ACP motoru durduruldu")
                            isStalled -> uiText("Ajan yanıtı gecikiyor ({0}s)", idleSec)
                            else -> agentActivityLabel.ifBlank { uiText("Ajan yanıt hazırlıyor...") }
                        },
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isStalled) accentColor else MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (isSendingPrompt) {
                        Text(
                            text = uiText("Toplam: {0}s • Son aktivite: {1}s önce", totalElapsedSec, idleSec),
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (!acpAlive && !isSendingPrompt) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilledTonalButton(
                        onClick = onSoftReconnectEngine,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
                        modifier = Modifier.height(30.dp),
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(uiText("Motoru Başlat"), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    }
                }
            } else if (isStalled) {
                Text(
                    text = uiText("⚠ İndirme, paket kurma veya derleme gibi adımlar uzun sürebilir. Ajanın çalışıp çalışmadığını kontrol etmeden durdurmayınız."),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FilledTonalButton(
                        onClick = onSoftReconnectEngine,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                        modifier = Modifier.height(30.dp),
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(uiText("Durdurmadan Yenile"), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    }
                    FilledTonalButton(
                        onClick = onCancelTurn,
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.error,
                        ),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                        modifier = Modifier.height(30.dp),
                    ) {
                        Icon(IdeIcons.StopCircle, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(uiText("Görevi Durdur"), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = onStopEngine,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                        modifier = Modifier.height(30.dp),
                    ) {
                        Icon(IdeIcons.Stop, contentDescription = null, modifier = Modifier.size(13.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(uiText("Motoru Durdur"), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = onRestartEngine,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                        modifier = Modifier.height(30.dp),
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(13.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(uiText("Yeniden Başlat"), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun QueuedPromptBanner(
    item: QueuedPromptItem,
    agentBusy: Boolean,
    onSendNow: () -> Unit,
    onCancel: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = if (agentBusy) uiText("Sırada bekliyor") else uiText("Gönderime hazır"),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    val attachCount = item.images.size + item.files.size
                    if (attachCount > 0) {
                        Text(
                            text = uiText("• {0} ek", attachCount),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Text(
                    text = item.text.ifBlank { uiText("(Ekli dosya/görsel)") },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            FilledTonalButton(
                onClick = onSendNow,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                modifier = Modifier.height(32.dp),
            ) {
                Text(if (agentBusy) uiText("Öne al") else uiText("Gönder"), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
            }
            IconButton(
                onClick = onCancel,
                modifier = Modifier.size(28.dp),
            ) {
                Icon(
                    Icons.Default.Close,
                    contentDescription = uiText("İptal Et"),
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun PendingFileChip(
    file: AttachedFile,
    preview: Boolean,
    onOpen: () -> Unit,
    onRemove: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                IdeIcons.Description,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp),
            )
            Column(Modifier.clickable(onClick = onOpen)) {
                Text(
                    text = file.displayName,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 130.dp),
                )
                Text(
                    text = (if (preview) file.previewHint() else file.kind().title) + " · " + formatCompactBytes(file.sizeBytes),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = onRemove, modifier = Modifier.size(24.dp)) {
                Icon(Icons.Default.Close, contentDescription = uiText("Kaldır"), modifier = Modifier.size(14.dp))
            }
        }
    }
}

private fun formatCompactTokens(count: Long): String = when {
    count >= 1_000_000L -> String.format("%.1fM", count / 1_000_000.0)
    count >= 1_000L -> String.format("%.1fK", count / 1_000.0)
    else -> count.toString()
}

private fun formatCompactBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> String.format("%.1f KB", bytes / 1024.0)
    else -> uiText("{0} B", bytes)
}

@Composable
private fun PendingImageThumbnail(
    image: AttachedImage,
    onRemove: () -> Unit,
) {
    val bmp = remember(image.id) {
        BitmapFactory.decodeByteArray(image.previewBytes, 0, image.previewBytes.size)?.asImageBitmap()
    }
    Box(modifier = Modifier.size(68.dp)) {
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = image.displayName,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(12.dp)),
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center,
            ) {
                Icon(IdeIcons.Image, contentDescription = null)
            }
        }
        Surface(
            onClick = onRemove,
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(3.dp)
                .size(20.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Default.Close, contentDescription = uiText("Kaldır"), modifier = Modifier.size(13.dp))
            }
        }
    }
}

@Composable
private fun SlashCommandPaletteSheet(
    commands: List<SlashCommandItem>,
    onSelect: (SlashCommandItem) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf("Tümü") }
    val categories = remember(commands) {
        listOf("Tümü") + commands.map { it.category }.distinct()
    }
    val filtered = remember(query, selectedCategory, commands, com.antigravity.mobile.UiLanguage.current) {
        commands.filter { cmd ->
            val catOk = selectedCategory == "Tümü" || cmd.category == selectedCategory
            val qOk = query.isBlank() ||
                cmd.command.contains(query, ignoreCase = true) ||
                uiText(cmd.description).contains(query, ignoreCase = true) ||
                uiText(cmd.category).contains(query, ignoreCase = true)
            catOk && qOk
        }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .heightIn(max = 560.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(uiText("Slash Komutları & Skill'ler ({0})", filtered.size), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text(uiText("Komut ara (ör: plan, preview, proot, doctor)...")) },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            categories.forEach { cat ->
                FilterChip(
                    selected = selectedCategory == cat,
                    onClick = { selectedCategory = cat },
                    label = { Text(uiText(cat), style = MaterialTheme.typography.labelSmall) },
                )
            }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(filtered, key = { it.command }) { cmd ->
                Surface(
                    onClick = { onSelect(cmd) },
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(cmd.command, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace)
                            Text(
                                uiText(cmd.description),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(uiText(cmd.category), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

@Composable
private fun PermissionApprovalSheet(
    request: PermissionPromptRequest,
    onChoose: (String?, Boolean) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(request.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(IdeSemanticColors.CodeSurface)
                .padding(12.dp),
        ) {
            Text(request.detail, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
        }
        request.options.forEach { opt ->
            Button(
                onClick = { onChoose(opt.optionId, false) },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
            ) {
                Text(when (opt.kind) {
                    "allow_once" -> uiText("Bir Kez İzin Ver")
                    "allow_always" -> uiText("Her zaman izin ver")
                    "reject_once" -> uiText("Bir kez reddet")
                    "reject_always" -> uiText("Her zaman reddet")
                    else -> opt.name
                })
            }
        }
        OutlinedButton(
            onClick = { onChoose(null, true) },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
        ) {
            Text(uiText("İptal / Reddet"))
        }
        Spacer(Modifier.height(16.dp))
    }
}

private data class ImagePreviewTarget(
    val title: String,
    val bytes: ByteArray? = null,
    val filePath: String? = null,
)

private data class ExtractedLocalMedia(
    val images: List<File>,
    val files: List<File>,
)

private val LOCAL_FILE_PATH_REGEX = Regex(
    """(?:file://)?(/(?:sdcard|storage|data)/[^\s)\]`"'<>]+)"""
)
private val IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "webp", "gif")

private fun extractMentionedLocalMedia(text: String, activeWorkspace: String, filesDir: File): ExtractedLocalMedia {
    if (text.isBlank()) return ExtractedLocalMedia(emptyList(), emptyList())
    val markdownImgSrcs = Regex("""!\[[^\]]*\]\(([^)]+)\)""")
        .findAll(text)
        .map { it.groupValues[1].trim() }
        .toSet()

    val foundImages = linkedMapOf<String, File>()
    val foundFiles = linkedMapOf<String, File>()

    fun classifyPath(raw: String) {
        val clean = raw.trim().trimEnd('.', ',', ';', ':', ')', ']', '`', '"', '\'')
        if (clean.isBlank() || clean in markdownImgSrcs) return
        val f = com.antigravity.mobile.runtime.LocalFileLinks.resolve(clean, File(activeWorkspace),filesDir) ?: return
        val ext = f.extension.lowercase()
        if (ext in IMAGE_EXTENSIONS) {
            foundImages[f.absolutePath] = f
        } else {
            foundFiles[f.absolutePath] = f
        }
    }

    LOCAL_FILE_PATH_REGEX.findAll(text).forEach { m -> classifyPath(m.groupValues[1]) }
    var pos = text.indexOf('[')
    while(pos >= 0) {
        val value=messageLinkAt(text,pos)
        if(value!=null && !com.antigravity.mobile.runtime.LocalFileLinks.isWeb(value.target)) classifyPath(value.target)
        pos=text.indexOf('[',value?.end ?: (pos+1))
    }
    fileMention.findAll(text).take(24).forEach { classifyPath(it.value) }

    return ExtractedLocalMedia(
        images = foundImages.values.toList(),
        files = foundFiles.values.toList(),
    )
}

@Composable
private fun ImageLightboxDialog(
    target: ImagePreviewTarget,
    onSaveToDownloads: (ByteArray?, String?, String) -> Unit,
    onOpenExternal: (String) -> Unit,
    onShare: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val bmp = remember(target.filePath, target.bytes) {
        runCatching {
            when {
                target.bytes != null && target.bytes.isNotEmpty() ->
                    BitmapFactory.decodeByteArray(target.bytes, 0, target.bytes.size)?.asImageBitmap()
                !target.filePath.isNullOrBlank() ->
                    BitmapFactory.decodeFile(target.filePath)?.asImageBitmap()
                else -> null
            }
        }.getOrNull()
    }
    var scale by remember { mutableFloatStateOf(1f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.94f))
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            if (bmp != null) {
                Image(
                    bitmap = bmp,
                    contentDescription = target.title,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                val nextScale = (scale * zoom).coerceIn(1f, 5f)
                                scale = nextScale
                                if (nextScale > 1f) {
                                    offsetX += pan.x
                                    offsetY += pan.y
                                } else {
                                    offsetX = 0f
                                    offsetY = 0f
                                }
                            }
                        }
                        .pointerInput(Unit) {
                            detectTapGestures(
                                onDoubleTap = {
                                    if (scale > 1.2f) {
                                        scale = 1f
                                        offsetX = 0f
                                        offsetY = 0f
                                    } else {
                                        scale = 2.5f
                                    }
                                }
                            )
                        }
                        .graphicsLayer(
                            scaleX = scale,
                            scaleY = scale,
                            translationX = offsetX,
                            translationY = offsetY,
                        ),
                )
            } else {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(uiText("Görsel yüklenemedi: {0}", target.title), color = Color.White)
                }
            }

            // Top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .background(Color.Black.copy(alpha = 0.55f))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = target.title,
                    color = Color.White,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = uiText("Kapat"), tint = Color.White)
                }
            }

            // Bottom action bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .background(Color.Black.copy(alpha = 0.65f))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            ) {
                FilledTonalButton(
                    onClick = { onSaveToDownloads(target.bytes, target.filePath, target.title) },
                ) {
                    Text(uiText("İndirilenlere Kaydet"))
                }
                if (!target.filePath.isNullOrBlank()) {
                    OutlinedButton(
                        onClick = { onOpenExternal(target.filePath) },
                    ) {
                        Text(uiText("Dışta Aç"), color = Color.White)
                    }
                    OutlinedButton(
                        onClick = { onShare(target.filePath) },
                    ) {
                        Text(uiText("Paylaş"), color = Color.White)
                    }
                }
            }
        }
    }
}

private fun extractQuickReplyOptions(
    text: String,
    activeWorkflowBadge: String,
): List<Pair<String, String>> {
    val options = mutableListOf<Pair<String, String>>()
    val numberedRegex = Regex("""(?m)^\s*([1-4])[.)]\s+(.+)$""")
    val matches = numberedRegex.findAll(text).take(4).toList()
    if (matches.size >= 2 && (activeWorkflowBadge == "/grill-me" || text.contains("?"))) {
        matches.forEach { m ->
            val num = m.groupValues[1]
            val body = m.groupValues[2].trim().take(28)
            options.add("$num. $body" to "$num")
        }
    }
    if (activeWorkflowBadge == "/plan" ||
        text.contains("implementation_plan.md", ignoreCase = true) ||
        text.contains("uygulama planı", ignoreCase = true)
    ) {
        options.add(uiText("Planı Onayla & Uygula") to uiText("Planı onaylıyorum, uygulamaya geçebilirsin."))
        options.add(uiText("Artifact'ı İncele") to "__OPEN_ARTIFACTS__")
    }
    return options.distinctBy { it.first }.take(4)
}
