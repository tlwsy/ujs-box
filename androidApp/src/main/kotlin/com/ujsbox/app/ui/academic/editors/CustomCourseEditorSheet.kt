package com.ujsbox.app.ui.academic.editors

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.feature.academic.CourseBlockSummary
import com.ujsbox.feature.academic.CustomCourseEntry
import com.ujsbox.feature.academic.TermCalendarConfig
import com.ujsbox.feature.academic.TimetableMerger
import com.ujsbox.feature.academic.TimetableOverlayStoreData
import com.ujsbox.feature.academic.UjsClassSchedule
import java.time.LocalDate
import com.ujsbox.app.ui.academic.components.*
import com.ujsbox.app.ui.academic.grades.*
import com.ujsbox.app.ui.academic.reminders.*
import com.ujsbox.app.ui.academic.share.*
import com.ujsbox.app.ui.academic.timetable.*

private enum class CustomCourseRepeatMode { WEEKLY, SINGLE_DATE }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CustomCourseEditorSheet(
    editingEntry: CustomCourseEntry?,
    defaultWeek: Int,
    courses: List<CourseBlockSummary>,
    overlay: TimetableOverlayStoreData,
    termConfig: TermCalendarConfig,
    currentMonth: Int,
    onSave: (CustomCourseEntry) -> Unit,
    onDelete: ((String) -> Unit)?,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    val todayShanghai = remember { LocalDate.now(SHANGHAI_ZONE) }
    val semantic = LocalUjsSemanticColors.current

    var title by remember(editingEntry?.id) { mutableStateOf(editingEntry?.title.orEmpty()) }
    var room by remember(editingEntry?.id) { mutableStateOf(editingEntry?.room.orEmpty()) }
    var teacher by remember(editingEntry?.id) { mutableStateOf(editingEntry?.teacher.orEmpty()) }
    var note by remember(editingEntry?.id) { mutableStateOf(editingEntry?.note.orEmpty()) }
    var selectedToneIndex by remember(editingEntry?.id) { mutableStateOf(editingEntry?.toneIndex) }

    var repeatMode by remember(editingEntry?.id) {
        mutableStateOf(
            if (editingEntry?.specificDateIso != null) CustomCourseRepeatMode.SINGLE_DATE else CustomCourseRepeatMode.WEEKLY,
        )
    }
    var weekday by remember(editingEntry?.id) {
        mutableIntStateOf(editingEntry?.weekday ?: todayShanghai.dayOfWeek.value)
    }
    var specificDateIso by remember(editingEntry?.id) {
        mutableStateOf(editingEntry?.specificDateIso ?: todayShanghai.toString())
    }
    var selectedWeeks by remember(editingEntry?.id) {
        mutableStateOf(
            if (editingEntry == null) {
                setOf(defaultWeek.coerceIn(1, 30))
            } else if (editingEntry.weeks.isEmpty()) {
                (1..20).toSet()
            } else {
                editingEntry.weeks.toSet()
            },
        )
    }
    var allWeeksFlag by remember(editingEntry?.id) {
        mutableStateOf(editingEntry != null && editingEntry.specificDateIso == null && editingEntry.weeks.isEmpty())
    }
    var showExtendedWeeks by remember(editingEntry?.id) {
        mutableStateOf((editingEntry?.weeks?.maxOrNull() ?: defaultWeek) > 20)
    }

    var firstPeriod by remember(editingEntry?.id) {
        mutableIntStateOf((editingEntry?.firstPeriod ?: 1).coerceIn(1, 11))
    }
    var periodCount by remember(editingEntry?.id) {
        val initialFirst = (editingEntry?.firstPeriod ?: 1).coerceIn(1, 11)
        mutableIntStateOf((editingEntry?.periodCount ?: 2).coerceIn(1, 12 - initialFirst))
    }
    var useCustomClock by remember(editingEntry?.id) {
        mutableStateOf(editingEntry?.customStartMinute != null && editingEntry.customEndMinute != null)
    }
    var startClockText by remember(editingEntry?.id) {
        mutableStateOf(editingEntry?.customStartMinute?.let(::formatMinuteClock) ?: "14:00")
    }
    var endClockText by remember(editingEntry?.id) {
        mutableStateOf(editingEntry?.customEndMinute?.let(::formatMinuteClock) ?: "15:30")
    }
    var validationError by remember(editingEntry?.id) { mutableStateOf<String?>(null) }

    val maxSpan = (12 - firstPeriod).coerceAtLeast(1)
    val clampedCount = periodCount.coerceIn(1, maxSpan)
    val previewSlot = remember(firstPeriod, clampedCount, room, currentMonth) {
        UjsClassSchedule.slotForCourse(firstPeriod, clampedCount, room, currentMonth)
    }
    val previewStagger = remember(firstPeriod, room) {
        UjsClassSchedule.staggerBadge(firstPeriod, room)
    }

    val effectiveSpecificDate = if (repeatMode == CustomCourseRepeatMode.SINGLE_DATE) {
        specificDateIso.trim().takeIf { parseStrictIsoDate(it) != null }
    } else {
        null
    }
    val effectiveWeeks = remember(repeatMode, allWeeksFlag, selectedWeeks) {
        if (repeatMode == CustomCourseRepeatMode.SINGLE_DATE || allWeeksFlag) {
            emptyList()
        } else {
            selectedWeeks.sorted()
        }
    }

    val conflicts = remember(
        courses,
        overlay,
        termConfig,
        repeatMode,
        weekday,
        firstPeriod,
        clampedCount,
        effectiveWeeks,
        effectiveSpecificDate,
        editingEntry?.id,
    ) {
        if (repeatMode == CustomCourseRepeatMode.SINGLE_DATE && effectiveSpecificDate == null) {
            emptyList()
        } else if (repeatMode == CustomCourseRepeatMode.WEEKLY && !allWeeksFlag && effectiveWeeks.isEmpty()) {
            emptyList()
        } else {
            TimetableMerger.findScheduleConflicts(
                courses = courses,
                overlay = overlay,
                termConfig = termConfig,
                weekday = weekday,
                firstPeriod = firstPeriod,
                periodCount = clampedCount,
                weeks = effectiveWeeks,
                specificDateIso = effectiveSpecificDate,
                excludeCustomCourseId = editingEntry?.id?.takeIf { it.isNotBlank() },
            )
        }
    }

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
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = UjsSpacing.xl)
                .padding(bottom = UjsSpacing.xxl),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
        ) {
            Text(
                text = if (editingEntry == null) "添加自定义课程 / 日程" else "编辑自定义日程",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )

            OutlinedTextField(
                value = title,
                onValueChange = {
                    title = it.take(80)
                    validationError = null
                },
                label = { Text("课程或日程名称（必填）") },
                placeholder = { Text("如：补做物理实验、组会、社团排练") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = room,
                onValueChange = { room = it.take(80) },
                label = { Text("地点 / 教室（选填）") },
                placeholder = { Text("填江大楼栋如 三山楼 201 可自动匹配错峰") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                val modes = listOf(
                    CustomCourseRepeatMode.WEEKLY to "按教学周重复",
                    CustomCourseRepeatMode.SINGLE_DATE to "仅单次日期",
                )
                modes.forEachIndexed { index, (mode, label) ->
                    SegmentedButton(
                        selected = repeatMode == mode,
                        onClick = {
                            repeatMode = mode
                            validationError = null
                        },
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = modes.size),
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text(label)
                    }
                }
            }

            if (repeatMode == CustomCourseRepeatMode.WEEKLY) {
                WeekdaySelectorRow(
                    selectedWeekday = weekday,
                    onSelect = { weekday = it },
                )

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
                            text = if (allWeeksFlag) "生效周次：全部教学周" else "生效周次（已选 ${selectedWeeks.size} 周）",
                            style = MaterialTheme.typography.labelLarge.tabularNumbers(),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                            verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                        ) {
                            QuickChoiceChip(
                                label = "全部周",
                                selected = allWeeksFlag,
                                onClick = {
                                    allWeeksFlag = true
                                    selectedWeeks = (1..20).toSet()
                                    validationError = null
                                },
                            )
                            QuickChoiceChip(
                                label = "仅第 $defaultWeek 周",
                                selected = !allWeeksFlag && selectedWeeks == setOf(defaultWeek.coerceIn(1, 30)),
                                onClick = {
                                    allWeeksFlag = false
                                    selectedWeeks = setOf(defaultWeek.coerceIn(1, 30))
                                    validationError = null
                                },
                            )
                            QuickChoiceChip(
                                label = "单周",
                                selected = !allWeeksFlag && selectedWeeks == (1..19 step 2).toSet(),
                                onClick = {
                                    allWeeksFlag = false
                                    selectedWeeks = (1..19 step 2).toSet()
                                    validationError = null
                                },
                            )
                            QuickChoiceChip(
                                label = "双周",
                                selected = !allWeeksFlag && selectedWeeks == (2..20 step 2).toSet(),
                                onClick = {
                                    allWeeksFlag = false
                                    selectedWeeks = (2..20 step 2).toSet()
                                    validationError = null
                                },
                            )
                        }

                        val maxGridWeek = if (showExtendedWeeks) 30 else 20
                        (1..maxGridWeek).chunked(5).forEach { row ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                            ) {
                                row.forEach { week ->
                                    val chosen = allWeeksFlag || week in selectedWeeks
                                    Surface(
                                        onClick = {
                                            validationError = null
                                            if (allWeeksFlag) {
                                                allWeeksFlag = false
                                                selectedWeeks = ((1..20) - week).toSet()
                                            } else {
                                                selectedWeeks = if (week in selectedWeeks) {
                                                    selectedWeeks - week
                                                } else {
                                                    selectedWeeks + week
                                                }
                                            }
                                        },
                                        color = if (chosen) {
                                            MaterialTheme.colorScheme.primaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.surfaceContainerHigh
                                        },
                                        contentColor = if (chosen) {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        shape = UjsRadius.smallShape,
                                        modifier = Modifier
                                            .weight(1f)
                                            .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text(
                                                text = "$week",
                                                style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (!showExtendedWeeks) {
                            TextButton(
                                onClick = { showExtendedWeeks = true },
                                modifier = Modifier
                                    .align(Alignment.End)
                                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                            ) {
                                Text("展开第 21–30 周")
                            }
                        }
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
                    OutlinedTextField(
                        value = specificDateIso,
                        onValueChange = {
                            specificDateIso = it.take(10)
                            validationError = null
                        },
                        label = { Text("日期（YYYY-MM-DD）") },
                        placeholder = { Text(todayShanghai.toString()) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                        verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                    ) {
                        QuickChoiceChip(
                            label = "今天 (${todayShanghai})",
                            selected = specificDateIso == todayShanghai.toString(),
                            onClick = {
                                specificDateIso = todayShanghai.toString()
                                validationError = null
                            },
                        )
                        val tomorrow = todayShanghai.plusDays(1)
                        QuickChoiceChip(
                            label = "明天 ($tomorrow)",
                            selected = specificDateIso == tomorrow.toString(),
                            onClick = {
                                specificDateIso = tomorrow.toString()
                                validationError = null
                            },
                        )
                    }
                }
            }

            PeriodRangeSelectorCard(
                firstPeriod = firstPeriod,
                periodCount = clampedCount,
                onSelectFirst = { nextFirst ->
                    firstPeriod = nextFirst
                    if (periodCount > 12 - nextFirst) {
                        periodCount = (12 - nextFirst).coerceAtLeast(1)
                    }
                },
                onSelectCount = { periodCount = it },
                previewText = if (useCustomClock) {
                    "网格占第 $firstPeriod–${firstPeriod + clampedCount - 1} 节，实际时间按下方自定义时钟"
                } else {
                    previewSlot?.let { slot ->
                        val stagger = previewStagger?.let { " · 错峰 $it" }.orEmpty()
                        "江大作息：${slot.startText}–${slot.endText}$stagger"
                    }.orEmpty()
                },
            )

            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = UjsRadius.cardShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(UjsSpacing.md),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .toggleable(
                                value = useCustomClock,
                                role = Role.Switch,
                                onValueChange = {
                                    useCustomClock = it
                                    validationError = null
                                },
                            )
                            .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                        ) {
                            Text(
                                text = "自定义精确起止时间",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "关闭则自动按江大楼栋错峰作息计算。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = useCustomClock, onCheckedChange = null)
                    }
                    if (useCustomClock) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md),
                        ) {
                            OutlinedTextField(
                                value = startClockText,
                                onValueChange = {
                                    startClockText = it.take(5)
                                    validationError = null
                                },
                                label = { Text("开始 HH:mm") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = endClockText,
                                onValueChange = {
                                    endClockText = it.take(5)
                                    validationError = null
                                },
                                label = { Text("结束 HH:mm") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }

            OutlinedTextField(
                value = teacher,
                onValueChange = { teacher = it.take(80) },
                label = { Text("教师 / 联系人（选填）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = note,
                onValueChange = { note = it.take(300) },
                label = { Text("随堂备注（选填）") },
                placeholder = { Text("如：带实验报告、提前 10 分钟签到") },
                supportingText = { Text(NOTE_PRIVACY_HINT) },
                minLines = 2,
                maxLines = 4,
                modifier = Modifier.fillMaxWidth(),
            )

            TonePickerSection(
                selectedToneIndex = selectedToneIndex,
                onSelectTone = { selectedToneIndex = it },
            )

            if (conflicts.isNotEmpty()) {
                SoftConflictWarningCard(conflicts = conflicts)
            }

            validationError?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (editingEntry != null && onDelete != null) {
                    TextButton(
                        onClick = {
                            onDelete(editingEntry.id)
                            onDismiss()
                        },
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = MaterialTheme.colorScheme.error,
                        ),
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text("删除")
                    }
                }
                Box(modifier = Modifier.weight(1f))
                OutlinedButton(
                    onClick = onDismiss,
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("取消")
                }
                Button(
                    onClick = {
                        val trimmedTitle = title.trim()
                        if (trimmedTitle.isEmpty()) {
                            validationError = "请输入课程或日程名称"
                            return@Button
                        }
                        val parsedDate = if (repeatMode == CustomCourseRepeatMode.SINGLE_DATE) {
                            parseStrictIsoDate(specificDateIso.trim()) ?: run {
                                validationError = "日期格式无效，请使用 YYYY-MM-DD（如 ${todayShanghai}）"
                                return@Button
                            }
                        } else {
                            null
                        }
                        if (repeatMode == CustomCourseRepeatMode.WEEKLY && !allWeeksFlag && selectedWeeks.isEmpty()) {
                            validationError = "请至少选择一个生效教学周，或点击「全部周」"
                            return@Button
                        }
                        val parsedStart = if (useCustomClock) parseClockMinutes(startClockText) else null
                        val parsedEnd = if (useCustomClock) parseClockMinutes(endClockText) else null
                        if (useCustomClock && (parsedStart == null || parsedEnd == null || parsedStart >= parsedEnd)) {
                            validationError = "请输入合法的起止时间（HH:mm），且结束时间需晚于开始时间"
                            return@Button
                        }
                        onSave(
                            CustomCourseEntry(
                                id = editingEntry?.id.orEmpty(),
                                title = trimmedTitle,
                                room = room.trim(),
                                weekday = parsedDate?.dayOfWeek?.value ?: weekday,
                                firstPeriod = firstPeriod,
                                periodCount = clampedCount,
                                weeks = if (parsedDate != null || allWeeksFlag) emptyList() else selectedWeeks.sorted(),
                                specificDateIso = parsedDate?.toString(),
                                customStartMinute = parsedStart,
                                customEndMinute = parsedEnd,
                                note = note.trim().ifBlank { null },
                                toneIndex = selectedToneIndex,
                                teacher = teacher.trim(),
                            ),
                        )
                        onDismiss()
                    },
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("保存")
                }
            }
        }
    }
}
