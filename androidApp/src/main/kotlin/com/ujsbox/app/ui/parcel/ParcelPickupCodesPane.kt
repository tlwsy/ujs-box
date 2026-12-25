package com.ujsbox.app.ui.parcel

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import com.ujsbox.app.AlarmIssue
import com.ujsbox.app.R
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.feature.parcel.ParcelOfficialSyncPhase
import com.ujsbox.feature.parcel.ParcelRecord
import com.ujsbox.feature.parcel.ParcelUiEvent
import com.ujsbox.feature.parcel.ParcelUiState

@Composable
internal fun ParcelPickupCodesTabPane(
    state: ParcelUiState.Content,
    alarmIssue: AlarmIssue?,
    onEvent: (ParcelUiEvent) -> Unit,
    onToggleOverdueReminder: (Boolean) -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onRetryAlarms: () -> Unit,
    onOpenTaobaoAuth: (Boolean) -> Unit,
    onOpenSmsImport: () -> Unit,
    onOpenAddManual: () -> Unit,
    onEditRecord: (ParcelRecord) -> Unit,
    onConfirmClearPickedUp: () -> Unit,
    onCopyCode: (String) -> Unit,
    onCopyText: (String, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(
            start = UjsSpacing.lg,
            end = UjsSpacing.lg,
            top = UjsSpacing.xs,
            bottom = UjsSpacing.xxl,
        ),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        item(key = "waybill_inline_search") {
            ParcelInlineWaybillSearchCard(
                searchState = state.waybillSearch,
                hasNativeSession = state.hasNativeSession,
                isLoggingOut = state.isLoggingOutOfficialSession,
                onEvent = onEvent,
                onOpenTaobaoAuth = onOpenTaobaoAuth,
            )
        }

        item(key = "official_sync_bar") {
            var showMoreMenu by remember { mutableStateOf(false) }
            val statusLabel = officialParcelsStatusLabel(
                hasSession = state.hasNativeSession,
                syncPhase = state.officialSyncPhase,
            )
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = UjsRadius.cardShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = UjsSpacing.lg, end = UjsSpacing.xs, top = UjsSpacing.sm, bottom = UjsSpacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                ) {
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.titleSmall,
                        color = if (state.officialSyncPhase == ParcelOfficialSyncPhase.ERROR) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        modifier = Modifier.weight(1f),
                    )
                    if (state.hasNativeSession) {
                        FilledTonalButton(
                            onClick = { onEvent(ParcelUiEvent.SyncOfficialParcels) },
                            enabled = state.officialSyncPhase != ParcelOfficialSyncPhase.SYNCING && !state.isLoggingOutOfficialSession,
                            shape = UjsRadius.capsuleShape,
                            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_refresh),
                                contentDescription = null,
                                modifier = Modifier.size(UjsSpacing.xl),
                            )
                            Text(
                                text = if (state.officialSyncPhase == ParcelOfficialSyncPhase.SYNCING) "同步中" else "同步",
                                modifier = Modifier.padding(start = UjsSpacing.xs),
                            )
                        }
                    } else {
                        FilledTonalButton(
                            onClick = { onOpenTaobaoAuth(false) },
                            enabled = !state.isLoggingOutOfficialSession,
                            shape = UjsRadius.capsuleShape,
                            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Text("登录")
                        }
                    }
                    Box {
                        IconButton(
                            onClick = { showMoreMenu = true },
                            modifier = Modifier.size(UjsTouchTarget.minimum),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_more_vert),
                                contentDescription = stringResource(R.string.cd_add_parcel),
                            )
                        }
                        DropdownMenu(
                            expanded = showMoreMenu,
                            onDismissRequest = { showMoreMenu = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text("粘贴短信") },
                                leadingIcon = {
                                    Icon(painterResource(R.drawable.ic_content_paste), null, Modifier.size(UjsSpacing.xl))
                                },
                                onClick = {
                                    showMoreMenu = false
                                    onOpenSmsImport()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("手动添加") },
                                leadingIcon = {
                                    Icon(painterResource(R.drawable.ic_add), null, Modifier.size(UjsSpacing.xl))
                                },
                                onClick = {
                                    showMoreMenu = false
                                    onOpenAddManual()
                                },
                            )
                        }
                    }
                }
            }
        }

        if (state.stationGroups.isEmpty() && state.inTransitParcels.isEmpty()) {
            item(key = "local_empty") {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = UjsRadius.cardShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = UjsSpacing.xxxl, horizontal = UjsSpacing.lg),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
                    ) {
                        Surface(
                            shape = UjsRadius.capsuleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_inventory_2),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.padding(UjsSpacing.md).size(UjsSpacing.xxl),
                            )
                        }
                        Text(
                            text = "暂无待取件",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        } else {
            state.stationGroups.forEach { group ->
                item(key = "group_header_${group.stationName}") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = UjsSpacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = group.stationName.ifBlank { "未分类驿站" },
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "${group.parcels.size} 件",
                            style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                items(group.parcels, key = { it.id }) { record ->
                    ParcelRecordCard(
                        record = record,
                        isPickedUp = false,
                        onCopyCode = { onCopyCode(record.pickupCode) },
                        onTrackWaybill = if (record.waybillNo.isNotBlank()) {
                            { onEvent(ParcelUiEvent.SearchWaybill(record.waybillNo)) }
                        } else null,
                        onToggleStatus = { onEvent(ParcelUiEvent.MarkPickedUp(record.id)) },
                        onEdit = { onEditRecord(record) },
                        onDelete = { onEvent(ParcelUiEvent.DeleteParcel(record.id)) },
                    )
                }
            }

            if (state.inTransitParcels.isNotEmpty()) {
                item(key = "in_transit_header") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = UjsSpacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "在途快递",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "${state.inTransitParcels.size} 件",
                            style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                items(state.inTransitParcels, key = { "transit_${it.id}" }) { record ->
                    ParcelInTransitCard(
                        record = record,
                        onRefresh = { onEvent(ParcelUiEvent.SearchWaybill(record.waybillNo)) },
                        onCopyWaybill = { onCopyText(record.waybillNo, "已复制运单号") },
                        onDelete = { onEvent(ParcelUiEvent.DeleteParcel(record.id)) },
                    )
                }
            }
        }

        if (state.pickedUpParcels.isNotEmpty()) {
            item(key = "picked_up_header") {
                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = UjsSpacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = { onEvent(ParcelUiEvent.ToggleShowPickedUp) },
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text(
                            text = "已取历史 (${state.pickedUpParcels.size})",
                            style = MaterialTheme.typography.titleSmall.tabularNumbers(),
                        )
                        Icon(
                            painter = painterResource(
                                if (state.showPickedUp) R.drawable.ic_expand_less else R.drawable.ic_expand_more,
                            ),
                            contentDescription = null,
                            modifier = Modifier.size(UjsSpacing.xl),
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    if (state.showPickedUp) {
                        TextButton(
                            onClick = onConfirmClearPickedUp,
                            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Text("清空已取", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
            if (state.showPickedUp) {
                items(state.pickedUpParcels, key = { "picked_${it.id}" }) { record ->
                    ParcelRecordCard(
                        record = record,
                        isPickedUp = true,
                        onCopyCode = { onCopyCode(record.pickupCode) },
                        onTrackWaybill = if (record.waybillNo.isNotBlank()) {
                            { onEvent(ParcelUiEvent.SearchWaybill(record.waybillNo)) }
                        } else null,
                        onToggleStatus = { onEvent(ParcelUiEvent.RestorePending(record.id)) },
                        onEdit = { onEditRecord(record) },
                        onDelete = { onEvent(ParcelUiEvent.DeleteParcel(record.id)) },
                    )
                }
            }
        }

        item(key = "overdue_reminder_card") {
            val semantic = LocalUjsSemanticColors.current
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = UjsRadius.cardShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.md),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                        ) {
                            Text("超时提醒", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = "48h / 72h",
                                style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = state.overdueReminderEnabled,
                            onCheckedChange = onToggleOverdueReminder,
                        )
                    }
                    if (state.overdueReminderEnabled && alarmIssue != null) {
                        Surface(
                            color = semantic.warningContainer,
                            contentColor = semantic.onWarningContainer,
                            shape = UjsRadius.smallShape,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = UjsSpacing.md, end = UjsSpacing.xs, top = UjsSpacing.xs, bottom = UjsSpacing.xs),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = if (alarmIssue == AlarmIssue.NotificationsOff) "通知未开启" else "排程失败",
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(
                                    onClick = if (alarmIssue == AlarmIssue.NotificationsOff) onOpenNotificationSettings else onRetryAlarms,
                                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                                ) {
                                    Text(if (alarmIssue == AlarmIssue.NotificationsOff) "去设置" else "重试")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
