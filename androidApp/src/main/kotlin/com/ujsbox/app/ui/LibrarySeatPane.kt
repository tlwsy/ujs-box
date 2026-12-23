package com.ujsbox.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ujsbox.app.R
import com.ujsbox.app.design.UjsEmptyStateView
import com.ujsbox.app.design.UjsErrorStateView
import com.ujsbox.app.design.UjsLoadingSkeleton
import com.ujsbox.app.design.UjsMaintenanceStateView
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.feature.library.LibraryCachedOverview
import com.ujsbox.feature.library.LibraryCellKind
import com.ujsbox.feature.library.LibraryCrowdingLevel
import com.ujsbox.feature.library.LibraryHallSummary
import com.ujsbox.feature.library.LibraryReservationSummary
import com.ujsbox.feature.library.LibrarySeatCell
import com.ujsbox.feature.library.LibrarySeatLayout
import com.ujsbox.feature.library.LibrarySeatMapUiState
import com.ujsbox.feature.library.LibraryUiEvent
import com.ujsbox.feature.library.LibraryUiState
import com.ujsbox.feature.library.LibraryViewModel
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val libraryCampusZone: ZoneId = ZoneId.of("Asia/Shanghai")
private val libraryDateTimeFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("M月d日 HH:mm", Locale.CHINA)

internal fun formatLibraryDateTime(epochMillis: Long?): String? = epochMillis?.let {
    Instant.ofEpochMilli(it).atZone(libraryCampusZone).format(libraryDateTimeFormatter)
}

@Composable
internal fun libraryCrowdingContainerColor(level: LibraryCrowdingLevel): Color = when (level) {
    LibraryCrowdingLevel.RELAXED -> MaterialTheme.colorScheme.primaryContainer
    LibraryCrowdingLevel.MODERATE -> MaterialTheme.colorScheme.secondaryContainer
    LibraryCrowdingLevel.CROWDED -> MaterialTheme.colorScheme.tertiaryContainer
    LibraryCrowdingLevel.FULL -> MaterialTheme.colorScheme.errorContainer
    LibraryCrowdingLevel.CLOSED -> MaterialTheme.colorScheme.surfaceContainerHigh
}

@Composable
internal fun libraryCrowdingContentColor(level: LibraryCrowdingLevel): Color = when (level) {
    LibraryCrowdingLevel.RELAXED -> MaterialTheme.colorScheme.onPrimaryContainer
    LibraryCrowdingLevel.MODERATE -> MaterialTheme.colorScheme.onSecondaryContainer
    LibraryCrowdingLevel.CROWDED -> MaterialTheme.colorScheme.onTertiaryContainer
    LibraryCrowdingLevel.FULL -> MaterialTheme.colorScheme.onErrorContainer
    LibraryCrowdingLevel.CLOSED -> MaterialTheme.colorScheme.onSurfaceVariant
}

private fun seatStatusLabel(status: com.ujsbox.feature.library.LibrarySeatStatus): String = when (status) {
    com.ujsbox.feature.library.LibrarySeatStatus.AVAILABLE -> "空闲"
    com.ujsbox.feature.library.LibrarySeatStatus.OCCUPIED -> "已占"
    com.ujsbox.feature.library.LibrarySeatStatus.AWAY -> "暂离"
    com.ujsbox.feature.library.LibrarySeatStatus.BOOKED -> "已约"
    com.ujsbox.feature.library.LibrarySeatStatus.MY_SEAT -> "我的"
    com.ujsbox.feature.library.LibrarySeatStatus.UNAVAILABLE -> "不可用"
}

