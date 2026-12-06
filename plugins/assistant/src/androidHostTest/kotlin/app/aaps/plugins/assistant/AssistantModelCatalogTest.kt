package app.aaps.plugins.assistant

import org.json.JSONObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.LocalDate

class AssistantModelCatalogTest {

    private val today = LocalDate.of(2026, 12, 6)

    @Test
    fun `OpenAI excludes retired and specialized models and retains authorized model IDs`() {
        val page = parseAssistantModelPage(
            AssistantProvider.OPENAI,
            JSONObject(
                """
                {"data":[
                  {"id":"gpt-5.2"},
                  {"id":"ft:gpt-5.2:project:model"},
                  {"id":"gpt-image-2"},
                  {"id":"gpt-4o-realtime-preview"},
                  {"id":"text-embedding-3-small"},
                  {"id":"gpt-older","shutdown_date":"2026-12-01"},
                  {"id":"gpt-scheduled","shutdown_date":"2027-01-14"}
                ]}
                """.trimIndent()
            ),
            today
        )
        assertEquals(listOf("gpt-5.2", "ft:gpt-5.2:project:model", "gpt-scheduled"), page.models.map { it.id })
        assertEquals(null, page.nextCursor)
    }

    @Test
    fun `Anthropic catalog respects capability metadata and returns the pagination cursor`() {
        val page = parseAssistantModelPage(
            AssistantProvider.ANTHROPIC,
            JSONObject(
                """
                {"data":[
                  {"id":"claude-supported","display_name":"Claude Supported","capabilities":{
                    "image_input":{"supported":true},"structured_outputs":{"supported":true}
                  }},
                  {"id":"claude-older"},
                  {"id":"claude-text-only","capabilities":{"image_input":{"supported":false}}},
                  {"id":"claude-retired","lifecycle":"retired"}
                ],"has_more":true,"last_id":"claude-retired"}
                """.trimIndent()
            ),
            today
        )
        assertEquals(listOf(AssistantModel("claude-supported", "Claude Supported"), AssistantModel("claude-older")), page.models)
        assertEquals("claude-retired", page.nextCursor)
    }

    @Test
    fun `Gemini catalog keeps generateContent models and strips the resource prefix`() {
        val page = parseAssistantModelPage(
            AssistantProvider.GOOGLE,
            JSONObject(
                """
                {"models":[
                  {"name":"models/gemini-3.8-flash","displayName":"Gemini 3.8 Flash","supportedGenerationMethods":["generateContent"]},
                  {"name":"models/gemini-embedding","supportedGenerationMethods":["embedContent"]},
                  {"name":"tunedModels/other","supportedGenerationMethods":["generateContent"]}
                ],"nextPageToken":"next"}
                """.trimIndent()
            ),
            today
        )
        assertEquals(listOf(AssistantModel("gemini-3.8-flash", "Gemini 3.8 Flash")), page.models)
        assertEquals("next", page.nextCursor)
    }
}
