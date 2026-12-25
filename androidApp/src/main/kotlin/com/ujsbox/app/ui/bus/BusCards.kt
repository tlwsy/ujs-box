package com.ujsbox.app.ui.bus

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import com.ujsbox.app.BuildConfig
import com.ujsbox.app.R
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSemanticColors
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.core.common.GeoPoint
import com.ujsbox.feature.bus.BusFixStatus
import com.ujsbox.feature.bus.BusLineSummary
import com.ujsbox.feature.bus.BusMapVehicle
import com.ujsbox.feature.bus.BusServicePeriod
import com.ujsbox.feature.bus.BusUiState
import com.ujsbox.feature.bus.BusVehicleRelation
import com.ujsbox.feature.bus.BusVehicleSummary
import java.util.Locale

private enum class VehicleStatusGroup(val label: String, val symbol: String) {
    LIVE("实时", "●"),
    DELAYED("延迟", "◉"),
    HISTORY("历史", "○");

    fun color(colors: ColorScheme, semantic: UjsSemanticColors) = when (this) {
        LIVE -> semantic.onSuccessContainer
        DELAYED -> semantic.onWarningContainer
        HISTORY -> colors.outline
    }
}

private val BusMapVehicle.statusGroup: VehicleStatusGroup
    get() = when (status) {
        BusFixStatus.LIVE -> VehicleStatusGroup.LIVE
        BusFixStatus.DELAYED -> VehicleStatusGroup.DELAYED
        BusFixStatus.STALE, BusFixStatus.CACHED -> VehicleStatusGroup.HISTORY
    }

private val BusVehicleSummary.isHistoryFix: Boolean
    get() = status == BusFixStatus.STALE || status == BusFixStatus.CACHED

// Custom feeds can provide a line-level fix or forecast without individual vehicles.
private val BusLineSummary.hasLiveSummary: Boolean
    get() = vehicles.isEmpty() && isLiveTelemetry

@Composable
internal fun SelectedVehicleFloatingCard(
    vehicle: BusMapVehicle,
    boardingStop: String?,
    isFollowing: Boolean,
    onToggleFollow: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val semantic = LocalUjsSemanticColors.current
    val toneColor = vehicle.tone.routeColor(colors, semantic)
    val onToneColor = vehicle.tone.onRouteColor(colors, semantic)

    Surface(
        color = colors.surfaceContainerHigh,
        shape = UjsRadius.cardShape,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(UjsSpacing.md),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            ) {
                Surface(
                    color = toneColor,
                    contentColor = onToneColor,
                    shape = UjsRadius.smallShape,
                ) {
                    Text(
                        text = vehicle.lineNumber,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(horizontal = UjsSpacing.sm, vertical = UjsSpacing.xs),
                    )
                }
                vehicle.relationLabel?.let { rel ->
                    val (bg, fg) = when (vehicle.relation) {
                        BusVehicleRelation.ARRIVING -> semantic.successContainer to semantic.onSuccessContainer
                        BusVehicleRelation.APPROACHING -> colors.primaryContainer to colors.onPrimaryContainer
                        BusVehicleRelation.PASSED -> colors.surfaceContainerHighest to colors.onSurfaceVariant
                        BusVehicleRelation.NEUTRAL -> colors.surfaceContainerHighest to colors.onSurfaceVariant
                    }
                    Surface(color = bg, contentColor = fg, shape = UjsRadius.smallShape) {
                        Text(
                            text = rel,
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = UjsSpacing.sm, vertical = UjsSpacing.xs),
                        )
                    }
                }
                SpacerWeight(Modifier.weight(1f))
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(UjsTouchTarget.minimum),
                ) {
                    Icon(painterResource(R.drawable.ic_close), stringResource(R.string.cd_close))
                }
            }

            val primaryInfo = listOfNotNull(
                vehicle.arrivalText?.let { text ->
                    if (boardingStop != null && !text.contains("本站")) "距$boardingStop $text" else text
                },
                vehicle.nextStopName?.let { "下一站：$it" },
            ).joinToString(" · ").ifBlank { vehicle.statusText }

            Text(
                text = primaryInfo,
                style = MaterialTheme.typography.bodyMedium.tabularNumbers(),
                color = colors.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            ) {
                val meta = listOfNotNull(
                    vehicle.statusText,
                    vehicle.ageLabel ?: vehicle.reportedTime.takeIf { it.isNotBlank() },
                    if (!vehicle.isSnapped) "偏离常规路段" else null,
                ).joinToString(" · ")
                Text(
                    text = meta,
                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                FilledTonalButton(
                    onClick = onToggleFollow,
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text(if (isFollowing) "停止跟随" else "跟随此车")
                }
            }
        }
    }
}

