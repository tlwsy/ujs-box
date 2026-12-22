package com.ujsbox.app.ui.academic.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.semantics.semantics
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.feature.academic.AcademicTerm
import com.ujsbox.feature.academic.CalendarSource
import com.ujsbox.feature.academic.CalendarWeekStatus
import com.ujsbox.feature.academic.CourseBlockSummary
import com.ujsbox.feature.academic.UjsClassSchedule
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.selection.toggleable
import com.ujsbox.feature.academic.CalendarCalibrationState
import com.ujsbox.feature.academic.CourseTransitionHint
import kotlin.math.roundToInt
import androidx.compose.ui.draw.clip
import java.time.LocalDate
import java.time.ZoneId

internal val AcademicTermOptions: List<AcademicTerm> = listOf(
    AcademicTerm.forSemester(2026, "3"),
    AcademicTerm.forSemester(2026, "12"),
    AcademicTerm.forSemester(2025, "3"),
    AcademicTerm.forSemester(2025, "12"),
    AcademicTerm.forSemester(2024, "3"),
    AcademicTerm.forSemester(2024, "12"),
)


internal fun formatPeriodLabel(weekday: Int, firstPeriod: Int, periodCount: Int): String =
    if (periodCount <= 1) {
        "周${weekdayLabel(weekday)} · 第${firstPeriod}节"
    } else {
        "周${weekdayLabel(weekday)} · 第${firstPeriod}-${firstPeriod + periodCount - 1}节"
    }

internal fun weekdayLabel(weekday: Int): String = when (weekday) {
    1 -> "一"
    2 -> "二"
    3 -> "三"
    4 -> "四"
    5 -> "五"
    6 -> "六"
    7 -> "日"
    else -> weekday.toString()
}

internal fun formatCachedSyncTimestamp(epochMillis: Long?): String? {
    if (epochMillis == null || epochMillis <= 0L) return null
    return runCatching {
        SimpleDateFormat("M月d日 HH:mm", Locale.CHINA).apply {
            timeZone = TimeZone.getTimeZone("Asia/Shanghai")
        }.format(Date(epochMillis))
    }.getOrNull()
}

internal fun formatCreditText(credit: Double?): String? {
    if (credit == null || !credit.isFinite() || credit < 0.0) return null
    val roundedInt = credit.roundToInt()
    return if (abs(credit - roundedInt) < 1e-4) {
        roundedInt.toString()
    } else {
        val tenths = (credit * 10.0).roundToInt() / 10.0
        if (abs(credit - tenths) < 1e-4) "%.1f".format(credit) else "%.2f".format(credit)
    }
}

internal fun findCourseTransitions(
    target: CourseBlockSummary,
    selectedWeek: Int,
    allCourses: List<CourseBlockSummary>,
    month: Int,
): List<String> {
    val sameDay = allCourses
        .filter { it.weekday == target.weekday && (it.weeks.isEmpty() || selectedWeek in it.weeks) }
        .sortedBy { it.firstPeriod }
    val index = sameDay.indexOfFirst {
        it.courseId == target.courseId && it.firstPeriod == target.firstPeriod && it.periodCount == target.periodCount
    }
    if (index < 0) return emptyList()
    val result = mutableListOf<String>()
    sameDay.getOrNull(index - 1)?.let { prev ->
        val hint: CourseTransitionHint? = UjsClassSchedule.transitionBetween(prev, target, month)
        if (hint != null && hint.isCrossBuilding) {
            result.add("上一节 → 本节：${hint.label}")
        }
    }
    sameDay.getOrNull(index + 1)?.let { next ->
        val hint: CourseTransitionHint? = UjsClassSchedule.transitionBetween(target, next, month)
        if (hint != null && hint.isCrossBuilding) {
            result.add("本节 → 下一节：${hint.label}")
        }
    }
    return result
}

internal fun calendarStatusSummary(state: CalendarCalibrationState?): String = when (val status = state?.status) {
    is CalendarWeekStatus.InTerm -> "当前为第 ${status.week} 周 · 开学首周 ${state.firstMondayIso}"
    is CalendarWeekStatus.BeforeTerm -> "距离开学还有 ${status.daysUntilStart} 天 · 首周一 ${state.firstMondayIso}"
    is CalendarWeekStatus.AfterTerm -> "本学期（共 ${status.lastWeek} 周）已结束"
    null -> "按上海时区同步江苏大学教学周"
}

internal fun calendarSourceLabel(source: CalendarSource?): String = when (source) {
    CalendarSource.USER_CALIBRATED -> "手动校准"
    CalendarSource.VERIFIED_BUNDLED -> "江大已核验校历"
    CalendarSource.ESTIMATED_FALLBACK -> "估算日期（可校准）"
    null -> "默认"
}

internal const val NOTE_PRIVACY_HINT = "备忘会同步显示在桌面小组件与课前提醒中，请勿填写密码或个人隐私凭据。"
internal val SHANGHAI_ZONE: ZoneId = ZoneId.of("Asia/Shanghai")


internal fun parseStrictIsoDate(raw: String): LocalDate? {
    if (raw.length != 10) return null
    return runCatching { LocalDate.parse(raw) }.getOrNull()?.takeIf { it.toString() == raw }
}

internal fun parseClockMinutes(raw: String): Int? {
    val parts = raw.trim().replace('：', ':').split(':')
    if (parts.size != 2) return null
    val hour = parts[0].toIntOrNull() ?: return null
    val minute = parts[1].toIntOrNull() ?: return null
    if (hour !in 0..23 || minute !in 0..59) return null
    return hour * 60 + minute
}

internal fun formatMinuteClock(totalMinutes: Int): String {
    val clamped = totalMinutes.coerceIn(0, 1439)
    val hour = (clamped / 60).toString().padStart(2, '0')
    val minute = (clamped % 60).toString().padStart(2, '0')
    return "$hour:$minute"
}
