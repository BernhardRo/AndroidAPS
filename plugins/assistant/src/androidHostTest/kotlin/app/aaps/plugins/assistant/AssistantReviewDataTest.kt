package app.aaps.plugins.assistant

import app.aaps.core.data.model.BCR
import app.aaps.core.data.model.CA
import app.aaps.core.data.model.EPS
import app.aaps.core.data.model.GV
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.model.ICfg
import app.aaps.core.data.model.SourceSensor
import app.aaps.core.data.model.TrendArrow
import app.aaps.core.data.model.data.Block
import app.aaps.core.interfaces.aps.APSResult
import app.aaps.core.interfaces.aps.Predictions
import app.aaps.core.interfaces.aps.RT
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.keys.interfaces.Preferences
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import kotlin.time.Duration.Companion.days

class AssistantReviewDataTest {

    private val now = 1_800_000_000_000L
    private val start = now - 7.days.inWholeMilliseconds
    private val db: PersistenceLayer = mock()
    private val preferences: Preferences = mock()
    private val activePlugin: ActivePlugin = mock()

    @Test
    fun `export includes meal notes in range while omitting unrelated and invalid records`() = runBlocking {
        val currentProfile = EPS(
            timestamp = start + 900_000, basalBlocks = listOf(Block(1.days.inWholeMilliseconds, 0.8)),
            icBlocks = emptyList(), isfBlocks = emptyList(), targetBlocks = emptyList(),
            glucoseUnit = GlucoseUnit.MGDL, originalProfileName = "Alltag",
            originalCustomizedName = "private display label", originalTimeshift = 0, originalPercentage = 100,
            originalDuration = 0, originalEnd = 0, iCfg = ICfg("private insulin label", 21_600_000L, 3_600_000L)
        )
        whenever(db.getEffectiveProfileSwitchActiveAt(now)).thenReturn(currentProfile)
        whenever(db.getEffectiveProfileSwitchActiveAt(start)).thenReturn(
            currentProfile.copy(timestamp = start - 60_000, originalProfileName = "Wochenende")
        )
        whenever(db.getBgReadingsDataFromTimeToTime(start, now, true)).thenReturn(
            listOf(glucose(0, 60.0), glucose(300, 240.0).copy(isValid = false), glucose(900, 120.0))
        )
        whenever(db.getCarbsFromTimeNotExpanded(start, true)).thenReturn(
            listOf(
                CA(timestamp = start + 600_000, duration = 3_600_000, amount = 30.0, notes = "  Gemüse-Pizza, dünner Boden  "),
                CA(timestamp = start - 60_000, duration = 3_600_000, amount = 20.0, notes = "private earlier note"),
                CA(timestamp = start + 120_000, duration = 0, amount = 15.0, notes = "private invalid note", isValid = false),
                CA(timestamp = now + 60_000, duration = 0, amount = 10.0, notes = "private later note")
            )
        )

        whenever(db.getEffectiveProfileSwitchesFromTimeToTime(start, now, true)).thenReturn(
            listOf(currentProfile.copy(timestamp = start + 300_000, originalProfileName = "Sport"), currentProfile)
        )
        val wizardMeal: BCR = mock()
        whenever(wizardMeal.isValid).thenReturn(true)
        whenever(wizardMeal.timestamp).thenReturn(start + 300_000)
        whenever(wizardMeal.carbs).thenReturn(30.0)
        whenever(wizardMeal.note).thenReturn("Mittagessen, Gemüse-Pizza")
        val wizardCorrection: BCR = mock()
        whenever(wizardCorrection.isValid).thenReturn(true)
        whenever(wizardCorrection.timestamp).thenReturn(start + 120_000)
        whenever(wizardCorrection.note).thenReturn("private correction note")
        whenever(db.getBolusCalculatorResultsFromTime(start, true)).thenReturn(listOf(wizardMeal, wizardCorrection))
        whenever(db.getRunningModesFromTimeToTime(start, now, true)).thenReturn(emptyList())
        whenever(db.getBolusesFromTimeToTime(start, now, true)).thenReturn(emptyList())
        whenever(db.getTemporaryBasalsStartingFromTimeToTime(start, now, true)).thenReturn(emptyList())
        whenever(db.getExtendedBolusesStartingFromTimeToTime(start, now, true)).thenReturn(emptyList())
        whenever(db.getTemporaryTargetDataFromTime(start, true)).thenReturn(emptyList())

        val payload = collectReviewData(db, preferences, activePlugin, now, days = 7, question = "Mornings?", aapsVersion = "4.1.0-dev-a")
        val data = JSONObject(payload)
        assertEquals("4.1.0-dev-a", data.getString("aaps_version"))
        val summary = data.getJSONObject("glucose_summary")
        assertEquals(2, summary.getInt("sample_count"))
        assertEquals(1, summary.getInt("sample_count_below_70_mg_dl"))
        assertEquals(0, summary.getInt("sample_count_above_180_mg_dl"))
        assertEquals(900, summary.getInt("largest_gap_seconds"))
        val buckets = data.getJSONArray("glucose_30min_rows_start_seconds_count_min_min_offset_max_max_offset_mean_mg_dl")
        assertEquals(1, buckets.length())
        val firstBucket = buckets.getJSONArray(0)
        assertEquals(2, firstBucket.getInt(1))
        assertEquals(60, firstBucket.getInt(2))
        assertEquals(900, firstBucket.getInt(5))
        assertFalse(data.has("glucose_rows_seconds_mg_dl"))
        assertFalse(data.has("loop_and_therapy_events"))
        val exportedProfile = data.getJSONObject("current_effective_profile")
        assertEquals("Alltag", exportedProfile.getString("profile_name"))
        assertEquals("Wochenende", data.getJSONObject("effective_profile_at_window_start").getString("profile_name"))
        assertEquals("Sport", data.getJSONArray("effective_profile_changes").getJSONObject(0).getString("profile_name"))
        assertEquals(0.8, exportedProfile.getJSONArray("basal_rows_duration_minutes_units_per_hour").getJSONArray(0).getDouble(1))
        val carbs = data.getJSONArray("carb_rows_seconds_grams_duration_seconds").getJSONArray(0)
        assertEquals(600, carbs.getInt(0))
        assertEquals(3600, carbs.getInt(2))
        val notes = data.getJSONArray("meal_note_rows_seconds_source_text")
        assertEquals(2, notes.length())
        assertEquals(300, notes.getJSONArray(0).getInt(0))
        assertEquals("bolus_calculator", notes.getJSONArray(0).getString(1))
        assertEquals("Mittagessen, Gemüse-Pizza", notes.getJSONArray(0).getString(2))
        assertEquals(600, notes.getJSONArray(1).getInt(0))
        assertEquals("carbs", notes.getJSONArray(1).getString(1))
        assertEquals("Gemüse-Pizza, dünner Boden", notes.getJSONArray(1).getString(2))
        assertFalse(payload.contains("private"))
    }

