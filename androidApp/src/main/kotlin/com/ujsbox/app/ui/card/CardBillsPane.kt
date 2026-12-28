package com.ujsbox.app.ui.card

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import com.ujsbox.app.R
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsEmptyStateView
import com.ujsbox.app.design.UjsErrorStateView
import com.ujsbox.app.design.UjsLoadingSkeleton
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSemanticColors
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.app.design.toReadableMessage
import com.ujsbox.core.common.DomainError
import com.ujsbox.feature.card.BillDirectionFilter
import com.ujsbox.feature.card.CardBill
import com.ujsbox.feature.card.CardUiEvent
import com.ujsbox.feature.card.CardUiState
import java.time.YearMonth

@Composable
internal fun BillsTabContent(
    state: CardUiState.Content,
    onEvent: (CardUiEvent) -> Unit,
    onLogin: () -> Unit = {},
) {
    val semantic = LocalUjsSemanticColors.current
    val recentMonths = remember {
        val current = YearMonth.now(cardZone)
        (0..5).map { current.minusMonths(it.toLong()).toString() }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(UjsSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        item(key = "bill-direction-filters") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            ) {
                BillDirectionFilter.entries.forEach { filter ->
                    FilterChip(
                        selected = state.billFilter == filter,
                        onClick = { onEvent(CardUiEvent.SetBillFilter(filter, state.billMonth)) },
                        label = { Text(filter.label()) },
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    )
                }
            }
        }

        item(key = "bill-month-filters") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            ) {
                FilterChip(
                    selected = state.billMonth == null,
                    onClick = { onEvent(CardUiEvent.SetBillFilter(state.billFilter, null)) },
                    label = { Text("全部月份") },
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                )
                recentMonths.forEach { month ->
                    FilterChip(
                        selected = state.billMonth == month,
                        onClick = { onEvent(CardUiEvent.SetBillFilter(state.billFilter, month)) },
                        label = { Text(month, style = MaterialTheme.typography.labelLarge.tabularNumbers()) },
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    )
                }
            }
        }

        if (state.billsLoading && state.bills.isEmpty()) {
            item(key = "bills-loading") { UjsLoadingSkeleton(itemCount = 3) }
        } else if (state.billsError != null && state.bills.isEmpty()) {
            val err = state.billsError!!
            val isAuth = err is DomainError.AuthExpired
            item(key = "bills-error") {
                UjsErrorStateView(
                    error = err,
                    retryLabel = if (isAuth) "重新登录" else "重试",
                    onRetry = {
                        if (isAuth) onLogin()
                        else onEvent(CardUiEvent.SetBillFilter(state.billFilter, state.billMonth))
                    },
                )
            }
        } else if (state.bills.isEmpty()) {
            item(key = "bills-empty") {
                UjsEmptyStateView(
                    iconRes = R.drawable.ic_view_list,
                    title = "当前筛选下暂无账单",
                    description = "可以切换收支方向或月份条件查看历史记录。",
                    actionLabel = "重置筛选",
                    onAction = { onEvent(CardUiEvent.SetBillFilter(BillDirectionFilter.ALL, null)) },
                )
            }
        } else {
            item(key = "bills-card-list") {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = UjsRadius.cardShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column {
                        state.bills.forEachIndexed { idx, bill ->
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

            state.billsError?.let { err ->
                item(key = "bills-inline-error") {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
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
                            Text(
                                text = err.toReadableMessage(),
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = {
                                    if (state.billsPage <= 0) {
                                        onEvent(CardUiEvent.SetBillFilter(state.billFilter, state.billMonth))
                                    } else {
                                        onEvent(CardUiEvent.LoadMoreBills)
                                    }
                                },
                                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                            ) {
                                Text("重试")
                            }
                        }
                    }
                }
            }

            if (state.hasMoreBills) {
                item(key = "bills-load-more") {
                    OutlinedButton(
                        onClick = { onEvent(CardUiEvent.LoadMoreBills) },
                        enabled = !state.billsLoading,
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text(if (state.billsLoading) "正在加载更多…" else "加载更多账单")
                    }
                }
            }
        }
    }
}

@Composable
internal fun BillRow(
    bill: CardBill,
    semantic: UjsSemanticColors,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
        ) {
            Text(
                text = bill.title.ifBlank { "校园卡交易" },
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val meta = listOf(bill.time, bill.payment.ifBlank { bill.category })
                .filter { it.isNotBlank() }
                .joinToString(" · ")
            if (meta.isNotEmpty()) {
                Text(
                    text = meta,
                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Column(
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
        ) {
            val amountColor = when (bill.direction) {
                BillDirectionFilter.INCOME -> semantic.onSuccessContainer
                BillDirectionFilter.EXPENSE -> MaterialTheme.colorScheme.onSurface
                BillDirectionFilter.ALL -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            Text(
                text = formatBillAmount(bill.amountFen, bill.direction),
                style = MaterialTheme.typography.titleMedium.tabularNumbers(),
                color = amountColor,
            )
            bill.balanceFen?.let { bal ->
                Text(
                    text = "余额 ¥${formatYuanFromFen(bal)}",
                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
