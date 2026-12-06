package app.aaps.core.interfaces.bolus

import app.aaps.core.interfaces.utils.HardLimits

/** The manually chosen extended portion of a meal, with its start relative to the meal. */
data class ExtendedCarbInput(val grams: Int, val delayMinutes: Int, val durationHours: Int) {

    fun isValidFor(maxCarbs: Int): Boolean =
        grams in 1..maxCarbs && delayMinutes in 0..MAX_DELAY_MINUTES && durationHours in 1..HardLimits.MAX_CARBS_DURATION_HOURS.toInt()

    companion object {

        const val MAX_DELAY_MINUTES = 12 * 60
    }
}
