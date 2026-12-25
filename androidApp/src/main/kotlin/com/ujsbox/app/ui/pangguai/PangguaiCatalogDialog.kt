package com.ujsbox.app.ui.pangguai

import android.Manifest
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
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
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.runtime.saveable.rememberSaveable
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
import com.ujsbox.app.AndroidWasherOrderAuthority
import com.ujsbox.app.BuildConfig
import com.ujsbox.app.PangguaiAlarms
import com.ujsbox.app.PangguaiAlipay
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
    val scrollState = rememberScrollState()
    val context = LocalContext.current
    var pendingAlipayOption by remember { mutableStateOf<LaundryServiceOption?>(null) }
    var locationDeniedNotice by rememberSaveable(catalog.deviceId) { mutableStateOf<String?>(null) }
    val checkout = catalog.checkout
    if (BuildConfig.DEBUG && checkout != null) {
        PangguaiCheckoutSheet(checkout, onEvent)
        return
    }

    val activity = LocalActivity.current as? ComponentActivity
    val ready = !catalog.loading && catalog.errorMessage == null && catalog.options.isNotEmpty()
    val directAvailable = ready && activity != null && catalog.directPaymentAvailable &&
        catalog.options.any { it.supportsSinglePayment }
    val selected = catalog.selected
    val canPaySelected = directAvailable && selected != null && selected.supportsSinglePayment

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        val option = pendingAlipayOption
        pendingAlipayOption = null
        if (AndroidWasherOrderAuthority.hasLocationPermission(context)) {
            locationDeniedNotice = null
            if (option != null && activity != null) {
                PangguaiAlipay.cashier(activity)?.let { cashier ->
                    onEvent(PangguaiUiEvent.PayWithAlipay(option, cashier))
                }
            }
        } else {
            locationDeniedNotice = "胖乖下单需要获取当前位置，请允许定位权限后重试。"
        }
    }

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
                Modifier.fillMaxWidth().verticalScroll(scrollState).navigationBarsPadding()
                    .padding(top = UjsSpacing.sm, bottom = UjsSpacing.xxl),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
            ) {
                Text(catalog.deviceName, style = type.titleMedium.tabularNumbers())
                if (ready && selected == null) {
                    Text(
                        if (directAvailable) "选择模式后即可用支付宝付款。" else "点选模式查看实时价格。",
                        style = type.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
                locationDeniedNotice?.let { warning ->
                    Text(
                        warning,
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        style = type.bodyMedium,
                        color = colors.error,
                    )
                }
                CatalogOptions(
                    catalog = catalog,
                    onRetry = { onEvent(PangguaiUiEvent.OpenCatalog(catalog.deviceId)) },
                ) { option ->
                    locationDeniedNotice = null
                    onEvent(PangguaiUiEvent.SelectService(option))
                }
                if (canPaySelected) {
                    val chosen = selected
                    val hostActivity = activity
                    Button(
                        onClick = {
                            if (AndroidWasherOrderAuthority.hasLocationPermission(context)) {
                                locationDeniedNotice = null
                                PangguaiAlipay.cashier(hostActivity)?.let { cashier ->
                                    onEvent(PangguaiUiEvent.PayWithAlipay(chosen, cashier))
                                }
                            } else {
                                pendingAlipayOption = chosen
                                locationPermissionLauncher.launch(
                                    arrayOf(
                                        Manifest.permission.ACCESS_COARSE_LOCATION,
                                        Manifest.permission.ACCESS_FINE_LOCATION,
                                    )
                                )
                            }
                        },
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier.fillMaxWidth().heightIn(min = UjsTouchTarget.waterPrimary),
                    ) {
                        Text(
                            "支付宝付款 ${chosen.priceText}",
                            style = type.titleSmall.tabularNumbers(),
                        )
                    }
                } else if (ready && (!directAvailable || (selected != null && !selected.supportsSinglePayment))) {
                    val handoff = catalog.handoff
                    if (handoff != null) {
                        PangguaiHandoffButton(handoff, onEvent)
                        Text(
                            "跳转支付宝后请选择模式并启动。",
                            style = type.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    } else {
                        Text(
                            if (selected != null && !selected.supportsSinglePayment)
                                "该模式暂不支持直接下单，请用支付宝扫一扫启动。"
                            else
                                "暂不支持在此直接付款，请用支付宝扫一扫启动。",
                            style = type.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
                if (selected != null && catalog.canSetPickup) {
                    HorizontalDivider()
                    ModePickupReminder(selected, alarms) { onEvent(PangguaiUiEvent.StartModeTimer(selected)) }
                }
            }
        }
    }
}

@Composable
private fun CatalogOptions(
    catalog: LaundryCatalog,
    onRetry: () -> Unit,
    onSelect: (LaundryServiceOption) -> Unit,
) {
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
                onClick = onRetry,
                modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
            ) { Text("重试") }
        }
        catalog.options.isEmpty() -> UjsEmptyStateView(
            iconRes = R.drawable.ic_local_laundry_service,
            title = "暂无可选模式",
            description = "请在胖乖生活查看该设备的可用模式。",
        )
        else -> Column(
            Modifier.selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
        ) {
            val priceStatus = if (catalog.checkingPrice) "正在核价…" else catalog.priceNotice
            catalog.options.forEach { option ->
                ServiceOptionRow(
                    option = option,
                    selected = catalog.selected === option,
                    priceStatus = priceStatus,
                ) { onSelect(option) }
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
            Modifier.fillMaxWidth()
                .selectable(selected, role = Role.RadioButton, onClick = onSelect)
                .heightIn(min = UjsTouchTarget.minimum)
                .padding(UjsSpacing.md),
            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = selected, onClick = null)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(option.title, Modifier.padding(end = UjsSpacing.sm), style = type.titleMedium.tabularNumbers())
                    Text(option.priceText, style = type.titleMedium.tabularNumbers())
                }
                if (option.durationText.isNotBlank()) {
                    Text(option.durationText, style = type.bodyMedium.tabularNumbers(), color = colors.onSurfaceVariant)
                }
                if (selected && !priceStatus.isNullOrBlank()) {
                    Text(
                        priceStatus,
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        style = type.labelLarge.tabularNumbers(),
                        color = colors.primary,
                    )
                }
                if (option.detailText.isNotBlank()) {
                    Text(option.detailText, style = type.bodySmall.tabularNumbers(), color = colors.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun ModePickupReminder(option: LaundryServiceOption, alarms: PangguaiAlarms, onConfirm: () -> Unit) {
    var canNotify by remember { mutableStateOf(alarms.canNotify()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { canNotify = alarms.canNotify() }
    Text(
        "已通过其他方式启动？可按「${option.title}」（${option.durationText}）设置取衣提醒。",
        style = MaterialTheme.typography.bodySmall.tabularNumbers(),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (canNotify) {
        OutlinedButton(
            onClick = {
                canNotify = alarms.canNotify()
                if (canNotify) onConfirm()
            },
            shape = UjsRadius.capsuleShape,
            modifier = Modifier.fillMaxWidth().heightIn(min = UjsTouchTarget.minimum),
        ) { Text("设置取衣提醒") }
    } else {
        val context = LocalContext.current
        var denied by remember { mutableStateOf(false) }
        var settingsFailed by remember { mutableStateOf(false) }
        val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            canNotify = granted && alarms.canNotify()
            denied = !canNotify
        }
        val request = !denied && alarms.needsPermission()
        Text(
            if (settingsFailed) "请在系统设置中开启通知权限。" else "开启通知权限后即可接收取衣提醒。",
            style = MaterialTheme.typography.bodySmall,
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
