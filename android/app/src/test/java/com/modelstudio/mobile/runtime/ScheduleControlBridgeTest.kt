package com.modelstudio.mobile.runtime

import com.modelstudio.mobile.data.ChatMessage
import com.modelstudio.mobile.ui.chat.formatMessageTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.Socket
import java.time.ZoneOffset
import javax.crypto.KeyGenerator

class ScheduleControlBridgeTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val key = KeyGenerator.getInstance("AES").generateKey()
    private val cipher = AesGcmMessageCipher { key }

    @Test
    fun bridgeValidatesRedactsAndOpensApprovalForMutations() = runBlocking {
        val projects = folder.newFolder("projects")
        val appDir = File(projects, "demo").apply { mkdirs() }
        val outside = folder.newFolder("outside")
        val now = 1_700_000_000_000L
        val scheduler = AutomationScheduler(File(folder.root, "tasks"), cipher, clock = { now })
        val proposals = mutableListOf<ScheduleProposal>()
        val applied = mutableListOf<ScheduleProposal>()
        val cancelled = mutableListOf<String>()
        val bridge = StudioScheduleBridge(
            scheduler = scheduler,
            defaults = { _ ->
                ScheduleDefaults(
                    workspace = appDir.canonicalPath,
                    providerId = "codex",
                    model = "gpt-5.4",
                    effort = "high",
                    allowedRoots = listOf(projects),
                    sessionId = "chat-sid-42",
                    sessionTitle = "Billing Refactor",
                )
            },
            propose = { proposals += it },
            cancelRun = { cancelled += it },
            onApplied = { applied += it },
            clock = { now },
        )

        assertEquals(0, bridge.handle(listOf("list")).first)
        assertTrue(bridge.handle(listOf("list")).second.contains("No scheduled automations"))

        // Reject workspace escape, invalid cron, invalid network, and team provider
        assertEquals(1, bridge.handle(listOf("create", "--cron", "0 9 * * *", "--prompt", "check", "--workspace", outside.canonicalPath)).first)
        assertEquals(1, bridge.handle(listOf("create", "--cron", "bad cron", "--prompt", "check")).first)
        assertEquals(1, bridge.handle(listOf("create", "--cron", "0 9 * * *", "--prompt", "check", "--network", "5g")).first)
        assertEquals(1, bridge.handle(listOf("create", "--cron", "0 9 * * *", "--prompt", "check", "--provider", "team")).first)
        assertTrue(proposals.isEmpty())
        assertTrue(applied.isEmpty())

        // Valid create applies directly, redacts secrets, and binds to the originating chat session by default
        val fakeKey = "sk-proj-" + "1234567890".repeat(3)
        val (code, out) = bridge.handle(
            listOf(
                "create",
                "--name", "Morning Audit",
                "--cron", "0 9 * * 1-5",
                "--prompt", "Run tests with key $fakeKey",
                "--charging",
                "--network", "wifi",
            )
        )
        assertEquals(0, code)
        assertTrue(out.contains("CREATED:"))
        assertTrue(out.contains("chat=chat-sid-42"))
        val saved = scheduler.tasks.value.single()
        assertEquals("0 9 * * 1-5", saved.cron)
        assertEquals("unmetered", saved.requireNetwork)
        assertTrue(saved.requireCharging)
        assertEquals("chat-sid-42", saved.sessionId)
        assertEquals("Billing Refactor", saved.sessionTitle)
        assertFalse(saved.prompt.contains("sk-proj-"))
        assertTrue(saved.prompt.contains("[REDACTED]"))
        assertEquals(ScheduleMutationAction.CREATE, applied.last().action)

        // --standalone creates an independent job; --preview opens UI confirmation without persisting
        val (sCode, sOut) = bridge.handle(listOf("create", "--in", "5m", "--prompt", "ping", "--standalone"))
        assertEquals(0, sCode)
        assertTrue(sOut.contains("standalone"))
        assertTrue(scheduler.tasks.value.any { it.prompt == "ping" && it.sessionId.isBlank() })

        val (pCode, pOut) = bridge.handle(listOf("create", "--in", "10m", "--prompt", "preview only", "--preview"))
        assertEquals(0, pCode)
        assertTrue(pOut.contains("PENDING_USER_APPROVAL"))
        assertEquals(1, proposals.size)
        assertFalse(scheduler.tasks.value.any { it.prompt == "preview only" })

        // Direct update, pause, resume, delete
        assertTrue(bridge.handle(listOf("list")).second.contains(saved.id))
        assertEquals(0, bridge.handle(listOf("update", saved.id, "--in", "15m", "--network", "any")).first)
        val updated = scheduler.tasks.value.first { it.id == saved.id }
        assertEquals("any", updated.requireNetwork)
        assertTrue(updated.onceAtMs > now)

        assertEquals(0, bridge.handle(listOf("pause", saved.id)).first)
        assertFalse(scheduler.tasks.value.first { it.id == saved.id }.enabled)
        assertEquals(0, bridge.handle(listOf("resume", saved.id)).first)
        assertTrue(scheduler.tasks.value.first { it.id == saved.id }.enabled)
        assertEquals(0, bridge.handle(listOf("delete", saved.id)).first)
        assertTrue(cancelled.contains(saved.id))
        assertFalse(scheduler.tasks.value.any { it.id == saved.id })
    }

    @Test
    fun embeddedControlServerRoutesScheduleCtlWithTokenAuth() {
        val projects = folder.newFolder("proj")
        val scheduler = AutomationScheduler(File(folder.root, "auto"), cipher)
        val server = EmbeddedControlServer(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
            privilegeEngine = null,
            onOpenUrl = {},
        )
        server.scheduleBridge = StudioScheduleBridge(
            scheduler = scheduler,
            defaults = { _ -> ScheduleDefaults(projects.canonicalPath, "codex", "gpt-5.4", "", listOf(projects)) },
            propose = {},
        )
        server.start()
        try {
            fun post(body: String, token: String): Pair<String, String> {
                val bytes = body.toByteArray(Charsets.UTF_8)
                Socket("127.0.0.1", server.port).use { sock ->
                    sock.soTimeout = 5000
                    val req = "POST /schedule-ctl HTTP/1.1\r\n" +
                        "Host: 127.0.0.1\r\n" +
                        "X-Agy-Token: $token\r\n" +
                        "Content-Length: ${bytes.size}\r\n" +
                        "Connection: close\r\n\r\n"
                    sock.getOutputStream().write(req.toByteArray(Charsets.UTF_8))
                    sock.getOutputStream().write(bytes)
                    sock.getOutputStream().flush()
                    val reader = BufferedReader(InputStreamReader(sock.getInputStream()))
                    val status = reader.readLine().orEmpty()
                    var line = reader.readLine()
                    while (!line.isNullOrEmpty()) line = reader.readLine()
                    val payload = reader.readText()
                    return status to payload
                }
            }
            assertTrue(post("list", "wrong-token").first.contains("401"))
            val (status, payload) = post("list", server.token)
            assertTrue(status.contains("200"))
            assertTrue(payload.contains("No scheduled automations"))
        } finally {
            server.stop()
        }
    }

    @Test
    fun conversationTitleSanitizerStripsDelegationPromptPrefix() {
        val leaked = "You are the primary Antigravity agent. Normally respond as usual in plain text."
        assertEquals("fallback-id", TranscriptCodec.sanitizeConversationTitle(leaked, "fallback-id"))
        val full = """
            [MS_CAPABILITIES]
            [Model Studio · current turn only] Antigravity, mode=fast
            [/MS_CAPABILITIES]
            You are the primary Antigravity agent. Normally respond as usual in plain text.
            Only when the current user asks to involve a worker or run another model, return ONLY a JSON object.

            Merhaba, bu projeyi incele
        """.trimIndent()
        assertEquals("Merhaba, bu projeyi incele", TranscriptCodec.sanitizeConversationTitle(full, "fallback"))
    }

    @Test
    fun concurrentAgentsResolveExactWorkspaceAndSessionFromCwdHeader() {
        val projects = folder.newFolder("multi-projects")
        val projA = File(projects, "alpha").apply { mkdirs() }
        val projASub = File(projA, "src/main").apply { mkdirs() }
        val projB = File(projects, "beta").apply { mkdirs() }

        assertEquals(
            projA.canonicalPath,
            resolveScheduleWorkspace(projASub.canonicalPath, listOf(projA.canonicalPath, projB.canonicalPath)),
        )
        assertEquals(
            projB.canonicalPath,
            resolveScheduleWorkspace(projB.canonicalPath, listOf(projA.canonicalPath, projB.canonicalPath)),
        )

        val now = 1_700_000_000_000L
        val scheduler = AutomationScheduler(File(folder.root, "multi-auto"), cipher, clock = { now })
        val server = EmbeddedControlServer(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
            privilegeEngine = null,
            onOpenUrl = {},
        )
        val sessions = mapOf(
            projA.canonicalPath to ("sid-alpha" to "Alpha Chat"),
            projB.canonicalPath to ("sid-beta" to "Beta Chat"),
        )
        server.scheduleBridge = StudioScheduleBridge(
            scheduler = scheduler,
            defaults = { ctx ->
                val ws = resolveScheduleWorkspace(ctx.cwd, sessions.keys) ?: projB.canonicalPath
                val (sid, title) = sessions.getValue(ws)
                ScheduleDefaults(ws, "agy", "gemini-3", "", listOf(projects), sid, title)
            },
            propose = {},
            clock = { now },
        )
        server.start()
        try {
            val body = listOf("create", "--in", "5m", "--prompt", "Check alpha build").joinToString("\n")
            val bytes = body.toByteArray(Charsets.UTF_8)
            Socket("127.0.0.1", server.port).use { sock ->
                sock.soTimeout = 5000
                val req = "POST /schedule-ctl HTTP/1.1\r\n" +
                    "Host: 127.0.0.1\r\n" +
                    "X-Agy-Token: ${server.token}\r\n" +
                    "X-Agy-Cwd: ${projASub.canonicalPath}\r\n" +
                    "Content-Length: ${bytes.size}\r\n" +
                    "Connection: close\r\n\r\n"
                sock.getOutputStream().write(req.toByteArray(Charsets.UTF_8))
                sock.getOutputStream().write(bytes)
                sock.getOutputStream().flush()
                val reader = BufferedReader(InputStreamReader(sock.getInputStream()))
                assertTrue(reader.readLine().orEmpty().contains("200"))
                var line = reader.readLine()
                while (!line.isNullOrEmpty()) line = reader.readLine()
                val payload = reader.readText()
                assertTrue(payload.contains("chat=sid-alpha"))
            }
            val saved = scheduler.tasks.value.single()
            assertEquals(projA.canonicalPath, saved.workspace)
            assertEquals("sid-alpha", saved.sessionId)
            assertEquals("Alpha Chat", saved.sessionTitle)
        } finally {
            server.stop()
        }
    }

    @Test
    fun automationSchedulerRebindsSessionAcrossCompactAndProviderChanges() {
        val now = 1_700_000_000_000L
        val file = File(folder.root, "rebind-tasks")
        val scheduler = AutomationScheduler(file, cipher, clock = { now })
        val bound = scheduler.upsert(
            ScheduledAutomation(
                name = "Check logs",
                cron = "",
                onceAtMs = now + 60_000L,
                workspace = "/ws/a",
                providerId = "agy",
                prompt = "Inspect logs",
                sessionId = "acp-old-1",
                sessionTitle = "Logs",
            )
        )
        val otherWs = scheduler.upsert(
            ScheduledAutomation(
                name = "Other workspace",
                cron = "",
                onceAtMs = now + 60_000L,
                workspace = "/ws/b",
                providerId = "agy",
                prompt = "Other",
                sessionId = "acp-old-1",
            )
        )
        val standalone = scheduler.upsert(
            ScheduledAutomation(
                name = "Standalone",
                cron = "",
                onceAtMs = now + 60_000L,
                workspace = "/ws/a",
                providerId = "codex",
                prompt = "Independent",
                sessionId = "",
            )
        )

        assertEquals(1, scheduler.rebindSession("/ws/a", "acp-old-1", "local-compact-2"))
        assertEquals("local-compact-2", scheduler.tasks.value.first { it.id == bound.id }.sessionId)
        assertEquals("acp-old-1", scheduler.tasks.value.first { it.id == otherWs.id }.sessionId)
        assertEquals("", scheduler.tasks.value.first { it.id == standalone.id }.sessionId)

        // Reload from encrypted storage and confirm rebind persisted
        val reloaded = AutomationScheduler(file, cipher, clock = { now })
        assertEquals("local-compact-2", reloaded.tasks.value.first { it.id == bound.id }.sessionId)
    }

    @Test
    fun messageTimestampFormattingAndCodecRoundTrip() {
        assertEquals("", formatMessageTime(0L, ZoneOffset.UTC))
        assertEquals("04:35", formatMessageTime(1_798_778_100_000L, ZoneOffset.UTC))
        val msg = ChatMessage(id = "ts-1", role = "user", text = "Saat testi", createdAtMs = 1_798_778_100_000L)
        val decoded = MessageCodec.decode(MessageCodec.encode(msg))
        assertEquals(1_798_778_100_000L, decoded.createdAtMs)
        val legacyJson = """{"id":"old-1","role":"user","text":"Legacy"}""".toByteArray(Charsets.UTF_8)
        assertEquals(0L, MessageCodec.decode(legacyJson).createdAtMs)
    }
}
