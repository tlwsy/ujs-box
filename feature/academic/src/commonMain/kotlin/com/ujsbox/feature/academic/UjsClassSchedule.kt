package com.ujsbox.feature.academic

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.number
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import kotlin.time.Instant

data class CourseClockSlot(
    val startText: String,
    val endText: String,
    val startMinuteOfDay: Int,
    val endMinuteOfDay: Int,
)

data class CourseLiveWindow(
    val courseId: String,
    val title: String,
    val room: String,
    val periodLabel: String,
    val startEpochSeconds: Long,
    val endEpochSeconds: Long,
    val isOngoing: Boolean,
)

/** 校办〔2026〕6号、17号. All dates and bells use the campus time zone, not the device zone. */
object UjsClassSchedule {
    private val shanghai = TimeZone.of("Asia/Shanghai")
    private const val PERIOD_MINUTES = 45

    fun currentShanghaiMonth(): Int = Clock.System.now().toLocalDateTime(shanghai).month.number

    fun periodStartLabel(period: Int, month: Int = currentShanghaiMonth()): String =
        if (period in 1..11) startMinute(period, "", month).clockText() else ""

    fun slotForCourse(
        firstPeriod: Int,
        periodCount: Int,
        room: String = "",
        month: Int = currentShanghaiMonth(),
    ): CourseClockSlot? {
        // Check count before adding it so even Int.MAX_VALUE cannot wrap into a valid slot.
        if (firstPeriod !in 1..11 || periodCount !in 1..(12 - firstPeriod)) return null
        val start = startMinute(firstPeriod, room, month)
        val end = startMinute(firstPeriod + periodCount - 1, room, month) + PERIOD_MINUTES
        return CourseClockSlot(start.clockText(), end.clockText(), start, end)
    }

    private fun startMinute(period: Int, room: String, month: Int): Int {
        val summerShift = if (month in 4..9) 30 else 0
        return when (period) {
            1, 2 -> 8 * 60 + (period - 1) * 55
            3, 4 -> 10 * 60 + (period - 3) * 55 + when {
                "三山楼" in room || "讲堂群" in room || "实践楼" in room -> 20
                "三江楼" in room || "材料" in room || "机械" in room -> 10
                else -> 0
            }
            5, 6 -> 13 * 60 + 30 + (period - 5) * 55 + summerShift
            7, 8 -> 15 * 60 + 30 + (period - 7) * 55 + summerShift - (if ("北固" in room) 10 else 0)
            else -> 18 * 60 + 30 + (period - 9) * 55 + summerShift
        }
    }

    private fun Int.clockText() = (this / 60).toString().padStart(2, '0') + ":" + (this % 60).toString().padStart(2, '0')

    fun todayCourseWindow(
        courses: List<CourseBlockSummary>,
        selectedWeek: Int,
        nowEpochSeconds: Long = Clock.System.now().epochSeconds,
    ): CourseLiveWindow? {
        val today = Instant.fromEpochSeconds(nowEpochSeconds).toLocalDateTime(shanghai).date
        return courses.asSequence()
            .filter { it.weekday == today.dayOfWeek.isoDayNumber && (it.weeks.isEmpty() || selectedWeek in it.weeks) }
            .mapNotNull { window(it, today, nowEpochSeconds) }
            .filter { it.endEpochSeconds >= nowEpochSeconds }
            // Every unfinished course that already started sorts ahead of every future one.
            .minByOrNull { it.startEpochSeconds }
    }

    /** Explicit selection projects the course onto today, independent of its weekday or teaching weeks. */
    fun windowForCourseToday(
        course: CourseBlockSummary,
        nowEpochSeconds: Long = Clock.System.now().epochSeconds,
    ): CourseLiveWindow? = window(course, Instant.fromEpochSeconds(nowEpochSeconds).toLocalDateTime(shanghai).date, nowEpochSeconds)

    private fun window(course: CourseBlockSummary, today: LocalDate, now: Long): CourseLiveWindow? {
        val slot = slotForCourse(course.firstPeriod, course.periodCount, course.room, today.month.number) ?: return null
        fun epoch(minute: Int) = today.atTime(minute / 60, minute % 60).toInstant(shanghai).epochSeconds
        val start = epoch(slot.startMinuteOfDay)
        val end = epoch(slot.endMinuteOfDay)
        val label = if (course.periodCount == 1) "第${course.firstPeriod}节"
            else "第${course.firstPeriod}-${course.firstPeriod + course.periodCount - 1}节"
        return CourseLiveWindow(course.courseId, course.title, course.room, label, start, end, now in start..end)
    }
}
