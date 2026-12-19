package com.ujsbox.app.ui

import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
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
import com.ujsbox.feature.bus.BusFixStatus
import com.ujsbox.feature.bus.BusLineSummary
import com.ujsbox.feature.bus.BusMapGeometry
import com.ujsbox.feature.bus.BusMapVehicle
import com.ujsbox.feature.bus.BusPreset
import com.ujsbox.feature.bus.BusServicePeriod
import com.ujsbox.feature.bus.BusUiEvent
import com.ujsbox.feature.bus.BusUiState
import com.ujsbox.feature.bus.BusVehicleRelation
import com.ujsbox.feature.bus.BusVehicleSummary
import com.ujsbox.feature.bus.BusViewModel
import com.ujsbox.feature.bus.CampusMapBounds
import com.ujsbox.feature.bus.UjsCampusMap
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonOptions
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import java.util.Locale

private val BusDrawerPeekHeight = UjsTouchTarget.minimum * 3 + UjsSpacing.xxl
private const val ROUTE_SOURCE_ID = "ujs-campus-route-source"
private const val ROUTE_DIMMED_LAYER_ID = "ujs-campus-route-dimmed-layer"
private const val ROUTE_INACTIVE_LAYER_ID = "ujs-campus-route-inactive-layer"
private const val ROUTE_CASING_LAYER_ID = "ujs-campus-route-casing-layer"
private const val ROUTE_PRIMARY_LAYER_ID = "ujs-campus-route-primary-layer"

private enum class BusDrawerDetent {
    COLLAPSED,
    HALF,
    EXPANDED;

    fun stepUp(): BusDrawerDetent = when (this) {
        COLLAPSED -> HALF
        HALF -> EXPANDED
        EXPANDED -> EXPANDED
    }

    fun stepDown(): BusDrawerDetent = when (this) {
        COLLAPSED -> COLLAPSED
        HALF -> COLLAPSED
        EXPANDED -> HALF
    }
}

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

private fun Color.toHexRgb(): String = String.format(Locale.ROOT, "#%06x", toArgb() and 0xffffff)

