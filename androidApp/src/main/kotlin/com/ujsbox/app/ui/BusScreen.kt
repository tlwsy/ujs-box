package com.ujsbox.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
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
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetScaffoldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ujsbox.app.BuildConfig
import com.ujsbox.app.R
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsEmptyStateView
import com.ujsbox.app.design.UjsErrorStateView
import com.ujsbox.app.design.UjsLoadingSkeleton
import com.ujsbox.app.design.UjsMaintenanceStateView
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSemanticColors
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.core.common.CoordinateConverter
import com.ujsbox.core.common.CoordinateSystem
import com.ujsbox.core.common.GeoPoint
import com.ujsbox.feature.bus.BusLineSummary
import com.ujsbox.feature.bus.BusMapGeometry
import com.ujsbox.feature.bus.BusPreset
import com.ujsbox.feature.bus.BusUiEvent
import com.ujsbox.feature.bus.BusUiState
import com.ujsbox.feature.bus.BusVehicleSummary
import com.ujsbox.feature.bus.BusViewModel
import com.ujsbox.feature.bus.CampusMapBounds
import com.ujsbox.feature.bus.UjsCampusMap
import java.util.Locale
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonOptions
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

private val BusDrawerPeekHeight = UjsSpacing.xxxl * 6
private const val ROUTE_SOURCE_ID = "ujs-campus-route-source"
private const val STOPS_SOURCE_ID = "ujs-campus-stops-source"
private const val VEHICLES_SOURCE_ID = "ujs-campus-vehicles-source"
private const val ROUTE_LAYER_ID = "ujs-campus-route-layer"
private const val STOPS_LAYER_ID = "ujs-campus-stops-layer"
private const val VEHICLES_LAYER_ID = "ujs-campus-vehicles-layer"
private const val VEHICLE_ICON = "vehicleIcon"

private enum class VehicleMarkerKind(val label: String, val symbol: String) {
    LIVE("实时", "●"),
    DELAYED("延迟", "◉"),
    HISTORY("历史", "○");

    val imageId = "$VEHICLES_LAYER_ID-$name"

    fun color(colors: ColorScheme, semantic: UjsSemanticColors) = when (this) {
        LIVE -> semantic.onSuccessContainer
        DELAYED -> semantic.onWarningContainer
        HISTORY -> colors.outline
    }
}

private val BusVehicleSummary.markerKind: VehicleMarkerKind
    get() = when {
        isLive -> VehicleMarkerKind.LIVE
        isDelayed -> VehicleMarkerKind.DELAYED
        else -> VehicleMarkerKind.HISTORY
    }

// Custom feeds can provide a line-level fix or forecast without individual vehicles.
private val BusLineSummary.hasLiveSummary: Boolean
    get() = vehicles.isEmpty() && isLiveTelemetry

private data class VehicleMarker(val point: GeoPoint, val kind: VehicleMarkerKind)

