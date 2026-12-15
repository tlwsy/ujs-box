package com.ujsbox.feature.academic

import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.parseOrNull
import kotlinx.serialization.Serializable

object TimetableOverlayKeys {
    fun courseKey(courseId: String, weekday: Int, firstPeriod: Int): String = "${courseId.trim()}|$weekday|$firstPeriod"
    fun courseKey(course: CourseBlockSummary): String = courseKey(course.courseId, course.weekday, course.firstPeriod)
}

@Serializable
data class CustomCourseEntry(
    val id: String = "", val title: String, val room: String = "", val weekday: Int, val firstPeriod: Int,
    val periodCount: Int = 2, val weeks: List<Int> = emptyList(), val specificDateIso: String? = null,
    val customStartMinute: Int? = null, val customEndMinute: Int? = null,
    val note: String? = null, val toneIndex: Int? = null, val teacher: String = "",
)

@Serializable
data class CourseOverrideRule(
    val targetCourseKey: String, val applyWeek: Int? = null, val aliasTitle: String? = null,
    val customRoom: String? = null, val customToneIndex: Int? = null, val note: String? = null,
    val isCancelled: Boolean = false, val rescheduledWeekday: Int? = null,
    val rescheduledFirstPeriod: Int? = null, val rescheduledPeriodCount: Int? = null,
)

@Serializable
data class TimetableOverlayStoreData(
    val schemaVersion: Int = 1,
    val customCourses: List<CustomCourseEntry> = emptyList(),
    val courseOverrides: List<CourseOverrideRule> = emptyList(),
    val customHolidaySwaps: List<HolidaySwapRule> = emptyList(),
) {
    internal fun withinLimits() = schemaVersion == 1 && customCourses.size <= 200 &&
        courseOverrides.size <= 500 && customHolidaySwaps.size <= 100
}

internal fun strictDate(iso: String): LocalDate? = if (iso.length == 10) {
    LocalDate.parseOrNull(iso)?.takeIf { it.year > 0 && it.toString() == iso }
} else null

private fun String?.clean(limit: Int = 80): String? {
    val text = this?.trim()?.take(limit) ?: return null
    return text.dropLastWhile { it.isHighSurrogate() }.trimEnd().ifEmpty { null }
}

internal fun HolidaySwapRule.normalized(): HolidaySwapRule? {
    if (strictDate(dateIso) == null || targetWeek != null && targetWeek !in 1..30) return null
    if (kind == HolidaySwapKind.FOLLOW_WEEKDAY && targetWeekday !in 1..7) return null
    return copy(label = label.clean().orEmpty(), targetWeekday = targetWeekday?.takeIf { kind == HolidaySwapKind.FOLLOW_WEEKDAY },
        targetWeek = targetWeek?.takeIf { kind == HolidaySwapKind.FOLLOW_WEEKDAY })
}

internal fun CustomCourseEntry.exactClock(): CourseClockSlot? {
    val start = customStartMinute ?: return null
    val end = customEndMinute ?: return null
    return if (start in 0..1438 && end in (start + 1)..1439) UjsClassSchedule.clockSlot(start, end) else null
}

internal fun CustomCourseEntry.normalized(): CustomCourseEntry? {
    val day = if (specificDateIso == null) weekday else strictDate(specificDateIso)?.dayOfWeek?.isoDayNumber ?: return null
    if (day !in 1..7 || firstPeriod !in 1..11 || id.length > 128) return null
    val validWeeks = weeks.asSequence().filter { it in 1..30 }.distinct().sorted().toList()
    if (specificDateIso == null && weeks.isNotEmpty() && validWeeks.isEmpty()) return null
    val exact = exactClock()
    return copy(
        id = id.trim(), title = title.clean() ?: return null, room = room.clean().orEmpty(), weekday = day,
        periodCount = periodCount.coerceIn(1, 12 - firstPeriod), weeks = validWeeks,
        customStartMinute = exact?.startMinuteOfDay, customEndMinute = exact?.endMinuteOfDay,
        note = note.clean(300), toneIndex = toneIndex?.takeIf { it in 0..7 }, teacher = teacher.clean().orEmpty(),
    )
}

internal fun CourseOverrideRule.validKey() = targetCourseKey.isNotBlank() && targetCourseKey.length <= 512 &&
    (applyWeek == null || applyWeek in 1..30)

internal fun CourseOverrideRule.normalized(): CourseOverrideRule? {
    if (!validKey()) return null
    return copy(
        targetCourseKey = targetCourseKey.trim(), aliasTitle = aliasTitle.clean(), customRoom = customRoom.clean(),
        customToneIndex = customToneIndex?.takeIf { it in 0..7 }, note = note.clean(300),
        rescheduledWeekday = rescheduledWeekday?.takeIf { it in 1..7 },
        rescheduledFirstPeriod = rescheduledFirstPeriod?.takeIf { it in 1..11 },
        rescheduledPeriodCount = rescheduledPeriodCount?.takeIf { it in 1..11 },
    ).takeUnless { it == CourseOverrideRule(it.targetCourseKey, it.applyWeek) }
}

// Pin identity before filtering: an empty replacement deletes the old rule, not the reverse.
internal fun TimetableOverlayStoreData.normalized(): TimetableOverlayStoreData {
    require(withinLimits()) { "Unsupported timetable overlay version or size" }
    return copy(
        customCourses = customCourses.mapNotNull { it.normalized() }.filter { it.id.isNotEmpty() }
            .associateBy { it.id }.values.toList(),
        courseOverrides = courseOverrides.associateBy { it.targetCourseKey.trim() to it.applyWeek }
            .values.mapNotNull { it.normalized() },
        customHolidaySwaps = customHolidaySwaps.mapNotNull { it.normalized() }.associateBy { it.dateIso }.values.sortedBy { it.dateIso },
    )
}
