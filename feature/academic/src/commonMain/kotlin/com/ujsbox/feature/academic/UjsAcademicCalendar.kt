package com.ujsbox.feature.academic

import kotlinx.datetime.*
import kotlinx.serialization.Serializable
import kotlin.time.Clock
import kotlin.time.Instant

@Serializable enum class CalendarSource { USER_CALIBRATED, VERIFIED_BUNDLED, ESTIMATED_FALLBACK }
@Serializable enum class HolidaySwapKind { DAY_OFF, FOLLOW_WEEKDAY }

@Serializable
data class HolidaySwapRule(
    val dateIso: String, val kind: HolidaySwapKind,
    val targetWeek: Int? = null, val targetWeekday: Int? = null, val label: String = "",
)

@Serializable
data class TermCalendarConfig(
    val termKey: String, val firstMondayIso: String, val totalWeeks: Int = 20,
    val source: CalendarSource, val holidaySwaps: List<HolidaySwapRule> = emptyList(),
)

sealed interface CalendarWeekStatus {
    data class BeforeTerm(val daysUntilStart: Int) : CalendarWeekStatus
    data class InTerm(val week: Int) : CalendarWeekStatus
    data class AfterTerm(val lastWeek: Int) : CalendarWeekStatus
}

data class CalendarCalibrationState(
    val firstMondayIso: String, val totalWeeks: Int, val source: CalendarSource, val status: CalendarWeekStatus,
)

data class WeekDayHeader(
    val weekday: Int, val dateIso: String, val month: Int, val dayOfMonth: Int, val isToday: Boolean,
    val holidayBadge: String? = null, val isDayOff: Boolean = false,
    val effectiveSourceWeek: Int? = null, val effectiveSourceWeekday: Int? = null,
)

object UjsAcademicCalendar {
    private val shanghai = TimeZone.of("Asia/Shanghai")

    fun termKeyFor(term: AcademicTerm): String = "${term.academicYear}-${term.semesterCode}"

    fun currentShanghaiDate(nowEpochSeconds: Long = Clock.System.now().epochSeconds): LocalDate =
        Instant.fromEpochSeconds(nowEpochSeconds).toLocalDateTime(shanghai).date

    fun defaultConfigFor(term: AcademicTerm): TermCalendarConfig {
        val key = termKeyFor(term)
        if (key == "2026-3") return TermCalendarConfig(key, "2026-08-31", source = CalendarSource.VERIFIED_BUNDLED)
        val anchor = if (term.semesterCode == "3") LocalDate(term.academicYear, 9, 1)
            else LocalDate(term.academicYear + 1, 3, 1)
        return TermCalendarConfig(key, anchor.monday().toString(), source = CalendarSource.ESTIMATED_FALLBACK)
    }

    private fun LocalDate.monday() = minus(dayOfWeek.isoDayNumber - 1, DateTimeUnit.DAY)

    fun normalizeToMondayIso(isoDate: String): String? {
        if (isoDate.length != 10) return null
        return LocalDate.parseOrNull(isoDate)?.monday()?.toString()?.takeIf { it.length == 10 }
    }

    fun calibrateFirstMondayFromCurrentWeek(currentWeek: Int, todayDate: LocalDate = currentShanghaiDate()): String =
        todayDate.monday().minus(currentWeek.coerceIn(1, 30) - 1, DateTimeUnit.WEEK).toString()

    fun resolveWeekStatus(config: TermCalendarConfig, todayDate: LocalDate = currentShanghaiDate()): CalendarWeekStatus {
        val offset = LocalDate.parse(config.firstMondayIso).daysUntil(todayDate)
        val last = config.totalWeeks.coerceIn(1, 30)
        return when {
            offset < 0 -> CalendarWeekStatus.BeforeTerm(-offset)
            offset >= last * 7 -> CalendarWeekStatus.AfterTerm(last)
            else -> CalendarWeekStatus.InTerm(offset / 7 + 1)
        }
    }

    fun recommendedWeek(config: TermCalendarConfig, todayDate: LocalDate = currentShanghaiDate()): Int =
        when (val status = resolveWeekStatus(config, todayDate)) {
            is CalendarWeekStatus.BeforeTerm -> 1
            is CalendarWeekStatus.InTerm -> status.week.coerceIn(1, 30)
            is CalendarWeekStatus.AfterTerm -> status.lastWeek.coerceIn(1, 30)
        }

    fun weekDaysFor(config: TermCalendarConfig, week: Int, todayDate: LocalDate = currentShanghaiDate()): List<WeekDayHeader> {
        val selected = week.coerceIn(1, 30)
        val monday = LocalDate.parse(config.firstMondayIso).plus(selected - 1, DateTimeUnit.WEEK)
        return List(7) { index ->
            dayHeader(config, monday.plus(index, DateTimeUnit.DAY), todayDate, selected)
        }
    }

    // A real date outside the term has no source unless an explicit makeup rule applies.
    // The grid can still request an arbitrary teaching week (including weeks beyond term end).
    internal fun dayHeader(
        config: TermCalendarConfig, date: LocalDate, today: LocalDate = date,
        week: Int? = (resolveWeekStatus(config, date) as? CalendarWeekStatus.InTerm)?.week,
    ): WeekDayHeader {
        val iso = date.toString()
        val weekday = date.dayOfWeek.isoDayNumber
        val rule = config.holidaySwaps.firstOrNull { it.dateIso == iso }
        val off = rule?.kind == HolidaySwapKind.DAY_OFF
        val follow = rule?.takeIf { it.kind == HolidaySwapKind.FOLLOW_WEEKDAY }
        val sourceWeek = when {
            off -> null
            follow == null -> week
            else -> follow.targetWeek?.takeIf { it in 1..30 } ?: week ?: recommendedWeek(config, date)
        }
        return WeekDayHeader(
            weekday, iso, date.month.number, date.day, date == today,
            holidayBadge = rule?.label?.ifBlank { if (off) "休" else "调" }, isDayOff = off,
            effectiveSourceWeek = sourceWeek,
            effectiveSourceWeekday = if (sourceWeek == null) null else follow?.targetWeekday?.takeIf { it in 1..7 } ?: weekday,
        )
    }
}

internal fun CourseBlockSummary.isActiveIn(week: Int): Boolean = weeks.isEmpty() || week in weeks
