package com.ujsbox.feature.bus

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ujsbox.core.common.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.*

data class CampusMapBounds(val southLat: Double, val northLat: Double, val westLon: Double, val eastLon: Double,
    val center: GeoPoint) {
    fun containsWgs84(point: GeoPoint): Boolean = point.coordinateSystem == CoordinateSystem.WGS84 &&
        point.latitude in southLat..northLat && point.longitude in westLon..eastLon
}
object UjsCampusMap {
    val bounds = CampusMapBounds(32.1945, 32.2112, 119.5005, 119.5218,
        GeoPoint(32.202822, 119.509550, CoordinateSystem.WGS84))
}

data class BusStopSummary(val stopId: String, val name: String, val location: GeoPoint?)

/** Read-only Live Activity payload; no passenger/vehicle coordinates or vehicle identifiers. */
data class BusLiveActivitySnapshot(
    val lineId: String,
    val lineNumber: String,
    val directionLabel: String,
    val boardingStop: String?,
    val stopsAway: Int?,
    val etaMinutes: Int?,
    val etaText: String?,
    val statusSummary: String,
    val updatedAtText: String,
    val isLive: Boolean,
    val isError: Boolean,
)

enum class BusFixStatus { LIVE, DELAYED, STALE, CACHED }

/** Aggregate only: no coordinates, vehicle identifiers, or passenger location. */
data class BusLineDiagnostics(
    val lineId: String, val lineNumber: String, val requestTime: String, val requestStatus: String,
    val vehicleCount: Int, val gpsCount: Int, val missingCount: Int, val invalidCount: Int,
    val liveCount: Int, val delayedCount: Int, val staleCount: Int, val expiredCount: Int, val cachedCount: Int,
)
data class BusDiagnostics(val lines: List<BusLineDiagnostics> = emptyList())

/** A WGS84 fix. reportedTime is the vehicle's campus-local clock (HH:mm:ss). */
data class BusVehicleSummary(val markerId: String, val location: GeoPoint, val reportedTime: String, val nextStopName: String?,
    val arrivalText: String? = null, val status: BusFixStatus = BusFixStatus.LIVE) {
    val isLive: Boolean get() = status == BusFixStatus.LIVE
    val isDelayed: Boolean get() = status == BusFixStatus.DELAYED
    val statusText: String get() = when (status) {
        BusFixStatus.LIVE -> "实时位置"
        BusFixStatus.DELAYED -> "定位延迟"
        BusFixStatus.STALE -> "位置可能已过期"
        BusFixStatus.CACHED -> "上次位置"
    }
}
internal fun formatBusEta(minutes: Int) = if (minutes == 0) "1 分钟内" else "约 $minutes 分钟"
data class BusLineSummary(val lineId: String, val lineNumber: String, val directionLabel: String, val stopsAway: Int?, val etaMinutes: Int?, val nearestVehicleLocation: GeoPoint?,
    val stops: List<BusStopSummary> = emptyList(), val serviceHours: String = "", val isLiveTelemetry: Boolean = false,
    val routePath: List<GeoPoint> = emptyList(), val vehicles: List<BusVehicleSummary> = emptyList(),
    val telemetryError: DomainError? = null, val arrivalNotice: String? = null,
    val diagnostics: BusLineDiagnostics? = null) {
    val liveVehicleCount: Int get() = vehicles.count { it.isLive }
    val positionNotice: String? get() = listOfNotNull(
        (vehicles.size - liveVehicleCount).takeIf { it > 0 }?.let { "显示 $it 辆车的历史位置" },
        diagnostics?.missingCount?.takeIf { it > 0 }?.let { "$it 辆车暂无定位" },
    ).takeIf { it.isNotEmpty() }?.joinToString(" · ")
    val etaText: String? get() = etaMinutes?.let(::formatBusEta)
}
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
        val isLiveTelemetry: Boolean = false, val isOfflineCached: Boolean = false, val inlineNotice: String? = null,
        val campusBounds: CampusMapBounds = UjsCampusMap.bounds, val isCustomCatalog: Boolean = false,
        val boardingStops: List<String> = emptyList(), val boardingStop: String? = null,
        val nearby: BusNearbyState = BusNearbyState()) : BusUiState {
        val mapLines: List<BusLineSummary> get() = if (selectedLineId == null) lines else lines.filter { it.lineId == selectedLineId }
        val mapGeometry: BusMapGeometry by lazy { busMapGeometry(mapLines, isCustomCatalog) }
    }
}
enum class BusPreset { LOADING, EMPTY, ERROR, MAINTENANCE, CONTENT }
sealed interface BusUiEvent {
    data class SetTrackingVisible(val visible: Boolean) : BusUiEvent
    data class SelectBoardingStop(val name: String?) : BusUiEvent
    data object LocateNearestStop : BusUiEvent
    // Native fixes are consumed synchronously, never retained in UI state or printed by a data-class toString.
    class LocationFix(val requestId: Int, val latitude: Double, val longitude: Double,
        val accuracyMeters: Double, val ageSeconds: Double) : BusUiEvent
    data class LocationFailed(val requestId: Int, val issue: BusLocationIssue) : BusUiEvent
    data class UpdateQuery(val query: String) : BusUiEvent
    data class SelectLine(val lineId: String?) : BusUiEvent
    data class ImportCustomCatalog(val rawJson: String) : BusUiEvent
    data object ResetCustomCatalog : BusUiEvent
    data object ClearCatalogFeedback : BusUiEvent
    data object Refresh : BusUiEvent
    data class DebugSetState(val preset: BusPreset) : BusUiEvent
}
class BusViewModel(private val entry: BusModuleEntry, private val repository: DefaultBusRepository?) : ViewModel() {
    constructor(entry: BusModuleEntry) : this(entry, null)
    private val latestDiagnostics = MutableStateFlow(BusDiagnostics())
    val diagnostics: StateFlow<BusDiagnostics> = latestDiagnostics.asStateFlow()
    private val query = MutableStateFlow("")
    private val selected = MutableStateFlow<String?>(null)
    private var refreshJob: Job? = null
    private val screen = MutableStateFlow<BusUiState>(BusUiState.Empty)
    private val preview = MutableStateFlow<BusUiState?>(null)
    private val trackingVisible = MutableStateFlow(false)
    private val locator = BusStopLocator(viewModelScope, repository)
    private fun visible(local: BusUiState, flag: ModuleAvailability): BusUiState =
        if (flag is ModuleAvailability.Maintenance) BusUiState.Maintenance(flag.notice) else local

