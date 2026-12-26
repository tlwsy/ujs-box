package com.ujsbox.app.widget

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.ujsbox.app.MainActivity
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.feature.academic.ExamCountdownDisplayItem
import com.ujsbox.feature.academic.ExamCountdownPresenter
import com.ujsbox.feature.academic.ExamCountdownWidgetSnapshot
import com.ujsbox.feature.academic.ExamDisplayPhase
import com.ujsbox.feature.academic.WidgetCourseItem
import com.ujsbox.feature.academic.WidgetExamItem
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

class ExamCountdownWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = ExamCountdownWidget()
}

private data class ResolvedExamWidgetModel(
    val nextExam: ExamCountdownDisplayItem?,
    val futureExams: List<WidgetExamItem>,
    val unscheduledExamCount: Int,
    val fallbackCourse: WidgetCourseItem?,
    val fallbackCourseDayLabel: String?,
    val holidayTitle: String?,
    val holidaySubtitle: String?,
    val holidayDaysRemaining: Int?,
    val weekStatusLabel: String,
    val termLabel: String,
)

class ExamCountdownWidget : GlanceAppWidget() {
    companion object {
        private val COMPACT_SIZE = DpSize(120.dp, 110.dp)
        private val WIDE_SIZE = DpSize(250.dp, 110.dp)
        private val EXPANDED_SIZE = DpSize(250.dp, 240.dp)
        private val SHANGHAI_ZONE: ZoneId = ZoneId.of("Asia/Shanghai")
    }

    override val sizeMode: SizeMode = SizeMode.Responsive(
        setOf(COMPACT_SIZE, WIDE_SIZE, EXPANDED_SIZE),
    )

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val snapshot = ExamCountdownWidgetStore.readSnapshot(context)
        val nowSec = System.currentTimeMillis() / 1000L
        val openExamsAction = openAcademicAction(context, "ujsbox://academic?tab=exams")
        val openTimetableAction = openAcademicAction(context, "ujsbox://academic")
        provideContent {
            GlanceTheme {
                val size = LocalSize.current
                if (snapshot == null) {
                    EmptyExamWidget(openExamsAction)
                } else {
                    val model = resolveModel(snapshot, nowSec)
                    val tapAction = if (model.nextExam != null || model.unscheduledExamCount > 0) {
                        openExamsAction
                    } else {
                        openTimetableAction
                    }
                    when {
                        size.width < 220.dp -> CompactExamWidget(model, tapAction)
                        size.height < 210.dp -> WideExamWidget(model, tapAction)
                        else -> ExpandedExamWidget(model, tapAction)
                    }
                }
            }
        }
    }

    private fun openAcademicAction(context: Context, uriString: String): Action {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uriString), context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return actionStartActivity(intent)
    }

    private fun resolveModel(snapshot: ExamCountdownWidgetSnapshot, nowSec: Long): ResolvedExamWidgetModel {
        val nextExam = ExamCountdownPresenter.nextExam(snapshot, nowSec)
        val remainingExams = snapshot.upcomingExams.filter { exam ->
            val end = exam.endEpochSeconds
            end != null && end > nowSec
        }
        val activeFallbackCourse = snapshot.fallbackNextCourse?.takeIf { it.endEpochSeconds > nowSec }
        val shanghaiToday = Instant.ofEpochSecond(nowSec).atZone(SHANGHAI_ZONE).toLocalDate()
        val fallbackDayLabel = activeFallbackCourse?.let { course ->
            val courseDate = Instant.ofEpochSecond(course.startEpochSeconds).atZone(SHANGHAI_ZONE).toLocalDate()
            when (ChronoUnit.DAYS.between(shanghaiToday, courseDate)) {
                0L -> "今日"
                1L -> "明日"
                else -> snapshot.fallbackNextCourseDayLabel
            }
        }
        val holiday = snapshot.holidayCountdown
        val recomputedDays = holiday?.targetDateIso?.let { iso ->
            runCatching {
                val target = LocalDate.parse(iso)
                ChronoUnit.DAYS.between(shanghaiToday, target).toInt().coerceAtLeast(0)
            }.getOrNull()
        } ?: holiday?.daysRemaining

        return ResolvedExamWidgetModel(
            nextExam = nextExam,
            futureExams = remainingExams,
            unscheduledExamCount = snapshot.unscheduledExamCount,
            fallbackCourse = activeFallbackCourse,
            fallbackCourseDayLabel = fallbackDayLabel,
            holidayTitle = holiday?.title,
            holidaySubtitle = holiday?.subtitle,
            holidayDaysRemaining = recomputedDays,
            weekStatusLabel = snapshot.weekStatusLabel,
            termLabel = snapshot.termLabel,
        )
    }
}

