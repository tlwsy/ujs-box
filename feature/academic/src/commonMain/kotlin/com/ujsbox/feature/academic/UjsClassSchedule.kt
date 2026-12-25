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

data class CourseTransitionHint(
    val fromRoom: String, val toRoom: String, val gapMinutes: Int, val isCrossBuilding: Boolean, val label: String,
)

enum class TodaySchedulePhase { ONGOING, UPCOMING, FINISHED, NO_CLASS_TODAY }

data class TodayScheduleSummary(
    val phase: TodaySchedulePhase, val course: CourseBlockSummary? = null, val clockSlot: CourseClockSlot? = null,
    val liveWindow: CourseLiveWindow? = null, val staggerBadge: String? = null,
    val transitionHint: CourseTransitionHint? = null, val remainingCount: Int = 0, val totalCountToday: Int = 0,
    val displayTitle: String = course?.title?.let(CourseTitleFormatter::compactTitle).orEmpty(),
    val isExam: Boolean = false, val note: String? = null, val renderedItem: RenderedCourseItem? = null,
    val todayItems: List<RenderedCourseItem> = emptyList(),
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
        return clockSlot(start, end)
    }

    internal fun clockSlot(start: Int, end: Int) = CourseClockSlot(start.clockText(), end.clockText(), start, end)

    fun buildingOffsetMinutes(period: Int, room: String): Int = when (period) {
        3, 4 -> when {
            "三山楼" in room || "讲堂群" in room || "实践楼" in room -> 20
            "三江楼" in room || "材料" in room || "机械" in room -> 10
            else -> 0
        }
        7, 8 -> if ("北固" in room) -10 else 0
        else -> 0
    }

    private fun startMinute(period: Int, room: String, month: Int): Int {
        val summerShift = if (month in 4..9) 30 else 0
        return when (period) {
            1, 2 -> 8 * 60 + (period - 1) * 55
            3, 4 -> 10 * 60 + (period - 3) * 55
            5, 6 -> 13 * 60 + 30 + (period - 5) * 55 + summerShift
            7, 8 -> 15 * 60 + 30 + (period - 7) * 55 + summerShift
            else -> 18 * 60 + 30 + (period - 9) * 55 + summerShift
        } + buildingOffsetMinutes(period, room)
    }

    fun staggerBadge(firstPeriod: Int, room: String): String? = when (val offset = buildingOffsetMinutes(firstPeriod, room)) {
        0 -> null
        else -> if (offset > 0) "+${offset}分" else "${offset}分"
    }

    fun buildingZone(room: String): String? = when {
        "北固" in room -> "北固校区"
        "三山楼" in room -> "三山楼"
        "讲堂群" in room -> "讲堂群"
        "实践楼" in room -> "实践楼"
        "三江楼" in room -> "三江楼"
        "材料" in room -> "材料楼"
        "机械" in room -> "机械楼"
        "京江楼" in room -> "京江楼"
        "主楼" in room -> "主楼"
        "实验楼" in room -> "实验楼"
        else -> null
    }

    fun staggerExplanation(firstPeriod: Int, periodCount: Int, room: String, month: Int = currentShanghaiMonth()): String? {
        val slot = slotForCourse(firstPeriod, periodCount, room, month) ?: return null
        val offset = buildingOffsetMinutes(firstPeriod, room)
        val summer = firstPeriod >= 5 && month in 4..9
        val change = when {
            offset > 0 -> "错峰顺延${offset}分钟"
            offset < 0 -> "提前${-offset}分钟"
            summer -> "夏令作息较冬令顺延30分钟"
            else -> return null
        }
        val season = if (summer && offset != 0) "夏令作息，" else ""
        return "${buildingZone(room).orEmpty()}${periodLabel(firstPeriod, periodCount)}$change（$season${slot.startText}上课）"
    }

    fun transitionBetween(
        previous: CourseBlockSummary, next: CourseBlockSummary, month: Int = currentShanghaiMonth(),
    ): CourseTransitionHint? {
        val before = slotForCourse(previous.firstPeriod, previous.periodCount, previous.room, month) ?: return null
        val after = slotForCourse(next.firstPeriod, next.periodCount, next.room, month) ?: return null
        return transition(previous, next, after.startMinuteOfDay - before.endMinuteOfDay)
    }

    internal fun transitionBetween(previous: RenderedCourseItem, next: RenderedCourseItem): CourseTransitionHint =
        transition(previous.course, next.course,
            requireNotNull(next.clockSlot).startMinuteOfDay - requireNotNull(previous.clockSlot).endMinuteOfDay)

    private fun transition(previous: CourseBlockSummary, next: CourseBlockSummary, gap: Int): CourseTransitionHint {
        val from = buildingZone(previous.room)
        val to = buildingZone(next.room)
        val cross = from != null && to != null && from != to && gap in 0..90
        val route = if (cross) "$from → $to · " else ""
        val interval = if (gap < 0) "重叠 ${-gap} 分钟" else "间隔 $gap 分钟"
        return CourseTransitionHint(previous.room, next.room, gap, cross, route + interval)
    }

    fun currentShanghaiMinuteOfDay(nowEpochSeconds: Long = Clock.System.now().epochSeconds): Int =
        Instant.fromEpochSeconds(nowEpochSeconds).toLocalDateTime(shanghai).let { it.hour * 60 + it.minute }

    fun summarizeToday(
        courses: List<CourseBlockSummary>, termConfig: TermCalendarConfig,
        nowEpochSeconds: Long = Clock.System.now().epochSeconds,
        overlay: TimetableOverlayStoreData = TimetableOverlayStoreData(), exams: List<ExamItem> = emptyList(),
        displayPrefs: TimetableDisplayPrefs = TimetableDisplayPrefs(),
    ): TodayScheduleSummary {
        val today = UjsAcademicCalendar.currentShanghaiDate(nowEpochSeconds)
        val projection = TimetableMerger.Projection(courses, termConfig, overlay, exams, displayPrefs)
        val scheduled = projection.scheduled(projection.header(today))
        if (scheduled.isEmpty()) return TodayScheduleSummary(TodaySchedulePhase.NO_CLASS_TODAY)
        fun unfinished(item: RenderedCourseItem) = epochSeconds(today, requireNotNull(item.clockSlot).endMinuteOfDay) >= nowEpochSeconds
        val index = scheduled.indexOfFirst(::unfinished)
        if (index < 0) return TodayScheduleSummary(
            TodaySchedulePhase.FINISHED, totalCountToday = scheduled.size, todayItems = scheduled,
        )
        val item = scheduled[index]
        val slot = requireNotNull(item.clockSlot)
        val live = window(item.course, slot, today, nowEpochSeconds)
        return TodayScheduleSummary(
            phase = if (live.isOngoing) TodaySchedulePhase.ONGOING else TodaySchedulePhase.UPCOMING,
            course = item.course, clockSlot = slot, liveWindow = live, staggerBadge = item.staggerBadge,
            transitionHint = scheduled.getOrNull(index - 1)?.let { transitionBetween(it, item) },
            remainingCount = scheduled.count(::unfinished), totalCountToday = scheduled.size,
            displayTitle = item.displayTitle, isExam = item.kind == CourseSlotKind.EXAM, note = item.note, renderedItem = item,
            todayItems = scheduled,
        )
    }

    internal fun periodLabel(first: Int, count: Int) = if (count == 1) "第${first}节" else "第$first-${first + count - 1}节"

    private fun Int.clockText() = (this / 60).toString().padStart(2, '0') + ":" + (this % 60).toString().padStart(2, '0')

    fun todayCourseWindow(
        courses: List<CourseBlockSummary>,
        selectedWeek: Int,
        nowEpochSeconds: Long = Clock.System.now().epochSeconds,
    ): CourseLiveWindow? {
        val today = UjsAcademicCalendar.currentShanghaiDate(nowEpochSeconds)
        return courses.asSequence()
            .filter { it.weekday == today.dayOfWeek.isoDayNumber && it.isActiveIn(selectedWeek) }
            .mapNotNull { window(it, today, nowEpochSeconds) }
            .filter { it.endEpochSeconds >= nowEpochSeconds }
            // Every unfinished course that already started sorts ahead of every future one.
            .minByOrNull { it.startEpochSeconds }
    }

    /** Explicit selection projects the course onto today, independent of its weekday or teaching weeks. */
    fun windowForCourseToday(
        course: CourseBlockSummary,
        nowEpochSeconds: Long = Clock.System.now().epochSeconds,
    ): CourseLiveWindow? = window(course, UjsAcademicCalendar.currentShanghaiDate(nowEpochSeconds), nowEpochSeconds)

    private fun window(course: CourseBlockSummary, today: LocalDate, now: Long): CourseLiveWindow? {
        val slot = slotForCourse(course.firstPeriod, course.periodCount, course.room, today.month.number) ?: return null
        return window(course, slot, today, now)
    }

    internal fun epochSeconds(date: LocalDate, minute: Int): Long =
        date.atTime(minute / 60, minute % 60).toInstant(shanghai).epochSeconds

    private fun window(course: CourseBlockSummary, slot: CourseClockSlot, today: LocalDate, now: Long): CourseLiveWindow {
        val start = epochSeconds(today, slot.startMinuteOfDay)
        val end = epochSeconds(today, slot.endMinuteOfDay)
        val label = periodLabel(course.firstPeriod, course.periodCount)
        return CourseLiveWindow(course.courseId, course.title, course.room, label, start, end, now in start..end)
    }
}
