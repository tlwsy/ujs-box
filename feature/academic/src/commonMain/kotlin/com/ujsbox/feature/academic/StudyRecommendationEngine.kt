package com.ujsbox.feature.academic

import kotlinx.datetime.LocalDate
import kotlinx.datetime.number
import kotlin.time.Clock

/** Keep only the selected day's timing and locations. No grades, notes or exam seats. */
internal class StudyRecommendationEngine private constructor(
    private val date: LocalDate,
    private val lessons: List<Lesson>,
    private val unavailable: String? = null,
) {
    private data class Lesson(val slot: CourseClockSlot, val room: String, val exam: Boolean) {
        val building = UjsClassSchedule.buildingZone(room)
    }

    private data class Gap(
        val previous: Lesson?, val next: Lesson?, val start: Int, val end: Int, val periods: List<Int>,
    )

    companion object {
        fun fromProjection(date: LocalDate, projection: TimetableMerger.Projection): StudyRecommendationEngine {
            val lessons = projection.scheduled(projection.header(date)).map {
                Lesson(requireNotNull(it.clockSlot), it.course.room, it.kind == CourseSlotKind.EXAM)
            }
            return StudyRecommendationEngine(date, lessons)
        }

        fun missing(date: LocalDate, failed: Boolean = false) = StudyRecommendationEngine(
            date, emptyList(), if (failed) "本地课表读取失败，请刷新或重新同步课表" else "同步本学期课表后，可按上课地点就近推荐",
        )

        fun preview(date: LocalDate) = StudyRecommendationEngine(date, listOf(
            Lesson(requireNotNull(UjsClassSchedule.slotForCourse(1, 2, "三江楼", date.month.number)), "三江楼301", false),
            Lesson(requireNotNull(UjsClassSchedule.slotForCourse(5, 2, "三山楼", date.month.number)), "三山楼305", false),
        ))
    }

    private fun bell(period: Int, room: String = "") =
        requireNotNull(UjsClassSchedule.slotForCourse(period, 1, room, date.month.number))

    // Sweep by real clock time. A shorter overlapping exam cannot make a longer class end early.
    private fun findGap(minute: Int?, selected: List<Int>): Gap? {
        val cutoff = if (minute == null) bell(selected.max()).endMinuteOfDay else null
        var previous: Lesson? = null
        for (i in 0..lessons.size) {
            val next = lessons.getOrNull(i)
            val anchor = next ?: requireNotNull(previous)
            val start = maxOf(minute ?: bell(1).startMinuteOfDay, previous?.slot?.endMinuteOfDay ?: 0)
            val end = next?.slot?.startMinuteOfDay ?: bell(11).endMinuteOfDay
            // On other dates preserve the nearest anchor even when the selection overlaps a class.
            val eligible = if (cutoff == null) end > start else end >= cutoff || next == null
            if (eligible) {
                val periods = (1..11).filter { period ->
                    val slot = bell(period, anchor.room)
                    slot.startMinuteOfDay >= start && slot.endMinuteOfDay <= end
                }
                if (periods.isNotEmpty() || cutoff != null) return Gap(previous, next, start, end, periods)
            }
            if (next != null && next.slot.endMinuteOfDay > (previous?.slot?.endMinuteOfDay ?: -1)) previous = next
        }
        return null
    }

    fun recommend(
        filter: EmptyClassroomFilterState, rooms: List<EmptyClassroomItem>, availabilityProbed: Boolean,
        nowEpochSeconds: Long = Clock.System.now().epochSeconds,
    ): StudyRecommendation {
        val iso = date.toString()
        if (unavailable != null) return StudyRecommendation(StudyGapPhase.NO_TIMETABLE, iso, "暂无可用课表", unavailable)
        val minute = if (date == UjsAcademicCalendar.currentShanghaiDate(nowEpochSeconds))
            UjsClassSchedule.currentShanghaiMinuteOfDay(nowEpochSeconds) else null
        if (lessons.isEmpty() && (minute == null || minute < bell(11).endMinuteOfDay)) {
            return StudyRecommendation(StudyGapPhase.NO_CLASS_TODAY, iso, "当天无课", "课表中没有课程或考试，可自由选择自习时段")
        }
        val gap = if (lessons.isEmpty()) null else findGap(minute, filter.selectedPeriods)
        if (gap == null) return StudyRecommendation(
            StudyGapPhase.DAY_FINISHED, iso, "暂无完整空档", "当天没有剩余的完整自习节次，可查看其他日期",
        )
        val anchor = gap.next ?: requireNotNull(gap.previous)
        val building = anchor.building
        val (phase, title) = when {
            gap.previous == null -> StudyGapPhase.BEFORE_FIRST_CLASS to "首课前空档"
            gap.next == null -> StudyGapPhase.AFTER_CLASSES to "下课后自习"
            else -> StudyGapPhase.BETWEEN_CLASSES to "课间空档"
        }
        val activity = if (anchor.exam) "考试" else "上课"
        val location = building?.let { "在$it" }.orEmpty()
        val detail = if (gap.next != null) "${anchor.slot.startText}$location$activity"
            else "${anchor.slot.endText}${if (anchor.exam) "考试结束" else "下课"}" + (building?.let { "，优先推荐$it" } ?: "")
        val ranked = rank(filter, rooms, availabilityProbed, gap, anchor)
        val option = filter.buildings.firstOrNull {
            it.id.isNotBlank() && (it.name == building || anchor.matchesBuilding(it.name))
        }
        return StudyRecommendation(
            phase = phase, dateIso = iso, title = if (gap.periods.isEmpty()) "当天教学安排" else title, detail = detail,
            anchorBuilding = building, anchorRoom = anchor.room.takeIf { it.isNotBlank() }, anchorIsExam = anchor.exam,
            previousBuilding = gap.previous?.building, anchorBuildingOptionId = option?.id,
            gapMinutes = (gap.end - gap.start).takeIf { gap.periods.isNotEmpty() }, suggestedPeriods = gap.periods,
            recommendedRooms = ranked.take(3), sameBuildingCount = ranked.count { it.proximity == StudyProximityTier.SAME_BUILDING },
        )
    }

    private fun Lesson.matchesBuilding(name: String): Boolean {
        if (building == null) return false
        // 北固 is a campus label. It cannot by itself establish that two rooms are in the same building.
        if (building == "北固校区") return "北固" in name && "楼" in name && name in room
        return UjsClassSchedule.buildingZone(name) == building
    }

    private fun rank(
        filter: EmptyClassroomFilterState, rooms: List<EmptyClassroomItem>, probed: Boolean, gap: Gap, anchor: Lesson,
    ): List<StudyRecommendedRoom> {
        val building = anchor.building
        val last = filter.selectedPeriods.max()
        val covered = gap.periods.isNotEmpty() && gap.periods.all { it in filter.selectedPeriods || probed && it > last }
        val fitsClock = mutableMapOf<String?, Boolean>()
        val candidates = rooms.mapNotNull { room ->
            val location = "${room.campusName} ${room.buildingName} ${room.name}"
            val zone = UjsClassSchedule.buildingZone(location)
            if ((zone == "北固校区") != (building == "北固校区")) return@mapNotNull null
            val proximity = when {
                building == null -> StudyProximityTier.OTHER_BUILDING
                building == "北固校区" -> if (anchor.matchesBuilding(room.buildingName))
                    StudyProximityTier.SAME_BUILDING else StudyProximityTier.OTHER_BUILDING
                zone == building -> StudyProximityTier.SAME_BUILDING
                cluster(building) != null && cluster(building) == cluster(zone) -> StudyProximityTier.NEARBY_CLUSTER
                else -> StudyProximityTier.OTHER_BUILDING
            }
            val reason = when (proximity) {
                StudyProximityTier.SAME_BUILDING -> "与${if (gap.next == null) "上节" else "下节"}同楼"
                StudyProximityTier.NEARBY_CLUSTER -> "与${building}同片区"
                StudyProximityTier.OTHER_BUILDING -> when (building) {
                    null -> "课程楼宇未知，按连空时长推荐"
                    "北固校区" -> "同在北固校区，按连空时长推荐"
                    else -> "目标楼暂无空教室，按连空时长推荐"
                }
            }
            // Follow-up probes cover only the suffix after the maximum selected period, never holes.
            val fits = covered && room.freeUntilPeriod >= gap.periods.last() && fitsClock.getOrPut(zone) {
                bell(gap.periods.first(), zone.orEmpty()).startMinuteOfDay >= gap.start &&
                    bell(gap.periods.last(), zone.orEmpty()).endMinuteOfDay <= gap.end
            }
            StudyRecommendedRoom(room, proximity, reason, fits)
        }
        val nearby = candidates.filter { it.proximity != StudyProximityTier.OTHER_BUILDING }
        return nearby.ifEmpty { candidates }.sortedWith(compareBy<StudyRecommendedRoom> { it.proximity }
            .thenByDescending { it.room.buildingId in filter.favoriteBuildingIds }
            .thenByDescending { it.room.freeUntilPeriod }
            .thenByDescending { it.room.capacity }
            .thenBy { it.room.name }.thenBy { it.room.roomId })
    }

    private fun cluster(zone: String?) = when (zone) {
        "三山楼", "讲堂群", "实践楼" -> 1
        "三江楼", "材料楼", "机械楼" -> 2
        "京江楼", "主楼", "实验楼" -> 3
        else -> null
    }
}

internal fun StudyRecommendation.headlineHint(): String? {
    val top = recommendedRooms.firstOrNull() ?: return null
    val prefix = if (dateIso == UjsAcademicCalendar.currentShanghaiDate().toString()) "" else "${dateIso.takeLast(5)} · "
    val whenLabel = if (phase == StudyGapPhase.AFTER_CLASSES) "下课后" else "下节"
    return prefix + if (sameBuildingCount > 0) "$whenLabel$anchorBuilding · 同楼 $sameBuildingCount 间空教室"
        else "${if (top.fitsEntireGap) title else "所选时段"} · 推荐${top.room.name}"
}
