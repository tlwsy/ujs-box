package com.ujsbox.feature.academic

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ujsbox.core.common.*
import com.ujsbox.schoolauth.CampusFailure
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
    data object RefreshTimeOutputs : AcademicUiEvent
    data class SelectTab(val tab: AcademicTab) : AcademicUiEvent
    data class SelectTerm(val year: Int, val semesterCode: String) : AcademicUiEvent
}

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

    private class TermSource(val label: String, val courses: List<CourseBlockSummary>, val calendar: TermCalendarConfig)
    private var activeTermSource: TermSource? = null
    private var reminderSettings = CourseReminderSettings()
    private var scopeConfirmed = false
    private var activeTab = AcademicTab.TIMETABLE
    private var term = AcademicTerm.current(UjsAcademicCalendar.currentShanghaiDate(nowEpochSeconds()))
    private var calendar = UjsAcademicCalendar.defaultConfigFor(term)
    private var prefs = TimetableDisplayPrefs()
    private var selectedWeek: Int? = null // null follows the real week until explicit navigation.
    private var settingsScope: String? = null
    private val settingsMutex = Mutex()
    private var load: Job? = null

    init {
        if (repository != null) viewModelScope.launch {
            try {
                withContext(Dispatchers.Default) { repository.cacheScope }.collect { scope ->
                    confirmScope(scope)
                    refresh(false)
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
            is AcademicUiEvent.UpdateDisplayPrefs -> {
                prefs = event.prefs
                reproject()
                persist { repo, scope -> repo.writeDisplayPrefs(scope, event.prefs) }
            }
            is AcademicUiEvent.UpdateReminderSettings -> {
                val safe = event.settings.sanitized()
                reminderSettings = safe
                reproject(refreshOutputs = true)
                persist { repo, scope -> repo.writeReminderSettings(scope, safe) }
            }
            AcademicUiEvent.RefreshTimeOutputs -> reproject(refreshOutputs = true)
            is AcademicUiEvent.SelectTab -> {
                activeTab = event.tab
                (screen.value as? AcademicUiState.Content)?.let { screen.value = it.copy(activeTab = activeTab) }
            }
            is AcademicUiEvent.SelectTerm -> {
                load?.cancel()
                try { term = AcademicTerm.forSemester(event.year, event.semesterCode) }
                catch (_: IllegalArgumentException) {
                    screen.value = AcademicUiState.Error(DomainError.ParseFailure("无效的学年或学期")); return
                }
                selectedWeek = null
                calendar = UjsAcademicCalendar.defaultConfigFor(term)
                refresh(false)
            }
            is AcademicUiEvent.DebugSetState -> {
                load?.cancel()
                screen.value = when (event.preset) {
                    AcademicPreset.EMPTY -> {
                        clearTimeOutputs()
                        AcademicUiState.Empty
                    }
                    AcademicPreset.LOADING -> AcademicUiState.Loading
                    AcademicPreset.ERROR -> AcademicUiState.Error(DomainError.NetworkUnavailable)
                    AcademicPreset.CONTENT -> {
                        selectedWeek = null
                        content(AcademicSnapshot(term, sampleCourses(), emptyList(), emptyList(), 0L), false, debug = true)
                    }
                    AcademicPreset.VPN_CONFLICT -> AcademicUiState.VpnConflict(DomainError.VpnConflict("校园服务暂不可达", true))
                }
            }
        }
    }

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

    private fun confirmScope(scope: String?) {
        if (scopeConfirmed && settingsScope == scope) return
        // On a cold start with a signed-in account, keep the platform's existing schedule until data arrives.
        if (scopeConfirmed || scope == null || activeTermSource != null) clearTimeOutputs()
        scopeConfirmed = true
        settingsScope = scope
        reminderSettings = CourseReminderSettings()
        selectedWeek = null
    }

    private fun clearTimeOutputs() {
        activeTermSource = null
        widget.value = null
        plan.value = CourseReminderPlan(ready = true, alerts = emptyList())
    }

    private fun publishTimeOutputs(now: Long) {
        val source = activeTermSource ?: return
        widget.value = TimetableWidgetSnapshotBuilder.build(source.label, source.courses, source.calendar, now)
        plan.value = CourseReminderPlanner.buildPlan(source.courses, source.calendar, reminderSettings, now)
    }

    private fun reproject(refreshOutputs: Boolean = false) {
        val now = nowEpochSeconds()
        val content = screen.value as? AcademicUiState.Content
        if (refreshOutputs) {
            if (content != null && isActiveTerm(content.selectedTerm, now)) {
                activeTermSource = TermSource(content.termLabel, content.courses, calendar)
            }
            publishTimeOutputs(now)
        }
        if (content != null) screen.value = project(content, now)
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
            renderedWeek = TimetableWeekProjector.project(base.courses, calendar, week, prefs, now),
            todaySummary = UjsClassSchedule.summarizeToday(base.courses, calendar, now),
            displayPrefs = prefs, reminderSettings = reminderSettings,
        )
    }

    private fun refresh(ignore: Boolean) {
        load?.cancel()
        val repo = repository ?: run { screen.value = AcademicUiState.Empty; return }
        val selectedTerm = term
        screen.value = AcademicUiState.Loading
        load = viewModelScope.launch {
            val scope = try { withContext(Dispatchers.Default) { repo.cacheScope }.value }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) {
                screen.value = AcademicUiState.Error(DomainError.Unknown("无法读取本机校园会话"))
                return@launch
            }
            confirmScope(scope)
            var cached: AcademicSnapshot? = null
            var settingsNotice: String? = null
            try {
                settingsMutex.withLock {
                    suspend fun <T> readOrDefault(default: T, read: suspend () -> T?): T = try {
                        read() ?: default
                    } catch (cancel: CancellationException) { throw cancel }
                    catch (_: Exception) {
                        settingsNotice = "无法读取课表设置，已使用默认值"
                        default
                    }
                    calendar = readOrDefault(UjsAcademicCalendar.defaultConfigFor(selectedTerm)) {
                        scope?.let { repo.readCalendar(it, selectedTerm) }
                    }
                    prefs = readOrDefault(TimetableDisplayPrefs()) { repo.readDisplayPrefs(scope) }
                    reminderSettings = readOrDefault(CourseReminderSettings()) { repo.readReminderSettings(scope).sanitized() }
                }
                if (repo.cacheScope.value != scope) return@launch
                if (scope == null) {
                    screen.value = AcademicUiState.Error(DomainError.AuthExpired("请重新登录统一身份认证"))
                    return@launch
                }
                cached = try { repo.cached(selectedTerm)?.takeUnless { it.isEmpty() } } catch (e: CampusFailure) {
                    if (e.error !is DomainError.ParseFailure) throw e
                    null // A network refresh can repair an unreadable record.
                }
                ensureActive()
                if (repo.cacheScope.value != scope) return@launch
                if (cached != null) screen.value = content(cached, true, settingsNotice)
                val fresh = repo.refresh(selectedTerm, ignore)
                ensureActive()
                if (repo.cacheScope.value != scope) return@launch
                screen.value = if (fresh.isEmpty()) {
                    if (isActiveTerm(selectedTerm, nowEpochSeconds())) clearTimeOutputs()
                    AcademicUiState.Empty
                } else content(fresh, false, settingsNotice)
            } catch (cancel: CancellationException) { throw cancel }
            catch (e: Exception) {
                ensureActive()
                if (repo.cacheScope.value != scope) return@launch
                val error = (e as? CampusFailure)?.error ?: DomainError.Unknown("教务数据暂不可用")
                screen.value = when {
                    error is DomainError.AuthExpired -> AcademicUiState.Error(error)
                    error is DomainError.VpnConflict -> AcademicUiState.VpnConflict(error)
                    cached != null -> content(cached, true, "刷新失败，正在显示上次保存的数据")
                    else -> AcademicUiState.Error(error)
                }
            }
        }
    }

    private fun content(
        snapshot: AcademicSnapshot, offline: Boolean, notice: String? = null, debug: Boolean = false,
    ): AcademicUiState.Content {
        val now = nowEpochSeconds()
        val base = AcademicUiState.Content(
            selectedWeek = 1, courses = snapshot.coursesWithCredits(), activeTab = activeTab,
            termLabel = snapshot.term.displayLabel, grades = snapshot.grades, exams = snapshot.exams,
            isOfflineCached = offline, inlineNotice = notice, selectedTerm = snapshot.term,
        )
        // Browsing an archive changes the screen, never the source of off-screen outputs.
        if (debug || isActiveTerm(snapshot.term, now)) {
            activeTermSource = TermSource(base.termLabel, snapshot.courses, calendar)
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
