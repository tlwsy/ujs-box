package com.ujsbox.feature.academic

import com.ujsbox.core.common.DomainError
import com.ujsbox.schoolauth.CampusFailure
import kotlinx.coroutines.CompletableDeferred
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
        val savedReminders = MutableStateFlow(CourseReminderSettings())
        var refreshCount = 0
        var refreshOverride: (suspend (AcademicTerm) -> AcademicSnapshot)? = null
        var failSettings = false
        override suspend fun readReminderSettings(scope: String?): CourseReminderSettings {
            if (failSettings) error("Unreadable reminder settings")
            return if (scope == "one") savedReminders.value else CourseReminderSettings()
        }
        override suspend fun writeReminderSettings(scope: String?, settings: CourseReminderSettings) {
            if (failSettings) error("Cannot save reminder settings")
            assertEquals("one", scope)
            savedReminders.value = settings
        }
        var cachedSnapshot: AcademicSnapshot? = null
        override suspend fun cached(term: AcademicTerm): AcademicSnapshot? = cachedSnapshot
        override suspend fun refresh(term: AcademicTerm, ignoreVpnConflict: Boolean): AcademicSnapshot {
            refreshCount++
            refreshOverride?.let { return it(term) }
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

    @Test fun debugContentAndClockRefreshAreIndependentOfScreenAndBrowsedWeek() {
        var now = monday
        val vm = AcademicViewModel(null) { now }
        assertNull(vm.widgetSnapshot.value)
        assertEquals(CourseReminderPlan(false, emptyList()), vm.reminderPlan.value)
        vm.onEvent(AcademicUiEvent.DebugSetState(AcademicPreset.CONTENT))
        assertEquals(16, vm.widgetSnapshot.value?.currentWeek)
        assertEquals(CourseReminderPlan(true, emptyList()), vm.reminderPlan.value)
        vm.onEvent(AcademicUiEvent.UpdateReminderSettings(CourseReminderSettings(enabled = true)))
        assertTrue(vm.reminderPlan.value.alerts.isNotEmpty())
        vm.onEvent(AcademicUiEvent.SelectWeek(2))
        assertEquals(16, vm.widgetSnapshot.value?.currentWeek)
        now += 7 * 86400
        vm.onEvent(AcademicUiEvent.RefreshTimeOutputs)
        assertEquals(2, vm.content().renderedWeek?.week)
        assertEquals(17, vm.widgetSnapshot.value?.currentWeek)
        assertEquals(now, vm.widgetSnapshot.value?.generatedAtEpochSeconds)
        assertTrue(vm.reminderPlan.value.alerts.all { it.fireAtMillis > now * 1000 })
        vm.onEvent(AcademicUiEvent.CalibrateCurrentWeek(3))
        assertEquals(3, vm.widgetSnapshot.value?.currentWeek)
        val snapshot = vm.widgetSnapshot.value
        val plan = vm.reminderPlan.value
        for (preset in listOf(AcademicPreset.LOADING, AcademicPreset.ERROR, AcademicPreset.VPN_CONFLICT)) {
            vm.onEvent(AcademicUiEvent.DebugSetState(preset))
            assertEquals(snapshot, vm.widgetSnapshot.value)
            assertEquals(plan, vm.reminderPlan.value)
        }
        vm.onEvent(AcademicUiEvent.DebugSetState(AcademicPreset.EMPTY))
        vm.onEvent(AcademicUiEvent.RefreshTimeOutputs)
        assertNull(vm.widgetSnapshot.value)
        assertEquals(CourseReminderPlan(true, emptyList()), vm.reminderPlan.value)
    }

    @Test fun archiveBrowsingRetainsActiveTimeOutputsAndUsesSanitizedScopedSettings() = runBlocking {
        withTimeout(5000) {
            var now = monday - 4 * 3600
            val repo = FakeRepository()
            repo.savedReminders.value = CourseReminderSettings(true, -1, eveningDigestHour = 24)
            val vm = AcademicViewModel(repo, Dispatchers.Unconfined) { now }
            vm.state.first { it is AcademicUiState.Content }
            assertEquals(CourseReminderSettings(true, 5, eveningDigestHour = 23), vm.content().reminderSettings)
            val initial = assertNotNull(vm.widgetSnapshot.value)
            val plan = vm.reminderPlan.value
            assertTrue(plan.alerts.isNotEmpty())
            assertFalse("良好" in TimetableWidgetSnapshotCodec.encode(initial))
            assertFalse("良好" in CourseReminderPlanCodec.encode(plan))
            vm.onEvent(AcademicUiEvent.SelectTerm(2025, "3"))
            vm.state.first { it is AcademicUiState.Content && it.selectedTerm.academicYear == 2025 }
            assertEquals(initial, vm.widgetSnapshot.value)
            assertEquals(plan, vm.reminderPlan.value)
            val settings = CourseReminderSettings(true, 999, true, true, -1)
            val expected = settings.copy(leadMinutes = 60, eveningDigestHour = 18)
            vm.onEvent(AcademicUiEvent.UpdateReminderSettings(settings))
            repo.savedReminders.first { it == expected }
            assertEquals(expected, vm.content().reminderSettings)
            assertEquals(plan.alerts.first().fireAtMillis - 55 * 60_000L, vm.reminderPlan.value.alerts.first().fireAtMillis)
            now += 86400
            vm.onEvent(AcademicUiEvent.RefreshTimeOutputs)
            assertEquals(2, repo.refreshCount)
            assertEquals(initial.termLabel, vm.widgetSnapshot.value?.termLabel)
            assertEquals("2026-12-15", vm.widgetSnapshot.value?.todayDateIso)
            assertTrue(vm.reminderPlan.value.alerts.all { it.fireAtMillis > now * 1000 })
            repo.refreshOverride = { AcademicSnapshot(it, emptyList(), emptyList(), emptyList(), 0L) }
            vm.onEvent(AcademicUiEvent.Refresh)
            vm.state.first { it is AcademicUiState.Empty }
            assertNotNull(vm.widgetSnapshot.value)
            vm.onEvent(AcademicUiEvent.SelectTerm(2026, "3"))
            vm.state.first { it is AcademicUiState.Empty }
            assertNull(vm.widgetSnapshot.value)
            assertEquals(CourseReminderPlan(true, emptyList()), vm.reminderPlan.value)
        }
    }

    @Test fun calibratedTermBecomesActiveAndRealTermBeforeStartStillPublishes() = runBlocking {
        withTimeout(5000) {
            val repo = FakeRepository()
            val vm = AcademicViewModel(repo, Dispatchers.Unconfined) { monday }
            vm.state.first { it is AcademicUiState.Content }
            vm.onEvent(AcademicUiEvent.SetSemesterStartDate("2026-12-21"))
            assertEquals("距开学 7 天", vm.widgetSnapshot.value?.weekStatusLabel)
            vm.onEvent(AcademicUiEvent.SelectTerm(2025, "3"))
            vm.state.first { it is AcademicUiState.Content && it.selectedTerm.academicYear == 2025 }
            vm.onEvent(AcademicUiEvent.CalibrateCurrentWeek(1))
            assertEquals(vm.content().termLabel, vm.widgetSnapshot.value?.termLabel)
            assertEquals(1, vm.widgetSnapshot.value?.currentWeek)
        }
    }

    @Test fun loadingAndFailuresKeepOutputsButAccountSwitchAndLogoutClearThem() = runBlocking {
        withTimeout(5000) {
            val repo = FakeRepository()
            repo.savedReminders.value = CourseReminderSettings(enabled = true)
            val vm = AcademicViewModel(repo, Dispatchers.Unconfined) { monday }
            vm.state.first { it is AcademicUiState.Content }
            val snapshot = assertNotNull(vm.widgetSnapshot.value)
            val plan = vm.reminderPlan.value
            assertTrue(plan.alerts.isNotEmpty())
            repo.cachedSnapshot = AcademicSnapshot(vm.content().selectedTerm, emptyList(), emptyList(), emptyList(), 0L)
            val gate = CompletableDeferred<Unit>()
            repo.refreshOverride = { gate.await(); throw CampusFailure(DomainError.NetworkUnavailable) }
            vm.onEvent(AcademicUiEvent.Refresh)
            vm.state.first { it is AcademicUiState.Loading }
            assertEquals(snapshot, vm.widgetSnapshot.value)
            assertEquals(plan, vm.reminderPlan.value)
            gate.complete(Unit)
            vm.state.first { it is AcademicUiState.Error }
            assertEquals(snapshot, vm.widgetSnapshot.value)
            assertEquals(plan, vm.reminderPlan.value)
            repo.refreshOverride = { throw CampusFailure(DomainError.VpnConflict("连接冲突", true)) }
            vm.onEvent(AcademicUiEvent.Refresh)
            vm.state.first { it is AcademicUiState.VpnConflict }
            assertEquals(snapshot, vm.widgetSnapshot.value)
            assertEquals(plan, vm.reminderPlan.value)
            repo.cacheScope.value = "two"
            vm.reminderPlan.first { it.ready && it.alerts.isEmpty() }
            assertNull(vm.widgetSnapshot.value)
            vm.onEvent(AcademicUiEvent.RefreshTimeOutputs)
            assertNull(vm.widgetSnapshot.value)
            repo.refreshOverride = null
            vm.onEvent(AcademicUiEvent.Refresh)
            vm.state.first { it is AcademicUiState.Content }
            assertEquals(CourseReminderSettings(), vm.content().reminderSettings)
            assertNotNull(vm.widgetSnapshot.value)
            repo.cacheScope.value = null
            vm.state.first { it is AcademicUiState.Error && it.error is DomainError.AuthExpired }
            assertNull(vm.widgetSnapshot.value)
            assertEquals(CourseReminderPlan(true, emptyList()), vm.reminderPlan.value)
        }
    }

    @Test fun coldStartWaitsForSignedInDataAndTimeEventReprojectsWithoutNetwork() = runBlocking {
        withTimeout(5000) {
            val repo = FakeRepository()
            val requested = CompletableDeferred<AcademicTerm>()
            val result = CompletableDeferred<AcademicSnapshot>()
            repo.refreshOverride = { requested.complete(it); result.await() }
            var now = monday
            val vm = AcademicViewModel(repo, Dispatchers.Unconfined) { now }
            val term = requested.await()
            assertNull(vm.widgetSnapshot.value)
            assertFalse(vm.reminderPlan.value.ready)
            result.complete(AcademicSnapshot(term, listOf(CourseBlockSummary("a", "数学", "主楼", 1, 3, 2)),
                emptyList(), emptyList(), 0L))
            vm.state.first { it is AcademicUiState.Content }
            assertEquals(TodaySchedulePhase.ONGOING, vm.content().todaySummary?.phase)
            assertTrue(vm.reminderPlan.value.ready)
            now += 8 * 86400
            vm.onEvent(AcademicUiEvent.RefreshTimeOutputs)
            assertEquals(TodaySchedulePhase.NO_CLASS_TODAY, vm.content().todaySummary?.phase)
            assertEquals(17, vm.content().renderedWeek?.week)
            assertEquals(17, vm.widgetSnapshot.value?.currentWeek)
            assertEquals(1, repo.refreshCount)
        }
    }

    @Test fun signedOutColdStartConfirmsCancellationWithoutFetching() = runBlocking {
        withTimeout(5000) {
            val repo = FakeRepository().apply { cacheScope.value = null }
            val vm = AcademicViewModel(repo, Dispatchers.Unconfined) { monday }
            vm.state.first { it is AcademicUiState.Error }
            assertEquals(CourseReminderPlan(true, emptyList()), vm.reminderPlan.value)
            assertNull(vm.widgetSnapshot.value)
            assertEquals(0, repo.refreshCount)
        }
    }

    @Test fun reminderSettingsFailureSurfacesNoticeAndFallsBackToOptOut() = runBlocking {
        withTimeout(5000) {
            val repo = FakeRepository().apply { failSettings = true }
            val vm = AcademicViewModel(repo, Dispatchers.Unconfined) { monday }
            vm.state.first { it is AcademicUiState.Content }
            assertEquals(CourseReminderSettings(), vm.content().reminderSettings)
            assertEquals(CourseReminderPlan(true, emptyList()), vm.reminderPlan.value)
            assertTrue("读取" in assertNotNull(vm.content().inlineNotice))
            vm.onEvent(AcademicUiEvent.UpdateReminderSettings(CourseReminderSettings(enabled = true)))
            vm.state.first { it is AcademicUiState.Content && "保存" in it.inlineNotice.orEmpty() }
            Unit
        }
    }
}
