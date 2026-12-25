package com.ujsbox.app.ui.quzhi

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardType
import com.ujsbox.app.R
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.app.design.toReadableMessage
import com.ujsbox.core.common.DomainError
import com.ujsbox.feature.quzhi.WaterSessionUiEvent
import com.ujsbox.feature.quzhi.WaterSessionUiState

@Composable
internal fun QuzhiReconcilingPane(
    state: WaterSessionUiState.ReconcilingUnsettled,
    onOpenLogin: () -> Unit,
    onEvent: (WaterSessionUiEvent) -> Unit,
) {
    val semantic = LocalUjsSemanticColors.current
    val vendorOrderState = remember(state.session.orderId) { TextFieldState() }
    LaunchedEffect(state.canBindOrder) {
        if (!state.canBindOrder && vendorOrderState.text.isNotEmpty()) {
            vendorOrderState.edit { replace(0, length, "") }
        }
    }
    DisposableEffect(state.session.orderId) {
        onDispose {
            if (vendorOrderState.text.isNotEmpty()) {
                vendorOrderState.edit { replace(0, length, "") }
            }
        }
    }
    var confirmArchiveSubmitted by remember(
        state.session.orderId,
        state.archiveConfirmationRequested,
    ) { mutableStateOf(false) }

    if (state.canArchive && state.archiveConfirmationRequested) {
        AlertDialog(
            onDismissRequest = {
                if (!confirmArchiveSubmitted) {
                    onEvent(
                        WaterSessionUiEvent.ConfirmArchive(
                            orderId = state.session.orderId,
                            officialVerified = false,
                        ),
                    )
                }
            },
            shape = UjsRadius.cardShape,
            title = { Text("确认已在趣智小程序核实？") },
            text = {
                Text(
                    "请确认您已在趣智官方小程序确认本次用水已结束且无未结费用。" +
                        "确认后将立即联网重查；若查到对应账单将自动完成结算，否则归档本次本地记录并返回设备列表。",
                )
            },
            confirmButton = {
                Button(
                    enabled = !confirmArchiveSubmitted,
                    onClick = {
                        if (!confirmArchiveSubmitted) {
                            confirmArchiveSubmitted = true
                            onEvent(
                                WaterSessionUiEvent.ConfirmArchive(
                                    orderId = state.session.orderId,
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
                        onEvent(
                            WaterSessionUiEvent.ConfirmArchive(
                                orderId = state.session.orderId,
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
                session = state.session,
                warning = true,
            )

            val reason = state.reason
            val errorText = state.error?.toReadableMessage()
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
                        if (state.error is DomainError.AuthExpired) {
                            OutlinedButton(
                                onClick = onOpenLogin,
                                shape = UjsRadius.capsuleShape,
                                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                            ) {
                                Text("重新登录原趣智账号")
                            }
                        }
                    }
                }
            }

            if (state.canArchive) {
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
                            text = "已在趣智确认完成？",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "本次用水已不在设备上运行。若您已在趣智官方小程序确认结束且无未结费用，可归档本地核对记录并恢复使用。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedButton(
                            onClick = {
                                onEvent(
                                    WaterSessionUiEvent.RequestArchive(state.session.orderId),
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

            if (state.canBindOrder) {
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
                                onEvent(
                                    WaterSessionUiEvent.BindVendorOrder(
                                        orderId = state.session.orderId,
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
        }

        WaterWetHandDock {
            Button(
                onClick = { onEvent(WaterSessionUiEvent.Reconcile) },
                shape = UjsRadius.capsuleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = UjsTouchTarget.waterPrimary),
            ) {
                Text("立即核对未结算订单")
            }
            OutlinedButton(
                onClick = { onEvent(WaterSessionUiEvent.SwitchToBleFallback) },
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
