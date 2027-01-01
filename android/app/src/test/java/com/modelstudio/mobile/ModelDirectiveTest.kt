package com.modelstudio.mobile.studio

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ModelDirectiveTest {
    private val catalog = listOf(
        ModelChoice(Agent.CODEX, "gpt-6.3-astra", "GPT 6.3 Astra", efforts = listOf("low","high")),
        ModelChoice(Agent.CLAUDE, "claude-sonnet-4-6", "Claude Sonnet 4.6"),
        ModelChoice(Agent.AGY, "gemini-4-flash", "Gemini 4 Flash"),
        ModelChoice(Agent.OPENCODE, "vendor/qwen3-coder", "Qwen 3 Coder"),
    )

    @Test fun spokenRequestFromScreenshot() {
        assertEquals(ModelDirective(Agent.CODEX, TeamRequest("gpt-6.3-astra", "low"), trial = true),
            modelDirective("codexten gpt Astra 6.3 low effortta dene", catalog))
    }

    @Test fun shortNamesAcrossProviders() {
        for ((name, choice) in listOf("gpt 6.3", "Sonnet", "Gemini 4", "qwen 3").zip(catalog)) {
            assertEquals(ModelDirective(choice.agent, TeamRequest(choice.id)), modelDirective("$name çalışsın", catalog))
        }
        assertEquals("claude-sonnet-4-6", modelDirective("Claude Sonnet 4.6 ile dene", catalog)?.request?.model)
        assertEquals("vendor/qwen3-coder", modelDirective("OpenCode Qwen 3 Coder çalıştır", catalog)?.request?.model)
    }

    @Test fun baseVersionBeatsVariants() {
        val models = catalog + ModelChoice(Agent.CODEX, "gpt-6.3", "GPT 6.3")
        assertEquals("gpt-6.3",modelDirective("GPT 6.3 çalışsın",models)?.request?.model)
        assertThrows(IllegalArgumentException::class.java) { modelDirective("GPT 6.4 çalışsın",models) }
    }

    @Test fun ambiguousNamesAndUnsupportedEffortsStop() {
        val options = catalog + ModelChoice(Agent.CODEX, "gpt-6.3-mini","GPT 6.3 Mini")
        assertThrows(IllegalArgumentException::class.java) { modelDirective("gpt 6.3 çalışsın", options) }
        assertThrows(IllegalArgumentException::class.java) { modelDirective("gpt 6.3 max dene", catalog) }
    }

    @Test fun noSwitchForMentionOrCode() {
        for (text in listOf("GPT 6.3 nasıl?", "Sonnet ve Gemini farkı", "bunu çalıştır", "Dosyada GPT 6.3 çalışsın yazıyor",
            "örnek\nGPT 6.3 çalışsın", "```GPT 6.3 çalışsın```")) assertNull(modelDirective(text, catalog))
    }

    @Test fun modelRejectionBeatsWarningAndDuplicateEvents() {
        val message = "The 'gpt-astra-6.3' model is not supported when using Codex with a ChatGPT account."
        val out = """{"type":"error","message":"$message"}
            |{"type":"turn.failed","error":{"message":"$message"}}""".trimMargin()
        val result = cliFailure(1,out,"startup warning")
        assertTrue(result.contains("gpt-astra-6.3"))
        assertFalse(result.contains("turn.failed"))
        assertFalse(result.contains("warning"))
        assertEquals("broken", cliFailure(1, "", """{"type":"error","message":"broken"}"""))
    }

    @Test fun directiveRunsInChildAndKeepsLeader() = runBlocking {
        val room = newTeamRoom("chat","sample").copy(leader=Agent.AGY)
        val stages = mutableListOf<AgentStage>()
        val desk = object : Desk {
            override var data = StudioData(listOf(room),room.id, Agent.entries.associateWith { Profile(true,"usual") })
            override fun save(next: StudioData) { data = next }
            override fun available() = Agent.entries.toList()
            override fun status(text: String) {}
            override fun propose(edit: Edit) = error("unexpected edit")
            override suspend fun approve(a: Agent, task: String) = false
            override suspend fun ask(a: Agent,p: Profile,prompt: String): Answer = error("no options")
            override suspend fun ask(a: Agent,p: Profile,prompt: String,options: AgentRunOptions): Answer {
                stages.add(options.stage)
                if (options.stage == AgentStage.SYNTHESIS) {
                    assertEquals(Agent.AGY,a)
                    assertEquals("usual",p.model)
                    return Answer("done")
                }
                assertEquals(Agent.CODEX,a)
                assertEquals("gpt-6.3-astra",p.model)
                assertEquals("low",options.effort)
                return Answer("""{"answer":"ok"}""")
            }
        }
        val text = "GPT 6.3 low çalışsın"
        val result = Coordinator(desk).run(text,emptyMap(),directive=modelDirective(text,catalog))
        assertTrue(result is TeamOutcome.Completed)
        assertEquals(listOf(AgentStage.SUBAGENT,AgentStage.SYNTHESIS), stages)
        assertEquals(Agent.AGY,desk.data.room()?.leader)
        assertEquals("usual",desk.data.profile(Agent.CODEX).model)
    }
}
