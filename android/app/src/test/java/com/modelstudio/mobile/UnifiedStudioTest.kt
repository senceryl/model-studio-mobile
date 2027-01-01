package com.modelstudio.mobile

import com.modelstudio.mobile.data.ActiveProvider
import com.modelstudio.mobile.data.AgentDeskStatus
import com.modelstudio.mobile.runtime.AgentOfficeEngine
import com.modelstudio.mobile.runtime.StudioRuntime
import com.modelstudio.mobile.studio.LiveModelParsers
import com.modelstudio.mobile.studio.ProviderStreamEvent
import com.modelstudio.mobile.studio.UnifiedProviderParser
import com.modelstudio.mobile.studio.claudeCliAnswer
import com.modelstudio.mobile.viewmodel.IdeViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UnifiedStudioTest {
    @Test
    fun sanitizeUserDisplayText_stripsOrchestratorPolicyWorkflowContextAndUnclosedTags() {
        val leakedCompact = """
            /compact
            <ORCHESTRATOR_POLICY>
            # Orchestrator & Subagent Policy
            - **Subagent Model Policy:** `auto`
            - **Max Concurrent Workers:** At most `8` concurrent workers at a time.
            </ORCHESTRATOR_POLICY>
        """.trimIndent()
        assertEquals("/compact", StudioRuntime.sanitizeUserDisplayText(leakedCompact))

        val unclosedPolicy = "/compact\n<orchestrator_policy>\n# Truncated policy without end tag"
        assertEquals("/compact", StudioRuntime.sanitizeUserDisplayText(unclosedPolicy))

        val workflowWrapped = """
            <MOBILE_WORKFLOW>
            The user invoked `/plan`.
            </MOBILE_WORKFLOW>

            Yeni mimari planı çıkar
        """.trimIndent()
        assertEquals("Yeni mimari planı çıkar", StudioRuntime.sanitizeUserDisplayText(workflowWrapped))

        val btwContext = """
            <ACTIVE_CONVERSATION_CONTEXT>
            Workspace: /demo
            </ACTIVE_CONVERSATION_CONTEXT>

            Bu fonksiyon ne yapıyor?
        """.trimIndent()
        assertEquals("Bu fonksiyon ne yapıyor?", StudioRuntime.sanitizeUserDisplayText(btwContext))

        val wrappedReq = "<USER_REQUEST>\nMerhaba\n<ORCHESTRATOR_POLICY>secret</ORCHESTRATOR_POLICY>\n</USER_REQUEST>\n<ADDITIONAL_METADATA>time</ADDITIONAL_METADATA>"
        assertEquals("Merhaba", StudioRuntime.sanitizeUserDisplayText(wrappedReq))
    }

    @Test
    fun parseCodexStreamLine_extractsThreadReasoningToolsMessageUsageAndError() {
        val threadEv = UnifiedProviderParser.parseCodexStreamLine("""{"type":"thread.started","thread_id":"thr_123"}""")
        assertEquals(listOf(ProviderStreamEvent.SessionId("thr_123")), threadEv)

        val reasonEv = UnifiedProviderParser.parseCodexStreamLine(
            """{"type":"item.completed","item":{"id":"r1","type":"reasoning","text":"Checking build files"}}"""
        )
        assertTrue(reasonEv.any { it is ProviderStreamEvent.ThinkingDelta && it.text == "Checking build files" })

        val cmdEv = UnifiedProviderParser.parseCodexStreamLine(
            """{"type":"item.completed","item":{"id":"c1","type":"command_execution","command":"./gradlew test","exit_code":0,"aggregated_output":"BUILD SUCCESSFUL"}}"""
        )
        val toolUpdate = cmdEv.filterIsInstance<ProviderStreamEvent.ToolUpdate>().firstOrNull()
        assertEquals("c1", toolUpdate?.id)
        assertEquals("completed", toolUpdate?.status)
        assertTrue(toolUpdate?.title?.contains("gradlew") == true)

        val msgEv = UnifiedProviderParser.parseCodexStreamLine(
            """{"type":"item.completed","item":{"id":"m1","type":"agent_message","text":"Tüm testler geçti."}}"""
        )
        val textDelta = msgEv.filterIsInstance<ProviderStreamEvent.TextDelta>().firstOrNull()
        assertEquals("Tüm testler geçti.", textDelta?.text)
        assertTrue(textDelta?.replace == true)

        val usageEv = UnifiedProviderParser.parseCodexStreamLine(
            """{"type":"turn.completed","usage":{"input_tokens":120,"output_tokens":45}}"""
        )
        assertEquals(listOf(ProviderStreamEvent.UsageUpdate(120L, 45L)), usageEv)

        val errEv = UnifiedProviderParser.parseCodexStreamLine(
            """{"type":"turn.failed","error":{"message":"Rate limit exceeded"}}"""
        )
        assertTrue(errEv.any { it is ProviderStreamEvent.Failure && it.message.contains("Rate limit") })
    }

    @Test
    fun parseClaudeStreamLine_extractsSessionThinkingToolsTextResultAndError() {
        val initEv = UnifiedProviderParser.parseClaudeStreamLine(
            """{"type":"system","subtype":"init","session_id":"cl_sess_42"}"""
        )
        assertTrue(initEv.any { it is ProviderStreamEvent.SessionId && it.id == "cl_sess_42" })

        val assistantEv = UnifiedProviderParser.parseClaudeStreamLine(
            """{"type":"assistant","session_id":"cl_sess_42","message":{"content":[{"type":"thinking","thinking":"nonpublic fixture","summary":"Inspecting MainActivity"},{"type":"tool_use","id":"tu_1","name":"Read","input":{"file_path":"MainActivity.kt"}},{"type":"text","text":"Dosyayı inceledim."}]}}"""
        )
        assertTrue(assistantEv.any { it is ProviderStreamEvent.ThinkingDelta && it.text == "Inspecting MainActivity" })
        assertFalse(assistantEv.toString().contains("nonpublic fixture"))
        val tu = assistantEv.filterIsInstance<ProviderStreamEvent.ToolUpdate>().firstOrNull()
        assertEquals("tu_1", tu?.id)
        assertEquals("running", tu?.status)
        assertTrue(tu?.title?.contains("MainActivity.kt") == true)
        assertTrue(assistantEv.any { it is ProviderStreamEvent.TextDelta && it.text == "Dosyayı inceledim." })

        val toolResEv = UnifiedProviderParser.parseClaudeStreamLine(
            """{"type":"user","message":{"content":[{"type":"tool_result","tool_use_id":"tu_1","content":"ok","is_error":false}]}}"""
        )
        val doneTool = toolResEv.filterIsInstance<ProviderStreamEvent.ToolUpdate>().firstOrNull()
        assertEquals("tu_1", doneTool?.id)
        assertEquals("completed", doneTool?.status)

        val resEv = UnifiedProviderParser.parseClaudeStreamLine(
            """{"type":"result","is_error":false,"result":"Final answer","usage":{"input_tokens":300,"output_tokens":80}}"""
        )
        assertTrue(resEv.any { it is ProviderStreamEvent.UsageUpdate && it.inputTokens == 300L && it.outputTokens == 80L })
        assertTrue(resEv.any { it is ProviderStreamEvent.TextDelta && it.text == "Final answer" && it.replace })
    }

    @Test
    fun buildCodexAndClaudeCliArgs_respectModelEffortSandboxPermissionAndResume() {
        val codexFresh = UnifiedProviderParser.buildCodexCliArgs("gpt-6-astra", "ultra", "workspace-write", null)
        assertTrue(codexFresh.contains("--sandbox"))
        assertTrue(codexFresh.contains("workspace-write"))
        assertFalse(codexFresh.contains("danger-full-access"))
        assertTrue(codexFresh.contains("features.use_linux_sandbox_bwrap=false"))
        assertTrue(codexFresh.contains("approval_policy=\"never\""))
        assertTrue(codexFresh.contains("model_reasoning_effort=\"ultra\""))
        assertEquals("-", codexFresh.last())

        val codexResume = UnifiedProviderParser.buildCodexCliArgs("o3", "", "read-only", "thr_99")
        assertEquals("exec", codexResume[0])
        assertEquals("resume", codexResume[1])
        assertEquals("thr_99", codexResume[2])
        assertTrue(codexResume.contains("sandbox_mode=\"read-only\""))
        assertTrue(codexResume.contains("features.use_linux_sandbox_bwrap=false"))
        assertTrue(codexResume.contains("--model"))
        assertTrue(codexResume.contains("o3"))
        assertEquals("-", codexResume.last())

        val claudeFresh = UnifiedProviderParser.buildClaudeCliArgs("claude-sonnet-4-6", "acceptEdits", null)
        assertEquals(
            listOf("-p", "--output-format", "stream-json", "--verbose", "--include-partial-messages", "--model", "claude-sonnet-4-6", "--permission-mode", "acceptEdits"),
            claudeFresh,
        )

        val claudeResume = UnifiedProviderParser.buildClaudeCliArgs("", "default", "cl_99")
        assertEquals(
            listOf("-p", "--output-format", "stream-json", "--verbose", "--include-partial-messages", "--permission-mode", "default", "--resume", "cl_99"),
            claudeResume,
        )
    }

    @Test
    fun isAgyAcpSessionId_rejectsSyntheticProviderIds() {
        assertFalse(IdeViewModel.isAgyAcpSessionId(null))
        assertFalse(IdeViewModel.isAgyAcpSessionId(""))
        assertFalse(IdeViewModel.isAgyAcpSessionId("claude-fd1fd50c"))
        assertFalse(IdeViewModel.isAgyAcpSessionId("codex-a1b2c3d4"))
        assertFalse(IdeViewModel.isAgyAcpSessionId("team-99887766"))
        assertFalse(IdeViewModel.isAgyAcpSessionId("local-1234"))
        assertTrue(IdeViewModel.isAgyAcpSessionId("fcdd38d0-eb67-4604-9476-e9d0d908404e"))
    }

    @Test
    fun liveModelParsers_parsesCodexCacheAppServerOpenAiAndAnthropicModels() {
        val codexCache = """
            {"models":[
              {"slug":"gpt-5.4","display_name":"GPT-5.4","visibility":"list","priority":1,"default_reasoning_level":"medium","supported_reasoning_levels":[{"effort":"low"},{"effort":"medium"},{"effort":"high"},{"effort":"xhigh"}]},
              {"slug":"internal-hidden","visibility":"hide","priority":0},
              {"slug":"gpt-5.4-mini","display_name":"GPT-5.4 Mini","visibility":"list","priority":2,"supported_reasoning_levels":["low","high"]}
            ]}
        """.trimIndent()
        val parsedCache = LiveModelParsers.parseCodexModelsCacheJson(codexCache)
        assertEquals(listOf("gpt-5.4", "gpt-5.4-mini"), parsedCache.map { it.id })
        assertEquals(listOf("low", "medium", "high", "xhigh"), parsedCache.first().reasoningEfforts)

        val appServerLines = """
            {"jsonrpc":"2.0","id":1,"result":{"serverInfo":{"name":"codex"}}}
            {"jsonrpc":"2.0","id":2,"result":{"data":[{"id":"gpt-5.5-codex","displayName":"GPT-5.5 Codex","isDefault":true,"supportedReasoningEfforts":[{"reasoningEffort":"medium"},{"reasoningEffort":"high"}]},{"id":"secret-model","hidden":true}]}}
        """.trimIndent()
        val parsedRpc = LiveModelParsers.parseCodexAppServerModelListResponse(appServerLines)
        assertEquals(1, parsedRpc.size)
        assertEquals("gpt-5.5-codex", parsedRpc.first().id)
        assertEquals(listOf("medium", "high"), parsedRpc.first().reasoningEfforts)

        val openAiApi = """
            {"data":[
              {"id":"whisper-1","created":1700000000},
              {"id":"gpt-5.4","created":1750000000},
              {"id":"gpt-5.4-2026-03-01","created":1750000000},
              {"id":"gpt-5.4-mini","created":1749000000},
              {"id":"o4-mini","created":1745000000}
            ]}
        """.trimIndent()
        val openAiModels = LiveModelParsers.parseOpenAiModelsApiJson(openAiApi)
        assertEquals(listOf("gpt-5.4", "gpt-5.4-mini", "o4-mini"), openAiModels.map { it.id })

        val anthropicApi = """
            {"data":[
              {"id":"claude-opus-4-6","display_name":"Claude Opus 4.6"},
              {"id":"claude-sonnet-4-6","display_name":"Claude Sonnet 4.6"}
            ]}
        """.trimIndent()
        val claudeModels = LiveModelParsers.parseAnthropicModelsApiJson(anthropicApi)
        assertEquals(listOf("claude-opus-4-6", "claude-sonnet-4-6"), claudeModels.map { it.id })
    }

    @Test
    fun terminalAuthExtractors_preserveOsc8UrlsWrappedUrlsAndDeviceCodes() {
        val osc8 = "Opening browser...\n\u001b]8;;https://claude.ai/oauth/authorize?client_id=abc&code_challenge=xyz123\u0007https://claude.ai/oauth/authorize?xyz123\u001b]8;;\u0007\nPaste code >"
        assertEquals(
            "https://claude.ai/oauth/authorize?client_id=abc&code_challenge=xyz123",
            LiveModelParsers.extractAuthUrlFromTerminal(osc8),
        )

        val wrapped = "If the browser didn't open, visit:\nhttps://claude.ai/oauth/authorize?client_id=123&\nstate=abcdef987654\nPaste code here if prompted >"
        assertEquals(
            "https://claude.ai/oauth/authorize?client_id=123&state=abcdef987654",
            LiveModelParsers.extractAuthUrlFromTerminal(wrapped),
        )

        val codexDevice = "Go to https://auth.openai.com/codex/device\nEnter one-time code:\nABCD-12345\n"
        assertEquals("https://auth.openai.com/codex/device", LiveModelParsers.extractAuthUrlFromTerminal(codexDevice))
        assertEquals("ABCD-12345", LiveModelParsers.extractDeviceCodeFromTerminal(codexDevice))
    }

    @Test
    fun inAppBrowserCommandAndPromptBridge_arePresentForAllProviders() {
        val cmds = StudioRuntime.BUILTIN_SLASH_COMMANDS.map { it.command }.toSet()
        assertTrue("/in-app-browser" in cmds)
        assertTrue("/browser" in cmds)
        assertTrue("/preview" in cmds)

        val prompt = UnifiedProviderParser.buildProviderPrompt(
            rawPrompt = "/in-app-browser çalıştırmayı dene",
            workspacePath = "/demo",
            hasCliTools = true,
        )
        assertTrue(prompt.contains("browser-ctl open"))
    }

    @Test
    fun claudeCliAnswer_extractsResultAndUsage() {
        val json = """{"type":"result","is_error":false,"result":"Claude yanıtı","usage":{"input_tokens":50,"output_tokens":25}}"""
        val ans = claudeCliAnswer(json)
        assertEquals("Claude yanıtı", ans.text)
        assertEquals(75L, ans.tokens)
    }

    @Test
    fun activeProviderAndUnifiedCommands_includeAllProviders() {
        assertEquals(ActiveProvider.CODEX, ActiveProvider.fromId("codex"))
        assertEquals(ActiveProvider.CLAUDE, ActiveProvider.fromId("claude"))
        assertEquals(ActiveProvider.AGY, ActiveProvider.fromId("agy"))
        assertEquals(ActiveProvider.TEAM, ActiveProvider.fromId("team"))

        val cmds = StudioRuntime.BUILTIN_SLASH_COMMANDS.map { it.command }.toSet()
        assertTrue("/codex" in cmds)
        assertTrue("/claude" in cmds)
        assertTrue("/agy" in cmds)
        assertTrue("/team" in cmds)
        assertTrue("/cli" in cmds)
        assertTrue("/accounts" in cmds)
    }

    @Test
    fun agentOfficeEngine_syncProviderWorkerTracksCodexClaudeAndTeamDesks() {
        val office = AgentOfficeEngine()
        office.syncProviderWorker(
            id = "team-codex",
            name = "Codex",
            role = "Ekip Ajanı",
            modelName = "gpt-5.4",
            status = AgentDeskStatus.WORKING,
            task = "Birim testleri yaz",
            output = "Başladı",
            workspacePath = "/demo",
            boardNotice = "Codex teste başladı",
        )
        assertTrue(office.hasActiveSubagents.value)
        assertTrue(office.desks.value.any { it.id == "team-codex" && it.modelName == "gpt-5.4" && it.status == AgentDeskStatus.WORKING })
        assertTrue(office.boardMessages.value.any { it.sender == "Codex" && it.text.contains("teste başladı") })

        office.syncProviderWorker(
            id = "team-codex",
            name = "Codex",
            role = "Ekip Ajanı",
            modelName = "gpt-5.4",
            status = AgentDeskStatus.COMPLETED,
            task = "",
            output = "Tamamlandı",
            workspacePath = "/demo",
        )
        assertFalse(office.hasActiveSubagents.value)
    }

    @Test
    fun agentOfficeEngine_asyncInvokeSubagentStaysWorkingUntilTurnFinishedOrError() {
        val office = AgentOfficeEngine()
        val input = kotlinx.serialization.json.buildJsonObject {
            put("Role", kotlinx.serialization.json.JsonPrimitive("Code Reviewer"))
            put("Model", kotlinx.serialization.json.JsonPrimitive("flash"))
            put("Prompt", kotlinx.serialization.json.JsonPrimitive("Review changes"))
        }
        office.onToolActivity(
            workspacePath = "/demo",
            toolName = "invoke_subagent",
            rawInput = input,
            title = "Run invoke_subagent",
            status = "completed",
            detail = """{"conversationId":"sub-123"}""",
            defaultModelLabel = "Gemini 4 Neon",
        )
        val desk = office.desks.value.first { it.name == "Code Reviewer" }
        assertEquals(AgentDeskStatus.WORKING, desk.status)
        assertTrue(office.hasActiveSubagents.value)

        office.onTurnFinished("/demo")
        assertEquals(AgentDeskStatus.COMPLETED, office.desks.value.first { it.name == "Code Reviewer" }.status)
        assertFalse(office.hasActiveSubagents.value)

        office.onToolActivity(
            workspacePath = "/demo",
            toolName = "invoke_subagent",
            rawInput = input,
            title = "Run invoke_subagent",
            status = "failed",
            detail = "Quota exceeded",
            defaultModelLabel = "Gemini 4 Neon",
        )
        assertEquals(AgentDeskStatus.ERROR, office.desks.value.first { it.name == "Code Reviewer" }.status)
    }

    @Test
    fun codexAndClaudeSubagentParsers_emitDedicatedSubagentUpdates() {
        val roArgs = UnifiedProviderParser.buildCodexCliArgs(
            model = "gpt-5.4",
            effort = "high",
            sandbox = "read-only",
            resumeThreadId = null,
            prootSafe = true,
        )
        assertTrue(roArgs.contains("approval_policy=\"never\""))
        assertTrue(roArgs.contains("features.use_linux_sandbox_bwrap=false"))

        val codexCollab = """{"type":"item.completed","item":{"id":"c1","type":"collab_tool_call","tool":"spawn_agent","prompt":"Audit auth flow","receiver_thread_ids":["thr_abc12345"],"agents_states":{"thr_abc12345":{"status":"running","message":"Scanning files"}},"status":"completed"}}"""
        val codexEvents = UnifiedProviderParser.parseCodexStreamLine(codexCollab)
        val codexSub = codexEvents.filterIsInstance<ProviderStreamEvent.SubagentUpdate>().single()
        assertEquals("running", codexSub.status)
        assertEquals("Codex Alt Ajanı", codexSub.role)

        val claudeAgent = """{"type":"assistant","message":{"content":[{"type":"tool_use","id":"tu_sub_1","name":"Agent","input":{"description":"Test Auditor","subagent_type":"Explore","model":"sonnet","prompt":"Check tests"}}]}}"""
        val claudeEvents = UnifiedProviderParser.parseClaudeStreamLine(claudeAgent)
        val claudeSub = claudeEvents.filterIsInstance<ProviderStreamEvent.SubagentUpdate>().single()
        assertEquals("tu_sub_1", claudeSub.toolCallId)
        assertEquals("Test Auditor", claudeSub.name)
        assertEquals("sonnet", claudeSub.modelName)
        assertEquals("running", claudeSub.status)
    }

    @Test
    fun codexAppServerAccountAndRateLimitsParsers_andUnifiedProviderModelGroups() {
        val rawRpc = """
            {"id":1,"result":{"userAgent":"model-studio"}}
            {"id":3,"result":{"account":{"type":"chatgpt","email":"dev@example.com","planType":"plus"}}}
            {"id":4,"result":{"rateLimits":{"limitId":"codex","primary":{"usedPercent":1,"windowDurationMins":300,"resetsAt":1797195604},"secondary":{"usedPercent":44,"windowDurationMins":10080,"resetsAt":1797723385},"planType":"plus"}}}
        """.trimIndent()
        val acct = LiveModelParsers.parseCodexAccountReadResponse(rawRpc)
        assertEquals("dev@example.com", acct?.email)
        assertEquals("ChatGPT Plus", acct?.planType)

        val limits = LiveModelParsers.parseCodexRateLimitsResponse(rawRpc)
        assertEquals(1, limits?.groups?.size)
        val buckets = limits?.groups?.first()?.buckets.orEmpty()
        assertEquals(2, buckets.size)
        assertEquals("5h", buckets[0].window)
        assertEquals(0.99, buckets[0].remainingFraction ?: -1.0, 0.001)
        assertEquals("weekly", buckets[1].window)
        assertEquals(0.56, buckets[1].remainingFraction ?: -1.0, 0.001)

        // Codex & Claude models build identical expandable ProviderModelGroup cards with effort tiers
        val codexGroups = LiveModelParsers.buildProviderModelGroups(
            provider = ActiveProvider.CODEX,
            items = LiveModelParsers.FALLBACK_CODEX_MODELS,
            quotaGroups = limits?.groups.orEmpty(),
        )
        assertTrue(codexGroups.isNotEmpty())
        assertTrue(codexGroups.first().variants.map { it.tierLabel }.containsAll(listOf("Low", "Medium", "High", "XHigh")))
        assertEquals(0.99, codexGroups.first().primaryVariant.model.shortTermFraction ?: -1.0, 0.001)
        assertEquals(0.56, codexGroups.first().primaryVariant.model.weeklyFraction ?: -1.0, 0.001)

        val claudeGroups = LiveModelParsers.buildProviderModelGroups(
            provider = ActiveProvider.CLAUDE,
            items = LiveModelParsers.FALLBACK_CLAUDE_CLI_MODELS,
        )
        assertTrue(claudeGroups.isNotEmpty())
        assertTrue(claudeGroups.first().variants.map { it.tierLabel }.containsAll(listOf("Low", "Medium", "High", "Max")))

        val claudeWithEffort = UnifiedProviderParser.buildClaudeCliArgs("sonnet", "acceptEdits", null, effort = "high")
        assertTrue(claudeWithEffort.contains("--effort"))
        assertTrue(claudeWithEffort.contains("high"))
    }

    @Test
    fun parseReply_sanitizesMalformedJsonEnvelopeAndExtractsCleanAnswer() {
        val malformed = """{"answer":"Temiz yanıt","memory":"kesildi"""
        val parsed = com.modelstudio.mobile.studio.parseReply(malformed, emptyMap(), "Codex")
        assertEquals("Temiz yanıt", parsed.text)
        assertFalse(parsed.text.contains("{\"answer\""))
    }

    @Test
    fun normalizeInAppPreviewUrl_recoversCorruptedAboutBlankAndHandlesSchemes() {
        assertEquals("http://127.0.0.1:3000", com.modelstudio.mobile.ui.workspace.normalizeInAppPreviewUrl(""))
        assertEquals("http://127.0.0.1:3000", com.modelstudio.mobile.ui.workspace.normalizeInAppPreviewUrl("https://about:blank"))
        assertEquals("http://127.0.0.1:3000", com.modelstudio.mobile.ui.workspace.normalizeInAppPreviewUrl("http://about:blank"))
        assertEquals("about:blank", com.modelstudio.mobile.ui.workspace.normalizeInAppPreviewUrl("about:blank"))
        assertEquals("http://127.0.0.1:5173", com.modelstudio.mobile.ui.workspace.normalizeInAppPreviewUrl("5173"))
        assertEquals("http://localhost:8080", com.modelstudio.mobile.ui.workspace.normalizeInAppPreviewUrl("localhost:8080"))
        assertEquals("https://example.com", com.modelstudio.mobile.ui.workspace.normalizeInAppPreviewUrl("example.com"))
        assertEquals("file:///tmp/index.html", com.modelstudio.mobile.ui.workspace.normalizeInAppPreviewUrl("file:///tmp/index.html"))
    }

    @Test
    fun cliIdleTimeout_allowsLongRunningActiveTurnsAndTriggersOnlyOnSilence() {
        val oneMinNs = 60_000_000_000L
        assertEquals(0L, com.modelstudio.mobile.studio.DEFAULT_CLI_IDLE_TIMEOUT_NS)

        // Even 10 minutes or 45 minutes into a turn, recent stdout/stderr activity never times out.
        val t0 = 1_000_000_000L
        val at45Min = t0 + 45L * oneMinNs
        val lastOutputAt40Min = t0 + 40L * oneMinNs
        assertFalse(
            com.modelstudio.mobile.studio.shouldTimeoutCliTurn(
                lastActivityNs = lastOutputAt40Min,
                nowNs = at45Min,
                idleTimeoutNs = com.modelstudio.mobile.studio.DEFAULT_CLI_IDLE_TIMEOUT_NS,
            )
        )

        // Exact boundary (30 min silent) is still allowed; > 30 min continuous silence triggers timeout.
        assertFalse(
            com.modelstudio.mobile.studio.shouldTimeoutCliTurn(
                lastActivityNs = t0,
                nowNs = t0 + 30L * oneMinNs,
                idleTimeoutNs = com.modelstudio.mobile.studio.DEFAULT_CLI_IDLE_TIMEOUT_NS,
            )
        )
        assertTrue(
            com.modelstudio.mobile.studio.shouldTimeoutCliTurn(
                lastActivityNs = t0,
                nowNs = t0 + 30L * oneMinNs + 1L,
                idleTimeoutNs = 30L * oneMinNs,
            )
        )

        // Non-positive idleTimeoutNs disables timeout completely.
        assertFalse(
            com.modelstudio.mobile.studio.shouldTimeoutCliTurn(
                lastActivityNs = t0,
                nowNs = t0 + 180L * oneMinNs,
                idleTimeoutNs = 0L,
            )
        )
    }
}
