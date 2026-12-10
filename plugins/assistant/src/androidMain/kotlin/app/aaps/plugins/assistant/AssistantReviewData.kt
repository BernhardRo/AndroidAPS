package app.aaps.plugins.assistant

import app.aaps.core.data.model.EPS
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.DoubleKey
import app.aaps.core.keys.IntKey
import app.aaps.core.keys.interfaces.Preferences
import java.time.Instant
import java.time.ZoneId
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.days

internal class ReviewInputUnavailable(val reason: Reason) : Exception() {
    enum class Reason { NO_PROFILE, NO_GLUCOSE, TOO_LARGE }
}

internal suspend fun collectReviewData(
    db: PersistenceLayer,
    preferences: Preferences,
    activePlugin: ActivePlugin,
    now: Long,
    days: Int,
    question: String,
    aapsVersion: String,
    includeLoopDetails: Boolean = false
): String {
    val start = now - days.days.inWholeMilliseconds
    val currentProfile = db.getEffectiveProfileSwitchActiveAt(now)
        ?: throw ReviewInputUnavailable(ReviewInputUnavailable.Reason.NO_PROFILE)
    val glucose = db.getBgReadingsDataFromTimeToTime(start, now, ascending = true)
        .filter { it.isValid && it.value.isFinite() && it.value > 0 }
    if (glucose.isEmpty()) throw ReviewInputUnavailable(ReviewInputUnavailable.Reason.NO_GLUCOSE)

    val settings = JSONObject()
    val flags = listOf(
        BooleanKey.ApsUseAutosens, BooleanKey.ApsUseDynamicSensitivity, BooleanKey.ApsUseAutoIsfWeights,
        BooleanKey.ApsUseUam, BooleanKey.ApsUseSmb, BooleanKey.ApsUseSmbAlways, BooleanKey.ApsUseSmbWithCob,
        BooleanKey.ApsUseSmbWithLowTt, BooleanKey.ApsUseSmbWithHighTt, BooleanKey.ApsUseSmbAfterCarbs
    )
    flags.forEach { settings.put(it.name, preferences.get(it)) }
    listOf(DoubleKey.ApsMaxBasal, DoubleKey.ApsSmbMaxIob, DoubleKey.AutosensMin, DoubleKey.AutosensMax)
        .forEach { settings.put(it.name, preferences.get(it)) }
    listOf(IntKey.ApsMaxMinutesOfBasalToLimitSmb, IntKey.ApsUamMaxMinutesOfBasalToLimitSmb, IntKey.ApsDynIsfAdjustmentFactor)
        .forEach { settings.put(it.name, preferences.get(it)) }

    // Relative seconds keep the export compact and avoid repeating absolute timestamps.
    fun offset(timestamp: Long) = (timestamp - start) / 1000
    val history = db.getEffectiveProfileSwitchesFromTimeToTime(start, now, ascending = true)
    val carbs = db.getCarbsFromTimeNotExpanded(start, ascending = true)
        .filter { it.isValid && it.timestamp <= now && it.amount.isFinite() }
    val mealNotes = buildList {
        carbs.forEach { entry ->
            val note = entry.notes?.trim()
            if (entry.timestamp >= start && entry.amount > 0 && !note.isNullOrEmpty()) {
                add(MealReviewNote(entry.timestamp, "carbs", note))
            }
        }
        db.getBolusCalculatorResultsFromTime(start, ascending = true).forEach { entry ->
            val note = entry.note.trim()
            if (entry.isValid && entry.timestamp in start..now && entry.carbs.isFinite() && entry.carbs > 0 && note.isNotEmpty()) {
                add(MealReviewNote(entry.timestamp, "bolus_calculator", note))
            }
        }
    }.distinctBy { it.timestamp to it.text }.sortedBy { it.timestamp }
    val below = glucose.count { it.value < 70 }
    val above = glucose.count { it.value > 180 }
    val glucoseSummary = JSONObject()
        .put("sample_count", glucose.size)
        .put("first_sample_seconds", offset(glucose.first().timestamp))
        .put("last_sample_seconds", offset(glucose.last().timestamp))
        .put("largest_gap_seconds", glucose.zipWithNext { a, b -> (b.timestamp - a.timestamp) / 1000 }.maxOrNull() ?: JSONObject.NULL)
        .put("sample_count_below_70_mg_dl", below)
        .put("sample_count_above_180_mg_dl", above)
        .put("sample_count_70_through_180_mg_dl", glucose.size - below - above)
    val data = JSONObject()
        .put("aaps_version", aapsVersion)
        .put("start_utc", Instant.ofEpochMilli(start).toString())
        .put("end_utc", Instant.ofEpochMilli(now).toString())
        .put("device_time_zone", ZoneId.systemDefault().id)
        .put("focus_question", question)
        .put("current_aps_algorithm", activePlugin.activeAPS?.algorithm?.name ?: JSONObject.NULL)
        .put("current_aps_settings", settings)
        .put("running_mode_at_start", db.getRunningModeActiveAtOrNull(start)?.mode?.name ?: JSONObject.NULL)
        .put("running_mode_rows_seconds_mode_duration_seconds_auto_forced", db.getRunningModesFromTimeToTime(start, now, ascending = true)
            .filter { it.isValid }.rows { row(offset(it.timestamp), it.mode.name, it.duration / 1000, it.autoForced) })
        .put("glucose_summary", glucoseSummary)
        .put("current_effective_profile", currentProfile.forReview(offset(currentProfile.timestamp)))
        .put("effective_profile_at_window_start", db.getEffectiveProfileSwitchActiveAt(start)?.let { it.forReview(offset(it.timestamp)) } ?: JSONObject.NULL)
        .put("effective_profile_changes", history.filter { it.isValid }.rows { it.forReview(offset(it.timestamp)) })
        .put("bolus_rows_seconds_units_type_is_basal", db.getBolusesFromTimeToTime(start, now, ascending = true)
            .filter { it.isValid && it.amount.isFinite() }.rows { row(offset(it.timestamp), it.amount, it.type.name, it.isBasalInsulin) })
        .put("carb_rows_seconds_grams_duration_seconds", carbs.rows { row(offset(it.timestamp), it.amount, it.duration / 1000) })
        .put("meal_note_rows_seconds_source_text", mealNotes.rows { row(offset(it.timestamp), it.source, it.text) })
        .put("temp_basal_rows_seconds_rate_is_absolute_duration_seconds_type", db.getTemporaryBasalsStartingFromTimeToTime(start, now, ascending = true)
            .filter { it.isValid && it.rate.isFinite() }.rows { row(offset(it.timestamp), it.rate, it.isAbsolute, it.duration / 1000, it.type.name) })
        .put("extended_bolus_rows_seconds_units_duration_seconds_emulates_basal", db.getExtendedBolusesStartingFromTimeToTime(start, now, ascending = true)
            .filter { it.isValid && it.amount.isFinite() }.rows { row(offset(it.timestamp), it.amount, it.duration / 1000, it.isEmulatingTempBasal) })
        .put("temp_target_rows_seconds_low_mg_dl_high_mg_dl_duration_seconds_reason", db.getTemporaryTargetDataFromTime(start, ascending = true)
            .filter { it.isValid && it.timestamp <= now }.rows { row(offset(it.timestamp), it.lowTarget, it.highTarget, it.duration / 1000, it.reason.name) })
    if (days <= 3) {
        data.put("glucose_rows_seconds_mg_dl", glucose.rows { row(offset(it.timestamp), it.value) })
    } else {
        val buckets = glucose.groupBy { offset(it.timestamp) / 1800 }
        data.put("glucose_30min_rows_start_seconds_count_min_min_offset_max_max_offset_mean_mg_dl",
            buckets.entries.rows { (bucket, samples) ->
                val low = samples.minBy { it.value }
                val high = samples.maxBy { it.value }
                val bucketStart = bucket * 1800
                row(bucketStart, samples.size, low.value, offset(low.timestamp) - bucketStart, high.value, offset(high.timestamp) - bucketStart,
                    samples.map { it.value }.average().roundToInt())
            })
    }
    if (includeLoopDetails) data.put("loop_and_therapy_events", collectLoopReviewData(db, start, now))
    return data.toString().also {
        if (it.length > 200_000) throw ReviewInputUnavailable(ReviewInputUnavailable.Reason.TOO_LARGE)
    }
}

