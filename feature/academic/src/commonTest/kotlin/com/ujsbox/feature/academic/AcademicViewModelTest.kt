package com.ujsbox.feature.academic

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlin.test.*
import kotlin.time.Instant

class AcademicViewModelTest {
    private val monday = Instant.parse("2026-12-14T10:30:00+08:00").epochSeconds
    private fun AcademicViewModel.content() = assertIs<AcademicUiState.Content>(state.value)
    @Test
    fun supportsAllPresetsWeekSelectionAndVpnConflictActions() {
        val viewModel = AcademicViewModel(null) { monday }
        assertIs<AcademicUiState.Empty>(viewModel.state.value)

        viewModel.onEvent(AcademicUiEvent.DebugSetState(AcademicPreset.LOADING))
        assertIs<AcademicUiState.Loading>(viewModel.state.value)

        viewModel.onEvent(AcademicUiEvent.DebugSetState(AcademicPreset.EMPTY))
        assertIs<AcademicUiState.Empty>(viewModel.state.value)

        viewModel.onEvent(AcademicUiEvent.DebugSetState(AcademicPreset.ERROR))
        assertIs<AcademicUiState.Error>(viewModel.state.value)

        viewModel.onEvent(AcademicUiEvent.DebugSetState(AcademicPreset.VPN_CONFLICT))
        val conflict = assertIs<AcademicUiState.VpnConflict>(viewModel.state.value)
        assertTrue(conflict.error.canIgnore)

        // RetryAfterVpnConflict clears conflict back to Empty (refresh trigger)
        viewModel.onEvent(AcademicUiEvent.RetryAfterVpnConflict)
        assertIs<AcademicUiState.Empty>(viewModel.state.value)

        // IgnoreVpnConflictAndRetry also exits VpnConflict
        viewModel.onEvent(AcademicUiEvent.DebugSetState(AcademicPreset.VPN_CONFLICT))
        assertIs<AcademicUiState.VpnConflict>(viewModel.state.value)
        viewModel.onEvent(AcademicUiEvent.IgnoreVpnConflictAndRetry)
        assertIs<AcademicUiState.Empty>(viewModel.state.value)

        // Content preset, week clamping, and JumpToToday
        viewModel.onEvent(AcademicUiEvent.DebugSetState(AcademicPreset.CONTENT))
        val initialContent = assertIs<AcademicUiState.Content>(viewModel.state.value)
        assertEquals(16, initialContent.selectedWeek)
        assertEquals(16, initialContent.currentRealWeek)
        assertEquals(16, initialContent.renderedWeek?.week)
        assertEquals(TodaySchedulePhase.ONGOING, initialContent.todaySummary?.phase)
        assertEquals(CalendarSource.VERIFIED_BUNDLED, initialContent.calendarState?.source)
        assertEquals(AcademicTerm.forSemester(2026, "3"), initialContent.selectedTerm)
        assertTrue(initialContent.courses.all { it.credit != null })
        assertTrue(initialContent.courses.isNotEmpty())

        viewModel.onEvent(AcademicUiEvent.SelectWeek(5))
        assertEquals(5, assertIs<AcademicUiState.Content>(viewModel.state.value).selectedWeek)

        viewModel.onEvent(AcademicUiEvent.SelectWeek(0))
        assertEquals(1, assertIs<AcademicUiState.Content>(viewModel.state.value).selectedWeek)

        viewModel.onEvent(AcademicUiEvent.SelectWeek(-3))
        assertEquals(1, assertIs<AcademicUiState.Content>(viewModel.state.value).selectedWeek)

        viewModel.onEvent(AcademicUiEvent.SelectWeek(8))
        assertEquals(8, assertIs<AcademicUiState.Content>(viewModel.state.value).selectedWeek)

        viewModel.onEvent(AcademicUiEvent.JumpToToday)
        assertEquals(16, assertIs<AcademicUiState.Content>(viewModel.state.value).selectedWeek)
    }

