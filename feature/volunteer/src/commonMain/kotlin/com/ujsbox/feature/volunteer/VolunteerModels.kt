package com.ujsbox.feature.volunteer

import kotlinx.serialization.Serializable

@Serializable
enum class VolunteerHourStatus { RECOGNIZED, UNPARSED }

@Serializable
data class VolunteerActivity(
    val id: String,
    val title: String,
    val startDate: String,
    val endDate: String,
    val levelLabel: String,
    val rawDuration: String,
    val durationCentiHours: Int,
    val hourStatus: VolunteerHourStatus,
    val academicYearLabel: String,
    val termLabel: String,
) {
    val hours: String get() = if (hourStatus == VolunteerHourStatus.RECOGNIZED) formatHours(durationCentiHours) else "—"
    override fun toString() = "VolunteerActivity([REDACTED])"
}

data class VolunteerGroupSubtotal(val label: String, val activityCount: Int, val totalCentiHours: Int) {
    val totalHours: String get() = formatHours(totalCentiHours)
}

data class VolunteerSummary(
    val totalCentiHours: Int,
    val activityCount: Int,
    val unparsedCount: Int,
    val targetCentiHours: Int,
    val byAcademicYear: List<VolunteerGroupSubtotal>,
    val byLevel: List<VolunteerGroupSubtotal>,
    val byTerm: List<VolunteerGroupSubtotal>,
    val lastSyncedAtMillis: Long,
    val fromCache: Boolean,
) {
    val totalHours: String get() = formatHours(totalCentiHours)
    val goalHours: String get() = formatHours(targetCentiHours)
    // Keep overachievement (e.g. 3.05 = 305%); only the visual bar needs clamping.
    val progress: Float get() = if (targetCentiHours > 0) totalCentiHours.toFloat() / targetCentiHours else 0f
}

data class VolunteerHeadlineSnapshot(
    val summary: VolunteerSummary? = null,
    val latestActivity: VolunteerActivity? = null,
)

private fun formatHours(centiHours: Int): String {
    val hundredths = centiHours % 10
    return "${centiHours / 100}.${centiHours / 10 % 10}" + if (hundredths == 0) "" else hundredths.toString()
}
