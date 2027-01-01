package com.modelstudio.mobile.runtime

/**
 * Central secret redactor applied to logs, audit entries, browser console output,
 * terminal exports, and portable session handoff bundles.
 */
object SecretRedactor {
    private const val MASK = "[REDACTED]"

    private val pemBlock = Regex(
        """(?s)-----BEGIN [^\n]*PRIVATE KEY[^\n-]*-----.*?(?:-----END [^\n]*PRIVATE KEY[^\n-]*-----|$)"""
    )
    private val authHeader = Regex(
        """(?i)\b(bearer|basic)\s+[A-Za-z0-9._~+/=-]{8,}"""
    )
    private val urlCredentials = Regex(
        """(https?://)([^/\s:@]+):([^/\s@]+)@"""
    )
    private val knownTokens = Regex(
        """\b(?:sk-ant-[A-Za-z0-9_-]{10,}|sk-proj-[A-Za-z0-9_-]{10,}|sk-[A-Za-z0-9_-]{16,}|AIza[0-9A-Za-z_-]{20,}|ya29\.[0-9A-Za-z_-]{16,}|ghp_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}|glpat-[A-Za-z0-9_-]{16,}|xox[baprs]-[A-Za-z0-9-]{10,}|AKIA[0-9A-Z]{16}|ASIA[0-9A-Z]{16}|eyJ[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,})\b"""
    )
    private val kvSecret = Regex(
        """(?i)(["']?[\w.-]{0,40}(?:api[_-]?key|access[_-]?token|refresh[_-]?token|secret|password|passwd|authorization|cookie|credential|pairing[_-]?code)["']?\s*[:=]\s*)(["']?)([^\s,"'}\]]{4,})(\2)"""
    )
    private val cliFlagSecret = Regex(
        """(?i)(--(?:api-key|token|password|secret|pair-code)\s+)(\S+)"""
    )
    private val adbPairCommand = Regex(
        """(?i)(adb\s+pair\s+\S+\s+)(\d{6})\b"""
    )

    fun redact(input: String): String {
        if (input.isEmpty()) return input
        var out = pemBlock.replace(input, MASK)
        out = urlCredentials.replace(out, "$1$MASK:$MASK@")
        out = authHeader.replace(out) { "${it.groupValues[1]} $MASK" }
        out = knownTokens.replace(out, MASK)
        out = kvSecret.replace(out) { "${it.groupValues[1]}${it.groupValues[2]}$MASK${it.groupValues[4]}" }
        out = cliFlagSecret.replace(out) { "${it.groupValues[1]}$MASK" }
        out = adbPairCommand.replace(out) { "${it.groupValues[1]}$MASK" }
        return out
    }

    fun containsSecret(input: String): Boolean = redact(input) != input
}
