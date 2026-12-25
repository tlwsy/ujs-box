package com.ujsbox.feature.academic

import kotlin.test.*
import kotlin.time.Instant

class TimetableMergerTest {
    private val term = TermCalendarConfig("2025-12", "2026-03-30", 2, CalendarSource.USER_CALIBRATED)
    private val monday = Instant.parse("2026-03-30T07:00:00+08:00").epochSeconds
    private val official = CourseBlockSummary("math", "高数（理论）", "主楼", 1, 1, 2, "隐私教师", weeks = listOf(1), credit = 3.5)
    private val key = TimetableOverlayKeys.courseKey(official)
    private val whole = CourseOverrideRule(key, aliasTitle = " 微积分 ", customRoom = "三江楼", customToneIndex = 6, note = "作业")
    private val exam = ExamItem("k1", "物理", "2026-03-30(08:30-10:30)", "考场A", "17", "保密学期字段")
    private val custom = CustomCourseEntry("custom:1", "实验", "三山楼", 1, 3, teacher = "自定义教师")
    private val prefs = TimetableDisplayPrefs(showNonCurrentWeekCourses = true)
    private val holiday = HolidaySwapRule("2026-03-30", HolidaySwapKind.DAY_OFF)
    private val enabled = CourseReminderSettings(enabled = true)
    private fun grid(data: TimetableOverlayStoreData, week: Int = 1, settings: TimetableDisplayPrefs = prefs,
        courses: List<CourseBlockSummary> = listOf(official), exams: List<ExamItem> = emptyList()) =
        TimetableWeekProjector.project(courses, term, week, settings, monday, data, exams)

    @Test fun singleWeekOverridesComposeByFieldAndGhostNeverInheritsThem() {
        assertEquals("math|1|1", TimetableOverlayKeys.courseKey(" math ", 1, 1))
        val single = CourseOverrideRule(key, 1, customRoom = "三山楼", rescheduledFirstPeriod = 3, note = "带书")
        val data = TimetableOverlayStoreData(courseOverrides = listOf(single, whole, single.copy(applyWeek = 2, isCancelled = true)))
        val item = grid(data).days.first().slots.single().primary
        assertEquals("微积分", item.displayTitle)
        assertEquals(6, item.toneIndex)
        assertEquals("带书", item.note)
        assertEquals("10:20", item.clockSlot?.startText)
        assertEquals("三山楼", item.course.room)
        assertEquals(official.title, item.originalTitle)
        assertEquals(official.room, item.originalRoom)
        assertTrue(item.hasOverride && item.hasSingleWeekOverride && item.isRescheduled)
        assertEquals(key, item.targetCourseKey)
        val ghost = grid(data, 2).days.first().slots.single().primary
        assertEquals(CourseSlotKind.GHOST, ghost.kind)
        assertEquals("三江楼", ghost.course.room)
        assertEquals("微积分", ghost.displayTitle)
        assertEquals("作业", ghost.note)
        assertEquals(1, ghost.course.firstPeriod)
        assertFalse(ghost.isRescheduled || ghost.hasSingleWeekOverride)
    }

    @Test fun movesAcrossMonthRecalculateBellsAndMatchMakeupSource() {
        val move = CourseOverrideRule(key, 1, rescheduledWeekday = 3, rescheduledFirstPeriod = 7,
            rescheduledPeriodCount = 1, customRoom = "北固校区")
        val data = TimetableOverlayStoreData(courseOverrides = listOf(move), customHolidaySwaps = listOf(
            HolidaySwapRule("2026-04-06", HolidaySwapKind.FOLLOW_WEEKDAY, 1, 3)))
        val grid = grid(data)
        assertTrue(grid.days.first().slots.isEmpty())
        val moved = grid.days[2].slots.single().primary
        assertEquals("15:50", moved.clockSlot?.startText)
        assertEquals(1, moved.course.periodCount)
        assertEquals(key, moved.targetCourseKey)
        val makeup = grid(data, 2).days.first().slots.single().primary
        assertEquals(1, makeup.effectiveSourceWeek)
        assertEquals(moved, makeup)
        val dayOnly = data.copy(courseOverrides = listOf(CourseOverrideRule(key, 1, rescheduledWeekday = 2)))
        assertEquals(1, grid(dayOnly).days[1].slots.single().firstPeriod)
        val alerts = CourseReminderPlanner.buildPlan(listOf(official), term, enabled, monday, overlay = data).alerts
        assertEquals(listOf("course:2026-04-01:7:math", "course:2026-04-06:7:math"), alerts.map { it.key })
        assertTrue(alerts.all { "北固校区" in it.body && "15:50" in it.body })
    }

