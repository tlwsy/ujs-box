package com.ujsbox.app.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import com.ujsbox.app.R
import com.ujsbox.app.PangguaiAlarms
import com.ujsbox.app.design.UjsEmptyStateView
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.feature.pangguai.LaundryDeviceSummary
import com.ujsbox.feature.pangguai.PangguaiHandoff
import com.ujsbox.feature.pangguai.PangguaiUiEvent
import com.ujsbox.feature.pangguai.PangguaiUiState
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private enum class DeviceAction { Rename, Link, Remove, Reminder }
private val updateFormat = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")

@Composable
internal fun PangguaiDeviceList(
    content: PangguaiUiState.Content,
    signedIn: Boolean,
    onLogin: () -> Unit,
    onScan: () -> Unit,
    onEvent: (PangguaiUiEvent) -> Unit,
    alarms: PangguaiAlarms,
) {
    var selection by rememberSaveable { mutableStateOf<String?>(null) }
    var action by rememberSaveable { mutableStateOf<DeviceAction?>(null) }

    // Keep recovery visible even when the list is scrolled or the order sheet is closed.
    content.pendingPayment?.let { pending ->
        Surface(
            modifier = Modifier.fillMaxWidth().padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.sm),
            color = MaterialTheme.colorScheme.tertiaryContainer,
            shape = UjsRadius.cardShape,
        ) {
            Row(
                Modifier.padding(start = UjsSpacing.md, end = UjsSpacing.xs, top = UjsSpacing.sm, bottom = UjsSpacing.sm),
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }) {
                    Text("付款待确认，请勿重复下单", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "${pending.priceText} · ${pending.deviceName}",
                        style = MaterialTheme.typography.bodyMedium.tabularNumbers(),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                TextButton(
                    onClick = { onEvent(PangguaiUiEvent.OpenPayment) },
                    modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
                ) { Text("查看原订单") }
            }
        }
    }

    // Keep device identity stable across countdown ticks; reminders remain first.
    val devices = content.devices.sortedBy { device ->
        when {
            device.reminder != null -> 0
            device.canFollow -> 1
            else -> 2
        }
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = UjsSpacing.lg, vertical = UjsSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        item(key = "pangguai-controls") {
            Surface(shape = UjsRadius.cardShape, color = MaterialTheme.colorScheme.surfaceContainer) {
                Column(Modifier.fillMaxWidth().padding(UjsSpacing.lg), verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                            Text(if (signedIn) "我的设备" else "设备预览", style = MaterialTheme.typography.titleLarge)
                            val count = devices.count { it.reminder != null }
                            Text("${devices.size} 台设备 · $count 个提醒", style = MaterialTheme.typography.labelLarge.tabularNumbers(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(
                            enabled = !content.isRefreshing,
                            onClick = { onEvent(PangguaiUiEvent.Refresh) },
                            modifier = Modifier.size(UjsTouchTarget.minimum),
                        ) {
                            Icon(painterResource(R.drawable.ic_refresh), stringResource(R.string.cd_refresh))
                        }
                        TextButton(
                            onClick = { if (signedIn) onEvent(PangguaiUiEvent.SignOut) else onLogin() },
                            modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
                        ) {
                            Text(if (signedIn) "退出登录" else "登录")
                        }
                    }
                    if (signedIn) content.balanceText?.let {
                        Text("账户余额 ¥$it", style = MaterialTheme.typography.titleMedium.tabularNumbers())
                    }
                    if (content.isRefreshing) LinearProgressIndicator(Modifier.fillMaxWidth())
                    Button(
                        onClick = if (signedIn) onScan else onLogin,
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier.fillMaxWidth().heightIn(min = UjsTouchTarget.minimum),
                    ) {
                        Icon(painterResource(R.drawable.ic_qr_code_scanner), null, Modifier.size(UjsSpacing.xl))
                        Text(if (signedIn) "扫码识别设备" else "登录后扫码", Modifier.padding(start = UjsSpacing.sm))
                    }
                    if (signedIn && content.catalog == null) content.handoff?.let { handoff ->
                        Text(handoff.deviceName, style = MaterialTheme.typography.titleMedium)
                        Text(
                            "跳转功能试用中。请在支付宝核对设备和金额。若未直达，请改用支付宝「扫一扫」。",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        PangguaiHandoffButton(handoff, onEvent)
                    }
                    if (devices.isEmpty() || devices.any { it.isLocalOnly }) {
                        Text("扫描洗衣机或吹风机机身码。没有在线状态时，可先命名，再关联同一台在线设备。",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        if (content.isOfflineCached || !content.inlineNotice.isNullOrBlank()) {
            item(key = "pangguai-notice") {
                val message = listOfNotNull(
                    if (content.isOfflineCached) "部分信息来自缓存" else null,
                    content.inlineNotice?.takeIf(String::isNotBlank),
                ).joinToString(" · ")
                Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = UjsRadius.smallShape) {
                    Text(message, Modifier.fillMaxWidth().padding(UjsSpacing.md), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (content.devices.isEmpty()) {
            item(key = "pangguai-empty") {
                UjsEmptyStateView(
                    iconRes = R.drawable.ic_local_laundry_service,
                    title = "暂无设备",
                    description = "扫码添加设备，或刷新同步使用记录。没有在线剩余时间时，也可以手动设置提醒。",
                )
            }
        }
        items(devices, key = { it.deviceId }) { device ->
            DeviceCard(device, signedIn, onEvent) {
                selection = device.deviceId
                action = it
            }
        }
    }

    // A real order can outlive the catalog that created it.
    content.payment?.let { payment ->
        PangguaiCheckoutSheet(payment, onEvent)
        return
    }

    // Scans can open a catalog without a local card selection.
    content.catalog?.let { catalog ->
        PangguaiCatalogDialog(catalog, alarms, onEvent)
        return
    }

    // Follow the latest summary while a dialog is open; do not reset edits on a timer tick.
    val device = content.devices.find { it.deviceId == selection } ?: return
    val dismiss = { action = null; selection = null }
    val submit: (PangguaiUiEvent) -> Unit = { event ->
        dismiss()
        onEvent(event)
    }
    when (action) {
        DeviceAction.Reminder -> PangguaiReminderDialog(device, alarms, dismiss, submit)
        DeviceAction.Rename -> RenameDialog(device, dismiss, submit)
        DeviceAction.Link -> LinkDialog(device, content.devices.filterNot { it.isLocalOnly }, dismiss, submit)
        DeviceAction.Remove -> AlertDialog(
            onDismissRequest = dismiss,
            shape = UjsRadius.cardShape,
            title = { Text("移除保存的设备？") },
            text = { Text("将移除「${device.name}」及其提醒。最近使用记录不受影响。") },
            confirmButton = {
                TextButton(onClick = { submit(PangguaiUiEvent.RemoveSavedDevice(device.deviceId)) }) {
                    Text("移除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = dismiss) { Text("取消") } },
        )
        null -> Unit
    }
}

@Composable
internal fun PangguaiHandoffButton(handoff: PangguaiHandoff, onEvent: (PangguaiUiEvent) -> Unit) {
    val context = LocalContext.current
    FilledTonalButton(
        onClick = {
            val opened = handoff.takeLaunchUri()?.let { context.openPangguaiCode(it) } ?: false
            onEvent(PangguaiUiEvent.HandoffResult(handoff, opened))
        },
        shape = UjsRadius.capsuleShape,
        modifier = Modifier.fillMaxWidth().heightIn(min = UjsTouchTarget.minimum),
    ) {
        Text("用支付宝打开机身码")
    }
}

private fun Context.openPangguaiCode(value: String): Boolean = try {
    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(value)).setPackage("com.eg.android.AlipayGphone"))
    true
} catch (_: ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
}

private val LaundryDeviceSummary.description: String
    get() = listOf(categoryLabel, locationLabel).filter(String::isNotBlank).joinToString(" · ")

@Composable
private fun DeviceCard(
    device: LaundryDeviceSummary,
    signedIn: Boolean,
    onEvent: (PangguaiUiEvent) -> Unit,
    onAction: (DeviceAction) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Surface(shape = UjsRadius.cardShape, color = colors.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(UjsSpacing.lg), verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md)) {
                if (device.reminder != null) {
                    Icon(painterResource(R.drawable.ic_calendar_today), "已设置提醒", tint = colors.primary)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                    Text(device.name, style = type.titleMedium)
                    val source = when {
                        device.isLocalOnly -> "本机设备"
                        device.isSaved -> "已保存"
                        else -> "最近使用"
                    }
                    Text(
                        listOf(source, device.description).filter(String::isNotBlank).joinToString(" · "),
                        style = type.bodySmall, color = colors.onSurfaceVariant,
                    )
                }
                if (device.isSaved) {
                    IconButton(
                        onClick = { onAction(DeviceAction.Remove) },
                        modifier = Modifier.defaultMinSize(minWidth = UjsTouchTarget.minimum, minHeight = UjsTouchTarget.minimum),
                    ) {
                        Icon(painterResource(R.drawable.ic_delete), stringResource(R.string.cd_delete_device))
                    }
                }
            }
            if (device.reminder == null && device.canFollow) {
                Text("预计剩余 ${device.remainingMinutes} 分钟", style = type.headlineSmall.tabularNumbers(), color = colors.primary)
                Text("设备使用中", style = type.labelLarge, color = colors.onSurfaceVariant)
            } else {
                Text(device.statusText, style = type.titleSmall.tabularNumbers(), color = when {
                    device.hasFault -> colors.error
                    device.isStale || !device.statusKnown -> colors.onSurfaceVariant
                    else -> colors.primary
                })
            }
            device.reminder?.let { timer ->
                Surface(shape = UjsRadius.smallShape, color = colors.secondaryContainer, contentColor = colors.onSecondaryContainer) {
                    Row(
                        Modifier.fillMaxWidth().padding(start = UjsSpacing.md, end = UjsSpacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f).padding(vertical = UjsSpacing.xs)) {
                            val kind = if (timer.isPickup) "取衣" else "排队"
                            val mode = if (timer.manual) "手动计时" else "跟随设备"
                            Text("$kind · $mode", style = type.labelMedium)
                            Text(timer.countdownText, style = type.headlineSmall.tabularNumbers())
                        }
                        TextButton(
                            onClick = { onEvent(PangguaiUiEvent.CancelReminder(device.deviceId)) },
                            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) { Text("取消提醒") }
                    }
                }
            }
            if (!device.isLocalOnly && device.lastUpdatedMillis > 0) {
                val updated = remember(device.lastUpdatedMillis) {
                    updateFormat.format(Instant.ofEpochMilli(device.lastUpdatedMillis).atZone(ZoneId.systemDefault()))
                }
                Text("更新于 $updated", style = type.bodySmall.tabularNumbers(), color = colors.onSurfaceVariant)
            }
            HorizontalDivider(color = colors.outlineVariant)
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm, Alignment.End),
            ) {
                if (signedIn && !device.isLocalOnly) {
                    TextButton(
                        onClick = { onEvent(PangguaiUiEvent.OpenCatalog(device.deviceId)) },
                        modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
                    ) { Text("模式与价格") }
                }
                if (device.isLocalOnly) {
                    TextButton(
                        onClick = { onAction(DeviceAction.Rename) },
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) { Text("命名") }
                    TextButton(
                        onClick = { onAction(DeviceAction.Link) },
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) { Text("关联设备") }
                }
                FilledTonalButton(
                    onClick = { onAction(DeviceAction.Reminder) },
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text(if (device.reminder == null) "设置提醒" else "更改提醒")
                }
            }
        }
    }
}

@Composable
private fun RenameDialog(device: LaundryDeviceSummary, dismiss: () -> Unit, submit: (PangguaiUiEvent) -> Unit) {
    var name by rememberSaveable { mutableStateOf(device.name) }
    AlertDialog(
        onDismissRequest = dismiss,
        shape = UjsRadius.cardShape,
        title = { Text("给本机设备命名") },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { if (it.length <= 32 && it.none(Char::isISOControl)) name = it },
                singleLine = true,
                label = { Text("设备名称") },
                supportingText = { Text("${name.length} / 32", style = MaterialTheme.typography.bodySmall.tabularNumbers()) },
            )
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && name.trim() != device.name,
                onClick = { submit(PangguaiUiEvent.RenameDevice(device.deviceId, name.trim())) },
            ) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("取消") } },
    )
}

