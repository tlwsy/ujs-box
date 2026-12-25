package com.ujsbox.app.ui.study

import com.ujsbox.feature.academic.StudyGapPhase
import com.ujsbox.feature.academic.StudyProximityTier
import com.ujsbox.feature.academic.StudyRecommendation
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val studyCampusZone: ZoneId = ZoneId.of("Asia/Shanghai")
private val studyClockFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.CHINA)
private val studyMonthDayFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("M月d日", Locale.CHINA)

internal fun formatStudyUpdatedClock(epochMillis: Long?): String? = epochMillis?.let {
    Instant.ofEpochMilli(it).atZone(studyCampusZone).format(studyClockFormatter)
}

internal fun formatStudyShortDate(dateIso: String): String = runCatching {
    LocalDate.parse(dateIso).format(studyMonthDayFormatter)
}.getOrDefault(dateIso)

internal fun formatStudyRelativeDateLabel(
    dateIso: String,
    today: LocalDate = LocalDate.now(studyCampusZone),
): String {
    val parsed = runCatching { LocalDate.parse(dateIso) }.getOrNull() ?: return dateIso
    return when (java.time.temporal.ChronoUnit.DAYS.between(today, parsed)) {
        0L -> "今天"
        1L -> "明天"
        2L -> "后天"
        else -> parsed.format(studyMonthDayFormatter)
    }
}

internal fun studyWeekdayLabel(weekday: Int): String = when (weekday) {
    1 -> "周一"
    2 -> "周二"
    3 -> "周三"
    4 -> "周四"
    5 -> "周五"
    6 -> "周六"
    7 -> "周日"
    else -> ""
}

internal fun formatStudyPeriodsCompact(periods: List<Int>): String {
    if (periods.isEmpty()) return "未选节次"
    val sorted = periods.sorted()
    val ranges = mutableListOf<String>()
    var start = sorted.first()
    var prev = start
    for (index in 1 until sorted.size) {
        val current = sorted[index]
        if (current == prev + 1) {
            prev = current
        } else {
            ranges += if (start == prev) "$start" else "$start-$prev"
            start = current
            prev = current
        }
    }
    ranges += if (start == prev) "$start" else "$start-$prev"
    return "第 ${ranges.joinToString("、")} 节"
}

internal fun studyGapPhaseLabel(recommendation: StudyRecommendation): String = when {
    recommendation.anchorIsExam -> "考试锚点"
    recommendation.phase == StudyGapPhase.NO_CLASS_TODAY -> "当天无课"
    recommendation.phase == StudyGapPhase.DAY_FINISHED -> "今日已结束"
    recommendation.phase == StudyGapPhase.NO_TIMETABLE -> "未同步课表"
    recommendation.suggestedPeriods.isEmpty() -> "课表参考"
    recommendation.phase == StudyGapPhase.BEFORE_FIRST_CLASS -> "课前空档"
    recommendation.phase == StudyGapPhase.BETWEEN_CLASSES -> "课间空档"
    recommendation.phase == StudyGapPhase.AFTER_CLASSES -> "课后自习"
    else -> "课表联动"
}

internal fun studyProximityLabel(tier: StudyProximityTier): String = when (tier) {
    StudyProximityTier.SAME_BUILDING -> "同楼"
    StudyProximityTier.NEARBY_CLUSTER -> "邻近片区"
    StudyProximityTier.OTHER_BUILDING -> "连空兜底"
}
