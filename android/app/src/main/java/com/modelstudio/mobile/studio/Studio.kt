package com.modelstudio.mobile.studio

import com.modelstudio.mobile.uiText

import android.app.Application
import android.util.AtomicFile
import androidx.compose.runtime.*
import com.modelstudio.mobile.runtime.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import java.io.File
import java.util.UUID
import kotlin.concurrent.thread

internal class Studio(
    private val app: Application,
    private val runtime: StudioRuntime,
    private val terminal: EmbeddedTermuxManager,
    private val scope: CoroutineScope,
    private val context: () -> StudioContext,
    private val callbacks: StudioCallbacks,
    private val hasDraft: (String) -> Boolean,
) : Desk {
    val nativeArm = android.os.Process.is64Bit() && android.os.Build.SUPPORTED_ABIS.firstOrNull() == "arm64-v8a"
    val engines = Engines(app,runtime)
    val base = runtime.projectsDir.canonicalFile.apply { mkdirs() }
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
    var terminalSession by mutableStateOf<PtySession?>(null)
        private set
    var activeTerminalAgent by mutableStateOf<Agent?>(null)
    var detectedAuthUrl by mutableStateOf("")
    var detectedAuthCode by mutableStateOf("")
    @Volatile private var process: Process? = null
    @Volatile private var silentCancel: Boolean = false
    private var job: Job? = null
    var revision by mutableIntStateOf(0)
    private val accountVersions = LongArray(Agent.entries.size)
    fun accountVersion(agent: Agent): Long = accountVersions[agent.ordinal]
    fun invalidateAccount(agent: Agent) { accountVersions[agent.ordinal]++ }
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
    val teamImages = TeamImages(File(app.noBackupFilesDir,"team-images"), File(app.cacheDir,"team-images"))
    private fun journal(target: Room) = File(app.noBackupFilesDir,"team-undo/"+ UUID.nameUUIDFromBytes(target.id.toByteArray()))
    private fun changes(target: Room = room) = TeamChanges(ProjectFiles(project(target.project)),journal(target))
    fun undoPathsFor(target: Room) = runCatching { changes(target).paths() }.getOrDefault(emptyList<String>())
    fun undoLast() = work(uiText("Geri alınıyor…")) {
        val history = changes()
        protectDrafts(room, history.paths())
        withContext(Dispatchers.IO + NonCancellable) { history.undo() }
        save(data.chatNote(room.id,uiText("Son ekip değişikliği geri alındı.")))
        callbacks.refreshFiles()
    }
    val edits get() = room.proposals
    var output by mutableStateOf("")
    var draft by mutableStateOf("")
    private val drafts = mutableMapOf<String,String>()
    val idle get() = busy.isEmpty()

    fun proposalPath(path: String): String {
        val root = when (room.project) {
            ".projects" -> base
            ".home" -> base.parentFile
            else -> File(base, room.project)
        }
        return File(root, path).absolutePath
    }

    private fun protectDrafts(target: Room, paths: List<String>) {
        val root = project(target.project)
        check(paths.none { hasDraft(File(root, it).absolutePath) }) {
            uiText("Önce açık taslağı kaydedin veya iptal edin.")
        }
    }

    private fun project(name: String): File {
        if (name == ".projects") return base
        if (name == ".home") return requireNotNull(base.parentFile)
        val file = File(base,name)
        require(name.isNotBlank() && !name.startsWith(".") && file.parentFile == base &&
            file.canonicalFile == file.absoluteFile && file.isDirectory) { uiText("Proje taşındı veya silindi. Başka bir proje açın.") }
        return file
    }
    private fun newRoom(project: String) = newTeamRoom(UUID.randomUUID().toString(), project,
        runtime.readWorkspaceContextStore().defaultTeamMode)

    private fun load(): StudioData {
        if (storage.baseFile.exists() || File(storage.baseFile.path+".bak").exists()) {
            try {
                val state = studioJson.decodeFromString<StudioData>(String(storage.readFully(),Charsets.UTF_8))
                requireNotNull(state.room())
                val markers = File(app.noBackupFilesDir, "team-undo").list().orEmpty()
                    .filter { it.endsWith(".pending") || it.endsWith(".undoing") }.map { it.substringBefore('.') }.toSet()
                if (markers.isNotEmpty()) state.rooms.filter { journal(it).name in markers }.forEach { target ->
                    guarded { changes(target).recover() }
                }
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
        val expired = data.retainedImages() - next.retainedImages()
        val bytes = studioJson.encodeToString(next).toByteArray()
        val stream = storage.startWrite()
        try {
            stream.write(bytes)
            storage.finishWrite(stream)
            data = next
        } catch (e: Exception) { storage.failWrite(stream);throw e }
        if (expired.isNotEmpty()) teamImages.remove(expired.toList())
    }
    fun guarded(block: ()->Unit) {
        try { block() } catch (e: Exception) { error = clean(e.message.orEmpty()).ifBlank { uiText("İşlem tamamlanamadı.") } }
    }
    fun change(r: Room) = guarded { if (idle && !teamActive && r.id == room.id) save(data.update(r)) }
    fun roomFor(dir: File, select: Boolean, session: String? = null): Room {
        val canonical = dir.canonicalFile
        val key = when {
            canonical == base -> ".projects"
            canonical == base.parentFile -> ".home"
            canonical.parentFile == base && canonical.isDirectory && !canonical.name.startsWith(".") -> canonical.name
            else -> error(uiText("Ekip için Yerel Projeler altında bir proje seçin."))
        }
        val target = data.rooms.firstOrNull { it.project == key && it.sessionKey == session }
            ?: room.takeIf { it.project == key } ?: data.rooms.firstOrNull { it.project == key }
            ?: newRoom(key).also { save(data.copy(rooms=listOf(it)+data.rooms)) }
        if (select && room.id != target.id && idle) switch(target.id)
        return target
    }
    fun freshChat(dir: File): Room {
        check(idle)
        val old = roomFor(dir, false)
        val fresh = newRoom(old.project).copy(leader=old.leader, team=old.team, allowed=old.allowed, mode=old.mode)
        save(data.copy(rooms=listOf(fresh)+data.rooms))
        switch(fresh.id)
        return fresh
    }

    fun switch(id: String) = guarded {
        check(idle)
        val target = data.rooms.first { it.id == id }
        project(target.project)
        output=""
        drafts[room.id] = draft
        save(data.copy(current=id,rooms=listOf(target)+data.rooms.filterNot { it.id == id }))
        draft = drafts[id].orEmpty()
    }
    fun create(name: String, newProject: Boolean, template:String="empty") = guarded {
        check(idle)
        val folder = name.trim()
        if (newProject) {
            require(folder.matches(Regex("""[\p{L}\p{N}_-][\p{L}\p{N} _.-]{0,60}"""))) { uiText("Geçerli bir proje adı yazın.") }
            if (template!="empty") require(folder.matches(Regex("[a-zA-Z0-9._-]+"))) { uiText("Şablon için boşluksuz ASCII adı seçin.") }
            if (template == "empty") check(File(base, folder).mkdir()) { uiText("Bu ad zaten kullanılıyor.") }
            else runtime.createProjectWithTemplate(folder, template).getOrThrow()
        }
        project(folder)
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
    fun memory(note: String) = guarded { if (idle) save(data.chatNote(room.id,note)) }
    fun clearNotes() = guarded { if (idle) save(data.update(room.copy(chatNotes=emptyList()))) }
    fun profile(a: Agent,p: Profile,key: String) = guarded {
        check(idle)
        val previous = data.profile(a)
        val authOrModeChanged = key.isNotBlank() || p.api != previous.api || (!p.enabled && previous.enabled)
        if (authOrModeChanged) invalidateAccount(a)
        if (p.api && key.isNotBlank()) engines.keys.save(a,key)
        save(data.copy(profiles=data.profiles+(a to p.copy(model=p.model.trim()))))
        if (a==Agent.AGY && p.enabled && runtime.agy.hasSavedOAuthToken()) callbacks.refreshQuota()
        revision++
    }
    fun forget(a: Agent) = guarded {
        if (idle) {
            engines.keys.save(a,"")
            profile(a,data.profile(a).copy(enabled=false),"")
        }
    }
    override fun quota() = context().quota(data.profile(Agent.AGY).model)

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
    private suspend fun saveBatch(target: Room, selected: List<Edit>, batch: List<Edit>): String {
        check(selected.isNotEmpty() && target.proposals.containsAll(selected)) { uiText("Öneriler değişti.") }
        protectDrafts(target, batch.map { it.path })
        val history = changes(target)
        val message = uiText("Kaydedildi • ") + selected.map { it.path }.distinct().joinToString()
        withContext(NonCancellable) {
            withContext(Dispatchers.IO) { history.apply(batch) }
            val latest = data.rooms.first { it.id == target.id }
            save(data.update(latest.resolveProposals(selected.toSet())).chatNote(target.id,message))
        }
        return message
    }

    suspend fun finishTeamEdits(start: Room, writable: Boolean): String {
        val target = data.rooms.first { it.id == start.id }
        val fresh = target.proposals - start.proposals.toSet()
        if (fresh.isEmpty()) return ""
        val pending = uiText("İnceleme bekliyor • {0}", fresh.map { it.path }.distinct().joinToString())
        if (!target.canAutoSave(start.proposals, fresh, writable)) return pending
        currentCoroutineContext().ensureActive()
        return try {
            saveBatch(target, fresh, fresh).also { revision++ }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            pending + "\n" + clean(e.message.orEmpty()).take(480)
        }
    }

    fun applyReviewed(selected: List<Edit>, batch: List<Edit>, done: () -> Unit) =
        work(uiText("Öneriler birleştiriliyor…")) {
            check(!teamActive && selected.map { it.path } == batch.map { it.path }) { uiText("Öneriler değişti.") }
            val message = saveBatch(room, selected, batch)
            callbacks.refreshFiles()
            android.widget.Toast.makeText(app, message, android.widget.Toast.LENGTH_SHORT).show()
            done()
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
        if (hasWork()) {
            error=uiText("Diğer oturumdaki yazma işleminin tamamlanmasını bekleyin.")
            android.widget.Toast.makeText(app, error, android.widget.Toast.LENGTH_LONG).show()
            return
        }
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
                android.widget.Toast.makeText(app, error, android.widget.Toast.LENGTH_LONG).show()
            } finally {
                busy=""
                revision++
            }
        }
    }
    fun shell(command: String) = work(uiText("Terminal çalışıyor…")) {
        check(nativeArm) { "Yerel terminal ARM64 gerektirir." }
        output = ""
        val term = terminal
        check(term.ensureBootstrapReady()) { uiText("Gömülü terminal hazır değil.") }
        val pb = ProcessBuilder("/system/bin/sh",term.termuxShScript.absolutePath,"-c",command)
            .directory(files.root).redirectErrorStream(true)
        pb.environment().putAll(term.buildEnvExtras())
        output = try { clean(runCli(pb,null, processes=engines.processes)).takeLast(18000).ifBlank { uiText("İşlem tamamlandı.") } }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { clean(e.message.orEmpty()) }
    }
    fun hasWork() = context().busy
    fun install(a: Agent) = work(uiText("Kurulum başlıyor…")) {
        val owner = currentCoroutineContext()[Job]
        val foreground = !StudioEngineService.isRunning
        val ticket = if (foreground) StudioEngineService.start(app,uiText("{0} kuruluyor", a.title),null) else null
        try {
            auth = engines.packages.install(a) { msg ->
                scope.launch { if (owner?.isActive==true) busy=msg }
            }
            if (a == Agent.AGY) {
                withContext(Dispatchers.IO) {
                    runtime.agy.stopAcp()
                    runtime.prepareSandbox()
                }
                callbacks.afterAgyInstall(runtime.agy.hasSavedOAuthToken())
            }
        } finally {
            StudioEngineService.releaseTemporary(app, ticket)
        }
    }
    var openCodeModels by mutableStateOf(emptyList<String>())
        private set
    fun refreshOpenCodeModels() = work(uiText("Modelleri Yenile")) {
        val lines = withContext(Dispatchers.IO) {
            val pb = engines.packages.launch(Agent.OPENCODE, engines.scratch, listOf("models","--pure"))
            runCli(pb, null, processes=engines.processes).lineSequence().map(String::trim).filter(::validOpenCodeModel).distinct().sorted().toList()
        }
        check(lines.isNotEmpty()) { uiText("OpenCode yanıt vermedi.") }
        openCodeModels = lines
    }

    fun terminalInput(value: String) {
        val pty = terminalSession
        if (pty != null) {
            pty.input(value)
            return
        }
        val proc = process ?: return
        val normalized = value.replace("\r\n", "\n").replace('\r', '\n')
        scope.launch(Dispatchers.IO) {
            runCatching { synchronized(proc) { proc.outputStream.write(normalized.toByteArray()); proc.outputStream.flush() } }
        }
    }
    fun closeTerminal() {
        silentCancel = true
        cancel()
        terminalSession?.close()
        terminalSession = null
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
    private fun isCliAuthenticated(a: Agent): Boolean = when (a) {
        Agent.CODEX -> engines.hasCodexCliAuth()
        Agent.CLAUDE -> engines.hasClaudeCliAuth()
        Agent.OPENCODE -> engines.hasOpenCodeCliAuth()
        Agent.AGY -> engines.ready(a, Profile(enabled = true, api = false))
    }
    fun terminal(a: Agent,args: List<String>) = work(a.title) {
        val isLoginFlow = "login" in args && "status" !in args
        val tty = args.isEmpty() || isLoginFlow || (a == Agent.OPENCODE && "--agent" in args)
        val useNativePty = tty && engines.packages.hasNativePty()
        val wasAuthed = isCliAuthenticated(a)
        activeTerminalAgent = a
        detectedAuthUrl = ""
        detectedAuthCode = ""
        console=""
        val foreground = (isLoginFlow || tty) && !StudioEngineService.isRunning
        val ticket = if (foreground) StudioEngineService.start(app, uiText("{0} girişi sürüyor", a.title), null) else null
        val queue = StringBuffer()
        val builder = try { withContext(Dispatchers.IO) {
            val cwd = if (a == Agent.OPENCODE && !isLoginFlow)
                File(context().workspace).takeIf { it.isDirectory } ?: files.root
            else if (tty) files.root else engines.scratch
            engines.packages.launch(a,cwd,args,tty).redirectErrorStream(true)
        } } catch(e:Exception) {
            StudioEngineService.releaseTemporary(app, ticket)
            console=null
            activeTerminalAgent=null
            throw e
        }
        fun consumeTerminalText(text: String) {
            val extractedUrl = LiveModelParsers.extractAuthUrlFromTerminal(text)
            if (extractedUrl.isNotBlank() && (detectedAuthUrl.isBlank() ||
                    (extractedUrl.length > detectedAuthUrl.length && extractedUrl.startsWith(detectedAuthUrl.substringBefore('?'))) ||
                    (extractedUrl != detectedAuthUrl && extractedUrl.contains("oauth", true)))
            ) {
                detectedAuthUrl = extractedUrl
            }
            val extractedCode = LiveModelParsers.extractDeviceCodeFromTerminal(text)
            if (extractedCode.isNotBlank()) {
                detectedAuthCode = extractedCode
            }
            console = text.replace(Regex("""\x1b\][^\x07\x1b]*(?:\x07|\x1b\\)|\x1b\[[0-?]*[ -/]*[@-~]|\x1b[()][0-9A-Za-z]"""), "")
                .replace("\r\n", "\n").replace('\r', '\n').takeLast(9000)
        }
        var exitCode = -1
        var ptySession: PtySession? = null
        try {
            if (useNativePty) {
                val finished = CompletableDeferred<Int>()
                val session = PtySession(
                    scope = scope,
                    onRawChunk = { bytes ->
                        val text = synchronized(queue) {
                            queue.append(String(bytes, Charsets.UTF_8))
                            if (queue.length > 50000) queue.delete(0, queue.length - 30000)
                            queue.toString()
                        }
                        scope.launch(Dispatchers.Main.immediate) {
                            if (console != null) consumeTerminalText(text)
                        }
                    },
                    onExit = { code -> finished.complete(code) },
                ) {
                    withContext(Dispatchers.IO) { builder.start().also { process = it } }
                }
                ptySession = session
                terminalSession = session
                exitCode = finished.await()
            } else {
                val proc = try {
                    withContext(Dispatchers.IO) { builder.start().also { process = it } }
                } catch (e: Exception) {
                    process?.destroyForcibly()
                    process = null
                    console = null
                    activeTerminalAgent = null
                    throw e
                }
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
                        consumeTerminalText(text)
                    }
                    if (!proc.isAlive) {
                        if (reader.isAlive) withContext(Dispatchers.IO) { reader.join(500) }
                        if (queue.toString()==last) break
                    }
                    delay(100)
                }
                exitCode = proc.waitFor()
            }
            console = console.orEmpty() + "\n\n" + uiText("Oturum sona erdi • {0}", exitCode)
        } finally {
            val runningProc = process
            process = null
            if (runningProc != null) terminate(runningProc)
            ptySession?.close()
            if (terminalSession === ptySession) terminalSession = null
            withContext(NonCancellable) {
                val authedNow = isCliAuthenticated(a)
                val authChanged = (isLoginFlow && (exitCode == 0 || authedNow)) || (!wasAuthed && authedNow)
                if (authChanged && engines.ready(a, Profile(enabled = true, api = false))) {
                    val existing = data.profiles[a]
                    val nextProfile = Profile(
                        enabled = true,
                        model = existing?.model.orEmpty().ifBlank { if (a == Agent.OPENCODE) OPEN_CODE_DEFAULT else "" },
                        api = false,
                        inputRate = existing?.inputRate.orEmpty(),
                        outputRate = existing?.outputRate.orEmpty(),
                    )
                    save(data.copy(profiles = data.profiles + (a to nextProfile)))
                    invalidateAccount(a)
                    revision++
                    callbacks.refreshModels()
                    if (a == Agent.OPENCODE) {
                        scope.launch {
                            yield()
                            if (idle) refreshOpenCodeModels()
                        }
                    }
                    if (authedNow && !wasAuthed) {
                        callbacks.bringAppToFront()
                    }
                }
            }
            StudioEngineService.releaseTemporary(app, ticket)
        }
    }
}
