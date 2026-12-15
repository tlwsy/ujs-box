package com.ujsbox.feature.academic

import kotlin.test.*
import kotlin.time.Instant

class CourseReminderPlannerTest {
    private val term = TermCalendarConfig("2025-12", "2026-03-30", 3, CalendarSource.USER_CALIBRATED)
    private val first = CourseBlockSummary("a", "数学（理论）", "三江楼 101", 1, 1, 2, teacher = "教师隐私标记", credit = 4.5)
    private val next = CourseBlockSummary("b", "大学物理", "三山楼 201", 1, 3, 2)
    private val enabled = CourseReminderSettings(enabled = true)
    private fun at(time: String) = Instant.parse("$time+08:00").epochSeconds
    private fun plan(
        courses: List<CourseBlockSummary>, settings: CourseReminderSettings = enabled,
        now: String = "2026-03-30T07:00:00", config: TermCalendarConfig = term,
        horizon: Int = 1, maxAlerts: Int = CourseReminderPlanner.MAX_ALERTS,
    ) = CourseReminderPlanner.buildPlan(courses, config, settings, at(now), horizon, maxAlerts)

    @Test fun optInAndStrictFutureBoundaryWithClampedLeadAndHorizon() {
        val empty = CourseReminderPlan(true, emptyList())
        assertEquals(empty, plan(listOf(first), CourseReminderSettings()))
        assertEquals(empty, plan(listOf(first), maxAlerts = -1))
        assertEquals(empty, plan(listOf(first), now = "2026-03-30T07:40:00"))
        assertEquals(empty, plan(listOf(first), enabled.copy(leadMinutes = 999)))
        assertEquals(empty, plan(listOf(first.copy(firstPeriod = 12))))
        val short = plan(listOf(first), enabled.copy(leadMinutes = -1)).alerts.single()
        assertEquals(at("2026-03-30T07:55:00") * 1000L, short.fireAtMillis)
        val long = plan(listOf(first.copy(weekday = 2)), enabled.copy(leadMinutes = 999), horizon = 0).alerts.single()
        assertEquals(at("2026-03-31T07:00:00") * 1000L, long.fireAtMillis)
        assertEquals(3, plan(listOf(first), horizon = Int.MAX_VALUE).alerts.size)
        assertEquals(2, CourseReminderPlanner.buildPlan(listOf(first), term, enabled, at("2026-03-30T07:00:00")).alerts.size)
    }

    @Test fun preClassAlertsMatchWidgetAndNeverExposeExtraCourseFields() {
        val courses = listOf(next, first, first.copy(courseId = "c", firstPeriod = 5, room = " "))
        val plan = plan(courses)
        val widget = TimetableWidgetSnapshotBuilder.build("第二学期", courses, term, at("2026-03-30T07:00:00"))
        assertTrue(plan.ready)
        assertEquals(3, plan.alerts.size)
        for ((alert, item) in plan.alerts.zip(widget.todayItems)) {
            assertEquals("course:2026-03-30:${item.firstPeriod}:${item.courseId}", alert.key)
            assertEquals(item.startEpochSeconds * 1000L, alert.validUntilMillis)
            assertEquals((item.startEpochSeconds - 1200L) * 1000L, alert.fireAtMillis)
            assertTrue(item.displayTitle in alert.title)
            assertEquals("ujsbox://academic", alert.deepLink)
        }
        val body = plan.alerts[1].body
        assertTrue("10:20-12:00" in body && next.room in body && "+20分" in body && "三江楼 → 三山楼" in body)
        assertTrue("地点待定" in plan.alerts.last().body)
        val json = CourseReminderPlanCodec.encode(plan)
        for (forbidden in listOf(first.teacher, "teacher", "credit", "grade", "cacheScope", "cookie", "password")) {
            assertFalse(forbidden in json)
        }
        assertTrue("\"deepLink\":\"ujsbox://academic\"" in json)
        assertEquals(plan, CourseReminderPlanCodec.decode(json))
        assertEquals(plan, CourseReminderPlanCodec.decode(json.replaceFirst("{", "{\"future\":1,")))
        for (bad in listOf("", " ", "[", "{}", "null", "{\"ready\":true}", json.dropLast(1))) {
            assertNull(CourseReminderPlanCodec.decode(bad))
        }
    }

