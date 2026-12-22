package com.ujsbox.app.ui.academic.timetable

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ujsbox.app.R
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsEmptyStateView
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTimetableMetrics
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.feature.academic.AcademicUiEvent
import com.ujsbox.feature.academic.CourseSlotKind
import com.ujsbox.feature.academic.RenderedCourseItem
import com.ujsbox.feature.academic.RenderedDayColumn
import com.ujsbox.feature.academic.RenderedWeekTimetable
import com.ujsbox.feature.academic.TimetableGridDensity
import com.ujsbox.feature.academic.UjsClassSchedule
import com.ujsbox.app.ui.academic.components.*
import com.ujsbox.app.ui.academic.editors.*
import com.ujsbox.app.ui.academic.grades.*
import com.ujsbox.app.ui.academic.reminders.*
import com.ujsbox.app.ui.academic.share.*

@Composable
internal fun TimetableGridPage(
    rendered: RenderedWeekTimetable,
    displayPrefs: com.ujsbox.feature.academic.TimetableDisplayPrefs,
    ongoingItem: RenderedCourseItem?,
    currentMinuteOfDay: Int,
    homeWeek: Int,
    onItemClick: (RenderedCourseItem) -> Unit,
    onOverlapClick: (List<RenderedCourseItem>) -> Unit,
    onJumpToday: () -> Unit,
) {
    val semantic = LocalUjsSemanticColors.current
    val rowHeight = when (displayPrefs.gridDensity) {
        TimetableGridDensity.COMPACT -> UjsTimetableMetrics.rowCompact
        TimetableGridDensity.STANDARD -> UjsTimetableMetrics.rowStandard
        TimetableGridDensity.COMFORTABLE -> UjsTimetableMetrics.rowComfortable
    }
    val gutterWidth = UjsTimetableMetrics.gutterWidth
    val visiblePeriods = rendered.visiblePeriodCount.coerceIn(8, 11)
    val gutterMonth = rendered.days.firstOrNull()?.header?.month ?: UjsClassSchedule.currentShanghaiMonth()
    val hasAnySlots = rendered.days.any { it.slots.isNotEmpty() }
    val gridScrollState = rememberScrollState()

    Column(modifier = Modifier.fillMaxSize()) {
        // Real-date weekday header row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = UjsSpacing.sm, vertical = UjsSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = rendered.monthLabel,
                style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.width(gutterWidth),
            )
            rendered.days.forEach { dayColumn ->
                val header = dayColumn.header
                val isToday = header.isToday
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = UjsSpacing.xs),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                ) {
                    Text(
                        text = "周${weekdayLabel(header.weekday)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isToday) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        fontWeight = if (isToday) FontWeight.SemiBold else FontWeight.Normal,
                    )
                    Surface(
                        color = if (isToday) MaterialTheme.colorScheme.primary else Color.Transparent,
                        contentColor = if (isToday) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        shape = CircleShape,
                    ) {
                        Text(
                            text = "${header.dayOfMonth}",
                            style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                            fontWeight = if (isToday) FontWeight.SemiBold else FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = UjsSpacing.sm, vertical = UjsSpacing.xs),
                        )
                    }
                    header.holidayBadge?.let { badge ->
                        Text(
                            text = badge,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (header.isDayOff) {
                                semantic.onWarningContainer
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

        if (!hasAnySlots) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                UjsEmptyStateView(
                    iconRes = R.drawable.ic_calendar_today,
                    title = "第 ${rendered.week} 周暂无排课",
                    description = "可左右滑动切换周次，或在设置中开启「显示非本周课程」查看整学期排课。",
                    actionLabel = if (rendered.week != homeWeek) "回到第 $homeWeek 周" else null,
                    onAction = if (rendered.week != homeWeek) onJumpToday else null,
                )
            }
            return
        }

        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(gridScrollState)
                .padding(horizontal = UjsSpacing.sm)
                .padding(bottom = UjsSpacing.lg),
        ) {
            // Period gutter
            Column(modifier = Modifier.width(gutterWidth)) {
                for (period in 1..visiblePeriods) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(rowHeight),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            text = "$period",
                            style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = UjsClassSchedule.periodStartLabel(period, gutterMonth),
                            style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            // Day columns
            rendered.days.forEach { dayColumn ->
                TimetableDayColumn(
                    dayColumn = dayColumn,
                    visiblePeriods = visiblePeriods,
                    rowHeight = rowHeight,
                    showClockTime = displayPrefs.showClockTimeOnGrid,
                    ongoingItem = ongoingItem,
                    currentMinuteOfDay = currentMinuteOfDay,
                    onItemClick = onItemClick,
                    onOverlapClick = onOverlapClick,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun TimetableDayColumn(
    dayColumn: RenderedDayColumn,
    visiblePeriods: Int,
    rowHeight: Dp,
    showClockTime: Boolean,
    ongoingItem: RenderedCourseItem?,
    currentMinuteOfDay: Int,
    onItemClick: (RenderedCourseItem) -> Unit,
    onOverlapClick: (List<RenderedCourseItem>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantic = LocalUjsSemanticColors.current
    val tones = semantic.courseTones
    val isToday = dayColumn.header.isToday
    val timeIndicatorY = remember(isToday, currentMinuteOfDay, visiblePeriods, rowHeight, dayColumn.header.month) {
        if (!isToday) null else computeCurrentTimeOffsetY(currentMinuteOfDay, visiblePeriods, rowHeight, dayColumn.header.month)
    }

    Box(
        modifier = modifier
            .height(rowHeight * visiblePeriods)
            .background(
                if (isToday) {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.12f)
                } else {
                    Color.Transparent
                },
            ),
    ) {
        // Horizontal period dividers with stronger morning/afternoon/evening breaks
        for (idx in 0 until visiblePeriods) {
            val isSessionBreak = idx == 4 || idx == 8
            HorizontalDivider(
                modifier = Modifier.offset(y = rowHeight * idx),
                thickness = if (isSessionBreak) 1.dp else 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(
                    alpha = if (isSessionBreak) 0.65f else 0.30f,
                ),
            )
        }

        dayColumn.slots.forEach { slot ->
            val clampedLast = slot.lastPeriod.coerceAtMost(visiblePeriods)
            if (slot.firstPeriod <= visiblePeriods && clampedLast >= slot.firstPeriod) {
                val span = (clampedLast - slot.firstPeriod + 1).coerceAtLeast(1)
                val topOffset = rowHeight * (slot.firstPeriod - 1)
                val primary = slot.primary
                val isGhost = primary.kind == CourseSlotKind.GHOST
                val isCancelled = primary.kind == CourseSlotKind.CANCELLED
                val isExam = primary.kind == CourseSlotKind.EXAM
                val isOngoing = isToday &&
                    (primary.kind == CourseSlotKind.ACTIVE || isExam) &&
                    ongoingItem != null &&
                    primary.origin == ongoingItem.origin &&
                    primary.course.courseId == ongoingItem.course.courseId &&
                    primary.course.firstPeriod == ongoingItem.course.firstPeriod &&
                    primary.course.weekday == ongoingItem.course.weekday
                val tone = tones[primary.toneIndex.coerceIn(0, tones.lastIndex)]
                val containerColor = when {
                    isExam -> semantic.examContainer
                    isCancelled || isGhost -> MaterialTheme.colorScheme.surfaceContainerHigh
                    primary.isPassedToday -> MaterialTheme.colorScheme.surfaceContainer
                    else -> tone.container
                }
                val contentColor = when {
                    isExam -> semantic.onExamContainer
                    isCancelled || isGhost || primary.isPassedToday -> MaterialTheme.colorScheme.onSurfaceVariant
                    else -> tone.onContainer
                }
                val ghostOutline = MaterialTheme.colorScheme.outlineVariant

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .offset(y = topOffset)
                        .height(rowHeight * span)
                        .padding(start = UjsSpacing.xs, bottom = UjsSpacing.xs),
                ) {
                    Surface(
                        color = containerColor,
                        contentColor = contentColor,
                        border = when {
                            isOngoing -> BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
                            isExam -> BorderStroke(1.dp, semantic.onExamContainer.copy(alpha = 0.35f))
                            else -> null
                        },
                        shape = UjsRadius.smallShape,
                        modifier = Modifier
                            .fillMaxSize()
                            .then(
                                if (isGhost || isCancelled) {
                                    Modifier.drawBehind {
                                        drawRoundRect(
                                            color = ghostOutline,
                                            cornerRadius = CornerRadius(UjsRadius.small.toPx()),
                                            style = Stroke(
                                                width = 1.dp.toPx(),
                                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)),
                                            ),
                                        )
                                    }
                                } else {
                                    Modifier
                                },
                            )
                            .semantics {
                                contentDescription = slot.items.joinToString("；") { item ->
                                    listOfNotNull(item.course.title, item.course.room, item.clockSlot?.startText,
                                        item.staggerBadge, item.note).joinToString("，")
                                }
                            }
                            .clickable {
                                if (slot.items.size == 1) {
                                    onItemClick(primary)
                                } else {
                                    onOverlapClick(slot.items)
                                }
                            },
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(UjsSpacing.xs),
                        ) {
                            Column(
                                modifier = Modifier.fillMaxSize(),
                                verticalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                                    val cellTitle = when {
                                        isExam -> "[考] ${primary.displayTitle}"
                                        isCancelled -> "[停] ${primary.displayTitle}"
                                        isGhost -> "[非本周] ${primary.displayTitle}"
                                        primary.isRescheduled -> "[调] ${primary.displayTitle}"
                                        else -> primary.displayTitle
                                    }
                                    Text(
                                        text = cellTitle,
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            textDecoration = if (isCancelled) {
                                                TextDecoration.LineThrough
                                            } else {
                                                TextDecoration.None
                                            },
                                        ),
                                        fontWeight = if (isGhost || isCancelled) FontWeight.Normal else FontWeight.SemiBold,
                                        maxLines = if (span >= 2) 3 else 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val secondaryLine = primary.course.room
                                    if (secondaryLine.isNotBlank()) {
                                        Text(
                                            text = secondaryLine,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = contentColor,
                                            maxLines = if (span >= 2) 2 else 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }

                                // Keep the existing opt-in staggered bell display; notes live in the detail sheet.
                                if (showClockTime && primary.clockSlot != null && (span >= 2 || primary.staggerBadge != null || isExam)) {
                                    val timeLabel = buildString {
                                        append(primary.clockSlot!!.startText)
                                        primary.staggerBadge?.let { append(" "); append(it) }
                                    }
                                    Text(
                                        text = timeLabel,
                                        style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                                        fontWeight = if (primary.staggerBadge != null || isExam) FontWeight.SemiBold else FontWeight.Normal,
                                        color = contentColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Clip,
                                    )
                                }
                            }

                            if (slot.items.size > 1) {
                                Surface(
                                    color = if (isGhost || isCancelled) {
                                        MaterialTheme.colorScheme.surfaceContainerHigh
                                    } else {
                                        contentColor.copy(alpha = 0.16f)
                                    },
                                    shape = UjsRadius.smallShape,
                                    modifier = Modifier.align(Alignment.BottomEnd),
                                ) {
                                    Text(
                                        text = "+${slot.items.size - 1}",
                                        style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                                        modifier = Modifier.padding(horizontal = UjsSpacing.xs),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Current time horizontal indicator line on today's column
        if (timeIndicatorY != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .offset(y = timeIndicatorY - UjsSpacing.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(UjsSpacing.sm)
                        .background(semantic.currentTimeIndicator, CircleShape),
                )
                HorizontalDivider(
                    thickness = 2.dp,
                    color = semantic.currentTimeIndicator,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
internal fun WeekControlBar(
    selectedWeek: Int,
    homeWeek: Int,
    inTerm: Boolean,
    onOpenPicker: () -> Unit,
    onEvent: (AcademicUiEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = UjsRadius.capsuleShape, modifier = modifier) {
        Row(Modifier.padding(horizontal = UjsSpacing.xs), verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                onClick = { onEvent(AcademicUiEvent.SelectWeek(selectedWeek - 1)) },
                enabled = selectedWeek > 1,
                modifier = Modifier.size(UjsTouchTarget.minimum),
            ) { Icon(painterResource(R.drawable.ic_chevron_left), stringResource(R.string.cd_previous_week)) }
            TextButton(onClick = onOpenPicker, modifier = Modifier.weight(1f, fill = false)
                .defaultMinSize(minHeight = UjsTouchTarget.minimum)) {
                val prefix = if (inTerm && selectedWeek == homeWeek) "本周 · " else ""
                Text("${prefix}第 $selectedWeek 周", style = MaterialTheme.typography.labelLarge.tabularNumbers(), maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
            IconButton(
                onClick = { onEvent(AcademicUiEvent.SelectWeek(selectedWeek + 1)) },
                enabled = selectedWeek < 30,
                modifier = Modifier.size(UjsTouchTarget.minimum),
            ) { Icon(painterResource(R.drawable.ic_chevron_right), stringResource(R.string.cd_next_week)) }
            if (selectedWeek != homeWeek) {
                FilledTonalButton(
                    onClick = { onEvent(AcademicUiEvent.JumpToToday) },
                    contentPadding = PaddingValues(horizontal = UjsSpacing.md),
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text(if (inTerm) "回到今天" else "回第 $homeWeek 周", style = MaterialTheme.typography.labelLarge.tabularNumbers())
                }
            }
        }
    }
}


private fun computeCurrentTimeOffsetY(
    minuteOfDay: Int,
    visiblePeriods: Int,
    rowHeight: Dp,
    month: Int,
): Dp? {
    val slots = (1..visiblePeriods).mapNotNull { period ->
        UjsClassSchedule.slotForCourse(period, 1, "", month)?.let { period to it }
    }
    if (slots.isEmpty()) return null
    val firstStart = slots.first().second.startMinuteOfDay
    val lastEnd = slots.last().second.endMinuteOfDay
    if (minuteOfDay < firstStart || minuteOfDay > lastEnd) return null

    for ((index, pair) in slots.withIndex()) {
        val (period, slot) = pair
        if (minuteOfDay in slot.startMinuteOfDay..slot.endMinuteOfDay) {
            val duration = (slot.endMinuteOfDay - slot.startMinuteOfDay).coerceAtLeast(1)
            val fraction = (minuteOfDay - slot.startMinuteOfDay).toFloat() / duration.toFloat()
            return rowHeight * ((period - 1) + fraction)
        }
        val next = slots.getOrNull(index + 1)
        if (next != null && minuteOfDay > slot.endMinuteOfDay && minuteOfDay < next.second.startMinuteOfDay) {
            return rowHeight * period
        }
    }
    return null
}
