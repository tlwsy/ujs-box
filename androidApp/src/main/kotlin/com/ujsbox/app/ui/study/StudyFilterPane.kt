package com.ujsbox.app.ui.study

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import com.ujsbox.app.R
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.feature.academic.CalendarSource
import com.ujsbox.feature.academic.EmptyClassroomFilterState
import com.ujsbox.feature.academic.EmptyClassroomUiEvent

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ClassroomFilterPanel(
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
                filter.selectedWeek != null -> "第 ${filter.selectedWeek} 周 · ${studyWeekdayLabel(filter.selectedWeekday)}"
                else -> "非教学周 · ${studyWeekdayLabel(filter.selectedWeekday)}"
            }
            val calendarNote = if (filter.calendarSource == CalendarSource.ESTIMATED_FALLBACK) " · 估算校历" else ""
            Text(
                text = "${filter.termLabel} · $weekBadge$calendarNote · ${formatStudyPeriodsCompact(filter.selectedPeriods)}",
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
