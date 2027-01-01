package com.modelstudio.mobile.ui.studio

import com.modelstudio.mobile.studio.*

import com.modelstudio.mobile.uiText

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.modelstudio.mobile.viewmodel.IdeUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun teamBoardStatus(r: Room, active: Boolean) = when {
    active -> uiText("Çalışıyor")
    r.pending.isNotEmpty() -> if (r.finalReview) uiText("Son yanıt bekliyor") else uiText("Duraklatıldı")
    r.board.any { it.status == "rejected" } -> uiText("Eksik inceleme")
    r.board.isNotEmpty() -> uiText("Tamamlandı")
    else -> uiText("Hazır")
}

@Composable
internal fun TeamAvailabilityHint(r: Room, available: List<Agent>) {
    val helpers = available.filter { r.accepts(it) }
    val hint = when {
        available.isEmpty() -> uiText("Etkin ajan bulunamadı. Bağlantı, fiyat ve bütçeyi kontrol edin.")
        r.leader != null && r.leader !in available -> uiText("Seçili ana ajan hazır değil.")
        !r.team -> uiText("Alt görevler kapalı. Yalnızca ana ajan çalışır.")
        helpers.isEmpty() -> uiText("Görev devri için başka bir ajana izin verin.")
        else -> uiText("Yardımcı adayları · ") + helpers.joinToString { it.title }
    }
    Text(hint,style=MaterialTheme.typography.bodySmall)
}

