package com.ujsbox.app.ui.academic.editors

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.style.TextOverflow
import com.ujsbox.app.R
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.feature.academic.HolidaySwapKind
import com.ujsbox.feature.academic.HolidaySwapRule
import java.time.LocalDate
import com.ujsbox.app.ui.academic.components.*
import com.ujsbox.app.ui.academic.grades.*
import com.ujsbox.app.ui.academic.reminders.*
import com.ujsbox.app.ui.academic.share.*
import com.ujsbox.app.ui.academic.timetable.*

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
