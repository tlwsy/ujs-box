package com.ujsbox.feature.academic

import kotlin.test.*
import kotlin.time.Instant

class CoursePresentationTest {
    private val term = UjsAcademicCalendar.defaultConfigFor(AcademicTerm.forSemester(2026, "3"))
    private val monday = CourseBlockSummary("math", "高等数学（理论）", "三山楼 203", 1, 3, 2)
    private val prefs = TimetableDisplayPrefs()
    private fun project(
        courses: List<CourseBlockSummary>, display: TimetableDisplayPrefs = prefs,
        config: TermCalendarConfig = term, time: String = "2026-08-31T12:00:59", week: Int = 1,
    ) = TimetableWeekProjector.project(courses, config, week, display, Instant.parse("$time+08:00").epochSeconds)

    @Test fun titlesKeepNumbersAndRawCourseIdentity() {
        val cases = mapOf(
            " 毛泽东思想和中国特色社会主义理论体系概论（理论） " to "毛概",
            "习近平新时代中国特色社会主义思想概论(必修)" to "习概",
            "马克思主义基本原理" to "马原", "中国近现代史纲要" to "近现代史",
            "思想道德与法治" to "思修法治", "形势与政策(2)" to "形势政策(2)",
        )
        cases.forEach { (raw, short) -> assertEquals(short, CourseTitleFormatter.compactTitle(raw)) }
        for (suffix in listOf("（上）", "(下)", "(1)", "(2)", "I", "II")) {
            assertEquals("数学$suffix", CourseTitleFormatter.compactTitle("数学$suffix（理论）(必修)"))
        }
        assertEquals(0, CourseTitleFormatter.stableToneIndex("高等数学"))
        assertEquals(6, CourseTitleFormatter.stableToneIndex("物理🧪"))
        assertEquals(5, CourseTitleFormatter.stableToneIndex("abc", 11))
        assertEquals(0, CourseTitleFormatter.stableToneIndex("abc", 0))
    }

    @Test fun transitiveOverlapMergesBeforeActiveFirstOrdering() {
        val ghost = monday.copy(courseId = "ghost", firstPeriod = 1, periodCount = 3, weeks = listOf(2))
        val short = monday.copy(courseId = "short", periodCount = 1)
        val tail = monday.copy(courseId = "tail", firstPeriod = 4)
        val separate = monday.copy(firstPeriod = 6, periodCount = 1)
        val courses = listOf(short, tail, ghost, separate, monday)
        val week = project(courses, prefs.copy(showNonCurrentWeekCourses = true))
        assertEquals(4, week.totalActiveCourseCount)
        val slots = week.days.first().slots
        assertEquals(2, slots.size)
        val merged = slots.first()
        assertEquals(1, merged.firstPeriod)
        assertEquals(5, merged.lastPeriod)
        assertEquals(listOf(monday, short, tail, ghost), merged.items.map { it.course })
        assertTrue(merged.hasActiveCourse)
        assertEquals(CourseSlotKind.GHOST, merged.items.last().kind)
        assertEquals("高等数学", merged.primary.displayTitle)
        assertEquals("+20分", merged.primary.staggerBadge)
        assertEquals(3, project(courses).days.first().slots.first().firstPeriod)
    }

    @Test fun autoFoldIncludesWeekendTodayOrVisibleGhost() {
        val empty = project(emptyList())
        assertEquals("8/9月", empty.monthLabel)
        assertEquals(5, empty.days.size)
        assertEquals(8, empty.visiblePeriodCount)
        val sat = "2026-09-05T10:00:00"
        assertEquals(7, project(emptyList(), time = sat).days.size)
        assertEquals(5, project(emptyList(), time = sat, week = 2).days.size)
        val hide = prefs.copy(weekendDisplayMode = WeekendDisplayMode.HIDE_EMPTY, eveningDisplayMode = EveningDisplayMode.HIDE_EMPTY)
        assertEquals(5, project(emptyList(), hide, time = sat).days.size)
        val show = project(emptyList(), prefs.copy(weekendDisplayMode = WeekendDisplayMode.ALWAYS_SHOW,
            eveningDisplayMode = EveningDisplayMode.ALWAYS_SHOW))
        assertEquals(7, show.days.size)
        assertEquals(11, show.visiblePeriodCount)
        val courses = listOf(monday.copy(weekday = 7, firstPeriod = 8, weeks = listOf(2)))
        assertEquals(5, project(courses).days.size)
        val ghost = project(courses, hide.copy(showNonCurrentWeekCourses = true))
        assertEquals(7, ghost.days.size)
        assertEquals(11, ghost.visiblePeriodCount)
        assertTrue(ghost.hasWeekendCourses && ghost.hasEveningCourses)
        assertFalse(ghost.days.last().slots.single().hasActiveCourse)
        assertEquals(0, ghost.totalActiveCourseCount)
    }

    @Test fun holidayDoesNotLeakGhostAndMakeupUsesSourceWeekAndDay() {
        val config = term.copy(holidaySwaps = listOf(
            HolidaySwapRule("2026-08-31", HolidaySwapKind.DAY_OFF),
            HolidaySwapRule("2026-09-06", HolidaySwapKind.FOLLOW_WEEKDAY, 2, 1),
        ))
        val week = project(listOf(monday.copy(weeks = listOf(2))), prefs.copy(showNonCurrentWeekCourses = true), config)
        assertTrue(week.days.first().slots.isEmpty())
        assertEquals(7, week.days.last().slots.single().weekday)
        assertEquals(1, week.totalActiveCourseCount)
        assertEquals(CourseSlotKind.ACTIVE, week.days.last().slots.single().primary.kind)
    }

    @Test fun passedUsesStrictEndMinuteAndActualDayMonthForSeason() {
        fun item(time: String) = project(listOf(monday), time = time).days.first().slots.single().primary
        assertFalse(item("2026-08-31T12:00:59").isPassedToday)
        assertTrue(item("2026-08-31T12:01:00").isPassedToday)
        assertFalse(item("2026-09-01T12:01:00").isPassedToday)
        val afternoon = monday.copy(firstPeriod = 5)
        val week = project(listOf(afternoon, afternoon.copy(weekday = 4)), week = 5)
        assertEquals("9/10月", week.monthLabel)
        assertEquals("14:00", week.days[0].slots.single().primary.clockSlot?.startText)
        assertEquals("13:30", week.days[3].slots.single().primary.clockSlot?.startText)
    }
}
