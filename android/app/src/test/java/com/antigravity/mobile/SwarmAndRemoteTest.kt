package com.antigravity.mobile

import com.antigravity.mobile.data.AgentDeskStatus
import com.antigravity.mobile.data.ModelQuotaItem
import com.antigravity.mobile.data.TieredModelsSummary
import com.antigravity.mobile.data.WorkspaceContextStore
import com.antigravity.mobile.runtime.AgentOfficeEngine
import com.antigravity.mobile.runtime.BrowserControlBridge
import com.antigravity.mobile.runtime.DevicePrivilegeEngine
import com.antigravity.mobile.runtime.EmbeddedAgyRuntime
import com.antigravity.mobile.runtime.EmbeddedControlServer
import com.antigravity.mobile.runtime.OfficialRemoteControlManager
import com.antigravity.mobile.runtime.OfficialRemoteSnapshot
import com.antigravity.mobile.runtime.RemoteControlCallbacks
import com.antigravity.mobile.runtime.RemoteControlServer
import com.antigravity.mobile.runtime.WebRemoteTunnelManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean

class SwarmAndRemoteTest {

    private data class RawHttpResponse(
        val statusCode: Int,
        val headers: Map<String, String>,
        val body: String,
    )

    private fun sendRawHttp(
        port: Int,
        method: String,
        path: String,
        headers: Map<String, String> = emptyMap(),
        body: String = "",
    ): RawHttpResponse {
        val bodyBytes = body.toByteArray(Charsets.UTF_8)
        Socket("127.0.0.1", port).use { sock ->
            sock.soTimeout = 5_000
            val out = sock.getOutputStream()
            val req = buildString {
                append("$method $path HTTP/1.1\r\n")
                append("Host: 127.0.0.1:$port\r\n")
                headers.forEach { (k, v) -> append("$k: $v\r\n") }
                if (bodyBytes.isNotEmpty() || method == "POST") {
                    append("Content-Length: ${bodyBytes.size}\r\n")
                }
                append("Connection: close\r\n\r\n")
            }
            out.write(req.toByteArray(Charsets.UTF_8))
            if (bodyBytes.isNotEmpty()) out.write(bodyBytes)
            out.flush()

            val inp = BufferedInputStream(sock.getInputStream())
            val rawOut = ByteArrayOutputStream()
            val buf = ByteArray(4096)
            while (true) {
                val n = inp.read(buf)
                if (n <= 0) break
                rawOut.write(buf, 0, n)
            }
            val full = rawOut.toByteArray().toString(Charsets.UTF_8)
            val sep = full.indexOf("\r\n\r\n")
            val headerPart = if (sep >= 0) full.substring(0, sep) else full
            val bodyPart = if (sep >= 0) full.substring(sep + 4) else ""
            val lines = headerPart.split("\r\n")
            val statusCode = lines.firstOrNull()?.split(" ")?.getOrNull(1)?.toIntOrNull() ?: 0
            val respHeaders = lines.drop(1).mapNotNull { line ->
                val idx = line.indexOf(':')
                if (idx > 0) line.substring(0, idx).trim().lowercase() to line.substring(idx + 1).trim()
                else null
            }.toMap()
            return RawHttpResponse(statusCode, respHeaders, bodyPart)
        }
    }

    private fun pickFreePort(): Int =
        ServerSocket(0, 1, InetAddress.getByName("0.0.0.0")).use { it.localPort }

    private fun stubRemoteCallbacks(): RemoteControlCallbacks = object : RemoteControlCallbacks {
        override fun onGetStatusJson(): String = """{"ok":true,"model":"Gemini 4 Neon","sending":false}"""
        override fun onGetMessagesJson(): String = """{"ok":true,"messages":[]}"""
        override fun onSendPrompt(text: String, workspace: String?): String = """{"ok":true,"echo":"$text"}"""
        override fun onSelectWorkspace(path: String): String = """{"ok":true,"workspace":"$path"}"""
        override fun onRunTermux(cmd: String): String = """{"ok":true,"exitCode":0,"output":"ok"}"""
        override fun onGetOfficeJson(): String = """{"running":false,"desks":[],"board":[]}"""
        override fun onLaunchSwarm(task: String): String = """{"ok":true}"""
    }

