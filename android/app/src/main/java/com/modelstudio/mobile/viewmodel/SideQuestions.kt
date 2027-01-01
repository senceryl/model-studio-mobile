package com.modelstudio.mobile.viewmodel

import com.modelstudio.mobile.data.*
import com.modelstudio.mobile.runtime.*
import com.modelstudio.mobile.studio.*
import com.modelstudio.mobile.uiText
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

internal class SideQuestions(
    private val scope: CoroutineScope,
    private val _uiState: MutableStateFlow<IdeUiState>,
    private val runtime: StudioRuntime,
    private val studio: Studio,
    private val directory: File,
    private val sendPrompt: (String) -> Unit,
) {
    // Side turns never attach an ACP session to the main transcript.
    val btwSessionId: String? = null
    private val cipher = KeystoreMessageCipherFactory.create()
    private val lock = kotlinx.coroutines.sync.Mutex()
    private var job: Job? = null
    private var owner: String? = null

    private fun archiveFile(key: String) = File(directory, hash(key.substringAfterLast('\u0000')) + "-" + hash(key))

    fun forget(ids: Set<String>) {
        if (owner?.substringAfterLast('\u0000') in ids) detach()
        scope.launch {
            lock.withLock {
                withContext(Dispatchers.IO) {
                    val prefixes = ids.map(::hash).toSet()
                    directory.listFiles()?.filter { it.name.substringBefore('-') in prefixes }?.forEach { it.delete() }
                }
            }
        }
    }

    fun bind(ws: String, before: String?, after: String) {
        if (before == after) return
        val old = sideKey(ws, before)
        val next = sideKey(ws, after)
        if (owner == old) {
            owner = next
            _uiState.update { it.copy(btwOwner = next) }
        }
        scope.launch {
            runCatching {
                lock.withLock {
                    withContext(Dispatchers.IO) {
                        val source = android.util.AtomicFile(archiveFile(old))
                        val target = android.util.AtomicFile(archiveFile(next))
                        if (source.baseFile.exists() && !target.baseFile.exists()) {
                            val bytes = cipher.encrypt(next.toByteArray(), cipher.decrypt(old.toByteArray(), source.readFully()))
                            val stream = target.startWrite()
                            try {
                                stream.write(bytes)
                                target.finishWrite(stream)
                                if (before == null) source.delete()
                            } catch (e: Exception) {
                                target.failWrite(stream)
                                throw e
                            }
                        }
                    }
                }
            }.onFailure { e -> if (e !is CancellationException) _uiState.update {
                it.copy(errorMessage = uiText("Yan soru hatası: {0}", clean(e.message.orEmpty())))
            } }
        }
    }

    private suspend fun archive(key: String, write: List<ChatMessage>? = null): List<ChatMessage> =
        lock.withLock {
            withContext(Dispatchers.IO) {
                val aad = key.toByteArray()
                val file = android.util.AtomicFile(archiveFile(key))
                if (write != null) {
                    if (write.isEmpty()) file.delete() else {
                        directory.mkdirs()
                        val bytes = cipher.encrypt(aad, Json.encodeToString(write).toByteArray())
                        val stream = file.startWrite()
                        try {
                            stream.write(bytes)
                            file.finishWrite(stream)
                        } catch (e: Exception) {
                            file.failWrite(stream)
                            throw e
                        }
                    }
                    write
                } else if (!file.baseFile.exists()) emptyList()
                else Json.decodeFromString<List<ChatMessage>>(cipher.decrypt(aad, file.readFully()).decodeToString())
            }
        }

    fun openBtwSheet(initialQuery: String = "") {
        val key = _uiState.value.sideKey()
        if (owner != key) {
            job?.cancel()
            owner = key
            _uiState.update { it.copy(btwOwner = key, btwMessages = emptyList(), lastBtwAnswer = "", btwSending = true, showBtwSheet = true) }
            job = scope.launch {
                try {
                    val saved = archive(key)
                    if (owner != _uiState.value.sideKey()) return@launch
                    _uiState.update { it.copy(btwMessages = saved, btwSending = false, lastBtwAnswer = saved.lastOrNull()?.text.orEmpty()) }
                    job = null
                    if (initialQuery.isNotBlank()) sendBtwQuestion(initialQuery)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    owner = null
                    _uiState.update { it.copy(btwSending = false, showBtwSheet = false, errorMessage = uiText("Yan soru hatası: {0}", clean(e.message.orEmpty()))) }
                }
            }
        } else {
            _uiState.update { it.copy(showBtwSheet = true) }
            if (initialQuery.isNotBlank()) sendBtwQuestion(initialQuery)
        }
    }

    fun closeBtwSheet() {
        _uiState.update { it.copy(showBtwSheet = false) }
    }

    fun detach() {
        job?.cancel()
        owner = null
        _uiState.update { it.copy(showBtwSheet = false, btwOwner = "", btwMessages = emptyList(), btwSending = false, lastBtwAnswer = "") }
    }

    fun clearBtwMessages() {
        val key = owner ?: return
        job?.cancel()
        _uiState.update { it.copy(btwMessages = emptyList(), btwSending = false, lastBtwAnswer = "") }
        scope.launch {
            runCatching { archive(key, emptyList()) }.onFailure { e ->
                _uiState.update { it.copy(errorMessage = uiText("Yan soru hatası: {0}", clean(e.message.orEmpty()))) }
            }
        }
    }

    fun promoteBtwToMainChat(text: String) {
        if (text.isBlank()) return
        closeBtwSheet()
        sendPrompt(text.trim())
    }

    fun sendBtwQuestion(query: String) {
        val snap = _uiState.value
        val key = snap.sideKey()
        if (query.isBlank() || snap.btwSending || owner != key) return
        val ws = snap.activeWorkspace.ifBlank { runtime.projectsDir.absolutePath }
        val agent = snap.singleAgent(studio)
        if (agent == null) {
            _uiState.update { it.copy(errorMessage = uiText("Yan soru için bağlı bir sağlayıcı bulunamadı.")) }
            return
        }
        val profile = snap.chatProfile(studio, agent)
        val label = listOf(agent.title, profile.model).filter { it.isNotBlank() }.joinToString(" · ")
        val prompt = clean(sideContext(query, ws, snap.activeSessionTitle, snap.currentActivityLabel,
            snap.messages.contextTail().takeLast(5) + snap.btwMessages.takeLast(5)))
        val now = System.currentTimeMillis()
        val history = snap.btwMessages + ChatMessage(UUID.randomUUID().toString(), "user", query.trim(), createdAtMs = now)
        val reply = ChatMessage(UUID.randomUUID().toString(), "assistant", providerLabel = label, isStreaming = true, createdAtMs = now)
        _uiState.update { it.copy(btwMessages = history + reply, btwSending = true) }
        job = scope.launch {
            try {
                val result = studio.engines.generate(agent, profile, prompt,
                    AgentRunOptions(effort = snap.effortFor(agent), workspaceDir = File(ws)))
                ensureActive()
                check(!result.incomplete && result.text.isNotBlank()) { uiText("Ajan yanıtı tamamlanamadı.") }
                val messages = history + reply.copy(text = result.text, isStreaming = false)
                _uiState.update { it.copy(btwMessages = messages, lastBtwAnswer = result.text) }
                archive(owner ?: return@launch, messages)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val error = uiText("Yan soru hatası: {0}", providerFailure(snap.activeProvider, e))
                _uiState.update { state ->
                    if (state.btwMessages.lastOrNull()?.isStreaming == true)
                        state.copy(btwMessages = history + reply.copy(text = error, isStreaming = false))
                    else state.copy(errorMessage = error)
                }
            } finally {
                if (owner == _uiState.value.sideKey() && isActive) _uiState.update { it.copy(btwSending = false) }
            }
        }
    }
}

