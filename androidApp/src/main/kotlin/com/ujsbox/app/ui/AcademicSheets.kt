package com.ujsbox.app.ui

import android.Manifest
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SheetValue
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ujsbox.app.AcademicAlarms
import com.ujsbox.app.AlarmIssue
import com.ujsbox.app.R
import com.ujsbox.app.widget.TodayTimetableWidgetReceiver
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.feature.academic.AcademicTerm
import com.ujsbox.feature.academic.AcademicUiEvent
import com.ujsbox.feature.academic.CalendarCalibrationState
import com.ujsbox.feature.academic.CalendarSource
import com.ujsbox.feature.academic.CalendarWeekStatus
import com.ujsbox.feature.academic.CourseBlockSummary
import com.ujsbox.feature.academic.CourseReminderSettings
import com.ujsbox.feature.academic.CourseSlotKind
import com.ujsbox.feature.academic.CourseTransitionHint
import com.ujsbox.feature.academic.EveningDisplayMode
import com.ujsbox.feature.academic.RenderedCourseItem
import com.ujsbox.feature.academic.TimetableDisplayPrefs
import com.ujsbox.feature.academic.TimetableGridDensity
import com.ujsbox.feature.academic.UjsClassSchedule
import com.ujsbox.feature.academic.WeekendDisplayMode
import kotlin.math.abs
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CourseDetailSheet(
    course: CourseBlockSummary,
    selectedWeek: Int,
    allCourses: List<CourseBlockSummary>,
    currentMonth: Int,
    onDismiss: () -> Unit,
) {
    val semantic = LocalUjsSemanticColors.current
    val slot = remember(course, currentMonth) {
        UjsClassSchedule.slotForCourse(course.firstPeriod, course.periodCount, course.room, currentMonth)
    }
    val staggerExplanation = remember(course, currentMonth) {
        UjsClassSchedule.staggerExplanation(course.firstPeriod, course.periodCount, course.room, currentMonth)
    }
    val staggerBadge = remember(course) {
        UjsClassSchedule.staggerBadge(course.firstPeriod, course.room)
    }
    val isActiveThisWeek = course.weeks.isEmpty() || selectedWeek in course.weeks
    val creditText = remember(course.credit) { formatCreditText(course.credit) }
    val transitions = remember(course, selectedWeek, allCourses, currentMonth) {
        findCourseTransitions(course, selectedWeek, allCourses, currentMonth)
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
                    text = course.title,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                ) {
                    DetailTagChip(
                        text = if (isActiveThisWeek) "第 $selectedWeek 周上课" else "第 $selectedWeek 周无课",
                        highlighted = isActiveThisWeek,
                    )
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
                    DetailInfoRow(label = "上课地点", value = course.room.ifBlank { "地点待定" })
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
                    if (course.weeksLabel.isNotBlank()) {
                        DetailInfoRow(label = "教学周次", value = course.weeksLabel, tabular = true)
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

            if (course.weeks.isNotEmpty()) {
                CourseWeeksDistributionCard(
                    activeWeeks = course.weeks,
                    selectedWeek = selectedWeek,
                )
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

@Composable
private fun CourseWeeksDistributionCard(
    activeWeeks: List<Int>,
    selectedWeek: Int,
) {
    val activeSet = remember(activeWeeks) { activeWeeks.toSet() }
    val totalCells = remember(activeWeeks) { maxOf(20, activeWeeks.maxOrNull() ?: 20).coerceAtMost(30) }
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = UjsRadius.cardShape,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(UjsSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        ) {
            Text(
                text = "学期周次分布（共 ${activeSet.size} 周）",
                style = MaterialTheme.typography.labelLarge.tabularNumbers(),
                color = MaterialTheme.colorScheme.onSurface,
            )
            val rows = (1..totalCells).chunked(10)
            rows.forEach { rowWeeks ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                ) {
                    rowWeeks.forEach { w ->
                        val active = w in activeSet
                        val isViewing = w == selectedWeek
                        Surface(
                            color = when {
                                active && isViewing -> MaterialTheme.colorScheme.primary
                                active -> MaterialTheme.colorScheme.primaryContainer
                                else -> MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            contentColor = when {
                                active && isViewing -> MaterialTheme.colorScheme.onPrimary
                                active -> MaterialTheme.colorScheme.onPrimaryContainer
                                else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                            },
                            border = if (!active && isViewing) {
                                BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
                            } else {
                                null
                            },
                            shape = UjsRadius.smallShape,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                text = "$w",
                                style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(vertical = UjsSpacing.xs),
                            )
                        }
                    }
                    repeat(10 - rowWeeks.size) {
                        Box(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailTagChip(
    text: String,
    highlighted: Boolean,
) {
    Surface(
        color = if (highlighted) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        contentColor = if (highlighted) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        shape = UjsRadius.capsuleShape,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium.tabularNumbers(),
            modifier = Modifier.padding(horizontal = UjsSpacing.md, vertical = UjsSpacing.xs),
        )
    }
}

@Composable
private fun DetailInfoRow(
    label: String,
    value: String,
    tabular: Boolean = false,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(end = UjsSpacing.md),
        )
        Text(
            text = value,
            style = if (tabular) {
                MaterialTheme.typography.bodyMedium.tabularNumbers()
            } else {
                MaterialTheme.typography.bodyMedium
            },
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OverlappingCoursesSheet(
    items: List<RenderedCourseItem>,
    onSelect: (CourseBlockSummary) -> Unit,
    onDismiss: () -> Unit,
) {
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
                text = "该时段有多门课程（${items.size}）",
                style = MaterialTheme.typography.titleMedium.tabularNumbers(),
                color = MaterialTheme.colorScheme.onSurface,
            )
            HorizontalDivider(modifier = Modifier.padding(vertical = UjsSpacing.xs))
            items.forEach { item ->
                val course = item.course
                val isGhost = item.kind == CourseSlotKind.GHOST
                val creditText = formatCreditText(course.credit)
                Surface(
                    onClick = { onSelect(course) },
                    color = if (isGhost) {
                        MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.7f)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainer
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
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Surface(
                                color = if (isGhost) {
                                    MaterialTheme.colorScheme.surfaceContainerHighest
                                } else {
                                    MaterialTheme.colorScheme.primaryContainer
                                },
                                contentColor = if (isGhost) {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                } else {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                },
                                shape = UjsRadius.smallShape,
                                modifier = Modifier.padding(start = UjsSpacing.sm),
                            ) {
                                Text(
                                    text = if (isGhost) "非本周" else "本周",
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
                                creditText?.let { "$it 学分" },
                                course.weeksLabel.takeIf { it.isNotBlank() },
                            ).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WeekPickerAndCalendarSheet(
    selectedWeek: Int,
    currentRealWeek: Int?,
    calendarState: CalendarCalibrationState?,
    selectedTerm: AcademicTerm,
    termOptions: List<AcademicTerm>,
    onSelectWeek: (Int) -> Unit,
    onJumpToday: () -> Unit,
    onSelectTerm: (AcademicTerm) -> Unit,
    onCalibrateCurrentWeek: (Int) -> Unit,
    onSetStartMonday: (String) -> Unit,
    onResetCalendar: () -> Unit,
    onDismiss: () -> Unit,
) {
    val totalWeeks = (calendarState?.totalWeeks ?: 20).coerceIn(20, 30)
    var showExtendedWeeks by remember(selectedWeek) { mutableStateOf(selectedWeek > totalWeeks) }
    val weekCount = if (showExtendedWeeks) 30 else totalWeeks
    var calibrateWeekDraft by remember(currentRealWeek, selectedWeek) {
        mutableIntStateOf((currentRealWeek ?: selectedWeek).coerceIn(1, 30))
    }
    var startDateDraft by remember(calendarState?.firstMondayIso) {
        mutableStateOf(calendarState?.firstMondayIso.orEmpty())
    }
    var showAdvancedCalibration by remember { mutableStateOf(false) }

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
                .imePadding()
                .padding(horizontal = UjsSpacing.xl)
                .padding(bottom = UjsSpacing.xxl),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.lg),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                    Text(
                        text = "切换周次与校历",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = calendarStatusSummary(calendarState),
                        style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                FilledTonalButton(
                    onClick = {
                        onJumpToday()
                        onDismiss()
                    },
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text(
                        text = currentRealWeek?.let { "回第 $it 周" } ?: "回到推荐周",
                        style = MaterialTheme.typography.labelLarge.tabularNumbers(),
                    )
                }
            }

            // 5-column week picker grid
            Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
                (1..weekCount).chunked(5).forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                    ) {
                        row.forEach { w ->
                            val isSelected = w == selectedWeek
                            val isReal = w == currentRealWeek
                            Surface(
                                onClick = {
                                    onSelectWeek(w)
                                    onDismiss()
                                },
                                color = when {
                                    isSelected -> MaterialTheme.colorScheme.primary
                                    isReal -> MaterialTheme.colorScheme.primaryContainer
                                    else -> MaterialTheme.colorScheme.surfaceContainer
                                },
                                contentColor = when {
                                    isSelected -> MaterialTheme.colorScheme.onPrimary
                                    isReal -> MaterialTheme.colorScheme.onPrimaryContainer
                                    else -> MaterialTheme.colorScheme.onSurface
                                },
                                shape = UjsRadius.cardShape,
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                            ) {
                                Column(
                                    modifier = Modifier.padding(vertical = UjsSpacing.sm),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center,
                                ) {
                                    Text(
                                        text = "第 $w 周",
                                        style = MaterialTheme.typography.labelLarge.tabularNumbers(),
                                    )
                                    if (isReal) {
                                        Text(
                                            text = "本周",
                                            style = MaterialTheme.typography.labelSmall,
                                        )
                                    }
                                }
                            }
                        }
                        repeat(5 - row.size) {
                            Box(modifier = Modifier.weight(1f))
                        }
                    }
                }
                if (!showExtendedWeeks && totalWeeks < 30) {
                    TextButton(
                        onClick = { showExtendedWeeks = true },
                        modifier = Modifier
                            .align(Alignment.End)
                            .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text("展开第 ${totalWeeks + 1}–30 周", style = MaterialTheme.typography.labelMedium.tabularNumbers())
                    }
                }
            }

            HorizontalDivider()

            // Term selector
            Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
                Text(
                    text = "学年学期",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                ) {
                    termOptions.forEach { option ->
                        val active = option == selectedTerm
                        Surface(
                            onClick = {
                                onSelectTerm(option)
                                onDismiss()
                            },
                            color = if (active) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceContainer
                            },
                            contentColor = if (active) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            shape = UjsRadius.capsuleShape,
                            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(horizontal = UjsSpacing.md, vertical = UjsSpacing.sm),
                            ) {
                                Text(
                                    text = option.displayLabel,
                                    style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                                )
                            }
                        }
                    }
                }
            }

            HorizontalDivider()

            // Calendar Calibration Section
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = UjsRadius.cardShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(UjsSpacing.lg),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                        ) {
                            Text(
                                text = "校历校准",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "第 1 周周一：${calendarState?.firstMondayIso ?: "待确定"} · ${calendarSourceLabel(calendarState?.source)}",
                                style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (calendarState?.source == CalendarSource.USER_CALIBRATED) {
                            TextButton(
                                onClick = onResetCalendar,
                                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                            ) {
                                Text("恢复默认")
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "设今天所在周为",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = { calibrateWeekDraft = (calibrateWeekDraft - 1).coerceAtLeast(1) },
                                modifier = Modifier.defaultMinSize(
                                    minWidth = UjsTouchTarget.minimum,
                                    minHeight = UjsTouchTarget.minimum,
                                ),
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_chevron_left),
                                    contentDescription = "减少周次",
                                )
                            }
                            Text(
                                text = "第 $calibrateWeekDraft 周",
                                style = MaterialTheme.typography.titleSmall.tabularNumbers(),
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            IconButton(
                                onClick = { calibrateWeekDraft = (calibrateWeekDraft + 1).coerceAtMost(30) },
                                modifier = Modifier.defaultMinSize(
                                    minWidth = UjsTouchTarget.minimum,
                                    minHeight = UjsTouchTarget.minimum,
                                ),
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_chevron_right),
                                    contentDescription = "增加周次",
                                )
                            }
                            Button(
                                onClick = {
                                    onCalibrateCurrentWeek(calibrateWeekDraft)
                                    onDismiss()
                                },
                                shape = UjsRadius.capsuleShape,
                                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                            ) {
                                Text("应用")
                            }
                        }
                    }

                    TextButton(
                        onClick = { showAdvancedCalibration = !showAdvancedCalibration },
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text(if (showAdvancedCalibration) "收起按日期校准" else "直接输入开学首周一日期")
                    }

                    if (showAdvancedCalibration) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedTextField(
                                value = startDateDraft,
                                onValueChange = { startDateDraft = it },
                                label = { Text("YYYY-MM-DD") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedButton(
                                onClick = { onSetStartMonday(startDateDraft.trim()) },
                                shape = UjsRadius.capsuleShape,
                                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                            ) {
                                Text("保存")
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TimetableSettingsSheet(
    prefs: TimetableDisplayPrefs,
    reminderSettings: CourseReminderSettings,
    scheduledAlertCount: Int?,
    alarms: AcademicAlarms,
    onUpdatePrefs: (TimetableDisplayPrefs) -> Unit,
    onUpdateReminderSettings: (CourseReminderSettings) -> Unit,
    onRetryReminders: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    val context = LocalContext.current
    val alarmIssue by alarms.issue.collectAsStateWithLifecycle()
    var notificationsBlocked by remember { mutableStateOf(false) }
    var showExactHint by remember { mutableStateOf(false) }
    var settingsFeedback by remember { mutableStateOf<String?>(null) }
    var pendingReminderUpdate by remember { mutableStateOf<CourseReminderSettings?>(null) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val pending = pendingReminderUpdate
        pendingReminderUpdate = null
        if (granted) {
            notificationsBlocked = !alarms.canNotify()
            if (pending != null) onUpdateReminderSettings(pending)
        } else {
            notificationsBlocked = true
            settingsFeedback = "未授予通知权限，课前提醒无法送达。可在系统设置中随时开启。"
        }
    }

    fun applyReminderChange(next: CourseReminderSettings) {
        settingsFeedback = null
        val turningOn = (next.enabled && !reminderSettings.enabled) ||
            (next.eveningDigestEnabled && !reminderSettings.eveningDigestEnabled)
        if (turningOn && alarms.needsPermission()) {
            pendingReminderUpdate = next
            try {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } catch (_: RuntimeException) {
                pendingReminderUpdate = null
                notificationsBlocked = true
                settingsFeedback = "无法拉起通知权限弹窗，请前往系统设置开启通知。"
            }
            return
        }
        if (turningOn && !alarms.canNotify()) {
            notificationsBlocked = true
        }
        onUpdateReminderSettings(next)
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val canNotifyNow = alarms.canNotify()
        notificationsBlocked = (reminderSettings.enabled || reminderSettings.eveningDigestEnabled) && !canNotifyNow
        if (canNotifyNow && alarmIssue == AlarmIssue.NotificationsOff) {
            onRetryReminders()
        }
        showExactHint = runCatching { !alarms.canScheduleExact() }.getOrDefault(false)
    }

    val pinSupported = remember(context) {
        runCatching {
            AppWidgetManager.getInstance(context)?.isRequestPinAppWidgetSupported == true
        }.getOrDefault(false)
    }
    val remindersActive = reminderSettings.enabled || reminderSettings.eveningDigestEnabled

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
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.lg),
        ) {
            Text(
                text = "课表显示与提醒设置",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )

            SettingsSwitchRow(
                title = "显示非本周课程（幽灵态）",
                description = "用低饱和虚线框标出其他周次的排课，方便一眼确认空余时段。",
                checked = prefs.showNonCurrentWeekCourses,
                onCheckedChange = { onUpdatePrefs(prefs.copy(showNonCurrentWeekCourses = it)) },
            )

            SettingsSwitchRow(
                title = "格子内显示江大精准开课时间",
                description = "直接展示错峰后的实际开课时间（如三山楼 10:20、三江楼 10:10）。",
                checked = prefs.showClockTimeOnGrid,
                onCheckedChange = { onUpdatePrefs(prefs.copy(showClockTimeOnGrid = it)) },
            )

            SettingsSegmentedRow(
                title = "网格行高密度",
                options = listOf(
                    TimetableGridDensity.COMPACT to "紧凑",
                    TimetableGridDensity.STANDARD to "标准",
                    TimetableGridDensity.COMFORTABLE to "舒适",
                ),
                selected = prefs.gridDensity,
                onSelect = { onUpdatePrefs(prefs.copy(gridDensity = it)) },
            )

            SettingsSegmentedRow(
                title = "周末列显示",
                options = listOf(
                    WeekendDisplayMode.AUTO to "智能",
                    WeekendDisplayMode.ALWAYS_SHOW to "始终",
                    WeekendDisplayMode.HIDE_EMPTY to "无课隐藏",
                ),
                selected = prefs.weekendDisplayMode,
                onSelect = { onUpdatePrefs(prefs.copy(weekendDisplayMode = it)) },
            )

            SettingsSegmentedRow(
                title = "晚间节次（第 9–11 节）",
                options = listOf(
                    EveningDisplayMode.AUTO to "智能",
                    EveningDisplayMode.ALWAYS_SHOW to "始终",
                    EveningDisplayMode.HIDE_EMPTY to "无课隐藏",
                ),
                selected = prefs.eveningDisplayMode,
                onSelect = { onUpdatePrefs(prefs.copy(eveningDisplayMode = it)) },
            )

            HorizontalDivider()

            Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.md)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "智能课前提醒",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (remindersActive && scheduledAlertCount != null) {
                        Text(
                            text = "已排 $scheduledAlertCount 条",
                            style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }

                SettingsSwitchRow(
                    title = "课前自动提醒",
                    description = "按江大各教学楼错峰开课时间与调休规则提前推送，附带教室与跨楼提示。",
                    checked = reminderSettings.enabled,
                    onCheckedChange = { enabled ->
                        applyReminderChange(reminderSettings.copy(enabled = enabled))
                    },
                )

                if (reminderSettings.enabled) {
                    SettingsSegmentedRow(
                        title = "课前提前量",
                        options = listOf(
                            10 to "10分",
                            15 to "15分",
                            20 to "20分",
                            30 to "30分",
                        ),
                        selected = reminderSettings.leadMinutes,
                        onSelect = { minutes ->
                            applyReminderChange(reminderSettings.copy(leadMinutes = minutes))
                        },
                    )

                    SettingsSwitchRow(
                        title = "仅提醒当日第一节课",
                        description = "适合早八防睡过，后续连堂课程不再重复打扰。",
                        checked = reminderSettings.onlyFirstClassOfDay,
                        onCheckedChange = { onlyFirst ->
                            applyReminderChange(reminderSettings.copy(onlyFirstClassOfDay = onlyFirst))
                        },
                    )
                }

                SettingsSwitchRow(
                    title = "晚间明日课表预告",
                    description = "次日有课时在指定整点推送首节时间与教室，方便提前准备。",
                    checked = reminderSettings.eveningDigestEnabled,
                    onCheckedChange = { enabled ->
                        applyReminderChange(reminderSettings.copy(eveningDigestEnabled = enabled))
                    },
                )

                if (reminderSettings.eveningDigestEnabled) {
                    SettingsSegmentedRow(
                        title = "晚间预告时间",
                        options = listOf(
                            20 to "20:00",
                            21 to "21:00",
                            22 to "22:00",
                        ),
                        selected = reminderSettings.eveningDigestHour,
                        onSelect = { hour ->
                            applyReminderChange(reminderSettings.copy(eveningDigestHour = hour))
                        },
                    )
                }

                if (notificationsBlocked || alarmIssue == AlarmIssue.NotificationsOff) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = UjsRadius.cardShape,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = UjsSpacing.md, vertical = UjsSpacing.sm),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                        ) {
                            Text(
                                text = "系统通知未开启，课表提醒无法送达。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = {
                                    runCatching { context.startActivity(alarms.notificationSettings()) }
                                        .onFailure { settingsFeedback = "请在系统设置 → 应用 → 通知中允许 UJS Box。" }
                                },
                                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                            ) {
                                Text("去设置")
                            }
                        }
                    }
                } else if (alarmIssue == AlarmIssue.SchedulingFailed) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = UjsRadius.cardShape,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = UjsSpacing.md, vertical = UjsSpacing.sm),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                        ) {
                            Text(
                                text = "部分系统提醒未能排入队列，可点击重试。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = onRetryReminders,
                                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                            ) {
                                Text("重试")
                            }
                        }
                    }
                }

                if (remindersActive && showExactHint) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = UjsRadius.cardShape,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = UjsSpacing.md, vertical = UjsSpacing.sm),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                        ) {
                            Text(
                                text = "系统省电可能推迟普通提醒；允许「闹钟和提醒」可让课前通知更准时。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = {
                                    runCatching { context.startActivity(alarms.exactAlarmSettings()) }
                                        .onFailure { settingsFeedback = "可在系统设置中搜索“闹钟和提醒”授权。" }
                                },
                                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                            ) {
                                Text("准时提醒")
                            }
                        }
                    }
                }

                settingsFeedback?.let { feedback ->
                    Text(
                        text = feedback,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            HorizontalDivider()

            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = UjsRadius.cardShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(UjsSpacing.lg),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                ) {
                    Text(
                        text = "桌面小组件（Material 3 动态取色）",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "支持 2×2 下节大字卡、4×2 今日清单与 4×4 全日时间轴，晚间结课后自动预告明日课程，长按桌面即可调整尺寸。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (pinSupported) {
                        FilledTonalButton(
                            onClick = {
                                val manager = AppWidgetManager.getInstance(context)
                                val provider = ComponentName(context, TodayTimetableWidgetReceiver::class.java)
                                val requested = runCatching {
                                    manager.requestPinAppWidget(provider, null, null)
                                }.getOrDefault(false)
                                settingsFeedback = if (requested) {
                                    "已向系统桌面发起添加请求。"
                                } else {
                                    "当前桌面不支持快捷添加，请长按桌面空白处选择「小组件 → UJS Box 课表」。"
                                }
                            },
                            shape = UjsRadius.capsuleShape,
                            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Text("一键添加到桌面")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = UjsRadius.cardShape,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
                .defaultMinSize(minHeight = UjsTouchTarget.minimum)
                .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = checked, onCheckedChange = null)
        }
    }
}

@Composable
private fun <T> SettingsSegmentedRow(
    title: String,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            options.forEachIndexed { index, (value, label) ->
                SegmentedButton(
                    selected = selected == value,
                    onClick = { onSelect(value) },
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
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

private fun findCourseTransitions(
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
