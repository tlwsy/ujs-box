package com.ujsbox.app.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ujsbox.app.BuildConfig
import com.ujsbox.app.R
import com.ujsbox.app.PangguaiAlarms
import com.ujsbox.app.UjsBoxApplication
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsEmptyStateView
import com.ujsbox.app.design.UjsErrorStateView
import com.ujsbox.app.design.UjsLoadingSkeleton
import com.ujsbox.app.design.UjsMaintenanceStateView
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.app.design.toReadableMessage
import com.ujsbox.core.common.DomainError
import com.ujsbox.feature.pangguai.PangguaiAuthState
import com.ujsbox.feature.pangguai.PangguaiPreset
import com.ujsbox.feature.pangguai.PangguaiUiEvent
import com.ujsbox.feature.pangguai.PangguaiUiState
import com.ujsbox.feature.pangguai.PangguaiViewModel
import com.ujsbox.feature.quzhi.QuzhiAccountState
import com.ujsbox.feature.quzhi.QuzhiViewModel
import com.ujsbox.feature.quzhi.WaterChannel
import com.ujsbox.feature.quzhi.WaterPhase
import com.ujsbox.feature.quzhi.WaterSessionSnapshot
import com.ujsbox.feature.quzhi.WaterSessionUiEvent
import com.ujsbox.feature.quzhi.WaterSessionUiState
import com.ujsbox.feature.quzhi.WaterStopTrigger
import kotlinx.coroutines.delay

private const val WATER_TAP_GUARD_MS = 1_000L
private val MacIdentifierRegex = Regex("(?i)([0-9a-f]{2}[:-]){5}[0-9a-f]{2}|[0-9a-f]{12}")

private enum class PendingBleRequest {
    SCAN,
    FALLBACK_SWITCH,
}

