package com.ujsbox.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SheetValue
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ujsbox.app.R
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsEmptyStateView
import com.ujsbox.app.design.UjsErrorStateView
import com.ujsbox.app.design.UjsLoadingSkeleton
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.UjsVpnConflictStateView
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.core.common.DomainError
import com.ujsbox.feature.academic.AcademicUiEvent
import com.ujsbox.feature.academic.AuditClassificationSource
import com.ujsbox.feature.academic.AutoGpaSummary
import com.ujsbox.feature.academic.CustomGpaPreset
import com.ujsbox.feature.academic.DisplayedGradeItem
import com.ujsbox.feature.academic.GpaAttemptPolicy
import com.ujsbox.feature.academic.GpaMetrics
import com.ujsbox.feature.academic.GradeFilterPreset
import com.ujsbox.feature.academic.GradeGpaCalculator
import com.ujsbox.feature.academic.GradeSortMode
import com.ujsbox.feature.academic.GradesScope
import com.ujsbox.feature.academic.GradesScopeOption
import com.ujsbox.feature.academic.GradesUiState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs

@Composable
internal fun GradesHeaderBar(
    gradesState: GradesUiState,
    isSearchOpen: Boolean,
    onOpenScopePicker: () -> Unit,
    onToggleCustomGpaMode: () -> Unit,
    onToggleSearch: () -> Unit,
    onOpenControls: () -> Unit,
    onRefreshGrades: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = UjsRadius.capsuleShape,
            modifier = Modifier
                .weight(1f, fill = false)
                .defaultMinSize(minHeight = UjsTouchTarget.minimum)
                .clickable(onClick = onOpenScopePicker),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = UjsSpacing.md, vertical = UjsSpacing.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
            ) {
                Column(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                    ) {
                        Text(
                            text = gradesState.selectedScopeLabel,
                            modifier = Modifier.weight(1f, fill = false),
                            style = MaterialTheme.typography.titleSmall.tabularNumbers(),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (gradesState.isRefreshing || gradesState.isOfflineCached) {
                            Surface(
                                color = if (gradesState.isRefreshing) {
                                    MaterialTheme.colorScheme.secondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHighest
                                },
                                contentColor = if (gradesState.isRefreshing) {
                                    MaterialTheme.colorScheme.onSecondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                shape = UjsRadius.smallShape,
                            ) {
                                Text(
                                    text = if (gradesState.isRefreshing) "同步中" else "本地",
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = UjsSpacing.xs),
                                )
                            }
                        }
                    }
                    Text(
                        text = if (gradesState.totalAllGradesCount > 0) {
                            "范围内 ${gradesState.totalCountInScope} 门 · ${attemptPolicyShortLabel(gradesState.attemptPolicy)}"
                        } else {
                            "独立于课表学期"
                        },
                        style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(
                    painter = painterResource(R.drawable.ic_expand_more),
                    contentDescription = stringResource(R.string.cd_grades_scope_picker),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(UjsSpacing.xl),
                )
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                onClick = onToggleCustomGpaMode,
                colors = if (gradesState.isCustomGpaMode) {
                    IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                } else {
                    IconButtonDefaults.iconButtonColors()
                },
                modifier = Modifier.defaultMinSize(
                    minWidth = UjsTouchTarget.minimum,
                    minHeight = UjsTouchTarget.minimum,
                ),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_calculate),
                    contentDescription = stringResource(R.string.cd_grades_custom_gpa),
                )
            }

            IconButton(
                onClick = onToggleSearch,
                colors = if (isSearchOpen || gradesState.searchQuery.isNotBlank()) {
                    IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                } else {
                    IconButtonDefaults.iconButtonColors()
                },
                modifier = Modifier.defaultMinSize(
                    minWidth = UjsTouchTarget.minimum,
                    minHeight = UjsTouchTarget.minimum,
                ),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_search),
                    contentDescription = stringResource(R.string.cd_search),
                )
            }

            IconButton(
                onClick = onOpenControls,
                colors = if (gradesState.hasActiveControlsOverride) {
                    IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                } else {
                    IconButtonDefaults.iconButtonColors()
                },
                modifier = Modifier.defaultMinSize(
                    minWidth = UjsTouchTarget.minimum,
                    minHeight = UjsTouchTarget.minimum,
                ),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_tune),
                    contentDescription = stringResource(R.string.cd_grades_controls),
                )
            }

            IconButton(
                onClick = onRefreshGrades,
                enabled = !gradesState.isRefreshing && !gradesState.isLoading,
                modifier = Modifier.defaultMinSize(
                    minWidth = UjsTouchTarget.minimum,
                    minHeight = UjsTouchTarget.minimum,
                ),
            ) {
                if (gradesState.isRefreshing || gradesState.isLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(UjsSpacing.lg),
                        strokeWidth = UjsSpacing.xs / 2,
                    )
                } else {
                    Icon(
                        painter = painterResource(R.drawable.ic_refresh),
                        contentDescription = stringResource(R.string.cd_refresh_grades),
                    )
                }
            }
        }
    }
}

