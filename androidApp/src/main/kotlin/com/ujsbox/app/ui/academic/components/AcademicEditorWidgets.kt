package com.ujsbox.app.ui.academic.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ujsbox.app.R
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers

@Composable
internal fun WeekdaySelectorRow(
    selectedWeekday: Int,
    onSelect: (Int) -> Unit,
    title: String = "星期",
) {
    Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
        ) {
            for (day in 1..7) {
                val chosen = day == selectedWeekday
                Surface(
                    onClick = { onSelect(day) },
                    color = if (chosen) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    contentColor = if (chosen) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    shape = UjsRadius.smallShape,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = weekdayLabel(day),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun PeriodRangeSelectorCard(
    firstPeriod: Int,
    periodCount: Int,
    onSelectFirst: (Int) -> Unit,
    onSelectCount: (Int) -> Unit,
    previewText: String,
) {
    val maxSpan = (12 - firstPeriod).coerceAtLeast(1)
    val spanOptions = listOf(1, 2, 3, 4).filter { it <= maxSpan }
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = UjsRadius.cardShape,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(UjsSpacing.md),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        ) {
            Text(
                text = "起始节次（第 $firstPeriod 节）",
                style = MaterialTheme.typography.labelLarge.tabularNumbers(),
                color = MaterialTheme.colorScheme.onSurface,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
            ) {
                for (period in 1..11) {
                    val chosen = period == firstPeriod
                    Surface(
                        onClick = { onSelectFirst(period) },
                        color = if (chosen) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        contentColor = if (chosen) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        shape = UjsRadius.smallShape,
                        modifier = Modifier.defaultMinSize(
                            minWidth = UjsTouchTarget.minimum,
                            minHeight = UjsTouchTarget.minimum,
                        ),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = "$period",
                                style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                            )
                        }
                    }
                }
            }
            Text(
                text = "持续节数",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                spanOptions.forEachIndexed { index, span ->
                    SegmentedButton(
                        selected = periodCount == span,
                        onClick = { onSelectCount(span) },
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = spanOptions.size),
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text(
                            text = "${span}节",
                            style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                        )
                    }
                }
            }
            if (previewText.isNotBlank()) {
                Text(
                    text = previewText,
                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
internal fun TonePickerSection(
    selectedToneIndex: Int?,
    onSelectTone: (Int?) -> Unit,
) {
    val tones = LocalUjsSemanticColors.current.courseTones
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = UjsRadius.cardShape,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(UjsSpacing.md),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "课程卡片配色",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                QuickChoiceChip(
                    label = "自动",
                    selected = selectedToneIndex == null,
                    onClick = { onSelectTone(null) },
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            ) {
                tones.forEachIndexed { index, tone ->
                    val chosen = selectedToneIndex == index
                    Box(
                        modifier = Modifier
                            .size(UjsTouchTarget.minimum)
                            .clip(CircleShape)
                            .clickable { onSelectTone(index) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Surface(
                            color = tone.container,
                            contentColor = tone.onContainer,
                            shape = CircleShape,
                            border = if (chosen) {
                                BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
                            } else {
                                BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            },
                            modifier = Modifier.size(UjsSpacing.xxxl),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                if (chosen) {
                                    Text(
                                        text = "✓",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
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

@Composable
internal fun QuickChoiceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        contentColor = if (selected) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        shape = UjsRadius.capsuleShape,
        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = UjsSpacing.md, vertical = UjsSpacing.xs),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
internal fun SoftConflictWarningCard(conflicts: List<String>) {
    val semantic = LocalUjsSemanticColors.current
    Surface(
        color = semantic.warningContainer,
        contentColor = semantic.onWarningContainer,
        shape = UjsRadius.cardShape,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(UjsSpacing.md),
            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_warning),
                contentDescription = null,
                modifier = Modifier.size(UjsSpacing.xl),
            )
            Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                Text(
                    text = "时段存在重课提示（仍可保存）",
                    style = MaterialTheme.typography.labelLarge,
                )
                Text(
                    text = "与以下日程时段重叠：${conflicts.joinToString("、")}",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}
