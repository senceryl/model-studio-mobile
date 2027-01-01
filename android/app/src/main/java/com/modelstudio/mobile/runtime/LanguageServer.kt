package com.modelstudio.mobile.runtime

import com.modelstudio.mobile.data.asJsonObjectOrNull
import com.modelstudio.mobile.data.asStringOrNull
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import java.io.*
import java.util.concurrent.ConcurrentHashMap

internal data class LanguageTool(val language: String, val command: String, val install: String? = null)
internal fun languageTool(path: String): LanguageTool? {
    val ext = path.substringAfterLast('.').lowercase()
    val npm = "apt-get update && apt-get install -y nodejs-lts && npm install -g "
    return when (ext) {
        "kt", "kts" -> LanguageTool("kotlin","kotlin-language-server")
        "js","jsx","ts","tsx" -> LanguageTool(when (ext) {
            "js" -> "javascript"; "jsx" -> "javascriptreact"; "tsx" -> "typescriptreact"; else -> "typescript"
        },"typescript-language-server --stdio",npm + "typescript typescript-language-server")
        "py" -> LanguageTool("python","pyright-langserver --stdio",npm + "pyright")
        "c","h","cpp","cc","hpp" -> LanguageTool(if (ext == "c") "c" else "cpp","clangd","apt-get update && apt-get install -y clang-tools")
        "rs" -> LanguageTool("rust","rust-analyzer","apt-get update && apt-get install -y rust-analyzer")
        "go" -> LanguageTool("go","gopls","apt-get update && apt-get install -y gopls")
        "java" -> LanguageTool("java","jdtls")
        else -> null
    }
}

internal object LspWire {
    fun frame(obj: JsonObject): ByteArray {
        val bytes = obj.toString().toByteArray()
        return ("Content-Length: " + bytes.size + "\r\n\r\n").toByteArray() + bytes
    }
    fun read(input: InputStream): JsonObject {
        val header = StringBuilder()
        while (!header.endsWith("\r\n\r\n")) {
            val next = input.read()
            if (next < 0) throw EOFException()
            require(header.length < 8192)
            header.append(next.toChar())
        }
        val length = header.lines().first { it.startsWith("Content-Length:",true) }.substringAfter(':').trim().toInt()
        require(length in 1..8388608)
        val data = ByteArray(length)
        DataInputStream(input).readFully(data)
        return Json.parseToJsonElement(String(data, Charsets.UTF_8)).asJsonObjectOrNull()
            ?: throw IOException("Malformed LSP message: expected JSON object")
    }
}

internal data class LspHint(
    val label: String,
    val insert: String? = null,
    val line: Int? = null,
    val start: Int? = null,
    val end: Int? = null,
    val targetPath: String? = null,
    val targetLine: Int? = null,
    val severity: Int? = null,
)

internal fun fileUriToPath(uri: String): String? = runCatching {
    if (!uri.startsWith("file:", ignoreCase = true)) return null
    File(java.net.URI(uri)).path
}.getOrNull()

private fun JsonObject.int(key: String) = (get(key) as? JsonPrimitive)?.intOrNull
private fun JsonObject.point(key: String) = (get("range") as? JsonObject)?.get(key) as? JsonObject

internal fun hints(action: String, result: JsonElement, uri: String): List<LspHint> {
    if (action == "hover") {
        val c = (result as? JsonObject)?.get("contents") ?: return emptyList()
        return listOf(LspHint(((c as? JsonObject)?.get("value").asStringOrNull() ?: c.asStringOrNull() ?: c.toString()).take(6000)))
    }
    val entries = (result as? JsonArray) ?: ((result as? JsonObject)?.get("items") as? JsonArray)
        ?: JsonArray(listOf(result))
    return entries.take(100).mapNotNull { raw ->
        val item = raw as? JsonObject ?: return@mapNotNull null
        if (action == "completion") {
            val label = item["label"].asStringOrNull() ?: return@mapNotNull null
            val edit = item["textEdit"] as? JsonObject
            val start = edit?.point("start")
            val end = edit?.point("end")
            if (edit != null && (start == null || end == null || start.int("line") != end.int("line"))) return@mapNotNull null
            val text = if (item.int("insertTextFormat") == 2) label
                else edit?.get("newText").asStringOrNull() ?: item["insertText"].asStringOrNull() ?: label
            LspHint(label,text,start?.int("line"),start?.int("character"),end?.int("character"))
        } else {
            val line = item.point("start")?.int("line") ?: return@mapNotNull null
            val target = item["uri"].asStringOrNull() ?: uri
            val targetPath = if (target == uri) null else fileUriToPath(target)
            val severity = item.int("severity")
            val badge = when (severity) {
                1 -> "[E] "
                2 -> "[W] "
                3 -> "[I] "
                else -> ""
            }
            val displayTarget = targetPath?.substringAfterLast('/') ?: target
            LspHint(
                label = badge + (line + 1).toString() + " · " + (item["message"].asStringOrNull() ?: displayTarget),
                line = line.takeIf { target == uri },
                targetPath = targetPath,
                targetLine = line.takeIf { target != uri },
                severity = severity,
            )
        }
    }
}