@Composable
internal fun TeamBoard(s: Studio, state: IdeUiState, resume: () -> Unit, openLink: (String) -> Unit) {
    val r = s.room
    var action by remember(r.id) { mutableStateOf("") }
    var expanded by remember(r.id) { mutableStateOf("") }
    var recipient by remember(r.id) { mutableStateOf(Agent.CODEX) }
    var message by remember(r.id) { mutableStateOf("") }
    val editable = !s.teamActive && s.idle && !state.isSendingPrompt
    val paths by produceState(emptyList<String>(), r.id, s.revision) {
        value = withContext(Dispatchers.IO) { s.undoPathsFor(r) }
    }
    val done = r.board.count { it.status == "completed" }
    Card(modifier=Modifier.fillMaxWidth(), colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement=Arrangement.spacedBy(10.dp)) {
            Text(uiText("Görev panosu"),style=MaterialTheme.typography.titleMedium, fontWeight=FontWeight.Bold)
            Text("${r.project}  ·  ${teamBoardStatus(r,s.teamActive)}",style=MaterialTheme.typography.labelLarge,
                color=MaterialTheme.colorScheme.primary)
            if (r.board.isNotEmpty()) {
                LinearProgressIndicator(progress = { done.toFloat()/r.board.size }, modifier=Modifier.fillMaxWidth())
                Text(uiText("{1} / {0} tamamlandı", r.board.size, done),style=MaterialTheme.typography.labelMedium)
            } else if (s.teamActive) LinearProgressIndicator(modifier=Modifier.fillMaxWidth())
            else Text(uiText("Yardımcı görevler burada görünür. Birden çok adım için alt ajanları etkinleştirip /teamwork kullanın."),
                style=MaterialTheme.typography.bodySmall)
            if (r.runTokens > 0 || r.runCost > 0) Text(uiText("Son görev toplamı · {0} token · {1} USD", r.runTokens, usd(r.runCost)),
                style=MaterialTheme.typography.labelMedium)
            r.board.forEach { item ->
                val label = when(item.status) {
                    "running" -> uiText("Çalışıyor")
                    "failed" -> uiText("Hata")
                    "completed" -> uiText("Bitti")
                    "rejected" -> uiText("Reddedildi")
                    else -> uiText("Sırada")
                }
                val open = expanded == item.id
                Surface(onClick={ expanded=if (open) "" else item.id },
                    color=MaterialTheme.colorScheme.surface, shape=MaterialTheme.shapes.medium, modifier=Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(5.dp)) {
                        Text("${item.id}  ·  ${item.agent.title}  ·  $label",style=MaterialTheme.typography.labelLarge,
                            color=if (item.status=="failed") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                        val routing = listOf(item.model,item.effort).filter { it.isNotBlank() }.joinToString(" · ")
                        if (routing.isNotBlank()) Text(uiText("İstenen · {0}", routing),style=MaterialTheme.typography.labelMedium)
                        Text(item.task, maxLines=if (open) Int.MAX_VALUE else 2, style=MaterialTheme.typography.bodyMedium)
                        if (item.dependsOn.isNotEmpty()) Text(uiText("Ön koşul · {0}", item.dependsOn.joinToString()),style=MaterialTheme.typography.bodySmall)
                        if (open) {
                            if (item.report.isNotBlank()) com.modelstudio.mobile.ui.chat.MarkdownContent(
                                item.report,workspacePath=state.activeWorkspace,onLinkClick=openLink)
                            Text(uiText("{0} token · {1} USD", item.tokens, usd(item.cost)),style=MaterialTheme.typography.labelMedium)
                            TextButton(onClick={recipient=item.agent;action="mail"}) { Text(uiText("Ajana not bırak")) }
                        }
                    }
                }
            }
            if (!s.teamActive && r.pending.isEmpty() && r.interruptedRun != null) {
                Text(r.interruptedRun.pending.take(240),style=MaterialTheme.typography.bodySmall)
                Button(onClick=resume,enabled=editable,modifier=Modifier.fillMaxWidth()) {
                    Text(uiText("Eksik adımlardan devam et"))
                }
            }
            if (!s.teamActive && r.pending.isNotEmpty()) {
                if (!r.finalReview) Text(r.pending.take(240),style=MaterialTheme.typography.bodySmall)
                Text(r.messages.lastOrNull { it.author == "Duraklatıldı" }?.text ?: uiText("Yarım kalan bir görev var."),
                    style=MaterialTheme.typography.bodySmall)
                Button(onClick=resume,enabled=editable,modifier=Modifier.fillMaxWidth()) {
                    Text(if (r.finalReview) uiText("Yalnızca son yanıtı tamamla") else uiText("Eksik adımlardan devam et"))
                }
                TextButton(onClick={action="discard"},enabled=editable) { Text(uiText("Bekleyen görevi kapat")) }
            }
            OutlinedButton(onClick={action="mail"},modifier=Modifier.fillMaxWidth()) { Text(uiText("Ajan mesajları · {0}", r.mail.size)) }
            Text(r.saveHint(),
                style=MaterialTheme.typography.bodySmall)
            OutlinedButton(enabled=editable,onClick={action="files"}) { Text(uiText("Proje dosyaları · {0}", r.attached.size)) }
            if (r.proposals.isNotEmpty()) Button(onClick={action="merge"},enabled=editable && !s.hasWork()) {
                Text(uiText("{0} öneriyi incele", r.proposals.size))
            }
            if (paths.isNotEmpty()) OutlinedButton(onClick={action="undo"},enabled=editable && !s.hasWork()) { Text(uiText("Son değişikliği geri al")) }
            if (s.error.isNotBlank()) Text(s.error, color=MaterialTheme.colorScheme.error)
        }
    }
    when (action) {
        "files" -> {
            var filter by remember { mutableStateOf("") }
            var selection by remember { mutableStateOf(r.attached) }
            val list by produceState<List<String>?>(null,r.id) {
                val root=s.files
                value=withContext(Dispatchers.IO) { (selection + root.list()).toList() }
            }
            AlertDialog(onDismissRequest={action=""},title={Text(uiText("Ekip dosyaları"))},text={
                Column {
                    Text(TEAM_FILE_HINT,style=MaterialTheme.typography.bodySmall)
                    OutlinedTextField(value=filter,onValueChange={filter=it},label={Text(uiText("Dosya ara"))},singleLine=true)
                    if (list==null) LinearProgressIndicator()
                    androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max=340.dp)) {
                        val matches = list.orEmpty().filter {it.contains(filter,true)}
                        items(matches.size) { index ->
                            val path=matches[index]
                            Row(Modifier.fillMaxWidth().clickable {
                                selection=if(path in selection) selection-path else selection+path
                            },verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                                Checkbox(path in selection,null,Modifier.padding(10.dp))
                                Text(path,style=MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            },confirmButton={Button(enabled=editable,onClick={s.change(r.copy(attached=selection));action=""}){Text(uiText("Kaydet · {0}", selection.size))}},
                dismissButton={TextButton(onClick={action=""}){Text(uiText("Vazgeç"))}})
        }
        "merge" -> TeamMergeDialog(s) { action="" }
        "discard","undo" -> AlertDialog(onDismissRequest={action=""}, title={Text(if(action=="undo") uiText("Geri alınsın mı?") else uiText("Görev kapatılsın mı?"))},
            text={ Text(if(action=="undo") paths.joinToString("\n") else uiText("Bekleyen adımlar silinir. Dosya önerileri ve sohbet korunur.")) },
            confirmButton={TextButton(enabled=editable,onClick={if(action=="undo") s.undoLast() else s.clearTeamRun();action=""}) { Text(uiText("Onayla")) }},
            dismissButton={TextButton(onClick={action=""}) { Text(uiText("Vazgeç")) }})
        "mail" -> AlertDialog(onDismissRequest={action=""},title={Text(uiText("Ajan mesajları"))},text={
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Text(uiText("Notlar, alıcının bu projedeki sonraki çağrısına eklenir."),style=MaterialTheme.typography.bodySmall)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    Agent.entries.forEach { a -> FilterChip(selected=recipient==a,onClick={recipient=a},label={Text(a.title)}) }
                }
                OutlinedTextField(value=message,onValueChange={message=it.take(900)},label={Text(uiText("Yeni not"))},maxLines=5)
                r.mail.asReversed().forEach {
                    Text("${it.from} → ${it.to.title}",style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.primary)
                    Text(it.text,style=MaterialTheme.typography.bodySmall)
                }
            }
        },confirmButton={Button(enabled=message.isNotBlank(), onClick={s.messageAgent(recipient,message); message=""}){ Text(uiText("Gönder")) }},
            dismissButton={TextButton(onClick={action=""}) { Text(uiText("Kapat")) }})
    }
}

