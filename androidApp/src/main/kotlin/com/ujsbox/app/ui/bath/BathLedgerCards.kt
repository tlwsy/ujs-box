package com.ujsbox.app.ui.bath

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import com.ujsbox.app.R
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.feature.quzhi.BathAlerts
import com.ujsbox.feature.quzhi.BathBill
import com.ujsbox.feature.quzhi.BathDryer
import com.ujsbox.feature.quzhi.BathLogistics

@Composable
internal fun BathBalanceSummaryCard(
    logistics: BathLogistics,
    dryer: BathDryer,
    alerts: BathAlerts,
    onOpenAlertSettings: () -> Unit,
) {
    val semantic = LocalUjsSemanticColors.current
    val logisticsLow = alerts.alertsEnabled &&
        logistics.ledger.balanceFen != null &&
        logistics.ledger.balanceFen!! <= alerts.lowBalanceThresholdFen
    val campusLow = alerts.alertsEnabled &&
        dryer.ledger.balanceFen != null &&
        dryer.ledger.balanceFen!! <= alerts.lowBalanceThresholdFen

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
            ) {
                Text("账户余额与提醒", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(
                    onClick = onOpenAlertSettings,
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_tune),
                        contentDescription = null,
                        modifier = Modifier.size(UjsSpacing.xl),
                    )
                    Spacer(Modifier.size(UjsSpacing.xs))
                    Text(if (alerts.alertsEnabled) "阈值 ${formatBathYuanFromFen(alerts.lowBalanceThresholdFen)}" else "提醒已关")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md),
            ) {
                BathBalanceMetricTile(
                    title = "趣智后勤",
                    subtitle = bathBalanceSourceLabel(logistics.ledger.balanceSource),
                    amount = formatBathYuanFromFen(logistics.ledger.balanceFen),
                    meta = listOfNotNull(
                        if (logistics.ledger.isFromCache) "缓存" else null,
                        formatBathSyncedTime(logistics.ledger.lastSyncedEpochMillis),
                    ).joinToString(" · "),
                    isWarning = logisticsLow,
                    modifier = Modifier.weight(1f),
                )
                BathBalanceMetricTile(
                    title = "趣智校园",
                    subtitle = bathBalanceSourceLabel(dryer.ledger.balanceSource),
                    amount = formatBathYuanFromFen(dryer.ledger.balanceFen),
                    meta = listOfNotNull(
                        if (dryer.ledger.isFromCache) "缓存" else null,
                        formatBathSyncedTime(dryer.ledger.lastSyncedEpochMillis),
                    ).joinToString(" · "),
                    isWarning = campusLow,
                    modifier = Modifier.weight(1f),
                )
            }

            if (logisticsLow || campusLow) {
                Surface(
                    color = semantic.warningContainer,
                    contentColor = semantic.onWarningContainer,
                    shape = UjsRadius.smallShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "检测到账户余额低于 ${formatBathYuanFromFen(alerts.lowBalanceThresholdFen)}，建议及时充值以免影响洗浴或吹风。",
                        style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                        modifier = Modifier.padding(UjsSpacing.md),
                    )
                }
            }
        }
    }
}

@Composable
private fun BathBalanceMetricTile(
    title: String,
    subtitle: String,
    amount: String,
    meta: String,
    isWarning: Boolean,
    modifier: Modifier = Modifier,
) {
    val semantic = LocalUjsSemanticColors.current
    Surface(
        color = if (isWarning) semantic.warningContainer else MaterialTheme.colorScheme.surfaceContainer,
        contentColor = if (isWarning) semantic.onWarningContainer else MaterialTheme.colorScheme.onSurface,
        shape = UjsRadius.cardShape,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(UjsSpacing.md),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
        ) {
            Text(title, style = MaterialTheme.typography.labelLarge)
            Text(amount, style = MaterialTheme.typography.titleLarge.tabularNumbers())
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = if (isWarning) semantic.onWarningContainer else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (meta.isNotEmpty()) {
                Text(
                    text = meta,
                    style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                    color = if (isWarning) semantic.onWarningContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun BathBillRow(bill: BathBill) {
    val isPositive = (bill.amountFen ?: 0L) > 0L
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = UjsSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = UjsRadius.smallShape,
                ) {
                    Text(
                        text = bathSourceLabel(bill.source),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = UjsSpacing.sm, vertical = UjsSpacing.xs),
                    )
                }
                Text(
                    text = bathBillKindLabel(bill.kind),
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (bill.description.isNotBlank()) {
                Text(
                    text = bill.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = formatBathBillTime(bill.time),
                style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
            Text(
                text = formatBathSignedAmountFen(bill.amountFen),
                style = MaterialTheme.typography.titleMedium.tabularNumbers(),
                color = if (isPositive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
            bill.afterMoneyFen?.let { after ->
                Text(
                    text = "余 ${formatBathYuanFromFen(after)}",
                    style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
