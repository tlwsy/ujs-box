package com.ujsbox.feature.academic

import kotlin.test.*
import kotlin.time.Instant

class UjsClassScheduleTest {
    private val schedule = UjsClassSchedule
    private val monday = CourseBlockSummary("math", "高等数学", "三山楼 201", 1, 3, 2, weeks = listOf(2, 4))
    private fun at(time: String) = Instant.parse("2026-04-06T$time+08:00").epochSeconds

    @Test fun baselineBellsAndSeasonBoundaries() {
        val morning = listOf("08:00", "08:55", "10:00", "10:55")
        val summer = morning + listOf("14:00", "14:55", "16:00", "16:55", "19:00", "19:55", "20:50")
        val winter = morning + listOf("13:30", "14:25", "15:30", "16:25", "18:30", "19:25", "20:20")
        for (month in 1..12) {
            val expected = if (month in 4..9) summer else winter
            expected.forEachIndexed { i, label ->
                assertEquals(label, schedule.periodStartLabel(i + 1, month))
                val slot = assertNotNull(schedule.slotForCourse(i + 1, 1, month = month))
                assertEquals(label, slot.startText)
                assertEquals(45, slot.endMinuteOfDay - slot.startMinuteOfDay)
            }
        }
        assertEquals("21:35", schedule.slotForCourse(9, 3, month = 9)?.endText)
        assertEquals("21:05", schedule.slotForCourse(9, 3, month = 10)?.endText)
        assertTrue(schedule.currentShanghaiMonth() in 1..12)
    }

    @Test fun staggeredMorningAndBeiguAfternoonUseTheRoomForBothBells() {
        for (room in listOf("三山楼 201", "讲堂群", "实践楼机械"))
            assertEquals(CourseClockSlot("10:20", "12:00", 620, 720), schedule.slotForCourse(3, 2, room, 3))
        for (room in listOf("三江楼", "材料楼", "机械学院"))
            assertEquals(CourseClockSlot("10:10", "11:50", 610, 710), schedule.slotForCourse(3, 2, room, 4))
        for (room in listOf("", "京江楼", "主楼", "北固"))
            assertEquals(CourseClockSlot("10:00", "11:40", 600, 700), schedule.slotForCourse(3, 2, room, 9))
        assertEquals(CourseClockSlot("15:50", "17:30", 950, 1050), schedule.slotForCourse(7, 2, "北固校区", 4))
        assertEquals(CourseClockSlot("15:20", "17:00", 920, 1020), schedule.slotForCourse(7, 2, "北固", 10))
        assertEquals(CourseClockSlot("10:20", "15:40", 620, 940), schedule.slotForCourse(3, 4, "三山楼", 4))
    }

    @Test fun invalidPeriodsAndCountsAreNotClamped() {
        for (period in listOf(Int.MIN_VALUE, 0, 12, Int.MAX_VALUE)) {
            assertEquals("", schedule.periodStartLabel(period))
            assertNull(schedule.slotForCourse(period, 1))
        }
        for (count in listOf(-1, 0, 2, Int.MAX_VALUE)) assertNull(schedule.slotForCourse(11, count))
        assertNull(schedule.windowForCourseToday(monday.copy(periodCount = 12), at("08:00:00")))
    }

    @Test fun unfinishedCoursesPreferEarliestOngoingThenNearestUpcoming() {
        val afternoon = monday.copy(courseId = "other", firstPeriod = 5, periodCount = 1, weeks = emptyList())
        val overlap = monday.copy(courseId = "later", firstPeriod = 4, periodCount = 1)
        val courses = listOf(afternoon, overlap, monday.copy(firstPeriod = 0), monday)
        fun pick(time: String) = schedule.todayCourseWindow(courses, 2, at(time))
        assertEquals("math", pick("07:00:00")?.courseId) // still Sunday in UTC
        assertTrue(assertNotNull(pick("10:20:00")).isOngoing)
        assertEquals("math", pick("11:20:00")?.courseId)
        assertTrue(assertNotNull(pick("12:00:00")).isOngoing)
        val next = assertNotNull(pick("12:00:01"))
        assertEquals("other", next.courseId)
        assertEquals("第5节", next.periodLabel)
        assertFalse(next.isOngoing)
        assertNull(pick("14:45:01"))
    }

    @Test fun automaticSelectionFiltersWeekAndWeekdayButExplicitProjectionDoesNot() {
        val wrongDay = monday.copy(weekday = 7, weeks = emptyList())
        val now = at("11:00:00")
        assertNull(schedule.todayCourseWindow(listOf(monday, wrongDay), 3, now))
        assertEquals(CourseLiveWindow("math", "高等数学", "三山楼 201", "第3-4节", at("10:20:00"), at("12:00:00"), true),
            schedule.windowForCourseToday(wrongDay, now))
        assertFalse(assertNotNull(schedule.windowForCourseToday(monday, at("20:00:00"))).isOngoing)
    }

    @Test fun earlyAprilShanghaiDateUsesSummerEvenWhileUtcIsMarch() {
        val course = monday.copy(weekday = 3, firstPeriod = 7, room = "北固")
        val now = Instant.parse("2026-03-31T16:00:00Z").epochSeconds
        val window = assertNotNull(schedule.todayCourseWindow(listOf(course), 4, now))
        assertEquals(Instant.parse("2026-04-01T07:50:00Z").epochSeconds, window.startEpochSeconds)
        assertEquals(Instant.parse("2026-04-01T09:30:00Z").epochSeconds, window.endEpochSeconds)
    }
}
