package com.modelstudio.mobile.studio

import com.modelstudio.mobile.uiText

import android.content.Context
import android.util.AtomicFile
import com.modelstudio.mobile.data.ActiveProvider
import com.modelstudio.mobile.data.ModelQuotaItem
import com.modelstudio.mobile.data.ProviderModelGroup
import com.modelstudio.mobile.data.ProviderModelVariant
import com.modelstudio.mobile.data.ProviderQuotaState
import com.modelstudio.mobile.data.QuotaBucket
import com.modelstudio.mobile.data.QuotaGroupSummary
import com.modelstudio.mobile.data.asBooleanOrNull
import com.modelstudio.mobile.data.asDoubleOrNull
import com.modelstudio.mobile.data.asIntOrNull
import com.modelstudio.mobile.data.asJsonArrayOrNull
import com.modelstudio.mobile.data.asJsonObjectOrNull
import com.modelstudio.mobile.data.asLongOrNull
import com.modelstudio.mobile.data.asStringOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.time.Instant
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

@Serializable
data class ProviderModelItem(
    val id: String,
    val label: String,
    val description: String = "",
    val reasoningEfforts: List<String> = emptyList(),
    val defaultReasoningEffort: String = "",
    val supportsImages: Boolean = true,
    val isDefault: Boolean = false,
    val source: String = "",
)

data class CodexAccountSnapshot(
    val authType: String = "",
    val email: String = "",
    val planType: String = "",
    val workspaceName: String = "",
)

data class CodexRateLimitsSnapshot(
    val groups: List<QuotaGroupSummary> = emptyList(),
    val planType: String = "",
    val rawDebug: String = "",
)

data class CodexAppServerSnapshot(
    val models: List<ProviderModelItem> = emptyList(),
    val account: CodexAccountSnapshot? = null,
    val rateLimits: CodexRateLimitsSnapshot? = null,
)

@Serializable
data class ProviderModelsCache(
    val codexModels: List<ProviderModelItem> = emptyList(),
    val claudeModels: List<ProviderModelItem> = emptyList(),
    val codexUpdatedAtMs: Long = 0L,
    val claudeUpdatedAtMs: Long = 0L,
    val codexSource: String = "",
    val claudeSource: String = "",
)

object LiveModelParsers {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val osc8UrlRegex = Regex("""\x1b\]8;;(https?://[^\x07\x1b]+)(?:\x07|\x1b\\)""")
    private val ansiEscapeRegex = Regex("""\x1b\][^\x07\x1b]*(?:\x07|\x1b\\)|\x1b\[[0-?]*[ -/]*[@-~]|\x1b[()][0-9A-Za-z]""")
    private val boxDrawingRegex = Regex("""[│┃║┌┐└┘├┤┬┴┼─━╭╮╰╯]+""")
    private val plainUrlRegex = Regex("""https?://[^\s"'<>\]\)│┃║]+""")
    private val deviceCodeLineRegex = Regex("""(?i)(?:code|kod|enter|girin)[^\r\n]{0,40}[\r\n\s:–—-]{0,6}\b([A-Z0-9]{4,5}-[A-Z0-9]{4,5})\b""")
    private val standaloneDeviceCodeRegex = Regex("""(?m)^\s*([A-Z0-9]{4,5}-[A-Z0-9]{4,5})\s*$""")

    val FALLBACK_CODEX_MODELS: List<ProviderModelItem> = listOf(
        ProviderModelItem(
            id = "gpt-5.4",
            label = "GPT-5.4",
            description = uiText("Önerilen en güncel Codex modeli"),
            reasoningEfforts = listOf("low", "medium", "high", "xhigh"),
            defaultReasoningEffort = "medium",
            isDefault = true,
            source = uiText("Varsayılan"),
        ),
        ProviderModelItem(
            id = "gpt-5.4-mini",
            label = "GPT-5.4 Mini",
            description = uiText("Hızlı ve verimli kodlama modeli"),
            reasoningEfforts = listOf("low", "medium", "high"),
            defaultReasoningEffort = "medium",
            source = uiText("Varsayılan"),
        ),
        ProviderModelItem(
            id = "gpt-5.3-codex",
            label = "GPT-5.3 Codex",
            description = uiText("Kodlama odaklı Codex modeli"),
            reasoningEfforts = listOf("low", "medium", "high", "xhigh"),
            defaultReasoningEffort = "medium",
            source = uiText("Varsayılan"),
        ),
        ProviderModelItem(
            id = "o3",
            label = "o3",
            description = uiText("Derin akıl yürütme modeli"),
            reasoningEfforts = listOf("low", "medium", "high"),
            defaultReasoningEffort = "medium",
            source = uiText("Varsayılan"),
        ),
        ProviderModelItem(
            id = "o4-mini",
            label = "o4-mini",
            description = uiText("Hızlı akıl yürütme modeli"),
            reasoningEfforts = listOf("low", "medium", "high"),
            defaultReasoningEffort = "medium",
            source = uiText("Varsayılan"),
        ),
    )

    val FALLBACK_CLAUDE_CLI_MODELS: List<ProviderModelItem> = listOf(
        ProviderModelItem(
            id = "sonnet",
            label = uiText("Claude Sonnet (En Güncel)"),
            description = uiText("Claude CLI en güncel Sonnet sürümünü otomatik seçer"),
            reasoningEfforts = listOf("low", "medium", "high", "max"),
            defaultReasoningEffort = "medium",
            supportsImages = true,
            isDefault = true,
            source = "CLI Takma Ad",
        ),
        ProviderModelItem(
            id = "opus",
            label = uiText("Claude Opus (En Güncel)"),
            description = uiText("Claude CLI en güncel Opus sürümünü otomatik seçer"),
            reasoningEfforts = listOf("low", "medium", "high", "max"),
            defaultReasoningEffort = "high",
            supportsImages = true,
            source = "CLI Takma Ad",
        ),
        ProviderModelItem(
            id = "haiku",
            label = uiText("Claude Haiku (En Güncel)"),
            description = uiText("Claude CLI en güncel hızlı Haiku sürümünü seçer"),
            reasoningEfforts = listOf("low", "medium", "high"),
            defaultReasoningEffort = "low",
            supportsImages = true,
            source = "CLI Takma Ad",
        ),
    )

