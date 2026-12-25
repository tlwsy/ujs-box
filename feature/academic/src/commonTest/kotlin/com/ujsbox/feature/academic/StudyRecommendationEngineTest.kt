package com.ujsbox.feature.academic

import kotlinx.datetime.LocalDate
import kotlin.test.*

class StudyRecommendationEngineTest {
    private val monday = LocalDate.parse("2026-03-30")
    private val summer = LocalDate.parse("2026-04-06")
    private val calendar = TermCalendarConfig("2025-12", monday.toString(), 12, CalendarSource.USER_CALIBRATED)
    private val first = CourseBlockSummary("a", "课程一", "三江楼301", 1, 1, 2)
    private val next = CourseBlockSummary("b", "课程二", "三山楼305", 1, 5, 2)
    private val exam = ExamItem("e", "物理", "2026-03-30(13:15-15:15)", "实践楼401", "", "")
    private val filter = classroomFilter(monday, 600).copy(
        selectedPeriods = listOf(3, 4), buildings = listOf(ClassroomFilterOption("S", "三山楼")),
    )

    private fun room(
        name: String, until: Int = 4, capacity: Int = 40, campus: String = "本部",
    ) = EmptyClassroomItem(name, name, campus, campus, name.dropLast(3), name.dropLast(3), 1,
        capacity, null, until, null, null, false, "")

    private fun result(
        minute: Int = 580, courses: List<CourseBlockSummary> = listOf(first, next),
        date: LocalDate = monday, today: LocalDate = date, selected: EmptyClassroomFilterState = filter,
        rooms: List<EmptyClassroomItem> = emptyList(), probed: Boolean = true,
        overlay: TimetableOverlayStoreData = TimetableOverlayStoreData(), exams: List<ExamItem> = emptyList(),
        prefs: TimetableDisplayPrefs = TimetableDisplayPrefs(),
    ): StudyRecommendation {
        val projection = TimetableMerger.Projection(courses, calendar, overlay, exams, prefs)
        return StudyRecommendationEngine.fromProjection(date, projection).recommend(
            selected.copy(selectedDateIso = date.toString()), rooms, probed, UjsClassSchedule.epochSeconds(today, minute),
        )
    }

    @Test fun todayUsesWholeRemainingPeriodsAndNextClassEvenWhileInClass() {
        val before = result(480, listOf(next.copy(firstPeriod = 3)))
        assertEquals(StudyGapPhase.BEFORE_FIRST_CLASS, before.phase)
        assertEquals(140, before.gapMinutes)
        assertEquals(listOf(1, 2), before.suggestedPeriods)
        assertEquals("三山楼", before.anchorBuilding)
        val gap = result(510)
        assertEquals(StudyGapPhase.BETWEEN_CLASSES, gap.phase)
        assertEquals(listOf(3, 4), gap.suggestedPeriods)
        assertEquals("三江楼", gap.previousBuilding)
        assertEquals("三山楼305", gap.anchorRoom)
        assertEquals("S", gap.anchorBuildingOptionId)
        assertEquals(230, gap.gapMinutes)
        assertEquals(gap, result(580))
        assertEquals(listOf(4), result(640).suggestedPeriods)
        val after = result(820)
        assertEquals(StudyGapPhase.AFTER_CLASSES, after.phase)
        assertEquals("三山楼", after.anchorBuilding)
        assertEquals((7..11).toList(), after.suggestedPeriods)
        assertEquals(StudyGapPhase.AFTER_CLASSES, result(920).phase)
        assertEquals(StudyGapPhase.DAY_FINISHED, result(1300).phase)
        assertEquals(StudyGapPhase.NO_CLASS_TODAY, result(courses = emptyList()).phase)
        val none = StudyRecommendationEngine.missing(monday).recommend(filter, emptyList(), false)
        assertEquals(StudyGapPhase.NO_TIMETABLE, none.phase)
        assertTrue(none.detail.contains("同步"))
        assertTrue(none.suggestedPeriods.isEmpty())
    }

    @Test fun staggerSummerAndOverlappingCoursesUseActualClockEndpoints() {
        assertEquals(260, result(500, date = summer).gapMinutes)
        val morning = first.copy(firstPeriod = 3)
        val late = next.copy(firstPeriod = 7)
        assertEquals(220, result(620, listOf(morning, late)).gapMinutes) // 11:50 to 15:30
        assertEquals(250, result(620, listOf(morning, late), summer).gapMinutes)
        assertEquals(210, result(630, listOf(morning.copy(room = "三山楼"), late)).gapMinutes)
        val nested = first.copy(courseId = "c", periodCount = 1)
        assertEquals(listOf(3, 4), result(500, listOf(first, nested, next)).suggestedPeriods)
        val adjacent = first.copy(courseId = "c", firstPeriod = 3, periodCount = 2)
        val later = result(500, listOf(first, adjacent, late))
        assertEquals(listOf(5, 6), later.suggestedPeriods)
        assertEquals(StudyGapPhase.BETWEEN_CLASSES, later.phase)
    }

    @Test fun futureDateUsesSelectionAndNeverTheCurrentTime() {
        val gap = result(1380, date = summer, today = monday)
        assertEquals(summer.toString(), gap.dateIso)
        assertEquals("三山楼", gap.anchorBuilding)
        assertEquals(StudyGapPhase.BETWEEN_CLASSES, gap.phase)
        assertEquals(260, gap.gapMinutes)
        val after = result(10, date = summer, today = monday, selected = filter.copy(selectedPeriods = listOf(9, 10)))
        assertEquals(StudyGapPhase.AFTER_CLASSES, after.phase)
        assertEquals("三山楼", after.anchorBuilding)
        assertEquals(StudyGapPhase.NO_CLASS_TODAY, result(date = LocalDate.parse("2026-04-01"), today = monday).phase)
        val adjacent = result(today = summer, courses = listOf(first, next.copy(firstPeriod = 3)),
            selected = filter.copy(selectedPeriods = listOf(1, 2)), rooms = listOf(room("三山楼101")))
        assertEquals("三山楼", adjacent.anchorBuilding)
        assertTrue(adjacent.suggestedPeriods.isEmpty())
        assertFalse(adjacent.recommendedRooms.single().fitsEntireGap)
    }