@Composable
fun BusScreen(
    viewModel: BusViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val animationsEnabled = remember(context) {
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            ) != 0f
        }.getOrDefault(true)
    }

    val state by viewModel.state.collectAsStateWithLifecycle()
    LifecycleResumeEffect(viewModel) {
        viewModel.onEvent(BusUiEvent.SetTrackingVisible(true))
        onPauseOrDispose { viewModel.onEvent(BusUiEvent.SetTrackingVisible(false)) }
    }

    var drawerDetent by rememberSaveable { mutableStateOf(BusDrawerDetent.HALF) }
    var recenterTrigger by remember { mutableIntStateOf(0) }
    var isUserControllingCamera by remember { mutableStateOf(false) }
    var followingVehicleId by remember { mutableStateOf<String?>(null) }
    var alertArmedLineId by rememberSaveable { mutableStateOf<String?>(null) }
    var arrivalAlertBanner by remember { mutableStateOf<String?>(null) }

    val lineListState = rememberLazyListState()
    val focus = LocalFocusManager.current
    val contentState = state as? BusUiState.Content
    BusLocationEffect(contentState?.nearby?.request, viewModel)

    LaunchedEffect(contentState?.query) {
        if (contentState != null) lineListState.scrollToItem(0)
    }

    // Clear follow target if vehicle disappears from active state.
    val mapVehicles = contentState?.mapGeometry?.vehicles.orEmpty()
    LaunchedEffect(mapVehicles, followingVehicleId) {
        val currentFollow = followingVehicleId
        if (currentFollow != null && mapVehicles.none { it.markerId == currentFollow }) {
            followingVehicleId = null
        }
    }

    // Foreground one-shot 1-stop arrival alert.
    LaunchedEffect(contentState?.lines, contentState?.boardingStop, alertArmedLineId) {
        val armedId = alertArmedLineId ?: return@LaunchedEffect
        val stop = contentState?.boardingStop
        if (stop == null) {
            alertArmedLineId = null
            return@LaunchedEffect
        }
        val line = contentState.lines.firstOrNull { it.lineId == armedId } ?: return@LaunchedEffect
        if (line.isArrivingSoon) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            arrivalAlertBanner = "${line.lineNumber} 即将到达 $stop"
            alertArmedLineId = null
        }
    }

    val activeBounds = contentState?.campusBounds ?: UjsCampusMap.bounds
    val displayedLines = contentState?.mapLines.orEmpty()
    val selectedVehicle = contentState?.selectedVehicle
    val peekNotices = if (drawerDetent == BusDrawerDetent.COLLAPSED) {
        displayedLines.mapNotNull { line -> line.positionNotice?.let { "${line.lineNumber} · $it" } }
    } else {
        emptyList()
    }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val toolbarHeight = UjsTouchTarget.minimum + UjsSpacing.xxl
        val expandedHeight = (maxHeight - toolbarHeight).coerceAtLeast(maxHeight * 0.65f)
        val collapsedHeight = BusDrawerPeekHeight.coerceAtMost(expandedHeight * 0.48f)
        val halfHeight = (maxHeight / 2).coerceIn(collapsedHeight + (expandedHeight - collapsedHeight) / 4, expandedHeight)
        val targetHeight = when (drawerDetent) {
            BusDrawerDetent.COLLAPSED -> collapsedHeight
            BusDrawerDetent.HALF -> halfHeight
            BusDrawerDetent.EXPANDED -> expandedHeight
        }
        var dragPx by remember(maxHeight) { mutableFloatStateOf(0f) }
        val desiredHeight = (targetHeight - with(density) { dragPx.toDp() }).coerceIn(collapsedHeight, expandedHeight)
        val drawerHeight by animateDpAsState(
            targetValue = desiredHeight,
            animationSpec = if (animationsEnabled && dragPx == 0f) spring() else snap(),
            label = "busDrawerHeight",
        )
        val settledBottomPaddingPx = with(density) {
            (if (drawerDetent == BusDrawerDetent.EXPANDED) halfHeight else targetHeight).toPx().toInt()
        }
        val topPaddingPx = with(density) { (toolbarHeight + UjsSpacing.lg).toPx().toInt() }

        UjsCampusOsmMap(
            campusBounds = activeBounds,
            lines = contentState?.lines.orEmpty(),
            selectedLineId = contentState?.selectedLineId,
            geometry = contentState?.mapGeometry,
            refreshing = state == BusUiState.Loading,
            boardingStop = contentState?.boardingStop,
            selectedVehicleId = contentState?.selectedVehicleId,
            followingVehicleId = followingVehicleId,
            isUserControllingCamera = isUserControllingCamera,
            topPaddingPx = topPaddingPx,
            bottomPaddingPx = settledBottomPaddingPx,
            recenterTrigger = recenterTrigger,
            animationsEnabled = animationsEnabled,
            onUserGesture = {
                isUserControllingCamera = true
                followingVehicleId = null
            },
            onTapStop = { stopName ->
                if (contentState?.boardingStops?.contains(stopName) == true) {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    viewModel.onEvent(BusUiEvent.SelectBoardingStop(stopName))
                }
            },
            onTapVehicle = { markerId ->
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                viewModel.onEvent(BusUiEvent.SelectVehicle(markerId))
            },
            onTapEmpty = {
                if (contentState?.selectedVehicleId != null) {
                    viewModel.onEvent(BusUiEvent.SelectVehicle(null))
                }
            },
            modifier = Modifier.fillMaxSize(),
        )

        Box(Modifier.fillMaxSize().safeDrawingPadding()) {
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.md),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                    verticalAlignment = Alignment.Top,
                ) {
                    FilledTonalIconButton(onClick = onBack, modifier = Modifier.size(UjsTouchTarget.minimum)) {
                        Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.cd_back))
                    }
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = if (peekNotices.isEmpty()) UjsRadius.capsuleShape else UjsRadius.cardShape,
                        modifier = Modifier.weight(1f),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = UjsSpacing.md, vertical = UjsSpacing.sm),
                            verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                        ) {
                            BusMapBadge(contentState, mapVehicles)
                            if (peekNotices.isNotEmpty()) {
                                Text(
                                    text = peekNotices.joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }

                    val recenterColors = if (isUserControllingCamera || followingVehicleId != null) {
                        IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    } else {
                        IconButtonDefaults.filledTonalIconButtonColors()
                    }
                    FilledTonalIconButton(
                        onClick = {
                            isUserControllingCamera = false
                            followingVehicleId = null
                            recenterTrigger += 1
                        },
                        colors = recenterColors,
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
                        enabled = state !is BusUiState.Loading && state !is BusUiState.Maintenance,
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

                AnimatedVisibility(
                    visible = arrivalAlertBanner != null,
                    enter = fadeIn(),
                    exit = fadeOut(),
                ) {
                    arrivalAlertBanner?.let { banner ->
                        val semantic = LocalUjsSemanticColors.current
                        Surface(
                            color = semantic.successContainer,
                            contentColor = semantic.onSuccessContainer,
                            shape = UjsRadius.cardShape,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = UjsSpacing.md, vertical = UjsSpacing.sm),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_directions_bus),
                                    contentDescription = null,
                                    modifier = Modifier.size(UjsSpacing.xl),
                                )
                                Text(
                                    text = banner,
                                    style = MaterialTheme.typography.titleSmall.tabularNumbers(),
                                    modifier = Modifier.weight(1f),
                                )
                                IconButton(
                                    onClick = { arrivalAlertBanner = null },
                                    modifier = Modifier.size(UjsTouchTarget.minimum),
                                ) {
                                    Icon(painterResource(R.drawable.ic_close), stringResource(R.string.cd_close))
                                }
                            }
                        }
                    }
                }
            }

            // Floating vehicle detail popover right above the bottom drawer.
            if (selectedVehicle != null && contentState != null && drawerDetent != BusDrawerDetent.EXPANDED) {
                val isFollowing = followingVehicleId == selectedVehicle.markerId
                SelectedVehicleFloatingCard(
                    vehicle = selectedVehicle,
                    boardingStop = contentState.boardingStop,
                    isFollowing = isFollowing,
                    onToggleFollow = {
                        if (isFollowing) {
                            followingVehicleId = null
                        } else {
                            isUserControllingCamera = false
                            followingVehicleId = selectedVehicle.markerId
                        }
                    },
                    onDismiss = {
                        if (isFollowing) followingVehicleId = null
                        viewModel.onEvent(BusUiEvent.SelectVehicle(null))
                    },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(
                            start = UjsSpacing.lg,
                            end = UjsSpacing.lg,
                            bottom = drawerHeight + UjsSpacing.sm,
                        ),
                )
            }

            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = UjsRadius.sheetShape,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(drawerHeight.coerceIn(collapsedHeight, expandedHeight)),
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .pointerInput(drawerDetent, expandedHeight, density) {
                                val threshold = UjsSpacing.xxl.toPx()
                                detectVerticalDragGestures(
                                    onDragStart = { dragPx = 0f },
                                    onDragCancel = { dragPx = 0f },
                                    onVerticalDrag = { _, amount -> dragPx += amount },
                                    onDragEnd = {
                                        val next = when {
                                            dragPx < -threshold -> drawerDetent.stepUp()
                                            dragPx > threshold -> drawerDetent.stepDown()
                                            else -> drawerDetent
                                        }
                                        if (next == BusDrawerDetent.COLLAPSED) focus.clearFocus()
                                        drawerDetent = next
                                        dragPx = 0f
                                    },
                                )
                            },
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            modifier = Modifier
                                .padding(top = UjsSpacing.sm, bottom = UjsSpacing.xs)
                                .width(UjsSpacing.xxxl)
                                .height(UjsSpacing.xs)
                                .clip(UjsRadius.capsuleShape)
                                .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)),
                        )

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = UjsSpacing.lg),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (contentState != null && contentState.boardingStops.isNotEmpty()) {
                                Box(Modifier.weight(1f)) {
                                    BoardingStopMenu(contentState) {
                                        viewModel.onEvent(BusUiEvent.SelectBoardingStop(it))
                                    }
                                }
                                TextButton(
                                    enabled = contentState.nearby.request == null,
                                    onClick = { viewModel.onEvent(BusUiEvent.LocateNearestStop) },
                                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                                ) {
                                    Text(if (contentState.nearby.automatic) "重新定位" else "自动选站")
                                }
                            } else {
                                Text("校内公交", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                            }
                            IconButton(
                                onClick = {
                                    drawerDetent = when (drawerDetent) {
                                        BusDrawerDetent.COLLAPSED -> BusDrawerDetent.HALF
                                        BusDrawerDetent.HALF -> BusDrawerDetent.EXPANDED
                                        BusDrawerDetent.EXPANDED -> {
                                            focus.clearFocus()
                                            BusDrawerDetent.COLLAPSED
                                        }
                                    }
                                },
                                modifier = Modifier.defaultMinSize(
                                    minWidth = UjsTouchTarget.minimum,
                                    minHeight = UjsTouchTarget.minimum,
                                ),
                            ) {
                                Icon(
                                    painter = painterResource(
                                        if (drawerDetent == BusDrawerDetent.EXPANDED) {
                                            R.drawable.ic_expand_more
                                        } else {
                                            R.drawable.ic_expand_less
                                        },
                                    ),
                                    contentDescription = stringResource(
                                        if (drawerDetent == BusDrawerDetent.EXPANDED) {
                                            R.string.cd_collapse_drawer
                                        } else {
                                            R.string.cd_expand_drawer
                                        },
                                    ),
                                )
                            }
                        }
                    }

                    when (val current = state) {
                        is BusUiState.Content -> {
                            val collapsed = drawerDetent == BusDrawerDetent.COLLAPSED
                            if (!collapsed) {
                                OutlinedTextField(
                                    value = current.query,
                                    onValueChange = { viewModel.onEvent(BusUiEvent.UpdateQuery(it)) },
                                    placeholder = { Text("搜索线路或校内站点") },
                                    shape = UjsRadius.capsuleShape,
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                    keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                                    leadingIcon = { Icon(painterResource(R.drawable.ic_search), null) },
                                    trailingIcon = {
                                        if (current.query.isNotEmpty()) {
                                            IconButton(
                                                onClick = { viewModel.onEvent(BusUiEvent.UpdateQuery("")) },
                                                modifier = Modifier.size(UjsTouchTarget.minimum),
                                            ) { Icon(painterResource(R.drawable.ic_close), stringResource(R.string.cd_clear_search)) }
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.sm),
                                )
                            }
                            LazyColumn(
                                state = lineListState,
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                contentPadding = PaddingValues(horizontal = UjsSpacing.lg, vertical = UjsSpacing.sm),
                                verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
                            ) {
                                if (!collapsed) {
                                    val notices = listOfNotNull(
                                        current.nearby.notice,
                                        "自定义线路".takeIf { current.isCustomCatalog },
                                        "历史缓存".takeIf { current.isOfflineCached },
                                        current.inlineNotice,
                                    ).filter(String::isNotBlank)
                                    if (notices.isNotEmpty()) item {
                                        Text(
                                            text = notices.joinToString(" · "),
                                            style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                if (current.lines.isEmpty()) item {
                                    UjsEmptyStateView(
                                        iconRes = R.drawable.ic_directions_bus,
                                        title = if (current.query.isNotBlank()) "没有匹配的校内线路" else "暂无可用校内线路",
                                        description = "试试线路名称或站点，如图书馆、三山楼。",
                                        actionLabel = if (current.query.isNotBlank()) "清空搜索" else "刷新",
                                        onAction = {
                                            if (current.query.isNotBlank()) viewModel.onEvent(BusUiEvent.UpdateQuery(""))
                                            else viewModel.onEvent(BusUiEvent.Refresh)
                                        },
                                    )
                                }
                                items(current.lines, key = { it.lineId }) { line ->
                                    val expanded = current.selectedLineId == line.lineId
                                    BusLineCard(
                                        line = line,
                                        expanded = expanded,
                                        boardingStop = current.boardingStop,
                                        isAlertArmed = alertArmedLineId == line.lineId,
                                        onToggleExpand = {
                                            if (collapsed) drawerDetent = BusDrawerDetent.HALF
                                            val nextLine = if (expanded) null else line.lineId
                                            isUserControllingCamera = false
                                            followingVehicleId = null
                                            viewModel.onEvent(BusUiEvent.SelectLine(nextLine))
                                        },
                                        onFocusVehicle = { markerId ->
                                            isUserControllingCamera = false
                                            followingVehicleId = markerId
                                            drawerDetent = BusDrawerDetent.HALF
                                            viewModel.onEvent(BusUiEvent.SelectVehicle(markerId))
                                        },
                                        onSelectStop = { stopName ->
                                            if (stopName in current.boardingStops) {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                viewModel.onEvent(BusUiEvent.SelectBoardingStop(stopName))
                                            }
                                        },
                                        onToggleArrivalAlert = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            alertArmedLineId = if (alertArmedLineId == line.lineId) null else line.lineId
                                        },
                                    )
                                }
                            }
                        }
                        else -> Column(
                            Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            when (current) {
                                BusUiState.Loading -> UjsLoadingSkeleton(itemCount = 2)
                                BusUiState.Empty -> {
                                    UjsEmptyStateView(
                                        R.drawable.ic_directions_bus,
                                        "暂无校内公交数据",
                                        "刷新后查看校内线路。",
                                        actionLabel = "刷新校内公交",
                                        onAction = { viewModel.onEvent(BusUiEvent.Refresh) },
                                    )
                                    if (BuildConfig.DEBUG) {
                                        OutlinedButton(
                                            onClick = { viewModel.onEvent(BusUiEvent.DebugSetState(BusPreset.CONTENT)) },
                                            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                                        ) {
                                            Text("加载校内示例线路")
                                        }
                                    }
                                }
                                is BusUiState.Error -> UjsErrorStateView(current.error, { viewModel.onEvent(BusUiEvent.Refresh) })
                                is BusUiState.Maintenance -> UjsMaintenanceStateView(current.notice)
                                is BusUiState.Content -> Unit
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SelectedVehicleFloatingCard(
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
private fun BusMapBadge(content: BusUiState.Content?, vehicles: List<BusMapVehicle>) {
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
private fun BoardingStopMenu(content: BusUiState.Content, onSelect: (String?) -> Unit) {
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
private fun BusLineCard(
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

@Composable
private fun UjsCampusOsmMap(
    campusBounds: CampusMapBounds,
    lines: List<BusLineSummary>,
    selectedLineId: String?,
    geometry: BusMapGeometry?,
    refreshing: Boolean,
    boardingStop: String?,
    selectedVehicleId: String?,
    followingVehicleId: String?,
    isUserControllingCamera: Boolean,
    topPaddingPx: Int,
    bottomPaddingPx: Int,
    recenterTrigger: Int,
    animationsEnabled: Boolean,
    onUserGesture: () -> Unit,
    onTapStop: (String) -> Unit,
    onTapVehicle: (String) -> Unit,
    onTapEmpty: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val semantic = LocalUjsSemanticColors.current
    val colors = MaterialTheme.colorScheme
    val campusStyle = remember(colors, semantic) { CampusMapStyle(colors, semantic) }
    val placeholderBackgroundInt = semantic.mapPlaceholderBackground.toArgb()
    val currentUserGesture by rememberUpdatedState(onUserGesture)

    val mapView = remember {
        val options = MapLibreMapOptions.createFromAttributes(context)
            // Composite the map and the draggable sheet in the same window.
            .textureMode(true).translucentTextureSurface(false)
        MapView(context, options).apply {
            setBackgroundColor(placeholderBackgroundInt)
            onCreate(null)
        }
    }
    var mapController by remember { mutableStateOf<MapLibreMap?>(null) }
    var loadedStyle by remember { mutableStateOf<Style?>(null) }

    val routeCollection = remember(geometry?.paths, colors, semantic) {
        FeatureCollection.fromFeatures(geometry?.paths.orEmpty().map { path ->
            val points = path.points.map { Point.fromLngLat(it.longitude, it.latitude) }
            Feature.fromGeometry(LineString.fromLngLats(points)).apply {
                addStringProperty("color", path.tone.routeColor(colors, semantic).toHexRgb())
                addStringProperty(
                    "state",
                    when {
                        path.isDimmed -> "dimmed"
                        path.isInactive -> "inactive"
                        else -> "primary"
                    },
                )
                addNumberProperty("offset", path.lateralOffsetSign * 3.0)
            }
        })
    }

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
            if (resumed) mapView.onPause()
            if (started) mapView.onStop()
            mapView.onDestroy()
        }
    }

    LaunchedEffect(mapView) {
        revalidateCampusMapCache(context.applicationContext)
        mapView.getMapAsync { map ->
            mapController = map
            map.uiSettings.isRotateGesturesEnabled = false
            map.uiSettings.isTiltGesturesEnabled = false
            map.moveCamera(CameraUpdateFactory.paddingTo(0.0, topPaddingPx.toDouble(), 0.0, bottomPaddingPx.toDouble()))
            applyCampusBoundsCamera(map, campusBounds, animate = false)
            map.addOnCameraMoveStartedListener { reason ->
                if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) {
                    currentUserGesture()
                }
            }
        }
    }

    // Keep MapLibre logical viewport centered above the bottom drawer.
    LaunchedEffect(mapController, topPaddingPx, bottomPaddingPx) {
        mapController?.moveCamera(
            CameraUpdateFactory.paddingTo(0.0, topPaddingPx.toDouble(), 0.0, bottomPaddingPx.toDouble())
        )
    }

    LaunchedEffect(mapController, campusStyle) {
        val map = mapController ?: return@LaunchedEffect
        loadedStyle = null
        map.setStyle(Style.Builder().fromJson(campusStyle.json())) { style ->
            installCampusRoutes(style, semantic)
            loadedStyle = style
            campusStyle.addSurroundings(style)
        }
    }

    // Keep the current route visible while a manual refresh is in flight.
    LaunchedEffect(loadedStyle, routeCollection, refreshing) {
        if (!refreshing) loadedStyle?.getSourceAs<GeoJsonSource>(ROUTE_SOURCE_ID)?.setGeoJson(routeCollection)
    }

    // Explicit recenter or line selection framing (never overrides user drag during polling).
    LaunchedEffect(recenterTrigger, selectedLineId) {
        val map = mapController ?: return@LaunchedEffect
        if (recenterTrigger == 0 && selectedLineId == null) return@LaunchedEffect
        if (isUserControllingCamera && recenterTrigger == 0) return@LaunchedEffect
        val animate = animationsEnabled
        val targetPoints = buildFocusPoints(geometry, lines, selectedLineId, boardingStop)
        if (targetPoints.size >= 2) {
            val builder = LatLngBounds.Builder()
            targetPoints.forEach { builder.include(LatLng(it.latitude, it.longitude)) }
            val pad = 48
            val update = CameraUpdateFactory.newLatLngBounds(builder.build(), pad, pad, pad, pad)
            if (animate) map.easeCamera(update, 480) else map.moveCamera(update)
        } else {
            applyCampusBoundsCamera(map, campusBounds, animate = animate)
        }
    }

    // Smoothly track a followed vehicle until the user manually pans or stops following.
    val followedVehicle = remember(geometry?.vehicles, followingVehicleId) {
        followingVehicleId?.let { id -> geometry?.vehicles?.firstOrNull { it.markerId == id } }
    }
    LaunchedEffect(mapController, followedVehicle?.displayLocation) {
        val map = mapController ?: return@LaunchedEffect
        val target = toWgs84GeoPoint(followedVehicle?.displayLocation) ?: return@LaunchedEffect
        val zoom = maxOf(map.cameraPosition.zoom, 15.6)
        val pos = CameraPosition.Builder()
            .target(LatLng(target.latitude, target.longitude))
            .zoom(zoom)
            .build()
        val update = CameraUpdateFactory.newCameraPosition(pos)
        if (animationsEnabled) map.easeCamera(update, 420) else map.moveCamera(update)
    }

    Box(modifier) {
        AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize())
        mapController?.let { map ->
            CampusMapOverlay(
                map = map,
                lines = lines,
                geometry = geometry,
                boardingStop = boardingStop,
                selectedVehicleId = selectedVehicleId,
                animationsEnabled = animationsEnabled,
                onTapStop = onTapStop,
                onTapVehicle = onTapVehicle,
                onTapEmpty = onTapEmpty,
            )
        }
    }
}

private fun buildFocusPoints(
    geometry: BusMapGeometry?,
    lines: List<BusLineSummary>,
    selectedLineId: String?,
    boardingStop: String?,
): List<GeoPoint> {
    if (geometry == null) return emptyList()
    val stopPoint = boardingStop?.let { target ->
        geometry.stops.firstOrNull { it.name == target || it.name.removeSuffix("（终点）") == target }?.location
    }
    val relevantVehicles = geometry.vehicles.filter { v ->
        selectedLineId == null || v.lineId == selectedLineId
    }
    val priorityVehicle = relevantVehicles
        .filter { it.isLive && it.relation != BusVehicleRelation.PASSED }
        .maxByOrNull { it.priorityOrder }
        ?: relevantVehicles.maxByOrNull { it.priorityOrder }

    if (stopPoint != null && priorityVehicle != null) {
        return listOf(stopPoint, priorityVehicle.displayLocation)
    }
    if (selectedLineId != null) {
        val selectedLine = lines.firstOrNull { it.lineId == selectedLineId }
        if (selectedLine != null && selectedLine.routePath.size >= 2) {
            return selectedLine.routePath
        }
    }
    return emptyList()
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

private fun installCampusRoutes(style: Style, semantic: UjsSemanticColors) {
    // Keep even short bends at campus zoom. The source is tiny and already road-matched.
    val routeOptions = GeoJsonOptions().withMaxZoom(19).withTolerance(0f)
    style.addSource(GeoJsonSource(ROUTE_SOURCE_ID, routeOptions))

    if (style.getLayer(ROUTE_DIMMED_LAYER_ID) == null) {
        style.addLayerBelow(
            LineLayer(ROUTE_DIMMED_LAYER_ID, ROUTE_SOURCE_ID).apply {
                setFilter(Expression.eq(Expression.get("state"), Expression.literal("dimmed")))
                setProperties(
                    PropertyFactory.lineColor(Expression.get("color")),
                    PropertyFactory.lineWidth(3.0f),
                    PropertyFactory.lineOpacity(0.28f),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                )
            },
            CAMPUS_CLOSURES,
        )
    }

    if (style.getLayer(ROUTE_INACTIVE_LAYER_ID) == null) {
        style.addLayerBelow(
            LineLayer(ROUTE_INACTIVE_LAYER_ID, ROUTE_SOURCE_ID).apply {
                setFilter(Expression.eq(Expression.get("state"), Expression.literal("inactive")))
                setProperties(
                    PropertyFactory.lineColor(Expression.get("color")),
                    PropertyFactory.lineWidth(2.8f),
                    PropertyFactory.lineOpacity(0.42f),
                    PropertyFactory.lineDasharray(arrayOf(3.0f, 2.0f)),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                )
            },
            CAMPUS_CLOSURES,
        )
    }

    if (style.getLayer(ROUTE_CASING_LAYER_ID) == null) {
        style.addLayerBelow(
            LineLayer(ROUTE_CASING_LAYER_ID, ROUTE_SOURCE_ID).apply {
                setFilter(Expression.eq(Expression.get("state"), Expression.literal("primary")))
                setProperties(
                    PropertyFactory.lineColor(semantic.busRouteCasing.toArgb()),
                    PropertyFactory.lineWidth(7.5f),
                    PropertyFactory.lineOffset(Expression.get("offset")),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                )
            },
            CAMPUS_CLOSURES,
        )
    }

    if (style.getLayer(ROUTE_PRIMARY_LAYER_ID) == null) {
        style.addLayerBelow(
            LineLayer(ROUTE_PRIMARY_LAYER_ID, ROUTE_SOURCE_ID).apply {
                setFilter(Expression.eq(Expression.get("state"), Expression.literal("primary")))
                setProperties(
                    PropertyFactory.lineColor(Expression.get("color")),
                    PropertyFactory.lineWidth(4.5f),
                    PropertyFactory.lineOffset(Expression.get("offset")),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                )
            },
            CAMPUS_CLOSURES,
        )
    }
}

internal fun toWgs84GeoPoint(point: GeoPoint?): GeoPoint? {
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
