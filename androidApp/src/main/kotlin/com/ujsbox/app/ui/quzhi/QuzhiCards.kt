package com.ujsbox.app.ui.quzhi

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ujsbox.app.R
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.app.design.toReadableMessage
import com.ujsbox.feature.quzhi.QuzhiAccountState
import com.ujsbox.feature.quzhi.QuzhiViewModel
import com.ujsbox.feature.quzhi.WaterChannel
import com.ujsbox.feature.quzhi.WaterPhase
import com.ujsbox.feature.quzhi.WaterSessionSnapshot
import com.ujsbox.feature.quzhi.WaterSessionUiState
import kotlinx.coroutines.delay

@Composable
internal fun WaterOrderNotice(viewModel: QuzhiViewModel, onOpen: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val (label, warning) = when (val current = state) {
        is WaterSessionUiState.Starting -> "饮水机正在启动" to false
        is WaterSessionUiState.Dispensing -> "饮水机正在出水，点击返回控制" to false
        is WaterSessionUiState.StoppingConfirming -> "饮水结算中…" to false
        is WaterSessionUiState.ReconcilingUnsettled -> if (current.isAutoReconciling) {
            "饮水结算中…" to false
        } else {
            "饮水订单尚未结算，请核对" to true
        }
        is WaterSessionUiState.BlePermissionNeeded -> "弱网兜底需要处理蓝牙权限" to true
        else -> return
    }
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onOpen,
        shape = UjsRadius.cardShape,
        color = if (warning) colors.errorContainer else colors.primaryContainer,
        contentColor = if (warning) colors.onErrorContainer else colors.onPrimaryContainer,
        modifier = Modifier.padding(horizontal = UjsSpacing.lg).fillMaxWidth().heightIn(min = UjsTouchTarget.waterPrimary),
    ) {
        Row(
            Modifier.padding(UjsSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        ) {
            Icon(painterResource(if (warning) R.drawable.ic_warning else R.drawable.ic_water_drop), null)
            Text(label, Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.labelLarge)
            Icon(painterResource(R.drawable.ic_chevron_right), "返回控水页")
        }
    }
}

@Composable
internal fun QuzhiAccountCard(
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
                                text = "登录后即可扫码开启饮水机。",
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
                                text = "趣智余额",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = accountState.balanceText?.let { "¥$it" } ?: "刷新查看余额",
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
internal fun ChannelStatusBanner(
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
                    Row(
                        Modifier.padding(horizontal = UjsSpacing.md, vertical = UjsSpacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                    ) {
                        Icon(
                            painterResource(if (cloud) R.drawable.ic_cloud else R.drawable.ic_bluetooth),
                            null,
                            Modifier.size(UjsSpacing.xl),
                            tint = colors.primary,
                        )
                        Text(channelLabel(session?.channel ?: WaterChannel.CLOUD_4G), style = MaterialTheme.typography.labelLarge)
                    }
                }
                Text(
                    statusText,
                    Modifier.align(Alignment.CenterVertically).semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.titleSmall.tabularNumbers(),
                )
            }
            if (session != null) {
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xxl),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                ) {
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
internal fun WaterMetric(label: String, value: String, prominent: Boolean = false) {
    Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = (if (prominent) MaterialTheme.typography.displaySmall else MaterialTheme.typography.headlineMedium).tabularNumbers(),
        )
    }
}

