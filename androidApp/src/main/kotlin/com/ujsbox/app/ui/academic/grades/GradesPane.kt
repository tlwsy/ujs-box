package com.ujsbox.app.ui.academic.grades

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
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
import com.ujsbox.feature.academic.GradeFilterPreset
import com.ujsbox.feature.academic.GradeSortMode
import com.ujsbox.feature.academic.GradeWatchPhase
import com.ujsbox.feature.academic.GradesUiState
import com.ujsbox.app.ui.academic.components.*
import com.ujsbox.app.ui.academic.editors.*
import com.ujsbox.app.ui.academic.reminders.*
import com.ujsbox.app.ui.academic.share.*
import com.ujsbox.app.ui.academic.timetable.*

@Composable
internal fun GradesHeaderBar(
    gradesState: GradesUiState,
    isSearchOpen: Boolean,
    onOpenScopePicker: () -> Unit,
    onOpenGradeWatch: () -> Unit = {},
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
                        val semantic = LocalUjsSemanticColors.current
                        val badgeSpec = when {
                            gradesState.isRefreshing -> Triple(
                                "同步中",
                                MaterialTheme.colorScheme.secondaryContainer,
                                MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                            gradesState.evaluationNotice != null -> Triple(
                                "待评教",
                                semantic.warningContainer,
                                semantic.onWarningContainer,
                            )
                            gradesState.isOfflineCached -> Triple(
                                "本地",
                                MaterialTheme.colorScheme.surfaceContainerHighest,
                                MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            else -> null
                        }
                        if (badgeSpec != null) {
                            val (label, bg, fg) = badgeSpec
                            Surface(
                                color = bg,
                                contentColor = fg,
                                shape = UjsRadius.smallShape,
                            ) {
                                Text(
                                    text = label,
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
            val watch = gradesState.gradeWatch
            val watchExpired = watch.settings.enabled && watch.status.phase == GradeWatchPhase.SESSION_EXPIRED
            val watchHighlighted = watch.settings.enabled || watch.status.unseenNewGradeKeys.isNotEmpty()
            IconButton(
                onClick = onOpenGradeWatch,
                colors = when {
                    watchExpired -> IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    )
                    watchHighlighted -> IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    else -> IconButtonDefaults.iconButtonColors()
                },
                modifier = Modifier.defaultMinSize(
                    minWidth = UjsTouchTarget.minimum,
                    minHeight = UjsTouchTarget.minimum,
                ),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_notifications),
                    contentDescription = stringResource(R.string.cd_grade_watch_settings),
                )
            }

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
    onOpenGradeWatch: () -> Unit = {},
    onOpenAuthSheet: () -> Unit,
    onOpenEvaluationPortal: (() -> Unit)? = null,
    onEvent: (AcademicUiEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val syncTimeLabel = remember(gradesState.cachedAtEpochMillis) {
        formatGradesSyncTimestamp(gradesState.cachedAtEpochMillis)
    }
    val listState = rememberLazyListState()
    val watch = gradesState.gradeWatch
    val showWatchExpiredCard = watch.settings.enabled && watch.status.phase == GradeWatchPhase.SESSION_EXPIRED
    val showNewGradesBanner = watch.status.unseenNewGradeKeys.isNotEmpty()

    LaunchedEffect(watch.focusedRecordKey, gradesState.groupedItems, showWatchExpiredCard, showNewGradesBanner) {
        val targetKey = watch.focusedRecordKey ?: return@LaunchedEffect
        var offset = 0
        if (showWatchExpiredCard) offset++
        if (showNewGradesBanner) offset++
        if (gradesState.evaluationNotice != null) offset++
        offset++ // gpa-overview
        if (gradesState.filterPreset != GradeFilterPreset.ALL || gradesState.searchQuery.isNotBlank()) offset++
        var foundIndex: Int? = null
        for (group in gradesState.groupedItems) {
            offset++ // group header
            val idx = group.items.indexOfFirst { it.recordKey == targetKey }
            if (idx >= 0) {
                foundIndex = offset + idx
                break
            }
            offset += group.items.size
        }
        foundIndex?.let { listState.animateScrollToItem(it) }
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

            gradesState.totalAllGradesCount == 0 -> {
                val evalNotice = gradesState.evaluationNotice
                if (evalNotice != null) {
                    val termsSummary = remember(evalNotice.affectedTerms) {
                        formatEvaluationTermsSummary(evalNotice.affectedTerms)
                    }
                    val description = if (termsSummary != null) {
                        "教务系统提示「$termsSummary」尚未完全评价，当前暂未开放成绩查询。请先前往本科教务系统完成全部课程的教学质量评价，完成后再返回刷新查看成绩。"
                    } else {
                        "教务系统提示当前存在未完成的教学质量评价，成绩暂未开放查询。请先前往本科教务系统完成全部课程的教学质量评价，完成后再返回刷新查看成绩。"
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.md),
                        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        if (showWatchExpiredCard) {
                            GradeWatchSessionExpiredCard(
                                onOpenAuthSheet = onOpenAuthSheet,
                                onOpenWatchSettings = onOpenGradeWatch,
                            )
                        }
                        if (onOpenEvaluationPortal != null) {
                            UjsEmptyStateView(
                                iconRes = R.drawable.ic_warning,
                                title = "需先完成教学质量评价",
                                description = description,
                                actionLabel = "前往教务系统评教",
                                onAction = onOpenEvaluationPortal,
                            )
                            OutlinedButton(
                                onClick = { onEvent(AcademicUiEvent.RefreshGrades) },
                                shape = UjsRadius.capsuleShape,
                                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                            ) {
                                Text("已完成，重新查询")
                            }
                        } else {
                            UjsEmptyStateView(
                                iconRes = R.drawable.ic_warning,
                                title = "需先完成教学质量评价",
                                description = description,
                                actionLabel = "已完成，重新查询",
                                onAction = { onEvent(AcademicUiEvent.RefreshGrades) },
                            )
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.md),
                        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        if (showWatchExpiredCard) {
                            GradeWatchSessionExpiredCard(
                                onOpenAuthSheet = onOpenAuthSheet,
                                onOpenWatchSettings = onOpenGradeWatch,
                            )
                        }
                        UjsEmptyStateView(
                            iconRes = R.drawable.ic_school,
                            title = "暂无已取得成绩",
                            description = "点击下方按钮将同步本科至今全部成绩与学业情况分类，同步后支持离线查看与 GPA 计算。",
                            actionLabel = "同步本科成绩",
                            onAction = { onEvent(AcademicUiEvent.RefreshGrades) },
                        )
                    }
                }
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
                        state = listState,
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
                        if (showWatchExpiredCard) {
                            item(key = "grade-watch-expired") {
                                GradeWatchSessionExpiredCard(
                                    onOpenAuthSheet = onOpenAuthSheet,
                                    onOpenWatchSettings = onOpenGradeWatch,
                                )
                            }
                        }

                        if (showNewGradesBanner) {
                            item(key = "grade-watch-new") {
                                NewGradesReleasedBanner(
                                    recentNewGrades = watch.status.recentNewGrades,
                                    unseenCount = watch.status.unseenNewGradeKeys.size,
                                    onAcknowledge = { onEvent(AcademicUiEvent.AcknowledgeNewGrades) },
                                )
                            }
                        }

                        val evalNotice = gradesState.evaluationNotice
                        if (evalNotice != null) {
                            item(key = "evaluation-notice") {
                                GradeEvaluationNoticeCard(
                                    notice = evalNotice,
                                    syncTimeLabel = syncTimeLabel,
                                    isRefreshing = gradesState.isRefreshing,
                                    onOpenEvaluationPortal = onOpenEvaluationPortal,
                                    onRefreshGrades = { onEvent(AcademicUiEvent.RefreshGrades) },
                                )
                            }
                        }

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
                                        isFocused = row.recordKey == watch.focusedRecordKey,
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
