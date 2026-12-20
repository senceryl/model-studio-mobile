package com.antigravity.mobile.ui.chat

import com.antigravity.mobile.uiText

import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.antigravity.mobile.data.AgentDeskStatus
import com.antigravity.mobile.data.ArtifactFileItem
import com.antigravity.mobile.data.ChatMessage
import com.antigravity.mobile.data.CodeSearchMatch
import com.antigravity.mobile.data.CustomizationDocItem
import com.antigravity.mobile.ui.theme.IdeIcons
import com.antigravity.mobile.ui.theme.IdeSemanticColors
import com.antigravity.mobile.viewmodel.IdeUiState
import java.io.File

@Composable
fun KeyboardAwareBottomDialog(
    onDismissRequest: () -> Unit,
    content: @Composable () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.45f))
                .clickable(onClick = onDismissRequest),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Surface(
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 6.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .imePadding()
                    .navigationBarsPadding()
                    .heightIn(max = 620.dp)
                    .clickable(enabled = false) {},
            ) {
                Box(modifier = Modifier.padding(top = 14.dp)) {
                    content()
                }
            }
        }
    }
}

@Composable
fun BtwSideQuestionSheet(
    messages: List<ChatMessage>,
    onLinkClick: (String) -> Unit,
    sending: Boolean,
    lastAnswer: String,
    activeWorkspace: String = "",
    contextMessageCount: Int = 0,
    onSendQuestion: (String) -> Unit,
    onClear: () -> Unit,
    onSendToMainChat: (String) -> Unit,
    onClose: () -> Unit,
) {
    var input by remember { mutableStateOf("") }
    val clipboard = LocalClipboardManager.current
    val listState = rememberLazyListState()
    val imeBottom = WindowInsets.ime.getBottom(LocalDensity.current)
    val lastMsgLen = messages.lastOrNull()?.text?.length ?: 0

    LaunchedEffect(messages.size, lastMsgLen, imeBottom) {
        if (messages.isNotEmpty()) {
            listState.scrollToItem(messages.lastIndex)
        }
    }

    fun submitBtw() {
        val q = input.trim()
        if (q.isNotEmpty() && !sending) {
            input = ""
            onSendQuestion(q)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .heightIn(min = 240.dp, max = 560.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(uiText("Yan Soru Penceresi (/btw)"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                val wsLabel = activeWorkspace.substringAfterLast('/').ifBlank { uiText("Proje") }
                Text(
                    text = if (contextMessageCount > 0) {
                        uiText("Bağlam: {0} ({1} mesaj bağlı)", wsLabel, contextMessageCount)
                    } else {
                        uiText("Ana sohbeti bölmeden izole oturumda soru sorun.")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (lastAnswer.isNotBlank()) {
                    IconButton(onClick = { clipboard.setText(AnnotatedString(lastAnswer)) }) {
                        Icon(IdeIcons.ContentCopy, contentDescription = uiText("Cevabı Kopyala"), modifier = Modifier.size(18.dp))
                    }
                }
                if (messages.isNotEmpty()) {
                    IconButton(onClick = onClear) {
                        Icon(Icons.Default.Delete, contentDescription = uiText("Temizle"), modifier = Modifier.size(18.dp))
                    }
                }
                IconButton(onClick = onClose) {
                    Icon(Icons.Default.Close, contentDescription = uiText("Kapat"), modifier = Modifier.size(18.dp))
                }
            }
        }

        if (messages.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(min = 100.dp),
            ) {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(16.dp)) {
                    Text(
                        uiText("Örnek: \"Az önceki hatayı özetle\" veya \"Bu dosyada ne eksik?\""),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(messages, key = { it.id }) { msg ->
                    val isUser = msg.role == "user"
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (isUser) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = if (isUser) uiText("Siz") else uiText("Antigravity (/btw)"),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (isUser) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
                            )
                            if (msg.text.isBlank() && msg.isStreaming) {
                                Text(uiText("Yanıt hazırlanıyor..."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            } else if (isUser) {
                                Text(msg.text, style = MaterialTheme.typography.bodyMedium)
                            } else {
                                SelectionContainer {
                                    MarkdownContent(markdown = msg.text, workspacePath = activeWorkspace, onLinkClick = onLinkClick)
                                }
                                if (!msg.isStreaming && msg.text.isNotBlank()) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        TextButton(
                                            onClick = { clipboard.setText(AnnotatedString(msg.text)) },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                        ) {
                                            Text(uiText("Kopyala"), style = MaterialTheme.typography.labelSmall)
                                        }
                                        TextButton(
                                            onClick = { onSendToMainChat(msg.text) },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                        ) {
                                            Text(uiText("Ana Sohbete Aktar"), style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                placeholder = { Text(uiText("Yan soru yaz...")) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { submitBtw() }),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.weight(1f),
            )
            Button(
                onClick = { submitBtw() },
                enabled = !sending && input.isNotBlank(),
            ) {
                Text(if (sending) "..." else uiText("Sor"))
            }
        }
    }
}

@Composable
fun ArtifactViewerSheet(
    artifacts: List<ArtifactFileItem>,
    workspacePath: String,
    onLinkClick: (String) -> Unit,
    onApprovePlan: () -> Unit,
    onAskAboutArtifact: (ArtifactFileItem) -> Unit,
    onClose: () -> Unit,
) {
    var selectedPath by remember(artifacts) { mutableStateOf(artifacts.firstOrNull()?.path.orEmpty()) }
    val selected = artifacts.firstOrNull { it.path == selectedPath } ?: artifacts.firstOrNull()
    val clipboard = LocalClipboardManager.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .heightIn(min = 280.dp, max = 580.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(uiText("Artifact İnceleme (/artifact)"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            IconButton(onClick = onClose) {
                Icon(Icons.Default.Close, contentDescription = uiText("Kapat"), modifier = Modifier.size(18.dp))
            }
        }

        if (artifacts.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxWidth().weight(1f).padding(16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    uiText("Bu oturumda henüz üretilmiş plan, rapor veya görsel artifact yok. /plan ile plan oluşturabilirsiniz."),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                artifacts.forEach { item ->
                    FilterChip(
                        selected = selected?.path == item.path,
                        onClick = { selectedPath = item.path },
                        label = { Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    )
                }
            }

            selected?.let { art ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth().weight(1f),
                ) {
                    if (art.isImage) {
                        val bmp = remember(art.path) {
                            runCatching { BitmapFactory.decodeFile(art.path)?.asImageBitmap() }.getOrNull()
                        }
                        if (bmp != null) {
                            Image(
                                bitmap = bmp,
                                contentDescription = art.name,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize().padding(10.dp),
                            )
                        } else {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                                Text(uiText("Görsel yüklenemedi: {0}", art.name))
                            }
                        }
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(12.dp),
                        ) {
                            SelectionContainer {
                                MarkdownContent(
                                    markdown = art.contentPreview.ifBlank { uiText("(Boş dosya)") },
                                    workspacePath = workspacePath,
                                    onLinkClick = onLinkClick,
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (!art.isImage && art.contentPreview.isNotBlank()) {
                        OutlinedButton(
                            onClick = { clipboard.setText(AnnotatedString(art.contentPreview)) },
                        ) {
                            Text(uiText("Kopyala"))
                        }
                    }
                    OutlinedButton(
                        onClick = { onAskAboutArtifact(art) },
                    ) {
                        Text(uiText("Ajana Sor"))
                    }
                    if (art.name.contains("plan", ignoreCase = true)) {
                        Button(
                            onClick = onApprovePlan,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(uiText("Planı Onayla & Uygula"))
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun CodeSearchSheet(
    query: String,
    results: List<CodeSearchMatch>,
    searching: Boolean,
    onSearch: (String) -> Unit,
    onOpenFile: (String) -> Unit,
    onAskAgent: (String) -> Unit,
    onClose: () -> Unit,
) {
    var localQuery by remember(query) { mutableStateOf(query) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .heightIn(min = 320.dp, max = 580.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(uiText("Kod Arama (/codesearch)"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            IconButton(onClick = onClose) {
                Icon(Icons.Default.Close, contentDescription = uiText("Kapat"), modifier = Modifier.size(18.dp))
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            OutlinedTextField(
                value = localQuery,
                onValueChange = { localQuery = it },
                placeholder = { Text(uiText("Fonksiyon, sınıf veya metin ara...")) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.weight(1f),
            )
            Button(
                onClick = { onSearch(localQuery) },
                enabled = localQuery.isNotBlank() && !searching,
            ) {
                Text(if (searching) "..." else uiText("Ara"))
            }
        }

        if (searching) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        if (results.isEmpty() && !searching) {
            Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Text(
                    if (localQuery.isBlank()) uiText("Aramak istediğiniz sembol veya ifadeyi yazın.")
                    else uiText("Eşleşme bulunamadı."),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            Text(uiText("{0} eşleşme", results.size), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(results) { m ->
                    Surface(
                        onClick = { onOpenFile(m.filePath) },
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                text = "${m.relativePath}:${m.lineNumber}",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = m.lineText,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        if (localQuery.isNotBlank()) {
            FilledTonalButton(
                onClick = { onAskAgent(localQuery) },
                modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
            ) {
                Text(uiText("Bu Aramayı Ajana Gönder (/codesearch)"))
            }
        } else {
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
fun TasksMonitorSheet(
    state: IdeUiState,
    onCancelTurn: () -> Unit,
    onCancelQueued: (String) -> Unit,
    onOpenOffice: () -> Unit,
    onClose: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .heightIn(min = 280.dp, max = 560.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(uiText("Görev & Süreç İzleyici (/tasks)"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            IconButton(onClick = onClose) {
                Icon(Icons.Default.Close, contentDescription = uiText("Kapat"), modifier = Modifier.size(18.dp))
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(uiText("Aktif Ajan Turu"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                Text(
                    text = if (state.isSendingPrompt) {
                        state.currentActivityLabel.ifBlank { uiText("Çalışıyor...") }
                    } else {
                        uiText("Beklemede (boşta)")
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
                if (state.isSendingPrompt) {
                    OutlinedButton(onClick = onCancelTurn) { Text(uiText("Aktif Turu Durdur")) }
                }
            }
        }

        val workingDesks = state.liveOfficeDesks.filterNot { it.isCoordinator }
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(uiText("Alt Ajanlar ({0} aktif)", workingDesks.size), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    TextButton(onClick = onOpenOffice) { Text(uiText("Ofisi Aç")) }
                }
                workingDesks.forEach { d ->
                    Text(
                        text = "• ${d.name} (${d.modelName.ifBlank { state.selectedModelLabel }}) — ${d.status.name}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }

        if (state.queuedPrompts.isNotEmpty()) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(uiText("Sıradaki Mesajlar ({0})", state.queuedPrompts.size), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    state.queuedPrompts.forEach { q ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(q.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                            IconButton(onClick = { onCancelQueued(q.id) }, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Default.Close, contentDescription = uiText("İptal"), modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(uiText("Ortam & Ağ"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                Text(uiText("Yerel Açık Portlar: {0}", if (state.detectedLocalPorts.isEmpty()) uiText("Yok") else state.detectedLocalPorts.joinToString(", ")), style = MaterialTheme.typography.bodySmall)
                Text(
                    uiText("Uzaktan Kontrol: {0}", if (state.remoteControl.running) state.remoteControl.publicUrl.ifBlank { uiText("LAN Port {0}", state.remoteControl.port) } else uiText("Kapalı")),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
fun RewindConversationSheet(
    messages: List<ChatMessage>,
    onRewindTo: (String) -> Unit,
    onClose: () -> Unit,
) {
    val userTurns = remember(messages) {
        messages.mapIndexedNotNull { idx, msg ->
            if (msg.role == "user") (idx to msg) else null
        }.reversed()
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .heightIn(min = 240.dp, max = 520.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(uiText("Sohbeti Geri Sar (/rewind)"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    uiText("Seçtiğiniz mesajın öncesinden yeni dal açılır. Son 16 metin mesajından bağlam gönderilir. Dosyalar ve eski sohbet korunur."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = onClose) {
                Icon(Icons.Default.Close, contentDescription = uiText("Kapat"), modifier = Modifier.size(18.dp))
            }
        }

        if (userTurns.isEmpty()) {
            Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Text(uiText("Geri sarılacak kullanıcı mesajı yok."), style = MaterialTheme.typography.bodyMedium)
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(userTurns, key = { it.second.id }) { (index, msg) ->
                    Surface(
                        onClick = { onRewindTo(msg.id) },
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(IdeIcons.Undo, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(uiText("Adım #{0}", index + 1), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                Text(msg.text.ifBlank { uiText("(Ekli dosya/görsel)") }, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
fun AddDirSheet(
    activeWorkspace: String,
    attachedDirs: List<String>,
    availableWorkspaces: List<String>,
    onAddDir: (String) -> Unit,
    onRemoveDir: (String) -> Unit,
    onClose: () -> Unit,
) {
    var manualPath by remember { mutableStateOf("") }
    val candidates = availableWorkspaces.filter { it != activeWorkspace && it !in attachedDirs }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .heightIn(min = 260.dp, max = 540.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(uiText("Ek Çalışma Alanı Dizinleri (/add-dir)"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(uiText("Aktif proje dışında ajanın göreceği klasörler ekleyin."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = onClose) {
                Icon(Icons.Default.Close, contentDescription = uiText("Kapat"), modifier = Modifier.size(18.dp))
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = manualPath,
                onValueChange = { manualPath = it },
                placeholder = { Text("/sdcard/Projeler/...") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.weight(1f),
            )
            FilledIconButton(
                onClick = {
                    if (manualPath.isNotBlank()) {
                        onAddDir(manualPath.trim())
                        manualPath = ""
                    }
                },
            ) {
                Icon(Icons.Default.Add, contentDescription = uiText("Ekle"))
            }
        }

        if (candidates.isNotEmpty()) {
            Text(uiText("Mevcut Projelerden Hızlı Ekle:"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                candidates.forEach { ws ->
                    AssistChip(
                        onClick = { onAddDir(ws) },
                        label = { Text(File(ws).name.ifBlank { ws }) },
                    )
                }
            }
        }

        Text(uiText("Bağlı Dizinler ({0})", attachedDirs.size), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
        if (attachedDirs.isEmpty()) {
            Text(uiText("Henüz ek dizin bağlanmadı."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            attachedDirs.forEach { d ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(d, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
                        IconButton(onClick = { onRemoveDir(d) }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Default.Delete, contentDescription = uiText("Kaldır"), modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
fun CustomizationsInspectorSheet(
    initialTab: Int,
    docs: List<CustomizationDocItem>,
    onRunSlashPrompt: (String) -> Unit,
    onReloadSkills: () -> Unit,
    onClose: () -> Unit,
) {
    var selectedTab by remember(initialTab) { mutableStateOf(initialTab.coerceIn(0, 3)) }
    var expandedPath by remember { mutableStateOf<String?>(null) }
    val kinds = listOf("rule" to uiText("Kurallar"), "workflow" to uiText("İş Akışları"), "skill" to uiText("Skill'ler"), "hook" to uiText("Hook'lar"))
    val activeKind = kinds[selectedTab].first
    val filtered = remember(docs, activeKind) { docs.filter { it.kind == activeKind } }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .heightIn(min = 320.dp, max = 580.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(uiText("Özelleştirmeler & Skill'ler"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Row {
                IconButton(onClick = onReloadSkills) {
                    Icon(Icons.Default.Refresh, contentDescription = uiText("Yenile"), modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = onClose) {
                    Icon(Icons.Default.Close, contentDescription = uiText("Kapat"), modifier = Modifier.size(18.dp))
                }
            }
        }

        ScrollableTabRow(selectedTabIndex = selectedTab, edgePadding = 0.dp) {
            kinds.forEachIndexed { idx, (_, title) ->
                Tab(
                    selected = selectedTab == idx,
                    onClick = { selectedTab = idx },
                    text = { Text(title) },
                )
            }
        }

        if (filtered.isEmpty()) {
            Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Text(uiText("Bu kategoride kayıtlı öğe bulunamadı."), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(filtered, key = { "${it.kind}_${it.path}" }) { item ->
                    val isExpanded = expandedPath == item.path
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth().clickable {
                            expandedPath = if (isExpanded) null else item.path
                        },
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(item.name, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = IdeSemanticColors.QuotaHigh.copy(alpha = 0.14f),
                                ) {
                                    Text(item.scope, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                                }
                            }
                            if (item.description.isNotBlank()) {
                                Text(item.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (isExpanded && item.content.isNotBlank()) {
                                HorizontalDivider()
                                SelectionContainer {
                                    Text(
                                        text = item.content.take(4000),
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = FontFamily.Monospace,
                                    )
                                }
                            }
                            if (item.kind == "workflow" || item.kind == "skill") {
                                Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                                    TextButton(onClick = { onRunSlashPrompt("/${item.name}") }) {
                                        Text(uiText("Sohbette Çalıştır"))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
fun ChangelogSheet(
    onClose: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .heightIn(min = 260.dp, max = 520.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(uiText("Sürüm Notları (/changelog)"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            IconButton(onClick = onClose) {
                Icon(Icons.Default.Close, contentDescription = uiText("Kapat"), modifier = Modifier.size(18.dp))
            }
        }
        MarkdownContent(
            markdown = listOf(
                *releaseHeadings(com.antigravity.mobile.BuildConfig.VERSION_NAME,
                    com.antigravity.mobile.BuildConfig.VERSION_CODE,
                    installedVersions(androidx.compose.ui.platform.LocalContext.current)).toTypedArray(),
                "### v6.7.0 (45)",
                "- " + uiText("Yeni sohbetlerde ajanlar doğrudan çalışabilir. İzinleri Ayarlar bölümünden daraltabilirsiniz."),
                "- " + uiText("İlk ekrandan dilinizi seçebilir veya PC ile ADB kurulumu yapabilirsiniz."),
                "- " + uiText("Mevcut seçimler ve ekipteki dosya onayları korunur."),
                "",
                "### v5.9.0",
                uiText("- **Sohbet** · Mesajlar yanıt tamamlandığında sırayla gönderilir. Öne al düğmesi çalışan görevi kesmez. İptal ederseniz kuyruk bekler."),
                uiText("- **Projeler** · Sohbet taslakları ayrıldı. Dosya düzenlerken dışarıdan yapılan değişiklikler kontrol edilir."),
                uiText("- **Uzaktan kontrol** · /remote-control resmî paneli açar. /remote Web ve LAN erişimini yönetir."),
                uiText("- **MCP** · Her argümanı ayrı satıra yazın. Yapılandırma değişikliklerini uygulamak için motoru yeniden başlatın."),
                uiText("- **Dallar** · /rewind ve /fork yeni oturum açar. En fazla 16 metin mesajından, mesaj başına 1500 karakter bağlam olarak gönderilir."),
                "",
                "### v5.8.1",
                uiText("- **Sıfır Token Alt Ajan Politikası:** Her mesaja ve Remote Control oturumlarına eklenen `<ORCHESTRATOR_POLICY>` metni ve global `rules/orchestrator-policy.md` kuralı kaldırıldı."),
                uiText("- **İsteğe Bağlı Skill Anahtarı:** Ayarlar → Alt Ajan & Orkestratör Kontrolü varsayılan kapalı gelir; açıldığında mesajlara değil yalnızca ihtiyaç anında okunan `orchestrator-policy` skill'ine yazılır."),
                uiText("- **Kalıcı İmza:** Debug ve release derlemeleri kalıcı `antigravity-signing.jks` anahtarıyla hizalandı."),
                "",
                "### v5.5.0-web-skills",
                uiText("- **Doğrudan Web Uzaktan Kontrol (`https://...`):** Cloudflare Quick Tunnel (`trycloudflare.com`), Pinggy ve `localhost.run` ile Wi-Fi dışından PIN korumalı uzaktan erişim."),
                uiText("- **Kesin Alt Ajan Modelleri:** Backend `tieredModelIds` çözümü + `Gemini 4 Hydrogen (Low/Medium/High/Extra High)` ve `Gemini 4 Neon` gibi modelleri doğrudan seçme."),
                uiText("- **Etkileşimli Mobil Skill Pencereleri:** `/btw` izole yan soru penceresi, `/artifact` plan/görsel inceleme, `/codesearch` anlık kod arama, `/tasks` görev izleyici, `/rewind` geri sarma, `/fork` dallandırma, `/add-dir` ek klasör ve `/voice` sesli dikte."),
                uiText("- **Temiz Mobil Komut Kataloğu:** Masaüstü TUI komutları ve uyumsuz Chrome DevTools skill'leri mobilde gizlendi; `/grill-me` ve `/plan` için hızlı yanıt çipleri eklendi."),
                "",
                "### v5.4.0-swarm",
                uiText("- Yerel `/swarm` skill enjeksiyonu, `<ORCHESTRATOR_POLICY>` koruması ve Orkestratör ayar paneli."),
                "",
                "### v5.3.0-swarm",
                uiText("- Shizuku `waitForProcessExit` kararlılık düzeltmesi, gelişmiş WebView tarayıcı ve IME klavye inset iyileştirmeleri."),
            ).joinToString("\n")
        )
        Spacer(Modifier.height(16.dp))
    }
}
