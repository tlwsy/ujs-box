package com.ujsbox.feature.academic

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.plus
import kotlinx.serialization.Serializable
import kotlin.time.Clock

@Serializable
data class CourseReminderSettings(
    val enabled: Boolean = false,
    val leadMinutes: Int = 20,
    val onlyFirstClassOfDay: Boolean = false,
    val eveningDigestEnabled: Boolean = false,
    val eveningDigestHour: Int = 21,
) {
    internal fun sanitized() = copy(
        leadMinutes = leadMinutes.coerceIn(5, 60), eveningDigestHour = eveningDigestHour.coerceIn(18, 23),
    )
}

@Serializable
data class CourseAlert(
    val key: String,
    val fireAtMillis: Long,
    val validUntilMillis: Long,
    val title: String,
    val body: String,
    val deepLink: String = "ujsbox://academic",
)

@Serializable
data class CourseReminderPlan(val ready: Boolean, val alerts: List<CourseAlert>)

object CourseReminderPlanCodec {
    fun encode(plan: CourseReminderPlan): String = timetableJson.encodeToString(plan)

    fun decode(rawJson: String): CourseReminderPlan? = decodeTimetableJson<CourseReminderPlan>(rawJson)
}

object CourseReminderPlanner {
    const val MAX_ALERTS: Int = 32

    fun buildPlan(
        courses: List<CourseBlockSummary>, termConfig: TermCalendarConfig, settings: CourseReminderSettings,
        nowEpochSeconds: Long = Clock.System.now().epochSeconds, horizonDays: Int = 7, maxAlerts: Int = MAX_ALERTS,
        overlay: TimetableOverlayStoreData = TimetableOverlayStoreData(), exams: List<ExamItem> = emptyList(),
        displayPrefs: TimetableDisplayPrefs = TimetableDisplayPrefs(),
    ): CourseReminderPlan {
        val limit = maxAlerts.coerceIn(0, MAX_ALERTS)
        if (limit == 0 || (!settings.enabled && !settings.eveningDigestEnabled)) {
            return CourseReminderPlan(ready = true, alerts = emptyList())
        }
        val safe = settings.sanitized()
        val today = UjsAcademicCalendar.currentShanghaiDate(nowEpochSeconds)
        val projection = TimetableMerger.Projection(courses, termConfig, overlay, exams, displayPrefs)
        val alerts = mutableListOf<CourseAlert>()
        // Visit each teaching date once. Its digest belongs to the previous evening, never yesterday.
        for (offset in 0..horizonDays.coerceIn(1, 14)) {
            val date = today.plus(offset, DateTimeUnit.DAY)
            val day = projection.timetableDay(date)
            val first = day.items.firstOrNull() ?: continue
            if (safe.eveningDigestEnabled && offset > 0) {
                val evening = today.plus(offset - 1, DateTimeUnit.DAY)
                val fire = UjsClassSchedule.epochSeconds(evening, safe.eveningDigestHour * 60)
                if (fire > nowEpochSeconds) alerts += digest(day, first, fire * 1000L)
            }
            if (!safe.enabled) continue
            val keys = mutableSetOf<String>()
            for (item in day.items) {
                if (safe.onlyFirstClassOfDay && item.startEpochSeconds != first.startEpochSeconds) break
                // Assign before filtering expired alerts: a later duplicate must retain its key as time advances.
                val prefix = if (item.isExam) "exam" else "course"
                val base = "$prefix:${day.header.dateIso}:${item.firstPeriod}:${item.courseId}"
                var key = base
                var occurrence = 1
                while (!keys.add(key)) key = "$base:${++occurrence}"
                val fire = item.startEpochSeconds - safe.leadMinutes * 60L
                if (fire > nowEpochSeconds) alerts += preClass(item, key, fire * 1000L)
            }
        }
        alerts.sortWith(compareBy({ it.fireAtMillis }, { it.key }))
        return CourseReminderPlan(ready = true, alerts = alerts.take(limit))
    }

    private fun preClass(item: WidgetCourseItem, key: String, fireAt: Long) = CourseAlert(
        key = key, fireAtMillis = fireAt, validUntilMillis = item.startEpochSeconds * 1000L,
        title = if (item.isExam) "即将考试 · ${item.displayTitle}" else "即将上课 · ${item.displayTitle}",
        body = listOfNotNull(
            "${item.startText}-${item.endText}", item.room.ifBlank { "地点待定" },
            item.staggerBadge, item.transitionHintLabel, item.note?.takeIf { item.isExam },
        ).joinToString(" · "),
    )

    private fun digest(day: TimetableDay, first: WidgetCourseItem, fireAt: Long) = CourseAlert(
        key = "digest:${day.header.dateIso}", fireAtMillis = fireAt, validUntilMillis = fireAt + 2L * 3_600_000L,
        title = "明日课表",
        body = listOfNotNull(
            "明天有 ${day.items.size} 门课", day.header.holidayBadge, "${first.startText} ${first.displayTitle}",
            first.room.ifBlank { "地点待定" }, first.staggerBadge,
        ).joinToString(" · "),
    )
}