    // The developer panel also collects state. Only the foreground map may start a subscription.
    // Cancel the old subscription on maintenance/catalog changes, not on every search keystroke.
    @OptIn(ExperimentalCoroutinesApi::class)
    private val displayed = combine(screen, entry.availability, trackingVisible, preview, locator.boardingStop) { local, flag, active, sample, stop ->
        val base = visible(sample ?: local, flag)
        if (active && sample == null && base is BusUiState.Content && repository != null) {
            repository.observeVehicles(base, stop)
        } else flowOf(base)
    }.flatMapLatest { it }.onEach { local ->
        // Capture before search/selection. Retain counts only when the map leaves the foreground.
        val rows = (local as? BusUiState.Content)?.lines?.mapNotNull { it.diagnostics }.orEmpty()
        if (rows.isNotEmpty()) latestDiagnostics.value = BusDiagnostics(rows)
    }

    val state: StateFlow<BusUiState> = combine(displayed, query, selected, locator.state) { local, q, id, nearby ->
        if (local is BusUiState.Content) {
            val lines = local.lines.filter { line -> listOf(line.lineNumber, line.directionLabel).plus(line.stops.map { it.name }).any { it.contains(q.trim(), true) } }
            local.copy(lines = lines, query = q, selectedLineId = id?.takeIf { key -> lines.any { it.lineId == key } },
                isLiveTelemetry = lines.any { it.isLiveTelemetry }, nearby = if (local.boardingStops.isEmpty()) BusNearbyState() else nearby)
        } else local
    }
        .stateIn(viewModelScope, SharingStarted.Eagerly, visible(screen.value, entry.availability.value))
    init {
        if (repository != null) viewModelScope.launch {
            entry.availability.first { it == ModuleAvailability.Active }
            onEvent(BusUiEvent.Refresh)
            // The live catalog alone exposes boarding stops. Search, line selection and GPS polls
            // do not begin another device-location request.
            state.map { it is BusUiState.Content && it.boardingStops.isNotEmpty() }
                .distinctUntilChanged().collectLatest { locator.setAvailable(it) }
        }
    }
    private val feedback = MutableStateFlow<String?>(null)
    val catalogFeedback: StateFlow<String?> = feedback.asStateFlow()
    fun exportActiveCatalogJson(): String = repository?.exportActiveCatalogJson() ?: """{"version":1,"coordinateSystem":"WGS84","lines":[]}"""

