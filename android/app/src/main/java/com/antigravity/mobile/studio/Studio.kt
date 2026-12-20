package com.antigravity.mobile.studio

import com.antigravity.mobile.uiText

import android.app.Application
import android.util.AtomicFile
import androidx.compose.runtime.*
import com.antigravity.mobile.runtime.*
import com.antigravity.mobile.viewmodel.IdeViewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import java.io.File
import kotlin.math.roundToInt
import java.util.UUID
import kotlin.concurrent.thread

internal class Studio(private val app: Application, val ide: IdeViewModel, private val scope: CoroutineScope) : Desk {
    val nativeArm = android.os.Process.is64Bit() && android.os.Build.SUPPORTED_ABIS.firstOrNull() == "arm64-v8a"
    val engines = Engines(app,ide.runtime)
    val base = ide.runtime.projectsDir.canonicalFile.apply { mkdirs() }
    val projects get() = base.listFiles().orEmpty().filter {
        it.isDirectory && it.absoluteFile == it.canonicalFile && !it.name.startsWith(".")
    }.map { it.name }.sorted()
    val files get() = ProjectFiles(project(room.project))
    private val storage = AtomicFile(File(app.filesDir,"studio-v1.json"))
    var error by mutableStateOf("")
    private var locked = false
    override var data by mutableStateOf(load())
        private set
    val room get() = requireNotNull(data.room())
    var busy by mutableStateOf("")
    var auth by mutableStateOf("")
    var console by mutableStateOf<String?>(null)
    var activeTerminalAgent by mutableStateOf<Agent?>(null)
    var detectedAuthUrl by mutableStateOf("")
    var detectedAuthCode by mutableStateOf("")
    @Volatile private var process: Process? = null
    @Volatile private var silentCancel: Boolean = false
    private var job: Job? = null
    var revision by mutableIntStateOf(0)
    var permission by mutableStateOf<Pair<Agent,String>?>(null)
    private var reply: CompletableDeferred<Boolean>? = null
    private val permissionLock = Mutex()
    private val activeRooms = mutableStateMapOf<String,Boolean>()
    val teamActive get() = activeRooms.containsKey(room.id)
    fun beginTeam(id:String) {
        check(id !in activeRooms && idle) { uiText("Çalışan görev var.") }
        activeRooms[id] = true
    }
    fun endTeam(id:String) { activeRooms.remove(id) }
    fun messageAgent(agent:Agent, text:String) = guarded {
        require(text.isNotBlank())
        save(data.update(room.copy(mail=(room.mail + TeamMessage("Sen",agent,clean(text).take(900))).takeLast(40))))
    }
    fun clearTeamRun() = guarded {
        check(!teamActive)
        val keys = room.imageKeys
        change(room.withoutRun())
        if (room.pending.isEmpty()) teamImages.remove(keys)
    }
    val teamImages = TeamImages(File(app.cacheDir,"team-images"))
    private fun changes() = TeamChanges(files, File(app.noBackupFilesDir,"team-undo/"+ UUID.nameUUIDFromBytes(room.id.toByteArray())))
    val undoPaths get() = runCatching { changes().paths() }.getOrDefault(emptyList())
    fun undoLast() = work(uiText("Geri alınıyor…")) {
        val history = changes()
        withContext(Dispatchers.IO + NonCancellable) { history.undo() }
        save(data.note(room.project,uiText("Son ekip değişikliği geri alındı.")))
    }
    val edits get() = room.proposals
    var output by mutableStateOf("")
    var draft by mutableStateOf("")
    private val drafts = mutableMapOf<String,String>()
    val idle get() = busy.isEmpty()

    private fun project(name: String): File {
        if (name == ".projects") return base
        if (name == ".home") return requireNotNull(base.parentFile)
        val file = File(base,name)
        require(name.isNotBlank() && !name.startsWith(".") && file.parentFile == base &&
            file.canonicalFile == file.absoluteFile && file.isDirectory) { uiText("Proje taşındı veya silindi. Başka bir proje açın.") }
        return file
    }
    private fun newRoom(project: String) = newTeamRoom(UUID.randomUUID().toString(), project,
        ide.runtime.readWorkspaceContextStore().defaultTeamMode)

