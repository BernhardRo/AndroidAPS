package app.aaps.ui.compose.overview.statusLights

import app.aaps.core.data.model.TE
import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.interfaces.concurrent.aapsIoDispatcher
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.nsclient.ProcessedDeviceStatusData
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.source.CgmDriver
import app.aaps.core.interfaces.source.SensorLifetime
import app.aaps.core.interfaces.stats.TddCalculator
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.DecimalFormatter
import app.aaps.core.keys.IntKey
import app.aaps.core.keys.IntNonKey
import app.aaps.core.keys.interfaces.IntPreferenceKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.StatusLevel
import app.aaps.core.ui.compose.icons.IcCannulaChange
import app.aaps.core.ui.compose.icons.IcCgmInsert
import app.aaps.core.ui.compose.icons.IcPatchPump
import app.aaps.core.ui.compose.icons.IcPumpBattery
import app.aaps.core.ui.compose.icons.IcPumpCartridge
import app.aaps.ui.UiStrings
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.withContext

/** Loads the overview's device status for both the screen and the Android widget. */
@Inject
class OverviewStatusLoader(
    private val rh: TextResolver,
    private val activePlugin: ActivePlugin,
    private val profileFunction: ProfileFunction,
    private val config: Config,
    private val persistenceLayer: PersistenceLayer,
    private val dateUtil: DateUtil,
    private val preferences: Preferences,
    private val tddCalculator: TddCalculator,
    private val decimalFormatter: DecimalFormatter,
    private val processedDeviceStatusData: ProcessedDeviceStatusData
) {

    internal data class Snapshot(val state: StatusUiState, val cannulaChange: TE?)

    internal suspend fun loadSnapshot(): Snapshot {
        val pump = activePlugin.activePump
        val description = pump.pumpDescription
        val isPatchPump = description.isPatchPump
        val isInitialized = pump.isInitialized()
        val sensorStatus = buildSensorStatus()
        val insulinStatus = buildInsulinStatus(isPatchPump, description.maxReservoirReading.toDouble())
        val cannulaChange = withContext(aapsIoDispatcher) {
            persistenceLayer.getLastTherapyRecordUpToNow(TE.Type.CANNULA_CHANGE)
        }
        val state = StatusUiState(
            sensorStatus = sensorStatus,
            insulinStatus = insulinStatus,
            cannulaStatus = buildCannulaStatus(cannulaChange, isPatchPump, includeTddCalculation = false),
            batteryStatus = if (!isPatchPump || description.useHardwareLink) buildBatteryStatus() else null,
            showFill = description.isRefillingCapable && isInitialized,
            showPumpBatteryChange = description.isBatteryReplaceable || pump.isBatteryChangeLoggingEnabled(),
            isPatchPump = isPatchPump
        )
        return Snapshot(state, cannulaChange)
    }

    internal suspend fun loadCannulaUsage(snapshot: Snapshot): StatusItem =
        buildCannulaStatus(snapshot.cannulaChange, snapshot.state.isPatchPump, includeTddCalculation = true)

    private suspend fun buildSensorStatus(): StatusItem {
        val event = withContext(aapsIoDispatcher) {
            persistenceLayer.getLastTherapyRecordUpToNow(TE.Type.SENSOR_CHANGE)
        }
        val bgSource = activePlugin.activeBgSource
        val hasBattery = !config.AAPSCLIENT && bgSource.sensorBatteryLevel != -1
        // Show battery beside sensor age on the compact row when the CGM driver reports a level.
        val showCgmBattery = hasBattery && bgSource is CgmDriver
        val level = if (hasBattery) rh.gs(CoreUiStrings.units_format_percent, bgSource.sensorBatteryLevel) else null
        val levelPercent = if (hasBattery) bgSource.sensorBatteryLevel / 100f else -1f

        // A CGM source that knows its sensor's lifetime sets the limits; the value is the master's, so a client shows
        // the same. Otherwise the user's own limits.
        val lifetimeHours = preferences.get(IntNonKey.SensorLifetimeHours)
        val warningHours = if (lifetimeHours > 0) SensorLifetime.warningHours(lifetimeHours) else preferences.get(IntKey.OverviewSageWarning)
        val criticalHours = if (lifetimeHours > 0) SensorLifetime.criticalHours(lifetimeHours) else preferences.get(IntKey.OverviewSageCritical)

        return StatusItem(
            label = rh.gs(CoreUiStrings.sensor_label),
            age = event?.let { formatAge(it.timestamp) } ?: "-",
            ageStatus = event?.let { getAgeStatus(it.timestamp, warningHours, criticalHours) } ?: StatusLevel.UNSPECIFIED,
            agePercent = event?.let { getAgePercent(it.timestamp, criticalHours) } ?: 0f,
            level = level,
            levelStatus = if (levelPercent >= 0) getLevelStatus((levelPercent * 100).toDouble(), IntKey.OverviewSbatWarning, IntKey.OverviewSbatCritical) else StatusLevel.UNSPECIFIED,
            levelPercent = if (levelPercent >= 0) 1f - levelPercent else -1f,
            icon = IcCgmInsert,
            compactLevel = showCgmBattery
        )
    }

    private suspend fun buildInsulinStatus(isPatchPump: Boolean, maxReading: Double): StatusItem {
        val event = withContext(aapsIoDispatcher) {
            persistenceLayer.getLastTherapyRecordUpToNow(TE.Type.INSULIN_CHANGE)
        }
        // AAPSCLIENT: local activePump is VirtualPump with a stale hardcoded reservoir.
        // The followed pump's real reservoir arrives via NS device status (already in display units).
        val reservoirLevel = if (config.AAPSCLIENT) {
            processedDeviceStatusData.pumpData?.reservoir ?: 0.0
        } else {
            // Concentration comes from the running profile, which owns the authoritative iCfg. With no
            // profile there is no IU conversion to make, so the reservoir reads as unavailable — 0.0
            // takes the existing "-" / UNSPECIFIED branch below rather than showing a mis-scaled figure.
            // The same when the pump has not told it yet.
            profileFunction.getProfile()?.let { activePlugin.activePump.reservoirLevel.value?.iU(it.insulinConcentration()) } ?: 0.0
        }
        // A patch pump measures its reservoir only up to maxReading, so above it the value is shown as "50+".
        // AAPSClient cannot know the master's pump: there the master sends its limit as the reservoir, with a
        // display override that marks it (PumpStatusProviderImpl).
        val aboveMeasuringRange: Double? = when {
            config.AAPSCLIENT                           -> reservoirLevel.takeIf { processedDeviceStatusData.pumpData?.reservoirDisplayOverride?.isNotEmpty() == true }
            isPatchPump && reservoirLevel >= maxReading -> maxReading
            else                                        -> null
        }
        val level: String? = if (reservoirLevel > 0) {
            if (aboveMeasuringRange != null) {
                rh.gs(CoreUiStrings.value_with_unit, decimalFormatter.to0Decimal(aboveMeasuringRange) + "+", rh.gs(CoreUiStrings.insulin_unit_shortname))
            } else {
                rh.gs(CoreUiStrings.value_with_unit, decimalFormatter.to0Decimal(reservoirLevel), rh.gs(CoreUiStrings.insulin_unit_shortname))
            }
        } else null

        return StatusItem(
            label = rh.gs(CoreUiStrings.insulin_label),
            age = event?.let { formatAge(it.timestamp) } ?: "-",
            ageStatus = event?.let { getAgeStatus(it.timestamp, IntKey.OverviewIageWarning, IntKey.OverviewIageCritical) } ?: StatusLevel.UNSPECIFIED,
            agePercent = event?.let { getAgePercent(it.timestamp, IntKey.OverviewIageCritical) } ?: 0f,
            level = level,
            levelStatus = if (reservoirLevel > 0) getLevelStatus(reservoirLevel, IntKey.OverviewResWarning, IntKey.OverviewResCritical) else StatusLevel.UNSPECIFIED,
            levelPercent = -1f, // No progress bar - reservoir sizes vary by pump
            icon = IcPumpCartridge,
            compactAge = !isPatchPump, // Overview: insulin age hidden for patch pumps
        )
    }

    private suspend fun buildCannulaStatus(event: TE?, isPatchPump: Boolean, includeTddCalculation: Boolean): StatusItem {
        // Calculate usage since last cannula change (expensive - can be deferred)
        val usage = if (includeTddCalculation && event != null) {
            withContext(aapsIoDispatcher) {
                tddCalculator.calculateIntervalWithCachedDays(event.timestamp, dateUtil.now(), allowMissingData = false)?.totalAmount ?: 0.0
            }
        } else 0.0

        val label = if (isPatchPump) rh.gs(CoreUiStrings.patch_pump) else rh.gs(CoreUiStrings.cannula)
        val icon = if (isPatchPump) IcPatchPump else IcCannulaChange

        return StatusItem(
            label = label,
            age = event?.let { formatAge(it.timestamp) } ?: "-",
            ageStatus = event?.let { getAgeStatus(it.timestamp, IntKey.OverviewCageWarning, IntKey.OverviewCageCritical) } ?: StatusLevel.UNSPECIFIED,
            agePercent = event?.let { getAgePercent(it.timestamp, IntKey.OverviewCageCritical) } ?: 0f,
            level = if (usage > 0) rh.gs(CoreUiStrings.value_with_unit, decimalFormatter.to0Decimal(usage), rh.gs(CoreUiStrings.insulin_unit_shortname)) else null,
            levelStatus = StatusLevel.UNSPECIFIED, // Usage doesn't have warning thresholds
            levelPercent = -1f,
            icon = icon,
            compactLevel = false // Overview: cannula usage not shown
        )
    }

    private suspend fun buildBatteryStatus(): StatusItem? {
        val pump = activePlugin.activePump
        val hasAge = pump.pumpDescription.isBatteryReplaceable || pump.isBatteryChangeLoggingEnabled()

        val batteryLevelValue = pump.batteryLevel.value?.toDouble()
        val hasLevel = batteryLevelValue != null && pump.reportsBatteryLevel()

        // If neither age nor level can be shown, skip entirely
        if (!hasAge && !hasLevel) return null

        val event = if (hasAge) withContext(aapsIoDispatcher) {
            persistenceLayer.getLastTherapyRecordUpToNow(TE.Type.PUMP_BATTERY_CHANGE)
        } else null

        // AAPSCLIENT: followed pump's battery is shown in the NSClient status card,
        // so suppress it here (no "n/a" placeholder cluttering the pill).
        val showLevel = !config.AAPSCLIENT && hasLevel

        // Overview compact: pbLevel.visibility based on pump model only (Eros OR not Combo/Dash)
        val useBatteryLevel = pump.model() == PumpType.OMNIPOD_EROS
            || (pump.model() != PumpType.ACCU_CHEK_COMBO && pump.model() != PumpType.OMNIPOD_DASH)

        return StatusItem(
            label = rh.gs(CoreUiStrings.pb_label),
            age = event?.let { formatAge(it.timestamp) } ?: "-",
            ageStatus = event?.let { getAgeStatus(it.timestamp, IntKey.OverviewBageWarning, IntKey.OverviewBageCritical) } ?: StatusLevel.UNSPECIFIED,
            agePercent = event?.let { getAgePercent(it.timestamp, IntKey.OverviewBageCritical) } ?: 0f,
            level = if (showLevel) rh.gs(CoreUiStrings.units_format_percent, batteryLevelValue.toInt()) else null,
            levelStatus = if (showLevel) getLevelStatus(batteryLevelValue, IntKey.OverviewBattWarning, IntKey.OverviewBattCritical) else StatusLevel.UNSPECIFIED,
            levelPercent = if (showLevel) 1f - (batteryLevelValue.toFloat() / 100f) else -1f,
            icon = IcPumpBattery,
            compactAge = hasAge, // Overview: pbAge shown only if replaceable/logging
            compactLevel = showLevel && useBatteryLevel, // hidden when no level value (e.g., AAPSCLIENT)
            expandedLevel = showLevel
        )
    }

    // Always the short form, on every screen size: a status row is read at a glance, and the long
    // words ("3 days 4 hours") pushed the row's own name out of its place on a narrow screen.
    // The days part is left out while there is none, so a fresh sensor reads "4h" and not "0d4h".
    private fun formatAge(timestamp: Long): String {
        val diff = dateUtil.computeDiff(timestamp, dateUtil.now())
        return if (diff.days == 0L) rh.gs(UiStrings.status_age_short_hours, diff.hours)
        else rh.gs(UiStrings.status_age_short, diff.days, diff.hours)
    }

    private fun getAgeStatus(timestamp: Long, warnKey: IntPreferenceKey, urgentKey: IntPreferenceKey): StatusLevel =
        getAgeStatus(timestamp, preferences.get(warnKey), preferences.get(urgentKey))

    private fun getAgeStatus(timestamp: Long, warnHours: Int, urgentHours: Int): StatusLevel {
        val ageHours = (dateUtil.now() - timestamp) / (1000 * 60 * 60)
        return when {
            ageHours >= urgentHours -> StatusLevel.CRITICAL
            ageHours >= warnHours   -> StatusLevel.WARNING
            else                    -> StatusLevel.NORMAL
        }
    }

    private fun getAgePercent(timestamp: Long, urgentKey: IntPreferenceKey): Float = getAgePercent(timestamp, preferences.get(urgentKey))

    private fun getAgePercent(timestamp: Long, urgentHours: Int): Float {
        if (urgentHours <= 0) return 0f
        val ageHours = (dateUtil.now() - timestamp) / (1000.0 * 60 * 60)
        return (ageHours / urgentHours).coerceIn(0.0, 1.0).toFloat()
    }

    private fun getLevelStatus(level: Double, warnKey: IntKey, criticalKey: IntKey): StatusLevel {
        val warn = preferences.get(warnKey)
        val critical = preferences.get(criticalKey)
        return when {
            level <= critical -> StatusLevel.CRITICAL
            level <= warn     -> StatusLevel.WARNING
            else              -> StatusLevel.NORMAL
        }
    }
}