    @Test
    fun clampsUpperWeekBoundaryRetainsEmptyWeeksAndRejectsInvalidTerms() {
        val viewModel = AcademicViewModel(null) { monday }
        viewModel.onEvent(AcademicUiEvent.DebugSetState(AcademicPreset.CONTENT))

        viewModel.onEvent(AcademicUiEvent.SelectWeek(30))
        assertEquals(30, assertIs<AcademicUiState.Content>(viewModel.state.value).selectedWeek)

        viewModel.onEvent(AcademicUiEvent.SelectWeek(31))
        assertEquals(30, assertIs<AcademicUiState.Content>(viewModel.state.value).selectedWeek)

        viewModel.onEvent(AcademicUiEvent.SelectWeek(999))
        assertEquals(30, assertIs<AcademicUiState.Content>(viewModel.state.value).selectedWeek)

        assertEquals("2026-2027 第一学期", AcademicTerm.forSemester(2026, "3").displayLabel)
        assertEquals("2026-2027 第二学期", AcademicTerm.forSemester(2026, "12").displayLabel)
        for ((year, code) in listOf(1899 to "3", 9999 to "12", 2026 to "1", 2026 to "", 2026 to "03")) {
            assertFailsWith<IllegalArgumentException> { AcademicTerm.forSemester(year, code) }
        }

        val alwaysVisible = CourseBlockSummary("all", "通识课", "三江楼", 1, 1, 2, weeks = emptyList())
        val weekSpecific = CourseBlockSummary("odd", "实验课", "实验楼", 2, 3, 2, weeks = listOf(1, 30))
        val courses = listOf(alwaysVisible, weekSpecific)
        fun visibleFor(week: Int) = courses.filter { it.weeks.isEmpty() || week in it.weeks }

        assertEquals(listOf("all", "odd"), visibleFor(1).map { it.courseId })
        assertEquals(listOf("all"), visibleFor(2).map { it.courseId })
        assertEquals(listOf("all", "odd"), visibleFor(30).map { it.courseId })
    }

    @Test fun calibrationAndJumpFollowClockNotBrowsedWeek() {
        var now = monday
        val vm = AcademicViewModel(null) { now }
        vm.onEvent(AcademicUiEvent.DebugSetState(AcademicPreset.CONTENT))
        vm.onEvent(AcademicUiEvent.SelectWeek(3))
        assertEquals(3, vm.content().renderedWeek?.week)
        assertEquals(16, vm.content().currentRealWeek)
        assertEquals(TodaySchedulePhase.ONGOING, vm.content().todaySummary?.phase)
        now += 7 * 86400
        vm.onEvent(AcademicUiEvent.JumpToToday)
        assertEquals(17, vm.content().selectedWeek)
        vm.onEvent(AcademicUiEvent.CalibrateCurrentWeek(10))
        assertEquals(10, vm.content().currentRealWeek)
        assertEquals(10, vm.content().selectedWeek)
        assertEquals(CalendarSource.USER_CALIBRATED, vm.content().calendarState?.source)
        vm.onEvent(AcademicUiEvent.SetSemesterStartDate("2026-12-17"))
        assertEquals("2026-12-14", vm.content().calendarState?.firstMondayIso)
        assertEquals(2, vm.content().renderedWeek?.week)
        vm.onEvent(AcademicUiEvent.SetSemesterStartDate("bad"))
        assertNotNull(vm.content().inlineNotice)
        assertEquals(2, vm.content().currentRealWeek)
        vm.onEvent(AcademicUiEvent.SetSemesterStartDate("2027-01-01"))
        assertNull(vm.content().inlineNotice)
        assertNull(vm.content().currentRealWeek)
        assertEquals(1, vm.content().selectedWeek)
        assertEquals(TodaySchedulePhase.NO_CLASS_TODAY, vm.content().todaySummary?.phase)
        vm.onEvent(AcademicUiEvent.ResetCalendarCalibration)
        assertEquals(17, vm.content().selectedWeek)
        assertEquals(CalendarSource.VERIFIED_BUNDLED, vm.content().calendarState?.source)
    }

    @Test fun previewAndOldCacheRemainCompatible() {
        assertIs<AcademicUiState.Empty>(AcademicViewModel().state.value)
        val old = """{"courseId":"A","title":"数学","room":"主楼","weekday":1,"firstPeriod":1,"periodCount":2}"""
        val course = Json.decodeFromString<CourseBlockSummary>(old)
        assertNull(course.credit)
        val withCredit = course.copy(credit = 3.5)
        assertEquals(withCredit, Json.decodeFromString<CourseBlockSummary>(Json.encodeToString(withCredit)))
        val config = UjsAcademicCalendar.defaultConfigFor(AcademicTerm.forSemester(2026, "3"))
        assertEquals(config, Json.decodeFromString<TermCalendarConfig?>(Json.encodeToString(config)))
        assertNull(Json.decodeFromString<TermCalendarConfig?>("null"))
        val prefs = TimetableDisplayPrefs(weekendDisplayMode = WeekendDisplayMode.HIDE_EMPTY)
        assertEquals(prefs, Json.decodeFromString<TimetableDisplayPrefs>(Json.encodeToString(prefs)))
    }

