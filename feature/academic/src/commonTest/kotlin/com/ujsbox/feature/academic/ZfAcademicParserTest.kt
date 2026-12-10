package com.ujsbox.feature.academic

import com.ujsbox.core.common.DomainError
import com.ujsbox.schoolauth.CampusFailure
import kotlin.test.*

class ZfAcademicParserTest {
    @Test fun weekRanges() {
        val cases = mapOf("1-16周" to (1..16).toList(), "1-15周(单)" to (1..15 step 2).toList(),
            "2-16周（双）" to (2..16 step 2).toList(), "1-8周,10-16周" to ((1..8) + (10..16)),
            "第3周" to listOf(3), "第30周，3周、3周" to listOf(3, 30))
        for ((raw, weeks) in cases) assertEquals(weeks, ZfWeekSpecParser.parseWeeks(raw))
    }
    @Test fun malformedWeeks() {
        for (spec in listOf("", "0", "31", "15-1", "1-16周(abc)", "1-8周,?", "9999999"))
            assertEquals(emptyList(), ZfWeekSpecParser.parseWeeks(spec))
    }
    @Test fun periods() {
        for ((spec, periods) in mapOf("1-2" to (1 to 2), "3-4节" to (3 to 2), "6-8" to (6 to 3), "5" to (5 to 1)))
            assertEquals(periods, ZfPeriodRangeParser.parsePeriods(spec))
        for (spec in listOf("0", "1-99", "5-2", "", "一二")) parseFailure { ZfPeriodRangeParser.parsePeriods(spec) }
    }
    @Test fun timetable() {
        val row = ZfAcademicParser.parseTimetable("""{"kbList":[{"kcmc":"数学","cdmc":"A1","xm":"教师","xqjmc":"星期二","jcs":"3-4节","zcd":"1-3周(单)","kch_id":"M"}]}""").single()
        assertEquals(CourseBlockSummary("M", "数学", "A1", 2, 3, 2, "教师", "1-3周(单)", listOf(1, 3)), row)
    }
    @Test fun grades() {
        val grades = ZfAcademicParser.parseGrades("""{"items":[{"kch":"M","kcmc":"数学","xf":"3.5","cj":60,"jd":"2.0","xnmmc":"2026-2027","xqmmc":"第一学期"},{"kcmc":"写作","cj":"不及格"},{"kcmc":"阅读","cj":"良好"}]}""", "默认学期")
        assertEquals(GradeItem("M", "数学", "2026-2027 第一学期", 3.5, "60", 2.0, true), grades.first())
        assertFalse(grades[1].isPassed); assertTrue(grades[2].isPassed); assertNull(grades[2].gradePoint)
        assertEquals("默认学期", grades[2].termLabel)
    }
    @Test fun exams() {
        assertEquals(ExamItem("M", "数学", "周五", "A1", "05", "T"), ZfAcademicParser.parseExams(
            """{"items":[{"kch":"M","kcmc":"数学","kssj":"周五","cdmc":"A1","zwh":"05"}]}""", "T").single())
    }
    @Test fun malformedIsNotEmpty() {
        for (raw in listOf("bad", "{}", "[]", "{\"items\": {}}", "{\"items\":[null]}")) {
            parseFailure { ZfAcademicParser.parseTimetable(raw) }
            parseFailure { ZfAcademicParser.parseGrades(raw, "T") }
            parseFailure { ZfAcademicParser.parseExams(raw, "T") }
        }
        assertTrue(ZfAcademicParser.parseTimetable("""{"kbList":[]}""").isEmpty())
    }
    private fun parseFailure(block: () -> Unit) { assertIs<DomainError.ParseFailure>(assertFailsWith<CampusFailure> { block() }.error) }
}
