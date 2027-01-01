package com.modelstudio.mobile.studio

import org.junit.Assert.*
import org.junit.Test
import java.io.StringReader

class CliTurnStreamTest {
    @Test fun codexUsesOnlyPublicSummariesAndCommentaryForProgress() {
        val stream = CliTurnStream(Agent.CODEX)
        val reason = """{"type":"item.completed","item":{"id":"r","type":"reasoning","summary":[{"type":"summary_text","text":"Building a plan"}],"text":"fallback","encrypted_content":"hidden"}}"""
        val commentary = """{"type":"item.completed","item":{"id":"p","type":"agent_message","phase":"commentary","text":"Looking at tests"}}"""
        val progress = stream.accept(reason) + stream.accept(commentary)
        assertEquals(listOf("Building a plan","Looking at tests"),
            progress.filterIsInstance<ProviderStreamEvent.ThinkingDelta>().map { it.text })
        assertTrue(progress.none { it is ProviderStreamEvent.TextDelta })
        assertFalse(progress.toString().contains("hidden"))
        val withheld = stream.accept("""{"type":"item.completed","item":{"id":"blocked","type":"reasoning","summary":[],"text":"hidden"}}""")
        assertFalse(withheld.toString().contains("hidden"))
        assertTrue(stream.accept(reason).isEmpty())
        assertTrue(stream.expectingCompletion)
        assertTrue(stream.accept("""{"type":"turn.completed"}""").isEmpty())
        assertFalse(stream.expectingCompletion)
        assertTrue(stream.accept(commentary).isEmpty())
        assertFalse(stream.expectingCompletion)
    }

    @Test fun claudeCombinesPartialTextAndSnapshotWithoutDuplicatingContent() {
        val stream = CliTurnStream(Agent.CLAUDE)
        fun delta(id: String, text: String) =
            """{"type":"stream_event","uuid":"$id","event":{"type":"content_block_delta","delta":{"type":"text_delta","text":"$text"}}}"""
        stream.accept("""{"type":"stream_event","event":{"type":"message_start","message":{"id":"m"}}}""")
        val events = listOf(delta("a","hi"), delta("b"," "), delta("b"," "), delta("c","hi"),
            """{"type":"assistant","message":{"id":"m","content":[{"type":"text","text":"hi hi"}],"usage":{"input_tokens":5,"output_tokens":3}}}"""
        ).flatMap(stream::accept)
        assertEquals("hi hi",events.filterIsInstance<ProviderStreamEvent.TextDelta>().joinToString("") { it.text })
        assertEquals(ProviderStreamEvent.UsageUpdate(5,3),events.filterIsInstance<ProviderStreamEvent.UsageUpdate>().single())
        assertTrue(stream.expectingCompletion)
        val final = stream.accept("""{"type":"result","result":"Corrected text"}""")
        assertEquals(ProviderStreamEvent.TextDelta("Corrected text",true),final.single())
        assertFalse(stream.expectingCompletion)
    }

    @Test fun claudeChildTextSessionAndUsageNeverReachParent() {
        val stream = CliTurnStream(Agent.CLAUDE)
        assertTrue(stream.accept("""{"type":"system","session_id":"--resume"}""").isEmpty())
        assertTrue(stream.accept("""{"type":"assistant","session_id":"bad","parent_tool_use_id":"child","message":{"content":[{"type":"text","text":"child reply"}],"usage":{"input_tokens":400}}}""").isEmpty())
        assertTrue(stream.accept("""{"type":"result","parentToolUseId":"child","result":"child result"}""").isEmpty())
        val visible = stream.accept("""{"type":"result","session_id":"main","result":"parent"}""")
        assertEquals(listOf(ProviderStreamEvent.SessionId("main"),ProviderStreamEvent.TextDelta("parent",true)),visible)
    }

    @Test fun privateReasoningAndPartialToolJsonAreNeverRendered() {
        val stream = CliTurnStream(Agent.CLAUDE)
        val events = listOf(
            """{"type":"stream_event","event":{"type":"content_block_delta","delta":{"type":"thinking_delta","thinking":"hidden"}}}""",
            """{"type":"stream_event","event":{"type":"content_block_delta","delta":{"type":"input_json_delta","partial_json":"hidden"}}}""",
            """{"type":"assistant","message":{"content":[{"type":"thinking","thinking":"hidden","signature":"hidden"},{"type":"redacted_thinking","data":"hidden"}]}}"""
        ).flatMap(stream::accept)
        assertEquals(listOf(ProviderStreamEvent.ThinkingDelta("")),events.filterIsInstance<ProviderStreamEvent.ThinkingDelta>())
        assertFalse(events.toString().contains("hidden"))
    }

    @Test fun toolsCannotRestartFromAnOutOfOrderFrame() {
        val stream = CliTurnStream(Agent.CLAUDE)
        val start = """{"type":"stream_event","event":{"type":"content_block_start","content_block":{"id":"cmd","type":"tool_use","name":"Bash"}}}"""
        val finish = """{"type":"user","message":{"content":[{"type":"tool_result","tool_use_id":"cmd","is_error":true,"content":"Access denied"}]}}"""
        val events = listOf(start, start, finish, start, finish).flatMap(stream::accept)
        assertEquals(listOf("running","failed"),events.filterIsInstance<ProviderStreamEvent.ToolUpdate>().map { it.status })
    }

    @Test fun openCodeUsesStablePartIdsAndRetainsLegitimateRepeatedText() {
        val first = """{"type":"text","part":{"id":"p1","text":"same"}}"""
        val second = """{"type":"text","part":{"id":"p2","text":"same"}}"""
        val usage = """{"type":"step_finish","part":{"id":"usage","tokens":{"input":10,"output":5,"total":15}}}"""
        val lines = listOf(first,first,second,usage,usage)
        val events = lines.flatMap(CliTurnStream(Agent.OPENCODE)::accept)
        assertEquals(2,events.filterIsInstance<ProviderStreamEvent.TextDelta>().size)
        assertEquals(1,events.filterIsInstance<ProviderStreamEvent.UsageUpdate>().size)
        val result = openCodeAnswer(lines.joinToString("\n"))
        assertEquals("same\nsame",result.text)
        assertEquals(15L,result.tokens)
    }

    @Test fun credentialLikeArgumentsAndFailureDetailsAreRedacted() {
        val events = listOf(
            UnifiedProviderParser.parseCodexStreamLine("""{"type":"item.started","item":{"type":"command_execution","command":"tool --token dynamic_secret"}}"""),
            UnifiedProviderParser.parseClaudeStreamLine("""{"type":"result","subtype":"error_during_execution","errors":["offline Bearer dynamic_secret"]}"""),
            openCodeEvents("""{"type":"tool_use","part":{"callID":"c","tool":"bash","state":{"status":"error","error":"password=dynamic_secret"}}}""")
        ).flatten()
        assertFalse(events.toString().contains("dynamic_secret"))
        assertTrue(events.filterIsInstance<ProviderStreamEvent.Failure>().single().message.contains("offline"))
        assertEquals("failed",events.filterIsInstance<ProviderStreamEvent.ToolUpdate>().last().status)
    }

    @Test fun readerHandlesChunkBoundariesCrLfAndUnterminatedFinalLine() {
        val large = "x".repeat(8192)
        val records = mutableListOf<String>()
        StringReader("a\r\n$large\nend").readCliRecords { records.add(it) }
        assertEquals(listOf("a",large,"end"),records)
        assertThrows(CliRecordTooLarge::class.java) {
            StringReader(large + "x").readCliRecords(large.length) { fail() }
        }
    }
}
