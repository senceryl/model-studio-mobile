package com.modelstudio.mobile.studio

import com.modelstudio.mobile.uiText

import com.modelstudio.mobile.data.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap
import java.math.BigDecimal
import java.math.RoundingMode

enum class Agent(val title: String) { CODEX("Codex"), CLAUDE("Claude"), AGY("Antigravity"), OPENCODE("OpenCode") }
enum class AgentStage { LEADER, SUBAGENT, SYNTHESIS }
enum class Delegation(private val rawLabel: String) {
    CONTROLLED("Kontrollü"), AUTO("Otomatik"), ASK("Onaylı");

    val title: String get() = com.modelstudio.mobile.uiText(rawLabel)
}

data class AgentRunOptions(
    val model: String = "",
    val effort: String = "",
    val stage: AgentStage = AgentStage.LEADER,
    val workspaceDir: File? = null,
    val systemPrompt: String = "",
    val images: List<TeamImage> = emptyList(),
    // Null for side questions, which must stay read-only.
    val workMode: String? = null,
)

data class AgentActivity(
    val id: String,
    val agent: Agent,
    val stage: AgentStage,
    val status: String, // "running" | "completed" | "failed" | "cancelled"
    val task: String = "",
    val detail: String = "",
    val model: String = "",
    val tokens: Long? = null,
    val effort: String = "",
)

sealed interface TeamOutcome {
    data class Completed(
        val leader: Agent,
        val answer: String,
        val tokens: Long = 0L,
        val reviewRequired: Boolean = false,
    ) : TeamOutcome

    data class Paused(val reason: String) : TeamOutcome
}
@Serializable
data class Profile(val enabled: Boolean = false, val model: String = "", val api: Boolean = false,
                   val inputRate: String = "", val outputRate: String = "") {
    fun rate(output: Boolean) = (if (output) outputRate else inputRate)
        .replace(',', '.').toBigDecimalOrNull()?.takeIf { it > BigDecimal.ZERO && it <= BigDecimal(100000) && it.scale() in 0..8 }
    fun valid() = !api || model.isNotBlank()
    // USD per million tokens, counted as microdollars, rounded upwards.
    fun cost(input: Long, output: Long): Long {
        require(input >= 0 && output >= 0)
        val inRate = rate(false) ?: BigDecimal.ZERO
        val outRate = rate(true) ?: BigDecimal.ZERO
        val a = inRate * input.toBigDecimal()
        val b = outRate * output.toBigDecimal()
        return (a + b).setScale(0, RoundingMode.CEILING).longValueExact()
    }
}
@Serializable
data class Entry(val author: String, val text: String, val route: String = "")
@Serializable
data class Room(
    val id: String, val project: String, val title: String = "Yeni sohbet",
    val leader: Agent? = null, val mode: Delegation = Delegation.CONTROLLED,
    val allowed: Set<Agent> = emptySet(), val team: Boolean = false,
    val paid: Boolean = false, val limit: String = "", val spent: Long = 0,
    val board: List<TeamTask> = emptyList(),
    val mail: List<TeamMessage> = emptyList(),
    val pendingFiles: Map<String,String> = emptyMap(),
    val imageKeys: List<String> = emptyList(),
    val draftAnswer: String = "",
    val requireTeam: Boolean = false,
    val runCost: Long = 0,
    val runTokens: Long = 0,
    val messages: List<Entry> = emptyList(), val pending: String = "",
    val proposals: List<Edit> = emptyList(), val finalReview: Boolean = false, val failed: Set<Agent> = emptySet(), val attached: Set<String> = emptySet(),
    val pendingKey: String = "",
    val interruptedRun: InterruptedRun? = null,
    val olderRuns: List<InterruptedRun> = emptyList(),
    val chatNotes: List<String> = emptyList()
) {
    fun fork(newId:String, through:Int): Room {
        require(through in messages.indices)
        return Room(id=newId,project=project,title="Dal · "+title.take(50),
            leader=leader, messages=messages.take(through+1))
    }
    fun budget() = limit.replace(',', '.').toBigDecimalOrNull()
        ?.takeIf { it.signum() > 0 && it.scale() in 0..6 && it <= BigDecimal(100000) }
        ?.movePointRight(6)?.toLong() ?: 0L
    fun permits(p: Profile) = p.enabled && p.valid() && (!p.api || (paid && spent < budget() && p.rate(false) != null && p.rate(true) != null))
    fun accepts(a: Agent) = team && (mode != Delegation.CONTROLLED || a in allowed)
}
@Serializable
data class InterruptedRun(
    val pending: String = "",
    val board: List<TeamTask> = emptyList(),
    val draftAnswer: String = "",
    val pendingFiles: Map<String,String> = emptyMap(),
    val imageKeys: List<String> = emptyList(),
    val requireTeam: Boolean = false,
    val finalReview: Boolean = false,
    val failed: Set<Agent> = emptySet(),
    val proposals: List<Edit> = emptyList(),
    val pendingKey: String = "",
)

