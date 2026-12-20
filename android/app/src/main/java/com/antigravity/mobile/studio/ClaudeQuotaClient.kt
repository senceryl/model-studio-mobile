package com.antigravity.mobile.studio

import com.antigravity.mobile.uiText

import com.antigravity.mobile.data.ActiveProvider
import com.antigravity.mobile.data.ProviderQuotaState
import com.antigravity.mobile.data.QuotaBucket
import com.antigravity.mobile.data.QuotaGroupSummary
import com.antigravity.mobile.data.asJsonObjectOrNull
import com.antigravity.mobile.data.asStringOrNull
import okhttp3.Headers
import java.io.File
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

internal data class ApiRateLimitSnapshot(
    val requestsRemaining: Long? = null,
    val requestsLimit: Long? = null,
    val requestsReset: String? = null,
    val tokensRemaining: Long? = null,
    val tokensLimit: Long? = null,
    val tokensReset: String? = null,
    val updatedAtMs: Long = 0L,
)

internal object ApiRateLimitStore {
    private val latestByAgent = ConcurrentHashMap<Agent, ApiRateLimitSnapshot>()

    fun record(agent: Agent, headers: Headers) {
        val snap = when (agent) {
            Agent.CLAUDE -> parseAnthropicHeaders(headers)
            Agent.CODEX -> parseOpenAiHeaders(headers)
            Agent.AGY, Agent.OPENCODE -> null
        } ?: return
        latestByAgent[agent] = snap
    }

    fun get(agent: Agent): ApiRateLimitSnapshot? = latestByAgent[agent]

    fun clear(agent: Agent) {
        latestByAgent.remove(agent)
    }

    internal fun parseAnthropicHeaders(headers: Headers): ApiRateLimitSnapshot? {
        val reqRem = headers["anthropic-ratelimit-requests-remaining"]?.trim()?.toLongOrNull()
        val reqLim = headers["anthropic-ratelimit-requests-limit"]?.trim()?.toLongOrNull()
        val reqReset = headers["anthropic-ratelimit-requests-reset"]?.trim()?.takeIf { it.isNotBlank() }
        val tokRem = headers["anthropic-ratelimit-tokens-remaining"]?.trim()?.toLongOrNull()
            ?: headers["anthropic-ratelimit-input-tokens-remaining"]?.trim()?.toLongOrNull()
        val tokLim = headers["anthropic-ratelimit-tokens-limit"]?.trim()?.toLongOrNull()
            ?: headers["anthropic-ratelimit-input-tokens-limit"]?.trim()?.toLongOrNull()
        val tokReset = headers["anthropic-ratelimit-tokens-reset"]?.trim()?.takeIf { it.isNotBlank() }
            ?: headers["anthropic-ratelimit-input-tokens-reset"]?.trim()?.takeIf { it.isNotBlank() }
        if (reqRem == null && reqLim == null && tokRem == null && tokLim == null) return null
        return ApiRateLimitSnapshot(
            requestsRemaining = reqRem,
            requestsLimit = reqLim,
            requestsReset = reqReset,
            tokensRemaining = tokRem,
            tokensLimit = tokLim,
            tokensReset = tokReset,
            updatedAtMs = System.currentTimeMillis(),
        )
    }

    internal fun parseOpenAiHeaders(headers: Headers): ApiRateLimitSnapshot? {
        val reqRem = headers["x-ratelimit-remaining-requests"]?.trim()?.toLongOrNull()
        val reqLim = headers["x-ratelimit-limit-requests"]?.trim()?.toLongOrNull()
        val tokRem = headers["x-ratelimit-remaining-tokens"]?.trim()?.toLongOrNull()
        val tokLim = headers["x-ratelimit-limit-tokens"]?.trim()?.toLongOrNull()
        if (reqRem == null && reqLim == null && tokRem == null && tokLim == null) return null
        return ApiRateLimitSnapshot(
            requestsRemaining = reqRem,
            requestsLimit = reqLim,
            requestsReset = headers["x-ratelimit-reset-requests"]?.trim()?.takeIf { it.isNotBlank() },
            tokensRemaining = tokRem,
            tokensLimit = tokLim,
            tokensReset = headers["x-ratelimit-reset-tokens"]?.trim()?.takeIf { it.isNotBlank() },
            updatedAtMs = System.currentTimeMillis(),
        )
    }

