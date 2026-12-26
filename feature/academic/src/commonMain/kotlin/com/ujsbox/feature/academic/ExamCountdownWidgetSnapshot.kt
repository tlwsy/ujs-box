package com.ujsbox.feature.academic

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus
import kotlinx.serialization.Required
import kotlinx.serialization.Serializable
import kotlin.time.Clock

@Serializable
data class WidgetExamItem(
    val examId: String, val courseName: String, val examTimeText: String,
    val dateIso: String?, val startText: String?, val endText: String?,
    val startEpochSeconds: Long?, val endEpochSeconds: Long?,
    val location: String, val seatNumber: String, val termLabel: String, val isTimeParsed: Boolean,
)

@Serializable
data class WidgetHolidayCountdown(
    val title: String, val subtitle: String, val targetDateIso: String?, val daysRemaining: Int?,
)

@Serializable
data class ExamCountdownWidgetSnapshot(
    @Required val schemaVersion: Int = 1,
    val generatedAtEpochSeconds: Long,
    val termLabel: String,
    val weekStatusLabel: String,
    val upcomingExams: List<WidgetExamItem>,
    val unscheduledExamCount: Int,
    val fallbackNextCourse: WidgetCourseItem?,
    val fallbackNextCourseDayLabel: String?,
    val holidayCountdown: WidgetHolidayCountdown?,
)

enum class ExamDisplayPhase { ONGOING, UPCOMING, UNSCHEDULED, FINISHED }

data class ExamCountdownDisplayItem(
    val exam: WidgetExamItem, val phase: ExamDisplayPhase, val countdownText: String,
)

object ExamCountdownPresenter {
    fun present(exams: List<ExamItem>, nowEpochSeconds: Long): List<ExamCountdownDisplayItem> =
        exams.map { display(project(it), nowEpochSeconds) }
            .sortedWith(compareBy({ it.phase }, { it.exam.startEpochSeconds }))

    fun nextExam(snapshot: ExamCountdownWidgetSnapshot, nowEpochSeconds: Long): ExamCountdownDisplayItem? =
        snapshot.upcomingExams.firstOrNull { (it.endEpochSeconds ?: Long.MIN_VALUE) > nowEpochSeconds }
            ?.let { display(it, nowEpochSeconds) }

    private fun project(item: ExamItem): WidgetExamItem {
        val time = ZfExamTimeParser.parse(item.examTimeText)
        val date = time?.let { LocalDate.parse(it.dateIso) }
        fun epoch(minute: Int?) = if (minute == null || date == null) null else UjsClassSchedule.epochSeconds(date, minute)
        return WidgetExamItem(
            item.examId, item.courseName, item.examTimeText, time?.dateIso, time?.startText, time?.endText,
            epoch(time?.startMinuteOfDay), epoch(time?.endMinuteOfDay),
            item.location, item.seatNumber, item.termLabel, time != null,
        )
    }

    private fun display(item: WidgetExamItem, now: Long): ExamCountdownDisplayItem {
        val start = item.startEpochSeconds
        val end = item.endEpochSeconds
        fun result(phase: ExamDisplayPhase, text: String) = ExamCountdownDisplayItem(item, phase, text)
        if (start == null || end == null) return result(ExamDisplayPhase.UNSCHEDULED, "时间待定")
        if (now >= end) return result(ExamDisplayPhase.FINISHED, "已结束")
        if (now >= start) return result(ExamDisplayPhase.ONGOING, "正在考试")
        val minutes = (start - now + 59) / 60
        val hours = minutes / 60
        val text = when {
            item.dateIso == UjsAcademicCalendar.currentShanghaiDate(now).toString() -> "今天 ${item.startText}"
            hours < 24 -> "剩余 $hours 小时 ${minutes % 60} 分"
            else -> "剩余 ${hours / 24} 天 ${hours % 24} 小时"
        }
        return result(ExamDisplayPhase.UPCOMING, text)
    }
}

internal fun TermCalendarConfig.lastTeachingDay(): LocalDate =
    LocalDate.parse(firstMondayIso).plus(totalWeeks.coerceIn(1, 30) * 7 - 1, DateTimeUnit.DAY)

object ExamCountdownWidgetSnapshotBuilder {
    fun build(
        termLabel: String, exams: List<ExamItem>, courses: List<CourseBlockSummary>, termConfig: TermCalendarConfig,
        nowEpochSeconds: Long = Clock.System.now().epochSeconds,
    ): ExamCountdownWidgetSnapshot = fromTimetable(
        TimetableWidgetSnapshotBuilder.build(termLabel, courses, termConfig, nowEpochSeconds), exams, termConfig,
    )

    // Use the exact same holiday swaps, custom classes and calibrated times as the timetable widget.
    internal fun fromTimetable(
        timetable: TimetableWidgetSnapshot, exams: List<ExamItem>, config: TermCalendarConfig,
    ): ExamCountdownWidgetSnapshot {
        val now = timetable.generatedAtEpochSeconds
        val today = UjsAcademicCalendar.currentShanghaiDate(now)
        val entries = ExamCountdownPresenter.present(exams, now)
        fun next(items: List<WidgetCourseItem>) = items.firstOrNull {
            !it.isExam && !it.isCancelled && it.endEpochSeconds > now
        }
        val todayCourse = next(timetable.todayItems)
        val fallback = todayCourse ?: next(timetable.tomorrowPreviewItems)
        val holiday = when (val status = UjsAcademicCalendar.resolveWeekStatus(config, today)) {
            is CalendarWeekStatus.BeforeTerm ->
                WidgetHolidayCountdown("距开学", config.firstMondayIso, config.firstMondayIso, status.daysUntilStart)
            is CalendarWeekStatus.InTerm -> {
                val end = config.lastTeachingDay()
                WidgetHolidayCountdown("距本学期结束", end.toString(), end.toString(), today.daysUntil(end))
            }
            is CalendarWeekStatus.AfterTerm -> WidgetHolidayCountdown("本学期已结束", timetable.termLabel, null, null)
        }
        return ExamCountdownWidgetSnapshot(
            generatedAtEpochSeconds = now, termLabel = timetable.termLabel, weekStatusLabel = timetable.weekStatusLabel,
            upcomingExams = entries.filter { it.phase == ExamDisplayPhase.UPCOMING || it.phase == ExamDisplayPhase.ONGOING }
                .take(12).map { it.exam },
            unscheduledExamCount = entries.count { it.phase == ExamDisplayPhase.UNSCHEDULED },
            // Free-form timetable notes are private and may include personal details.
            fallbackNextCourse = fallback?.copy(note = null, transitionHintLabel = null),
            fallbackNextCourseDayLabel = when {
                todayCourse != null -> "今日"
                fallback != null -> "明日"
                else -> null
            },
            holidayCountdown = holiday,
        )
    }
}

object ExamCountdownWidgetSnapshotCodec {
    fun encode(snapshot: ExamCountdownWidgetSnapshot): String = timetableJson.encodeToString(snapshot)

    fun decode(rawJson: String): ExamCountdownWidgetSnapshot? =
        decodeTimetableJson<ExamCountdownWidgetSnapshot>(rawJson)?.takeIf { snapshot ->
            snapshot.schemaVersion == 1 && snapshot.unscheduledExamCount >= 0 && snapshot.upcomingExams.size <= 12 &&
                snapshot.upcomingExams.all {
                    it.isTimeParsed && it.startEpochSeconds != null && it.endEpochSeconds != null &&
                        it.startEpochSeconds < it.endEpochSeconds
                }
        }
}