    private fun load(): StudioData {
        if (storage.baseFile.exists() || File(storage.baseFile.path+".bak").exists()) {
            try {
                val state = studioJson.decodeFromString<StudioData>(String(storage.readFully(),Charsets.UTF_8))
                requireNotNull(state.room())
                return state.copy(rooms=state.rooms.map(Room::recoverRun))
            } catch (e: Exception) {
                error = uiText("Oturum kaydı okunamadı. Eski dosyayı korumak için kayıt durduruldu.")
                locked = true
            }
        }
        val name = projects.firstOrNull() ?: "Başlangıç"
        File(base,name).mkdirs()
        val room = newRoom(name)
        return StudioData(listOf(room),room.id)
    }
    override fun save(next: StudioData) {
        check(!locked) { uiText("Oturum kaydı kilitli.") }
        val bytes = studioJson.encodeToString(next).toByteArray()
        val stream = storage.startWrite()
        try {
            stream.write(bytes)
            storage.finishWrite(stream)
            data = next
        } catch (e: Exception) { storage.failWrite(stream);throw e }
    }
    fun guarded(block: ()->Unit) {
        try { block() } catch (e: Exception) { error = clean(e.message.orEmpty()).ifBlank { uiText("İşlem tamamlanamadı.") } }
    }
    fun change(r: Room) = guarded { if (idle && !teamActive && r.id == room.id) save(data.update(r)) }
    fun roomFor(dir: File, select: Boolean): Room {
        val canonical = dir.canonicalFile
        val key = when {
            canonical == base -> ".projects"
            canonical == base.parentFile -> ".home"
            canonical.parentFile == base && canonical.isDirectory && !canonical.name.startsWith(".") -> canonical.name
            else -> error(uiText("Ekip için Yerel Projeler altında bir proje seçin."))
        }
        val target = room.takeIf { it.project == key } ?: data.rooms.firstOrNull { it.project == key }
            ?: newRoom(key).also { save(data.copy(rooms=listOf(it)+data.rooms)) }
        if (select && room.id != target.id && idle) switch(target.id)
        return target
    }
    fun switch(id: String) = guarded {
        check(idle)
        val target = data.rooms.first { it.id == id }
        project(target.project)
        output=""
        drafts[room.id] = draft
        save(data.copy(current=id))
        draft = drafts[id].orEmpty()
    }
    fun create(name: String, newProject: Boolean, template:String="empty") = guarded {
        check(idle)
        val folder = name.trim()
        if (newProject) {
            require(folder.matches(Regex("""[\p{L}\p{N}_-][\p{L}\p{N} _.-]{0,60}"""))) { uiText("Geçerli bir proje adı yazın.") }
            if (template!="empty") require(folder.matches(Regex("[a-zA-Z0-9._-]+"))) { uiText("Şablon için boşluksuz ASCII adı seçin.") }
            check(File(base,folder).mkdir()) { uiText("Bu ad zaten kullanılıyor.") }
        }
        project(folder)
        if (newProject && template != "empty") {
            ide.runtime.createProjectWithTemplate(folder,template).getOrThrow()
        }
        val r = newRoom(folder)
        save(data.copy(rooms=listOf(r)+data.rooms))
        switch(r.id)
    }
    fun branch(index:Int) = guarded {
        check(idle)
        val copy=room.fork(UUID.randomUUID().toString(),index)
        save(data.copy(rooms=listOf(copy)+data.rooms))
        switch(copy.id)
    }
    fun memory(note: String) = guarded { if (idle) save(data.note(room.project,note)) }
    fun clearNotes() = guarded { if (idle) save(data.copy(memory=data.memory-room.project)) }
    fun profile(a: Agent,p: Profile,key: String) = guarded {
        check(idle)
        if (p.api && key.isNotBlank()) engines.keys.save(a,key)
        save(data.copy(profiles=data.profiles+(a to p.copy(model=p.model.trim()))))
        if (a==Agent.AGY && p.enabled && ide.runtime.hasSavedOAuthToken()) ide.refreshLiveQuota()
        revision++
    }
    fun forget(a: Agent) = guarded {
        if (idle) {
            engines.keys.save(a,"")
            profile(a,data.profile(a).copy(enabled=false),"")
        }
    }
    override fun quota(): Map<Agent, Int> {
        val result = mutableMapOf<Agent, Int>()
        val st = ide.uiState.value
        val agyModelId = data.profile(Agent.AGY).model.ifBlank { st.selectedModelId }
        val agyItem = st.quota.models.firstOrNull { it.id == agyModelId }
        val agyFrac = agyItem?.remainingFraction
            ?: st.providerQuotas[com.antigravity.mobile.data.ActiveProvider.AGY]
                ?.groups?.flatMap { it.buckets }?.mapNotNull { it.remainingFraction }?.minOrNull()
        if (agyFrac != null) result[Agent.AGY] = (agyFrac * 100.0).roundToInt().coerceIn(0, 100)

        val codexFrac = st.providerQuotas[com.antigravity.mobile.data.ActiveProvider.CODEX]
            ?.groups?.flatMap { it.buckets }?.mapNotNull { it.remainingFraction }?.minOrNull()
        if (codexFrac != null) result[Agent.CODEX] = (codexFrac * 100.0).roundToInt().coerceIn(0, 100)

        val claudeFrac = st.providerQuotas[com.antigravity.mobile.data.ActiveProvider.CLAUDE]
            ?.groups?.flatMap { it.buckets }?.mapNotNull { it.remainingFraction }?.minOrNull()
        if (claudeFrac != null) result[Agent.CLAUDE] = (claudeFrac * 100.0).roundToInt().coerceIn(0, 100)
        return result
    }
    override fun available() = available(room)
    fun available(target: Room) = Agent.entries.filter { a ->
        val p = data.profile(a)
        (nativeArm || p.api) && target.permits(p) && engines.ready(a,p)
    }
    override fun status(text: String) { busy=text }
    override fun propose(edit: Edit) {
        if (edit !in edits) save(data.update(room.copy(proposals=edits+edit)))
    }
    fun reject(edit: Edit) = change(room.resolveProposals(setOf(edit)))
    fun applyTogether(selected:List<Edit> = edits) = commit(selected)
    private fun commit(selected: List<Edit>, batch:List<Edit> = selected) = work(uiText("Öneriler birleştiriliyor…")) {
        check(selected.isNotEmpty() && edits.containsAll(selected)) { uiText("Öneriler değişti.") }
        val history = changes()
        withContext(Dispatchers.IO + NonCancellable) { history.apply(batch) }
        save(data.update(room.resolveProposals(selected.toSet()))
            .note(room.project,uiText("Kaydedildi • ") + selected.map { it.path }.distinct().joinToString()))
    }
    override suspend fun approve(a: Agent, task: String): Boolean = permissionLock.withLock {
        val request = CompletableDeferred<Boolean>()
        reply = request
        permission = a to task
        try { request.await() } finally { permission=null;reply=null }
    }
    fun respond(yes: Boolean) { reply?.complete(yes) }
    override suspend fun ask(a: Agent, p: Profile, prompt: String) = engines.generate(a, p, prompt)
    override suspend fun ask(a: Agent, p: Profile, prompt: String, options: AgentRunOptions) =
        engines.generate(a, p, prompt, options)
    fun cancel() {
        if (job?.isActive != true) return
        busy=uiText("Durduruluyor…")
        job?.cancel()
        process?.destroy()
    }
    private fun work(label: String, action: suspend ()->Unit) {
        if (!idle) return
        if (hasWork()) { error=uiText("Diğer oturumdaki yazma işleminin tamamlanmasını bekleyin.");return }
        error=""
        busy=label
        auth=""
        job=scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                if (!silentCancel) error=uiText("İşlem durduruldu.")
                silentCancel = false
                throw e
            } catch (e: Exception) {
                error=clean(e.message ?: uiText("İşlem tamamlanamadı.")).take(480)
            } finally {
                busy=""
                revision++
            }
        }
    }
    fun shell(command: String) = work(uiText("Terminal çalışıyor…")) {
        check(nativeArm) { "Yerel terminal ARM64 gerektirir." }
        output = ""
        val term = ide.termuxManager
        check(term.ensureBootstrapReady()) { uiText("Gömülü terminal hazır değil.") }
        val pb = ProcessBuilder("/system/bin/sh",term.termuxShScript.absolutePath,"-c",command)
            .directory(files.root).redirectErrorStream(true)
        pb.environment().putAll(term.buildEnvExtras())
        output = try { clean(runCli(pb,null)).takeLast(18000).ifBlank { uiText("İşlem tamamlandı.") } }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { clean(e.message.orEmpty()) }
    }
    fun hasWork() = ide.uiState.value.isSendingPrompt || ide.uiState.value.busyWorkspaces.isNotEmpty()
    fun write(edit: Edit, content: String = edit.after) = commit(listOf(edit), listOf(edit.copy(after=content)))
    fun install(a: Agent) = work(uiText("Kurulum başlıyor…")) {
        val owner = currentCoroutineContext()[Job]
        val foreground = !AntigravityEngineService.isRunning
        if (foreground) AntigravityEngineService.start(app,uiText("{0} kuruluyor", a.title),false)
        try {
            auth = engines.packages.install(a) { msg ->
                scope.launch { if (owner?.isActive==true) busy=msg }
            }
            if (a == Agent.AGY) {
                withContext(Dispatchers.IO) {
                    ide.runtime.stopAcp()
                    ide.runtime.prepareSandbox()
                }
                if (ide.runtime.hasSavedOAuthToken()) {
                    ide.bootstrapStandalone(silentWhenNotAuthed = true)
                }
                ide.refreshLocalState(force = true)
            }
        } finally {
            if (foreground) AntigravityEngineService.stop(app)
        }
    }
    var openCodeModels by mutableStateOf(emptyList<String>())
        private set
    fun refreshOpenCodeModels() = work(uiText("Modelleri Yenile")) {
        val lines = withContext(Dispatchers.IO) {
            val pb = engines.packages.launch(Agent.OPENCODE, engines.scratch, listOf("models","--pure"))
            runCli(pb, null).lineSequence().map(String::trim).filter(::validOpenCodeModel).distinct().sorted().toList()
        }
        check(lines.isNotEmpty()) { uiText("OpenCode yanıt vermedi.") }
        openCodeModels = lines
    }

    fun terminalInput(value: String) {
        val proc = process ?: return
        scope.launch(Dispatchers.IO) {
            runCatching { synchronized(proc) { proc.outputStream.write(value.toByteArray());proc.outputStream.flush() } }
        }
    }
    fun closeTerminal() {
        silentCancel = true
        cancel()
        console=null
        activeTerminalAgent=null
        detectedAuthUrl=""
        detectedAuthCode=""
        auth=""
        error=""
    }
    fun notifyAuthUrlFromBridge(url: String) {
        if (console != null && (url.startsWith("http://") || url.startsWith("https://"))) {
            detectedAuthUrl = url.trim()
        }
    }
    fun terminal(a: Agent,args: List<String>) = work(a.title) {
        val isLoginFlow = "login" in args && "status" !in args
        val tty = args.isEmpty() || isLoginFlow || (a == Agent.OPENCODE && "--agent" in args)
        activeTerminalAgent = a
        detectedAuthUrl = ""
        detectedAuthCode = ""
        console=""
        val foreground = isLoginFlow && !AntigravityEngineService.isRunning
        if (foreground) AntigravityEngineService.start(app, uiText("{0} girişi sürüyor", a.title), false)
        val queue = StringBuffer()
        val builder = try { withContext(Dispatchers.IO) {
            val cwd = if (a == Agent.OPENCODE && !isLoginFlow)
                File(ide.uiState.value.activeWorkspace).takeIf { it.isDirectory } ?: files.root
            else if (tty) files.root else engines.scratch
            engines.packages.launch(a,cwd,args,tty).redirectErrorStream(true)
        } } catch(e:Exception) {
            if (foreground) AntigravityEngineService.stop(app)
            console=null
            activeTerminalAgent=null
            throw e
        }
        val proc = try {
            withContext(Dispatchers.IO) { builder.start().also {process=it} }
        } catch (e: Exception) {
            if (foreground) AntigravityEngineService.stop(app)
            process?.destroyForcibly()
            process=null
            console=null
            activeTerminalAgent=null
            throw e
        }
        try {
            val reader = thread(isDaemon=true) {
                runCatching {
                    proc.inputStream.reader().use { input ->
                        val buf = CharArray(2048)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            synchronized(queue) {
                                queue.append(buf,0,n)
                                if (queue.length>50000) queue.delete(0,queue.length-30000)
                            }
                        }
                    }
                }
            }
            var last=""
            while (true) {
                val text = queue.toString()
                if (text!=last) {
                    last=text
                    val extractedUrl = LiveModelParsers.extractAuthUrlFromTerminal(text)
                    if (extractedUrl.isNotBlank() && detectedAuthUrl.isBlank()) {
                        detectedAuthUrl = extractedUrl
                    } else if (extractedUrl.isNotBlank() && extractedUrl.length > detectedAuthUrl.length && extractedUrl.startsWith(detectedAuthUrl.substringBefore('?'))) {
                        detectedAuthUrl = extractedUrl
                    }
                    val extractedCode = LiveModelParsers.extractDeviceCodeFromTerminal(text)
                    if (extractedCode.isNotBlank()) {
                        detectedAuthCode = extractedCode
                    }
                    console=text.replace(Regex("""\x1b\][^\x07\x1b]*(?:\x07|\x1b\\)|\x1b\[[0-?]*[ -/]*[@-~]|\x1b[()][0-9A-Za-z]"""),"")
                        .replace("\r\n","\n").replace('\r','\n').takeLast(9000)
                }
                if (!proc.isAlive) {
                    if (reader.isAlive) withContext(Dispatchers.IO) { reader.join(500) }
                    if (queue.toString()==last) break
                }
                delay(100)
            }
            val exitCode = proc.waitFor()
            val authedNow = when (a) {
                Agent.CODEX -> engines.hasCodexCliAuth()
                Agent.CLAUDE -> engines.hasClaudeCliAuth()
                Agent.OPENCODE -> false
                Agent.AGY -> engines.ready(a, Profile(enabled = true, api = false))
            }
            if (a != Agent.OPENCODE && isLoginFlow && (exitCode == 0 || authedNow) && engines.ready(a, Profile(enabled = true, api = false))) {
                val existing = data.profiles[a]
                val nextProfile = Profile(
                    enabled = true,
                    model = existing?.model.orEmpty(),
                    api = false,
                    inputRate = existing?.inputRate.orEmpty(),
                    outputRate = existing?.outputRate.orEmpty(),
                )
                save(data.copy(profiles = data.profiles + (a to nextProfile)))
                ide.refreshProviderModels(forceProbe = true)
            }
            console=console.orEmpty()+"\n\n"+uiText("Oturum sona erdi • {0}",exitCode)
        } finally {
            process=null
            terminate(proc)
            if (foreground) AntigravityEngineService.stop(app)
        }
    }
}
