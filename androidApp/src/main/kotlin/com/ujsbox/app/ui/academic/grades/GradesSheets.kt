package com.ujsbox.app.ui.academic.grades

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SheetValue
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.ujsbox.app.R
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.feature.academic.GpaAttemptPolicy
import com.ujsbox.feature.academic.GradeFilterPreset
import com.ujsbox.feature.academic.GradeSortMode
import com.ujsbox.feature.academic.GradesScope
import com.ujsbox.feature.academic.GradesScopeOption
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import com.ujsbox.app.ui.academic.components.*
import com.ujsbox.app.ui.academic.editors.*
import com.ujsbox.app.ui.academic.reminders.*
import com.ujsbox.app.ui.academic.share.*
import com.ujsbox.app.ui.academic.timetable.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GradesScopePickerSheet(
    selectedScope: GradesScope,
    availableScopes: List<GradesScopeOption>,
    onSelectScope: (GradesScope) -> Unit,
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
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                Text(
                    text = "选择成绩统计范围",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "完全独立于课表与考试学期，默认统计本科至今全部已取得成绩。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
                availableScopes.forEach { option ->
                    val isSelected = option.scope == selectedScope
                    val isSubTerm = option.scope is GradesScope.Term
                    Surface(
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainer
                        },
                        contentColor = if (isSelected) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        shape = UjsRadius.cardShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = if (isSubTerm) UjsSpacing.lg else 0.dp)
                            .defaultMinSize(minHeight = UjsTouchTarget.minimum)
                            .clickable {
                                onSelectScope(option.scope)
                                onDismiss()
                            },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.md),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = option.label,
                                style = MaterialTheme.typography.titleSmall.tabularNumbers(),
                                modifier = Modifier.weight(1f),
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                            ) {
                                Text(
                                    text = "${option.courseCount} 门",
                                    style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                                    color = if (isSelected) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                                if (isSelected) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_check_circle),
                                        contentDescription = null,
                                        modifier = Modifier.size(UjsSpacing.xl),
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

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun GradesControlSheet(
    attemptPolicy: GpaAttemptPolicy,
    filterPreset: GradeFilterPreset,
    sortMode: GradeSortMode,
    onSelectAttemptPolicy: (GpaAttemptPolicy) -> Unit,
    onSelectFilterPreset: (GradeFilterPreset) -> Unit,
    onSelectSortMode: (GradeSortMode) -> Unit,
    onResetAll: () -> Unit,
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
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = UjsSpacing.xl)
                .padding(bottom = UjsSpacing.xxl),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.lg),
        ) {
            Text(
                text = "成绩口径、筛选与排序",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )

            Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
                Text(
                    text = "重修 / 补考去重口径",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                val policies = remember {
                    listOf(
                        GpaAttemptPolicy.FIRST_ATTEMPT to "首考",
                        GpaAttemptPolicy.HIGHEST_GRADE to "最高成绩",
                        GpaAttemptPolicy.ALL_ATTEMPTS to "全部记录",
                    )
                }
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    policies.forEachIndexed { index, (policy, label) ->
                        SegmentedButton(
                            selected = attemptPolicy == policy,
                            onClick = { onSelectAttemptPolicy(policy) },
                            shape = SegmentedButtonDefaults.itemShape(index = index, count = policies.size),
                            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Text(label, maxLines = 1)
                        }
                    }
                }
                Text(
                    text = when (attemptPolicy) {
                        GpaAttemptPolicy.FIRST_ATTEMPT -> "默认保研口径：同一课程存在补考/重修时仅计入首次考试成绩。"
                        GpaAttemptPolicy.HIGHEST_GRADE -> "同一课程存在多次考试记录时，取最高绩点计入，避免重复累加学分。"
                        GpaAttemptPolicy.ALL_ATTEMPTS -> "不做同课去重，范围内所有有效绩点记录均按原样加权。"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            HorizontalDivider()

            Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
                Text(
                    text = "课程列表筛选",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                ) {
                    GradeFilterPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = filterPreset == preset,
                            onClick = { onSelectFilterPreset(preset) },
                            label = { Text(filterPresetLabel(preset)) },
                            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        )
                    }
                }
            }

            HorizontalDivider()

            Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
                Text(
                    text = "排序方式",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                val sorts = remember {
                    listOf(
                        GradeSortMode.TERM_DESC to "按学期倒序",
                        GradeSortMode.GRADE_POINT_DESC to "绩点高到低",
                        GradeSortMode.CREDIT_DESC to "学分高到低",
                    )
                }
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    sorts.forEachIndexed { index, (mode, label) ->
                        SegmentedButton(
                            selected = sortMode == mode,
                            onClick = { onSelectSortMode(mode) },
                            shape = SegmentedButtonDefaults.itemShape(index = index, count = sorts.size),
                            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Text(label, maxLines = 1)
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = onResetAll,
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("恢复默认")
                }
                FilledTonalButton(
                    onClick = onDismiss,
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("完成")
                }
            }
        }
    }
}

internal fun attemptPolicyShortLabel(policy: GpaAttemptPolicy): String = when (policy) {
    GpaAttemptPolicy.FIRST_ATTEMPT -> "首考口径"
    GpaAttemptPolicy.HIGHEST_GRADE -> "最高成绩"
    GpaAttemptPolicy.ALL_ATTEMPTS -> "全部记录"
}

internal fun filterPresetLabel(preset: GradeFilterPreset): String = when (preset) {
    GradeFilterPreset.ALL -> "全部课程"
    GradeFilterPreset.EXCLUDE_OTHER -> "去除其他"
    GradeFilterPreset.EXCLUDE_OTHER_AND_SCHOOL_ELECTIVE -> "去除其他及校选"
    GradeFilterPreset.ONLY_OTHER -> "仅其他课程"
    GradeFilterPreset.ONLY_SCHOOL_ELECTIVE -> "仅校选课"
    GradeFilterPreset.ONLY_FAILED -> "仅不及格"
}

internal fun formatGpaValue(gpa: Double?): String =
    if (gpa == null || !gpa.isFinite()) "--" else String.format(Locale.US, "%.3f", gpa)

internal fun formatWeightedAverage(average: Double?): String =
    if (average == null || !average.isFinite()) "—" else String.format(Locale.US, "%.2f", average)

internal fun formatGradePoint(gp: Double): String =
    String.format(Locale.US, "%.2f", gp)

internal fun formatGradeCredits(credits: Double): String {
    if (!credits.isFinite()) return "0"
    val rounded = credits.toLong()
    return if (abs(credits - rounded.toDouble()) < 1e-6) {
        rounded.toString()
    } else {
        String.format(Locale.US, "%.1f", credits)
    }
}

internal fun formatGradesSyncTimestamp(epochMillis: Long?): String? {
    if (epochMillis == null || epochMillis <= 0L) return null
    return runCatching {
        SimpleDateFormat("M月d日 HH:mm", Locale.CHINA).apply {
            timeZone = TimeZone.getTimeZone("Asia/Shanghai")
        }.format(Date(epochMillis))
    }.getOrNull()
}
