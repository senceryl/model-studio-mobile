package com.modelstudio.mobile.studio

internal data class TeamRequest(val model: String = "", val effort: String = "")

private val providerToken = Regex("""(?i)(?<![\w./-])(opencode|codex|claude|antigravity|agy)(?:['’]?(?:ten|tan|den|dan|te|ta|de|da))?(?![\w./-])""")
private val modelToken = Regex("""(?i)(?:\bmodel(?:i)?\s*[:=]\s*|(?<![\w./-])(?=(?:gpt-|gemini-|claude-|sonnet\b|opus\b|haiku\b)))([a-z0-9][a-z0-9._-]{0,119})(?=$|[\s,;:)\x60])""")
private val effortToken = Regex("""(?i)(?<![\w./-])(?:efor(?:u)?|effort|reasoning_effort|variant)\s*[:=]?\s*(none|minimal|low|medium|high|xhigh|max|ultra)\b""")
private val exactEffort = Regex("""(?i)\b(?:efor(?:u)?|effort|reasoning_effort|variant)\s*[:=]\s*([a-z0-9_-]+)""")
private val standaloneEffort = Regex("""(?i)^\s*[,(:\x60 ]*\s*(minimal|low|medium|high|xhigh|max)\b""")

private val openCodeModelToken = Regex("""(?i)(?:\bmodel(?:i)?\s*[:=]\s*|(?<![\w./-])(?=opencode/))([a-z0-9][a-z0-9_./-]{0,159})(?=$|[\s,;)\x60])""")

internal fun teamRequest(text: String, agent: Agent): TeamRequest {
    // Only inspect the original user request, never a file, helper report or inbox.
    val plain = text.split("```").filterIndexed { i, _ -> i % 2 == 0 }.joinToString("\n")
    val matches = providerToken.findAll(plain).toList()
    var result = TeamRequest()
    for ((i, match) in matches.withIndex()) {
        if (!match.groupValues[1].equals(agent.name,true) && !match.groupValues[1].equals(agent.title,true)) continue
        val end = matches.getOrNull(i+1)?.range?.first ?: plain.length
        val part = plain.substring(match.range.last+1,end).substringBefore(';').substringBefore('\n').take(256)
        val model = if (agent == Agent.OPENCODE) openCodeModelToken.find(part) else modelToken.find(part)
        val effort = exactEffort.find(part) ?: effortToken.find(part) ?: model?.let { standaloneEffort.find(part.substring(it.range.last+1)) }
        if (model != null || effort != null) result = TeamRequest(
            model?.groupValues?.get(1) ?: result.model, effort?.groupValues?.get(1)?.lowercase() ?: result.effort)
    }
    return result
}