    @Test
    fun `a missing effective profile stops the export`() {
        val error = assertThrows(ReviewInputUnavailable::class.java) {
            runBlocking { collectReviewData(db, preferences, activePlugin, now, days = 7, question = "", aapsVersion = "4.1.0-dev-a") }
        }
        assertEquals(ReviewInputUnavailable.Reason.NO_PROFILE, error.reason)
    }

    @Test
    fun loopExportContainsProposalAndForecastButNoRawDiagnostics() {
        val result: APSResult = mock()
        whenever(result.rawData()).thenReturn(RT(
            runningDynamicIsf = false,
            bg = 105.0, eventualBG = 66.0, units = 0.3,
            consoleLog = mutableListOf("private diagnostics"), reason = StringBuilder("private reason")
        ))
        whenever(result.algorithm).thenReturn(APSResult.Algorithm.SMB)
        whenever(result.predictions()).thenReturn(Predictions(IOB = listOf(105, 66, 75)))

        val row = loopReviewRow(result, 980)
        assertEquals(980, row.getInt(0))
        assertEquals(0.3, row.getDouble(7))
        val forecast = row.getJSONObject(13).getJSONArray("IOB")
        assertEquals(66, forecast.getInt(0))
        assertEquals(5, forecast.getInt(1))
        assertEquals(75, forecast.getInt(3))
        assertFalse(row.toString().contains("private"))
    }

    private fun glucose(seconds: Int, mgDl: Double) = GV(
        timestamp = start + seconds * 1000L,
        raw = null,
        value = mgDl,
        trendArrow = TrendArrow.NONE,
        noise = null,
        sourceSensor = SourceSensor.DEXCOM_G7
    )
}