@Composable
internal fun GradesPane(
    gradesState: GradesUiState,
    isSearchOpen: Boolean,
    onOpenControls: () -> Unit,
    onOpenAuthSheet: () -> Unit,
    onEvent: (AcademicUiEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val syncTimeLabel = remember(gradesState.cachedAtEpochMillis) {
        formatGradesSyncTimestamp(gradesState.cachedAtEpochMillis)
    }

    Box(modifier = modifier.fillMaxSize()) {
        when {
            gradesState.isLoading -> UjsLoadingSkeleton()

            gradesState.vpnConflict != null -> UjsVpnConflictStateView(
                error = gradesState.vpnConflict!!,
                onRetry = { onEvent(AcademicUiEvent.RetryGradesAfterVpnConflict) },
                onIgnoreAndContinue = { onEvent(AcademicUiEvent.IgnoreGradesVpnConflictAndRetry) },
            )

            gradesState.error != null -> {
                val err = gradesState.error!!
                if (err is DomainError.AuthExpired) {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        UjsErrorStateView(
                            error = err,
                            onRetry = onOpenAuthSheet,
                            retryLabel = "去登录统一身份认证",
                        )
                        OutlinedButton(
                            onClick = { onEvent(AcademicUiEvent.RefreshGrades) },
                            shape = UjsRadius.capsuleShape,
                            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Text("重试同步成绩")
                        }
                    }
                } else {
                    UjsErrorStateView(
                        error = err,
                        onRetry = { onEvent(AcademicUiEvent.RefreshGrades) },
                    )
                }
            }

            gradesState.totalAllGradesCount == 0 -> Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                UjsEmptyStateView(
                    iconRes = R.drawable.ic_school,
                    title = "暂无已取得成绩",
                    description = "点击下方按钮将同步本科至今全部成绩与学业情况分类，同步后支持离线查看与 GPA 计算。",
                    actionLabel = "同步本科成绩",
                    onAction = { onEvent(AcademicUiEvent.RefreshGrades) },
                )
            }

            else -> {
                Column(modifier = Modifier.fillMaxSize()) {
                    AnimatedVisibility(visible = isSearchOpen || gradesState.searchQuery.isNotBlank()) {
                        OutlinedTextField(
                            value = gradesState.searchQuery,
                            onValueChange = { onEvent(AcademicUiEvent.SetGradeSearchQuery(it)) },
                            placeholder = { Text("搜索课程名、课程号或课程性质") },
                            singleLine = true,
                            leadingIcon = {
                                Icon(
                                    painter = painterResource(R.drawable.ic_search),
                                    contentDescription = null,
                                )
                            },
                            trailingIcon = if (gradesState.searchQuery.isNotEmpty()) {
                                {
                                    IconButton(
                                        onClick = { onEvent(AcademicUiEvent.SetGradeSearchQuery("")) },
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
                            shape = UjsRadius.cardShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.xs),
                        )
                    }

                    val notice = gradesState.inlineNotice?.takeIf { it.isNotBlank() }
                    if (notice != null) {
                        val copy = if (gradesState.isOfflineCached && syncTimeLabel != null) {
                            "$notice（${syncTimeLabel}同步）"
                        } else {
                            notice
                        }
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            shape = UjsRadius.cardShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.xs),
                        ) {
                            Text(
                                text = copy,
                                style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = UjsSpacing.md, vertical = UjsSpacing.sm),
                            )
                        }
                    }

                    AnimatedVisibility(visible = gradesState.isCustomGpaMode) {
                        CustomGpaPresetStrip(
                            onApplyPreset = { onEvent(AcademicUiEvent.ApplyCustomGpaPreset(it)) },
                        )
                    }

                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentPadding = PaddingValues(
                            start = UjsSpacing.lg,
                            end = UjsSpacing.lg,
                            top = UjsSpacing.sm,
                            bottom = if (gradesState.isCustomGpaMode) UjsSpacing.xxxl * 3 else UjsSpacing.xxl,
                        ),
                        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
                    ) {
                        item(key = "gpa-overview") {
                            GradesGpaOverviewCard(
                                scopeLabel = gradesState.selectedScopeLabel,
                                summary = gradesState.autoSummary,
                                attemptPolicy = gradesState.attemptPolicy,
                                auditSource = gradesState.auditSource,
                                isCustomGpaMode = gradesState.isCustomGpaMode,
                                onOpenControls = onOpenControls,
                                onToggleCustomMode = {
                                    onEvent(AcademicUiEvent.SetCustomGpaMode(!gradesState.isCustomGpaMode))
                                },
                            )
                        }

                        if (gradesState.filterPreset != GradeFilterPreset.ALL || gradesState.searchQuery.isNotBlank()) {
                            item(key = "filter-banner") {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = "当前筛选：${filterPresetLabel(gradesState.filterPreset)} · 显示 ${gradesState.filteredCount}/${gradesState.totalCountInScope} 门",
                                        style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(
                                        onClick = {
                                            onEvent(AcademicUiEvent.SetGradeFilterPreset(GradeFilterPreset.ALL))
                                            onEvent(AcademicUiEvent.SetGradeSearchQuery(""))
                                        },
                                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                                    ) {
                                        Text("重置")
                                    }
                                }
                            }
                        }

                        if (gradesState.groupedItems.isEmpty()) {
                            item(key = "empty-filtered") {
                                UjsEmptyStateView(
                                    iconRes = R.drawable.ic_search,
                                    title = "没有符合条件的成绩",
                                    description = "可以清空搜索关键词或恢复为全部课程筛选。",
                                    actionLabel = "重置筛选",
                                    onAction = {
                                        onEvent(AcademicUiEvent.SetGradeFilterPreset(GradeFilterPreset.ALL))
                                        onEvent(AcademicUiEvent.SetGradeSearchQuery(""))
                                    },
                                )
                            }
                        } else {
                            gradesState.groupedItems.forEach { group ->
                                item(key = "group-header-${group.groupKey}") {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = UjsSpacing.xs),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(
                                            text = group.termLabel,
                                            style = MaterialTheme.typography.titleSmall.tabularNumbers(),
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                        Text(
                                            text = "${group.items.size}门 · ${formatGradeCredits(group.summary.totalCredits)}学分 · GPA ${formatGpaValue(group.summary.gpa)}",
                                            style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }

                                items(
                                    items = group.items,
                                    key = { "${group.groupKey}-${it.recordKey}" },
                                ) { row ->
                                    GradeItemCard(
                                        row = row,
                                        isCustomGpaMode = gradesState.isCustomGpaMode,
                                        showTermInRow = gradesState.sortMode != GradeSortMode.TERM_DESC,
                                        onToggleSelect = {
                                            onEvent(AcademicUiEvent.ToggleCustomGpaCourse(row.recordKey))
                                        },
                                    )
                                }
                            }
                        }
                    }
                }

                AnimatedVisibility(
                    visible = gradesState.isCustomGpaMode,
                    enter = fadeIn() + slideInVertically { it / 2 },
                    exit = fadeOut() + slideOutVertically { it / 2 },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.md),
                ) {
                    FloatingCustomGpaBar(
                        summary = gradesState.customSummary,
                        onExit = { onEvent(AcademicUiEvent.SetCustomGpaMode(false)) },
                    )
                }
            }
        }
    }
}

