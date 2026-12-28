package com.ujsbox.app.ui.card

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import com.ujsbox.app.R
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsEmptyStateView
import com.ujsbox.app.design.UjsErrorStateView
import com.ujsbox.app.design.UjsLoadingSkeleton
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.core.common.DomainError
import com.ujsbox.feature.card.CardRechargeKind
import com.ujsbox.feature.card.CardUiEvent
import com.ujsbox.feature.card.ElectricityUiState

@Composable
internal fun ElectricityTabContent(
    electricity: ElectricityUiState,
    isFromCache: Boolean,
    isRefreshing: Boolean,
    rechargeNotice: String?,
    onEvent: (CardUiEvent) -> Unit,
    onOpenAlertSettings: () -> Unit,
    onLogin: () -> Unit = {},
) {
    val semantic = LocalUjsSemanticColors.current
    val dorm = electricity.boundDorm

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(UjsSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        rechargeNotice?.takeIf { it.isNotBlank() }?.let { notice ->
            item(key = "elec-recharge-notice") {
                NoticeBannerCard(
                    message = notice,
                    onDismiss = { onEvent(CardUiEvent.DismissRechargeNotice) },
                )
            }
        }

        if (dorm == null) {
            item(key = "dorm-unbound") {
                UjsEmptyStateView(
                    iconRes = R.drawable.ic_bolt,
                    title = "尚未绑定宿舍",
                    description = "选择校区、区域、楼栋与房间后即可实时查询剩余电量、估算可用天数并开启低电量提醒。",
                    actionLabel = "选择并绑定宿舍",
                    onAction = { onEvent(CardUiEvent.OpenDormPicker) },
                )
            }
        } else {
            item(key = "dorm-hero") {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = UjsRadius.cardShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(UjsSpacing.lg),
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
                                Text("已绑定宿舍", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(dorm.title, style = MaterialTheme.typography.titleMedium)
                            }
                            IconButton(
                                onClick = onOpenAlertSettings,
                                modifier = Modifier.size(UjsTouchTarget.minimum),
                            ) {
                                Icon(painterResource(R.drawable.ic_tune), contentDescription = "低电量提醒设置")
                            }
                        }

                        if (electricity.isLoading && electricity.remainingKwh == null) {
                            UjsLoadingSkeleton(itemCount = 1)
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                                Text(
                                    text = electricity.remainingKwh?.let { "${formatKwh(it)} kWh" } ?: "—",
                                    style = MaterialTheme.typography.displaySmall.tabularNumbers(),
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                val sub = buildList {
                                    electricity.estimatedDaysRemaining?.let { add("按近期用电速率预计可用约 ${formatDays(it)} 天") }
                                    electricity.lastCheckedEpochMillis?.let { add("更新于 ${formatEpochTime(it)}") }
                                }.joinToString(" · ")
                                if (sub.isNotEmpty()) {
                                    Text(
                                        text = sub,
                                        style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }

                        if (electricity.isLowElectricity) {
                            Surface(
                                color = semantic.warningContainer,
                                contentColor = semantic.onWarningContainer,
                                shape = UjsRadius.smallShape,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = "当前电量已低于预警阈值（${formatKwh(electricity.lowElectricityThresholdKwh)} kWh），建议尽快购电避免断电。",
                                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                                    modifier = Modifier.padding(UjsSpacing.md),
                                )
                            }
                        }

                        electricity.tip?.takeIf { it.isNotBlank() }?.let { tip ->
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                shape = UjsRadius.smallShape,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = tip,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(UjsSpacing.md),
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md),
                        ) {
                            if (!electricity.rechargeBlocked) {
                                Button(
                                    onClick = { onEvent(CardUiEvent.OpenRecharge(CardRechargeKind.ELECTRICITY)) },
                                    enabled = !isFromCache && !isRefreshing,
                                    shape = UjsRadius.capsuleShape,
                                    modifier = Modifier
                                        .weight(1f)
                                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_open_in_new),
                                        contentDescription = null,
                                        modifier = Modifier.size(UjsSpacing.xl),
                                    )
                                    Spacer(modifier = Modifier.size(UjsSpacing.sm))
                                    Text("电费充值")
                                }
                            }
                            OutlinedButton(
                                onClick = { onEvent(CardUiEvent.RefreshElectricity) },
                                enabled = !electricity.isLoading,
                                shape = UjsRadius.capsuleShape,
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                            ) {
                                Text("刷新电量")
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                        ) {
                            TextButton(
                                onClick = { onEvent(CardUiEvent.OpenDormPicker) },
                                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                            ) {
                                Text("切换宿舍")
                            }
                            TextButton(
                                onClick = { onEvent(CardUiEvent.UnbindDorm) },
                                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                            ) {
                                Text("解除绑定")
                            }
                        }
                    }
                }
            }

            electricity.error?.let { err ->
                val isAuth = err is DomainError.AuthExpired
                item(key = "elec-error") {
                    UjsErrorStateView(
                        error = err,
                        retryLabel = if (isAuth) "重新登录" else "重试",
                        onRetry = {
                            if (isAuth) onLogin()
                            else onEvent(CardUiEvent.RefreshElectricity)
                        },
                    )
                }
            }

            if (electricity.showDetails.isNotEmpty()) {
                item(key = "elec-details") {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = UjsRadius.cardShape,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(UjsSpacing.lg),
                            verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                        ) {
                            Text("学校电表信息", style = MaterialTheme.typography.titleSmall)
                            electricity.showDetails.forEach { detail ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = detail.label,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Text(
                                        text = detail.value,
                                        style = MaterialTheme.typography.bodyMedium.tabularNumbers(),
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            electricity.rules?.let { rules ->
                item(key = "elec-rules") {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = UjsRadius.cardShape,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(UjsSpacing.lg),
                            verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                        ) {
                            Text("购电说明", style = MaterialTheme.typography.titleSmall)
                            val unitPrice = electricity.customPrice?.takeIf { it.isNotBlank() } ?: rules.price
                            if (unitPrice.isNotBlank()) {
                                Text(
                                    text = "电价参考：¥$unitPrice / kWh",
                                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (rules.remark.isNotBlank()) {
                                Text(
                                    text = rules.remark,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