@Composable
private fun SpacerWeight(modifier: Modifier) {
    Box(modifier)
}

@Composable
internal fun BusMapBadge(content: BusUiState.Content?, vehicles: List<BusMapVehicle>) {
    val colors = MaterialTheme.colorScheme
    val semantic = LocalUjsSemanticColors.current
    if (vehicles.isNotEmpty()) {
        Text(
            text = buildAnnotatedString {
                VehicleStatusGroup.entries.forEach { group ->
                    val count = vehicles.count { it.statusGroup == group }
                    if (count == 0) return@forEach
                    if (length > 0) append("  ")
                    withStyle(SpanStyle(color = group.color(colors, semantic))) { append(group.symbol) }
                    append(" ${group.label} $count")
                }
            },
            style = MaterialTheme.typography.labelLarge.tabularNumbers(),
            color = colors.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    } else {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_directions_bus),
                contentDescription = null,
                tint = colors.primary,
                modifier = Modifier.size(UjsSpacing.xl),
            )
            Text(
                text = if (content?.isCustomCatalog == true) "江大校园图 · 自定义标注线路" else "江大校园图 · 校内公交",
                style = MaterialTheme.typography.labelLarge,
                color = colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun BoardingStopMenu(content: BusUiState.Content, onSelect: (String?) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(
            onClick = { expanded = true },
            shape = UjsRadius.capsuleShape,
            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
        ) {
            Text(
                text = content.boardingStop?.let { "本站：$it" } ?: "选择候车站",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text(if (content.nearby.automatic) "关闭自动选站，仅看车辆位置" else "仅看车辆位置") },
                onClick = { expanded = false; onSelect(null) },
            )
            content.boardingStops.forEach { name ->
                DropdownMenuItem(
                    text = { Text(name) },
                    onClick = { expanded = false; onSelect(name) },
                )
            }
        }
    }
}