internal fun buildReviewChatInput(
    dataSnapshot: String?,
    report: String?,
    history: List<AssistantReviewTurn>,
    message: String
): String = JSONObject()
    .put("data_snapshot", dataSnapshot?.let(::JSONObject) ?: JSONObject.NULL)
    .put("current_report", report ?: JSONObject.NULL)
    .put("recent_conversation", history.takeLast(6).rows {
        JSONObject().put("user", it.user.take(1000)).put("assistant", it.assistant.take(2500))
    })
    .put("latest_user_message", message)
    .toString()

private data class MealReviewNote(val timestamp: Long, val source: String, val text: String)

private fun EPS.forReview(startOffset: Long): JSONObject = JSONObject()
    .put("profile_name", originalProfileName.takeIf { it.isNotBlank() } ?: JSONObject.NULL)
    .put("effective_since_seconds_from_window_start", startOffset)
    .put("profile_glucose_unit", glucoseUnit.name)
    .put("original_percentage", originalPercentage)
    .put("original_timeshift_minutes", originalTimeshift / 60_000)
    .put("original_duration_minutes", originalDuration / 60_000)
    .put("basal_rows_duration_minutes_units_per_hour", basalBlocks.rows { row(it.duration / 60_000, it.amount) })
    .put("isf_rows_duration_minutes_value_per_unit", isfBlocks.rows { row(it.duration / 60_000, it.amount) })
    .put("ic_rows_duration_minutes_grams_per_unit", icBlocks.rows { row(it.duration / 60_000, it.amount) })
    .put("target_rows_duration_minutes_low_high", targetBlocks.rows { row(it.duration / 60_000, it.lowTarget, it.highTarget) })
    .put("insulin_action_minutes", iCfg.insulinEndTime / 60_000)
    .put("insulin_peak_minutes", iCfg.insulinPeakTime / 60_000)
    .put("insulin_concentration_relative_to_u100", iCfg.concentration)

private fun row(vararg values: Any) = JSONArray(values.toList())

private inline fun <T> Iterable<T>.rows(transform: (T) -> Any): JSONArray = JSONArray().also { array ->
    forEach { array.put(transform(it)) }
}
