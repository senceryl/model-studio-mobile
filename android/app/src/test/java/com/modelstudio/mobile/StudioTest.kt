package com.modelstudio.mobile.studio

import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import org.junit.*
import org.junit.Assert.*
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicInteger

class StudioTest {
    @get:Rule val temp = TemporaryFolder()
    private val c = Agent.CODEX
    private val g = Agent.AGY
    private val h = Agent.CLAUDE
    private val local = Profile(enabled=true)
    private val api = Profile(true,"model",true,"0.25","1.5")
    private val r = Room("x","demo")
    private class Fake(initial: Room, profiles: Map<Agent,Profile>): Desk {
        override var data=StudioData(listOf(initial),initial.id,profiles)
        val calls=mutableListOf<Agent>()
        val activities=mutableListOf<AgentActivity>()
        var allow=false
        val approvals=mutableListOf<Agent>()
        val edits=mutableListOf<Edit>()
        var invoke: suspend (Agent,String)->Answer = {_,_->Answer("ok")}
        override fun save(next: StudioData) { data=next }
        override fun available() = data.profiles.filterValues { requireNotNull(data.room()).permits(it) }.keys.toList()
        override fun status(text:String) {}
        override fun activity(event: AgentActivity) { activities.add(event) }
        override fun propose(edit:Edit) { edits.add(edit) }
        override suspend fun approve(a:Agent,task:String):Boolean { approvals.add(a);return allow }
        override suspend fun ask(a:Agent,p:Profile,prompt:String):Answer {calls.add(a);return invoke(a,prompt)}
    }

    @Test fun teamSavesEditsAfterDelegationWithoutAnExtraApproval() = runTest {
        for (mode in Delegation.entries) {
            val f=Fake(r.copy(leader=c,team=true,mode=mode,allowed=setOf(g)),mapOf(c to local,g to local))
            f.allow=true
            f.invoke={agent,_ -> when {
                agent == g -> Answer("""{"answer":"worker","edits":[{"path":"./a.txt","content":"yeni"}]}""")
                f.calls.size == 1 -> Answer("""{"answer":"start","tasks":{"AGY":"edit"}}""")
                else -> Answer("""{"answer":"done"}""")
            } }
            val root=temp.newFolder()
            val file=File(root,"a.txt").apply { writeText("eski") }
            val result=Coordinator(f).run("edit",mapOf("a.txt" to "eski")) as TeamOutcome.Completed
            val completed=requireNotNull(f.data.room())
            assertEquals(if (mode == Delegation.ASK) listOf(g) else emptyList(),f.approvals)
            assertTrue(completed.canAutoSave(emptyList(), f.edits, !result.reviewRequired))
            val history=TeamChanges(ProjectFiles(root),File(temp.root,mode.name))
            history.apply(f.edits)
            assertEquals("yeni",file.readText())
            history.undo()
            assertEquals("eski",file.readText())
        }
    }

    @Test fun teamRecoversCliEditsAndRejectsPartialPayloads() = runTest {
        val f=Fake(r.copy(leader=c),mapOf(c to local))
        val edit=Edit("a.txt",null,"text","Codex")
        f.invoke={_,_ -> Answer("a.txt",workspaceEdits=listOf(edit)) }
        val result=Coordinator(f).run("write",emptyMap()) as TeamOutcome.Completed
        assertFalse(result.reviewRequired)
        assertEquals(listOf(edit),f.edits)
        f.invoke={_,_ -> Answer("""{"answer":"draft","edits":[{"path":"../bad","content":"x"}]}""",workspaceEdits=listOf(edit)) }
        val invalid=Coordinator(f).run("write",emptyMap()) as TeamOutcome.Completed
        assertTrue(invalid.reviewRequired)
        assertEquals(listOf(edit),f.edits)
    }