private fun seatStatusMarker(status: com.ujsbox.feature.library.LibrarySeatStatus): String = when (status) {
    com.ujsbox.feature.library.LibrarySeatStatus.AVAILABLE -> "空"
    com.ujsbox.feature.library.LibrarySeatStatus.OCCUPIED -> "占"
    com.ujsbox.feature.library.LibrarySeatStatus.AWAY -> "离"
    com.ujsbox.feature.library.LibrarySeatStatus.BOOKED -> "约"
    com.ujsbox.feature.library.LibrarySeatStatus.MY_SEAT -> "我"
    com.ujsbox.feature.library.LibrarySeatStatus.UNAVAILABLE -> "×"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LibrarySeatPane(
    viewModel: LibraryViewModel,
    onOpenLibraryPortal: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    LaunchedEffect(viewModel) {
        viewModel.onEvent(LibraryUiEvent.LoadInitial)
    }

    val refreshing = (state as? LibraryUiState.Content)?.isRefreshing == true
    val pullRefreshEnabled = when (val current = state) {
        is LibraryUiState.Error -> current.canRetry
        is LibraryUiState.Maintenance -> false
        else -> true
    }

    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = {
            if (pullRefreshEnabled) viewModel.onEvent(LibraryUiEvent.Refresh)
        },
        modifier = Modifier.fillMaxSize(),
    ) {
        when (val current = state) {
            LibraryUiState.Loading -> UjsLoadingSkeleton(itemCount = 4)
            is LibraryUiState.Maintenance -> Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
            ) {
                UjsMaintenanceStateView(notice = current.notice)
                Box(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = UjsSpacing.lg),
                    contentAlignment = Alignment.Center,
                ) {
                    TextButton(
                        onClick = { viewModel.onEvent(LibraryUiEvent.ClearSession) },
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text("清除本地图书馆缓存")
                    }
                }
            }
            is LibraryUiState.AuthRequired -> LibraryAuthRequiredView(
                state = current,
                onRefresh = { viewModel.onEvent(LibraryUiEvent.Refresh) },
                onClearLocal = { viewModel.onEvent(LibraryUiEvent.ClearSession) },
                onOpenLibraryPortal = onOpenLibraryPortal,
            )
            is LibraryUiState.Empty -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(UjsSpacing.lg),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
            ) {
                val updated = formatLibraryDateTime(current.updatedAtEpochMillis)
                if (updated != null || current.fromCache) {
                    item(key = "empty_meta") {
                        val parts = buildList {
                            if (updated != null) add("更新于 $updated")
                            if (current.fromCache) add("离线缓存")
                        }
                        Surface(
                            shape = UjsRadius.cardShape,
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = parts.joinToString(" · "),
                                style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(UjsSpacing.md),
                            )
                        }
                    }
                }
                item(key = "empty") {
                    UjsEmptyStateView(
                        iconRes = R.drawable.ic_local_library,
                        title = current.title,
                        description = current.message,
                        actionLabel = "重新查询",
                        onAction = { viewModel.onEvent(LibraryUiEvent.Refresh) },
                    )
                }
            }
            is LibraryUiState.Error -> UjsErrorStateView(
                error = current.error,
                retryLabel = "重试",
                messageOverride = current.message,
                showRetry = current.canRetry,
                onRetry = { viewModel.onEvent(LibraryUiEvent.Retry) },
            )
            is LibraryUiState.Content -> LibraryContentList(
                state = current,
                onEvent = viewModel::onEvent,
            )
        }
    }

    val seatMap = (state as? LibraryUiState.Content)?.seatMapState
    if (seatMap != null) {
        ModalBottomSheet(
            onDismissRequest = { viewModel.onEvent(LibraryUiEvent.CloseHallSeatMap) },
            shape = UjsRadius.sheetShape,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            LibrarySeatMapSheetContent(
                seatMapState = seatMap,
                onRefresh = { viewModel.onEvent(LibraryUiEvent.RefreshSeatMap) },
                onSelectSeat = { key -> viewModel.onEvent(LibraryUiEvent.SelectSeat(key)) },
                onClose = { viewModel.onEvent(LibraryUiEvent.CloseHallSeatMap) },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LibraryAuthRequiredView(
    state: LibraryUiState.AuthRequired,
    onRefresh: () -> Unit,
    onClearLocal: () -> Unit,
    onOpenLibraryPortal: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.md),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        Surface(
            shape = UjsRadius.cardShape,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(UjsSpacing.lg),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md),
                ) {
                    Surface(
                        shape = UjsRadius.capsuleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ) {
                        Icon(
                            painter = painterResource(
                                if (state.isExpired) R.drawable.ic_warning else R.drawable.ic_local_library,
                            ),
                            contentDescription = null,
                            tint = if (state.isExpired) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(UjsSpacing.md).size(UjsSpacing.xxl),
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                        Text(
                            text = if (state.isExpired) "图书馆座位授权已过期" else "图书馆座位（我去图书馆）",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = "独立第三方服务 · 不共享校内统一身份认证",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
                state.reason?.takeIf { it.isNotBlank() }?.let { reason ->
                    Text(
                        text = reason,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                state.authError?.takeIf { it.isNotBlank() }?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Text(
                    text = "请前往微信「江苏大学图书馆」公众号「微服务 → 我要找座」查看或预约座位。本应用不提供粘贴微信凭据或自动抢座功能。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                ) {
                    Button(
                        onClick = onOpenLibraryPortal,
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_open_in_new),
                            contentDescription = null,
                            modifier = Modifier.size(UjsSpacing.lg),
                        )
                        Text("打开校内图书馆", modifier = Modifier.padding(start = UjsSpacing.sm))
                    }
                    OutlinedButton(
                        onClick = onRefresh,
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_refresh),
                            contentDescription = null,
                            modifier = Modifier.size(UjsSpacing.lg),
                        )
                        Text("重新检查", modifier = Modifier.padding(start = UjsSpacing.sm))
                    }
                    if (state.lastCachedSummary != null) {
                        TextButton(
                            onClick = onClearLocal,
                            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Text("清除历史缓存")
                        }
                    }
                }
            }
        }

        state.lastCachedSummary?.let { cached ->
            HistoricalCachedOverviewCard(cached = cached)
        }
    }
}

