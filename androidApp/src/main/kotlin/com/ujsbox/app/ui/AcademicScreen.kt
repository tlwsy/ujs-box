package com.ujsbox.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import com.ujsbox.feature.academic.AcademicPreset
import com.ujsbox.feature.academic.AcademicUiEvent
import com.ujsbox.feature.academic.AcademicUiState
import com.ujsbox.feature.academic.AcademicViewModel
import com.ujsbox.feature.academic.CourseBlockSummary

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AcademicScreen(
    viewModel: AcademicViewModel,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var selectedCourse by remember { mutableStateOf<CourseBlockSummary?>(null) }

    Box(modifier = modifier.fillMaxSize()) {
        when (val current = state) {
            AcademicUiState.Loading -> UjsLoadingSkeleton()

            AcademicUiState.Empty -> UjsEmptyStateView(
                iconRes = R.drawable.ic_calendar_today,
                title = "本周暂无课程",
                description = "连接校内教务后将在此展示本周课表，当前可使用右上角调试面板切换预览态。",
                actionLabel = "加载示例课表",
                onAction = { viewModel.onEvent(AcademicUiEvent.DebugSetState(AcademicPreset.CONTENT)) },
            )

            is AcademicUiState.Error -> UjsErrorStateView(
                error = current.error,
                onRetry = { viewModel.onEvent(AcademicUiEvent.Refresh) },
            )

            is AcademicUiState.VpnConflict -> UjsVpnConflictStateView(
                error = current.error,
                onRetry = { viewModel.onEvent(AcademicUiEvent.RetryAfterVpnConflict) },
                onIgnoreAndContinue = { viewModel.onEvent(AcademicUiEvent.IgnoreVpnConflictAndRetry) },
            )

            is AcademicUiState.Content -> {
                AcademicContent(
                    content = current,
                    onCourseClick = { selectedCourse = it },
                    onEvent = viewModel::onEvent,
                )
            }
        }
    }

    selectedCourse?.let { course ->
        ModalBottomSheet(
            onDismissRequest = { selectedCourse = null },
            shape = UjsRadius.sheetShape,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = UjsSpacing.xl)
                    .padding(bottom = UjsSpacing.xxxl),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
            ) {
                Text(
                    text = course.title,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "上课地点：${course.room}",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "时间：周${weekdayLabel(course.weekday)} 第 ${course.firstPeriod}-${course.firstPeriod + course.periodCount - 1} 节",
                    style = MaterialTheme.typography.bodyMedium.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(
                    onClick = { selectedCourse = null },
                    modifier = Modifier
                        .align(Alignment.End)
                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("关闭")
                }
            }
        }
    }
}

@Composable
private fun AcademicContent(
    content: AcademicUiState.Content,
    onCourseClick: (CourseBlockSummary) -> Unit,
    onEvent: (AcademicUiEvent) -> Unit,
) {
    val tones = LocalUjsSemanticColors.current.courseTones

    Column(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(UjsSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
        ) {
            itemsIndexed(
                items = content.courses,
                key = { _, item -> item.courseId },
            ) { index, course ->
                val tone = tones[index % tones.size]
                Surface(
                    color = tone.container,
                    contentColor = tone.onContainer,
                    shape = UjsRadius.cardShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = UjsTouchTarget.minimum)
                        .clickable { onCourseClick(course) },
                ) {
                    Column(
                        modifier = Modifier.padding(UjsSpacing.lg),
                        verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                    ) {
                        Text(
                            text = course.title,
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = course.room,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                text = "周${weekdayLabel(course.weekday)} · 第${course.firstPeriod}-${course.firstPeriod + course.periodCount - 1}节",
                                style = MaterialTheme.typography.labelLarge.tabularNumbers(),
                            )
                        }
                    }
                }
            }
        }

        // Single-hand reachable week switcher anchored near the bottom edge per DESIGN.md §5.1.
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = UjsRadius.capsuleShape,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.md),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = UjsSpacing.sm, vertical = UjsSpacing.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                IconButton(
                    onClick = { onEvent(AcademicUiEvent.SelectWeek((content.selectedWeek - 1).coerceAtLeast(1))) },
                    enabled = content.selectedWeek > 1,
                    modifier = Modifier.defaultMinSize(
                        minWidth = UjsTouchTarget.minimum,
                        minHeight = UjsTouchTarget.minimum,
                    ),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_chevron_left),
                        contentDescription = stringResource(R.string.cd_previous_week),
                        modifier = Modifier.size(UjsSpacing.xxl),
                    )
                }

                Text(
                    text = "第 ${content.selectedWeek} 周",
                    style = MaterialTheme.typography.titleSmall.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurface,
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                    FilledTonalButton(
                        onClick = { onEvent(AcademicUiEvent.JumpToToday) },
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text("本周")
                    }
                    IconButton(
                        onClick = { onEvent(AcademicUiEvent.SelectWeek(content.selectedWeek + 1)) },
                        modifier = Modifier.defaultMinSize(
                            minWidth = UjsTouchTarget.minimum,
                            minHeight = UjsTouchTarget.minimum,
                        ),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_chevron_right),
                            contentDescription = stringResource(R.string.cd_next_week),
                            modifier = Modifier.size(UjsSpacing.xxl),
                        )
                    }
                }
            }
        }
    }
}

private fun weekdayLabel(weekday: Int): String = when (weekday) {
    1 -> "一"
    2 -> "二"
    3 -> "三"
    4 -> "四"
    5 -> "五"
    6 -> "六"
    7 -> "日"
    else -> weekday.toString()
}
