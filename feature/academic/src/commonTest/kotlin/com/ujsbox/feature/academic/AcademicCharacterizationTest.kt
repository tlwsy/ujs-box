package com.ujsbox.feature.academic

import com.ujsbox.schoolauth.CampusAuthSessionState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * P0 characterization safety net locking down Academic core flows:
 * timetable loading, lazy grades loading, edit-and-save overlay persistence,
 * and share/export round-tripping before splitting AcademicContracts and UI files.
 */
class AcademicCharacterizationTest {
    private val monday = Instant.parse("2026-12-14T10:30:00+08:00").epochSeconds
    private val activeTerm = AcademicTerm.forSemester(2026, "3")

    private fun AcademicViewModel.content() = assertIs<AcademicUiState.Content>(state.value)

    private class CharacterizationRepository(
        private val term: AcademicTerm,
    ) : AcademicRepository {
        override val cacheScope = MutableStateFlow<String?>("student-a")
        override val sessionState = MutableStateFlow<CampusAuthSessionState>(CampusAuthSessionState.Authenticated)

        var cachedSnapshot: AcademicSnapshot? = null
        var liveRefreshOverride: (suspend (AcademicTerm) -> AcademicSnapshot)? = null
        var timetableRefreshCount = 0
        var allGradesRefreshCount = 0
        var allGradesSnapshot = GradeBookSnapshot(emptyList())

        val storedOverlays = mutableMapOf<Pair<String, AcademicTerm>, TimetableOverlayStoreData>()
        val storedFriends = mutableMapOf<Pair<String, AcademicTerm>, List<SharedTimetable>>()
        private var storedCalendar: TermCalendarConfig? = null
        private var storedDisplayPrefs = TimetableDisplayPrefs()
        private var storedReminderSettings = CourseReminderSettings()

        override suspend fun cached(term: AcademicTerm): AcademicSnapshot? = cachedSnapshot

        override suspend fun refresh(term: AcademicTerm, ignoreVpnConflict: Boolean): AcademicSnapshot {
            timetableRefreshCount++
            liveRefreshOverride?.let { return it(term) }
            return AcademicSnapshot(
                term = term,
                courses = listOf(
                    CourseBlockSummary("MATH101", "高等数学", "三江楼 201", weekday = 1, firstPeriod = 1, periodCount = 2, credit = 4.0),
                    CourseBlockSummary("PHYS101", "大学物理", "三山楼 305", weekday = 2, firstPeriod = 3, periodCount = 2, credit = 3.5),
                ),
                grades = emptyList(),
                exams = listOf(ExamItem("EX1", "高等数学", "2026-12-18 09:00-11:00", "三江楼 201", "12", "")),
                updatedAtEpochMillis = 2_000L,
            )
        }

        override suspend fun cachedAllGrades(): GradeBookSnapshot? = null

        override suspend fun refreshAllGrades(ignoreVpnConflict: Boolean): GradeBookSnapshot {
            allGradesRefreshCount++
            return allGradesSnapshot
        }

        override suspend fun readCalendar(scope: String, term: AcademicTerm) = storedCalendar
        override suspend fun writeCalendar(scope: String, term: AcademicTerm, config: TermCalendarConfig) {
            storedCalendar = config
        }
        override suspend fun resetCalendar(scope: String, term: AcademicTerm) {
            storedCalendar = null
        }

        override suspend fun readDisplayPrefs(scope: String?) = storedDisplayPrefs
        override suspend fun writeDisplayPrefs(scope: String?, prefs: TimetableDisplayPrefs) {
            storedDisplayPrefs = prefs
        }

        override suspend fun readReminderSettings(scope: String?) = storedReminderSettings
        override suspend fun writeReminderSettings(scope: String?, settings: CourseReminderSettings) {
            storedReminderSettings = settings
        }

        override suspend fun readOverlay(scope: String, term: AcademicTerm) =
            storedOverlays[scope to term] ?: TimetableOverlayStoreData()
        override suspend fun writeOverlay(scope: String, term: AcademicTerm, overlay: TimetableOverlayStoreData) {
            storedOverlays[scope to term] = overlay
        }

        override suspend fun readFriendTimetables(scope: String, term: AcademicTerm) =
            storedFriends[scope to term].orEmpty()
        override suspend fun writeFriendTimetables(scope: String, term: AcademicTerm, friends: List<SharedTimetable>) {
            storedFriends[scope to term] = friends
        }
    }