    fun onEvent(event: BusUiEvent) {
        when (event) {
            is BusUiEvent.SetTrackingVisible -> trackingVisible.value = event.visible
            is BusUiEvent.SelectBoardingStop -> {
                val content = state.value as? BusUiState.Content ?: return
                if (event.name == null || event.name in content.boardingStops) locator.selectManually(event.name)
            }
            BusUiEvent.LocateNearestStop, is BusUiEvent.LocationFix, is BusUiEvent.LocationFailed -> {
                val content = state.value as? BusUiState.Content ?: return
                val catalog = screen.value as? BusUiState.Content ?: return
                if (!trackingVisible.value || entry.availability.value != ModuleAvailability.Active ||
                    content.boardingStops.isEmpty() || preview.value != null) return
                when (event) {
                    BusUiEvent.LocateNearestStop -> locator.enable()
                    is BusUiEvent.LocationFix -> locator.accept(event, catalog.lines, content.boardingStops)
                    is BusUiEvent.LocationFailed -> locator.fail(event.requestId, event.issue)
                }
            }
            is BusUiEvent.UpdateQuery -> query.value = event.query
            is BusUiEvent.SelectLine -> selected.value = event.lineId
            BusUiEvent.ClearCatalogFeedback -> feedback.value = null
            is BusUiEvent.ImportCustomCatalog, BusUiEvent.ResetCustomCatalog -> {
                if (repository == null || entry.availability.value != ModuleAvailability.Active) return
                // Serialize edits with an earlier edit/refresh so stale results cannot overwrite the latest catalog.
                val previous = refreshJob
                refreshJob = viewModelScope.launch {
                    previous?.join()
                    if (entry.availability.value != ModuleAvailability.Active) return@launch
                    try {
                        val result = withContext(Dispatchers.Default) {
                            if (event is BusUiEvent.ImportCustomCatalog) {
                                val error = repository.importCustomCatalog(event.rawJson).exceptionOrNull()
                                if (error != null) return@withContext error.message to null
                            } else repository.resetCustomCatalog()
                            val message = if (event is BusUiEvent.ImportCustomCatalog) "已导入自定义线路目录" else "已恢复内置线路目录"
                            message to repository.refresh()
                        }
                        result.second?.let {
                            val replacingLiveCatalog = (state.value as? BusUiState.Content)?.boardingStops?.isNotEmpty() == true
                            latestDiagnostics.value = BusDiagnostics()
                            screen.value = it
                            preview.value = null
                            if (replacingLiveCatalog && trackingVisible.value) locator.invalidateCatalog()
                        }
                        feedback.value = result.first
                    } catch (e: CancellationException) { throw e }
                      catch (_: Exception) { feedback.value = "无法读取或保存线路目录" }
                }
            }
            BusUiEvent.Refresh -> {
                if (repository == null) return
                if (entry.availability.value != ModuleAvailability.Active || refreshJob?.isActive == true) return
                refreshJob = viewModelScope.launch {
                    screen.value = BusUiState.Loading
                    preview.value = null
                    screen.value = try {
                        withContext(Dispatchers.Default) { repository.refresh() }
                    } catch (e: CancellationException) { throw e }
                      catch (_: Exception) { BusUiState.Error(DomainError.Unknown("无法读取公交线路目录")) }
                }
            }
            is BusUiEvent.DebugSetState -> preview.value = when (event.preset) {
                BusPreset.EMPTY -> BusUiState.Empty
                BusPreset.LOADING -> BusUiState.Loading
                BusPreset.ERROR -> BusUiState.Error(DomainError.NetworkUnavailable)
                BusPreset.CONTENT -> BusUiState.Content(listOf(campusCatalog.first().copy(directionLabel = "原1号线 · 校内环线 · 0.5元")))
                BusPreset.MAINTENANCE -> BusUiState.Maintenance(MaintenanceNotice("维护中", "服务暂不可用", null))
            }
        }
    }
}
