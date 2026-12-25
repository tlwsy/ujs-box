package com.ujsbox.feature.academic

import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.number
import kotlinx.serialization.Serializable

@Serializable
data class ClassroomFilterOption(val id: String, val name: String)

@Serializable
data class ClassroomPeriodPreset(val id: String, val label: String, val periods: List<Int>)

@Serializable
data class EmptyClassroomFilterState(
    val selectedDateIso: String,
    val dayOffsetOrCustom: Int?,
    val selectedWeek: Int?,
    val selectedWeekday: Int,
    val termLabel: String,
    val calendarSource: CalendarSource,
    val isHolidayDayOff: Boolean,
    val selectedPeriods: List<Int>,
    val activePresetId: String?,
    val presets: List<ClassroomPeriodPreset>,
    val campuses: List<ClassroomFilterOption> = emptyList(),
    val selectedCampusId: String = "",
    val buildings: List<ClassroomFilterOption> = emptyList(),
    val selectedBuildingId: String = "",
    val favoriteBuildingIds: Set<String> = emptySet(),
    val onlyFavoriteBuildings: Boolean = false,
    val searchQuery: String = "",
    val minCapacity: Int? = null,
)

@Serializable
data class EmptyClassroomItem(
    val roomId: String,
    val name: String,
    val campusName: String,
    val campusId: String,
    val buildingName: String,
    val buildingId: String,
    val floor: Int?,
    val capacity: Int?,
    val roomType: String?,
    val freeUntilPeriod: Int,
    val nextOccupiedPeriod: Int?,
    val freeUntilClockText: String?,
    val isRemainingDayFree: Boolean,
    val availabilitySummary: String,
)

data class EmptyClassroomHeadline(
    val availableCount: Int? = null,
    val periodSummary: String = "",
    val topBuildingHint: String? = null,
    val updatedAtEpochMillis: Long? = null,
    val fromCache: Boolean = false,
    val available: Boolean = false,
    val recommendationHint: String? = null,
)

enum class StudyGapPhase {
    BEFORE_FIRST_CLASS, BETWEEN_CLASSES, AFTER_CLASSES, NO_CLASS_TODAY, DAY_FINISHED, NO_TIMETABLE,
}

enum class StudyProximityTier { SAME_BUILDING, NEARBY_CLUSTER, OTHER_BUILDING }

data class StudyRecommendedRoom(
    val room: EmptyClassroomItem,
    val proximity: StudyProximityTier,
    val reasonLabel: String,
    val fitsEntireGap: Boolean,
)

data class StudyRecommendation(
    val phase: StudyGapPhase,
    val dateIso: String,
    val title: String,
    val detail: String,
    val anchorBuilding: String? = null,
    val anchorRoom: String? = null,
    val anchorIsExam: Boolean = false,
    val previousBuilding: String? = null,
    val anchorBuildingOptionId: String? = null,
    val gapMinutes: Int? = null,
    val suggestedPeriods: List<Int> = emptyList(),
    val recommendedRooms: List<StudyRecommendedRoom> = emptyList(),
    val sameBuildingCount: Int = 0,
)

internal val classroomBlocks = listOf(1..2, 3..4, 5..6, 7..8, 9..11)

// A custom end inside a block needs its unselected tail checked before any later full block.
internal fun remainingClassroomPeriods(last: Int) = classroomBlocks.mapNotNull { block ->
    if (block.last <= last) null else maxOf(block.first, last + 1)..block.last
}

internal fun classroomPresets(today: LocalDate, minute: Int): List<ClassroomPeriodPreset> {
    val current = classroomBlocks.firstOrNull {
        minute < requireNotNull(UjsClassSchedule.slotForCourse(it.last, 1, "", today.month.number)).endMinuteOfDay
    } ?: classroomBlocks.last()
    return buildList {
        add(ClassroomPeriodPreset("now", "现在", current.toList()))
        for (block in classroomBlocks) {
            add(ClassroomPeriodPreset("p${block.first}_${block.last}", "第 ${block.first}-${block.last} 节", block.toList()))
        }
        add(ClassroomPeriodPreset("morning", "上午", (1..4).toList()))
        add(ClassroomPeriodPreset("afternoon", "下午", (5..8).toList()))
    }
}

internal fun classroomFilter(today: LocalDate, minute: Int): EmptyClassroomFilterState {
    val presets = classroomPresets(today, minute)
    val term = AcademicTerm.current(today)
    return EmptyClassroomFilterState(
        today.toString(), 0, null, 1, term.displayLabel, CalendarSource.ESTIMATED_FALLBACK, false,
        presets.first().periods, "now", presets,
    ).forCalendar(today, today, term, UjsAcademicCalendar.defaultConfigFor(term))
}

internal fun EmptyClassroomFilterState.forCalendar(
    date: LocalDate, today: LocalDate, term: AcademicTerm, calendar: TermCalendarConfig,
): EmptyClassroomFilterState {
    val day = UjsAcademicCalendar.dayHeader(calendar, date, today)
    return copy(
        selectedDateIso = day.dateIso, dayOffsetOrCustom = today.daysUntil(date).takeIf { it in 0..2 },
        selectedWeek = day.effectiveSourceWeek, selectedWeekday = day.effectiveSourceWeekday ?: day.weekday,
        termLabel = term.displayLabel, calendarSource = calendar.source, isHolidayDayOff = day.isDayOff,
    )
}
