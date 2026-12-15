package com.ujsbox.feature.academic

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlinx.serialization.Required
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Clock

@Serializable
data class WidgetCourseItem(
    val courseId: String,
    val displayTitle: String,
    val fullTitle: String,
    val room: String,
    val periodLabel: String,
    val firstPeriod: Int,
    val periodCount: Int,
    val startEpochSeconds: Long,
    val endEpochSeconds: Long,
    val startText: String,
    val endText: String,
    val staggerBadge: String? = null,
    val transitionHintLabel: String? = null,
    val toneIndex: Int,
    val isExam: Boolean = false,
    val isCancelled: Boolean = false,
    val note: String? = null,
)

@Serializable
data class WidgetWeekMiniItem(
    val courseId: String,
    val weekday: Int,
    val firstPeriod: Int,
    val periodCount: Int,
    val displayTitle: String,
    val room: String,
    val startText: String,
    val toneIndex: Int,
    val isExam: Boolean = false,
)

@Serializable
data class TimetableWidgetSnapshot(
    @Required val schemaVersion: Int = 1,
    val generatedAtEpochSeconds: Long,
    val termLabel: String,
    val currentWeek: Int?,
    val weekStatusLabel: String,
    val todayDateIso: String,
    val todayWeekday: Int,
    val todayHolidayBadge: String? = null,
    val tomorrowDateIso: String,
    val tomorrowWeekday: Int,
    val tomorrowHolidayBadge: String? = null,
    val todayItems: List<WidgetCourseItem>,
    val tomorrowPreviewItems: List<WidgetCourseItem>,
    val weekCompactItems: List<WidgetWeekMiniItem>,
)

// Deliberately project only display fields. Never serialize a CourseBlockSummary or an AcademicSnapshot here.
internal data class TimetableDay(val header: WeekDayHeader, val items: List<WidgetCourseItem>)

internal fun timetableDay(
    courses: List<CourseBlockSummary>, config: TermCalendarConfig, date: LocalDate,
): TimetableDay {
    val header = UjsAcademicCalendar.dayHeader(config, date)
    val scheduled = UjsClassSchedule.scheduledCourses(courses, header)
    val items = scheduled.mapIndexed { index, (course, slot) ->
        val transition = scheduled.getOrNull(index - 1)?.let { previous ->
            UjsClassSchedule.transitionBetween(previous.course, course, header.month)
                ?.takeIf { it.isCrossBuilding || it.gapMinutes < 0 }
        }
        WidgetCourseItem(
            courseId = course.courseId, displayTitle = CourseTitleFormatter.compactTitle(course.title),
            fullTitle = course.title, room = course.room,
            periodLabel = UjsClassSchedule.periodLabel(course.firstPeriod, course.periodCount),
            firstPeriod = course.firstPeriod, periodCount = course.periodCount,
            startEpochSeconds = UjsClassSchedule.epochSeconds(date, slot.startMinuteOfDay),
            endEpochSeconds = UjsClassSchedule.epochSeconds(date, slot.endMinuteOfDay),
            startText = slot.startText, endText = slot.endText,
            staggerBadge = UjsClassSchedule.staggerBadge(course.firstPeriod, course.room),
            transitionHintLabel = transition?.label, toneIndex = CourseTitleFormatter.stableToneIndex(course.title),
        )
    }
    return TimetableDay(header, items)
}

object TimetableWidgetSnapshotBuilder {
    fun build(
        termLabel: String, courses: List<CourseBlockSummary>, termConfig: TermCalendarConfig,
        nowEpochSeconds: Long = Clock.System.now().epochSeconds,
    ): TimetableWidgetSnapshot {
        val date = UjsAcademicCalendar.currentShanghaiDate(nowEpochSeconds)
        val status = UjsAcademicCalendar.resolveWeekStatus(termConfig, date)
        val week = (status as? CalendarWeekStatus.InTerm)?.week
        val label = when (status) {
            is CalendarWeekStatus.BeforeTerm -> "距开学 ${status.daysUntilStart} 天"
            is CalendarWeekStatus.InTerm -> "第 ${status.week} 周"
            is CalendarWeekStatus.AfterTerm -> "本学期已结束"
        }
        val today = timetableDay(courses, termConfig, date)
        val tomorrow = timetableDay(courses, termConfig, date.plus(1, DateTimeUnit.DAY))
        val compactWeek = week ?: UjsAcademicCalendar.recommendedWeek(termConfig, date)
        val miniItems = UjsAcademicCalendar.weekDaysFor(termConfig, compactWeek, date).flatMap { header ->
            UjsClassSchedule.scheduledCourses(courses, header).map { (course, slot) ->
                WidgetWeekMiniItem(
                    course.courseId, header.weekday, course.firstPeriod, course.periodCount,
                    CourseTitleFormatter.compactTitle(course.title), course.room, slot.startText,
                    CourseTitleFormatter.stableToneIndex(course.title),
                )
            }.sortedWith(compareBy({ it.firstPeriod }, { it.courseId }))
        }
        return TimetableWidgetSnapshot(
            generatedAtEpochSeconds = nowEpochSeconds, termLabel = termLabel, currentWeek = week, weekStatusLabel = label,
            todayDateIso = today.header.dateIso, todayWeekday = today.header.weekday, todayHolidayBadge = today.header.holidayBadge,
            tomorrowDateIso = tomorrow.header.dateIso, tomorrowWeekday = tomorrow.header.weekday,
            tomorrowHolidayBadge = tomorrow.header.holidayBadge, todayItems = today.items,
            tomorrowPreviewItems = tomorrow.items, weekCompactItems = miniItems,
        )
    }
}

internal val timetableJson = Json {
    encodeDefaults = true
    explicitNulls = false
    ignoreUnknownKeys = true
}

internal inline fun <reified T> decodeTimetableJson(rawJson: String): T? = try {
    timetableJson.decodeFromString<T>(rawJson)
} catch (_: IllegalArgumentException) {
    null // A corrupt local payload is a cache miss, not a command to clear scheduled notifications.
}

object TimetableWidgetSnapshotCodec {
    fun encode(snapshot: TimetableWidgetSnapshot): String = timetableJson.encodeToString(snapshot)

    fun decode(rawJson: String): TimetableWidgetSnapshot? =
        decodeTimetableJson<TimetableWidgetSnapshot>(rawJson)?.takeIf { it.schemaVersion == 1 }
}
