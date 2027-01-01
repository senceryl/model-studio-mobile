package com.modelstudio.mobile

import com.modelstudio.mobile.data.ModelQuotaItem
import com.modelstudio.mobile.data.asBooleanOrNull
import com.modelstudio.mobile.data.asDoubleOrNull
import com.modelstudio.mobile.data.asFirstNonBlankString
import com.modelstudio.mobile.data.asIntOrNull
import com.modelstudio.mobile.data.asStringList
import com.modelstudio.mobile.data.asStringOrNull
import com.modelstudio.mobile.runtime.CloudCodeQuotaClient
import com.modelstudio.mobile.runtime.StudioRuntime
import com.modelstudio.mobile.runtime.EmbeddedTermuxManager
import com.modelstudio.mobile.runtime.ResilientDnsResolver
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class QuotaAndHistoryTest {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @Test
    fun synthesizesGeminiGroupAndEnforcesExhaustedClaudeWeeklyCap() {
        val summaryJson = json.parseToJsonElement(
            """
            {
              "groups": [
                {
                  "displayName": "Claude and GPT models",
                  "description": "Models within this group: Claude Opus 5.5, Claude Sonnet 5.5",
                  "buckets": [
                    {"bucketId": "3p-weekly", "window": "weekly", "remainingFraction": 0, "resetTime": "2026-12-03T17:18:51Z"},
                    {"bucketId": "3p-5h", "window": "5h", "disabled": true, "remainingFraction": 1}
                  ]
                }
              ]
            }
            """.trimIndent()
        ).jsonObject

        val modelsJson = json.parseToJsonElement(
            """
            {
              "models": {
                "gemini-3-flash": {
                  "displayName": "Gemini 3 Flash",
                  "quotaInfo": {"remainingFraction": 0.1455, "resetTime": "2026-12-02T19:32:54Z"}
                },
                "claude-opus-5-5-high": {
                  "displayName": "Claude Opus 5.5 (High)",
                  "quotaInfo": {"remainingFraction": 1, "resetTime": "2026-12-02T22:30:59Z"}
                }
              }
            }
            """.trimIndent()
        ).jsonObject

        val codeAssistJson = json.parseToJsonElement(
            """{"paidTier":{"id":"g1-pro-tier","name":"Google AI Pro"}}"""
        ).jsonObject

        val existing = listOf(
            ModelQuotaItem(id = "gemini-4-neon-high", label = "Gemini 4 Neon (High)"),
            ModelQuotaItem(id = "claude-opus-5-5-high", label = "Claude Opus 5.5 (High)"),
        )

        val client = CloudCodeQuotaClient(File("/tmp"), ResilientDnsResolver())
        val resp = client.parseQuotaResponses(summaryJson, modelsJson, codeAssistJson, "dev@example.com", existing)

        assertEquals(2, resp.groups.size)
        assertEquals("Gemini Modelleri", resp.groups[0].displayName)
        assertEquals(0.1455, resp.groups[0].buckets.first().remainingFraction ?: -1.0, 0.0001)
        assertEquals("Claude and GPT models", resp.groups[1].displayName)

        val gemModel = resp.models.first { it.id == "gemini-4-neon-high" }
        val claudeModel = resp.models.first { it.id == "claude-opus-5-5-high" }
        assertEquals(0.1455, gemModel.remainingFraction ?: -1.0, 0.0001)
        assertEquals(0.0, claudeModel.remainingFraction ?: -1.0, 0.0001)
        assertEquals("2026-12-03T17:18:51Z", claudeModel.resetTime)
    }

    @Test
    fun augmentsWeeklyOnlyGeminiGroupWithLive5hBucketAndFullUnusedModels() {
        val summaryJson = json.parseToJsonElement(
            """
            {
              "groups": [
                {
                  "displayName": "Gemini models",
                  "description": "Gemini 4 & 3",
                  "buckets": [
                    {"bucketId": "gem-weekly", "window": "7-day", "remainingFraction": 0.72, "resetTime": "2026-12-08T10:00:00Z"}
                  ]
                }
              ],
              "modelAvailabilities": {
                "gemini-4-neon-high": {"state": "MODEL_AVAILABILITY_STATE_HIGH_TRAFFIC", "explanation": "Busy"}
              },
              "bankedResets": [
                {"resetId": "reset-1", "displayLabel": "Bonus Reset", "claimable": true, "remainingCount": 2}
              ]
            }
            """.trimIndent()
        ).jsonObject

        // Note: resetTime intentionally omitted when model is at 100%, and placeholder key used!
        val modelsJson = json.parseToJsonElement(
            """
            {
              "models": {
                "MODEL_PLACEHOLDER_NEON": {
                  "displayName": "Gemini 4 Neon",
                  "quotaInfo": {"remainingFraction": 1.0}
                }
              }
            }
            """.trimIndent()
        ).jsonObject

        val userQuotaJson = json.parseToJsonElement(
            """
            {
              "buckets": [
                {"modelId": "gemini-4-neon-high", "remainingFraction": 0.65, "resetTime": "2026-12-02T23:45:00Z"}
              ]
            }
            """.trimIndent()
        ).jsonObject

        val codeAssistJson = json.parseToJsonElement(
            """
            {
              "paidTier": {
                "id": "g1-pro-tier",
                "name": "Google AI Pro",
                "availableCredits": [
                  {"creditType": "GOOGLE_ONE_AI", "creditAmount": "2500", "minimumUsableCreditAmount": "10"}
                ]
              }
            }
            """.trimIndent()
        ).jsonObject

        val existing = listOf(
            ModelQuotaItem(id = "gemini-4-neon-high", label = "Gemini 4 Neon (High)"),
        )

        val client = CloudCodeQuotaClient(File("/tmp"), ResilientDnsResolver())
        val resp = client.parseQuotaResponses(
            summaryJson = summaryJson,
            modelsJson = modelsJson,
            codeAssistJson = codeAssistJson,
            savedEmail = "dev@example.com",
            existingModels = existing,
            userQuotaJson = userQuotaJson,
        )

        assertEquals(1, resp.groups.size)
        val gemBuckets = resp.groups.first().buckets
        // Must contain BOTH 5h (synthesized from live quota) AND weekly (normalized from "7-day")!
        assertEquals(2, gemBuckets.size)
        assertEquals("5h", gemBuckets[0].window)
        assertEquals("5 Saatlik Limit", gemBuckets[0].windowLabel)
        assertEquals(0.65, gemBuckets[0].remainingFraction ?: -1.0, 0.0001)
        assertFalse(gemBuckets[0].disabled)
        assertEquals("weekly", gemBuckets[1].window)
        assertEquals("Haftalık Limit", gemBuckets[1].windowLabel)
        assertEquals(0.72, gemBuckets[1].remainingFraction ?: -1.0, 0.0001)

        // Credits, banked resets, availability & per-model dual windows
        assertEquals(2500L, resp.credits.googleOneAiCredits)
        assertEquals(1, resp.bankedResets.size)
        assertTrue(resp.bankedResets.first().claimable)
        val model = resp.models.first()
        assertEquals(0.65, model.shortTermFraction ?: -1.0, 0.0001)
        assertEquals(0.72, model.weeklyFraction ?: -1.0, 0.0001)
        assertEquals(0.65, model.remainingFraction ?: -1.0, 0.0001)
        assertTrue(model.availabilityState.contains("HIGH_TRAFFIC"))
    }

    @Test
    fun parsesTopLevelBucketsAndNonStandardWindowLabels() {
        val summaryJson = json.parseToJsonElement(
            """
            {
              "buckets": [
                {"bucketId": "gemini-rolling-5hr", "refreshWindowLabel": "5 hours", "remainingFraction": 0.42},
                {"bucketId": "gemini-week", "window": "weekly", "remainingFraction": 0.88},
                {"bucketId": "3p-daily", "window": "24h", "remainingFraction": 0.55}
              ]
            }
            """.trimIndent()
        ).jsonObject

        val client = CloudCodeQuotaClient(File("/tmp"), ResilientDnsResolver())
        val resp = client.parseQuotaResponses(summaryJson, null, null, "dev@example.com", emptyList())

        val gemGroup = resp.groups.firstOrNull { it.displayName.contains("Gemini") }
        val thirdPartyGroup = resp.groups.firstOrNull { it.displayName.contains("Claude") }
        assertNotNull(gemGroup)
        assertNotNull(thirdPartyGroup)
        assertEquals(2, gemGroup!!.buckets.size)
        assertEquals("5h", gemGroup.buckets[0].window)
        assertEquals("weekly", gemGroup.buckets[1].window)
        assertEquals("daily", thirdPartyGroup!!.buckets.first().window)
    }

    @Test
    fun parsesTranscriptLinesIntoUserAndAssistantHistory() {
        val lines = listOf(
            """{"step_index":0,"source":"USER_EXPLICIT","type":"USER_INPUT","content":"<USER_REQUEST>\nMerhaba dünya\n</USER_REQUEST>\n<ADDITIONAL_METADATA>\nnow\n</ADDITIONAL_METADATA>"}""",
            """{"step_index":1,"source":"MODEL","type":"PLANNER_RESPONSE","thinking":"private","thinking_summary":"Kontrol ediyorum","tool_calls":[{"name":"run_command","args":{"toolSummary":"\"List files\""}}]}""",
            """{"step_index":2,"source":"MODEL","type":"GENERIC","content":"output"}""",
            """{"step_index":3,"source":"MODEL","type":"PLANNER_RESPONSE","reasoning_summary":"Tamamdır","content":"Dosyaları listeledim."}""",
            """{"step_index":4,"source":"USER_EXPLICIT","type":"USER_INPUT","content":"<USER_REQUEST>\nTeşekkürler\n</USER_REQUEST>"}""",
            """{"step_index":5,"source":"MODEL","type":"PLANNER_RESPONSE","content":"Rica ederim!"}""",
        )

        val msgs = StudioRuntime.parseTranscriptLines(lines.asSequence())
        assertEquals(4, msgs.size)
        assertEquals("user", msgs[0].role)
        assertEquals("Merhaba dünya", msgs[0].text)

        assertEquals("assistant", msgs[1].role)
        assertEquals("Dosyaları listeledim.", msgs[1].text)
        assertTrue(msgs[1].thinkingText.isBlank())
        assertFalse(msgs[1].steps.single().summary.contains("private"))
        assertTrue(msgs[1].steps.single().summary.contains("Kontrol ediyorum"))
        assertTrue(msgs[1].steps.single().summary.contains("Tamamdır"))
        assertEquals(1, msgs[1].tools.size)
        assertEquals("run_command: List files", msgs[1].tools.first().title)

        assertEquals("user", msgs[2].role)
        assertEquals("Teşekkürler", msgs[2].text)
        assertEquals("assistant", msgs[3].role)
        assertEquals("Rica ederim!", msgs[3].text)
    }

    @Test
    fun generatesIsolatedPRootTermuxWrapperScriptWithoutNullPath() {
        val script = EmbeddedTermuxManager.buildTermuxWrapperScript(
            prootBinPath = "/data/app/pkg/lib/arm64/libproot.so",
            prootLoaderPath = "/data/app/pkg/lib/arm64/libproot_loader.so",
            prootLibDirPath = "/data/user/0/com.modelstudio.mobile/files/termux/proot_lib",
            rootfsDirPath = "/data/user/0/com.modelstudio.mobile/files/termux/rootfs",
            usrDirPath = "/data/user/0/com.modelstudio.mobile/files/termux/usr",
            homeDirPath = "/data/user/0/com.modelstudio.mobile/files/home",
            tmpDirPath = "/data/user/0/com.modelstudio.mobile/files/termux/tmp",
            binDirPath = "/data/user/0/com.modelstudio.mobile/files/bin",
            appDataDirPath = "/data/user/0/com.modelstudio.mobile",
            packageName = "com.modelstudio.mobile",
            nativeLibDirPath = "/data/app/pkg/lib/arm64",
            readyFilePath = "/data/user/0/com.modelstudio.mobile/files/termux/.bootstrap_ready_v2",
            extractingFilePath = "/data/user/0/com.modelstudio.mobile/files/termux/.bootstrap_extracting",
            hostSystemBinds = listOf("/system", "/dev", "/proc", "/sys", "/apex"),
        )

        assertTrue(script.startsWith("#!/system/bin/sh\n"))
        assertTrue(script.contains("-r \"\$ROOTFS_DIR\""))
        assertTrue(script.contains("export PATH="))
        assertTrue(script.contains("/data/data/com.termux/files/usr"))
        assertTrue(script.contains("/data/user/0/com.termux/files/usr"))
        assertTrue(script.contains("--coreutils-prog=env"))
        assertTrue(script.contains("AGY_IN_TERMUX_PROOT"))
    }

    @Test
    fun groupsModelVariantsByTierInsteadOfSeparateCards() {
        val raw = listOf(
            ModelQuotaItem(id = "gemini-4-neon-high", label = "Gemini 4 Neon (High)"),
            ModelQuotaItem(id = "gemini-4-neon-low", label = "Gemini 4 Neon (Low)"),
            ModelQuotaItem(id = "gemini-4-neon-medium", label = "Gemini 4 Neon (Medium)"),
            ModelQuotaItem(id = "claude-opus-5-5-high", label = "Claude Opus 5.5 (High)"),
            ModelQuotaItem(id = "claude-opus-5-5-low", label = "Claude Opus 5.5 (Low)"),
            ModelQuotaItem(id = "gemini-3-flash", label = "Gemini 3 Flash"),
        )
        val groups = CloudCodeQuotaClient.groupModelsByFamily(raw)
        assertEquals(3, groups.size)

        val neon = groups[0]
        assertEquals("Gemini 4 Neon", neon.baseName)
        assertEquals(listOf("Low", "Medium", "High"), neon.variants.map { it.tierLabel })

        val claude = groups[1]
        assertEquals("Claude Opus 5.5", claude.baseName)
        assertEquals(listOf("Low", "High"), claude.variants.map { it.tierLabel })

        val flash = groups[2]
        assertEquals("Gemini 3 Flash", flash.baseName)
        assertEquals(1, flash.variants.size)
    }

    @Test
    fun infersWeeklyVsFiveHourWindowFromResetTimeWhenLabelMissing() {
        val in3h = java.time.Instant.now().plusSeconds(3 * 3600).toString()
        val in4d = java.time.Instant.now().plusSeconds(4 * 86400).toString()
        val (w5h, l5h) = CloudCodeQuotaClient.normalizeBucketWindow("", "b1", "", in3h)
        val (wWk, lWk) = CloudCodeQuotaClient.normalizeBucketWindow("", "b2", "", in4d)
        assertEquals("5h", w5h)
        assertEquals("5 Saatlik Limit", l5h)
        assertEquals("weekly", wWk)
        assertEquals("Haftalık Limit", lWk)
    }

    @Test
    fun parsesTieredModelIdsAndFormatsConcreteModelLabels() {
        assertEquals("Gemini 4 Hydrogen (Extra High)", CloudCodeQuotaClient.formatModelIdForDisplay("gemini-4-hydrogen-xhigh"))
        assertEquals("Gemini 4 Hydrogen (High)", CloudCodeQuotaClient.formatModelIdForDisplay("gemini-4-hydrogen-high"))
        assertEquals("Gemini 4 Neon (Extra High)", CloudCodeQuotaClient.formatModelIdForDisplay("gemini-4-neon-xhigh"))
        assertEquals("Claude Sonnet 5.5 (High)", CloudCodeQuotaClient.formatModelIdForDisplay("claude-sonnet-5-5-high"))

        val client = CloudCodeQuotaClient(
            cliDir = java.io.File("."),
            dnsResolver = com.modelstudio.mobile.runtime.ResilientDnsResolver(),
        )
        val modelsJson = Json.parseToJsonElement(
            """
            {
              "models": {
                "gemini-4-hydrogen-high": { "displayName": "Gemini 4 Hydrogen (High)" },
                "gemini-3.8-flash-high": { "displayName": "Gemini 3.8 Flash (High)" },
                "gemini-3.1-flash-lite": { "displayName": "Gemini 3.1 Flash Lite" }
              },
              "tieredModelIds": {
                "pro": "gemini-4-hydrogen-high",
                "flash": "gemini-3.8-flash-high",
                "flashLite": "gemini-3.1-flash-lite"
              }
            }
            """.trimIndent()
        ).jsonObject

        val parsed = client.parseQuotaResponses(
            summaryJson = null,
            modelsJson = modelsJson,
            codeAssistJson = null,
            savedEmail = "user@example.com",
            existingModels = emptyList(),
        )
        assertEquals("gemini-4-hydrogen-high", parsed.tieredModels.proId)
        assertEquals("Gemini 4 Hydrogen (High)", parsed.tieredModels.proLabel)
        assertEquals("gemini-3.8-flash-high", parsed.tieredModels.flashId)
        assertEquals("Gemini 3.8 Flash (High)", parsed.tieredModels.flashLabel)
        assertEquals("gemini-3.1-flash-lite", parsed.tieredModels.flashLiteId)
        assertEquals("Gemini 3.1 Flash Lite", parsed.tieredModels.flashLiteLabel)
    }

    @Test
    fun parseQuotaResponsesHandlesJsonArrayTieredModelIdsAndMalformedNodesWithoutCrashing() {
        val client = CloudCodeQuotaClient(
            cliDir = java.io.File("."),
            dnsResolver = com.modelstudio.mobile.runtime.ResilientDnsResolver(),
        )
        val modelsJson = Json.parseToJsonElement(
            """
            {
              "models": {
                "gemini-4-hydrogen-high": { "displayName": "Gemini 4 Hydrogen (High)" },
                "gemini-3.8-flash-high": { "displayName": "Gemini 3.8 Flash (High)" }
              },
              "tieredModelIds": {
                "pro": ["gemini-4-hydrogen-high", "gemini-3.1-pro-high"],
                "flash": ["gemini-3.8-flash-high"],
                "flashLite": []
              }
            }
            """.trimIndent()
        ).jsonObject

        val summaryJson = Json.parseToJsonElement(
            """
            {
              "groups": [
                {
                  "displayName": "Gemini Modelleri",
                  "buckets": [
                    { "bucketId": "g-5h", "window": "5h", "remainingFraction": 0.85 },
                    { "bucketId": "bad-bucket", "window": ["unexpected-array"], "remainingFraction": "not-a-number" }
                  ]
                }
              ],
              "bankedResets": [
                { "resetId": ["not-a-string"], "displayLabel": "ignored" },
                { "resetId": "r-1", "displayLabel": "Bonus", "claimable": true, "bucketIds": ["g-5h", {"nested":"ignored"}] }
              ]
            }
            """.trimIndent()
        ).jsonObject

        val parsed = client.parseQuotaResponses(
            summaryJson = summaryJson,
            modelsJson = modelsJson,
            codeAssistJson = null,
            savedEmail = "user@example.com",
            existingModels = emptyList(),
        )
        assertEquals("gemini-4-hydrogen-high", parsed.tieredModels.proId)
        assertEquals("Gemini 4 Hydrogen (High)", parsed.tieredModels.proLabel)
        assertEquals("gemini-3.8-flash-high", parsed.tieredModels.flashId)
        assertEquals("Gemini 3.8 Flash (High)", parsed.tieredModels.flashLabel)
        assertEquals("", parsed.tieredModels.flashLiteId)
        assertEquals(1, parsed.bankedResets.size)
        assertEquals("r-1", parsed.bankedResets.first().resetId)

        // Direct JsonSafe helper checks on unexpected types
        val arr = Json.parseToJsonElement("""["a", "b"]""")
        val obj = Json.parseToJsonElement("""{"id": "x-1"}""")
        val nul = Json.parseToJsonElement("""null""")
        assertNull(arr.asStringOrNull())
        assertNull(arr.asIntOrNull())
        assertNull(arr.asDoubleOrNull())
        assertNull(arr.asBooleanOrNull())
        assertNull(nul.asStringOrNull())
        assertEquals("a", arr.asFirstNonBlankString())
        assertEquals(listOf("a", "b"), arr.asStringList())
        assertEquals("x-1", obj.asFirstNonBlankString())
    }

    @Test
    fun keepsWeeklyAndFiveHourModelLimitsStrictlySeparated() {
        val client = CloudCodeQuotaClient(
            cliDir = File("."),
            dnsResolver = ResilientDnsResolver(),
        )
        val in25Min = java.time.Instant.now().plusSeconds(25 * 60).toString()
        val in4Days = java.time.Instant.now().plusSeconds(4 * 86400).toString()

        val (wShort, _) = CloudCodeQuotaClient.normalizeBucketWindow("", "b-short", "", in25Min)
        assertEquals("5h", wShort)

        val modelsJson = json.parseToJsonElement(
            """
            {
              "models": {
                "gemini-4-neon-high": {
                  "displayName": "Gemini 4 Neon (High)",
                  "quotaInfo": { "remainingFraction": 0.65, "resetTime": "$in4Days" }
                }
              }
            }
            """.trimIndent()
        ).jsonObject

        val userQuotaJson = json.parseToJsonElement(
            """
            {
              "buckets": [
                { "modelId": "gemini-4-neon-high", "remainingFraction": 0.90, "resetTime": "$in25Min" }
              ]
            }
            """.trimIndent()
        ).jsonObject

        val parsed = client.parseQuotaResponses(
            summaryJson = null,
            modelsJson = modelsJson,
            codeAssistJson = null,
            savedEmail = "user@example.com",
            existingModels = emptyList(),
            userQuotaJson = userQuotaJson,
        )
        val neon = parsed.models.first()
        assertEquals(0.90, neon.shortTermFraction ?: -1.0, 0.001)
        assertEquals(0.65, neon.weeklyFraction ?: -1.0, 0.001)
        assertNotNull(parsed.groups.firstOrNull()?.buckets?.firstOrNull { it.window == "5h" })
        assertNotNull(parsed.groups.firstOrNull()?.buckets?.firstOrNull { it.window == "weekly" })
    }
}