private fun vehicleMarkers(lines: List<BusLineSummary>) = lines.flatMap { line ->
    line.vehicles.map { VehicleMarker(it.location, it.markerKind) }.ifEmpty {
        val kind = if (line.hasLiveSummary) VehicleMarkerKind.LIVE else VehicleMarkerKind.HISTORY
        listOfNotNull(line.nearestVehicleLocation?.let { VehicleMarker(it, kind) })
    }
}.sortedByDescending { it.kind.ordinal } // Draw live fixes last when vehicles overlap.

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BusScreen(
    viewModel: BusViewModel,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LifecycleResumeEffect(viewModel) {
        viewModel.onEvent(BusUiEvent.SetTrackingVisible(true))
        onPauseOrDispose { viewModel.onEvent(BusUiEvent.SetTrackingVisible(false)) }
    }
    val scaffoldState = rememberBottomSheetScaffoldState()
    var searchText by rememberSaveable { mutableStateOf("") }
    var previousContentQuery by rememberSaveable { mutableStateOf("") }
    var recenterTrigger by remember { mutableIntStateOf(0) }

    val contentState = state as? BusUiState.Content
    BusLocationEffect(contentState?.nearby?.request, viewModel)
    val contentQuery = contentState?.query
    LaunchedEffect(contentQuery) {
        if (contentQuery != null) {
            if (previousContentQuery.isNotEmpty() && contentQuery.isEmpty() && searchText.isNotEmpty()) {
                searchText = ""
            }
            previousContentQuery = contentQuery
        }
    }

    val activeBounds = contentState?.campusBounds ?: UjsCampusMap.bounds
    val displayedLines = contentState?.mapLines.orEmpty()
    val markers = remember(displayedLines) { vehicleMarkers(displayedLines) }
    val peekNotices = if (scaffoldState.bottomSheetState.currentValue == SheetValue.PartiallyExpanded) {
        displayedLines.mapNotNull { line -> line.positionNotice?.let { "${line.lineNumber} · $it" } }
    } else emptyList()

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
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = UjsSpacing.lg),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "江大校内公交",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f).padding(vertical = UjsSpacing.sm),
                    )
                    if (contentState != null && contentState.boardingStops.isNotEmpty()) {
                        TextButton(
                            enabled = contentState.nearby.request == null,
                            onClick = { viewModel.onEvent(BusUiEvent.LocateNearestStop) },
                            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Text(if (contentState.nearby.automatic) "重新定位" else "自动选站")
                        }
                        BoardingStopMenu(contentState) { viewModel.onEvent(BusUiEvent.SelectBoardingStop(it)) }
                    }
                }

                when (val current = state) {
                    BusUiState.Loading -> UjsLoadingSkeleton(itemCount = 2)

                    BusUiState.Empty -> Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        UjsEmptyStateView(
                            iconRes = R.drawable.ic_directions_bus,
                            title = "暂无校内公交数据",
                            description = "仅显示江苏大学校内专线（博学线、求是线、明德线），请点击刷新加载校内线路。",
                            actionLabel = "刷新校内公交",
                            onAction = { viewModel.onEvent(BusUiEvent.Refresh) },
                        )
                        if (BuildConfig.DEBUG) {
                            OutlinedButton(
                                onClick = { viewModel.onEvent(BusUiEvent.DebugSetState(BusPreset.CONTENT)) },
                                shape = UjsRadius.capsuleShape,
                                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                            ) {
                                Text("加载校内示例线路")
                            }
                        }
                    }

                    is BusUiState.Error -> UjsErrorStateView(
                        error = current.error,
                        onRetry = { viewModel.onEvent(BusUiEvent.Refresh) },
                    )

                    is BusUiState.Maintenance -> UjsMaintenanceStateView(notice = current.notice)

                    is BusUiState.Content -> {
                        current.nearby.notice?.let { notice ->
                            Text(
                                text = notice,
                                style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.xs),
                            )
                        }
                        OutlinedTextField(
                            value = searchText,
                            onValueChange = { next ->
                                searchText = next
                                viewModel.onEvent(BusUiEvent.UpdateQuery(next))
                            },
                            placeholder = { Text("搜索博学线、求是线、明德线或校内站点") },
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

                        if (current.isCustomCatalog || current.isOfflineCached || !current.inlineNotice.isNullOrBlank()) {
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
                                    if (current.isCustomCatalog) {
                                        Surface(
                                            color = MaterialTheme.colorScheme.primaryContainer,
                                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                            shape = UjsRadius.smallShape,
                                        ) {
                                            Text(
                                                text = "自定义标注",
                                                style = MaterialTheme.typography.labelSmall,
                                                modifier = Modifier.padding(horizontal = UjsSpacing.sm, vertical = UjsSpacing.xs),
                                            )
                                        }
                                    }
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
                                        text = current.inlineNotice?.takeIf { it.isNotBlank() } ?: "正在显示江苏大学校内公交线路。",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }

                        if (current.lines.isEmpty()) {
                            UjsEmptyStateView(
                                iconRes = R.drawable.ic_directions_bus,
                                title = if (current.query.isNotBlank()) "未找到匹配「${current.query}」的校内线路" else "暂无可用校内线路",
                                description = "可尝试搜索博学线、求是线、明德线或“六食堂”“图书馆”“三山楼”。",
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
            UjsCampusOsmMap(
                campusBounds = activeBounds,
                geometry = contentState?.mapGeometry,
                markers = markers,
                recenterTrigger = recenterTrigger,
                modifier = Modifier.fillMaxSize(),
            )

            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .padding(UjsSpacing.lg),
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = if (peekNotices.isEmpty()) UjsRadius.capsuleShape else UjsRadius.cardShape,
                    modifier = Modifier.weight(1f),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = UjsSpacing.md, vertical = UjsSpacing.sm),
                        verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                    ) {
                        BusMapBadge(contentState, markers)
                        peekNotices.forEach { notice ->
                            Text(
                                text = notice,
                                style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                FilledTonalIconButton(
                    onClick = { recenterTrigger += 1 },
                    modifier = Modifier.defaultMinSize(
                        minWidth = UjsTouchTarget.minimum,
                        minHeight = UjsTouchTarget.minimum,
                    ),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_my_location),
                        contentDescription = stringResource(R.string.cd_recenter_campus),
                    )
                }
                FilledTonalIconButton(
                    onClick = { viewModel.onEvent(BusUiEvent.Refresh) },
                    modifier = Modifier.defaultMinSize(
                        minWidth = UjsTouchTarget.minimum,
                        minHeight = UjsTouchTarget.minimum,
                    ),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_refresh),
                        contentDescription = stringResource(R.string.cd_refresh),
                    )
                }
            }
        }
    }
}

