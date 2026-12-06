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
    fun `invalid model quantities fail closed`() {
        for (invalid in listOf("-1", "3.5", "\"42\"", "true", "1001", "{}")) {
            assertThrows(IllegalStateException::class.java) {
                parseEstimate("""{"carbs_grams":$invalid,"explanation":"Estimate."}""")
            }
        }
    }
}
