package com.ujsbox.feature.academic

import kotlinx.serialization.Serializable
import kotlin.time.Clock

@Serializable enum class TimetableGridDensity { COMPACT, STANDARD, COMFORTABLE }
@Serializable enum class WeekendDisplayMode { AUTO, ALWAYS_SHOW, HIDE_EMPTY }
@Serializable enum class EveningDisplayMode { AUTO, ALWAYS_SHOW, HIDE_EMPTY }

@Serializable
data class TimetableDisplayPrefs(
    val showNonCurrentWeekCourses: Boolean = false,
    val gridDensity: TimetableGridDensity = TimetableGridDensity.STANDARD,
    val weekendDisplayMode: WeekendDisplayMode = WeekendDisplayMode.AUTO,
    val eveningDisplayMode: EveningDisplayMode = EveningDisplayMode.AUTO,
    val showClockTimeOnGrid: Boolean = true,
)

object CourseTitleFormatter {
    private val annotations = Regex("""(?:\s*[（(]\s*(?:理论|必修|选修|限选|任选)\s*[）)])+$""")
    private val shortNames = mapOf(
        "毛泽东思想和中国特色社会主义理论体系概论" to "毛概",
        "习近平新时代中国特色社会主义思想概论" to "习概",
        "马克思主义基本原理概论" to "马原",
        "马克思主义基本原理" to "马原",
        "中国近现代史纲要" to "近现代史",
        "思想道德与法治" to "思修法治",
        "形势与政策" to "形势政策",
    )

    fun compactTitle(rawTitle: String): String {
        val title = rawTitle.trim().replace(annotations, "")
        for ((name, short) in shortNames) {
            if (title.startsWith(name)) return short + title.substring(name.length)
        }
        return title
    }

    fun stableToneIndex(courseTitle: String, paletteSize: Int = 8): Int {
        var hash = 2166136261u
        for (char in courseTitle) hash = (hash xor char.code.toUInt()) * 16777619u
        return (hash % paletteSize.coerceAtLeast(1).toUInt()).toInt()
    }
}

enum class CourseSlotKind { ACTIVE, GHOST }

data class RenderedCourseItem(
    val course: CourseBlockSummary, val displayTitle: String, val clockSlot: CourseClockSlot?, val staggerBadge: String?,
    val toneIndex: Int, val kind: CourseSlotKind, val isPassedToday: Boolean,
)

data class RenderedGridSlot(
    val slotId: String, val weekday: Int, val firstPeriod: Int, val lastPeriod: Int,
    val primary: RenderedCourseItem, val items: List<RenderedCourseItem>, val hasActiveCourse: Boolean,
)

data class RenderedDayColumn(val header: WeekDayHeader, val slots: List<RenderedGridSlot>)

data class RenderedWeekTimetable(
    val week: Int, val monthLabel: String, val days: List<RenderedDayColumn>, val visiblePeriodCount: Int,
    val hasWeekendCourses: Boolean, val hasEveningCourses: Boolean, val totalActiveCourseCount: Int,
)

object TimetableWeekProjector {
    fun project(
        courses: List<CourseBlockSummary>, termConfig: TermCalendarConfig, selectedWeek: Int,
        displayPrefs: TimetableDisplayPrefs, nowEpochSeconds: Long = Clock.System.now().epochSeconds,
    ): RenderedWeekTimetable {
        val today = UjsAcademicCalendar.currentShanghaiDate(nowEpochSeconds)
        val minute = UjsClassSchedule.currentShanghaiMinuteOfDay(nowEpochSeconds)
        val week = selectedWeek.coerceIn(1, 30)
        val headers = UjsAcademicCalendar.weekDaysFor(termConfig, week, today)
        val byDay = courses.groupBy { it.weekday }
        var activeCount = 0
        val columns = headers.map { header ->
            val items = byDay[header.effectiveSourceWeekday].orEmpty().mapNotNull { course ->
                val active = course.isActiveIn(header.effectiveSourceWeek ?: return@mapNotNull null)
                if (!active && !displayPrefs.showNonCurrentWeekCourses) return@mapNotNull null
                val clock = UjsClassSchedule.slotForCourse(course.firstPeriod, course.periodCount, course.room, header.month)
                    ?: return@mapNotNull null // No grid coordinates for periods outside 1..11.
                if (active) activeCount++
                RenderedCourseItem(
                    course, CourseTitleFormatter.compactTitle(course.title), clock,
                    UjsClassSchedule.staggerBadge(course.firstPeriod, course.room),
                    CourseTitleFormatter.stableToneIndex(course.title),
                    if (active) CourseSlotKind.ACTIVE else CourseSlotKind.GHOST,
                    header.isToday && clock.endMinuteOfDay < minute,
                )
            }
            RenderedDayColumn(header, mergeSlots(header, items))
        }
        val weekend = columns.drop(5).any { it.slots.isNotEmpty() }
        val evening = columns.any { day -> day.slots.any { it.lastPeriod >= 9 } }
        val showWeekend = when (displayPrefs.weekendDisplayMode) {
            WeekendDisplayMode.ALWAYS_SHOW -> true
            WeekendDisplayMode.HIDE_EMPTY -> weekend
            WeekendDisplayMode.AUTO -> weekend || headers.drop(5).any { it.isToday }
        }
        val monthLabel = headers.map { it.month }.distinct().joinToString("/") + "月"
        return RenderedWeekTimetable(
            week, monthLabel, if (showWeekend) columns else columns.take(5),
            if (displayPrefs.eveningDisplayMode == EveningDisplayMode.ALWAYS_SHOW || evening) 11 else 8,
            weekend, evening, activeCount,
        )
    }

    // Merge in chronological order first: a ghost can bridge two otherwise disjoint active courses.
    private fun mergeSlots(header: WeekDayHeader, items: List<RenderedCourseItem>): List<RenderedGridSlot> = buildList {
        val sorted = items.sortedBy { it.course.firstPeriod }
        var start = 0
        while (start < sorted.size) {
            val first = sorted[start].course.firstPeriod
            var last = first
            var end = start
            while (end < sorted.size && sorted[end].course.firstPeriod <= last) {
                val course = sorted[end++].course
                last = maxOf(last, course.firstPeriod + course.periodCount - 1)
            }
            val group = sorted.subList(start, end).sortedWith(
                compareBy<RenderedCourseItem> { it.kind == CourseSlotKind.GHOST }
                    .thenBy { it.course.firstPeriod }.thenByDescending { it.course.periodCount }
            )
            add(RenderedGridSlot("${header.dateIso}:$first-$last", header.weekday, first, last,
                group.first(), group, group.first().kind == CourseSlotKind.ACTIVE))
            start = end
        }
    }
}
