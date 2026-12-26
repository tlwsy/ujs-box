package com.ujsbox.feature.academic

import com.ujsbox.core.common.DomainError
import com.ujsbox.schoolauth.CampusAuthSessionState
import com.ujsbox.schoolauth.CampusFailure
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlin.coroutines.ContinuationInterceptor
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
        assertFalse(initialContent.isOfflineCached || initialContent.isRefreshing || initialContent.needsReauth)
        assertNull(initialContent.cachedAtEpochMillis)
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
        override val sessionState = MutableStateFlow<CampusAuthSessionState>(CampusAuthSessionState.Authenticated)
        var lastIgnoreVpnConflict = false
        val overlays = mutableMapOf<Pair<String, AcademicTerm>, TimetableOverlayStoreData>()
        val friends = mutableMapOf<Pair<String, AcademicTerm>, List<SharedTimetable>>()
        var failFriends = false
        var friendWrites = 0
        override suspend fun readFriendTimetables(scope: String, term: AcademicTerm): List<SharedTimetable> {
            if (failFriends) error("Unreadable friends")
            return friends[scope to term].orEmpty()
        }
        override suspend fun writeFriendTimetables(scope: String, term: AcademicTerm, friends: List<SharedTimetable>) {
            assertEquals(cacheScope.value, scope)
            friendWrites++
            this.friends[scope to term] = friends
        }
        var overlayWrites = 0
        override suspend fun readOverlay(scope: String, term: AcademicTerm) = overlays[scope to term] ?: TimetableOverlayStoreData()
        override suspend fun writeOverlay(scope: String, term: AcademicTerm, overlay: TimetableOverlayStoreData) {
            assertEquals(cacheScope.value, scope)
            overlayWrites++
            overlays[scope to term] = overlay
        }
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
        var cachedGradesBook: GradeBookSnapshot? = null
        var allGradesRefreshCount = 0
        var allGradesRefreshOverride: (suspend () -> GradeBookSnapshot)? = null
        val firstCacheRead = CompletableDeferred<Unit>()
        override suspend fun cached(term: AcademicTerm): AcademicSnapshot? {
            firstCacheRead.complete(Unit)
            return cachedSnapshot
        }
        override suspend fun cachedAllGrades(): GradeBookSnapshot? = cachedGradesBook
        override suspend fun refreshAllGrades(ignoreVpnConflict: Boolean): GradeBookSnapshot {
            allGradesRefreshCount++
            lastIgnoreVpnConflict = ignoreVpnConflict
            allGradesRefreshOverride?.let { return it() }
            return cachedGradesBook ?: GradeBookSnapshot(emptyList())
        }
        override suspend fun refresh(term: AcademicTerm, ignoreVpnConflict: Boolean): AcademicSnapshot {
            refreshCount++
            lastIgnoreVpnConflict = ignoreVpnConflict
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
            val initialExams = assertNotNull(vm.examWidgetSnapshot.value)
            val plan = vm.reminderPlan.value
            assertTrue(plan.alerts.isNotEmpty())
            assertFalse("良好" in TimetableWidgetSnapshotCodec.encode(initial))
            assertFalse("良好" in CourseReminderPlanCodec.encode(plan))
            vm.onEvent(AcademicUiEvent.SelectTerm(2025, "3"))
            vm.state.first { it is AcademicUiState.Content && it.selectedTerm.academicYear == 2025 }
            assertEquals(initial, vm.widgetSnapshot.value)
            assertEquals(initialExams, vm.examWidgetSnapshot.value)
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
            assertEquals(initial.termLabel, vm.examWidgetSnapshot.value?.termLabel)
            assertEquals("2026-12-15", vm.widgetSnapshot.value?.todayDateIso)
            assertTrue(vm.reminderPlan.value.alerts.all { it.fireAtMillis > now * 1000 })
            repo.refreshOverride = { AcademicSnapshot(it, emptyList(), emptyList(), emptyList(), 0L) }
            vm.onEvent(AcademicUiEvent.Refresh)
            vm.state.first { it is AcademicUiState.Empty }
            assertNotNull(vm.widgetSnapshot.value)
            vm.onEvent(AcademicUiEvent.SelectTerm(2026, "3"))
            vm.state.first { it is AcademicUiState.Empty }
            assertNull(vm.widgetSnapshot.value)
            assertNull(vm.examWidgetSnapshot.value)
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

    @Test fun refreshAndFailuresKeepContentAndOutputsButAccountSwitchAndLogoutClearThem() = runBlocking {
        withTimeout(5000) {
            val repo = FakeRepository()
            repo.savedReminders.value = CourseReminderSettings(enabled = true)
            val vm = AcademicViewModel(repo, Dispatchers.Unconfined) { monday }
            vm.state.first { it is AcademicUiState.Content }
            val snapshot = assertNotNull(vm.widgetSnapshot.value)
            val plan = vm.reminderPlan.value
            assertTrue(plan.alerts.isNotEmpty())
            val gate = CompletableDeferred<Unit>()
            repo.refreshOverride = { gate.await(); throw CampusFailure(DomainError.NetworkUnavailable) }
            vm.onEvent(AcademicUiEvent.Refresh)
            assertTrue(vm.content().isRefreshing)
            assertEquals(snapshot, vm.widgetSnapshot.value)
            assertEquals(plan, vm.reminderPlan.value)
            gate.complete(Unit)
            vm.state.first { it is AcademicUiState.Content && it.isOfflineCached && !it.isRefreshing }
            assertEquals(snapshot, vm.widgetSnapshot.value)
            assertEquals(plan, vm.reminderPlan.value)
            repo.refreshOverride = { throw CampusFailure(DomainError.VpnConflict("连接冲突", true)) }
            vm.onEvent(AcademicUiEvent.Refresh)
            vm.state.first { it is AcademicUiState.Content && "VPN" in it.inlineNotice.orEmpty() }
            assertEquals(snapshot, vm.widgetSnapshot.value)
            assertEquals(plan, vm.reminderPlan.value)
            repo.cacheScope.value = "two"
            // An empty plan confirms removal of the previous profile, not completion of the new load.
            vm.state.first { it is AcademicUiState.VpnConflict }
            assertEquals(CourseReminderPlan(true, emptyList()), vm.reminderPlan.value)
            assertNull(vm.widgetSnapshot.value)
            assertNull(vm.examWidgetSnapshot.value)
            vm.onEvent(AcademicUiEvent.RefreshTimeOutputs)
            assertNull(vm.widgetSnapshot.value)
            repo.refreshOverride = null
            vm.onEvent(AcademicUiEvent.Refresh)
            vm.state.first { it is AcademicUiState.Content }
            assertEquals(CourseReminderSettings(), vm.content().reminderSettings)
            assertNotNull(vm.widgetSnapshot.value)
            repo.cacheScope.value = null
            vm.state.first { it is AcademicUiState.Empty }
            vm.widgetSnapshot.first { it == null }
            vm.examWidgetSnapshot.first { it == null }
            assertEquals(CourseReminderPlan(true, emptyList()), vm.reminderPlan.first { it.ready && it.alerts.isEmpty() })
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
            val repo = FakeRepository().apply {
                cacheScope.value = null
                sessionState.value = CampusAuthSessionState.SignedOut
            }
            // Queue VM jobs on the test loop, but dispatch Refresh inline as soon as the plan is
            // published. A second startup refresh would cancel that queued manual intent.
            val dispatcher = assertIs<CoroutineDispatcher>(coroutineContext[ContinuationInterceptor])
            val vm = AcademicViewModel(repo, dispatcher) { monday }
            withContext(Dispatchers.Unconfined) {
                assertEquals(CourseReminderPlan(true, emptyList()), vm.reminderPlan.first { it.ready })
                assertIs<AcademicUiState.Empty>(vm.state.value)
                vm.onEvent(AcademicUiEvent.Refresh)
            }
            val error = assertIs<AcademicUiState.Error>(vm.state.first { it is AcademicUiState.Error })
            assertIs<DomainError.AuthExpired>(error.error)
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

    private val extra = CustomCourseEntry(title = " 晚自习 ", weekday = 1, firstPeriod = 9, weeks = listOf(17, 16, 0, 16, 31))
    private val rule = CourseOverrideRule("A|1|1", aliasTitle = "代数", customRoom = "三山楼", customToneIndex = 5, note = "作业")
    private val swap = HolidaySwapRule("2026-12-15", HolidaySwapKind.FOLLOW_WEEKDAY, 16, 1)

    @Test fun localProfileSurvivesRestoreExpiryOfflineEditsAndLiveSync() = runBlocking {
        withTimeout(5000) {
            val term = AcademicTerm.forSemester(2026, "3")
            val snapshot = AcademicSnapshot(term, listOf(vmCourse()), emptyList(), emptyList(), 123L)
            val fresh = CompletableDeferred<AcademicSnapshot>()
            val repo = FakeRepository().apply {
                sessionState.value = CampusAuthSessionState.SignedOut
                cachedSnapshot = snapshot
                savedReminders.value = CourseReminderSettings(enabled = true)
                refreshOverride = { fresh.await() }
            }
            val vm = AcademicViewModel(repo, Dispatchers.Unconfined) { monday - 4 * 3600 }
            vm.state.first { it is AcademicUiState.Content }
            assertTrue(vm.content().isOfflineCached)
            assertFalse(vm.content().needsReauth || vm.content().isRefreshing)
            assertEquals(123L, vm.content().cachedAtEpochMillis)
            val widget = assertNotNull(vm.widgetSnapshot.value)
            val plan = vm.reminderPlan.value
            assertTrue(plan.alerts.isNotEmpty())
            assertEquals(0, repo.refreshCount)
            vm.onEvent(AcademicUiEvent.SelectWeek(7))
            repo.sessionState.value = CampusAuthSessionState.Expired
            vm.state.first { it is AcademicUiState.Content && it.needsReauth }
            assertEquals(7, vm.content().selectedWeek)
            assertEquals(widget, vm.widgetSnapshot.value)
            assertEquals(plan, vm.reminderPlan.value)
            vm.onEvent(AcademicUiEvent.CalibrateCurrentWeek(16))
            vm.onEvent(AcademicUiEvent.SaveCustomCourse(extra))
            vm.onEvent(AcademicUiEvent.UpsertCourseOverride(rule))
            vm.onEvent(AcademicUiEvent.SaveHolidaySwap(swap))
            vm.onEvent(AcademicUiEvent.ImportFriendTimetable(friendCode()))
            vm.onEvent(AcademicUiEvent.UpdateDisplayPrefs(TimetableDisplayPrefs(showExamOverlay = false)))
            vm.onEvent(AcademicUiEvent.JumpToToday)
            vm.onEvent(AcademicUiEvent.RefreshTimeOutputs)
            val edited = vm.content()
            assertTrue(edited.isOfflineCached && edited.needsReauth && !edited.isRefreshing)
            assertEquals(123L, edited.cachedAtEpochMillis)
            assertEquals(edited.overlay, repo.overlays["one" to term])
            assertEquals(edited.friendTimetables, repo.friends["one" to term])
            assertEquals(CalendarSource.USER_CALIBRATED, repo.savedCalendar.value?.source)
            assertEquals(0, repo.refreshCount)
            repo.sessionState.value = CampusAuthSessionState.Authenticated
            vm.state.first { it is AcademicUiState.Content && it.isRefreshing }
            vm.onEvent(AcademicUiEvent.SelectWeek(10))
            assertFalse(vm.content().needsReauth)
            assertTrue(vm.content().isRefreshing && vm.content().isOfflineCached)
            assertEquals(123L, vm.content().cachedAtEpochMillis)
            fresh.complete(snapshot.copy(updatedAtEpochMillis = 321L))
            vm.state.first { it is AcademicUiState.Content && !it.isRefreshing }
            val synced = vm.content()
            assertFalse(synced.isOfflineCached || synced.needsReauth)
            assertEquals(321L, synced.cachedAtEpochMillis)
            assertEquals(10, synced.selectedWeek)
            assertEquals(edited.overlay, synced.overlay)
            assertEquals(edited.calendarState, synced.calendarState)
            assertEquals(edited.friendTimetables, synced.friendTimetables)
            assertEquals(edited.displayPrefs, synced.displayPrefs)
            vm.onEvent(AcademicUiEvent.SelectTerm(2026, "3"))
            assertEquals(1, repo.refreshCount)
        }
    }

    @Test fun cachedFailuresStayInlineAndManualRetriesKeepContentEvenWhenExpired() = runBlocking {
        withTimeout(5000) {
            val term = AcademicTerm.forSemester(2026, "3")
            val repo = FakeRepository().apply {
                sessionState.value = CampusAuthSessionState.Expired
                cachedSnapshot = AcademicSnapshot(term, listOf(vmCourse()), emptyList(), emptyList(), 123L)
            }
            val vm = AcademicViewModel(repo, Dispatchers.Unconfined) { monday }
            vm.state.first { it is AcademicUiState.Content && it.needsReauth }
            val errors = listOf(DomainError.AuthExpired("过期"), DomainError.VpnConflict("冲突", true),
                DomainError.NetworkUnavailable, DomainError.Timeout, DomainError.ParseFailure("解析失败"),
                DomainError.HttpFailure(503, "服务不可用"), DomainError.Unknown("未知"))
            for ((i, error) in errors.withIndex()) {
                val gate = CompletableDeferred<Unit>()
                repo.refreshOverride = { gate.await(); throw CampusFailure(error) }
                val event = when (i) {
                    1 -> AcademicUiEvent.RetryAfterVpnConflict
                    2 -> AcademicUiEvent.IgnoreVpnConflictAndRetry
                    else -> AcademicUiEvent.Refresh
                }
                vm.onEvent(event)
                assertTrue(vm.content().isRefreshing)
                assertEquals(i == 2, repo.lastIgnoreVpnConflict)
                gate.complete(Unit)
                vm.state.first { it is AcademicUiState.Content && !it.isRefreshing }
                val local = vm.content()
                assertTrue(local.isOfflineCached && local.needsReauth)
                assertEquals(123L, local.cachedAtEpochMillis)
                assertEquals(listOf(vmCourse()), local.courses)
                val expected = when (error) {
                    is DomainError.AuthExpired -> "校内认证已过期"
                    is DomainError.VpnConflict -> "VPN"
                    else -> "刷新失败"
                }
                assertContains(assertNotNull(local.inlineNotice), expected)
            }
            repo.refreshOverride = { throw CampusFailure(DomainError.AuthExpired("过期")) }
            repo.sessionState.value = CampusAuthSessionState.Authenticated
            vm.state.first { it is AcademicUiState.Content && "认证已过期" in it.inlineNotice.orEmpty() }
            assertTrue(vm.content().needsReauth)
            repo.refreshOverride = { throw CampusFailure(DomainError.NetworkUnavailable) }
            vm.onEvent(AcademicUiEvent.Refresh)
            vm.state.first { it is AcademicUiState.Content && !it.isRefreshing && "刷新失败" in it.inlineNotice.orEmpty() }
            assertFalse(vm.content().needsReauth)
            assertTrue(vm.content().isOfflineCached)
        }
    }

    @Test fun expiredProfileCanStartWithLocalEditsAndRevalidateWithoutDuplicateSync() = runBlocking {
        withTimeout(5000) {
            val repo = FakeRepository().apply { sessionState.value = CampusAuthSessionState.Expired }
            val vm = AcademicViewModel(repo, Dispatchers.Unconfined) { monday }
            vm.state.first { it is AcademicUiState.Error && it.error is DomainError.AuthExpired }
            vm.onEvent(AcademicUiEvent.SaveCustomCourse(extra))
            vm.onEvent(AcademicUiEvent.ImportFriendTimetable(friendCode()))
            assertTrue(vm.content().isOfflineCached && vm.content().needsReauth)
            assertNull(vm.content().cachedAtEpochMillis)
            assertEquals(1, vm.content().friendTimetables.size)
            assertEquals(0, repo.refreshCount)
            val gate = CompletableDeferred<Unit>()
            repo.refreshOverride = { term ->
                repo.sessionState.value = CampusAuthSessionState.Authenticated
                gate.await()
                AcademicSnapshot(term, listOf(vmCourse()), emptyList(), emptyList(), 42L)
            }
            vm.onEvent(AcademicUiEvent.Refresh)
            assertTrue(vm.content().isRefreshing)
            gate.complete(Unit)
            vm.state.first { it is AcademicUiState.Content && !it.isRefreshing }
            assertFalse(vm.content().isOfflineCached || vm.content().needsReauth)
            assertEquals(1, repo.refreshCount)
            assertEquals(1, vm.content().overlay.customCourses.size)
            assertEquals(1, vm.content().friendTimetables.size)
            repo.refreshOverride = {
                repo.sessionState.value = CampusAuthSessionState.Expired
                throw CampusFailure(DomainError.AuthExpired("过期"))
            }
            vm.onEvent(AcademicUiEvent.Refresh)
            vm.state.first { it is AcademicUiState.Content && it.needsReauth && !it.isRefreshing }
            assertContains(assertNotNull(vm.content().inlineNotice), "校内认证已过期")
            assertEquals(42L, vm.content().cachedAtEpochMillis)
            assertEquals(2, repo.refreshCount)
        }
    }

    @Test fun emptyProfileWaitsForAuthenticationAndOnlyThenShowsNetworkFailures() = runBlocking {
        withTimeout(5000) {
            val repo = FakeRepository().apply { sessionState.value = CampusAuthSessionState.SignedOut }
            val vm = AcademicViewModel(repo, Dispatchers.Unconfined) { monday }
            repo.firstCacheRead.await()
            assertIs<AcademicUiState.Empty>(vm.state.value)
            repo.sessionState.value = CampusAuthSessionState.Expired
            vm.state.first { it is AcademicUiState.Error && it.error is DomainError.AuthExpired }
            assertEquals(0, repo.refreshCount)
            val gate = CompletableDeferred<Unit>()
            repo.refreshOverride = { gate.await(); throw CampusFailure(DomainError.VpnConflict("冲突", true)) }
            repo.sessionState.value = CampusAuthSessionState.Authenticated
            vm.state.first { it is AcademicUiState.Loading }
            gate.complete(Unit)
            vm.state.first { it is AcademicUiState.VpnConflict }
            repo.refreshOverride = { throw CampusFailure(DomainError.AuthExpired("过期")) }
            vm.onEvent(AcademicUiEvent.RetryAfterVpnConflict)
            vm.state.first { it is AcademicUiState.Error && it.error is DomainError.AuthExpired }
            assertEquals(2, repo.refreshCount)
        }
    }

    @Test fun refreshAndOfflineFallbackRetainEditsAndCalendarResetKeepsSwaps() = runBlocking {
        withTimeout(5000) {
            val repo = FakeRepository()
            repo.savedReminders.value = CourseReminderSettings(enabled = true)
            val vm = AcademicViewModel(repo, Dispatchers.Unconfined) { monday - 4 * 3600 }
            vm.state.first { it is AcademicUiState.Content }
            val term = vm.content().selectedTerm
            vm.onEvent(AcademicUiEvent.SaveCustomCourse(extra))
            val entry = vm.content().overlay.customCourses.single()
            assertTrue(entry.id.startsWith("custom:"))
            assertEquals(listOf(16, 17), entry.weeks)
            vm.onEvent(AcademicUiEvent.SaveCustomCourse(entry.copy(title = "晚自习")))
            vm.onEvent(AcademicUiEvent.UpsertCourseOverride(rule))
            vm.onEvent(AcademicUiEvent.SaveHolidaySwap(swap))
            vm.onEvent(AcademicUiEvent.ResetCalendarCalibration)
            val expected = TimetableOverlayStoreData(customCourses = listOf(entry), courseOverrides = listOf(rule),
                customHolidaySwaps = listOf(swap))
            assertEquals(expected, repo.overlays["one" to term])
            assertEquals(listOf(swap), vm.content().effectiveHolidaySwaps)
            val items = assertNotNull(vm.widgetSnapshot.value).tomorrowPreviewItems
            val alias = items.first { it.courseId == "A" }
            assertEquals("代数", alias.displayTitle)
            assertEquals("三山楼", alias.room)
            assertEquals(5, alias.toneIndex)
            assertEquals("作业", alias.note)
            assertTrue(items.any { it.courseId == entry.id })
            assertTrue(vm.reminderPlan.value.alerts.any { it.key == "course:2026-12-15:9:${entry.id}" })
            repo.refreshOverride = { AcademicSnapshot(it, listOf(vmCourse()), emptyList(), emptyList(), 1L) }
            vm.onEvent(AcademicUiEvent.Refresh)
            vm.state.first { it is AcademicUiState.Content && !it.isOfflineCached && it.courses.size == 1 }
            assertEquals(expected, vm.content().overlay)
            assertEquals("更新标题", vm.content().courses.single().title)
            assertEquals("代数", vm.content().todaySummary?.displayTitle)
            repo.cachedSnapshot = AcademicSnapshot(term, listOf(vmCourse()), emptyList(), emptyList(), 1L)
            repo.refreshOverride = { throw CampusFailure(DomainError.NetworkUnavailable) }
            val restored = AcademicViewModel(repo, Dispatchers.Unconfined) { monday }
            restored.state.first { it is AcademicUiState.Content && it.isOfflineCached && it.inlineNotice != null }
            assertEquals(expected, restored.content().overlay)
            restored.onEvent(AcademicUiEvent.DeleteHolidaySwap(swap.dateIso))
            restored.onEvent(AcademicUiEvent.ClearCourseOverride(rule.targetCourseKey))
            restored.onEvent(AcademicUiEvent.DeleteCustomCourse(entry.id))
            assertEquals(TimetableOverlayStoreData(), repo.overlays["one" to term])
        }
    }

    private fun vmCourse() = CourseBlockSummary("A", "更新标题", "主楼", 1, 1, 2)

    @Test fun editMadeWhileViewingCacheSurvivesInFlightRefresh() = runBlocking {
        withTimeout(5000) {
            val term = AcademicTerm.forSemester(2026, "3")
            val repo = FakeRepository()
            val cached = AcademicSnapshot(term, listOf(vmCourse()), emptyList(), emptyList(), 1L)
            val fresh = CompletableDeferred<AcademicSnapshot>()
            repo.cachedSnapshot = cached
            repo.refreshOverride = { fresh.await() }
            val vm = AcademicViewModel(repo, Dispatchers.Unconfined) { monday }
            vm.state.first { it is AcademicUiState.Content && it.isOfflineCached }
            vm.onEvent(AcademicUiEvent.UpsertCourseOverride(rule))
            vm.onEvent(AcademicUiEvent.SaveCustomCourse(extra))
            val saved = vm.content().overlay
            fresh.complete(cached.copy(courses = listOf(vmCourse().copy(title = "新教务课名"))))
            vm.state.first { it is AcademicUiState.Content && !it.isOfflineCached }
            assertEquals(saved, vm.content().overlay)
            assertEquals("新教务课名", vm.content().courses.single().title)
            assertEquals(listOf("代数", "晚自习"), vm.widgetSnapshot.value?.todayItems?.map { it.displayTitle })
        }
    }

    @Test fun invalidInputsNeverWriteAndEmptyRuleDeletesOnlyMatchingWeek() = runBlocking {
        withTimeout(5000) {
            val repo = FakeRepository()
            val vm = AcademicViewModel(repo, Dispatchers.Unconfined) { monday }
            vm.state.first { it is AcademicUiState.Content }
            for (bad in listOf(extra.copy(title = " "), extra.copy(specificDateIso = "2026-02-30"),
                extra.copy(customStartMinute = 20), extra.copy(customEndMinute = 1440, customStartMinute = 360),
                extra.copy(customEndMinute = 100, customStartMinute = 200), extra.copy(firstPeriod = 0))) {
                vm.onEvent(AcademicUiEvent.SaveCustomCourse(bad))
                assertNotNull(vm.content().inlineNotice)
            }
            for (bad in listOf(swap.copy(dateIso = "2026-1-01"), swap.copy(dateIso = "2026-02-29"),
                swap.copy(targetWeek = 31), swap.copy(targetWeekday = null), swap.copy(targetWeekday = 8))) {
                vm.onEvent(AcademicUiEvent.SaveHolidaySwap(bad))
                assertNotNull(vm.content().inlineNotice)
            }
            vm.onEvent(AcademicUiEvent.UpsertCourseOverride(rule.copy(applyWeek = 0)))
            assertEquals(0, repo.overlayWrites)
            assertEquals(TimetableOverlayStoreData(), vm.content().overlay)
            vm.onEvent(AcademicUiEvent.SaveCustomCourse(extra.copy(specificDateIso = swap.dateIso, firstPeriod = 11)))
            val once = vm.content().overlay.customCourses.single()
            assertNull(vm.content().inlineNotice)
            assertEquals(2, once.weekday)
            assertEquals(1, once.periodCount)
            vm.onEvent(AcademicUiEvent.UpsertCourseOverride(rule))
            vm.onEvent(AcademicUiEvent.UpsertCourseOverride(rule.copy(applyWeek = 16, aliasTitle = "x".repeat(100),
                customRoom = " ", note = "x".repeat(400), customToneIndex = 8)))
            val cleaned = vm.content().overlay.courseOverrides.last()
            assertEquals(80, cleaned.aliasTitle?.length)
            assertEquals(300, cleaned.note?.length)
            assertNull(cleaned.customRoom)
            assertNull(cleaned.customToneIndex)
            vm.onEvent(AcademicUiEvent.UpsertCourseOverride(CourseOverrideRule(rule.targetCourseKey, 16, aliasTitle = " ")))
            assertEquals(listOf(rule), vm.content().overlay.courseOverrides)
            vm.onEvent(AcademicUiEvent.UpsertCourseOverride(cleaned))
            vm.onEvent(AcademicUiEvent.ClearCourseOverride(rule.targetCourseKey, clearAllWeeks = true))
            assertTrue(vm.content().overlay.courseOverrides.isEmpty())
        }
    }

    @Test fun archiveAndAccountChangesNeverReuseActiveEdits() = runBlocking<Unit> {
        withTimeout(5000) {
            var now = monday - 4 * 3600
            val repo = FakeRepository()
            repo.savedReminders.value = CourseReminderSettings(true)
            repo.refreshOverride = { AcademicSnapshot(it, listOf(vmCourse()), emptyList(), listOf(
                ExamItem("exam1", "物理", "2026-12-14 14:00-16:00", "主楼", "08", "")), 1L) }
            val vm = AcademicViewModel(repo, Dispatchers.Unconfined) { now }
            vm.state.first { it is AcademicUiState.Content }
            vm.onEvent(AcademicUiEvent.SaveCustomCourse(extra))
            vm.onEvent(AcademicUiEvent.ToggleExamOverlay(false))
            assertFalse(repo.savedPrefs.value.showExamOverlay)
            assertFalse(vm.widgetSnapshot.value!!.todayItems.any { it.isExam })
            assertFalse(vm.reminderPlan.value.alerts.any { it.key.startsWith("exam:") })
            vm.onEvent(AcademicUiEvent.ToggleExamOverlay(true))
            val snapshot = assertNotNull(vm.widgetSnapshot.value)
            val plan = vm.reminderPlan.value
            assertTrue(snapshot.todayItems.any { it.isExam })
            assertTrue(plan.alerts.any { it.key.startsWith("exam:") })
            val active = vm.content().overlay
            vm.onEvent(AcademicUiEvent.SelectTerm(2025, "3"))
            vm.state.first { it is AcademicUiState.Content && it.selectedTerm.academicYear == 2025 }
            assertEquals(TimetableOverlayStoreData(), vm.content().overlay)
            now += 60
            vm.onEvent(AcademicUiEvent.SaveCustomCourse(extra.copy(title = "归档")))
            vm.onEvent(AcademicUiEvent.UpsertCourseOverride(rule))
            vm.onEvent(AcademicUiEvent.SaveHolidaySwap(swap))
            vm.onEvent(AcademicUiEvent.ToggleExamOverlay(false))
            assertEquals(vm.content().overlay, repo.overlays["one" to vm.content().selectedTerm])
            assertEquals(snapshot, vm.widgetSnapshot.value)
            assertEquals(plan, vm.reminderPlan.value)
            vm.onEvent(AcademicUiEvent.RefreshTimeOutputs)
            assertEquals(snapshot.copy(generatedAtEpochSeconds = now), vm.widgetSnapshot.value)
            vm.onEvent(AcademicUiEvent.SelectTerm(2026, "3"))
            vm.state.first { it is AcademicUiState.Content && !it.isOfflineCached && it.selectedTerm.academicYear == 2026 }
            assertEquals(active, vm.content().overlay)
            repo.cacheScope.value = "two"
            vm.state.first { it is AcademicUiState.Content && it.overlay.customCourses.isEmpty() }
            assertFalse(vm.widgetSnapshot.value!!.todayItems.any { it.displayTitle == "晚自习" })
            vm.onEvent(AcademicUiEvent.SaveCustomCourse(extra.copy(title = "另一个账号")))
            assertEquals(active, repo.overlays["one" to vm.content().selectedTerm])
            assertEquals("另一个账号", repo.overlays["two" to vm.content().selectedTerm]?.customCourses?.single()?.title)
            repo.cacheScope.value = null
            vm.state.first { it is AcademicUiState.Empty }
            vm.widgetSnapshot.first { it == null }
            vm.examWidgetSnapshot.first { it == null }
        }
    }

    @Test fun emptyRemoteAndNoCacheCanStillShowCustomOnlySchedule() = runBlocking {
        withTimeout(5000) {
            val repo = FakeRepository()
            val term = AcademicTerm.forSemester(2026, "3")
            repo.overlays["one" to term] = TimetableOverlayStoreData(customCourses = listOf(extra.copy(id = "custom:1")))
            repo.refreshOverride = { AcademicSnapshot(it, emptyList(), emptyList(), emptyList(), 0L) }
            val vm = AcademicViewModel(repo, Dispatchers.Unconfined) { monday }
            vm.state.first { it is AcademicUiState.Content && !it.isOfflineCached }
            assertTrue(vm.content().courses.isEmpty())
            assertEquals(RenderedItemOrigin.CUSTOM, vm.content().todaySummary?.renderedItem?.origin)
            assertEquals("晚自习", vm.widgetSnapshot.value?.todayItems?.single()?.displayTitle)
            repo.refreshOverride = { throw CampusFailure(DomainError.NetworkUnavailable) }
            vm.onEvent(AcademicUiEvent.Refresh)
            vm.state.first { it is AcademicUiState.Content && it.inlineNotice != null }
            assertEquals("custom:1", vm.content().todaySummary?.renderedItem?.customCourseId)
        }
    }

    @Test fun debugExercisesEditsWithoutPersistenceAndStoreRejectsUnknownSchemaOrOversize() {
        val vm = AcademicViewModel(null) { monday }
        vm.onEvent(AcademicUiEvent.DebugSetState(AcademicPreset.CONTENT))
        assertTrue(vm.widgetSnapshot.value!!.todayItems.any { it.isExam })
        vm.onEvent(AcademicUiEvent.ToggleExamOverlay(false))
        assertFalse(vm.widgetSnapshot.value!!.todayItems.any { it.isExam })
        vm.onEvent(AcademicUiEvent.SaveCustomCourse(extra))
        vm.onEvent(AcademicUiEvent.SaveHolidaySwap(swap))
        vm.onEvent(AcademicUiEvent.UpsertCourseOverride(rule.copy(targetCourseKey = "math|1|1")))
        val data = vm.content().overlay
        val raw = timetableJson.encodeToString(data).replaceFirst("{", "{\"futureKey\":1,")
        assertEquals(data, timetableJson.decodeFromString<TimetableOverlayStoreData>(raw).normalized())
        assertEquals(TimetableDisplayPrefs(), timetableJson.decodeFromString<TimetableDisplayPrefs>("""{"future":true}"""))
        assertFailsWith<IllegalArgumentException> { data.copy(schemaVersion = 2).normalized() }
        assertFailsWith<IllegalArgumentException> { data.copy(customCourses = List(201) { extra }).normalized() }
        assertFailsWith<IllegalArgumentException> { data.copy(courseOverrides = List(501) { rule }).normalized() }
        assertFailsWith<IllegalArgumentException> { data.copy(customHolidaySwaps = List(101) { swap }).normalized() }
    }

    private fun friendCode(year: Int = 2026): String {
        val term = AcademicTerm.forSemester(year, "3")
        return TimetableShareCodec.encode("好友昵称", term, term.displayLabel,
            listOf(vmCourse().copy(title = "好友专属课程")), UjsAcademicCalendar.defaultConfigFor(term),
            privacyMode = SharePrivacyMode.FULL)
    }

    @Test fun friendEditsAreCappedScopedAndNeverPublishToWidgetOrReminders() = runBlocking {
        withTimeout(5000) {
            val repo = FakeRepository()
            repo.savedReminders.value = CourseReminderSettings(true)
            val vm = AcademicViewModel(repo, Dispatchers.Unconfined) { monday - 4 * 3600 }
            vm.state.first { it is AcademicUiState.Content }
            val term = vm.content().selectedTerm
            val widget = assertNotNull(vm.widgetSnapshot.value)
            val plan = vm.reminderPlan.value
            assertTrue(plan.alerts.isNotEmpty())
            vm.onEvent(AcademicUiEvent.ImportFriendTimetable("bad code"))
            assertNotNull(vm.content().inlineNotice)
            assertEquals(0, repo.friendWrites)
            vm.onEvent(AcademicUiEvent.ImportFriendTimetable(friendCode(2025), "  小\n明  "))
            val friend = vm.content().friendTimetables.single()
            assertEquals("小明", friend.nickname)
            assertTrue(friend.id.matches(Regex("friend:[0-9a-f]+")))
            assertContains(assertNotNull(vm.content().inlineNotice), "2025-2026 第一学期")
            vm.onEvent(AcademicUiEvent.RenameFriendTimetable(friend.id, "\n \u007f"))
            assertEquals(1, repo.friendWrites)
            vm.onEvent(AcademicUiEvent.RenameFriendTimetable(friend.id, "改".repeat(30)))
            assertEquals("改".repeat(24), vm.content().friendTimetables.single().nickname)
            repeat(3) { vm.onEvent(AcademicUiEvent.ImportFriendTimetable(friendCode())) }
            assertEquals(4, vm.content().friendTimetables.map { it.id }.distinct().size)
            assertNull(vm.content().inlineNotice)
            vm.onEvent(AcademicUiEvent.ImportFriendTimetable(friendCode()))
            assertContains(assertNotNull(vm.content().inlineNotice), "最多保存 4 份")
            assertEquals(5, repo.friendWrites)
            vm.onEvent(AcademicUiEvent.RemoveFriendTimetable(friend.id))
            assertFalse(vm.content().friendTimetables.any { it.id == friend.id })
            assertEquals(3, vm.content().friendTimetables.size)
            assertEquals(vm.content().friendTimetables, repo.friends["one" to term])
            vm.onEvent(AcademicUiEvent.RefreshTimeOutputs)
            assertEquals(widget, vm.widgetSnapshot.value)
            assertEquals(plan, vm.reminderPlan.value)
            vm.onEvent(AcademicUiEvent.DebugSetState(AcademicPreset.CONTENT))
            assertTrue(vm.content().friendTimetables.isEmpty())
            vm.onEvent(AcademicUiEvent.ImportFriendTimetable(friendCode()))
            assertEquals(1, vm.content().friendTimetables.size)
            assertEquals(6, repo.friendWrites)
        }
    }

    @Test fun friendsSurviveRefreshAndOfflineCacheButNeverCrossScopeOrTerm() = runBlocking {
        withTimeout(5000) {
            val repo = FakeRepository()
            val vm = AcademicViewModel(repo, Dispatchers.Unconfined) { monday }
            vm.state.first { it is AcademicUiState.Content }
            val term = vm.content().selectedTerm
            vm.onEvent(AcademicUiEvent.ImportFriendTimetable(friendCode()))
            val saved = vm.content().friendTimetables
            vm.onEvent(AcademicUiEvent.Refresh)
            vm.state.first { it is AcademicUiState.Content && !it.isRefreshing }
            assertEquals(saved, vm.content().friendTimetables)
            vm.onEvent(AcademicUiEvent.SelectTerm(2025, "3"))
            vm.state.first { it is AcademicUiState.Content && it.selectedTerm.academicYear == 2025 }
            assertTrue(vm.content().friendTimetables.isEmpty())
            vm.onEvent(AcademicUiEvent.SelectTerm(2026, "3"))
            vm.state.first { it is AcademicUiState.Content && it.selectedTerm == term }
            assertEquals(saved, vm.content().friendTimetables)
            repo.cacheScope.value = "two"
            vm.state.first { it is AcademicUiState.Content && it.friendTimetables.isEmpty() }
            vm.onEvent(AcademicUiEvent.ImportFriendTimetable(friendCode(), "另一个账号"))
            assertEquals(saved, repo.friends["one" to term])
            assertEquals("另一个账号", repo.friends["two" to term]?.single()?.nickname)
            repo.cacheScope.value = null
            vm.state.first { it is AcademicUiState.Empty }
            repo.cachedSnapshot = AcademicSnapshot(term, listOf(vmCourse()), emptyList(), emptyList(), 1L)
            repo.refreshOverride = { throw CampusFailure(DomainError.NetworkUnavailable) }
            repo.cacheScope.value = "one"
            vm.state.first { it is AcademicUiState.Content && it.isOfflineCached && it.inlineNotice != null }
            assertEquals(saved, vm.content().friendTimetables)
        }
    }

    @Test fun failedFriendReadProtectsStoredDataUntilRefreshSucceeds() = runBlocking {
        withTimeout(5000) {
            val repo = FakeRepository()
            val term = AcademicTerm.forSemester(2026, "3")
            val saved = listOf(SharedTimetable("friend:aa", "原好友", "2026-3", "", SharePrivacyMode.BUSY_ONLY, emptyList()))
            repo.friends["one" to term] = saved
            repo.failFriends = true
            val vm = AcademicViewModel(repo, Dispatchers.Unconfined) { monday }
            vm.state.first { it is AcademicUiState.Content }
            assertNotNull(vm.content().inlineNotice)
            vm.onEvent(AcademicUiEvent.ImportFriendTimetable(friendCode()))
            assertContains(assertNotNull(vm.content().inlineNotice), "未能读取")
            vm.onEvent(AcademicUiEvent.RemoveFriendTimetable("friend:aa"))
            assertEquals(0, repo.friendWrites)
            assertEquals(saved, repo.friends["one" to term])
            repo.failFriends = false
            vm.onEvent(AcademicUiEvent.Refresh)
            vm.state.first { it is AcademicUiState.Content && it.friendTimetables == saved }
            vm.onEvent(AcademicUiEvent.ImportFriendTimetable(friendCode()))
            assertEquals(2, repo.friends["one" to term]?.size)
        }
    }

    @Test fun evaluationNoticeKeepsCachedBookThroughControlsAndClearsAfterRecovery() = runBlocking {
        withTimeout(5000) {
            val notice = GradeEvaluationNotice(listOf("2026-2027学年1学期"), queryBlocked = true)
            val book = GradeBookSnapshot(
                listOf(GradeItem("A", "数学", "2026-2027 第一学期", 3.0, "90", 4.0, true)),
                auditSource = AuditClassificationSource.ACADEMIC_AUDIT_SYNCED, updatedAtEpochMillis = 123L,
            )
            assertNull(Json.decodeFromString<GradeBookSnapshot>("""{"grades":[]}""").evaluationNotice)
            val repo = FakeRepository().apply {
                cachedGradesBook = book
                allGradesRefreshOverride = { GradeBookSnapshot(emptyList(), updatedAtEpochMillis = 456L, evaluationNotice = notice) }
            }
            val vm = AcademicViewModel(repo, Dispatchers.Unconfined) { monday }
            vm.state.first { it is AcademicUiState.Content }
            vm.onEvent(AcademicUiEvent.SelectTab(AcademicTab.GRADES))
            vm.state.first { it is AcademicUiState.Content && it.gradesState.evaluationNotice != null }
            for (event in listOf(
                AcademicUiEvent.SelectGradesScope(GradesScope.Term(2026, "3", "2026-2027 第一学期")),
                AcademicUiEvent.SetGradeFilterPreset(GradeFilterPreset.ONLY_FAILED),
                AcademicUiEvent.SetGradeSortMode(GradeSortMode.CREDIT_DESC),
                AcademicUiEvent.SetGradeSearchQuery("无结果"),
                AcademicUiEvent.SetCustomGpaMode(true),
                AcademicUiEvent.RefreshGrades,
            )) {
                vm.onEvent(event)
                val state = vm.content().gradesState
                assertEquals(notice.copy(preservedCachedGrades = true), state.evaluationNotice)
                assertEquals(1, state.totalAllGradesCount)
                assertEquals(123L, state.cachedAtEpochMillis)
                assertEquals(book.auditSource, state.auditSource)
                assertNull(state.error)
            }
            repo.allGradesRefreshOverride = { GradeBookSnapshot(emptyList(), updatedAtEpochMillis = 789L) }
            vm.onEvent(AcademicUiEvent.RefreshGrades)
            vm.state.first { it is AcademicUiState.Content && it.gradesState.cachedAtEpochMillis == 789L }
            assertNull(vm.content().gradesState.evaluationNotice)
            assertEquals(0, vm.content().gradesState.totalAllGradesCount)
        }
    }

    @Test fun evaluationBlockKeepsTermFallbackAndResetsOnAccountAndDebugChanges() = runBlocking {
        withTimeout(5000) {
            val repo = FakeRepository().apply {
                refreshOverride = { term ->
                    AcademicSnapshot(term, emptyList(), listOf(
                        GradeItem("T", "数学", term.displayLabel, 3.0, "90", 4.0, true)
                    ), emptyList(), 321L)
                }
                allGradesRefreshOverride = { GradeBookSnapshot(emptyList(), evaluationNotice = GradeEvaluationNotice()) }
            }
            val vm = AcademicViewModel(repo, Dispatchers.Unconfined) { monday }
            vm.state.first { it is AcademicUiState.Content }
            vm.onEvent(AcademicUiEvent.SelectTab(AcademicTab.GRADES))
            vm.state.first { it is AcademicUiState.Content && it.gradesState.evaluationNotice != null }
            assertEquals(321L, vm.content().gradesState.cachedAtEpochMillis)
            assertEquals(1, vm.content().gradesState.totalAllGradesCount)
            assertTrue(vm.content().gradesState.evaluationNotice!!.preservedCachedGrades)
            repo.allGradesRefreshOverride = { GradeBookSnapshot(emptyList(), updatedAtEpochMillis = 999L) }
            repo.cacheScope.value = "two"
            vm.state.first { it is AcademicUiState.Content && it.gradesState.cachedAtEpochMillis == 999L }
            assertNull(vm.content().gradesState.evaluationNotice)
            assertEquals(0, vm.content().gradesState.totalAllGradesCount)
            repo.allGradesRefreshOverride = { GradeBookSnapshot(emptyList(), evaluationNotice = GradeEvaluationNotice()) }
            vm.onEvent(AcademicUiEvent.RefreshGrades)
            vm.state.first { it is AcademicUiState.Content && it.gradesState.evaluationNotice != null }
            vm.onEvent(AcademicUiEvent.DebugSetState(AcademicPreset.CONTENT))
            assertNull(vm.content().gradesState.evaluationNotice)
        }
    }

    @Test fun gradesDomainIsDecoupledFromTimetableTermAndSupportsCustomGpa() = runBlocking {
        withTimeout(5000) {
            val repo = FakeRepository()
            val sampleBook = GradeBookSnapshot(
                grades = GradeGpaCalculator.ensureRecordKeys(
                    listOf(
                        GradeItem(
                            courseId = "C1", courseName = "高等数学", termLabel = "2024-2025 第一学期",
                            credit = 4.0, scoreText = "90", gradePoint = 4.0, isPassed = true,
                            academicYear = 2024, semesterCode = "3", courseNature = "必修课",
                            courseCategory = "通识教育必修", examNature = "正常考试",
                        ),
                        GradeItem(
                            courseId = "C2", courseName = "计划外课", termLabel = "2024-2025 第一学期",
                            credit = 2.0, scoreText = "70", gradePoint = 2.0, isPassed = true,
                            academicYear = 2024, semesterCode = "3", courseNature = "必修课",
                            courseCategory = "专业基础必修", examNature = "正常考试",
                            isOutsidePlanOther = true,
                        ),
                        GradeItem(
                            courseId = "C3", courseName = "艺术鉴赏", termLabel = "2025-2026 第一学期",
                            credit = 2.0, scoreText = "95", gradePoint = 4.5, isPassed = true,
                            academicYear = 2025, semesterCode = "3", courseNature = "校选修课",
                            courseCategory = "通识教育选修", examNature = "正常考试",
                            isSchoolElective = true,
                        ),
                    ),
                ),
                auditSource = AuditClassificationSource.ACADEMIC_AUDIT_SYNCED,
                outsidePlanCourseKeys = setOf("C2"),
                updatedAtEpochMillis = 999L,
            )
            repo.allGradesRefreshOverride = { sampleBook }
            val vm = AcademicViewModel(repo, Dispatchers.Unconfined) { monday }
            vm.state.first { it is AcademicUiState.Content }
            val initialTimetableTerm = vm.content().selectedTerm

            // Switching to GRADES triggers independent all-undergraduate sync
            vm.onEvent(AcademicUiEvent.SelectTab(AcademicTab.GRADES))
            vm.state.first { it is AcademicUiState.Content && it.gradesState.totalAllGradesCount == 3 && !it.gradesState.isRefreshing }
            assertEquals(1, repo.allGradesRefreshCount)
            assertEquals(GradesScope.All, vm.content().gradesState.selectedScope)

            // Switching grades scope never mutates timetable term
            val termScope = GradesScope.Term(2024, "3", "2024-2025 第一学期")
            vm.onEvent(AcademicUiEvent.SelectGradesScope(termScope))
            assertEquals(termScope, vm.content().gradesState.selectedScope)
            assertEquals(2, vm.content().gradesState.totalCountInScope)
            assertEquals(initialTimetableTerm, vm.content().selectedTerm)

            // Switching timetable term never clears grades book or scope
            vm.onEvent(AcademicUiEvent.SelectTerm(2025, "12"))
            vm.state.first { it is AcademicUiState.Content && it.selectedTerm == AcademicTerm.forSemester(2025, "12") }
            assertEquals(3, vm.content().gradesState.totalAllGradesCount)
            assertEquals(termScope, vm.content().gradesState.selectedScope)

            // Custom GPA mode: enter -> clear -> toggle C1 only -> exit resets
            vm.onEvent(AcademicUiEvent.SelectGradesScope(GradesScope.All))
            vm.onEvent(AcademicUiEvent.SetCustomGpaMode(true))
            assertTrue(vm.content().gradesState.isCustomGpaMode)
            assertEquals(3, vm.content().gradesState.customSummary.countedCourseCount)

            vm.onEvent(AcademicUiEvent.ApplyCustomGpaPreset(CustomGpaPreset.CLEAR_ALL))
            assertEquals(0, vm.content().gradesState.customSummary.countedCourseCount)
            assertNull(vm.content().gradesState.customSummary.gpa)

            val c1Key = sampleBook.grades.first { it.courseId == "C1" }.recordKey
            vm.onEvent(AcademicUiEvent.ToggleCustomGpaCourse(c1Key))
            assertEquals(1, vm.content().gradesState.customSummary.countedCourseCount)
            assertEquals(4.0, vm.content().gradesState.customSummary.gpa)

            vm.onEvent(AcademicUiEvent.SetCustomGpaMode(false))
            assertFalse(vm.content().gradesState.isCustomGpaMode)
            assertEquals(0, vm.content().gradesState.customSummary.countedCourseCount)
        }
    }
}
