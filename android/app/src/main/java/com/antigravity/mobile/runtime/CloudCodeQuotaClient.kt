package com.antigravity.mobile.runtime

import com.antigravity.mobile.uiText

import com.antigravity.mobile.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.net.InetAddress
import java.time.Duration
import java.time.Instant
import kotlin.math.roundToInt
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Fetches live 5-hour & weekly usage limits, per-model quotas, availability states,
 * Google One AI credits, and banked resets directly from Google CloudCode REST endpoints
 * using the saved `antigravity-oauth-token` and our ResilientDnsResolver.
 */
class CloudCodeQuotaClient(
    private val cliDir: File,
    private val dnsResolver: ResilientDnsResolver,
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> =
                    dnsResolver.resolveHost(hostname).first
            })
            .build()
    }

    private fun readAuthInfo(): Pair<String, String>? {
        val tokenFile = File(cliDir, "antigravity-oauth-token")
        if (!tokenFile.exists()) return null
        val tokenRoot = runCatching { json.parseToJsonElement(tokenFile.readText()).asJsonObjectOrNull() }.getOrNull()
            ?: return null
        val tokenObj = tokenRoot["token"] as? JsonObject ?: return null
        val accessToken = tokenObj["access_token"].asStringOrNull()?.takeIf { it.isNotBlank() }
            ?: return null
        val savedEmail = tokenRoot["id_token_email"].asStringOrNull().orEmpty()
        return accessToken to savedEmail
    }

    suspend fun fetchLiveQuota(existingModels: List<ModelQuotaItem> = emptyList()): QuotaAndModelsResponse? =
        withContext(Dispatchers.IO) {
            try {
                val (accessToken, savedEmail) = readAuthInfo() ?: return@withContext null

                // 1. Fetch loadCodeAssist first to obtain cloudaicompanionProject, subscription tier & G1 AI credits
                val codeAssistJson = postCloudCode(
                    "v1internal:loadCodeAssist",
                    """{"metadata":{"ideType":"ANTIGRAVITY"}}""",
                    accessToken,
                )
                val projectId = codeAssistJson?.get("cloudaicompanionProject").asStringOrNull()
                val projectPayload = if (!projectId.isNullOrBlank()) {
                    buildJsonObject { put("project", projectId) }.toString()
                } else {
                    "{}"
                }

                // 2. Query quota summary, available models, and detailed per-model user quota in parallel
                val (summaryJson, modelsJson, userQuotaJson) = coroutineScope {
                    val summaryDef = async { postCloudCode("v1internal:retrieveUserQuotaSummary", projectPayload, accessToken) }
                    val modelsDef = async { postCloudCode("v1internal:fetchAvailableModels", projectPayload, accessToken) }
                    val userQuotaDef = async { postCloudCode("v1internal:retrieveUserQuota", projectPayload, accessToken) }
                    Triple(summaryDef.await(), modelsDef.await(), userQuotaDef.await())
                }

                if (summaryJson == null && modelsJson == null && userQuotaJson == null && codeAssistJson == null) {
                    return@withContext null
                }

                parseQuotaResponses(
                    summaryJson = summaryJson,
                    modelsJson = modelsJson,
                    codeAssistJson = codeAssistJson,
                    savedEmail = savedEmail,
                    existingModels = existingModels,
                    userQuotaJson = userQuotaJson,
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                null
            }
        }

    suspend fun claimBankedReset(resetId: String): Boolean = withContext(Dispatchers.IO) {
        if (resetId.isBlank()) return@withContext false
        try {
            val (accessToken, _) = readAuthInfo() ?: return@withContext false
            val codeAssistJson = postCloudCode(
                "v1internal:loadCodeAssist",
                """{"metadata":{"ideType":"ANTIGRAVITY"}}""",
                accessToken,
            )
            val projectId = codeAssistJson?.get("cloudaicompanionProject").asStringOrNull()
            val payload = buildJsonObject {
                if (!projectId.isNullOrBlank()) put("project", projectId)
                put("resetId", resetId)
                put("requestId", UUID.randomUUID().toString())
            }.toString()
            postCloudCode("v1internal:claimBankedQuotaReset", payload, accessToken) != null
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            false
        }
    }

    suspend fun deleteRemoteConversation(conversationId: String): Boolean = withContext(Dispatchers.IO) {
        if (conversationId.isBlank()) return@withContext false
        try {
            val (accessToken, _) = readAuthInfo() ?: return@withContext false
            val payload = buildJsonObject {
                put("conversationId", conversationId)
            }.toString()
            postRemoteProxy("v1main/remote:deleteConversation", payload, accessToken)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            false
        }
    }

    suspend fun deleteRemoteProject(projectId: String): Boolean = withContext(Dispatchers.IO) {
        if (projectId.isBlank()) return@withContext false
        try {
            val (accessToken, _) = readAuthInfo() ?: return@withContext false
            val payload = buildJsonObject {
                put("projectId", projectId)
            }.toString()
            postRemoteProxy("v1main/remote:deleteProject", payload, accessToken)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            false
        }
    }

    private fun postRemoteProxy(endpoint: String, payload: String, accessToken: String): Boolean {
        val hosts = listOf(
            "https://aicode.googleapis.com",
            "https://daily-cloudcode-pa.googleapis.com",
            "https://cloudcode-pa.googleapis.com",
        )
        for (host in hosts) {
            val ok = runCatching {
                val req = Request.Builder()
                    .url("$host/$endpoint")
                    .header("Authorization", "Bearer $accessToken")
                    .header("Content-Type", "application/json")
                    .header("User-Agent", "antigravity/1.5.20")
                    .post(payload.toRequestBody(jsonMedia))
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    resp.isSuccessful
                }
            }.getOrDefault(false)
            if (ok) return true
        }
        return false
    }

    private fun postCloudCode(endpoint: String, payload: String, accessToken: String): JsonObject? {
        return runCatching {
            val req = Request.Builder()
                .url("https://daily-cloudcode-pa.googleapis.com/$endpoint")
                .header("Authorization", "Bearer $accessToken")
                .header("Content-Type", "application/json")
                .header("User-Agent", "antigravity/1.5.20")
                .post(payload.toRequestBody(jsonMedia))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string().orEmpty()
                if (body.isBlank()) return@use null
                json.parseToJsonElement(body).asJsonObjectOrNull()
            }
        }.getOrNull()
    }

    internal fun parseQuotaResponses(
        summaryJson: JsonObject?,
        modelsJson: JsonObject?,
        codeAssistJson: JsonObject?,
        savedEmail: String,
        existingModels: List<ModelQuotaItem>,
        userQuotaJson: JsonObject? = null,
    ): QuotaAndModelsResponse {
        val summaryRoot = (summaryJson?.get("response") as? JsonObject) ?: summaryJson

        // 1. Parse all QuotaSummaryGroup entries AND any top-level buckets from retrieveUserQuotaSummary
        val seenBucketIds = mutableSetOf<String>()
        val parsedGroups = (summaryRoot?.get("groups") as? JsonArray)?.mapNotNull { el ->
            val g = el as? JsonObject ?: return@mapNotNull null
            val displayName = g["displayName"].asStringOrNull() ?: return@mapNotNull null
            val description = g["description"].asStringOrNull().orEmpty()
            val buckets = (g["buckets"] as? JsonArray)?.mapNotNull { bel ->
                parseSummaryBucket(bel as? JsonObject)?.also {
                    if (it.bucketId.isNotBlank()) seenBucketIds.add(it.bucketId)
                }
            }.orEmpty()
            QuotaGroupSummary(
                displayName = displayName,
                description = description,
                buckets = sortBuckets(buckets),
            )
        }.orEmpty().toMutableList()

        // Also capture top-level `buckets[]` returned outside `groups[]`
        val topLevelBuckets = (summaryRoot?.get("buckets") as? JsonArray)?.mapNotNull { bel ->
            parseSummaryBucket(bel as? JsonObject)
        }.orEmpty().filter { it.bucketId.isBlank() || it.bucketId !in seenBucketIds }

        if (topLevelBuckets.isNotEmpty()) {
            val geminiTop = mutableListOf<QuotaBucket>()
            val thirdPartyTop = mutableListOf<QuotaBucket>()
            val otherTop = mutableListOf<QuotaBucket>()

            topLevelBuckets.forEach { b ->
                val hint = "${b.bucketId} ${b.displayName} ${b.description}".lowercase(Locale.ROOT)
                when {
                    hint.contains("gemini") || hint.contains("1p") -> geminiTop.add(b)
                    hint.contains("claude") || hint.contains("gpt") || hint.contains("3p") -> thirdPartyTop.add(b)
                    else -> otherTop.add(b)
                }
            }

            if (geminiTop.isNotEmpty()) {
                mergeBucketsIntoGroup(parsedGroups, isGemini = true, defaultName = uiText("Gemini Modelleri"), defaultDesc = uiText("Gemini modelleri"), extra = geminiTop)
            }
            if (thirdPartyTop.isNotEmpty()) {
                mergeBucketsIntoGroup(parsedGroups, isGemini = false, defaultName = "Claude & GPT Modelleri", defaultDesc = "Claude ve GPT modelleri", extra = thirdPartyTop)
            }
            if (otherTop.isNotEmpty()) {
                parsedGroups.add(
                    QuotaGroupSummary(
                        displayName = uiText("Genel Kullanım Limitleri"),
                        description = uiText("Hesap geneli kullanım limitleri"),
                        buckets = sortBuckets(otherTop),
                    )
                )
            }
        }

        val summaryDesc = summaryRoot?.get("description").asStringOrNull().orEmpty()

        // Parse model availability states (OPERATIONAL / HIGH_TRAFFIC / CONGESTED)
        val availabilityByModel = mutableMapOf<String, Pair<String, String>>()
        val availMap = summaryRoot?.get("modelAvailabilities") as? JsonObject
        availMap?.forEach { (modelKey, el) ->
            val obj = el as? JsonObject ?: return@forEach
            val state = obj["state"].asStringOrNull().orEmpty()
            val explanation = obj["explanation"].asStringOrNull().orEmpty()
            if (state.isNotBlank()) {
                availabilityByModel[modelKey.lowercase(Locale.ROOT)] = state to explanation
            }
        }

        // Parse banked quota resets
        val bankedResets = (summaryRoot?.get("bankedResets") as? JsonArray)?.mapNotNull { el ->
            val r = el as? JsonObject ?: return@mapNotNull null
            val id = r["resetId"].asStringOrNull() ?: return@mapNotNull null
            BankedQuotaResetItem(
                resetId = id,
                displayLabel = r["displayLabel"].asStringOrNull().orEmpty(),
                expireTime = r["expireTime"].asStringOrNull(),
                claimable = r["claimable"].asBooleanOrNull() ?: false,
                ineligibleReason = r["ineligibleReason"].asStringOrNull().orEmpty(),
                remainingCount = r["remainingCount"].asIntOrNull() ?: 0,
                bucketIds = (r["bucketIds"] as? JsonArray)?.mapNotNull { it.asStringOrNull() }.orEmpty(),
            )
        }.orEmpty()

        // 2. Parse plan, tier & Google One AI credits from loadCodeAssist
        val paidTier = codeAssistJson?.get("paidTier") as? JsonObject
        val currentTier = codeAssistJson?.get("currentTier") as? JsonObject
        val tierObj = paidTier ?: currentTier
        val planName = tierObj?.get("name").asStringOrNull()
            ?: if (parsedGroups.isNotEmpty()) "Antigravity" else ""
        val tierId = tierObj?.get("id").asStringOrNull().orEmpty()
        val credits = parseCredits(paidTier, currentTier)

        // 3. Parse per-model quotas from retrieveUserQuota (buckets[] keyed by modelId)
        //    Preserve BOTH short-term (5h) AND weekly (>12h or weekly-labeled) buckets when present!
        val directQuotaByModel = mutableMapOf<String, Pair<Double?, String?>>()
        val directWeeklyByModel = mutableMapOf<String, Pair<Double?, String?>>()
        val geminiLiveWeeklyQuotas = mutableListOf<Pair<Double, String?>>()
        val thirdPartyLiveWeeklyQuotas = mutableListOf<Pair<Double, String?>>()
        val uqRoot = (userQuotaJson?.get("response") as? JsonObject) ?: userQuotaJson
        (uqRoot?.get("buckets") as? JsonArray)?.forEach { el ->
            val b = el as? JsonObject ?: return@forEach
            val modelId = b["modelId"].asStringOrNull()?.lowercase(Locale.ROOT) ?: return@forEach
            val rem = b["remainingFraction"].asDoubleOrNull()
            val reset = b["resetTime"].asStringOrNull()
            val rawWin = b["window"].asStringOrNull()
                ?: b["refreshWindowLabel"].asStringOrNull()
                ?: ""
            val bId = b["bucketId"].asStringOrNull().orEmpty()
            val display = b["displayName"].asStringOrNull().orEmpty()
            val isWeeklyWindow = weeklyWindow(rawWin, bId, display, reset)

            if (isWeeklyWindow) {
                val prevW = directWeeklyByModel[modelId]
                val prevWFrac = prevW?.first
                if (prevW == null || (rem != null && (prevWFrac == null || rem < prevWFrac))) {
                    directWeeklyByModel[modelId] = (rem ?: prevWFrac) to (reset ?: prevW?.second)
                }
                if (rem != null) {
                    if (isGeminiModel(modelId, modelId) && !modelId.startsWith("tab_")) {
                        geminiLiveWeeklyQuotas.add(rem to reset)
                    } else if (isThirdPartyModel(modelId, modelId)) {
                        thirdPartyLiveWeeklyQuotas.add(rem to reset)
                    }
                }
            } else {
                val prev = directQuotaByModel[modelId]
                val prevFrac = prev?.first
                if (prev == null || (rem != null && (prevFrac == null || rem < prevFrac))) {
                    directQuotaByModel[modelId] = (rem ?: prevFrac) to (reset ?: prev?.second)
                }
            }
        }

        // 4. Parse per-model quota map from fetchAvailableModels
        val fetchedModelsMap = (modelsJson?.get("models") as? JsonObject).orEmpty()
        val fetchedByLabel = mutableMapOf<String, Pair<Double?, String?>>()
        val fetchedWeeklyByLabel = mutableMapOf<String, Pair<Double?, String?>>()
        val fetchedByKey = mutableMapOf<String, ModelQuotaItem>()
        val geminiLiveQuotas = mutableListOf<Pair<Double, String?>>()
        val thirdPartyLiveQuotas = mutableListOf<Pair<Double, String?>>()

        for ((key, el) in fetchedModelsMap) {
            val m = el as? JsonObject ?: continue
            val lowKey = key.lowercase(Locale.ROOT)
            val label = m["displayName"].asStringOrNull() ?: key
            val q = m["quotaInfo"] as? JsonObject
            val qRem = q?.get("remainingFraction").asDoubleOrNull()
            val qReset = q?.get("resetTime").asStringOrNull()
            val qIsWeekly = weeklyWindow(
                q?.get("window").asStringOrNull() ?: q?.get("refreshWindowLabel").asStringOrNull().orEmpty(),
                q?.get("bucketId").asStringOrNull().orEmpty(),
                q?.get("displayName").asStringOrNull().orEmpty(), qReset
            ) || (qReset != null && qReset == directWeeklyByModel[lowKey]?.second)

            val direct5h = directQuotaByModel[lowKey]
            val directWk = directWeeklyByModel[lowKey]
            val shortRem = if (!qIsWeekly) (qRem ?: direct5h?.first) else direct5h?.first
            val shortReset = if (!qIsWeekly) (qReset ?: direct5h?.second) else direct5h?.second
            val weekRem = if (qIsWeekly) (qRem ?: directWk?.first) else directWk?.first
            val weekReset = if (qIsWeekly) (qReset ?: directWk?.second) else directWk?.second

            val is3p = isThirdPartyModel(label, key)
            val isGem = isGeminiModel(label, key) && !lowKey.startsWith("tab_")
            val avail = availabilityByModel[lowKey]

            if (shortRem != null || shortReset != null) {
                fetchedByLabel[label.lowercase(Locale.ROOT)] = shortRem to shortReset
            }
            if (weekRem != null || weekReset != null) {
                fetchedWeeklyByLabel[label.lowercase(Locale.ROOT)] = weekRem to weekReset
            }
            fetchedByKey[lowKey] = ModelQuotaItem(
                id = key,
                label = label,
                tagTitle = if (m["recommended"].asBooleanOrNull() == true) uiText("Önerilen") else "",
                tagDescription = m["description"].asStringOrNull().orEmpty(),
                supportsImages = m["supportsImages"].asBooleanOrNull() ?: true,
                remainingFraction = listOfNotNull(shortRem, weekRem).minOrNull(),
                resetTime = shortReset ?: weekReset,
                shortTermFraction = shortRem,
                shortTermResetTime = shortReset,
                weeklyFraction = weekRem,
                weeklyResetTime = weekReset,
                family = if (is3p) "third_party" else "gemini",
                availabilityState = avail?.first.orEmpty(),
                availabilityExplanation = avail?.second.orEmpty(),
            )

            // Collect live per-model short-term vs weekly quotas strictly separated
            if (shortRem != null) {
                if (isGem) geminiLiveQuotas.add(shortRem to shortReset)
                else if (is3p) thirdPartyLiveQuotas.add(shortRem to shortReset)
            }
            if (weekRem != null) {
                if (isGem) geminiLiveWeeklyQuotas.add(weekRem to weekReset)
                else if (is3p) thirdPartyLiveWeeklyQuotas.add(weekRem to weekReset)
            }
        }

        // Also include retrieveUserQuota buckets for models not listed in fetchAvailableModels
        directQuotaByModel.forEach { (lowKey, pair) ->
            val rem = pair.first ?: return@forEach
            if (!fetchedByKey.containsKey(lowKey)) {
                if (isGeminiModel(lowKey, lowKey) && !lowKey.startsWith("tab_")) {
                    geminiLiveQuotas.add(rem to pair.second)
                } else if (isThirdPartyModel(lowKey, lowKey)) {
                    thirdPartyLiveQuotas.add(rem to pair.second)
                }
            }
        }

        // 5. Ensure BOTH 5-hour AND weekly limits appear whenever data exists!
        //    - If retrieveUserQuotaSummary omitted Gemini completely OR returned ONLY a weekly bucket
        //      for Gemini, augment/create the Gemini group with the live 5h model quota!
        if (geminiLiveQuotas.isNotEmpty()) {
            val tightest = geminiLiveQuotas.minByOrNull { it.first } ?: geminiLiveQuotas.first()
            val existingGemIdx = parsedGroups.indexOfFirst { it.displayName.contains("Gemini", ignoreCase = true) }
            val live5hBucket = QuotaBucket(
                bucketId = "gemini-live-5h",
                displayName = uiText("5 Saatlik Limit"),
                description = uiText("Canlı Gemini model kotası"),
                window = "5h",
                windowLabel = uiText("5 Saatlik Limit"),
                remainingFraction = tightest.first,
                resetTime = tightest.second,
                disabled = false,
                synthesized = true,
            )
            if (existingGemIdx < 0) {
                parsedGroups.add(
                    0,
                    QuotaGroupSummary(
                        displayName = uiText("Gemini Modelleri"),
                        description = uiText("Gemini 4 & Gemini 3 modelleri"),
                        buckets = listOf(live5hBucket),
                    )
                )
            } else {
                val grp = parsedGroups[existingGemIdx]
                val hasShortTerm = grp.buckets.any { it.window == "5h" || it.window == "daily" }
                if (!hasShortTerm) {
                    val bWk = grp.buckets.firstOrNull { it.window == "weekly" }
                    val wkExhausted = bWk != null && (bWk.remainingFraction ?: 1.0) <= 0.0
                    parsedGroups[existingGemIdx] = grp.copy(
                        buckets = sortBuckets(grp.buckets + live5hBucket.copy(disabled = wkExhausted))
                    )
                }
            }
        }

        // Same safety net for Claude & GPT (Google-hosted) if API omitted the group or sent only weekly
        if (thirdPartyLiveQuotas.isNotEmpty()) {
            val tightest = thirdPartyLiveQuotas.minByOrNull { it.first } ?: thirdPartyLiveQuotas.first()
            val existing3pIdx = parsedGroups.indexOfFirst { !it.displayName.contains("Gemini", ignoreCase = true) && !it.displayName.contains("Genel", ignoreCase = true) }
            val live3p5hBase = QuotaBucket(
                bucketId = "3p-live-5h",
                displayName = uiText("5 Saatlik Limit"),
                description = uiText("Canlı Claude & GPT model kotası"),
                window = "5h",
                windowLabel = uiText("5 Saatlik Limit"),
                remainingFraction = tightest.first,
                resetTime = tightest.second,
                disabled = false,
                synthesized = true,
            )
            if (existing3pIdx < 0) {
                parsedGroups.add(
                    QuotaGroupSummary(
                        displayName = "Claude & GPT Modelleri",
                        description = uiText("Google Antigravity üzerindeki Claude ve GPT modelleri"),
                        buckets = listOf(live3p5hBase),
                    )
                )
            } else {
                val grp = parsedGroups[existing3pIdx]
                val hasShortTerm = grp.buckets.any { it.window == "5h" || it.window == "daily" }
                if (!hasShortTerm) {
                    val bWk = grp.buckets.firstOrNull { it.window == "weekly" }
                    val wkExhausted = bWk != null && (bWk.remainingFraction ?: 1.0) <= 0.0
                    val live3p5h = live3p5hBase.copy(
                        remainingFraction = if (wkExhausted) 0.0 else tightest.first,
                        disabled = wkExhausted,
                    )
                    parsedGroups[existing3pIdx] = grp.copy(
                        buckets = sortBuckets(grp.buckets + live3p5h)
                    )
                }
            }
        }

        // Preserve weekly buckets reported by retrieveUserQuota (>12h resetTime) when summary omitted them
        if (geminiLiveWeeklyQuotas.isNotEmpty()) {
            val tightestWk = geminiLiveWeeklyQuotas.minByOrNull { it.first } ?: geminiLiveWeeklyQuotas.first()
            val liveGemWk = QuotaBucket(
                bucketId = "gemini-live-weekly",
                displayName = uiText("Haftalık Limit"),
                description = uiText("Canlı Gemini haftalık kotası"),
                window = "weekly",
                windowLabel = uiText("Haftalık Limit"),
                remainingFraction = tightestWk.first,
                resetTime = tightestWk.second,
                disabled = false,
                synthesized = false,
            )
            val idx = parsedGroups.indexOfFirst { it.displayName.contains("Gemini", ignoreCase = true) }
            if (idx >= 0) {
                val grp = parsedGroups[idx]
                if (grp.buckets.none { it.window == "weekly" }) {
                    parsedGroups[idx] = grp.copy(buckets = sortBuckets(grp.buckets + liveGemWk))
                }
            } else {
                parsedGroups.add(
                    0,
                    QuotaGroupSummary(
                        displayName = uiText("Gemini Modelleri"),
                        description = uiText("Gemini 4 & Gemini 3 modelleri"),
                        buckets = listOf(liveGemWk),
                    )
                )
            }
        }
        if (thirdPartyLiveWeeklyQuotas.isNotEmpty()) {
            val tightestWk = thirdPartyLiveWeeklyQuotas.minByOrNull { it.first } ?: thirdPartyLiveWeeklyQuotas.first()
            val live3pWk = QuotaBucket(
                bucketId = "3p-live-weekly",
                displayName = uiText("Haftalık Limit"),
                description = uiText("Canlı Claude & GPT haftalık kotası"),
                window = "weekly",
                windowLabel = uiText("Haftalık Limit"),
                remainingFraction = tightestWk.first,
                resetTime = tightestWk.second,
                disabled = false,
                synthesized = false,
            )
            val idx = parsedGroups.indexOfFirst {
                !it.displayName.contains("Gemini", ignoreCase = true) && !it.displayName.contains("Genel", ignoreCase = true)
            }
            if (idx >= 0) {
                val grp = parsedGroups[idx]
                if (grp.buckets.none { it.window == "weekly" }) {
                    parsedGroups[idx] = grp.copy(buckets = sortBuckets(grp.buckets + live3pWk))
                }
            } else {
                parsedGroups.add(
                    QuotaGroupSummary(
                        displayName = "Claude & GPT Modelleri",
                        description = "Claude ve GPT modelleri",
                        buckets = listOf(live3pWk),
                    )
                )
            }
        }

        val groups = parsedGroups.map { grp ->
            val deduped = grp.buckets.distinctBy { it.window }
            grp.copy(buckets = sortBuckets(deduped))
        }.sortedBy {
            when {
                it.displayName.contains("Gemini", ignoreCase = true) -> 0
                it.displayName.contains("Claude", ignoreCase = true) || it.displayName.contains("GPT", ignoreCase = true) -> 1
                else -> 2
            }
        }

        // Resolve authoritative group-level quotas for Gemini vs Claude/GPT
        val geminiGroup = groups.firstOrNull { it.displayName.contains("Gemini", ignoreCase = true) }
        val thirdPartyGroup = groups.firstOrNull {
            !it.displayName.contains("Gemini", ignoreCase = true) && !it.displayName.contains("Genel", ignoreCase = true)
        }

        val geminiAuthQuota = authoritativeGroupQuota(geminiGroup)
        val thirdPartyAuthQuota = authoritativeGroupQuota(thirdPartyGroup)

        val gemini5h = geminiGroup?.buckets?.firstOrNull { it.window == "5h" }
        val geminiWeekly = geminiGroup?.buckets?.firstOrNull { it.window == "weekly" }
        val thirdParty5h = thirdPartyGroup?.buckets?.firstOrNull { it.window == "5h" }
        val thirdPartyWeekly = thirdPartyGroup?.buckets?.firstOrNull { it.window == "weekly" }

        // Enrich models with BOTH short-term (5h) AND weekly snapshots + effective remainingFraction
        val baseModels = if (existingModels.isNotEmpty()) existingModels else fetchedByKey.values.filter {
            // Quota also includes completion endpoints, routing aliases and image generators.
            isChatModel(it) && it.label.isNotBlank() && it.label != it.id
        }
        val mergedModels = baseModels.map { m ->
            val lowId = m.id.lowercase(Locale.ROOT)
            val exact = fetchedByKey[lowId]
            val byLabel = fetchedByLabel[m.label.lowercase(Locale.ROOT)]
            val byLabelWk = fetchedWeeklyByLabel[m.label.lowercase(Locale.ROOT)]
            val direct = directQuotaByModel[lowId]
            val directWk = directWeeklyByModel[lowId]
            val is3p = isThirdPartyModel(m.label, m.id)
            val groupAuth = if (is3p) thirdPartyAuthQuota else geminiAuthQuota
            val grp5h = if (is3p) thirdParty5h else gemini5h
            val grpWk = if (is3p) thirdPartyWeekly else geminiWeekly
            val avail = availabilityByModel[lowId]

            val shortFrac = if (is3p && grp5h != null) {
                if (grp5h.disabled) 0.0 else (grp5h.remainingFraction ?: exact?.shortTermFraction ?: direct?.first)
            } else {
                exact?.shortTermFraction ?: byLabel?.first ?: direct?.first ?: grp5h?.remainingFraction
            }
            val shortReset = exact?.shortTermResetTime ?: byLabel?.second ?: direct?.second ?: grp5h?.resetTime

            val weekFrac = grpWk?.remainingFraction ?: exact?.weeklyFraction ?: byLabelWk?.first ?: directWk?.first
            val weekReset = grpWk?.resetTime ?: exact?.weeklyResetTime ?: byLabelWk?.second ?: directWk?.second

            val (rem, reset) = if (is3p && groupAuth.first != null) {
                groupAuth.first to (groupAuth.second ?: shortReset)
            } else if (weekFrac != null && weekFrac <= 0.0) {
                0.0 to (weekReset ?: shortReset)
            } else {
                val r = listOfNotNull(shortFrac, weekFrac).minOrNull() ?: groupAuth.first ?: m.remainingFraction
                val t = when {
                    weekFrac != null && shortFrac != null && weekFrac < shortFrac -> weekReset ?: shortReset
                    shortFrac != null -> shortReset ?: weekReset
                    else -> groupAuth.second ?: m.resetTime
                }
                r to t
            }

            m.copy(
                tagTitle = m.tagTitle.ifBlank { exact?.tagTitle.orEmpty() },
                tagDescription = m.tagDescription.ifBlank { exact?.tagDescription.orEmpty() },
                remainingFraction = rem,
                resetTime = reset,
                shortTermFraction = shortFrac,
                shortTermResetTime = shortReset,
                weeklyFraction = weekFrac,
                weeklyResetTime = weekReset,
                family = if (is3p) "third_party" else "gemini",
                supportsImages = exact?.supportsImages ?: m.supportsImages,
                availabilityState = avail?.first ?: exact?.availabilityState ?: m.availabilityState,
                availabilityExplanation = avail?.second ?: exact?.availabilityExplanation ?: m.availabilityExplanation,
            )
        }

        val rawSummaryGroups = (summaryRoot?.get("groups") as? JsonArray).orEmpty().mapNotNull { el ->
            val g = el as? JsonObject ?: return@mapNotNull null
            val gName = g["displayName"].asStringOrNull() ?: return@mapNotNull null
            val bDesc = (g["buckets"] as? JsonArray).orEmpty().mapNotNull { bel ->
                val bo = bel as? JsonObject ?: return@mapNotNull null
                val rawW = bo["window"].asStringOrNull()
                    ?: bo["refreshWindowLabel"].asStringOrNull()
                    ?: bo["bucketId"].asStringOrNull()
                    ?: "?"
                val pct = bo["remainingFraction"].asDoubleOrNull()?.let { "${(it * 100).roundToInt()}%" } ?: "?"
                "$rawW:$pct"
            }.joinToString(",")
            "$gName($bDesc)"
        }
        val rawTopBuckets = (summaryRoot?.get("buckets") as? JsonArray).orEmpty().mapNotNull { bel ->
            val bo = bel as? JsonObject ?: return@mapNotNull null
            val bId = bo["bucketId"].asStringOrNull()
                ?: bo["displayName"].asStringOrNull()
                ?: "?"
            val rawW = bo["window"].asStringOrNull()
                ?: bo["refreshWindowLabel"].asStringOrNull()
                ?: "?"
            val pct = bo["remainingFraction"].asDoubleOrNull()?.let { "${(it * 100).roundToInt()}%" } ?: "?"
            "$bId[$rawW:$pct]"
        }
        val rawDebug = buildString {
            append("groups=[")
            append(rawSummaryGroups.joinToString("; "))
            append("], topBuckets=[")
            append(rawTopBuckets.joinToString(", "))
            append("]")
            val resolvedSummary = groups.joinToString("; ") { grp ->
                val bDesc = grp.buckets.joinToString(",") { b ->
                    val suffix = if (b.synthesized) "*" else ""
                    "${b.window}$suffix:${b.remainingFraction?.let { f -> "${(f * 100).roundToInt()}%" } ?: "?"}"
                }
                "${grp.displayName}[$bDesc]"
            }
            if (resolvedSummary.isNotBlank()) {
                append(" | resolved=")
                append(resolvedSummary)
            }
        }

        // Parse tieredModelIds (pro, flash, flashLite) from fetchAvailableModels response.
        // Values can be either JsonArray (repeated proto field) or JsonPrimitive/JsonObject.
        val tieredObj = (modelsJson?.get("tieredModelIds") as? JsonObject)
            ?: (modelsJson?.get("tiered_model_ids") as? JsonObject)
        fun resolveTierPair(vararg keys: String): Pair<String, String> {
            val candidates = keys.flatMap { k -> tieredObj?.get(k).asStringList() }
            if (candidates.isEmpty()) return "" to ""
            val rawId = candidates.firstOrNull { id ->
                val low = id.lowercase(Locale.ROOT)
                fetchedByKey.containsKey(low) || existingModels.any { it.id.equals(id, ignoreCase = true) }
            } ?: candidates.first()
            val matched = existingModels.firstOrNull { it.id.equals(rawId, ignoreCase = true) }?.label
                ?.takeUnless { it.isBlank() || it == rawId }
                ?: fetchedByKey[rawId.lowercase(Locale.ROOT)]?.label?.takeUnless { it.isBlank() || it == rawId }
                ?: formatModelIdForDisplay(rawId.removeSuffix("-tiered"))
            return rawId to matched
        }
        val (proTierId, proTierLabel) = resolveTierPair("pro")
        val (flashTierId, flashTierLabel) = resolveTierPair("flash")
        val (flashLiteTierId, flashLiteTierLabel) = resolveTierPair("flashLite", "flash_lite")
        val tieredModels = TieredModelsSummary(
            proId = proTierId,
            proLabel = proTierLabel,
            flashId = flashTierId,
            flashLabel = flashTierLabel,
            flashLiteId = flashLiteTierId,
            flashLiteLabel = flashLiteTierLabel,
        )

        return QuotaAndModelsResponse(
            source = "cloudcode_live",
            user = UserPlanSummary(
                name = savedEmail.substringBefore('@').ifBlank { "Antigravity" },
                email = savedEmail,
                planName = planName,
                teamsTier = tierId,
            ),
            credits = credits,
            models = mergedModels,
            groups = groups,
            bankedResets = bankedResets,
            tieredModels = tieredModels,
            summaryDescription = summaryDesc,
            rawSummaryDebug = rawDebug,
            lastUpdatedMs = System.currentTimeMillis(),
        )
    }

    private fun parseSummaryBucket(b: JsonObject?): QuotaBucket? {
        if (b == null) return null
        val bucketId = b["bucketId"].asStringOrNull().orEmpty()
        val displayName = b["displayName"].asStringOrNull().orEmpty()
        val description = b["description"].asStringOrNull().orEmpty()
        val rawWindow = b["window"].asStringOrNull()
            ?: b["refreshWindowLabel"].asStringOrNull()
            ?: ""
        val disabled = b["disabled"].asBooleanOrNull() ?: false
        val resetTime = b["resetTime"].asStringOrNull()
        val (normWindow, label) = normalizeBucketWindow(rawWindow, bucketId, displayName, resetTime)
        val remainingAmount = b["remainingAmount"].asStringOrNull()?.toLongOrNull()
        val remainingFraction = b["remainingFraction"].asDoubleOrNull()
            ?: if (!disabled && remainingAmount == null && !resetTime.isNullOrBlank()) 0.0 else null

        return QuotaBucket(
            bucketId = bucketId,
            displayName = displayName,
            description = description,
            window = normWindow,
            windowLabel = label,
            remainingFraction = remainingFraction,
            remainingAmount = remainingAmount,
            resetTime = resetTime,
            disabled = disabled,
        )
    }

    private fun parseCredits(paidTier: JsonObject?, currentTier: JsonObject?): CreditsSummary {
        val creditList = (paidTier?.get("availableCredits") as? JsonArray)
            ?: (currentTier?.get("availableCredits") as? JsonArray)
            ?: return CreditsSummary()

        var g1Amount: Long? = null
        var g1Min: Long? = null
        creditList.forEach { el ->
            val obj = el as? JsonObject ?: return@forEach
            val type = obj["creditType"].asStringOrNull().orEmpty()
            val amount = obj["creditAmount"].asStringOrNull()?.toLongOrNull()
            val minUsable = obj["minimumUsableCreditAmount"].asStringOrNull()?.toLongOrNull()
            if (type.contains("GOOGLE_ONE_AI", ignoreCase = true) || g1Amount == null) {
                if (amount != null) g1Amount = amount
                if (minUsable != null) g1Min = minUsable
            }
        }
        return CreditsSummary(
            googleOneAiCredits = g1Amount,
            minimumUsableAiCredits = g1Min,
        )
    }

    private fun mergeBucketsIntoGroup(
        groups: MutableList<QuotaGroupSummary>,
        isGemini: Boolean,
        defaultName: String,
        defaultDesc: String,
        extra: List<QuotaBucket>,
    ) {
        val idx = groups.indexOfFirst {
            if (isGemini) it.displayName.contains("Gemini", ignoreCase = true)
            else !it.displayName.contains("Gemini", ignoreCase = true) && !it.displayName.contains("Genel", ignoreCase = true)
        }
        if (idx >= 0) {
            val prev = groups[idx]
            groups[idx] = prev.copy(buckets = sortBuckets(prev.buckets + extra))
        } else {
            groups.add(
                QuotaGroupSummary(
                    displayName = defaultName,
                    description = defaultDesc,
                    buckets = sortBuckets(extra),
                )
            )
        }
    }

    private fun sortBuckets(buckets: List<QuotaBucket>): List<QuotaBucket> =
        buckets.sortedBy {
            when (it.window) {
                "5h" -> 0
                "daily" -> 1
                "weekly" -> 2
                else -> 3
            }
        }

    private fun authoritativeGroupQuota(grp: QuotaGroupSummary?): Pair<Double?, String?> {
        if (grp == null) return null to null
        val b5h = grp.buckets.firstOrNull { it.window == "5h" }
        val bWk = grp.buckets.firstOrNull { it.window == "weekly" }
        if (bWk != null && ((bWk.remainingFraction ?: 1.0) <= 0.0 || b5h?.disabled == true)) {
            return (bWk.remainingFraction ?: 0.0) to bWk.resetTime
        }
        val rem5h = b5h?.remainingFraction
        if (b5h != null && !b5h.disabled && rem5h != null) {
            val wkRem = bWk?.remainingFraction
            return if (wkRem != null && wkRem < rem5h) {
                wkRem to bWk.resetTime
            } else {
                rem5h to b5h.resetTime
            }
        }
        return bWk?.remainingFraction to bWk?.resetTime
    }

    companion object {
        private val parenTierRegex = Regex("""^(.*?)\s*\(([^()]{1,24})\)\s*$""")
        private val suffixTierRegex = Regex("""^(.*?)\s+(Low|Medium|High|XHigh|Extra High|Max|Ultra|Persistent|Minimal|Thinking|Fast)$""", RegexOption.IGNORE_CASE)

        fun isChatModel(model: ModelQuotaItem): Boolean {
            val id = model.id.lowercase(Locale.ROOT)
            return !id.startsWith("tab_") && !id.endsWith("-tiered") && !id.endsWith("-sonar") &&
                !model.label.startsWith("Nano Banana", true) && !id.contains("image-generation")
        }

        fun groupModelsByFamily(models: List<ModelQuotaItem>): List<ModelFamilyGroup> {
            val grouped = linkedMapOf<String, MutableList<ModelTierOption>>()
            for (model in models) {
                val (base, tier) = splitModelBaseAndTier(model.label)
                grouped.getOrPut(base) { mutableListOf() }.add(ModelTierOption(tierLabel = tier, model = model))
            }
            return grouped.map { (base, list) ->
                val sorted = list.sortedBy { tierSortOrder(it.tierLabel) }
                val primary = sorted.firstOrNull { it.tierLabel.equals("High", ignoreCase = true) }?.model
                    ?: sorted.firstOrNull { it.tierLabel.equals("Medium", ignoreCase = true) }?.model
                    ?: sorted.first().model
                val fam = primary.family.ifBlank {
                    if (isThirdPartyModel(primary.label, primary.id)) "third_party" else "gemini"
                }
                ModelFamilyGroup(
                    baseName = base,
                    family = fam,
                    variants = sorted,
                    primaryModel = primary,
                )
            }
        }

        fun groupAntigravityProviderModels(models: List<ModelQuotaItem>): List<ProviderModelGroup> {
            return groupModelsByFamily(models).map { fam ->
                val variants = fam.variants.map { opt ->
                    val effortSlug = when (opt.tierLabel.lowercase(Locale.ROOT)) {
                        "standart", "standard" -> ""
                        "extra high" -> "xhigh"
                        else -> opt.tierLabel.lowercase(Locale.ROOT)
                    }
                    ProviderModelVariant(
                        provider = ActiveProvider.AGY,
                        modelId = opt.model.id,
                        effort = effortSlug,
                        tierLabel = opt.tierLabel,
                        model = opt.model,
                    )
                }
                val primary = variants.firstOrNull { it.modelId == fam.primaryModel.id } ?: variants.first()
                ProviderModelGroup(
                    provider = ActiveProvider.AGY,
                    baseName = fam.baseName,
                    family = fam.family,
                    variants = variants,
                    primaryVariant = primary,
                )
            }
        }

        fun splitModelBaseAndTier(label: String): Pair<String, String> {
            val trimmed = label.trim()
            val m1 = parenTierRegex.find(trimmed)
            if (m1 != null) {
                val base = m1.groupValues[1].trim()
                val tier = m1.groupValues[2].trim()
                if (base.isNotBlank() && isKnownTierWord(tier)) {
                    return base to normalizeTierLabel(tier)
                }
            }
            val m2 = suffixTierRegex.find(trimmed)
            if (m2 != null) {
                val base = m2.groupValues[1].trim()
                val tier = m2.groupValues[2].trim()
                if (base.isNotBlank()) {
                    return base to normalizeTierLabel(tier)
                }
            }
            return trimmed to uiText("Standart")
        }

        private fun isKnownTierWord(word: String): Boolean {
            val w = word.trim().lowercase(Locale.ROOT)
            return w in setOf(
                "low", "medium", "med", "high", "xhigh", "extra high", "max", "ultra", "persistent",
                "minimal", "thinking", "fast", "standard", "standart", "default",
            )
        }

        private fun normalizeTierLabel(word: String): String = when (word.trim().lowercase(Locale.ROOT)) {
            "minimal" -> "Minimal"
            "low" -> "Low"
            "medium", "med" -> "Medium"
            "high" -> "High"
            "xhigh", "extra high" -> "XHigh"
            "max" -> "Max"
            "ultra" -> "Ultra"
            "persistent" -> "Persistent"
            "thinking" -> "Thinking"
            "fast" -> "Fast"
            else -> word.trim()
        }

        private fun tierSortOrder(tier: String): Int = when (tier.lowercase(Locale.ROOT)) {
            "minimal" -> 0
            "low" -> 1
            "medium" -> 2
            "standart" -> 3
            "high" -> 4
            "xhigh" -> 5
            "max" -> 6
            "ultra" -> 7
            "persistent" -> 8
            "thinking" -> 9
            "fast" -> 10
            else -> 11
        }

        private fun weeklyWindow(window: String, id: String, label: String, reset: String?): Boolean {
            return when (normalizeBucketWindow(window, id, label).first) {
                "weekly" -> true
                "5h", "daily" -> false
                else -> isResetMoreThan12HoursAway(reset)
            }
        }

        fun isResetMoreThan12HoursAway(isoTime: String?): Boolean {
            if (isoTime.isNullOrBlank()) return false
            val hours = runCatching { Duration.between(Instant.now(), Instant.parse(isoTime)).toHours() }.getOrNull()
            return hours != null && hours > 12L
        }

        fun normalizeBucketWindow(
            rawWindow: String,
            bucketId: String = "",
            displayName: String = "",
            resetTime: String? = null,
        ): Pair<String, String> {
            val combined = "$rawWindow $bucketId $displayName".lowercase(Locale.ROOT)
            return when {
                combined.contains("week") ||
                    combined.contains("7d") ||
                    combined.contains("7_day") ||
                    combined.contains("168h") ||
                    combined.contains("7 day") ||
                    combined.contains("7-day") ||
                    combined.contains("hafta") -> "weekly" to uiText("Haftalık Limit")

                combined.contains("5h") ||
                    combined.contains("5 hr") ||
                    combined.contains("5-hour") ||
                    combined.contains("5_hour") ||
                    combined.contains("5 hour") ||
                    combined.contains("5 saat") ||
                    combined.contains("rolling") ||
                    combined.contains("short") -> "5h" to uiText("5 Saatlik Limit")

                combined.contains("daily") ||
                    combined.contains("24h") ||
                    combined.contains("1d") ||
                    combined.contains("günlük") -> "daily" to uiText("Günlük Limit")

                else -> {
                    // Fallback: infer window from resetTime horizon (> 24h => weekly, 12h..24h => daily, <= 12h => 5h)
                    val inferredMinutes = resetTime?.let {
                        runCatching { Duration.between(Instant.now(), Instant.parse(it)).toMinutes() }.getOrNull()
                    }
                    when {
                        inferredMinutes != null && inferredMinutes > 24L * 60L -> "weekly" to uiText("Haftalık Limit")
                        inferredMinutes != null && inferredMinutes > 12L * 60L -> "daily" to uiText("Günlük Limit")
                        inferredMinutes != null && inferredMinutes >= 0L -> "5h" to uiText("5 Saatlik Limit")
                        else -> {
                            val clean = rawWindow.trim().lowercase(Locale.ROOT).ifBlank { "other" }
                            val label = displayName.ifBlank { rawWindow.ifBlank { uiText("Kullanım Limiti") } }
                            clean to label
                        }
                    }
                }
            }
        }

        fun isThirdPartyModel(label: String, id: String): Boolean {
            val s = "$label $id".lowercase(Locale.ROOT)
            return s.contains("claude") ||
                s.contains("gpt") ||
                s.contains("opus") ||
                s.contains("sonnet") ||
                s.contains("haiku") ||
                s.contains("openai")
        }

        fun isGeminiModel(label: String, id: String): Boolean {
            val s = "$label $id".lowercase(Locale.ROOT)
            return s.contains("gemini")
        }

        fun formatResetCountdown(isoTime: String?): String {
            if (isoTime.isNullOrBlank()) return ""
            return runCatching {
                val target = Instant.parse(isoTime)
                val now = Instant.now()
                val dur = Duration.between(now, target)
                if (dur.isNegative || dur.isZero) return uiText("Sıfırlanıyor")
                val totalMin = dur.toMinutes()
                val days = totalMin / (60 * 24)
                val hours = (totalMin % (60 * 24)) / 60
                val mins = totalMin % 60
                when {
                    days > 0 -> uiText("{0}g {1}sa", days, hours)
                    hours > 0 -> uiText("{0}sa {1}dk", hours, mins)
                    mins > 0 -> "${mins}dk"
                    else -> "<1dk"
                }
            }.getOrDefault(isoTime.take(16).replace('T', ' '))
        }

        fun formatModelIdForDisplay(modelId: String): String {
            val clean = modelId.trim()
            if (clean.isBlank()) return ""
            val low = clean.lowercase(Locale.ROOT)
            val effortSuffix = when {
                low.endsWith("-xhigh") || low.endsWith("_xhigh") -> "Extra High"
                low.endsWith("-high") || low.endsWith("_high") -> "High"
                low.endsWith("-medium") || low.endsWith("_medium") -> "Medium"
                low.endsWith("-low") || low.endsWith("_low") -> "Low"
                low.endsWith("-max") || low.endsWith("_max") -> "Max"
                low.endsWith("-minimal") || low.endsWith("_minimal") -> "Minimal"
                else -> ""
            }
            val baseSlug = if (effortSuffix.isNotEmpty()) {
                clean.substring(0, clean.lastIndexOfAny(charArrayOf('-', '_')))
            } else {
                clean
            }
            val tokens = baseSlug.split('-', '_').filter { it.isNotBlank() }
            val joined = buildString {
                var i = 0
                while (i < tokens.size) {
                    val tok = tokens[i]
                    val next = tokens.getOrNull(i + 1)
                    if (tok.all { it.isDigit() } && next != null && next.all { it.isDigit() } &&
                        (tokens.getOrNull(i - 1)?.lowercase(Locale.ROOT) in setOf("sonnet", "opus", "haiku", "claude", "gpt"))
                    ) {
                        append(tok).append('.').append(next)
                        i += 2
                    } else {
                        val word = when (tok.lowercase(Locale.ROOT)) {
                            "gpt" -> "GPT"
                            "oss" -> "OSS"
                            else -> tok.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
                        }
                        append(word)
                        i += 1
                    }
                    if (i < tokens.size) append(' ')
                }
            }.trim()
            return if (effortSuffix.isNotEmpty()) "$joined ($effortSuffix)" else joined
        }

        fun formatResetClock(isoTime: String?): String {
            if (isoTime.isNullOrBlank()) return ""
            return runCatching {
                val target = Instant.parse(isoTime).atZone(ZoneId.systemDefault())
                val now = Instant.now().atZone(ZoneId.systemDefault())
                val pattern = if (target.toLocalDate() == now.toLocalDate()) "HH:mm" else "dd MMM HH:mm"
                DateTimeFormatter.ofPattern(pattern, Locale.forLanguageTag("tr-TR")).format(target)
            }.getOrDefault("")
        }
    }
}