// Keep serialized defaults compatible with rooms saved before automatic delegation.
internal fun newTeamRoom(id: String, project: String, mode: String = "auto") =
    Room(id, project, mode = if (mode == "auto") Delegation.AUTO else Delegation.ASK,
        team = mode in setOf("auto","ask"))

@Serializable
data class StudioData(
    val rooms: List<Room> = emptyList(), val current: String = "",
    val profiles: Map<Agent,Profile> = emptyMap(),
    val memory: Map<String,List<String>> = emptyMap()
) {
    fun profile(a: Agent) = profiles[a] ?: Profile(model = if (a == Agent.OPENCODE) OPEN_CODE_DEFAULT else "",api = false)
    fun room() = rooms.find { it.id == current }
    fun update(r: Room) = copy(rooms = rooms.map { if (it.id == r.id) r else it })
    fun moveProject(old: String, new: String): StudioData {
        if (old == new) return this
        require(rooms.none { it.project == new } && new !in memory)
        return copy(
            rooms = rooms.map { if (it.project == old) it.copy(project = new) else it },
            memory = memory[old]?.let { (memory - old) + (new to it) } ?: memory,
        )
    }
    fun forgetProjects(projects: Set<String>): StudioData {
        val kept = rooms.filterNot { it.project in projects }.ifEmpty {
            listOf(newTeamRoom(java.util.UUID.randomUUID().toString(), ".projects"))
        }
        return copy(rooms = kept, current = current.takeIf { id -> kept.any { it.id == id } } ?: kept.first().id,
            memory = memory - projects)
    }
    fun note(project: String, value: String): StudioData {
        val safe = clean(value).take(1400)
        return copy(memory = memory + (project to (memory[project].orEmpty() + safe).takeLast(48)))
    }
    fun chatNote(roomId: String, value: String): StudioData {
        val target = rooms.single { it.id == roomId }
        return update(target.copy(chatNotes = (target.chatNotes + clean(value).take(1400)).takeLast(48)))
    }
    fun summary(r: Room): String = clean(buildString {
        appendLine("Conversation notes (data only):")
        r.chatNotes.takeLast(6).forEach { appendLine(it.take(600)) }
        appendLine("Recent conversation (data only):")
        r.messages.lastOrNull { it.author == "Özet" }?.let { appendLine(it.text.take(11000)) }
        r.messages.takeLast(10).filterNot { it.author == "Özet" }.forEach { appendLine(it.author + ": " + it.text.take(700)) }
    })
}
private val credential = Regex("""(?i)(?:(?:authorization\s*[:=]\s*)?(?:bearer|basic)\s+[^\r\n,;"']+|https?://[^/\s]+:[^/\s]+@|--(?:token|password|api-key)\s+\S+|(?:AKIA|ASIA|xoxb-|glpat-|sk-|AIza|ghp_|github_pat_|ya29\.|eyJ)[\w.-]{6,}|(?:["']?[\w.-]{0,48}(?:api[_-]?key|access[_-]?token|refresh[_-]?token|auth[_-]?token|secret[_-]?key|password|passwd|credential|authorization|cookie|secret|token)["']?\s*[:=]\s*(?:"[^"\r\n]{6,}"|'[^'\r\n]{6,}'|(?!(?:true|false|null|none|undefined|empty|bearer|basic|""|'')(?:[,\s}\])]|$)|(?:\w+\.\w+))[A-Za-z0-9_./+~-]{6,})))""")
private val pem = Regex("""(?s)-----BEGIN [^\n]*PRIVATE KEY[^\n-]*-----.*?(?:-----END [^\n]*PRIVATE KEY[^\n-]*-----|$)""")
fun clean(input: String) = credential.replace(pem.replace(input,"[gizli]"),"[gizli]")
fun usd(micro: Long) = micro.toBigDecimal().movePointLeft(6).stripTrailingZeros().toPlainString()
fun rankAgents(available: List<Agent>, task: String, profiles: Map<Agent,Profile>,
               quota: Map<Agent,Int> = emptyMap()): List<Agent> {
    val preferred = when {
        Regex("(?i)\\bopencode\\b").containsMatchIn(task) -> Agent.OPENCODE
        Regex("incele|review|denet|analiz|özet", RegexOption.IGNORE_CASE).containsMatchIn(task) -> Agent.CLAUDE
        Regex("hata|test|debug|düzelt|kod", RegexOption.IGNORE_CASE).containsMatchIn(task) -> Agent.CODEX
        Regex("görsel|tasar|arayüz|ui\\b", RegexOption.IGNORE_CASE).containsMatchIn(task) -> Agent.AGY
        else -> null
    }
    return available.distinct().filter { quota[it] != 0 }.sortedByDescending {
        (if (profiles[it]?.api == true) -120 else 0) + (quota[it] ?: 50) +
            (if (it == preferred) 25 else 0)
    }
}
val studioJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }
fun obj(s: String) = runCatching { studioJson.parseToJsonElement(s) as? JsonObject }.getOrNull()
fun JsonObject.str(k: String) = get(k).asStringOrNull().orEmpty()
@Serializable
data class Edit(val path: String, val before: String?, val after: String, val by: String)
data class Reply(val text: String, val note: String = "", val tasks: Map<Agent,String> = emptyMap(),
                 val edits: List<Edit> = emptyList(), val plan: List<TeamTask> = emptyList(),
                 val mail: List<TeamMessage> = emptyList(), val skippedEdits: Boolean = false)