internal class LanguageServer(
    private val scope: CoroutineScope, private val termux: EmbeddedTermuxManager,
    private val workspace: String, path: String, private val tool: LanguageTool,
) : Closeable {
    private fun documentUri(file: File) = file.toURI().toASCIIString().replaceFirst(Regex("^file:/+"), "file:///")
    private val uri = documentUri(File(path))
    private var seq = 0
    private val waiting = ConcurrentHashMap<Int, CompletableDeferred<JsonElement>>()
    private val lock = Mutex()
    @Volatile private var process: Process? = null
    @Volatile private var closed = false
    @Volatile private var version = 0
    private var sent: String? = null
    val diagnostics = MutableStateFlow<List<LspHint>>(emptyList())

    @Synchronized private fun send(obj: JsonObject) {
        check(!closed)
        val out = checkNotNull(process).outputStream
        out.write(LspWire.frame(obj))
        out.flush()
    }
    private fun notify(method: String, params: JsonObject) = send(buildJsonObject {
        put("jsonrpc","2.0"); put("method",method); put("params",params)
    })
    private suspend fun request(method: String, params: JsonObject): JsonElement {
        val key = ++seq
        val waiter = CompletableDeferred<JsonElement>()
        waiting[key] = waiter
        try {
            send(buildJsonObject { put("jsonrpc","2.0"); put("id",key); put("method",method); put("params",params) })
            return withTimeoutOrNull(45000) { waiter.await() } ?: error("LSP timeout")
        } finally { waiting.remove(key) }
    }
    private fun receive(obj: JsonObject) {
        val method = obj["method"].asStringOrNull()
        when {
            method == null -> {
                val pending = waiting.remove(obj.int("id") ?: return) ?: return
                if ("error" in obj) pending.completeExceptionally(IOException(obj["error"].toString().take(300)))
                else pending.complete(obj["result"] ?: JsonNull)
            }
            method == "textDocument/publishDiagnostics" -> {
                val params = obj["params"] as? JsonObject ?: return
                if (params["uri"].asStringOrNull() == uri && (params.int("version") ?: version) == version)
                    diagnostics.value = hints("diagnostics",params["diagnostics"] ?: JsonNull,uri)
            }
            "id" in obj -> send(buildJsonObject {
                put("jsonrpc","2.0"); put("id",obj.getValue("id"))
                if (method == "workspace/configuration") {
                    val items = (obj["params"] as? JsonObject)?.get("items") as? JsonArray
                    put("result",JsonArray(items.orEmpty().map { JsonNull }))
                } else putJsonObject("error") { put("code",-32601); put("message","Unsupported") }
            })
        }
    }

    suspend fun start(text: String) = withContext(Dispatchers.IO) {
        lock.withLock {
            check(termux.ensureBootstrapReady())
            termux.ensureProotLibSymlinks()
            val root = File(workspace).canonicalFile
            check(root.isDirectory && !closed)
            val proc = ProcessBuilder("/system/bin/sh",termux.termuxShScript.absolutePath,"-c","exec " + tool.command)
                .directory(root).redirectError(File("/dev/null")).apply { environment().putAll(termux.buildEnvExtras()) }.start()
            process = proc
            if (closed) { proc.destroy(); return@withLock }
            scope.launch(Dispatchers.IO) {
                try {
                    val input = proc.inputStream.buffered()
                    while (isActive && !closed) receive(LspWire.read(input))
                } catch (_: Exception) { /* EOF and malformed frames close this server. */ }
                finally { close() }
            }
            request("initialize",buildJsonObject {
                put("processId",JsonNull); put("rootUri",documentUri(root))
                putJsonObject("capabilities") { putJsonObject("textDocument") {
                    putJsonObject("completion") { putJsonObject("completionItem") { put("snippetSupport",false) } }
                    putJsonObject("hover") { putJsonArray("contentFormat") { add("plaintext") } }
                } }
            })
            notify("initialized",buildJsonObject {})
            notify("textDocument/didOpen",buildJsonObject {
                putJsonObject("textDocument") {
                    put("uri",uri); put("languageId",tool.language); put("version",++version); put("text",text)
                }
            })
            sent = text
        }
    }
    private fun sync(text: String) {
        check(!closed)
        if (sent == text) return
        diagnostics.value = emptyList()
        notify("textDocument/didChange",buildJsonObject {
            putJsonObject("textDocument") { put("uri",uri); put("version",++version) }
            putJsonArray("contentChanges") { addJsonObject { put("text", text) } }
        })
        sent = text
    }
    suspend fun change(text: String) = withContext(Dispatchers.IO) { lock.withLock { sync(text) } }
    suspend fun query(action: String, text: String, line: Int, column: Int) = withContext(Dispatchers.IO) {
        lock.withLock {
            sync(text)
            hints(action, request("textDocument/$action",buildJsonObject {
                putJsonObject("textDocument") { put("uri",uri) }
                putJsonObject("position") { put("line",line); put("character",column) }
            }),uri)
        }
    }
    override fun close() {
        closed = true
        process?.destroy()
        waiting.values.forEach { it.completeExceptionally(IOException(tool.command)) }
    }
}
