package com.ujsbox.app.ui.academic.reminders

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
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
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
import androidx.compose.ui.res.painterResource
import com.ujsbox.app.R
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.feature.academic.AcademicTerm
import com.ujsbox.feature.academic.CalendarCalibrationState
import com.ujsbox.feature.academic.CalendarSource
import com.ujsbox.app.ui.academic.components.*
import com.ujsbox.app.ui.academic.editors.*
import com.ujsbox.app.ui.academic.grades.*
import com.ujsbox.app.ui.academic.share.*
import com.ujsbox.app.ui.academic.timetable.*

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
