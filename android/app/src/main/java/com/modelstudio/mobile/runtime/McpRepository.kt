package com.modelstudio.mobile.runtime

import com.modelstudio.mobile.data.*
import com.modelstudio.mobile.uiText
import java.io.File
import kotlinx.serialization.json.*

internal class McpRepository(private val mcpConfigFile: File, private val json: Json) {
    private val configDir = requireNotNull(mcpConfigFile.parentFile)
    private fun writeConfigFile(file: File, obj: JsonObject) = durableConfig(file, json.encodeToString(obj) + "\n")
    // --- MCP Servers (~/.gemini/config/mcp_config.json) ---
    fun readMcpServers(): List<McpServerItem> {
        if (!mcpConfigFile.exists()) return emptyList()
        val raw = runCatching { mcpConfigFile.readText(Charsets.UTF_8) }.getOrNull() ?: return emptyList()
        return StudioRuntime.parseMcpConfigJson(raw)
    }

    @Synchronized
    fun upsertMcpServer(item: McpServerItem): List<McpServerItem> {
        val cleanName = item.name.trim()
        require(cleanName.isNotBlank()) { uiText("MCP sunucu adı boş olamaz.") }
        configDir.mkdirs()
        val root = readRawMcpRoot().toMutableMap()
        val servers = (root["mcpServers"] as? JsonObject)?.toMutableMap() ?: linkedMapOf()
        val previous = servers[cleanName] as? JsonObject ?: JsonObject(emptyMap())
        val edited = StudioRuntime.mergeMcpServer(previous, item)
        StudioRuntime.validateMcpImport(JsonObject(mapOf(cleanName to edited)))
        servers[cleanName] = edited
        root["mcpServers"] = JsonObject(servers)
        writeConfigFile(mcpConfigFile, JsonObject(root))
        return readMcpServers()
    }

    @Synchronized
    fun setMcpServerEnabled(name: String, enabled: Boolean): List<McpServerItem> {
        val cleanName = name.trim()
        if (cleanName.isBlank() || !mcpConfigFile.exists()) return readMcpServers()
        val root = readRawMcpRoot().toMutableMap()
        val servers = (root["mcpServers"] as? JsonObject)?.toMutableMap() ?: return readMcpServers()
        val existing = (servers[cleanName] as? JsonObject)?.toMutableMap() ?: return readMcpServers()
        if (enabled) {
            existing.remove("disabled")
        } else {
            existing["disabled"] = JsonPrimitive(true)
        }
        servers[cleanName] = JsonObject(existing)
        root["mcpServers"] = JsonObject(servers)
        writeConfigFile(mcpConfigFile, JsonObject(root))
        return readMcpServers()
    }

    @Synchronized
    fun deleteMcpServer(name: String): List<McpServerItem> {
        val cleanName = name.trim()
        if (cleanName.isBlank() || !mcpConfigFile.exists()) return readMcpServers()
        val root = readRawMcpRoot().toMutableMap()
        val servers = (root["mcpServers"] as? JsonObject)?.toMutableMap() ?: return readMcpServers()
        if (servers.remove(cleanName) != null) {
            root["mcpServers"] = JsonObject(servers)
            writeConfigFile(mcpConfigFile, JsonObject(root))
        }
        return readMcpServers()
    }

    @Synchronized
    fun importMcpConfigJson(rawJson: String): Result<List<McpServerItem>> = runCatching {
        val parsed = json.parseToJsonElement(rawJson.trim()).asJsonObjectOrNull()
            ?: error(uiText("Geçerli bir JSON nesnesi girin."))
        val incoming = StudioRuntime.validateMcpImport(parsed)
        configDir.mkdirs()
        val root = readRawMcpRoot().toMutableMap()
        val servers = (root["mcpServers"] as? JsonObject)?.toMutableMap() ?: linkedMapOf()
        servers.putAll(incoming)
        root["mcpServers"] = JsonObject(servers)
        writeConfigFile(mcpConfigFile, JsonObject(root))
        readMcpServers()
    }

    private fun readRawMcpRoot(): JsonObject {
        if (!mcpConfigFile.exists()) return JsonObject(emptyMap())
        val root = json.parseToJsonElement(mcpConfigFile.readText()).asJsonObjectOrNull()
        require(root != null && ("mcpServers" !in root || root["mcpServers"] is JsonObject)) {
            uiText("mcp_config.json geçersiz. Orijinal dosya korundu.")
        }
        return root
    }
}
