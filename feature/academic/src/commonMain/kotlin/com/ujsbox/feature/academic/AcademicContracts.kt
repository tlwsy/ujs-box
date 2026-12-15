package com.ujsbox.feature.academic

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ujsbox.core.common.*
import com.ujsbox.schoolauth.CampusAuthSessionState
import com.ujsbox.schoolauth.CampusFailure
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.random.Random
import kotlin.time.Clock

class AcademicModuleEntry(config: RemoteConfigStore) : CampusModuleEntry {
    override val id = ModuleId.ACADEMIC
    override val availability = config.availabilityFor(id)
}
sealed interface AcademicUiState {
    data object Loading : AcademicUiState
    data object Empty : AcademicUiState
    data class Error(val error: DomainError) : AcademicUiState
    data class VpnConflict(val error: DomainError.VpnConflict) : AcademicUiState
    data class Content(val selectedWeek: Int, val courses: List<CourseBlockSummary>,
        val activeTab: AcademicTab = AcademicTab.TIMETABLE, val termLabel: String = "",
        val grades: List<GradeItem> = emptyList(), val exams: List<ExamItem> = emptyList(),
        val isOfflineCached: Boolean = false, val inlineNotice: String? = null,
        val currentRealWeek: Int? = null,
        val calendarState: CalendarCalibrationState? = null,
        val renderedWeek: RenderedWeekTimetable? = null,
        val todaySummary: TodayScheduleSummary? = null,
        val displayPrefs: TimetableDisplayPrefs = TimetableDisplayPrefs(),
        val selectedTerm: AcademicTerm = AcademicTerm.current(),
        val reminderSettings: CourseReminderSettings = CourseReminderSettings(),
        val overlay: TimetableOverlayStoreData = TimetableOverlayStoreData(),
        val effectiveHolidaySwaps: List<HolidaySwapRule> = emptyList(),
        val friendTimetables: List<SharedTimetable> = emptyList(),
        val isRefreshing: Boolean = false,
        val needsReauth: Boolean = false,
        val cachedAtEpochMillis: Long? = null,
    ) : AcademicUiState
}
enum class AcademicPreset { LOADING, EMPTY, ERROR, VPN_CONFLICT, CONTENT }
sealed interface AcademicUiEvent {
    data object Refresh : AcademicUiEvent
    data class DebugSetState(val preset: AcademicPreset) : AcademicUiEvent
    data object RetryAfterVpnConflict : AcademicUiEvent
    data object IgnoreVpnConflictAndRetry : AcademicUiEvent
    data class SelectWeek(val week: Int) : AcademicUiEvent
    data object JumpToToday : AcademicUiEvent
    data class CalibrateCurrentWeek(val week: Int) : AcademicUiEvent
    data class SetSemesterStartDate(val firstMondayIso: String) : AcademicUiEvent
    data object ResetCalendarCalibration : AcademicUiEvent
    data class UpdateDisplayPrefs(val prefs: TimetableDisplayPrefs) : AcademicUiEvent
    data class UpdateReminderSettings(val settings: CourseReminderSettings) : AcademicUiEvent
    data class SaveCustomCourse(val entry: CustomCourseEntry) : AcademicUiEvent
    data class DeleteCustomCourse(val id: String) : AcademicUiEvent
    data class UpsertCourseOverride(val rule: CourseOverrideRule) : AcademicUiEvent
    data class ClearCourseOverride(val targetCourseKey: String, val applyWeek: Int? = null,
        val clearAllWeeks: Boolean = false) : AcademicUiEvent
    data class SaveHolidaySwap(val rule: HolidaySwapRule) : AcademicUiEvent
    data class DeleteHolidaySwap(val dateIso: String) : AcademicUiEvent
    data class ToggleExamOverlay(val enabled: Boolean) : AcademicUiEvent
    data class ImportFriendTimetable(val shareCode: String, val nicknameOverride: String? = null) : AcademicUiEvent
    data class RemoveFriendTimetable(val id: String) : AcademicUiEvent
    data class RenameFriendTimetable(val id: String, val nickname: String) : AcademicUiEvent
    data object RefreshTimeOutputs : AcademicUiEvent
    data class SelectTab(val tab: AcademicTab) : AcademicUiEvent
    data class SelectTerm(val year: Int, val semesterCode: String) : AcademicUiEvent
}

