package com.ujsbox.app.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ujsbox.app.AlarmIssue
import com.ujsbox.app.PangguaiAlarms
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.feature.pangguai.LaundryDeviceSummary
import com.ujsbox.feature.pangguai.PangguaiUiEvent

@Composable
internal fun PangguaiAlertStatus(
    alarms: PangguaiAlarms,
    hasReminder: Boolean,
    onRetry: () -> Unit,
) {
    val issue by alarms.issue.collectAsStateWithLifecycle()
    if (!hasReminder && issue == null) return
    var blocked by rememberSaveable { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        blocked = !alarms.canNotify()
        if (!blocked && issue == AlarmIssue.NotificationsOff) onRetry()
    }
    if (issue == null && !blocked) return
    Surface(
        modifier = Modifier.padding(horizontal = UjsSpacing.lg),
        shape = UjsRadius.smallShape,
        color = MaterialTheme.colorScheme.errorContainer,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = UjsSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (blocked || issue == AlarmIssue.NotificationsOff) {
                Text("系统通知已关闭，提醒无法送达。", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                NotificationSettingsButton(alarms)
            } else {
                Text("系统提醒设置或发送失败，可重试尚未到时的提醒。", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = onRetry) { Text("重试") }
            }
        }
    }
}

@Composable
private fun NotificationSettingsButton(alarms: PangguaiAlarms) {
    val context = LocalContext.current
    var failed by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = {
        try {
            context.startActivity(alarms.notificationSettings())
        } catch (_: RuntimeException) {
            failed = true
        }
    }) {
        Text(if (failed) "请到系统设置 → 应用 → 通知开启" else "去设置")
    }
}

@Composable
internal fun PangguaiReminderDialog(
    device: LaundryDeviceSummary,
    alarms: PangguaiAlarms,
    dismiss: () -> Unit,
    submit: (PangguaiUiEvent) -> Unit,
) {
    var pickup by rememberSaveable { mutableStateOf(device.reminder?.isPickup ?: false) }
    var manual by rememberSaveable { mutableStateOf(!device.canFollow || device.reminder?.manual == true) }
    var input by rememberSaveable { mutableStateOf("") }
    var blocked by rememberSaveable { mutableStateOf(false) }
    var requestedMinutes by rememberSaveable { mutableStateOf<Int?>(null) }
    val context = LocalContext.current
    var showExactSettings by rememberSaveable { mutableStateOf(false) }
    var exactSettingsError by rememberSaveable { mutableStateOf<String?>(null) }
    val follow = !manual && device.canFollow
    val minutes = if (follow) 0 else input.toIntOrNull()?.takeIf { it in 1..240 }

    fun start(value: Int) {
        // A live estimate may have become stale while Android was asking for permission.
        if (!alarms.canNotify()) blocked = true
        else if (value != 0 || device.canFollow) submit(PangguaiUiEvent.StartReminder(device.deviceId, pickup, value))
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val requested = requestedMinutes
        requestedMinutes = null
        if (granted) requested?.let(::start) else blocked = true
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (blocked && alarms.canNotify()) blocked = false
        exactSettingsError = null
        showExactSettings = try {
            !alarms.canScheduleExact()
        } catch (_: RuntimeException) {
            exactSettingsError = "无法检查准时提醒设置，仍可使用普通提醒。"
            false
        }
    }

    AlertDialog(
        onDismissRequest = dismiss,
        shape = UjsRadius.cardShape,
        title = { Text(if (device.reminder == null) "设置提醒" else "更改提醒") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
            ) {
                Text(device.name, style = MaterialTheme.typography.titleSmall)
                ReminderChoice("排队", "取衣", pickup) { pickup = it }
                Text(
                    if (pickup) "预计结束前 3 分钟和结束时各提醒一次。"
                    else "预计结束前 3 分钟提醒排队。剩余不超过 3 分钟时立即提醒。",
                    style = MaterialTheme.typography.bodyMedium.tabularNumbers(),
                )
                if (device.canFollow) {
                    ReminderChoice("跟随设备", "手动计时", manual) { manual = it }
                }
                if (follow) {
                    Text(device.statusText, style = MaterialTheme.typography.bodyMedium.tabularNumbers())
                } else {
                    OutlinedTextField(
                        value = input,
                        onValueChange = {
                            if (it.length <= 3 && it.all(Char::isDigit)) {
                                manual = true
                                input = it
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("手动输入剩余时间") },
                        suffix = { Text("分钟") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        isError = input.isNotEmpty() && minutes == null,
                        supportingText = { Text("请输入 1 至 240 分钟") },
                        textStyle = MaterialTheme.typography.bodyLarge.tabularNumbers(),
                    )
                }
                Text(
                    if (showExactSettings) "Android 系统可能推迟后台提醒。允许“闹钟和提醒”可提高准时性。"
                    else "提醒时间以设备预估或手动输入为准，系统省电时通知可能延迟。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
                if (showExactSettings) {
                    TextButton(
                        modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
                        onClick = {
                            try {
                                context.startActivity(alarms.exactAlarmSettings())
                            } catch (_: RuntimeException) {
                                exactSettingsError = "无法打开设置。可在系统设置中搜索“闹钟和提醒”，或继续使用普通提醒。"
                            }
                        },
                    ) { Text("设置准时提醒（可选）") }
                }
                exactSettingsError?.let { message ->
                    Text(message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                if (blocked) {
                    Text("通知未开启。请在设置中允许胖乖生活提醒，再确认。", color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            if (blocked) {
                NotificationSettingsButton(alarms)
            } else {
                TextButton(
                    enabled = minutes != null && requestedMinutes == null,
                    onClick = {
                        if (minutes != null) {
                            if (alarms.needsPermission()) {
                                requestedMinutes = minutes
                                try {
                                    permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                                } catch (_: RuntimeException) {
                                    requestedMinutes = null
                                    blocked = true
                                }
                            } else start(minutes)
                        }
                    },
                ) { Text(if (device.reminder == null) "开启提醒" else "替换提醒") }
            }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("取消") } },
    )
}

@Composable
private fun ReminderChoice(first: String, second: String, isSecond: Boolean, onChange: (Boolean) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        listOf(first, second).forEachIndexed { index, label ->
            SegmentedButton(
                selected = isSecond == (index == 1),
                onClick = { onChange(index == 1) },
                shape = SegmentedButtonDefaults.itemShape(index, 2),
                modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
            ) { Text(label) }
        }
    }
}
