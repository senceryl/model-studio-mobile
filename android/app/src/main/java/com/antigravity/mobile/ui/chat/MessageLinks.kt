package com.antigravity.mobile.ui.chat

internal data class MessageLink(val label: String, val target: String, val end: Int)

internal fun messageLinkAt(text: String, start: Int): MessageLink? {
    if (text.getOrNull(start) != '[') return null
    val close = text.indexOf("](", start+1)
    if (close <= start+1 || close-start > 512 || text.substring(start+1,close).contains('\n')) return null
    var level = 1
    var index = close+2
    while (index < text.length && index-close <= 8192) {
        when (text[index]) {
            '\n' -> return null
            '\\' -> index++
            '(' -> level++
            ')' -> if (--level == 0) {
                val raw = text.substring(close+2,index).trim().replace(Regex("""\s+"[^"]*"$"""),"")
                val target = raw.removeSurrounding("<",">").replace("\\(", "(").replace("\\)",")")
                if (target.isBlank()) return null
                val label = text.substring(start+1,close).trim().removeSurrounding("**").removeSurrounding("`")
                return MessageLink(label, target, index+1)
            }
        }
        index++
    }
    return null
}

internal fun standaloneLink(text: String): MessageLink? {
    val line=text.trim().removeSurrounding("**")
    return messageLinkAt(line,0)?.takeIf { it.end == line.length }
}

internal val fileMention = Regex(
    """(?i)(?<![\p{L}\p{N}._+%/@~-])(?:file:/+|sandbox:/|~/|/|\./)?[\p{L}\p{N}._+%/@~-]+\.(?:apk|aab|zip|pdf|docx?|xlsx?|pptx?|csv|txt|md|json|kt|kts|java|py|js|html|png|jpe?g|webp|mp4|mp3|log|xml|7z|rar|tar|gz|ods|odt|odp|rtf|epub|gif|svg|webm|wav|m4a|ts|tsx|jsx|css|yml|yaml|sh|sql)(?:#L\d+)?(?![\p{L}\p{N}_])"""
)


private val webMention = Regex("""(?i)https?://[^\s<>"`]+""")

internal fun webLinkAt(text: String, start: Int): String? {
    val match = webMention.matchAt(text,start) ?: return null
    var url = match.value.trimEnd('.',',',';',':','!',']','*')
    if (url.endsWith(")") && url.count { it == ')' } > url.count { it == '(' }) url = url.dropLast(1)
    return url
}

internal fun hasLink(text: String) = text.contains("](") || webMention.containsMatchIn(text) || fileMention.containsMatchIn(text)
