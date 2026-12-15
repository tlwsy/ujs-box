package com.ujsbox.feature.academic

import kotlinx.datetime.LocalDate

object TimetableMerger {
    fun effectiveCalendarConfig(base: TermCalendarConfig, overlay: TimetableOverlayStoreData): TermCalendarConfig {
        val custom = if (overlay.withinLimits()) overlay.customHolidaySwaps else emptyList()
        val swaps = base.holidaySwaps + custom.mapNotNull { it.normalized() }
        return base.copy(holidaySwaps = swaps.associateBy { it.dateIso }.values.sortedBy { it.dateIso })
    }

    // Compile indexes and parse each exam once per projection, not once per day in the reminder horizon.
    internal class Projection(
        private val courses: List<CourseBlockSummary>, base: TermCalendarConfig, overlay: TimetableOverlayStoreData,
        exams: List<ExamItem>, private val prefs: TimetableDisplayPrefs,
    ) {
        val calendar = effectiveCalendarConfig(base, overlay)
        private val rules = if (!overlay.withinLimits()) emptyMap() else overlay.courseOverrides.associateBy { it.targetCourseKey.trim() to it.applyWeek }
            .mapValues { it.value.normalized() }
        private val custom = if (!overlay.withinLimits()) emptyList() else overlay.customCourses.mapNotNull { it.normalized() }
        private val examDays = if (!prefs.showExamOverlay) emptyMap() else exams.mapNotNull { exam ->
            ZfExamTimeParser.parse(exam.examTimeText)?.let { exam to it }
        }.groupBy { it.second.dateIso }

        // Unlike a rolling reminder horizon, a whole-term export must cover explicit later teaching weeks.
        fun lastTeachingWeek(): Int = maxOf(
            calendar.totalWeeks,
            courses.maxOfOrNull { it.weeks.maxOrNull() ?: 0 } ?: 0,
            custom.maxOfOrNull { it.weeks.maxOrNull() ?: 0 } ?: 0,
            rules.keys.maxOfOrNull { it.second ?: 0 } ?: 0,
            calendar.holidaySwaps.maxOfOrNull { it.targetWeek ?: 0 } ?: 0,
        ).coerceIn(1, 30)

        val specificDates get() = custom.mapNotNull { it.specificDateIso }
        val examDates get() = examDays.keys
        val freeTimeSlots get() = custom.mapNotNull { entry -> entry.exactClock()?.let { entry.id to it } }.toSet()

        fun header(date: LocalDate) = UjsAcademicCalendar.dayHeader(calendar, date)

        fun scheduled(header: WeekDayHeader): List<RenderedCourseItem> = items(header).sortedWith(
            compareBy({ it.clockSlot?.startMinuteOfDay }, { it.course.firstPeriod }, { it.course.courseId },
                { it.course.room }, { it.course.title }, { it.course.periodCount })
        )

        // Only the grid supplies a minute: all other consumers receive exclusively actionable items.
        fun items(header: WeekDayHeader, gridMinute: Int? = null): List<RenderedCourseItem> = buildList {
            val week = header.effectiveSourceWeek
            val ghosts = gridMinute != null && prefs.showNonCurrentWeekCourses
            fun passed(clock: CourseClockSlot) = gridMinute != null && header.isToday && clock.endMinuteOfDay < gridMinute
            if (week != null) for (raw in courses) {
                val active = raw.isActiveIn(week)
                if (!active && !ghosts) continue
                val key = TimetableOverlayKeys.courseKey(raw)
                val whole = rules[key to null]
                val single = if (active) rules[key to week] else null
                val day = single?.rescheduledWeekday ?: whole?.rescheduledWeekday ?: raw.weekday
                if (day != header.effectiveSourceWeekday) continue
                val cancelled = single?.isCancelled == true || whole?.isCancelled == true
                val kind = when {
                    !active -> CourseSlotKind.GHOST
                    !cancelled -> CourseSlotKind.ACTIVE
                    gridMinute == null || prefs.hideCancelledCourses -> continue
                    else -> CourseSlotKind.CANCELLED
                }
                val first = single?.rescheduledFirstPeriod ?: whole?.rescheduledFirstPeriod ?: raw.firstPeriod
                if (first !in 1..11) continue
                val count = single?.rescheduledPeriodCount ?: whole?.rescheduledPeriodCount ?: raw.periodCount
                val moved = day != raw.weekday || first != raw.firstPeriod || count != raw.periodCount
                val alias = single?.aliasTitle ?: whole?.aliasTitle
                val course = raw.copy(
                    weekday = day, firstPeriod = first, periodCount = if (moved) minOf(count, 12 - first) else count,
                    title = alias ?: raw.title, room = single?.customRoom ?: whole?.customRoom ?: raw.room,
                )
                val clock = UjsClassSchedule.slotForCourse(first, course.periodCount, course.room, header.month) ?: continue
                add(RenderedCourseItem(
                    course, alias ?: CourseTitleFormatter.compactTitle(raw.title), clock,
                    UjsClassSchedule.staggerBadge(first, course.room),
                    single?.customToneIndex ?: whole?.customToneIndex ?: CourseTitleFormatter.stableToneIndex(raw.title),
                    kind, passed(clock), targetCourseKey = key, note = single?.note ?: whole?.note,
                    hasOverride = whole != null || single != null, hasSingleWeekOverride = single != null,
                    isRescheduled = moved, originalTitle = raw.title, originalRoom = raw.room, effectiveSourceWeek = week,
                ))
            }
            for (entry in custom) {
                val once = entry.specificDateIso != null
                if (once) {
                    if (entry.specificDateIso != header.dateIso) continue
                } else if (week == null || entry.weekday != header.effectiveSourceWeekday) continue
                val course = CourseBlockSummary(entry.id, entry.title, entry.room, entry.weekday, entry.firstPeriod,
                    entry.periodCount, entry.teacher, weeks = entry.weeks)
                val active = once || week != null && course.isActiveIn(week)
                if (!active && !ghosts) continue
                val exact = entry.exactClock()
                val slot = exact ?: UjsClassSchedule.slotForCourse(entry.firstPeriod, entry.periodCount, entry.room, header.month)
                    ?: continue
                add(RenderedCourseItem(
                    course, CourseTitleFormatter.compactTitle(course.title), slot,
                    if (exact != null) null else UjsClassSchedule.staggerBadge(entry.firstPeriod, entry.room),
                    entry.toneIndex ?: CourseTitleFormatter.stableToneIndex(course.title),
                    if (active) CourseSlotKind.ACTIVE else CourseSlotKind.GHOST, passed(slot),
                    RenderedItemOrigin.CUSTOM, customCourseId = entry.id, note = entry.note, effectiveSourceWeek = week,
                ))
            }
            for ((exam, parsed) in examDays[header.dateIso].orEmpty()) {
                // ZF may synthesize an ID from the entire unparsed time field. Keep annotations off system surfaces.
                val id = if (exam.examId == "${exam.courseName}@${exam.examTimeText}") {
                    "${exam.courseName}@${parsed.dateIso}T${parsed.startText}"
                } else exam.examId
                val course = CourseBlockSummary(id, exam.courseName, exam.location, header.weekday,
                    parsed.mappedFirstPeriod, parsed.mappedPeriodCount)
                val slot = CourseClockSlot(parsed.startText, parsed.endText, parsed.startMinuteOfDay, parsed.endMinuteOfDay)
                add(RenderedCourseItem(
                    course, CourseTitleFormatter.compactTitle(course.title), slot, null,
                    CourseTitleFormatter.stableToneIndex(course.title), CourseSlotKind.EXAM, passed(slot),
                    RenderedItemOrigin.EXAM, examItem = exam,
                    note = exam.seatNumber.trim().takeIf { it.isNotEmpty() }?.let { "座位 $it" }, effectiveSourceWeek = week,
                ))
            }
        }
    }

