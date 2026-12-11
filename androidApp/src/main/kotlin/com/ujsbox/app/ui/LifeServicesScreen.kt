package com.ujsbox.app.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ujsbox.app.BuildConfig
import com.ujsbox.app.R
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
import com.ujsbox.feature.pangguai.PangguaiAuthState
import com.ujsbox.feature.pangguai.PangguaiPreset
import com.ujsbox.feature.pangguai.PangguaiUiEvent
import com.ujsbox.feature.pangguai.PangguaiUiState
import com.ujsbox.feature.pangguai.PangguaiViewModel
import com.ujsbox.feature.quzhi.QuzhiAccountState
import com.ujsbox.feature.quzhi.QuzhiViewModel
import com.ujsbox.feature.quzhi.WaterChannel
import com.ujsbox.feature.quzhi.WaterSessionSnapshot
import com.ujsbox.feature.quzhi.WaterSessionUiEvent
import com.ujsbox.feature.quzhi.WaterSessionUiState
import com.ujsbox.feature.quzhi.WaterStopTrigger
import kotlinx.coroutines.delay

private val MacIdentifierRegex = Regex("(?i)([0-9a-f]{2}[:-]){5}[0-9a-f]{2}|[0-9a-f]{12}")

private enum class PendingBleRequest {
    SCAN,
    FALLBACK_SWITCH,
}

