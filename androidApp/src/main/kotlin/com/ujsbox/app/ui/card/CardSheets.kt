package com.ujsbox.app.ui.card

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import com.ujsbox.app.R
import com.ujsbox.app.design.UjsEmptyStateView
import com.ujsbox.app.design.UjsErrorStateView
import com.ujsbox.app.design.UjsLoadingSkeleton
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.feature.card.DormPickerUiState
import kotlin.math.roundToLong

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DormPickerBottomSheet(
    picker: DormPickerUiState,
    onSelectOption: (String) -> Unit,
    onPreviousLevel: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = UjsRadius.sheetShape,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = UjsSpacing.lg)
                .padding(bottom = UjsSpacing.xxl),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (picker.level > 0) {
                        IconButton(
                            onClick = onPreviousLevel,
                            modifier = Modifier.size(UjsTouchTarget.minimum),
                        ) {
                            Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "返回上一级")
                        }
                    }
                    Text(
                        text = dormStepLabels.getOrElse(picker.level) { "选择宿舍" },
                        style = MaterialTheme.typography.titleLarge,
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(UjsTouchTarget.minimum),
                ) {
                    Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.cd_close))
                }
            }

            if (picker.selected.isNotEmpty()) {
                Text(
                    text = picker.selected.joinToString(" · ") { it.name },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            when {
                picker.isLoading -> UjsLoadingSkeleton(itemCount = 3)
                picker.error != null -> UjsErrorStateView(
                    error = picker.error!!,
                    onRetry = if (picker.level > 0) onPreviousLevel else onDismiss,
                    retryLabel = if (picker.level > 0) "返回上一级" else "关闭",
                )
                picker.options.isEmpty() -> UjsEmptyStateView(
                    iconRes = R.drawable.ic_bolt,
                    title = "暂无可选宿舍",
                    description = "当前层级未返回宿舍列表，请返回上一级重新选择。",
                    actionLabel = if (picker.level > 0) "返回上一级" else null,
                    onAction = if (picker.level > 0) onPreviousLevel else null,
                )
                else -> LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = UjsSpacing.xxxl * 12),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                ) {
                    items(picker.options, key = { it.id }) { option ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            shape = UjsRadius.smallShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = UjsTouchTarget.minimum)
                                .clickable { onSelectOption(option.id) },
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.md),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(option.name, style = MaterialTheme.typography.bodyLarge)
                                Icon(
                                    painter = painterResource(R.drawable.ic_chevron_right),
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

@Composable
internal fun BalanceAlertDialog(
    enabled: Boolean,
    thresholdFen: Long,
    onSave: (Boolean, Long) -> Unit,
    onDismiss: () -> Unit,
) {
    var checked by remember { mutableStateOf(enabled) }
    var text by remember { mutableStateOf(formatYuanFromFen(thresholdFen)) }
    val parsedFen = text.trim().toDoubleOrNull()?.takeIf { it > 0.0 && it <= 10000.0 }?.let { (it * 100.0).roundToLong() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("低余额提醒") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.md)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("开启低余额提醒", style = MaterialTheme.typography.bodyLarge)
                    Switch(checked = checked, onCheckedChange = { checked = it })
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    enabled = checked,
                    singleLine = true,
                    label = { Text("提醒阈值（元）") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(checked, parsedFen ?: thresholdFen) },
                enabled = !checked || parsedFen != null,
            ) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

@Composable
internal fun ElectricityAlertDialog(
    enabled: Boolean,
    thresholdKwh: Double,
    onSave: (Boolean, Double) -> Unit,
    onDismiss: () -> Unit,
) {
    var checked by remember { mutableStateOf(enabled) }
    var text by remember { mutableStateOf(formatKwh(thresholdKwh)) }
    val parsedKwh = text.trim().toDoubleOrNull()?.takeIf { it > 0.0 && it <= 5000.0 }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("低电量提醒") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.md)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("开启低电量提醒", style = MaterialTheme.typography.bodyLarge)
                    Switch(checked = checked, onCheckedChange = { checked = it })
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    enabled = checked,
                    singleLine = true,
                    label = { Text("提醒阈值（kWh）") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(checked, parsedKwh ?: thresholdKwh) },
                enabled = !checked || parsedKwh != null,
            ) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}
