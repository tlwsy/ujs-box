package com.ujsbox.app.ui

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ujsbox.app.R
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.feature.academic.CourseBlockSummary
import com.ujsbox.feature.academic.CourseOverrideRule
import com.ujsbox.feature.academic.CustomCourseEntry
import com.ujsbox.feature.academic.HolidaySwapKind
import com.ujsbox.feature.academic.HolidaySwapRule
import com.ujsbox.feature.academic.RenderedCourseItem
import com.ujsbox.feature.academic.TermCalendarConfig
import com.ujsbox.feature.academic.TimetableMerger
import com.ujsbox.feature.academic.TimetableOverlayKeys
import com.ujsbox.feature.academic.TimetableOverlayStoreData
import com.ujsbox.feature.academic.UjsClassSchedule
import java.time.LocalDate
import java.time.ZoneId

private const val NOTE_PRIVACY_HINT = "备忘会同步显示在桌面小组件与课前提醒中，请勿填写密码或个人隐私凭据。"
private val SHANGHAI_ZONE: ZoneId = ZoneId.of("Asia/Shanghai")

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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SingleWeekOverrideSheet(
    item: RenderedCourseItem,
    targetWeek: Int,
    courses: List<CourseBlockSummary>,
    overlay: TimetableOverlayStoreData,
    termConfig: TermCalendarConfig,
    currentMonth: Int,
    onSave: (CourseOverrideRule) -> Unit,
    onClearWeek: (String, Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val targetKey = item.targetCourseKey ?: return
    val existingWeekRule = remember(overlay, targetKey, targetWeek) {
        overlay.courseOverrides.firstOrNull { it.targetCourseKey == targetKey && it.applyWeek == targetWeek }
    }
    val originalCourse = remember(courses, targetKey) {
        courses.firstOrNull { TimetableOverlayKeys.courseKey(it) == targetKey }
    }
    val baseWeekday = originalCourse?.weekday ?: item.course.weekday
    val baseFirst = originalCourse?.firstPeriod ?: item.course.firstPeriod
    val baseCount = originalCourse?.periodCount ?: item.course.periodCount

    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )

    var isCancelled by remember(targetKey, targetWeek, existingWeekRule) {
        mutableStateOf(existingWeekRule?.isCancelled == true)
    }
    var customRoom by remember(targetKey, targetWeek, existingWeekRule) {
        mutableStateOf(existingWeekRule?.customRoom.orEmpty())
    }
    var note by remember(targetKey, targetWeek, existingWeekRule) {
        mutableStateOf(existingWeekRule?.note.orEmpty())
    }
    var enableReschedule by remember(targetKey, targetWeek, existingWeekRule) {
        mutableStateOf(
            existingWeekRule?.rescheduledWeekday != null ||
                existingWeekRule?.rescheduledFirstPeriod != null ||
                existingWeekRule?.rescheduledPeriodCount != null,
        )
    }
    var targetWeekday by remember(targetKey, targetWeek, existingWeekRule) {
        mutableIntStateOf((existingWeekRule?.rescheduledWeekday ?: baseWeekday).coerceIn(1, 7))
    }
    var targetFirstPeriod by remember(targetKey, targetWeek, existingWeekRule) {
        mutableIntStateOf((existingWeekRule?.rescheduledFirstPeriod ?: baseFirst).coerceIn(1, 11))
    }
    var targetPeriodCount by remember(targetKey, targetWeek, existingWeekRule) {
        val f = (existingWeekRule?.rescheduledFirstPeriod ?: baseFirst).coerceIn(1, 11)
        mutableIntStateOf((existingWeekRule?.rescheduledPeriodCount ?: baseCount).coerceIn(1, 12 - f))
    }

    val clampedCount = targetPeriodCount.coerceIn(1, (12 - targetFirstPeriod).coerceAtLeast(1))
    val effectiveRoomForPreview = customRoom.trim().ifBlank { item.originalRoom }
    val previewSlot = remember(targetFirstPeriod, clampedCount, effectiveRoomForPreview, currentMonth) {
        UjsClassSchedule.slotForCourse(targetFirstPeriod, clampedCount, effectiveRoomForPreview, currentMonth)
    }
    val previewStagger = remember(targetFirstPeriod, effectiveRoomForPreview) {
        UjsClassSchedule.staggerBadge(targetFirstPeriod, effectiveRoomForPreview)
    }

    val conflicts = remember(
        enableReschedule,
        isCancelled,
        courses,
        overlay,
        termConfig,
        targetWeekday,
        targetFirstPeriod,
        clampedCount,
        targetKey,
        targetWeek,
    ) {
        if (!enableReschedule || isCancelled) {
            emptyList()
        } else {
            TimetableMerger.findScheduleConflicts(
                courses = courses,
                overlay = overlay,
                termConfig = termConfig,
                weekday = targetWeekday,
                firstPeriod = targetFirstPeriod,
                periodCount = clampedCount,
                excludeTargetCourseKey = targetKey,
                targetWeekForOverride = targetWeek,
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
            Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                Text(
                    text = "第 $targetWeek 周临时调整",
                    style = MaterialTheme.typography.titleMedium.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "${item.originalTitle} · ${formatPeriodLabel(baseWeekday, baseFirst, baseCount)}",
                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = UjsRadius.cardShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .toggleable(
                            value = isCancelled,
                            role = Role.Switch,
                            onValueChange = { isCancelled = it },
                        )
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
                            text = "标记本周停课",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "仅影响第 $targetWeek 周；桌面小组件与课前提醒将自动跳过该节课。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = isCancelled, onCheckedChange = null)
                }
            }

            if (!isCancelled) {
                OutlinedTextField(
                    value = customRoom,
                    onValueChange = { customRoom = it.take(80) },
                    label = { Text("本周临时教室（留空保持默认）") },
                    placeholder = { Text(item.originalRoom.ifBlank { "地点待定" }) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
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
                                    value = enableReschedule,
                                    role = Role.Switch,
                                    onValueChange = { enableReschedule = it },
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
                                    text = "本周临时调换时间",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = "移动至本周其他星期或节次，自动按新教室重算错峰时间。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(checked = enableReschedule, onCheckedChange = null)
                        }

                        if (enableReschedule) {
                            WeekdaySelectorRow(
                                selectedWeekday = targetWeekday,
                                onSelect = { targetWeekday = it },
                            )
                            PeriodRangeSelectorCard(
                                firstPeriod = targetFirstPeriod,
                                periodCount = clampedCount,
                                onSelectFirst = { nextFirst ->
                                    targetFirstPeriod = nextFirst
                                    if (targetPeriodCount > 12 - nextFirst) {
                                        targetPeriodCount = (12 - nextFirst).coerceAtLeast(1)
                                    }
                                },
                                onSelectCount = { targetPeriodCount = it },
                                previewText = previewSlot?.let { slot ->
                                    val stagger = previewStagger?.let { " · 错峰 $it" }.orEmpty()
                                    "调课后：${slot.startText}–${slot.endText}$stagger"
                                }.orEmpty(),
                            )
                        }
                    }
                }
            }

            OutlinedTextField(
                value = note,
                onValueChange = { note = it.take(300) },
                label = { Text("本周随堂备忘（选填）") },
                placeholder = { Text("如：带实验报告 / 群通知改为线上") },
                supportingText = { Text(NOTE_PRIVACY_HINT) },
                minLines = 2,
                maxLines = 4,
                modifier = Modifier.fillMaxWidth(),
            )

            if (conflicts.isNotEmpty()) {
                SoftConflictWarningCard(conflicts = conflicts)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (existingWeekRule != null) {
                    TextButton(
                        onClick = {
                            onClearWeek(targetKey, targetWeek)
                            onDismiss()
                        },
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text("恢复本周")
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
                        val movedWeekday = if (!isCancelled && enableReschedule && targetWeekday != baseWeekday) {
                            targetWeekday
                        } else {
                            null
                        }
                        val movedFirst = if (!isCancelled && enableReschedule && targetFirstPeriod != baseFirst) {
                            targetFirstPeriod
                        } else {
                            null
                        }
                        val movedCount = if (!isCancelled && enableReschedule && clampedCount != baseCount) {
                            clampedCount
                        } else {
                            null
                        }
                        // Preserve unmodified fields (aliasTitle / customToneIndex) from any existing single-week rule.
                        onSave(
                            CourseOverrideRule(
                                targetCourseKey = targetKey,
                                applyWeek = targetWeek,
                                aliasTitle = existingWeekRule?.aliasTitle,
                                customRoom = if (isCancelled) null else customRoom.trim().ifBlank { null },
                                customToneIndex = existingWeekRule?.customToneIndex,
                                note = note.trim().ifBlank { null },
                                isCancelled = isCancelled,
                                rescheduledWeekday = movedWeekday,
                                rescheduledFirstPeriod = movedFirst,
                                rescheduledPeriodCount = movedCount,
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CourseStyleOverrideSheet(
    item: RenderedCourseItem,
    overlay: TimetableOverlayStoreData,
    onSave: (CourseOverrideRule) -> Unit,
    onClearWholeCourse: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val targetKey = item.targetCourseKey ?: return
    val existingWholeRule = remember(overlay, targetKey) {
        overlay.courseOverrides.firstOrNull { it.targetCourseKey == targetKey && it.applyWeek == null }
    }
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )

    var aliasTitle by remember(targetKey, existingWholeRule) {
        mutableStateOf(existingWholeRule?.aliasTitle.orEmpty())
    }
    var selectedTone by remember(targetKey, existingWholeRule) {
        mutableStateOf(existingWholeRule?.customToneIndex)
    }
    var courseNote by remember(targetKey, existingWholeRule) {
        mutableStateOf(existingWholeRule?.note.orEmpty())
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
            Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                Text(
                    text = "自定义简称与配色",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "原教务课名：${item.originalTitle}（刷新教务不会丢失此设置）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            OutlinedTextField(
                value = aliasTitle,
                onValueChange = { aliasTitle = it.take(80) },
                label = { Text("自定义简称（留空使用默认）") },
                placeholder = { Text(item.originalTitle) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            TonePickerSection(
                selectedToneIndex = selectedTone,
                onSelectTone = { selectedTone = it },
            )

            OutlinedTextField(
                value = courseNote,
                onValueChange = { courseNote = it.take(300) },
                label = { Text("整门课默认备注（选填）") },
                placeholder = { Text("如：需带计算器、平时分占 40%") },
                supportingText = { Text(NOTE_PRIVACY_HINT) },
                minLines = 2,
                maxLines = 4,
                modifier = Modifier.fillMaxWidth(),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (existingWholeRule != null) {
                    TextButton(
                        onClick = {
                            onClearWholeCourse(targetKey)
                            onDismiss()
                        },
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text("恢复默认")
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
                        // Preserve any existing whole-course room/reschedule/cancel fields.
                        onSave(
                            CourseOverrideRule(
                                targetCourseKey = targetKey,
                                applyWeek = null,
                                aliasTitle = aliasTitle.trim().ifBlank { null },
                                customRoom = existingWholeRule?.customRoom,
                                customToneIndex = selectedTone,
                                note = courseNote.trim().ifBlank { null },
                                isCancelled = existingWholeRule?.isCancelled == true,
                                rescheduledWeekday = existingWholeRule?.rescheduledWeekday,
                                rescheduledFirstPeriod = existingWholeRule?.rescheduledFirstPeriod,
                                rescheduledPeriodCount = existingWholeRule?.rescheduledPeriodCount,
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HolidaySwapManagerSheet(
    effectiveSwaps: List<HolidaySwapRule>,
    customSwaps: List<HolidaySwapRule>,
    onSaveSwap: (HolidaySwapRule) -> Unit,
    onDeleteSwap: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    val todayShanghai = remember { LocalDate.now(SHANGHAI_ZONE) }
    val customDateSet = remember(customSwaps) { customSwaps.map { it.dateIso }.toSet() }

    var dateIso by remember { mutableStateOf(todayShanghai.toString()) }
    var swapKind by remember { mutableStateOf(HolidaySwapKind.DAY_OFF) }
    var targetWeekday by remember { mutableIntStateOf(1) }
    var targetWeekText by remember { mutableStateOf("") }
    var labelText by remember { mutableStateOf("") }
    var validationError by remember { mutableStateOf<String?>(null) }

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
            Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                Text(
                    text = "法定节假日与调休管理",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "放假停课或补班换课后，课表网格、桌面小组件与课前提醒将同步生效。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (effectiveSwaps.isEmpty()) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = UjsRadius.cardShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "当前学期暂无调休规则，可在下方添加国庆、五一等放假或补课映射。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(UjsSpacing.lg),
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
                    effectiveSwaps.forEach { rule ->
                        val isCustom = rule.dateIso in customDateSet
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
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                                    ) {
                                        Text(
                                            text = rule.dateIso,
                                            style = MaterialTheme.typography.titleSmall.tabularNumbers(),
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                        Surface(
                                            color = if (rule.kind == HolidaySwapKind.DAY_OFF) {
                                                LocalUjsSemanticColors.current.warningContainer
                                            } else {
                                                MaterialTheme.colorScheme.primaryContainer
                                            },
                                            contentColor = if (rule.kind == HolidaySwapKind.DAY_OFF) {
                                                LocalUjsSemanticColors.current.onWarningContainer
                                            } else {
                                                MaterialTheme.colorScheme.onPrimaryContainer
                                            },
                                            shape = UjsRadius.smallShape,
                                        ) {
                                            Text(
                                                text = rule.label.ifBlank {
                                                    if (rule.kind == HolidaySwapKind.DAY_OFF) "休" else "调"
                                                },
                                                style = MaterialTheme.typography.labelSmall,
                                                modifier = Modifier.padding(horizontal = UjsSpacing.xs),
                                            )
                                        }
                                        if (!isCustom) {
                                            Text(
                                                text = "内置",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                    val detail = if (rule.kind == HolidaySwapKind.DAY_OFF) {
                                        "当日放假停课"
                                    } else {
                                        val weekPart = rule.targetWeek?.let { "第 $it 周 " }.orEmpty()
                                        val dayPart = rule.targetWeekday?.let { "周${weekdayLabel(it)}" }.orEmpty()
                                        "按 ${weekPart}${dayPart}课表上课"
                                    }
                                    Text(
                                        text = detail,
                                        style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (isCustom) {
                                    IconButton(
                                        onClick = { onDeleteSwap(rule.dateIso) },
                                        modifier = Modifier.defaultMinSize(
                                            minWidth = UjsTouchTarget.minimum,
                                            minHeight = UjsTouchTarget.minimum,
                                        ),
                                    ) {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_delete),
                                            contentDescription = "删除调休规则",
                                            tint = MaterialTheme.colorScheme.error,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider()

            Text(
                text = "新增或覆盖调休规则",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )

            OutlinedTextField(
                value = dateIso,
                onValueChange = {
                    dateIso = it.take(10)
                    validationError = null
                },
                label = { Text("生效日期（YYYY-MM-DD）") },
                placeholder = { Text(todayShanghai.toString()) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                val options = listOf(
                    HolidaySwapKind.DAY_OFF to "放假停课（休）",
                    HolidaySwapKind.FOLLOW_WEEKDAY to "补班换课（调）",
                )
                options.forEachIndexed { index, (kind, label) ->
                    SegmentedButton(
                        selected = swapKind == kind,
                        onClick = {
                            swapKind = kind
                            validationError = null
                        },
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }

            if (swapKind == HolidaySwapKind.FOLLOW_WEEKDAY) {
                WeekdaySelectorRow(
                    title = "按哪一天的课表上课",
                    selectedWeekday = targetWeekday,
                    onSelect = { targetWeekday = it },
                )
                OutlinedTextField(
                    value = targetWeekText,
                    onValueChange = {
                        targetWeekText = it.filter(Char::isDigit).take(2)
                        validationError = null
                    },
                    label = { Text("指定来源教学周（选填，1–30）") },
                    placeholder = { Text("留空则默认按该日期所在教学周") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            OutlinedTextField(
                value = labelText,
                onValueChange = { labelText = it.take(80) },
                label = { Text("简短标签（选填）") },
                placeholder = { Text(if (swapKind == HolidaySwapKind.DAY_OFF) "如：国庆休、清明休" else "如：国庆调休") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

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
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("关闭")
                }
                FilledTonalButton(
                    onClick = {
                        val trimmedDate = dateIso.trim()
                        if (parseStrictIsoDate(trimmedDate) == null) {
                            validationError = "请输入有效日期，格式为 YYYY-MM-DD"
                            return@FilledTonalButton
                        }
                        val parsedTargetWeek = if (swapKind == HolidaySwapKind.FOLLOW_WEEKDAY && targetWeekText.isNotBlank()) {
                            targetWeekText.toIntOrNull()?.takeIf { it in 1..30 } ?: run {
                                validationError = "来源教学周须在 1–30 之间"
                                return@FilledTonalButton
                            }
                        } else {
                            null
                        }
                        onSaveSwap(
                            HolidaySwapRule(
                                dateIso = trimmedDate,
                                kind = swapKind,
                                targetWeek = parsedTargetWeek,
                                targetWeekday = if (swapKind == HolidaySwapKind.FOLLOW_WEEKDAY) targetWeekday else null,
                                label = labelText.trim(),
                            ),
                        )
                        labelText = ""
                        targetWeekText = ""
                        validationError = null
                    },
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("保存调休规则")
                }
            }
        }
    }
}

@Composable
private fun WeekdaySelectorRow(
    selectedWeekday: Int,
    onSelect: (Int) -> Unit,
    title: String = "星期",
) {
    Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
        ) {
            for (day in 1..7) {
                val chosen = day == selectedWeekday
                Surface(
                    onClick = { onSelect(day) },
                    color = if (chosen) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    contentColor = if (chosen) {
                        MaterialTheme.colorScheme.onPrimary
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
                            text = weekdayLabel(day),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PeriodRangeSelectorCard(
    firstPeriod: Int,
    periodCount: Int,
    onSelectFirst: (Int) -> Unit,
    onSelectCount: (Int) -> Unit,
    previewText: String,
) {
    val maxSpan = (12 - firstPeriod).coerceAtLeast(1)
    val spanOptions = listOf(1, 2, 3, 4).filter { it <= maxSpan }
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
                text = "起始节次（第 $firstPeriod 节）",
                style = MaterialTheme.typography.labelLarge.tabularNumbers(),
                color = MaterialTheme.colorScheme.onSurface,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
            ) {
                for (period in 1..11) {
                    val chosen = period == firstPeriod
                    Surface(
                        onClick = { onSelectFirst(period) },
                        color = if (chosen) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        contentColor = if (chosen) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        shape = UjsRadius.smallShape,
                        modifier = Modifier.defaultMinSize(
                            minWidth = UjsTouchTarget.minimum,
                            minHeight = UjsTouchTarget.minimum,
                        ),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = "$period",
                                style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                            )
                        }
                    }
                }
            }
            Text(
                text = "持续节数",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                spanOptions.forEachIndexed { index, span ->
                    SegmentedButton(
                        selected = periodCount == span,
                        onClick = { onSelectCount(span) },
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = spanOptions.size),
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text(
                            text = "${span}节",
                            style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                        )
                    }
                }
            }
            if (previewText.isNotBlank()) {
                Text(
                    text = previewText,
                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
private fun TonePickerSection(
    selectedToneIndex: Int?,
    onSelectTone: (Int?) -> Unit,
) {
    val tones = LocalUjsSemanticColors.current.courseTones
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
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "课程卡片配色",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                QuickChoiceChip(
                    label = "自动",
                    selected = selectedToneIndex == null,
                    onClick = { onSelectTone(null) },
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            ) {
                tones.forEachIndexed { index, tone ->
                    val chosen = selectedToneIndex == index
                    Box(
                        modifier = Modifier
                            .size(UjsTouchTarget.minimum)
                            .clip(CircleShape)
                            .clickable { onSelectTone(index) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Surface(
                            color = tone.container,
                            contentColor = tone.onContainer,
                            shape = CircleShape,
                            border = if (chosen) {
                                BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
                            } else {
                                BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            },
                            modifier = Modifier.size(UjsSpacing.xxxl),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                if (chosen) {
                                    Text(
                                        text = "✓",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickChoiceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        contentColor = if (selected) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        shape = UjsRadius.capsuleShape,
        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = UjsSpacing.md, vertical = UjsSpacing.xs),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun SoftConflictWarningCard(conflicts: List<String>) {
    val semantic = LocalUjsSemanticColors.current
    Surface(
        color = semantic.warningContainer,
        contentColor = semantic.onWarningContainer,
        shape = UjsRadius.cardShape,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(UjsSpacing.md),
            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_warning),
                contentDescription = null,
                modifier = Modifier.size(UjsSpacing.xl),
            )
            Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                Text(
                    text = "时段存在重课提示（仍可保存）",
                    style = MaterialTheme.typography.labelLarge,
                )
                Text(
                    text = "与以下日程时段重叠：${conflicts.joinToString("、")}",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

private fun parseStrictIsoDate(raw: String): LocalDate? {
    if (raw.length != 10) return null
    return runCatching { LocalDate.parse(raw) }.getOrNull()?.takeIf { it.toString() == raw }
}

private fun parseClockMinutes(raw: String): Int? {
    val parts = raw.trim().replace('：', ':').split(':')
    if (parts.size != 2) return null
    val hour = parts[0].toIntOrNull() ?: return null
    val minute = parts[1].toIntOrNull() ?: return null
    if (hour !in 0..23 || minute !in 0..59) return null
    return hour * 60 + minute
}

private fun formatMinuteClock(totalMinutes: Int): String {
    val clamped = totalMinutes.coerceIn(0, 1439)
    val hour = (clamped / 60).toString().padStart(2, '0')
    val minute = (clamped % 60).toString().padStart(2, '0')
    return "$hour:$minute"
}