    @Test
    fun remoteControlServer_offByDefault_authPinRateLimitAndCleanStop() {
        val server = RemoteControlServer(stubRemoteCallbacks())

        // Must be strictly OFF by default
        assertFalse(server.isRunning)
        assertFalse(server.snapshot.value.enabled)
        assertFalse(server.snapshot.value.running)
        assertEquals("", server.snapshot.value.pin)

        val preferredPort = pickFreePort()
        val started = server.start(preferredPort)
        try {
            assertTrue(server.isRunning)
            assertTrue(started.enabled)
            assertTrue(started.running)
            assertTrue(started.port in preferredPort..(preferredPort + 8))
            assertEquals(6, started.pin.length)
            assertTrue(started.pin.all { it.isDigit() })

            // GET / serves self-contained HTML dashboard without auth
            val dash = sendRawHttp(started.port, "GET", "/")
            assertEquals(200, dash.statusCode)
            assertTrue(dash.headers["content-type"].orEmpty().contains("text/html"))
            assertTrue(dash.body.contains("<!DOCTYPE html>"))
            assertTrue(dash.body.contains("Antigravity"))

            // /api/status without PIN -> 401
            val unauth = sendRawHttp(started.port, "GET", "/api/status")
            assertEquals(401, unauth.statusCode)

            // /api/status with valid Bearer PIN -> 200
            val authed = sendRawHttp(
                port = started.port,
                method = "GET",
                path = "/api/status",
                headers = mapOf("Authorization" to "Bearer ${started.pin}"),
            )
            assertEquals(200, authed.statusCode)
            assertTrue(authed.body.contains("Gemini 4 Neon"))

            // POST /api/prompt with valid Bearer PIN -> 200
            val promptResp = sendRawHttp(
                port = started.port,
                method = "POST",
                path = "/api/prompt",
                headers = mapOf(
                    "Authorization" to "Bearer ${started.pin}",
                    "Content-Type" to "application/json",
                ),
                body = """{"text":"hello"}""",
            )
            assertEquals(200, promptResp.statusCode)
            assertTrue(promptResp.body.contains("hello"))

            // 10 repeated bad PIN attempts trigger 429 rate-limit
            val wrongPin = if (started.pin == "000000") "999999" else "000000"
            for (attempt in 1..9) {
                val r = sendRawHttp(
                    port = started.port,
                    method = "GET",
                    path = "/api/status",
                    headers = mapOf("Authorization" to "Bearer $wrongPin"),
                )
                assertEquals("Expected 401 on bad PIN attempt $attempt", 401, r.statusCode)
            }
            val tenth = sendRawHttp(
                port = started.port,
                method = "GET",
                path = "/api/status",
                headers = mapOf("Authorization" to "Bearer $wrongPin"),
            )
            assertEquals(429, tenth.statusCode)

            // Subsequent request while blocked must also return 429
            val eleventh = sendRawHttp(
                port = started.port,
                method = "GET",
                path = "/api/status",
                headers = mapOf("Authorization" to "Bearer ${started.pin}"),
            )
            assertEquals(429, eleventh.statusCode)

            // Rotating PIN clears rate limiter and allows fresh auth
            val newPin = server.regeneratePin()
            assertEquals(6, newPin.length)
            assertNotEquals("", newPin)
            val afterRotate = sendRawHttp(
                port = started.port,
                method = "GET",
                path = "/api/status",
                headers = mapOf("Authorization" to "Bearer $newPin"),
            )
            assertEquals(200, afterRotate.statusCode)
        } finally {
            val stopped = server.stop()
            assertFalse(server.isRunning)
            assertFalse(stopped.enabled)
            assertFalse(stopped.running)
            assertEquals("", stopped.pin)
        }

        // Socket must be released cleanly after stop()
        ServerSocket(started.port, 1, InetAddress.getByName("0.0.0.0")).use { rebind ->
            assertEquals(started.port, rebind.localPort)
        }
    }

    @Test
    fun embeddedControlServer_browserCtlRoutesAuthorizedCommandsAndRejectsUnauthorized() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val server = EmbeddedControlServer(
            scope = scope,
            privilegeEngine = null,
            onOpenUrl = {},
            context = null,
        )
        val recordedCalls = mutableListOf<String>()
        server.browserBridge = object : BrowserControlBridge {
            override suspend fun openUrl(url: String): String {
                recordedCalls.add("open:$url")
                return "OK: navigated to $url"
            }

            override suspend fun evalJs(script: String): String {
                recordedCalls.add("eval:$script")
                return "Title: Antigravity"
            }

            override suspend fun clickSelector(selector: String): String {
                recordedCalls.add("click:$selector")
                return "OK: clicked $selector"
            }

            override suspend fun typeSelector(selector: String, text: String): String {
                recordedCalls.add("type:$selector=$text")
                return "OK: typed"
            }

            override suspend fun dumpDom(): String {
                recordedCalls.add("dom")
                return """{"title":"Antigravity","text":"Hello DOM"}"""
            }

            override suspend fun captureScreenshot(outputPath: String): String {
                recordedCalls.add("screenshot:$outputPath")
                return "OK: saved $outputPath"
            }

            override fun getConsoleLogs(): String {
                recordedCalls.add("console")
                return "[LOG] ready\n[ERROR] boom"
            }
        }

