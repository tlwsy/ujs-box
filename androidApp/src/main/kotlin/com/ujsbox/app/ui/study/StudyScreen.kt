package com.ujsbox.app.ui.study

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ujsbox.app.R
import com.ujsbox.app.design.UjsEmptyStateView
import com.ujsbox.app.design.UjsErrorStateView
import com.ujsbox.app.design.UjsLoadingSkeleton
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsVpnConflictStateView
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.core.common.DomainError
import com.ujsbox.feature.academic.EmptyClassroomUiEvent
import com.ujsbox.feature.academic.EmptyClassroomUiState
import com.ujsbox.feature.academic.EmptyClassroomViewModel

@Composable
internal fun StudyScreen(
    viewModel: EmptyClassroomViewModel,
    canViewRecords: Boolean,
    onLogin: () -> Unit,
    onOpenTimetable: () -> Unit = {},
) {
    if (!canViewRecords) {
        UjsEmptyStateView(
            iconRes = R.drawable.ic_person,
            title = "登录江苏大学统一身份认证",
            description = "登录后可查询各教学楼空闲教室与课表联动自习推荐。",
            actionLabel = "去登录",
            onAction = onLogin,
        )
    } else {
        EmptyClassroomPane(
            viewModel = viewModel,
            onLogin = onLogin,
            onOpenTimetable = onOpenTimetable,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EmptyClassroomPane(
    viewModel: EmptyClassroomViewModel,
    onLogin: () -> Unit,
    onOpenTimetable: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var showDatePicker by rememberSaveable { mutableStateOf(false) }
    var showPeriodSheet by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(viewModel) {
        viewModel.onEvent(EmptyClassroomUiEvent.LoadInitial)
    }

    val activeFilter = when (val current = state) {
        is EmptyClassroomUiState.Content -> current.filter
        is EmptyClassroomUiState.Empty -> current.filter
        is EmptyClassroomUiState.Error -> current.filter
        is EmptyClassroomUiState.VpnConflict -> current.filter
        EmptyClassroomUiState.Loading -> null
    }
    val refreshing = (state as? EmptyClassroomUiState.Content)?.isRefreshing == true

    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = { viewModel.onEvent(EmptyClassroomUiEvent.Refresh) },
        modifier = Modifier.fillMaxSize(),
    ) {
        when (val current = state) {
            EmptyClassroomUiState.Loading -> UjsLoadingSkeleton(itemCount = 4)
            is EmptyClassroomUiState.Error -> {
                val isAuth = current.error is DomainError.AuthExpired
                UjsErrorStateView(
                    error = current.error,
                    retryLabel = if (isAuth) "重新登录" else "重试",
                    messageOverride = current.message,
                    showRetry = isAuth || current.canRetry,
                    onRetry = {
                        if (isAuth) onLogin()
                        else viewModel.onEvent(EmptyClassroomUiEvent.Retry)
                    },
                )
            }
            is EmptyClassroomUiState.VpnConflict -> UjsVpnConflictStateView(
                error = current.error,
                onRetry = { viewModel.onEvent(EmptyClassroomUiEvent.RetryAfterVpnConflict) },
                onIgnoreAndContinue = { viewModel.onEvent(EmptyClassroomUiEvent.IgnoreVpnConflictAndRetry) },
            )
            is EmptyClassroomUiState.Empty -> {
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
                    item(key = "controls") {
                        ClassroomFilterPanel(
                            filter = current.filter,
                            onEvent = viewModel::onEvent,
                            onPickDate = { showDatePicker = true },
                            onPickPeriods = { showPeriodSheet = true },
                        )
                    }
                    current.recommendation?.let { recommendation ->
                        item(key = "recommendation") {
                            StudyRecommendationCard(
                                recommendation = recommendation,
                                filter = current.filter,
                                onEvent = viewModel::onEvent,
                                onOpenTimetable = onOpenTimetable,
                            )
                        }
                    }
                    val emptyUpdated = formatStudyUpdatedClock(current.updatedAtEpochMillis)
                    if (emptyUpdated != null || current.fromCache) {
                        item(key = "empty_meta") {
                            val parts = buildList {
                                add(formatStudyRelativeDateLabel(current.filter.selectedDateIso))
                                if (emptyUpdated != null) add("更新于 $emptyUpdated")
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
                        val hasLocalFilter = current.filter.selectedBuildingId.isNotBlank() ||
                            current.filter.onlyFavoriteBuildings ||
                            current.filter.searchQuery.isNotBlank() ||
                            current.filter.minCapacity != null
                        UjsEmptyStateView(
                            iconRes = R.drawable.ic_local_library,
                            title = current.title,
                            description = current.message,
                            actionLabel = if (hasLocalFilter) "重置筛选" else "重新查询",
                            onAction = {
                                if (hasLocalFilter) viewModel.onEvent(EmptyClassroomUiEvent.ClearFilters)
                                else viewModel.onEvent(EmptyClassroomUiEvent.Refresh)
                            },
                        )
                    }
                }
            }
            is EmptyClassroomUiState.Content -> {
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
                    if (current.isRefreshing) {
                        item(key = "progress") {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    }
                    item(key = "controls") {
                        ClassroomFilterPanel(
                            filter = current.filter,
                            onEvent = viewModel::onEvent,
                            onPickDate = { showDatePicker = true },
                            onPickPeriods = { showPeriodSheet = true },
                        )
                    }
                    current.recommendation?.let { recommendation ->
                        item(key = "recommendation") {
                            StudyRecommendationCard(
                                recommendation = recommendation,
                                filter = current.filter,
                                onEvent = viewModel::onEvent,
                                onOpenTimetable = onOpenTimetable,
                            )
                        }
                    }
                    item(key = "meta") {
                        ClassroomSourceBanner(state = current)
                    }
                    items(current.rooms, key = { it.roomId }) { room ->
                        EmptyClassroomCard(
                            room = room,
                            isFavoriteBuilding = room.buildingId in current.filter.favoriteBuildingIds,
                            showCampus = current.filter.campuses.size > 1 && room.campusName.isNotBlank(),
                            onToggleFavorite = {
                                viewModel.onEvent(EmptyClassroomUiEvent.ToggleFavoriteBuilding(room.buildingId))
                            },
                        )
                    }
                }
            }
        }
    }

    if (showDatePicker && activeFilter != null) {
        StudyDatePickerDialog(
            selectedDateIso = activeFilter.selectedDateIso,
            onSelectDate = { viewModel.onEvent(EmptyClassroomUiEvent.SelectDate(it)) },
            onDismiss = { showDatePicker = false },
        )
    }

    if (showPeriodSheet && activeFilter != null) {
        StudyPeriodSelectorSheet(
            selectedPeriods = activeFilter.selectedPeriods,
            selectedDateIso = activeFilter.selectedDateIso,
            onToggle = { period -> viewModel.onEvent(EmptyClassroomUiEvent.TogglePeriod(period)) },
            onDismiss = { showPeriodSheet = false },
        )
    }
}
