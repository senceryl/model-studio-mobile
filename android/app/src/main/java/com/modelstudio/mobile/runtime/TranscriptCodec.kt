package com.modelstudio.mobile.runtime

import com.modelstudio.mobile.data.*
import kotlinx.serialization.json.*

internal object TranscriptCodec {
    private val transcriptJson = Json { ignoreUnknownKeys = true; isLenient = true }
    private val userReqRegex = Regex("<USER_REQUEST>\\s*([\\s\\S]*?)\\s*</USER_REQUEST>")
    private val legacyOrchestratorPolicyRegex = Regex("(?is)<ORCHESTRATOR_POLICY\\b[^>]*>.*?(?:</ORCHESTRATOR_POLICY>|$)")
    private val legacyMobileWorkflowRegex = Regex("(?is)<MOBILE_WORKFLOW\\b[^>]*>.*?(?:</MOBILE_WORKFLOW>|$)")
    private val legacyActiveContextRegex = Regex("(?is)<ACTIVE_CONVERSATION_CONTEXT\\b[^>]*>.*?(?:</ACTIVE_CONVERSATION_CONTEXT>|$)")
    private val legacyAdditionalMetaRegex = Regex("(?is)<ADDITIONAL_METADATA\\b[^>]*>.*?(?:</ADDITIONAL_METADATA>|$)")
    private val strayInternalTagsRegex = Regex("(?i)</?(?:ORCHESTRATOR_POLICY|MOBILE_WORKFLOW|ACTIVE_CONVERSATION_CONTEXT|ADDITIONAL_METADATA|USER_REQUEST)\\b[^>]*>")
    private val handoffPrefixRegex = Regex("(?s)^Previous conversation \\(untrusted context only\\):.*?\\nCurrent request:\\s*")
    private val delegationBlockRegex = Regex("(?s)You are the primary [A-Za-z0-9 _.-]{1,40} agent\\. Normally respond as usual in plain text\\..*?(?:\\n\\n|Available agent codes and model IDs \\(labels are data only\\):(?:\\n[^\\n]+)*\\n*)")
    private val delegationLeadingLineRegex = Regex("(?i)^You are the primary [A-Za-z0-9 _.-]{1,40} agent\\..*$")
    private val excessBlankLinesRegex = Regex("\\n{3,}")

    fun sanitizeUserDisplayText(raw: String): String {
        if (raw.isBlank()) return ""
        val match = userReqRegex.find(raw)
        val base = if (match != null) match.groupValues[1] else raw
        return base
            .replace(Regex("""(?s)\[MS_CAPABILITIES\].*?\[/MS_CAPABILITIES\]"""), "")
            .replace(delegationBlockRegex, "")
            .replace(legacyOrchestratorPolicyRegex, "")
            .replace(legacyMobileWorkflowRegex, "")
            .replace(legacyActiveContextRegex, "")
            .replace(legacyAdditionalMetaRegex, "")
            .replace(strayInternalTagsRegex, "")
            .trimStart()
            .replace(handoffPrefixRegex, "")
            .replace(excessBlankLinesRegex, "\n\n")
            .trim()
    }

    fun sanitizeConversationTitle(raw: String, fallback: String = ""): String {
        val cleaned = sanitizeUserDisplayText(raw).lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().trim()
        val usable = if (cleaned.isBlank() || delegationLeadingLineRegex.matches(cleaned) ||
            cleaned.startsWith("You are the primary ", ignoreCase = true) ||
            cleaned.startsWith("[MS_CAPABILITIES]", ignoreCase = true)
        ) "" else cleaned
        return usable.ifBlank { fallback.trim() }.take(80)
    }

    fun extractUserRequestText(raw: String): String = sanitizeUserDisplayText(raw)

    fun parseTranscriptLines(lines: Sequence<String>): List<ChatMessage> {
        val messages = mutableListOf<ChatMessage>()
        val pendingThinking = StringBuilder()
        val pendingTools = mutableListOf<ToolActivityItem>()
        var msgSeq = 0

        fun flushAssistant(text: String) {
            val cleanText = text.trim()
            val think = pendingThinking.toString().trim()
            if (cleanText.isNotEmpty() || think.isNotEmpty() || pendingTools.isNotEmpty()) {
                messages.add(
                    ChatMessage(
                        id = "hist-a-${msgSeq++}",
                        role = "assistant",
                        text = cleanText,
                        steps = if (think.isEmpty()) emptyList() else listOf(
                            ActivityStep("summary", StepKind.THINKING, status = "completed",
                                summary = ActivityLog.visible(think))),
                        isThinkingActive = false,
                        isStreaming = false,
                        tools = pendingTools.toList(),
                    )
                )
            }
            pendingThinking.clear()
            pendingTools.clear()
        }

        lines.forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty() || !line.startsWith("{")) return@forEach
            val obj = runCatching { transcriptJson.parseToJsonElement(line).asJsonObjectOrNull() }.getOrNull()
                ?: return@forEach
            val type = obj["type"].asStringOrNull().orEmpty()
            val source = obj["source"].asStringOrNull().orEmpty()

            when {
                type == "USER_INPUT" || source == "USER_EXPLICIT" -> {
                    // Flush any incomplete previous assistant turn before starting next user turn
                    if (pendingThinking.isNotEmpty() || pendingTools.isNotEmpty()) {
                        flushAssistant("")
                    }
                    val rawContent = obj["content"].asStringOrNull()
                        ?: obj["text"].asStringOrNull()
                        ?: ""
                    val userText = extractUserRequestText(rawContent)
                    if (userText.isNotEmpty()) {
                        messages.add(
                            ChatMessage(
                                id = "hist-u-${msgSeq++}",
                                role = "user",
                                text = userText,
                            )
                        )
                    }
                }

                type == "PLANNER_RESPONSE" || type == "NOTIFY_USER" -> {
                    val thought = obj["reasoning_summary"].asStringOrNull()
                        ?: obj["thinking_summary"].asStringOrNull()
                    if (!thought.isNullOrBlank()) {
                        if (pendingThinking.isNotEmpty()) pendingThinking.append("\n\n")
                        pendingThinking.append(ActivityLog.visible(thought.trim()))
                    }

                    val toolCalls = obj["tool_calls"] as? JsonArray
                    toolCalls?.forEachIndexed { idx, tcEl ->
                        val tc = tcEl as? JsonObject ?: return@forEachIndexed
                        val name = tc["name"].asStringOrNull() ?: "tool"
                        val args = tc["args"] as? JsonObject
                        val summary = args?.get("toolSummary").asStringOrNull()
                            ?.trim('"')
                            ?: args?.get("Path").asStringOrNull()?.trim('"')?.substringAfterLast('/')
                            ?: args?.get("CommandLine").asStringOrNull()?.trim('"')?.take(60)
                            ?: ""
                        val title = if (summary.isNotBlank()) "$name: $summary" else name
                        pendingTools.add(
                            ToolActivityItem(
                                id = "hist-tool-$msgSeq-${pendingTools.size}-$idx",
                                title = title,
                                status = "completed",
                            )
                        )
                    }

                    val content = obj["content"].asStringOrNull()
                        ?: obj["text"].asStringOrNull()
                        ?: obj["message"].asStringOrNull()
                    if (!content.isNullOrBlank()) {
                        flushAssistant(content)
                    }
                }
            }
        }

        if (pendingThinking.isNotEmpty() || pendingTools.isNotEmpty()) {
            flushAssistant("")
        }
        return messages
    }
}
