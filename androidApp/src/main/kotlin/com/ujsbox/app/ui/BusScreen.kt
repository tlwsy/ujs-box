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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetScaffoldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import com.ujsbox.feature.bus.BusLineSummary
import com.ujsbox.feature.bus.BusPreset
import com.ujsbox.feature.bus.BusUiEvent
import com.ujsbox.feature.bus.BusUiState
import com.ujsbox.feature.bus.BusViewModel

private val BusDrawerPeekHeight = UjsSpacing.xxxl * 6

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BusScreen(
    viewModel: BusViewModel,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val scaffoldState = rememberBottomSheetScaffoldState()
    var expandedLineId by remember { mutableStateOf<String?>(null) }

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

                    BusUiState.Empty -> UjsEmptyStateView(
                        iconRes = R.drawable.ic_directions_bus,
                        title = "暂无线路实时数据",
                        description = "仅展示实时线路与到站状态（不含乘车码与支付），当前可加载示例线路。",
                        actionLabel = "加载示例线路",
                        onAction = { viewModel.onEvent(BusUiEvent.DebugSetState(BusPreset.CONTENT)) },
                    )

                    is BusUiState.Error -> UjsErrorStateView(
                        error = current.error,
                        onRetry = { viewModel.onEvent(BusUiEvent.Refresh) },
                    )

                    is BusUiState.Maintenance -> UjsMaintenanceStateView(notice = current.notice)

                    is BusUiState.Content -> {
                        LazyColumn(
                            contentPadding = PaddingValues(horizontal = UjsSpacing.lg, vertical = UjsSpacing.sm),
                            verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
                        ) {
                            items(current.lines, key = { it.lineId }) { line ->
                                BusLineCard(
                                    line = line,
                                    expanded = expandedLineId == line.lineId,
                                    onToggleExpand = {
                                        expandedLineId = if (expandedLineId == line.lineId) null else line.lineId
                                    },
                                )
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
                        text = "MapLibre + OSM 镇江矢量底图（Phase 4 接入）",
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
                Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                    Text(
                        text = "${line.lineNumber} 路",
                        style = MaterialTheme.typography.titleMedium.tabularNumbers(),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "开往 ${line.directionLabel}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = line.stopsAway?.let { "距 $it 站" } ?: "待发车",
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
                val locText = line.nearestVehicleLocation?.let {
                    "${it.coordinateSystem.name}: ${it.latitude}, ${it.longitude}"
                } ?: "当前仅展示线路骨架，Phase 3 将接入实时坐标"
                Text(
                    text = locText,
                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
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