private const val AUTH_EXPIRED_NOTICE = "校内认证已过期，当前显示本地缓存"
private const val INVALID_DATE = "日期无效，请使用 YYYY-MM-DD 格式"

class AcademicViewModel internal constructor(
    private val repository: AcademicRepository?,
    dispatcher: CoroutineDispatcher,
    private val nowEpochSeconds: () -> Long,
) : ViewModel(CoroutineScope(SupervisorJob() + dispatcher)) {
    internal constructor(repository: AcademicRepository?, nowEpochSeconds: () -> Long) :
        this(repository, Dispatchers.Main.immediate, nowEpochSeconds)
    constructor(repository: AcademicRepository?) : this(repository, { Clock.System.now().epochSeconds })
    constructor() : this(null)

    private val screen = MutableStateFlow<AcademicUiState>(AcademicUiState.Empty)
    val state: StateFlow<AcademicUiState> = screen.asStateFlow()
    private val widget = MutableStateFlow<TimetableWidgetSnapshot?>(null)
    val widgetSnapshot: StateFlow<TimetableWidgetSnapshot?> = widget.asStateFlow()
    private val plan = MutableStateFlow(CourseReminderPlan(ready = false, alerts = emptyList()))
    val reminderPlan: StateFlow<CourseReminderPlan> = plan.asStateFlow()

    private class TermSource(
        val label: String, val courses: List<CourseBlockSummary>, val calendar: TermCalendarConfig,
        val overlay: TimetableOverlayStoreData, val exams: List<ExamItem>, val prefs: TimetableDisplayPrefs,
    )
    private var overlay = TimetableOverlayStoreData()
    private var overlayLoaded = false
    private var friendTimetables = emptyList<SharedTimetable>()
    private var friendsLoaded = false
    private var debug = false
    private var activeTermSource: TermSource? = null
    private var reminderSettings = CourseReminderSettings()
    private var observedScopes: StateFlow<String?>? = null
    private var scopeConfirmed = false
    private var activeTab = AcademicTab.TIMETABLE
    private var term = AcademicTerm.current(UjsAcademicCalendar.currentShanghaiDate(nowEpochSeconds()))
    private var calendar = UjsAcademicCalendar.defaultConfigFor(term)
    private var prefs = TimetableDisplayPrefs()
    private var selectedWeek: Int? = null // null follows the real week until explicit navigation.
    private var settingsScope: String? = null
    private val settingsMutex = Mutex()
    private var load: Job? = null
    private var liveSyncedKey: Pair<String, AcademicTerm>? = null
    private var settingsLoaded = false

    init {
        if (repository != null) viewModelScope.launch {
            try {
                // The first scope read can touch the platform's encrypted storage.
                val scopes = withContext(Dispatchers.Default) { repository.cacheScope }
                observedScopes = scopes
                combine(scopes, repository.sessionState) { scope, auth -> scope to auth }
                    .distinctUntilChanged().collect { (scope, auth) ->
                        if (scopes.value != scope || repository.sessionState.value != auth) return@collect
                        // Session-only changes cannot refresh a missing profile or supersede its login prompt.
                        if (scope == null && scopeConfirmed && settingsScope == null) return@collect
                        // A manual sync can itself revalidate CAS. Do not cancel and replay that request.
                        if (scopeConfirmed && settingsScope == scope && load?.isActive == true &&
                            auth == CampusAuthSessionState.Authenticated) return@collect
                        if (auth != CampusAuthSessionState.Authenticated) liveSyncedKey = null
                        refresh(ignore = false, manual = false)
                    }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { screen.value = AcademicUiState.Error(DomainError.Unknown("无法读取本机校园会话")) }
        }
    }

    /** Native shells send intents on the main thread. Cache and HTTP work runs in the repository. */
    fun onEvent(event: AcademicUiEvent) {
        when (event) {
            AcademicUiEvent.Refresh, AcademicUiEvent.RetryAfterVpnConflict -> refresh(false)
            AcademicUiEvent.IgnoreVpnConflictAndRetry -> refresh(true)
            is AcademicUiEvent.SelectWeek -> {
                selectedWeek = event.week.coerceIn(1, 30)
                reproject()
            }
            AcademicUiEvent.JumpToToday -> {
                selectedWeek = null
                reproject()
            }
            is AcademicUiEvent.CalibrateCurrentWeek -> {
                val week = event.week.coerceIn(1, 30)
                val today = UjsAcademicCalendar.currentShanghaiDate(nowEpochSeconds())
                calibrate(UjsAcademicCalendar.calibrateFirstMondayFromCurrentWeek(week, today), maxOf(calendar.totalWeeks, week))
            }
            is AcademicUiEvent.SetSemesterStartDate -> {
                val monday = UjsAcademicCalendar.normalizeToMondayIso(event.firstMondayIso)
                if (monday == null) notice(INVALID_DATE) else calibrate(monday, calendar.totalWeeks)
            }
            AcademicUiEvent.ResetCalendarCalibration -> calibrate(null, calendar.totalWeeks)
            is AcademicUiEvent.UpdateDisplayPrefs -> updatePrefs(event.prefs)
            is AcademicUiEvent.ToggleExamOverlay -> updatePrefs(prefs.copy(showExamOverlay = event.enabled))
            is AcademicUiEvent.SaveCustomCourse -> saveCourse(event.entry)
            is AcademicUiEvent.DeleteCustomCourse -> edit(overlay.copy(
                customCourses = overlay.customCourses.filterNot { it.id == event.id },
            ))
            is AcademicUiEvent.UpsertCourseOverride -> {
                val rule = event.rule
                if (!rule.validKey()) return notice("课程标识或教学周无效")
                val other = overlay.courseOverrides.filterNot {
                    it.targetCourseKey == rule.targetCourseKey.trim() && it.applyWeek == rule.applyWeek
                }
                edit(overlay.copy(courseOverrides = other + listOfNotNull(rule.normalized())))
            }
            is AcademicUiEvent.ClearCourseOverride -> edit(overlay.copy(
                courseOverrides = overlay.courseOverrides.filterNot {
                    it.targetCourseKey == event.targetCourseKey.trim() && (event.clearAllWeeks || it.applyWeek == event.applyWeek)
                },
            ))
            is AcademicUiEvent.SaveHolidaySwap -> {
                if (strictDate(event.rule.dateIso) == null) return notice(INVALID_DATE)
                val rule = event.rule.normalized() ?: return notice("调休的星期或教学周无效")
                val other = overlay.customHolidaySwaps.filterNot { it.dateIso == rule.dateIso }
                edit(overlay.copy(customHolidaySwaps = (other + rule).sortedBy { it.dateIso }))
            }
            is AcademicUiEvent.DeleteHolidaySwap -> edit(overlay.copy(
                customHolidaySwaps = overlay.customHolidaySwaps.filterNot { it.dateIso == event.dateIso },
            ))
            is AcademicUiEvent.UpdateReminderSettings -> {
                val safe = event.settings.sanitized()
                reminderSettings = safe
                reproject(refreshOutputs = true)
                persist { repo, scope -> repo.writeReminderSettings(scope, safe) }
            }
            is AcademicUiEvent.ImportFriendTimetable -> importFriend(event)
            is AcademicUiEvent.RemoveFriendTimetable -> saveFriends(friendTimetables.filterNot { it.id == event.id })
            is AcademicUiEvent.RenameFriendTimetable -> {
                val name = event.nickname.cleanNickname()
                if (name.isBlank()) return notice("请输入好友昵称")
                saveFriends(friendTimetables.map { if (it.id == event.id) it.copy(nickname = name) else it })
            }
            AcademicUiEvent.RefreshTimeOutputs -> reproject(refreshOutputs = true)
            is AcademicUiEvent.SelectTab -> {
                activeTab = event.tab
                (screen.value as? AcademicUiState.Content)?.let { screen.value = it.copy(activeTab = activeTab) }
            }
            is AcademicUiEvent.SelectTerm -> {
                load?.cancel()
                val nextTerm = try { AcademicTerm.forSemester(event.year, event.semesterCode) }
                catch (_: IllegalArgumentException) {
                    screen.value = AcademicUiState.Error(DomainError.ParseFailure("无效的学年或学期")); return
                }
                if (nextTerm != term) {
                    term = nextTerm
                    selectedWeek = null
                    calendar = UjsAcademicCalendar.defaultConfigFor(term)
                    resetTermData()
                    screen.value = AcademicUiState.Empty
                }
                refresh(ignore = false, manual = false)
            }
            is AcademicUiEvent.DebugSetState -> {
                load?.cancel()
                resetTermData()
                screen.value = when (event.preset) {
                    AcademicPreset.EMPTY -> {
                        clearTimeOutputs()
                        AcademicUiState.Empty
                    }
                    AcademicPreset.LOADING -> AcademicUiState.Loading
                    AcademicPreset.ERROR -> AcademicUiState.Error(DomainError.NetworkUnavailable)
                    AcademicPreset.CONTENT -> {
                        selectedWeek = null
                        debug = true
                        overlayLoaded = true
                        friendsLoaded = true
                        val today = UjsAcademicCalendar.currentShanghaiDate(nowEpochSeconds())
                        val week = UjsAcademicCalendar.recommendedWeek(calendar, today)
                        val days = UjsAcademicCalendar.weekDaysFor(calendar, week, today)
                        val date = (days.firstOrNull { it.isToday } ?: days.first()).dateIso
                        val exam = ExamItem("demo", "示例考试", "$date(14:00-16:00)", "主楼 101", "08", term.displayLabel)
                        content(AcademicSnapshot(term, sampleCourses(), emptyList(), listOf(exam), 0L), false)
                    }
                    AcademicPreset.VPN_CONFLICT -> AcademicUiState.VpnConflict(DomainError.VpnConflict("校园服务暂不可达", true))
                }
            }
        }
    }

    private fun resetTermData() {
        liveSyncedKey = null
        settingsLoaded = false
        overlay = TimetableOverlayStoreData()
        overlayLoaded = false
        friendTimetables = emptyList()
        friendsLoaded = false
    }

    private fun importFriend(event: AcademicUiEvent.ImportFriendTimetable) {
        val imported = when (val result = TimetableShareCodec.decode(event.shareCode)) {
            is ShareDecodeResult.Failure -> return notice(result.message)
            is ShareDecodeResult.Success -> result.timetable
        }
        if (friendTimetables.size >= MAX_SAVED_FRIENDS) return notice("最多保存 $MAX_SAVED_FRIENDS 份好友课表，请先移除旧的再导入")
        val nickname = event.nicknameOverride?.cleanNickname().orEmpty().ifBlank { imported.nickname }
        val id = generateSequence { "friend:${Random.nextLong().toULong().toString(16)}" }
            .first { key -> friendTimetables.none { it.id == key } }
        val message = if (imported.termKey == UjsAcademicCalendar.termKeyFor(term)) null
            else "已导入「$nickname」（提示：该课表属于 ${imported.termLabel.ifBlank { imported.termKey }}）"
        saveFriends(friendTimetables + imported.copy(id = id, nickname = nickname), message)
    }

    private fun canEditLocal(state: AcademicUiState) = state is AcademicUiState.Content ||
        state is AcademicUiState.Empty || (state is AcademicUiState.Error && state.error is DomainError.AuthExpired)

    private fun saveFriends(next: List<SharedTimetable>, message: String? = null) {
        val current = screen.value
        if (!canEditLocal(current)) return
        if (!friendsLoaded) return notice("好友课表未能读取，请刷新后重试")
        if (!debug && (settingsScope == null || repository?.cacheScope?.value != settingsScope)) return
        if (friendTimetables == next) return
        val target = term
        friendTimetables = next
        // Friend edits never change the active term source, widget or reminder plan.
        val base = current as? AcademicUiState.Content ?: friendOnlyContent(liveSyncedKey == null, null).copy(
            needsReauth = repository?.sessionState?.value == CampusAuthSessionState.Expired,
        )
        screen.value = base.copy(friendTimetables = next, inlineNotice = message)
        persist { repo, scope -> if (scope != null) repo.writeFriendTimetables(scope, target, next) }
    }

    private fun friendOnlyContent(offline: Boolean, notice: String?) = project(AcademicUiState.Content(
        1, emptyList(), termLabel = term.displayLabel, selectedTerm = term, activeTab = activeTab,
        isOfflineCached = offline, inlineNotice = notice,
    ), nowEpochSeconds())

    private fun updatePrefs(next: TimetableDisplayPrefs) {
        prefs = next
        reproject(refreshOutputs = debug || isActiveTerm(term, nowEpochSeconds()))
        persist { repo, scope -> repo.writeDisplayPrefs(scope, next) }
    }

    private fun saveCourse(input: CustomCourseEntry) {
        if (input.title.isBlank()) return notice("请输入课程标题")
        if (input.specificDateIso != null && strictDate(input.specificDateIso) == null) return notice(INVALID_DATE)
        if ((input.customStartMinute != null || input.customEndMinute != null) && input.exactClock() == null) {
            return notice("请填写有效的起止时间，结束时间须晚于开始时间")
        }
        val clean = input.normalized() ?: return notice("课程标识、星期、节次或教学周无效")
        val courses = overlay.customCourses
        val id = clean.id.ifEmpty {
            generateSequence { "custom:${Random.nextLong().toULong().toString(16)}" }.first { key -> courses.none { it.id == key } }
        }
        edit(overlay.copy(customCourses = courses.filterNot { it.id == id } + clean.copy(id = id)))
    }

    private fun edit(next: TimetableOverlayStoreData) {
        val current = screen.value
        if (!canEditLocal(current)) return
        if (!overlayLoaded) return notice("课表编辑数据未能读取，请刷新后重试")
        if (!next.withinLimits()) return notice("课表编辑数量已达上限，请先删除不需要的记录")
        if (!debug && (settingsScope == null || repository?.cacheScope?.value != settingsScope)) return
        val target = term
        overlay = next
        if (current !is AcademicUiState.Content && next.customCourses.isNotEmpty()) {
            screen.value = content(emptySnapshot(), liveSyncedKey == null).copy(
                needsReauth = repository?.sessionState?.value == CampusAuthSessionState.Expired,
            )
        } else {
            reproject(refreshOutputs = debug || isActiveTerm(term, nowEpochSeconds()), clearNotice = true)
        }
        persist { repo, scope -> if (scope != null) repo.writeOverlay(scope, target, next) }
    }

    private fun emptySnapshot() = AcademicSnapshot(term, emptyList(), emptyList(), emptyList(), 0L)

    private fun notice(text: String) {
        (screen.value as? AcademicUiState.Content)?.let { screen.value = it.copy(inlineNotice = text) }
    }

    private fun calibrate(monday: String?, totalWeeks: Int) {
        val target = term
        val config = if (monday == null) UjsAcademicCalendar.defaultConfigFor(target)
            else calendar.copy(firstMondayIso = monday, totalWeeks = totalWeeks, source = CalendarSource.USER_CALIBRATED)
        calendar = config
        selectedWeek = null
        reproject(refreshOutputs = true)
        persist { repo, scope ->
            if (scope != null) {
                if (monday == null) repo.resetCalendar(scope, target) else repo.writeCalendar(scope, target, config)
            }
        }
    }

    private fun persist(save: suspend (AcademicRepository, String?) -> Unit) {
        if (debug) return
        val repo = repository ?: return
        val scope = settingsScope
        val target = term
        viewModelScope.launch {
            try {
                settingsMutex.withLock { if (repo.cacheScope.value == scope) save(repo, scope) }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) {
                if (scope == repo.cacheScope.value && target == term) notice("课表设置未能保存，请重试")
            }
        }
    }

    private fun confirmScope(scope: String?, manual: Boolean) {
        val changed = !scopeConfirmed || settingsScope != scope
        if (!changed && scope != null) return
        // Keep an existing platform schedule until a signed-in cold start has loaded its data.
        val clearOutputs = changed && (scopeConfirmed || scope == null || activeTermSource != null)
        if (changed) {
            scopeConfirmed = true
            settingsScope = scope
            resetTermData()
            prefs = TimetableDisplayPrefs()
            calendar = UjsAcademicCalendar.defaultConfigFor(term)
            reminderSettings = CourseReminderSettings()
            selectedWeek = null
        }
        screen.value = if (scope == null && manual)
            AcademicUiState.Error(DomainError.AuthExpired("请先登录统一身份认证后再同步教务数据"))
        else AcademicUiState.Empty
        // A ready cancellation plan may immediately trigger another intent. Publish it last.
        if (clearOutputs) clearTimeOutputs()
    }

    private fun clearTimeOutputs() {
        activeTermSource = null
        widget.value = null
        plan.value = CourseReminderPlan(ready = true, alerts = emptyList())
    }

    private fun publishTimeOutputs(now: Long) {
        val source = activeTermSource ?: return
        widget.value = TimetableWidgetSnapshotBuilder.build(source.label, source.courses, source.calendar, now,
            source.overlay, source.exams, source.prefs)
        plan.value = CourseReminderPlanner.buildPlan(source.courses, source.calendar, reminderSettings, now,
            overlay = source.overlay, exams = source.exams, displayPrefs = source.prefs)
    }

    private fun reproject(refreshOutputs: Boolean = false, clearNotice: Boolean = false) {
        val now = nowEpochSeconds()
        val content = screen.value as? AcademicUiState.Content
        if (refreshOutputs) {
            if (content != null && (debug || isActiveTerm(content.selectedTerm, now))) {
                activeTermSource = TermSource(content.termLabel, content.courses, calendar, overlay, content.exams, prefs)
            }
            publishTimeOutputs(now)
        }
        if (content != null) screen.value = project(if (clearNotice) content.copy(inlineNotice = null) else content, now)
    }

    private fun isActiveTerm(selectedTerm: AcademicTerm, now: Long): Boolean {
        val today = UjsAcademicCalendar.currentShanghaiDate(now)
        return selectedTerm == AcademicTerm.current(today) ||
            UjsAcademicCalendar.resolveWeekStatus(calendar, today) is CalendarWeekStatus.InTerm
    }

    private fun project(base: AcademicUiState.Content, now: Long): AcademicUiState.Content {
        val today = UjsAcademicCalendar.currentShanghaiDate(now)
        val status = UjsAcademicCalendar.resolveWeekStatus(calendar, today)
        val week = selectedWeek ?: UjsAcademicCalendar.recommendedWeek(calendar, today)
        return base.copy(
            selectedWeek = week,
            inlineNotice = base.inlineNotice?.takeUnless { it == INVALID_DATE },
            currentRealWeek = (status as? CalendarWeekStatus.InTerm)?.week,
            calendarState = CalendarCalibrationState(calendar.firstMondayIso, calendar.totalWeeks, calendar.source, status),
            renderedWeek = TimetableWeekProjector.project(base.courses, calendar, week, prefs, now, overlay, base.exams),
            todaySummary = UjsClassSchedule.summarizeToday(base.courses, calendar, now, overlay, base.exams, prefs),
            displayPrefs = prefs, reminderSettings = reminderSettings, overlay = overlay,
            friendTimetables = friendTimetables,
            effectiveHolidaySwaps = TimetableMerger.effectiveCalendarConfig(calendar, overlay).holidaySwaps,
        )
    }

    private suspend fun loadSettings(repo: AcademicRepository, scope: String, selectedTerm: AcademicTerm): String? =
        settingsMutex.withLock {
            var warning: String? = null
            suspend fun <T> readOrDefault(default: T, read: suspend () -> T?): T = try {
                read() ?: default
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) {
                warning = "无法读取课表设置，已使用默认值"
                default
            }
            val config = readOrDefault(UjsAcademicCalendar.defaultConfigFor(selectedTerm)) {
                repo.readCalendar(scope, selectedTerm)
            }
            val edits = if (overlayLoaded) null else readOrDefault<TimetableOverlayStoreData?>(null) {
                repo.readOverlay(scope, selectedTerm).normalized()
            }
            val friends = if (friendsLoaded) null else readOrDefault<List<SharedTimetable>?>(null) {
                repo.readFriendTimetables(scope, selectedTerm)
            }
            val display = readOrDefault(TimetableDisplayPrefs()) { repo.readDisplayPrefs(scope) }
            val reminders = readOrDefault(CourseReminderSettings()) { repo.readReminderSettings(scope).sanitized() }
            currentCoroutineContext().ensureActive()
            if (repo.cacheScope.value == scope && term == selectedTerm) {
                calendar = config
                if (edits != null) { overlay = edits; overlayLoaded = true }
                if (friends != null) { friendTimetables = friends; friendsLoaded = true }
                prefs = display
                reminderSettings = reminders
                settingsLoaded = warning == null
            }
            warning
        }

    private fun refresh(ignore: Boolean, manual: Boolean = true) {
        load?.cancel()
        if (manual) liveSyncedKey = null
        if (debug) {
            debug = false
            resetTermData()
            clearTimeOutputs()
            screen.value = AcademicUiState.Empty
        }
        val repo = repository ?: run { screen.value = AcademicUiState.Empty; return }
        val selectedTerm = term
        // Register before dispatch: an immediate repository callback can change sessionState inline.
        load = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val scope = try {
                (observedScopes ?: withContext(Dispatchers.Default) { repo.cacheScope }).value
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) {
                screen.value = AcademicUiState.Error(DomainError.Unknown("无法读取本机校园会话"))
                return@launch
            }
            if (repo.cacheScope.value != scope || selectedTerm != term) return@launch
            confirmScope(scope, manual)
            if (scope == null) return@launch
            ensureActive()
            val key = scope to selectedTerm
            fun stillCurrent(): Boolean {
                ensureActive()
                return repo.cacheScope.value == scope && selectedTerm == term
            }
            try {
                val readSettings = !settingsLoaded
                val settingsNotice = if (readSettings) loadSettings(repo, scope, selectedTerm) else null
                if (!stillCurrent()) return@launch
                val current = screen.value as? AcademicUiState.Content
                val cached = if (current != null) null else try {
                    repo.cached(selectedTerm)?.takeIf { it.term == selectedTerm }
                } catch (e: CampusFailure) {
                    if (e.error !is DomainError.ParseFailure) throw e
                    null // A network refresh can repair an unreadable record.
                }
                if (!stillCurrent()) return@launch
                val auth = repo.sessionState.value
                val expired = auth == CampusAuthSessionState.Expired
                val sync = manual || (auth == CampusAuthSessionState.Authenticated && liveSyncedKey != key)
                val local = when {
                    current != null -> if (readSettings) project(current, nowEpochSeconds()) else current
                    cached != null || overlay.customCourses.isNotEmpty() -> content(cached ?: emptySnapshot(), true, settingsNotice)
                    friendTimetables.isNotEmpty() -> friendOnlyContent(true, settingsNotice)
                    else -> null
                }
                screen.value = when {
                    local != null -> local.copy(
                        isOfflineCached = liveSyncedKey != key, isRefreshing = sync, needsReauth = expired,
                        inlineNotice = when {
                            sync -> settingsNotice
                            expired && local.isRefreshing -> AUTH_EXPIRED_NOTICE
                            else -> local.inlineNotice
                        },
                    )
                    sync -> AcademicUiState.Loading
                    expired -> AcademicUiState.Error(DomainError.AuthExpired("该学期暂无本地缓存，请重新登录统一身份认证后同步"))
                    else -> AcademicUiState.Empty
                }
                if (!sync || !stillCurrent()) return@launch
                val fresh = repo.refresh(selectedTerm, ignore)
                if (!stillCurrent()) return@launch
                liveSyncedKey = key
                screen.value = if (fresh.isEmpty() && overlay.customCourses.isEmpty()) {
                    if (isActiveTerm(selectedTerm, nowEpochSeconds())) clearTimeOutputs()
                    if (friendTimetables.isEmpty() && friendsLoaded) AcademicUiState.Empty
                    else friendOnlyContent(false, settingsNotice).copy(cachedAtEpochMillis = fresh.updatedAtEpochMillis)
                } else content(fresh, false, settingsNotice)
            } catch (cancel: CancellationException) { throw cancel }
            catch (e: Exception) {
                if (!stillCurrent()) return@launch
                val error = (e as? CampusFailure)?.error ?: DomainError.Unknown("教务数据暂不可用")
                // Keep the latest projection, including edits and navigation made during the request.
                val local = screen.value as? AcademicUiState.Content ?: when {
                    overlay.customCourses.isNotEmpty() -> content(emptySnapshot(), true)
                    friendTimetables.isNotEmpty() -> friendOnlyContent(true, null)
                    else -> null
                }
                screen.value = when {
                    local != null -> local.copy(
                        isOfflineCached = true, isRefreshing = false,
                        needsReauth = error is DomainError.AuthExpired || repo.sessionState.value == CampusAuthSessionState.Expired,
                        inlineNotice = when (error) {
                            is DomainError.AuthExpired -> AUTH_EXPIRED_NOTICE
                            is DomainError.VpnConflict -> "校园网或 VPN 可能冲突，当前显示本地缓存"
                            else -> "刷新失败，正在显示本地保存的数据"
                        },
                    )
                    error is DomainError.VpnConflict -> AcademicUiState.VpnConflict(error)
                    else -> AcademicUiState.Error(error)
                }
            }
        }
        load?.start()
    }

    private fun content(
        snapshot: AcademicSnapshot, offline: Boolean, notice: String? = null,
    ): AcademicUiState.Content {
        val now = nowEpochSeconds()
        val base = AcademicUiState.Content(
            selectedWeek = 1, courses = snapshot.coursesWithCredits(), activeTab = activeTab,
            termLabel = snapshot.term.displayLabel, grades = snapshot.grades, exams = snapshot.exams,
            isOfflineCached = offline, inlineNotice = notice, selectedTerm = snapshot.term,
            cachedAtEpochMillis = snapshot.updatedAtEpochMillis.takeIf { it > 0L },
        )
        // Browsing an archive changes the screen, never the source of off-screen outputs.
        if (debug || isActiveTerm(snapshot.term, now)) {
            activeTermSource = TermSource(base.termLabel, snapshot.courses, calendar, overlay, snapshot.exams, prefs)
            publishTimeOutputs(now)
        }
        return project(base, now)
    }
}

