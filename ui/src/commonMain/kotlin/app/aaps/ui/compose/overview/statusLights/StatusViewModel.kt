package app.aaps.ui.compose.overview.statusLights

import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.aaps.core.data.model.TE
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventConfigBuilderChange
import app.aaps.core.interfaces.rx.events.EventInitializationChanged
import app.aaps.core.interfaces.rx.events.EventNsClientStatusUpdated
import app.aaps.core.ui.compose.pump.tickerFlow
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// Registers itself: @ViewModelKey infers the key from the class. No graph entry, and deliberately
// unscoped so each screen gets its own.
@OptIn(ExperimentalCoroutinesApi::class)
@ContributesIntoMap(AppScope::class, binding = binding<ViewModel>())
@ViewModelKey
@Stable
@Inject
class StatusViewModel(
    private val activePlugin: ActivePlugin,
    private val persistenceLayer: PersistenceLayer,
    private val rxBus: RxBus,
    private val statusLoader: OverviewStatusLoader
) : ViewModel() {

    private val _uiState = MutableStateFlow(StatusUiState())
    val uiState: StateFlow<StatusUiState> = _uiState.asStateFlow()

    init {
        // Refresh only while a screen shows the status lights. Every screen collects uiState with
        // collectAsStateWithLifecycle, so in the background there is no subscriber and nothing here runs.
        // The ticker emits at once, so a screen that starts collecting gets a fresh state straight away.
        _uiState.subscriptionCount
            .map { it > 0 }
            .distinctUntilChanged()
            .flatMapLatest { visible -> if (visible) refreshTriggers() else emptyFlow() }
            .onEach { refreshState() }
            .launchIn(viewModelScope)
    }

    private fun refreshTriggers(): Flow<Unit> = merge(
        // The ages move with time, and the cannula usage grows with every bolus and temp basal
        tickerFlow(60_000L),
        rxBus.toFlow(EventInitializationChanged::class).map { },
        rxBus.toFlow(EventConfigBuilderChange::class).map { },
        persistenceLayer.observeChanges(TE::class).map { },
        persistenceLayer.databaseClearedFlow.map { },
        // AAPSCLIENT: the reservoir comes from the NS device status
        rxBus.toFlow(EventNsClientStatusUpdated::class).map { },
        pumpLevelChanges()
    )

    /**
     * Reservoir and battery level are the only values here that come from the pump. Both are StateFlows,
     * so they emit only when the value really changes. Pump status events were used before, and they came
     * many times per connection with nothing changed (#5246). Selecting another pump gives other flows,
     * so the collection starts again on [EventConfigBuilderChange].
     */
    private fun pumpLevelChanges(): Flow<Unit> =
        rxBus.toFlow(EventConfigBuilderChange::class)
            .map { }
            .onStart { emit(Unit) }
            .flatMapLatest {
                val pump = activePlugin.activePump
                // drop(1): a StateFlow sends its current value first, which is not a change
                merge(pump.reservoirLevel.drop(1), pump.batteryLevel.drop(1)).map { }
            }

    /** The refresh that is still running, if any. */
    private var refreshJob: Job? = null

    private fun refreshState() {
        // Several triggers can come close together. Each call used to start its own cannula usage
        // calculation and none was ever cancelled, so they piled up on the database until the IOB
        // calculation and the pump status read stalled. Only the newest refresh matters, so the one
        // still running is cancelled.
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            val snapshot = statusLoader.loadSnapshot()
            val status = snapshot.state

            _uiState.update { state ->
                state.copy(
                    sensorStatus = status.sensorStatus,
                    insulinStatus = status.insulinStatus,
                    // Preserve previous cannula level while TDD recalculates
                    cannulaStatus = status.cannulaStatus?.let { cannulaStatus ->
                        val prev = state.cannulaStatus ?: return@let cannulaStatus
                        cannulaStatus.copy(
                            level = prev.level,
                            levelStatus = prev.levelStatus,
                            levelPercent = prev.levelPercent
                        )
                    },
                    batteryStatus = status.batteryStatus,
                    showFill = status.showFill,
                    showPumpBatteryChange = status.showPumpBatteryChange,
                    isPatchPump = status.isPatchPump
                )
            }

            // Calculate cannula usage (expensive operation). The items above are already shown, and the
            // usage is part of this job, so a newer refresh cancels it too.
            val cannulaStatusWithUsage = statusLoader.loadCannulaUsage(snapshot)
            _uiState.update { state ->
                state.copy(cannulaStatus = cannulaStatusWithUsage)
            }
        }
    }
}