private fun hash(value: String) = java.security.MessageDigest.getInstance("SHA-256")
    .digest(value.toByteArray()).joinToString("") { "%02x".format(it) }

private val emptyChat = UUID.randomUUID().toString()
private fun sideKey(ws: String, session: String?) = "btw-v1:$ws\u0000" + (session ?: emptyChat)
internal fun IdeUiState.sideKey() = sideKey(activeWorkspace, activeSessionId)

internal fun IdeUiState.singleAgent(studio: Studio): Agent? =
    if (activeProvider != ActiveProvider.TEAM) Agent.valueOf(activeProvider.name)
    else studio.room.leader ?: studio.available().firstOrNull()

internal fun IdeUiState.chatProfile(studio: Studio, agent: Agent): Profile {
    val profile = studio.data.profile(agent)
    return if (agent == Agent.AGY && selectedModelId.isNotBlank() &&
        (activeProvider == ActiveProvider.AGY || profile.model.isBlank())
    ) profile.copy(model = selectedModelId) else profile
}

internal fun IdeUiState.effortFor(agent: Agent) = when (agent) {
    Agent.CODEX -> codexReasoningEffort
    Agent.CLAUDE -> claudeReasoningEffort
    Agent.OPENCODE -> workspaceContextStore.openCodeEffort
    Agent.AGY -> ""
}

internal fun sideContext(
    question: String,
    workspace: String,
    sessionTitle: String,
    currentActivity: String,
    recentMessages: List<ChatMessage>,
    includeContext: Boolean = true,
): String {
    val cleanQ = question.trim()
    if (!includeContext || recentMessages.isEmpty()) {
        return uiText("Ana sohbet bağlamına göre kısa ve net yanıtla (/btw yan soru): {0}", cleanQ)
    }
    val contextLines = buildString {
        appendLine("Workspace: $workspace")
        if (sessionTitle.isNotBlank()) appendLine("Session: $sessionTitle")
        if (currentActivity.isNotBlank()) appendLine("Current Agent Activity: $currentActivity")
        appendLine("Recent Messages:")
        recentMessages
            .filter { it.role == "user" || it.role == "assistant" }
            .takeLast(10)
            .forEach { msg ->
                val who = if (msg.role == "user") "User" else "Assistant"
                val body = msg.text.trim().take(550)
                if (body.isNotBlank()) {
                    appendLine("- $who: $body")
                }
                if (msg.tools.isNotEmpty()) {
                    val tNames = msg.tools.takeLast(5).joinToString(", ") { it.title }
                    appendLine("  Tools used: $tNames")
                }
            }
    }.trim().take(5000)

    return buildString {
        appendLine("<ACTIVE_CONVERSATION_CONTEXT>")
        appendLine(contextLines)
        appendLine("</ACTIVE_CONVERSATION_CONTEXT>")
        appendLine()
        appendLine("The user opened the `/btw` side-question window to ask a quick question WITHOUT interrupting or editing files in the main conversation.")
        appendLine("Use the active conversation context above to give a concise, accurate answer in the user's language.")
        appendLine()
        append("Question: $cleanQ")
    }.trim()
}