@Composable
private fun BusMapBadge(content: BusUiState.Content?, markers: List<VehicleMarker>) {
    val colors = MaterialTheme.colorScheme
    val semantic = LocalUjsSemanticColors.current
    if (markers.isNotEmpty()) {
        Text(
            text = buildAnnotatedString {
                VehicleMarkerKind.entries.forEach { kind ->
                    if (markers.none { it.kind == kind }) return@forEach
                    if (length > 0) append("  ")
                    withStyle(SpanStyle(color = kind.color(colors, semantic))) { append(kind.symbol) }
                    append(" ${kind.label}")
                }
            },
            style = MaterialTheme.typography.labelLarge,
            color = colors.onSurface,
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
private fun BoardingStopMenu(content: BusUiState.Content, onSelect: (String?) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(
            onClick = { expanded = true },
            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
        ) {
            Text(content.boardingStop?.let { "本站：$it" } ?: "选择候车站")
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
private fun BusLineCard(
    line: BusLineSummary,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
) {
    val liveCount = line.liveVehicleCount
    val hasLiveData = liveCount > 0 || line.hasLiveSummary
    val online = liveCount.takeIf { it > 0 }?.let { "$it 辆在线" }
    val arrival = line.stopsAway?.takeIf { hasLiveData }?.let { "距本站 $it 站" } ?: line.arrivalNotice
    val headline = arrival ?: online ?: when {
        line.telemetryError != null -> "定位异常"
        line.hasLiveSummary -> "实时更新"
        line.vehicles.isNotEmpty() || line.nearestVehicleLocation != null -> "仅历史位置"
        else -> "暂无定位"
    }
    val detail = listOfNotNull(
        online?.takeIf { arrival != null },
        line.etaText?.takeIf { hasLiveData }
            ?: line.vehicles.firstOrNull { it.isLive && arrival == null }?.let { "${it.reportedTime} 上报" },
    ).joinToString(" · ")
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
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                ) {
                    Text(
                        text = line.lineNumber,
                        style = MaterialTheme.typography.titleMedium.tabularNumbers(),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = line.directionLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.End,
                ) {
                    Text(
                        text = headline,
                        style = MaterialTheme.typography.titleSmall.tabularNumbers(),
                        color = if (hasLiveData) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (detail.isNotEmpty()) {
                        Text(
                            text = detail,
                            style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            line.positionNotice?.let { notice ->
                Text(
                    text = notice,
                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (expanded) {
                HorizontalDivider()
                line.vehicles.forEach { vehicle ->
                    val status = when (vehicle.markerKind) {
                        VehicleMarkerKind.HISTORY -> "${vehicle.statusText}（历史）"
                        else -> vehicle.statusText
                    }
                    val nextStop = if (vehicle.isLive) vehicle.nextStopName?.let { "下一站：$it" } else null
                    Text(
                        text = listOfNotNull(status, vehicle.reportedTime, nextStop).joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium.tabularNumbers(),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (vehicle.isLive) {
                        vehicle.arrivalText?.let { arrivalText ->
                            Text(
                                text = arrivalText,
                                style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                line.nearestVehicleLocation?.takeIf { line.vehicles.isEmpty() }?.let { loc ->
                    val prefix = if (line.hasLiveSummary) "实时位置" else "历史位置"
                    Text(
                        text = "$prefix · ${formatWgs84Label(loc)}",
                        style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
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
                            text = "沿途站点",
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
            }
        }
    }
}

@Composable
private fun UjsCampusOsmMap(
    campusBounds: CampusMapBounds,
    geometry: BusMapGeometry?,
    markers: List<VehicleMarker>,
    recenterTrigger: Int,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val semantic = LocalUjsSemanticColors.current
    val colors = MaterialTheme.colorScheme
    val campusStyle = remember(colors, semantic) { CampusMapStyle(colors, semantic) }
    val placeholderBackgroundInt = semantic.mapPlaceholderBackground.toArgb()

    val mapView = remember {
        val options = MapLibreMapOptions.createFromAttributes(context)
            .localIdeographFontFamilyEnabled(true).localIdeographFontFamily("sans-serif")
        MapView(context, options).apply {
            setBackgroundColor(placeholderBackgroundInt)
            onCreate(null)
        }
    }
    var mapController by remember { mutableStateOf<MapLibreMap?>(null) }
    var loadedStyle by remember { mutableStateOf<Style?>(null) }

    val routeCollection = remember(geometry?.paths) {
        FeatureCollection.fromFeatures(geometry?.paths.orEmpty().map { path ->
            val points = path.points.map { Point.fromLngLat(it.longitude, it.latitude) }
            Feature.fromGeometry(LineString.fromLngLats(points))
        })
    }
    val stopsCollection = remember(geometry?.stops) {
        FeatureCollection.fromFeatures(geometry?.stops.orEmpty().mapNotNull { stop ->
            stop.location?.let { Feature.fromGeometry(Point.fromLngLat(it.longitude, it.latitude)) }
        })
    }
    val vehiclesCollection = remember(markers) { buildVehiclesFeatureCollection(markers) }

    DisposableEffect(lifecycleOwner, mapView) {
        var started = false
        var resumed = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    mapView.onStart()
                    started = true
                }
                Lifecycle.Event.ON_RESUME -> {
                    if (!started) {
                        mapView.onStart()
                        started = true
                    }
                    mapView.onResume()
                    resumed = true
                }
                Lifecycle.Event.ON_PAUSE -> if (resumed) {
                    mapView.onPause()
                    resumed = false
                }
                Lifecycle.Event.ON_STOP -> if (started) {
                    mapView.onStop()
                    started = false
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            if (resumed) {
                mapView.onPause()
            }
            if (started) {
                mapView.onStop()
            }
            mapView.onDestroy()
        }
    }

    LaunchedEffect(mapView) {
        revalidateCampusMapCache(context.applicationContext)
        mapView.getMapAsync { map ->
            mapController = map
            applyCampusBoundsCamera(map, campusBounds, animate = false)
            map.uiSettings.isRotateGesturesEnabled = false
            map.uiSettings.isTiltGesturesEnabled = false
        }
    }

    LaunchedEffect(mapController, campusStyle) {
        val map = mapController ?: return@LaunchedEffect
        loadedStyle = null
        map.setStyle(Style.Builder().fromJson(campusStyle.json())) { style ->
            installCampusOverlayLayers(style, colors, semantic)
            loadedStyle = style
            campusStyle.addSurroundings(style)
        }
    }

    // A telemetry tick only replaces the vehicle source, not the static road geometry.
    LaunchedEffect(loadedStyle, routeCollection, stopsCollection) {
        val style = loadedStyle ?: return@LaunchedEffect
        style.getSourceAs<GeoJsonSource>(ROUTE_SOURCE_ID)?.setGeoJson(routeCollection)
        style.getSourceAs<GeoJsonSource>(STOPS_SOURCE_ID)?.setGeoJson(stopsCollection)
    }
    LaunchedEffect(loadedStyle, vehiclesCollection) {
        loadedStyle?.getSourceAs<GeoJsonSource>(VEHICLES_SOURCE_ID)?.setGeoJson(vehiclesCollection)
    }

    LaunchedEffect(recenterTrigger) {
        if (recenterTrigger > 0) {
            mapController?.let { map ->
                applyCampusBoundsCamera(map, campusBounds, animate = true)
            }
        }
    }

    AndroidView(
        factory = { mapView },
        modifier = modifier,
    )
}

private fun applyCampusBoundsCamera(
    map: MapLibreMap,
    bounds: CampusMapBounds,
    animate: Boolean,
) {
    val targetBounds = LatLngBounds.Builder()
        .include(LatLng(bounds.southLat, bounds.westLon))
        .include(LatLng(bounds.northLat, bounds.eastLon))
        .build()
    map.setLatLngBoundsForCameraTarget(targetBounds)
    map.setMinZoomPreference(13.8)
    map.setMaxZoomPreference(18.5)
    val cameraPosition = CameraPosition.Builder()
        // The bus loop is west of the overall campus center. Keep its western stops in view.
        .target(LatLng(bounds.center.latitude, bounds.center.longitude - 0.0007))
        .zoom(14.1)
        .build()
    if (animate) {
        map.easeCamera(CameraUpdateFactory.newCameraPosition(cameraPosition), 500)
    } else {
        map.moveCamera(CameraUpdateFactory.newCameraPosition(cameraPosition))
    }
}

private fun installCampusOverlayLayers(
    style: Style,
    colors: ColorScheme,
    semantic: UjsSemanticColors,
) {
    val routeColorInt = colors.primary.toArgb()
    val surface = colors.surface.toArgb()
    // Keep even short bends at campus zoom. The source is tiny and already road-matched.
    val routeOptions = GeoJsonOptions().withMaxZoom(19).withTolerance(0f)
    style.addSource(GeoJsonSource(ROUTE_SOURCE_ID, routeOptions))
    style.addSource(GeoJsonSource(STOPS_SOURCE_ID))
    style.addSource(GeoJsonSource(VEHICLES_SOURCE_ID))

    if (style.getLayer(ROUTE_LAYER_ID) == null) {
        style.addLayerBelow(
            LineLayer(ROUTE_LAYER_ID, ROUTE_SOURCE_ID).apply {
                setProperties(
                    PropertyFactory.lineColor(routeColorInt),
                    PropertyFactory.lineWidth(4.5f),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                )
            }, CAMPUS_CLOSURES
        )
    }
    // Symbols participate in MapLibre collision placement. Unlike CircleLayer, these
    // reserve their footprint so a station/vehicle cannot cover half of a street name.
    val size = 64
    fun markerImage(
        id: String, fill: Int, border: Int, radius: Float, stroke: Float,
        kind: VehicleMarkerKind? = null,
    ) {
        val icon = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(icon)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val center = size / 2f
        paint.color = border
        canvas.drawCircle(center, center, center, paint)
        paint.color = fill
        val unit = center / (radius + stroke)
        canvas.drawCircle(center, center, unit * radius, paint)
        // Match the legend even when the user cannot distinguish the status colors.
        if (kind == VehicleMarkerKind.DELAYED || kind == VehicleMarkerKind.HISTORY) {
            paint.color = border
            canvas.drawCircle(center, center, unit * (radius - stroke), paint)
            if (kind == VehicleMarkerKind.DELAYED) {
                paint.color = fill
                canvas.drawCircle(center, center, unit * (radius - 2 * stroke), paint)
            }
        }
        // MapLibre divides bitmap density by the baseline DPI; keep a 1:1 style pixel ratio.
        icon.density = android.util.DisplayMetrics.DENSITY_DEFAULT
        style.addImage(id, icon)
    }
    fun markerLayer(id: String, source: String, radius: Float, stroke: Float) {
        val image = if (id == VEHICLES_LAYER_ID) {
            PropertyFactory.iconImage(Expression.get(VEHICLE_ICON))
        } else {
            PropertyFactory.iconImage(id)
        }
        style.addLayer(SymbolLayer(id, source).withProperties(
            image,
            PropertyFactory.iconSize(2f * (radius + stroke) / size),
            PropertyFactory.iconAllowOverlap(true),
            PropertyFactory.iconIgnorePlacement(false),
        ))
    }
    val stopRadius = 5f
    val vehicleRadius = 8f
    val stroke = 2f
    markerImage(STOPS_LAYER_ID, surface, routeColorInt, stopRadius, stroke)
    markerLayer(STOPS_LAYER_ID, STOPS_SOURCE_ID, stopRadius, stroke)
    VehicleMarkerKind.entries.forEach { kind ->
        val border = when (kind) {
            VehicleMarkerKind.LIVE -> semantic.successContainer
            VehicleMarkerKind.DELAYED -> semantic.warningContainer
            VehicleMarkerKind.HISTORY -> colors.surface
        }
        markerImage(kind.imageId, kind.color(colors, semantic).toArgb(), border.toArgb(), vehicleRadius, stroke, kind)
    }
    markerLayer(VEHICLES_LAYER_ID, VEHICLES_SOURCE_ID, vehicleRadius, stroke)
}

private fun buildVehiclesFeatureCollection(markers: List<VehicleMarker>): FeatureCollection {
    val features = markers.mapNotNull { marker ->
        val point = toWgs84GeoPoint(marker.point) ?: return@mapNotNull null
        Feature.fromGeometry(Point.fromLngLat(point.longitude, point.latitude)).apply {
            addStringProperty(VEHICLE_ICON, marker.kind.imageId)
        }
    }
    return FeatureCollection.fromFeatures(features)
}

private fun toWgs84GeoPoint(point: GeoPoint?): GeoPoint? {
    if (point == null) return null
    return if (point.coordinateSystem == CoordinateSystem.GCJ02) {
        CoordinateConverter.gcj02ToWgs84(point)
    } else {
        point
    }
}

private fun formatWgs84Label(point: GeoPoint): String {
    val wgs84 = toWgs84GeoPoint(point) ?: point
    return String.format(Locale.US, "WGS-84 %.5f, %.5f", wgs84.latitude, wgs84.longitude)
}
