package com.ujsbox.feature.bus

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ujsbox.core.common.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.*

data class BusStopSummary(val stopId: String, val name: String, val location: GeoPoint?)
data class BusLineSummary(val lineId: String, val lineNumber: String, val directionLabel: String, val stopsAway: Int?, val etaMinutes: Int?, val nearestVehicleLocation: GeoPoint?,
    val stops: List<BusStopSummary> = emptyList(), val serviceHours: String = "", val isLiveTelemetry: Boolean = false)
class BusModuleEntry(config: RemoteConfigStore) : CampusModuleEntry {
    override val id = ModuleId.BUS
    override val availability = config.availabilityFor(id)
}
sealed interface BusUiState {
    data object Loading : BusUiState
    data object Empty : BusUiState
    data class Error(val error: DomainError) : BusUiState
    data class Maintenance(val notice: MaintenanceNotice) : BusUiState
    data class Content(val lines: List<BusLineSummary>, val query: String = "", val selectedLineId: String? = null,
        val isLiveTelemetry: Boolean = false, val isOfflineCached: Boolean = false, val inlineNotice: String? = null) : BusUiState
}
enum class BusPreset { LOADING, EMPTY, ERROR, MAINTENANCE, CONTENT }
sealed interface BusUiEvent {
    data class UpdateQuery(val query: String) : BusUiEvent
    data class SelectLine(val lineId: String?) : BusUiEvent
    data object Refresh : BusUiEvent
    data class DebugSetState(val preset: BusPreset) : BusUiEvent
}
class BusViewModel(private val entry: BusModuleEntry, private val repository: DefaultBusRepository?) : ViewModel() {
    constructor(entry: BusModuleEntry) : this(entry, null)
    private val query = MutableStateFlow("")
    private val selected = MutableStateFlow<String?>(null)
    private var refreshJob: Job? = null
    private val screen = MutableStateFlow<BusUiState>(BusUiState.Empty)
    private fun visible(local: BusUiState, flag: ModuleAvailability): BusUiState =
        if (flag is ModuleAvailability.Maintenance) BusUiState.Maintenance(flag.notice) else local
    val state: StateFlow<BusUiState> = combine(screen, entry.availability, query, selected) { local, flag, q, id ->
        val filtered = if (local is BusUiState.Content) {
            val lines = local.lines.filter { line -> listOf(line.lineNumber, line.directionLabel).plus(line.stops.map { it.name }).any { it.contains(q.trim(), true) } }
            local.copy(lines = lines, query = q, selectedLineId = id?.takeIf { key -> lines.any { it.lineId == key } }, isLiveTelemetry = lines.any { it.isLiveTelemetry })
        } else local
        visible(filtered, flag)
    }
        .stateIn(viewModelScope, SharingStarted.Eagerly, visible(screen.value, entry.availability.value))
    init { if (repository != null) onEvent(BusUiEvent.Refresh) }
    fun onEvent(event: BusUiEvent) {
        screen.value = when (event) {
            is BusUiEvent.UpdateQuery -> { query.value = event.query; return }
            is BusUiEvent.SelectLine -> { selected.value = event.lineId; return }
            BusUiEvent.Refresh -> {
                if (repository == null) return
                if (entry.availability.value != ModuleAvailability.Active || refreshJob?.isActive == true) return
                refreshJob = viewModelScope.launch {
                    screen.value = BusUiState.Loading
                    screen.value = withContext(Dispatchers.Default) { repository.refresh() }
                }
                return
            }
            is BusUiEvent.DebugSetState -> when (event.preset) {
                BusPreset.EMPTY -> BusUiState.Empty
                BusPreset.LOADING -> BusUiState.Loading
                BusPreset.ERROR -> BusUiState.Error(DomainError.NetworkUnavailable)
                BusPreset.CONTENT -> BusUiState.Content(listOf(BusLineSummary("preview", "1", "东门", 2, 5, null)))
                BusPreset.MAINTENANCE -> BusUiState.Maintenance(MaintenanceNotice("维护中", "服务暂不可用", null))
            }
        }
    }
}
