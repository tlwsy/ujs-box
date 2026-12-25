package com.ujsbox.app.ui.card

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import com.ujsbox.app.design.UjsSemanticColors
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.feature.card.CardRechargeKind
import com.ujsbox.feature.card.CardRechargeRules
import com.ujsbox.feature.card.CardSection
import com.ujsbox.feature.card.CardSummary
import com.ujsbox.feature.card.CardUiEvent
import com.ujsbox.feature.card.CardUiState
import com.ujsbox.feature.card.ElectricityUiState

@Composable
internal fun OverviewTabContent(
    state: CardUiState.Content,
    semantic: UjsSemanticColors,
    onEvent: (CardUiEvent) -> Unit,
    onOpenBalanceAlertSettings: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(UjsSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        state.rechargeNotice?.takeIf { it.isNotBlank() }?.let { notice ->
            item(key = "recharge-notice") {
                NoticeBannerCard(
                    message = notice,
                    onDismiss = { onEvent(CardUiEvent.DismissRechargeNotice) },
                )
            }
        }

        if (state.cards.size > 1) {
            item(key = "card-selector") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                ) {
                    state.cards.forEach { card ->
                        FilterChip(
                            selected = card.id == state.selectedCard.id,
                            onClick = { onEvent(CardUiEvent.SelectCard(card.id)) },
                            label = { Text(card.name) },
                            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        )
                    }
                }
            }
        }

        item(key = "hero-card") {
            BalanceHeroCard(
                card = state.selectedCard,
                displayBalanceFen = state.displayBalanceFen,
                electronicBalanceFen = state.electronicBalanceFen,
                physicalBalanceFen = state.physicalBalanceFen,
                unsettledFen = state.unsettledFen,
                isBlocked = state.isBlocked,
                isLowBalance = state.isLowBalance,
                lowBalanceThresholdFen = state.lowBalanceThresholdFen,
                isFromCache = state.isFromCache,
                isRefreshing = state.isRefreshing,
                lastSyncedEpochMillis = state.lastSyncedEpochMillis,
                inlineNotice = state.inlineNotice,
                rechargeRules = state.cardRechargeRules,
                onOpenPaymentCode = { onEvent(CardUiEvent.OpenPaymentCode) },
                onOpenRecharge = { onEvent(CardUiEvent.OpenRecharge(CardRechargeKind.CARD)) },
                onOpenAlertSettings = onOpenBalanceAlertSettings,
            )
        }

        item(key = "dorm-preview") {
            DormSummaryCard(
                electricity = state.electricity,
                onOpenElectricity = { onEvent(CardUiEvent.SelectSection(CardSection.ELECTRICITY)) },
                onBindDorm = {
                    onEvent(CardUiEvent.SelectSection(CardSection.ELECTRICITY))
                    onEvent(CardUiEvent.OpenDormPicker)
                },
            )
        }

        item(key = "recent-bills-header") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("近期账单", style = MaterialTheme.typography.titleMedium)
                TextButton(
                    onClick = { onEvent(CardUiEvent.SelectSection(CardSection.BILLS)) },
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("查看全部")
                    Icon(
                        painter = painterResource(R.drawable.ic_chevron_right),
                        contentDescription = null,
                        modifier = Modifier.size(UjsSpacing.xl),
                    )
                }
            }
        }

        if (state.bills.isEmpty()) {
            item(key = "recent-bills-empty") {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = UjsRadius.cardShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = if (state.billsLoading) "正在同步账单…" else "暂无近期交易记录",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(UjsSpacing.lg),
                    )
                }
            }
        } else {
            item(key = "recent-bills-list") {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = UjsRadius.cardShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column {
                        state.bills.take(5).forEachIndexed { idx, bill ->
                            if (idx > 0) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(horizontal = UjsSpacing.lg),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                )
                            }
                            BillRow(bill = bill, semantic = semantic)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BalanceHeroCard(
    card: CardSummary,
    displayBalanceFen: Long?,
    electronicBalanceFen: Long?,
    physicalBalanceFen: Long?,
    unsettledFen: Long?,
    isBlocked: Boolean,
    isLowBalance: Boolean,
    lowBalanceThresholdFen: Long,
    isFromCache: Boolean,
    isRefreshing: Boolean,
    lastSyncedEpochMillis: Long?,
    inlineNotice: String?,
    rechargeRules: CardRechargeRules?,
    onOpenPaymentCode: () -> Unit,
    onOpenRecharge: () -> Unit,
    onOpenAlertSettings: () -> Unit,
) {
    val semantic = LocalUjsSemanticColors.current
    val actionsBlockedByCache = isFromCache || isRefreshing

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
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                    Text(card.name.ifBlank { "校园卡" }, style = MaterialTheme.typography.titleMedium)
                    val identity = listOf(card.maskedOwner, card.maskedNumber)
                        .filter { it.isNotBlank() }
                        .joinToString(" · ")
                    if (identity.isNotEmpty()) {
                        Text(
                            text = identity,
                            style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                IconButton(
                    onClick = onOpenAlertSettings,
                    modifier = Modifier.size(UjsTouchTarget.minimum),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_tune),
                        contentDescription = "低余额提醒设置",
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                Text(
                    text = "当前可用余额",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = displayBalanceFen?.let { "¥ ${formatYuanFromFen(it)}" } ?: "—",
                    style = MaterialTheme.typography.displaySmall.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            ) {
                electronicBalanceFen?.let { elec ->
                    BalanceSubChip("电子账户", "¥ ${formatYuanFromFen(elec)}", Modifier.weight(1f))
                }
                physicalBalanceFen?.let { phys ->
                    val label = if (unsettledFen != null && unsettledFen != 0L) {
                        "实体卡（含未结算 ¥${formatYuanFromFen(unsettledFen)}）"
                    } else {
                        "实体卡"
                    }
                    BalanceSubChip(label, "¥ ${formatYuanFromFen(phys)}", Modifier.weight(1f))
                }
            }

            if (isBlocked) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    shape = UjsRadius.smallShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "当前校园卡处于挂失或冻结状态，已禁用付款码。",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(UjsSpacing.md),
                    )
                }
            }

            if (isLowBalance) {
                Surface(
                    color = semantic.warningContainer,
                    contentColor = semantic.onWarningContainer,
                    shape = UjsRadius.smallShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "余额已低于预警阈值（¥ ${formatYuanFromFen(lowBalanceThresholdFen)}），建议及时充值。",
                        style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                        modifier = Modifier.padding(UjsSpacing.md),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md),
            ) {
                Button(
                    onClick = onOpenPaymentCode,
                    enabled = !actionsBlockedByCache && !isBlocked,
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_qr_code),
                        contentDescription = null,
                        modifier = Modifier.size(UjsSpacing.xl),
                    )
                    Spacer(modifier = Modifier.size(UjsSpacing.sm))
                    Text("出示付款码")
                }

                FilledTonalButton(
                    onClick = onOpenRecharge,
                    enabled = !actionsBlockedByCache,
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
                    Text("官方充值")
                }
            }

            rechargeRules?.let { rules ->
                val rangeText = buildString {
                    rules.minFen?.let { append("单笔 ¥${formatYuanFromFen(it)}") }
                    rules.maxFen?.let {
                        if (isNotEmpty()) append(" – ")
                        append("¥${formatYuanFromFen(it)}")
                    }
                    if (rules.wholeYuanOnly) {
                        if (isNotEmpty()) append(" · ")
                        append("仅限整元")
                    }
                }
                if (rangeText.isNotEmpty()) {
                    Text(
                        text = "充值限额：$rangeText",
                        style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            val statusMeta = buildList {
                if (isFromCache) add("本机缓存")
                lastSyncedEpochMillis?.let { add("更新于 ${formatEpochTime(it)}") }
                inlineNotice?.takeIf { it.isNotBlank() }?.let { add(it) }
            }.joinToString(" · ")
            if (statusMeta.isNotEmpty()) {
                Text(
                    text = statusMeta,
                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun BalanceSubChip(
    label: String,
    amount: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = UjsRadius.smallShape,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(UjsSpacing.md),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = amount,
                style = MaterialTheme.typography.titleSmall.tabularNumbers(),
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun DormSummaryCard(
    electricity: ElectricityUiState,
    onOpenElectricity: () -> Unit,
    onBindDorm: () -> Unit,
) {
    val semantic = LocalUjsSemanticColors.current
    val dorm = electricity.boundDorm

    Surface(
        onClick = if (dorm != null) onOpenElectricity else onBindDorm,
        color = if (electricity.isLowElectricity) semantic.warningContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = if (electricity.isLowElectricity) semantic.onWarningContainer else MaterialTheme.colorScheme.onSurface,
        shape = UjsRadius.cardShape,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = UjsTouchTarget.minimum),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(UjsSpacing.lg),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_bolt),
                contentDescription = null,
                tint = if (electricity.isLowElectricity) semantic.onWarningContainer else MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(UjsSpacing.xxl),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
            ) {
                Text(
                    text = dorm?.title ?: "宿舍电费",
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val summaryLine = when {
                    dorm == null -> "点击绑定宿舍，查看剩余电量与低电量提醒"
                    electricity.remainingKwh != null -> buildString {
                        append("剩余 ${formatKwh(electricity.remainingKwh!!)} kWh")
                        electricity.estimatedDaysRemaining?.let { days ->
                            append(" · 预计可用约 ${formatDays(days)} 天")
                        }
                        if (electricity.isLowElectricity) append(" · 电量偏低")
                    }
                    electricity.isLoading -> "正在查询剩余电量…"
                    else -> "进入查看宿舍电费详情"
                }
                Text(
                    text = summaryLine,
                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                )
            }
            Icon(
                painter = painterResource(R.drawable.ic_chevron_right),
                contentDescription = null,
                modifier = Modifier.size(UjsSpacing.xl),
            )
        }
    }
}

@Composable
internal fun NoticeBannerCard(
    message: String,
    onDismiss: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shape = UjsRadius.cardShape,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = UjsSpacing.lg, top = UjsSpacing.md, bottom = UjsSpacing.md, end = UjsSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text("知道了")
            }
        }
    }
}