@Composable
internal fun WaterOrderNotice(viewModel: QuzhiViewModel, onOpen: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val label = when (state) {
        is WaterSessionUiState.Starting -> "饮水机正在启动"
        is WaterSessionUiState.Dispensing -> "饮水机正在出水，可按机身停止键结束"
        is WaterSessionUiState.StoppingConfirming -> "停水结算确认中"
        is WaterSessionUiState.ReconcilingUnsettled -> "饮水订单尚未结算，请核对"
        is WaterSessionUiState.BlePermissionNeeded -> "弱网兜底需要处理蓝牙权限"
        else -> return
    }
    Surface(
        onClick = onOpen,
        shape = UjsRadius.cardShape,
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        modifier = Modifier.padding(horizontal = UjsSpacing.lg).fillMaxWidth().heightIn(min = UjsTouchTarget.waterPrimary),
    ) {
        Row(Modifier.padding(UjsSpacing.md), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
            Icon(painterResource(R.drawable.ic_warning), null)
            Text(label, Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.labelLarge)
            Icon(painterResource(R.drawable.ic_chevron_right), "返回控水页")
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun QuzhiWaterPane(viewModel: QuzhiViewModel, scanOnEntry: Boolean, onScanConsumed: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val accountState by viewModel.accountState.collectAsStateWithLifecycle()
    val bleScanResults by viewModel.bleScanResults.collectAsStateWithLifecycle()

    var showLoginSheet by remember { mutableStateOf(false) }
    var showQrScanner by remember { mutableStateOf(false) }
    val canScan = state is WaterSessionUiState.Idle
    LaunchedEffect(scanOnEntry, canScan) {
        if (!canScan) showQrScanner = false
        if (scanOnEntry) {
            onScanConsumed()
            showQrScanner = canScan
        }
    }

    var showManualTools by rememberSaveable { mutableStateOf(false) }
    var macInput by rememberSaveable { mutableStateOf("") }
    var pendingBleRequest by remember { mutableStateOf<PendingBleRequest?>(null) }
    var permissionDeniedNote by remember { mutableStateOf<String?>(null) }

    val blePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        val action = pendingBleRequest
        pendingBleRequest = null
        val allGranted = grants.values.isNotEmpty() && grants.values.all { it }
        if (allGranted) {
            permissionDeniedNote = null
            when (action) {
                PendingBleRequest.SCAN -> viewModel.onEvent(WaterSessionUiEvent.ScanBleDevices)
                PendingBleRequest.FALLBACK_SWITCH -> viewModel.onEvent(WaterSessionUiEvent.SwitchToBleFallback)
                null -> Unit
            }
        } else {
            permissionDeniedNote = "未授予蓝牙扫描/连接权限，仅可使用 4G 云端主通道。"
            if (action == PendingBleRequest.FALLBACK_SWITCH) {
                viewModel.onEvent(WaterSessionUiEvent.SwitchToBleFallback)
            }
        }
    }

    LaunchedEffect(accountState) {
        if (accountState is QuzhiAccountState.SignedIn) {
            showLoginSheet = false
        }
    }

    when (val current = state) {
        WaterSessionUiState.Loading -> UjsLoadingSkeleton()

        is WaterSessionUiState.Maintenance -> UjsMaintenanceStateView(notice = current.notice)

        is WaterSessionUiState.Error -> Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            UjsErrorStateView(
                error = current.error,
                onRetry = { viewModel.onEvent(WaterSessionUiEvent.Reconcile) },
            )
            if (accountState !is QuzhiAccountState.SignedIn) {
                OutlinedButton(
                    onClick = { showLoginSheet = true },
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("登录趣智账号")
                }
            }
        }

        is WaterSessionUiState.Idle -> {
            // Suppress duplicate taps before the shared controller publishes Starting.
            var startingDevice by remember { mutableStateOf<String?>(null) }
            LaunchedEffect(startingDevice) {
                if (startingDevice != null) {
                    delay(WATER_TAP_GUARD_MS)
                    startingDevice = null
                }
            }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(UjsSpacing.lg),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
            ) {
                item(key = "quzhi-channel-banner") {
                    ChannelStatusBanner(
                        statusText = "正常联网时无需开启蓝牙",
                    )
                }

                item(key = "quzhi-account-card") {
                    QuzhiAccountCard(
                        accountState = accountState,
                        onOpenLogin = { showLoginSheet = true },
                        onRefreshAccount = { viewModel.onEvent(WaterSessionUiEvent.RefreshAccount) },
                        onSignOut = { viewModel.onEvent(WaterSessionUiEvent.SignOut) },
                    )
                }

                item(key = "quzhi-scanner-card") {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = UjsRadius.cardShape,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(UjsSpacing.lg),
                            verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
                        ) {
                            Text(
                                text = "扫码绑定饮水机",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )

                            Button(
                                onClick = { showQrScanner = true },
                                shape = UjsRadius.capsuleShape,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = UjsTouchTarget.waterPrimary),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_qr_code_scanner),
                                        contentDescription = stringResource(R.string.cd_scan_qr),
                                        modifier = Modifier.size(UjsSpacing.xl),
                                    )
                                    Text("扫码绑定饮水机")
                                }
                            }

                            TextButton(
                                onClick = { showManualTools = !showManualTools },
                                modifier = Modifier
                                    .align(Alignment.End)
                                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                            ) {
                                Text(if (showManualTools) "收起手动与蓝牙工具" else "手动输入 MAC 或蓝牙检索")
                            }

                            if (showManualTools) {
                                HorizontalDivider()
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    OutlinedTextField(
                                        value = macInput,
                                        onValueChange = { macInput = it },
                                        label = { Text("设备 MAC") },
                                        placeholder = { Text("如 C0:12:34:56:78:9A") },
                                        singleLine = true,
                                        textStyle = MaterialTheme.typography.bodyMedium.tabularNumbers(),
                                        modifier = Modifier.weight(1f),
                                    )
                                    Button(
                                        onClick = { viewModel.onEvent(WaterSessionUiEvent.LookupDeviceByMac(macInput.trim())) },
                                        enabled = macInput.isNotBlank(),
                                        shape = UjsRadius.capsuleShape,
                                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                                    ) {
                                        Text("绑定")
                                    }
                                }

                                OutlinedButton(
                                    onClick = {
                                        pendingBleRequest = PendingBleRequest.SCAN
                                        blePermissionLauncher.launch(requiredBlePermissions())
                                    },
                                    shape = UjsRadius.capsuleShape,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                                    ) {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_bluetooth),
                                            contentDescription = null,
                                            modifier = Modifier.size(UjsSpacing.xl),
                                        )
                                        Text("扫描附近蓝牙水控（弱网兜底）")
                                    }
                                }

                                permissionDeniedNote?.let { note ->
                                    Text(
                                        text = note,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }

                                if (bleScanResults.isNotEmpty()) {
                                    HorizontalDivider()
                                    Text(
                                        text = "已发现附近设备（KLCXKJ-Water）",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                    bleScanResults.forEach { adv ->
                                        Surface(
                                            color = MaterialTheme.colorScheme.surfaceContainer,
                                            shape = UjsRadius.cardShape,
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(UjsSpacing.md),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                            ) {
                                                Column(
                                                    modifier = Modifier.weight(1f),
                                                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                                                ) {
                                                    Text(
                                                        text = adv.name ?: "KLCXKJ-Water",
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        color = MaterialTheme.colorScheme.onSurface,
                                                    )
                                                    Text(
                                                        text = "${adv.identifier} · ${adv.rssi} dBm",
                                                        style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    )
                                                }
                                                if (MacIdentifierRegex.matches(adv.identifier)) {
                                                    TextButton(
                                                        onClick = { macInput = adv.identifier },
                                                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                                                    ) {
                                                        Text("填入 MAC")
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (current.devices.isEmpty()) {
                    item(key = "quzhi-empty-devices") {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            shape = UjsRadius.cardShape,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(UjsSpacing.lg),
                                verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                            ) {
                                Text(
                                    text = "暂无已保存饮水设备",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = "使用步骤：① 短信或密码登录趣智账号 → ② 点击「扫码绑定饮水机」扫描机身二维码 → ③ 点击设备卡片「开启出水」（4G 主通道直控，弱网可切 BLE）。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                } else {
                    items(current.devices, key = { it.deviceId }) { device ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            shape = UjsRadius.cardShape,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(UjsSpacing.lg),
                                verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                                    ) {
                                        Text(
                                            text = device.name,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                        Text(
                                            text = "设备编号：${device.deviceId}",
                                            style = MaterialTheme.typography.bodyMedium.tabularNumbers(),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    IconButton(
                                        onClick = { viewModel.onEvent(WaterSessionUiEvent.RemoveSavedDevice(device.deviceId)) },
                                        modifier = Modifier.defaultMinSize(
                                            minWidth = UjsTouchTarget.minimum,
                                            minHeight = UjsTouchTarget.minimum,
                                        ),
                                    ) {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_delete),
                                            contentDescription = stringResource(R.string.cd_delete_device),
                                        )
                                    }
                                }
                                Button(
                                    enabled = startingDevice == null,
                                    onClick = {
                                        if (startingDevice == null) {
                                            startingDevice = device.deviceId
                                            viewModel.onEvent(WaterSessionUiEvent.Start(device.deviceId))
                                        }
                                    },
                                    shape = UjsRadius.capsuleShape,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = UjsTouchTarget.waterPrimary),
                                ) {
                                    Text(if (startingDevice == device.deviceId) "正在启动…" else "开启出水（4G 主通道）")
                                }
                            }
                        }
                    }
                }
            }
        }

        is WaterSessionUiState.Starting -> ActiveWaterSessionCard(
            session = current.session,
            bannerTitle = "正在启动饮水机",
            statusNote = "正在等待设备确认。若已出水，可直接按机身停止键结束。",
            primaryLabel = "正在启动…",
            primaryEnabled = false,
            isStopPrimary = true,
            onPrimaryClick = {},
            onSecondarySyncClick = { viewModel.onEvent(WaterSessionUiEvent.SyncDeviceStop) },
            onSwitchBleClick = { viewModel.onEvent(WaterSessionUiEvent.SwitchToBleFallback) },
        )

        is WaterSessionUiState.Dispensing -> ActiveWaterSessionCard(
            session = current.session,
            bannerTitle = "正在出水",
            statusNote = "可在此点击停水，或直接按机身停止键结束。若在机身按停止键，可点击同步或等待状态回执。",
            primaryLabel = "点击停水结算",
            primaryEnabled = true,
            isStopPrimary = true,
            onPrimaryClick = { viewModel.onEvent(WaterSessionUiEvent.Stop) },
            onSecondarySyncClick = { viewModel.onEvent(WaterSessionUiEvent.SyncDeviceStop) },
            onSwitchBleClick = { viewModel.onEvent(WaterSessionUiEvent.SwitchToBleFallback) },
        )

        is WaterSessionUiState.StoppingConfirming -> ActiveWaterSessionCard(
            session = current.session,
            bannerTitle = "停水结算确认中",
            statusNote = "正在等待云端或设备确认。若仍有水流，请按机身停止键。结算前请勿重复开启。",
            primaryLabel = "结算确认中…",
            primaryEnabled = false,
            isStopPrimary = true,
            onPrimaryClick = {},
            onSecondarySyncClick = { viewModel.onEvent(WaterSessionUiEvent.SyncDeviceStop) },
            onSwitchBleClick = null,
        )

        is WaterSessionUiState.ReconcilingUnsettled -> {
            val semantic = LocalUjsSemanticColors.current
            val vendorOrderState = remember(current.session.orderId) { TextFieldState() }
            LaunchedEffect(current.canBindOrder) {
                if (!current.canBindOrder && vendorOrderState.text.isNotEmpty()) {
                    vendorOrderState.edit { replace(0, length, "") }
                }
            }
            DisposableEffect(current.session.orderId) {
                onDispose {
                    if (vendorOrderState.text.isNotEmpty()) {
                        vendorOrderState.edit { replace(0, length, "") }
                    }
                }
            }
            var confirmArchiveSubmitted by remember(
                current.session.orderId,
                current.archiveConfirmationRequested,
            ) { mutableStateOf(false) }

            if (current.canArchive && current.archiveConfirmationRequested) {
                AlertDialog(
                    onDismissRequest = {
                        if (!confirmArchiveSubmitted) {
                            viewModel.onEvent(
                                WaterSessionUiEvent.ConfirmArchive(
                                    orderId = current.session.orderId,
                                    officialVerified = false,
                                ),
                            )
                        }
                    },
                    shape = UjsRadius.cardShape,
                    title = { Text("确认已在趣智小程序核实？") },
                    text = {
                        Text(
                            "请确认您已在趣智官方小程序看到设备已停水、本次用水已结束且无未结费用。" +
                                "确认后将立即再次联机重查；若仍确认设备空闲且无匹配账单，将归档本次未匹配记录并返回设备列表。",
                        )
                    },
                    confirmButton = {
                        Button(
                            enabled = !confirmArchiveSubmitted,
                            onClick = {
                                if (!confirmArchiveSubmitted) {
                                    confirmArchiveSubmitted = true
                                    viewModel.onEvent(
                                        WaterSessionUiEvent.ConfirmArchive(
                                            orderId = current.session.orderId,
                                            officialVerified = true,
                                        ),
                                    )
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError,
                            ),
                            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Text("已官方核实并归档")
                        }
                    },
                    dismissButton = {
                        TextButton(
                            onClick = {
                                viewModel.onEvent(
                                    WaterSessionUiEvent.ConfirmArchive(
                                        orderId = current.session.orderId,
                                        officialVerified = false,
                                    ),
                                )
                            },
                            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Text("取消")
                        }
                    },
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .imePadding(),
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(UjsSpacing.lg),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
                ) {
                    ChannelStatusBanner(
                        statusText = "未结算 · 请核对订单",
                        session = current.session,
                        warning = true,
                    )

                    val reason = current.reason
                    val errorText = current.error?.toReadableMessage()
                    val checking = reason == null && errorText == null

                    Surface(
                        color = semantic.warningContainer,
                        contentColor = semantic.onWarningContainer,
                        shape = UjsRadius.cardShape,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(UjsSpacing.lg),
                            verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_warning),
                                    contentDescription = null,
                                    modifier = Modifier.size(UjsSpacing.xxl),
                                )
                                Text(
                                    text = reason?.message ?: "存在未确认结算的控水订单",
                                    style = MaterialTheme.typography.titleMedium,
                                )
                            }
                            if (checking) {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                Text(
                                    text = "正在向趣智核对订单状态与消费账单…",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            } else {
                                if (errorText != null && errorText != reason?.message) {
                                    Text(
                                        text = errorText,
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                }
                                reason?.nextStep?.let { nextStep ->
                                    Text(
                                        text = nextStep,
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                }
                                if (current.error is DomainError.AuthExpired) {
                                    OutlinedButton(
                                        onClick = { showLoginSheet = true },
                                        shape = UjsRadius.capsuleShape,
                                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                                    ) {
                                        Text("重新登录原趣智账号")
                                    }
                                }
                            }
                        }
                    }

                    if (current.canBindOrder) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            shape = UjsRadius.cardShape,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(UjsSpacing.lg),
                                verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
                            ) {
                                Text(
                                    text = "输入趣智官方订单号核对",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = "在趣智小程序「消费账单 → 查看账单」中找到本次记录的 7–32 位数字订单号，填入后可幂等绑定并核对结算。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                val vendorOrderText = vendorOrderState.text.toString()
                                OutlinedSecureTextField(
                                    state = vendorOrderState,
                                    label = { Text("趣智官方订单号") },
                                    placeholder = { Text("7–32 位数字订单号") },
                                    supportingText = {
                                        if (vendorOrderText.isNotEmpty()) {
                                            Text(
                                                text = "已输入 ${vendorOrderText.length} 位数字，提交或离开后自动清空",
                                                style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                                            )
                                        }
                                    },
                                    inputTransformation = InputTransformation {
                                        val filtered = asCharSequence().filter { it.isDigit() }.take(32)
                                        if (filtered.toString() != asCharSequence().toString()) {
                                            replace(0, length, filtered)
                                        }
                                    },
                                    textObfuscationMode = TextObfuscationMode.Hidden,
                                    textStyle = MaterialTheme.typography.bodyLarge.tabularNumbers(),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Button(
                                    enabled = vendorOrderText.length in 7..32,
                                    onClick = {
                                        val submitted = vendorOrderState.text.toString()
                                        vendorOrderState.edit { replace(0, length, "") }
                                        viewModel.onEvent(
                                            WaterSessionUiEvent.BindVendorOrder(
                                                orderId = current.session.orderId,
                                                vendorOrderNo = submitted,
                                            ),
                                        )
                                    },
                                    shape = UjsRadius.capsuleShape,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                                ) {
                                    Text("绑定订单号并核对")
                                }
                            }
                        }
                    }

                    if (current.canArchive) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            shape = UjsRadius.cardShape,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(UjsSpacing.lg),
                                verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
                            ) {
                                Text(
                                    text = "无法自动匹配时的人工处理",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = "订单已超过 15 分钟且当前确认设备空闲、未查到消费账单。若您已在趣智官方小程序确认停水并完成结算，可归档本次未匹配记录。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                OutlinedButton(
                                    onClick = {
                                        viewModel.onEvent(
                                            WaterSessionUiEvent.RequestArchive(current.session.orderId),
                                        )
                                    },
                                    shape = UjsRadius.capsuleShape,
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        contentColor = MaterialTheme.colorScheme.error,
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                                ) {
                                    Text("我已在趣智确认完成，归档记录")
                                }
                            }
                        }
                    }
                }

                WaterWetHandDock {
                    Button(
                        onClick = { viewModel.onEvent(WaterSessionUiEvent.Reconcile) },
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = UjsTouchTarget.waterPrimary),
                    ) {
                        Text("立即核对未结算订单")
                    }
                    OutlinedButton(
                        onClick = { viewModel.onEvent(WaterSessionUiEvent.SwitchToBleFallback) },
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text("切换至 BLE 弱网兜底核对")
                    }
                }
            }
        }

        is WaterSessionUiState.BlePermissionNeeded -> {
            val semantic = LocalUjsSemanticColors.current
            Column(modifier = Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(UjsSpacing.lg),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
                ) {
                    ChannelStatusBanner(
                        statusText = "弱网切换 BLE 兜底通道受阻",
                        session = current.session,
                        warning = true,
                    )

                    Surface(
                        color = semantic.warningContainer,
                        contentColor = semantic.onWarningContainer,
                        shape = UjsRadius.cardShape,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(UjsSpacing.lg),
                            verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_bluetooth),
                                    contentDescription = null,
                                    modifier = Modifier.size(UjsSpacing.xxl),
                                )
                                Text(
                                    text = "弱网 BLE 兜底需要蓝牙与授权",
                                    style = MaterialTheme.typography.titleMedium,
                                )
                            }
                            Text(
                                text = current.reason.toReadableMessage(),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }

                WaterWetHandDock {
                    Button(
                        onClick = {
                            pendingBleRequest = PendingBleRequest.FALLBACK_SWITCH
                            blePermissionLauncher.launch(requiredBlePermissions())
                        },
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = UjsTouchTarget.waterPrimary),
                    ) {
                        Text("开启/授权后继续核对订单")
                    }
                    OutlinedButton(
                        onClick = { viewModel.onEvent(WaterSessionUiEvent.Reconcile) },
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text("暂用 4G 云端核对")
                    }
                }
            }
        }

        is WaterSessionUiState.Settled -> {
            var confirmRestart by remember(current.session.orderId) { mutableStateOf(false) }
            if (confirmRestart) {
                AlertDialog(
                    onDismissRequest = { confirmRestart = false },
                    shape = UjsRadius.cardShape,
                    title = { Text("再次开启出水？") },
                    text = { Text("设备 ${current.session.deviceId} 将开始新的计费订单。确认已接好水杯后再开启。") },
                    confirmButton = {
                        Button(
                            onClick = {
                                if (confirmRestart) {
                                    confirmRestart = false
                                    viewModel.onEvent(WaterSessionUiEvent.Start(current.session.deviceId))
                                }
                            },
                            modifier = Modifier.heightIn(min = UjsTouchTarget.waterPrimary),
                        ) { Text("确认出水") }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirmRestart = false }, modifier = Modifier.heightIn(min = UjsTouchTarget.minimum)) {
                            Text("取消")
                        }
                    },
                )
            }
            val semantic = LocalUjsSemanticColors.current
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(UjsSpacing.lg),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
            ) {
                ChannelStatusBanner(
                    statusText = "已结算 · ${formatCharge(current.session.chargeFen)}（${stopTriggerLabel(current.session.stopTrigger)}）",
                    session = current.session,
                )

                Surface(
                    color = semantic.successContainer,
                    contentColor = semantic.onSuccessContainer,
                    shape = UjsRadius.cardShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(UjsSpacing.lg),
                        verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_check_circle),
                                contentDescription = null,
                                modifier = Modifier.size(UjsSpacing.xxl),
                            )
                            Text(
                                text = if (current.session.chargeFen == 0L) {
                                    "已确认停水回执，本次费用 ¥0.00"
                                } else {
                                    "已收到停水回执，结算完成"
                                },
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                        Text(
                            text = "订单号：${maskOrderId(current.session.orderId)}",
                            style = MaterialTheme.typography.bodyMedium.tabularNumbers(),
                        )
                        if (current.session.chargeFen == 0L) {
                            OutlinedButton(
                                onClick = { viewModel.onEvent(WaterSessionUiEvent.Reconcile) },
                                shape = UjsRadius.capsuleShape,
                                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                            ) {
                                Text("再次核对账单")
                            }
                        }
                    }
                }

                Button(
                    onClick = { confirmRestart = true },
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = UjsTouchTarget.waterPrimary),
                ) {
                    Text("再次使用当前设备")
                }

                OutlinedButton(
                    onClick = { viewModel.onEvent(WaterSessionUiEvent.DismissSettled) },
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("返回设备列表")
                }
            }
        }
    }

    if (showLoginSheet) {
        ModalBottomSheet(
            onDismissRequest = { showLoginSheet = false },
            shape = UjsRadius.sheetShape,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            QuzhiLoginSheetContent(
                accountState = accountState,
                onRequestSmsCode = { phone ->
                    viewModel.onEvent(WaterSessionUiEvent.RequestSmsCode(phone))
                },
                onLoginWithSms = { phone, smsCode ->
                    viewModel.onEvent(WaterSessionUiEvent.LoginWithSms(phone, smsCode))
                },
                onLoginWithPassword = { phone, password ->
                    viewModel.onEvent(WaterSessionUiEvent.Login(phone, password))
                },
                onClose = { showLoginSheet = false },
            )
        }
    }

    if (showQrScanner && canScan) {
        QrScannerDialog(
            title = "扫描饮水机二维码",
            hint = "请对准趣智饮水机机身二维码（支持 KLCXKJ-Water 水控贴纸或设备链接）。",
            onScanned = { rawContent ->
                showQrScanner = false
                viewModel.onEvent(WaterSessionUiEvent.BindDeviceByQr(rawContent))
            },
            onDismiss = { showQrScanner = false },
        )
    }
}

