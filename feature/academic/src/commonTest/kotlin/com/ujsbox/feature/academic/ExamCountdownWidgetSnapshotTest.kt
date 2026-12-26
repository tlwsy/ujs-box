package com.ujsbox.feature.academic

import kotlin.test.*
import kotlin.time.Instant

class ExamCountdownWidgetSnapshotTest {
    private val now = Instant.parse("2026-12-14T00:30:00Z").epochSeconds
    private val config = TermCalendarConfig("2026-3", "2026-12-14", 2, CalendarSource.USER_CALIBRATED)
    private val courses = listOf(
        CourseBlockSummary("a", "数学", "楼 101", 1, 1, 2, teacher = "private-name"),
        CourseBlockSummary("b", "物理", "楼 102", 2, 1, 2),
    )
    private fun exam(id: String, time: String) = ExamItem(id, "科目$id", time, "楼 101", "05", "秋")
    private val exams = listOf(
        exam("tomorrow", "2026-12-15 08:00-10:00"),
        exam("pending", "待定"),
        exam("finished", "2026-12-14 07:00-08:30"),
        exam("today", "2026年12月14日（13:00-15:00）"),
        exam("ongoing", "2026-12-14 08:00-10:00"),
        exam("later", "2026-12-16 10:00-12:00"),
    )

    private fun build(at: Long = now, items: List<ExamItem> = exams) =
        ExamCountdownWidgetSnapshotBuilder.build("秋", items, courses, config, at)

    @Test fun shanghaiEpochAndHalfOpenIntervalsAdvanceWithoutAnotherAppLaunch() {
        val snapshot = build()
        val first = snapshot.upcomingExams.first()
        assertEquals(listOf("ongoing", "today", "tomorrow", "later"), snapshot.upcomingExams.map { it.examId })
        assertEquals(1, snapshot.unscheduledExamCount)
        assertEquals(1797206400L, first.startEpochSeconds)
        assertEquals(1797213600L, first.endEpochSeconds)
        assertEquals("08:00", first.startText)
        assertEquals("2026-12-14", first.dateIso)
        assertEquals("05", first.seatNumber)
        assertEquals("正在考试", ExamCountdownPresenter.nextExam(snapshot, now)?.countdownText)
        assertEquals("今天 13:00", ExamCountdownPresenter.nextExam(snapshot, first.endEpochSeconds!!)?.countdownText)
        assertNull(ExamCountdownPresenter.nextExam(snapshot, now + 3 * 86400))
        val display = ExamCountdownPresenter.present(exams, now)
        assertEquals(listOf("ongoing", "today", "tomorrow", "later", "pending", "finished"),
            display.map { it.exam.examId })
        assertEquals(listOf("正在考试", "今天 13:00", "剩余 23 小时 30 分", "剩余 2 天 1 小时", "时间待定", "已结束"),
            display.map { it.countdownText })
        assertEquals(ExamDisplayPhase.UNSCHEDULED, display[4].phase)
        assertFalse(display[4].exam.isTimeParsed)
        assertEquals(ExamDisplayPhase.FINISHED, display.last().phase)
        val many = (15 downTo 1).map { exam("$it", "2026-12-15 ${it}:00-${it + 1}:00") }
        assertEquals((1..12).map { "$it" }, build(items = many).upcomingExams.map { it.examId })
    }

    @Test fun nextClassAndHolidayUseTheActualShanghaiCalendar() {
        val today = build(items = emptyList())
        assertEquals("今日", today.fallbackNextCourseDayLabel)
        assertEquals("a", today.fallbackNextCourse?.courseId)
        assertEquals(WidgetHolidayCountdown("距本学期结束", "2026-12-27", "2026-12-27", 13), today.holidayCountdown)
        val tomorrow = build(now + 7200)
        assertEquals("明日", tomorrow.fallbackNextCourseDayLabel)
        assertEquals("b", tomorrow.fallbackNextCourse?.courseId)
        val before = build(now - 86400)
        assertEquals("距开学", before.holidayCountdown?.title)
        assertEquals(1, before.holidayCountdown?.daysRemaining)
        assertEquals(0, build(now + 13 * 86400).holidayCountdown?.daysRemaining)
        val after = build(now + 14 * 86400)
        assertEquals("本学期已结束", after.holidayCountdown?.title)
        assertNull(after.fallbackNextCourse)
        assertNull(after.fallbackNextCourseDayLabel)
    }

    @Test fun schemaOneRoundTripsAndRejectsUnknownOrCorruptPayloads() {
        val codec = ExamCountdownWidgetSnapshotCodec
        val snapshot = build()
        val raw = codec.encode(snapshot)
        assertFalse("private-name" in raw || "teacher" in raw || "cacheScope" in raw)
        assertEquals(snapshot, codec.decode(raw))
        assertEquals(snapshot, codec.decode(raw.dropLast(1) + ""","extra":1}"""))
        assertNull(codec.decode(raw.replace("\"schemaVersion\":1,", "")))
        assertNull(codec.decode(codec.encode(snapshot.copy(schemaVersion = 2))))
        assertNull(codec.decode("{"))
        val empty = build(now + 14 * 86400)
        assertEquals(empty, codec.decode(codec.encode(empty)))
    }

    @Test fun viewModelDebugAndRefreshShareWidgetReadiness() {
        var time = now
        val vm = AcademicViewModel(null) { time }
        assertFalse(vm.reminderPlan.value.ready)
        assertNull(vm.examWidgetSnapshot.value)
        vm.onEvent(AcademicUiEvent.DebugSetState(AcademicPreset.CONTENT))
        assertTrue(vm.reminderPlan.value.ready)
        assertTrue(vm.examWidgetSnapshot.value!!.upcomingExams.isNotEmpty())
        time += 86400
        vm.onEvent(AcademicUiEvent.RefreshTimeOutputs)
        assertEquals(time, vm.examWidgetSnapshot.value?.generatedAtEpochSeconds)
        assertEquals("demo-next", vm.examWidgetSnapshot.value?.upcomingExams?.first()?.examId)
        vm.onEvent(AcademicUiEvent.DebugSetState(AcademicPreset.EMPTY))
        assertTrue(vm.reminderPlan.value.ready)
        assertNull(vm.examWidgetSnapshot.value)
    }
}
