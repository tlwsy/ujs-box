package com.ujsbox.feature.academic

import kotlinx.datetime.LocalDate
import kotlin.test.*
import kotlin.time.Instant

class UjsAcademicCalendarTest {
    private val calendar = UjsAcademicCalendar
    private val term = AcademicTerm.forSemester(2026, "3")
    private val config = calendar.defaultConfigFor(term)

    @Test fun verifiedStartAndBothTermBoundariesUseShanghai() {
        assertEquals(TermCalendarConfig("2026-3", "2026-08-31", 20, CalendarSource.VERIFIED_BUNDLED), config)
        assertEquals(term, AcademicTerm.current(LocalDate.parse("2026-08-31")))
        val monday = calendar.currentShanghaiDate(Instant.parse("2026-12-13T16:00:00Z").epochSeconds)
        assertEquals(LocalDate.parse("2026-12-14"), monday)
        assertEquals(CalendarWeekStatus.InTerm(16), calendar.resolveWeekStatus(config, monday))
        assertEquals(16, calendar.recommendedWeek(config, monday))
        fun status(iso: String) = calendar.resolveWeekStatus(config, LocalDate.parse(iso))
        assertEquals(CalendarWeekStatus.BeforeTerm(2), status("2026-08-29"))
        assertEquals(1, calendar.recommendedWeek(config, LocalDate.parse("2026-08-29")))
        assertEquals(CalendarWeekStatus.InTerm(1), status("2026-08-31"))
        assertEquals(CalendarWeekStatus.InTerm(1), status("2026-09-06"))
        assertEquals(CalendarWeekStatus.InTerm(20), status("2027-01-17"))
        assertEquals(CalendarWeekStatus.AfterTerm(20), status("2027-01-18"))
        assertEquals(20, calendar.recommendedWeek(config, LocalDate.parse("2027-01-18")))
    }

    @Test fun fallbackDatesAreMondaysInCorrectAcademicYear() {
        for ((term, start) in listOf(AcademicTerm.forSemester(2025, "3") to "2025-09-01",
            AcademicTerm.forSemester(2025, "12") to "2026-02-23")) {
            val fallback = calendar.defaultConfigFor(term)
            assertEquals(CalendarSource.ESTIMATED_FALLBACK, fallback.source)
            assertEquals(start, fallback.firstMondayIso)
        }
    }

    @Test fun calibrationNormalizesEveryWeekdayAndClamps() {
        for (day in 14..20) {
            val date = LocalDate(2026, 12, day)
            assertEquals("2026-12-14", calendar.normalizeToMondayIso(date.toString()))
            assertEquals("2026-08-31", calendar.calibrateFirstMondayFromCurrentWeek(16, date))
            assertEquals("2026-12-14", calendar.calibrateFirstMondayFromCurrentWeek(-5, date))
            assertEquals("2026-05-25", calendar.calibrateFirstMondayFromCurrentWeek(Int.MAX_VALUE, date))
        }
        for (invalid in listOf("2026-02-29", "26-1-1", "2026-09-01T00:00", "")) assertNull(calendar.normalizeToMondayIso(invalid))
    }

    @Test fun headersKeepDestinationDateAndExposeSourceForMakeup() {
        val adjusted = config.copy(holidaySwaps = listOf(
            HolidaySwapRule("2026-08-31", HolidaySwapKind.DAY_OFF, label = "放假"),
            HolidaySwapRule("2026-09-05", HolidaySwapKind.FOLLOW_WEEKDAY, 2, 5, "补课"),
        ))
        val days = calendar.weekDaysFor(adjusted, 0, LocalDate(2026, 9, 5))
        assertEquals((1..7).toList(), days.map { it.weekday })
        assertEquals(WeekDayHeader(1, "2026-08-31", 8, 31, false, "放假", true), days.first())
        assertEquals(WeekDayHeader(6, "2026-09-05", 9, 5, true, "补课", false, 2, 5), days.single { it.isToday })
        assertEquals(WeekDayHeader(7, "2026-09-06", 9, 6, false, effectiveSourceWeek = 1, effectiveSourceWeekday = 7), days.last())
    }
}