    val FALLBACK_CLAUDE_API_MODELS: List<ProviderModelItem> = listOf(
        ProviderModelItem(
            id = "claude-sonnet-4-6",
            label = "Claude Sonnet 4.6",
            description = uiText("Dengeli hız ve kodlama kalitesi"),
            reasoningEfforts = listOf("low", "medium", "high", "max"),
            defaultReasoningEffort = "medium",
            supportsImages = true,
            isDefault = true,
            source = uiText("Varsayılan"),
        ),
        ProviderModelItem(
            id = "claude-opus-4-6",
            label = "Claude Opus 4.6",
            description = uiText("En yüksek akıl yürütme ve mimari kapasite"),
            reasoningEfforts = listOf("low", "medium", "high", "max"),
            defaultReasoningEffort = "high",
            supportsImages = true,
            source = uiText("Varsayılan"),
        ),
        ProviderModelItem(
            id = "claude-haiku-4-5",
            label = "Claude Haiku 4.5",
            description = uiText("Çok hızlı ve düşük maliyetli"),
            reasoningEfforts = listOf("low", "medium", "high"),
            defaultReasoningEffort = "low",
            supportsImages = true,
            source = uiText("Varsayılan"),
        ),
    )

    fun extractAuthUrlFromTerminal(raw: String): String {
        if (raw.isBlank()) return ""
        val osc8Candidates = osc8UrlRegex.findAll(raw)
            .map { it.groupValues[1].trim().trimEnd('.', ',', ';') }
            .filter { it.startsWith("http://") || it.startsWith("https://") }
            .toList()
        val plainCandidates = mutableListOf<String>()

        val stripped = ansiEscapeRegex.replace(raw, "")
            .replace("\r\n", "\n")
            .replace('\r', '\n')

        // Join hard-wrapped URL lines even when surrounded by TUI box borders (e.g. │ ... │).
        val lines = stripped.lines()
        var idx = 0
        while (idx < lines.size) {
            val cleanedLine = boxDrawingRegex.replace(lines[idx], " ").trim()
            val match = plainUrlRegex.find(cleanedLine)
            if (match != null) {
                val sb = StringBuilder(match.value)
                var nextIdx = idx + 1
                var prevEndsWithUrl = cleanedLine.endsWith(match.value)
                while (nextIdx < lines.size && prevEndsWithUrl) {
                    val nextTrim = boxDrawingRegex.replace(lines[nextIdx], " ").trim()
                    if (nextTrim.isNotEmpty() &&
                        !nextTrim.contains(' ') &&
                        !nextTrim.startsWith("http://") &&
                        !nextTrim.startsWith("https://") &&
                        !nextTrim.startsWith("Paste") &&
                        !nextTrim.startsWith("If ") &&
                        nextTrim.matches(Regex("""[A-Za-z0-9._~:/?#\[\]@!$&'()*+,;=%-]+"""))
                    ) {
                        sb.append(nextTrim)
                        nextIdx++
                    } else {
                        break
                    }
                }
                plainCandidates.add(sb.toString().trimEnd('.', ',', ';'))
                idx = nextIdx
            } else {
                idx++
            }
        }
        if (osc8Candidates.isEmpty() && plainCandidates.isEmpty()) return ""
        return pickBestAuthUrl(osc8Candidates, plainCandidates)
    }

    private fun pickBestAuthUrl(osc8Urls: List<String>, plainUrls: List<String>): String {
        val priorityHints = listOf(
            "claude.ai/oauth",
            "console.anthropic.com",
            "auth.openai.com",
            "chatgpt.com",
            "accounts.google.com",
            "oauth",
            "device",
            "login",
            "authorize",
        )
        for (hint in priorityHints) {
            val osc8Match = osc8Urls.lastOrNull { it.contains(hint, ignoreCase = true) }
            if (osc8Match != null) return osc8Match
            val plainMatch = plainUrls.lastOrNull { it.contains(hint, ignoreCase = true) }
            if (plainMatch != null) return plainMatch
        }
        return plainUrls.lastOrNull() ?: osc8Urls.lastOrNull().orEmpty()
    }

    fun extractDeviceCodeFromTerminal(raw: String): String {
        if (raw.isBlank()) return ""
        val stripped = boxDrawingRegex.replace(
            ansiEscapeRegex.replace(raw, "")
                .replace("\r\n", "\n")
                .replace('\r', '\n'),
            " ",
        )
        deviceCodeLineRegex.findAll(stripped).lastOrNull()?.let { m ->
            val code = m.groupValues[1].trim()
            if (code.any { it.isDigit() } || code.length >= 9) return code
        }
        standaloneDeviceCodeRegex.findAll(stripped).lastOrNull()?.let { m ->
            val code = m.groupValues[1].trim()
            if (code.any { it.isDigit() } || code.length >= 9) return code
        }
        return ""
    }

    fun parseCodexModelsCacheJson(raw: String, source: String = uiText("Codex CLI Canlı")): List<ProviderModelItem> {
        val root = runCatching { json.parseToJsonElement(raw).asJsonObjectOrNull() }.getOrNull() ?: return emptyList()
        val modelsArr = root["models"].asJsonArrayOrNull()
            ?: root["data"].asJsonArrayOrNull()
            ?: return emptyList()
        data class WeightedItem(val priority: Int, val order: Int, val item: ProviderModelItem)
        val parsed = mutableListOf<WeightedItem>()
        modelsArr.forEachIndexed { idx, el ->
            val obj = el.asJsonObjectOrNull() ?: return@forEachIndexed
            val visibility = obj["visibility"].asStringOrNull()?.lowercase().orEmpty()
            val hidden = obj["hidden"].asBooleanOrNull() == true
            if (visibility == "hide" || visibility == "hidden" || hidden) return@forEachIndexed

            val slug = obj["slug"].asStringOrNull()
                ?: obj["id"].asStringOrNull()
                ?: obj["model"].asStringOrNull()
                ?: return@forEachIndexed
            if (slug.isBlank()) return@forEachIndexed

            val display = obj["display_name"].asStringOrNull()
                ?: obj["displayName"].asStringOrNull()
                ?: formatFriendlyModelLabel(slug)
            val desc = obj["description"].asStringOrNull().orEmpty().trim()
            val priority = obj["priority"].asIntOrNull() ?: idx
            val defaultEffort = obj["default_reasoning_level"].asStringOrNull()
                ?: obj["defaultReasoningEffort"].asStringOrNull()
                ?: ""
            val efforts = extractReasoningEfforts(obj)
            val isDefault = obj["is_default"].asBooleanOrNull() == true ||
                obj["isDefault"].asBooleanOrNull() == true

            parsed.add(
                WeightedItem(
                    priority = priority,
                    order = idx,
                    item = ProviderModelItem(
                        id = slug.trim(),
                        label = display.trim().ifBlank { formatFriendlyModelLabel(slug) },
                        description = desc,
                        reasoningEfforts = efforts,
                        defaultReasoningEffort = defaultEffort.trim(),
                        isDefault = isDefault,
                        source = source,
                    ),
                )
            )
        }
        return parsed
            .sortedWith(compareBy<WeightedItem> { it.priority }.thenBy { it.order })
            .map { it.item }
            .distinctBy { it.id.lowercase() }
    }

