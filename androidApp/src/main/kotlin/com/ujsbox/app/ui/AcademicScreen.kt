package com.ujsbox.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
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
import com.ujsbox.feature.academic.UjsClassSchedule
import java.time.LocalDate
import java.time.ZoneId

private val AcademicTermOptions: List<AcademicTerm> = listOf(
    AcademicTerm.forSemester(2026, "3"),
    AcademicTerm.forSemester(2026, "12"),
    AcademicTerm.forSemester(2025, "3"),
    AcademicTerm.forSemester(2025, "12"),
    AcademicTerm.forSemester(2024, "3"),
    AcademicTerm.forSemester(2024, "12"),
)

private data class CourseGridSlot(
    val firstPeriod: Int,
    val lastPeriod: Int,
    val courses: List<CourseBlockSummary>,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AcademicScreen(
    viewModel: AcademicViewModel,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var selectedCourse by remember { mutableStateOf<CourseBlockSummary?>(null) }
    var overlappingSlotCourses by remember { mutableStateOf<List<CourseBlockSummary>?>(null) }
    var showTermPicker by remember { mutableStateOf(false) }

    val currentMonth = remember { UjsClassSchedule.currentShanghaiMonth() }
    val todayWeekday = remember { LocalDate.now(ZoneId.of("Asia/Shanghai")).dayOfWeek.value }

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
                    currentMonth = currentMonth,
                    todayWeekday = todayWeekday,
                    onCourseClick = { selectedCourse = it },
                    onOverlapClick = { overlappingSlotCourses = it },
                    onOpenTermPicker = { showTermPicker = true },
                    onEvent = viewModel::onEvent,
                )
            }
        }
    }

    selectedCourse?.let { course ->
        val slot = remember(course, currentMonth) {
            UjsClassSchedule.slotForCourse(course.firstPeriod, course.periodCount, course.room, currentMonth)
        }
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
                val periodText = formatPeriodLabel(course.weekday, course.firstPeriod, course.periodCount)
                val clockText = slot?.let { "（${it.startText}–${it.endText}）" }.orEmpty()
                Text(
                    text = "时间：$periodText$clockText",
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

    overlappingSlotCourses?.let { slotCourses ->
        ModalBottomSheet(
            onDismissRequest = { overlappingSlotCourses = null },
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
                    text = "该时段有多门课程（${slotCourses.size}）",
                    style = MaterialTheme.typography.titleMedium.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                HorizontalDivider(modifier = Modifier.padding(vertical = UjsSpacing.xs))
                slotCourses.forEach { course ->
                    val slot = UjsClassSchedule.slotForCourse(
                        course.firstPeriod,
                        course.periodCount,
                        course.room,
                        currentMonth,
                    )
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = UjsRadius.cardShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = UjsTouchTarget.minimum)
                            .clickable {
                                overlappingSlotCourses = null
                                selectedCourse = course
                            },
                    ) {
                        Column(
                            modifier = Modifier.padding(UjsSpacing.md),
                            verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                        ) {
                            Text(
                                text = course.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = listOfNotNull(
                                    course.room.ifBlank { "地点待定" },
                                    slot?.let { "${it.startText}–${it.endText}" },
                                    course.weeksLabel.takeIf { it.isNotBlank() },
                                ).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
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
    currentMonth: Int,
    todayWeekday: Int,
    onCourseClick: (CourseBlockSummary) -> Unit,
    onOverlapClick: (List<CourseBlockSummary>) -> Unit,
    onOpenTermPicker: () -> Unit,
    onEvent: (AcademicUiEvent) -> Unit,
) {
    val tabs = listOf(
        AcademicTab.TIMETABLE to "课表",
        AcademicTab.GRADES to "成绩",
        AcademicTab.EXAMS to "考试",
    )
    var isGridView by rememberSaveable { mutableStateOf(true) }
    val todayWindow = remember(content.courses, content.selectedWeek) {
        UjsClassSchedule.todayCourseWindow(content.courses, content.selectedWeek)
    }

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
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (content.activeTab == AcademicTab.TIMETABLE) {
                    IconButton(
                        onClick = { isGridView = !isGridView },
                        modifier = Modifier.defaultMinSize(
                            minWidth = UjsTouchTarget.minimum,
                            minHeight = UjsTouchTarget.minimum,
                        ),
                    ) {
                        Icon(
                            painter = painterResource(
                                if (isGridView) R.drawable.ic_view_list else R.drawable.ic_grid_view,
                            ),
                            contentDescription = stringResource(R.string.cd_toggle_timetable_view),
                        )
                    }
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
        }

        if (content.activeTab == AcademicTab.TIMETABLE && todayWindow != null) {
            val matchedCourse = remember(todayWindow, content.courses) {
                content.courses.firstOrNull { it.courseId == todayWindow.courseId }
            }
            val slot = remember(matchedCourse, currentMonth) {
                matchedCourse?.let {
                    UjsClassSchedule.slotForCourse(it.firstPeriod, it.periodCount, it.room, currentMonth)
                }
            }
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                shape = UjsRadius.cardShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.xs)
                    .defaultMinSize(minHeight = UjsTouchTarget.minimum)
                    .clickable(enabled = matchedCourse != null) {
                        matchedCourse?.let(onCourseClick)
                    },
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = buildString {
                            append(if (todayWindow.isOngoing) "正在上课 · " else "今日下节 · ")
                            append(todayWindow.title)
                        },
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    slot?.let {
                        Text(
                            text = if (todayWindow.isOngoing) "${it.endText} 下课" else "${it.startText} 开始",
                            style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                            modifier = Modifier.padding(start = UjsSpacing.sm),
                        )
                    }
                }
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
                val visibleCourses = remember(content.courses, content.selectedWeek) {
                    content.courses.filter {
                        it.weeks.isEmpty() || content.selectedWeek in it.weeks
                    }
                }
                if (visibleCourses.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        UjsEmptyStateView(
                            iconRes = R.drawable.ic_calendar_today,
                            title = "第 ${content.selectedWeek} 周暂无课程",
                            description = "可切换其他周次查看完整课表，或点击刷新同步最新排课。",
                            actionLabel = "回到第 1 周",
                            onAction = { onEvent(AcademicUiEvent.JumpToToday) },
                        )
                    }
                } else if (isGridView) {
                    TimetableGridPane(
                        visibleCourses = visibleCourses,
                        todayWeekday = todayWeekday,
                        currentMonth = currentMonth,
                        onCourseClick = onCourseClick,
                        onOverlapClick = onOverlapClick,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                    )
                } else {
                    TimetableListPane(
                        visibleCourses = visibleCourses,
                        currentMonth = currentMonth,
                        onCourseClick = onCourseClick,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                    )
                }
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
private fun TimetableGridPane(
    visibleCourses: List<CourseBlockSummary>,
    todayWeekday: Int,
    currentMonth: Int,
    onCourseClick: (CourseBlockSummary) -> Unit,
    onOverlapClick: (List<CourseBlockSummary>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tones = LocalUjsSemanticColors.current.courseTones
    val showWeekend = remember(visibleCourses) { visibleCourses.any { it.weekday in 6..7 } }
    val weekdays = remember(showWeekend) { if (showWeekend) (1..7).toList() else (1..5).toList() }
    val periodHeight = UjsSpacing.xxxl * 2
    val gutterWidth = UjsTouchTarget.minimum
    val gridScrollState = rememberScrollState()
    val slotsByDay = remember(visibleCourses, weekdays) {
        weekdays.associateWith { day ->
            groupOverlappingCourses(visibleCourses.filter { it.weekday == day })
        }
    }

    Column(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = UjsSpacing.sm, vertical = UjsSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "节次",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.width(gutterWidth),
            )
            weekdays.forEach { day ->
                val isToday = day == todayWeekday
                Surface(
                    color = if (isToday) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                    } else {
                        Color.Transparent
                    },
                    shape = UjsRadius.smallShape,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        text = "周${weekdayLabel(day)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (isToday) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(vertical = UjsSpacing.xs),
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(gridScrollState)
                .padding(horizontal = UjsSpacing.sm, vertical = UjsSpacing.xs),
        ) {
            Column(modifier = Modifier.width(gutterWidth)) {
                for (period in 1..11) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(periodHeight),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            text = "$period",
                            style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = UjsClassSchedule.periodStartLabel(period, currentMonth),
                            style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            weekdays.forEach { day ->
                val isToday = day == todayWeekday
                val daySlots = slotsByDay[day].orEmpty()
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(periodHeight * 11)
                        .background(
                            if (isToday) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.14f)
                            } else {
                                Color.Transparent
                            },
                        ),
                ) {
                    for (idx in 0 until 11) {
                        HorizontalDivider(
                            modifier = Modifier.offset(y = periodHeight * idx),
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                        )
                    }

                    daySlots.forEach { slot ->
                        val primary = slot.courses.first()
                        val tone = tones[courseToneIndex(primary.title, tones.size)]
                        val span = (slot.lastPeriod - slot.firstPeriod + 1).coerceAtLeast(1)
                        val topOffset = periodHeight * (slot.firstPeriod - 1)

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .offset(y = topOffset)
                                .height(periodHeight * span)
                                .padding(start = UjsSpacing.xs, bottom = UjsSpacing.xs),
                        ) {
                            Surface(
                                color = tone.container,
                                contentColor = tone.onContainer,
                                shape = UjsRadius.smallShape,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clickable {
                                        if (slot.courses.size == 1) {
                                            onCourseClick(primary)
                                        } else {
                                            onOverlapClick(slot.courses)
                                        }
                                    },
                            ) {
                                Box(modifier = Modifier.fillMaxSize().padding(UjsSpacing.xs)) {
                                    Column(
                                        verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                                    ) {
                                        Text(
                                            text = primary.title,
                                            style = MaterialTheme.typography.labelSmall,
                                            maxLines = if (span >= 2) 3 else 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (primary.room.isNotBlank()) {
                                            Text(
                                                text = primary.room,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = tone.onContainer.copy(alpha = 0.8f),
                                                maxLines = if (span >= 2) 2 else 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                    if (slot.courses.size > 1) {
                                        Surface(
                                            color = tone.onContainer.copy(alpha = 0.16f),
                                            shape = UjsRadius.smallShape,
                                            modifier = Modifier.align(Alignment.BottomEnd),
                                        ) {
                                            Text(
                                                text = "+${slot.courses.size - 1}",
                                                style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                                                modifier = Modifier.padding(horizontal = UjsSpacing.xs),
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
    }
}

@Composable
private fun TimetableListPane(
    visibleCourses: List<CourseBlockSummary>,
    currentMonth: Int,
    onCourseClick: (CourseBlockSummary) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tones = LocalUjsSemanticColors.current.courseTones

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(UjsSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        itemsIndexed(
            items = visibleCourses,
            key = { index, item -> "${item.courseId}-${item.weekday}-${item.firstPeriod}-$index" },
        ) { _, course ->
            val tone = tones[courseToneIndex(course.title, tones.size)]
            val slot = UjsClassSchedule.slotForCourse(
                course.firstPeriod,
                course.periodCount,
                course.room,
                currentMonth,
            )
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
                            modifier = Modifier.weight(1f),
                        )
                        val periodRange = formatPeriodLabel(course.weekday, course.firstPeriod, course.periodCount)
                        val clock = slot?.let { " · ${it.startText}–${it.endText}" }.orEmpty()
                        Text(
                            text = "$periodRange$clock",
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

private fun groupOverlappingCourses(courses: List<CourseBlockSummary>): List<CourseGridSlot> {
    val valid = courses
        .filter { it.firstPeriod in 1..11 && it.periodCount >= 1 }
        .sortedWith(compareBy<CourseBlockSummary> { it.firstPeriod }.thenBy { it.periodCount })
    if (valid.isEmpty()) return emptyList()

    val result = mutableListOf<CourseGridSlot>()
    var currentStart = valid.first().firstPeriod
    var currentEnd = (currentStart + valid.first().periodCount - 1).coerceAtMost(11)
    var bucket = mutableListOf(valid.first())

    for (course in valid.drop(1)) {
        val cStart = course.firstPeriod
        val cEnd = (cStart + course.periodCount - 1).coerceAtMost(11)
        if (cStart <= currentEnd) {
            bucket.add(course)
            if (cEnd > currentEnd) currentEnd = cEnd
        } else {
            result.add(CourseGridSlot(currentStart, currentEnd, bucket))
            currentStart = cStart
            currentEnd = cEnd
            bucket = mutableListOf(course)
        }
    }
    result.add(CourseGridSlot(currentStart, currentEnd, bucket))
    return result
}

private fun courseToneIndex(title: String, size: Int): Int {
    if (size <= 0) return 0
    val hash = title.fold(0) { acc, ch -> acc * 31 + ch.code }
    return (hash and 0x7fffffff) % size
}

private fun formatPeriodLabel(weekday: Int, firstPeriod: Int, periodCount: Int): String =
    if (periodCount <= 1) {
        "周${weekdayLabel(weekday)} · 第${firstPeriod}节"
    } else {
        "周${weekdayLabel(weekday)} · 第${firstPeriod}-${firstPeriod + periodCount - 1}节"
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
