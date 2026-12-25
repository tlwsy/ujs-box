package com.ujsbox.app.ui.dashboard

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import com.ujsbox.app.R
import com.ujsbox.app.design.*
import com.ujsbox.app.ui.bath.formatBathSyncedTime
import com.ujsbox.app.ui.bath.formatBathYuanFromFen
import com.ujsbox.app.ui.quzhi.formatCharge
import com.ujsbox.app.ui.quzhi.formatDuration
import com.ujsbox.feature.bus.BusUiEvent
import com.ujsbox.feature.bus.BusUiState
import com.ujsbox.feature.bus.BusViewModel
import com.ujsbox.feature.pangguai.LaundryDeviceSummary
import com.ujsbox.feature.parcel.ParcelHeadlineSnapshot
import com.ujsbox.feature.quzhi.BathHeadlineSnapshot
import com.ujsbox.feature.quzhi.WaterChannel
import com.ujsbox.feature.quzhi.WaterSessionUiState

internal fun WaterSessionUiState.activeOrder() = when (this) {
    is WaterSessionUiState.Starting, is WaterSessionUiState.Dispensing, is WaterSessionUiState.StoppingConfirming,
    is WaterSessionUiState.ReconcilingUnsettled, is WaterSessionUiState.BlePermissionNeeded -> true
    else -> false
}