@Composable
private fun QuzhiAccountCard(
    accountState: QuzhiAccountState,
    onOpenLogin: () -> Unit,
    onRefreshAccount: () -> Unit,
    onSignOut: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = UjsRadius.cardShape,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(UjsSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        ) {
            when (accountState) {
                QuzhiAccountState.SignedOut -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                        ) {
                            Text(
                                text = "趣智账号未登录",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "使用绑定手机号通过短信验证码或密码登录，凭据与校内身份隔离。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Button(
                            onClick = onOpenLogin,
                            shape = UjsRadius.capsuleShape,
                            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Text("登录趣智")
                        }
                    }
                }

                is QuzhiAccountState.SmsCodeSent -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                        ) {
                            Text(
                                text = "短信验证码已发送",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = "已发送至 ${accountState.maskedPhone}，请输入验证码完成登录。",
                                style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Button(
                            onClick = onOpenLogin,
                            shape = UjsRadius.capsuleShape,
                            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Text("继续登录")
                        }
                    }
                }

                is QuzhiAccountState.SignedIn -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                        ) {
                            Text(
                                text = "已登录趣智账号",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = accountState.balanceText?.let { "余额 ¥$it" } ?: "刷新查看余额",
                                style = MaterialTheme.typography.titleLarge.tabularNumbers(),
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                            IconButton(
                                onClick = onRefreshAccount,
                                modifier = Modifier.defaultMinSize(
                                    minWidth = UjsTouchTarget.minimum,
                                    minHeight = UjsTouchTarget.minimum,
                                ),
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_refresh),
                                    contentDescription = stringResource(R.string.cd_refresh),
                                )
                            }
                            TextButton(
                                onClick = onSignOut,
                                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                            ) {
                                Text("退出")
                            }
                        }
                    }
                }

                is QuzhiAccountState.Error -> {
                    Text(
                        text = accountState.error.toReadableMessage(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
                        OutlinedButton(
                            onClick = onOpenLogin,
                            shape = UjsRadius.capsuleShape,
                            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Text("登录账号")
                        }
                        TextButton(
                            onClick = onRefreshAccount,
                            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Text("刷新状态")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuzhiLoginSheetContent(
    accountState: QuzhiAccountState,
    onRequestSmsCode: (String) -> Unit,
    onLoginWithSms: (String, String) -> Unit,
    onLoginWithPassword: (String, String) -> Unit,
    onClose: () -> Unit,
) {
    var loginTab by rememberSaveable { mutableIntStateOf(0) }
    var phone by rememberSaveable { mutableStateOf("") }
    var smsCode by rememberSaveable { mutableStateOf("") }
    var cooldownSeconds by rememberSaveable { mutableIntStateOf(0) }
    val passwordState = rememberTextFieldState()
    var passwordVisible by remember { mutableStateOf(false) }

    LaunchedEffect(cooldownSeconds) {
        if (cooldownSeconds > 0) {
            delay(1_000L)
            cooldownSeconds -= 1
        }
    }

    val normalizedPhone = phone.trim()
    val phoneValid = normalizedPhone.length == 11 && normalizedPhone.all { it.isDigit() }
    val tabs = listOf("短信登录（推荐）", "密码登录")

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(horizontal = UjsSpacing.lg)
            .padding(bottom = UjsSpacing.xxxl),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        Text(
            text = "登录趣智校园账号",
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )

        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            tabs.forEachIndexed { index, label ->
                SegmentedButton(
                    selected = loginTab == index,
                    onClick = { loginTab = index },
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = tabs.size),
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text(label)
                }
            }
        }

        if (accountState is QuzhiAccountState.SmsCodeSent) {
            val semantic = LocalUjsSemanticColors.current
            Surface(
                color = semantic.successContainer,
                contentColor = semantic.onSuccessContainer,
                shape = UjsRadius.cardShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "验证码已发送至 ${accountState.maskedPhone}，请输入 6 位短信验证码。",
                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                    modifier = Modifier.padding(UjsSpacing.md),
                )
            }
        }

        if (accountState is QuzhiAccountState.Error) {
            Text(
                text = accountState.error.toReadableMessage(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }

        OutlinedTextField(
            value = phone,
            onValueChange = { next ->
                phone = next.filter { it.isDigit() }.take(11)
            },
            label = { Text("手机号") },
            placeholder = { Text("11 位绑定手机号") },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.tabularNumbers(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
            modifier = Modifier.fillMaxWidth(),
        )

        if (loginTab == 0) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = smsCode,
                    onValueChange = { next ->
                        smsCode = next.filter { it.isDigit() }.take(6)
                    },
                    label = { Text("短信验证码") },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.tabularNumbers(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(
                    onClick = {
                        cooldownSeconds = 60
                        onRequestSmsCode(normalizedPhone)
                    },
                    enabled = phoneValid && cooldownSeconds == 0,
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text(
                        text = if (cooldownSeconds > 0) "${cooldownSeconds}s" else "获取验证码",
                        style = MaterialTheme.typography.labelLarge.tabularNumbers(),
                    )
                }
            }

            Button(
                onClick = { onLoginWithSms(normalizedPhone, smsCode.trim()) },
                enabled = phoneValid && smsCode.trim().length >= 4,
                shape = UjsRadius.capsuleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text("验证码登录")
            }
        } else {
            OutlinedSecureTextField(
                state = passwordState,
                label = { Text("趣智密码") },
                textObfuscationMode = if (passwordVisible) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                trailingIcon = {
                    IconButton(
                        onClick = { passwordVisible = !passwordVisible },
                        modifier = Modifier.defaultMinSize(
                            minWidth = UjsTouchTarget.minimum,
                            minHeight = UjsTouchTarget.minimum,
                        ),
                    ) {
                        Icon(
                            painter = painterResource(
                                if (passwordVisible) R.drawable.ic_visibility_off else R.drawable.ic_visibility
                            ),
                            contentDescription = stringResource(R.string.cd_toggle_password),
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                onClick = {
                    val password = passwordState.text.toString()
                    passwordState.edit { replace(0, length, "") }
                    onLoginWithPassword(normalizedPhone, password)
                },
                enabled = phoneValid && passwordState.text.isNotBlank(),
                shape = UjsRadius.capsuleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text("登录趣智")
            }
        }

        Text(
            text = "凭据仅经由系统安全存储加密保存在 QUZHI 命名空间，不与校内账号或胖乖生活互通。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        TextButton(
            onClick = onClose,
            modifier = Modifier
                .align(Alignment.End)
                .defaultMinSize(minHeight = UjsTouchTarget.minimum),
        ) {
            Text("取消")
        }
    }
}

@Composable
private fun ChannelStatusBanner(
    statusText: String,
    session: WaterSessionSnapshot? = null,
    warning: Boolean = false,
) {
    val cloud = session == null || session.channel == WaterChannel.CLOUD_4G
    val pending = session?.phase == WaterPhase.STARTING || session?.phase == WaterPhase.STOPPING
    val colors = MaterialTheme.colorScheme
    Surface(
        color = if (warning) colors.errorContainer else colors.surfaceContainer,
        contentColor = if (warning) colors.onErrorContainer else colors.onSurface,
        shape = UjsRadius.cardShape,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(UjsSpacing.lg), verticalArrangement = Arrangement.spacedBy(UjsSpacing.md)) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            ) {
                Surface(shape = UjsRadius.capsuleShape, color = colors.surfaceContainerHigh) {
                    Row(Modifier.padding(horizontal = UjsSpacing.md, vertical = UjsSpacing.sm),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                        Icon(painterResource(if (cloud) R.drawable.ic_cloud else R.drawable.ic_bluetooth), null,
                            Modifier.size(UjsSpacing.xl), tint = colors.primary)
                        Text(if (cloud) "4G 云端主通道" else "BLE 弱网兜底", style = MaterialTheme.typography.labelLarge)
                    }
                }
                Text(statusText, Modifier.align(Alignment.CenterVertically).semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.titleSmall.tabularNumbers())
            }
            if (session != null) {
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xxl),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
                    WaterMetric("使用时长", formatDuration(session.elapsedSeconds))
                    WaterMetric(if (session.phase == WaterPhase.SETTLED) "结算金额" else "当前计费", formatCharge(session.chargeFen))
                }
                if (pending) LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(
                    text = if (session.deviceName.isNotBlank()) {
                        "${session.deviceName} · ${session.deviceId}"
                    } else {
                        "设备 ${session.deviceId}"
                    },
                    style = MaterialTheme.typography.bodyMedium.tabularNumbers(),
                )
                if (session.phase != WaterPhase.SETTLED) {
                    Text("订单 ${maskOrderId(session.orderId)}", style = MaterialTheme.typography.bodySmall.tabularNumbers())
                }
            }
        }
    }
}