@Composable
private fun LinkDialog(
    device: LaundryDeviceSummary,
    targets: List<LaundryDeviceSummary>,
    dismiss: () -> Unit,
    submit: (PangguaiUiEvent) -> Unit,
) {
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val target = targets.find { it.deviceId == selected }
    AlertDialog(
        onDismissRequest = dismiss,
        shape = UjsRadius.cardShape,
        title = { Text("关联在线设备") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
                if (targets.isEmpty()) {
                    Text("列表中还没有在线设备。请刷新使用记录或扫描在线设备码，再回来关联。")
                } else {
                    Text("请选择与「${device.name}」对应的同一台设备。确认后两条记录将合并，请先核对名称和位置。")
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = UjsSpacing.xxxl * 10)
                            .selectableGroup(),
                        verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                    ) {
                        items(targets, key = { it.deviceId }) { candidate ->
                            val checked = selected == candidate.deviceId
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = UjsTouchTarget.minimum)
                                    .selectable(checked, role = Role.RadioButton) { selected = candidate.deviceId }
                                    .padding(vertical = UjsSpacing.sm),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md),
                            ) {
                                RadioButton(selected = checked, onClick = null)
                                Column {
                                    Text(candidate.name, style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        listOf(candidate.description, candidate.statusText).filter(String::isNotBlank).joinToString(" · "),
                                        style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = target != null,
                onClick = { target?.let { submit(PangguaiUiEvent.LinkDevice(device.deviceId, it.deviceId)) } },
            ) { Text("确认关联") }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("取消") } },
    )
}