@Composable
internal fun WaterWetHandDock(content: @Composable ColumnScope.() -> Unit) {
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
internal fun ActiveWaterSessionCard(
    session: WaterSessionSnapshot,
    bannerTitle: String,
    statusNote: String,
    primaryLabel: String,
    primaryEnabled: Boolean,
    isStopPrimary: Boolean,
    isStarting: Boolean = false,
    tickLiveDuration: Boolean = false,
    onPrimaryClick: () -> Unit,
    onSecondarySyncClick: () -> Unit,
    onSwitchBleClick: (() -> Unit)?,
) {
    var showDetails by rememberSaveable(session.orderId) { mutableStateOf(false) }
    var nowMillis by remember(session.orderId, session.startedAtEpochMillis) {
        mutableLongStateOf(System.currentTimeMillis())
    }
    LaunchedEffect(tickLiveDuration, session.orderId, session.startedAtEpochMillis) {
        if (!tickLiveDuration || session.startedAtEpochMillis <= 0L) return@LaunchedEffect
        while (true) {
            nowMillis = System.currentTimeMillis()
            delay(1_000L)
        }
    }
    val displayedSeconds = if (tickLiveDuration) {
        liveElapsedSeconds(session, nowMillis)
    } else {
        session.elapsedSeconds.coerceAtLeast(0L)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(UjsSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
        ) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                contentColor = MaterialTheme.colorScheme.onSurface,
                shape = UjsRadius.cardShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(UjsSpacing.xl),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.lg),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_water_drop),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(UjsSpacing.xxl),
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                                Text(
                                    text = bannerTitle,
                                    style = MaterialTheme.typography.titleLarge,
                                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                                )
                                Text(
                                    text = formatDeviceTitle(session),
                                    style = MaterialTheme.typography.bodyMedium.tabularNumbers(),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        WaterChannelBadge(channel = session.channel)
                    }

                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xxxl),
                        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
                    ) {
                        WaterMetric("已用时长", formatDuration(displayedSeconds), prominent = true)
                        WaterMetric("当前费用", formatCharge(session.chargeFen), prominent = true)
                    }

                    if (isStarting) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }

                    Text(
                        text = statusNote,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            WaterSecondaryDetailsCard(
                title = "更多详情与操作",
                expanded = showDetails,
                onToggle = { showDetails = !showDetails },
                session = session,
            ) {
                OutlinedButton(
                    onClick = onSecondarySyncClick,
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("已按机身停止键？立即同步")
                }

                if (onSwitchBleClick != null && session.channel == WaterChannel.CLOUD_4G) {
                    TextButton(
                        onClick = onSwitchBleClick,
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text("弱网切至蓝牙兜底通道")
                    }
                }
            }
        }

        WaterWetHandDock {
            var tapped by remember(session.orderId, primaryEnabled) { mutableStateOf(false) }
            LaunchedEffect(tapped) {
                if (tapped) {
                    delay(QUZHI_WATER_TAP_GUARD_MS)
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
                Text(if (tapped) "正在停水…" else primaryLabel, style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

@Composable
internal fun QuzhiSettlingPane(
    session: WaterSessionSnapshot,
    onManualReconcile: () -> Unit,
) {
    var showDetails by rememberSaveable(session.orderId) { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(UjsSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer,
            contentColor = MaterialTheme.colorScheme.onSurface,
            shape = UjsRadius.cardShape,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(UjsSpacing.xl),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.lg),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_water_drop),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(UjsSpacing.xxl),
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                            Text(
                                text = "结算中…",
                                style = MaterialTheme.typography.titleLarge,
                                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            )
                            Text(
                                text = formatDeviceTitle(session),
                                style = MaterialTheme.typography.bodyMedium.tabularNumbers(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    WaterChannelBadge(channel = session.channel)
                }

                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xxxl),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
                ) {
                    WaterMetric("已用时长", formatDuration(session.elapsedSeconds))
                    WaterMetric(
                        label = "结算费用",
                        value = if (session.chargeFen > 0L) formatCharge(session.chargeFen) else "核算中",
                    )
                }

                Text(
                    text = "正在自动核对消费账单，完成后将自动刷新。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        WaterSecondaryDetailsCard(
            title = "查看订单详情",
            expanded = showDetails,
            onToggle = { showDetails = !showDetails },
            session = session,
        ) {
            OutlinedButton(
                onClick = onManualReconcile,
                shape = UjsRadius.capsuleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text("立即刷新核对")
            }
        }
    }
}

@Composable
private fun WaterSecondaryDetailsCard(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    session: WaterSessionSnapshot,
    actions: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = UjsRadius.cardShape,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Surface(
                onClick = onToggle,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.md),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Icon(
                        painter = painterResource(if (expanded) R.drawable.ic_expand_less else R.drawable.ic_expand_more),
                        contentDescription = if (expanded) "收起详情" else "展开详情",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = UjsSpacing.lg, end = UjsSpacing.lg, bottom = UjsSpacing.lg),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                ) {
                    HorizontalDivider()
                    DetailMetaRow("通信通道", channelLabel(session.channel))
                    DetailMetaRow("设备编号", session.deviceId)
                    DetailMetaRow("订单编号", maskOrderId(session.orderId))
                    actions()
                }
            }
        }
    }
}

@Composable
private fun WaterChannelBadge(channel: WaterChannel) {
    val isBle = channel == WaterChannel.BLE_FALLBACK
    Surface(
        shape = UjsRadius.capsuleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = UjsSpacing.md, vertical = UjsSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
        ) {
            Icon(
                painter = painterResource(if (isBle) R.drawable.ic_bluetooth else R.drawable.ic_cloud),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(UjsSpacing.lg),
            )
            Text(
                text = if (isBle) "BLE 兜底" else "在线",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun DetailMetaRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall.tabularNumbers(),
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}