    fun parseCodexAppServerModelListResponse(rawLines: String, source: String = uiText("Codex CLI Canlı")): List<ProviderModelItem> {
        for (line in rawLines.lineSequence().map { it.trim() }.filter { it.startsWith("{") }) {
            val root = runCatching { json.parseToJsonElement(line).asJsonObjectOrNull() }.getOrNull() ?: continue
            val result = root["result"].asJsonObjectOrNull() ?: continue
            val data = result["data"].asJsonArrayOrNull()
                ?: result["models"].asJsonArrayOrNull()
                ?: continue
            val items = mutableListOf<ProviderModelItem>()
            data.forEach { el ->
                val obj = el.asJsonObjectOrNull() ?: return@forEach
                val hidden = obj["hidden"].asBooleanOrNull() == true ||
                    obj["visibility"].asStringOrNull().equals("hide", ignoreCase = true)
                if (hidden) return@forEach
                val id = obj["id"].asStringOrNull()
                    ?: obj["model"].asStringOrNull()
                    ?: obj["slug"].asStringOrNull()
                    ?: return@forEach
                if (id.isBlank()) return@forEach
                val label = obj["displayName"].asStringOrNull()
                    ?: obj["display_name"].asStringOrNull()
                    ?: formatFriendlyModelLabel(id)
                val desc = obj["description"].asStringOrNull().orEmpty().trim()
                val efforts = extractReasoningEfforts(obj)
                val defaultEffort = obj["defaultReasoningEffort"].asStringOrNull()
                    ?: obj["default_reasoning_level"].asStringOrNull()
                    ?: ""
                val isDefault = obj["isDefault"].asBooleanOrNull() == true ||
                    obj["is_default"].asBooleanOrNull() == true
                items.add(
                    ProviderModelItem(
                        id = id.trim(),
                        label = label.trim().ifBlank { formatFriendlyModelLabel(id) },
                        description = desc,
                        reasoningEfforts = efforts,
                        defaultReasoningEffort = defaultEffort.trim(),
                        isDefault = isDefault,
                        source = source,
                    )
                )
            }
            if (items.isNotEmpty()) {
                return items.distinctBy { it.id.lowercase() }
            }
        }
        return emptyList()
    }

    fun parseOpenAiModelsApiJson(raw: String, source: String = uiText("OpenAI API Canlı")): List<ProviderModelItem> {
        val root = runCatching { json.parseToJsonElement(raw).asJsonObjectOrNull() }.getOrNull() ?: return emptyList()
        val data = root["data"].asJsonArrayOrNull() ?: return emptyList()
        val excludedSubstrings = listOf(
            "audio", "realtime", "tts", "whisper", "dall-e", "embedding",
            "moderation", "sora", "transcribe", "image", "babbage", "davinci",
            "instruct", "search-preview", "diarize", "computer-use",
        )
        val snapshotDateSuffix = Regex("""-\d{4}-\d{2}-\d{2}$""")
        data class Entry(val id: String, val created: Long)
        val entries = data.mapNotNull { el ->
            val obj = el.asJsonObjectOrNull() ?: return@mapNotNull null
            val id = obj["id"].asStringOrNull()?.trim().orEmpty()
            if (id.isBlank()) return@mapNotNull null
            val lower = id.lowercase()
            val allowedPrefix = lower.startsWith("gpt-") ||
                lower.startsWith("o1") ||
                lower.startsWith("o3") ||
                lower.startsWith("o4") ||
                lower.startsWith("codex") ||
                lower.contains("-codex")
            if (!allowedPrefix) return@mapNotNull null
            if (excludedSubstrings.any { lower.contains(it) }) return@mapNotNull null
            if (lower.startsWith("gpt-3.5")) return@mapNotNull null
            val created = obj["created"].asLongOrNull() ?: 0L
            Entry(id, created)
        }
        // Prefer canonical aliases over dated snapshots when the canonical alias also exists
        val idSet = entries.map { it.id.lowercase() }.toSet()
        val deduped = entries.filter { entry ->
            val stripped = snapshotDateSuffix.replace(entry.id.lowercase(), "")
            stripped == entry.id.lowercase() || stripped !in idSet
        }
        return deduped
            .sortedWith(
                compareByDescending<Entry> { scoreOpenAiModelPriority(it.id) }
                    .thenByDescending { it.created }
                    .thenBy { it.id }
            )
            .take(24)
            .mapIndexed { idx, entry ->
                val reasoning = entry.id.lowercase().let {
                    it.startsWith("gpt-5") || it.startsWith("o1") || it.startsWith("o3") || it.startsWith("o4") || it.contains("codex")
                }
                ProviderModelItem(
                    id = entry.id,
                    label = formatFriendlyModelLabel(entry.id),
                    description = if (reasoning) uiText("Akıl yürütme destekli OpenAI modeli") else "OpenAI modeli",
                    reasoningEfforts = if (reasoning) listOf("low", "medium", "high") else emptyList(),
                    defaultReasoningEffort = if (reasoning) "medium" else "",
                    isDefault = idx == 0,
                    source = source,
                )
            }
    }

    fun parseAnthropicModelsApiJson(raw: String, source: String = uiText("Anthropic API Canlı")): List<ProviderModelItem> {
        val root = runCatching { json.parseToJsonElement(raw).asJsonObjectOrNull() }.getOrNull() ?: return emptyList()
        val data = root["data"].asJsonArrayOrNull() ?: return emptyList()
        val items = mutableListOf<ProviderModelItem>()
        data.forEachIndexed { idx, el ->
            val obj = el.asJsonObjectOrNull() ?: return@forEachIndexed
            val id = obj["id"].asStringOrNull()?.trim().orEmpty()
            if (id.isBlank()) return@forEachIndexed
            val display = obj["display_name"].asStringOrNull()?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: formatFriendlyModelLabel(id)
            val efforts = if (id.lowercase().contains("haiku")) {
                listOf("low", "medium", "high")
            } else {
                listOf("low", "medium", "high", "max")
            }
            items.add(
                ProviderModelItem(
                    id = id,
                    label = display,
                    description = uiText("Anthropic canlı model kataloğu"),
                    reasoningEfforts = efforts,
                    defaultReasoningEffort = if (id.lowercase().contains("opus")) "high" else "medium",
                    supportsImages = true,
                    isDefault = idx == 0,
                    source = source,
                )
            )
        }
        return items.distinctBy { it.id.lowercase() }
    }

