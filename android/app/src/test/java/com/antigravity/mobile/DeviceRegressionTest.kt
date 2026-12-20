package com.antigravity.mobile

import com.antigravity.mobile.data.*
import com.antigravity.mobile.runtime.*
import com.antigravity.mobile.studio.ProviderStreamEvent
import com.antigravity.mobile.studio.UnifiedProviderParser
import com.antigravity.mobile.ui.chat.fileMention
import com.antigravity.mobile.viewmodel.IdeUiState
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DeviceRegressionTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun guestDownloadsAreResolvedWithoutExposingRootfs() {
        val files = temp.newFolder("files")
        val workspace = File(files,"home/projects/check").apply { mkdirs() }
        for ((guest, name) in listOf("ubuntu" to "a+.pdf", "termux" to "a.zip", "ubuntu" to "a b.txt")) {
            val file = File(files,"$guest/rootfs/mnt/data/folder/$name")
            file.parentFile!!.mkdirs()
            file.writeText("fixture")
            for (prefix in listOf("sandbox:", "file://", "")) {
                val path = "${prefix}/mnt/data/folder/" + name.replace(" ", "%20")
                assertEquals(path, file.canonicalFile, LocalFileLinks.resolve(path,workspace,files))
                assertEquals(file.canonicalFile, LocalFileLinks.resolve(file.path,workspace,files))
            }
        }
        val privateFile = File(files,"ubuntu/rootfs/mnt/private.txt").apply { writeText("fixture") }
        assertNull(LocalFileLinks.resolve(privateFile.path,workspace,files))
        assertNull(LocalFileLinks.resolve("/mnt/data/%2e%2e/private.txt",workspace,files))
        assertTrue(fileMention.matches("sandbox:/mnt/data/check.7z"))
        assertFalse(fileMention.containsMatchIn("test.pdfbackup"))
    }

    @Test fun onlySuccessfulAcpInvocationsAppearLive() {
        val engine = AgentOfficeEngine()
        val role = buildJsonObject { put("Role", "Check") }
        fun report(name: String, status: String, id: String = "one", ws: String = "/one") =
            engine.onToolActivity(ws,name,role,"Run $name",status,"",callId=id)
        engine.syncCoordinator("/one","Gemini",AgentDeskStatus.WORKING,"test")
        report("run_workflow","completed")
        report("define_subagent","completed")
        report("echo invoke_subagent","completed")
        report("invoke_subagent","running")
        report("invoke_subagent","failed")
        assertFalse(engine.hasActiveSubagents.value)
        assertEquals(1,engine.desks.value.size)
        report("invoke_subagent","completed")
        report("invoke_subagent","completed")
        report("invoke_subagent","completed","two")
        report("invoke_subagent","completed",ws="/other")
        fun live() = IdeUiState(activeWorkspace="/one",allOfficeDesks=engine.desks.value)
        assertEquals(2,live().liveOfficeDesks.count { !it.isCoordinator })
        assertTrue(live().isOfficeSwarmRunning)
        engine.onTurnFinished("/one")
        assertFalse(live().isOfficeSwarmRunning)
        assertTrue(engine.hasActiveSubagents.value)
        engine.beginTurn("/one")
        assertEquals(1,live().officeDesks.size)
    }

    @Test fun codexCommandsAndUnconfirmedSpawnsAreNotWorkers() {
        fun parse(line: String) = UnifiedProviderParser.parseCodexStreamLine(line)
            .filterIsInstance<ProviderStreamEvent.SubagentUpdate>()
        assertTrue(parse("""{"type":"item.started","item":{"type":"command_execution","id":"1","command":"pwd"}}""").isEmpty())
        for (tool in listOf("wait", "spawn_agent", "close_agent", "")) {
            assertTrue(parse("""{"type":"item.completed","item":{"type":"collab_tool_call","id":"1","tool":"$tool","status":"completed"}}""").isEmpty())
        }
        val ids = """["same-very-long-prefix-A","same-very-long-prefix-B"]"""
        val created = parse("""{"type":"item.completed","item":{"type":"collab_tool_call","id":"1","tool":"spawn_agent","receiver_thread_ids":$ids,"status":"completed"}}""")
        assertEquals(2,created.map { it.id }.distinct().size)
    }

    @Test fun claudeOnlyDisplaysAnAgentToolWithADelegatedPrompt() {
        fun child(name: String, task: String) = UnifiedProviderParser.parseClaudeStreamLine(
            """{"type":"assistant","message":{"content":[{"type":"tool_use","id":"tu123","name":"$name","input":{"prompt":"$task"}}]}}"""
        ).filterIsInstance<ProviderStreamEvent.SubagentUpdate>()
        assertTrue(child("Bash","hello").isEmpty())
        assertTrue(child("Task","").isEmpty())
        assertEquals("claude-sub-tu123",child("Agent","check").single().id)
        assertEquals("claude-sub-tu123",child("Task","check").single().id)
    }

    @Test fun weeklyLabelsSurviveTheLastHourOfAQuotaWindow() {
        val client = CloudCodeQuotaClient(cliDir=temp.newFolder(),dnsResolver=ResilientDnsResolver())
        val time = java.time.Instant.now().plusSeconds(1000).toString()
        val json = Json.parseToJsonElement("""{"models":{"gemini-x":{"displayName":"Gemini X","quotaInfo":{"window":"rolling_7_days","resetTime":"$time","remainingFraction":0.14}}}}""").jsonObject
        val result = client.parseQuotaResponses(null,json,null,"test@example.com", emptyList())
        assertEquals(0.14,result.models.single().weeklyFraction!!,0.0001)
        assertNull(result.models.single().shortTermFraction)
    }

    @Test fun quotaRoutingAliasesAreNotChatModels() {
        val client = CloudCodeQuotaClient(cliDir=temp.newFolder(),dnsResolver=ResilientDnsResolver())
        val json = Json.parseToJsonElement("""{"models":{"tab_jump_flash_lite_preview":{},"gemini-3.8-flash-tiered":{},"neon":{"displayName":"Gemini 4 Neon"},"image":{"displayName":"Nano Banana 3"}},"tieredModelIds":{"flash":"gemini-3.8-flash-tiered"}}""").jsonObject
        val result = client.parseQuotaResponses(null,json,null,"test@example.com", emptyList())
        assertEquals(listOf("neon"),result.models.map { it.id })
        assertEquals("Gemini 3.8 Flash",result.tieredModels.flashLabel)
        val acp = listOf(ModelQuotaItem("carbon","Gemini 4 Carbon"))
        assertEquals("carbon",client.parseQuotaResponses(null,json,null,"test@example.com",acp).models.single().id)
    }
}