    @Test fun parallelWritesRejectStaleContent() {
        val fs=ProjectFiles(temp.root)
        fs.apply(Edit("a.kt",null,"base","me"))
        val latch=CountDownLatch(2)
        val wins=AtomicInteger()
        val pool=Executors.newFixedThreadPool(2)
        try {
            val jobs=listOf("a","b").map { name -> pool.submit {
                latch.countDown()
                assertTrue(latch.await(5,TimeUnit.SECONDS))
                fs.apply(Edit("src/$name.txt",null,name,name))
                try { fs.apply(Edit("a.kt","base",name,name));wins.incrementAndGet() }
                catch (_:IllegalStateException) {}
            } }
            jobs.forEach {it.get(10,TimeUnit.SECONDS)}
            assertEquals(1,wins.get())
            assertTrue(fs.read("a.kt") in listOf("a","b"))
            assertEquals("b",fs.read("src/b.txt"))
            assertEquals("a",fs.read("src/a.txt"))
        } finally {pool.shutdownNow()}
    }
    @Test fun pathsAndSecrets() {
        listOf(".env","secret_prod.json","../a","local.properties","src/.git/config","id_rsa","keys/a.jks","/etc/passwd","a\\b").forEach {
            assertFalse(it,ProjectFiles.allowed(it))
        }
        val raw="""{"answer":"Bearer abcdef123456","memory":"token=xyz987","edits":[{"path":"ok.kt","content":"val k=\"sk-secret123456\""}]}"""
        val result=parseReply(raw,mapOf("ok.kt" to ""),"Claude")
        assertEquals("[gizli]",result.text)
        assertEquals("[gizli]",result.note)
        assertTrue(result.edits.isEmpty())
        assertFalse(clean("-----BEGIN PRIVATE KEY-----\nabc\n-----END PRIVATE KEY-----").contains("abc"))
        assertFalse(clean("https://bob:private@host").contains("private"))
    }
    @Test fun budget() {
        assertEquals(1L,api.cost(1,0))
        assertEquals(1000L,api.cost(1000,500))
        assertEquals("0.001",usd(api.cost(1000,500)))
        assertFalse(r.permits(api))
        val active=r.copy(paid=true,limit="0,001")
        assertTrue(active.permits(api))
        assertFalse(active.copy(spent=1000).permits(api))
        assertFalse(active.copy(limit="0").permits(api))
    }
    @Test fun approvedDelegationAndReview() = runTest {
        val f=Fake(r.copy(team=true,mode=Delegation.ASK,leader=c),mapOf(c to local,g to local))
        f.invoke={agent,_ -> if(agent==c) Answer("""{"answer":"draft","tasks":{"AGY":"check"}}""") else Answer("review")}
        Coordinator(f).run("test",emptyMap())
        assertEquals(listOf(g),f.approvals)
        assertEquals(listOf(c),f.calls)
        f.allow=true
        Coordinator(f).run("test",emptyMap())
        assertEquals(listOf(c,c,g,c),f.calls)
    }
    @Test fun controlledAllowListAndFiles() = runTest {
        val f=Fake(r.copy(team=true,allowed=setOf(g),leader=c),mapOf(c to local,g to local,h to local))
        f.invoke={a,prompt ->
            assertTrue(prompt.contains("test"))
            if(a==c) Answer("""{"answer":"test","tasks":{"CLAUDE":"check","AGY":"test"}}""")
            else Answer("""{"answer":"test","memory":"test","edits":[{"path":"a.kt","content":"new"}]}""")
        }
        Coordinator(f).run("test",mapOf("a.kt" to "old"))
        assertEquals(listOf(c,g,c),f.calls)
        assertEquals("old",f.edits.single().before)
        assertFalse(f.data.memory.containsKey("demo"))
        assertTrue(f.data.rooms.single { it.id == r.id }.chatNotes.any { "test" in it })
    }
    @Test fun automaticSkipsUnconfiguredAndContinues() = runTest {
        val f=Fake(r,mapOf(c to local,g to local,h to api))
        f.invoke={a,_->if(a==c) throw HttpFailure(429) else Answer("done")}
        Coordinator(f).run("test",emptyMap())
        assertEquals(listOf(c,g),f.calls)
        assertEquals("",f.data.room()?.pending)
        assertEquals(listOf(g),rankAgents(listOf(c,g),"test",emptyMap(),mapOf(c to 0)))
    }
    @Test fun manualDoesNotSilentlyFallback() = runTest {
        val f=Fake(r.copy(leader=c,team=true,mode=Delegation.AUTO),mapOf(c to local,g to local))
        f.invoke={_,_->error("offline")}
        Coordinator(f).run("test",emptyMap())
        assertEquals(listOf(c),f.calls)
        assertEquals("test",f.data.room()?.pending)
    }
    @Test fun cancellationDoesNotStartFallback() = runTest {
        val f=Fake(r,mapOf(c to local,g to local))
        f.invoke={_,_->awaitCancellation()}
        val task=launch(start=CoroutineStart.UNDISPATCHED) { Coordinator(f).run("test",emptyMap()) }
        task.cancelAndJoin()
        assertEquals(listOf(c),f.calls)
    }
    @Test fun missingFundsPreventCall() = runTest {
        val f=Fake(r.copy(paid=true,limit="0.001"),mapOf(h to api))
        Coordinator(f).run("test",emptyMap())
        assertTrue(f.calls.isEmpty())
        assertEquals(0L,f.data.room()?.spent)
    }
    @Test fun sharedBudgetAndAutomaticMode() = runTest {
        val f=Fake(r.copy(paid=true,limit="0.02",team=true,mode=Delegation.AUTO,leader=h),mapOf(h to api,c to api))
        f.invoke={a,_->
            if (a == h) Answer("""{"answer":"draft","tasks":{"CODEX":"audit"}}""", 11000)
            else Answer("""{"answer":"verified"}""", 11000)
        }
        Coordinator(f).run("review",emptyMap())
        assertEquals(listOf(h,c),f.calls)
        assertEquals(22000L,f.data.room()?.spent)
        assertTrue(f.available().isEmpty())
    }
    @Test fun noUsageStopsFutureCalls() = runTest {
        val f=Fake(r.copy(paid=true,limit="1"),mapOf(h to api))
        f.invoke={_,_->Answer("test",null)}
        Coordinator(f).run("test",emptyMap())
        assertEquals(false,f.data.room()?.paid)
        assertTrue(requireNotNull(f.data.room()).spent>0)
    }
    @Test fun finalReviewResumesWithoutRepeatingWork() = runTest {
        val f=Fake(r.copy(team=true,mode=Delegation.AUTO,leader=c),mapOf(c to local,g to local))
        f.invoke={a,_->
            when {
                f.calls.size == 1 && a == c -> Answer("""{"answer":"draft","tasks":{"AGY":"verify"}}""")
                f.calls.size == 3 -> error("interrupted")
                else -> Answer("""{"answer":"ok"}""")
            }
        }
        Coordinator(f).run("test",mapOf("a.kt" to "snapshot"))
        val paused=requireNotNull(f.data.room())
        assertTrue(paused.finalReview)
        f.data=f.data.update(paused.copy(leader=g))
        f.invoke={_,prompt->
            assertFalse(prompt.contains("FILE a.kt"))
            assertTrue(prompt.contains("Son inceleme"))
            Answer("""{"answer":"done"}""")
        }
        Coordinator(f).run(paused.pending,mapOf("a.kt" to "snapshot"),true)
        assertEquals(listOf(c,g,c,g),f.calls)
        assertEquals(false,f.data.room()?.finalReview)
        assertEquals("",f.data.room()?.pending)
    }
    @Test fun emptyTasksDoNotForceSubagentAndSubagentStaysInternal() = runTest {
        val f=Fake(r.copy(team=true,mode=Delegation.AUTO,leader=c),mapOf(c to local,g to local))
        f.invoke={_,_->Answer("""{"answer":"Ben ana ajan Codex'im.","tasks":{}}""")}
        val outcome = Coordinator(f).run("kimsin",emptyMap())
        assertEquals(listOf(c),f.calls)
        assertTrue(outcome is TeamOutcome.Completed)
        assertEquals("Ben ana ajan Codex'im.", (outcome as TeamOutcome.Completed).answer)
        assertTrue(f.activities.none { it.stage == AgentStage.SUBAGENT })

        // Now test delegated sub-agent: sub-agent output stays internal (in activity), public room gets only final leader synthesis!
        val f2=Fake(r.copy(team=true,mode=Delegation.AUTO,leader=c),mapOf(c to local,g to local))
        var leaderCount = 0
        f2.invoke={a,prompt ->
            if (a == c) {
                leaderCount++
                if (leaderCount == 1) Answer("""{"answer":"internal draft","tasks":{"AGY":"check architecture"}}""")
                else {
                    assertTrue(prompt.contains("INTERNAL_HELPER_REPORT"))
                    Answer("""{"answer":"Tek temiz final yanit."}""")
                }
            } else {
                assertTrue(prompt.contains("INTERNAL SUB-AGENT"))
                Answer("""{"answer":"INTERNAL_HELPER_REPORT","tasks":{"CLAUDE":"forbidden nested"}}""")
            }
        }
        val delegated = Coordinator(f2).run("mimariyi kontrol et", emptyMap())
        assertEquals(listOf(c, g, c), f2.calls)
        assertEquals("Tek temiz final yanit.", (delegated as TeamOutcome.Completed).answer)
        val publicMsgs = requireNotNull(f2.data.room()).messages.filter { it.author != "Sen" }
        assertEquals(1, publicMsgs.size)
        assertEquals("Tek temiz final yanit.", publicMsgs.single().text)
        assertFalse(publicMsgs.single().text.contains("INTERNAL_HELPER_REPORT"))
        assertTrue(f2.activities.any { it.stage == AgentStage.SUBAGENT && it.status == "completed" && it.detail == "INTERNAL_HELPER_REPORT" })
    }
    @Test fun disabledProfilesNotRequired() = runTest {
        listOf(c,h,g).forEach { only ->
            val f=Fake(r.copy(team=true,mode=Delegation.AUTO,paid=true,limit="1"),mapOf(only to if(only==h) api else local))
            Coordinator(f).run("test",emptyMap())
            assertEquals(listOf(only),f.calls)
        }
    }
    @Test fun unknownCostsBlockFurtherPaidAgents() = runTest {
        val f=Fake(r.copy(team=true,mode=Delegation.AUTO,paid=true,limit="1"),mapOf(h to api,c to api))
        f.invoke={_,_->throw java.io.IOException("response lost")}
        Coordinator(f).run("review",emptyMap())
        assertEquals(1,f.calls.size)
        assertFalse(requireNotNull(f.data.room()).paid)
    }
    @Test fun unselectedExistingFileCannotBeOverwritten() {
        val fs=ProjectFiles(temp.root)
        fs.apply(Edit("old.kt",null,"keep","owner"))
        val edits=parseReply("""{"edits":[{"path":"old.kt","content":"replace"}]}""",emptyMap(),"Codex").edits
        assertTrue(runCatching {fs.apply(edits.single())}.isFailure)
        assertEquals("keep",fs.read("old.kt"))
    }
    @Test fun versionedSettingsRoundTrip() {
        val old=studioJson.decodeFromString<Room>("""{"id":"r","project":"demo","unknown":true}""")
        assertFalse(old.finalReview)
        assertFalse(old.paid)
        assertFalse(old.team)
    }
    @Test fun sameProjectNewRoomHasNoPriorContext() {
        val fresh = Room("fresh", r.project)
        val data = StudioData(listOf(r, fresh), r.id).note(r.project, "legacy-note").chatNote(r.id, "private-note")
        val restored = studioJson.decodeFromString<StudioData>(studioJson.encodeToString(data))
        assertTrue("private-note" in restored.summary(restored.rooms.first()))
        assertFalse("private-note" in restored.summary(fresh))
        assertFalse("legacy-note" in restored.summary(fresh))
    }
    @Test fun memoryAndSerialization() {
        val d=StudioData(listOf(r),r.id,mapOf(g to local)).note("demo","done").note("second","unrelated")
        assertFalse(d.summary(r).contains("unrelated"))
        assertEquals(d,studioJson.decodeFromString<StudioData>(studioJson.encodeToString(d)))
    }
    @Test fun cliAndApiAdapters() {
        val lines="""log
{"type":"item.completed","item":{"type":"agent_message","text":"ok"}}
{"type":"turn.completed","usage":{"input_tokens":5,"output_tokens":7}}"""
        assertEquals(Answer("ok",0,12),codexAnswer(lines))
        val claude=requireNotNull(obj("""{"content":[{"type":"text","text":"hello"}],"usage":{"input_tokens":1000,"output_tokens":500}}"""))
        assertEquals(Answer("hello",1000L,1500L),apiAnswer(h,api,claude))
        val openai=requireNotNull(obj("""{"output":[{"content":[{"text":"ok"}]}],"usage":{"input_tokens":1000,"output_tokens":500}}"""))
        assertEquals(Answer("ok",1000L,1500L),apiAnswer(c,api,openai))
    }
    @Test fun corruptedDownloadRejected() {
        val tmp=temp.newFile()
        tmp.writeText("error")
        assertTrue(runCatching { extractCli(tmp,packages.getValue(h),temp.root) }.isFailure)
    }
    @Test fun realArm64ArchiveLayoutWhenProvided() {
        val folder=System.getenv("STUDIO_ARCHIVES") ?: return
        for ((agent,spec) in packages) {
            val dest=temp.newFolder(agent.name)
            val filename=if(agent==c)"studio_codex.tgz" else "studio_claude-code-linux-arm64.tgz"
            extractCli(File(folder,filename),spec,dest)
            val bin=File(dest,"bin/"+agent.name.lowercase())
            val header=ByteArray(20)
            bin.inputStream().use { assertEquals(20,it.read(header)) }
            assertEquals(183,header[18].toInt() and 255)
            assertEquals(0,header[19].toInt())
        }
    }

