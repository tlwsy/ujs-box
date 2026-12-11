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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import com.ujsbox.app.BuildConfig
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
import com.ujsbox.feature.academic.AcademicTab
import com.ujsbox.feature.academic.AcademicTerm
import com.ujsbox.feature.academic.AcademicUiEvent
import com.ujsbox.feature.academic.AcademicUiState
import com.ujsbox.feature.academic.AcademicViewModel
import com.ujsbox.feature.academic.CourseBlockSummary
import com.ujsbox.feature.academic.ExamItem
import com.ujsbox.feature.academic.GradeItem

private val AcademicTermOptions: List<AcademicTerm> = listOf(
    AcademicTerm.forSemester(2026, "3"),
    AcademicTerm.forSemester(2026, "12"),
    AcademicTerm.forSemester(2025, "3"),
    AcademicTerm.forSemester(2025, "12"),
    AcademicTerm.forSemester(2024, "3"),
    AcademicTerm.forSemester(2024, "12"),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AcademicScreen(
    viewModel: AcademicViewModel,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var selectedCourse by remember { mutableStateOf<CourseBlockSummary?>(null) }
    var showTermPicker by remember { mutableStateOf(false) }

    Box(modifier = modifier.fillMaxSize()) {
        when (val current = state) {
            AcademicUiState.Loading -> UjsLoadingSkeleton()

            AcademicUiState.Empty -> Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                UjsEmptyStateView(
                    iconRes = R.drawable.ic_calendar_today,
                    title = "当前学期暂无教务数据",
                    description = "请先通过右上角登录校内统一身份认证后刷新教务信息（课表、成绩与考试安排）。",
                    actionLabel = "刷新教务数据",
                    onAction = { viewModel.onEvent(AcademicUiEvent.Refresh) },
                )
                OutlinedButton(
                    onClick = { showTermPicker = true },
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("切换学年学期")
                }
                if (BuildConfig.DEBUG) {
                    OutlinedButton(
                        onClick = { viewModel.onEvent(AcademicUiEvent.DebugSetState(AcademicPreset.CONTENT)) },
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text("加载示例课表")
                    }
                }
            }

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
                    onOpenTermPicker = { showTermPicker = true },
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
                    text = "上课地点：${course.room.ifBlank { "待定" }}",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "时间：周${weekdayLabel(course.weekday)} 第 ${course.firstPeriod}-${course.firstPeriod + course.periodCount - 1} 节",
                    style = MaterialTheme.typography.bodyMedium.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (course.teacher.isNotBlank()) {
                    Text(
                        text = "授课教师：${course.teacher}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (course.weeksLabel.isNotBlank()) {
                    Text(
                        text = "上课周次：${course.weeksLabel}",
                        style = MaterialTheme.typography.bodyMedium.tabularNumbers(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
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

    if (showTermPicker) {
        ModalBottomSheet(
            onDismissRequest = { showTermPicker = false },
            shape = UjsRadius.sheetShape,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = UjsSpacing.xl)
                    .padding(bottom = UjsSpacing.xxxl),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            ) {
                Text(
                    text = "切换学年学期",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                HorizontalDivider(modifier = Modifier.padding(vertical = UjsSpacing.xs))
                AcademicTermOptions.forEach { term ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = UjsRadius.cardShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = UjsTouchTarget.minimum)
                            .clickable {
                                showTermPicker = false
                                viewModel.onEvent(AcademicUiEvent.SelectTerm(term.academicYear, term.semesterCode))
                            },
                    ) {
                        Text(
                            text = term.displayLabel,
                            style = MaterialTheme.typography.bodyLarge.tabularNumbers(),
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(UjsSpacing.lg),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AcademicContent(
    content: AcademicUiState.Content,
    onCourseClick: (CourseBlockSummary) -> Unit,
    onOpenTermPicker: () -> Unit,
    onEvent: (AcademicUiEvent) -> Unit,
) {
    val tabs = listOf(
        AcademicTab.TIMETABLE to "课表",
        AcademicTab.GRADES to "成绩",
        AcademicTab.EXAMS to "考试",
    )

    Column(modifier = Modifier.fillMaxSize()) {
        SingleChoiceSegmentedButtonRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.sm),
        ) {
            tabs.forEachIndexed { index, (tab, label) ->
                SegmentedButton(
                    selected = content.activeTab == tab,
                    onClick = { onEvent(AcademicUiEvent.SelectTab(tab)) },
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = tabs.size),
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text(label)
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = UjsSpacing.lg),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            TextButton(
                onClick = onOpenTermPicker,
                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text(
                    text = "${content.termLabel.ifBlank { "当前学期" }} · 切换",
                    style = MaterialTheme.typography.labelLarge.tabularNumbers(),
                )
            }
            IconButton(
                onClick = { onEvent(AcademicUiEvent.Refresh) },
                modifier = Modifier.defaultMinSize(
                    minWidth = UjsTouchTarget.minimum,
                    minHeight = UjsTouchTarget.minimum,
                ),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_refresh),
                    contentDescription = stringResource(R.string.cd_refresh),
                )
            }
        }

        if (content.isOfflineCached || !content.inlineNotice.isNullOrBlank()) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = UjsRadius.cardShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.xs),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                ) {
                    if (content.isOfflineCached) {
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            shape = UjsRadius.smallShape,
                        ) {
                            Text(
                                text = "离线缓存",
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = UjsSpacing.sm, vertical = UjsSpacing.xs),
                            )
                        }
                    }
                    Text(
                        text = content.inlineNotice?.takeIf { it.isNotBlank() }
                            ?: "当前优先展示本机已缓存的教务快照。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        when (content.activeTab) {
            AcademicTab.TIMETABLE -> {
                val visibleCourses = content.courses.filter {
                    it.weeks.isEmpty() || content.selectedWeek in it.weeks
                }
                TimetablePane(
                    visibleCourses = visibleCourses,
                    selectedWeek = content.selectedWeek,
                    onCourseClick = onCourseClick,
                    onEvent = onEvent,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                )
                WeekSwitcherBar(
                    selectedWeek = content.selectedWeek,
                    onEvent = onEvent,
                )
            }

            AcademicTab.GRADES -> GradesPane(
                grades = content.grades,
                onRefresh = { onEvent(AcademicUiEvent.Refresh) },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            )

            AcademicTab.EXAMS -> ExamsPane(
                exams = content.exams,
                onRefresh = { onEvent(AcademicUiEvent.Refresh) },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun TimetablePane(
    visibleCourses: List<CourseBlockSummary>,
    selectedWeek: Int,
    onCourseClick: (CourseBlockSummary) -> Unit,
    onEvent: (AcademicUiEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tones = LocalUjsSemanticColors.current.courseTones

    if (visibleCourses.isEmpty()) {
        Column(
            modifier = modifier,
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            UjsEmptyStateView(
                iconRes = R.drawable.ic_calendar_today,
                title = "第 $selectedWeek 周暂无课程",
                description = "可切换其他周次查看完整课表，或点击刷新同步最新排课。",
                actionLabel = "回到第 1 周",
                onAction = { onEvent(AcademicUiEvent.JumpToToday) },
            )
        }
        return
    }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(UjsSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        itemsIndexed(
            items = visibleCourses,
            key = { index, item -> "${item.courseId}-${item.weekday}-${item.firstPeriod}-$index" },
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
                            text = course.room.ifBlank { "地点待定" },
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            text = "周${weekdayLabel(course.weekday)} · 第${course.firstPeriod}-${course.firstPeriod + course.periodCount - 1}节",
                            style = MaterialTheme.typography.labelLarge.tabularNumbers(),
                        )
                    }
                    val meta = listOfNotNull(
                        course.teacher.takeIf { it.isNotBlank() },
                        course.weeksLabel.takeIf { it.isNotBlank() },
                    ).joinToString(" · ")
                    if (meta.isNotBlank()) {
                        Text(
                            text = meta,
                            style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GradesPane(
    grades: List<GradeItem>,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (grades.isEmpty()) {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            UjsEmptyStateView(
                iconRes = R.drawable.ic_calendar_today,
                title = "当前学期暂无成绩记录",
                description = "待教务系统发布成绩后，点击刷新即可同步与缓存。",
                actionLabel = "刷新成绩",
                onAction = onRefresh,
            )
        }
        return
    }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(UjsSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        itemsIndexed(
            items = grades,
            key = { index, item -> "${item.courseId}-${item.termLabel}-$index" },
        ) { _, grade ->
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = UjsRadius.cardShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(UjsSpacing.lg),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                    ) {
                        Text(
                            text = grade.courseName,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = listOfNotNull(
                                grade.termLabel.takeIf { it.isNotBlank() },
                                "学分 ${grade.credit}",
                            ).joinToString(" · "),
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
                        grade.gradePoint?.let { gp ->
                            Text(
                                text = "绩点 $gp",
                                style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExamsPane(
    exams: List<ExamItem>,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (exams.isEmpty()) {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            UjsEmptyStateView(
                iconRes = R.drawable.ic_calendar_today,
                title = "当前学期暂无考试安排",
                description = "考试日程公布后可通过刷新获取地点与座位号。",
                actionLabel = "刷新考试",
                onAction = onRefresh,
            )
        }
        return
    }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(UjsSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        items(
            items = exams,
            key = { it.examId },
        ) { exam ->
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = UjsRadius.cardShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(UjsSpacing.lg),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                ) {
                    Text(
                        text = exam.courseName,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = exam.examTimeText.ifBlank { "时间待定" },
                        style = MaterialTheme.typography.bodyMedium.tabularNumbers(),
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = exam.location.ifBlank { "地点待定" },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (exam.seatNumber.isNotBlank()) {
                            Text(
                                text = "座位 ${exam.seatNumber}",
                                style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WeekSwitcherBar(
    selectedWeek: Int,
    onEvent: (AcademicUiEvent) -> Unit,
) {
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
                onClick = { onEvent(AcademicUiEvent.SelectWeek((selectedWeek - 1).coerceIn(1, 30))) },
                enabled = selectedWeek > 1,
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
                text = "第 $selectedWeek 周",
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
                    onClick = { onEvent(AcademicUiEvent.SelectWeek((selectedWeek + 1).coerceIn(1, 30))) },
                    enabled = selectedWeek < 30,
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
