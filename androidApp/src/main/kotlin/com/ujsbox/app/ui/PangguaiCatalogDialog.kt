package com.ujsbox.app.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.ujsbox.app.PangguaiAlarms
import com.ujsbox.app.R
import com.ujsbox.app.design.UjsEmptyStateView
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.feature.pangguai.LaundryCatalog
import com.ujsbox.feature.pangguai.LaundryServiceOption
import com.ujsbox.feature.pangguai.PangguaiUiEvent

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PangguaiCatalogDialog(
    catalog: LaundryCatalog,
    alarms: PangguaiAlarms,
    onEvent: (PangguaiUiEvent) -> Unit,
) {
    val close = { onEvent(PangguaiUiEvent.CloseCatalog) }
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    ModalBottomSheet(
        onDismissRequest = close,
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        ),
        shape = UjsRadius.sheetShape,
        containerColor = colors.surfaceContainerLow,
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = UjsSpacing.lg)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("模式与价格", Modifier.weight(1f), style = type.titleLarge)
                TextButton(onClick = close, modifier = Modifier.heightIn(min = UjsTouchTarget.minimum)) {
                    Text("关闭")
                }
            }
            catalog.notice?.let { notice ->
                Surface(shape = UjsRadius.smallShape, color = colors.secondaryContainer) {
                    Text(
                        notice,
                        Modifier.fillMaxWidth().padding(UjsSpacing.md).semantics { liveRegion = LiveRegionMode.Polite },
                        style = type.bodyMedium.tabularNumbers(),
                    )
                }
            }
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding()
                    .padding(top = UjsSpacing.sm, bottom = UjsSpacing.xxl),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
            ) {
                Text(catalog.deviceName, style = type.titleMedium.tabularNumbers())
                Text(
                    "点选仅核价，不下单。模式不会同步，请在支付宝重新确认。价格以官方为准。部分模式可下滑设置取衣提醒。",
                    style = type.bodyMedium, color = colors.onSurfaceVariant,
                )
                CatalogOptions(catalog, onEvent)
                val handoff = catalog.handoff
                if (handoff != null) {
                    PangguaiHandoffButton(handoff, onEvent)
                } else {
                    Text("如需启动设备，可用支付宝「扫一扫」扫描机身码。", style = type.bodyMedium)
                }
                val selected = catalog.selected
                if (selected != null && catalog.canSetPickup) {
                    HorizontalDivider()
                    ModePickupReminder(selected, alarms) { onEvent(PangguaiUiEvent.StartModeTimer(selected)) }
                }
            }
        }
    }
}

@Composable
private fun CatalogOptions(catalog: LaundryCatalog, onEvent: (PangguaiUiEvent) -> Unit) {
    val type = MaterialTheme.typography
    val error = catalog.errorMessage
    when {
        catalog.loading -> {
            Text("正在加载模式与价格…", style = type.bodyMedium)
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        error != null -> {
            Text(error, style = type.bodyMedium, color = MaterialTheme.colorScheme.error)
            TextButton(
                onClick = { onEvent(PangguaiUiEvent.OpenCatalog(catalog.deviceId)) },
                modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
            ) { Text("重试") }
        }
        catalog.options.isEmpty() -> UjsEmptyStateView(
            iconRes = R.drawable.ic_local_laundry_service,
            title = "暂无可选模式",
            description = "请在胖乖官方页面查看此设备的服务和价格。",
        )
        else -> Column(
            Modifier.selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
        ) {
            val priceStatus = if (catalog.checkingPrice) "正在核价…" else catalog.priceNotice
            catalog.options.forEach { option ->
                ServiceOptionRow(option, selected = catalog.selected === option, priceStatus = priceStatus) {
                    onEvent(PangguaiUiEvent.SelectService(option))
                }
            }
        }
    }
}

@Composable
private fun ServiceOptionRow(
    option: LaundryServiceOption,
    selected: Boolean,
    priceStatus: String?,
    onSelect: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Surface(
        shape = UjsRadius.cardShape,
        color = if (selected) colors.primaryContainer else colors.surfaceContainer,
    ) {
        Row(
            Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = onSelect)
                .heightIn(min = UjsTouchTarget.minimum).padding(UjsSpacing.md),
            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = selected, onClick = null)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(option.title, Modifier.padding(end = UjsSpacing.sm), style = type.titleMedium.tabularNumbers())
                    Text(option.priceText, style = type.titleMedium.tabularNumbers())
                }
                if (selected && !priceStatus.isNullOrBlank()) {
                    Text(
                        priceStatus,
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        style = type.labelLarge.tabularNumbers(),
                    )
                }
                if (option.durationText.isNotBlank()) Text(option.durationText, style = type.bodyMedium.tabularNumbers())
                if (option.detailText.isNotBlank()) Text(option.detailText, style = type.bodySmall.tabularNumbers())
            }
        }
    }
}

@Composable
private fun ModePickupReminder(option: LaundryServiceOption, alarms: PangguaiAlarms, onConfirm: () -> Unit) {
    var canNotify by remember { mutableStateOf(alarms.canNotify()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { canNotify = alarms.canNotify() }
    Text("本地预计取衣提醒", style = MaterialTheme.typography.titleMedium)
    Text(
        "「${option.title}」${option.durationText}。从点击“设置提醒”开始计时，提醒不是订单回执。",
        style = MaterialTheme.typography.bodyMedium.tabularNumbers(), color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (canNotify) {
        Button(
            onClick = {
                canNotify = alarms.canNotify()
                if (canNotify) onConfirm()
            },
            shape = UjsRadius.capsuleShape,
            modifier = Modifier.fillMaxWidth().heightIn(min = UjsTouchTarget.minimum),
        ) { Text("我已自行启动洗衣，设置提醒") }
    } else {
        // Permission never starts a timer. Confirm against the current selection after returning.
        val context = LocalContext.current
        var denied by remember { mutableStateOf(false) }
        var settingsFailed by remember { mutableStateOf(false) }
        val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            canNotify = granted && alarms.canNotify()
            denied = !canNotify
        }
        val request = !denied && alarms.needsPermission()
        Text(
            if (settingsFailed) "无法打开设置，请在系统设置中允许胖乖生活提醒。" else "请先开启通知，再确认设置取衣提醒。",
            style = MaterialTheme.typography.bodyMedium,
            color = if (request) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
        )
        TextButton(
            onClick = {
                try {
                    if (request) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    else context.startActivity(alarms.notificationSettings())
                } catch (_: RuntimeException) {
                    if (request) denied = true else settingsFailed = true
                }
            },
            modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
        ) { Text(if (request) "允许通知" else "去设置") }
    }
}