private fun AcademicSnapshot.isEmpty() = courses.isEmpty() && grades.isEmpty() && exams.isEmpty()

private fun AcademicSnapshot.coursesWithCredits(): List<CourseBlockSummary> {
    if (grades.isEmpty()) return courses
    val byId = grades.groupBy { it.courseId }
    val byTitle = grades.groupBy { it.courseName }
    return courses.map { course ->
        if (course.credit != null) return@map course
        val matches = byId[course.courseId] ?: byTitle[course.title]
        // GradeItem uses 0.0 for missing credit; don't turn that placeholder into a known value.
        val credit = matches?.singleOrNull()?.credit?.takeIf { it.isFinite() && it > 0 }
        if (credit == null) course else course.copy(credit = credit)
    }
}

private fun sampleCourses() = listOf(
    CourseBlockSummary("math", "高等数学(上)", "三江楼 201", 1, 1, 2, credit = 4.0),
    CourseBlockSummary("physics", "大学物理（理论）", "三山楼 305", 1, 3, 2, credit = 3.5),
    CourseBlockSummary("lab", "医学基础实验", "北固校区 101", 1, 7, 2, credit = 1.5),
    CourseBlockSummary("ethics", "思想道德与法治", "讲堂群 102", 2, 3, 2,
        weeksLabel = "1-19周(单)", weeks = (1..19 step 2).toList(), credit = 2.0),
    CourseBlockSummary("history", "中国近现代史纲要", "京江楼 301", 2, 3, 2,
        weeksLabel = "2-20周(双)", weeks = (2..20 step 2).toList(), credit = 2.0),
    CourseBlockSummary("english", "大学英语 II", "主楼 206", 3, 5, 2, credit = 3.0),
    CourseBlockSummary("seminar", "形势与政策", "主楼 301", 3, 6, 1, credit = 1.0),
)