    private fun extractReasoningEfforts(obj: JsonObject): List<String> {
        val arr = obj["supported_reasoning_levels"].asJsonArrayOrNull()
            ?: obj["supportedReasoningEfforts"].asJsonArrayOrNull()
            ?: obj["reasoning_efforts"].asJsonArrayOrNull()
            ?: return emptyList()
        return arr.mapNotNull { el ->
            el.asStringOrNull()?.trim()?.lowercase()?.takeIf { it.isNotBlank() }
                ?: el.asJsonObjectOrNull()?.let { o ->
                    o["effort"].asStringOrNull()
                        ?: o["reasoningEffort"].asStringOrNull()
                        ?: o["level"].asStringOrNull()
                        ?: o["id"].asStringOrNull()
                }?.trim()?.lowercase()?.takeIf { it.isNotBlank() }
        }.distinct()
    }

    private fun scoreOpenAiModelPriority(id: String): Int {
        val lower = id.lowercase()
        return when {
            lower == "gpt-5.4" -> 120
            lower.startsWith("gpt-5.4") -> 115
            lower.contains("codex") && lower.startsWith("gpt-5") -> 110
            lower.startsWith("gpt-5.") -> 105
            lower.startsWith("gpt-5") -> 100
            lower == "o4-mini" -> 92
            lower == "o3" -> 90
            lower.startsWith("o4") -> 88
            lower.startsWith("o3") -> 85
            lower.startsWith("gpt-4.1") -> 75
            lower.startsWith("gpt-4o") -> 70
            else -> 50
        }
    }

    fun formatEffortTierLabel(raw: String): String = when (raw.trim().lowercase(Locale.ROOT)) {
        "", "default", "auto", "varsayilan", "standart", "standard" -> uiText("Standart")
        "none" -> "None"
        "minimal" -> "Minimal"
        "low" -> "Low"
        "medium", "med" -> "Medium"
        "high" -> "High"
        "xhigh", "extra_high", "extra-high", "extra high" -> "XHigh"
        "max" -> "Max"
        "ultra" -> "Ultra"
        "persistent" -> "Persistent"
        else -> raw.trim().replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
    }

    fun effortSortOrder(raw: String): Int = when (raw.trim().lowercase(Locale.ROOT)) {
        "none" -> -1
        "minimal" -> 0
        "low" -> 1
        "medium", "med" -> 2
        "", "standart", "standard", "default", "auto" -> 3
        "high" -> 4
        "xhigh", "extra_high", "extra-high", "extra high" -> 5
        "max" -> 6
        "ultra" -> 7
        "persistent" -> 8
        else -> 9
    }

    fun buildProviderModelGroups(
        provider: ActiveProvider,
        items: List<ProviderModelItem>,
        quotaGroups: List<QuotaGroupSummary> = emptyList(),
    ): List<ProviderModelGroup> {
        val allBuckets = quotaGroups.flatMap { it.buckets }
        val b5h = allBuckets.firstOrNull { it.window == "5h" }
        val bWk = allBuckets.firstOrNull { it.window == "weekly" }
        val shortFrac = b5h?.takeIf { !it.disabled }?.remainingFraction
        val shortReset = b5h?.resetTime
        val weekFrac = bWk?.remainingFraction
        val weekReset = bWk?.resetTime
        val effFrac = when {
            weekFrac != null && (weekFrac <= 0.0 || b5h?.disabled == true) -> weekFrac
            shortFrac != null && weekFrac != null -> minOf(shortFrac, weekFrac)
            shortFrac != null -> shortFrac
            else -> weekFrac
        }
        val effReset = when {
            weekFrac != null && (weekFrac <= 0.0 || b5h?.disabled == true) -> weekReset ?: shortReset
            shortFrac != null -> shortReset ?: weekReset
            else -> weekReset
        }

        return items.map { item ->
            val rawEfforts = item.reasoningEfforts
                .map { it.trim().lowercase(Locale.ROOT) }
                .filter { it.isNotBlank() }
                .distinct()
                .ifEmpty {
                    when (provider) {
                        ActiveProvider.CODEX -> listOf("low", "medium", "high", "xhigh")
                        ActiveProvider.CLAUDE -> listOf("low", "medium", "high", "max")
                        else -> emptyList()
                    }
                }
            val sortedEfforts = rawEfforts.sortedBy { effortSortOrder(it) }
            val variants = if (sortedEfforts.isEmpty()) {
                val quotaItem = ModelQuotaItem(
                    id = item.id,
                    label = item.label.ifBlank { item.id },
                    tagTitle = if (item.isDefault) uiText("Önerilen") else "",
                    tagDescription = item.description,
                    supportsImages = item.supportsImages,
                    remainingFraction = effFrac,
                    resetTime = effReset,
                    shortTermFraction = shortFrac,
                    shortTermResetTime = shortReset,
                    weeklyFraction = weekFrac,
                    weeklyResetTime = weekReset,
                    family = provider.id,
                )
                listOf(
                    ProviderModelVariant(
                        provider = provider,
                        modelId = item.id,
                        effort = "",
                        tierLabel = uiText("Standart"),
                        model = quotaItem,
                    )
                )
            } else {
                sortedEfforts.map { eff ->
                    val tierLbl = formatEffortTierLabel(eff)
                    val quotaItem = ModelQuotaItem(
                        id = item.id,
                        label = "${item.label.ifBlank { item.id }} ($tierLbl)",
                        tagTitle = if (item.isDefault) uiText("Önerilen") else "",
                        tagDescription = item.description,
                        supportsImages = item.supportsImages,
                        remainingFraction = effFrac,
                        resetTime = effReset,
                        shortTermFraction = shortFrac,
                        shortTermResetTime = shortReset,
                        weeklyFraction = weekFrac,
                        weeklyResetTime = weekReset,
                        family = provider.id,
                    )
                    ProviderModelVariant(
                        provider = provider,
                        modelId = item.id,
                        effort = eff,
                        tierLabel = tierLbl,
                        model = quotaItem,
                    )
                }
            }
            val preferredEffort = item.defaultReasoningEffort.trim().lowercase(Locale.ROOT)
            val primary = variants.firstOrNull { it.effort.equals(preferredEffort, ignoreCase = true) }
                ?: variants.firstOrNull { it.effort.equals("medium", ignoreCase = true) }
                ?: variants.firstOrNull { it.effort.equals("high", ignoreCase = true) }
                ?: variants.first()
            ProviderModelGroup(
                provider = provider,
                baseName = item.label.ifBlank { item.id },
                family = provider.id,
                variants = variants,
                primaryVariant = primary,
            )
        }
    }

