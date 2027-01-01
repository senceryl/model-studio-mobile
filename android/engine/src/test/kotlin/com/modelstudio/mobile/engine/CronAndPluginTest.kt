package com.modelstudio.mobile.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset
import java.time.ZonedDateTime

class CronAndPluginTest {
    @Test
    fun cronParsesWildcardsAndAliases() {
        assertEquals((0..59).toSet(), CronExpression.parse("* * * * *").minutes)
        assertEquals(setOf(0), CronExpression.parse("@hourly").minutes)
        assertEquals((0..23).toSet(), CronExpression.parse("@hourly").hours)
        assertEquals(setOf(0), CronExpression.parse("@daily").hours)
        assertEquals(setOf(0), CronExpression.parse("@weekly").daysOfWeek)
        assertEquals(setOf(1), CronExpression.parse("@monthly").daysOfMonth)
    }

    @Test
    fun cronParsesStepsRangesAndLists() {
        val expr = CronExpression.parse("*/15 9-17 1,15 * 1-5")
        assertEquals(setOf(0, 15, 30, 45), expr.minutes)
        assertEquals((9..17).toSet(), expr.hours)
        assertEquals(setOf(1, 15), expr.daysOfMonth)
        assertEquals(setOf(1, 2, 3, 4, 5), expr.daysOfWeek)
    }

    @Test
    fun cronTreatsSundaySevenAsZero() {
        val expr = CronExpression.parse("30 8 * * 7")
        assertEquals(setOf(0), expr.daysOfWeek)
        val sunday = ZonedDateTime.of(2026, 12, 27, 8, 30, 0, 0, ZoneOffset.UTC)
        assertTrue(expr.matches(sunday))
        assertFalse(expr.matches(sunday.plusDays(1)))
    }

    @Test
    fun cronComputesNextTriggerStrictlyAfterBaseTime() {
        val expr = CronExpression.parse("0 9 * * *")
        val base = ZonedDateTime.of(2026, 12, 30, 9, 0, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()
        val next = expr.nextTriggerAfter(base, ZoneOffset.UTC)
        assertNotNull(next)
        val expected = ZonedDateTime.of(2026, 12, 31, 9, 0, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()
        assertEquals(expected, next)
    }

    @Test
    fun cronAdvancesAcrossMonthBoundary() {
        val expr = CronExpression.parse("0 0 1 1 *")
        val dec30 = ZonedDateTime.of(2026, 12, 30, 12, 0, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()
        val next = expr.nextTriggerAfter(dec30, ZoneOffset.UTC)
        val jan1 = ZonedDateTime.of(2027, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()
        assertEquals(jan1, next)
    }

    @Test
    fun cronRejectsMalformedExpressions() {
        val bad = listOf("", "* * *", "60 * * * *", "* 24 * * *", "* * 0 * *", "* * * 13 *", "*/0 * * * *", "5-2 * * * *")
        bad.forEach { assertFalse("Should reject '$it'", CronExpression.isValid(it)) }
    }

    @Test
    fun pluginManifestValidatorAcceptsValidManifest() {
        val manifest = PluginManifest(
            id = "lint-guard",
            name = "Lint Guard",
            version = "1.2.0",
            description = "Runs architecture checks before commit",
            permissions = listOf(PluginPermission.READ_WORKSPACE, PluginPermission.SHELL),
            hooks = listOf(
                HookRule(id = "pre-commit-arch", event = HookEvent.PRE_COMMIT, command = "python3 scripts/check-architecture.py"),
            ),
        )
        assertTrue(PluginManifestValidator.validate(manifest).isEmpty())
    }

    @Test
    fun pluginManifestValidatorRejectsMissingShellPermissionAndBadIds() {
        val manifest = PluginManifest(
            id = "Bad ID!",
            name = "",
            version = "not-semver",
            permissions = listOf(PluginPermission.READ_WORKSPACE),
            hooks = listOf(
                HookRule(id = "dup", event = HookEvent.PRE_TURN, command = "echo hi", timeoutSec = 0),
                HookRule(id = "dup", event = HookEvent.POST_EDIT, command = "", timeoutSec = 999),
            ),
        )
        val issues = PluginManifestValidator.validate(manifest)
        assertTrue(issues.size >= 6)
        assertTrue(issues.any { it.contains("SHELL") })
        assertTrue(issues.any { it.contains("semver") })
        assertTrue(issues.any { it.contains("Duplicate") })
    }

    @Test
    fun handoffCodecRoundTripsAndVerifiesSha256() {
        val payload = HandoffPayload(
            sessionId = "sess-42",
            title = "Refactor ViewModel",
            workspaceName = "model-studio",
            gitBranch = "main",
            gitCommit = "abc1234",
            providerId = "codex",
            modelId = "gpt-5.4",
            effort = "high",
            exportedAtMs = 1_700_000_000_000L,
            messages = listOf(
                HandoffMessage("user", "Inspect architecture", 1_700_000_000_000L),
                HandoffMessage("assistant", "All checks pass.", 1_700_000_001_000L),
            ),
        )
        val encoded = SessionHandoffCodec.encode(payload)
        val decoded = SessionHandoffCodec.decodeAndVerify(encoded)
        assertEquals(payload, decoded)
        assertNotEquals("", SessionHandoffCodec.digest(payload))
    }

    @Test(expected = IllegalArgumentException::class)
    fun handoffCodecRejectsTamperedBundle() {
        val payload = HandoffPayload(
            sessionId = "sess-99",
            title = "Original",
            workspaceName = "demo",
            providerId = "claude",
            exportedAtMs = 1L,
            messages = listOf(HandoffMessage("user", "hello")),
        )
        val encoded = SessionHandoffCodec.encode(payload)
        val tampered = encoded.replace("Original", "Tampered")
        SessionHandoffCodec.decodeAndVerify(tampered)
    }

    @Test(expected = IllegalArgumentException::class)
    fun handoffCodecRejectsUnsupportedSchemaVersion() {
        val payload = HandoffPayload(
            schemaVersion = 99,
            sessionId = "sess-1",
            title = "Future",
            workspaceName = "demo",
            providerId = "agy",
            exportedAtMs = 1L,
            messages = emptyList(),
        )
        SessionHandoffCodec.encode(payload)
    }
}