    fun toQuotaGroups(title: String, snap: ApiRateLimitSnapshot?): List<QuotaGroupSummary> {
        if (snap == null) return emptyList()
        val buckets = mutableListOf<QuotaBucket>()
        if (snap.requestsLimit != null && snap.requestsLimit > 0L && snap.requestsRemaining != null) {
            buckets.add(
                QuotaBucket(
                    bucketId = "api-requests",
                    displayName = uiText("İstek Limiti"),
                    description = "${snap.requestsRemaining} / ${snap.requestsLimit} istek",
                    window = "api_rpm",
                    windowLabel = uiText("API İstek Limiti"),
                    remainingFraction = (snap.requestsRemaining.toDouble() / snap.requestsLimit.toDouble()).coerceIn(0.0, 1.0),
                    remainingAmount = snap.requestsRemaining,
                    resetTime = normalizeIsoOrNull(snap.requestsReset),
                )
            )
        }
        if (snap.tokensLimit != null && snap.tokensLimit > 0L && snap.tokensRemaining != null) {
            buckets.add(
                QuotaBucket(
                    bucketId = "api-tokens",
                    displayName = uiText("Token Limiti"),
                    description = "${snap.tokensRemaining} / ${snap.tokensLimit} token",
                    window = "api_tpm",
                    windowLabel = "API Token Limiti",
                    remainingFraction = (snap.tokensRemaining.toDouble() / snap.tokensLimit.toDouble()).coerceIn(0.0, 1.0),
                    remainingAmount = snap.tokensRemaining,
                    resetTime = normalizeIsoOrNull(snap.tokensReset),
                )
            )
        }
        if (buckets.isEmpty()) return emptyList()
        return listOf(
            QuotaGroupSummary(
                displayName = title,
                description = uiText("Son API yanıt başlıklarından okunan canlı limitler"),
                buckets = buckets,
            )
        )
    }

    private fun normalizeIsoOrNull(raw: String?): String? {
        val clean = raw?.trim().orEmpty()
        if (clean.isBlank()) return null
        return runCatching { Instant.parse(clean).toString() }.getOrNull()
    }
}

internal object ClaudeQuotaParser {
    data class ClaudeAccountInfo(
        val connected: Boolean = false,
        val email: String = "",
        val plan: String = "",
        val orgName: String = "",
    )

    fun parseAccountFiles(claudeJsonRaw: String?, credentialsRaw: String?): ClaudeAccountInfo {
        var email = ""
        var plan = ""
        var orgName = ""
        var authed = false

        if (!claudeJsonRaw.isNullOrBlank()) {
            val root = obj(claudeJsonRaw)
            val oauth = root?.get("oauthAccount").asJsonObjectOrNull()
            if (oauth != null) {
                authed = true
                email = oauth["emailAddress"].asStringOrNull().orEmpty().trim()
                orgName = oauth["organizationName"].asStringOrNull().orEmpty().trim()
                plan = oauth["billingType"].asStringOrNull().orEmpty().trim()
                    .ifBlank { oauth["organizationRole"].asStringOrNull().orEmpty().trim() }
            }
            if (!root?.get("primaryApiKey").asStringOrNull().isNullOrBlank()) {
                authed = true
            }
        }

        if (!credentialsRaw.isNullOrBlank()) {
            val root = obj(credentialsRaw)
            val oauth = root?.get("claudeAiOauth").asJsonObjectOrNull()
            if (oauth != null) {
                if (!oauth["accessToken"].asStringOrNull().isNullOrBlank() ||
                    !oauth["refreshToken"].asStringOrNull().isNullOrBlank()
                ) {
                    authed = true
                }
                val subType = oauth["subscriptionType"].asStringOrNull().orEmpty().trim()
                val tier = oauth["rateLimitTier"].asStringOrNull().orEmpty().trim()
                if (subType.isNotBlank()) {
                    plan = formatClaudePlan(subType)
                } else if (tier.isNotBlank() && plan.isBlank()) {
                    plan = formatClaudePlan(tier)
                }
            } else if (root != null) {
                if (!root["accessToken"].asStringOrNull().isNullOrBlank() ||
                    !root["refreshToken"].asStringOrNull().isNullOrBlank() ||
                    !root["token"].asStringOrNull().isNullOrBlank()
                ) {
                    authed = true
                }
            }
        }

        return ClaudeAccountInfo(
            connected = authed,
            email = email,
            plan = plan,
            orgName = orgName,
        )
    }

