package com.ujsbox.feature.academic

import kotlin.test.*
import kotlin.time.Instant

class TimetableWidgetSnapshotTest {
    private val term = TermCalendarConfig("2025-12", "2026-03-30", 2, CalendarSource.USER_CALIBRATED)
    private val math = CourseBlockSummary("math", "数学（理论）", "三江楼 101", 1, 1, 2,
        teacher = "教师隐私标记", credit = 4.5)
    private val physics = CourseBlockSummary("phy", "大学物理", "三山楼 301", 1, 3, 2)
    private fun at(time: String) = Instant.parse("$time+08:00").epochSeconds
    private fun snapshot(time: String, courses: List<CourseBlockSummary>, config: TermCalendarConfig = term) =
        TimetableWidgetSnapshotBuilder.build("第二学期", courses, config, at(time))

    @Test fun activeCoursesUseShanghaiBellOrderTransitionsAndCompactTitles() {
        val courses = listOf(
            physics.copy(courseId = "wrongWeek", weeks = listOf(2)), physics,
            math.copy(courseId = "invalid", periodCount = Int.MAX_VALUE),
            math.copy(courseId = "end", firstPeriod = 5, periodCount = 1), math,
        )
        val result = snapshot("2026-03-30T23:59:59", courses)
        assertEquals("第 1 周", result.weekStatusLabel)
        assertEquals(1, result.currentWeek)
        assertEquals(1, result.todayWeekday)
        assertEquals(2, result.tomorrowWeekday)
        assertEquals(listOf("math", "phy", "end"), result.todayItems.map { it.courseId })
        val (first, second, third) = result.todayItems
        assertEquals("数学", first.displayTitle)
        assertEquals(math.title, first.fullTitle)
        assertEquals(CourseTitleFormatter.stableToneIndex(math.title), first.toneIndex)
        assertTrue(result.todayItems.all { it.toneIndex in 0..7 && !it.isExam && !it.isCancelled && it.note == null })
        assertNull(first.staggerBadge)
        assertNull(first.transitionHintLabel)
        assertEquals("第3-4节", second.periodLabel)
        assertEquals("10:20", second.startText)
        assertEquals("12:00", second.endText)
        assertEquals(at("2026-03-30T10:20:00"), second.startEpochSeconds)
        assertEquals(at("2026-03-30T12:00:00"), second.endEpochSeconds)
        assertEquals("+20分", second.staggerBadge)
        assertEquals("三江楼 → 三山楼 · 间隔 40 分钟", second.transitionHintLabel)
        assertEquals("第5节", third.periodLabel)
        assertEquals("13:30", third.startText)
        assertTrue(result.tomorrowPreviewItems.isEmpty())
    }

    @Test fun overlapsAndTiesSortByRealStartWhileMiniWeekUsesPeriodThenId() {
        val courses = listOf(physics.copy(courseId = "a"), physics.copy(courseId = "z", room = "主楼"),
            physics.copy(courseId = "b", room = "主楼"), math.copy(courseId = "last", firstPeriod = 9))
        val result = snapshot("2026-03-30T07:00:00", courses)
        assertEquals(listOf("b", "z", "a", "last"), result.todayItems.map { it.courseId })
        assertEquals("重叠 100 分钟", result.todayItems[1].transitionHintLabel)
        assertNull(result.todayItems.last().transitionHintLabel)
        assertEquals(listOf("a", "b", "z", "last"), result.weekCompactItems.map { it.courseId })
    }

