package com.ujsbox.app.ui.quzhi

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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
        Row(
            Modifier.padding(UjsSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        ) {
            Icon(painterResource(R.drawable.ic_warning), null)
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
                        Text(if (cloud) "4G 云端主通道" else "BLE 弱网兜底", style = MaterialTheme.typography.labelLarge)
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
private fun WaterMetric(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
        Text(label, style = MaterialTheme.typography.labelMedium)
        Text(value, style = MaterialTheme.typography.headlineMedium.tabularNumbers())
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
