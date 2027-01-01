package com.modelstudio.mobile.studio

import com.modelstudio.mobile.data.AttachedFile
import com.modelstudio.mobile.runtime.LocalFileLinks
import com.modelstudio.mobile.ui.chat.*
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class TeamReleaseTest {
    @get:Rule val temp = TemporaryFolder()
    private val local = Profile(enabled=true)
    private val c = Agent.CODEX
    private val h = Agent.CLAUDE
    private val g = Agent.AGY
    private val r = Room("a","first",leader=c,team=true,mode=Delegation.AUTO)

    private class DeskStub(room:Room): Desk {
        override var data = StudioData(listOf(room,Room("b","second")),room.id,
            Agent.entries.associateWith { Profile(enabled=true) })
        val calls = mutableListOf<Agent>()
        var invoke: (Agent,String)->Answer = {_,_-> Answer("ok") }
        override fun save(next:StudioData) { data=next }
        override fun available() = Agent.entries.toList()
        override fun status(text:String) {}
        override fun propose(edit:Edit) {}
        override suspend fun approve(a:Agent,task:String) = false
        override suspend fun ask(a:Agent,p:Profile,prompt:String):Answer {
            calls.add(a)
            return invoke(a,prompt)
        }
    }

    @Test fun cancelledLeaderDoesNotPublishOrRetry() = runTest {
        val desk = DeskStub(r)
        desk.invoke = { _, _ -> throw kotlinx.coroutines.CancellationException("stop") }
        val result = runCatching { Coordinator(desk).run("review", emptyMap()) }
        assertTrue(result.exceptionOrNull() is kotlinx.coroutines.CancellationException)
        assertEquals(listOf(c), desk.calls)
        assertTrue(desk.data.room()!!.proposals.isEmpty())
        assertTrue(desk.data.room()!!.failed.isEmpty())
    }

    @Test fun roomChangesNeverRedirectResults() = runTest {
        val desk=DeskStub(r)
        desk.invoke={_,_->
            desk.data=desk.data.copy(current="b")
            Answer("""{"answer":"REPLY_A","memory":"NOTE_A"}""")
        }
        Coordinator(desk).run("test",emptyMap())
        assertEquals("b",desk.data.current)
        assertTrue(desk.data.room()!!.messages.isEmpty())
        assertEquals("REPLY_A",desk.data.rooms.first().messages.last().text)
        assertTrue(desk.data.rooms.single { it.project == "first" }.chatNotes.last().contains("NOTE_A"))
        assertTrue(desk.data.rooms.single { it.project == "second" }.chatNotes.isEmpty())
    }

    @Test fun noUnpricedApiCalls() = runTest {
        val room=r.copy(paid=true,limit="1")
        val profile=Profile(true,"m",true,"1","")
        assertFalse(room.permits(profile))
        val desk=DeskStub(room)
        desk.data=desk.data.copy(profiles=mapOf(c to profile))
        Coordinator(desk).run("check",emptyMap())
        assertTrue(desk.calls.isEmpty())
        assertFalse(room.permits(profile.copy(inputRate="0",outputRate="2")))
    }

    @Test fun costsIncludeLeaderHelpersAndSynthesis() = runTest {
        val desk=DeskStub(r.copy(paid=true,limit="1"))
        desk.data=desk.data.copy(profiles=Agent.entries.associateWith {Profile(true,"m",true,"1","1")})
        desk.invoke={_,_->Answer(if(desk.calls.size==1) """{"tasks":{"CLAUDE":"a","AGY":"b"}}""" else "ok",100,40)}
        Coordinator(desk).run("test",emptyMap())
        val saved=desk.data.room()!!
        assertEquals(400L,saved.runCost)
        assertEquals(saved.spent,saved.runCost)
        assertEquals(160L,saved.runTokens)
    }

    @Test fun deniedWorkNeverReturnsInternalDraft() = runTest {
        val desk=DeskStub(r.copy(mode=Delegation.ASK))
        desk.invoke={_,_->Answer("""{"answer":"PRIVATE","tasks":{"CLAUDE":"check"}}""")}
        val out=Coordinator(desk).run("test",emptyMap()) as TeamOutcome.Completed
        assertFalse(out.answer.contains("PRIVATE"))
        assertEquals("rejected",desk.data.room()!!.board.single().status)
        assertEquals(listOf(c),desk.calls)
    }

    @Test fun failedWorkResumesOnlyMissingJobsAndRoutesMail() = runTest {
        val desk=DeskStub(r)
        desk.invoke={a,prompt->when(a) {
            Agent.CODEX -> Answer("""{"answer":"PRIVATE","plan":[{"id":"a","agent":"CLAUDE","task":"first"},{"id":"b","agent":"AGY","task":"second","dependsOn":["a"]},{"id":"c","agent":"CLAUDE","task":"third","dependsOn":["b"]}]}""")
            Agent.CLAUDE -> Answer("""{"answer":"A_REPORT","messages":[{"to":"AGY","text":"check line 7"}]}""")
            Agent.OPENCODE -> error("unexpected agent")
            Agent.AGY -> {
                assertTrue(prompt.contains("check line 7"))
                assertTrue(prompt.contains("A_REPORT"))
                error("offline")
            }
        }}
        val first=Coordinator(desk).run("test",mapOf("f.kt" to "ORIGINAL"))
        assertTrue(first is TeamOutcome.Paused)
        assertFalse(desk.data.room()!!.messages.any {it.text.contains("PRIVATE")})
        assertEquals(listOf("completed","failed","queued"),desk.data.room()!!.board.map {it.status})
        desk.data=studioJson.decodeFromString<StudioData>(studioJson.encodeToString(desk.data))
        desk.invoke={a,prompt->
            if (a==g) assertTrue(prompt.contains("ORIGINAL"))
            if (a==h) assertTrue(prompt.contains("B_REPORT"))
            Answer(if(a==g) "B_REPORT" else "ok")
        }
        val end=Coordinator(desk).run("test",emptyMap(),resume=true)
        assertTrue(end is TeamOutcome.Completed)
        assertEquals(listOf(c,h,g,g,h,c),desk.calls)
        assertTrue(desk.data.room()!!.pendingFiles.isEmpty())
    }

    @Test fun cyclesInvalidAndForcedTeamHonorsPolicy() = runTest {
        assertTrue(runCatching { parseReply("""{"plan":[{"id":"x","agent":"AGY","task":"x","dependsOn":["x"]}]}""",emptyMap(),"m") }.isFailure)
        val desk=DeskStub(r.copy(team=false))
        assertTrue(Coordinator(desk).run("test",emptyMap(),requireTeam=true) is TeamOutcome.Paused)
        assertTrue(desk.calls.isEmpty())
    }

    @Test fun longSynthesisIncludesEveryWorker() {
        val board=(1..8).map{ TeamTask("id$it",g,"job",report="REPORT-$it"+"x".repeat(6000)) }
        val brief=synthesisBrief("x".repeat(12000),"d".repeat(4000),board)
        board.forEachIndexed { i,_-> assertTrue(brief.contains("REPORT-${i+1}")) }
        assertTrue(brief.length < 48000)
    }

    @Test fun compactAffectsPersistedSummary() {
        val before=r.copy(messages=(1..25).map{ Entry("user","msg-$it") })
        val after=before.compactHistory("Decision on msg-25")
        assertEquals(1,after.messages.size)
        assertTrue(StudioData().summary(after).contains("msg-25"))
        assertFalse(StudioData().summary(after).contains("msg-17"))
    }

    @Test fun mergeAndPersistentUndoRejectsStaleData() {
        val root=temp.newFolder()
        val fs=ProjectFiles(root)
        val journal=File(temp.root,"journal")
        val file=File(root,"a.kt")
        val original="a\r\nb\r\nc"
        file.writeText(original)
        val one=Edit("a.kt",original,"A\r\nb\r\nc","a")
        val two=one.copy(after="a\r\nb\r\nC",by="b")
        val batch=listOf(one,two,Edit("b.kt",null,"B","a"))
        TeamChanges(fs,journal).apply(batch)
        assertEquals("A\r\nb\r\nC",file.readText())
        file.writeText("human")
        assertTrue(runCatching { TeamChanges(fs,journal).undo() }.isFailure)
        assertEquals("B",fs.read("b.kt"))
        file.writeText("A\r\nb\r\nC")
        TeamChanges(fs,journal).undo()
        assertEquals(original,file.readText())
        assertFalse(File(root,"b.kt").exists())
        assertTrue(runCatching {mergeTeamEdits(listOf(one,one.copy(after="X\r\nb\r\nc")))}.isFailure)
    }

    @Test fun failedBatchRollsBackEarlierFiles() {
        val root=temp.newFolder()
        val writer=TeamChanges(ProjectFiles(root),File(temp.root,"journal"))
        assertTrue(runCatching {writer.apply(listOf(Edit("a",null,"new","x"),Edit("a/b",null,"nested","y")))}.isFailure)
        assertFalse(File(root,"a").exists())
    }

    @Test fun realGitWorktreeIsDisposable() = runBlocking {
        val root=temp.newFolder()
        val cache=temp.newFolder()
        fun git(dir:File,args:List<String>):String {
            val p=ProcessBuilder(listOf("git")+args).directory(dir).redirectErrorStream(true).start()
            val output=p.inputStream.bufferedReader().readText()
            check(p.waitFor()==0) { output }
            return output
        }
        git(root,listOf("init"))
        git(root,listOf("-c","user.name=Test","-c","user.email=test@example.invalid","commit","--allow-empty","-m","initial"))
        File(root,"file.kt").writeText("original")
        val spaces=TeamWorkspaces(root,cache,::git)
        spaces.isolated(mapOf("file.kt" to "snapshot")) { dir->
            assertTrue(File(dir,".git").isFile)
            assertEquals("snapshot",File(dir,"file.kt").readText())
            File(dir,"file.kt").writeText("agent")
        }
        assertEquals("original",File(root,"file.kt").readText())
        assertTrue(cache.listFiles()!!.isEmpty())
        assertEquals(1,git(root,listOf("worktree","list","--porcelain")).lines().count { it.startsWith("worktree ") })
    }

    @Test fun snapshotFallbackCleansOnFailure() = runBlocking {
        val root=temp.newFolder()
        val cache=temp.newFolder()
        val spaces=TeamWorkspaces(root,cache) { _,_->error("no git") }
        val result = runCatching { spaces.isolated(mapOf("a" to "ok")) { dir ->
            assertEquals("ok",File(dir,"a").readText())
            error("cancelled")
        }}
        assertEquals("cancelled",result.exceptionOrNull()?.message)
        assertTrue(cache.listFiles()!!.isEmpty())
    }

    @Test fun androidAttachmentNamesAndImages() {
        val root=temp.newFolder()
        val dir=File(root,".antigravity_attachments").apply{mkdirs()}
        val list=(1..2).map {
            val f=File(dir,"$it.txt").apply{writeText("$it")}
            AttachedFile("$it","data.txt","text/plain",f.path,1)
        }
        val sent=teamAttachments(ProjectFiles(root),emptySet(),list)
        assertEquals(listOf("1","2"),sent.values.toList())
        File(list.first().localPath).writeText("x".repeat(TEAM_TEXT_BYTES - 1))
        assertEquals(TEAM_TEXT_BYTES,teamAttachments(ProjectFiles(root),emptySet(),list).values.sumOf { it.length })
        File(list.first().localPath).writeText("x".repeat(TEAM_TEXT_BYTES))
        val larger = teamAttachments(ProjectFiles(root),emptySet(),list)
        assertTrue(larger.values.first().startsWith(PARTIAL_TEXT))
        assertEquals("2",larger.values.last())
        assertTrue(larger.values.sumOf { it.toByteArray().size } <= TEAM_TEXT_BYTES)
        val images=listOf(TeamImage("image/png","aGVsbG8="))
        val store=TeamImages(temp.newFolder())
        val keys=store.save(images)
        assertEquals(images,store.load(keys))
        store.remove(keys)
        assertTrue(teamInput("x",images,true).toString().contains("media_type"))
        assertTrue(teamInput("x",images,false).toString().contains("input_image"))
    }

    @Test fun plainUrlsAndFormattedDownloads() {
        assertEquals("https://example.org/a_(1)",webLinkAt("(https://example.org/a_(1)).",1))
        assertTrue(hasLink("Belge https://example.org/files?a=1&b=2"))
        assertTrue(hasLink("Belge ./reports/sonuç.pdf"))
        assertEquals("files/a b.zip",messageLinkAt("Ek [indir](<files/a b.zip>) burada",3)?.target)
    }

    @Test fun apkLinksAndOtherFilesResolve() {
        val files=temp.newFolder("files")
        val workspace=File(files,"home/projects/project").apply{mkdirs()}
        val apk=File(workspace,"app (1)+a.apk").apply{writeText("fixture")}
        val link=standaloneLink("**[APK’yi aç](app%20(1)+a.apk)**")!!
        assertEquals("APK’yi aç",link.label)
        for (path in listOf(link.target,apk.toURI().toString(),"/root/projects/project/app (1)+a.apk",
            "file:///root/projects/project/app%20(1)+a.apk","sandbox:/root/projects/project/app (1)+a.apk")) {
            assertEquals(path,apk.canonicalFile,LocalFileLinks.resolve(path,workspace,files))
        }
        val txt=File(workspace,"örnek.txt").apply{writeText("hello")}
        assertEquals(txt.canonicalFile,LocalFileLinks.resolve("örnek.txt#L15",workspace,files))
        assertTrue(LocalFileLinks.isText(txt))
        assertTrue(fileMention.matches("app/build/app-release.apk"))
        assertNull(LocalFileLinks.resolve("content://somewhere",workspace,files))
        assertNull(LocalFileLinks.resolve(File(files,"studio-v1.json").apply{writeText("{}")}.path,workspace,files))
    }
}
