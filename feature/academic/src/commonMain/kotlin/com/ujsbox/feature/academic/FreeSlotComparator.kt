package com.ujsbox.feature.academic

import kotlinx.datetime.LocalDate
import kotlinx.serialization.Required
import kotlinx.serialization.Serializable

const val MAX_SAVED_FRIENDS = 4

@Serializable
data class FriendTimetableStoreData(
    @Required val schemaVersion: Int = 1, val friends: List<SharedTimetable> = emptyList(),
) {
    internal fun sanitized(): FriendTimetableStoreData {
        require(schemaVersion == 1 && friends.size <= MAX_SAVED_FRIENDS)
        require(friends.map { it.id }.distinct().size == friends.size)
        return copy(friends = friends.map {
            require(it.id.matches(Regex("friend:[0-9a-f]{1,16}")))
            it.sanitized()
        })
    }
}

data class FreeSlotParticipant(val id: String, val nickname: String, val isSelf: Boolean)

data class BusySlotDetail(
    val participantId: String, val nickname: String, val isSelf: Boolean, val title: String?, val room: String?,
)

data class PeriodFreeSlotCell(
    val weekday: Int, val period: Int, val totalParticipants: Int, val busyCount: Int, val isAllFree: Boolean,
    val freeNames: List<String>, val busyDetails: List<BusySlotDetail>,
)

data class CommonFreeBlock(
    val weekday: Int, val dayLabel: String, val firstPeriod: Int, val periodCount: Int, val periodLabel: String,
)

data class DayFreeSlotSummary(
    val weekday: Int, val dayLabel: String, val dateLabel: String, val cells: List<PeriodFreeSlotCell>, val allFreePeriodCount: Int,
)

data class WeekFreeSlotMatrix(
    val week: Int, val participants: List<FreeSlotParticipant>, val days: List<DayFreeSlotSummary>,
    val totalAllFreeSlots: Int, val commonFreeBlocks: List<CommonFreeBlock>,
)

object FreeSlotComparator {
    fun compareWeek(
        selfNickname: String = "我", courses: List<CourseBlockSummary>, termConfig: TermCalendarConfig,
        overlay: TimetableOverlayStoreData = TimetableOverlayStoreData(), exams: List<ExamItem> = emptyList(),
        displayPrefs: TimetableDisplayPrefs = TimetableDisplayPrefs(), friends: List<SharedTimetable>, week: Int,
        selectedFriendIds: List<String> = emptyList(),
    ): WeekFreeSlotMatrix {
        val selected = week.coerceIn(1, 30)
        val active = friends.asSequence().filter { selectedFriendIds.isEmpty() || it.id in selectedFriendIds }
            .take(MAX_SAVED_FRIENDS).toList()
        val participants = listOf(FreeSlotParticipant("self", selfNickname.ifBlank { "我" }, true)) +
            active.map { FreeSlotParticipant(it.id, it.nickname, false) }
        val projection = TimetableMerger.Projection(courses, termConfig, overlay, exams, displayPrefs)
        val anchor = LocalDate.parse(projection.calendar.firstMondayIso)
        val blocks = mutableListOf<CommonFreeBlock>()
        val days = UjsAcademicCalendar.weekDaysFor(projection.calendar, selected, anchor).map { day ->
            // One entry per person and period, even for overlapping classes, duplicate names or unsaved IDs.
            val busy = List(11) { arrayOfNulls<BusySlotDetail>(participants.size) }
            fun mark(index: Int, first: Int, count: Int, title: String?, room: String?) {
                if (first !in 1..11 || count !in 1..(12 - first)) return
                val person = participants[index]
                val detail = BusySlotDetail(person.id, person.nickname, person.isSelf, title, room)
                for (period in first until first + count) {
                    if (busy[period - 1][index] == null) busy[period - 1][index] = detail
                }
            }
            for (item in projection.scheduled(day)) {
                mark(0, item.course.firstPeriod, item.course.periodCount, item.displayTitle, item.course.room)
            }
            val sourceWeek = day.effectiveSourceWeek
            if (!day.isDayOff && sourceWeek != null) active.forEachIndexed { index, friend ->
                val full = friend.privacyMode == SharePrivacyMode.FULL
                for (slot in friend.slots) {
                    if (slot.weekday != day.effectiveSourceWeekday || sourceWeek !in slot.weeks) continue
                    mark(index + 1, slot.firstPeriod, slot.periodCount, if (full) slot.title else null, if (full) slot.room else null)
                }
            }
            val cells = busy.mapIndexed { index, row ->
                val details = row.filterNotNull()
                val free = participants.mapIndexedNotNull { i, person -> if (row[i] == null) person.nickname else null }
                PeriodFreeSlotCell(day.weekday, index + 1, participants.size, details.size, details.isEmpty(), free, details)
            }
            val label = "周${"一二三四五六日"[day.weekday - 1]}"
            var index = 0
            while (index < cells.size) {
                val start = index
                while (index < cells.size && cells[index].isAllFree) index++
                if (index > start) blocks += CommonFreeBlock(day.weekday, label, start + 1, index - start,
                    periodRange(start + 1, index - start))
                index++
            }
            DayFreeSlotSummary(day.weekday, label, "${day.month}/${day.dayOfMonth}", cells, cells.count { it.isAllFree })
        }
        return WeekFreeSlotMatrix(selected, participants, days, days.sumOf { it.allFreePeriodCount }, blocks.toList())
    }
}