    private fun formatClaudePlan(raw: String): String {
        val low = raw.lowercase()
        return when {
            low.contains("max_20x") -> "Claude Max (20x)"
            low.contains("max_5x") -> "Claude Max (5x)"
            low.contains("max") -> "Claude Max"
            low.contains("pro") -> "Claude Pro"
            low.contains("team") -> "Claude Team"
            low.contains("enterprise") -> "Claude Enterprise"
            else -> raw.replace('_', ' ').replaceFirstChar { it.uppercase() }
        }
    }
}

internal class ClaudeQuotaClient(
    private val engines: Engines,
) {
    fun readStatus(profile: Profile): ProviderQuotaState {
        val dir = engines.packages.accountDir(Agent.CLAUDE)
        val claudeJsonRaw = runCatching {
            File(dir, ".claude.json").takeIf { it.isFile && it.length() > 2L }?.readText(Charsets.UTF_8)
        }.getOrNull()
        val credFiles = listOf(
            File(dir, ".claude/.credentials.json"),
            File(dir, ".claude/credentials.json"),
            File(dir, ".config/claude/credentials.json"),
            File(dir, ".config/claude-code/auth.json"),
        )
        val credRaw = credFiles.firstOrNull { it.isFile && it.length() > 2L }?.let { f ->
            runCatching { f.readText(Charsets.UTF_8) }.getOrNull()
        }
        val info = ClaudeQuotaParser.parseAccountFiles(claudeJsonRaw, credRaw)
        val apiReady = profile.api && engines.keys.has(Agent.CLAUDE)
        val cliReady = !profile.api && engines.packages.ready(Agent.CLAUDE) && info.connected
        val connected = apiReady || cliReady

        val apiSnap = ApiRateLimitStore.get(Agent.CLAUDE)
        val groups = if (profile.api || apiSnap != null) {
            ApiRateLimitStore.toQuotaGroups("Anthropic API Limitleri", apiSnap)
        } else {
            emptyList()
        }

        val planLabel = when {
            profile.api && apiReady -> "Anthropic API"
            info.plan.isNotBlank() -> info.plan
            cliReady -> "Claude CLI"
            else -> ""
        }
        val accountLabel = when {
            info.email.isNotBlank() -> info.email
            info.orgName.isNotBlank() -> info.orgName
            apiReady -> uiText("Anthropic API Anahtarı Bağlı")
            cliReady -> uiText("Claude Hesabı Bağlı")
            else -> ""
        }

        return ProviderQuotaState(
            provider = ActiveProvider.CLAUDE,
            connected = connected,
            connectionLabel = when {
                apiReady -> uiText("Anthropic API Hazır")
                cliReady -> uiText("Claude CLI Hazır")
                profile.api -> uiText("Anthropic API anahtarı veya model gerekli")
                engines.packages.ready(Agent.CLAUDE) -> uiText("CLI kurulu • Claude girişi gerekli")
                else -> engines.packages.progress(Agent.CLAUDE)
            },
            account = accountLabel,
            plan = planLabel,
            groups = groups,
            source = when {
                groups.isNotEmpty() -> uiText("Anthropic API Başlıkları")
                cliReady -> uiText("Claude CLI Hesabı")
                apiReady -> "Anthropic API"
                else -> uiText("Bağlı değil")
            },
            updatedAtMs = apiSnap?.updatedAtMs?.takeIf { it > 0L } ?: System.currentTimeMillis(),
        )
    }
}