    @Test fun cancellationsAreGridOnlyAndGroupPriorityIsStable() {
        val cancelled = whole.copy(isCancelled = true)
        val data = TimetableOverlayStoreData(courseOverrides = listOf(cancelled, CourseOverrideRule(key, 1, aliasTitle = "停课")))
        val grid = grid(data)
        assertEquals(0, grid.totalActiveCourseCount)
        assertFalse(grid.days.first().slots.single().hasActiveCourse)
        assertTrue(grid(data, settings = prefs.copy(hideCancelledCourses = true)).days.first().slots.isEmpty())
        assertEquals(TodaySchedulePhase.NO_CLASS_TODAY, UjsClassSchedule.summarizeToday(listOf(official), term, monday, data).phase)
        val courses = listOf(official, official.copy(courseId = "ghost", weeks = listOf(2)), official.copy(courseId = "active"))
        val mixed = grid(data, courses = courses, exams = listOf(exam))
        assertEquals(2, mixed.totalActiveCourseCount)
        val slot = mixed.days.first().slots.single()
        assertTrue(slot.hasActiveCourse)
        assertEquals(listOf(CourseSlotKind.EXAM, CourseSlotKind.ACTIVE, CourseSlotKind.CANCELLED, CourseSlotKind.GHOST),
            slot.items.map { it.kind })
        assertEquals(exam, slot.primary.examItem)
    }

    @Test fun exactDateAndExamSurviveHolidaysWhileRecurrenceFollowsTeachingDay() {
        val once = custom.copy(id = "once", specificDateIso = holiday.dateIso, customStartMinute = 540, customEndMinute = 599)
        val follow = HolidaySwapRule("2026-03-31", HolidaySwapKind.FOLLOW_WEEKDAY, 2, 1, "补课")
        val data = TimetableOverlayStoreData(customCourses = listOf(custom.copy(weeks = listOf(2)), once),
            customHolidaySwaps = listOf(follow, holiday))
        val base = term.copy(holidaySwaps = listOf(follow.copy(kind = HolidaySwapKind.DAY_OFF), holiday, holiday))
        assertEquals(listOf(holiday, follow), TimetableMerger.effectiveCalendarConfig(base, data).holidaySwaps)
        val grid = grid(data, courses = emptyList(), exams = listOf(exam))
        val items = grid.days.first().slots.single().items
        assertEquals(listOf(RenderedItemOrigin.EXAM, RenderedItemOrigin.CUSTOM), items.map { it.origin })
        val exact = items.last()
        assertNull(exact.staggerBadge)
        assertEquals("09:59", exact.clockSlot?.endText)
        assertEquals("once", exact.customCourseId)
        val recurring = grid.days[1].slots.single().primary
        assertEquals(custom.id, recurring.customCourseId)
        assertEquals("10:20", recurring.clockSlot?.startText)
        assertEquals(2, recurring.effectiveSourceWeek)
        val invalidClock = custom.copy(customStartMinute = 500, customEndMinute = 400)
        assertEquals("10:20", grid(data.copy(customCourses = listOf(invalidClock)), courses = emptyList()).days[1].slots.single().primary.clockSlot?.startText)
    }

    @Test fun examsOutsideTeachingWeeksAndOverlaySwitchApplyEverywhere() {
        val after = monday + 14 * 86400
        val exams = listOf(exam.copy(examTimeText = "2026-04-13 14:00~16:00"), exam.copy(examTimeText = "待定"))
        val data = TimetableOverlayStoreData()
        val item = grid(data, 3, courses = emptyList(), exams = exams).days.first().slots.single().primary
        val summary = UjsClassSchedule.summarizeToday(emptyList(), term, after, data, exams)
        assertTrue(summary.isExam)
        assertEquals("座位 17", summary.note)
        assertEquals("物理", summary.displayTitle)
        assertEquals(item.examItem, summary.renderedItem?.examItem)
        assertEquals(summary.renderedItem, summary.todayItems.single())
        assertEquals("14:00", summary.clockSlot?.startText)
        assertTrue(TimetableWidgetSnapshotBuilder.build("", emptyList(), term, after, data, exams).todayItems.single().isExam)
        assertEquals(1, CourseReminderPlanner.buildPlan(emptyList(), term, enabled, after, exams = exams).alerts.size)
        val off = prefs.copy(showExamOverlay = false)
        assertEquals(0, grid(data, 3, off, emptyList(), exams).totalActiveCourseCount)
        val withoutExam = UjsClassSchedule.summarizeToday(emptyList(), term, after, data, exams, off)
        assertFalse(withoutExam.isExam)
        assertTrue(withoutExam.todayItems.isEmpty())
        assertTrue(TimetableWidgetSnapshotBuilder.build("", emptyList(), term, after, data, exams, off).todayItems.isEmpty())
        assertTrue(CourseReminderPlanner.buildPlan(emptyList(), term, enabled, after, exams = exams, displayPrefs = off).alerts.isEmpty())
    }