@Composable
private fun WaterMetric(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
        Text(label, style = MaterialTheme.typography.labelMedium)
        Text(value, style = MaterialTheme.typography.headlineMedium.tabularNumbers())
    }
}

@Composable
private fun WaterWetHandDock(content: @Composable ColumnScope.() -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // Keep status and the primary action reachable together in landscape and with large text.
        val limit = (maxHeight * 0.6f).coerceAtLeast(UjsTouchTarget.waterPrimary + UjsSpacing.xxl)
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = UjsRadius.sheetShape,
            modifier = Modifier.fillMaxWidth().heightIn(max = limit),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.md),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                content = content,
            )
        }
    }
}

@Composable
private fun ActiveWaterSessionCard(
    session: WaterSessionSnapshot,
    bannerTitle: String,
    statusNote: String,
    primaryLabel: String,
    primaryEnabled: Boolean,
    isStopPrimary: Boolean,
    onPrimaryClick: () -> Unit,
    onSecondarySyncClick: () -> Unit,
    onSwitchBleClick: (() -> Unit)?,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(UjsSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
        ) {
            ChannelStatusBanner(
                statusText = bannerTitle,
                session = session,
            )

            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = UjsRadius.cardShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = statusNote,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(UjsSpacing.lg),
                )
            }
        }

        WaterWetHandDock {
            var tapped by remember(session.orderId, primaryEnabled) { mutableStateOf(false) }
            LaunchedEffect(tapped) {
                if (tapped) {
                    delay(WATER_TAP_GUARD_MS)
                    tapped = false
                }
            }
            Button(
                onClick = {
                    if (!tapped) {
                        tapped = true
                        onPrimaryClick()
                    }
                },
                enabled = primaryEnabled && !tapped,
                colors = if (isStopPrimary) {
                    ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    )
                } else {
                    ButtonDefaults.buttonColors()
                },
                shape = UjsRadius.capsuleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = UjsTouchTarget.waterPrimary),
            ) {
                Text(if (tapped) "正在提交…" else primaryLabel, style = MaterialTheme.typography.titleMedium)
            }

            OutlinedButton(
                onClick = onSecondarySyncClick,
                shape = UjsRadius.capsuleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text("已按机身停止键 · 同步状态")
            }

            if (onSwitchBleClick != null && session.channel == WaterChannel.CLOUD_4G) {
                TextButton(
                    onClick = onSwitchBleClick,
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("弱网时切至蓝牙兜底通道")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PangguaiLaundryPane(
    viewModel: PangguaiViewModel,
    scanOnEntry: Boolean,
    reminderAlarms: PangguaiAlarms? = null,
    onScanConsumed: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val authState by viewModel.authState.collectAsStateWithLifecycle()
    var showSmsLoginSheet by remember { mutableStateOf(false) }
    var showQrScanner by remember { mutableStateOf(false) }
    val canScan = state is PangguaiUiState.Content && authState is PangguaiAuthState.SignedIn
    LaunchedEffect(scanOnEntry, canScan) {
        if (!canScan) showQrScanner = false
        if (scanOnEntry) {
            onScanConsumed()
            showQrScanner = canScan
            if (state is PangguaiUiState.Content && !canScan) showSmsLoginSheet = true
        }
    }


    if (!showQrScanner && !showSmsLoginSheet && state !is PangguaiUiState.Maintenance) {
        LifecycleResumeEffect(viewModel) {
            viewModel.setMonitoring(true)
            onPauseOrDispose { viewModel.setMonitoring(false) }
        }
    }

    LaunchedEffect(authState) {
        if (authState is PangguaiAuthState.SignedIn) {
            showSmsLoginSheet = false
        }
    }

    when (val current = state) {
        PangguaiUiState.Loading -> UjsLoadingSkeleton()

        PangguaiUiState.Empty -> Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            UjsEmptyStateView(
                iconRes = R.drawable.ic_local_laundry_service,
                title = "还没有胖乖设备",
                description = "短信登录后，扫描洗衣机、吹风机等设备的机身码，查看状态或设置排队、取衣提醒。",
                actionLabel = "短信登录胖乖账号",
                onAction = { showSmsLoginSheet = true },
            )
            OutlinedButton(
                onClick = { viewModel.onEvent(PangguaiUiEvent.Refresh) },
                shape = UjsRadius.capsuleShape,
                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text("刷新设备列表")
            }
            if (BuildConfig.DEBUG) {
                TextButton(
                    onClick = { viewModel.onEvent(PangguaiUiEvent.DebugSetState(PangguaiPreset.CONTENT)) },
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("加载示例设备")
                }
            }
        }

        is PangguaiUiState.Error -> Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            UjsErrorStateView(
                error = current.error,
                onRetry = { viewModel.onEvent(PangguaiUiEvent.Refresh) },
            )
            OutlinedButton(
                onClick = { showSmsLoginSheet = true },
                shape = UjsRadius.capsuleShape,
                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text("短信登录胖乖")
            }
        }

        is PangguaiUiState.Maintenance -> UjsMaintenanceStateView(notice = current.notice)

        is PangguaiUiState.Content -> Column {
            val alarms = reminderAlarms ?: (LocalContext.current.applicationContext as UjsBoxApplication).pangguaiAlarms
            PangguaiAlertStatus(alarms, hasReminder = current.devices.any { it.reminder != null }) {
                alarms.retry(viewModel.reminderPlan.value)
            }
            PangguaiDeviceList(
                content = current,
                signedIn = authState is PangguaiAuthState.SignedIn,
                onLogin = { showSmsLoginSheet = true },
                onScan = { showQrScanner = true },
                onEvent = viewModel::onEvent,
                alarms = alarms,
            )
        }
    }

    if (showSmsLoginSheet) {
        ModalBottomSheet(
            onDismissRequest = { showSmsLoginSheet = false },
            shape = UjsRadius.sheetShape,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            PangguaiSmsLoginSheetContent(
                authState = authState,
                onSendCode = { phone -> viewModel.onEvent(PangguaiUiEvent.SendSmsCode(phone)) },
                onVerifyLogin = { phone, code -> viewModel.onEvent(PangguaiUiEvent.VerifySmsLogin(phone, code)) },
                onClose = { showSmsLoginSheet = false },
            )
        }
    }

    if (showQrScanner && canScan) {
        QrScannerDialog(
            title = "识别胖乖生活设备",
            hint = "对准洗衣机、吹风机等设备的机身二维码，每次扫一台。",
            onScanned = { rawContent ->
                showQrScanner = false
                viewModel.onEvent(PangguaiUiEvent.BindDeviceByQr(rawContent))
            },
            onDismiss = { showQrScanner = false },
        )
    }
}

