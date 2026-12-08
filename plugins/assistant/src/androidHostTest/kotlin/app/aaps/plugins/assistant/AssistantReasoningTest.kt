package app.aaps.plugins.assistant

import org.json.JSONObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test

class AssistantReasoningTest {

    @Test
    fun openAiUsesEffortOnlyOnReasoningModels() {
        val request = JSONObject()
        request.applyAssistantReasoning(AssistantProvider.OPENAI, "gpt-5.4", AssistantReasoning.MEDIUM)
        assertEquals("medium", request.getJSONObject("reasoning").getString("effort"))
        val unsupported = JSONObject()
        unsupported.applyAssistantReasoning(AssistantProvider.OPENAI, "gpt-4o", AssistantReasoning.HIGH)
        assertFalse(unsupported.has("reasoning"))
    }

    @Test
    fun anthropicPreservesStructuredOutputWhenAddingEffort() {
        val request = JSONObject("""{"output_config":{"format":{"type":"json_schema"}}}""")
        request.applyAssistantReasoning(AssistantProvider.ANTHROPIC, "claude-sonnet-4-6", AssistantReasoning.HIGH)
        assertEquals("adaptive", request.getJSONObject("thinking").getString("type"))
        val output = request.getJSONObject("output_config")
        assertEquals("high", output.getString("effort"))
        assertEquals("json_schema", output.getJSONObject("format").getString("type"))
    }

    @Test
    fun geminiChoosesLevelOrBudgetAndPreservesModelDefaultForUnsupportedLevels() {
        val request = JSONObject("""{"generationConfig":{"responseMimeType":"application/json"}}""")
        val config = request.getJSONObject("generationConfig")
        request.applyAssistantReasoning(AssistantProvider.GOOGLE, "gemini-3-pro-preview", AssistantReasoning.MEDIUM)
        assertFalse(config.has("thinkingConfig"))
        request.applyAssistantReasoning(AssistantProvider.GOOGLE, "gemini-3.1-pro-preview", AssistantReasoning.MEDIUM)
        assertEquals("MEDIUM", config.getJSONObject("thinkingConfig").getString("thinkingLevel"))
        request.applyAssistantReasoning(AssistantProvider.GOOGLE, "gemini-2.5-flash", AssistantReasoning.LOW)
        assertEquals(1024, config.getJSONObject("thinkingConfig").getInt("thinkingBudget"))
        assertEquals("application/json", config.getString("responseMimeType"))
    }
}
