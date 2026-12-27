package com.ujsbox.app.ui.quzhi

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ujsbox.app.R
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsErrorStateView
import com.ujsbox.app.design.UjsLoadingSkeleton
import com.ujsbox.app.design.UjsMaintenanceStateView
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.app.design.toReadableMessage
import com.ujsbox.app.ui.QrScannerDialog
import com.ujsbox.feature.quzhi.QuzhiAccountState
import com.ujsbox.feature.quzhi.QuzhiViewModel
import com.ujsbox.feature.quzhi.WaterDeviceSummary
import com.ujsbox.feature.quzhi.WaterSessionUiEvent
import com.ujsbox.feature.quzhi.WaterSessionUiState
import kotlinx.coroutines.delay

private enum class PendingBleRequest {
    SCAN,
    FALLBACK_SWITCH,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun QuzhiWaterPane(
    viewModel: QuzhiViewModel,
    scanOnEntry: Boolean,
    promptLoginOnEntry: Boolean = false,
    onLoginPromptConsumed: () -> Unit = {},
    onScanConsumed: () -> Unit,
) {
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
    LaunchedEffect(promptLoginOnEntry, accountState, state) {
        if (promptLoginOnEntry && state !is WaterSessionUiState.Loading) {
            onLoginPromptConsumed()
            if (state is WaterSessionUiState.Idle && accountState !is QuzhiAccountState.SignedIn) {
                showLoginSheet = true
            }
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

        is WaterSessionUiState.Idle -> Column(modifier = Modifier.fillMaxSize()) {
            if (current.isResolvingScan) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            QuzhiIdlePane(
                state = current,
                accountState = accountState,
                bleScanResults = bleScanResults,
                showManualTools = showManualTools,
                onToggleManualTools = { showManualTools = !showManualTools },
                macInput = macInput,
                onMacInputChange = { macInput = it },
                permissionDeniedNote = permissionDeniedNote,
                onOpenLogin = { showLoginSheet = true },
                onOpenQrScanner = { showQrScanner = true },
                onRequestBleScan = {
                    pendingBleRequest = PendingBleRequest.SCAN
                    blePermissionLauncher.launch(requiredBlePermissions())
                },
                onEvent = viewModel::onEvent,
            )
        }

        is WaterSessionUiState.Starting -> ActiveWaterSessionCard(
            session = current.session,
            bannerTitle = "正在启动…",
            statusNote = "正在等待设备响应，也可直接按机身停止键结束。",
            primaryLabel = "正在启动…",
            primaryEnabled = false,
            isStopPrimary = true,
            isStarting = true,
            onPrimaryClick = {},
            onSecondarySyncClick = { viewModel.onEvent(WaterSessionUiEvent.SyncDeviceStop) },
            onSwitchBleClick = { viewModel.onEvent(WaterSessionUiEvent.SwitchToBleFallback) },
        )

        is WaterSessionUiState.Dispensing -> ActiveWaterSessionCard(
            session = current.session,
            bannerTitle = "正在出水",
            statusNote = "点击下方停水，或直接按机身停止键结束。",
            primaryLabel = "停水",
            primaryEnabled = true,
            isStopPrimary = true,
            tickLiveDuration = true,
            onPrimaryClick = { viewModel.onEvent(WaterSessionUiEvent.Stop) },
            onSecondarySyncClick = { viewModel.onEvent(WaterSessionUiEvent.SyncDeviceStop) },
            onSwitchBleClick = { viewModel.onEvent(WaterSessionUiEvent.SwitchToBleFallback) },
        )

        is WaterSessionUiState.StoppingConfirming -> QuzhiSettlingPane(
            session = current.session,
            onManualReconcile = { viewModel.onEvent(WaterSessionUiEvent.Reconcile) },
        )

        is WaterSessionUiState.ReconcilingUnsettled -> if (current.isAutoReconciling) {
            QuzhiSettlingPane(
                session = current.session,
                onManualReconcile = { viewModel.onEvent(WaterSessionUiEvent.Reconcile) },
            )
        } else {
            QuzhiReconcilingPane(
                state = current,
                onOpenLogin = { showLoginSheet = true },
                onEvent = viewModel::onEvent,
            )
        }

        is WaterSessionUiState.BlePermissionNeeded -> QuzhiBlePermissionPane(
            state = current,
            onRequestBlePermission = {
                pendingBleRequest = PendingBleRequest.FALLBACK_SWITCH
                blePermissionLauncher.launch(requiredBlePermissions())
            },
            onEvent = viewModel::onEvent,
        )

        is WaterSessionUiState.Settled -> QuzhiSettledPane(
            state = current,
            onEvent = viewModel::onEvent,
        )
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

    val focusedDevice = (state as? WaterSessionUiState.Idle)?.focusedDevice
    if (focusedDevice != null && !showQrScanner && !showLoginSheet) {
        QuzhiFocusedDeviceSheet(
            device = focusedDevice,
            onStart = { viewModel.onEvent(WaterSessionUiEvent.Start(focusedDevice.deviceId)) },
            onDismiss = { viewModel.onEvent(WaterSessionUiEvent.ClearFocusedDevice) },
        )
    }

    if (showQrScanner && canScan) {
        QrScannerDialog(
            title = "扫一扫",
            onScanned = { rawContent ->
                showQrScanner = false
                viewModel.onEvent(WaterSessionUiEvent.BindDeviceByQr(rawContent))
            },
            onDismiss = { showQrScanner = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QuzhiFocusedDeviceSheet(
    device: WaterDeviceSummary,
    onStart: () -> Unit,
    onDismiss: () -> Unit,
) {
    var starting by remember(device.deviceId) { mutableStateOf(false) }
    LaunchedEffect(starting) {
        if (starting) {
            delay(QUZHI_WATER_TAP_GUARD_MS)
            starting = false
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = UjsRadius.sheetShape,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = UjsSpacing.lg)
                .padding(bottom = UjsSpacing.xxl),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.lg),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_water_drop),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(UjsSpacing.xxl),
                )
                Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                    Text(
                        text = device.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = device.deviceId,
                        style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Button(
                enabled = !starting,
                onClick = {
                    if (!starting) {
                        starting = true
                        onStart()
                    }
                },
                shape = UjsRadius.capsuleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = UjsTouchTarget.waterPrimary),
            ) {
                Text(if (starting) "正在启动…" else "开启出水")
            }
        }
    }
}

@Composable
private fun QuzhiBlePermissionPane(
    state: WaterSessionUiState.BlePermissionNeeded,
    onRequestBlePermission: () -> Unit,
    onEvent: (WaterSessionUiEvent) -> Unit,
) {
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
                session = state.session,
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
                        text = state.reason.toReadableMessage(),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }

        WaterWetHandDock {
            Button(
                onClick = onRequestBlePermission,
                shape = UjsRadius.capsuleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = UjsTouchTarget.waterPrimary),
            ) {
                Text("开启/授权后继续核对订单")
            }
            OutlinedButton(
                onClick = { onEvent(WaterSessionUiEvent.Reconcile) },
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

@Composable
private fun QuzhiSettledPane(
    state: WaterSessionUiState.Settled,
    onEvent: (WaterSessionUiEvent) -> Unit,
) {
    var confirmRestart by remember(state.session.orderId) { mutableStateOf(false) }
    if (confirmRestart) {
        AlertDialog(
            onDismissRequest = { confirmRestart = false },
            shape = UjsRadius.cardShape,
            title = { Text("再次开启出水？") },
            text = { Text("设备 ${state.session.deviceId} 将开始新的计费订单。确认已接好水杯后再开启。") },
            confirmButton = {
                Button(
                    onClick = {
                        if (confirmRestart) {
                            confirmRestart = false
                            onEvent(WaterSessionUiEvent.Start(state.session.deviceId))
                        }
                    },
                    modifier = Modifier.heightIn(min = UjsTouchTarget.waterPrimary),
                ) { Text("确认出水") }
            },
            dismissButton = {
                TextButton(onClick = { confirmRestart = false }, modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum)) {
                    Text("取消")
                }
            },
        )
    }
    val semantic = LocalUjsSemanticColors.current
    Column(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(UjsSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
        ) {
            Surface(
                color = semantic.successContainer,
                contentColor = semantic.onSuccessContainer,
                shape = UjsRadius.cardShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(UjsSpacing.xl),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.lg),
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
                        Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                            Text(
                                text = "已结算 · ${formatCharge(state.session.chargeFen)}（${stopTriggerLabel(state.session.stopTrigger)}）",
                                style = MaterialTheme.typography.titleMedium.tabularNumbers(),
                            )
                            Text(
                                text = if (state.session.chargeFen == 0L) {
                                    "已确认停水回执，本次费用 ¥0.00"
                                } else {
                                    "已收到停水回执，结算完成"
                                },
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }

                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xxxl),
                        verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                            Text("使用时长", style = MaterialTheme.typography.labelMedium)
                            Text(
                                text = formatDuration(state.session.elapsedSeconds),
                                style = MaterialTheme.typography.headlineMedium.tabularNumbers(),
                            )
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                            Text("结算金额", style = MaterialTheme.typography.labelMedium)
                            Text(
                                text = formatCharge(state.session.chargeFen),
                                style = MaterialTheme.typography.headlineMedium.tabularNumbers(),
                            )
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                        Text(
                            text = if (state.session.deviceName.isNotBlank()) {
                                "${state.session.deviceName} · ${state.session.deviceId}"
                            } else {
                                "设备 ${state.session.deviceId}"
                            },
                            style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                        )
                        Text(
                            text = "订单号：${maskOrderId(state.session.orderId)}",
                            style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                        )
                    }

                    if (state.session.chargeFen == 0L) {
                        OutlinedButton(
                            onClick = { onEvent(WaterSessionUiEvent.Reconcile) },
                            shape = UjsRadius.capsuleShape,
                            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Text("再次核对账单")
                        }
                    }
                }
            }
        }

        WaterWetHandDock {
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
                onClick = { onEvent(WaterSessionUiEvent.DismissSettled) },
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
