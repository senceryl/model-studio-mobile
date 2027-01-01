package com.modelstudio.mobile.studio

import com.modelstudio.mobile.data.ActiveProvider
import com.modelstudio.mobile.viewmodel.IdeUiState
import com.modelstudio.mobile.viewmodel.contextReading
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test

class TeamConversationTest {
    @Test fun switchIsExplicit() {
        assertEquals(Agent.CODEX, leaderCommand("Ana ajan codexe geçsin"))
        assertEquals(Agent.CLAUDE, leaderCommand("Claude ile devam et"))
        assertEquals(Agent.OPENCODE, leaderCommand("OpenCode'u ana ajan yap"))
        assertEquals(Agent.AGY, leaderCommand("Ana ajan Antigravity'ye geçsin"))
        assertNull(leaderCommand("Ana ajan Codex'e geçsin mi?"))
        assertNull(leaderCommand("Sen Codex misin"))
        assertEquals(Agent.CODEX, explicitHelper("codexi alt ajan olarak çalıştır o zaman selam versin bana"))
        assertNull(explicitHelper("Codex'i alt ajan olarak çalıştırma"))
    }

    @Test fun oldRoomAndUsageSurviveRoundTrip() {
        val room = studioJson.decodeFromString<Room>("""{"id":"old","project":"demo","messages":[{"author":"Sen","text":"merhaba"},{"author":"Codex · 13100 token","text":"selam"},{"author":"Özet","text":"geçmiş"}]}""")
        val history = room.transcript()
        assertEquals(listOf("user","assistant","system"),history.map { it.role })
        assertEquals("merhaba",room.chatTitle)
        assertEquals(13100L,history.sumOf { it.totalTokens })
        assertEquals("selam",history[1].text)
        assertEquals(history, studioJson.decodeFromString<Room>(studioJson.encodeToString(room)).transcript())
        assertNotEquals(room.sessionKey,room.copy(id="new").sessionKey)
    }

    @Test fun contextAndSpendAreIndependent() {
        val room = Room("old","demo",messages=listOf(Entry("Sen","selam"),Entry("Claude","merhaba")))
        val data = StudioData(listOf(room),room.id)
        val ui = IdeUiState(activeProvider=ActiveProvider.TEAM,sessionTotalTokens=90000,contextUsedTokens=82000)
        val reading = ui.contextReading(data)
        assertTrue(reading.estimated && reading.count in 1L..100L)
        assertEquals(512000L,reading.limit)
        val exact = ui.copy(activeProvider=ActiveProvider.AGY).contextReading(data)
        assertFalse(exact.estimated)
        assertEquals(82000L,exact.count)
    }