@Composable
internal fun WaterActivity(state: WaterSessionUiState, warning: Boolean, onOpen: () -> Unit) {
    val (session, status) = when (state) {
        is WaterSessionUiState.Starting -> state.session to "正在启动"
        is WaterSessionUiState.Dispensing -> state.session to "出水中"
        is WaterSessionUiState.StoppingConfirming -> state.session to "结算中…"
        is WaterSessionUiState.ReconcilingUnsettled -> state.session to if (state.isAutoReconciling) "结算中…" else "订单未结算，请核对"
        is WaterSessionUiState.BlePermissionNeeded -> state.session to "蓝牙兜底需要处理"
        else -> return
    }
    val deviceLine = buildString {
        if (session.channel == WaterChannel.BLE_FALLBACK) append("BLE 弱网兜底 · ")
        append(session.deviceName.ifBlank { "设备 ${session.deviceId}" })
    }
    DashboardCardView("趣智饮水 · $status", R.drawable.ic_water_drop, onOpen, warning) {
        Text("${formatDuration(session.elapsedSeconds)} · ${formatCharge(session.chargeFen)}",
            style = MaterialTheme.typography.headlineSmall.tabularNumbers())
        Text(deviceLine, style = MaterialTheme.typography.bodyMedium.tabularNumbers())
        Text(when {
            state is WaterSessionUiState.BlePermissionNeeded -> state.reason.toReadableMessage()
            state is WaterSessionUiState.ReconcilingUnsettled && !state.isAutoReconciling -> "进入控水页核对订单，等待结算回执。"
            state is WaterSessionUiState.StoppingConfirming || (state is WaterSessionUiState.ReconcilingUnsettled && state.isAutoReconciling) ->
                "正在自动核对消费账单，完成后自动刷新。"
            else -> "进入控制页停水，或按设备机身停止键。"
        }, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
internal fun LaundryActivityCard(
    active: List<LaundryDeviceSummary>,
    isOfflineCached: Boolean,
    onOpen: () -> Unit,
) {
    DashboardCardView("胖乖洗衣", R.drawable.ic_local_laundry_service, onOpen) {
        active.forEach { device ->
            val timer = device.reminder
            val status = if (timer == null) device.statusText else {
                val action = if (timer.isPickup) "取衣" else "排队"
                val source = if (timer.manual) "手动" else "预计"
                "$source$action · ${timer.countdownText}"
            }
            Text("${device.name} · $status", style = MaterialTheme.typography.titleMedium.tabularNumbers())
        }
        if (isOfflineCached) DashboardCaption("上次记录 · 请核对设备状态")
    }
}

@Composable
internal fun BusOverview(
    state: BusUiState,
    viewModel: BusViewModel,
    onLongClick: (() -> Unit)? = null,
    onOpen: () -> Unit,
) {
    DashboardCardView("实时公交", R.drawable.ic_directions_bus, onOpen, onLongClick = onLongClick) {
        when (state) {
            is BusUiState.Maintenance -> UjsMaintenanceStateView(state.notice)
            BusUiState.Loading -> UjsLoadingSkeleton(itemCount = 1)
            BusUiState.Empty -> DashboardCaption("暂无线路，打开地图查看。")
            is BusUiState.Error -> DashboardIssue(state.error, onOpen) { viewModel.onEvent(BusUiEvent.Refresh) }
            is BusUiState.Content -> {
                val line = state.mapLines.firstOrNull()
                if (line == null) {
                    DashboardCaption(if (state.query.isBlank()) "暂无可用线路" else "当前筛选无线路，点此进入地图修改。")
                } else {
                    Text("${line.lineNumber} · ${line.directionLabel}", style = MaterialTheme.typography.titleMedium.tabularNumbers())
                    val live = !state.isOfflineCached && (line.liveVehicleCount > 0 || (line.vehicles.isEmpty() && line.isLiveTelemetry))
                    val arrival = if (live) listOfNotNull(line.stopsAway?.let { "距本站 $it 站" }, line.etaText).joinToString(" · ") else ""
                    if (arrival.isNotEmpty()) {
                        Text(arrival, style = MaterialTheme.typography.headlineSmall.tabularNumbers())
                        state.boardingStop?.let { DashboardCaption("上车站 · $it") }
                    } else {
                        DashboardCaption(when {
                            state.isOfflineCached -> "离线线路 · 暂无实时预报"
                            line.telemetryError != null -> "车辆定位暂不可用"
                            live && line.liveVehicleCount > 0 -> "${line.liveVehicleCount} 辆在线 · 打开地图查看"
                            else -> line.arrivalNotice ?: "打开地图查看车辆和到站预报"
                        })
                    }
                }
            }
        }
    }
}

@Composable
internal fun ParcelOverview(
    headline: ParcelHeadlineSnapshot,
    onLongClick: (() -> Unit)? = null,
    onOpenPickup: () -> Unit,
    onOpenIdentity: () -> Unit,
) {
    DashboardCardView(
        label = "驿站取件",
        icon = R.drawable.ic_inventory_2,
        onOpen = onOpenPickup,
        warning = !headline.isMaintenance && headline.overdueCount > 0,
        onLongClick = onLongClick,
    ) {
        when {
            headline.isMaintenance -> DashboardCaption("维护中")
            headline.pendingCount == 0 && headline.inTransitCount == 0 -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                ) {
                    Text(
                        text = "暂无待取件",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    FilledTonalButton(
                        onClick = onOpenIdentity,
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
                    ) {
                        Text("身份码")
                    }
                }
            }
            headline.pendingCount == 0 && headline.inTransitCount > 0 -> {
                Text(
                    text = "${headline.inTransitCount} 件快递在途",
                    style = MaterialTheme.typography.titleMedium.tabularNumbers(),
                )
                headline.latestInTransit?.let { transit ->
                    val status = transit.transitStatusLabel.ifBlank { "运输中" }
                    val meta = listOfNotNull(
                        transit.courier.takeIf { it.isNotBlank() },
                        status,
                        transit.waybillNo.takeIf { it.isNotBlank() }?.let { "尾号 ${it.takeLast(4)}" },
                    ).joinToString(" · ")
                    if (meta.isNotBlank()) DashboardCaption(meta)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
                    FilledTonalButton(
                        onClick = onOpenIdentity,
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
                    ) {
                        Text("身份码")
                    }
                }
            }
            else -> {
                val summaryParts = buildList {
                    add("${headline.pendingCount} 件待取")
                    if (headline.inTransitCount > 0) add("${headline.inTransitCount} 件在途")
                    if (headline.overdueCount > 0) add("${headline.overdueCount} 件滞留预警")
                }
                Text(
                    text = summaryParts.joinToString(" · "),
                    style = MaterialTheme.typography.titleMedium.tabularNumbers(),
                )
                headline.latestParcel?.let { latest ->
                    Text(
                        text = latest.pickupCode,
                        style = MaterialTheme.typography.headlineSmall.tabularNumbers(),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val meta = listOf(latest.stationName, latest.courier, latest.shelfOrLocker)
                        .filter { it.isNotBlank() }
                        .joinToString(" · ")
                    if (meta.isNotBlank()) DashboardCaption(meta)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
                    FilledTonalButton(
                        onClick = onOpenIdentity,
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
                    ) {
                        Text("身份码")
                    }
                }
            }
        }
    }
}

@Composable
internal fun BathOverview(
    headline: BathHeadlineSnapshot,
    onLongClick: (() -> Unit)? = null,
    onOpen: () -> Unit,
) {
    DashboardCardView(
        label = "洗浴热水",
        icon = R.drawable.ic_shower,
        onOpen = onOpen,
        warning = !headline.isMaintenance && headline.isLowBalance,
        onLongClick = onLongClick,
    ) {
        when {
            headline.isMaintenance -> DashboardCaption("维护中")
            !headline.available -> DashboardCaption("登录趣智后勤或趣智校园查看洗浴 / 吹风使用码与余额。")
            else -> {
                val summary = listOfNotNull(
                    headline.logisticsBalanceFen?.let { "后勤 ${formatBathYuanFromFen(it)}" },
                    headline.campusBalanceFen?.let { "校园 ${formatBathYuanFromFen(it)}" },
                ).joinToString(" · ")
                Text(
                    text = summary.ifEmpty { "进入查看洗浴与吹风机使用码" },
                    style = MaterialTheme.typography.titleMedium.tabularNumbers(),
                )
                val meta = listOfNotNull(
                    if (headline.isLowBalance) "余额偏低，请及时充值" else null,
                    if (headline.isFromCache) "缓存" else null,
                    formatBathSyncedTime(headline.lastSyncedEpochMillis)?.let { "同步于 $it" },
                ).joinToString(" · ")
                if (meta.isNotEmpty()) DashboardCaption(meta)
            }
        }
    }
}
