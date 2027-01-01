package com.modelstudio.mobile.ui.workspace

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.modelstudio.mobile.data.FilePreviewResponse
import com.modelstudio.mobile.runtime.EmbeddedTermuxManager
import com.modelstudio.mobile.studio.Edit
import com.modelstudio.mobile.studio.teamDiff
import com.modelstudio.mobile.ui.theme.IdeIcons
import com.modelstudio.mobile.uiText
import com.modelstudio.mobile.viewmodel.EditorDraft
import com.modelstudio.mobile.viewmodel.EditorDrafts
import com.modelstudio.mobile.viewmodel.EditorTabItem
import io.github.rosemoe.sora.event.ContentChangeEvent
import io.github.rosemoe.sora.event.PublishSearchResultEvent
import io.github.rosemoe.sora.event.SelectionChangeEvent
import io.github.rosemoe.sora.text.LineSeparator
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.EditorSearcher.SearchOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun StudioEditor(
    file: FilePreviewResponse,
    drafts: EditorDrafts,
    proposal: Edit?,
    close: () -> Unit,
    save: (EditorDraft, Boolean) -> Unit,
    mention: (String) -> Unit,
    termux: EmbeddedTermuxManager? = null,
    workspace: String = "",
    openTabs: List<EditorTabItem> = emptyList(),
    onSelectTab: (String) -> Unit = {},
    onCloseTab: (String) -> Unit = {},
    onCloseOtherTabs: (String) -> Unit = {},
    onOpenLspTarget: (String, Int) -> Unit = { _, _ -> },
    colorSchemeName: String = "dark",
    fontSizeSp: Float = 14f,
    onFontSizeChange: (Float) -> Unit = {},
    pendingJumpLine: Int? = null,
    onConsumeJumpLine: () -> Unit = {},
) {
    val draft = drafts.find(file.path)
    var confirm by rememberSaveable { mutableStateOf(false) }
    var search by rememberSaveable { mutableStateOf(false) }
    var diff by remember { mutableStateOf<Pair<String, String>?>(null) }
    var editor by remember { mutableStateOf<CodeEditor?>(null) }
    var undo by remember { mutableStateOf(false) }
    var redo by remember { mutableStateOf(false) }
    var wrap by rememberSaveable { mutableStateOf(false) }
    val dark = MaterialTheme.colorScheme.surface.luminance() < .45f
    val dirty = draft?.dirty == true
    val conflict = draft != null && (file.truncated || draft.baseline != file.content)

    fun leave() {
        if (draft?.saving == true) return
        if (dirty) confirm = true else {
            draft?.let(drafts::discard)
            close()
        }
    }

    LaunchedEffect(editor, pendingJumpLine) {
        val target = pendingJumpLine ?: return@LaunchedEffect
        val view = editor ?: return@LaunchedEffect
        if (view.lineCount > 0) {
            val row = target.coerceIn(0, view.lineCount - 1)
            view.setSelection(row, 0)
            view.ensureSelectionVisible()
            onConsumeJumpLine()
        }
    }

    BackHandler { if (search) search = false else leave() }
    Column(Modifier.fillMaxSize().imePadding().testTag("studio-editor")) {
        if (openTabs.size > 1) {
            EditorTabBar(
                tabs = openTabs,
                activePath = file.path,
                drafts = drafts,
                onSelect = onSelectTab,
                onClose = onCloseTab,
                onCloseOthers = { onCloseOtherTabs(file.path) },
            )
            HorizontalDivider()
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(::leave, Modifier.testTag("editor-back"), enabled = draft?.saving != true) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText("Geri"))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    (if (dirty) "● " else "") + file.name,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    uiText("{0} byte", file.size) + if (file.truncated) uiText(" (kısmi)") else "",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(
                onClick = { onFontSizeChange((fontSizeSp - 1f).coerceAtLeast(10f)) },
                modifier = Modifier.testTag("editor-zoom-out"),
            ) {
                Text("A-", style = MaterialTheme.typography.labelMedium)
            }
            IconButton(
                onClick = { onFontSizeChange((fontSizeSp + 1f).coerceAtMost(24f)) },
                modifier = Modifier.testTag("editor-zoom-in"),
            ) {
                Text("A+", style = MaterialTheme.typography.labelMedium)
            }
            IconButton({ search = !search }, Modifier.testTag("editor-search")) {
                Icon(Icons.Default.Search, uiText("Bul"))
            }
            if (draft == null) {
                if (!file.truncated) {
                    IconButton({ drafts.start(file) }, Modifier.testTag("editor-edit")) {
                        Icon(Icons.Default.Edit, uiText("Düzenle"))
                    }
                }
                IconButton({ mention(file.path) }, Modifier.testTag("editor-mention")) {
                    Icon(IdeIcons.Hub, uiText("Ajanla Düzenle"))
                }
            } else {
                IconButton(
                    { save(draft, false) },
                    Modifier.testTag("editor-save"),
                    enabled = dirty && !draft.saving && !conflict,
                ) {
                    if (draft.saving) CircularProgressIndicator(Modifier.size(20.dp))
                    else Icon(IdeIcons.Save, uiText("Kaydet"))
                }
            }
        }
        if (!file.truncated && file.name.substringAfterLast('.', "").lowercase() in setOf("htm","html","svg")) {
            com.modelstudio.mobile.ui.preview.PreviewButton(
                file.name.substringAfterLast('.'), draft?.text ?: file.content, file.path, workspace,
            )
        }
        if (draft != null) {
            Row(Modifier.horizontalScroll(rememberScrollState()).testTag("editor-toolbar")) {
                TextButton({ editor?.undo() }, enabled = undo) { Text(uiText("Geri al")) }
                TextButton({ editor?.redo() }, enabled = redo) { Text(uiText("Yinele")) }
                TextButton({ diff = draft.baseline to draft.text }, enabled = dirty) { Text(uiText("Fark")) }
                if (termux != null && workspace.isNotBlank()) {
                    editor?.let { LanguageTools(termux, workspace, draft, it, onOpenLspTarget) }
                }
                TextButton({ wrap = !wrap }) { Text(uiText("Satır kaydır")) }
                TextButton({ if (dirty) confirm = true else drafts.discard(draft) }, enabled = !draft.saving) {
                    Text(uiText("İptal"))
                }
            }
            draft.error?.let {
                Text(
                    it,
                    Modifier.padding(horizontal = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (conflict) {
                TextButton({ diff = file.content to draft.text }) {
                    Text(uiText("Diskte değişti • Taslakla karşılaştır"))
                }
            }
            if (proposal != null && proposal.after != draft.text) {
                TextButton({ diff = draft.text to proposal.after }) {
                    Text(uiText("Ekip önerisini taslakla karşılaştır"))
                }
            }
        }
        if (search) EditorSearch(editor, draft != null)
        var appliedTheme by remember { mutableStateOf("") }
        key(file.path, draft, if (draft == null) file.content else null) {
            AndroidView(
                factory = { context ->
                    CodeEditor(context).apply {
                        contentDescription = file.name
                        isLineNumberEnabled = true
                        setTextSize(fontSizeSp)
                        val themeKey = TextMateRegistry.themeIdForScheme(colorSchemeName, dark)
                        colorScheme = TextMateRegistry.createColorScheme(context, colorSchemeName, dark)
                        appliedTheme = themeKey
                        TextMateRegistry.createLanguage(context, file.name)?.let(::setEditorLanguage)
                        val initial = draft?.text ?: file.content
                        if ("\r\n" in initial) lineSeparator = LineSeparator.CRLF
                        setText(initial)
                        isEditable = draft != null
                        searcher.setCyclicJumping(true)
                        if (draft != null) {
                            val row = draft.line.coerceIn(0, lineCount - 1)
                            setSelection(row, draft.column.coerceIn(0, text.getColumnCount(row)))
                            subscribeEvent(SelectionChangeEvent::class.java) { _, _ ->
                                draft.line = cursor.leftLine
                                draft.column = cursor.leftColumn
                            }
                            subscribeEvent(ContentChangeEvent::class.java) { _, _ ->
                                draft.text = text.toString()
                                undo = canUndo()
                                redo = canRedo()
                            }
                        }
                        undo = false
                        redo = false
                        editor = this
                    }
                },
                modifier = Modifier.fillMaxWidth().weight(1f).testTag("sora"),
                onRelease = { view ->
                    if (editor === view) editor = null
                    view.release()
                },
                update = { view ->
                    if (view.isWordwrap != wrap) view.isWordwrap = wrap
                    view.setTextSize(fontSizeSp)
                    val themeKey = TextMateRegistry.themeIdForScheme(colorSchemeName, dark)
                    if (appliedTheme != themeKey) {
                        view.colorScheme = TextMateRegistry.createColorScheme(view.context, colorSchemeName, dark)
                        appliedTheme = themeKey
                    }
                },
            )
        }
    }
    if (confirm && draft != null) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(uiText("Kaydedilmemiş değişiklikler")) },
            text = { Text(file.name) },
            confirmButton = {
                TextButton({ confirm = false; save(draft, true) }, enabled = !conflict && !draft.saving) {
                    Text(uiText("Kaydet"))
                }
            },
            dismissButton = {
                Column {
                    TextButton({ confirm = false }) { Text(uiText("Düzenlemeye dön")) }
                    TextButton({ confirm = false; drafts.discard(draft); close() }, enabled = !draft.saving) {
                        Text(uiText("Taslağı sil"))
                    }
                }
            },
        )
    }
    diff?.let { (base, changed) ->
        val lines by produceState<List<String>?>(null, base, changed) {
            value = withContext(Dispatchers.Default) { teamDiff(base, changed).lines() }
        }
        AlertDialog(
            onDismissRequest = { diff = null },
            title = { Text(file.name) },
            text = {
                if (lines == null) CircularProgressIndicator()
                else SelectionContainer {
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 440.dp)) {
                        items(lines.orEmpty()) { DiffLine(it) }
                    }
                }
            },
            confirmButton = { TextButton({ diff = null }) { Text(uiText("Kapat")) } },
        )
    }
}

