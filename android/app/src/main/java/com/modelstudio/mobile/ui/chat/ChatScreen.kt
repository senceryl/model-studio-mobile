package com.modelstudio.mobile.ui.chat

import com.modelstudio.mobile.uiText

import android.app.Activity
import com.modelstudio.mobile.studio.kind
import com.modelstudio.mobile.studio.previewHint
import com.modelstudio.mobile.studio.DocumentKind
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.speech.RecognizerIntent
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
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
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import kotlinx.coroutines.flow.first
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
import androidx.compose.ui.draw.rotate
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import com.modelstudio.mobile.data.ActiveProvider
import com.modelstudio.mobile.data.AgentDeskItem
import com.modelstudio.mobile.data.AttachedFile
import com.modelstudio.mobile.data.AttachedImage
import com.modelstudio.mobile.data.ChatMessage
import com.modelstudio.mobile.data.canContinue
import com.modelstudio.mobile.data.currentReply
import com.modelstudio.mobile.data.OfficeBoardMessage
import com.modelstudio.mobile.data.PermissionPromptRequest
import com.modelstudio.mobile.data.QueuedPromptItem
import com.modelstudio.mobile.data.SlashCommandItem
import com.modelstudio.mobile.runtime.StudioRuntime
import com.modelstudio.mobile.runtime.TermuxStatus
import com.modelstudio.mobile.studio.Edit
import com.modelstudio.mobile.ui.office.InlineAgentOfficePanel
import com.modelstudio.mobile.ui.theme.IdeIcons
import com.modelstudio.mobile.ui.theme.IdeSemanticColors
import com.modelstudio.mobile.viewmodel.IdeUiState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    state: IdeUiState,
    onDraftChange: (String) -> Unit,
    onSubmitDraft: (String) -> Unit,
    onClearDraft: () -> Unit,
    onOpenDraft: (String?) -> Unit,
    routePreview: (String) -> String?,
    onSendPrompt: (String) -> Boolean,
    onCancelTurn: () -> Unit,
    onLoadEarlier: () -> Unit = {},
    onSendQueuedNow: (String) -> Unit = {},
    onCancelQueued: (String) -> Unit = {},
    onExecuteSlashCommand: (SlashCommandItem, String) -> Unit,
    onAttachImages: (List<Uri>) -> Unit,
    onRemovePendingImage: (String) -> Unit,
    onAttachFiles: (List<Uri>) -> Unit = {},
    attachmentLimit: Int? = null,
    onRemovePendingFile: (String) -> Unit = {},
    onRespondPermission: (String?, Boolean) -> Unit,
    agentActivityLabel: String = "",
    turnStartedAtMs: Long = 0L,
    lastAgentActivityMs: Long = 0L,
    acpAlive: Boolean = true,
    onRestartEngine: () -> Unit = {},
    onStopEngine: () -> Unit = {},
    onSoftReconnectEngine: () -> Unit = {},
    windowLabel: String = "0 / 512k",
    onWindowDetails: () -> Unit = {},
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
    onOpenProviderSetup: () -> Unit = {},
    pendingProposals: List<Edit> = emptyList(),
    undoFiles: List<String> = emptyList(),
    onUndoTeam: () -> Unit = {},
    onReviewProposal: (Edit) -> Unit = {},
    onOpenBatchProposals: () -> Unit = {},
) {
    val inputText = if (state.draftReady) state.draftText else ""
    val composerFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    var lastFocus by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(state.focusComposerTrigger, state.draftReady) {
        if (state.draftReady && state.focusComposerTrigger != lastFocus && state.focusComposerTrigger > 0) {
            lastFocus = state.focusComposerTrigger
            composerFocus.requestFocus()
            keyboard?.show()
        }
    }
    var showSlashSheet by remember { mutableStateOf(false) }
    var lightboxImage by remember { mutableStateOf<ImagePreviewTarget?>(null) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    val session = state.activeWorkspace to state.activeSessionId
    var localMic by remember(session) { mutableStateOf(false) }
    var localChat by remember { mutableStateOf(false) }
    if (localChat) {
        val app = androidx.compose.ui.platform.LocalContext.current.applicationContext as com.modelstudio.mobile.StudioApplication
        LocalAssistantDialog(app.localAssistant) { localChat = false }
    }
    val hasEarlier = state.historyOffset > 0
    val tailIndex = state.messages.lastIndex + if (hasEarlier) 1 else 0
    var followTail by remember(session) { mutableStateOf(true) }
    val dragging by listState.interactionSource.collectIsDraggedAsState()
    val showScrollToBottom by remember { derivedStateOf { listState.canScrollForward } }

    // A deliberate drag owns the viewport until the fling settles at the bottom.
    LaunchedEffect(session, dragging) {
        if (dragging) followTail = false
        else if (!followTail) {
            snapshotFlow { listState.isScrollInProgress }.first { moving -> !moving }
            followTail = !listState.canScrollForward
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
                    onDraftChange(if (inputText.isBlank()) spoken else "${inputText.trimEnd()} $spoken")
                }
            }
        },
    )

    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) {
                ReadAloudController.stop()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun launchSpeechDictation() {
        val localeTag = speechLocaleTag(com.modelstudio.mobile.UiLanguage.current)
        runCatching {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, localeTag)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_PROMPT, uiText("Model Studio sesli dikte (/voice)..."))
            }
            speechLauncher.launch(intent)
        }.onFailure {
            // Fall back cleanly to in-app continuous dictation when no system speech dialog is installed.
            localMic = true
        }
    }

    var lastDictation by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(state.voiceDictationTrigger) {
        if (state.voiceDictationTrigger > 0 && lastDictation != state.voiceDictationTrigger) {
            lastDictation = state.voiceDictationTrigger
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
    val importing = if (state.activeWorkspace.isBlank()) state.importingAttachments.isNotEmpty()
        else state.activeWorkspace in state.importingAttachments
    val overflow = attachmentLimit != null && state.pendingImages.size + state.pendingFiles.count { it.kind()==DocumentKind.PDF } > 4
    fun submitInput() {
        if (importing || !state.draftReady) return
        if (overflow) return
        val trimmed = inputText.trim()
        if (trimmed.isNotEmpty() || state.pendingImages.isNotEmpty() || state.pendingFiles.isNotEmpty()) {
            onSubmitDraft(trimmed)
        }
    }

    // Message keys preserve the anchor when a page is prepended. Changes to the
    // offscreen prefix never trigger a jump to the newest message.
    val lastMessage = state.messages.lastOrNull()
    val lastAssistant = state.messages.currentReply()
    val quickOptions = remember(lastAssistant, state.isSendingPrompt, state.activeWorkflowBadge) {
        when {
            state.isSendingPrompt || lastAssistant == null -> emptyList()
            lastAssistant.canContinue -> listOf(uiText("Kaldığın yerden devam et") to "Kaldığın yerden devam et")
            else -> extractQuickReplyOptions(lastAssistant.text, state.activeWorkflowBadge)
        }
    }
    // Follow measured growth instead of cancelling a scroll on every token or IME pixel.
    val target = tailIndex + if (quickOptions.isEmpty()) 0 else 1
    LaunchedEffect(session, lastMessage?.id, target, followTail, dragging, state.isSendingPrompt) {
        if (lastMessage == null || !followTail || dragging) return@LaunchedEffect
        if (listState.layoutInfo.visibleItemsInfo.none { it.index == target }) listState.scrollToItem(target)
        if (listState.canScrollForward) listState.scrollBy(1_000_000f)
        if (state.isSendingPrompt) {
            snapshotFlow {
                val layout = listState.layoutInfo
                layout.visibleItemsInfo.lastOrNull()?.size to layout.viewportEndOffset
            }.collect {
                if (followTail && !dragging && listState.canScrollForward) listState.scrollBy(1_000_000f)
            }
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
                onOpenProviderSetup = onOpenProviderSetup,
                wideAccess = (state.config.settings.toolPermission == "always-proceed" &&
                    (state.config.settings.allowNonWorkspaceAccess as? kotlinx.serialization.json.JsonPrimitive)?.content == "true") ||
                    state.codexSandboxMode == "danger-full-access" || state.claudePermissionMode == "bypassPermissions",
                onPickSuggestion = { prompt ->
                    onDraftChange(if (inputText.isBlank()) prompt else inputText + "\n" + prompt)
                },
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
                    verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.Top),
                ) {
                    if (hasEarlier) {
                        item(key = "history:${state.activeSessionId}") {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                                TextButton(
                                    enabled = !state.historyLoading && !state.isSendingPrompt,
                                    onClick = { followTail = false; onLoadEarlier() },
                                ) {
                                    if (state.historyLoading) {
                                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                        Spacer(Modifier.width(8.dp))
                                    }
                                    Text(if (state.historyLoading) uiText("Yükleniyor…")
                                        else uiText("Önceki mesajları göster ({0})", state.historyOffset))
                                }
                            }
                        }
                    }
                    items(state.messages, key = { it.id }, contentType = { it.role }) { msg ->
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
                                    listState.animateScrollToItem(target)
                                    listState.scrollBy(1_000_000f)
                                    followTail = true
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
                                    if (cmd.hasArgs && cmd.command !in setOf("/compact", "/btw")) {
                                        onDraftChange("${cmd.command} ")
                                    } else {
                                        onDraftChange("")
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

        if (state.draftReady) {
            var menu by remember(state.activeWorkspace, state.activeSessionId) { mutableStateOf(false) }
            var confirm by remember(state.activeWorkspace, state.activeSessionId) { mutableStateOf(false) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                if (state.otherDrafts.isNotEmpty()) Box {
                    TextButton(enabled = !importing, onClick = { menu = true }) {
                        Text(uiText("Diğer taslaklar ({0})", state.otherDrafts.size))
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        state.otherDrafts.forEach { id ->
                            val title = state.conversations.firstOrNull { it.id == id }?.title.orEmpty()
                            DropdownMenuItem(text = { Text(title.ifBlank { id ?: uiText("Yeni sohbet") }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                onClick = { menu = false; onOpenDraft(id) })
                        }
                    }
                }
                if (inputText.isNotEmpty() || state.pendingImages.isNotEmpty() || state.pendingFiles.isNotEmpty()) {
                    TextButton(enabled = !importing, onClick = { confirm = true }) { Text(uiText("Taslağı sil")) }
                }
            }
            if (confirm) AlertDialog(onDismissRequest = { confirm = false },
                title = { Text(uiText("Taslak ve ekleri kaldırılsın mı?")) },
                confirmButton = { TextButton(onClick = { confirm = false; onClearDraft() }) { Text(uiText("Sil")) } },
                dismissButton = { TextButton(onClick = { confirm = false }) { Text(uiText("Vazgeç")) } })
        }
        if (importing) {
            Text(uiText("Ekler hazırlanıyor…"), modifier = Modifier.padding(horizontal=16.dp))
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        if (overflow) Text(uiText("Fotoğraf ve PDF sayfaları için mesaj başına 4 görsel alanı var."),
            color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal=16.dp))
        if (attachmentLimit != null || state.pendingFiles.isNotEmpty()) {
            val used = state.pendingFiles.filter { it.kind()==DocumentKind.TEXT }.sumOf { it.sizeBytes }
            val onlyDocs = state.pendingFiles.isNotEmpty() && state.pendingFiles.none { it.kind()==DocumentKind.TEXT }
            val hint = when {
                onlyDocs && attachmentLimit != null && state.pendingFiles.none { it.kind()==DocumentKind.PDF } ->
                    uiText("Belge önizlemesi · Tam dosyayı incelemek için yerel CLI seçin.")
                onlyDocs && attachmentLimit != null -> uiText("PDF ve fotoğraflar toplam 4 görsel alanını paylaşır. Ekipte bellek için en fazla 18 MB.")
                else -> when (attachmentLimit) {
                com.modelstudio.mobile.studio.TEAM_TEXT_BYTES -> com.modelstudio.mobile.studio.TEAM_FILE_HINT + uiText(" Bellek için toplam 4 görsel, en fazla 18 MB.")
                com.modelstudio.mobile.studio.API_TEXT_BYTES -> com.modelstudio.mobile.studio.API_FILE_HINT
                else -> uiText("Yerel dosya yolu paylaşılır. Sabit MB sınırı yok. Kopya için cihazda boş alan gerekir.")
                }
            }
            Column(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=3.dp)) {
                Text(if (state.pendingFiles.isEmpty()) hint else uiText("{0}/8 dosya · {1} · {2}", state.pendingFiles.size, formatCompactBytes(state.pendingFiles.sumOf { it.sizeBytes }), hint),
                    style=MaterialTheme.typography.labelSmall, color=MaterialTheme.colorScheme.onSurfaceVariant)
                if (attachmentLimit != null && used > attachmentLimit) {
                    Text(if (attachmentLimit == com.modelstudio.mobile.studio.TEAM_TEXT_BYTES)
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

        if (undoFiles.isNotEmpty() && !state.isSendingPrompt) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(undoFiles.joinToString(), Modifier.weight(1f), maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
                TextButton(onClick = onUndoTeam) { Text(uiText("Son değişikliği geri al")) }
            }
        }
        // Pending changes need attention only after the team finishes.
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

        key(session) {
            LocalDictation(localMic, { localMic = false }) { words ->
                if (state.draftReady) onDraftChange(listOf(inputText.trimEnd(), words).filter { it.isNotEmpty() }.joinToString(" "))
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

        Text(windowLabel, Modifier.clickable(onClick = onWindowDetails).padding(horizontal = 22.dp, vertical = 6.dp).testTag("context-window"),
            style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        val route = remember(inputText, state.activeProvider, state.codexModels, state.claudeModels, state.quota.models) {
            if (inputText.isBlank()) null else routePreview(inputText)
        }
        if (route != null) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(IdeIcons.Bolt, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                Text(route, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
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
                Box {
                    var toolsMenuOpen by remember { mutableStateOf(false) }
                    val angle by androidx.compose.animation.core.animateFloatAsState(
                        if (toolsMenuOpen) 45f else 0f, label = "tools")
                    IconButton(onClick = { toolsMenuOpen = true }) {
                        Icon(Icons.Default.Add, uiText("Araçlar"), Modifier.rotate(angle))
                    }
                    DropdownMenu(expanded = toolsMenuOpen, onDismissRequest = { toolsMenuOpen = false }) {
                        DropdownMenuItem(text = { Text(uiText("Dosya ekle")) },
                            leadingIcon = { Icon(IdeIcons.NoteAdd, null) },
                            onClick = { toolsMenuOpen = false; allFilesPickerLauncher.launch(arrayOf("*/*")) })
                        DropdownMenuItem(text = { Text(uiText("Görsel Ekle")) },
                            leadingIcon = { Icon(IdeIcons.AddPhotoAlternate, null) },
                            onClick = {
                                toolsMenuOpen = false
                                photoPickerLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            })
                        DropdownMenuItem(text = { Text(uiText("Slash Komutları")) },
                            leadingIcon = { Icon(IdeIcons.AutoAwesome, null) },
                            onClick = { toolsMenuOpen = false; showSlashSheet = true })
                        DropdownMenuItem(text = { Text(uiText("Yerel asistan")) },
                            leadingIcon = { Icon(IdeIcons.Bolt, null) },
                            onClick = { toolsMenuOpen = false; localMic = false; localChat = true })
                        DropdownMenuItem(text = { Text(uiText("Sesli Dikte (/voice)")) },
                            leadingIcon = { Icon(IdeIcons.Mic, null) },
                            onClick = { toolsMenuOpen = false; localMic = false; launchSpeechDictation() })
                        DropdownMenuItem(text = { Text(uiText("Eller serbest · çevrimdışı dikte")) },
                            leadingIcon = { Icon(IdeIcons.Mic, null) },
                            enabled = state.draftReady,
                            onClick = { toolsMenuOpen = false; localMic = !localMic })
                    }
                }

                // Clean borderless input field with hardware + soft-keyboard Enter-to-Send
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp, max = 140.dp)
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
                        enabled = state.draftReady,
                        onValueChange = { updated ->
                            // Soft keyboards in multiline fields often insert a single trailing '\n' on Enter
                            if (updated.length == inputText.length + 1 &&
                                updated.endsWith("\n") &&
                                updated.dropLast(1) == inputText
                            ) {
                                submitInput()
                            } else {
                                onDraftChange(updated)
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
                            .focusRequester(composerFocus)
                            .testTag("chat-composer-input")
                            .semantics { contentDescription = uiText("Mesaj yazın veya / komut girin") }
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
                val canSend = state.draftReady && !importing && !overflow && (inputText.isNotBlank() || state.pendingImages.isNotEmpty() || state.pendingFiles.isNotEmpty())
                val sendColor by androidx.compose.animation.animateColorAsState(
                    if (canSend) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest,
                    label = "send")
                AnimatedVisibility(visible = state.isSendingPrompt) {
                    IconButton(
                        onClick = onCancelTurn,
                        modifier = Modifier
                            .size(48.dp)
                            .padding(4.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.errorContainer)
                            .testTag("chat-stop-btn"),
                    ) {
                        Icon(
                            IdeIcons.Stop,
                            contentDescription = uiText("Ajanı Durdur"),
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                IconButton(
                    onClick = { submitInput() },
                    enabled = canSend,
                    modifier = Modifier
                        .size(48.dp)
                        .padding(4.dp)
                        .clip(CircleShape)
                        .background(sendColor)
                        .testTag("chat-send-btn"),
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
                    val prefillInPalette = cmd.command != "/compact" && cmd.hasArgs && (
                        cmd.uiAction == "send_prompt" ||
                            cmd.command in setOf("/rename", "/effort", "/mode", "/git", "/termux")
                        )
                    if (prefillInPalette) {
                        onDraftChange("${cmd.command} ")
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
    onOpenProviderSetup: () -> Unit,
    wideAccess: Boolean,
    onPickSuggestion: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val suggestions = remember(activeProvider, com.modelstudio.mobile.UiLanguage.current) {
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
        horizontalAlignment = Alignment.Start,
    ) {
        Text(workspaceName, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(8.dp))
        Text(
            if (userName.isNotBlank()) uiText("Merhaba {0}", userName) else uiText("Ne geliştirelim?"),
            style = MaterialTheme.typography.headlineMedium,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(16.dp))
        if (wideAccess && !activeProviderReady) {
            Text(uiText("Bazı ajanlar onay istemeden proje dışındaki dosyaları değiştirebilir. İzinleri Ayarlar bölümünden daraltabilirsiniz."),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.padding(bottom = 8.dp))
        }
        if (!activeProviderReady) {
            Spacer(Modifier.height(8.dp))
            FilledTonalButton(onClick = onOpenProviderSetup) {
                Text(uiText("{0} Bağlantısını Kur / Giriş Yap", activeProvider.title))
            }
        }

        Spacer(Modifier.height(20.dp))

        suggestions.forEach { (title, prompt, icon) ->
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(Modifier.fillMaxWidth().clickable { onPickSuggestion(prompt) }.padding(vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                Icon(IdeIcons.ArrowUpward, null, Modifier.size(18.dp).rotate(45f), tint = MaterialTheme.colorScheme.primary)
            }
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
            StudioRuntime.sanitizeUserDisplayText(msg.text).ifBlank { msg.text.trim() }
        }
        if (displayText.isNotBlank()) {
            Surface(
                color = IdeSemanticColors.UserBubbleBg,
                shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 6.dp),
                modifier = Modifier
                    .fillMaxWidth(0.84f)
                    .wrapContentWidth(Alignment.End)
                    .semantics(mergeDescendants = true) {
                        contentDescription = "${uiText("Siz")}: $displayText"
                    }
                    .testTag("chat-user-msg"),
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

            val sentTime = remember(msg.createdAtMs) { formatMessageTime(msg.createdAtMs) }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (sentTime.isNotBlank()) {
                    Text(
                        text = sentTime,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                        modifier = Modifier.testTag("chat-user-time"),
                    )
                }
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
        } else {
            val sentTime = remember(msg.createdAtMs) { formatMessageTime(msg.createdAtMs) }
            if (sentTime.isNotBlank()) {
                Text(
                    text = sentTime,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                    modifier = Modifier.testTag("chat-user-time"),
                )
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

private val MESSAGE_TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

internal fun formatMessageTime(epochMs: Long, zone: ZoneId = ZoneId.systemDefault()): String {
    if (epochMs <= 0L) return ""
    return runCatching {
        Instant.ofEpochMilli(epochMs).atZone(zone).format(MESSAGE_TIME_FORMATTER)
    }.getOrDefault("")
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
    val detectedLocalUrl = remember(msg.text, msg.isStreaming) {
        if (msg.isStreaming) null else if (msg.text.contains("localhost", ignoreCase = true) || msg.text.contains("127.0.0.1")) {
            extractLocalPreviewUrl(msg.text)
        } else null
    }
    val localFilesDir = androidx.compose.ui.platform.LocalContext.current.filesDir
    val finishedText = if (msg.isStreaming) "" else msg.text
    val detectedMedia by produceState(ExtractedLocalMedia(emptyList(),emptyList()),finishedText,activeWorkspace) {
        if (finishedText.isNotBlank()) value=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            extractMentionedLocalMedia(finishedText,activeWorkspace,localFilesDir)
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
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                com.modelstudio.mobile.ui.theme.StudioMark(Modifier.size(20.dp))
                Text(msg.providerLabel, style = MaterialTheme.typography.titleSmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }

        ActivityTimeline(msg)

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
        if (msg.isStreaming && msg.text.isNotBlank()) {
            Text(msg.text, Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodyLarge)
        } else if (msg.text.isNotBlank()) {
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
            val replyTime = remember(msg.createdAtMs) { formatMessageTime(msg.createdAtMs) }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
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
                ReadAloud(msg.text, msg.id)
                if (replyTime.isNotBlank()) {
                    Text(
                        text = replyTime,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                        modifier = Modifier.testTag("chat-assistant-time"),
                    )
                }
                if (copiedReply) {
                    Text(uiText("Kopyalandı"), style = MaterialTheme.typography.labelSmall, color = IdeSemanticColors.QuotaHigh)
                }
                if (showTokenUsage && msg.totalTokens > 0L) {
                    Spacer(Modifier.width(4.dp))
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

    LaunchedEffect(isSendingPrompt, turnStartedAtMs) {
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
                        .graphicsLayer { alpha = if (isSendingPrompt) pulseAlpha else 1f }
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
    var reviewing by remember(item.id) { mutableStateOf(false) }
    if (reviewing) {
        AlertDialog(
            onDismissRequest = { reviewing = false },
            title = { Text(uiText("Mesajı yeniden gönder?")) },
            text = { Text(uiText("Bu mesaj daha önce işlenmiş olabilir. Sohbeti ve ekleri kontrol edin.") + "\n\n" + item.text.take(400)) },
            confirmButton = {
                TextButton(enabled = !agentBusy, onClick = { reviewing = false; onSendNow() }) {
                    Text(uiText("Gönder"))
                }
            },
            dismissButton = {
                TextButton(onClick = { reviewing = false }) { Text(uiText("Vazgeç")) }
            },
        )
    }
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
                        text = item.providerId + " · " + when {
                            item.needsReview -> uiText("Teslimi kontrol edin")
                            agentBusy -> uiText("Sırada bekliyor")
                            else -> uiText("Gönderime hazır")
                        },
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
                enabled = !item.needsReview || !agentBusy,
                onClick = { if (item.needsReview) reviewing = true else onSendNow() },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                modifier = Modifier.height(32.dp),
            ) {
                Text(if (item.needsReview) uiText("İncele") else if (agentBusy) uiText("Öne al") else uiText("Gönder"), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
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

internal fun formatCompactTokens(count: Long): String = when {
    count >= 1_000_000L -> String.format("%.1fM", count / 1_000_000.0)
    count >= 1_000L -> String.format("%.1fK", count / 1_000.0)
    else -> count.toString()
}

private fun formatCompactBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format(java.util.Locale.getDefault(), "%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> String.format(java.util.Locale.getDefault(), "%.1f KB", bytes / 1024.0)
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

    // SlashCommandPaletteSheet, PermissionApprovalSheet, ImageLightboxDialog, and media helpers live in ChatOverlays.kt