@Composable
private fun EmptyExamWidget(openAction: Action) {
    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .appWidgetBackground()
            .background(GlanceTheme.colors.widgetBackground)
            .cornerRadius(UjsRadius.card)
            .clickable(openAction)
            .padding(UjsSpacing.lg),
        verticalAlignment = Alignment.CenterVertically,
        horizontalAlignment = Alignment.Start,
    ) {
        Text(
            text = "UJS Box 考试倒计时",
            style = TextStyle(
                color = GlanceTheme.colors.primary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
            ),
        )
        Spacer(GlanceModifier.height(UjsSpacing.xs))
        Text(
            text = "打开应用同步教务后，自动展示下一场考试倒计时与考场座位；无考试时显示下节课或假期倒计时。",
            style = TextStyle(
                color = GlanceTheme.colors.onSurfaceVariant,
                fontSize = 12.sp,
            ),
            maxLines = 3,
        )
    }
}

@Composable
private fun CompactExamWidget(model: ResolvedExamWidgetModel, openAction: Action) {
    val next = model.nextExam
    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .appWidgetBackground()
            .background(GlanceTheme.colors.widgetBackground)
            .cornerRadius(UjsRadius.card)
            .clickable(openAction)
            .padding(UjsSpacing.md),
        verticalAlignment = Alignment.Top,
        horizontalAlignment = Alignment.Start,
    ) {
        if (next != null) {
            val isOngoing = next.phase == ExamDisplayPhase.ONGOING
            ExamStatusPill(
                text = if (isOngoing) "正在考试" else "考试倒计时",
                highlighted = isOngoing,
            )
            Spacer(GlanceModifier.height(UjsSpacing.sm))
            Text(
                text = next.countdownText,
                style = TextStyle(
                    color = GlanceTheme.colors.primary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                ),
                maxLines = 1,
            )
            Spacer(GlanceModifier.height(UjsSpacing.xs))
            Text(
                text = next.exam.courseName,
                style = TextStyle(
                    color = GlanceTheme.colors.onSurface,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                ),
                maxLines = 2,
            )
            Spacer(GlanceModifier.defaultWeight())
            Text(
                text = formatExamLocationSeat(next.exam),
                style = TextStyle(
                    color = GlanceTheme.colors.onSurfaceVariant,
                    fontSize = 11.sp,
                ),
                maxLines = 1,
            )
        } else if (model.fallbackCourse != null) {
            val course = model.fallbackCourse
            ExamStatusPill(text = "${model.fallbackCourseDayLabel ?: "下节"}课程", highlighted = false)
            Spacer(GlanceModifier.height(UjsSpacing.sm))
            Text(
                text = course.displayTitle,
                style = TextStyle(
                    color = GlanceTheme.colors.onSurface,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                ),
                maxLines = 2,
            )
            Spacer(GlanceModifier.height(UjsSpacing.xs))
            Text(
                text = "${course.startText}-${course.endText}",
                style = TextStyle(
                    color = GlanceTheme.colors.primary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                ),
                maxLines = 1,
            )
            Spacer(GlanceModifier.defaultWeight())
            Text(
                text = course.room.ifBlank { "地点待定" },
                style = TextStyle(
                    color = GlanceTheme.colors.onSurfaceVariant,
                    fontSize = 11.sp,
                ),
                maxLines = 1,
            )
        } else {
            ExamStatusPill(text = model.holidayTitle ?: "暂无考试", highlighted = false)
            Spacer(GlanceModifier.defaultWeight())
            val days = model.holidayDaysRemaining
            if (days != null) {
                Text(
                    text = "$days 天",
                    style = TextStyle(
                        color = GlanceTheme.colors.primary,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    maxLines = 1,
                )
            }
            Text(
                text = model.holidaySubtitle ?: model.weekStatusLabel,
                style = TextStyle(
                    color = GlanceTheme.colors.onSurfaceVariant,
                    fontSize = 12.sp,
                ),
                maxLines = 2,
            )
        }
    }
}

