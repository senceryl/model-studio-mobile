package com.modelstudio.mobile.ui.chat

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.modelstudio.mobile.UiLanguage
import com.modelstudio.mobile.data.PermissionPromptRequest
import com.modelstudio.mobile.data.SlashCommandItem
import com.modelstudio.mobile.runtime.LocalFileLinks
import com.modelstudio.mobile.ui.theme.IdeSemanticColors
import com.modelstudio.mobile.uiText
import java.io.File

@Composable
internal fun SlashCommandPaletteSheet(
    commands: List<SlashCommandItem>,
    onSelect: (SlashCommandItem) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf("Tümü") }
    val categories = remember(commands) {
        listOf("Tümü") + commands.map { it.category }.distinct()
    }
    val filtered = remember(query, selectedCategory, commands, UiLanguage.current) {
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
            .heightIn(max = 560.dp)
            .testTag("slash-command-palette"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            uiText("Slash Komutları & Skill'ler ({0})", filtered.size),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.semantics { heading() },
        )
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text(uiText("Komut ara (ör: plan, preview, proot, doctor)...")) },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().testTag("slash-search-input"),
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
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .semantics(mergeDescendants = true) {
                            role = Role.Button
                            contentDescription = "${cmd.command}: ${uiText(cmd.description)}"
                        }
                        .testTag("slash-item-${cmd.command}"),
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
internal fun PermissionApprovalSheet(
    request: PermissionPromptRequest,
    onChoose: (String?, Boolean) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(20.dp)
            .testTag("permission-approval-sheet"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            request.title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.semantics { heading() },
        )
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
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                shape = RoundedCornerShape(14.dp),
            ) {
                Text(
                    when (opt.kind) {
                        "allow_once" -> uiText("Bir Kez İzin Ver")
                        "allow_always" -> uiText("Her zaman izin ver")
                        "reject_once" -> uiText("Bir kez reddet")
                        "reject_always" -> uiText("Her zaman reddet")
                        else -> opt.name
                    }
                )
            }
        }
        OutlinedButton(
            onClick = { onChoose(null, true) },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            shape = RoundedCornerShape(14.dp),
        ) {
            Text(uiText("İptal / Reddet"))
        }
        Spacer(Modifier.height(16.dp))
    }
}

internal data class ImagePreviewTarget(
    val title: String,
    val bytes: ByteArray? = null,
    val filePath: String? = null,
)

internal data class ExtractedLocalMedia(
    val images: List<File>,
    val files: List<File>,
)

private val LOCAL_FILE_PATH_REGEX = Regex(
    """(?:file://)?(/(?:sdcard|storage|data)/[^\s)\]`"'<>]+)"""
)
private val IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "webp", "gif")

internal fun extractMentionedLocalMedia(text: String, activeWorkspace: String, filesDir: File): ExtractedLocalMedia {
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
        val f = LocalFileLinks.resolve(clean, File(activeWorkspace), filesDir) ?: return
        val ext = f.extension.lowercase()
        if (ext in IMAGE_EXTENSIONS) {
            foundImages[f.absolutePath] = f
        } else {
            foundFiles[f.absolutePath] = f
        }
    }

    LOCAL_FILE_PATH_REGEX.findAll(text).forEach { m -> classifyPath(m.groupValues[1]) }
    var pos = text.indexOf('[')
    while (pos >= 0) {
        val value = messageLinkAt(text, pos)
        if (value != null && !LocalFileLinks.isWeb(value.target)) classifyPath(value.target)
        pos = text.indexOf('[', value?.end ?: (pos + 1))
    }
    fileMention.findAll(text).take(24).forEach { classifyPath(it.value) }

    return ExtractedLocalMedia(
        images = foundImages.values.toList(),
        files = foundFiles.values.toList(),
    )
}

@Composable
internal fun ImageLightboxDialog(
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
                .navigationBarsPadding()
                .testTag("image-lightbox"),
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
                    OutlinedButton(onClick = { onOpenExternal(target.filePath) }) {
                        Text(uiText("Dışta Aç"), color = Color.White)
                    }
                    OutlinedButton(onClick = { onShare(target.filePath) }) {
                        Text(uiText("Paylaş"), color = Color.White)
                    }
                }
            }
        }
    }
}

internal fun extractQuickReplyOptions(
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
