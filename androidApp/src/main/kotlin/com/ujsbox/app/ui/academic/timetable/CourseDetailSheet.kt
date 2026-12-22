package com.ujsbox.app.ui.academic.timetable

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import com.ujsbox.app.R
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.feature.academic.CourseBlockSummary
import com.ujsbox.feature.academic.CourseSlotKind
import com.ujsbox.feature.academic.CustomCourseEntry
import com.ujsbox.feature.academic.RenderedCourseItem
import com.ujsbox.feature.academic.RenderedItemOrigin
import com.ujsbox.feature.academic.TimetableOverlayStoreData
import com.ujsbox.feature.academic.UjsClassSchedule
import com.ujsbox.app.ui.academic.components.*
import com.ujsbox.app.ui.academic.editors.*
import com.ujsbox.app.ui.academic.grades.*
import com.ujsbox.app.ui.academic.reminders.*
import com.ujsbox.app.ui.academic.share.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CourseDetailSheet(
    item: RenderedCourseItem,
    selectedWeek: Int,
    allCourses: List<CourseBlockSummary>,
    overlay: TimetableOverlayStoreData,
    currentMonth: Int,
    onOpenSingleWeekOverride: (RenderedCourseItem, Int) -> Unit,
    onOpenStyleOverride: (RenderedCourseItem) -> Unit,
    onQuickUndoCancel: (RenderedCourseItem, Int) -> Unit,
    onClearAllOverrides: (String) -> Unit,
    onEditCustomCourse: (CustomCourseEntry) -> Unit,
    onDeleteCustomCourse: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val semantic = LocalUjsSemanticColors.current
    val course = item.course
    val targetWeek = item.effectiveSourceWeek ?: selectedWeek
    val customEntry = remember(item.customCourseId, overlay.customCourses) {
        item.customCourseId?.let { id -> overlay.customCourses.firstOrNull { it.id == id } }
    }
    val usesExactCustomClock = customEntry?.customStartMinute != null && customEntry.customEndMinute != null
    val slot = remember(item.clockSlot, course, currentMonth) {
        item.clockSlot ?: UjsClassSchedule.slotForCourse(course.firstPeriod, course.periodCount, course.room, currentMonth)
    }
    val staggerExplanation = remember(item.origin, usesExactCustomClock, course, currentMonth) {
        if (item.origin == RenderedItemOrigin.EXAM || usesExactCustomClock) {
            null
        } else {
            UjsClassSchedule.staggerExplanation(course.firstPeriod, course.periodCount, course.room, currentMonth)
        }
    }
    val staggerBadge = item.staggerBadge
    val isActiveThisWeek = item.kind == CourseSlotKind.ACTIVE || item.kind == CourseSlotKind.EXAM
    val creditText = remember(course.credit) { formatCreditText(course.credit) }
    val transitions = remember(item.origin, course, targetWeek, allCourses, currentMonth) {
        if (item.origin == RenderedItemOrigin.OFFICIAL && item.kind == CourseSlotKind.ACTIVE) {
            findCourseTransitions(course, targetWeek, allCourses, currentMonth)
        } else {
            emptyList()
        }
    }

    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = UjsRadius.sheetShape,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = UjsSpacing.xl)
                .padding(bottom = UjsSpacing.xxl),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
                Text(
                    text = if (item.origin == RenderedItemOrigin.EXAM) {
                        item.examItem?.courseName ?: course.title
                    } else {
                        course.title
                    },
                    style = MaterialTheme.typography.titleLarge.copy(
                        textDecoration = if (item.kind == CourseSlotKind.CANCELLED) {
                            TextDecoration.LineThrough
                        } else {
                            TextDecoration.None
                        },
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (item.origin == RenderedItemOrigin.OFFICIAL && item.originalTitle != course.title) {
                    Text(
                        text = "原教务课名：${item.originalTitle}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                ) {
                    when {
                        item.origin == RenderedItemOrigin.EXAM -> {
                            DetailTagChip(
                                text = "考试日程",
                                highlighted = true,
                                containerColor = semantic.examContainer,
                                contentColor = semantic.onExamContainer,
                            )
                        }
                        item.kind == CourseSlotKind.CANCELLED -> {
                            DetailTagChip(
                                text = "第 $targetWeek 周已停课",
                                highlighted = false,
                                containerColor = semantic.warningContainer,
                                contentColor = semantic.onWarningContainer,
                            )
                        }
                        item.origin == RenderedItemOrigin.CUSTOM -> {
                            DetailTagChip(
                                text = customEntry?.specificDateIso?.let { "单次日程 · $it" } ?: "自定义课程",
                                highlighted = true,
                            )
                        }
                        else -> {
                            DetailTagChip(
                                text = if (isActiveThisWeek) "第 $targetWeek 周上课" else "第 $targetWeek 周无课",
                                highlighted = isActiveThisWeek,
                            )
                        }
                    }
                    if (item.isRescheduled) {
                        DetailTagChip(
                            text = "已临时调课",
                            highlighted = true,
                            containerColor = semantic.warningContainer,
                            contentColor = semantic.onWarningContainer,
                        )
                    }
                    if (creditText != null) {
                        DetailTagChip(text = "$creditText 学分", highlighted = true)
                    }
                    if (staggerBadge != null) {
                        DetailTagChip(text = "错峰 $staggerBadge", highlighted = true)
                    }
                }
            }

            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = UjsRadius.cardShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(UjsSpacing.lg),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
                ) {
                    if (item.origin == RenderedItemOrigin.EXAM && item.examItem != null) {
                        val exam = item.examItem!!
                        DetailInfoRow(label = "考试时间", value = exam.examTimeText.ifBlank { "时间待定" }, tabular = true)
                        DetailInfoRow(label = "考试地点", value = exam.location.ifBlank { "地点待定" })
                        if (exam.seatNumber.isNotBlank()) {
                            DetailInfoRow(label = "座位号", value = exam.seatNumber, tabular = true)
                        }
                        if (exam.termLabel.isNotBlank()) {
                            DetailInfoRow(label = "所属学期", value = exam.termLabel, tabular = true)
                        }
                    } else {
                        DetailInfoRow(label = "上课地点", value = course.room.ifBlank { "地点待定" })
                        if (item.origin == RenderedItemOrigin.OFFICIAL &&
                            item.originalRoom.isNotBlank() &&
                            item.originalRoom != course.room
                        ) {
                            DetailInfoRow(label = "原教务教室", value = item.originalRoom)
                        }
                        val periodText = formatPeriodLabel(course.weekday, course.firstPeriod, course.periodCount)
                        val clockText = slot?.let { "${it.startText}–${it.endText}" }.orEmpty()
                        DetailInfoRow(
                            label = "上课时间",
                            value = if (clockText.isNotEmpty()) "$periodText · $clockText" else periodText,
                            tabular = true,
                        )
                        if (creditText != null) {
                            DetailInfoRow(label = "课程学分", value = "$creditText 学分", tabular = true)
                        }
                        if (course.teacher.isNotBlank()) {
                            DetailInfoRow(label = "授课教师", value = course.teacher)
                        }
                        val specificDate = customEntry?.specificDateIso
                        if (specificDate != null) {
                            DetailInfoRow(label = "日程日期", value = specificDate, tabular = true)
                        } else if (course.weeksLabel.isNotBlank()) {
                            DetailInfoRow(label = "教学周次", value = course.weeksLabel, tabular = true)
                        }
                    }
                }
            }

            item.note?.takeIf { it.isNotBlank() }?.let { noteText ->
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    shape = UjsRadius.cardShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(UjsSpacing.md),
                        verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                    ) {
                        Text(
                            text = if (item.origin == RenderedItemOrigin.EXAM) "考场座位" else "随堂备忘",
                            style = MaterialTheme.typography.labelLarge,
                        )
                        Text(
                            text = noteText,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }

            if (staggerExplanation != null) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    shape = UjsRadius.cardShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(UjsSpacing.md),
                        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_school),
                            contentDescription = null,
                            modifier = Modifier.size(UjsSpacing.xl),
                        )
                        Text(
                            text = staggerExplanation,
                            style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                        )
                    }
                }
            }

            if (transitions.isNotEmpty()) {
                Surface(
                    color = semantic.warningContainer,
                    contentColor = semantic.onWarningContainer,
                    shape = UjsRadius.cardShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(UjsSpacing.md),
                        verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                    ) {
                        Text(
                            text = "跨楼换乘提示",
                            style = MaterialTheme.typography.labelLarge,
                        )
                        transitions.forEach { line ->
                            Text(
                                text = line,
                                style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                            )
                        }
                    }
                }
            }

            if (course.weeks.isNotEmpty() && item.origin != RenderedItemOrigin.EXAM) {
                CourseWeeksDistributionCard(
                    activeWeeks = course.weeks,
                    selectedWeek = targetWeek,
                )
            }

            // Phase 3 quick edit actions by item origin
            when (item.origin) {
                RenderedItemOrigin.OFFICIAL -> {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = UjsRadius.cardShape,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(UjsSpacing.md),
                            verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                        ) {
                            Text(
                                text = "本地课表调整（刷新教务不丢失）",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            if (item.kind == CourseSlotKind.CANCELLED) {
                                Button(
                                    onClick = { onQuickUndoCancel(item, targetWeek) },
                                    shape = UjsRadius.capsuleShape,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                                ) {
                                    Text("一键撤销第 $targetWeek 周停课")
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                            ) {
                                FilledTonalButton(
                                    onClick = { onOpenSingleWeekOverride(item, targetWeek) },
                                    shape = UjsRadius.capsuleShape,
                                    modifier = Modifier
                                        .weight(1f)
                                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                                ) {
                                    Text("第 $targetWeek 周调课", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                OutlinedButton(
                                    onClick = { onOpenStyleOverride(item) },
                                    shape = UjsRadius.capsuleShape,
                                    modifier = Modifier
                                        .weight(1f)
                                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                                ) {
                                    Text("简称与配色", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            if (item.hasOverride && item.targetCourseKey != null) {
                                TextButton(
                                    onClick = { onClearAllOverrides(item.targetCourseKey!!) },
                                    colors = ButtonDefaults.textButtonColors(
                                        contentColor = MaterialTheme.colorScheme.error,
                                    ),
                                    modifier = Modifier
                                        .align(Alignment.End)
                                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                                ) {
                                    Text("恢复教务默认")
                                }
                            }
                        }
                    }
                }

                RenderedItemOrigin.CUSTOM -> {
                    if (customEntry != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                        ) {
                            OutlinedButton(
                                onClick = { onDeleteCustomCourse(customEntry.id) },
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = MaterialTheme.colorScheme.error,
                                ),
                                shape = UjsRadius.capsuleShape,
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                            ) {
                                Text("删除日程")
                            }
                            FilledTonalButton(
                                onClick = { onEditCustomCourse(customEntry) },
                                shape = UjsRadius.capsuleShape,
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                            ) {
                                Text("编辑日程")
                            }
                        }
                    }
                }

                RenderedItemOrigin.EXAM -> {
                    Text(
                        text = "考试日程由教务考试安排自动投影；如需在课表中隐藏，可在课表设置中关闭「叠加显示考试日程」。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .align(Alignment.End)
                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text("关闭")
            }
        }
    }
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OverlappingCoursesSheet(
    items: List<RenderedCourseItem>,
    onSelect: (RenderedCourseItem) -> Unit,
    onDismiss: () -> Unit,
) {
    val semantic = LocalUjsSemanticColors.current
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = UjsRadius.sheetShape,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = UjsSpacing.xl)
                .padding(bottom = UjsSpacing.xxl),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        ) {
            Text(
                text = "该时段有多项日程（${items.size}）",
                style = MaterialTheme.typography.titleMedium.tabularNumbers(),
                color = MaterialTheme.colorScheme.onSurface,
            )
            HorizontalDivider(modifier = Modifier.padding(vertical = UjsSpacing.xs))
            items.forEach { item ->
                val course = item.course
                val isGhost = item.kind == CourseSlotKind.GHOST
                val isCancelled = item.kind == CourseSlotKind.CANCELLED
                val isExam = item.kind == CourseSlotKind.EXAM
                val creditText = formatCreditText(course.credit)
                Surface(
                    onClick = { onSelect(item) },
                    color = when {
                        isExam -> semantic.examContainer
                        isGhost || isCancelled -> MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.7f)
                        else -> MaterialTheme.colorScheme.surfaceContainer
                    },
                    shape = UjsRadius.cardShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Column(
                        modifier = Modifier.padding(UjsSpacing.md),
                        verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = course.title,
                                style = MaterialTheme.typography.titleSmall.copy(
                                    textDecoration = if (isCancelled) TextDecoration.LineThrough else TextDecoration.None,
                                ),
                                color = if (isExam) semantic.onExamContainer else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            val badgeLabel = when {
                                isExam -> "考试"
                                isCancelled -> "已停课"
                                isGhost -> "非本周"
                                item.origin == RenderedItemOrigin.CUSTOM -> "自定义"
                                item.isRescheduled -> "已调课"
                                else -> "本周"
                            }
                            Surface(
                                color = when {
                                    isExam -> semantic.onExamContainer.copy(alpha = 0.14f)
                                    isCancelled -> semantic.warningContainer
                                    isGhost -> MaterialTheme.colorScheme.surfaceContainerHighest
                                    else -> MaterialTheme.colorScheme.primaryContainer
                                },
                                contentColor = when {
                                    isExam -> semantic.onExamContainer
                                    isCancelled -> semantic.onWarningContainer
                                    isGhost -> MaterialTheme.colorScheme.onSurfaceVariant
                                    else -> MaterialTheme.colorScheme.onPrimaryContainer
                                },
                                shape = UjsRadius.smallShape,
                                modifier = Modifier.padding(start = UjsSpacing.sm),
                            ) {
                                Text(
                                    text = badgeLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = UjsSpacing.sm, vertical = UjsSpacing.xs),
                                )
                            }
                        }
                        Text(
                            text = listOfNotNull(
                                course.room.ifBlank { "地点待定" },
                                item.clockSlot?.let { "${it.startText}–${it.endText}" },
                                item.staggerBadge?.let { "错峰 $it" },
                                item.note?.takeIf { it.isNotBlank() },
                                creditText?.let { "$it 学分" },
                                course.weeksLabel.takeIf { it.isNotBlank() },
                            ).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                            color = if (isExam) semantic.onExamContainer.copy(alpha = 0.84f) else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