@Composable
private fun GradesGpaOverviewCard(
    scopeLabel: String,
    summary: AutoGpaSummary,
    attemptPolicy: GpaAttemptPolicy,
    auditSource: AuditClassificationSource,
    isCustomGpaMode: Boolean,
    onOpenControls: () -> Unit,
    onToggleCustomMode: () -> Unit,
) {
    val semantic = LocalUjsSemanticColors.current
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = UjsRadius.cardShape,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(UjsSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "成绩概览",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "统计范围：$scopeLabel",
                        style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier
                        .defaultMinSize(minHeight = UjsTouchTarget.minimum)
                        .clickable(onClick = onOpenControls),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = UjsSpacing.md, vertical = UjsSpacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                    ) {
                        Text(
                            text = attemptPolicyShortLabel(attemptPolicy),
                            style = MaterialTheme.typography.labelMedium,
                        )
                        Icon(
                            painter = painterResource(R.drawable.ic_expand_more),
                            contentDescription = null,
                            modifier = Modifier.size(UjsSpacing.lg),
                        )
                    }
                }
            }

            val all = summary.allCourses
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val wide = maxWidth >= UjsTouchTarget.minimum * 6 * LocalDensity.current.fontScale
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    maxItemsInEachRow = if (wide) 3 else 1,
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                ) {
                    GradeMetric("平均绩点", formatGpaValue(all.gpa), Modifier.weight(1f), wide, highlighted = true)
                    GradeMetric("加权均分", formatWeightedAverage(all.weightedAverage), Modifier.weight(1f), wide)
                    GradeMetric("已修学分", formatGradeCredits(summary.earnedCredits), Modifier.weight(1f), wide)
                }
            }
            Text(
                text = "GPA 计入 ${all.countedCourseCount} 门 · ${formatGradeCredits(all.totalCredits)} 学分\n" +
                    "均分仅取其中 ${all.numericCourseCount} 条有效百分制成绩，按学分加权。\n" +
                    "已修学分按通过的课程去重，含「通过」「合格」。",
                style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            GradeComparison("去除其他课程", summary.excludingOther)
            GradeComparison("去除其他及校选", summary.excludingOtherAndSchoolElective)

            if (summary.allCourses.excludedNoGpaCount > 0) {
                Text(
                    text = "另有 ${summary.allCourses.excludedNoGpaCount} 门无绩点/两级制或 0 学分课程未纳入 GPA 计算",
                    style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (auditSource == AuditClassificationSource.FALLBACK_KEYWORD_ONLY) {
                Surface(
                    color = semantic.warningContainer,
                    contentColor = semantic.onWarningContainer,
                    shape = UjsRadius.smallShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "暂未同步到学业情况计划外清单，「其他课程」当前按关键词兜底，可刷新或使用自定义算分微调。",
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = UjsSpacing.md, vertical = UjsSpacing.sm),
                    )
                }
            }

            if (isCustomGpaMode) {
                OutlinedButton(
                    onClick = onToggleCustomMode,
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("退出自定义算分")
                }
            } else {
                FilledTonalButton(
                    onClick = onToggleCustomMode,
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("自定义计算 GPA（单选 / 剔除课程）")
                }
            }
        }
    }
}

