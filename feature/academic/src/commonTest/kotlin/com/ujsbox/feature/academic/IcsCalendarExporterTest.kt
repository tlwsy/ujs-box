package com.ujsbox.feature.academic

import kotlin.test.*
import kotlin.time.Instant

class IcsCalendarExporterTest {
    private val term = AcademicTerm.forSemester(2026, "3")
    private val config = UjsAcademicCalendar.defaultConfigFor(term).copy(totalWeeks = 1)
    private val course = CourseBlockSummary("student-id", "物理", "主楼", 1, 1, 2, "隐私教师", "成绩", credit = 4.25)
    private fun export(
        courses: List<CourseBlockSummary>, calendar: TermCalendarConfig = config,
        overlay: TimetableOverlayStoreData = TimetableOverlayStoreData(), exams: List<ExamItem> = emptyList(),
        options: CalendarExportOptions = CalendarExportOptions(),
    ) = IcsCalendarExporter.exportTerm(term, term.displayLabel, courses, calendar, overlay, exams, options, 0L)

    @Test fun bothSeasonBoundariesUseTheSameBellsAsTheGrid() {
        fun starts(monday: String, day: Int): List<String> {
            val courses = (day..day + 1).flatMap { d -> listOf(5, 9).map { course.copy(weekday = d, firstPeriod = it) } }
            return export(courses, config.copy(firstMondayIso = monday)).events.map { it.startText }
        }
        val winter = listOf("13:30", "18:30")
        val summer = listOf("14:00", "19:00")
        assertEquals(winter + summer, starts("2026-03-30", 2)) // Mar 31 / Apr 1
        assertEquals(summer + winter, starts("2026-09-28", 3)) // Sep 30 / Oct 1
    }

    @Test fun staggeredBellsEpochSecondsAndShanghaiTextAgree() {
        val events = export(listOf(course.copy(firstPeriod = 3, room = "三山楼"),
            course.copy(firstPeriod = 3, room = "三江楼"), course.copy(firstPeriod = 7, room = "北固"))).events
        assertEquals(listOf("10:10", "10:20", "15:50"), events.map { it.startText })
        assertEquals(listOf("+10分", "+20分", "-10分"), events.map { it.notes.substringAfter("错峰 ") })
        assertEquals(Instant.parse("2026-08-31T02:20:00Z").epochSeconds, events[1].startEpochSeconds)
        assertEquals(Instant.parse("2026-08-31T04:00:00Z").epochSeconds, events[1].endEpochSeconds)
    }

    @Test fun sourceWeekAndOffTermDestinationDatesIncludeOnlyConcreteOccurrences() {
        val overlay = TimetableOverlayStoreData(
            customCourses = listOf(
                CustomCourseEntry("r", "自习", weekday = 2, firstPeriod = 3, weeks = listOf(2)),
                CustomCourseEntry("o", "讲座", weekday = 1, firstPeriod = 2, specificDateIso = "2026-08-01",
                    customStartMinute = 611, customEndMinute = 665),
            ),
            courseOverrides = listOf(CourseOverrideRule(TimetableOverlayKeys.courseKey(course), 1, customRoom = "新教室"),
                CourseOverrideRule(TimetableOverlayKeys.courseKey(course), 2, isCancelled = true),
                CourseOverrideRule(TimetableOverlayKeys.courseKey(course), 3, rescheduledWeekday = 3, rescheduledFirstPeriod = 5)),
            customHolidaySwaps = listOf(HolidaySwapRule("2026-08-31", HolidaySwapKind.DAY_OFF),
                HolidaySwapRule("2026-10-10", HolidaySwapKind.FOLLOW_WEEKDAY, 1, 1)),
        )
        val exam = ExamItem("private-id", "数学", "特殊附注 2026-11-03(13:20-15:00)", "主楼", "08", "private-label")
        val exams = listOf(exam, exam.copy(examTimeText = "待定"))
        val result = export(listOf(course), overlay = overlay, exams = exams)
        assertEquals(listOf("2026-08-01", "2026-09-08", "2026-09-16", "2026-10-10", "2026-11-03"), result.events.map { it.dateIso })
        assertEquals(listOf("讲座", "自习", "物理", "物理", "[考试] 数学"), result.events.map { it.title })
        assertEquals(listOf("10:11", "10:00", "14:00", "08:00", "13:20"), result.events.map { it.startText })
        assertEquals("自由时间", result.events.first().notes)
        assertEquals("新教室", result.events[3].location)
        assertTrue(result.events.last().isExam)
        assertContains(result.events.last().notes, "座位 08")
        assertFalse("特殊附注" in result.icsContent || "private-" in result.icsContent)
        assertEquals(result.events.dropLast(1), export(listOf(course), config, overlay, exams, CalendarExportOptions(false)).events)
    }

    @Test fun alarmPolicyStableUniqueUidsAndExplicitWeekThirty() {
        val late = course.copy(weeks = listOf(30))
        val courses = listOf(late, late.copy(courseId = "other"))
        val result = export(courses, options = CalendarExportOptions(reminderMinutes = 250))
        assertEquals(2, result.events.map { it.uid }.distinct().size)
        assertTrue(result.events.all { it.reminderMinutes == 180 && it.uid.matches(Regex("[a-z0-9-]+@ujsbox.app")) })
        assertContains(result.icsContent, "BEGIN:VALARM\r\nACTION:DISPLAY\r\nTRIGGER:-PT180M\r\nDESCRIPTION:物理\r\nEND:VALARM")
        for (minutes in listOf(null, 0, -1)) {
            val silent = export(courses, options = CalendarExportOptions(reminderMinutes = minutes))
            assertFalse("VALARM" in silent.icsContent)
            assertTrue(silent.events.all { it.reminderMinutes == null })
            assertEquals(result.events.map { it.uid }, silent.events.map { it.uid })
        }
    }

    @Test fun utf8FoldingEscapingCrLfAndPrivacyArePreservedAfterUnfolding() {
        val title = "课\\程,;\r\n" + "长标题🌊".repeat(40)
        val note = "备注🌳".repeat(50)
        val overlay = TimetableOverlayStoreData(courseOverrides = listOf(
            CourseOverrideRule(TimetableOverlayKeys.courseKey(course), note = note)))
        val result = export(listOf(course.copy(title = title, room = " A\u0001B\u007fC ")), overlay = overlay)
        assertEquals("ujsbox-timetable-2026-3.ics", result.filename)
        val raw = result.icsContent
        assertTrue(raw.endsWith("END:VCALENDAR\r\n"))
        assertContains(raw, "\r\n ")
        for (line in raw.split("\r\n")) {
            assertTrue(line.encodeToByteArray(throwOnInvalidSequence = true).size <= 75)
            assertFalse('\n' in line || '\r' in line || '\uFFFD' in line)
        }
        val text = raw.replace("\r\n ", "")
        assertContains(text, "BEGIN:VTIMEZONE\r\nTZID:Asia/Shanghai\r\nBEGIN:STANDARD")
        assertContains(text, "DTSTAMP:19700101T000000Z")
        assertContains(text, "DTSTART;TZID=Asia/Shanghai:20260831T080000")
        assertContains(text, "DTEND;TZID=Asia/Shanghai:20260831T094000")
        assertContains(text, "SUMMARY:课\\\\程\\,\\;\\n" + "长标题🌊".repeat(40))
        assertContains(text, "LOCATION:ABC\r\nDESCRIPTION:第 1-2 节 · $note")
        for (secret in listOf("student-id", "隐私教师", "成绩", "4.25", "cacheScope", "Cookie", "RRULE")) assertFalse(secret in text)
    }
}
