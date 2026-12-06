package app.aaps.plugins.assistant

import app.aaps.core.data.model.CarbsType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class MealEstimateTest {

    @Test
    fun `whole grams and explanation are accepted`() {
        val estimate = parseEstimate("""{"carbs_grams":42,"explanation":"Estimated from one serving."}""")
        assertEquals(42, estimate.grams)
        assertEquals("Estimated from one serving.", estimate.reasoning)
    }

    @Test
    fun `insufficient data stays null and is distinct from zero`() {
        assertNull(parseEstimate("""{"carbs_grams":null,"explanation":"Please add a portion size."}""").grams)
        assertEquals(0, parseEstimate("""{"carbs_grams":0,"explanation":"Plain water."}""").grams)
    }

    @Test
    fun `response can include a meal type and a follow-up question`() {
        val estimate = parseEstimate("""{"carbs_grams":42,"explanation":"Based on pizza dough.","meal_type":"PIZZA","follow_up":"How large was the slice?"}""")
        assertEquals(CarbsType.PIZZA, estimate.suggestedType)
        assertEquals("How large was the slice?", estimate.followUp)
        assertNull(parseEstimate("""{"carbs_grams":42,"explanation":"Unknown.","meal_type":"CUSTOM","follow_up":null}""").suggestedType)
    }

    @Test
    fun `structured nutrition fields are read without changing the meal type`() {
        val estimate = parseEstimate(
            """
            {
              "carbs_grams": 42, "carbs_min_grams": 35, "carbs_max_grams": 50,
              "glycemic_index": "MEDIUM", "absorption": "DELAYED",
              "ecarbs_potentially_useful": true, "meal_type": null, "explanation": "Based on the portion and filling."
            }
            """.trimIndent()
        )
        assertEquals(35..50, estimate.range)
        assertEquals(GlycemicIndex.MEDIUM, estimate.glycemicIndex)
        assertEquals(CarbAbsorption.DELAYED, estimate.absorption)
        assertEquals(true, estimate.eCarbsPotentiallyUseful)
        assertNull(estimate.suggestedType)
    }

    @Test
    fun `unknown nutrition fields and inconsistent ranges stay unknown`() {
        val estimate = parseEstimate(
            """
            {
              "carbs_grams": 42, "carbs_min_grams": 45, "carbs_max_grams": 50,
              "glycemic_index": "UNKNOWN", "absorption": null,
              "ecarbs_potentially_useful": "false", "explanation": "An approximate portion."
            }
            """.trimIndent()
        )
        assertEquals(42, estimate.grams)
        assertNull(estimate.range)
        assertNull(estimate.glycemicIndex)
        assertNull(estimate.absorption)
        assertNull(estimate.eCarbsPotentiallyUseful)
        val withoutEstimate = parseEstimate(
            """{"carbs_grams":null,"carbs_min_grams":30,"carbs_max_grams":50,"explanation":"Unclear."}"""
        )
        assertNull(withoutEstimate.range)
    }

    @Test
    fun `invalid model quantities fail closed`() {
        for (invalid in listOf("-1", "3.5", "\"42\"", "true", "1001", "{}")) {
            assertThrows(IllegalStateException::class.java) {
                parseEstimate("""{"carbs_grams":$invalid,"explanation":"Estimate."}""")
            }
        }
    }
}