@Composable
private fun HistoricalCachedOverviewCard(cached: LibraryCachedOverview) {
    val updated = formatLibraryDateTime(cached.updatedAtEpochMillis)
    Surface(
        shape = UjsRadius.cardShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(UjsSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        ) {
            Text(
                text = "历史缓存参考（非实时数据）",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = listOfNotNull(
                    updated?.let { "记录于 $it" },
                    "仅匿名场馆统计，不含个人预约状态",
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            cached.halls.take(5).forEach { hall ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = hall.name,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (hall.isOpen) "余 ${hall.seatsAvailable}/${hall.seatsTotal} · ${hall.crowding.label}" else "已闭馆",
                        style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LibraryContentList(
    state: LibraryUiState.Content,
    onEvent: (LibraryUiEvent) -> Unit,
) {
    val focusManager = LocalFocusManager.current
    val hasActiveFilter = state.selectedFloor.isNotBlank() ||
        state.onlyOpenHalls ||
        state.searchQuery.isNotBlank()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = UjsSpacing.lg,
            end = UjsSpacing.lg,
            top = UjsSpacing.xs,
            bottom = UjsSpacing.xxl,
        ),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        if (state.isRefreshing) {
            item(key = "lib_progress") {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }

        // Overall crowding & seat availability hero card.
        item(key = "lib_overview") {
            Surface(
                shape = UjsRadius.cardShape,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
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
                                text = "可预约余量 ${state.totalAvailableSeats} / ${state.totalReservedSeats} 座",
                                style = MaterialTheme.typography.titleLarge.tabularNumbers(),
                            )
                            Text(
                                text = "开放场馆 ${state.openHallCount} / ${state.allHallCount} 个",
                                style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Surface(
                            shape = UjsRadius.capsuleShape,
                            color = libraryCrowdingContainerColor(state.overallCrowding.level),
                        ) {
                            Text(
                                text = state.overallCrowding.label,
                                style = MaterialTheme.typography.labelLarge,
                                color = libraryCrowdingContentColor(state.overallCrowding.level),
                                modifier = Modifier.padding(horizontal = UjsSpacing.md, vertical = UjsSpacing.xs),
                            )
                        }
                    }

                    val metaParts = buildList {
                        add(state.dataSourceLabel)
                        formatLibraryDateTime(state.updatedAtEpochMillis)?.let { add("更新于 $it") }
                        if (state.fromCache) add("离线缓存")
                    }
                    Text(
                        text = metaParts.joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    Text(
                        text = state.crowdingDisclaimer,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    if (state.sessionInfo.isExpiringSoon) {
                        val exp = formatLibraryDateTime(state.sessionInfo.expiresAtEpochMillis)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_warning),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier.size(UjsSpacing.lg),
                            )
                            Text(
                                text = if (exp != null) "授权即将过期（预计 $exp）" else "授权即将过期，请及时刷新",
                                style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                                color = MaterialTheme.colorScheme.tertiary,
                            )
                        }
                    }

                    state.inlineWarning?.takeIf { it.isNotBlank() }?.let { warning ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_warning),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier.size(UjsSpacing.lg),
                            )
                            Text(
                                text = warning,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.tertiary,
                            )
                        }
                    }
                }
            }
        }

        // Current reservation status card.
        if (state.currentReservation != null || state.fromCache) {
            item(key = "lib_reservation") {
                LibraryReservationCard(
                    reservation = state.currentReservation,
                    fromCache = state.fromCache,
                )
            }
        }

        // Filter bar (always preserved in Content even when filtered list is empty).
        item(key = "lib_filters") {
            Surface(
                shape = UjsRadius.cardShape,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(UjsSpacing.md),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                ) {
                    if (state.availableFloors.isNotEmpty()) {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            item(key = "floor_all") {
                                FilterChip(
                                    selected = state.selectedFloor.isBlank(),
                                    onClick = { onEvent(LibraryUiEvent.SelectFloor("")) },
                                    label = { Text("全部楼层") },
                                    modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
                                )
                            }
                            items(state.availableFloors, key = { it }) { floor ->
                                FilterChip(
                                    selected = state.selectedFloor == floor,
                                    onClick = { onEvent(LibraryUiEvent.SelectFloor(floor)) },
                                    label = { Text(floor) },
                                    modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
                                )
                            }
                        }
                    }

                    TextField(
                        value = state.searchQuery,
                        onValueChange = { onEvent(LibraryUiEvent.UpdateSearchQuery(it)) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        placeholder = { Text("搜索场馆或阅览室") },
                        leadingIcon = { Icon(painterResource(R.drawable.ic_search), null) },
                        trailingIcon = {
                            if (state.searchQuery.isNotEmpty()) {
                                IconButton(
                                    onClick = {
                                        focusManager.clearFocus()
                                        onEvent(LibraryUiEvent.UpdateSearchQuery(""))
                                    },
                                    modifier = Modifier.size(UjsTouchTarget.minimum),
                                ) {
                                    Icon(painterResource(R.drawable.ic_close), stringResource(R.string.cd_clear_search))
                                }
                            }
                        },
                        shape = UjsRadius.capsuleShape,
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                        ),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                    )

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                        verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                    ) {
                        FilterChip(
                            selected = state.onlyOpenHalls,
                            onClick = { onEvent(LibraryUiEvent.ToggleOnlyOpenHalls(!state.onlyOpenHalls)) },
                            label = { Text("仅看开放场馆") },
                            modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
                        )
                        if (hasActiveFilter) {
                            TextButton(
                                onClick = {
                                    focusManager.clearFocus()
                                    onEvent(LibraryUiEvent.ClearFilters)
                                },
                                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                            ) {
                                Text("重置筛选")
                            }
                        }
                    }
                }
            }
        }

        if (state.halls.isEmpty()) {
            item(key = "lib_filtered_empty") {
                UjsEmptyStateView(
                    iconRes = R.drawable.ic_search,
                    title = "当前筛选下暂无场馆",
                    description = "可切换楼层、取消“仅看开放场馆”或清空搜索词。",
                    actionLabel = "重置筛选",
                    onAction = { onEvent(LibraryUiEvent.ClearFilters) },
                )
            }
        } else {
            items(state.halls, key = { it.libId }) { hall ->
                LibraryHallCard(
                    hall = hall,
                    isFavorite = hall.libId in state.favoriteHallIds,
                    onOpenSeatMap = { onEvent(LibraryUiEvent.OpenHallSeatMap(hall.libId)) },
                    onToggleFavorite = { onEvent(LibraryUiEvent.ToggleFavoriteHall(hall.libId)) },
                )
            }
        }

        item(key = "lib_clear_footer") {
            Box(
                modifier = Modifier.fillMaxWidth().padding(top = UjsSpacing.sm),
                contentAlignment = Alignment.Center,
            ) {
                TextButton(
                    onClick = { onEvent(LibraryUiEvent.ClearSession) },
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("清除本地图书馆数据与会话")
                }
            }
        }
    }
}