@Composable
internal fun BusLineCard(
    line: BusLineSummary,
    expanded: Boolean,
    boardingStop: String?,
    isAlertArmed: Boolean,
    onToggleExpand: () -> Unit,
    onFocusVehicle: (String) -> Unit,
    onSelectStop: (String) -> Unit,
    onToggleArrivalAlert: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val semantic = LocalUjsSemanticColors.current
    val toneColor = line.tone.routeColor(colors, semantic)
    val liveCount = line.liveVehicleCount
    val hasLiveData = liveCount > 0 || line.hasLiveSummary
    val servicePeriod = line.currentServicePeriod()
    val serviceHint = line.currentServicePeriodHint()
    val online = liveCount.takeIf { it > 0 }?.let { "$it 辆在线" }
    val arrival = when {
        line.isArrivingSoon && hasLiveData && boardingStop != null -> "即将进站"
        line.stopsAway != null && hasLiveData -> "距本站 ${line.stopsAway} 站"
        else -> line.arrivalNotice
    }
    val headline = arrival ?: online ?: when {
        line.telemetryError != null -> "定位异常"
        servicePeriod == BusServicePeriod.OFF_HOURS -> "非运营时段"
        line.hasLiveSummary -> "实时更新"
        line.vehicles.isNotEmpty() || line.nearestVehicleLocation != null -> "仅历史位置"
        else -> "暂无定位"
    }
    val detail = listOfNotNull(
        online?.takeIf { expanded && arrival != null },
        line.etaText?.takeIf { hasLiveData }
            ?: line.vehicles.firstOrNull { it.isLive && arrival == null }?.let { it.ageLabel ?: "${it.reportedTime} 上报" }
            ?: line.serviceHours.takeIf { servicePeriod == BusServicePeriod.OFF_HOURS && it.isNotBlank() },
    ).joinToString(" · ")

    Surface(
        color = if (expanded) colors.surfaceContainerHigh else colors.surfaceContainer,
        shape = UjsRadius.cardShape,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = UjsTouchTarget.minimum)
            .clickable(onClick = onToggleExpand),
    ) {
        Column(
            modifier = Modifier.padding(if (expanded) UjsSpacing.lg else UjsSpacing.md),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md),
            ) {
                Box(
                    modifier = Modifier
                        .width(UjsSpacing.xs)
                        .height(UjsSpacing.xxxl)
                        .clip(UjsRadius.capsuleShape)
                        .background(toneColor),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                ) {
                    Text(
                        text = line.lineNumber,
                        style = MaterialTheme.typography.titleMedium.tabularNumbers(),
                        color = colors.onSurface,
                    )
                    Text(
                        text = if (expanded) line.directionLabel else line.shortDirectionSummary,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        maxLines = if (expanded) 2 else 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Column(
                    horizontalAlignment = Alignment.End,
                ) {
                    Text(
                        text = headline,
                        style = MaterialTheme.typography.titleMedium.tabularNumbers(),
                        color = when {
                            line.isArrivingSoon && hasLiveData -> semantic.onSuccessContainer
                            hasLiveData -> toneColor
                            else -> colors.onSurfaceVariant
                        },
                    )
                    if (detail.isNotEmpty()) {
                        Text(
                            text = detail,
                            style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
            }

            if (serviceHint != null && (!hasLiveData || servicePeriod == BusServicePeriod.CLOSING_SOON)) {
                Text(
                    text = serviceHint,
                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                    color = if (servicePeriod == BusServicePeriod.CLOSING_SOON) semantic.onWarningContainer else colors.onSurfaceVariant,
                )
            }

            line.positionNotice?.let { notice ->
                Text(
                    text = notice,
                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                    color = colors.onSurfaceVariant,
                )
            }

            if (expanded) {
                HorizontalDivider()
                if (boardingStop != null && line.arrivalNotice != "不经本站") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = if (isAlertArmed) "已开启：距 $boardingStop 1 站时震动提醒" else "到站前 1 站轻震提醒（前台）",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isAlertArmed) toneColor else colors.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        FilledTonalButton(
                            onClick = onToggleArrivalAlert,
                            shape = UjsRadius.capsuleShape,
                            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Text(if (isAlertArmed) "已开启" else "提醒我")
                        }
                    }
                }

                line.vehicles.forEach { vehicle ->
                    val status = when {
                        vehicle.isHistoryFix -> "${vehicle.statusText}（历史）"
                        else -> vehicle.statusText
                    }
                    val nextStop = if (vehicle.isLive) vehicle.nextStopName?.let { "下一站：$it" } else null
                    val summaryRow = listOfNotNull(
                        vehicle.relationLabel,
                        status,
                        vehicle.ageLabel ?: vehicle.reportedTime,
                        nextStop,
                    ).joinToString(" · ")
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(UjsRadius.smallShape)
                            .clickable { onFocusVehicle(vehicle.markerId) }
                            .defaultMinSize(minHeight = UjsTouchTarget.minimum)
                            .padding(vertical = UjsSpacing.xs),
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            text = summaryRow,
                            style = MaterialTheme.typography.bodyMedium.tabularNumbers(),
                            color = if (vehicle.relation == BusVehicleRelation.PASSED) colors.onSurfaceVariant else colors.onSurface,
                        )
                        if (vehicle.isLive) {
                            vehicle.arrivalText?.let { arrivalText ->
                                Text(
                                    text = "$arrivalText · 点击定位此车",
                                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                                    color = colors.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                if (BuildConfig.DEBUG) {
                    line.nearestVehicleLocation?.takeIf { line.vehicles.isEmpty() }?.let { loc ->
                        val prefix = if (line.hasLiveSummary) "实时位置" else "历史位置"
                        Text(
                            text = "$prefix · ${formatWgs84Label(loc)}",
                            style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
                if (line.serviceHours.isNotBlank()) {
                    Text(
                        text = "运营时间：${line.serviceHours}",
                        style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                        color = colors.onSurfaceVariant,
                    )
                }
                if (line.stops.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                        Text(
                            text = "沿途站点（点击设为候车站）",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.onSurface,
                        )
                        line.stops.forEach { stop ->
                            val cleanStop = stop.name.removeSuffix("（终点）")
                            val isSelectedStop = boardingStop != null &&
                                (stop.name == boardingStop || cleanStop == boardingStop)
                            val wgsLabel = if (BuildConfig.DEBUG) stop.location?.let(::formatWgs84Label) else null
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(UjsRadius.smallShape)
                                    .clickable { onSelectStop(cleanStop) }
                                    .defaultMinSize(minHeight = UjsTouchTarget.minimum)
                                    .padding(horizontal = UjsSpacing.xs),
                            ) {
                                Text(
                                    text = if (wgsLabel != null) "• ${stop.name}（$wgsLabel）" else "• ${stop.name}",
                                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                                    color = if (isSelectedStop) toneColor else colors.onSurfaceVariant,
                                )
                                if (isSelectedStop) {
                                    Surface(
                                        color = colors.primaryContainer,
                                        contentColor = colors.onPrimaryContainer,
                                        shape = UjsRadius.smallShape,
                                    ) {
                                        Text(
                                            text = "当前候车站",
                                            style = MaterialTheme.typography.labelSmall,
                                            modifier = Modifier.padding(horizontal = UjsSpacing.xs),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun formatWgs84Label(point: GeoPoint): String {
    val wgs84 = toWgs84GeoPoint(point) ?: point
    return String.format(Locale.US, "WGS-84 %.5f, %.5f", wgs84.latitude, wgs84.longitude)
}
