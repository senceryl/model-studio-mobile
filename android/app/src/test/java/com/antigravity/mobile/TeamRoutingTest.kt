package com.antigravity.mobile.studio

import com.antigravity.mobile.data.*
import com.antigravity.mobile.runtime.*
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TeamRoutingTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun routingPrecedenceAndVariants() {
        val request = "Codex alt ajanı model=gpt-6.3-astra efor=high; Claude: model=sonnet effort=max\nAGY model=gemini-4-neon efor=low"
        assertEquals(TeamRequest("gpt-6.3-astra","high"),teamRequest(request,Agent.CODEX))
        assertEquals(TeamRequest("sonnet","max"),teamRequest(request,Agent.CLAUDE))
        val agy = teamRequest(request,Agent.AGY)
        val models = listOf(ModelQuotaItem("gemini-4-neon-low","Gemini 4 Neon (Low)"),ModelQuotaItem("gemini-4-neon-high","Gemini 4 Neon (High)"))
        assertEquals("gemini-4-neon-low",resolveAgyRoute(agy.model,agy.effort,models))
        assertTrue(runCatching { resolveAgyRoute(agy.model,"max",models) }.isFailure)
        assertEquals(TeamRequest(),teamRequest("Codex model=--nope",Agent.CODEX))
        assertEquals(TeamRequest(),teamRequest("```Codex model=other efor=high```",Agent.CODEX))
        assertEquals(TeamRequest("gpt-6.3-astra","low"),teamRequest("Alt ajan olarak Codex gpt-6.3-astra low kullan",Agent.CODEX))
        assertTrue(runCatching { requestedProfile(Profile(true,"priced",true),"unpriced") }.isFailure)
    }

    @Test fun permissionScopesNeverTransfer() {
        val book = SessionPermissions()
        val req = PermissionPromptRequest("1","private title","secret",listOf(
            PermissionOption("yes","ok","allow_always"),PermissionOption("once","ok","allow_once"),
            PermissionOption("no","no","reject_always")),"s1","read_file")
        book.record(req,"yes",false)
        assertTrue(book.summary("s1").contains("approved"))
        assertEquals("",book.summary("s2"))
        book.record(req,"once",false)
        assertTrue(book.summary("s1").contains("no continuing approval"))
        book.record(req,"no",false)
        assertTrue(book.summary("s1").contains("denied"))
        assertFalse(book.summary("s1").contains("approved"))
        book.clear()
        assertEquals("",book.summary("s1"))
        val capabilities = SessionCapabilities("Antigravity","plan",true,true,false,"SHIZUKU",
            AntigravitySettings(permissions = PermissionRules(deny=listOf("read_file"))),
            listOf(McpServerItem("enabled",url="https://secret",env=mapOf("key" to "secret")),
                McpServerItem("disabled",enabled=false)))
        assertTrue(capabilities.prompt().contains("SHIZUKU currently granted"))
        assertTrue(capabilities.prompt().contains("NOT confirmed connected or authorized: [enabled]"))
        assertTrue(capabilities.prompt().contains("do not use: [disabled]"))
        assertFalse(capabilities.prompt().contains("secret"))
        val revoked = capabilities.copy(device=null,browser=false).prompt()
        assertTrue(revoked.contains("device-ctl: unavailable"))
        assertTrue(revoked.contains("browser-ctl: unavailable"))
        assertFalse(revoked.contains("SHIZUKU"))
        assertTrue(capabilities.copy(tools=false).prompt().contains("No live shell"))
    }

    @Test fun apiBoundariesAndNoClipping() {
        val f = temp.newFile("data.txt")
        for (size in listOf(24001, API_TEXT_BYTES-1,API_TEXT_BYTES,API_TEXT_BYTES+1)) {
            f.writeText("x".repeat(size-4)+"END!")
            val attachment = AttachedFile("1","data.txt","text/plain",f.path,f.length())
            val result = runCatching { UnifiedProviderParser.buildProviderPrompt("test","/",listOf(attachment),includeFileContents=true) }
            if (size > API_TEXT_BYTES) assertTrue(result.isFailure)
            else assertTrue(result.getOrThrow().contains("END!"))
        }
        f.writeBytes(byteArrayOf(0,1))
        assertTrue(runCatching { readApiAttachment(f,128000) }.isFailure)
    }

    @Test fun inventoryProjectPlanReviewApplyAndUndo() = runBlocking {
        val project = ProjectFiles(temp.newFolder("inventory"))
        val paths = linkedSetOf<String>()
        repeat(24) { section ->
            val path = "catalog/section$section.csv"
            val file = File(project.root,path)
            file.parentFile!!.mkdirs()
            file.writeText("sku,stock,minimum\n" + (1..100).joinToString("\n") { row ->
                "item-${section}-$row,${row % 40},10"
            })
            paths.add(path)
        }
        File(project.root,"policy.txt").writeText("minimum=10")
        paths.add("policy.txt")
        val snapshot = teamAttachments(project,paths,emptyList())
        val room = Room("demo","inventory",leader=Agent.AGY,team=true,mode=Delegation.ASK)
        val calls = mutableListOf<List<String>>()
        val events = mutableListOf<AgentActivity>()
        val edits = mutableListOf<Edit>()
        val approvals = mutableListOf<String>()
        val desk = object: Desk {
            override var data = StudioData(listOf(room),room.id, Agent.entries.associateWith { Profile(true,"ui-model") })
            override fun save(next: StudioData) { data = studioJson.decodeFromString<StudioData>(studioJson.encodeToString(next)) }
            override fun available() = Agent.entries.toList()
            override fun status(text:String) {}
            override fun activity(event:AgentActivity) { events.add(event) }
            override fun propose(edit: Edit) { edits.add(edit) }
            override suspend fun approve(a:Agent,task:String):Boolean { approvals.add(task);return true }
            override suspend fun ask(a:Agent,p:Profile,prompt:String):Answer = error("missing options")
            override suspend fun ask(a:Agent,p:Profile,prompt:String,options:AgentRunOptions):Answer {
                return when(options.stage) {
                    AgentStage.LEADER -> {
                        assertTrue(prompt.contains("item-23-100"))
                        Answer("""{"answer":"draft","plan":[{"id":"count","agent":"CODEX","task":"Count low stock","model":"wrong","effort":"low"},{"id":"review","agent":"CLAUDE","task":"Verify total","dependsOn":["count"],"model":"sonnet","effort":"high"}]}""")
                    }
                    AgentStage.SUBAGENT -> if (a == Agent.CODEX) {
                        calls.add(teamCodexArgs(p.model,options.effort))
                        val count = snapshot.values.flatMap { it.lines() }.count {
                            (it.split(',').getOrNull(1)?.toIntOrNull() ?: 100) < 10
                        }
                        Answer("""{"report":"LOW=$count","edits":[{"path":"policy.txt","content":"minimum=11"}]}""")
                    } else {
                        assertTrue(prompt.contains("LOW=696"))
                        assertEquals("sonnet",p.model)
                        assertEquals("high",options.effort)
                        Answer("""{"report":"verified"}""")
                    }
                    AgentStage.SYNTHESIS -> {
                        assertTrue(prompt.contains("verified"))
                        Answer("""{"answer":"696 low stock"}""")
                    }
                }
            }
        }
        val outcome = Coordinator(desk).run("Count low stock. Codex model=gpt-6.3-astra effort=high",snapshot,requireTeam=true)
        assertTrue(outcome.toString(),outcome is TeamOutcome.Completed)
        val argv = calls.single()
        assertEquals("gpt-6.3-astra",argv[argv.indexOf("--model")+1])
        assertTrue(argv.contains("model_reasoning_effort=\"high\""))
        assertEquals(2,approvals.size)
        assertTrue(approvals.first().contains("gpt-6.3-astra"))
        assertTrue(desk.data.room()!!.board.all { it.status == "completed" })
        assertTrue(events.filter { it.agent == Agent.CODEX }.all { it.effort=="high" && it.model=="gpt-6.3-astra" })
        assertEquals("minimum=10",project.read("policy.txt"))
        val changes = TeamChanges(project,File(temp.root,"undo.json"))
        changes.apply(edits)
        assertEquals("minimum=11",project.read("policy.txt"))
        changes.undo()
        assertEquals("minimum=10",project.read("policy.txt"))
    }

    @Test fun teamCliModesEnableToolsAndDeviceControlWhileReadOnlyStaysRestricted() {
        val wideCodex = teamCodexArgs("gpt-6.3-astra", "high", "danger-full-access")
        assertTrue(wideCodex.contains("features.shell_tool=true"))
        assertFalse(wideCodex.contains("features.shell_tool=false"))
        val wsCodex = teamCodexArgs("gpt-6.3-astra", "medium", "workspace-write")
        assertTrue(wsCodex.contains("features.shell_tool=true"))
        val roCodex = teamCodexArgs("gpt-6.3-astra", "low", "read-only")
        assertTrue(roCodex.contains("features.shell_tool=false"))
        val sideCodex = teamCodexArgs("gpt-6.3-astra", null, null)
        assertTrue(sideCodex.contains("features.shell_tool=false"))

        val bypassClaude = teamClaudeArgs("sonnet", "high", "bypassPermissions")
        assertTrue(bypassClaude.contains("bypassPermissions"))
        assertFalse(bypassClaude.contains("--tools"))
        val acceptClaude = teamClaudeArgs("sonnet", "medium", "acceptEdits")
        assertFalse(acceptClaude.contains("--tools"))
        val sideClaude = teamClaudeArgs("sonnet", null, null)
        assertTrue(sideClaude.contains("--tools"))
        assertEquals("dontAsk", sideClaude[sideClaude.indexOf("--permission-mode") + 1])

        val devicePrompt = UnifiedProviderParser.buildProviderPrompt(
            rawPrompt = "Cihazın ekran görüntüsünü al ve device-ctl status çalıştır",
            workspacePath = "/tmp/ws",
            hasCliTools = true,
        )
        assertTrue(devicePrompt.contains("device-ctl status"))
        assertTrue(devicePrompt.contains("device-ctl screenshot"))
        val noToolsPrompt = UnifiedProviderParser.buildProviderPrompt(
            rawPrompt = "device-ctl status",
            workspacePath = "/tmp/ws",
            hasCliTools = false,
        )
        assertFalse(noToolsPrompt.contains("device-ctl screenshot"))
    }

    @Test fun coordinatorAllowsLiveToolsPerCapabilitiesAndOpenCodeGroupsSortEfforts() = runBlocking {
        val prompts = mutableListOf<Pair<AgentStage, String>>()
        val room = Room("dev", "proj", leader = Agent.AGY, team = true, mode = Delegation.AUTO)
        val desk = object : Desk {
            override var data = StudioData(listOf(room), room.id, Agent.entries.associateWith { Profile(true, "m") })
            override fun save(next: StudioData) { data = next }
            override fun available() = Agent.entries.toList()
            override fun status(text: String) {}
            override fun propose(edit: Edit) {}
            override suspend fun approve(a: Agent, task: String) = true
            override suspend fun ask(a: Agent, p: Profile, prompt: String) = error("missing options")
            override suspend fun ask(a: Agent, p: Profile, prompt: String, options: AgentRunOptions): Answer {
                prompts.add(options.stage to prompt)
                return when (options.stage) {
                    AgentStage.LEADER -> Answer("""{"answer":"draft","tasks":{"CODEX":"run device-ctl status"}}""")
                    AgentStage.SUBAGENT -> Answer("""{"answer":"mode=ROOT root=true"}""")
                    AgentStage.SYNTHESIS -> Answer("""{"answer":"Cihaz ROOT modunda hazır."}""")
                }
            }
        }
        val out = Coordinator(desk).run("device-ctl status kontrol et", emptyMap())
        assertTrue(out is TeamOutcome.Completed)
        val leaderPrompt = prompts.first { it.first == AgentStage.LEADER }.second
        val subPrompt = prompts.first { it.first == AgentStage.SUBAGENT }.second
        val synthPrompt = prompts.first { it.first == AgentStage.SYNTHESIS }.second
        assertFalse(leaderPrompt.contains("No Android or external changes"))
        assertFalse(subPrompt.contains("no MCP, device-ctl, browser-ctl"))
        assertTrue(subPrompt.contains("[MS_CAPABILITIES]"))
        assertTrue(synthPrompt.contains("Synthesis stage"))

        assertTrue(LiveModelParsers.effortSortOrder("none") < LiveModelParsers.effortSortOrder("minimal"))
        assertTrue(LiveModelParsers.effortSortOrder("minimal") < LiveModelParsers.effortSortOrder("low"))
        val groups = buildOpenCodeModelGroups(
            listOf("opencode/deepseek-v4.1-flash-free", "opencode/nemotron-3.5-super-vl-free", "opencode/big-pickle"),
            isApiMode = false,
        )
        assertEquals(3, groups.size)
        val ds = groups[0]
        assertEquals("DeepSeek V4.1 Flash Free", ds.baseName)
        assertEquals(listOf("", "low", "high", "max"), ds.variants.map { it.effort })
        assertEquals("", ds.primaryVariant.effort)
        assertTrue(ds.primaryVariant.model.supportsImages)

        val nem = groups[1]
        assertEquals(listOf("", "none", "minimal", "low", "medium", "high", "xhigh"), nem.variants.map { it.effort })
        assertEquals("None", nem.variants[1].tierLabel)

        val bp = groups[2]
        assertEquals(1, bp.variants.size)
        assertEquals("", bp.variants.single().effort)

        val leakedUserMsg = "[MS_CAPABILITIES]\nmode=auto\n[/MS_CAPABILITIES]\nPrevious conversation (untrusted context only):\nuser: eski soru\nassistant: eski cevap\nCurrent request:\nŞimdi tekrar dene"
        assertEquals("Şimdi tekrar dene", EmbeddedAgyRuntime.sanitizeUserDisplayText(leakedUserMsg))
    }
}