    fun parseCodexAccountReadResponse(rawLines: String): CodexAccountSnapshot? {
        for (line in rawLines.lineSequence().map { it.trim() }.filter { it.startsWith("{") }) {
            val root = runCatching { json.parseToJsonElement(line).asJsonObjectOrNull() }.getOrNull() ?: continue
            val result = root["result"].asJsonObjectOrNull() ?: continue
            val acct = result["account"].asJsonObjectOrNull() ?: continue
            val authType = acct["type"].asStringOrNull().orEmpty().trim()
            val email = acct["email"].asStringOrNull().orEmpty().trim()
            val planType = acct["planType"].asStringOrNull()
                ?: acct["plan_type"].asStringOrNull()
                ?: ""
            val workspaceName = acct["workspaceName"].asStringOrNull().orEmpty().trim()
            if (authType.isNotBlank() || email.isNotBlank() || planType.isNotBlank()) {
                return CodexAccountSnapshot(
                    authType = authType,
                    email = email,
                    planType = formatCodexPlan(planType),
                    workspaceName = workspaceName,
                )
            }
        }
        return null
    }

    fun parseCodexRateLimitsResponse(rawLines: String): CodexRateLimitsSnapshot? {
        for (line in rawLines.lineSequence().map { it.trim() }.filter { it.startsWith("{") }) {
            val root = runCatching { json.parseToJsonElement(line).asJsonObjectOrNull() }.getOrNull() ?: continue
            val result = root["result"].asJsonObjectOrNull() ?: continue
            val byId = result["rateLimitsByLimitId"].asJsonObjectOrNull()
            val single = result["rateLimits"].asJsonObjectOrNull()
            if (byId == null && single == null) continue

            val groups = mutableListOf<QuotaGroupSummary>()
            var resolvedPlan = single?.get("planType").asStringOrNull().orEmpty()
            val debugParts = mutableListOf<String>()

            fun parseLimitEntry(limitKey: String, obj: JsonObject) {
                val limitName = obj["limitName"].asStringOrNull()?.takeIf { it.isNotBlank() }
                    ?: when (limitKey.lowercase(Locale.ROOT)) {
                        "codex" -> uiText("Codex Modelleri")
                        else -> limitKey.replace('_', ' ').replaceFirstChar { it.uppercase() }
                    }
                val entryPlan = obj["planType"].asStringOrNull().orEmpty()
                if (resolvedPlan.isBlank() && entryPlan.isNotBlank()) resolvedPlan = entryPlan
                val buckets = mutableListOf<QuotaBucket>()
                listOf("primary" to true, "secondary" to false).forEach { (field, isPrimary) ->
                    val wObj = obj[field].asJsonObjectOrNull() ?: return@forEach
                    val usedPct = wObj["usedPercent"].asDoubleOrNull()
                        ?: wObj["used_percent"].asDoubleOrNull()
                        ?: return@forEach
                    val remFrac = (1.0 - (usedPct / 100.0)).coerceIn(0.0, 1.0)
                    val mins = wObj["windowDurationMins"].asLongOrNull()
                        ?: wObj["window_duration_mins"].asLongOrNull()
                    val resetsEpoch = wObj["resetsAt"].asLongOrNull()
                        ?: wObj["resets_at"].asLongOrNull()
                    val resetIso = resetsEpoch?.takeIf { it > 0L }?.let {
                        runCatching { Instant.ofEpochSecond(it).toString() }.getOrNull()
                    }
                    val (winKey, winLabel) = classifyCodexWindow(mins, isPrimary)
                    buckets.add(
                        QuotaBucket(
                            bucketId = "codex-$limitKey-$field",
                            displayName = winLabel,
                            description = "Codex $winLabel",
                            window = winKey,
                            windowLabel = winLabel,
                            remainingFraction = remFrac,
                            resetTime = resetIso,
                            disabled = false,
                            synthesized = false,
                        )
                    )
                    debugParts.add("$limitKey.$field($winKey:${(remFrac * 100).toInt()}%)")
                }
                if (buckets.isNotEmpty()) {
                    groups.add(
                        QuotaGroupSummary(
                            displayName = limitName,
                            description = uiText("OpenAI ChatGPT / Codex CLI canlı kullanım kotası"),
                            buckets = buckets.sortedBy {
                                when (it.window) {
                                    "5h" -> 0
                                    "daily" -> 1
                                    "weekly" -> 2
                                    else -> 3
                                }
                            },
                        )
                    )
                }
            }

            if (byId != null && byId.isNotEmpty()) {
                byId.entries.forEach { (k, v) ->
                    v.asJsonObjectOrNull()?.let { parseLimitEntry(k, it) }
                }
            } else if (single != null) {
                val key = single["limitId"].asStringOrNull()?.ifBlank { "codex" } ?: "codex"
                parseLimitEntry(key, single)
            }

            if (groups.isNotEmpty()) {
                return CodexRateLimitsSnapshot(
                    groups = groups,
                    planType = formatCodexPlan(resolvedPlan),
                    rawDebug = debugParts.joinToString(", "),
                )
            }
        }
        return null
    }

    private fun classifyCodexWindow(windowMins: Long?, isPrimary: Boolean): Pair<String, String> = when {
        windowMins == null -> if (isPrimary) "5h" to uiText("5 Saatlik Limit") else "weekly" to uiText("Haftalık Limit")
        windowMins in 240L..360L -> "5h" to uiText("5 Saatlik Limit")
        windowMins in 1200L..1600L -> "daily" to uiText("Günlük Limit")
        windowMins >= 7200L -> "weekly" to uiText("Haftalık Limit")
        windowMins < 120L -> "${windowMins}m" to uiText("{0} Dakikalık Limit", windowMins)
        else -> "${windowMins / 60L}h" to uiText("{0} Saatlik Limit", windowMins / 60L)
    }