    @Test fun firstClassIncludesAllAndOnlyEarliestRealStartsNotNextRemaining() {
        val settings = enabled.copy(onlyFirstClassOfDay = true)
        val courses = listOf(next, next.copy(courseId = "z", room = "主楼"), next.copy(courseId = "a", room = "主楼"))
        val alerts = plan(courses, settings).alerts
        assertEquals(listOf("course:2026-03-30:3:a", "course:2026-03-30:3:z"), alerts.map { it.key })
        assertTrue(plan(courses, settings, "2026-03-30T09:45:00").alerts.isEmpty())
    }

    @Test fun digestOnlyUsesDestinationDateAndMakeupIncludesFirstClassAndCount() {
        val settings = CourseReminderSettings(eveningDigestEnabled = true, eveningDigestHour = 0)
        val config = term.copy(holidaySwaps = listOf(
            HolidaySwapRule("2026-03-30", HolidaySwapKind.DAY_OFF),
            HolidaySwapRule("2026-03-31", HolidaySwapKind.FOLLOW_WEEKDAY, 2, 1, "补周一"),
        ))
        val courses = listOf(next.copy(title = "大学物理（理论）", weeks = listOf(2)), first.copy(firstPeriod = 5))
        val alert = plan(courses, settings, config = config).alerts.single()
        assertEquals("digest:2026-03-31", alert.key)
        assertEquals(at("2026-03-30T18:00:00") * 1000L, alert.fireAtMillis)
        assertEquals(alert.fireAtMillis + 7_200_000L, alert.validUntilMillis)
        for (text in listOf("2 门课", "补周一", "10:20", "大学物理", next.room, "+20分")) assertTrue(text in alert.body)
        assertFalse("理论" in alert.body)
        assertTrue(plan(courses, settings, "2026-03-30T18:00:00", config).alerts.isEmpty())
        assertTrue(plan(courses, settings, "2026-03-29T17:00:00", config).alerts.isEmpty())
        assertEquals(3, plan(courses, settings.copy(enabled = true), config = config).alerts.size)
    }

    @Test fun digestAndPreClassSpanTermAndSeasonBoundaries() {
        val settings = enabled.copy(eveningDigestEnabled = true, eveningDigestHour = 27)
        val before = plan(listOf(first), settings, "2026-03-29T22:59:59").alerts
        assertEquals(listOf("digest:2026-03-30", "course:2026-03-30:1:a"), before.map { it.key })
        assertEquals(at("2026-03-29T23:00:00") * 1000L, before.first().fireAtMillis)
        val summer = plan(listOf(first.copy(weekday = 3, firstPeriod = 5)), settings, "2026-03-31T18:00:00").alerts
        assertTrue("14:00" in summer.first().body)
        assertEquals(at("2026-04-01T13:40:00") * 1000L, summer.last().fireAtMillis)
        assertTrue(plan(listOf(first), settings, "2026-04-19T18:00:00").alerts.isEmpty())
    }

    @Test fun duplicatesRetainStableUniqueKeysAndGlobalCapAppliesAfterSorting() {
        val duplicate = listOf(next, next.copy(room = "主楼"), next.copy(room = "三江楼"))
        val original = plan(duplicate).alerts
        assertEquals(3, original.map { it.key }.distinct().size)
        assertEquals(original, plan(duplicate.reversed()).alerts)
        assertEquals(original.drop(1), plan(duplicate, now = "2026-03-30T09:40:00").alerts)
        val dense = (1..7).flatMap { day -> duplicate.map { it.copy(weekday = day) } }
        val settings = enabled.copy(eveningDigestEnabled = true)
        val alerts = plan(dense, settings, horizon = 14, maxAlerts = Int.MAX_VALUE).alerts
        assertEquals(32, alerts.size)
        assertEquals(alerts.size, alerts.map { it.key }.distinct().size)
        assertEquals(alerts.sortedWith(compareBy({ it.fireAtMillis }, { it.key })), alerts)
        assertEquals(alerts.take(4), plan(dense, settings, horizon = 14, maxAlerts = 4).alerts)
        assertEquals("digest:2026-03-31", alerts[3].key)
    }
}
