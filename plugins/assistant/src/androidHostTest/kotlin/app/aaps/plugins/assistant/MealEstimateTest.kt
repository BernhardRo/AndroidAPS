package app.aaps.plugins.assistant

import app.aaps.core.data.model.CarbsType
import app.aaps.core.interfaces.bolus.ExtendedCarbInput
import app.aaps.core.interfaces.utils.HardLimits
import org.json.JSONObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class MealEstimateTest {

    @Test
    fun searchDistinguishesAapsFollowUpFromMealEstimation() {
        val help = parseEstimate(
            """{"is_meal":false,"carbs_grams":null,"explanation":"SMB steht für Super Micro Bolus.","follow_up":"Welchen Algorithmus nutzt du?"}""",
            requireSearchClassification = true
        )
        assertFalse(help.isMeal)
        assertNull(help.grams)
        assertEquals("Welchen Algorithmus nutzt du?", help.followUp)
        val meal = parseEstimate(
            """{"is_meal":true,"carbs_grams":42,"explanation":"Schätzung für die gezeigte Pizza.","meal_note":"Pizza, dünner Boden"}""",
            requireSearchClassification = true
        )
        assertTrue(meal.isMeal)
        assertEquals(42, meal.grams)
        assertEquals("Pizza, dünner Boden", meal.mealNote)
    }

    @Test
    fun acceptsShortMealNameAndAttributes() {
        val estimate = parseEstimate(
            """{"carbs_grams":42,"explanation":"Estimated from one serving.","meal_note":"Gemüse-Pizza, dünner Boden, große Portion"}"""
        )
        assertEquals("Gemüse-Pizza, dünner Boden, große Portion", estimate.mealNote)
    }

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
    fun `a complete extended portion is retained with a zero minute start`() {
        val estimate = parseEstimate(
            """
            {
              "carbs_grams": 78, "explanation": "Meal estimate.", "meal_type": "PIZZA",
              "ecarbs_potentially_useful": true, "ecarbs_grams": 20, "ecarbs_delay_minutes": 0, "ecarbs_duration_hours": 3
            }
            """.trimIndent()
        )
        assertEquals(78, estimate.grams)
        assertEquals(CarbsType.PIZZA, estimate.suggestedType)
        assertEquals(ExtendedCarbInput(20, 0, 3), estimate.suggestedExtendedCarbs)
    }

    @Test
    fun `invalid or incomplete extended portions leave the total estimate usable`() {
        val response = JSONObject(
            """
            {
              "carbs_grams": 78, "explanation": "Meal estimate.",
              "ecarbs_potentially_useful": true, "ecarbs_grams": 20, "ecarbs_delay_minutes": 60, "ecarbs_duration_hours": 3
            }
            """.trimIndent()
        )
        val invalidFields = listOf(
            "ecarbs_grams" to 0,
            "ecarbs_grams" to 78,
            "ecarbs_grams" to "20",
            "ecarbs_delay_minutes" to -1,
            "ecarbs_delay_minutes" to ExtendedCarbInput.MAX_DELAY_MINUTES + 1,
            "ecarbs_duration_hours" to JSONObject.NULL,
            "ecarbs_duration_hours" to 1.5,
            "ecarbs_duration_hours" to HardLimits.MAX_CARBS_DURATION_HOURS.toInt() + 1,
            "ecarbs_potentially_useful" to false
        )
        for ((key, value) in invalidFields) {
            val estimate = parseEstimate(JSONObject(response.toString()).put(key, value).toString())
            assertEquals(78, estimate.grams, key)
            assertNull(estimate.suggestedExtendedCarbs, key)
        }
        assertNull(parseEstimate(response.put("carbs_grams", JSONObject.NULL).toString()).suggestedExtendedCarbs)
    }

    @Test
    fun `editing immediate carbs with a preset preserves the requested immediate grams`() {
        assertEquals(50, CarbsType.CAKE.mealGramsForNow(45))
        assertEquals(57, CarbsType.PIZZA.mealGramsForNow(45))
        for (preset in CarbsType.entries) {
            for (now in 0..preset.carbsNow(1000)) {
                assertEquals(now, preset.carbsNow(preset.mealGramsForNow(now)))
            }
        }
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