    @Test fun mixedReplyPreservesDistinctFilesAndJsonWins() = runTest {
        val f=Fake(r.copy(leader=c),mapOf(c to local))
        f.invoke={_,_ -> Answer("""{"answer":"done","edits":[{"path":"a","content":"final"}]}""",
            workspaceEdits=listOf(Edit("a",null,"draft","Codex"),Edit("b",null,"new","Codex"))) }
        val result=Coordinator(f).run("edit",emptyMap()) as TeamOutcome.Completed
        assertFalse(result.reviewRequired)
        assertEquals(mapOf("a" to "final","b" to "new"), f.edits.associate { it.path to it.after })
    }

    @Test fun invalidEditPayloadCannotTriggerFallbackWrites() = runTest {
        for (raw in listOf("""{"answer":"ok","edits":{}}""","""{"answer":"ok","edits":[""")) {
            val f=Fake(r.copy(leader=c),mapOf(c to local))
            f.invoke={_,_ -> Answer(raw,workspaceEdits=listOf(Edit("a",null,"draft","Codex"))) }
            assertTrue((Coordinator(f).run("edit",emptyMap()) as TeamOutcome.Completed).reviewRequired)
            assertTrue(f.edits.isEmpty())
        }
    }

    @Test fun ninthCliFileForcesReviewBeforeAnyWrite() = runTest {
        val f=Fake(r.copy(leader=c),mapOf(c to local))
        val paths=(1..9).map { "file$it.txt" }
        val spaces=TeamWorkspaces(temp.newFolder(),temp.newFolder()){_,_->""}
        val recovered=spaces.isolated(emptyMap()) { cwd ->
            paths.forEach { File(cwd,it).writeText("new") }
            spaces.collectEdits(cwd, emptyMap(), c, paths.joinToString())
        }
        assertEquals(9,recovered.size)
        f.invoke={_,_->Answer("done",workspaceEdits=recovered)}
        val result=Coordinator(f).run("edit",emptyMap()) as TeamOutcome.Completed
        assertTrue(result.reviewRequired)
        assertEquals(8,f.edits.size)
    }