    fun findScheduleConflicts(
        courses: List<CourseBlockSummary>, overlay: TimetableOverlayStoreData, termConfig: TermCalendarConfig,
        weekday: Int, firstPeriod: Int, periodCount: Int, weeks: List<Int> = emptyList(),
        specificDateIso: String? = null, excludeCustomCourseId: String? = null, excludeTargetCourseKey: String? = null,
        targetWeekForOverride: Int? = null,
    ): List<String> {
        if (firstPeriod !in 1..11 || periodCount !in 1..(12 - firstPeriod)) return emptyList()
        val projection = Projection(courses, termConfig, overlay, emptyList(), TimetableDisplayPrefs())
        val config = projection.calendar
        val headers = if (specificDateIso != null) {
            listOf(projection.header(strictDate(specificDateIso) ?: return emptyList()))
        } else {
            if (weekday !in 1..7) return emptyList()
            val targets = when {
                targetWeekForOverride != null -> listOf(targetWeekForOverride)
                weeks.isEmpty() -> (1..30).toList()
                else -> weeks.distinct()
            }.filter { it in 1..30 }
            val anchor = LocalDate.parse(config.firstMondayIso)
            val regular = targets.map { UjsAcademicCalendar.weekDaysFor(config, it, anchor)[weekday - 1] }
            val swaps = config.holidaySwaps.mapNotNull { strictDate(it.dateIso)?.let(projection::header) }
            (regular + swaps).filter { it.effectiveSourceWeekday == weekday && it.effectiveSourceWeek in targets }
                .distinctBy { it.dateIso }
        }
        return headers.flatMap { projection.items(it) }.filter { item ->
            (excludeCustomCourseId == null || excludeCustomCourseId != item.customCourseId) &&
                (excludeTargetCourseKey == null || excludeTargetCourseKey != item.targetCourseKey) &&
                item.course.firstPeriod < firstPeriod + periodCount &&
                firstPeriod < item.course.firstPeriod + item.course.periodCount
        }.map { it.displayTitle }.distinct()
    }
}
