package com.ujsbox.feature.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ujsbox.core.common.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock

private fun nowMillis() = Clock.System.now().toEpochMilliseconds()
private fun Exception.domain() = (this as? LibraryFailure)?.error ?: DomainError.Unknown("无法读取图书馆本地数据")
private fun DomainError.canUseCache() = this == DomainError.NetworkUnavailable || this == DomainError.Timeout ||
    this is DomainError.HttpFailure && statusCode >= 500
private fun DomainError.message() = when (this) {
    DomainError.NetworkUnavailable -> "无法连接图书馆服务，请检查网络"
    DomainError.Timeout -> "图书馆查询超时，请重试"
    is DomainError.HttpFailure -> userMessage
    is DomainError.ParseFailure -> userMessage
    is DomainError.Unknown -> userMessage
    else -> "图书馆服务暂不可用"
}

class LibraryViewModel(
    private val entry: LibraryModuleEntry, private val repository: LibraryRepository?,
) : ViewModel() {
    constructor(entry: LibraryModuleEntry) : this(entry, null)
    constructor() : this(LibraryModuleEntry(RemoteConfigStore()))

    private val screen = MutableStateFlow<LibraryUiState>(LibraryUiState.Loading)
    val state: StateFlow<LibraryUiState> = screen.asStateFlow()
    private val badge = MutableStateFlow(LibraryHeadline())
    val headline: StateFlow<LibraryHeadline> = badge.asStateFlow()

    private val reminders = MutableStateFlow(LibraryReminderPlan())
    val reminderPlan: StateFlow<LibraryReminderPlan> = reminders.asStateFlow()
    private var settings = LibraryReminderSettings()
    private var seats = emptyList<FavoriteLibrarySeat>()
    private var authorized = repository == null
    private var mutation: LibraryMutationState = LibraryMutationState.Idle
    private var submission: Job? = null
    private val preferences = Mutex()
    private var started = false
    private var load: Job? = null
    private var mapLoad: Job? = null
    private var expiry: Job? = null
    private var overview: LibraryOverview? = null
    private var cached = false
    private var refreshing = false
    private var warning: String? = null
    private var floor = ""
    private var onlyOpen = false
    private var favorites = emptySet<Int>()
    private var search = ""
    private var seatMap: LibrarySeatMapUiState? = null
    private var openHall: LibraryHallSummary? = null

    init {
        viewModelScope.launch {
            entry.availability.collect { flag ->
                if (flag is ModuleAvailability.Maintenance) {
                    reset()
                    publish(LibraryUiState.Maintenance(flag.notice))
                } else if (screen.value is LibraryUiState.Maintenance) {
                    if (started) refresh(initial = true) else publish(LibraryUiState.Loading)
                }
            }
        }
        if (repository != null) viewModelScope.launch {
            repository.access.drop(1).collect { change ->
                reset()
                if (change.expired) auth(expired = true)
                else if (change.clearing) publish(LibraryUiState.Loading)
                else auth()
            }
        }
    }

    private fun publish(next: LibraryUiState) {
        val maintenance = entry.availability.value as? ModuleAvailability.Maintenance
        val visible = maintenance?.let { LibraryUiState.Maintenance(it.notice) } ?: next
        badge.value = when (visible) {
            is LibraryUiState.Maintenance -> LibraryHeadline(isMaintenance = true)
            is LibraryUiState.AuthRequired -> LibraryHeadline(needsAuth = true)
            is LibraryUiState.Content -> {
                val quiet = overview?.summary?.halls?.filter { it.isOpen && it.seatsAvailable > 0 }
                    ?.maxByOrNull { it.seatsAvailable.toDouble() / it.seatsTotal }
                LibraryHeadline(true, visible.totalAvailableSeats, visible.overallCrowding.level,
                    visible.overallCrowding.label, quiet?.let { "${it.name} · 余 ${it.seatsAvailable} 座" },
                    visible.currentReservation?.summary, updatedAtEpochMillis = visible.updatedAtEpochMillis,
                    fromCache = visible.fromCache)
            }
            else -> LibraryHeadline()
        }
        reminders.value = if (repository?.access?.value?.clearing == true) LibraryReminderPlan(true)
            else LibraryReminderPlanner.plan(visible, nowMillis())
        screen.value = visible
    }

    private fun closeMap() {
        mapLoad?.cancel()
        openHall = null
        seatMap = null
    }

    private fun reset() {
        submission?.cancel()
        mutation = LibraryMutationState.Idle
        authorized = repository == null
        seats = emptyList()
        settings = LibraryReminderSettings()
        load?.cancel()
        expiry?.cancel()
        closeMap()
        overview = null
        warning = null
        cached = false
        refreshing = false
        favorites = emptySet()
        floor = ""
        search = ""
        onlyOpen = false
    }

    private fun auth(expired: Boolean = false, error: String? = null, previous: LibraryCachedOverview? = null) {
        publish(LibraryUiState.AuthRequired(expired,
            if (expired) "图书馆授权已过期，请重新授权" else LIBRARY_AUTH_REASON, error, previous))
    }

    /** Main-thread intents. Selecting a seat only highlights it locally. */
    fun onEvent(event: LibraryUiEvent) {
        if (event == LibraryUiEvent.ClearSession) {
            reset()
            started = true
            auth()
            if (repository != null) viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
                try { repository.clear() }
                catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { auth(error = "本地图书馆数据未完全清除，请重试") }
            }
            return
        }
        if (entry.availability.value is ModuleAvailability.Maintenance || repository?.access?.value?.clearing == true) {
            if (event == LibraryUiEvent.LoadInitial) started = true
            return
        }
        if (event == LibraryUiEvent.RefreshReminderPlan) {
            reminders.value = LibraryReminderPlanner.plan(screen.value, nowMillis())
            return
        }
        if (mutation is LibraryMutationState.Submitting && event != LibraryUiEvent.CloseHallSeatMap) return
        when (event) {
            is LibraryUiEvent.ReserveSeat, is LibraryUiEvent.QuickReserveFavoriteSeat,
            LibraryUiEvent.CancelReservation, is LibraryUiEvent.HoldSeatAway, LibraryUiEvent.ReleaseSeat -> submit(event)
            LibraryUiEvent.LoadInitial -> if (!started) {
                started = true
                refresh(initial = true)
            }
            LibraryUiEvent.Refresh, LibraryUiEvent.Retry -> {
                started = true
                refresh(initial = false)
            }
            is LibraryUiEvent.ImportSessionCredential -> {
                reset()
                started = true
                auth(error = libraryImportError(event.rawInput.isBlank()))
            }
            is LibraryUiEvent.DebugSetState -> if (repository == null) {
                started = true
                reset()
                debug(event.preset)
            }
            else -> if (screen.value is LibraryUiState.Content) handleContent(event)
        }
    }

    private fun handleContent(event: LibraryUiEvent) {
        when (event) {
            LibraryUiEvent.DismissMutationFeedback -> mutation = LibraryMutationState.Idle
            is LibraryUiEvent.ToggleFavoriteSeat -> {
                val candidate = liveCell(event.libId, event.seatKey)?.let { cell ->
                    val hall = requireNotNull(openHall)
                    FavoriteLibrarySeat(hall.libId, hall.name, hall.floor, cell.key, cell.name, cell.hasPower, cell.nearWindow)
                }
                if (repository == null) seats = seats.toggle(event.libId, event.seatKey, candidate)
                else return savePreference(repository) { owner ->
                    val next = repository.toggleSeat(owner, event.libId, event.seatKey, candidate)
                    if (owner == repository.access.value) seats = next
                }
            }
            is LibraryUiEvent.UpdateReminderSettings -> {
                val next = LibraryReminderSettings(event.enabled, event.leadMinutesBeforeDeadline).sanitized()
                if (repository == null) settings = next
                else return savePreference(repository) { owner ->
                    repository.saveSettings(owner, next)
                    if (owner == repository.access.value) settings = next
                }
            }
            is LibraryUiEvent.SelectFloor -> floor = event.floor
            is LibraryUiEvent.ToggleOnlyOpenHalls -> onlyOpen = event.enabled
            is LibraryUiEvent.UpdateSearchQuery -> search = event.query
            LibraryUiEvent.ClearFilters -> {
                floor = ""
                onlyOpen = false
                search = ""
            }
            is LibraryUiEvent.ToggleFavoriteHall -> {
                val id = event.libId
                if (overview?.summary?.halls?.any { it.libId == id } != true) return
                if (repository == null) favorites = if (id in favorites) favorites - id else favorites + id
                else {
                    val owner = repository.access.value
                    viewModelScope.launch {
                        try {
                            val ids = repository.favorites(owner, id)
                            if (owner == repository.access.value) favorites = ids
                        } catch (cancel: CancellationException) { throw cancel }
                        catch (_: Exception) { warning = "收藏未保存，请重试" }
                        render()
                    }
                    return
                }
            }
            is LibraryUiEvent.OpenHallSeatMap -> {
                val hall = overview?.summary?.halls?.find { it.libId == event.libId } ?: return
                openMap(hall)
                return
            }
            LibraryUiEvent.RefreshSeatMap -> return openMap(openHall ?: return)
            LibraryUiEvent.CloseHallSeatMap -> closeMap()
            is LibraryUiEvent.SelectSeat -> {
                val map = seatMap as? LibrarySeatMapUiState.Content ?: return
                if (event.seatKey != null && map.layout.seats.none {
                        it.key == event.seatKey && it.cellKind == LibraryCellKind.SEAT
                    }) return
                seatMap = map.copy(selectedSeatKey = event.seatKey)
            }
            else -> return
        }
        render()
    }

    private fun liveCell(id: Int, key: String): LibrarySeatCell? {
        val map = seatMap as? LibrarySeatMapUiState.Content ?: return null
        if (map.fromCache || map.isRefreshing || map.hall.libId != id) return null
        return map.layout.seats.find { it.cellKind == LibraryCellKind.SEAT && it.key == key }
    }

    private fun savePreference(repo: LibraryRepository, save: suspend (LibraryAccessChange) -> Unit) {
        val owner = repo.access.value
        viewModelScope.launch {
            try { preferences.withLock { save(owner) } }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { warning = "图书馆偏好未保存，请重试" }
            if (owner == repo.access.value) render()
        }
    }

    private fun submit(input: LibraryUiEvent) {
        if (!authorized) {
            if (screen.value !is LibraryUiState.AuthRequired) {
                reset()
                auth(expired = repository?.access?.value?.expired == true)
            }
            return
        }
        val data = overview ?: return
        if (screen.value !is LibraryUiState.Content || refreshing) return
        val event = if (input is LibraryUiEvent.QuickReserveFavoriteSeat) {
            if (seats.none { it.libId == input.libId && it.seatKey == input.seatKey }) return
            LibraryUiEvent.ReserveSeat(input.libId, input.seatKey, input.mode)
        } else input
        val action = when (event) {
            is LibraryUiEvent.ReserveSeat -> LibraryMutationAction.RESERVE_SEAT
            LibraryUiEvent.CancelReservation -> LibraryMutationAction.CANCEL_RESERVATION
            is LibraryUiEvent.HoldSeatAway -> LibraryMutationAction.HOLD_SEAT_AWAY
            LibraryUiEvent.ReleaseSeat -> LibraryMutationAction.RELEASE_SEAT
            else -> return
        }
        val invalid = validate(input, event, data)
        if (invalid != null) {
            mutation = LibraryMutationState.Failed(action, invalid)
            return render()
        }
        val repo = repository
        if (repo != null && !repo.mutationLock.tryLock()) return
        mutation = LibraryMutationState.Submitting(action)
        render()
        submission = viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            val owner = repo?.access?.value
            var confirmed = false
            try {
                if (repo == null) {
                    overview = LibraryFixtures.submit(data, event, nowMillis())
                    openHall?.let { openMap(it) }
                } else {
                    requireNotNull(owner)
                    repo.submit(owner, event, data.reservation)
                    confirmed = true
                    syncAfterWrite(repo, owner)
                    ensureActive()
                    if (owner != repo.access.value) return@launch
                }
                mutation = LibraryMutationState.Succeeded(action, when (action) {
                    LibraryMutationAction.RESERVE_SEAT -> "选座成功，请按时到馆签到"
                    LibraryMutationAction.CANCEL_RESERVATION -> "已取消预约"
                    LibraryMutationAction.HOLD_SEAT_AWAY -> "已暂离，请按时返回"
                    LibraryMutationAction.RELEASE_SEAT -> "已退座"
                })
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                if (owner != repo?.access?.value) return@launch
                val error = (failure as? LibraryActionFailure)?.reason ?: failure.domain().actionError()
                if (error is LibraryActionError.SessionExpired && repo != null) {
                    expire(repo, requireNotNull(owner))
                    return@launch
                }
                if (confirmed) {
                    closeMap()
                    overview = data.copy(reservation = null)
                    cached = true
                    warning = "操作已获确认，但同步失败，请刷新核对本人预约"
                }
                mutation = LibraryMutationState.Failed(action, error)
            } finally {
                repo?.mutationLock?.unlock()
            }
            render()
        }
    }

    private fun validate(
        input: LibraryUiEvent, event: LibraryUiEvent, data: LibraryOverview,
    ): LibraryActionError? {
        if (cached) return DomainError.NetworkUnavailable.actionError()
        val current = data.reservation
        if (event is LibraryUiEvent.ReserveSeat) {
            val hall = data.summary.halls.find { it.libId == event.libId }
            return when {
                current != null -> LibraryActionError.AlreadyHasReservation("已有生效预约，请先取消或退座")
                hall == null || !hall.isOpen && event.mode == LibraryReserveMode.TODAY ->
                    LibraryActionError.HallClosed("场馆未开放或已闭馆")
                event.seatKey.isBlank() || input is LibraryUiEvent.ReserveSeat && openHall != null &&
                    liveCell(event.libId, event.seatKey)?.seatStatus != LibrarySeatStatus.AVAILABLE ->
                    LibraryActionError.SeatAlreadyTaken("请从实时座位图选择可用座位")
                else -> null
            }
        }
        val allowed = when (event) {
            LibraryUiEvent.CancelReservation -> current?.canCancel
            LibraryUiEvent.ReleaseSeat -> current?.canRelease
            is LibraryUiEvent.HoldSeatAway -> current?.canHoldAway
            else -> false
        }
        return if (allowed == true) null else LibraryActionError.NetworkOrServer(
            DomainError.Unknown("预约状态不符"), "当前预约状态不允许该操作，请刷新核对",
        )
    }

    private suspend fun syncAfterWrite(repo: LibraryRepository, owner: LibraryAccessChange) {
        mapLoad?.cancel()
        val live = repo.overview(owner)
        currentCoroutineContext().ensureActive()
        if (owner != repo.access.value) return
        applyOverview(live, repo, owner)
        val id = openHall?.libId ?: return
        val hall = live.summary.halls.find { it.libId == id } ?: return closeMap()
        seatMap = null
        openMap(hall)
        mapLoad?.join()
    }

    private fun refresh(initial: Boolean) {
        val repo = repository ?: return if (overview == null) debug(LibraryDebugPreset.CONTENT) else render()
        mutation = LibraryMutationState.Idle
        val owner = repo.access.value
        load?.cancel()
        closeMap()
        refreshing = true
        warning = null
        if (overview == null) publish(LibraryUiState.Loading) else render()
        load = viewModelScope.launch {
            try {
                val local = repo.local(owner)
                if (owner != repo.access.value) return@launch
                favorites = local.favoriteIds
                seats = local.favoriteSeats
                settings = local.reminders
                authorized = local.authorized
                val until = local.previousAccess?.toLongOrNull()
                if (initial && (local.previousAccess == "expired" || until != null && until <= nowMillis())) {
                    authorized = false
                    auth(expired = true, previous = local.overview)
                    return@launch
                }
                if (initial && local.previousAccess == null && !authorized) {
                    auth(previous = local.overview)
                    return@launch
                }
                if (overview == null && local.overview != null && local.previousAccess != "expired" &&
                    (until == null || until > nowMillis())) {
                    overview = LibraryOverview(local.overview, null, LibrarySessionInfo(until,
                        until != null && until - nowMillis() <= 900_000))
                    cached = true
                    render()
                }
                val live = repo.overview(owner)
                if (owner != repo.access.value) return@launch
                applyOverview(live, repo, owner)
                render()
            } catch (cancel: CancellationException) { throw cancel }
            catch (failure: Exception) {
                if (owner != repo.access.value) return@launch
                val error = failure.domain()
                refreshing = false
                when {
                    error is DomainError.AuthExpired -> expire(repo, owner)
                    overview != null && error.canUseCache() -> {
                        overview = overview?.copy(reservation = null)
                        cached = true
                        warning = "${error.message()}，仅显示上次场馆统计，无法确认本人预约"
                        render()
                    }
                    else -> {
                        overview = null
                        publish(LibraryUiState.Error(error, error.message()))
                    }
                }
            }
        }
    }

    private fun applyOverview(live: LibraryOverview, repo: LibraryRepository, owner: LibraryAccessChange) {
        overview = live
        cached = false
        refreshing = false
        warning = null
        expiry?.cancel()
        live.sessionInfo.expiresAtEpochMillis?.let { deadline ->
            expiry = viewModelScope.launch {
                delay((deadline - nowMillis() - 900_000).coerceAtLeast(0))
                overview = overview?.copy(sessionInfo = LibrarySessionInfo(deadline, true))
                render()
                delay((deadline - nowMillis()).coerceAtLeast(0))
                expire(repo, owner)
            }
        }
    }

    private suspend fun expire(repo: LibraryRepository, owner: LibraryAccessChange) {
        try { repo.expire(owner) }
        catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) {
            reset()
            auth(expired = true, error = "授权已失效，本地状态保存失败")
        }
    }

    private fun openMap(hall: LibraryHallSummary) {
        val prior = (seatMap as? LibrarySeatMapUiState.Content)?.takeIf { it.hall.libId == hall.libId }
        closeMap()
        openHall = hall
        if (!hall.isOpen) {
            seatMap = LibrarySeatMapUiState.Error(hall, DomainError.Unknown("场馆已闭馆"), "场馆已闭馆", false)
            return render()
        }
        val repo = repository
        if (repo == null) {
            seatMap = LibrarySeatMapUiState.Content(hall, LibraryFixtures.layout(hall.libId, overview?.reservation), null, nowMillis(), false, false)
            return render()
        }
        val owner = repo.access.value
        seatMap = prior?.copy(isRefreshing = true) ?: LibrarySeatMapUiState.Loading(hall)
        render()
        mapLoad = viewModelScope.launch {
            var previous: LibraryMapSnapshot? = null
            try {
                previous = repo.cachedMap(owner, hall.libId)
                if (previous != null && prior == null) {
                    seatMap = LibrarySeatMapUiState.Content(hall, previous.layout, null, previous.time, true, true)
                    render()
                }
                val mine = overview?.reservation?.takeIf { it.libId == hall.libId }?.seatKey
                val live = repo.layout(owner, hall.libId, mine)
                if (owner != repo.access.value || openHall != hall) return@launch
                val selected = prior?.selectedSeatKey?.takeIf { key -> live.layout.seats.any { it.key == key } }
                seatMap = LibrarySeatMapUiState.Content(hall, live.layout, selected, live.time, false, false)
            } catch (cancel: CancellationException) { throw cancel }
            catch (failure: Exception) {
                if (owner != repo.access.value || openHall != hall) return@launch
                val error = failure.domain()
                if (error is DomainError.AuthExpired) {
                    expire(repo, owner)
                    return@launch
                }
                seatMap = if (previous != null && error.canUseCache()) {
                    LibrarySeatMapUiState.Content(hall, previous.layout, null, previous.time, true, false)
                } else LibrarySeatMapUiState.Error(hall, error, error.message())
            }
            render()
        }
    }

    private fun render() {
        val data = overview ?: return
        val all = data.summary.halls
        if (all.isEmpty() && data.reservation == null) {
            publish(LibraryUiState.Empty("暂无场馆", "图书馆尚未提供可查询的场馆", data.summary.updatedAtEpochMillis, cached))
            return
        }
        val halls = all.filter {
            (floor.isEmpty() || it.floor == floor) && (!onlyOpen || it.isOpen) &&
                (it.name.contains(search.trim(), true) || it.floor.contains(search.trim(), true))
        }.sortedWith(compareByDescending<LibraryHallSummary> { it.isOpen }
            .thenByDescending { it.libId in favorites }.thenByDescending { it.seatsAvailable }.thenBy { it.name })
        val open = all.filter { it.isOpen }
        val overall = LibraryCrowdingEstimator.overall(all)
        publish(LibraryUiState.Content(
            halls, all.size, open.size, open.sumOf { it.seatsAvailable }, open.sumOf { it.seatsTotal },
            overall, data.reservation, all.map { it.floor }.filter { it.isNotBlank() }.distinct().sorted(),
            floor, onlyOpen, favorites, search, data.sessionInfo, seatMap,
            dataSourceLabel = if (repository == null) "预览示例" else if (cached) "我去图书馆（traceint）缓存" else "我去图书馆（traceint）实时数据",
            crowdingDisclaimer = if (cached) "上次查询的预约区统计，当前余量和自由座位请以现场为准。" else overall.confidenceNote,
            updatedAtEpochMillis = data.summary.updatedAtEpochMillis, fromCache = cached, isRefreshing = refreshing,
            inlineWarning = warning, favoriteSeats = seats, mutationState = mutation, reminderSettings = settings,
        ))
    }

    private fun debug(preset: LibraryDebugPreset) {
        when (preset) {
            LibraryDebugPreset.LOADING -> publish(LibraryUiState.Loading)
            LibraryDebugPreset.AUTH_REQUIRED -> auth()
            LibraryDebugPreset.AUTH_EXPIRED -> auth(expired = true)
            LibraryDebugPreset.MAINTENANCE -> publish(LibraryUiState.Maintenance(MaintenanceNotice("维护中", "请稍后重试", null)))
            LibraryDebugPreset.EMPTY -> publish(LibraryUiState.Empty("暂无场馆", "请稍后重试"))
            LibraryDebugPreset.ERROR -> publish(LibraryUiState.Error(DomainError.Timeout, DomainError.Timeout.message()))
            LibraryDebugPreset.RESERVED_PENDING_CHECKIN, LibraryDebugPreset.CHECKED_IN, LibraryDebugPreset.AWAY,
            LibraryDebugPreset.CONTENT, LibraryDebugPreset.SEAT_MAP -> {
                overview = LibraryFixtures.overview(nowMillis(), preset)
                render()
                if (preset == LibraryDebugPreset.SEAT_MAP) openMap(requireNotNull(overview).summary.halls.first())
            }
        }
    }
}
