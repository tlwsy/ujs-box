package com.ujsbox.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import com.ujsbox.feature.pangguai.PangguaiPreset
import com.ujsbox.feature.pangguai.PangguaiUiEvent
import com.ujsbox.feature.pangguai.PangguaiUiState
import com.ujsbox.feature.pangguai.PangguaiViewModel
import com.ujsbox.feature.quzhi.QuzhiViewModel
import com.ujsbox.feature.quzhi.WaterChannel
import com.ujsbox.feature.quzhi.WaterSessionSnapshot
import com.ujsbox.feature.quzhi.WaterSessionUiEvent
import com.ujsbox.feature.quzhi.WaterSessionUiState
import com.ujsbox.feature.quzhi.WaterStopTrigger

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

@Composable
private fun QuzhiWaterPane(viewModel: QuzhiViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    when (val current = state) {
        WaterSessionUiState.Loading -> UjsLoadingSkeleton()

        is WaterSessionUiState.Maintenance -> UjsMaintenanceStateView(notice = current.notice)

        is WaterSessionUiState.Error -> UjsErrorStateView(
            error = current.error,
            onRetry = { viewModel.onEvent(WaterSessionUiEvent.Reconcile) },
        )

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
                            onClick = { viewModel.onEvent(WaterSessionUiEvent.Reconcile) },
                            shape = UjsRadius.capsuleShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = UjsTouchTarget.waterPrimary),
                        ) {
                            Text("开启/授权后继续核对订单")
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
            }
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
                style = MaterialTheme.typography.titleSmall,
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

@Composable
private fun PangguaiLaundryPane(viewModel: PangguaiViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    when (val current = state) {
        PangguaiUiState.Loading -> UjsLoadingSkeleton()

        PangguaiUiState.Empty -> UjsEmptyStateView(
            iconRes = R.drawable.ic_local_laundry_service,
            title = "暂无洗衣设备状态",
            description = "连接宿舍楼栋设备后将实时展示空闲与倒计时信息，当前可加载示例状态预览。",
            actionLabel = "加载示例设备",
            onAction = { viewModel.onEvent(PangguaiUiEvent.DebugSetState(PangguaiPreset.CONTENT)) },
        )

        is PangguaiUiState.Error -> UjsErrorStateView(
            error = current.error,
            onRetry = { viewModel.onEvent(PangguaiUiEvent.Refresh) },
        )

        is PangguaiUiState.Maintenance -> UjsMaintenanceStateView(notice = current.notice)

        is PangguaiUiState.Content -> {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(UjsSpacing.lg),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
            ) {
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
                            Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                                Text(
                                    text = device.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = if (device.available) "空闲可用" else "运行中",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (device.available) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            }
                            Text(
                                text = device.remainingMinutes?.let { "剩余 ${it} 分钟" } ?: "可预约",
                                style = MaterialTheme.typography.titleSmall.tabularNumbers(),
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
        }
    }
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
