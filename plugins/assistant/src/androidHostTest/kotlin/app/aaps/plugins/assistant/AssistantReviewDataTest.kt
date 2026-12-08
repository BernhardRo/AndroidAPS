package app.aaps.plugins.assistant

import app.aaps.core.data.model.CA
import app.aaps.core.data.model.EPS
import app.aaps.core.data.model.GV
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.model.ICfg
import app.aaps.core.data.model.SourceSensor
import app.aaps.core.data.model.TrendArrow
import app.aaps.core.data.model.data.Block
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
    fun `export preserves units, filters invalid records and leaves out identifying text`() = runBlocking {
        whenever(db.getEffectiveProfileSwitchActiveAt(now)).thenReturn(
            EPS(
                timestamp = start, basalBlocks = listOf(Block(1.days.inWholeMilliseconds, 0.8)),
                icBlocks = emptyList(), isfBlocks = emptyList(), targetBlocks = emptyList(),
                glucoseUnit = GlucoseUnit.MGDL, originalProfileName = "private name",
                originalCustomizedName = "private profile", originalTimeshift = 0, originalPercentage = 100,
                originalDuration = 0, originalEnd = 0, iCfg = ICfg("private label", 21_600_000L, 3_600_000L)
            )
        )
        whenever(db.getBgReadingsDataFromTimeToTime(start, now, true)).thenReturn(
            listOf(glucose(0, 60.0), glucose(300, 240.0).copy(isValid = false), glucose(900, 120.0))
        )
        whenever(db.getCarbsFromTimeNotExpanded(start, true)).thenReturn(
            listOf(CA(timestamp = start + 600_000, duration = 3_600_000, amount = 30.0, notes = "private note"))
        )

        whenever(db.getEffectiveProfileSwitchesFromTimeToTime(start, now, true)).thenReturn(emptyList())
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
        assertEquals(0.8, data.getJSONObject("current_effective_profile").getJSONArray("basal_rows_duration_minutes_units_per_hour")
            .getJSONArray(0).getDouble(1))
        val carbs = data.getJSONArray("carb_rows_seconds_grams_duration_seconds").getJSONArray(0)
        assertEquals(600, carbs.getInt(0))
        assertEquals(3600, carbs.getInt(2))
        assertFalse(payload.contains("private"))
    }

    @Test
    fun `a missing effective profile stops the export`() {
        val error = assertThrows(ReviewInputUnavailable::class.java) {
            runBlocking { collectReviewData(db, preferences, activePlugin, now, days = 7, question = "", aapsVersion = "4.1.0-dev-a") }
        }
        assertEquals(ReviewInputUnavailable.Reason.NO_PROFILE, error.reason)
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