    @Test
    fun timetableLoadMainPathShowsCachedThenLiveProjectionAndWidget() = runBlocking {
        withTimeout(5_000) {
            val gate = CompletableDeferred<AcademicSnapshot>()
            val repo = CharacterizationRepository(activeTerm).apply {
                cachedSnapshot = AcademicSnapshot(
                    term = activeTerm,
                    courses = listOf(CourseBlockSummary("MATH101", "高等数学(缓存)", "三江楼 101", 1, 1, 2, credit = 4.0)),
                    grades = emptyList(),
                    exams = emptyList(),
                    updatedAtEpochMillis = 1_000L,
                )
                liveRefreshOverride = { gate.await() }
            }

            val vm = AcademicViewModel(repo, Dispatchers.Unconfined) { monday }
            val cachedContent = assertIs<AcademicUiState.Content>(vm.state.first { it is AcademicUiState.Content })
            assertTrue(cachedContent.isOfflineCached)
            assertTrue(cachedContent.isRefreshing)
            assertEquals("高等数学(缓存)", cachedContent.courses.single().title)

            gate.complete(
                AcademicSnapshot(
                    term = activeTerm,
                    courses = listOf(
                        CourseBlockSummary("MATH101", "高等数学", "三江楼 201", 1, 1, 2, credit = 4.0),
                        CourseBlockSummary("PHYS101", "大学物理", "三山楼 305", 1, 3, 2, credit = 3.5),
                    ),
                    grades = emptyList(),
                    exams = emptyList(),
                    updatedAtEpochMillis = 2_000L,
                ),
            )

            val live = assertIs<AcademicUiState.Content>(vm.state.first { it is AcademicUiState.Content && !it.isRefreshing })
            assertFalse(live.isOfflineCached)
            assertEquals(2_000L, live.cachedAtEpochMillis)
            assertEquals(16, live.selectedWeek)
            assertEquals(16, live.renderedWeek?.week)
            assertEquals(2, live.courses.size)
            assertEquals(TodaySchedulePhase.ONGOING, live.todaySummary?.phase)
            assertNotNull(vm.widgetSnapshot.value)
            assertEquals(1, repo.timetableRefreshCount)
        }
    }

    @Test
    fun gradesLazyLoadDefersFetchUntilGradesTabAndAvoidsRedundantReloads() = runBlocking {
        withTimeout(5_000) {
            val repo = CharacterizationRepository(activeTerm).apply {
                allGradesSnapshot = GradeBookSnapshot(
                    grades = GradeGpaCalculator.ensureRecordKeys(
                        listOf(
                            GradeItem(
                                courseId = "MATH101", courseName = "高等数学", termLabel = "2026-2027 第一学期",
                                credit = 4.0, scoreText = "92", gradePoint = 4.2, isPassed = true,
                                academicYear = 2026, semesterCode = "3", courseNature = "必修课",
                            ),
                        ),
                    ),
                    auditSource = AuditClassificationSource.ACADEMIC_AUDIT_SYNCED,
                    updatedAtEpochMillis = 3_000L,
                )
            }

            val vm = AcademicViewModel(repo, Dispatchers.Unconfined) { monday }
            vm.state.first { it is AcademicUiState.Content && !it.isRefreshing }
            assertEquals(AcademicTab.TIMETABLE, vm.content().activeTab)
            assertEquals(0, repo.allGradesRefreshCount)

            // First switch to GRADES triggers lazy fetch.
            vm.onEvent(AcademicUiEvent.SelectTab(AcademicTab.GRADES))
            vm.state.first {
                it is AcademicUiState.Content && it.activeTab == AcademicTab.GRADES &&
                    !it.gradesState.isRefreshing && it.gradesState.totalAllGradesCount == 1
            }
            assertEquals(1, repo.allGradesRefreshCount)

            // Switching away and back reuses already-synced grades without extra HTTP call.
            vm.onEvent(AcademicUiEvent.SelectTab(AcademicTab.TIMETABLE))
            vm.onEvent(AcademicUiEvent.SelectTab(AcademicTab.GRADES))
            assertEquals(1, repo.allGradesRefreshCount)

            // Manual refresh forces a second fetch.
            vm.onEvent(AcademicUiEvent.RefreshGrades)
            vm.state.first { it is AcademicUiState.Content && !it.gradesState.isRefreshing }
            assertEquals(2, repo.allGradesRefreshCount)
        }
    }

