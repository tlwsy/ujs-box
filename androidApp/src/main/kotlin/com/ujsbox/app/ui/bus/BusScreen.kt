package com.ujsbox.app.ui.bus

import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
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
import androidx.compose.material3.FilledTonalIconButton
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.LifecycleResumeEffect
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
import com.ujsbox.feature.bus.BusPreset
import com.ujsbox.feature.bus.BusUiEvent
import com.ujsbox.feature.bus.BusUiState
import com.ujsbox.feature.bus.BusViewModel
import com.ujsbox.feature.bus.UjsCampusMap

private val BusDrawerPeekHeight = UjsTouchTarget.minimum * 3 + UjsSpacing.xxl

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
