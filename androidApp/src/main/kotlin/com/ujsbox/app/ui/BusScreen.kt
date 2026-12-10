package com.ujsbox.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.BottomSheetScaffold
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetScaffoldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ujsbox.app.BuildConfig
import com.ujsbox.app.R
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsEmptyStateView
import com.ujsbox.app.design.UjsErrorStateView
import com.ujsbox.app.design.UjsLoadingSkeleton
import com.ujsbox.app.design.UjsMaintenanceStateView
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.core.common.CoordinateConverter
import com.ujsbox.core.common.CoordinateSystem
import com.ujsbox.core.common.GeoPoint
import com.ujsbox.feature.bus.BusLineSummary
import com.ujsbox.feature.bus.BusPreset
import com.ujsbox.feature.bus.BusUiEvent
import com.ujsbox.feature.bus.BusUiState
import com.ujsbox.feature.bus.BusViewModel
import java.util.Locale

private val BusDrawerPeekHeight = UjsSpacing.xxxl * 6

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BusScreen(
    viewModel: BusViewModel,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val scaffoldState = rememberBottomSheetScaffoldState()
    var searchText by rememberSaveable { mutableStateOf("") }
    var previousContentQuery by rememberSaveable { mutableStateOf("") }

    val contentQuery = (state as? BusUiState.Content)?.query
    LaunchedEffect(contentQuery) {
        if (contentQuery != null) {
            if (previousContentQuery.isNotEmpty() && contentQuery.isEmpty() && searchText.isNotEmpty()) {
                searchText = ""
            }
            previousContentQuery = contentQuery
        }
    }

    val statusBadgeText = when (val current = state) {
        is BusUiState.Content -> when {
            current.isLiveTelemetry -> "MapLibre + OSM · 实时车辆位置"
            current.isOfflineCached -> "MapLibre + OSM · 上次缓存位置"
            else -> "MapLibre + OSM · 镇江/江大参考线路目录"
        }
        else -> "MapLibre + OSM · 只读公交出行"
    }

    BottomSheetScaffold(
        scaffoldState = scaffoldState,
        modifier = modifier.fillMaxSize(),
        sheetPeekHeight = BusDrawerPeekHeight,
        sheetShape = UjsRadius.sheetShape,
        sheetContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        sheetContent = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = UjsSpacing.lg),
            ) {
                Text(
                    text = "只读实时公交",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.sm),
                )

                when (val current = state) {
                    BusUiState.Loading -> UjsLoadingSkeleton(itemCount = 2)

                    BusUiState.Empty -> Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        UjsEmptyStateView(
                            iconRes = R.drawable.ic_directions_bus,
                            title = "暂无线路实时数据",
                            description = "仅展示实时线路与到站状态（不含乘车码与支付），请点击刷新加载镇江/江大线路。",
                            actionLabel = "刷新公交数据",
                            onAction = { viewModel.onEvent(BusUiEvent.Refresh) },
                        )
                        if (BuildConfig.DEBUG) {
                            OutlinedButton(
                                onClick = { viewModel.onEvent(BusUiEvent.DebugSetState(BusPreset.CONTENT)) },
                                shape = UjsRadius.capsuleShape,
                                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                            ) {
                                Text("加载示例线路")
                            }
                        }
                    }

                    is BusUiState.Error -> UjsErrorStateView(
                        error = current.error,
                        onRetry = { viewModel.onEvent(BusUiEvent.Refresh) },
                    )

                    is BusUiState.Maintenance -> UjsMaintenanceStateView(notice = current.notice)

                    is BusUiState.Content -> {
                        OutlinedTextField(
                            value = searchText,
                            onValueChange = { next ->
                                searchText = next
                                viewModel.onEvent(BusUiEvent.UpdateQuery(next))
                            },
                            placeholder = { Text("搜索线路号、方向或站点") },
                            singleLine = true,
                            leadingIcon = {
                                Icon(
                                    painter = painterResource(R.drawable.ic_search),
                                    contentDescription = stringResource(R.string.cd_search),
                                )
                            },
                            trailingIcon = if (searchText.isNotEmpty()) {
                                {
                                    IconButton(
                                        onClick = {
                                            searchText = ""
                                            viewModel.onEvent(BusUiEvent.UpdateQuery(""))
                                        },
                                        modifier = Modifier.defaultMinSize(
                                            minWidth = UjsTouchTarget.minimum,
                                            minHeight = UjsTouchTarget.minimum,
                                        ),
                                    ) {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_close),
                                            contentDescription = stringResource(R.string.cd_clear_search),
                                        )
                                    }
                                }
                            } else {
                                null
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.sm),
                        )

                        if (current.isOfflineCached || !current.inlineNotice.isNullOrBlank()) {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                shape = UjsRadius.cardShape,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.xs),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.sm),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                                ) {
                                    if (current.isOfflineCached) {
                                        Surface(
                                            color = MaterialTheme.colorScheme.secondaryContainer,
                                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                            shape = UjsRadius.smallShape,
                                        ) {
                                            Text(
                                                text = "历史缓存",
                                                style = MaterialTheme.typography.labelSmall,
                                                modifier = Modifier.padding(horizontal = UjsSpacing.sm, vertical = UjsSpacing.xs),
                                            )
                                        }
                                    }
                                    Text(
                                        text = current.inlineNotice?.takeIf { it.isNotBlank() } ?: "正在显示参考公交线路。",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }

                        if (current.lines.isEmpty()) {
                            UjsEmptyStateView(
                                iconRes = R.drawable.ic_directions_bus,
                                title = if (current.query.isNotBlank()) "未找到匹配「${current.query}」的线路" else "暂无可用线路",
                                description = "可尝试输入 201、202、D1 或站名“江苏大学中门”“汝山”。",
                                actionLabel = if (current.query.isNotBlank()) "清空搜索" else "刷新",
                                onAction = {
                                    if (current.query.isNotBlank()) {
                                        searchText = ""
                                        viewModel.onEvent(BusUiEvent.UpdateQuery(""))
                                    } else {
                                        viewModel.onEvent(BusUiEvent.Refresh)
                                    }
                                },
                            )
                        } else {
                            LazyColumn(
                                contentPadding = PaddingValues(horizontal = UjsSpacing.lg, vertical = UjsSpacing.sm),
                                verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
                            ) {
                                items(current.lines, key = { it.lineId }) { line ->
                                    val expanded = current.selectedLineId == line.lineId
                                    BusLineCard(
                                        line = line,
                                        expanded = expanded,
                                        onToggleExpand = {
                                            val nextId = if (expanded) null else line.lineId
                                            viewModel.onEvent(BusUiEvent.SelectLine(nextId))
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            OsmMapCanvasPlaceholder(modifier = Modifier.fillMaxSize())

            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = UjsRadius.capsuleShape,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(UjsSpacing.lg),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_directions_bus),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(UjsSpacing.xl),
                    )
                    Text(
                        text = statusBadgeText,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }

            FilledTonalIconButton(
                onClick = { viewModel.onEvent(BusUiEvent.Refresh) },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(UjsSpacing.lg)
                    .defaultMinSize(minWidth = UjsTouchTarget.minimum, minHeight = UjsTouchTarget.minimum),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_refresh),
                    contentDescription = stringResource(R.string.cd_refresh),
                )
            }
        }
    }
}