@Composable
private fun LibraryReservationCard(
    reservation: LibraryReservationSummary?,
    fromCache: Boolean,
) {
    Surface(
        shape = UjsRadius.cardShape,
        color = if (reservation != null) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(UjsSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
        ) {
            Text(
                text = "我的预约状态（只读）",
                style = MaterialTheme.typography.labelMedium,
                color = if (reservation != null) {
                    MaterialTheme.colorScheme.onSecondaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            if (reservation != null) {
                Text(
                    text = reservation.summary,
                    style = MaterialTheme.typography.titleMedium.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
                val extra = listOfNotNull(
                    reservation.timeText?.takeIf { it.isNotBlank() },
                    reservation.deadlineText?.takeIf { it.isNotBlank() }?.let { "截止 $it" },
                )
                if (extra.isNotEmpty()) {
                    Text(
                        text = extra.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            } else if (fromCache) {
                Text(
                    text = "离线缓存不包含本人预约记录，请在线刷新后核实。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun LibraryHallCard(
    hall: LibraryHallSummary,
    isFavorite: Boolean,
    onOpenSeatMap: () -> Unit,
    onToggleFavorite: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onOpenSeatMap,
        shape = UjsRadius.cardShape,
        color = colors.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(
                start = UjsSpacing.lg,
                end = UjsSpacing.xs,
                top = UjsSpacing.sm,
                bottom = UjsSpacing.lg,
            ),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                    ) {
                        Text(
                            text = hall.name,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Surface(
                            shape = UjsRadius.smallShape,
                            color = libraryCrowdingContainerColor(hall.crowding.level),
                        ) {
                            Text(
                                text = hall.crowding.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = libraryCrowdingContentColor(hall.crowding.level),
                                modifier = Modifier.padding(horizontal = UjsSpacing.sm, vertical = UjsSpacing.xs),
                            )
                        }
                    }
                    val seatHeadline = if (hall.isOpen) {
                        "剩余 ${hall.seatsAvailable} 座 · 预约总座 ${hall.seatsTotal}"
                    } else {
                        "当前闭馆"
                    }
                    Text(
                        text = seatHeadline,
                        style = MaterialTheme.typography.bodyMedium.tabularNumbers(),
                        color = if (hall.isOpen) colors.onSurface else colors.onSurfaceVariant,
                    )
                }
                IconToggleButton(
                    checked = isFavorite,
                    onCheckedChange = { onToggleFavorite() },
                    colors = IconButtonDefaults.iconToggleButtonColors(
                        checkedContainerColor = colors.primaryContainer,
                        checkedContentColor = colors.onPrimaryContainer,
                    ),
                    modifier = Modifier.size(UjsTouchTarget.minimum),
                ) {
                    Icon(
                        painter = painterResource(if (isFavorite) R.drawable.ic_star else R.drawable.ic_star_outline),
                        contentDescription = if (isFavorite) "取消收藏${hall.name}" else "收藏${hall.name}",
                    )
                }
            }
            val meta = buildList {
                if (hall.floor.isNotBlank()) add(hall.floor)
                if (hall.isOpen) {
                    hall.crowding.reservedOccupancyPercent?.let { add("预约区占用 $it%") }
                    add("已占 ${hall.seatsUsed}")
                    if (hall.seatsLeave > 0) add("暂离 ${hall.seatsLeave}")
                }
                add("点此查看只读座位图")
            }
            Text(
                text = meta.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(end = UjsSpacing.md),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LibrarySeatMapSheetContent(
    seatMapState: LibrarySeatMapUiState,
    onRefresh: () -> Unit,
    onSelectSeat: (String?) -> Unit,
    onClose: () -> Unit,
) {
    val hall = when (seatMapState) {
        is LibrarySeatMapUiState.Loading -> seatMapState.hall
        is LibrarySeatMapUiState.Error -> seatMapState.hall
        is LibrarySeatMapUiState.Content -> seatMapState.hall
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = hall.name,
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = listOfNotNull(
                        hall.floor.takeIf { it.isNotBlank() },
                        "只读座位图",
                        hall.crowding.label,
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val canRefreshMap = (seatMapState as? LibrarySeatMapUiState.Error)?.canRetry != false
            if (canRefreshMap) {
                IconButton(
                    onClick = onRefresh,
                    modifier = Modifier.size(UjsTouchTarget.minimum),
                ) {
                    Icon(painterResource(R.drawable.ic_refresh), stringResource(R.string.cd_refresh))
                }
            }
            IconButton(
                onClick = onClose,
                modifier = Modifier.size(UjsTouchTarget.minimum),
            ) {
                Icon(painterResource(R.drawable.ic_close), stringResource(R.string.cd_close))
            }
        }

        when (seatMapState) {
            is LibrarySeatMapUiState.Loading -> UjsLoadingSkeleton(itemCount = 3)
            is LibrarySeatMapUiState.Error -> UjsErrorStateView(
                error = seatMapState.error,
                retryLabel = "重试加载座位图",
                messageOverride = seatMapState.message,
                showRetry = seatMapState.canRetry,
                onRetry = onRefresh,
            )
            is LibrarySeatMapUiState.Content -> {
                if (seatMapState.isRefreshing) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                val updated = formatLibraryDateTime(seatMapState.updatedAtEpochMillis)
                val mapMeta = buildList {
                    if (updated != null) add("座位图更新于 $updated")
                    if (seatMapState.fromCache) add("离线缓存（不含本人高亮）")
                    add("${seatMapState.layout.rows} 行 × ${seatMapState.layout.cols} 列")
                }
                Text(
                    text = mapMeta.joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                // Legend with dual color + symbol coding.
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                ) {
                    listOf(
                        com.ujsbox.feature.library.LibrarySeatStatus.AVAILABLE,
                        com.ujsbox.feature.library.LibrarySeatStatus.OCCUPIED,
                        com.ujsbox.feature.library.LibrarySeatStatus.AWAY,
                        com.ujsbox.feature.library.LibrarySeatStatus.BOOKED,
                        com.ujsbox.feature.library.LibrarySeatStatus.MY_SEAT,
                        com.ujsbox.feature.library.LibrarySeatStatus.UNAVAILABLE,
                    ).forEach { status ->
                        SeatLegendChip(status = status)
                    }
                }

                SeatMapGrid(
                    layout = seatMapState.layout,
                    selectedSeatKey = seatMapState.selectedSeatKey,
                    onSelectSeat = onSelectSeat,
                )

                val selectedSeat = remember(seatMapState.layout, seatMapState.selectedSeatKey) {
                    seatMapState.selectedSeatKey?.let { key ->
                        seatMapState.layout.seats.firstOrNull { it.key == key && it.cellKind == LibraryCellKind.SEAT }
                    }
                }
                if (selectedSeat != null) {
                    SelectedSeatInspector(
                        seat = selectedSeat,
                        onClear = { onSelectSeat(null) },
                    )
                } else {
                    Text(
                        text = "点击任意座位可查看只读详情。在线选座、暂离与退座将在 M3 正式授权后开放。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        Spacer(Modifier.size(UjsSpacing.lg))
    }
}

@Composable
private fun SeatLegendChip(status: com.ujsbox.feature.library.LibrarySeatStatus) {
    val (bg, fg) = seatColors(status)
    Surface(
        shape = UjsRadius.smallShape,
        color = bg,
    ) {
        Text(
            text = "${seatStatusMarker(status)} ${seatStatusLabel(status)}",
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            modifier = Modifier.padding(horizontal = UjsSpacing.sm, vertical = UjsSpacing.xs),
        )
    }
}

@Composable
private fun seatColors(status: com.ujsbox.feature.library.LibrarySeatStatus): Pair<Color, Color> {
    val colors = MaterialTheme.colorScheme
    return when (status) {
        com.ujsbox.feature.library.LibrarySeatStatus.AVAILABLE -> colors.primaryContainer to colors.onPrimaryContainer
        com.ujsbox.feature.library.LibrarySeatStatus.OCCUPIED -> colors.surfaceContainerHigh to colors.onSurfaceVariant
        com.ujsbox.feature.library.LibrarySeatStatus.AWAY -> colors.tertiaryContainer to colors.onTertiaryContainer
        com.ujsbox.feature.library.LibrarySeatStatus.BOOKED -> colors.secondaryContainer to colors.onSecondaryContainer
        com.ujsbox.feature.library.LibrarySeatStatus.MY_SEAT -> colors.primary to colors.onPrimary
        com.ujsbox.feature.library.LibrarySeatStatus.UNAVAILABLE -> colors.surfaceContainer to colors.outline
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SeatMapGrid(
    layout: LibrarySeatLayout,
    selectedSeatKey: String?,
    onSelectSeat: (String?) -> Unit,
) {
    val nonAisle = remember(layout) {
        layout.seats.filter { it.cellKind != LibraryCellKind.AISLE && it.x >= 0 && it.y >= 0 }
    }
    val bounds = remember(nonAisle) {
        if (nonAisle.isEmpty()) null else {
            val minRow = nonAisle.minOf { it.y }
            val maxRow = nonAisle.maxOf { it.y }
            val minCol = nonAisle.minOf { it.x }
            val maxCol = nonAisle.maxOf { it.x }
            intArrayOf(minRow, maxRow, minCol, maxCol)
        }
    }
    val canRender2D = bounds != null &&
        (bounds[1] - bounds[0] + 1) <= 60 &&
        (bounds[3] - bounds[2] + 1) <= 60

    Surface(
        shape = UjsRadius.cardShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        if (bounds == null) {
            Text(
                text = "当前场馆暂无可展示的座位坐标。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(UjsSpacing.md),
            )
        } else if (!canRender2D) {
            val seatCells = remember(nonAisle) { nonAisle.filter { it.cellKind == LibraryCellKind.SEAT } }
            Column(
                modifier = Modifier.padding(UjsSpacing.md),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            ) {
                Text(
                    text = "场馆布局跨度较大，已自动切换为紧凑座位列表（共 ${seatCells.size} 座）。",
                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                ) {
                    seatCells.take(300).forEach { cell ->
                        SeatGridCell(
                            cell = cell,
                            selected = cell.key == selectedSeatKey,
                            onSelect = { onSelectSeat(if (cell.key == selectedSeatKey) null else cell.key) },
                        )
                    }
                }
            }
        } else {
            val byCoord = remember(nonAisle) { nonAisle.associateBy { it.y to it.x } }
            Column(
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(UjsSpacing.md),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
            ) {
                for (row in bounds[0]..bounds[1]) {
                    Row(horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                        for (col in bounds[2]..bounds[3]) {
                            val cell = byCoord[row to col]
                            SeatGridCell(
                                cell = cell,
                                selected = cell != null && cell.cellKind == LibraryCellKind.SEAT && cell.key == selectedSeatKey,
                                onSelect = {
                                    if (cell != null && cell.cellKind == LibraryCellKind.SEAT) {
                                        onSelectSeat(if (cell.key == selectedSeatKey) null else cell.key)
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SeatGridCell(
    cell: LibrarySeatCell?,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    if (cell == null || cell.cellKind == LibraryCellKind.AISLE) {
        Spacer(modifier = Modifier.size(UjsTouchTarget.minimum))
        return
    }
    if (cell.cellKind != LibraryCellKind.SEAT) {
        val label = when (cell.cellKind) {
            LibraryCellKind.DESK -> "桌"
            LibraryCellKind.WALL -> "墙"
            else -> "·"
        }
        Surface(
            shape = UjsRadius.smallShape,
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            modifier = Modifier.size(UjsTouchTarget.minimum),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        return
    }

    val (bg, fg) = seatColors(cell.seatStatus)
    val badge = buildString {
        append(seatStatusMarker(cell.seatStatus))
        if (cell.hasPower) append("⚡")
    }
    val cellDesc = buildList {
        add(cell.name.ifBlank { "座位" })
        add(seatStatusLabel(cell.seatStatus))
        if (cell.hasPower) add("有电源")
        if (cell.nearWindow) add("靠窗")
    }.joinToString("，")

    Surface(
        onClick = onSelect,
        shape = UjsRadius.smallShape,
        color = bg,
        border = if (selected) BorderStroke(UjsSpacing.xs / 2, MaterialTheme.colorScheme.primary) else null,
        modifier = Modifier
            .size(UjsTouchTarget.minimum)
            .semantics { contentDescription = cellDesc },
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(UjsSpacing.xs),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = cell.name.ifBlank { seatStatusMarker(cell.seatStatus) },
                style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                color = fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = badge,
                style = MaterialTheme.typography.labelSmall,
                color = fg,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun SelectedSeatInspector(
    seat: LibrarySeatCell,
    onClear: () -> Unit,
) {
    Surface(
        shape = UjsRadius.cardShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(UjsSpacing.md),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                val seatDisplayName = seat.name.ifBlank { "第 ${seat.y + 1} 排 ${seat.x + 1} 列" }
                Text(
                    text = "座位 $seatDisplayName · ${seatStatusLabel(seat.seatStatus)}",
                    style = MaterialTheme.typography.titleSmall.tabularNumbers(),
                )
                TextButton(
                    onClick = onClear,
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("取消选中")
                }
            }
            val attrs = buildList {
                if (seat.hasPower) add("带电源插座")
                if (seat.nearWindow) add("靠窗")
                if (isEmpty()) add("常规座位")
            }
            Text(
                text = attrs.joinToString(" · ") + " · 只读预览（M3 授权接入后开放选座）",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