    private class Fake(val initial: Room, val catalog: List<ModelChoice> = emptyList()) : Desk {
        override var data = StudioData(listOf(initial),initial.id, Agent.entries.associateWith { Profile(true,"usual") })
        val calls = mutableListOf<Pair<Agent,AgentRunOptions>>()
        override fun resolveChild(agent: Agent, request: TeamRequest) =
            if (catalog.isEmpty()) request else resolveChildModel(agent, request, catalog)
        override fun save(next: StudioData) { data = next }
        override fun available() = Agent.entries.toList()
        override fun status(text: String) {}
        override fun propose(edit: Edit) = error("unexpected")
        override suspend fun approve(a: Agent, task: String) = false
        override suspend fun ask(a: Agent,p: Profile,prompt: String): Answer = error("missing options")
        override suspend fun ask(a: Agent,p: Profile,prompt: String,options: AgentRunOptions): Answer {
            calls.add(a to options)
            return Answer("""{"answer":"ok"}""",tokens=23)
        }
    }
    private val room = newTeamRoom("chat","demo").copy(leader=Agent.AGY)
    private val text = "gpt 6.3 low dene tekrar"
    private val directive = modelDirective(text,listOf(ModelChoice(Agent.CODEX,"gpt-6.3","GPT 6.3")))
    @Test fun trialDelegatesAndKeepsLeader() = runBlocking {
        val desk = Fake(room)
        val answer = Coordinator(desk).run(text,emptyMap(),directive=directive)
        assertTrue(answer is TeamOutcome.Completed)
        assertEquals(listOf(Agent.CODEX,Agent.AGY),desk.calls.map { it.first })
        val options = desk.calls.first().second
        assertEquals(AgentStage.SUBAGENT,options.stage)
        assertEquals("gpt-6.3",options.model)
        assertEquals("low",options.effort)
        assertEquals(text,desk.data.room()!!.transcript().first().text)
        assertEquals(46L,desk.data.room()!!.transcript().last().totalTokens)
        assertEquals(Agent.AGY,desk.data.room()?.leader)
    }
    @Test fun sameProviderChildHasItsOwnInvocation() = runBlocking {
        val desk = Fake(room.copy(leader=Agent.CODEX))
        Coordinator(desk).run(text,emptyMap(),directive=directive)
        assertEquals(listOf(AgentStage.SUBAGENT,AgentStage.SYNTHESIS), desk.calls.map { it.second.stage })
        assertEquals("gpt-6.3",desk.calls.first().second.model)
        assertEquals("low",desk.calls.first().second.effort)
        assertEquals("",desk.calls.last().second.model)
        assertEquals("",desk.calls.last().second.effort)
    }
    @Test fun approvalAndPermissionsStillApply() = runBlocking {
        for (mode in listOf(Delegation.ASK,Delegation.CONTROLLED)) {
            val desk = Fake(room.copy(mode=mode))
            Coordinator(desk).run(text,emptyMap(),directive=directive)
            assertTrue(desk.calls.isEmpty())
        }
    }

    private val models = listOf(
        ModelChoice(Agent.CODEX,"gpt-6.3-astra","GPT 6.3 Astra",efforts=listOf("low","high")),
        ModelChoice(Agent.CLAUDE,"claude-sonnet-4-6","Claude Sonnet 4.6"),
        ModelChoice(Agent.OPENCODE,"vendor/qwen-3","Qwen 3"),
        ModelChoice(Agent.AGY,"gemini-neon-high","Gemini Neon (High)")
    )

    @Test fun screenshotAndShortNames() {
        assertEquals("gpt-6.3-astra",modelDirective("Selam alt ajan Astra 6.3 çalışsın",models)?.request?.model)
        assertEquals(TeamRequest("gpt-6.3-astra","low"),modelDirective("Astra 6.3 (Low) alt ajan olarak çalıştır",models)?.request)
        assertEquals("claude-sonnet-4-6",modelDirective("alt ajan Sonnet 4.6 çalışsın",models)?.request?.model)
        assertEquals("vendor/qwen-3",modelDirective("alt ajan Qwen 3 çalışsın",models)?.request?.model)
        assertEquals("gemini-neon-high",modelDirective("alt ajan Gemini Neon çalışsın",models)?.request?.model)
        assertEquals(Agent.CODEX,explicitHelper("Selam alt ajan Codex çalışsın"))
        assertThrows(IllegalArgumentException::class.java) { modelDirective("alt ajan Astra 3.6 çalışsın",models) }
        assertThrows(IllegalArgumentException::class.java) { resolveChildModel(Agent.CLAUDE,TeamRequest("Astra 6.3"),models) }
    }

    @Test fun repairedPausedTaskUsesCatalogIdBeforeLaunch() = runBlocking {
        val old = TeamTask("a",Agent.CODEX,"selam",status="failed",model="Astra 6.3 (Low)")
        val desk = Fake(room.copy(board=listOf(old),pending="selam"),models)
        val result = Coordinator(desk).run("resume",emptyMap(),resume=true)
        assertTrue(result is TeamOutcome.Completed)
        val child = desk.calls.first().second
        assertEquals(AgentStage.SUBAGENT,child.stage)
        assertEquals("gpt-6.3-astra",child.model)
        assertEquals("low",child.effort)
        assertEquals("gpt-6.3-astra",desk.data.room()!!.board.single().model)
        assertEquals("gpt-6.3-astra",requestedProfile(Profile(),child.model).model)
    }