    @Test fun projectionHonorsCalendarOverridesCustomEntriesAndExactExamTimes() {
        val off = TimetableOverlayStoreData(customHolidaySwaps = listOf(HolidaySwapRule(monday.toString(), HolidaySwapKind.DAY_OFF)))
        assertEquals(StudyGapPhase.NO_CLASS_TODAY, result(overlay = off).phase)
        val move = HolidaySwapRule(monday.toString(), HolidaySwapKind.FOLLOW_WEEKDAY, 2, 3)
        val wednesday = next.copy(weekday = 3, weeks = listOf(2))
        val swapped = off.copy(customHolidaySwaps = listOf(move))
        assertEquals(StudyGapPhase.BEFORE_FIRST_CLASS, result(courses = listOf(wednesday), overlay = swapped).phase)
        val hidden = CourseOverrideRule(TimetableOverlayKeys.courseKey(wednesday), isCancelled = true)
        val entry = CustomCourseEntry("custom", "实验", "机械楼401", 3, 7)
        val changed = swapped.copy(courseOverrides = listOf(hidden), customCourses = listOf(entry))
        assertEquals("机械楼", result(courses = listOf(wednesday), overlay = changed).anchorBuilding)
        val withExam = result(courses = listOf(first), exams = listOf(exam))
        assertTrue(withExam.anchorIsExam)
        assertEquals("实践楼", withExam.anchorBuilding)
        assertEquals(215, withExam.gapMinutes)
        assertEquals(listOf(3, 4), withExam.suggestedPeriods)
        assertEquals(StudyGapPhase.AFTER_CLASSES, result(courses = listOf(first), exams = listOf(exam),
            prefs = TimetableDisplayPrefs(showExamOverlay = false)).phase)
    }

    @Test fun rankingLimitsResultsCountsAllMatchesAndIsolatesCampuses() {
        val rooms = listOf(room("三江楼101", 11), room("实践楼201"), room("三山楼203", 7), room("三山楼202"),
            room("讲堂群303", 9), room("三山楼101", 11, campus = "北固校区"))
        val gap = result(rooms = rooms, selected = filter.copy(favoriteBuildingIds = setOf("三江楼", "讲堂群")))
        assertEquals(listOf("三山楼203", "三山楼202", "讲堂群303"), gap.recommendedRooms.map { it.room.name })
        assertEquals(StudyProximityTier.SAME_BUILDING, gap.recommendedRooms.first().proximity)
        assertEquals(StudyProximityTier.NEARBY_CLUSTER, gap.recommendedRooms.last().proximity)
        assertEquals(2, gap.sameBuildingCount)
        assertEquals(4, result(rooms = (1..4).map { room("三山楼10$it") }).sameBuildingCount)
        val north = result(courses = listOf(first, next.copy(room = "北固校区")), rooms = rooms)
        assertEquals("北固校区", north.recommendedRooms.single().room.campusName)
        assertEquals(StudyProximityTier.OTHER_BUILDING, north.recommendedRooms.single().proximity)
        assertNull(north.anchorBuildingOptionId)
        assertTrue(result(rooms = listOf(room("北固校区302"))).recommendedRooms.isEmpty())
        val other = result(rooms = listOf(room("三江楼201", 7, 50), room("机械楼401", 7, 80),
            room("主楼301"), room("实验楼202", 5)), selected = filter.copy(favoriteBuildingIds = setOf("主楼")))
        assertEquals(listOf("主楼301", "机械楼401", "三江楼201"), other.recommendedRooms.map { it.room.name })
        assertTrue(other.recommendedRooms.all { it.proximity == StudyProximityTier.OTHER_BUILDING && "目标楼暂无" in it.reasonLabel })
    }

    @Test fun allMainCampusClustersAreDistinctAndUnknownRoomsNeverCountAsNearby() {
        for ((anchor, neighbour) in listOf("三山楼" to "实践楼", "三江楼" to "机械楼", "主楼" to "实验楼")) {
            val gap = result(courses = listOf(first, next.copy(room = anchor)),
                rooms = listOf(room("未知楼101"), room("${neighbour}201")))
            assertEquals(StudyProximityTier.NEARBY_CLUSTER, gap.recommendedRooms.single().proximity)
            assertEquals(neighbour, gap.recommendedRooms.single().room.buildingName)
        }
    }

    @Test fun onlyVerifiedPeriodsCountAndProbesNeverFillInteriorHoles() {
        fun fits(periods: List<Int>, probed: Boolean, until: Int = 11) =
            result(selected = filter.copy(selectedPeriods = periods), rooms = listOf(room("三山楼203", until)),
                probed = probed).recommendedRooms.single().fitsEntireGap
        assertFalse(fits(listOf(1, 2), false))
        assertTrue(fits(listOf(3, 4), false, 4))
        assertTrue(fits(listOf(2, 3), true, 4))
        assertFalse(fits(listOf(1, 2), true, 3))
        assertFalse(fits(listOf(2, 4), true))
        assertFalse(fits(listOf(5, 6), true))
    }
}
