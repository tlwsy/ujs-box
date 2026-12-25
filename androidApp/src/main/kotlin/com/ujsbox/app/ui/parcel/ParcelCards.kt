package com.ujsbox.app.ui.parcel

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.style.TextOverflow
import com.ujsbox.app.R
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.feature.parcel.ParcelOfficialSyncPhase
import com.ujsbox.feature.parcel.ParcelOverdueLevel
import com.ujsbox.feature.parcel.ParcelRecord
import com.ujsbox.feature.parcel.ParcelRecordSource
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun ParcelRecordCard(
    record: ParcelRecord,
    isPickedUp: Boolean,
    onCopyCode: () -> Unit,
    onTrackWaybill: (() -> Unit)? = null,
    onToggleStatus: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val semantic = LocalUjsSemanticColors.current
    var showTraces by remember(record.id) { mutableStateOf(false) }
    val containerColor = when {
        isPickedUp -> MaterialTheme.colorScheme.surfaceContainer
        record.overdueLevel == ParcelOverdueLevel.OVERDUE -> MaterialTheme.colorScheme.errorContainer
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }
    val contentColor = when {
        !isPickedUp && record.overdueLevel == ParcelOverdueLevel.OVERDUE -> MaterialTheme.colorScheme.onErrorContainer
        else -> MaterialTheme.colorScheme.onSurface
    }

    Surface(
        color = containerColor,
        contentColor = contentColor,
        shape = UjsRadius.cardShape,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(UjsSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            ) {
                Text(
                    text = record.pickupCode,
                    style = MaterialTheme.typography.headlineSmall.tabularNumbers(),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (record.source == ParcelRecordSource.OFFICIAL_SYNC ||
                    record.source == ParcelRecordSource.WAYBILL_SEARCH
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        shape = UjsRadius.capsuleShape,
                    ) {
                        Text(
                            text = if (record.source == ParcelRecordSource.OFFICIAL_SYNC) "官方同步" else "运单查得",
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = UjsSpacing.sm, vertical = UjsSpacing.xs),
                        )
                    }
                }
                if (!isPickedUp && record.overdueLevel != ParcelOverdueLevel.NORMAL) {
                    val isOverdue = record.overdueLevel == ParcelOverdueLevel.OVERDUE
                    Surface(
                        color = if (isOverdue) MaterialTheme.colorScheme.error else semantic.warningContainer,
                        contentColor = if (isOverdue) MaterialTheme.colorScheme.onError else semantic.onWarningContainer,
                        shape = UjsRadius.capsuleShape,
                    ) {
                        Text(
                            text = if (isOverdue) "滞留预警 · 避免退回" else "已入库超 48 小时",
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = UjsSpacing.sm, vertical = UjsSpacing.xs),
                        )
                    }
                }
            }

            val metaParts = buildList {
                if (record.stationName.isNotBlank()) add(record.stationName)
                if (record.courier.isNotBlank()) add(record.courier)
                if (record.shelfOrLocker.isNotBlank()) add(record.shelfOrLocker)
                if (record.waybillNo.isNotBlank()) add(record.waybillNo)
            }
            if (metaParts.isNotEmpty()) {
                Text(
                    text = metaParts.joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium.tabularNumbers(),
                    color = if (!isPickedUp && record.overdueLevel == ParcelOverdueLevel.OVERDUE) {
                        MaterialTheme.colorScheme.onErrorContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }

            val latestTrace = record.traces.firstOrNull()
            if (latestTrace != null) {
                Text(
                    text = if (latestTrace.formatTime.isNotBlank()) {
                        "${latestTrace.formatTime} · ${latestTrace.detail.ifBlank { latestTrace.actionDesc }}"
                    } else {
                        latestTrace.detail.ifBlank { latestTrace.actionDesc }
                    },
                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                    maxLines = if (showTraces) Int.MAX_VALUE else 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            val timeLabel = if (isPickedUp && record.pickedUpAtEpochMillis != null) {
                "已取于 ${formatParcelTimestamp(record.pickedUpAtEpochMillis!!)}"
            } else {
                "登记于 ${formatParcelTimestamp(record.arrivedAtEpochMillis)}"
            }
            Text(
                text = if (record.note.isNotBlank()) "$timeLabel · ${record.note}" else timeLabel,
                style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                color = if (!isPickedUp && record.overdueLevel == ParcelOverdueLevel.OVERDUE) {
                    MaterialTheme.colorScheme.onErrorContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )

            if (showTraces && record.traces.isNotEmpty()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
                ParcelWaybillTimelineBlock(traces = record.traces)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
            ) {
                FilledTonalButton(
                    onClick = onToggleStatus,
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Icon(
                        painter = painterResource(
                            if (isPickedUp) R.drawable.ic_radio_button_unchecked else R.drawable.ic_check_circle,
                        ),
                        contentDescription = null,
                        modifier = Modifier.size(UjsSpacing.xl),
                    )
                    Text(
                        text = if (isPickedUp) "恢复待取" else "标记已取",
                        modifier = Modifier.padding(start = UjsSpacing.xs),
                    )
                }
                if (record.traces.isNotEmpty()) {
                    TextButton(
                        onClick = { showTraces = !showTraces },
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text(if (showTraces) "收起物流" else "物流 (${record.traces.size})")
                    }
                }
                Spacer(Modifier.weight(1f))
                if (onTrackWaybill != null) {
                    IconButton(
                        onClick = onTrackWaybill,
                        modifier = Modifier.size(UjsTouchTarget.minimum),
                    ) {
                        Icon(painterResource(R.drawable.ic_search), stringResource(R.string.cd_search))
                    }
                }
                IconButton(
                    onClick = onCopyCode,
                    modifier = Modifier.size(UjsTouchTarget.minimum),
                ) {
                    Icon(painterResource(R.drawable.ic_content_copy), stringResource(R.string.cd_copy_pickup_code))
                }
                IconButton(
                    onClick = onEdit,
                    modifier = Modifier.size(UjsTouchTarget.minimum),
                ) {
                    Icon(painterResource(R.drawable.ic_edit), stringResource(R.string.cd_edit_parcel))
                }
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.size(UjsTouchTarget.minimum),
                ) {
                    Icon(painterResource(R.drawable.ic_delete), stringResource(R.string.cd_delete_parcel))
                }
            }
        }
    }
}

internal fun officialParcelsStatusLabel(
    hasSession: Boolean,
    syncPhase: ParcelOfficialSyncPhase,
): String = when (syncPhase) {
    ParcelOfficialSyncPhase.SYNCING -> "同步中…"
    ParcelOfficialSyncPhase.READY -> "已同步"
    ParcelOfficialSyncPhase.LOGIN_REQUIRED -> "未登录淘宝"
    ParcelOfficialSyncPhase.FALLBACK_H5,
    ParcelOfficialSyncPhase.ERROR,
    -> "同步失败"
    ParcelOfficialSyncPhase.IDLE -> if (hasSession) "官方包裹" else "未登录淘宝"
}

private fun formatParcelTimestamp(epochMillis: Long): String = runCatching {
    SimpleDateFormat("M月d日 HH:mm", Locale.CHINA).format(Date(epochMillis))
}.getOrDefault("--")
