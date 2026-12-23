package com.ujsbox.app.ui

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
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
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ujsbox.app.R
import com.ujsbox.app.design.UjsEmptyStateView
import com.ujsbox.app.design.UjsErrorStateView
import com.ujsbox.app.design.UjsLoadingSkeleton
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.UjsVpnConflictStateView
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.core.common.DomainError
import com.ujsbox.feature.academic.CalendarSource
import com.ujsbox.feature.academic.EmptyClassroomFilterState
import com.ujsbox.feature.academic.EmptyClassroomItem
import com.ujsbox.feature.academic.EmptyClassroomUiEvent
import com.ujsbox.feature.academic.EmptyClassroomUiState
import com.ujsbox.feature.academic.EmptyClassroomViewModel
import com.ujsbox.feature.academic.UjsClassSchedule
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

private enum class StudySection(val label: String) {
    CLASSROOMS("空闲教室"),
    LIBRARY("图书馆座位"),
}

private val studyCampusZone: ZoneId = ZoneId.of("Asia/Shanghai")
private val studyClockFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.CHINA)
private val studyMonthDayFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("M月d日", Locale.CHINA)

internal fun formatStudyUpdatedClock(epochMillis: Long?): String? = epochMillis?.let {
    Instant.ofEpochMilli(it).atZone(studyCampusZone).format(studyClockFormatter)
}

internal fun formatStudyShortDate(dateIso: String): String = runCatching {
    LocalDate.parse(dateIso).format(studyMonthDayFormatter)
}.getOrDefault(dateIso)

internal fun formatStudyRelativeDateLabel(
    dateIso: String,
    today: LocalDate = LocalDate.now(studyCampusZone),
): String {
    val parsed = runCatching { LocalDate.parse(dateIso) }.getOrNull() ?: return dateIso
    return when (java.time.temporal.ChronoUnit.DAYS.between(today, parsed)) {
        0L -> "今天"
        1L -> "明天"
        2L -> "后天"
        else -> parsed.format(studyMonthDayFormatter)
    }
}

private fun weekdayLabel(weekday: Int): String = when (weekday) {
    1 -> "周一"
    2 -> "周二"
    3 -> "周三"
    4 -> "周四"
    5 -> "周五"
    6 -> "周六"
    7 -> "周日"
    else -> ""
}