    @Test fun partialCliOutputCannotHideFailure() {
        for (agent in listOf(c,h,Agent.OPENCODE)) {
            checkCliResult(agent,0,"ok",null,"")
            for (exit in listOf(1,139)) assertTrue(runCatching {
                checkCliResult(agent,exit,"partial",null,"failed")
            }.isFailure)
            assertTrue(runCatching { checkCliResult(agent,0,"partial","failed","") }.isFailure)
        }
        assertTrue(confirmsCliSuccess(c,"""{"type":"turn.completed"}"""))
        assertFalse(confirmsCliSuccess(c,"""{"type":"turn.failed"}"""))
        assertTrue(confirmsCliSuccess(h,"""{"type":"result","is_error":false}"""))
        assertFalse(confirmsCliSuccess(h,"""{"type":"result","is_error":true}"""))
    }

    @Test fun antigravityRespectsPlanAcrossModeSources() {
        for (mode in listOf("auto","accept-edits","default","plan")) {
            assertFalse(g.allowsTeamWrite(teamAgyMode(mode,"plan")))
            assertFalse(g.allowsTeamWrite(teamAgyMode("plan",mode)))
        }
        assertEquals("auto",teamAgyMode("auto",null))
        assertEquals("accept-edits",teamAgyMode("auto","accept-edits"))
    }

