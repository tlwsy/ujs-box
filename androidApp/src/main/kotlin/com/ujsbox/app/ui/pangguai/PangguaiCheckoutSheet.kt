package com.ujsbox.app.ui.pangguai

import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.ujsbox.app.BuildConfig
import com.ujsbox.app.PangguaiAlipay
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.feature.pangguai.PangguaiUiEvent
import com.ujsbox.feature.pangguai.WasherCheckout
import com.ujsbox.feature.pangguai.WasherCheckoutStage
import com.ujsbox.feature.pangguai.WasherSimulationResult

internal const val PANGGUAI_SIMULATION_LABEL = "模拟支付 · 不扣款、不启动设备"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PangguaiCheckoutSheet(checkout: WasherCheckout, onEvent: (PangguaiUiEvent) -> Unit) {
    if (checkout.simulated && !BuildConfig.DEBUG) return

    val stage = checkout.stage
    val busy = stage == WasherCheckoutStage.PREPARING || stage == WasherCheckoutStage.CHECKING ||
        (!checkout.simulated && stage == WasherCheckoutStage.CASHIER)
    val cashier = checkout.simulated && stage == WasherCheckoutStage.CASHIER
    val closeLabel = if (checkout.simulated) "返回目录" else "关闭"
    val dismiss: () -> Unit = {
        when {
            busy -> Unit
            cashier -> onEvent(PangguaiUiEvent.SimulationResult(checkout, WasherSimulationResult.CANCEL))
            else -> onEvent(PangguaiUiEvent.DismissCheckout(checkout))
        }
    }
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    // A swipe hides the sheet before the shared layer publishes the cancellation message.
    LaunchedEffect(stage) {
        if (checkout.simulated && stage == WasherCheckoutStage.CANCELLED && !sheetState.isVisible) sheetState.show()
    }

    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    ModalBottomSheet(
        onDismissRequest = dismiss,
        sheetState = sheetState,
        sheetGesturesEnabled = !busy,
        properties = ModalBottomSheetProperties(
            shouldDismissOnBackPress = !busy,
            shouldDismissOnClickOutside = !busy,
        ),
        shape = UjsRadius.sheetShape,
        containerColor = colors.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding()
                .padding(horizontal = UjsSpacing.lg).padding(bottom = UjsSpacing.xxl),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
        ) {
            val stageTitle = if (checkout.simulated) {
                PANGGUAI_SIMULATION_LABEL
            } else when (stage) {
                WasherCheckoutStage.PREPARING -> "正在下单"
                WasherCheckoutStage.CASHIER -> "正在打开支付宝"
                WasherCheckoutStage.CHECKING -> "正在确认结果"
                WasherCheckoutStage.PAID -> "付款成功"
                WasherCheckoutStage.PENDING -> "订单待支付"
                WasherCheckoutStage.CANCELLED -> "订单已关闭"
                WasherCheckoutStage.FAILED -> "下单未成功"
            }
            Text(
                stageTitle,
                style = type.titleMedium,
                color = if (stage == WasherCheckoutStage.FAILED) colors.error else colors.primary,
            )
            Text(checkout.priceText, style = type.headlineLarge.tabularNumbers())
            Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                Text(checkout.deviceName, style = type.titleMedium.tabularNumbers())
                Text(
                    listOf(checkout.modeName, checkout.durationText).filter(String::isNotBlank).joinToString(" · "),
                    style = type.bodyMedium.tabularNumbers(), color = colors.onSurfaceVariant,
                )
            }
            HorizontalDivider()
            Text(
                checkout.message, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = type.bodyMedium.tabularNumbers(),
                color = if (stage == WasherCheckoutStage.FAILED) colors.error else colors.onSurface,
            )
            val button = Modifier.fillMaxWidth().heightIn(min = UjsTouchTarget.minimum)
            when {
                busy -> LinearProgressIndicator(Modifier.fillMaxWidth())
                cashier -> {
                    Button(
                        onClick = { onEvent(PangguaiUiEvent.SimulationResult(checkout, WasherSimulationResult.SUCCESS)) },
                        modifier = button, shape = UjsRadius.capsuleShape,
                    ) { Text("模拟支付成功") }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
                        TextButton(
                            onClick = dismiss,
                            modifier = Modifier.weight(1f).heightIn(min = UjsTouchTarget.minimum),
                        ) { Text("取消") }
                        FilledTonalButton(
                            onClick = { onEvent(PangguaiUiEvent.SimulationResult(checkout, WasherSimulationResult.PENDING)) },
                            modifier = Modifier.weight(1f).heightIn(min = UjsTouchTarget.minimum),
                            shape = UjsRadius.capsuleShape,
                        ) { Text("模拟处理中") }
                    }
                }
                stage == WasherCheckoutStage.PENDING && (checkout.canCheck || checkout.canResume || checkout.canCancel) -> {
                    val activity = LocalActivity.current as? ComponentActivity
                    if (!checkout.simulated && checkout.canResume && activity != null) {
                        Button(
                            onClick = {
                                PangguaiAlipay.cashier(activity)?.let { cashier ->
                                    onEvent(PangguaiUiEvent.ResumePayment(checkout, cashier))
                                }
                            },
                            modifier = button, shape = UjsRadius.capsuleShape,
                        ) { Text("继续付款") }
                    }
                    if (checkout.canCheck) {
                        if (!checkout.simulated && checkout.canResume && activity != null) {
                            FilledTonalButton(
                                onClick = { onEvent(PangguaiUiEvent.CheckPayment(checkout)) },
                                modifier = button, shape = UjsRadius.capsuleShape,
                            ) { Text("刷新状态") }
                        } else {
                            Button(
                                onClick = { onEvent(PangguaiUiEvent.CheckPayment(checkout)) },
                                modifier = button, shape = UjsRadius.capsuleShape,
                            ) { Text(if (checkout.simulated) "查询模拟结果" else "刷新状态") }
                        }
                    }
                    if (!checkout.simulated && checkout.canCancel) {
                        TextButton(
                            onClick = { onEvent(PangguaiUiEvent.CancelPayment(checkout)) },
                            modifier = button,
                        ) { Text("取消订单", color = colors.error) }
                    }
                    TextButton(onClick = dismiss, modifier = button) { Text(closeLabel) }
                }
                else -> Button(onClick = dismiss, modifier = button, shape = UjsRadius.capsuleShape) {
                    Text(if (stage == WasherCheckoutStage.PAID) "完成" else closeLabel)
                }
            }
        }
    }
}