        server.start()
        try {
            assertTrue(server.port > 0)

            // 1. Unauthorized request without token -> 401
            val unauth = sendRawHttp(
                port = server.port,
                method = "POST",
                path = "/browser-ctl",
                body = "dom",
            )
            assertEquals(401, unauth.statusCode)
            assertTrue(recordedCalls.isEmpty())

            val authHeader = mapOf("X-Agy-Token" to server.token)

            // 2. open
            val openResp = sendRawHttp(
                port = server.port,
                method = "POST",
                path = "/browser-ctl",
                headers = authHeader,
                body = "open\nhttp://127.0.0.1:5173",
            )
            assertEquals(200, openResp.statusCode)
            assertEquals("OK: navigated to http://127.0.0.1:5173", openResp.body)

            // 3. eval
            val evalResp = sendRawHttp(
                port = server.port,
                method = "POST",
                path = "/browser-ctl",
                headers = authHeader,
                body = "eval\ndocument.title",
            )
            assertEquals(200, evalResp.statusCode)
            assertEquals("Title: Antigravity", evalResp.body)

            // 4. dom
            val domResp = sendRawHttp(
                port = server.port,
                method = "POST",
                path = "/browser-ctl",
                headers = authHeader,
                body = "dom",
            )
            assertEquals(200, domResp.statusCode)
            assertTrue(domResp.body.contains("Hello DOM"))

            // 5. console
            val consoleResp = sendRawHttp(
                port = server.port,
                method = "POST",
                path = "/browser-ctl",
                headers = authHeader,
                body = "console",
            )
            assertEquals(200, consoleResp.statusCode)
            assertTrue(consoleResp.body.contains("[ERROR] boom"))

            assertEquals(
                listOf("open:http://127.0.0.1:5173", "eval:document.title", "dom", "console"),
                recordedCalls,
            )
        } finally {
            server.stop()
        }
    }

    @Test
    fun agentOfficeEngine_autoTracksCoordinatorSubagentsSwarmAndSummaryJson() {
        val engine = AgentOfficeEngine(runtime = null)

        // Initial state: dedicated IDLE Coordinator desk with 0 tokens and no active subagents
        val initialDesks = engine.desks.value
        assertEquals(1, initialDesks.size)
        val coord = initialDesks.first()
        assertEquals(AgentOfficeEngine.COORDINATOR_DESK_ID, coord.id)
        assertTrue(coord.isCoordinator)
        assertEquals(AgentDeskStatus.IDLE, coord.status)
        assertEquals(0L, coord.tokenCount)
        assertFalse(engine.hasActiveSubagents.value)
        assertFalse(engine.isSwarmRunning.value)

        // syncCoordinator updates model, status, activity, and token count
        engine.syncCoordinator(
            workspacePath = "/data/user/0/com.antigravity.mobile/files/home/projects/demo",
            modelLabel = "Gemini 4 Neon",
            status = AgentDeskStatus.WORKING,
            activity = "Planlama yapıyor...",
            tokens = 1250L,
        )
        val syncedCoord = engine.desks.value.first { it.isCoordinator }
        assertEquals("Gemini 4 Neon", syncedCoord.modelName)
        assertEquals(AgentDeskStatus.WORKING, syncedCoord.status)
        assertEquals(1250L, syncedCoord.tokenCount)
        assertFalse(engine.hasActiveSubagents.value)

        // onToolActivity(invoke_subagent) auto-spawns a worker desk and flips hasActiveSubagents=true
        engine.onToolActivity(
            workspacePath = "/data/user/0/com.antigravity.mobile/files/home/projects/demo",
            toolName = "invoke_subagent",
            rawInput = buildJsonObject {
                put("Role", "Explorer")
                put("Model", "Gemini 4 Flash")
                put("Prompt", "Scan codebase architecture")
            },
            title = "invoke_subagent: Explorer",
            status = "running",
            detail = "",
            defaultModelLabel = "Gemini 4 Neon",
        )
        assertTrue(engine.hasActiveSubagents.value)
        assertTrue(engine.isSwarmRunning.value)
        val explorer = engine.desks.value.first { it.name == "Explorer" }
        assertFalse(explorer.isCoordinator)
        assertEquals("Gemini 4 Flash", explorer.modelName)
        assertEquals(AgentDeskStatus.WORKING, explorer.status)

        // onToolActivity(swarm add / model / kill) auto-tracks swarm workers
        engine.onToolActivity(
            workspacePath = "/data/user/0/com.antigravity.mobile/files/home/projects/demo",
            toolName = "swarm",
            rawInput = buildJsonObject {
                put("action", "add")
                put("name", "ui-studio")
                put("model", "Claude Sonnet 5.5")
                put("brief", "Build animated cat studio")
            },
            title = "swarm",
            status = "running",
            detail = "",
            defaultModelLabel = "Gemini 4 Neon",
        )
        assertEquals("Claude Sonnet 5.5", engine.desks.value.first { it.name == "ui-studio" }.modelName)

        engine.onToolActivity(
            workspacePath = "/data/user/0/com.antigravity.mobile/files/home/projects/demo",
            toolName = "swarm",
            rawInput = buildJsonObject {
                put("action", "model")
                put("name", "ui-studio")
                put("model", "Gemini 4 Neon")
            },
            title = "swarm",
            status = "completed",
            detail = "",
            defaultModelLabel = "Gemini 4 Neon",
        )
        assertEquals("Gemini 4 Neon", engine.desks.value.first { it.name == "ui-studio" }.modelName)

        engine.onToolActivity(
            workspacePath = "/data/user/0/com.antigravity.mobile/files/home/projects/demo",
            toolName = "swarm",
            rawInput = buildJsonObject {
                put("action", "kill")
                put("name", "ui-studio")
            },
            title = "swarm",
            status = "completed",
            detail = "UI complete",
            defaultModelLabel = "Gemini 4 Neon",
        )
        assertEquals(AgentDeskStatus.COMPLETED, engine.desks.value.first { it.name == "ui-studio" }.status)

        // onToolActivity(post_message) records shared board message
        engine.onToolActivity(
            workspacePath = "/data/user/0/com.antigravity.mobile/files/home/projects/demo",
            toolName = "post_message",
            rawInput = buildJsonObject {
                put("sender", "ui-studio")
                put("text", "[done] Cat studio ready")
            },
            title = "post_message",
            status = "completed",
            detail = "",
            defaultModelLabel = "Gemini 4 Neon",
        )
        assertTrue(engine.boardMessages.value.any { it.sender == "ui-studio" && it.text.contains("Cat studio ready") })

        // onTurnFinished returns Coordinator to IDLE and completes remaining running workers
        engine.onTurnFinished("/data/user/0/com.antigravity.mobile/files/home/projects/demo")
        assertFalse(engine.hasActiveSubagents.value)
        assertEquals(AgentDeskStatus.IDLE, engine.desks.value.first { it.isCoordinator }.status)
        assertEquals(AgentDeskStatus.COMPLETED, engine.desks.value.first { it.name == "Explorer" }.status)

        // toSummaryJson returns valid parseable JSON with modelName & isCoordinator
        val rawJson = engine.toSummaryJson()
        val parsed = Json.parseToJsonElement(rawJson).jsonObject
        assertFalse(parsed["running"]!!.jsonPrimitive.boolean)
        assertFalse(parsed["hasActiveSubagents"]!!.jsonPrimitive.boolean)
        val desksArr = parsed["desks"]!!.jsonArray
        assertEquals(3, desksArr.size)
        val coordJson = desksArr.first().jsonObject
        assertTrue(coordJson["isCoordinator"]!!.jsonPrimitive.boolean)
        assertEquals("Gemini 4 Neon", coordJson["modelName"]!!.jsonPrimitive.content)
        assertTrue(parsed["board"]!!.jsonArray.isNotEmpty())

        // resetAllToIdle collapses back to single IDLE Coordinator desk
        engine.resetAllToIdle()
        assertEquals(1, engine.desks.value.size)
        assertEquals(AgentDeskStatus.IDLE, engine.desks.value.first().status)
        assertFalse(engine.hasActiveSubagents.value)
    }

    @Test
    fun waitForProcessExit_returnsExitCodeWithoutCallingExitValue() {
        val stdinClosed = AtomicBoolean(false)
        val destroyed = AtomicBoolean(false)
        val shizukuLikeProc = object : Process() {
            override fun getOutputStream(): OutputStream = object : OutputStream() {
                override fun write(b: Int) {}
                override fun close() {
                    stdinClosed.set(true)
                }
            }

            override fun getInputStream(): InputStream = ByteArrayInputStream(ByteArray(0))
            override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))
            override fun waitFor(): Int = 0
            override fun exitValue(): Int = throw IllegalThreadStateException("process hasn't exited")
            override fun destroy() {
                destroyed.set(true)
            }

            override fun destroyForcibly(): Process {
                destroyed.set(true)
                return this
            }
        }

        val exitCode = DevicePrivilegeEngine.waitForProcessExit(shizukuLikeProc, timeoutSec = 2L)
        assertEquals(0, exitCode)
        assertTrue("Expected stdin to be closed before waiting", stdinClosed.get())
        assertFalse("Should not destroy a cleanly exited process", destroyed.get())
    }

    @Test
    fun waitForProcessExit_timesOutHangingProcessAndDestroysForcibly() {
        val releaseLatch = CountDownLatch(1)
        val destroyed = AtomicBoolean(false)
        val hangingProc = object : Process() {
            override fun getOutputStream(): OutputStream = ByteArrayOutputStream()
            override fun getInputStream(): InputStream = ByteArrayInputStream(ByteArray(0))
            override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))
            override fun waitFor(): Int {
                releaseLatch.await()
                return 137
            }

            override fun exitValue(): Int = throw IllegalThreadStateException("process hasn't exited")
            override fun destroy() {
                destroyed.set(true)
            }

            override fun destroyForcibly(): Process {
                destroyed.set(true)
                return this
            }
        }

        try {
            val exitCode = DevicePrivilegeEngine.waitForProcessExit(hangingProc, timeoutSec = 1L)
            assertNull("Expected null exit code on timeout", exitCode)
            assertTrue("Expected destroyForcibly() to be invoked on timeout", destroyed.get())
        } finally {
            releaseLatch.countDown()
        }
    }

    @Test
    fun buildOrchestratorPolicyMarkdown_supportsFiveCliTiersAndClampsWorkers() {
        val inheritMd = EmbeddedAgyRuntime.buildOrchestratorPolicyMarkdown(
            WorkspaceContextStore(
                subagentModelPolicy = "inherit",
                orchestratorMaxWorkers = 99,
                orchestratorUseVerifier = true,
                orchestratorAutoParallel = false,
            )
        )
        assertTrue(inheritMd.contains("""Model: "inherit""""))
        assertTrue(inheritMd.contains("""NEVER pass `Model: "flash"` or `Model: "flash_lite"`"""))
        assertTrue(inheritMd.contains("At most `8` concurrent workers"))
        assertTrue(inheritMd.contains("REQUIRED"))

        val legacyCustomMd = EmbeddedAgyRuntime.buildOrchestratorPolicyMarkdown(
            WorkspaceContextStore(
                subagentModelPolicy = "custom",
                subagentCustomModelId = "claude-sonnet-5-5-high",
                orchestratorMaxWorkers = 0,
                orchestratorUseVerifier = false,
                orchestratorAutoParallel = true,
            )
        )
        assertTrue(legacyCustomMd.contains("Subagent Model Policy:** `auto`"))
        assertTrue(legacyCustomMd.contains("At most `1` concurrent workers"))
        assertTrue(legacyCustomMd.contains("Optional"))
        assertTrue(legacyCustomMd.contains("ENABLED"))

        val flashMd = EmbeddedAgyRuntime.buildOrchestratorPolicyMarkdown(
            WorkspaceContextStore(subagentModelPolicy = "flash")
        )
        assertTrue(flashMd.contains("""Model: "flash""""))
        assertFalse(flashMd.contains("Strict Model Guard"))

        val proMd = EmbeddedAgyRuntime.buildOrchestratorPolicyMarkdown(
            WorkspaceContextStore(subagentModelPolicy = "pro")
        )
        assertTrue(proMd.contains("""Model: "pro""""))
        assertTrue(proMd.contains("Strict Model Guard"))
    }

    @Test
    fun enrichPromptForSwarmAndPolicy_neverInjectsPolicyBlockAndUsesSkillWhenEnabled() {
        val disabledStore = WorkspaceContextStore(
            orchestratorPolicyEnabled = false,
            subagentModelPolicy = "inherit",
            orchestratorMaxWorkers = 4,
            orchestratorUseVerifier = true,
            orchestratorAutoParallel = true,
        )

        // Ordinary prompts and slash commands must never get ORCHESTRATOR_POLICY appended
        val ordinary = "Explain how MainActivity works"
        assertEquals(
            ordinary,
            EmbeddedAgyRuntime.enrichPromptForSwarmAndPolicy(ordinary, disabledStore, null),
        )
        val enabledStore = disabledStore.copy(orchestratorPolicyEnabled = true)
        assertEquals(
            ordinary,
            EmbeddedAgyRuntime.enrichPromptForSwarmAndPolicy(ordinary, enabledStore, null),
        )
        val compactPrompt = EmbeddedAgyRuntime.enrichPromptForMobileSkills(
            rawPrompt = "/compact",
            store = enabledStore,
            nativeSwarmSkillPath = null,
        )
        assertFalse(compactPrompt.contains("<ORCHESTRATOR_POLICY>"))
        assertFalse(compactPrompt.contains("<MOBILE_WORKFLOW>"))
        assertEquals("/compact", compactPrompt)

        // /teamwork never injects the full policy block; it only hints the skill when enabled
        val teamworkDisabled = EmbeddedAgyRuntime.enrichPromptForSwarmAndPolicy(
            rawPrompt = "/teamwork Fix lint errors",
            store = disabledStore,
            nativeSwarmSkillPath = null,
        )
        assertTrue(teamworkDisabled.contains("<MOBILE_WORKFLOW>"))
        assertTrue(teamworkDisabled.contains("Fix lint errors"))
        assertFalse(teamworkDisabled.contains("<ORCHESTRATOR_POLICY>"))
        assertFalse(teamworkDisabled.contains("orchestrator-policy"))

        val teamworkEnabled = EmbeddedAgyRuntime.enrichPromptForSwarmAndPolicy(
            rawPrompt = "/teamwork Fix lint errors",
            store = enabledStore,
            nativeSwarmSkillPath = null,
        )
        assertTrue(teamworkEnabled.contains("orchestrator-policy"))
        assertFalse(teamworkEnabled.contains("<ORCHESTRATOR_POLICY>"))

        // Skill markdown has valid frontmatter and strips legacy transcript tags
        val skillMd = EmbeddedAgyRuntime.buildOrchestratorPolicySkillMarkdown(enabledStore)
        assertTrue(skillMd.startsWith("---\nname: orchestrator-policy"))
        assertTrue(skillMd.contains("model=inherit"))
        val cleaned = EmbeddedAgyRuntime.extractUserRequestText(
            "/compact\n\n<ORCHESTRATOR_POLICY>\n# Policy\n</ORCHESTRATOR_POLICY>"
        )
        assertEquals("/compact", cleaned)
    }

    @Test
    fun normalizeModelDisplayLabel_mapsInheritAliasesAndCustomModels() {
        assertEquals("Gemini 4 Neon", AgentOfficeEngine.normalizeModelDisplayLabel(null, "Gemini 4 Neon"))
        assertEquals("Gemini 4 Neon", AgentOfficeEngine.normalizeModelDisplayLabel("", "Gemini 4 Neon"))
        assertEquals("Gemini 4 Neon", AgentOfficeEngine.normalizeModelDisplayLabel("inherit", "Gemini 4 Neon"))
        assertEquals("Gemini 4 Neon", AgentOfficeEngine.normalizeModelDisplayLabel("INHERIT", "Gemini 4 Neon"))
        assertEquals("Flash", AgentOfficeEngine.normalizeModelDisplayLabel("flash", "Gemini 4 Neon"))
        assertEquals("Flash Lite", AgentOfficeEngine.normalizeModelDisplayLabel("flash_lite", "Gemini 4 Neon"))
        assertEquals("Flash Lite", AgentOfficeEngine.normalizeModelDisplayLabel("flash-lite", "Gemini 4 Neon"))
        assertEquals("Pro", AgentOfficeEngine.normalizeModelDisplayLabel("pro", "Gemini 4 Neon"))
        assertEquals("Claude Opus 5.5", AgentOfficeEngine.normalizeModelDisplayLabel("Claude Opus 5.5", "Gemini 4 Neon"))

        val tiers = TieredModelsSummary(
            proId = "gemini-4-hydrogen-high",
            proLabel = "Gemini 4 Hydrogen (High)",
            flashId = "gemini-3.8-flash-high",
            flashLabel = "Gemini 3.8 Flash (High)",
            flashLiteId = "gemini-3.1-flash-lite",
            flashLiteLabel = "Gemini 3.1 Flash Lite",
        )
        val models = listOf(
            ModelQuotaItem(id = "gemini-4-hydrogen-xhigh", label = "Gemini 4 Hydrogen (Extra High)"),
        )
        assertEquals("Gemini 4 Hydrogen (High)", AgentOfficeEngine.normalizeModelDisplayLabel("pro", "Gemini 4 Neon", tiers, models))
        assertEquals("Gemini 3.8 Flash (High)", AgentOfficeEngine.normalizeModelDisplayLabel("flash", "Gemini 4 Neon", tiers, models))
        assertEquals("Gemini 3.1 Flash Lite", AgentOfficeEngine.normalizeModelDisplayLabel("flash_lite", "Gemini 4 Neon", tiers, models))
        assertEquals("Gemini 4 Hydrogen (Extra High)", AgentOfficeEngine.normalizeModelDisplayLabel("gemini-4-hydrogen-xhigh", "Gemini 4 Neon", tiers, models))
    }

    @Test
    fun webRemoteTunnelUrlExtractionAndProxyClientIpWork() {
        assertEquals(
            "https://gentle-cat-1234.trycloudflare.com",
            WebRemoteTunnelManager.extractPublicUrl("2026-12-07 INF |  https://gentle-cat-1234.trycloudflare.com  |"),
        )
        assertEquals(
            "https://abc123.lhr.life",
            WebRemoteTunnelManager.extractPublicUrl("tunneled with tls termination, https://abc123.lhr.life"),
        )
        assertEquals(
            "https://my-app.a.pinggy.link",
            WebRemoteTunnelManager.extractPublicUrl("https://my-app.a.pinggy.link"),
        )
        assertNull(WebRemoteTunnelManager.extractPublicUrl("Visit https://cloudflare.com for docs"))

        assertEquals(
            "203.0.113.5",
            RemoteControlServer.resolveClientIp(
                mapOf("cf-connecting-ip" to "203.0.113.5", "x-forwarded-for" to "198.51.100.2"),
                "127.0.0.1",
            ),
        )
        assertEquals(
            "198.51.100.2",
            RemoteControlServer.resolveClientIp(
                mapOf("x-forwarded-for" to "198.51.100.2, 10.0.0.1"),
                "127.0.0.1",
            ),
        )

        val localhostServer = RemoteControlServer(stubRemoteCallbacks())
        val port = pickFreePort()
        val snap = localhostServer.start(port, bindLocalhostOnly = true)
        try {
            assertTrue(snap.running)
            assertEquals("web", snap.mode)
            assertEquals(listOf("http://127.0.0.1:${snap.port}"), snap.urls)
        } finally {
            localhostServer.stop()
        }
    }

    @Test
    fun enrichPromptForMobileSkills_injectsMobileDirectives() {
        val store = WorkspaceContextStore()
        val planPrompt = EmbeddedAgyRuntime.enrichPromptForMobileSkills(
            rawPrompt = "/plan Add dark mode",
            store = store,
            nativeSwarmSkillPath = null,
            sessionBrainDir = "/data/brain/sess-1",
        )
        assertTrue(planPrompt.contains("<MOBILE_WORKFLOW>"))
        assertTrue(planPrompt.contains("/data/brain/sess-1/implementation_plan.md"))
        assertTrue(planPrompt.contains("Add dark mode"))

        val grillPrompt = EmbeddedAgyRuntime.enrichPromptForMobileSkills(
            rawPrompt = "/grill-me Design auth",
            store = store,
            nativeSwarmSkillPath = null,
        )
        assertTrue(grillPrompt.contains("ONE clear question at a time"))
        assertTrue(grillPrompt.contains("(Önerilen)"))

        val prootCmd = WebRemoteTunnelManager.buildCloudflaredCommand(
            cloudflaredPath = "/data/bin/cloudflared",
            localPort = 8787,
            prootBinPath = "/data/lib/libproot.so",
            resolvConfPath = "/data/bin/resolv.conf",
        )
        assertEquals(
            listOf(
                "/data/lib/libproot.so",
                "-b",
                "/data/bin/resolv.conf:/etc/resolv.conf",
                "/data/bin/cloudflared",
                "tunnel",
                "--no-autoupdate",
                "--protocol",
                "http2",
                "--edge-ip-version",
                "4",
                "--url",
                "http://127.0.0.1:8787",
            ),
            prootCmd,
        )

        val btwPrompt = com.antigravity.mobile.viewmodel.IdeViewModel.buildBtwContextPrompt(
            question = "Why did that fail?",
            workspace = "/projects/app",
            sessionTitle = "Debug Session",
            currentActivity = "Running tests",
            recentMessages = listOf(
                com.antigravity.mobile.data.ChatMessage(id = "1", role = "user", text = "Run unit tests"),
                com.antigravity.mobile.data.ChatMessage(id = "2", role = "assistant", text = "Test failed at line 42"),
            ),
            includeContext = true,
        )
        assertTrue(btwPrompt.contains("<ACTIVE_CONVERSATION_CONTEXT>"))
        assertTrue(btwPrompt.contains("Run unit tests"))
        assertTrue(btwPrompt.contains("Test failed at line 42"))
        assertTrue(btwPrompt.contains("Why did that fail?"))
    }

    @Test
    fun officialRemoteControlManager_buildsNativeServeArgsAndParsesStateTransitions() {
        assertEquals(
            listOf(
                "--app_data_dir=antigravity-cli",
                "--remote-control-name=my-phone",
                "--hub-port=0",
                "remote-control",
                "serve",
            ),
            OfficialRemoteControlManager.buildServeArgs("  my phone!! "),
        )
        assertEquals(
            OfficialRemoteControlManager.DEFAULT_MACHINE_NAME,
            OfficialRemoteControlManager.sanitizeMachineName("   "),
        )

        val initial = OfficialRemoteSnapshot(status = "starting")
        val running = OfficialRemoteControlManager.reduceOutputLine(
            cur = initial,
            line = "  Antigravity server is running.",
            log = "Antigravity server is running.\n",
            machineName = "my-phone",
        )
        assertEquals("running", running.status)
        assertNull(running.lastError)

        val v2Running = OfficialRemoteControlManager.reduceOutputLine(
            cur = initial,
            line = "[remote-control] Starting V2 remote control connection to: https://daily-cloudcode-pa.googleapis.com",
            log = "",
            machineName = "my-phone",
        )
        assertEquals("running", v2Running.status)

        val stayingDisconnected = OfficialRemoteControlManager.reduceOutputLine(
            cur = initial,
            line = "[RemoteControl] Staying disconnected: remote-control-setting-enabled Mendel flag is off",
            log = "",
            machineName = "my-phone",
        )
        assertEquals("error", stayingDisconnected.status)

        val needsAuth = OfficialRemoteControlManager.reduceOutputLine(
            cur = initial,
            line = "not signed in: run `agy`, sign in, then run `agy remote-control start`",
            log = "",
            machineName = "my-phone",
        )
        assertEquals("needs_auth", needsAuth.status)

        val oauthUrl = OfficialRemoteControlManager.reduceOutputLine(
            cur = initial,
            line = "Open https://accounts.google.com/o/oauth2/auth?client_id=123",
            log = "",
            machineName = "my-phone",
        )
        assertEquals("needs_auth", oauthUrl.status)
        assertEquals("https://accounts.google.com/o/oauth2/auth?client_id=123", oauthUrl.authUrl)

        assertEquals(
            listOf(
                "--app_data_dir=antigravity-cli",
                "--log-file=/tmp/rc.log",
                "--remote-control-name=my-phone",
                "--hub-port=0",
                "remote-control",
                "serve",
            ),
            OfficialRemoteControlManager.buildServeArgs("my-phone", "/tmp/rc.log"),
        )

        val enabledLog = OfficialRemoteControlManager.reduceOutputLine(
            cur = initial,
            line = "[RemoteControl] Remote control enabled, starting connection",
            log = "",
            machineName = "my-phone",
        )
        assertEquals("running", enabledLog.status)

        val tempDir = java.nio.file.Files.createTempDirectory("rc-artifact-test").toFile()
        try {
            val startMs = System.currentTimeMillis()
            assertFalse(OfficialRemoteControlManager.hasLiveRemoteControlArtifact(tempDir, startMs))
            java.io.File(tempDir, "remote-control-serve-telemetry.json").writeText("{\"ok\":true}")
            assertTrue(OfficialRemoteControlManager.hasLiveRemoteControlArtifact(tempDir, startMs))
        } finally {
            tempDir.deleteRecursively()
        }

        val parsed = EmbeddedAgyRuntime.parseTranscriptLines(
            sequenceOf(
                """{"type":"USER_INPUT","text":"Selam web"}""",
                """{"type":"NOTIFY_USER","message":"Web cevabi geldi"}""",
            )
        )
        assertEquals(2, parsed.size)
        assertEquals("Selam web", parsed[0].text)
        assertEquals("Web cevabi geldi", parsed[1].text)
    }

    @Test
    fun mcpConfigParseBuildAndCompactPreservesNativeCommand() {
        val raw = """
            {
              "mcpServers": {
                "sqlite": {"command": "npx", "args": ["-y", "mcp-sqlite"], "env": {"DB": "a.db"}},
                "remote": {"serverUrl": "https://mcp.example.com/mcp", "headers": {"Authorization": "Bearer tok"}, "disabled": true}
              }
            }
        """.trimIndent()
        val items = EmbeddedAgyRuntime.parseMcpConfigJson(raw)
        assertEquals(2, items.size)
        val remote = items.first { it.name == "remote" }
        assertEquals("http", remote.transport)
        assertEquals("https://mcp.example.com/mcp", remote.url)
        assertFalse(remote.enabled)

        val rebuilt = EmbeddedAgyRuntime.buildMcpServerJson(remote.copy(enabled = true))
        assertTrue(rebuilt.containsKey("url"))
        assertFalse(rebuilt.containsKey("disabled"))

        val compactOut = EmbeddedAgyRuntime.enrichPromptForMobileSkills(
            rawPrompt = "/compact odaklan",
            store = WorkspaceContextStore(),
            nativeSwarmSkillPath = null,
        )
        assertEquals("/compact odaklan", compactOut)
    }
}
