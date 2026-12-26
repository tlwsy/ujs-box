package com.ujsbox.app.ui.academic.grades

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ujsbox.app.R
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.feature.academic.AuditClassificationSource
import com.ujsbox.feature.academic.AutoGpaSummary
import com.ujsbox.feature.academic.CustomGpaPreset
import com.ujsbox.feature.academic.DisplayedGradeItem
import com.ujsbox.feature.academic.GpaAttemptPolicy
import com.ujsbox.feature.academic.GpaMetrics
import com.ujsbox.feature.academic.GradeEvaluationNotice
import com.ujsbox.feature.academic.GradeGpaCalculator
import com.ujsbox.feature.academic.GradeReleaseItem
import com.ujsbox.app.ui.academic.components.*
import com.ujsbox.app.ui.academic.editors.*
import com.ujsbox.app.ui.academic.reminders.*
import com.ujsbox.app.ui.academic.share.*
import com.ujsbox.app.ui.academic.timetable.*

internal fun formatEvaluationTermsSummary(affectedTerms: List<String>): String? {
    val clean = affectedTerms.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    if (clean.isEmpty()) return null
    return if (clean.size <= 2) {
        clean.joinToString("、")
    } else {
        "${clean.take(2).joinToString("、")} 等 ${clean.size} 个学期"
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GradeWatchSessionExpiredCard(
    onOpenAuthSheet: () -> Unit,
    onOpenWatchSettings: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = UjsRadius.cardShape,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(UjsSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_warning),
                    contentDescription = null,
                    modifier = Modifier.size(UjsSpacing.xl),
                )
                Text(
                    text = "出分提醒已暂停 · 教务会话已失效",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Text(
                text = "当前登录状态已过期，后台已停止检测新成绩。重新登录统一身份认证后将自动恢复出分提醒。",
                style = MaterialTheme.typography.bodySmall,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
            ) {
                Button(
                    onClick = onOpenAuthSheet,
                    shape = UjsRadius.capsuleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.onErrorContainer,
                        contentColor = MaterialTheme.colorScheme.errorContainer,
                    ),
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("去重新登录")
                }
                OutlinedButton(
                    onClick = onOpenWatchSettings,
                    shape = UjsRadius.capsuleShape,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.4f)),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    ),
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("提醒设置")
                }
            }
        }
    }
}

@Composable
internal fun NewGradesReleasedBanner(
    recentNewGrades: List<GradeReleaseItem>,
    unseenCount: Int,
    onAcknowledge: () -> Unit,
) {
    val previewNames = remember(recentNewGrades) {
        recentNewGrades.map { it.courseName }.distinct().take(2).joinToString("、")
    }
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shape = UjsRadius.cardShape,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
            ) {
                Text(
                    text = "新出分 $unseenCount 门课程",
                    style = MaterialTheme.typography.titleSmall.tabularNumbers(),
                    fontWeight = FontWeight.SemiBold,
                )
                if (previewNames.isNotBlank()) {
                    Text(
                        text = if (unseenCount > 2) "$previewNames 等已高亮标出" else "$previewNames 已高亮标出",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            FilledTonalButton(
                onClick = onAcknowledge,
                shape = UjsRadius.capsuleShape,
                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text("知道了")
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GradeEvaluationNoticeCard(
    notice: GradeEvaluationNotice,
    syncTimeLabel: String?,
    isRefreshing: Boolean,
    onOpenEvaluationPortal: (() -> Unit)?,
    onRefreshGrades: () -> Unit,
) {
    val semantic = LocalUjsSemanticColors.current
    val termsSummary = remember(notice.affectedTerms) {
        formatEvaluationTermsSummary(notice.affectedTerms)
    }
    val title = if (termsSummary != null) {
        "$termsSummary 尚未完成教学质量评价"
    } else {
        "尚未完成教学质量评价"
    }
    val description = when {
        notice.preservedCachedGrades && syncTimeLabel != null ->
            "教务系统提示未完全评价，暂未开放对应成绩查询；已为你保留本地已有成绩（${syncTimeLabel}同步）。请前往本科教务系统完成教学质量评价后再刷新查看。"
        notice.preservedCachedGrades ->
            "教务系统提示未完全评价，暂未开放对应成绩查询；已为你保留本地已有成绩。请前往本科教务系统完成教学质量评价后再刷新查看。"
        notice.queryBlocked ->
            "教务系统提示未完全评价，对应学期成绩暂未开放查询。请前往本科教务系统完成全部课程的教学质量评价后再刷新查看。"
        else ->
            "教务系统提示存在未完全评价课程，可能会影响本学期成绩显示。请前往本科教务系统完成教学质量评价后再刷新查看。"
    }

    Surface(
        color = semantic.warningContainer,
        contentColor = semantic.onWarningContainer,
        shape = UjsRadius.cardShape,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(UjsSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_warning),
                    contentDescription = null,
                    modifier = Modifier.size(UjsSpacing.xl),
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall.tabularNumbers(),
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall.tabularNumbers(),
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
            ) {
                if (onOpenEvaluationPortal != null) {
                    Button(
                        onClick = onOpenEvaluationPortal,
                        shape = UjsRadius.capsuleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = semantic.onWarningContainer,
                            contentColor = semantic.warningContainer,
                        ),
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_open_in_new),
                                contentDescription = null,
                                modifier = Modifier.size(UjsSpacing.lg),
                            )
                            Text("前往教务评教")
                        }
                    }
                }
                OutlinedButton(
                    onClick = onRefreshGrades,
                    enabled = !isRefreshing,
                    shape = UjsRadius.capsuleShape,
                    border = BorderStroke(1.dp, semantic.onWarningContainer.copy(alpha = 0.4f)),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = semantic.onWarningContainer,
                    ),
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text(if (isRefreshing) "刷新中" else "刷新成绩")
                }
            }
        }
    }
}

@Composable
internal fun GradesGpaOverviewCard(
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
internal fun CustomGpaPresetStrip(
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
internal fun GradeItemCard(
    row: DisplayedGradeItem,
    isCustomGpaMode: Boolean,
    showTermInRow: Boolean,
    isFocused: Boolean = false,
    onToggleSelect: () -> Unit,
) {
    val grade = row.item
    val semantic = LocalUjsSemanticColors.current
    val highlightNew = row.isNewlyReleased || isFocused
    val clickableModifier = if (isCustomGpaMode && row.isEligibleForGpa) {
        Modifier.clickable(onClick = onToggleSelect)
    } else {
        Modifier
    }
    Surface(
        color = when {
            isCustomGpaMode && row.isSelectedForCustomGpa -> MaterialTheme.colorScheme.surfaceContainerHigh
            highlightNew -> MaterialTheme.colorScheme.surfaceContainerHigh
            else -> MaterialTheme.colorScheme.surfaceContainerLow
        },
        shape = UjsRadius.cardShape,
        border = when {
            isCustomGpaMode && row.isSelectedForCustomGpa -> BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
            highlightNew -> BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
            else -> null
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
                    if (row.isNewlyReleased) {
                        GradeTagChip(
                            text = "新出分",
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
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
            modifier = Modifier.padding(horizontal = UjsSpacing.sm, vertical = UjsSpacing.xs),
        )
    }
}

@Composable
internal fun FloatingCustomGpaBar(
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