@Composable
internal fun reviewedFiles(s: Studio, input: List<Edit>): Result<List<Edit>>? {
    val root = remember(s.room.id) { s.files }
    return key(s.room.id, input) {
        produceState<Result<List<Edit>>?>(null) {
            value = withContext(Dispatchers.IO) { runCatching { input.map(root::forReview) } }
        }.value
    }
}

@Composable
internal fun SaveFeedback(s: Studio, error: Throwable?, replacing: Boolean) {
    if (replacing) Text(uiText("Bu dosya zaten var. Kaydetmek, gösterilen mevcut içeriği değiştirir."))
    val reason = when {
        error != null -> error.message ?: uiText("İşlem tamamlanamadı.")
        s.hasWork() || s.teamActive -> uiText("Diğer oturumdaki yazma işleminin tamamlanmasını bekleyin.")
        else -> s.error
    }
    if (reason.isNotBlank()) Text(reason, color = MaterialTheme.colorScheme.error)
    if (!s.idle) LinearProgressIndicator()
}

@Composable
internal fun TeamMergeDialog(s: Studio, close: () -> Unit) {
    val edits = s.edits
    var selected by remember(edits) { mutableStateOf(edits.toSet()) }
    val reviewed = reviewedFiles(s, selected.toList())
    val batch = reviewed?.getOrNull()
    val preview by key(selected, batch) { produceState<Result<String>?>(null) {
        val input = batch ?: return@produceState
        value=withContext(Dispatchers.Default) {
            runCatching {
                mergeTeamEdits(input).joinToString("\n\n") {
                    "${it.path}  ·  ${it.by}\n" + teamDiff(it.before,it.after)
                }
            }
        }
    } }
    AlertDialog(onDismissRequest=close,title={Text(uiText("Değişiklikleri birleştir"))},text={
        Column(Modifier.verticalScroll(rememberScrollState())) {
            edits.forEachIndexed { index, edit ->
                Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                    Checkbox(edit in selected, enabled=s.idle, onCheckedChange={selected=if(it) selected+edit else selected-edit})
                    Text("${index+1}. ${edit.path} · ${edit.by}",style=MaterialTheme.typography.bodySmall)
                }
            }
            SaveFeedback(s, reviewed?.exceptionOrNull() ?: preview?.exceptionOrNull(),
                batch != null && batch != selected.toList())
            SelectionContainer { Text(preview?.getOrNull().orEmpty(),fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall) }
        }
    },confirmButton={
        Button(enabled=selected.isNotEmpty() && preview?.isSuccess==true && s.idle && !s.teamActive && !s.hasWork(),
            onClick={batch?.let { s.applyReviewed(selected.toList(), it, close) }}){Text(uiText("Uygula"))}
    },dismissButton={TextButton(onClick=close){Text(uiText("Vazgeç"))}})
}
