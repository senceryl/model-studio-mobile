package com.modelstudio.mobile.ui.workspace

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.modelstudio.mobile.runtime.*
import com.modelstudio.mobile.uiText
import com.modelstudio.mobile.viewmodel.EditorDraft
import io.github.rosemoe.sora.widget.CodeEditor
import kotlinx.coroutines.*

@Composable
internal fun LanguageTools(
    manager: EmbeddedTermuxManager,
    workspace: String,
    draft: EditorDraft,
    editor: CodeEditor,
    onOpenTarget: (String, Int) -> Unit = { _, _ -> },
) {
    val tool = remember(draft.path) { languageTool(draft.path) } ?: return
    val scope = rememberCoroutineScope()
    var server by remember { mutableStateOf<LanguageServer?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var panel by remember { mutableStateOf(false) }
    var matches by remember { mutableStateOf<List<LspHint>?>(null) }
    val active = server
    DisposableEffect(workspace, draft) { onDispose { server?.close() } }
    val diagnostics = active?.diagnostics?.collectAsState()?.value.orEmpty()
    fun run(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        status = ""
        scope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { status = tool.command + " · " + (e.message ?: "LSP"); panel = true }
            finally { busy = false }
        }
    }
    LaunchedEffect(active, draft.text) {
        matches = null
        if (active != null) {
            delay(300)
            try { active.change(draft.text) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { active.close(); server = null; status = tool.command + " · offline" }
        }
    }
    fun query(action: String) = run {
        val text = draft.text
        val row = editor.cursor.leftLine
        val column = editor.cursor.leftColumn
        val result = active?.query(action,text,row,column).orEmpty()
        if (text == draft.text && row == editor.cursor.leftLine && column == editor.cursor.leftColumn) matches = result
    }
    TextButton({ panel = true }) { Text(if (busy) "LSP …" else if (active == null) "LSP" else "LSP · " + diagnostics.size) }
    if (active != null) {
        TextButton({ query("completion") },enabled = !busy) { Text(uiText("Tamamla")) }
        TextButton({ query("hover") },enabled = !busy) { Text(uiText("Bilgi")) }
        TextButton({ query("definition") },enabled = !busy) { Text(uiText("Tanım")) }
    }
    if (panel) AlertDialog(onDismissRequest = { panel = false },title = { Text(tool.command) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (busy) LinearProgressIndicator()
                if (status.isNotBlank()) Text(status)
                if (active == null) {
                    Text(uiText("Dil sunucusu yerel Termux ortamında bu proje için çalışır."))
                    tool.install?.let { cmd ->
                        Text(cmd)
                        OutlinedButton({ run {
                            val result = manager.runBashCommand(cmd,timeoutSec = 900)
                            status = "exit " + result.exitCode + "\n" + result.output.takeLast(280)
                        } }, enabled = !busy) { Text(uiText("Kur")) }
                    }
                } else {
                    TextButton({ panel = false; matches = diagnostics }) { Text(uiText("Tanılar") + " · " + diagnostics.size) }
                }
            }
        },
        confirmButton = {
            TextButton({
                if (active != null) { active.close(); server = null; panel = false }
                else run {
                    val next = LanguageServer(scope,manager,workspace,draft.path,tool)
                    try { next.start(draft.text); server = next; panel = false }
                    finally { if (server !== next) next.close() }
                }
            },enabled = !busy) { Text(if (active == null) uiText("Başlat") else uiText("Durdur")) }
        }, dismissButton = { TextButton({ panel = false }) { Text(uiText("Kapat")) } })
    matches?.let { rows ->
        AlertDialog(onDismissRequest = { matches = null },title = { Text("LSP · " + rows.size) },
            text = {
                LazyColumn(Modifier.heightIn(max = 400.dp)) {
                    items(rows) { hint ->
                        Text(hint.label,Modifier.fillMaxWidth().clickable {
                            val cursor = editor.cursor
                            val row = cursor.leftLine
                            val col = cursor.leftColumn
                            if (hint.insert != null && (hint.line == null || hint.line == row)) {
                                val line = editor.text.getLineString(row)
                                val prefix = line.take(col).takeLastWhile { it == '_' || it.isLetterOrDigit() }
                                val left = hint.start ?: (col - prefix.length)
                                val right = hint.end ?: col
                                if (left in 0..col && right in col..line.length)
                                    editor.text.replace(row,left,row,right,hint.insert)
                            } else if (hint.targetPath != null) {
                                onOpenTarget(hint.targetPath, hint.targetLine ?: 0)
                            } else if (hint.line != null && hint.line in 0 until editor.lineCount) {
                                editor.setSelection(hint.line,0)
                                editor.ensureSelectionVisible()
                            }
                            matches = null
                        }.padding(12.dp))
                    }
                }
            },confirmButton = { TextButton({ matches = null }) { Text(uiText("Kapat")) } })
    }
}
