package com.modelstudio.mobile.runtime

/**
 * Protects sensitive browser fields (passwords, OTPs, payment inputs, cookies, storage tokens)
 * from automated extraction or injection via `browser-ctl`.
 */
internal object BrowserPrivacyGuard {
    private val blockedEvalPatterns = listOf(
        Regex("""(?i)\bdocument\s*\.\s*cookie\b"""),
        Regex("""(?i)\b(localStorage|sessionStorage)\b"""),
        Regex("""(?i)type\s*=\s*["']?password["']?"""),
        Regex("""(?i)autocomplete\s*=\s*["']?(?:current-password|new-password|cc-[a-z-]+|one-time-code)["']?"""),
        Regex("""(?i)input\s*\[\s*name\s*\*?=\s*["']?(?:pass|passwd|pwd|secret|token|cvv|card)"""),
    )

    private val sensitiveSelectorPattern = Regex(
        """(?i)(?:type\s*=\s*["']?password["']?|password|passwd|cvv|cc-number|cc-csc|credit-?card|otp|pin-?code)"""
    )

    fun validateEvalScript(script: String): String? {
        val normalized = script.trim()
        if (normalized.isEmpty()) return "Empty script"
        for (pattern in blockedEvalPatterns) {
            if (pattern.containsMatchIn(normalized)) {
                return "Blocked by BrowserPrivacyGuard: script accesses sensitive credential or storage surface"
            }
        }
        return null
    }

    fun isSensitiveSelector(selector: String): Boolean =
        sensitiveSelectorPattern.containsMatchIn(selector)

    /**
     * JavaScript snippet that determines whether a DOM input element holds sensitive credentials
     * so `dumpDom()` and `typeSelector()` never read or expose password/payment values.
     */
    val DOM_SENSITIVE_CHECK_JS: String = """
        function __msIsSensitive(el) {
          if (!el) return false;
          var type = (el.getAttribute && el.getAttribute("type") || el.type || "").toLowerCase();
          if (type === "password") return true;
          var ac = (el.getAttribute && el.getAttribute("autocomplete") || "").toLowerCase();
          if (ac.indexOf("password") >= 0 || ac.indexOf("cc-") >= 0 || ac.indexOf("one-time-code") >= 0) return true;
          var ident = ((el.name || "") + " " + (el.id || "") + " " + (el.getAttribute && el.getAttribute("aria-label") || "")).toLowerCase();
          return /(password|passwd|secret|cvv|card.?num|security.?code|one.?time|otp)/.test(ident);
        }
    """.trimIndent()
}
