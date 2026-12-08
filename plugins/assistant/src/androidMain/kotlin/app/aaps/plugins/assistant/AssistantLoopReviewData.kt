package app.aaps.plugins.assistant

import app.aaps.core.data.model.TE
import app.aaps.core.interfaces.aps.APSResult
import app.aaps.core.interfaces.aps.RT
import app.aaps.core.interfaces.db.PersistenceLayer
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.hours

internal suspend fun collectLoopReviewData(db: PersistenceLayer, start: Long, end: Long): JSONObject {
    // Decode one day's stored results at a time. Full result objects can include long IOB/prognosis arrays.
    val hourly = JSONArray()
    val samples = JSONArray()
    var from = start
    while (from < end) {
        val until = minOf(from + 24.hours.inWholeMilliseconds, end)
        val results = db.getApsResults(from, until - 1).filterNot { it.stoppedEarly }
        results.groupBy { (it.date - start) / 1.hours.inWholeMilliseconds }.toSortedMap().forEach { (hour, records) ->
            hourly.put(JSONArray(listOf(hour * 3600, records.size, records.count { it.isBolusRequested },
                records.count { it.isTempBasalRequested })))
        }
        results.groupBy { (it.date - start) / 4.hours.inWholeMilliseconds }.toSortedMap().values.forEach { records ->
            // Favor the lowest valid forecast within each block, so brief risk signals remain available.
            val selected = records.minBy { result ->
                (result.rawData() as? RT)?.eventualBG?.takeIf { it.isFinite() && it > 0 } ?: Double.POSITIVE_INFINITY
            }
            samples.put(loopReviewRow(selected, (selected.date - start) / 1000))
        }
        from = until
    }
    val events = JSONArray()
    db.getTherapyEventDataFromTime(start, ascending = true).forEach { event ->
        if (event.isValid && event.timestamp < end && event.type in reviewEventTypes) {
            events.put(JSONArray(listOf((event.timestamp - start) / 1000, event.type.name, event.duration / 1000)))
        }
    }
    return JSONObject()
        .put("hourly_rows_seconds_count_smb_proposals_temp_basal_proposals", hourly)
        .put("sampled_decision_columns", "seconds,algorithm,bg_mgdl,eventual_bg_mgdl,target_mgdl,IOB_U,COB_g,SMB_U,temp_basal_U_per_h,duration_min,carbs_required_g,autosens_ratio,variable_ISF_mgdl_per_U,prediction_summaries")
        .put("prediction_summary_columns", "minimum_mgdl,minutes_to_minimum,maximum_mgdl,last_mgdl,horizon_minutes")
        .put("sampled_decision_rows", samples)
        .put("event_rows_seconds_type_duration_seconds", events)
}

internal fun loopReviewRow(result: APSResult, seconds: Long): JSONArray {
    val raw = result.rawData() as? RT
    val predictions = result.predictions()
    fun summarize(points: List<Int>?): Any {
        if (points.isNullOrEmpty()) return JSONObject.NULL
        val minimum = points.min()
        return JSONArray(listOf(minimum, points.indexOf(minimum) * 5, points.max(), points.last(), (points.size - 1) * 5))
    }
    return JSONArray(listOf(
        seconds, result.algorithm.name, raw?.bg.reviewNumber(), raw?.eventualBG.reviewNumber(), raw?.targetBG.reviewNumber(),
        (raw?.IOB ?: result.iobData?.firstOrNull()?.iob).reviewNumber(), (raw?.COB ?: result.mealData?.mealCOB).reviewNumber(),
        raw?.units.reviewNumber(), raw?.rate.reviewNumber(), raw?.duration ?: JSONObject.NULL,
        raw?.carbsReq ?: JSONObject.NULL, raw?.sensitivityRatio.reviewNumber(), raw?.variable_sens.reviewNumber(),
        JSONObject().put("IOB", summarize(predictions?.IOB)).put("COB", summarize(predictions?.COB))
            .put("UAM", summarize(predictions?.UAM)).put("ZT", summarize(predictions?.ZT)).put("aCOB", summarize(predictions?.aCOB))
    ))
}

private fun Double?.reviewNumber(): Any = if (this != null && isFinite()) (this * 100).roundToInt() / 100.0 else JSONObject.NULL

private val reviewEventTypes = setOf(
    TE.Type.EXERCISE, TE.Type.FEELING_LOW, TE.Type.LOW_GLUCOSE, TE.Type.PREDICTED_LOW, TE.Type.CARBS_CORRECTION,
    TE.Type.APS_OFFLINE, TE.Type.PUMP_STARTED, TE.Type.PUMP_STOPPED, TE.Type.PUMP_PAUSED,
    TE.Type.OCCLUSION, TE.Type.LEAKING_INFUSION_SET, TE.Type.RESERVOIR_EMPTY, TE.Type.BATTERY_EMPTY,
    TE.Type.CANNULA_CHANGE, TE.Type.SENSOR_CHANGE, TE.Type.SENSOR_STARTED, TE.Type.SENSOR_STOPPED
)
