package com.antigravity.mobile.studio

import com.antigravity.mobile.data.ActiveProvider
import com.antigravity.mobile.runtime.workModeId
import com.antigravity.mobile.ui.chat.releaseHeadings
import kotlinx.serialization.json.*
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Test

class OpenCodeProviderTest {
    @Test fun explicitVariantReachesRealCliArguments() {
        assertEquals(ActiveProvider.OPENCODE,ActiveProvider.fromId("opencode"))
        assertEquals("auto",workModeId(ActiveProvider.OPENCODE,"auto"))
        val route = teamRequest("OpenCode model=opencode/deepseek-v4.1-flash-free effort=high; Codex effort=low",Agent.OPENCODE)
        val args = openCodeArgs(route.model,"auto",route.effort)
        assertEquals("high",args[args.indexOf("--variant")+1])
        assertEquals(OPEN_CODE_DEFAULT,args[args.indexOf("--model")+1])
        for (bad in listOf("medium","xhigh","bogus")) {
            val unsupported = teamRequest("OpenCode effort=$bad",Agent.OPENCODE)
            assertTrue(runCatching { openCodeArgs(OPEN_CODE_DEFAULT,"auto",unsupported.effort) }.isFailure)
        }
        assertTrue(runCatching { openCodeArgs("external/unknown","auto","high") }.isFailure)
    }

    @Test fun apiRouteHistoryMediaAndUsage() {
        val request = Request.Builder()
        val model = "opencode/deepseek-v4.1-flash"
        val body = openCodeRequest(request,"fixture",model,"max","test","next",listOf(TeamImage("image/png","AA==")),
            listOf("assistant" to "earlier"))
        assertEquals("https://opencode.ai/inference/openai/v1/chat/completions",request.build().url.toString())
        assertEquals("Bearer fixture",request.build().header("Authorization"))
        assertEquals("deepseek-v4.1-flash",body.str("model"))
        assertEquals("max",body.str("reasoning_effort"))
        assertEquals("earlier",body.getValue("messages").jsonArray[1].jsonObject.str("content"))
        assertTrue("data:image/png;base64,AA==" in body.toString())
        val result = Json.parseToJsonElement("""{"choices":[{"message":{"reasoning_content":"hidden","content":"done"}}],"usage":{"prompt_tokens":11,"completion_tokens":17}}""").jsonObject
        assertEquals("done",openCodeResponse(result).text)
        assertEquals(28L,apiAnswer(Agent.OPENCODE,Profile(model=model,api=true),result).tokens)
        for ((id,e) in listOf(OPEN_CODE_DEFAULT to "low",model to "medium","wrong/provider" to "")) {
            assertTrue(runCatching { openCodeRequest(Request.Builder(),"fixture",id,e,"","hi",emptyList()) }.isFailure)
        }
    }

    @Test fun streamDoesNotInventWorkers() {
        val text = openCodeEvents("""{"type":"text","sessionID":"ses_1","part":{"text":"reply"}}""")
        assertTrue(text.last() is ProviderStreamEvent.TextDelta)
        assertTrue(openCodeEvents("""{"type":"reasoning","part":{"text":"hidden"}}""").isEmpty())
        assertTrue(openCodeEvents("""{"type":"tool_use","part":{"callID":"1","tool":"read"}}""").single() is ProviderStreamEvent.ToolUpdate)
        assertTrue(openCodeEvents("""{"type":"tool_use","part":{"callID":"2","tool":"task"}}""").single() is ProviderStreamEvent.SubagentUpdate)
        assertEquals(ProviderStreamEvent.Failure("offline"),openCodeEvents("""{"type":"error","error":{"data":{"message":"offline"}}}""").single())
    }

    @Test fun futureVersionsAreListedOnceAndNewestFirst() {
        val headers = releaseHeadings("6.9.0",48,mapOf(48 to "6.9.0",47 to "6.8.0",45 to "6.7.0"))
            .filter { it.startsWith("###") }
        assertEquals(listOf("### v6.9.0 (48)","### v6.8.0 (47)","### v6.7.1 (46)"),headers)
    }

    @Test fun teamFailureAllowsNewQuestionAndRetryWithDifferentLead() = kotlinx.coroutines.runBlocking {
        val initial = newTeamRoom("trial","stock").copy(leader=Agent.AGY)
        var retry = false
        val called = mutableListOf<Agent>()
        val desk = object : Desk {
            override var data = StudioData(listOf(initial),initial.id,Agent.entries.associateWith { Profile(true,"ui-choice") })
            override fun save(next: StudioData) { data = next }
            override fun available() = listOf(Agent.CODEX,Agent.OPENCODE,Agent.AGY)
            override fun status(text: String) {}
            override fun propose(edit: Edit) {}
            override suspend fun approve(a: Agent,task: String) = true
            override suspend fun ask(a: Agent,p: Profile,prompt:String):Answer = error("Missing options")
            override suspend fun ask(a: Agent,p: Profile,prompt:String,options:AgentRunOptions):Answer {
                return when (options.stage) {
                    AgentStage.LEADER -> if (a == Agent.AGY) {
                        Answer("""{"answer":"draft","plan":[{"id":"sum","agent":"CODEX","task":"total"},{"id":"check","agent":"OPENCODE","model":"ignored","effort":"low","task":"verify","dependsOn":["sum"]}]}""")
                    } else {
                        assertEquals(Agent.OPENCODE,a)
                        assertTrue("total=1830" in prompt)
                        Answer("""{"answer":"new answer"}""")
                    }
                    AgentStage.SUBAGENT -> {
                        called.add(a)
                        if (a == Agent.CODEX) Answer("""{"answer":"total=1830"}""") else {
                            assertEquals(Agent.OPENCODE,a)
                            val args = openCodeArgs(p.model,"auto",options.effort)
                            assertEquals(OPEN_CODE_DEFAULT,args[args.indexOf("--model")+1])
                            assertEquals("high",args[args.indexOf("--variant")+1])
                            if (!retry) error("offline")
                            Answer("""{"answer":"verified=1830"}""")
                        }
                    }
                    AgentStage.SYNTHESIS -> {
                        assertEquals(Agent.CODEX,a)
                        assertTrue("verified=1830" in prompt)
                        Answer("""{"answer":"finished"}""")
                    }
                }
            }
        }
        val result = Coordinator(desk).run("Check stock. OpenCode model=$OPEN_CODE_DEFAULT effort=high",emptyMap(),requireTeam=true)
        assertTrue((result as TeamOutcome.Paused).reason.contains("offline"))
        desk.save(desk.data.update(desk.data.room()!!.preserveInterruptedRun().copy(leader=Agent.OPENCODE)))
        assertTrue(Coordinator(desk).run("continue",emptyMap()) is TeamOutcome.Completed)
        val after = desk.data.room()!!
        assertTrue(after.messages.any { "new answer" in it.text })
        assertTrue(after.pending.isEmpty())
        retry = true
        desk.save(desk.data.update(after.copy(leader=Agent.CODEX).restoreInterruptedRun()))
        assertTrue(Coordinator(desk).run("",emptyMap(),resume=true) is TeamOutcome.Completed)
        assertEquals(listOf(Agent.CODEX,Agent.OPENCODE,Agent.OPENCODE),called)
        assertTrue(desk.data.room()!!.messages.any { "new answer" in it.text })
    }
}
