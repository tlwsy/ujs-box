package com.ujsbox.feature.academic

import kotlin.test.*

class ZfExamTimeParserTest {
    @Test fun acceptsCommonDatesDelimitersAndWeekAnnotations() {
        val expected = ParsedExamSchedule("2026-12-28", 510, 630, "08:30", "10:30", 1, 3)
        for (text in listOf("2026-12-28(08:30-10:30)", "2026-12-28 (08:30-10:30)",
            "2026-12-28（08：30～10：30）", "2026-12-28 08:30-10:30", "2026/12/28 8:30~10:30",
            "2026.12.28 8:30至10:30", "2026年12月28日 8:30–10:30", "第18周 周一 2026-12-28(08:30—10:30) 星期一")) {
            assertEquals(expected, ZfExamTimeParser.parse(text), text)
        }
        assertEquals(expected.copy(dateIso = "2026-01-05"), ZfExamTimeParser.parse("2026年1月5日(8:30-10:30)"))
        assertEquals("2024-02-29", ZfExamTimeParser.parse("2024/2/29 0:00-23:59")?.dateIso)
    }

    @Test fun mapsHalfOpenIntervalsBySeasonAndBreakDistance() {
        fun assertRange(expected: IntRange, input: String) {
            val parsed = assertNotNull(ZfExamTimeParser.parse(input))
            assertEquals(expected, parsed.mappedFirstPeriod until (parsed.mappedFirstPeriod + parsed.mappedPeriodCount))
        }
        assertRange(5..7, "2026/12/28 14:00~16:00")
        assertRange(5..6, "2026.09.28 14:00至16:00")
        assertRange(1..1, "2026-12-28 08:45-08:50")
        assertRange(2..2, "2026-12-28 08:51-08:54")
        assertRange(1..1, "2026-12-28 00:00-00:01")
        assertRange(11..11, "2026-12-28 23:58-23:59")
        assertRange(1..11, "2026-12-28 00:00-23:59")
    }

    @Test fun rejectsMalformedDatesInvalidMinutesOvernightAndMidnightEnd() {
        listOf("", "待定", "2026-02-30 08:30-10:30", "2026-02-29 08:30-10:30", "2026-13-1 8:00-9:00",
            "2026-12-28 23:00-24:00", "2026-12-28 2:01-02:01", "2026-12-28 23:00-1:00",
            "2026-12-28 08:60-10:30", "2026-12-28 8:0-9:60", "2026-12-28 8:00-9:000",
            "2026-12-28 8:00-9:00:00", "2026-12-28(08:00-10:00", "2026-12-28 8:00", "9".repeat(50000))
            .forEach { assertNull(ZfExamTimeParser.parse(it)) }
    }
}