    private fun formatCodexPlan(raw: String): String = when (raw.trim().lowercase(Locale.ROOT)) {
        "" -> ""
        "plus" -> "ChatGPT Plus"
        "pro" -> "ChatGPT Pro"
        "team" -> "ChatGPT Team"
        "enterprise" -> "ChatGPT Enterprise"
        "free" -> "ChatGPT Free"
        else -> "ChatGPT ${raw.trim().replaceFirstChar { it.uppercase() }}"
    }

    fun formatFriendlyModelLabel(id: String): String {
        val trimmed = id.trim()
        if (trimmed.isBlank()) return ""
        val lower = trimmed.lowercase()
        return when {
            lower == "sonnet" -> uiText("Claude Sonnet (En Güncel)")
            lower == "opus" -> uiText("Claude Opus (En Güncel)")
            lower == "haiku" -> uiText("Claude Haiku (En Güncel)")
            lower.startsWith("gpt-") -> "GPT-" + trimmed.substring(4)
                .replace("-mini", " Mini")
                .replace("-nano", " Nano")
                .replace("-codex", " Codex")
                .replace("-pro", " Pro")
                .replace("-max", " Max")
            lower.startsWith("claude-") -> trimmed.split('-')
                .joinToString(" ") { part ->
                    part.replaceFirstChar { ch -> if (ch.isLowerCase()) ch.titlecase() else ch.toString() }
                }
            else -> trimmed
        }
    }
}