    @Test fun parentIsIndependentOfTeamLeaderAndCanUseItsOwnModel() = runBlocking {
        for (agent in Agent.entries) {
            val desk = Fake(room,models)
            val result = Coordinator(desk).run("kendi modelinden alt ajan çalıştır",emptyMap(),parent=agent)
            assertTrue(result is TeamOutcome.Completed)
            assertEquals(listOf(agent,agent),desk.calls.map { it.first })
            assertEquals(listOf(AgentStage.SUBAGENT, AgentStage.SYNTHESIS),desk.calls.map { it.second.stage })
            assertEquals(Agent.AGY,desk.data.room()?.leader)
        }
    }

    @Test fun unsupportedChildNeverSubstitutesParent() = runBlocking {
        val desk = Fake(room.copy(team=false),models)
        val raw = "Selam alt ajan Astra 6.3 çalışsın"
        val result = Coordinator(desk).run(raw,emptyMap(),directive=modelDirective(raw,models))
        assertTrue(result is TeamOutcome.Paused)
        assertTrue(desk.calls.isEmpty())
    }

    @Test fun freeFormDelegationUsesStructuredResponseAcrossProviders() = runBlocking {
        val allowed = listOf(Agent.CODEX,Agent.AGY)
        val bridge = DelegationBridge(room.id,Agent.AGY,allowed,models,"turn1")
        assertTrue(bridge.prompt().contains("gpt-6.3-astra"))
        assertFalse(bridge.prompt().contains("claude-sonnet"))
        val response = """{"studio_delegate":"turn1","plan":[
            {"id":"x","agent":"CODEX","task":"check","model":"Astra 6.3","effort":"low"},
            {"id":"y","agent":"AGY","task":"verify","dependsOn":["x"]}]}"""
        val desk = Fake(room,models)
        val wording = "Bir de öteki arkadaş baksın, ardından senin bir kopyan doğrulasın"
        val result = Coordinator(desk).run(wording,emptyMap(),parent=Agent.AGY,planned=bridge.read(response))
        assertTrue(result is TeamOutcome.Completed)
        assertEquals(listOf(Agent.CODEX,Agent.AGY,Agent.AGY),desk.calls.map { it.first })
        assertEquals("gpt-6.3-astra",desk.calls.first().second.model)
        assertEquals(AgentStage.SYNTHESIS,desk.calls.last().second.stage)
        assertEquals(wording,desk.data.room()!!.messages.first().text)
    }

    @Test fun replayAndExamplesCannotLaunchJobs() {
        val bridge = DelegationBridge(room.id,Agent.AGY,listOf(Agent.AGY),models,"new")
        val previous = """{"studio_delegate":"old","plan":[{"id":"a","agent":"AGY","task":"check"}]}"""
        assertTrue(bridge.read(previous).isEmpty())
        assertTrue(bridge.read("Example: " + previous.replace("old","new")).isEmpty())
        assertTrue(bridge.read("Selam").isEmpty())
        assertThrows(IllegalArgumentException::class.java) {
            bridge.read(previous.replace("old","new").replace("AGY","CODEX"))
        }
    }

    @Test fun savedBoardSkipsCompletedJobsAfterInterruption() = runBlocking {
        val completed = TeamTask("a",Agent.CLAUDE,"done",status="completed",report="verified")
        val failed = TeamTask("b",Agent.CODEX,"todo",dependsOn=listOf("a"),status="running")
        val pending = room.copy(board=listOf(completed,failed),pending="work",pendingKey="attempt")
        val restored = pending.preserveInterruptedRun().restoreInterruptedRun()
        assertEquals("attempt",restored.pendingKey)
        val desk = Fake(restored)
        assertTrue(Coordinator(desk).run("devam et", emptyMap(),resume=true) is TeamOutcome.Completed)
        assertEquals(listOf(Agent.CODEX,Agent.AGY),desk.calls.map { it.first })
        assertEquals("",desk.data.room()!!.pendingKey)
    }
}