@Composable
fun LifeServicesScreen(
    quzhiViewModel: QuzhiViewModel,
    pangguaiViewModel: PangguaiViewModel,
    modifier: Modifier = Modifier,
) {
    var selectedSegment by rememberSaveable { mutableIntStateOf(0) }
    val segments = listOf("趣智饮水", "胖乖洗衣")

    Column(modifier = modifier.fillMaxSize()) {
        SingleChoiceSegmentedButtonRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.sm),
        ) {
            segments.forEachIndexed { index, label ->
                SegmentedButton(
                    selected = selectedSegment == index,
                    onClick = { selectedSegment = index },
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = segments.size),
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text(label)
                }
            }
        }

        Box(modifier = Modifier.weight(1f)) {
            if (selectedSegment == 0) {
                QuzhiWaterPane(quzhiViewModel)
            } else {
                PangguaiLaundryPane(pangguaiViewModel)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QuzhiWaterPane(viewModel: QuzhiViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val accountState by viewModel.accountState.collectAsStateWithLifecycle()
    val bleScanResults by viewModel.bleScanResults.collectAsStateWithLifecycle()

    var showLoginSheet by remember { mutableStateOf(false) }
    var showQrScanner by remember { mutableStateOf(false) }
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
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(UjsSpacing.lg),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
            ) {
                ChannelStatusBanner(
                    channel = WaterChannel.CLOUD_4G,
                    statusText = "4G 云端主通道就绪（蓝牙关闭不阻断出水）",
                    deviceId = current.devices.firstOrNull()?.deviceId ?: "待选设备",
                    elapsedSeconds = 0L,
                    chargeFen = 0L,
                )

                QuzhiAccountCard(
                    accountState = accountState,
                    onOpenLogin = { showLoginSheet = true },
                    onRefreshAccount = { viewModel.onEvent(WaterSessionUiEvent.RefreshAccount) },
                    onSignOut = { viewModel.onEvent(WaterSessionUiEvent.SignOut) },
                )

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

                if (current.devices.isEmpty()) {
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

                current.devices.forEach { device ->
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
                                onClick = { viewModel.onEvent(WaterSessionUiEvent.Start(device.deviceId)) },
                                shape = UjsRadius.capsuleShape,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = UjsTouchTarget.waterPrimary),
                            ) {
                                Text("开启出水（4G 主通道）")
                            }
                        }
                    }
                }
            }
        }

        is WaterSessionUiState.Starting -> ActiveWaterSessionCard(
            session = current.session,
            bannerTitle = "正在开启水阀...",
            statusNote = "已持久化当前订单上下文，正在等待设备云端/通道回执。",
            primaryLabel = "正在开水...",
            primaryEnabled = false,
            isStopPrimary = true,
            onPrimaryClick = {},
            onSecondarySyncClick = { viewModel.onEvent(WaterSessionUiEvent.SyncDeviceStop) },
            onSwitchBleClick = { viewModel.onEvent(WaterSessionUiEvent.SwitchToBleFallback) },
        )

        is WaterSessionUiState.Dispensing -> ActiveWaterSessionCard(
            session = current.session,
            bannerTitle = "正在出水中",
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
            statusNote = "正在向云端/设备核对最终停水回执，请勿强制清理订单上下文。",
            primaryLabel = "结算确认中...",
            primaryEnabled = false,
            isStopPrimary = true,
            onPrimaryClick = {},
            onSecondarySyncClick = { viewModel.onEvent(WaterSessionUiEvent.SyncDeviceStop) },
            onSwitchBleClick = null,
        )

        is WaterSessionUiState.ReconcilingUnsettled -> {
            val semantic = LocalUjsSemanticColors.current
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(UjsSpacing.lg),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
            ) {
                ChannelStatusBanner(
                    channel = current.session.channel,
                    statusText = "结算核对中 · 订单 ${current.session.orderId}",
                    deviceId = current.session.deviceId,
                    elapsedSeconds = current.session.elapsedSeconds,
                    chargeFen = current.session.chargeFen,
                )

                Surface(
                    color = semantic.warningContainer,
                    contentColor = semantic.onWarningContainer,
                    shape = UjsRadius.cardShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(UjsSpacing.lg),
                        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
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
                                text = "存在未确认结算的控水订单",
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                        Text(
                            text = current.error?.toReadableMessage()
                                ?: "请完成幂等订单核对；若已按机身停止键，联网或重连后将自动完成补结算。",
                            style = MaterialTheme.typography.bodyMedium,
                        )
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
        }

        is WaterSessionUiState.BlePermissionNeeded -> {
            val semantic = LocalUjsSemanticColors.current
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(UjsSpacing.lg),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
            ) {
                ChannelStatusBanner(
                    channel = current.session.channel,
                    statusText = "弱网切换 BLE 兜底通道受阻",
                    deviceId = current.session.deviceId,
                    elapsedSeconds = current.session.elapsedSeconds,
                    chargeFen = current.session.chargeFen,
                )

                Surface(
                    color = semantic.warningContainer,
                    contentColor = semantic.onWarningContainer,
                    shape = UjsRadius.cardShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(UjsSpacing.lg),
                        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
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
        }

        is WaterSessionUiState.Settled -> {
            val semantic = LocalUjsSemanticColors.current
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(UjsSpacing.lg),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
            ) {
                ChannelStatusBanner(
                    channel = current.session.channel,
                    statusText = "本次控水已结算（${stopTriggerLabel(current.session.stopTrigger)}）",
                    deviceId = current.session.deviceId,
                    elapsedSeconds = current.session.elapsedSeconds,
                    chargeFen = current.session.chargeFen,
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
                                text = "已确认权威回执并完成结算",
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                        Text(
                            text = "订单号：${current.session.orderId}",
                            style = MaterialTheme.typography.bodyMedium.tabularNumbers(),
                        )
                    }
                }

                Button(
                    onClick = { viewModel.onEvent(WaterSessionUiEvent.Start(current.session.deviceId)) },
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

    if (showQrScanner) {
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
                                text = accountState.balanceText?.let { "账户余额：¥$it" } ?: "点击刷新获取最新余额",
                                style = MaterialTheme.typography.bodyMedium.tabularNumbers(),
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
            text = "凭据仅经由系统安全存储加密保存在 QUZHI 命名空间，不与校内账号或胖乖洗衣互通。",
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
    channel: WaterChannel,
    statusText: String,
    deviceId: String,
    elapsedSeconds: Long,
    chargeFen: Long,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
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
                    painter = painterResource(
                        if (channel == WaterChannel.CLOUD_4G) R.drawable.ic_cloud else R.drawable.ic_bluetooth
                    ),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(UjsSpacing.xl),
                )
                Text(
                    text = if (channel == WaterChannel.CLOUD_4G) "4G 云端主通道" else "BLE 弱网兜底",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Text(
                text = statusText,
                style = MaterialTheme.typography.titleSmall.tabularNumbers(),
                color = MaterialTheme.colorScheme.onSurface,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "设备：$deviceId",
                    style = MaterialTheme.typography.bodyMedium.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "${formatDuration(elapsedSeconds)} · ${formatCharge(chargeFen)}",
                    style = MaterialTheme.typography.titleMedium.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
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
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(UjsSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        ChannelStatusBanner(
            channel = session.channel,
            statusText = "$bannerTitle · 订单 ${session.orderId}",
            deviceId = session.deviceId,
            elapsedSeconds = session.elapsedSeconds,
            chargeFen = session.chargeFen,
        )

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
                    text = statusNote,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Button(
                    onClick = onPrimaryClick,
                    enabled = primaryEnabled,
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
                    Text(primaryLabel)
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
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PangguaiLaundryPane(viewModel: PangguaiViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val authState by viewModel.authState.collectAsStateWithLifecycle()
    var showSmsLoginSheet by remember { mutableStateOf(false) }
    var showQrScanner by remember { mutableStateOf(false) }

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
                title = "暂无洗衣设备状态",
                description = "使用独立胖乖账号短信登录后，可扫码绑定洗衣机并同步最近使用设备与余额。",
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

        is PangguaiUiState.Content -> {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(UjsSpacing.lg),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
            ) {
                item(key = "pangguai-account") {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = UjsRadius.cardShape,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(UjsSpacing.lg),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                                Text(
                                    text = if (authState is PangguaiAuthState.SignedIn) "胖乖账号已登录" else "胖乖设备预览",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = current.balanceText?.let { "余额 ¥$it" } ?: "余额未同步",
                                    style = MaterialTheme.typography.bodyMedium.tabularNumbers(),
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                                IconButton(
                                    onClick = { viewModel.onEvent(PangguaiUiEvent.Refresh) },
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
                                if (authState is PangguaiAuthState.SignedIn) {
                                    TextButton(
                                        onClick = { viewModel.onEvent(PangguaiUiEvent.SignOut) },
                                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                                    ) {
                                        Text("退出")
                                    }
                                } else {
                                    TextButton(
                                        onClick = { showSmsLoginSheet = true },
                                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                                    ) {
                                        Text("登录")
                                    }
                                }
                            }
                        }
                    }
                }

                item(key = "pangguai-scan-bind") {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = UjsRadius.cardShape,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(UjsSpacing.lg),
                            verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                        ) {
                            Button(
                                onClick = { showQrScanner = true },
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
                                        painter = painterResource(R.drawable.ic_qr_code_scanner),
                                        contentDescription = stringResource(R.string.cd_scan_qr),
                                        modifier = Modifier.size(UjsSpacing.xl),
                                    )
                                    Text("扫码绑定胖乖设备")
                                }
                            }
                            Text(
                                text = "使用步骤：① 短信登录胖乖账号 → ② 点击上方按钮扫描洗衣机/烘干机机身二维码 → ③ 实时查看空闲状态与剩余时长。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                if (current.isOfflineCached || !current.inlineNotice.isNullOrBlank()) {
                    item(key = "pangguai-notice") {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            shape = UjsRadius.cardShape,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.sm),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                            ) {
                                if (current.isOfflineCached) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.secondaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                        shape = UjsRadius.smallShape,
                                    ) {
                                        Text(
                                            text = "离线缓存",
                                            style = MaterialTheme.typography.labelSmall,
                                            modifier = Modifier.padding(horizontal = UjsSpacing.sm, vertical = UjsSpacing.xs),
                                        )
                                    }
                                }
                                Text(
                                    text = current.inlineNotice?.takeIf { it.isNotBlank() } ?: "正在展示上次缓存的洗衣设备。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }

                if (current.devices.isEmpty()) {
                    item(key = "pangguai-empty-devices") {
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
                                    text = "暂无已绑定或最近使用的设备",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = "点击上方「扫码绑定胖乖设备」扫描机身二维码，或点击右上角刷新同步记录。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }

                items(current.devices, key = { it.deviceId }) { device ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = UjsRadius.cardShape,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(UjsSpacing.lg),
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
                                val subtitle = listOfNotNull(
                                    if (device.available) "空闲可用" else "运行中",
                                    device.categoryLabel.takeIf { it.isNotBlank() },
                                    device.locationLabel.takeIf { it.isNotBlank() },
                                ).joinToString(" · ")
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (device.available) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                            ) {
                                Text(
                                    text = device.remainingMinutes?.let { "剩余 $it 分钟" } ?: "可预约",
                                    style = MaterialTheme.typography.titleSmall.tabularNumbers(),
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                IconButton(
                                    onClick = { viewModel.onEvent(PangguaiUiEvent.RemoveSavedDevice(device.deviceId)) },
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
                        }
                    }
                }
            }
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

    if (showQrScanner) {
        QrScannerDialog(
            title = "扫描胖乖设备二维码",
            hint = "请对准胖乖生活洗衣机、烘干机或洗鞋机机身二维码。",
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
            text = "凭据与令牌仅加密保存在 PANGGUAI 命名空间；由于胖乖接口要求服务商签名凭据，未注入签名凭据的公开构建无法拉取在线余额与设备。",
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

private fun formatDuration(seconds: Long): String {
    val safe = seconds.coerceAtLeast(0L)
    val mins = safe / 60L
    val secs = safe % 60L
    return "${mins.toString().padStart(2, '0')}:${secs.toString().padStart(2, '0')}"
}

private fun formatCharge(chargeFen: Long): String {
    val safe = chargeFen.coerceAtLeast(0L)
    val yuan = safe / 100L
    val fen = safe % 100L
    return "¥$yuan.${fen.toString().padStart(2, '0')}"
}

private fun stopTriggerLabel(trigger: WaterStopTrigger): String = when (trigger) {
    WaterStopTrigger.APP_BUTTON -> "App 按钮停水"
    WaterStopTrigger.DEVICE_PHYSICAL_BUTTON -> "机身物理按键停水"
    WaterStopTrigger.UNKNOWN -> "未知停水来源"
}