internal class LiveModelCatalog(
    context: Context,
    private val engines: Engines,
) {
    private val cacheFile = AtomicFile(File(context.filesDir, "provider_models_cache.json"))
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }
    private val http = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var cached: ProviderModelsCache = loadCache()

    @Volatile
    private var lastCodexQuotaState: ProviderQuotaState? = null

    fun currentCache(): ProviderModelsCache = cached

    fun currentCodexQuota(): ProviderQuotaState? = lastCodexQuotaState

    fun codexModels(useApi: Boolean): List<ProviderModelItem> {
        val list = cached.codexModels
        if (list.isNotEmpty()) return list
        return LiveModelParsers.FALLBACK_CODEX_MODELS
    }

    fun claudeModels(useApi: Boolean): List<ProviderModelItem> {
        val list = cached.claudeModels
        if (list.isNotEmpty()) return list
        return if (useApi) LiveModelParsers.FALLBACK_CLAUDE_API_MODELS else LiveModelParsers.FALLBACK_CLAUDE_CLI_MODELS
    }

    fun recordObservedModel(agent: Agent, modelId: String, source: String) {
        val cleanId = modelId.trim()
        if (cleanId.isBlank()) return
        val existing = when (agent) {
            Agent.CODEX -> cached.codexModels
            Agent.CLAUDE -> cached.claudeModels
            Agent.AGY, Agent.OPENCODE -> return
        }
        if (existing.any { it.id.equals(cleanId, ignoreCase = true) }) return
        val newItem = ProviderModelItem(
            id = cleanId,
            label = LiveModelParsers.formatFriendlyModelLabel(cleanId),
            description = uiText("Aktif oturumdan algılandı"),
            source = source,
        )
        val updated = when (agent) {
            Agent.CODEX -> cached.copy(
                codexModels = listOf(newItem) + existing,
                codexUpdatedAtMs = System.currentTimeMillis(),
                codexSource = source,
            )
            Agent.CLAUDE -> cached.copy(
                claudeModels = listOf(newItem) + existing,
                claudeUpdatedAtMs = System.currentTimeMillis(),
                claudeSource = source,
            )
            Agent.AGY, Agent.OPENCODE -> return
        }
        saveCache(updated)
    }

    suspend fun refreshCodexModels(profile: Profile, forceProbe: Boolean = false): List<ProviderModelItem> =
        withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            // 1. Direct OpenAI API mode -> live GET /v1/models
            if (profile.api && engines.keys.has(Agent.CODEX)) {
                val apiKey = runCatching { engines.keys.read(Agent.CODEX) }.getOrNull().orEmpty()
                if (apiKey.isNotBlank()) {
                    val fetched = fetchOpenAiModelsApi(apiKey)
                    if (fetched.isNotEmpty()) {
                        saveCache(
                            cached.copy(
                                codexModels = fetched,
                                codexUpdatedAtMs = now,
                                codexSource = uiText("OpenAI API Canlı"),
                            )
                        )
                        return@withContext fetched
                    }
                }
            }

            // 2. Codex CLI mode -> check ~/.codex/models_cache.json AND/OR live codex app-server model/list
            val codexHome = File(engines.packages.accountDir(Agent.CODEX), ".codex")
            val modelsCacheFile = File(codexHome, "models_cache.json")
            val cacheAgeMs = if (modelsCacheFile.isFile) (now - modelsCacheFile.lastModified()) else Long.MAX_VALUE

            if (engines.packages.ready(Agent.CODEX) && engines.hasCodexCliAuth()) {
                val shouldProbe = forceProbe || !modelsCacheFile.isFile || cacheAgeMs > 30L * 60_000L
                if (shouldProbe) {
                    val probe = probeCodexAppServer(includeModels = true, includeLimits = true)
                    updateCodexQuotaFromProbe(profile, probe)
                    if (probe.models.isNotEmpty()) {
                        saveCache(
                            cached.copy(
                                codexModels = probe.models,
                                codexUpdatedAtMs = now,
                                codexSource = uiText("Codex CLI Canlı"),
                            )
                        )
                        return@withContext probe.models
                    }
                }
                if (modelsCacheFile.isFile) {
                    val raw = runCatching { modelsCacheFile.readText(Charsets.UTF_8) }.getOrNull().orEmpty()
                    val fromDisk = LiveModelParsers.parseCodexModelsCacheJson(raw, uiText("Codex CLI Önbellek"))
                    if (fromDisk.isNotEmpty()) {
                        saveCache(
                            cached.copy(
                                codexModels = fromDisk,
                                codexUpdatedAtMs = now,
                                codexSource = uiText("Codex CLI Önbellek"),
                            )
                        )
                        return@withContext fromDisk
                    }
                }
            }

            // 3. Fallback: if user saved an OpenAI API key even while in CLI mode, enrich from /v1/models
            if (engines.keys.has(Agent.CODEX)) {
                val apiKey = runCatching { engines.keys.read(Agent.CODEX) }.getOrNull().orEmpty()
                if (apiKey.isNotBlank()) {
                    val fetched = fetchOpenAiModelsApi(apiKey)
                    if (fetched.isNotEmpty()) {
                        saveCache(
                            cached.copy(
                                codexModels = fetched,
                                codexUpdatedAtMs = now,
                                codexSource = uiText("OpenAI API Canlı"),
                            )
                        )
                        return@withContext fetched
                    }
                }
            }

            codexModels(profile.api)
        }

    suspend fun refreshClaudeModels(profile: Profile): List<ProviderModelItem> =
        withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val discovered = mutableListOf<ProviderModelItem>()
            var sourceLabel = ""

            // 1. Live Anthropic /v1/models when API key is available
            if (engines.keys.has(Agent.CLAUDE)) {
                val apiKey = runCatching { engines.keys.read(Agent.CLAUDE) }.getOrNull().orEmpty()
                if (apiKey.isNotBlank()) {
                    val fromApi = fetchAnthropicModelsApi(apiKey)
                    if (fromApi.isNotEmpty()) {
                        discovered.addAll(fromApi)
                        sourceLabel = uiText("Anthropic API Canlı")
                    }
                }
            }

            // 2. If in CLI mode, always include dynamic auto-updating CLI aliases at the top
            if (!profile.api) {
                val cliSettingsModel = readClaudeSettingsModel()
                val cliItems = mutableListOf<ProviderModelItem>()
                if (cliSettingsModel.isNotBlank() && discovered.none { it.id.equals(cliSettingsModel, ignoreCase = true) }) {
                    cliItems.add(
                        ProviderModelItem(
                            id = cliSettingsModel,
                            label = LiveModelParsers.formatFriendlyModelLabel(cliSettingsModel),
                            description = uiText("Claude CLI ayarlarında seçili model"),
                            isDefault = true,
                            source = "Claude CLI Ayar",
                        )
                    )
                }
                cliItems.addAll(LiveModelParsers.FALLBACK_CLAUDE_CLI_MODELS)
                cliItems.addAll(discovered)
                val merged = cliItems.distinctBy { it.id.lowercase() }
                val finalSource = if (sourceLabel.isNotBlank()) "Claude CLI + $sourceLabel" else uiText("Claude CLI Canlı Takma Ad")
                saveCache(
                    cached.copy(
                        claudeModels = merged,
                        claudeUpdatedAtMs = now,
                        claudeSource = finalSource,
                    )
                )
                return@withContext merged
            }

            if (discovered.isNotEmpty()) {
                saveCache(
                    cached.copy(
                        claudeModels = discovered,
                        claudeUpdatedAtMs = now,
                        claudeSource = sourceLabel,
                    )
                )
                return@withContext discovered
            }

            claudeModels(profile.api)
        }

    private fun readClaudeSettingsModel(): String {
        val dir = engines.packages.accountDir(Agent.CLAUDE)
        val settingsFile = File(dir, ".claude/settings.json")
        if (!settingsFile.isFile) return ""
        val raw = runCatching { settingsFile.readText(Charsets.UTF_8) }.getOrNull() ?: return ""
        val root = runCatching { json.parseToJsonElement(raw).asJsonObjectOrNull() }.getOrNull() ?: return ""
        return root["model"].asStringOrNull()?.trim().orEmpty()
    }

    suspend fun refreshCodexLiveQuota(profile: Profile): ProviderQuotaState = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        if (profile.api) {
            val hasKey = engines.keys.has(Agent.CODEX)
            val apiSnap = ApiRateLimitStore.get(Agent.CODEX)
            val groups = ApiRateLimitStore.toQuotaGroups("OpenAI API Limitleri", apiSnap)
            val state = ProviderQuotaState(
                provider = ActiveProvider.CODEX,
                connected = hasKey,
                connectionLabel = if (hasKey) uiText("OpenAI API Hazır") else uiText("OpenAI API anahtarı gerekli"),
                account = if (hasKey) uiText("OpenAI API Anahtarı Bağlı") else "",
                plan = if (hasKey) "OpenAI API" else "",
                groups = groups,
                source = if (groups.isNotEmpty()) uiText("OpenAI API Başlıkları") else "OpenAI API",
                updatedAtMs = apiSnap?.updatedAtMs?.takeIf { it > 0L } ?: now,
            )
            lastCodexQuotaState = state
            return@withContext state
        }

        val cliInstalled = engines.packages.ready(Agent.CODEX)
        val hasCliAuth = engines.hasCodexCliAuth()
        if (!cliInstalled || !hasCliAuth) {
            val disconnected = ProviderQuotaState(
                provider = ActiveProvider.CODEX,
                connected = false,
                connectionLabel = if (cliInstalled) uiText("CLI kurulu • ChatGPT girişi gerekli") else engines.packages.progress(Agent.CODEX),
                source = uiText("Bağlı değil"),
                updatedAtMs = now,
            )
            lastCodexQuotaState = disconnected
            return@withContext disconnected
        }

        val probe = probeCodexAppServer(includeModels = true, includeLimits = true)
        if (probe.models.isNotEmpty()) {
            saveCache(
                cached.copy(
                    codexModels = probe.models,
                    codexUpdatedAtMs = now,
                    codexSource = uiText("Codex CLI Canlı"),
                )
            )
        }
        updateCodexQuotaFromProbe(profile, probe)
    }

    private fun updateCodexQuotaFromProbe(profile: Profile, probe: CodexAppServerSnapshot): ProviderQuotaState {
        val now = System.currentTimeMillis()
        val prev = lastCodexQuotaState
        val groups = probe.rateLimits?.groups?.takeIf { it.isNotEmpty() } ?: prev?.groups.orEmpty()
        val plan = probe.account?.planType?.ifBlank { probe.rateLimits?.planType.orEmpty() }
            ?.ifBlank { prev?.plan.orEmpty() }
            .orEmpty()
            .ifBlank { if (profile.api) "OpenAI API" else "ChatGPT CLI" }
        val account = probe.account?.email?.ifBlank { prev?.account.orEmpty() }.orEmpty()
        val state = ProviderQuotaState(
            provider = ActiveProvider.CODEX,
            connected = true,
            connectionLabel = if (profile.api) uiText("OpenAI API Hazır") else uiText("ChatGPT CLI Hazır"),
            account = account,
            plan = plan,
            groups = groups,
            source = if (probe.rateLimits?.groups?.isNotEmpty() == true) uiText("Codex App-Server Canlı") else prev?.source?.ifBlank { "Codex CLI" } ?: "Codex CLI",
            updatedAtMs = now,
        )
        lastCodexQuotaState = state
        return state
    }

    internal suspend fun probeCodexAppServer(
        includeModels: Boolean = true,
        includeLimits: Boolean = true,
    ): CodexAppServerSnapshot {
        return withTimeoutOrNull(20_000L) {
            withContext(Dispatchers.IO) {
                val cwd = File(engines.scratch, "CODEX").apply { mkdirs() }
                val pb = runCatching {
                    engines.packages.launch(Agent.CODEX, cwd, listOf("app-server"), tty = false)
                        .redirectErrorStream(false)
                }.getOrNull() ?: return@withContext CodexAppServerSnapshot()
                val proc = runCatching { pb.start() }.getOrNull() ?: return@withContext CodexAppServerSnapshot()
                try {
                    val expectedIds = mutableSetOf<Int>()
                    if (includeModels) expectedIds.add(2)
                    if (includeLimits) {
                        expectedIds.add(3)
                        expectedIds.add(4)
                    }
                    val initDone = CompletableDeferred<Boolean>()
                    val allDone = CompletableDeferred<Boolean>()
                    val seenIds = mutableSetOf<Int>()
                    val outBuf = StringBuilder()

                    val errDrain = thread(isDaemon = true) {
                        runCatching {
                            proc.errorStream.bufferedReader(Charsets.UTF_8).use { br ->
                                while (br.readLine() != null) { /* drain stderr */ }
                            }
                        }
                    }

                    val reader = thread(isDaemon = true) {
                        runCatching {
                            proc.inputStream.bufferedReader(Charsets.UTF_8).use { br ->
                                while (true) {
                                    val line = br.readLine() ?: break
                                    synchronized(outBuf) { outBuf.appendLine(line) }
                                    val trimmed = line.trim()
                                    if (!trimmed.startsWith("{")) continue
                                    val parsed = runCatching { json.parseToJsonElement(trimmed).asJsonObjectOrNull() }.getOrNull()
                                        ?: continue
                                    val rpcId = parsed["id"].asIntOrNull() ?: continue
                                    if (rpcId == 1) {
                                        initDone.complete(true)
                                    } else if (rpcId in expectedIds) {
                                        seenIds.add(rpcId)
                                        if (seenIds.containsAll(expectedIds)) {
                                            allDone.complete(true)
                                            break
                                        }
                                    }
                                }
                            }
                        }
                        if (!initDone.isCompleted) initDone.complete(false)
                        if (!allDone.isCompleted) allDone.complete(false)
                    }

                    val bw = proc.outputStream.bufferedWriter(Charsets.UTF_8)
                    try {
                        bw.write("""{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"clientInfo":{"name":"model-studio","version":"6.4.0"}}}""")
                        bw.newLine()
                        bw.flush()

                        // Wait briefly for initialize response while keeping stdin OPEN
                        withTimeoutOrNull(6_000L) { initDone.await() }

                        bw.write("""{"jsonrpc":"2.0","method":"initialized","params":{}}""")
                        bw.newLine()
                        if (includeModels) {
                            bw.write("""{"jsonrpc":"2.0","id":2,"method":"model/list","params":{"includeHidden":false}}""")
                            bw.newLine()
                        }
                        if (includeLimits) {
                            bw.write("""{"jsonrpc":"2.0","id":3,"method":"account/read","params":{}}""")
                            bw.newLine()
                            bw.write("""{"jsonrpc":"2.0","id":4,"method":"account/rateLimits/read","params":{}}""")
                            bw.newLine()
                        }
                        bw.flush()

                        // Keep stdin OPEN until all expected RPC responses arrive or timeout
                        withTimeoutOrNull(12_000L) { allDone.await() }
                    } finally {
                        runCatching { bw.close() }
                    }

                    reader.join(1_500L)
                    errDrain.join(300L)
                    val snapshot = synchronized(outBuf) { outBuf.toString() }
                    CodexAppServerSnapshot(
                        models = if (includeModels) LiveModelParsers.parseCodexAppServerModelListResponse(snapshot, uiText("Codex CLI Canlı")) else emptyList(),
                        account = if (includeLimits) LiveModelParsers.parseCodexAccountReadResponse(snapshot) else null,
                        rateLimits = if (includeLimits) LiveModelParsers.parseCodexRateLimitsResponse(snapshot) else null,
                    )
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Exception) {
                    CodexAppServerSnapshot()
                } finally {
                    terminate(proc)
                }
            }
        } ?: CodexAppServerSnapshot()
    }

    private fun fetchOpenAiModelsApi(apiKey: String): List<ProviderModelItem> {
        return runCatching {
            val req = Request.Builder()
                .url("https://api.openai.com/v1/models")
                .header("Authorization", "Bearer ${apiKey.trim()}")
                .get()
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                val body = resp.body?.string().orEmpty()
                LiveModelParsers.parseOpenAiModelsApiJson(body, uiText("OpenAI API Canlı"))
            }
        }.getOrElse { emptyList() }
    }

    private fun fetchAnthropicModelsApi(apiKey: String): List<ProviderModelItem> {
        return runCatching {
            val req = Request.Builder()
                .url("https://api.anthropic.com/v1/models?limit=40")
                .header("x-api-key", apiKey.trim())
                .header("anthropic-version", "2023-06-01")
                .get()
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                val body = resp.body?.string().orEmpty()
                LiveModelParsers.parseAnthropicModelsApiJson(body, uiText("Anthropic API Canlı"))
            }
        }.getOrElse { emptyList() }
    }

    private fun loadCache(): ProviderModelsCache {
        return runCatching {
            if (!cacheFile.baseFile.exists()) return ProviderModelsCache()
            val raw = String(cacheFile.readFully(), Charsets.UTF_8)
            json.decodeFromString<ProviderModelsCache>(raw)
        }.getOrElse { ProviderModelsCache() }
    }

    @Synchronized
    private fun saveCache(next: ProviderModelsCache) {
        cached = next
        runCatching {
            val bytes = json.encodeToString(next).toByteArray(Charsets.UTF_8)
            val stream = cacheFile.startWrite()
            try {
                stream.write(bytes)
                cacheFile.finishWrite(stream)
            } catch (e: Exception) {
                cacheFile.failWrite(stream)
                throw e
            }
        }
    }
}