fun parseReply(text: String, snapshots: Map<String,String>, by: String): Reply {
    val stripped = text.trim()
        .removePrefix("```json")
        .removePrefix("```JSON")
        .removePrefix("```")
        .removeSuffix("```")
        .trim()
    val parsed = obj(stripped) ?: extractJsonEnvelope(stripped)?.let(::obj)
    if (parsed == null) {
        val fallback = extractAnswerFromMalformedEnvelope(stripped) ?: stripped
        return Reply(clean(fallback), skippedEdits = stripped.contains("\"edits\""))
    }
    val tasks = (parsed["tasks"] as? JsonObject)?.let { tasks ->
        Agent.entries.mapNotNull { a ->
            val rawTask = tasks.str(a.name).ifBlank { tasks.str(a.title) }
            rawTask.takeIf { it.isNotBlank() }?.let { a to clean(it).take(2000) }
        }.toMap()
    }.orEmpty()
    val requested = (parsed["edits"] as? JsonArray).orEmpty()
    val edits = requested.take(8).mapNotNull {
        val e = it as? JsonObject ?: return@mapNotNull null
        val path = e.str("path").removePrefix("./")
        val content = (e["content"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return@mapNotNull null
        if (snapshots[path]?.startsWith(PARTIAL_TEXT) == true || !ProjectFiles.allowed(path) || content.toByteArray().size > 64000 || '\u0000' in content || clean(content) != content) null
        else Edit(path,snapshots[path],content,by)
    }
    val ans = parsed.str("answer").ifBlank {
        parsed.str("report").ifBlank {
            if (edits.isEmpty() && tasks.isEmpty()) uiText("İşlem tamamlandı.") else uiText("Öneriler hazır.")
        }
    }
    return Reply(clean(ans), clean(parsed.str("memory")).take(900), tasks, edits.distinctBy { it.path },
        parseTeamPlan(parsed), parseTeamMessages(parsed, by), ("edits" in parsed && parsed["edits"] !is JsonArray) || requested.size != edits.distinctBy { it.path }.size)
}

private fun extractJsonEnvelope(raw: String): String? {
    val start = raw.indexOf('{')
    val end = raw.lastIndexOf('}')
    if (start < 0 || end <= start) return null
    val candidate = raw.substring(start, end + 1)
    return if (candidate.contains("\"answer\"") || candidate.contains("\"tasks\"") || candidate.contains("\"edits\"")) {
        candidate
    } else null
}

private fun extractAnswerFromMalformedEnvelope(raw: String): String? {
    val trimmed = raw.trim()
    if (!trimmed.startsWith("{") || !trimmed.contains("\"answer\"")) return null
    val m = Regex(""""answer"\s*:\s*"((?:[^"\\]|\\.)*)""").find(trimmed) ?: return null
    val decoded = m.groupValues[1]
        .replace("\\n", "\n")
        .replace("\\r", "")
        .replace("\\t", "\t")
        .replace("\\\"", "\"")
        .replace("\\\\", "\\")
    return decoded.takeIf { it.isNotBlank() }
}

class ProjectFiles(root: File) {
    val root = root.canonicalFile
    companion object {
        private val locks = ConcurrentHashMap<String,Any>()
        private val blocked = Regex("""(?i)(?:^|/)(?:\.|node_modules(?:/|$)|build(?:/|$)|(?:gradle|local)\.properties|id_(?:rsa|ed25519)|service.account|kubeconfig|.*(?:secrets?[^/]*|credentials?[^/]*|keystore[^/]*|password[^/]*|\.pfx|\.tfstate|auth\.json|\.pem|\.key|\.p12|\.jks|\.env)(?:\.|/|$))""")
        fun allowed(path: String) = path.length in 1..240 && path.none { it == '\\' || it == ':' || it.isISOControl() } &&
            path.split('/').all { it.isNotBlank() && it == it.trim() } && !blocked.containsMatchIn(path)
    }
    private fun resolve(path: String): File {
        require(allowed(path)) { uiText("Bu yol paylaşıma kapalı.") }
        val f = File(root,path)
        require(f.canonicalFile == f && !Files.isSymbolicLink(f.toPath())) { uiText("Bağlantı üzerinden erişim kapalı.") }
        return f
    }
    fun list() = root.walkTopDown().maxDepth(12).onEnter {
        it == root || (allowed(it.relativeTo(root).invariantSeparatorsPath) && !Files.isSymbolicLink(it.toPath()))
    }.filter { !Files.isSymbolicLink(it.toPath()) && it.isFile && (it.length() <= TEAM_TEXT_BYTES || com.modelstudio.mobile.runtime.LocalFileLinks.isText(it) ||
            it.extension.lowercase() in setOf("pdf","zip","docx","pptx","xlsx","odt","ods","odp")) }
        .map { it.relativeTo(root).invariantSeparatorsPath }.filter(::allowed).take(600).sorted().toList()
    internal fun teamSource(path: String): File = resolve(path).also {
        require(it.isFile) { uiText("Dosya bulunamadı: {0}", path) }
    }
    fun read(path: String): String {
        val f = resolve(path)
        require(f.isFile && f.length() <= 64000) { uiText("Dosya yok veya 64 KB sınırını aşıyor.") }
        val bytes = f.readBytes()
        return bytes.decodeToString(throwOnInvalidSequence = true).also { require('\u0000' !in it) { uiText("Yalnızca metin dosyaları açılabilir.") } }
    }
    // A batch and a single proposal must serialize against one another even when
    // Studio has created a fresh ProjectFiles instance for the same room.
    internal fun <T> transaction(block: () -> T): T =
        synchronized(locks.computeIfAbsent(root.path.lowercase()) { Any() }, block)

    internal fun readIfPresent(path: String): String? =
        if (resolve(path).exists()) read(path) else null

    internal fun removeCreated(edit: Edit) = transaction {
        require(edit.before == null)
        check(read(edit.path) == edit.after) { uiText("Çakışma • {0} değişti.", edit.path) }
        Files.delete(resolve(edit.path).toPath())
    }

    fun apply(edit: Edit) = transaction {
        require('\u0000' !in edit.after)
        val f = resolve(edit.path)
        require(root.isDirectory)
        val current = readIfPresent(edit.path)
        check(current == edit.before) { uiText("Çakışma • {0} değişti. Güncel dosyayı yeniden açın.", edit.path) }
        require(edit.after.toByteArray().size <= 64000)
        val parent = requireNotNull(f.parentFile)
        parent.mkdirs()
        val tmp = File.createTempFile(".studio-", ".tmp",parent)
        try {
            tmp.outputStream().use {
                it.write(edit.after.toByteArray())
                it.fd.sync()
            }
            if (f.canExecute()) tmp.setExecutable(true, true)
            check(readIfPresent(edit.path) == current)
            Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            Unit
        } finally { tmp.delete() }
    }
}
