package com.modelstudio.mobile

import com.modelstudio.mobile.data.*
import com.modelstudio.mobile.runtime.*
import com.modelstudio.mobile.studio.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class StudioDefaultsTest {
    @Test fun firstLaunchAndUpgradeKeepProfilesSeparate() {
        assertTrue(needsAccessSetup(null, false))
        assertFalse(needsAccessSetup(null, true))
        assertTrue(needsAccessSetup(true, true))
        assertFalse(needsAccessSetup(false, false))
        val prior = com.modelstudio.mobile.studio.studioJson.decodeFromString<WorkspaceContextStore>(
            """{"remoteControlEnabled":true,"defaultModelId":"saved"}""")
        AccessPreset.entries.forEach { preset ->
            val stored = preset.store(prior)
            assertEquals("saved",stored.defaultModelId)
            val cfg = withAgentDefaults(preset.config())
            assertEquals(preset.agy,cfg.getValue("agentMode").jsonPrimitive.content)
            assertEquals(preset.tools,cfg.getValue("toolPermission").jsonPrimitive.content)
            assertEquals(preset == AccessPreset.WIDE,cfg.getValue("allowNonWorkspaceAccess").jsonPrimitive.boolean)
            val room = newTeamRoom("first","project",stored.defaultTeamMode)
            assertFalse(room.paid)
            when (preset) {
                AccessPreset.LIMITED -> {
                    assertFalse(room.team)
                    assertEquals("read-only",stored.codexSandboxMode)
                    assertEquals("plan",stored.claudePermissionMode)
                    assertEquals("plan",stored.openCodeMode)
                    assertEquals("deny",cfg.getValue("internetAccess").jsonPrimitive.content)
                }
                AccessPreset.BALANCED -> {
                    assertEquals(Delegation.ASK,room.mode)
                    assertEquals("workspace-write",stored.codexSandboxMode)
                    assertEquals("acceptEdits",stored.claudePermissionMode)
                }
                AccessPreset.WIDE -> assertEquals(Delegation.AUTO,room.mode)
            }
        }
    }

    @Test fun openCodeRoutesVariantAndHonorsPermissions() {
        val request = teamRequest("OpenCode model=opencode/deepseek-v4.1-flash-free effort=high; Codex model=gpt-6", Agent.OPENCODE)
        assertEquals(OPEN_CODE_DEFAULT, request.model)
        val args = openCodeArgs(request.model,"auto",request.effort)
        assertTrue("--auto" in args)
        assertEquals("high", args[args.indexOf("--variant")+1])
        assertEquals(OPEN_CODE_DEFAULT,args[args.indexOf("--model")+1])
        assertTrue("--auto" !in openCodeArgs(request.model,"build",null))
        assertTrue("plan" in openCodeArgs(request.model,null,null))
        assertTrue("plan" in openCodeArgs(request.model,"unknown",null))
        assertTrue(runCatching { openCodeArgs("x/y;ls","auto",null) }.isFailure)
        val answer = openCodeAnswer("""
            {"type":"reasoning","part":{"text":"internal"}}
            {"type":"text","part":{"text":"STUDIO_READY"}}
            {"type":"step_finish","part":{"tokens":{"total":8305}}}
        """.trimIndent())
        assertEquals("STUDIO_READY", answer.text)
        assertEquals(8305L,answer.tokens)
        assertTrue(runCatching { openCodeAnswer("""{"type":"error","error":{"data":{"message":"offline"}}}""") }.isFailure)
        assertEquals("bin/opencode",packages.getValue(Agent.OPENCODE).entries["package/bin/opencode"])
    }

    @Test fun defaultsReachNativeCommands() {
        val defaults = WorkspaceContextStore()
        val agy = withAgentDefaults(JsonObject(emptyMap()))
        assertEquals("always-proceed", agy["toolPermission"]?.jsonPrimitive?.content)
        assertTrue(agy.getValue("allowNonWorkspaceAccess").jsonPrimitive.boolean)
        assertEquals("allow", agy.getValue("internetAccess").jsonPrimitive.content)
        assertEquals("accept-edits", savedAgyMode(null))
        assertEquals(AntigravitySettings().agentMode, agy.getValue("agentMode").jsonPrimitive.content)
        assertEquals(listOf("--mode","accept-edits"),teamAgyArgs(defaults.defaultAgentMode))
        assertEquals("bypassPermissions",teamClaudeMode(defaults.claudePermissionMode))
        assertTrue(UnifiedProviderParser.buildClaudeCliArgs("",defaults.claudePermissionMode,null).contains("bypassPermissions"))
        assertTrue(teamCodexArgs("",null,defaults.codexSandboxMode).contains("danger-full-access"))
        assertTrue(defaults.orchestratorPolicyEnabled && defaults.orchestratorAutoParallel)
        assertFalse(defaults.orchestratorUseVerifier)
        assertFalse(AntigravitySettings().useG1Credits)
    }

    @Test fun explicitRestrictionsSurviveStartupAndSideQuestions() {
        val prior = Json.parseToJsonElement("""{"toolPermission":"strict","agentMode":"plan","allowNonWorkspaceAccess":false,"internetAccess":"deny","permissions":{"deny":["shell"]},"future":{"test":true}}""").jsonObject
        assertEquals(prior, withAgentDefaults(prior))
        assertEquals("plan", teamAgyArgs("plan").last())
        assertEquals("plan", teamAgyArgs(null).last())
        assertEquals("dontAsk",teamClaudeMode(null))
        assertTrue(teamCodexArgs("",null,"read-only").contains("read-only"))
        assertEquals("plan",teamClaudeMode("plan"))
    }

    @Test fun newRoomsDelegateButOldRoomsAndBudgetsStayUnchanged() {
        val fresh = newTeamRoom("x","sample")
        assertTrue(fresh.team && fresh.mode == Delegation.AUTO)
        assertFalse(fresh.paid)
        assertTrue(fresh.accepts(Agent.CODEX))
        assertFalse(fresh.permits(Profile(enabled=true, api=true)))
        val existing = Json.decodeFromString<Room>("""{"id":"x","project":"sample"}""")
        assertFalse(existing.team)
        assertEquals(Delegation.CONTROLLED,existing.mode)
    }

    @Test fun adbNeedsBothGrantsAndOnlyTargetsThisApp() {
        val cmd = DevicePrivilegeEngine.pcAdbSetup("com.modelstudio.mobile")
        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertEquals(2,cmd.lines().size)
        for (permission in listOf("WRITE_SECURE_SETTINGS","DUMP")) {
            assertTrue(cmd.lines().contains("adb shell pm grant com.modelstudio.mobile android.permission.$permission"))
            assertTrue(manifest.contains("android.permission.$permission\""))
        }
        for (a in listOf(false,true)) for (b in listOf(false,true))
            assertEquals(a && b,DevicePrivilegeEngine.hasPcAdbGrants(a,b))
        assertTrue(runCatching { DevicePrivilegeEngine.pcAdbSetup("bad;command") }.isFailure)
    }

    @Test fun languagesResolveWithPreferenceAndPreserveUntrustedText() {
        assertEquals("zh",UiLanguage.resolve("zh","tr"))
        assertEquals("tr",UiLanguage.resolve(null,"tr"))
        assertEquals("de",UiLanguage.resolve(null,"de"))
        assertEquals("es",UiLanguage.resolve(null,"es"))
        assertEquals("en",UiLanguage.resolve(null,"it"))
        assertEquals("zh",UiLanguage.resolve(null,"zh"))
        assertEquals("文件{0}.pdf · {1}",renderUi("{1} · {0}",arrayOf("{1}","文件{0}.pdf")))
    }

    @Test fun catalogsCoverLiteralsAndPreserveTemplateSlots() {
        val slots = Regex("""\{\d+}""")
        fun keys(s:String) = slots.findAll(s).map { it.value }.sorted().toList()
        fun catalog(language: String) = Json.parseToJsonElement(File("src/main/assets/i18n/$language.json").readText()).jsonObject
        val en = catalog("en")
        val zh = catalog("zh")
        assertEquals(en.keys,zh.keys)
        for (dictionary in listOf(en,zh)) {
            dictionary.forEach { (source,result) ->
                val translated = result.jsonPrimitive.content
                assertTrue(source,translated.isNotBlank())
                assertEquals(source,keys(source),keys(translated))
                assertEquals(source,source.count { it == '\n' },translated.count { it == '\n' })
            }
        }
        assertEquals("Settings",en.getValue("Ayarlar").jsonPrimitive.content)
        assertEquals("设置",zh.getValue("Ayarlar").jsonPrimitive.content)
        val literal = Regex("uiText\\((\"(?:[^\"\\\\]|\\\\.)*\")")
        File("src/main/java").walkTopDown().filter { it.extension == "kt" }.forEach { file ->
            literal.findAll(file.readText()).forEach { match ->
                val key = Json.decodeFromString<String>(match.groupValues[1])
                assertTrue("${file.name}: $key",key in en)
            }
        }
    }

    @Test fun malformedCatalogAndPlaceholdersDoNotCrash() {
        assertTrue(parseCatalog("[").isEmpty())
        assertEquals(mapOf("valid" to "ok"),parseCatalog("""{"valid":"ok","bad":[],"other":false}"""))
        assertEquals("ok {1} {999999999999}",renderUi("{0} {1} {999999999999}",arrayOf("ok")))
    }
}
