package com.antigravity.mobile.runtime

import com.antigravity.mobile.data.ActiveProvider
import com.antigravity.mobile.studio.Delegation
import com.antigravity.mobile.studio.UnifiedProviderParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class WorkModesTest {
    private fun session(json: String) = AgySessionModes.from(Json.parseToJsonElement(json).jsonObject)

    @Test fun providerChoicesAndCommandsUseTheSameIds() {
        assertEquals(ActiveProvider.entries.toSet(),workModes.keys)
        workModes.forEach { (provider,options) ->
            options.forEach { assertEquals(it.id,workModeId(provider,it.id)) }
        }
        assertNull(workModeId(ActiveProvider.CLAUDE,"auto"))
        assertNull(workModeId(ActiveProvider.CODEX,"auto"))
        assertEquals("acceptEdits",workModeId(ActiveProvider.CLAUDE,"accept-edits"))
        assertEquals("auto",workModeId(ActiveProvider.AGY,"otomatik"))
        assertEquals("auto",workModeId(ActiveProvider.TEAM,"auto"))
        assertEquals(Delegation.entries.map { it.name.lowercase() }.toSet() + "off",
            workModes.getValue(ActiveProvider.TEAM).map { it.id }.toSet())
        assertEquals("default",savedAgyMode(""))
        assertEquals("default",savedAgyMode("danger-full-access"))
        assertEquals("default",savedAgyMode("bypassPermissions"))
    }

    @Test fun unsupportedAutoDoesNotSendRpcOrLeavePlanMode() = runBlocking {
        val old = session("""{"modes":{"currentModeId":"plan","availableModes":[{"id":"plan"},{"id":"default"}]}}""")
        val result = applyAgyMode(old,"auto") { fail("unsupported mode sent") }
        assertEquals("plan",result.state.current)
        assertFalse(result.state.supports("auto"))
        assertEquals(AUTO_UNAVAILABLE,result.warning)
    }

    @Test fun supportedAutoRunsOnceAndSurvivesModeRefresh() = runBlocking {
        val old = session("""{"modes":{"currentModeId":"default","availableModes":["default",{"id":"auto"}]}}""")
        val calls = mutableListOf<String>()
        val result = applyAgyMode(old,"auto") { calls.add(it) }
        assertEquals("auto",result.state.current)
        assertNull(result.warning)
        applyAgyMode(result.state,"auto") { calls.add(it) }
        assertEquals(listOf("auto"),calls)
        assertEquals("default",old.current)
    }

    @Test fun refusalIsLocalToThatSessionAndNeverEnablesAnAlternative() = runBlocking {
        val old = session("""{"modes":{"currentModeId":"default"}}""")
        val result = applyAgyMode(old,"auto") { error("Auto mode is unavailable: terminal sandbox") }
        assertFalse(result.state.supports("auto"))
        assertTrue(old.supports("auto"))
        assertEquals("default",result.state.current)
        applyAgyMode(result.state,"auto") { fail("repeated unsupported call") }
        val next = applyAgyMode(result.state,"plan") { assertEquals("plan",it) }
        assertEquals("plan",next.state.current)
        assertTrue(runCatching { applyAgyMode(old,"auto") { error("connection lost") } }.isFailure)
        assertTrue(runCatching { applyAgyMode(old,"auto") { throw CancellationException() } }.exceptionOrNull() is CancellationException)
    }

    @Test fun cliModesAreEnforcedOnNewAndResumedConversations() {
        for (sid in listOf(null,"session-a")) {
            for (mode in workModes.getValue(ActiveProvider.CODEX)) {
                val args=UnifiedProviderParser.buildCodexCliArgs("model","",mode.id,sid)
                assertTrue(args.contains("sandbox_mode=\"${mode.id}\""))
                if (mode.id != "danger-full-access") assertFalse(args.any { "danger-full-access" in it })
            }
            val unknown = UnifiedProviderParser.buildCodexCliArgs("model","","invalid",sid)
            assertTrue(unknown.contains("sandbox_mode=\"read-only\""))
            for (mode in workModes.getValue(ActiveProvider.CLAUDE)) {
                val args=UnifiedProviderParser.buildClaudeCliArgs("model",mode.id,sid)
                assertEquals(mode.id,args[args.indexOf("--permission-mode")+1])
            }
        }
    }
}