@Composable
internal fun EditorTabBar(
    tabs: List<EditorTabItem>,
    activePath: String,
    drafts: EditorDrafts,
    onSelect: (String) -> Unit,
    onClose: (String) -> Unit,
    onCloseOthers: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .horizontalScroll(rememberScrollState())
            .selectableGroup()
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .testTag("editor-tab-bar"),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEach { tab ->
            val isActive = tab.path == activePath
            val isDirty = drafts.find(tab.path)?.dirty == true
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (isActive) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(
                    width = if (isActive) 1.dp else 0.75.dp,
                    color = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                ),
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .heightIn(min = 36.dp),
            ) {
                Row(
                    modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .semantics(mergeDescendants = true) {
                                role = Role.Tab
                                selected = isActive
                                contentDescription = tab.name
                                if (isDirty) stateDescription = uiText("Kaydedilmemiş değişiklikler")
                            }
                            .testTag("editor-tab-${tab.name}")
                            .clickable(role = Role.Tab) { if (!isActive) onSelect(tab.path) }
                            .padding(horizontal = 6.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = (if (isDirty) "● " else "") + tab.name,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (isActive) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 140.dp),
                        )
                    }
                    IconButton(
                        onClick = { onClose(tab.path) },
                        modifier = Modifier.size(28.dp).testTag("editor-tab-close-${tab.name}"),
                    ) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = uiText("Sekmeyi Kapat"),
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }
        }
        if (tabs.size > 2) {
            TextButton(
                onClick = onCloseOthers,
                modifier = Modifier.testTag("editor-close-other-tabs"),
            ) {
                Text(uiText("Diğerlerini Kapat"), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
internal fun DiffLine(line: String, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val (bg, fg) = when (line.firstOrNull()) {
        '+' -> colors.tertiaryContainer to colors.onTertiaryContainer
        '-' -> colors.errorContainer to colors.onErrorContainer
        '@' -> colors.secondaryContainer to colors.onSecondaryContainer
        else -> colors.surface to colors.onSurface
    }
    Text(
        line,
        modifier.fillMaxWidth().background(bg).padding(horizontal = 6.dp, vertical = 2.dp),
        color = fg,
        fontFamily = FontFamily.Monospace,
        style = MaterialTheme.typography.bodySmall,
    )
}

@Composable
private fun EditorSearch(editor: CodeEditor?, editable: Boolean) {
    var query by remember { mutableStateOf("") }
    var replacement by remember { mutableStateOf("") }
    var count by remember(editor) { mutableIntStateOf(0) }
    val searcher = editor?.searcher
    DisposableEffect(editor) {
        val receiver = editor?.subscribeEvent(PublishSearchResultEvent::class.java) { _, _ ->
            count = if (searcher?.hasQuery() == true) searcher.matchedPositionCount else 0
        }
        onDispose {
            receiver?.unsubscribe()
            if (editor?.isReleased == false) editor.searcher.stopSearch()
        }
    }
    LaunchedEffect(editor, query) {
        count = 0
        if (query.isEmpty()) searcher?.stopSearch()
        else searcher?.search(query, SearchOptions(SearchOptions.TYPE_NORMAL, false))
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            query,
            { query = it },
            Modifier.weight(1f).testTag("editor-find-input"),
            singleLine = true,
            label = { Text(uiText("Bul")) },
        )
        Text(count.toString(), Modifier.padding(horizontal = 8.dp))
        TextButton({ searcher?.gotoPrevious() }, enabled = count > 0) { Text(uiText("Önceki")) }
        TextButton({ searcher?.gotoNext() }, enabled = count > 0) { Text(uiText("Sonraki")) }
    }
    if (editable) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                replacement,
                { replacement = it },
                Modifier.weight(1f).testTag("editor-replace-input"),
                singleLine = true,
                label = { Text(uiText("Yeni metin")) },
            )
            TextButton({ searcher?.replaceCurrentMatch(replacement) }, enabled = count > 0) { Text(uiText("Değiştir")) }
            TextButton(
                { searcher?.replaceAll(replacement) },
                enabled = count > 0 && count.toLong() * replacement.length <= 262144,
            ) { Text(uiText("Tümü")) }
        }
    }
}