@Composable
private fun GradeMetric(title: String, value: String, modifier: Modifier, wide: Boolean, highlighted: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val valueColor = if (highlighted) colors.primary else colors.onSurface
    if (wide) {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
            Text(title, style = type.labelMedium, color = colors.onSurfaceVariant)
            Text(value, style = type.titleLarge.tabularNumbers(), color = valueColor, fontWeight = FontWeight.SemiBold)
        }
    } else {
        Row(modifier, verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = type.labelLarge, color = colors.onSurfaceVariant)
            Text(value, style = type.titleLarge.tabularNumbers(), color = valueColor)
        }
    }
}

@Composable
private fun GradeComparison(title: String, metrics: GpaMetrics) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md)) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text("${metrics.countedCourseCount} 门 · ${formatGradeCredits(metrics.totalCredits)} 学分",
                style = MaterialTheme.typography.labelMedium.tabularNumbers(), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text("GPA ${formatGpaValue(metrics.gpa)}", style = MaterialTheme.typography.titleMedium.tabularNumbers())
    }
}

@Composable
private fun CustomGpaPresetStrip(
    onApplyPreset: (CustomGpaPreset) -> Unit,
) {
    val presets = remember {
        listOf(
            CustomGpaPreset.SELECT_ALL to "全选",
            CustomGpaPreset.CLEAR_ALL to "清空（单选）",
            CustomGpaPreset.EXCLUDE_OTHER to "去除其他",
            CustomGpaPreset.EXCLUDE_OTHER_AND_SCHOOL_ELECTIVE to "去除其他+校选",
        )
    }
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = UjsSpacing.lg, vertical = UjsSpacing.xs),
        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
    ) {
        items(presets, key = { it.first.name }) { (preset, label) ->
            OutlinedButton(
                onClick = { onApplyPreset(preset) },
                shape = UjsRadius.capsuleShape,
                contentPadding = PaddingValues(horizontal = UjsSpacing.md, vertical = UjsSpacing.xs),
                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text(label, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GradeItemCard(
    row: DisplayedGradeItem,
    isCustomGpaMode: Boolean,
    showTermInRow: Boolean,
    onToggleSelect: () -> Unit,
) {
    val grade = row.item
    val semantic = LocalUjsSemanticColors.current
    val clickableModifier = if (isCustomGpaMode && row.isEligibleForGpa) {
        Modifier.clickable(onClick = onToggleSelect)
    } else {
        Modifier
    }
    Surface(
        color = if (isCustomGpaMode && row.isSelectedForCustomGpa) {
            MaterialTheme.colorScheme.surfaceContainerHigh
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        shape = UjsRadius.cardShape,
        border = if (isCustomGpaMode && row.isSelectedForCustomGpa) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
        } else {
            null
        },
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = UjsTouchTarget.minimum)
            .alpha(if (isCustomGpaMode && !row.isEligibleForGpa) 0.55f else 1f)
            .then(clickableModifier),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(UjsSpacing.lg),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md),
        ) {
            if (isCustomGpaMode) {
                Icon(
                    painter = painterResource(
                        if (row.isSelectedForCustomGpa) R.drawable.ic_check_circle else R.drawable.ic_radio_button_unchecked,
                    ),
                    contentDescription = if (row.isSelectedForCustomGpa) "已纳入自定义计算" else "未纳入自定义计算",
                    tint = when {
                        !row.isEligibleForGpa -> MaterialTheme.colorScheme.outlineVariant
                        row.isSelectedForCustomGpa -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(UjsSpacing.xxl),
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
            ) {
                Text(
                    text = grade.courseName,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                ) {
                    if (grade.courseNature.isNotBlank()) {
                        GradeTagChip(
                            text = grade.courseNature,
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (grade.courseCategory.isNotBlank() && grade.courseCategory != grade.courseNature) {
                        GradeTagChip(
                            text = grade.courseCategory,
                            containerColor = MaterialTheme.colorScheme.surfaceContainer,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (row.effectiveIsOutsidePlanOther) {
                        GradeTagChip(
                            text = "其他课程",
                            containerColor = semantic.warningContainer,
                            contentColor = semantic.onWarningContainer,
                        )
                    }
                    if (row.effectiveIsSchoolElective && !grade.courseNature.contains("校选")) {
                        GradeTagChip(
                            text = "校选课",
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                    if (GradeGpaCalculator.isRetakeOrMakeup(grade.examNature)) {
                        GradeTagChip(
                            text = grade.examNature,
                            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                        )
                    }
                    if (!row.isEligibleForGpa) {
                        GradeTagChip(
                            text = if (grade.isInvalidated) "已作废" else "不计绩点",
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                val metaParts = buildList {
                    if (showTermInRow && grade.termLabel.isNotBlank()) add(grade.termLabel)
                    add("学分 ${formatGradeCredits(grade.credit)}")
                    row.statusNote?.takeIf { row.isEligibleForGpa }?.let { add(it) }
                }
                Text(
                    text = metaParts.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = grade.scoreText.ifBlank { "-" },
                    style = MaterialTheme.typography.titleMedium.tabularNumbers(),
                    color = if (grade.isPassed) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                )
                Text(
                    text = grade.gradePoint?.let { "绩点 ${formatGradePoint(it)}" } ?: "无绩点",
                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun GradeTagChip(
    text: String,
    containerColor: Color,
    contentColor: Color,
) {
    Surface(
        color = containerColor,
        contentColor = contentColor,
        shape = UjsRadius.smallShape,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = UjsSpacing.sm, vertical = UjsSpacing.xs / 2),
        )
    }
}

@Composable
private fun FloatingCustomGpaBar(
    summary: GpaMetrics,
    onExit: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = UjsRadius.capsuleShape,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = UjsSpacing.lg, end = UjsSpacing.sm, top = UjsSpacing.sm, bottom = UjsSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                ) {
                    Text(
                        text = "自定义 GPA",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = formatGpaValue(summary.gpa),
                        style = MaterialTheme.typography.titleLarge.tabularNumbers().copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Text(
                    text = "已选 ${summary.countedCourseCount} 门 · 共 ${formatGradeCredits(summary.totalCredits)} 学分",
                    style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            FilledTonalButton(
                onClick = onExit,
                shape = UjsRadius.capsuleShape,
                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text("完成")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GradesScopePickerSheet(
    selectedScope: GradesScope,
    availableScopes: List<GradesScopeOption>,
    onSelectScope: (GradesScope) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = UjsRadius.sheetShape,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = UjsSpacing.xl)
                .padding(bottom = UjsSpacing.xxl),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                Text(
                    text = "选择成绩统计范围",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "完全独立于课表与考试学期，默认统计本科至今全部已取得成绩。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
                availableScopes.forEach { option ->
                    val isSelected = option.scope == selectedScope
                    val isSubTerm = option.scope is GradesScope.Term
                    Surface(
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainer
                        },
                        contentColor = if (isSelected) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        shape = UjsRadius.cardShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = if (isSubTerm) UjsSpacing.lg else 0.dp)
                            .defaultMinSize(minHeight = UjsTouchTarget.minimum)
                            .clickable {
                                onSelectScope(option.scope)
                                onDismiss()
                            },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.md),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = option.label,
                                style = MaterialTheme.typography.titleSmall.tabularNumbers(),
                                modifier = Modifier.weight(1f),
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                            ) {
                                Text(
                                    text = "${option.courseCount} 门",
                                    style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                                    color = if (isSelected) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                                if (isSelected) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_check_circle),
                                        contentDescription = null,
                                        modifier = Modifier.size(UjsSpacing.xl),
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

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun GradesControlSheet(
    attemptPolicy: GpaAttemptPolicy,
    filterPreset: GradeFilterPreset,
    sortMode: GradeSortMode,
    onSelectAttemptPolicy: (GpaAttemptPolicy) -> Unit,
    onSelectFilterPreset: (GradeFilterPreset) -> Unit,
    onSelectSortMode: (GradeSortMode) -> Unit,
    onResetAll: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = UjsRadius.sheetShape,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = UjsSpacing.xl)
                .padding(bottom = UjsSpacing.xxl),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.lg),
        ) {
            Text(
                text = "成绩口径、筛选与排序",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )

            Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
                Text(
                    text = "重修 / 补考去重口径",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                val policies = remember {
                    listOf(
                        GpaAttemptPolicy.FIRST_ATTEMPT to "首考",
                        GpaAttemptPolicy.HIGHEST_GRADE to "最高成绩",
                        GpaAttemptPolicy.ALL_ATTEMPTS to "全部记录",
                    )
                }
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    policies.forEachIndexed { index, (policy, label) ->
                        SegmentedButton(
                            selected = attemptPolicy == policy,
                            onClick = { onSelectAttemptPolicy(policy) },
                            shape = SegmentedButtonDefaults.itemShape(index = index, count = policies.size),
                            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Text(label, maxLines = 1)
                        }
                    }
                }
                Text(
                    text = when (attemptPolicy) {
                        GpaAttemptPolicy.FIRST_ATTEMPT -> "默认保研口径：同一课程存在补考/重修时仅计入首次考试成绩。"
                        GpaAttemptPolicy.HIGHEST_GRADE -> "同一课程存在多次考试记录时，取最高绩点计入，避免重复累加学分。"
                        GpaAttemptPolicy.ALL_ATTEMPTS -> "不做同课去重，范围内所有有效绩点记录均按原样加权。"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            HorizontalDivider()

            Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
                Text(
                    text = "课程列表筛选",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                ) {
                    GradeFilterPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = filterPreset == preset,
                            onClick = { onSelectFilterPreset(preset) },
                            label = { Text(filterPresetLabel(preset)) },
                            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        )
                    }
                }
            }

            HorizontalDivider()

            Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
                Text(
                    text = "排序方式",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                val sorts = remember {
                    listOf(
                        GradeSortMode.TERM_DESC to "按学期倒序",
                        GradeSortMode.GRADE_POINT_DESC to "绩点高到低",
                        GradeSortMode.CREDIT_DESC to "学分高到低",
                    )
                }
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    sorts.forEachIndexed { index, (mode, label) ->
                        SegmentedButton(
                            selected = sortMode == mode,
                            onClick = { onSelectSortMode(mode) },
                            shape = SegmentedButtonDefaults.itemShape(index = index, count = sorts.size),
                            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Text(label, maxLines = 1)
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = onResetAll,
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("恢复默认")
                }
                FilledTonalButton(
                    onClick = onDismiss,
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("完成")
                }
            }
        }
    }
}

internal fun attemptPolicyShortLabel(policy: GpaAttemptPolicy): String = when (policy) {
    GpaAttemptPolicy.FIRST_ATTEMPT -> "首考口径"
    GpaAttemptPolicy.HIGHEST_GRADE -> "最高成绩"
    GpaAttemptPolicy.ALL_ATTEMPTS -> "全部记录"
}

internal fun filterPresetLabel(preset: GradeFilterPreset): String = when (preset) {
    GradeFilterPreset.ALL -> "全部课程"
    GradeFilterPreset.EXCLUDE_OTHER -> "去除其他"
    GradeFilterPreset.EXCLUDE_OTHER_AND_SCHOOL_ELECTIVE -> "去除其他及校选"
    GradeFilterPreset.ONLY_OTHER -> "仅其他课程"
    GradeFilterPreset.ONLY_SCHOOL_ELECTIVE -> "仅校选课"
    GradeFilterPreset.ONLY_FAILED -> "仅不及格"
}

internal fun formatGpaValue(gpa: Double?): String =
    if (gpa == null || !gpa.isFinite()) "--" else String.format(Locale.US, "%.3f", gpa)

private fun formatWeightedAverage(average: Double?): String =
    if (average == null || !average.isFinite()) "—" else String.format(Locale.US, "%.2f", average)

internal fun formatGradePoint(gp: Double): String =
    String.format(Locale.US, "%.2f", gp)

internal fun formatGradeCredits(credits: Double): String {
    if (!credits.isFinite()) return "0"
    val rounded = credits.toLong()
    return if (abs(credits - rounded.toDouble()) < 1e-6) {
        rounded.toString()
    } else {
        String.format(Locale.US, "%.1f", credits)
    }
}

private fun formatGradesSyncTimestamp(epochMillis: Long?): String? {
    if (epochMillis == null || epochMillis <= 0L) return null
    return runCatching {
        SimpleDateFormat("M月d日 HH:mm", Locale.CHINA).apply {
            timeZone = TimeZone.getTimeZone("Asia/Shanghai")
        }.format(Date(epochMillis))
    }.getOrNull()
}
