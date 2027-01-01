package com.modelstudio.mobile.studio

import com.modelstudio.mobile.data.ChatMessage
import com.modelstudio.mobile.data.ConversationItem
import com.modelstudio.mobile.uiText

internal val Room.sessionKey get() = "team-$id"
internal val Room.chatTitle get() = title.takeUnless { it.isBlank() || it == "Yeni sohbet" }
    ?: messages.firstOrNull { it.author == "Sen" }?.text?.take(60) ?: uiText("Yeni Sohbet")

internal fun Room.conversation(path: String) = ConversationItem(id = sessionKey,
    workspacePath = path, title = uiText("Ekip · {0}", chatTitle))

private val usagePattern = Regex(""" · (\d+) token""")
internal fun Room.transcript(): List<ChatMessage> = messages.mapIndexed { index, entry ->
    val agent = Agent.entries.firstOrNull { entry.author.substringBefore(" · ") == it.title }
    val role = when {
        entry.author == "Sen" -> "user"
        agent != null -> "assistant"
        else -> "system"
    }
    val tokens = usagePattern.find(entry.author)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
    ChatMessage(id = "$sessionKey-$index", role = role, totalTokens = tokens,
        providerLabel = agent?.let { uiText("Ortak Ekip · {0}", it.title) + entry.route }.orEmpty(),
        text = if (role == "system") entry.author + " · " + entry.text else entry.text)
}

private const val names = "(codex|claude|opencode|antigravity|agy)"
private const val suffix = "['’]?(?:ye|ya|e|a|i|ı|u|ü|yi|yı|yu|yü)?"
private val leaderCommands = listOf(
    Regex("""(?i)(?:ana ajan[ıi]?|lider[i]?)\s+$names$suffix\s+(?:geçsin|geçir|geç|olsun|yap|ayarla|değiştir)"""),
    Regex("""(?i)$names$suffix\s+(?:ile devam et|ana ajan (?:yap|olsun)|lider (?:yap|olsun))""")
)
private fun String.agent() = Agent.entries.firstOrNull { this.equals(it.name,true) || this.equals(it.title,true) }
internal fun leaderCommand(text: String): Agent? = leaderCommands.firstNotNullOfOrNull {
    it.matchEntire(text.trim().trimEnd('.', '!'))?.groupValues?.get(1)?.agent()
}
private val ownHelper = Regex("""(?i)^(?:(?:kendi modelin(?:den|le|i)?|aynı model(?:den|le|i)?)\s+alt ajan(?: olarak)?|alt ajan(?: olarak)?\s+(?:kendi modelin(?:den|le|i)?|aynı model(?:den|le|i)?))\s+(?:çalıştır|çalışsın|başlat|kullan|dene)(?=$|[\s,.!:])""")
internal fun wantsOwnHelper(text: String) = ownHelper.containsMatchIn(text.trimStart())
private val namedHelper = Regex("""(?i)^(?:(?:selam|merhaba|hey)[,!. ]+)?alt ajan(?: olarak)?\s+$names$suffix\s+(?:çalıştır|çalışsın|başlat|kullan|dene)(?=$|[\s,.!:])""")
private val helperCommand = Regex("""(?i)^$names$suffix\s+alt ajan(?:ı)?(?: olarak)?\s+(?:çalıştır|başlat|kullan|dene)(?=$|[\s,.!:])""")
internal fun explicitHelper(text: String) = (helperCommand.find(text.trimStart()) ?: namedHelper.find(text.trimStart()))?.groupValues?.get(1)?.agent()

internal fun trialTask(text: String, previous: String? = null): String {
    val rest = Regex("""(?i)\s+dene(?=$|[\s.,!:])""").find(text)?.let { text.substring(it.range.last+1) }.orEmpty().trim(' ', '.', ',', ':', '!', '\n')
    return rest.removePrefix("tekrar").trim().ifEmpty {
        if (Regex("""(?i)\b(tekrar|yeniden)\b""").containsMatchIn(text) &&
            !previous.isNullOrBlank() && !previous.trimStart().startsWith("/")) return previous
        "Kısa bir hazır olma kontrolü yap. Yalnızca çalıştığını bildir. Başka bir ajan başlatma."
    }
}
