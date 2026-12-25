package com.ujsbox.app.ui.study

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import com.ujsbox.app.R
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.feature.academic.EmptyClassroomFilterState
import com.ujsbox.feature.academic.EmptyClassroomItem
import com.ujsbox.feature.academic.EmptyClassroomUiEvent
import com.ujsbox.feature.academic.EmptyClassroomUiState
import com.ujsbox.feature.academic.StudyGapPhase
import com.ujsbox.feature.academic.StudyProximityTier
import com.ujsbox.feature.academic.StudyRecommendation
import com.ujsbox.feature.academic.StudyRecommendedRoom

@Composable
internal fun ClassroomSourceBanner(state: EmptyClassroomUiState.Content) {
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
internal fun EmptyClassroomCard(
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
internal fun StudyRecommendationCard(
    recommendation: StudyRecommendation,
    filter: EmptyClassroomFilterState,
    onEvent: (EmptyClassroomUiEvent) -> Unit,
    onOpenTimetable: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val hasSuggestedGap = recommendation.suggestedPeriods.isNotEmpty()
    val alreadyOnGapFilter = hasSuggestedGap &&
        filter.selectedDateIso == recommendation.dateIso &&
        filter.selectedPeriods == recommendation.suggestedPeriods &&
        filter.selectedBuildingId.isBlank() &&
        !filter.onlyFavoriteBuildings &&
        filter.searchQuery.isBlank() &&
        filter.minCapacity == null
    val anchorOptionId = recommendation.anchorBuildingOptionId
    val showAnchorBuildingAction = anchorOptionId != null && filter.selectedBuildingId != anchorOptionId

    Surface(
        shape = UjsRadius.cardShape,
        color = colors.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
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
                Icon(
                    painter = painterResource(R.drawable.ic_school),
                    contentDescription = null,
                    tint = colors.primary,
                    modifier = Modifier.size(UjsSpacing.lg),
                )
                Text(
                    text = recommendation.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurface,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                Surface(
                    shape = UjsRadius.smallShape,
                    color = if (recommendation.anchorIsExam) colors.tertiaryContainer else colors.primaryContainer,
                ) {
                    Text(
                        text = studyGapPhaseLabel(recommendation),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (recommendation.anchorIsExam) colors.onTertiaryContainer else colors.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = UjsSpacing.sm, vertical = UjsSpacing.xs),
                    )
                }
            }

            if (recommendation.detail.isNotBlank()) {
                Text(
                    text = recommendation.detail,
                    style = MaterialTheme.typography.bodyMedium.tabularNumbers(),
                    color = colors.onSurfaceVariant,
                )
            }

            val metaChips = buildList {
                if (recommendation.suggestedPeriods.isNotEmpty()) {
                    add("建议 ${formatStudyPeriodsCompact(recommendation.suggestedPeriods)}")
                }
                recommendation.gapMinutes?.takeIf { it > 0 }?.let { minutes ->
                    add("课表空档 $minutes 分钟")
                }
                val prev = recommendation.previousBuilding
                val next = recommendation.anchorBuilding
                if (!prev.isNullOrBlank() && !next.isNullOrBlank() && prev != next) {
                    add("跨楼 $prev → $next")
                }
                if (recommendation.sameBuildingCount > 0 && !next.isNullOrBlank()) {
                    add("$next 当前空闲 ${recommendation.sameBuildingCount} 间")
                }
            }
            if (metaChips.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                ) {
                    metaChips.forEach { label ->
                        Surface(
                            shape = UjsRadius.smallShape,
                            color = colors.surfaceContainerHigh,
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                                color = colors.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = UjsSpacing.sm, vertical = UjsSpacing.xs),
                            )
                        }
                    }
                }
            }

            val showActions = (hasSuggestedGap && !alreadyOnGapFilter) ||
                showAnchorBuildingAction ||
                recommendation.phase == StudyGapPhase.NO_TIMETABLE
            if (showActions) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                ) {
                    if (hasSuggestedGap && !alreadyOnGapFilter) {
                        Button(
                            onClick = { onEvent(EmptyClassroomUiEvent.ApplyScheduleGapFilter) },
                            shape = UjsRadius.capsuleShape,
                            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Text("按空档查空教室")
                        }
                    }
                    if (showAnchorBuildingAction) {
                        OutlinedButton(
                            onClick = { onEvent(EmptyClassroomUiEvent.SelectBuilding(anchorOptionId)) },
                            shape = UjsRadius.capsuleShape,
                            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Text("只看${recommendation.anchorBuilding ?: "目标楼"}")
                        }
                    }
                    if (recommendation.phase == StudyGapPhase.NO_TIMETABLE) {
                        OutlinedButton(
                            onClick = onOpenTimetable,
                            shape = UjsRadius.capsuleShape,
                            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Text("去课表页同步")
                        }
                    }
                }
            }

            if (recommendation.recommendedRooms.isNotEmpty()) {
                HorizontalDivider(color = colors.surfaceContainerHigh)
                Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
                    recommendation.recommendedRooms.take(3).forEach { item ->
                        StudyRecommendedRoomRow(
                            item = item,
                            fitsGapLabel = if (recommendation.phase == StudyGapPhase.AFTER_CLASSES) {
                                "覆盖完整空档"
                            } else {
                                "可连坐至上课前"
                            },
                            isFavoriteBuilding = item.room.buildingId in filter.favoriteBuildingIds,
                            onToggleFavorite = {
                                onEvent(EmptyClassroomUiEvent.ToggleFavoriteBuilding(item.room.buildingId))
                            },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StudyRecommendedRoomRow(
    item: StudyRecommendedRoom,
    fitsGapLabel: String,
    isFavoriteBuilding: Boolean,
    onToggleFavorite: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val (tierBg, tierFg) = when (item.proximity) {
        StudyProximityTier.SAME_BUILDING -> colors.primaryContainer to colors.onPrimaryContainer
        StudyProximityTier.NEARBY_CLUSTER -> colors.secondaryContainer to colors.onSecondaryContainer
        StudyProximityTier.OTHER_BUILDING -> colors.surfaceContainerHigh to colors.onSurfaceVariant
    }
    Surface(
        shape = UjsRadius.smallShape,
        color = colors.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = UjsSpacing.md, top = UjsSpacing.sm, end = UjsSpacing.xs, bottom = UjsSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                ) {
                    Text(
                        text = item.room.name,
                        style = MaterialTheme.typography.titleSmall.tabularNumbers(),
                        color = colors.onSurface,
                    )
                    Surface(shape = UjsRadius.smallShape, color = tierBg) {
                        Text(
                            text = studyProximityLabel(item.proximity),
                            style = MaterialTheme.typography.labelSmall,
                            color = tierFg,
                            modifier = Modifier.padding(horizontal = UjsSpacing.sm, vertical = UjsSpacing.xs),
                        )
                    }
                    if (item.fitsEntireGap) {
                        Surface(shape = UjsRadius.smallShape, color = colors.tertiaryContainer) {
                            Text(
                                text = fitsGapLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.onTertiaryContainer,
                                modifier = Modifier.padding(horizontal = UjsSpacing.sm, vertical = UjsSpacing.xs),
                            )
                        }
                    }
                }
                val detailParts = buildList {
                    if (item.reasonLabel.isNotBlank()) add(item.reasonLabel)
                    if (item.room.availabilitySummary.isNotBlank()) add(item.room.availabilitySummary)
                }
                Text(
                    text = detailParts.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                    color = colors.onSurfaceVariant,
                )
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
                        "取消收藏${item.room.buildingName}"
                    } else {
                        "收藏${item.room.buildingName}"
                    },
                )
            }
        }
    }
}