@Composable
private fun PangguaiSmsLoginSheetContent(
    authState: PangguaiAuthState,
    onSendCode: (String) -> Unit,
    onVerifyLogin: (String, String) -> Unit,
    onClose: () -> Unit,
) {
    var phone by rememberSaveable { mutableStateOf("") }
    var smsCode by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(horizontal = UjsSpacing.lg)
            .padding(bottom = UjsSpacing.xxxl),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        Text(
            text = "胖乖生活短信登录",
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = "验证码仅用于登录胖乖生活，不会保存。登录凭证加密保存在本机。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        when (authState) {
            PangguaiAuthState.CodeSent -> Text(
                text = "验证码已发送，请查收短信并输入验证码。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
            is PangguaiAuthState.Error -> Text(
                text = authState.error.toReadableMessage(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
            else -> Unit
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = phone,
                onValueChange = { phone = it },
                label = { Text("手机号") },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.tabularNumbers(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                modifier = Modifier.weight(1f),
            )
            OutlinedButton(
                onClick = { onSendCode(phone.trim()) },
                enabled = phone.isNotBlank(),
                shape = UjsRadius.capsuleShape,
                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text("发验证码")
            }
        }
        OutlinedTextField(
            value = smsCode,
            onValueChange = { smsCode = it },
            label = { Text("短信验证码") },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.tabularNumbers(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            onClick = {
                val entered = smsCode.trim()
                smsCode = ""
                onVerifyLogin(phone.trim(), entered)
            },
            enabled = phone.isNotBlank() && smsCode.isNotBlank(),
            shape = UjsRadius.capsuleShape,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = UjsTouchTarget.minimum),
        ) {
            Text("确认登录胖乖")
        }
        TextButton(
            onClick = onClose,
            modifier = Modifier
                .align(Alignment.End)
                .defaultMinSize(minHeight = UjsTouchTarget.minimum),
        ) {
            Text("取消")
        }
    }
}

private fun requiredBlePermissions(): Array<String> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    } else {
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }

internal fun formatDuration(seconds: Long): String {
    val safe = seconds.coerceAtLeast(0L)
    val mins = safe / 60L
    val secs = safe % 60L
    return "${mins.toString().padStart(2, '0')}:${secs.toString().padStart(2, '0')}"
}

internal fun formatCharge(chargeFen: Long): String {
    val safe = chargeFen.coerceAtLeast(0L)
    val yuan = safe / 100L
    val fen = safe % 100L
    return "¥$yuan.${fen.toString().padStart(2, '0')}"
}

internal fun maskOrderId(orderId: String): String {
    val clean = orderId.trim()
    return if (clean.length > 4) "••••${clean.takeLast(4)}" else "••••"
}

private fun stopTriggerLabel(trigger: WaterStopTrigger): String = when (trigger) {
    WaterStopTrigger.APP_BUTTON -> "App 按钮停水"
    WaterStopTrigger.DEVICE_PHYSICAL_BUTTON -> "机身物理按键停水"
    WaterStopTrigger.UNKNOWN -> "未知停水来源"
}
