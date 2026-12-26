package com.ujsbox.app.ui.academic.timetable

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import com.ujsbox.app.R
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.feature.academic.AcademicTab
import com.ujsbox.feature.academic.AcademicUiEvent
import com.ujsbox.feature.academic.AcademicUiState
import com.ujsbox.feature.academic.CalendarSource
import com.ujsbox.feature.academic.CalendarWeekStatus
import com.ujsbox.feature.academic.RenderedCourseItem
import com.ujsbox.feature.academic.TermCalendarConfig
import com.ujsbox.feature.academic.TimetableWeekProjector
import com.ujsbox.feature.academic.TodaySchedulePhase
import com.ujsbox.feature.academic.UjsAcademicCalendar
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlin.math.abs
import com.ujsbox.app.ui.academic.components.*
import com.ujsbox.app.ui.academic.editors.*
import com.ujsbox.app.ui.academic.grades.*
import com.ujsbox.app.ui.academic.reminders.*
import com.ujsbox.app.ui.academic.share.*

@Composable
internal fun AcademicContent(
    content: AcademicUiState.Content,
    nowEpochSeconds: Long,
    currentMinuteOfDay: Int,
    onItemClick: (RenderedCourseItem) -> Unit,
    onOverlapClick: (List<RenderedCourseItem>) -> Unit,
    onOpenWeekPicker: () -> Unit,
    onOpenGradesScopePicker: () -> Unit,
    onOpenGradesControls: () -> Unit,
    onOpenGradeWatch: () -> Unit,
    isGradesSearchOpen: Boolean,
    onToggleGradesSearch: () -> Unit,
    onOpenAddCustomCourse: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenAuthSheet: () -> Unit,
    onOpenEvaluationPortal: (() -> Unit)? = null,
    onEvent: (AcademicUiEvent) -> Unit,
) {
    val tabs = remember {
        listOf(
            AcademicTab.TIMETABLE to "课表",
            AcademicTab.GRADES to "成绩",
            AcademicTab.EXAMS to "考试",
        )
    }
    var isGridView by rememberSaveable { mutableStateOf(true) }

    val derivedCalendarConfig = remember(content.selectedTerm, content.calendarState, content.effectiveHolidaySwaps) {
        val cal = content.calendarState
        if (cal != null) {
            TermCalendarConfig(
                termKey = UjsAcademicCalendar.termKeyFor(content.selectedTerm),
                firstMondayIso = cal.firstMondayIso,
                totalWeeks = cal.totalWeeks,
                source = cal.source,
                holidaySwaps = content.effectiveHolidaySwaps,
            )
        } else {
            UjsAcademicCalendar.defaultConfigFor(content.selectedTerm)
        }
    }

    val homeWeek = remember(content.currentRealWeek, content.calendarState) {
        content.currentRealWeek ?: when (val status = content.calendarState?.status) {
            is CalendarWeekStatus.BeforeTerm -> 1
            is CalendarWeekStatus.InTerm -> status.week
            is CalendarWeekStatus.AfterTerm -> status.lastWeek
            null -> 1
        }
    }
    Column(modifier = Modifier.fillMaxSize()) {
        SingleChoiceSegmentedButtonRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.xs),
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

        if (content.activeTab == AcademicTab.GRADES) {
            GradesHeaderBar(
                gradesState = content.gradesState,
                isSearchOpen = isGradesSearchOpen,
                onOpenScopePicker = onOpenGradesScopePicker,
                onOpenGradeWatch = onOpenGradeWatch,
                onToggleCustomGpaMode = {
                    onEvent(AcademicUiEvent.SetCustomGpaMode(!content.gradesState.isCustomGpaMode))
                },
                onToggleSearch = onToggleGradesSearch,
                onOpenControls = onOpenGradesControls,
                onRefreshGrades = { onEvent(AcademicUiEvent.RefreshGrades) },
            )
        } else {
            val timetable = content.activeTab == AcademicTab.TIMETABLE
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    onClick = onOpenWeekPicker,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Row(Modifier.padding(horizontal = UjsSpacing.md), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            val term = content.termLabel.ifBlank { content.selectedTerm.displayLabel }
                            val sync = when {
                                content.isRefreshing -> "同步中"
                                content.isOfflineCached -> "本地课表"
                                else -> null
                            }
                            Text(
                                if (timetable) "第 ${content.selectedWeek} 周" else term,
                                style = MaterialTheme.typography.titleSmall.tabularNumbers(),
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                listOfNotNull(sync, if (timetable) term else "${content.exams.size} 场考试").joinToString(" · "),
                                style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Icon(painterResource(R.drawable.ic_expand_more), stringResource(R.string.cd_week_picker), Modifier.size(UjsSpacing.xl))
                    }
                }
                if (timetable) {
                    IconButton(onClick = onOpenAddCustomCourse, modifier = Modifier.size(UjsTouchTarget.minimum)) {
                        Icon(painterResource(R.drawable.ic_add), stringResource(R.string.cd_add_custom_course))
                    }
                    IconButton(onClick = { isGridView = !isGridView }, modifier = Modifier.size(UjsTouchTarget.minimum)) {
                        Icon(painterResource(if (isGridView) R.drawable.ic_view_list else R.drawable.ic_grid_view),
                            stringResource(R.string.cd_toggle_timetable_view))
                    }
                    IconButton(onClick = onOpenSettings, modifier = Modifier.size(UjsTouchTarget.minimum)) {
                        Icon(painterResource(R.drawable.ic_tune), stringResource(R.string.cd_timetable_settings))
                    }
                }
                IconButton(
                    onClick = { onEvent(AcademicUiEvent.Refresh) },
                    enabled = !content.isRefreshing,
                    modifier = Modifier.size(UjsTouchTarget.minimum),
                ) {
                    if (content.isRefreshing) {
                        CircularProgressIndicator(Modifier.size(UjsSpacing.xl), strokeWidth = UjsSpacing.xs / 2)
                    } else {
                        Icon(painterResource(R.drawable.ic_refresh), stringResource(R.string.cd_refresh))
                    }
                }
            }
        }

        val todaySummary = content.todaySummary
        if (content.activeTab == AcademicTab.TIMETABLE && todaySummary != null) {
            TodayContextBanner(
                summary = todaySummary,
                onItemClick = onItemClick,
            )
        }

        val noticeText = content.inlineNotice?.takeIf { it.isNotBlank() }
        val syncTimeLabel = remember(content.cachedAtEpochMillis) {
            formatCachedSyncTimestamp(content.cachedAtEpochMillis)
        }
        val showFallbackCalHint = content.activeTab == AcademicTab.TIMETABLE &&
            !content.needsReauth &&
            noticeText == null &&
            content.calendarState?.source == CalendarSource.ESTIMATED_FALLBACK

        if (content.needsReauth) {
            val reauthCopy = buildString {
                append(noticeText ?: "校内认证已过期，当前显示本地保存内容")
                if (syncTimeLabel != null) {
                    append("（")
                    append(syncTimeLabel)
                    append("同步）")
                }
            }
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
                        .padding(start = UjsSpacing.md, end = UjsSpacing.xs, top = UjsSpacing.xs, bottom = UjsSpacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                ) {
                    Text(
                        text = reauthCopy,
                        style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = onOpenAuthSheet,
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text("去登录")
                    }
                }
            }
        } else if (noticeText != null && content.activeTab != AcademicTab.GRADES) {
            val noticeCopy = if (content.isOfflineCached && syncTimeLabel != null) {
                "$noticeText（${syncTimeLabel}同步）"
            } else {
                noticeText
            }
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = UjsRadius.cardShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.xs),
            ) {
                Text(
                    text = noticeCopy,
                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = UjsSpacing.md, vertical = UjsSpacing.sm),
                )
            }
        } else if (showFallbackCalHint) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = UjsRadius.cardShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.xs)
                    .clickable(onClick = onOpenWeekPicker),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = UjsSpacing.md, vertical = UjsSpacing.xs),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "当前学期开学日期为自动估算，点击可 1 秒校准本周",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "去校准",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }

        when (content.activeTab) {
            AcademicTab.TIMETABLE -> {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                ) {
                    if (isGridView) {
                        val pagerState = rememberPagerState(
                            initialPage = (content.selectedWeek - 1).coerceIn(0, 29),
                            pageCount = { 30 },
                        )
                        val latestSelectedWeek by rememberUpdatedState(content.selectedWeek)
                        LaunchedEffect(content.selectedWeek) {
                            val targetPage = (content.selectedWeek - 1).coerceIn(0, 29)
                            if (pagerState.currentPage != targetPage) {
                                if (abs(pagerState.currentPage - targetPage) <= 2) {
                                    pagerState.animateScrollToPage(targetPage)
                                } else {
                                    pagerState.scrollToPage(targetPage)
                                }
                            }
                        }
                        LaunchedEffect(pagerState) {
                            snapshotFlow { pagerState.settledPage }
                                .distinctUntilChanged()
                                .drop(1)
                                .collect { settled ->
                                    val settledWeek = settled + 1
                                    if (settledWeek != latestSelectedWeek) {
                                        onEvent(AcademicUiEvent.SelectWeek(settledWeek))
                                    }
                                }
                        }

                        HorizontalPager(
                            state = pagerState,
                            modifier = Modifier.fillMaxSize(),
                        ) { page ->
                            val pageWeek = page + 1
                            val rendered = remember(
                                pageWeek,
                                content.selectedWeek,
                                content.renderedWeek,
                                content.courses,
                                derivedCalendarConfig,
                                content.displayPrefs,
                                content.overlay,
                                content.exams,
                                nowEpochSeconds,
                            ) {
                                val preRendered = content.renderedWeek
                                if (pageWeek == content.selectedWeek && preRendered != null) {
                                    preRendered
                                } else {
                                    TimetableWeekProjector.project(
                                        courses = content.courses,
                                        termConfig = derivedCalendarConfig,
                                        selectedWeek = pageWeek,
                                        displayPrefs = content.displayPrefs,
                                        nowEpochSeconds = nowEpochSeconds,
                                        overlay = content.overlay,
                                        exams = content.exams,
                                    )
                                }
                            }
                            TimetableGridPage(
                                rendered = rendered,
                                displayPrefs = content.displayPrefs,
                                ongoingItem = content.todaySummary
                                    ?.takeIf { it.phase == TodaySchedulePhase.ONGOING }
                                    ?.renderedItem,
                                currentMinuteOfDay = currentMinuteOfDay,
                                homeWeek = homeWeek,
                                onItemClick = onItemClick,
                                onOverlapClick = onOverlapClick,
                                onJumpToday = { onEvent(AcademicUiEvent.JumpToToday) },
                            )
                        }
                    } else {
                        val rendered = content.renderedWeek ?: remember(
                            content.courses,
                            derivedCalendarConfig,
                            content.selectedWeek,
                            content.displayPrefs,
                            content.overlay,
                            content.exams,
                            nowEpochSeconds,
                        ) {
                            TimetableWeekProjector.project(
                                courses = content.courses,
                                termConfig = derivedCalendarConfig,
                                selectedWeek = content.selectedWeek,
                                displayPrefs = content.displayPrefs,
                                nowEpochSeconds = nowEpochSeconds,
                                overlay = content.overlay,
                                exams = content.exams,
                            )
                        }
                        TimetableListPane(
                            rendered = rendered,
                            homeWeek = homeWeek,
                            onItemClick = onItemClick,
                            onJumpToday = { onEvent(AcademicUiEvent.JumpToToday) },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                WeekControlBar(
                    selectedWeek = content.selectedWeek,
                    homeWeek = homeWeek,
                    inTerm = content.currentRealWeek != null,
                    onOpenPicker = onOpenWeekPicker,
                    onEvent = onEvent,
                    modifier = Modifier.align(Alignment.CenterHorizontally).padding(vertical = UjsSpacing.xs),
                )
            }

            AcademicTab.GRADES -> GradesPane(
                gradesState = content.gradesState,
                isSearchOpen = isGradesSearchOpen,
                onOpenControls = onOpenGradesControls,
                onOpenGradeWatch = onOpenGradeWatch,
                onOpenAuthSheet = onOpenAuthSheet,
                onOpenEvaluationPortal = onOpenEvaluationPortal,
                onEvent = onEvent,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            )

            AcademicTab.EXAMS -> ExamsPane(
                exams = content.exams,
                nowEpochSeconds = nowEpochSeconds,
                onRefresh = { onEvent(AcademicUiEvent.Refresh) },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            )
        }
    }
}
