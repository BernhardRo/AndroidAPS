package app.aaps.plugins.assistant

import org.json.JSONObject

internal enum class AssistantReasoning(val wireName: String) {
    LOW("low"),
    MEDIUM("medium"),
    HIGH("high")
}

private val openAiReasoning = Regex("""(?:gpt-[56](?:\.\d+)?(?:-[\w.-]+)?|o[134](?:-[\w.-]+)?)""")
private val claudeAdaptive = Regex("""claude-(?:opus-(?:4-[678]|5(?:-5)?)|sonnet-(?:4-6|5(?:-5)?)|haiku-5-5|(?:fable|mythos)-5(?:-[12])?)(?:-\d{8})?""")
private val geminiThinkingLevels = Regex("""gemini-(?:3(?:\.\d+)?-(?:pro|flash(?:-lite)?)|4-(?:carbon|argon|neon|hydrogen))(?:-[\w.-]+)?""")
private val geminiThinkingBudget = Regex("""gemini-2\.5-(?:pro|flash(?:-lite)?)(?:-[\w.-]+)?""")

internal fun AssistantReasoning.supportedBy(provider: AssistantProvider, model: String): Boolean = when (provider) {
    AssistantProvider.OPENAI ->
        openAiReasoning.matches(model) && listOf("chat-latest", "-pro", "-audio", "-realtime", "-image", "o1-mini", "o1-preview")
            .none { model.contains(it) }
    AssistantProvider.ANTHROPIC -> claudeAdaptive.matches(model)
    AssistantProvider.GOOGLE ->
        listOf("-image", "-live", "-tts", "native-audio").none { model.contains(it) } &&
            (geminiThinkingBudget.matches(model) || geminiThinkingLevels.matches(model) &&
                !(model.startsWith("gemini-3-pro") && this == AssistantReasoning.MEDIUM))
}

internal fun JSONObject.applyAssistantReasoning(provider: AssistantProvider, model: String, effort: AssistantReasoning) {
    if (!effort.supportedBy(provider, model)) return
    when (provider) {
        AssistantProvider.OPENAI -> put("reasoning", JSONObject().put("effort", effort.wireName))
        AssistantProvider.ANTHROPIC -> {
            put("thinking", JSONObject().put("type", "adaptive"))
            getJSONObject("output_config").put("effort", effort.wireName)
        }
        AssistantProvider.GOOGLE -> {
            val thinking = if (geminiThinkingBudget.matches(model)) {
                JSONObject().put("thinkingBudget", when (effort) {
                    AssistantReasoning.LOW -> 1024
                    AssistantReasoning.MEDIUM -> 4096
                    AssistantReasoning.HIGH -> 8192
                })
            } else JSONObject().put("thinkingLevel", effort.wireName.uppercase())
            getJSONObject("generationConfig").put("thinkingConfig", thinking)
        }
    }
}