private fun formatPeriodsCompact(periods: List<Int>): String {
    if (periods.isEmpty()) return "未选节次"
    val sorted = periods.sorted()
    val ranges = mutableListOf<String>()
    var start = sorted.first()
    var prev = start
    for (index in 1 until sorted.size) {
        val current = sorted[index]
        if (current == prev + 1) {
            prev = current
        } else {
            ranges += if (start == prev) "$start" else "$start-$prev"
            start = current
            prev = current
        }
    }
    ranges += if (start == prev) "$start" else "$start-$prev"
    return "第 ${ranges.joinToString("、")} 节"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StudyScreen(
    viewModel: EmptyClassroomViewModel,
    canViewRecords: Boolean,
    onLogin: () -> Unit,
    onOpenLibraryPortal: () -> Unit,
) {
    var section by rememberSaveable { mutableStateOf(StudySection.CLASSROOMS) }
    Column(modifier = Modifier.fillMaxSize()) {
        SingleChoiceSegmentedButtonRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.sm),
        ) {
            StudySection.entries.forEachIndexed { index, item ->
                SegmentedButton(
                    selected = section == item,
                    onClick = { section = item },
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = StudySection.entries.size),
                    modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
                ) {
                    Text(item.label)
                }
            }
        }
        when (section) {
            StudySection.CLASSROOMS -> {
                if (!canViewRecords) {
                    UjsEmptyStateView(
                        iconRes = R.drawable.ic_person,
                        title = "登录江苏大学统一身份认证",
                        description = "登录后可查询各教学楼空闲教室与连续可用时长。",
                        actionLabel = "去登录",
                        onAction = onLogin,
                    )
                } else {
                    EmptyClassroomPane(viewModel = viewModel, onLogin = onLogin)
                }
            }
            StudySection.LIBRARY -> LibrarySeatPreviewPane(onOpenLibraryPortal = onOpenLibraryPortal)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EmptyClassroomPane(
    viewModel: EmptyClassroomViewModel,
    onLogin: () -> Unit,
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
        val initialMillis = remember(activeFilter.selectedDateIso) {
            runCatching {
                LocalDate.parse(activeFilter.selectedDateIso)
                    .atStartOfDay(ZoneOffset.UTC)
                    .toInstant()
                    .toEpochMilli()
            }.getOrNull()
        }
        val pickerState = rememberDatePickerState(initialSelectedDateMillis = initialMillis)
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        pickerState.selectedDateMillis?.let { millis ->
                            val picked = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
                            viewModel.onEvent(EmptyClassroomUiEvent.SelectDate(picked.toString()))
                        }
                        showDatePicker = false
                    },
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("确定")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showDatePicker = false },
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("取消")
                }
            },
        ) {
            DatePicker(state = pickerState)
        }
    }

    if (showPeriodSheet && activeFilter != null) {
        val month = remember(activeFilter.selectedDateIso) {
            runCatching { LocalDate.parse(activeFilter.selectedDateIso).monthValue }
                .getOrElse { UjsClassSchedule.currentShanghaiMonth() }
        }
        ModalBottomSheet(
            onDismissRequest = { showPeriodSheet = false },
            shape = UjsRadius.sheetShape,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            PeriodSelectorSheetContent(
                selectedPeriods = activeFilter.selectedPeriods,
                month = month,
                onToggle = { period -> viewModel.onEvent(EmptyClassroomUiEvent.TogglePeriod(period)) },
                onDone = { showPeriodSheet = false },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ClassroomFilterPanel(
    filter: EmptyClassroomFilterState,
    onEvent: (EmptyClassroomUiEvent) -> Unit,
    onPickDate: () -> Unit,
    onPickPeriods: () -> Unit,
) {
    val focusManager = LocalFocusManager.current
    val hasActiveFilter = filter.selectedBuildingId.isNotBlank() ||
        filter.onlyFavoriteBuildings ||
        filter.searchQuery.isNotBlank() ||
        filter.minCapacity != null

    Surface(
        shape = UjsRadius.cardShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(UjsSpacing.md),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        ) {
            // Row 1: Date quick chips + Calendar picker + teaching week summary.
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
            ) {
                listOf(0 to "今天", 1 to "明天", 2 to "后天").forEach { (offset, label) ->
                    FilterChip(
                        selected = filter.dayOffsetOrCustom == offset,
                        onClick = { onEvent(EmptyClassroomUiEvent.SelectQuickDay(offset)) },
                        label = { Text(label) },
                        modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
                    )
                }
                Spacer(Modifier.weight(1f))
                OutlinedButton(
                    onClick = onPickDate,
                    shape = UjsRadius.capsuleShape,
                    contentPadding = PaddingValues(horizontal = UjsSpacing.md, vertical = UjsSpacing.xs),
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_calendar_today),
                        contentDescription = stringResource(R.string.cd_pick_date),
                        modifier = Modifier.size(UjsSpacing.lg),
                    )
                    Text(
                        text = formatStudyShortDate(filter.selectedDateIso),
                        style = MaterialTheme.typography.labelLarge.tabularNumbers(),
                        modifier = Modifier.padding(start = UjsSpacing.xs),
                    )
                }
            }

            // Calendar status subtitle.
            val weekBadge = when {
                filter.isHolidayDayOff -> "校历休息日"
                filter.selectedWeek != null -> "第 ${filter.selectedWeek} 周 · ${weekdayLabel(filter.selectedWeekday)}"
                else -> "非教学周 · ${weekdayLabel(filter.selectedWeekday)}"
            }
            val calendarNote = if (filter.calendarSource == CalendarSource.ESTIMATED_FALLBACK) " · 估算校历" else ""
            Text(
                text = "${filter.termLabel} · $weekBadge$calendarNote · ${formatPeriodsCompact(filter.selectedPeriods)}",
                style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            // Row 2: Period presets + custom period selector button.
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items(filter.presets, key = { it.id }) { preset ->
                    FilterChip(
                        selected = filter.activePresetId == preset.id,
                        onClick = { onEvent(EmptyClassroomUiEvent.SelectPreset(preset.id)) },
                        label = { Text(preset.label, style = MaterialTheme.typography.labelLarge.tabularNumbers()) },
                        modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
                    )
                }
                item(key = "custom_periods") {
                    FilterChip(
                        selected = filter.activePresetId == null,
                        onClick = onPickPeriods,
                        leadingIcon = {
                            Icon(
                                painter = painterResource(R.drawable.ic_tune),
                                contentDescription = stringResource(R.string.cd_pick_periods),
                                modifier = Modifier.size(UjsSpacing.lg),
                            )
                        },
                        label = { Text("自选节次") },
                        modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
                    )
                }
            }

            // Row 3: Campus switcher when multiple campuses exist.
            if (filter.campuses.size > 1) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    item(key = "campus_all") {
                        FilterChip(
                            selected = filter.selectedCampusId.isBlank(),
                            onClick = { onEvent(EmptyClassroomUiEvent.SelectCampus("")) },
                            label = { Text("默认校区") },
                            modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
                        )
                    }
                    items(filter.campuses, key = { it.id }) { campus ->
                        FilterChip(
                            selected = filter.selectedCampusId == campus.id,
                            onClick = { onEvent(EmptyClassroomUiEvent.SelectCampus(campus.id)) },
                            label = { Text(campus.name) },
                            modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
                        )
                    }
                }
            }

            // Row 4: Building chips (favorites prioritized).
            if (filter.buildings.isNotEmpty()) {
                val sortedBuildings = remember(filter.buildings, filter.favoriteBuildingIds) {
                    filter.buildings.sortedByDescending { it.id in filter.favoriteBuildingIds }
                }
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    item(key = "building_all") {
                        FilterChip(
                            selected = filter.selectedBuildingId.isBlank(),
                            onClick = { onEvent(EmptyClassroomUiEvent.SelectBuilding("")) },
                            label = { Text("全部教学楼") },
                            modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
                        )
                    }
                    items(sortedBuildings, key = { it.id }) { building ->
                        val isFav = building.id in filter.favoriteBuildingIds
                        FilterChip(
                            selected = filter.selectedBuildingId == building.id,
                            onClick = { onEvent(EmptyClassroomUiEvent.SelectBuilding(building.id)) },
                            leadingIcon = if (isFav) {
                                {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_star),
                                        contentDescription = null,
                                        modifier = Modifier.size(UjsSpacing.lg),
                                    )
                                }
                            } else {
                                null
                            },
                            label = { Text(building.name) },
                            modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
                        )
                    }
                }
            }

            // Row 5: Search field.
            TextField(
                value = filter.searchQuery,
                onValueChange = { onEvent(EmptyClassroomUiEvent.UpdateSearchQuery(it)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = { Text("搜索教室、教学楼或类型（如 三山楼 / 多媒体）") },
                leadingIcon = { Icon(painterResource(R.drawable.ic_search), null) },
                trailingIcon = {
                    if (filter.searchQuery.isNotEmpty()) {
                        IconButton(
                            onClick = {
                                focusManager.clearFocus()
                                onEvent(EmptyClassroomUiEvent.UpdateSearchQuery(""))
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

            // Row 6: Favorite toggle + Capacity threshold + Reset.
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
            ) {
                FilterChip(
                    selected = filter.onlyFavoriteBuildings,
                    onClick = { onEvent(EmptyClassroomUiEvent.ToggleOnlyFavorites(!filter.onlyFavoriteBuildings)) },
                    leadingIcon = {
                        Icon(
                            painter = painterResource(
                                if (filter.onlyFavoriteBuildings) R.drawable.ic_star else R.drawable.ic_star_outline,
                            ),
                            contentDescription = null,
                            modifier = Modifier.size(UjsSpacing.lg),
                        )
                    },
                    label = { Text("仅看收藏楼") },
                    modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
                )
                listOf(null to "容量不限", 50 to "≥50座", 100 to "≥100座").forEach { (cap, label) ->
                    FilterChip(
                        selected = filter.minCapacity == cap,
                        onClick = { onEvent(EmptyClassroomUiEvent.SelectMinCapacity(cap)) },
                        label = { Text(label, style = MaterialTheme.typography.labelLarge.tabularNumbers()) },
                        modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
                    )
                }
                if (hasActiveFilter) {
                    TextButton(
                        onClick = {
                            focusManager.clearFocus()
                            onEvent(EmptyClassroomUiEvent.ClearFilters)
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

@Composable
private fun ClassroomSourceBanner(state: EmptyClassroomUiState.Content) {
    val updatedText = formatStudyUpdatedClock(state.updatedAtEpochMillis)
    val countText = if (state.totalMatchedCount == state.allFetchedCount) {
        "共 ${state.totalMatchedCount} 间空闲"
    } else {
        "匹配 ${state.totalMatchedCount} / ${state.allFetchedCount} 间"
    }
    val metaParts = buildList {
        add(countText)
        add(state.dataSourceLabel)
        if (updatedText != null) add("更新于 $updatedText")
        if (state.fromCache) add("离线缓存")
    }

    Surface(
        shape = UjsRadius.cardShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(UjsSpacing.md),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
        ) {
            Text(
                text = metaParts.joinToString(" · "),
                style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = state.disclaimerText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EmptyClassroomCard(
    room: EmptyClassroomItem,
    isFavoriteBuilding: Boolean,
    showCampus: Boolean,
    onToggleFavorite: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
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
                    Text(
                        text = room.name,
                        style = MaterialTheme.typography.titleMedium.tabularNumbers(),
                        color = colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Surface(
                        shape = UjsRadius.smallShape,
                        color = if (room.isRemainingDayFree) colors.primaryContainer else colors.surfaceContainerHigh,
                    ) {
                        Text(
                            text = room.availabilitySummary,
                            style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                            color = if (room.isRemainingDayFree) colors.onPrimaryContainer else colors.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = UjsSpacing.sm, vertical = UjsSpacing.xs),
                        )
                    }
                }
                IconToggleButton(
                    checked = isFavoriteBuilding,
                    onCheckedChange = { onToggleFavorite() },
                    colors = IconButtonDefaults.iconToggleButtonColors(
                        checkedContainerColor = colors.primaryContainer,
                        checkedContentColor = colors.onPrimaryContainer,
                    ),
                    modifier = Modifier.size(UjsTouchTarget.minimum),
                ) {
                    Icon(
                        painter = painterResource(if (isFavoriteBuilding) R.drawable.ic_star else R.drawable.ic_star_outline),
                        contentDescription = if (isFavoriteBuilding) {
                            "取消收藏${room.buildingName}"
                        } else {
                            "收藏${room.buildingName}"
                        },
                    )
                }
            }
            val meta = buildList {
                if (room.buildingName.isNotBlank()) add(room.buildingName)
                room.floor?.let { add("${it}层") }
                room.capacity?.let { add("${it}座") }
                room.roomType?.takeIf { it.isNotBlank() }?.let { add(it) }
                if (showCampus) add(room.campusName)
            }
            if (meta.isNotEmpty()) {
                FlowRow(
                    modifier = Modifier.padding(end = UjsSpacing.md),
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                ) {
                    Text(
                        text = meta.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PeriodSelectorSheetContent(
    selectedPeriods: List<Int>,
    month: Int,
    onToggle: (Int) -> Unit,
    onDone: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.md),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "选择自习节次",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = "至少保留 1 节，已选：${formatPeriodsCompact(selectedPeriods)}",
                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Button(
                onClick = onDone,
                shape = UjsRadius.capsuleShape,
                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text("完成")
            }
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        ) {
            (1..11).forEach { period ->
                val slot = UjsClassSchedule.slotForCourse(period, 1, "", month)
                val label = if (slot != null) "第${period}节 (${slot.startText})" else "第${period}节"
                FilterChip(
                    selected = period in selectedPeriods,
                    onClick = { onToggle(period) },
                    label = { Text(label, style = MaterialTheme.typography.labelLarge.tabularNumbers()) },
                    modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
                )
            }
        }
        Spacer(Modifier.size(UjsSpacing.md))
    }
}

@Composable
private fun LibrarySeatPreviewPane(onOpenLibraryPortal: () -> Unit) {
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
                            painter = painterResource(R.drawable.ic_local_library),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(UjsSpacing.md).size(UjsSpacing.xxl),
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                        Text("图书馆座位（我去图书馆）", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "将在下一阶段作为独立第三方模块接入",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
                Text(
                    text = "规划能力：实时查看各场馆/阅览室余量、座位图与拥挤度分级（宽松 / 适中 / 拥挤 / 爆满），并支持本人账号预约、暂离、退座与到馆签到提醒。坚持不提供自动抢座或绕过违约机制。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "当前可先在微信「江苏大学图书馆」公众号「微服务 → 我要找座」中选座，或查看校内图书馆页面。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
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
            }
        }
    }
}
