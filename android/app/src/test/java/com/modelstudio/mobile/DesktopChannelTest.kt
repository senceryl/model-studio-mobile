package com.modelstudio.mobile

import com.modelstudio.mobile.data.ChatMessage
import com.modelstudio.mobile.runtime.*
import com.modelstudio.mobile.studio.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.Base64
import kotlinx.serialization.json.*
import org.junit.*
import org.junit.Assert.*
import org.junit.rules.TemporaryFolder

class DesktopChannelTest {
    @get:Rule val files = TemporaryFolder()
    private val session = DesktopSession("/private/project", "sid-private", "codex")
    private val chat = DesktopSnapshot(session, listOf(
        ChatMessage("1", "user", "hello"),
        ChatMessage("2", "assistant", "Bearer ABCDEFGHIJKLMNOP", thinkingText = "private reasoning"),
        ChatMessage("3", "tool", "private output"),
    ))
    private var current: DesktopSnapshot? = chat
    private var draft: String? = null
    private val channel = DesktopChannel(26783, "1234", { "<main>Pair</main>" }, { current }, {
        if (draft == null) { draft = it; true } else false
    })

    private fun request(route: String = "GET /messages", body: String = "", auth: String = "1234",
        host: String = "127.0.0.1:26783", other: String = ""): String {
        val out = ByteArrayOutputStream()
        val message = "$route HTTP/1.1\r\nHost: $host\r\nAuthorization: Bearer $auth\r\n$other" +
            "Content-Length: ${body.toByteArray().size}\r\n\r\n$body"
        channel.handle(message.byteInputStream(), out)
        return out.toString("UTF-8")
    }

    @Test fun pageCannotDiscloseHistoryBeforePairing() {
        val page = request("GET /", auth = "")
        assertTrue(page.endsWith("<main>Pair</main>"))
        assertTrue(page.contains("frame-ancestors 'none'"))
        assertFalse(page.contains("hello"))
        assertTrue(request(auth = "wrong").contains("401 Response"))
        assertTrue(request(host = "elsewhere.invalid").contains("403 Response"))
        assertTrue(request(other = "Origin: https://elsewhere.invalid\r\n").contains("403 Response"))
        assertTrue(request(other = "Authorization: Bearer 1234\r\n").contains("400 Response"))
        assertTrue(request(other = "Transfer-Encoding: chunked\r\n").contains("403 Response"))
        assertTrue(request(other = "X: " + "x".repeat(8192) + "\r\n").contains("400 Response"))
    }

    @Test fun pairedFeedIsRedactedAndDoesNotExposeConversationMetadata() {
        val response = request()
        assertTrue(response.contains("Cache-Control: no-store"))
        assertTrue(response.contains("hello"))
        listOf("ABCDEFGHIJKLMNOP", "private reasoning", "private output", "sid-private", "/private/project").forEach {
            assertFalse(response.contains(it))
        }
        current = null
        assertTrue(request().contains("410 Response"))
    }

    @Test fun payloadRetainsAtMostThirtyRecentTexts() {
        val items = List(52) { ChatMessage(it.toString(), "assistant", "item-$it") }
        val output = Json.parseToJsonElement(desktopPayload(chat.copy(messages = items))).jsonObject
        val messages = output.getValue("messages").jsonArray
        assertEquals(30, messages.size)
        assertEquals("item-22", messages.first().jsonObject.getValue("text").jsonPrimitive.content)
        assertEquals("item-51", messages.last().jsonObject.getValue("text").jsonPrimitive.content)
    }

    @Test fun sendingDraftRequiresLocalAcceptanceAndCannotReplacePendingText() {
        assertTrue(request("POST /draft", "hey", auth = "no").contains("401 Response"))
        assertNull(draft)
        assertTrue(request("POST /draft", "Taslağa ekle").contains("202 Response"))
        assertEquals("Taslağa ekle", draft)
        assertTrue(request("POST /draft", "second").contains("409 Response"))
        assertEquals("Taslağa ekle", draft)
        assertTrue(request("POST /draft", "a".repeat(8193)).contains("413 Response"))
        assertTrue(request("POST /send", "text").contains("404 Response"))
        assertTrue(request("POST /device-ctl", "text").contains("404 Response"))
    }

    @Test fun offlineFilesUseSha256AndNoShellOrRemoteInference() {
        val file = files.newFile("input.txt").apply { writeText("offline") }
        val hash = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(file.readBytes()))
        val sample = OfflineModel.model.copy(hash = hash)
        assertTrue(matchesArchive(file, sample) {})
        file.appendText("invalid")
        assertFalse(matchesArchive(file, sample) {})
        assertTrue(OfflineModel.runtime.entries.values.all { '/' !in it && '\\' !in it && !it.startsWith('.') })
        assertTrue(OfflineModel.runtime.entries.values.contains("llama-completion"))
        val args = OfflineModel.arguments(File("local.gguf"), file)
        assertTrue("--offline" in args && "--single-turn" in args)
        assertFalse(args.any { it.contains("http") || it.contains("invalid") })
        assertTrue(runCatching { OfflineModel.pin("bad") }.isFailure)
    }
}