    @Test fun dayOffAndMakeupFollowSourceWeekButUseDestinationMonth() {
        val config = term.copy(holidaySwaps = listOf(
            HolidaySwapRule("2026-03-31", HolidaySwapKind.DAY_OFF),
            HolidaySwapRule("2026-04-01", HolidaySwapKind.FOLLOW_WEEKDAY, 2, 6, "补周六"),
        ))
        val saturday = math.copy(weekday = 6, weeks = listOf(2), firstPeriod = 7, room = "北固校区")
        val courses = listOf(math.copy(weekday = 2), math.copy(weekday = 3), saturday)
        val result = snapshot("2026-03-31T00:00:00", courses, config)
        assertEquals("休", result.todayHolidayBadge)
        assertTrue(result.todayItems.isEmpty())
        assertEquals("2026-04-01", result.tomorrowDateIso)
        assertEquals("补周六", result.tomorrowHolidayBadge)
        val preview = result.tomorrowPreviewItems.single()
        assertEquals("15:50", preview.startText)
        assertEquals("-10分", preview.staggerBadge)
        assertEquals(3, result.weekCompactItems.single().weekday)
        assertEquals(preview.startText, result.weekCompactItems.single().startText)
        assertEquals(preview, snapshot("2026-04-01T00:00:00", courses, config).todayItems.single())
        val normal = snapshot("2026-03-31T23:30:00", listOf(math.copy(weekday = 2, firstPeriod = 5),
            math.copy(weekday = 3, firstPeriod = 5)))
        assertEquals("13:30", normal.todayItems.single().startText)
        assertEquals("14:00", normal.tomorrowPreviewItems.single().startText)
    }

    @Test fun sundayPreviewResolvesItsOwnTermAndWeekIncludingMakeupOutsideTerm() {
        val courses = listOf(math.copy(weeks = listOf(1)), physics.copy(weeks = listOf(2)))
        val before = snapshot("2026-03-29T16:00:00", courses)
        assertNull(before.currentWeek)
        assertEquals("距开学 1 天", before.weekStatusLabel)
        assertTrue(before.todayItems.isEmpty())
        assertEquals("math", before.tomorrowPreviewItems.single().courseId)
        assertEquals("math", before.weekCompactItems.single().courseId)
        val between = snapshot("2026-04-05T12:00:00", courses)
        assertEquals("phy", between.tomorrowPreviewItems.single().courseId)
        val last = snapshot("2026-04-12T12:00:00", courses + math)
        assertTrue(last.tomorrowPreviewItems.isEmpty())
        val after = snapshot("2026-04-13T12:00:00", courses)
        assertNull(after.currentWeek)
        assertEquals("本学期已结束", after.weekStatusLabel)
        assertTrue(after.todayItems.isEmpty())
        assertEquals("phy", after.weekCompactItems.single().courseId)
        val config = term.copy(holidaySwaps = listOf(HolidaySwapRule("2026-04-13", HolidaySwapKind.FOLLOW_WEEKDAY, 1, 1)))
        val makeup = snapshot("2026-04-12T12:00:00", courses, config)
        assertEquals("math", makeup.tomorrowPreviewItems.single().courseId)
        assertEquals("调", makeup.tomorrowHolidayBadge)
        val summary = UjsClassSchedule.summarizeToday(courses, config, at("2026-04-13T07:00:00"))
        assertEquals(makeup.tomorrowPreviewItems.single().startEpochSeconds, summary.liveWindow?.startEpochSeconds)
    }

    @Test fun wireFormatExplicitDefaultsOptionalNullsVersionGateAndPrivacy() {
        val codec = TimetableWidgetSnapshotCodec
        val source = snapshot("2026-03-29T23:59:59", listOf(math))
        val json = codec.encode(source)
        assertTrue("\"schemaVersion\":1" in json && "\"isExam\":false" in json && "\"isCancelled\":false" in json)
        for (forbidden in listOf("currentWeek", "note", "teacher", math.teacher, "credit", "grade", "cacheScope", "cookie", "password")) {
            assertFalse(forbidden in json)
        }
        assertEquals(source, codec.decode(json))
        assertEquals(source, codec.decode(json.replaceFirst("{", "{\"future\":true,")))
        for (bad in listOf("", " ", "null", "[]", "{}", json.dropLast(1), codec.encode(source.copy(schemaVersion = 2)),
            json.replace("\"schemaVersion\":1,", ""))) assertNull(codec.decode(bad))
    }
}
