package com.antigravity.mobile

import com.antigravity.mobile.data.BridgeClient
import com.antigravity.mobile.data.CommandsResponse
import com.antigravity.mobile.data.ConfigResponse
import com.antigravity.mobile.data.QuotaAndModelsResponse
import com.antigravity.mobile.runtime.EmbeddedAgyRuntime
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BridgeClientTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun buildConfigPatch_containsAllRequestedConfigFields() {
        val patch = BridgeClient.buildConfigPatch(
            agentMode = "plan",
            toolPermission = "request-review",
            effort = "high",
            enableTerminalSandbox = true,
            useG1Credits = true,
            trustedWorkspaces = listOf("/sdcard/projects"),
            allowRules = listOf("command(device-ctl)"),
            denyRules = listOf("command(rm -rf)"),
        )
        val raw = patch.toString()
        assertTrue(raw.contains("\"agentMode\":\"plan\""))
        assertTrue(raw.contains("\"toolPermission\":\"request-review\""))
        assertTrue(raw.contains("\"effort\":\"high\""))
        assertTrue(raw.contains("\"enableTerminalSandbox\":true"))
        assertTrue(raw.contains("\"useG1Credits\":true"))
        assertTrue(raw.contains("command(device-ctl)"))
        assertTrue(raw.contains("command(rm -rf)"))
    }

    @Test
    fun parseModelsCliOutput_extractsStandaloneModelsCleanly() {
        val sample = """
            ERROR: logging before google.Init: Initialized Android local timezone
            gemini-4-neon-high             Gemini 4 Neon (High)
            gemini-4-hydrogen-xhigh        Gemini 4 Hydrogen (XHigh)
            claude-sonnet-5-5-high         Claude Sonnet 5.5 (High)
        """.trimIndent()
        val parsed = EmbeddedAgyRuntime.parseModelsCliOutput(sample)
        assertEquals(3, parsed.size)
        assertEquals("gemini-4-neon-high", parsed[0].id)
        assertEquals("Gemini 4 Neon (High)", parsed[0].label)
        assertEquals("claude-sonnet-5-5-high", parsed[2].id)
    }

    @Test
    fun builtinSlashCommands_coverConfigModelsUsageAndLogin() {
        val names = EmbeddedAgyRuntime.BUILTIN_SLASH_COMMANDS.map { it.command }
        assertTrue(names.contains("/config"))
        assertTrue(names.contains("/model"))
        assertTrue(names.contains("/usage"))
        assertTrue(names.contains("/credits"))
        assertTrue(names.contains("/plan"))
        assertTrue(names.contains("/compact"))
        assertTrue(names.contains("/login"))
    }

    @Test
    fun parseQuotaAndConfigResponses() {
        val sample = """
            {
              "source": "embedded_agy",
              "user": { "name": "Sencer", "email": "test@example.com", "planName": "Pro" },
              "credits": { "availablePromptCredits": 500, "availableFlowCredits": 100 },
              "models": [
                {
                  "id": "gemini-4-neon-high",
                  "label": "Gemini 4 Neon (High)",
                  "remainingFraction": 0.85,
                  "resetTime": "2026-12-02T19:32:54Z"
                }
              ]
            }
        """.trimIndent()
        val parsed = json.decodeFromString<QuotaAndModelsResponse>(sample)
        assertEquals("Pro", parsed.user.planName)
        assertEquals(500, parsed.credits.availablePromptCredits)

        val cfgJson = """
            {"settings":{"agentMode":"auto","toolPermission":"always-proceed","useG1Credits":true}}
        """.trimIndent()
        val cfg = json.decodeFromString<ConfigResponse>(cfgJson)
        assertEquals("auto", cfg.settings.agentMode)
        assertTrue(cfg.settings.useG1Credits)

        val cmdJson = """
            {"commands":[{"command":"/config","category":"Ayarlar","description":"Settings","uiAction":"open_config","hasArgs":false}]}
        """.trimIndent()
        val cmds = json.decodeFromString<CommandsResponse>(cmdJson)
        assertEquals("/config", cmds.commands.first().command)
    }
}