@Composable
private fun BusLineCard(
    line: BusLineSummary,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = UjsRadius.cardShape,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = UjsTouchTarget.minimum)
            .clickable(onClick = onToggleExpand),
    ) {
        Column(
            modifier = Modifier.padding(UjsSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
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
                    Text(
                        text = "${line.lineNumber} 路",
                        style = MaterialTheme.typography.titleMedium.tabularNumbers(),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = line.directionLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = line.stopsAway?.let { "距 $it 站" }
                            ?: if (line.isLiveTelemetry) "待发车" else "目录参考",
                        style = MaterialTheme.typography.titleSmall.tabularNumbers(),
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = line.etaMinutes?.let { "约 $it 分钟" } ?: "暂无预计",
                        style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (expanded) {
                HorizontalDivider()
                if (line.serviceHours.isNotBlank()) {
                    Text(
                        text = "运营时间：${line.serviceHours}",
                        style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (line.stops.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                        Text(
                            text = "关联站点",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        line.stops.forEach { stop ->
                            val wgsLabel = stop.location?.let { formatWgs84Label(it) }
                            Text(
                                text = if (wgsLabel != null) "• ${stop.name}（$wgsLabel）" else "• ${stop.name}",
                                style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                val locText = line.nearestVehicleLocation?.let { loc ->
                    val prefix = if (line.isLiveTelemetry) "实时车辆" else "历史记录位置"
                    "$prefix · ${formatWgs84Label(loc)}"
                } ?: "未收到实时车辆坐标（OSM 底图接入于 Phase 4 完成）"
                Text(
                    text = locText,
                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private fun formatWgs84Label(point: GeoPoint): String {
    val wgs84 = if (point.coordinateSystem == CoordinateSystem.GCJ02) {
        CoordinateConverter.gcj02ToWgs84(point)
    } else {
        point
    }
    return String.format(Locale.US, "WGS-84 %.5f, %.5f", wgs84.latitude, wgs84.longitude)
}

@Composable
private fun OsmMapCanvasPlaceholder(modifier: Modifier = Modifier) {
    val semantic = LocalUjsSemanticColors.current
    val routeColor = MaterialTheme.colorScheme.primary

    Canvas(modifier = modifier) {
        drawRect(color = semantic.mapPlaceholderBackground)
        val step = size.minDimension / 6f
        if (step > 0f) {
            var x = step
            while (x < size.width) {
                drawLine(semantic.mapGridStroke, Offset(x, 0f), Offset(x, size.height), strokeWidth = 2f)
                x += step
            }
            var y = step
            while (y < size.height) {
                drawLine(semantic.mapGridStroke, Offset(0f, y), Offset(size.width, y), strokeWidth = 2f)
                y += step
            }
        }
        drawLine(
            color = routeColor,
            start = Offset(size.width * 0.2f, size.height * 0.65f),
            end = Offset(size.width * 0.8f, size.height * 0.35f),
            strokeWidth = 10f,
            cap = StrokeCap.Round,
        )
        drawCircle(
            color = routeColor,
            radius = 18f,
            center = Offset(size.width * 0.52f, size.height * 0.49f),
        )
    }
}
