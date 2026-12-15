package com.ujsbox.feature.academic

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import kotlin.time.Instant

data class CalendarExportOptions(val includeExams: Boolean = true, val reminderMinutes: Int? = 15)

data class CalendarExportEvent(
    val uid: String, val title: String, val location: String, val notes: String, val dateIso: String,
    val startEpochSeconds: Long, val endEpochSeconds: Long, val startText: String, val endText: String,
    val isExam: Boolean, val reminderMinutes: Int?,
)

data class CalendarExportResult(
    val calendarName: String = "UJS Box 课表", val termLabel: String, val filename: String,
    val events: List<CalendarExportEvent>, val icsContent: String,
)

object IcsCalendarExporter {
    // AcademicTerm has a public constructor. Never interpolate an unchecked semester into a path or a UID.
    private fun safeTermKey(term: AcademicTerm): String = when (term.semesterCode) {
        "3", "12" -> UjsAcademicCalendar.termKeyFor(term)
        else -> "unknown"
    }

    fun exportFilename(term: AcademicTerm): String = "ujsbox-timetable-${safeTermKey(term)}.ics"

    fun exportTerm(
        term: AcademicTerm, termLabel: String, courses: List<CourseBlockSummary>, termConfig: TermCalendarConfig,
        overlay: TimetableOverlayStoreData = TimetableOverlayStoreData(), exams: List<ExamItem> = emptyList(),
        options: CalendarExportOptions = CalendarExportOptions(), generatedAtEpochSeconds: Long = Clock.System.now().epochSeconds,
    ): CalendarExportResult {
        val projection = TimetableMerger.Projection(courses, termConfig, overlay, exams, TimetableDisplayPrefs(
            showExamOverlay = options.includeExams, hideCancelledCourses = true, showNonCurrentWeekCourses = false,
        ))
        val calendar = projection.calendar.copy(totalWeeks = projection.lastTeachingWeek())
        val anchor = LocalDate.parse(calendar.firstMondayIso)
        val dates = buildSet {
            repeat(calendar.totalWeeks * 7) { add(anchor.plus(it, DateTimeUnit.DAY)) }
            calendar.holidaySwaps.mapNotNullTo(this) { strictDate(it.dateIso) }
            projection.specificDates.mapNotNullTo(this, ::strictDate)
            projection.examDates.mapNotNullTo(this, ::strictDate)
        }
        val reminder = options.reminderMinutes?.takeIf { it > 0 }?.coerceAtMost(180)
        val termKey = safeTermKey(term)
        val occurrences = mutableMapOf<String, Int>()
        val freeTimes = projection.freeTimeSlots
        val events = dates.sorted().flatMap { date ->
            val header = UjsAcademicCalendar.dayHeader(calendar, date)
            projection.scheduled(header).map { item ->
                val clock = requireNotNull(item.clockSlot)
                val isExam = item.kind == CourseSlotKind.EXAM
                val title = if (isExam) "[考试] ${item.displayTitle}" else item.displayTitle
                val location = item.course.room.trim()
                val freeTime = item.customCourseId != null && (item.customCourseId to clock) in freeTimes
                val notes = listOfNotNull(
                    if (freeTime) "自由时间" else periodRange(item.course.firstPeriod, item.course.periodCount),
                    item.staggerBadge?.let { "错峰 $it" }, item.note?.takeIf { it.isNotBlank() },
                ).joinToString(" · ")
                val hex = stableHex("$title\u0000$location\u0000${clock.endText}")
                val key = "ujsbox-$termKey-$date-${clock.startMinuteOfDay}-$hex"
                val sequence = (occurrences[key] ?: 0) + 1
                occurrences[key] = sequence
                val uid = (if (sequence == 1) key else "$key-$sequence") + "@ujsbox.app"
                CalendarExportEvent(uid, title, location, notes, header.dateIso,
                    UjsClassSchedule.epochSeconds(date, clock.startMinuteOfDay),
                    UjsClassSchedule.epochSeconds(date, clock.endMinuteOfDay),
                    clock.startText, clock.endText, isExam, reminder)
            }
        }
        val name = "UJS Box 课表"
        return CalendarExportResult(name, termLabel, exportFilename(term), events, serialize(name, events, generatedAtEpochSeconds))
    }

    // FNV-1a over UTF-16 units, independent of platform hash implementations. No raw course or exam IDs.
    private fun stableHex(value: String): String = value.fold(14695981039346656037uL) { hash, c ->
        (hash xor c.code.toULong()) * 1099511628211uL
    }.toString(16)

    private fun serialize(name: String, events: List<CalendarExportEvent>, generatedAt: Long) = buildString {
        val utc = Instant.fromEpochSeconds(generatedAt).toLocalDateTime(TimeZone.UTC)
        fun Int.twoDigits() = toString().padStart(2, '0')
        val stamp = utc.date.toString().replace("-", "") + "T" +
            utc.hour.twoDigits() + utc.minute.twoDigits() + utc.second.twoDigits() + "Z"
        line("BEGIN:VCALENDAR")
        line("VERSION:2.0")
        line("PRODID:-//UJSBox//Academic Timetable//ZH")
        line("CALSCALE:GREGORIAN")
        line("METHOD:PUBLISH")
        line("X-WR-CALNAME:$name")
        line("X-WR-TIMEZONE:Asia/Shanghai")
        line("BEGIN:VTIMEZONE")
        line("TZID:Asia/Shanghai")
        line("BEGIN:STANDARD")
        line("DTSTART:19700101T000000")
        line("TZOFFSETFROM:+0800")
        line("TZOFFSETTO:+0800")
        line("TZNAME:CST")
        line("END:STANDARD")
        line("END:VTIMEZONE")
        for (event in events) {
            val day = event.dateIso.replace("-", "") + "T"
            val summary = escape(event.title)
            line("BEGIN:VEVENT")
            line("UID:${event.uid}")
            line("DTSTAMP:$stamp")
            line("DTSTART;TZID=Asia/Shanghai:$day${event.startText.replace(":", "")}00")
            line("DTEND;TZID=Asia/Shanghai:$day${event.endText.replace(":", "")}00")
            line("SUMMARY:$summary")
            if (event.location.isNotBlank()) line("LOCATION:${escape(event.location)}")
            if (event.notes.isNotBlank()) line("DESCRIPTION:${escape(event.notes)}")
            event.reminderMinutes?.let {
                line("BEGIN:VALARM")
                line("ACTION:DISPLAY")
                line("TRIGGER:-PT${it}M")
                line("DESCRIPTION:$summary")
                line("END:VALARM")
            }
            line("END:VEVENT")
        }
        line("END:VCALENDAR")
    }

    private fun escape(text: String) = buildString {
        for (c in text.replace("\r\n", "\n")) when (c) {
            '\r', '\n' -> append("\\n")
            '\\', ';', ',' -> append('\\').append(c)
            else -> if (c.code >= 32 && c.code != 127) append(c)
        }
    }

    // A continuation starts with one space, leaving 74 bytes. Back up to a UTF-8 leading byte.
    private fun StringBuilder.line(text: String) {
        val bytes = text.encodeToByteArray()
        var start = 0
        while (start < bytes.size) {
            if (start > 0) append(' ')
            var end = minOf(bytes.size, start + if (start == 0) 75 else 74)
            while (end < bytes.size && (bytes[end].toInt() and 0xc0) == 0x80) end--
            append(bytes.decodeToString(start, end)).append("\r\n")
            start = end
        }
    }
}

internal fun periodRange(first: Int, count: Int) = if (count == 1) "第 $first 节" else "第 $first-${first + count - 1} 节"
