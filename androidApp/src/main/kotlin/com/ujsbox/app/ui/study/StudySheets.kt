package com.ujsbox.app.ui.study

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.feature.academic.UjsClassSchedule
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StudyDatePickerDialog(
    selectedDateIso: String,
    onSelectDate: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val initialMillis = remember(selectedDateIso) {
        runCatching {
            LocalDate.parse(selectedDateIso)
                .atStartOfDay(ZoneOffset.UTC)
                .toInstant()
                .toEpochMilli()
        }.getOrNull()
    }
    val pickerState = rememberDatePickerState(initialSelectedDateMillis = initialMillis)
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    pickerState.selectedDateMillis?.let { millis ->
                        val picked = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
                        onSelectDate(picked.toString())
                    }
                    onDismiss()
                },
                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text("确定")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text("取消")
            }
        },
    ) {
        DatePicker(state = pickerState)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StudyPeriodSelectorSheet(
    selectedPeriods: List<Int>,
    selectedDateIso: String,
    onToggle: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val month = remember(selectedDateIso) {
        runCatching { LocalDate.parse(selectedDateIso).monthValue }
            .getOrElse { UjsClassSchedule.currentShanghaiMonth() }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = UjsRadius.sheetShape,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        PeriodSelectorSheetContent(
            selectedPeriods = selectedPeriods,
            month = month,
            onToggle = onToggle,
            onDone = onDismiss,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PeriodSelectorSheetContent(
    selectedPeriods: List<Int>,
    month: Int,
    onToggle: (Int) -> Unit,
    onDone: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.md),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "选择自习节次",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = "至少保留 1 节，已选：${formatStudyPeriodsCompact(selectedPeriods)}",
                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Button(
                onClick = onDone,
                shape = UjsRadius.capsuleShape,
                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text("完成")
            }
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        ) {
            (1..11).forEach { period ->
                val slot = UjsClassSchedule.slotForCourse(period, 1, "", month)
                val label = if (slot != null) "第${period}节 (${slot.startText})" else "第${period}节"
                FilterChip(
                    selected = period in selectedPeriods,
                    onClick = { onToggle(period) },
                    label = { Text(label, style = MaterialTheme.typography.labelLarge.tabularNumbers()) },
                    modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
                )
            }
        }
        Spacer(Modifier.size(UjsSpacing.md))
    }
}