@Composable
private fun WideExamWidget(model: ResolvedExamWidgetModel, openAction: Action) {
    val next = model.nextExam
    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .appWidgetBackground()
            .background(GlanceTheme.colors.widgetBackground)
            .cornerRadius(UjsRadius.card)
            .clickable(openAction)
            .padding(UjsSpacing.md),
        verticalAlignment = Alignment.Top,
    ) {
        if (next != null) {
            val isOngoing = next.phase == ExamDisplayPhase.ONGOING
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ExamStatusPill(
                    text = if (isOngoing) "正在考试" else "下一场考试",
                    highlighted = isOngoing,
                )
                Spacer(GlanceModifier.width(UjsSpacing.sm))
                Text(
                    text = "剩 ${model.futureExams.size} 场" +
                        if (model.unscheduledExamCount > 0) " · ${model.unscheduledExamCount} 场待定" else "",
                    style = TextStyle(
                        color = GlanceTheme.colors.onSurfaceVariant,
                        fontSize = 11.sp,
                    ),
                    maxLines = 1,
                    modifier = GlanceModifier.defaultWeight(),
                )
            }

            Spacer(GlanceModifier.height(UjsSpacing.sm))

            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = GlanceModifier.defaultWeight()) {
                    Text(
                        text = next.exam.courseName,
                        style = TextStyle(
                            color = GlanceTheme.colors.onSurface,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                    )
                    Spacer(GlanceModifier.height(UjsSpacing.xs))
                    Text(
                        text = formatExamClockText(next.exam),
                        style = TextStyle(
                            color = GlanceTheme.colors.onSurfaceVariant,
                            fontSize = 12.sp,
                        ),
                        maxLines = 1,
                    )
                    Text(
                        text = formatExamLocationSeat(next.exam),
                        style = TextStyle(
                            color = GlanceTheme.colors.onSurfaceVariant,
                            fontSize = 12.sp,
                        ),
                        maxLines = 1,
                    )
                }
                Spacer(GlanceModifier.width(UjsSpacing.sm))
                Box(
                    modifier = GlanceModifier
                        .background(GlanceTheme.colors.primaryContainer)
                        .cornerRadius(UjsRadius.small)
                        .padding(horizontal = UjsSpacing.md, vertical = UjsSpacing.sm),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = next.countdownText,
                        style = TextStyle(
                            color = GlanceTheme.colors.onPrimaryContainer,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                    )
                }
            }
        } else if (model.fallbackCourse != null) {
            val course = model.fallbackCourse
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ExamStatusPill(text = "暂无待考 · ${model.fallbackCourseDayLabel ?: "下节"}课程", highlighted = false)
                Spacer(GlanceModifier.defaultWeight())
                model.holidayDaysRemaining?.let { days ->
                    Text(
                        text = "${model.holidayTitle ?: "学期"} ${days}天",
                        style = TextStyle(
                            color = GlanceTheme.colors.primary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                        maxLines = 1,
                    )
                }
            }
            Spacer(GlanceModifier.height(UjsSpacing.sm))
            Text(
                text = course.displayTitle,
                style = TextStyle(
                    color = GlanceTheme.colors.onSurface,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                ),
                maxLines = 1,
            )
            Spacer(GlanceModifier.height(UjsSpacing.xs))
            Text(
                text = "${course.startText}-${course.endText} · ${course.room.ifBlank { "地点待定" }}",
                style = TextStyle(
                    color = GlanceTheme.colors.onSurfaceVariant,
                    fontSize = 12.sp,
                ),
                maxLines = 1,
            )
        } else {
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ExamStatusPill(text = model.holidayTitle ?: "暂无待考", highlighted = false)
                Spacer(GlanceModifier.width(UjsSpacing.sm))
                Text(
                    text = model.weekStatusLabel,
                    style = TextStyle(
                        color = GlanceTheme.colors.onSurfaceVariant,
                        fontSize = 12.sp,
                    ),
                    maxLines = 1,
                )
            }
            Spacer(GlanceModifier.defaultWeight())
            val days = model.holidayDaysRemaining
            Text(
                text = if (days != null) {
                    "${model.holidayTitle ?: "倒计时"}还有 $days 天"
                } else {
                    model.holidaySubtitle ?: "当前学期暂无待考科目"
                },
                style = TextStyle(
                    color = GlanceTheme.colors.onSurface,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                ),
                maxLines = 1,
            )
            if (model.unscheduledExamCount > 0) {
                Spacer(GlanceModifier.height(UjsSpacing.xs))
                Text(
                    text = "另有 ${model.unscheduledExamCount} 场考试时间待定，轻触查看",
                    style = TextStyle(
                        color = GlanceTheme.colors.onSurfaceVariant,
                        fontSize = 11.sp,
                    ),
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun ExpandedExamWidget(model: ResolvedExamWidgetModel, openAction: Action) {
    val next = model.nextExam
    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .appWidgetBackground()
            .background(GlanceTheme.colors.widgetBackground)
            .cornerRadius(UjsRadius.card)
            .clickable(openAction)
            .padding(UjsSpacing.md),
        verticalAlignment = Alignment.Top,
    ) {
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ExamStatusPill(
                text = when {
                    next?.phase == ExamDisplayPhase.ONGOING -> "正在考试"
                    next != null -> "考试倒计时"
                    model.fallbackCourse != null -> "暂无待考"
                    else -> model.holidayTitle ?: "考试倒计时"
                },
                highlighted = next?.phase == ExamDisplayPhase.ONGOING,
            )
            Spacer(GlanceModifier.width(UjsSpacing.sm))
            Text(
                text = model.termLabel.ifBlank { model.weekStatusLabel },
                style = TextStyle(
                    color = GlanceTheme.colors.onSurfaceVariant,
                    fontSize = 11.sp,
                ),
                maxLines = 1,
                modifier = GlanceModifier.defaultWeight(),
            )
        }

        Spacer(GlanceModifier.height(UjsSpacing.sm))

        if (next != null) {
            Column(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .background(GlanceTheme.colors.primaryContainer)
                    .cornerRadius(UjsRadius.small)
                    .padding(UjsSpacing.md),
            ) {
                Row(
                    modifier = GlanceModifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = next.exam.courseName,
                        style = TextStyle(
                            color = GlanceTheme.colors.onPrimaryContainer,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                        modifier = GlanceModifier.defaultWeight(),
                    )
                    Spacer(GlanceModifier.width(UjsSpacing.sm))
                    Text(
                        text = next.countdownText,
                        style = TextStyle(
                            color = GlanceTheme.colors.primary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                    )
                }
                Spacer(GlanceModifier.height(UjsSpacing.xs))
                Text(
                    text = "${formatExamClockText(next.exam)} · ${formatExamLocationSeat(next.exam)}",
                    style = TextStyle(
                        color = GlanceTheme.colors.onPrimaryContainer,
                        fontSize = 12.sp,
                    ),
                    maxLines = 1,
                )
            }

            val subsequent = model.futureExams.drop(1).take(3)
            if (subsequent.isNotEmpty()) {
                Spacer(GlanceModifier.height(UjsSpacing.sm))
                subsequent.forEachIndexed { index, exam ->
                    if (index > 0) Spacer(GlanceModifier.height(UjsSpacing.xs))
                    Row(
                        modifier = GlanceModifier
                            .fillMaxWidth()
                            .background(GlanceTheme.colors.secondaryContainer)
                            .cornerRadius(UjsRadius.small)
                            .padding(horizontal = UjsSpacing.sm, vertical = UjsSpacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = GlanceModifier.defaultWeight()) {
                            Text(
                                text = exam.courseName,
                                style = TextStyle(
                                    color = GlanceTheme.colors.onSecondaryContainer,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                ),
                                maxLines = 1,
                            )
                            Text(
                                text = "${formatExamClockText(exam)} · ${formatExamLocationSeat(exam)}",
                                style = TextStyle(
                                    color = GlanceTheme.colors.onSurfaceVariant,
                                    fontSize = 11.sp,
                                ),
                                maxLines = 1,
                            )
                        }
                    }
                }
            }

            val overflow = model.futureExams.size - 1 - subsequent.size
            if (overflow > 0 || model.unscheduledExamCount > 0) {
                Spacer(GlanceModifier.defaultWeight())
                val tail = buildList {
                    if (overflow > 0) add("其余 $overflow 场")
                    if (model.unscheduledExamCount > 0) add("${model.unscheduledExamCount} 场时间待定")
                }.joinToString(" · ")
                Text(
                    text = "$tail · 轻触查看全部考试",
                    style = TextStyle(
                        color = GlanceTheme.colors.onSurfaceVariant,
                        fontSize = 11.sp,
                    ),
                    maxLines = 1,
                )
            }
        } else if (model.fallbackCourse != null) {
            val course = model.fallbackCourse
            Column(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .background(GlanceTheme.colors.secondaryContainer)
                    .cornerRadius(UjsRadius.small)
                    .padding(UjsSpacing.md),
            ) {
                Text(
                    text = "${model.fallbackCourseDayLabel ?: "下节"}课程",
                    style = TextStyle(
                        color = GlanceTheme.colors.primary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    maxLines = 1,
                )
                Spacer(GlanceModifier.height(UjsSpacing.xs))
                Text(
                    text = course.displayTitle,
                    style = TextStyle(
                        color = GlanceTheme.colors.onSecondaryContainer,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    maxLines = 2,
                )
                Spacer(GlanceModifier.height(UjsSpacing.xs))
                Text(
                    text = "${course.startText}-${course.endText} · ${course.room.ifBlank { "地点待定" }}",
                    style = TextStyle(
                        color = GlanceTheme.colors.onSurfaceVariant,
                        fontSize = 12.sp,
                    ),
                    maxLines = 1,
                )
            }
            model.holidayDaysRemaining?.let { days ->
                Spacer(GlanceModifier.defaultWeight())
                Text(
                    text = "${model.holidayTitle ?: "学期倒计时"}还有 $days 天 · ${model.weekStatusLabel}",
                    style = TextStyle(
                        color = GlanceTheme.colors.onSurfaceVariant,
                        fontSize = 12.sp,
                    ),
                    maxLines = 1,
                )
            }
        } else {
            Spacer(GlanceModifier.defaultWeight())
            val days = model.holidayDaysRemaining
            if (days != null) {
                Text(
                    text = "$days 天",
                    style = TextStyle(
                        color = GlanceTheme.colors.primary,
                        fontSize = 28.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    maxLines = 1,
                )
                Spacer(GlanceModifier.height(UjsSpacing.xs))
            }
            Text(
                text = model.holidaySubtitle ?: "当前学期暂无待考科目",
                style = TextStyle(
                    color = GlanceTheme.colors.onSurfaceVariant,
                    fontSize = 13.sp,
                ),
                maxLines = 2,
            )
            if (model.unscheduledExamCount > 0) {
                Spacer(GlanceModifier.height(UjsSpacing.sm))
                Text(
                    text = "另有 ${model.unscheduledExamCount} 场考试时间待定，轻触查看",
                    style = TextStyle(
                        color = GlanceTheme.colors.onSurfaceVariant,
                        fontSize = 11.sp,
                    ),
                    maxLines = 1,
                )
            }
            Spacer(GlanceModifier.defaultWeight())
        }
    }
}

@Composable
private fun ExamStatusPill(text: String, highlighted: Boolean) {
    val bg = if (highlighted) GlanceTheme.colors.primary else GlanceTheme.colors.primaryContainer
    val fg = if (highlighted) GlanceTheme.colors.onPrimary else GlanceTheme.colors.onPrimaryContainer
    Box(
        modifier = GlanceModifier
            .background(bg)
            .cornerRadius(UjsRadius.small)
            .padding(horizontal = UjsSpacing.sm, vertical = UjsSpacing.xs),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = TextStyle(
                color = fg,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
            ),
            maxLines = 1,
        )
    }
}

private fun formatExamClockText(exam: WidgetExamItem): String {
    val date = exam.dateIso
    val start = exam.startText
    val end = exam.endText
    return if (!date.isNullOrBlank() && !start.isNullOrBlank() && !end.isNullOrBlank()) {
        "$date $start-$end"
    } else {
        exam.examTimeText.ifBlank { "时间待定" }
    }
}

private fun formatExamLocationSeat(exam: WidgetExamItem): String {
    val loc = exam.location.ifBlank { "地点待定" }
    return if (exam.seatNumber.isNotBlank()) "$loc · 座位 ${exam.seatNumber}" else loc
}
