package com.ujsbox.feature.academic

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ujsbox.core.common.DomainError
import com.ujsbox.schoolauth.CAMPUS_SESSION_EXPIRED_NOTICE
import com.ujsbox.schoolauth.CampusAuthSessionState
import com.ujsbox.schoolauth.CampusFailure
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.*
import kotlin.time.Clock

class EmptyClassroomViewModel internal constructor(
    private val repository: DefaultEmptyClassroomRepository?, scope: CoroutineScope,
) : ViewModel(scope) {
    constructor(repository: DefaultEmptyClassroomRepository?) :
        this(repository, CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate))
    constructor() : this(null)

    private val screen = MutableStateFlow<EmptyClassroomUiState>(EmptyClassroomUiState.Loading)
    val state: StateFlow<EmptyClassroomUiState> = screen.asStateFlow()
    private val summary = MutableStateFlow(EmptyClassroomHeadline())
    val headline: StateFlow<EmptyClassroomHeadline> = summary.asStateFlow()

    private fun today() = UjsAcademicCalendar.currentShanghaiDate()
    private fun defaults() = classroomFilter(today(), UjsClassSchedule.currentShanghaiMinuteOfDay())
    private var filter = defaults()
    private var snapshot: ClassroomSnapshot? = null
    private var cached = false
    private var refreshing = false
    private var account: String? = null
    private var started = false
    private var load: Job? = null
    private var studyLoad: Job? = null
    private var studyDay: StudyRecommendationEngine? = null
    private val favoriteLock = Mutex()

    /** Native callers send events on the main thread. No background query until LoadInitial. */
    fun onEvent(event: EmptyClassroomUiEvent) {
        if (event is EmptyClassroomUiEvent.DebugSetState) {
            if (repository == null) debug(event.preset)
            return
        }
        if (!started) {
            started = true
            if (repository != null) {
                observe(repository)
                return
            }
        }
        if (repository != null && (account == null || repository.cacheScope.value != account)) {
            if (event == EmptyClassroomUiEvent.Retry || event == EmptyClassroomUiEvent.Refresh) reset(repository.cacheScope.value)
            return
        }
        when (event) {
            EmptyClassroomUiEvent.LoadInitial -> if (repository == null) debug(EmptyClassroomDebugPreset.CONTENT)
            EmptyClassroomUiEvent.Refresh, EmptyClassroomUiEvent.Retry, EmptyClassroomUiEvent.RetryAfterVpnConflict ->
                query(filter, refresh = true)
            EmptyClassroomUiEvent.IgnoreVpnConflictAndRetry -> query(filter, ignore = true, refresh = true)
            is EmptyClassroomUiEvent.SelectQuickDay -> if (event.dayOffset in 0..2) {
                selectDate(today().plus(event.dayOffset, DateTimeUnit.DAY))
            }
            is EmptyClassroomUiEvent.SelectDate -> {
                val date = LocalDate.parseOrNull(event.dateIso)
                if (date == null || date.year !in 1901..9998) {
                    load?.cancel()
                    fail(DomainError.ParseFailure("日期无效，请使用 YYYY-MM-DD 格式"))
                } else selectDate(date)
            }
            is EmptyClassroomUiEvent.SelectPreset -> {
                val preset = defaults().presets.find { it.id == event.presetId } ?: return
                query(filter.copy(activePresetId = preset.id, selectedPeriods = preset.periods))
            }
            is EmptyClassroomUiEvent.TogglePeriod -> {
                if (event.period !in 1..11) return
                val old = filter.selectedPeriods
                val periods = if (event.period in old) old - event.period else old + event.period
                if (periods.isNotEmpty()) query(filter.copy(selectedPeriods = periods.sorted(), activePresetId = null))
            }
            is EmptyClassroomUiEvent.SelectCampus -> {
                if (event.campusId.isNotEmpty() && filter.campuses.none { it.id == event.campusId }) return
                query(filter.copy(selectedCampusId = event.campusId, selectedBuildingId = "", buildings = emptyList()))
            }
            is EmptyClassroomUiEvent.SelectBuilding -> {
                if (event.buildingId.isNotEmpty() && filter.buildings.none { it.id == event.buildingId }) return
                val next = filter.copy(selectedBuildingId = event.buildingId)
                if (cached || repository == null) local(next) else query(next)
            }
            is EmptyClassroomUiEvent.ToggleFavoriteBuilding -> toggleFavorite(event.buildingId)
            is EmptyClassroomUiEvent.ToggleOnlyFavorites -> local(filter.copy(onlyFavoriteBuildings = event.enabled))
            is EmptyClassroomUiEvent.UpdateSearchQuery -> local(filter.copy(searchQuery = event.query))
            is EmptyClassroomUiEvent.SelectMinCapacity -> local(filter.copy(minCapacity = event.minCapacity?.takeIf { it > 0 }))
            EmptyClassroomUiEvent.ClearFilters -> {
                val next = filter.copy(selectedBuildingId = "", onlyFavoriteBuildings = false, searchQuery = "", minCapacity = null)
                if (filter.selectedBuildingId.isNotEmpty() && !cached && repository != null) query(next) else local(next)
            }
            EmptyClassroomUiEvent.ApplyScheduleGapFilter -> {
                val gap = when (val current = screen.value) {
                    is EmptyClassroomUiState.Content -> current.recommendation
                    is EmptyClassroomUiState.Empty -> current.recommendation
                    else -> null
                } ?: return
                if (gap.suggestedPeriods.isEmpty()) return
                query(filter.copy(
                    selectedDateIso = gap.dateIso, selectedPeriods = gap.suggestedPeriods, activePresetId = null,
                    selectedBuildingId = "", onlyFavoriteBuildings = false, searchQuery = "", minCapacity = null,
                ))
            }
            is EmptyClassroomUiEvent.DebugSetState -> Unit
        }
    }

    private fun observe(repo: DefaultEmptyClassroomRepository) {
        viewModelScope.launch {
            try {
                val scopes = withContext(Dispatchers.Default) { repo.cacheScope }
                var initialized = false
                combine(scopes, repo.sessionState) { scope, session -> scope to session }.distinctUntilChanged()
                    .collect { (scope, session) ->
                        if (scope != scopes.value || session != repo.sessionState.value) return@collect
                        if (!initialized || scope != account) {
                            initialized = true
                            reset(scope)
                        } else if (scope != null && load?.isActive != true) {
                            if (session == CampusAuthSessionState.Authenticated) query(filter, refresh = true)
                            else if (snapshot != null && screen.value !is EmptyClassroomUiState.VpnConflict) {
                                cached = true
                                snapshot = snapshot?.copy(warning = if (session == CampusAuthSessionState.Expired)
                                    "当前显示缓存。$CAMPUS_SESSION_EXPIRED_NOTICE" else "请重新登录统一身份认证，当前显示缓存")
                                render()
                            }
                        }
                    }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { fail(DomainError.Unknown("无法读取本机校园会话")) }
        }
    }

    private fun reset(scope: String?) {
        load?.cancel()
        clearStudyDay()
        account = scope
        filter = defaults()
        snapshot = null
        cached = false
        loading()
        if (scope == null) fail(DomainError.AuthExpired("请先登录统一身份认证"))
        else query(filter, initial = true)
    }

    private fun selectDate(date: LocalDate) {
        val term = AcademicTerm.current(date)
        query(filter.forCalendar(date, today(), term, UjsAcademicCalendar.defaultConfigFor(term)))
    }

    private fun query(
        next: EmptyClassroomFilterState, initial: Boolean = false, ignore: Boolean = false, refresh: Boolean = false,
    ) {
        load?.cancel()
        clearStudyDay()
        val presets = defaults().presets
        filter = next.copy(presets = presets, selectedPeriods = if (next.activePresetId == "now")
            presets.first().periods else next.selectedPeriods)
        val repo = repository ?: return debug(EmptyClassroomDebugPreset.CONTENT)
        val scope = account ?: return
        if (!refresh || snapshot?.filter?.selectedPeriods != filter.selectedPeriods) snapshot = null
        refreshing = true
        if (snapshot == null) loading() else render()
        load = viewModelScope.launch {
            try {
                if (initial) {
                    val favorites = repo.favorites(scope)
                    val previous = repo.last(scope)
                    if (repo.cacheScope.value != scope) return@launch
                    filter = filter.copy(favoriteBuildingIds = favorites)
                    if (previous != null) {
                        snapshot = previous
                        filter = previous.filter.copy(favoriteBuildingIds = favorites, presets = presets,
                            dayOffsetOrCustom = today().daysUntil(LocalDate.parse(previous.filter.selectedDateIso)).takeIf { it in 0..2 })
                        cached = true
                        renderWithStudyDay(repo, scope)
                    }
                    if (repo.sessionState.value != CampusAuthSessionState.Authenticated) {
                        throw CampusFailure(DomainError.AuthExpired(if (repo.sessionState.value == CampusAuthSessionState.Expired)
                            CAMPUS_SESSION_EXPIRED_NOTICE else "请重新登录统一身份认证"))
                    }
                }
                val requested = if (initial && filter.dayOffsetOrCustom != 0)
                    defaults().copy(favoriteBuildingIds = filter.favoriteBuildingIds) else filter
                val current = if (requested.activePresetId == "now") requested.copy(selectedPeriods = presets.first().periods) else requested
                val data = repo.refresh(scope, current, ignore)
                if (repo.cacheScope.value != scope) return@launch
                snapshot = data
                filter = data.filter.copy(
                    searchQuery = filter.searchQuery, minCapacity = filter.minCapacity,
                    onlyFavoriteBuildings = filter.onlyFavoriteBuildings, favoriteBuildingIds = filter.favoriteBuildingIds,
                )
                cached = false
                refreshing = false
                renderWithStudyDay(repo, scope)
            } catch (cancel: CancellationException) { throw cancel }
            catch (failure: Exception) {
                if (repo.cacheScope.value != scope) return@launch
                val error = (failure as? CampusFailure)?.error ?: DomainError.Unknown("无法读取空闲教室")
                refreshing = false
                val offline = initial && repo.sessionState.value != CampusAuthSessionState.Authenticated
                if (snapshot != null && error !is DomainError.VpnConflict && (offline || error !is DomainError.AuthExpired)) {
                    cached = true
                    snapshot = snapshot?.copy(warning = "当前显示缓存。${message(error)}")
                    renderWithStudyDay(repo, scope)
                } else fail(error)
            }
        }
    }

    private fun toggleFavorite(id: String) {
        val old = filter.favoriteBuildingIds
        if (id !in old && filter.buildings.none { it.id == id }) return
        val ids = if (id in old) old - id else old + id
        local(filter.copy(favoriteBuildingIds = ids))
        val repo = repository ?: return
        val scope = account ?: return
        viewModelScope.launch {
            try {
                favoriteLock.withLock { repo.saveFavorites(scope, ids) }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) {
                if (scope == repo.cacheScope.value && ids == filter.favoriteBuildingIds) {
                    snapshot = snapshot?.copy(warning = "收藏未保存，请重试")
                    local(filter.copy(favoriteBuildingIds = old))
                }
            }
        }
    }

    private fun local(next: EmptyClassroomFilterState) {
        filter = next
        if (snapshot != null && (screen.value is EmptyClassroomUiState.Content || screen.value is EmptyClassroomUiState.Empty)) render()
    }

    private fun clearStudyDay() {
        studyLoad?.cancel()
        studyLoad = null
        studyDay = null
    }

    private fun renderWithStudyDay(repo: DefaultEmptyClassroomRepository, scope: String) {
        clearStudyDay()
        val data = snapshot ?: return
        render()
        studyLoad = viewModelScope.launch {
            val result = try {
                repo.studyDay(scope, data)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                StudyRecommendationEngine.missing(LocalDate.parse(data.filter.selectedDateIso), failed = true)
            }
            ensureActive()
            if (account != scope || repo.cacheScope.value != scope || snapshot?.filter != data.filter) return@launch
            studyDay = result
            render()
        }
    }

    private fun render() {
        if (repository != null && account != repository.cacheScope.value) return
        val data = snapshot ?: return
        val favorites = filter.favoriteBuildingIds
        val search = filter.searchQuery.trim()
        val selectedBuilding = filter.buildings.find { it.id == filter.selectedBuildingId }
        val rooms = data.rooms.filter {
            (filter.selectedBuildingId.isEmpty() || it.buildingId == filter.selectedBuildingId ||
                it.buildingName == selectedBuilding?.name && it.buildingId == it.buildingName.filterNot(Char::isWhitespace)) &&
                (filter.selectedCampusId.isEmpty() || it.campusId == filter.selectedCampusId) &&
                (!filter.onlyFavoriteBuildings || it.buildingId in favorites) &&
                (it.capacity ?: 0) >= (filter.minCapacity ?: 0) &&
                (it.name.contains(search, true) || it.buildingName.contains(search, true) || it.roomType.orEmpty().contains(search, true))
        }.sortedWith(compareByDescending<EmptyClassroomItem> { it.buildingId in favorites }
            .thenByDescending { it.freeUntilPeriod }.thenByDescending { it.capacity }.thenBy { it.name })
        val periods = filter.selectedPeriods
        val label = if (periods.size > 1 && periods.last() - periods.first() + 1 == periods.size)
            "${periods.first()}-${periods.last()}" else periods.joinToString("、")
        val top = rooms.groupingBy { it.buildingName }.eachCount().maxByOrNull { it.value }
        val recommendation = studyDay?.recommend(filter, rooms, data.probed, if (repository == null)
            UjsClassSchedule.epochSeconds(LocalDate.parse(filter.selectedDateIso), 9 * 60 + 40)
            else Clock.System.now().epochSeconds)
        summary.value = EmptyClassroomHeadline(
            rooms.size.takeIf { data.updated != null }, "第 $label 节", top?.let { "${it.key} ${it.value} 间" },
            data.updated, cached, data.updated != null,
            recommendationHint = recommendation?.takeIf { data.updated != null }?.headlineHint(),
        )
        screen.value = if (rooms.isEmpty()) {
            val reason = when {
                filter.isHolidayDayOff -> "校历标记为休息日，暂无可核对的教学安排"
                filter.selectedWeek == null -> "日期不在当前学期内，请检查校历或更换日期"
                else -> "请尝试其他节次或放宽筛选条件"
            }
            EmptyClassroomUiState.Empty("暂无匹配教室", reason, filter, data.updated, cached, recommendation)
        } else EmptyClassroomUiState.Content(
            filter, rooms, rooms.size, data.rooms.size, updatedAtEpochMillis = data.updated,
            fromCache = cached, isRefreshing = refreshing, availabilityProbed = data.probed, inlineWarning = data.warning,
            recommendation = recommendation,
        )
    }

    private fun loading() {
        summary.value = EmptyClassroomHeadline()
        screen.value = EmptyClassroomUiState.Loading
    }

    private fun message(error: DomainError) = when (error) {
        DomainError.Timeout -> "查询超时，请重试"
        DomainError.NetworkUnavailable -> "网络不可用，请检查网络"
        is DomainError.AuthExpired -> error.userMessage
        is DomainError.ParseFailure -> error.userMessage
        is DomainError.HttpFailure -> error.userMessage
        else -> "无法查询空闲教室，请稍后重试"
    }

    private fun fail(error: DomainError) {
        clearStudyDay()
        summary.value = EmptyClassroomHeadline()
        screen.value = if (error is DomainError.VpnConflict) EmptyClassroomUiState.VpnConflict(error, filter)
            else EmptyClassroomUiState.Error(error, message(error), filter = filter)
    }

    private fun debug(preset: EmptyClassroomDebugPreset) {
        started = true
        when (preset) {
            EmptyClassroomDebugPreset.LOADING -> loading()
            EmptyClassroomDebugPreset.ERROR -> fail(DomainError.NetworkUnavailable)
            EmptyClassroomDebugPreset.VPN_CONFLICT -> fail(DomainError.VpnConflict("请检查校园网或 VPN", true))
            EmptyClassroomDebugPreset.EMPTY, EmptyClassroomDebugPreset.CONTENT -> {
                studyDay = StudyRecommendationEngine.preview(LocalDate.parse(filter.selectedDateIso))
                val month = LocalDate.parse(filter.selectedDateIso).month.number
                val last = filter.selectedPeriods.max()
                val blocks = remainingClassroomPeriods(last)
                fun room(name: String, size: Int, count: Int): EmptyClassroomItem {
                    val building = requireNotNull(UjsClassSchedule.buildingZone(name))
                    return EmptyClassroomItem(name, name, "本部", "main", building, building, 2, size, "多媒体教室",
                        last, null, null, false, "").withAvailability(month, blocks,
                        blocks.indices.map { if (it < count) setOf(name) else emptySet() })
                }
                val rooms = listOf(room("三山楼201", 80, 4), room("三山楼202", 60, 1), room("三江楼203", 120, 0))
                filter = filter.copy(campuses = listOf(ClassroomFilterOption("main", "本部")),
                    buildings = rooms.map { ClassroomFilterOption(it.buildingId, it.buildingName) }.distinct())
                snapshot = ClassroomSnapshot(filter, if (preset == EmptyClassroomDebugPreset.EMPTY) emptyList() else rooms,
                    Clock.System.now().toEpochMilliseconds(), true)
                render()
            }
        }
    }
}
