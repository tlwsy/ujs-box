package com.ujsbox.app.ui.academic.editors

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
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
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.feature.academic.CourseBlockSummary
import com.ujsbox.feature.academic.CourseOverrideRule
import com.ujsbox.feature.academic.RenderedCourseItem
import com.ujsbox.feature.academic.TermCalendarConfig
import com.ujsbox.feature.academic.TimetableMerger
import com.ujsbox.feature.academic.TimetableOverlayKeys
import com.ujsbox.feature.academic.TimetableOverlayStoreData
import com.ujsbox.feature.academic.UjsClassSchedule
import com.ujsbox.app.ui.academic.components.*
import com.ujsbox.app.ui.academic.grades.*
import com.ujsbox.app.ui.academic.reminders.*
import com.ujsbox.app.ui.academic.share.*
import com.ujsbox.app.ui.academic.timetable.*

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
