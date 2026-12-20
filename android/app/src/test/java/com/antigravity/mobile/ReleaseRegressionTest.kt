package com.antigravity.mobile

import com.antigravity.mobile.runtime.EmbeddedAgyRuntime
import com.antigravity.mobile.viewmodel.IdeViewModel
import com.antigravity.mobile.viewmodel.TurnRegistry
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class ReleaseRegressionTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun simultaneousWorkspacesAndStaleCompletion() {
        val turns = TurnRegistry()
        val first = requireNotNull(turns.begin("A"))
        val other = requireNotNull(turns.begin("B"))
        assertNull(turns.begin("A"))
        assertTrue(turns.cancel("A"))
        assertTrue(first.cancelled)
        assertFalse(other.cancelled)
        assertNull(turns.begin("A"))
        turns.end("A")
        val next = requireNotNull(turns.begin("A"))
        assertFalse(turns.current("A", first))
        assertTrue(turns.current("A", next))
        assertTrue(turns.current("B", other))
        turns.clear()
        assertFalse(turns.current("B", other))
    }

    @Test fun extraDirectoriesFollowAcpCapabilities() {
        val advertised = Json.parseToJsonElement("""{"agentCapabilities":{"sessionCapabilities":{"additionalDirectories":{}}}}""")
        assertTrue(EmbeddedAgyRuntime.supportsAdditionalDirectories(advertised))
        assertFalse(EmbeddedAgyRuntime.supportsAdditionalDirectories(JsonNull))
        val old = EmbeddedAgyRuntime.buildSessionParams("/work", null, emptyList())
        assertFalse("additionalDirectories" in old)
        assertFalse("sessionId" in old)
        val resume = EmbeddedAgyRuntime.buildSessionParams("/work", "prev", listOf("/shared dir"))
        assertEquals(JsonPrimitive("prev"), resume["sessionId"])
        assertEquals(JsonArray(listOf(JsonPrimitive("/shared dir"))), resume["additionalDirectories"])
    }

    @Test fun officialRemoteIsNotAnAgentMessage() {
        val commands = EmbeddedAgyRuntime.BUILTIN_SLASH_COMMANDS.associateBy { it.command }
        assertEquals("official_remote", commands["/remote-control"]?.uiAction)
        assertEquals("open_config", commands["/remote"]?.uiAction)
        assertEquals("send_prompt", commands["/compact"]?.uiAction)
    }

    private fun validate(json: String) = EmbeddedAgyRuntime.validateMcpImport(Json.parseToJsonElement(json) as JsonObject)

    @Test fun mcpRejectsIncompleteOrMixedImports() {
        listOf(
            "{}", """{"mcpServers":4}""", """{"a":{"command":" "}}""",
            """{"a":{"url":"file:///bad"}}""", """{"a":{"command":"a","url":"https://x"}}""",
            """{"a":{"command":"ok"},"b":{}}""", """{"a":{"command":"a","args":[2]}}""",
            """{"a":{"command":"a","env":{"A":true}}}""",
            """{"a":{"command":"a"}," a":{"command":"b"}}"""
        ).forEach { assertTrue(it, runCatching { validate(it) }.isFailure) }
    }

    @Test fun mcpPreservesSpacesSecretsAndOptionalFields() {
        val raw = """{"mcpServers":{"node":{"command":"node","args":["my file.js",""],"env":{"KEY":"abc"},"timeout":30},"web":{"serverUrl":"https://example.org","headers":{"A":"1","B":"2"}}}}"""
        val entries = validate(raw)
        EmbeddedAgyRuntime.parseMcpConfigJson(raw).forEach { server ->
            val original = entries[server.name] as JsonObject
            assertEquals(original, EmbeddedAgyRuntime.mergeMcpServer(original, server))
        }
        assertTrue("test" in validate("""{"test":{"url":"http://localhost:7000/mcp"}}"""))
    }

    @Test fun fileChangedElsewhereIsNotOverwritten() {
        val file = folder.newFile()
        file.writeText("ajan")
        assertTrue(runCatching { EmbeddedAgyRuntime.saveEditedFile(file, "önce", "sonra") }.isFailure)
        assertEquals("ajan", file.readText())
        EmbeddedAgyRuntime.saveEditedFile(file, "ajan", "Türkçe 🌍")
        assertEquals("Türkçe 🌍", file.readText())
    }

    @Test fun deletingProjectLeavesSiblingsIntact() {
        val root = folder.newFolder("project")
        val sibling = folder.newFile("other")
        val child = root.resolve("a/b")
        child.mkdirs()
        child.resolve("notes.md").writeText("content")
        EmbeddedAgyRuntime.deleteTreeSafely(root)
        assertFalse(root.exists())
        assertTrue(sibling.exists())
    }

    @Test fun internalConfigIsProtected() {
        val home = folder.newFolder("home")
        assertTrue(EmbeddedAgyRuntime.isProtectedPath(home.resolve(".gemini/config").path, home.path, home.resolve("projects").path))
        assertFalse(EmbeddedAgyRuntime.isProtectedPath(home.resolve("projects/demo/.gemini").path, home.path, home.resolve("projects").path))
    }

    @Test fun largePhotosAreSampledBeforeDecoding() {
        assertEquals(1, IdeViewModel.imageSampleSize(1080, 1920))
        assertEquals(4, IdeViewModel.imageSampleSize(8000, 6000))
        assertEquals(8, IdeViewModel.imageSampleSize(3000, 12000))
    }
}