    private class FakeRepository : AcademicRepository {
        override val cacheScope = MutableStateFlow<String?>("one")
        val savedCalendar = MutableStateFlow<TermCalendarConfig?>(null)
        val savedPrefs = MutableStateFlow(TimetableDisplayPrefs())
        override suspend fun readCalendar(scope: String, term: AcademicTerm) =
            savedCalendar.value?.takeIf { scope == "one" && it.termKey == UjsAcademicCalendar.termKeyFor(term) }
        override suspend fun writeCalendar(scope: String, term: AcademicTerm, config: TermCalendarConfig) {
            assertEquals("one", scope)
            assertEquals(UjsAcademicCalendar.termKeyFor(term), config.termKey)
            savedCalendar.value = config
        }
        override suspend fun resetCalendar(scope: String, term: AcademicTerm) { savedCalendar.value = null }
        override suspend fun readDisplayPrefs(scope: String?) = if (scope == "one") savedPrefs.value else TimetableDisplayPrefs()
        override suspend fun writeDisplayPrefs(scope: String?, prefs: TimetableDisplayPrefs) {
            assertEquals("one", scope)
            savedPrefs.value = prefs
        }
        override suspend fun cached(term: AcademicTerm): AcademicSnapshot? = null
        override suspend fun refresh(term: AcademicTerm, ignoreVpnConflict: Boolean): AcademicSnapshot {
            fun course(id: String, title: String, credit: Double? = null) = CourseBlockSummary(id, title, "主楼", 1, 1, 2, credit = credit)
            fun grade(id: String, title: String, credit: Double) = GradeItem(id, title, term.displayLabel, credit, "良好", null, true)
            return AcademicSnapshot(term,
                listOf(course("A", "数学"), course("B", "化学"), course("C", "实验"), course("D", "写作", 1.5)),
                listOf(grade("A", "数学I", 4.0), grade("X", "化学", 3.5), grade("C1", "实验", 2.0),
                    grade("C2", "实验", 1.0), grade("D", "写作", 3.0)), emptyList(), 0L)
        }
    }

    @Test fun writesRestoresAndResetsScopedSettingsAndEnrichesUnambiguousCredits() = runBlocking {
        withTimeout(5000) {
            val repo = FakeRepository()
            val vm = AcademicViewModel(repo, Dispatchers.Unconfined) { monday }
            suspend fun awaitContent() = assertIs<AcademicUiState.Content>(vm.state.first { it is AcademicUiState.Content })
            val initial = awaitContent()
            assertEquals(listOf(4.0, 3.5, null, 1.5), initial.courses.map { it.credit })
            assertEquals(4.0, initial.renderedWeek?.days?.first()?.slots?.single()?.primary?.course?.credit)
            val prefs = TimetableDisplayPrefs(true, TimetableGridDensity.COMPACT, WeekendDisplayMode.ALWAYS_SHOW,
                EveningDisplayMode.ALWAYS_SHOW, false)
            vm.onEvent(AcademicUiEvent.UpdateDisplayPrefs(prefs))
            assertEquals(7, vm.content().renderedWeek?.days?.size)
            assertEquals(11, vm.content().renderedWeek?.visiblePeriodCount)
            repo.savedPrefs.first { it == prefs }
            vm.onEvent(AcademicUiEvent.CalibrateCurrentWeek(4))
            repo.savedCalendar.first { it?.firstMondayIso == "2026-11-23" }
            vm.onEvent(AcademicUiEvent.SetSemesterStartDate("2026-12-10"))
            repo.savedCalendar.first { it?.firstMondayIso == "2026-12-07" }
            vm.onEvent(AcademicUiEvent.SelectTerm(2025, "3"))
            assertEquals(CalendarSource.ESTIMATED_FALLBACK, awaitContent().calendarState?.source)
            assertEquals(prefs, vm.content().displayPrefs)
            vm.onEvent(AcademicUiEvent.SelectTerm(2026, "3"))
            assertEquals(2, awaitContent().selectedWeek)
            vm.onEvent(AcademicUiEvent.ResetCalendarCalibration)
            repo.savedCalendar.first { it == null }
            assertEquals(16, vm.content().selectedWeek)
            repo.cacheScope.value = "two"
            vm.state.first { it is AcademicUiState.Content && it.displayPrefs == TimetableDisplayPrefs() }
            assertEquals(5, vm.content().renderedWeek?.days?.size)
        }
    }
}
