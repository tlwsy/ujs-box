package com.ujsbox.app.ui.academic.timetable

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import com.ujsbox.app.R
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsEmptyStateView
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.app.widget.ExamCountdownWidgetReceiver
import com.ujsbox.feature.academic.CourseSlotKind
import com.ujsbox.feature.academic.ExamCountdownPresenter
import com.ujsbox.feature.academic.ExamDisplayPhase
import com.ujsbox.feature.academic.ExamItem
import com.ujsbox.feature.academic.RenderedCourseItem
import com.ujsbox.feature.academic.RenderedItemOrigin
import com.ujsbox.feature.academic.RenderedWeekTimetable
import com.ujsbox.feature.academic.TodaySchedulePhase
import com.ujsbox.feature.academic.TodayScheduleSummary
import com.ujsbox.app.ui.academic.components.*
import com.ujsbox.app.ui.academic.editors.*
import com.ujsbox.app.ui.academic.grades.*
import com.ujsbox.app.ui.academic.reminders.*
import com.ujsbox.app.ui.academic.share.*

@Composable
internal fun TodayContextBanner(
    summary: TodayScheduleSummary,
    onItemClick: (RenderedCourseItem) -> Unit,
) {
    val semantic = LocalUjsSemanticColors.current
    val renderedItem = summary.renderedItem
    val course = summary.course
    if (summary.phase == TodaySchedulePhase.NO_CLASS_TODAY) return

    Surface(
        color = when {
            summary.isExam && summary.phase != TodaySchedulePhase.FINISHED -> semantic.examContainer
            summary.phase == TodaySchedulePhase.ONGOING -> MaterialTheme.colorScheme.primaryContainer
            summary.phase == TodaySchedulePhase.UPCOMING -> MaterialTheme.colorScheme.secondaryContainer
            else -> MaterialTheme.colorScheme.surfaceContainerLow
        },
        contentColor = when {
            summary.isExam && summary.phase != TodaySchedulePhase.FINISHED -> semantic.onExamContainer
            summary.phase == TodaySchedulePhase.ONGOING -> MaterialTheme.colorScheme.onPrimaryContainer
            summary.phase == TodaySchedulePhase.UPCOMING -> MaterialTheme.colorScheme.onSecondaryContainer
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        },
        shape = UjsRadius.cardShape,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.xs)
            .defaultMinSize(minHeight = UjsTouchTarget.minimum)
            .clickable(enabled = renderedItem != null) { renderedItem?.let(onItemClick) },
    ) {
        if (summary.phase == TodaySchedulePhase.FINISHED || course == null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = UjsSpacing.md, vertical = UjsSpacing.sm),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "今日 ${summary.totalCountToday} 项日程已全部结束",
                    style = MaterialTheme.typography.labelLarge.tabularNumbers(),
                )
                Text(
                    text = "好好休息",
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        } else {
            val isOngoing = summary.phase == TodaySchedulePhase.ONGOING
            val statusLabel = when {
                summary.isExam && isOngoing -> "正在考试"
                summary.isExam -> "今日考试"
                isOngoing -> "正在上课"
                else -> "下节"
            }
            val titleLabel = summary.displayTitle.ifBlank { course.title }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = UjsSpacing.md, vertical = UjsSpacing.sm),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                    ) {
                        Text(
                            text = statusLabel,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "· $titleLabel",
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (course.room.isNotBlank()) {
                            Text(
                                text = course.room,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                        modifier = Modifier.padding(start = UjsSpacing.sm),
                    ) {
                        summary.staggerBadge?.let { badge ->
                            Text(
                                text = badge,
                                style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        summary.clockSlot?.let { slot ->
                            Text(
                                text = when {
                                    summary.isExam && isOngoing -> "${slot.endText}结束"
                                    summary.isExam -> "${slot.startText}开考"
                                    isOngoing -> "${slot.endText}下课"
                                    else -> "${slot.startText}上课"
                                },
                                style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
                val transition = summary.transitionHint
                val secondaryHint = when {
                    !summary.note.isNullOrBlank() -> summary.note!!
                    transition != null && transition.isCrossBuilding -> "跨楼换乘：${transition.label}"
                    else -> null
                }
                if (secondaryHint != null) {
                    Text(
                        text = secondaryHint,
                        style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}


@Composable
internal fun TimetableListPane(
    rendered: RenderedWeekTimetable,
    homeWeek: Int,
    onItemClick: (RenderedCourseItem) -> Unit,
    onJumpToday: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantic = LocalUjsSemanticColors.current
    val tones = semantic.courseTones
    val daysWithItems = remember(rendered) {
        rendered.days.mapNotNull { col ->
            val flat = col.slots.flatMap { it.items }
            if (flat.isEmpty()) null else col.header to flat
        }
    }

    if (daysWithItems.isEmpty()) {
        Box(modifier = modifier.verticalScroll(rememberScrollState()), contentAlignment = Alignment.Center) {
            UjsEmptyStateView(
                iconRes = R.drawable.ic_calendar_today,
                title = "第 ${rendered.week} 周暂无排课",
                description = "点击顶部周次可快速跳转其他教学周，或在设置中显示非本周课程。",
                actionLabel = if (rendered.week != homeWeek) "回到第 $homeWeek 周" else null,
                onAction = if (rendered.week != homeWeek) onJumpToday else null,
            )
        }
        return
    }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(
            start = UjsSpacing.lg,
            end = UjsSpacing.lg,
            top = UjsSpacing.md,
            bottom = UjsSpacing.lg,
        ),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        daysWithItems.forEach { (header, items) ->
            item(key = "header-${header.dateIso}") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = UjsSpacing.xs),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "周${weekdayLabel(header.weekday)} · ${header.month}月${header.dayOfMonth}日${if (header.isToday) " · 今天" else ""}",
                        style = MaterialTheme.typography.titleSmall.tabularNumbers(),
                        color = if (header.isToday) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                    header.holidayBadge?.let { badge ->
                        Text(
                            text = badge,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
            itemsIndexed(
                items = items,
                key = { idx, item -> "${header.dateIso}-${item.origin}-${item.course.courseId}-${item.course.firstPeriod}-$idx" },
            ) { _, item ->
                val course = item.course
                val isGhost = item.kind == CourseSlotKind.GHOST
                val isCancelled = item.kind == CourseSlotKind.CANCELLED
                val isExam = item.kind == CourseSlotKind.EXAM
                val tone = tones[item.toneIndex.coerceIn(0, tones.lastIndex)]
                val creditText = formatCreditText(course.credit)
                Surface(
                    color = when {
                        isExam -> semantic.examContainer
                        isGhost || isCancelled || item.isPassedToday -> MaterialTheme.colorScheme.surfaceContainer
                        else -> tone.container
                    },
                    contentColor = when {
                        isExam -> semantic.onExamContainer
                        isGhost || isCancelled || item.isPassedToday -> MaterialTheme.colorScheme.onSurfaceVariant
                        else -> tone.onContainer
                    },
                    shape = UjsRadius.cardShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = UjsTouchTarget.minimum)
                        .clickable { onItemClick(item) },
                ) {
                    Column(
                        modifier = Modifier.padding(UjsSpacing.lg),
                        verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = course.title,
                                style = MaterialTheme.typography.titleMedium.copy(
                                    textDecoration = if (isCancelled) TextDecoration.LineThrough else TextDecoration.None,
                                ),
                                modifier = Modifier.weight(1f),
                            )
                            val rightTag = when {
                                isExam -> "考试"
                                isCancelled -> "已停课"
                                isGhost -> "非本周"
                                item.origin == RenderedItemOrigin.CUSTOM -> "自定义"
                                item.isRescheduled -> "已调课"
                                creditText != null -> "$creditText 学分"
                                else -> null
                            }
                            if (rightTag != null) {
                                Text(
                                    text = rightTag,
                                    style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                                    modifier = Modifier.padding(start = UjsSpacing.sm),
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = course.room.ifBlank { "地点待定" },
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                            val periodRange = formatPeriodLabel(course.weekday, course.firstPeriod, course.periodCount)
                            val clock = item.clockSlot?.let { " · ${it.startText}–${it.endText}" }.orEmpty()
                            val stagger = item.staggerBadge?.let { " ($it)" }.orEmpty()
                            Text(
                                text = if (isExam && item.clockSlot != null) {
                                    "${item.clockSlot!!.startText}–${item.clockSlot!!.endText}"
                                } else {
                                    "$periodRange$clock$stagger"
                                },
                                style = MaterialTheme.typography.labelLarge.tabularNumbers(),
                            )
                        }
                        val meta = listOfNotNull(
                            item.note?.takeIf { it.isNotBlank() },
                            course.teacher.takeIf { it.isNotBlank() },
                            course.weeksLabel.takeIf { it.isNotBlank() },
                        ).joinToString(" · ")
                        if (meta.isNotBlank()) {
                            Text(
                                text = meta,
                                style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ExamsPane(
    exams: List<ExamItem>,
    nowEpochSeconds: Long,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (exams.isEmpty()) {
        Box(modifier = modifier.verticalScroll(rememberScrollState()), contentAlignment = Alignment.Center) {
            UjsEmptyStateView(
                iconRes = R.drawable.ic_calendar_today,
                title = "当前学期暂无考试安排",
                description = "考试日程公布后可通过刷新获取地点与座位号。",
                actionLabel = "刷新考试",
                onAction = onRefresh,
            )
        }
        return
    }

    val context = LocalContext.current
    val semantic = LocalUjsSemanticColors.current
    val presented = remember(exams, nowEpochSeconds) {
        ExamCountdownPresenter.present(exams, nowEpochSeconds)
    }
    val nextActive = remember(presented) {
        presented.firstOrNull { it.phase == ExamDisplayPhase.ONGOING || it.phase == ExamDisplayPhase.UPCOMING }
    }
    val pinSupported = remember(context) {
        runCatching {
            AppWidgetManager.getInstance(context)?.isRequestPinAppWidgetSupported == true
        }.getOrDefault(false)
    }
    var pinFeedback by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(UjsSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        item(key = "exam-countdown-hero") {
            Surface(
                color = if (nextActive != null) semantic.examContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                contentColor = if (nextActive != null) semantic.onExamContainer else MaterialTheme.colorScheme.onSurface,
                shape = UjsRadius.cardShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(UjsSpacing.lg),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = when (nextActive?.phase) {
                                ExamDisplayPhase.ONGOING -> "正在考试"
                                ExamDisplayPhase.UPCOMING -> "下一场考试倒计时"
                                else -> "本学期考试安排"
                            },
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (nextActive != null) {
                            Text(
                                text = nextActive.countdownText,
                                style = MaterialTheme.typography.titleMedium.tabularNumbers(),
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                    if (nextActive != null) {
                        Text(
                            text = nextActive.exam.courseName,
                            style = MaterialTheme.typography.titleLarge,
                        )
                        val meta = listOfNotNull(
                            nextActive.exam.examTimeText.takeIf { it.isNotBlank() },
                            nextActive.exam.location.takeIf { it.isNotBlank() },
                            nextActive.exam.seatNumber.takeIf { it.isNotBlank() }?.let { "座位 $it" },
                        ).joinToString(" · ")
                        if (meta.isNotBlank()) {
                            Text(
                                text = meta,
                                style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                            )
                        }
                    } else {
                        Text(
                            text = "已安排时间的考试均已结束",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (pinSupported) {
                        FilledTonalButton(
                            onClick = {
                                val manager = AppWidgetManager.getInstance(context)
                                val provider = ComponentName(context, ExamCountdownWidgetReceiver::class.java)
                                val ok = runCatching {
                                    manager.requestPinAppWidget(provider, null, null)
                                }.getOrDefault(false)
                                pinFeedback = if (ok) {
                                    "已向系统桌面发起添加考试倒计时小组件请求。"
                                } else {
                                    "请长按桌面空白处选择「小组件 → UJS Box 考试倒计时」。"
                                }
                            },
                            shape = UjsRadius.capsuleShape,
                            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Text("添加考试倒计时小组件")
                        }
                    }
                    pinFeedback?.let { feedback ->
                        Text(
                            text = feedback,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }
        }

        items(presented, key = { it.exam.examId }) { display ->
            val exam = display.exam
            val isFinished = display.phase == ExamDisplayPhase.FINISHED
            val isOngoing = display.phase == ExamDisplayPhase.ONGOING
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = UjsRadius.cardShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .alpha(if (isFinished) 0.62f else 1f),
            ) {
                Column(Modifier.padding(UjsSpacing.lg), verticalArrangement = Arrangement.spacedBy(UjsSpacing.md)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(painterResource(R.drawable.ic_calendar_today), null, tint = MaterialTheme.colorScheme.primary)
                            Text(
                                exam.examTimeText.ifBlank { "时间待定" },
                                style = MaterialTheme.typography.titleMedium.tabularNumbers(),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Surface(
                            shape = UjsRadius.smallShape,
                            color = when {
                                isOngoing -> MaterialTheme.colorScheme.primaryContainer
                                display.phase == ExamDisplayPhase.UPCOMING -> semantic.examContainer
                                else -> MaterialTheme.colorScheme.surfaceContainerHighest
                            },
                            contentColor = when {
                                isOngoing -> MaterialTheme.colorScheme.onPrimaryContainer
                                display.phase == ExamDisplayPhase.UPCOMING -> semantic.onExamContainer
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        ) {
                            Text(
                                text = display.countdownText,
                                style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = UjsSpacing.sm, vertical = UjsSpacing.xs),
                            )
                        }
                    }
                    Text(exam.courseName, style = MaterialTheme.typography.titleLarge)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                        verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                    ) {
                        Text(
                            exam.location.ifBlank { "地点待定" },
                            style = MaterialTheme.typography.bodyMedium.tabularNumbers(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = UjsSpacing.xs),
                        )
                        if (exam.seatNumber.isNotBlank()) {
                            Surface(shape = UjsRadius.smallShape, color = semantic.examContainer, contentColor = semantic.onExamContainer) {
                                Text(
                                    "座位 ${exam.seatNumber}",
                                    style = MaterialTheme.typography.labelLarge.tabularNumbers(),
                                    modifier = Modifier.padding(horizontal = UjsSpacing.sm, vertical = UjsSpacing.xs),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
