package com.ujsbox.feature.academic

import kotlin.test.*

class FreeSlotComparatorTest {
    private val calendar = UjsAcademicCalendar.defaultConfigFor(AcademicTerm.forSemester(2026, "3"))
    private val self = CourseBlockSummary("math", "数学", "主楼", 1, 1, 2, weeks = listOf(1))
    private val busy = SharedTimetable("a", "甲", calendar.termKey, "", SharePrivacyMode.BUSY_ONLY,
        listOf(SharedTimetableSlot(1, 2, 2, listOf(1), "不可见", "不可见")))
    private val full = SharedTimetable("b", "乙", calendar.termKey, "", SharePrivacyMode.FULL,
        listOf(SharedTimetableSlot(1, 5, 2, listOf(1), "物理", "三山楼")))

    @Test fun countPeopleNotOverlapsAndMergeFreeRunsIncludingTheLastPeriod() {
        val result = FreeSlotComparator.compareWeek(courses = listOf(self, self), termConfig = calendar,
            friends = listOf(busy, full), week = 0)
        assertEquals(1, result.week)
        assertEquals(listOf("我", "甲", "乙"), result.participants.map { it.nickname })
        assertEquals(7, result.days.size)
        assertTrue(result.days.all { it.cells.size == 11 })
        val day = result.days.first()
        assertEquals("8/31", day.dateLabel)
        assertEquals(6, day.allFreePeriodCount)
        assertEquals(72, result.totalAllFreeSlots)
        assertEquals(2, day.cells[1].busyCount)
        assertEquals(listOf("乙"), day.cells[1].freeNames)
        assertEquals(listOf(BusySlotDetail("self", "我", true, "数学", "主楼"), BusySlotDetail("a", "甲", false, null, null)),
            day.cells[1].busyDetails)
        assertEquals(BusySlotDetail("b", "乙", false, "物理", "三山楼"), day.cells[4].busyDetails.single())
        assertTrue(day.cells[3].isAllFree)
        assertEquals(listOf(CommonFreeBlock(1, "周一", 4, 1, "第 4 节"), CommonFreeBlock(1, "周一", 7, 5, "第 7-11 节")),
            result.commonFreeBlocks.filter { it.weekday == 1 })
        assertEquals(result.totalAllFreeSlots, result.commonFreeBlocks.sumOf { it.periodCount })
    }

    @Test fun selectionPrecedesCapAndMissingSelectionsMeanSelfOnly() {
        val friends = List(5) { busy.copy(id = "$it") }
        fun compare(ids: List<String>, week: Int = 1) = FreeSlotComparator.compareWeek(courses = emptyList(),
            termConfig = calendar, friends = friends, week = week, selectedFriendIds = ids)
        assertEquals(4, compare(emptyList()).days.first().cells[1].busyCount)
        assertEquals(listOf("self", "1", "4"), compare(listOf("4", "1")).participants.map { it.id })
        assertEquals(77, compare(listOf("missing")).totalAllFreeSlots)
        assertEquals(30, compare(emptyList(), 100).week)
    }

    @Test fun swapsMoveBothSidesButExamsAndOneOffsStayOnCalendarDate() {
        val overlay = TimetableOverlayStoreData(
            customCourses = listOf(CustomCourseEntry("once", "讲座", weekday = 1, firstPeriod = 7, specificDateIso = "2026-08-31")),
            customHolidaySwaps = listOf(HolidaySwapRule("2026-08-31", HolidaySwapKind.DAY_OFF),
                HolidaySwapRule("2026-09-12", HolidaySwapKind.FOLLOW_WEEKDAY, 1, 1)),
        )
        val exam = ExamItem("exam", "考试", "2026-08-31 14:00-14:45", "主楼", "", "")
        fun compare(week: Int, exams: Boolean = true) = FreeSlotComparator.compareWeek(courses = listOf(self),
            termConfig = calendar, overlay = overlay, exams = listOf(exam), displayPrefs = TimetableDisplayPrefs(showExamOverlay = exams),
            friends = listOf(busy, full), week = week)
        val off = compare(1).days.first().cells
        assertTrue(off[1].isAllFree)
        assertEquals("考试", off[4].busyDetails.single().title)
        assertTrue(compare(1, false).days.first().cells[4].isAllFree)
        assertEquals("讲座", off[6].busyDetails.single().title)
        val makeup = compare(2).days[5].cells
        assertEquals(listOf("我", "甲"), makeup[1].busyDetails.map { it.nickname })
        assertEquals("乙", makeup[4].busyDetails.single().nickname)
        assertTrue(makeup[6].isAllFree)
    }

    @Test fun selfUsesActionableItemsOnlyEvenWhenTheGridShowsGhostsAndCancelledCourses() {
        val extra = self.copy(courseId = "other", firstPeriod = 3)
        val overlay = TimetableOverlayStoreData(courseOverrides = listOf(
            CourseOverrideRule(TimetableOverlayKeys.courseKey(self), 1, isCancelled = true),
            CourseOverrideRule(TimetableOverlayKeys.courseKey(extra), 1, rescheduledWeekday = 2, rescheduledFirstPeriod = 5)))
        val result = FreeSlotComparator.compareWeek(courses = listOf(self, extra, self.copy(courseId = "ghost", weeks = listOf(2))),
            termConfig = calendar, overlay = overlay, displayPrefs = TimetableDisplayPrefs(showNonCurrentWeekCourses = true),
            friends = emptyList(), week = 1)
        assertEquals(75, result.totalAllFreeSlots)
        assertEquals(11, result.days.first().allFreePeriodCount)
        assertFalse(result.days[1].cells[4].isAllFree)
    }
}
