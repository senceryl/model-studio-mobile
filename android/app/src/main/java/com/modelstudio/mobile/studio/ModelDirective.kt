package com.modelstudio.mobile.studio

import com.modelstudio.mobile.uiText
import com.modelstudio.mobile.engine.CatalogMatch

internal data class ModelChoice(val agent: Agent, val id: String, val label: String,
    val default: Boolean = false, val efforts: List<String> = emptyList())

internal data class ModelDirective(val agent: Agent, val request: TeamRequest, val trial: Boolean = false)

internal class UnknownModel(name: String) : IllegalArgumentException(
    uiText("“{0}” model listesinde bulunamadı. Ajanlar bölümünden modelleri yenileyin.", name)
)
private val english = Regex("""(?i)^(?:please\s+)?(?:run|use|try)\s+(.{1,80}?)(?:\s+as (?:a )?(?:subagent|worker))?(?=[:!,]|$)""")
private val repeat = Regex("""(?i)\s+(?:tekrar|yeniden)(?=\s+dene\b)""")
private val prefix = Regex("""(?i)^(?:ben\s+)?(?:(codex|claude|opencode|agy|antigravity)(?:['’]?(?:ten|tan|den|dan))?\s+)?(.{1,80}?)\s+(?:ile\s+)?(çalışsın|çalıştır|kullan|dene|başlat|run|use)(?=$|[\s.,!:;])""")
private val tier = Regex("""(?i)\s+(?:(?:efor|effort)\s*[:=]?\s*)?(minimal|low|medium|high|xhigh|max|ultra)(?:\s+(?:effort|efor)(?:ta|da)?)?$""")
private val greeting = Regex("""(?i)^(?:selam|merhaba|hey|lütfen)[,!. ]+""")
private val childPrefix = Regex("""(?i)^alt\s*ajan(?:ı|i)?(?:\s+olarak)?[\s:]+""")
private val childSuffix = Regex("""(?i)\s+alt\s*ajan(?:ı|i)?(?:\s+olarak)?(?=\s+(?:çalışsın|çalıştır|kullan|dene|başlat))""")
private val effortSuffix = Regex("""(?i)\s*\((minimal|low|medium|high|xhigh|max|ultra)\)$""")
private val known = setOf("gpt","gemini","sonnet","opus","haiku","claude","qwen","deepseek","kimi","glm","mistral","llama","grok","minimax")

// Resolve names against the catalog, never by building a plausible CLI slug.
internal fun modelDirective(text: String, catalog: List<ModelChoice>, active: Agent? = null): ModelDirective? {
    val line = text.trimStart().substringBefore('\n').take(180)
    val plain = line.replaceFirst(greeting, "")
    val child = childPrefix.containsMatchIn(plain) || childSuffix.containsMatchIn(plain)
    val command = plain.replaceFirst(childPrefix, "").replaceFirst(childSuffix, "").replace(repeat, "")
    val first = english.find(command)?.let { it.groupValues[1] + " run" } ?: command
    val match = prefix.find(first) ?: return null
    val provider = match.groupValues[1]
    val scope = Agent.entries.firstOrNull { it.name.equals(provider,true) || it.title.equals(provider,true) }
    val raw = match.groupValues[2]
    val effort = (tier.find(raw) ?: effortSuffix.find(raw))?.groupValues?.get(1)?.lowercase().orEmpty()
    val name = raw.replace(tier,"").replace(effortSuffix,"").trim()
    if (name.any { it in "\u0060\"{}" }) return null
    return resolveModel(name, effort, catalog, scope, active, child || scope != null)
        ?.copy(trial = match.groupValues[3].equals("dene", true))
}

// The planner and old paused jobs can contain a display label. Resolve it before approval and billing.
internal fun resolveChildModel(agent: Agent, request: TeamRequest, catalog: List<ModelChoice>): TeamRequest {
    val raw = request.model.trim()
    if (raw.isEmpty()) return request
    val suffix = effortSuffix.find(raw)
    val effort = request.effort.ifBlank { suffix?.groupValues?.get(1)?.lowercase().orEmpty() }
    return requireNotNull(resolveModel(raw.replace(effortSuffix, ""), effort, catalog, agent, agent, true)).request
}

private fun resolveModel(name: String, effort: String, catalog: List<ModelChoice>, scope: Agent?,
                         active: Agent?, strict: Boolean): ModelDirective? {
    val query = CatalogMatch.tokens(name)
    if (query.isEmpty()) {
        require(!strict) { uiText("Geçersiz model kimliği") }
        return null
    }
    val pool = catalog.filter { it.id.isNotBlank() && (scope == null || it.agent == scope) }
    val ranked = pool.mapNotNull { model ->
        val rank = CatalogMatch.score(name, model.id, model.label.replace(effortSuffix, ""), scope != null || model.id.startsWith(model.agent.name + "-", true))
        if (rank == 0) null else model to rank
    }
    if (ranked.isEmpty() && !strict && query.first() !in known &&
        !name.matches(Regex("""[\p{L}_/-]+[ -]?\d+(?:[.-]\d+)+"""))) return null
    val best = ranked.maxOfOrNull { it.second }
    val all = ranked.filter { it.second == best }.map { it.first }.distinctBy { it.agent to it.id }
    val current = all.sortedByDescending { it.agent == active }
    val options = if (effort.isEmpty()) current else current.filter {
        it.efforts.isEmpty() || it.efforts.any { value -> value.equals(effort, true) }
    }
    if (all.isEmpty()) throw UnknownModel(name)
    val chosen = options.singleOrNull() ?: throw IllegalArgumentException(
        uiText("Modeli veya eforu netleştirin. Seçenekler: {0}", current.take(5).joinToString { it.agent.title + " · " + it.id }))
    return ModelDirective(chosen.agent, TeamRequest(chosen.id, effort))
}
