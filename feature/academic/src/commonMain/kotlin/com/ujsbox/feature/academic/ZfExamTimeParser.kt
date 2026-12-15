package com.ujsbox.feature.academic

import kotlinx.serialization.Serializable

@Serializable
data class ParsedExamSchedule(
    val dateIso: String, val startMinuteOfDay: Int, val endMinuteOfDay: Int,
    val startText: String, val endText: String, val mappedFirstPeriod: Int, val mappedPeriodCount: Int,
)

object ZfExamTimeParser {
    private val pattern = Regex(
        """(?:^|[^0-9])([0-9]{4})([-/.])([0-9]{1,2})\2([0-9]{1,2})(?:\s*(\()\s*|\s+)""" +
            """([0-9]{1,2}):([0-9]{2})\s*[-~～–—至]\s*([0-9]{1,2}):([0-9]{2})(?![0-9:])\s*(\)?)"""
    )

    fun parse(examTimeText: String): ParsedExamSchedule? {
        if (examTimeText.length !in 1..512) return null
        val text = examTimeText.replace('年', '-').replace('月', '-').replace('日', ' ')
            .replace('（', '(').replace('）', ')').replace('：', ':')
        val parts = pattern.find(text)?.groupValues ?: return null
        if (parts[5].isEmpty() != parts[10].isEmpty()) return null
        val month = parts[3].toInt()
        val iso = "${parts[1]}-${parts[3].padStart(2, '0')}-${parts[4].padStart(2, '0')}"
        if (strictDate(iso) == null) return null
        fun minute(index: Int): Int? {
            val hour = parts[index].toInt()
            val minute = parts[index + 1].toInt()
            return if (hour in 0..23 && minute in 0..59) hour * 60 + minute else null
        }
        val start = minute(6) ?: return null
        val end = minute(8) ?: return null
        if (start >= end) return null
        val clock = UjsClassSchedule.clockSlot(start, end)
        // Half-open intervals. If entirely in a break, choose the closest boundary (earlier on a tie).
        var first = 0
        var last = 0
        var closest = 1
        var distance = Int.MAX_VALUE
        for (period in 1..11) {
            val slot = UjsClassSchedule.slotForCourse(period, 1, "", month) ?: continue
            val gap = maxOf(start - slot.endMinuteOfDay, slot.startMinuteOfDay - end)
            if (gap < 0) {
                if (first == 0) first = period
                last = period
            } else if (gap < distance) {
                distance = gap
                closest = period
            }
        }
        return ParsedExamSchedule(iso, start, end, clock.startText, clock.endText,
            if (first == 0) closest else first, last - first + 1)
    }
}
