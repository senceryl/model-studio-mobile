package com.modelstudio.mobile.studio

import com.modelstudio.mobile.data.AttachedFile
import com.modelstudio.mobile.data.AttachedImage
import com.modelstudio.mobile.data.ChatMessage
import com.modelstudio.mobile.engine.RuntimeTarget
import com.modelstudio.mobile.engine.Transport
import com.modelstudio.mobile.uiText
import java.io.File
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class ChatRequest(
    val agent: Agent,
    val profile: Profile,
    val target: RuntimeTarget,
    val directory: File,
    val prompt: String,
    val context: String,
    val history: List<ChatMessage>,
    val images: List<AttachedImage>,
    val files: List<AttachedFile>,
    val mode: String,
    val effort: String,
    val session: String?,
)

internal fun interface ChatRuntime {
    suspend fun execute(request: ChatRequest, emit: (ProviderStreamEvent) -> Unit): ProviderRunResult
}

internal class DirectApiRuntime(private val runner: UnifiedProviderRunner) : ChatRuntime {
    override suspend fun execute(request: ChatRequest, emit: (ProviderStreamEvent) -> Unit) = with(request) {
        require(target.transport == Transport.API && profile.api)
        runner.runApiDirect(
            agent, profile, prompt, history,
            if (files.isEmpty()) images else withContext(Dispatchers.IO) { documentImages(files, images) },
            directory.absolutePath, effort,
        )
    }
}

internal class LocalCliRuntime(
    private val engines: Engines,
    private val runner: UnifiedProviderRunner,
    private val nativeArm: Boolean,
) : ChatRuntime {
    override suspend fun execute(request: ChatRequest, emit: (ProviderStreamEvent) -> Unit) = withContext(Dispatchers.IO) {
        with(request) {
            require(target.transport == Transport.CLI && !profile.api)
            check(nativeArm) { uiText("{0} yerel CLI için ARM64 cihaz gerekli. Ajanlar sekmesinden API modunu açabilirsiniz.", agent.title) }
            check(engines.packages.ready(agent)) {
                uiText("{0} CLI henüz kurulu değil. Ajanlar sekmesinden 'Kur veya devam et' ile kurun.", agent.title)
            }
            val authorized = when (agent) {
                Agent.CODEX -> engines.hasCodexCliAuth()
                Agent.CLAUDE -> engines.hasClaudeCliAuth()
                Agent.OPENCODE -> true
                Agent.AGY -> false
            }
            check(authorized) { uiText("{0} hesabı bağlı değil. Ajanlar sekmesinden giriş yapın veya API anahtarı ekleyin.", agent.title) }
            val args = when (agent) {
                Agent.OPENCODE -> openCodeArgs(profile.model, mode, effort)
                Agent.CODEX -> UnifiedProviderParser.buildCodexCliArgs(
                    model = profile.model, effort = effort, sandbox = mode, resumeThreadId = session,
                )
                Agent.CLAUDE -> UnifiedProviderParser.buildClaudeCliArgs(
                    model = profile.model, permissionMode = mode, resumeSessionId = session, effort = effort,
                )
                Agent.AGY -> error("ACP")
            }
            require(images.isEmpty() || target.capabilities.acceptsImages ||
                (agent == Agent.OPENCODE && openCodeCatalog[profile.model]?.images == true)) {
                uiText("Bu model görsel kabul etmiyor.")
            }
            val temporary = mutableListOf<File>()
            try {
                val paths = images.map { image ->
                    val dir = File(directory, ".antigravity_attachments")
                    check(dir.canonicalFile.parentFile == directory.canonicalFile) { uiText("Geçersiz ek dizini.") }
                    check(dir.isDirectory || dir.mkdirs()) { uiText("Ek dizini oluşturulamadı.") }
                    val file = File.createTempFile("image-", ".jpg", dir)
                    temporary.add(file)
                    file.writeBytes(Base64.getDecoder().decode(image.base64Data))
                    file.absolutePath
                }
                val command = when (agent) {
                    Agent.CODEX -> imageArgs(args, paths)
                    Agent.OPENCODE -> args + paths.flatMap { listOf("--file", it) }
                    else -> args
                }
                val suffix = if (agent == Agent.CLAUDE && paths.isNotEmpty())
                    uiText("\nAttached images to read: ") + paths.joinToString("\n") else ""
                runner.runCliStreaming(agent, directory, command, context + prompt + suffix, onEvent = emit)
            } finally {
                temporary.forEach { it.delete() }
            }
        }
    }
}