    @Test fun widgetsAndAlertsUseOnlySafeDisplayFieldsAndExactClocks() {
        val data = TimetableOverlayStoreData(customCourses = listOf(custom.copy(toneIndex = 4, note = "备忘",
            customStartMinute = 633, customEndMinute = 690)), courseOverrides = listOf(whole, CourseOverrideRule(key, 1, isCancelled = true)))
        val courses = listOf(official)
        val exams = listOf(exam)
        val widget = TimetableWidgetSnapshotBuilder.build("学期", courses, term, monday, data, exams)
        assertEquals(listOf(exam.examId, custom.id), widget.todayItems.map { it.courseId })
        assertTrue(widget.weekCompactItems.first().isExam)
        assertEquals("座位 17", widget.todayItems.first().note)
        val event = widget.todayItems.last()
        assertEquals(4, event.toneIndex)
        assertEquals("备忘", event.note)
        assertEquals("10:33", event.startText)
        assertNull(event.transitionHintLabel)
        assertNull(event.staggerBadge)
        val plan = CourseReminderPlanner.buildPlan(courses, term, enabled, monday, horizonDays = 1, overlay = data, exams = exams)
        assertEquals(2, plan.alerts.size)
        val alert = plan.alerts.first()
        assertEquals("exam:2026-03-30:1:k1", alert.key)
        assertEquals("即将考试 · 物理", alert.title)
        assertTrue("08:30-10:30" in alert.body && "考场A" in alert.body && "座位 17" in alert.body)
        assertTrue("10:33" in plan.alerts.last().body)
        val json = TimetableWidgetSnapshotCodec.encode(widget) + CourseReminderPlanCodec.encode(plan)
        for (field in listOf("微积分", official.teacher, custom.teacher, exam.termLabel, "teacher", "credit", "scoreText", "cookie", "cacheScope", "password")) {
            assertFalse(field in json)
        }
        assertEquals(widget, TimetableWidgetSnapshotCodec.decode(TimetableWidgetSnapshotCodec.encode(widget)))
        val many = CourseReminderPlanner.buildPlan(emptyList(), term, enabled, monday, exams = List(40) { exam })
        assertEquals(32, many.alerts.distinctBy { it.key }.size)
    }

    @Test fun fallbackExamIdNeverCopiesAnnotatedTimeToSystemSurfaces() {
        val raw = "${exam.examTimeText} 附加私密字段"
        val exams = listOf(exam.copy(examId = "${exam.courseName}@$raw", examTimeText = raw, seatNumber = " "))
        val widget = TimetableWidgetSnapshotBuilder.build("学期", emptyList(), term, monday, exams = exams)
        val plan = CourseReminderPlanner.buildPlan(emptyList(), term, enabled, monday, exams = exams)
        assertNull(widget.todayItems.single().note)
        assertFalse("附加私密字段" in TimetableWidgetSnapshotCodec.encode(widget))
        assertFalse("附加私密字段" in CourseReminderPlanCodec.encode(plan))
    }

    @Test fun conflictWarningsRespectWeeksReschedulingExclusionsAndDayOff() {
        val moved = CourseOverrideRule(key, 1, rescheduledWeekday = 2, rescheduledFirstPeriod = 3)
        val data = TimetableOverlayStoreData(customCourses = listOf(custom.copy(weekday = 2), custom.copy(id = "duplicate", weekday = 2)),
            courseOverrides = listOf(whole, moved), customHolidaySwaps = listOf(holiday))
        fun conflicts(week: Int, date: String? = null, exclude: String? = null) = TimetableMerger.findScheduleConflicts(
            listOf(official), data, term, 2, 4, 2, targetWeekForOverride = week, specificDateIso = date, excludeTargetCourseKey = exclude)
        assertEquals(listOf("微积分", "实验"), conflicts(1))
        assertEquals(listOf("实验"), conflicts(2))
        assertEquals(listOf("实验"), conflicts(1, exclude = key))
        assertTrue(conflicts(1, holiday.dateIso).isEmpty())
        assertEquals(conflicts(1), conflicts(1, "2026-03-31"))
        assertTrue(TimetableMerger.findScheduleConflicts(emptyList(), data.copy(customCourses = listOf(custom)),
            term, 1, 3, 1, excludeCustomCourseId = custom.id).isEmpty())
    }
}