    @Test
    fun editSaveMainPathPersistsOverlayAndProjectsImmediatelyIntoTimetable() = runBlocking {
        withTimeout(5_000) {
            val repo = CharacterizationRepository(activeTerm)
            val vm = AcademicViewModel(repo, Dispatchers.Unconfined) { monday }
            vm.state.first { it is AcademicUiState.Content && !it.isRefreshing }

            val custom = CustomCourseEntry(title = "算法讨论", weekday = 1, firstPeriod = 9, periodCount = 2, weeks = listOf(16))
            val override = CourseOverrideRule(
                targetCourseKey = TimetableOverlayKeys.courseKey(vm.content().courses.first()),
                aliasTitle = "高数强化",
                customRoom = "主楼 404",
                note = "带计算器",
            )
            val swap = HolidaySwapRule(
                dateIso = "2026-12-16",
                kind = HolidaySwapKind.FOLLOW_WEEKDAY,
                targetWeek = 16,
                targetWeekday = 1,
            )

            vm.onEvent(AcademicUiEvent.SaveCustomCourse(custom))
            vm.onEvent(AcademicUiEvent.UpsertCourseOverride(override))
            vm.onEvent(AcademicUiEvent.SaveHolidaySwap(swap))

            val updated = vm.content()
            assertEquals(updated.overlay, repo.storedOverlays["student-a" to activeTerm])
            assertEquals(1, updated.overlay.customCourses.size)
            assertEquals(1, updated.overlay.courseOverrides.size)
            assertTrue(swap in updated.effectiveHolidaySwaps)

            val mondaySlots = assertNotNull(updated.renderedWeek).days.first().slots
            assertTrue(mondaySlots.any { it.primary.displayTitle == "高数强化" && it.primary.course.room == "主楼 404" })
            assertTrue(mondaySlots.any { it.primary.displayTitle == "算法讨论" && it.primary.origin == RenderedItemOrigin.CUSTOM })
            assertTrue(assertNotNull(vm.widgetSnapshot.value).todayItems.any { it.displayTitle == "算法讨论" })
        }
    }

    @Test
    fun shareAndExportMainPathRoundTripsShareCodeAndBuildsIcsFromViewModelState() = runBlocking {
        withTimeout(5_000) {
            val repo = CharacterizationRepository(activeTerm)
            val vm = AcademicViewModel(repo, Dispatchers.Unconfined) { monday }
            vm.state.first { it is AcademicUiState.Content && !it.isRefreshing }

            vm.onEvent(AcademicUiEvent.SaveCustomCourse(CustomCourseEntry(title = "社团活动", weekday = 3, firstPeriod = 5, weeks = listOf(16))))
            val snapshot = vm.content()
            val calendar = UjsAcademicCalendar.defaultConfigFor(snapshot.selectedTerm)

            // Share code export -> import round-trip through AcademicViewModel.
            val shareCode = TimetableShareCodec.encode(
                nickname = "小明",
                term = snapshot.selectedTerm,
                termLabel = snapshot.termLabel,
                courses = snapshot.courses,
                termConfig = calendar,
                overlay = snapshot.overlay,
                privacyMode = SharePrivacyMode.FULL,
            )
            assertTrue(shareCode.startsWith("UJSKB1:"))

            vm.onEvent(AcademicUiEvent.ImportFriendTimetable(shareCode, "同桌"))
            val friend = vm.content().friendTimetables.single()
            assertEquals("同桌", friend.nickname)
            assertEquals(friend, repo.storedFriends["student-a" to activeTerm]?.single())
            assertTrue(friend.slots.any { it.title == "社团活动" })

            // Calendar ICS export from the same ViewModel state.
            val ics = IcsCalendarExporter.exportTerm(
                term = snapshot.selectedTerm,
                termLabel = snapshot.termLabel,
                courses = snapshot.courses,
                termConfig = calendar,
                overlay = snapshot.overlay,
                exams = snapshot.exams,
                options = CalendarExportOptions(includeExams = true, reminderMinutes = 15),
                generatedAtEpochSeconds = monday,
            )
            assertEquals("ujsbox-timetable-2026-3.ics", ics.filename)
            assertTrue(ics.events.any { it.title == "社团活动" })
            assertTrue(ics.events.any { it.isExam && "高等数学" in it.title })
            assertContains(ics.icsContent, "BEGIN:VCALENDAR\r\n")
            assertContains(ics.icsContent, "END:VCALENDAR\r\n")
        }
    }
}