    @Test fun everyLeaderWorkerPairAcrossDelegationModes() = runTest {
        var cases = 0
        for (lead in Agent.entries) for (worker in Agent.entries.filterNot { it == lead }) {
            for (mode in Delegation.entries) {
                val current = r.copy(leader=lead, team=true, mode=mode, allowed=setOf(worker))
                val profiles = Agent.entries.associateWith { agent ->
                    if (agent == Agent.OPENCODE) local.copy(model=OPEN_CODE_DEFAULT) else local
                }
                val f = Fake(current,profiles)
                f.allow = true
                f.invoke = { agent, prompt ->
                    when (f.calls.size) {
                        1 -> Answer("""{"answer":"draft","tasks":{"${worker.name}":"sum"}}""")
                        2 -> {
                            assertEquals(worker,agent)
                            assertTrue(prompt.contains("1,2,3"))
                            Answer("""{"answer":"sum=6","edits":[{"path":"result.txt","content":"6"}]}""")
                        }
                        else -> {
                            assertTrue(prompt.contains("sum=6"))
                            Answer("""{"answer":"total=6"}""")
                        }
                    }
                }
                val outcome=Coordinator(f).run("sum", mapOf("input.csv" to "1,2,3"),requireTeam=true)
                assertEquals("total=6",(outcome as TeamOutcome.Completed).answer)
                assertEquals(listOf(lead,worker,lead),f.calls)
                assertEquals(if(mode==Delegation.ASK) listOf(worker) else emptyList(),f.approvals)
                assertEquals(worker.title,f.edits.single().by)
                assertEquals(listOf(AgentStage.LEADER,AgentStage.SUBAGENT,AgentStage.SYNTHESIS),
                    f.activities.filter { it.status=="completed" }.map { it.stage })
                cases++
            }
        }
        assertEquals(36,cases)
    }
}
