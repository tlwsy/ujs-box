package com.ujsbox.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ujsbox.app.BuildConfig
import com.ujsbox.app.R
import com.ujsbox.app.UjsBoxApplication
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsEmptyStateView
import com.ujsbox.app.design.UjsErrorStateView
import com.ujsbox.app.design.UjsLoadingSkeleton
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTimetableMetrics
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.UjsVpnConflictStateView
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.core.common.DomainError
import com.ujsbox.feature.academic.AcademicPreset
import com.ujsbox.feature.academic.AcademicTab
import com.ujsbox.feature.academic.AcademicTerm
import com.ujsbox.feature.academic.AcademicUiEvent
import com.ujsbox.feature.academic.AcademicUiState
import com.ujsbox.feature.academic.AcademicViewModel
import com.ujsbox.feature.academic.CalendarSource
import com.ujsbox.feature.academic.CalendarWeekStatus
import com.ujsbox.feature.academic.CourseBlockSummary
import com.ujsbox.feature.academic.CourseOverrideRule
import com.ujsbox.feature.academic.CourseSlotKind
import com.ujsbox.feature.academic.CustomCourseEntry
import com.ujsbox.feature.academic.ExamItem
import com.ujsbox.feature.academic.GpaAttemptPolicy
import com.ujsbox.feature.academic.GradeFilterPreset
import com.ujsbox.feature.academic.GradeSortMode
import com.ujsbox.feature.academic.RenderedCourseItem
import com.ujsbox.feature.academic.RenderedDayColumn
import com.ujsbox.feature.academic.RenderedGridSlot
import com.ujsbox.feature.academic.RenderedItemOrigin
import com.ujsbox.feature.academic.RenderedWeekTimetable
import com.ujsbox.feature.academic.TermCalendarConfig
import com.ujsbox.feature.academic.TimetableGridDensity
import com.ujsbox.feature.academic.TimetableOverlayStoreData
import com.ujsbox.feature.academic.TimetableWeekProjector
import com.ujsbox.feature.academic.TodaySchedulePhase
import com.ujsbox.feature.academic.TodayScheduleSummary
import com.ujsbox.feature.academic.UjsAcademicCalendar
import com.ujsbox.feature.academic.UjsClassSchedule
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs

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
    hasLocalCampusScope: Boolean = true,
    onOpenAuthSheet: () -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var selectedItem by remember { mutableStateOf<RenderedCourseItem?>(null) }
    var overlappingSlotItems by remember { mutableStateOf<List<RenderedCourseItem>?>(null) }
    var showWeekPicker by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showGradesScopePicker by remember { mutableStateOf(false) }
    var showGradesControls by remember { mutableStateOf(false) }
    var isGradesSearchOpen by rememberSaveable { mutableStateOf(false) }
    var showCustomCourseEditor by remember { mutableStateOf(false) }
    var editingCustomCourse by remember { mutableStateOf<CustomCourseEntry?>(null) }
    var singleWeekEditTarget by remember { mutableStateOf<Pair<RenderedCourseItem, Int>?>(null) }
    var styleEditTarget by remember { mutableStateOf<RenderedCourseItem?>(null) }
    var showHolidaySwaps by remember { mutableStateOf(false) }
    var ecosystemSheetTab by remember { mutableStateOf<AcademicEcosystemTab?>(null) }

    var nowEpochSeconds by remember { mutableLongStateOf(System.currentTimeMillis() / 1000L) }
    var currentMinuteOfDay by remember { mutableIntStateOf(UjsClassSchedule.currentShanghaiMinuteOfDay(nowEpochSeconds)) }
    val currentMonth = remember(nowEpochSeconds) { UjsClassSchedule.currentShanghaiMonth() }

    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000L)
            val now = System.currentTimeMillis() / 1000L
            nowEpochSeconds = now
            currentMinuteOfDay = UjsClassSchedule.currentShanghaiMinuteOfDay(now)
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        when (val current = state) {
            AcademicUiState.Loading -> UjsLoadingSkeleton()

            AcademicUiState.Empty -> Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (hasLocalCampusScope) {
                    UjsEmptyStateView(
                        iconRes = R.drawable.ic_calendar_today,
                        title = "当前学期暂无教务数据",
                        description = "可以刷新同步教务课表，或先手动添加课程与切换学年学期。",
                        actionLabel = "刷新教务数据",
                        onAction = { viewModel.onEvent(AcademicUiEvent.Refresh) },
                    )
                    OutlinedButton(
                        onClick = {
                            editingCustomCourse = null
                            showCustomCourseEditor = true
                        },
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text("手动添加日程")
                    }
                    OutlinedButton(
                        onClick = { showWeekPicker = true },
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text("切换学年学期")
                    }
                    OutlinedButton(
                        onClick = { viewModel.onEvent(AcademicUiEvent.SelectTab(AcademicTab.GRADES)) },
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text("查看本科成绩")
                    }
                } else {
                    UjsEmptyStateView(
                        iconRes = R.drawable.ic_calendar_today,
                        title = "尚未导入校内课表",
                        description = "登录江苏大学统一身份认证后可同步课表、成绩与考试；同步完成后支持离线直接查看。",
                        actionLabel = "登录统一身份认证",
                        onAction = onOpenAuthSheet,
                    )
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

            is AcademicUiState.Error -> if (current.error is DomainError.AuthExpired) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    UjsErrorStateView(
                        error = current.error,
                        onRetry = onOpenAuthSheet,
                        retryLabel = "去登录统一身份认证",
                    )
                    OutlinedButton(
                        onClick = { viewModel.onEvent(AcademicUiEvent.Refresh) },
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text("重试同步")
                    }
                }
            } else {
                UjsErrorStateView(
                    error = current.error,
                    onRetry = { viewModel.onEvent(AcademicUiEvent.Refresh) },
                )
            }

            is AcademicUiState.VpnConflict -> UjsVpnConflictStateView(
                error = current.error,
                onRetry = { viewModel.onEvent(AcademicUiEvent.RetryAfterVpnConflict) },
                onIgnoreAndContinue = { viewModel.onEvent(AcademicUiEvent.IgnoreVpnConflictAndRetry) },
            )

            is AcademicUiState.Content -> {
                AcademicContent(
                    content = current,
                    nowEpochSeconds = nowEpochSeconds,
                    currentMinuteOfDay = currentMinuteOfDay,
                    onItemClick = { selectedItem = it },
                    onOverlapClick = { overlappingSlotItems = it },
                    onOpenWeekPicker = { showWeekPicker = true },
                    onOpenGradesScopePicker = { showGradesScopePicker = true },
                    onOpenGradesControls = { showGradesControls = true },
                    isGradesSearchOpen = isGradesSearchOpen,
                    onToggleGradesSearch = {
                        if (isGradesSearchOpen) {
                            viewModel.onEvent(AcademicUiEvent.SetGradeSearchQuery(""))
                        }
                        isGradesSearchOpen = !isGradesSearchOpen
                    },
                    onOpenAddCustomCourse = {
                        editingCustomCourse = null
                        showCustomCourseEditor = true
                    },
                    onOpenSettings = { showSettings = true },
                    onOpenAuthSheet = onOpenAuthSheet,
                    onEvent = viewModel::onEvent,
                )
            }
        }
    }

    val contentState = state as? AcademicUiState.Content
    val activeTermConfig = remember(contentState?.selectedTerm, contentState?.calendarState, contentState?.effectiveHolidaySwaps) {
        val selectedTerm = contentState?.selectedTerm ?: AcademicTermOptions.first()
        val cal = contentState?.calendarState
        if (cal != null) {
            TermCalendarConfig(
                termKey = UjsAcademicCalendar.termKeyFor(selectedTerm),
                firstMondayIso = cal.firstMondayIso,
                totalWeeks = cal.totalWeeks,
                source = cal.source,
                holidaySwaps = contentState.effectiveHolidaySwaps,
            )
        } else {
            UjsAcademicCalendar.defaultConfigFor(selectedTerm)
        }
    }

    selectedItem?.let { item ->
        val overlay = contentState?.overlay ?: TimetableOverlayStoreData()
        CourseDetailSheet(
            item = item,
            selectedWeek = contentState?.selectedWeek ?: 1,
            allCourses = contentState?.courses.orEmpty(),
            overlay = overlay,
            currentMonth = currentMonth,
            onOpenSingleWeekOverride = { target, week ->
                selectedItem = null
                singleWeekEditTarget = target to week
            },
            onOpenStyleOverride = { target ->
                selectedItem = null
                styleEditTarget = target
            },
            onQuickUndoCancel = { target, week ->
                val key = target.targetCourseKey
                if (key != null) {
                    val weekRule = overlay.courseOverrides.firstOrNull {
                        it.targetCourseKey == key && it.applyWeek == week
                    }
                    val wholeRule = overlay.courseOverrides.firstOrNull {
                        it.targetCourseKey == key && it.applyWeek == null
                    }
                    if (weekRule?.isCancelled == true) {
                        viewModel.onEvent(AcademicUiEvent.UpsertCourseOverride(weekRule.copy(isCancelled = false)))
                    }
                    if (wholeRule?.isCancelled == true) {
                        viewModel.onEvent(AcademicUiEvent.UpsertCourseOverride(wholeRule.copy(isCancelled = false)))
                    }
                }
                selectedItem = null
            },
            onClearAllOverrides = { key ->
                viewModel.onEvent(AcademicUiEvent.ClearCourseOverride(targetCourseKey = key, clearAllWeeks = true))
                selectedItem = null
            },
            onEditCustomCourse = { entry ->
                selectedItem = null
                editingCustomCourse = entry
                showCustomCourseEditor = true
            },
            onDeleteCustomCourse = { id ->
                viewModel.onEvent(AcademicUiEvent.DeleteCustomCourse(id))
                selectedItem = null
            },
            onDismiss = { selectedItem = null },
        )
    }

    overlappingSlotItems?.let { items ->
        OverlappingCoursesSheet(
            items = items,
            onSelect = { chosen ->
                overlappingSlotItems = null
                selectedItem = chosen
            },
            onDismiss = { overlappingSlotItems = null },
        )
    }

    if (showWeekPicker) {
        WeekPickerAndCalendarSheet(
            selectedWeek = contentState?.selectedWeek ?: 1,
            currentRealWeek = contentState?.currentRealWeek,
            calendarState = contentState?.calendarState,
            selectedTerm = contentState?.selectedTerm ?: AcademicTermOptions.first(),
            termOptions = AcademicTermOptions,
            onSelectWeek = { viewModel.onEvent(AcademicUiEvent.SelectWeek(it)) },
            onJumpToday = { viewModel.onEvent(AcademicUiEvent.JumpToToday) },
            onSelectTerm = { term ->
                viewModel.onEvent(AcademicUiEvent.SelectTerm(term.academicYear, term.semesterCode))
            },
            onCalibrateCurrentWeek = { viewModel.onEvent(AcademicUiEvent.CalibrateCurrentWeek(it)) },
            onSetStartMonday = { viewModel.onEvent(AcademicUiEvent.SetSemesterStartDate(it)) },
            onResetCalendar = { viewModel.onEvent(AcademicUiEvent.ResetCalendarCalibration) },
            onDismiss = { showWeekPicker = false },
        )
    }

    if (showGradesScopePicker && contentState != null) {
        GradesScopePickerSheet(
            selectedScope = contentState.gradesState.selectedScope,
            availableScopes = contentState.gradesState.availableScopes,
            onSelectScope = { viewModel.onEvent(AcademicUiEvent.SelectGradesScope(it)) },
            onDismiss = { showGradesScopePicker = false },
        )
    }

    if (showGradesControls && contentState != null) {
        val gs = contentState.gradesState
        GradesControlSheet(
            attemptPolicy = gs.attemptPolicy,
            filterPreset = gs.filterPreset,
            sortMode = gs.sortMode,
            onSelectAttemptPolicy = { viewModel.onEvent(AcademicUiEvent.SetGpaAttemptPolicy(it)) },
            onSelectFilterPreset = { viewModel.onEvent(AcademicUiEvent.SetGradeFilterPreset(it)) },
            onSelectSortMode = { viewModel.onEvent(AcademicUiEvent.SetGradeSortMode(it)) },
            onResetAll = {
                viewModel.onEvent(AcademicUiEvent.SetGpaAttemptPolicy(GpaAttemptPolicy.FIRST_ATTEMPT))
                viewModel.onEvent(AcademicUiEvent.SetGradeFilterPreset(GradeFilterPreset.ALL))
                viewModel.onEvent(AcademicUiEvent.SetGradeSortMode(GradeSortMode.TERM_DESC))
            },
            onDismiss = { showGradesControls = false },
        )
    }

    if (showSettings && contentState != null) {
        val alarms = (LocalContext.current.applicationContext as UjsBoxApplication).academicAlarms
        val reminderPlan by viewModel.reminderPlan.collectAsStateWithLifecycle()
        TimetableSettingsSheet(
            prefs = contentState.displayPrefs,
            reminderSettings = contentState.reminderSettings,
            scheduledAlertCount = if (reminderPlan.ready) reminderPlan.alerts.size else null,
            effectiveHolidaySwapCount = contentState.effectiveHolidaySwaps.size,
            friendCount = contentState.friendTimetables.size,
            alarms = alarms,
            onUpdatePrefs = { viewModel.onEvent(AcademicUiEvent.UpdateDisplayPrefs(it)) },
            onToggleExamOverlay = { viewModel.onEvent(AcademicUiEvent.ToggleExamOverlay(it)) },
            onOpenHolidaySwaps = {
                showSettings = false
                showHolidaySwaps = true
            },
            onOpenCalendarExport = {
                showSettings = false
                ecosystemSheetTab = AcademicEcosystemTab.CALENDAR
            },
            onOpenShareAndCompare = {
                showSettings = false
                ecosystemSheetTab = if (contentState.friendTimetables.isNotEmpty()) {
                    AcademicEcosystemTab.COMPARE
                } else {
                    AcademicEcosystemTab.SHARE
                }
            },
            onUpdateReminderSettings = { viewModel.onEvent(AcademicUiEvent.UpdateReminderSettings(it)) },
            onRetryReminders = {
                val plan = viewModel.reminderPlan.value
                if (plan.ready) alarms.retry(plan)
            },
            onDismiss = { showSettings = false },
        )
    }

    if (showCustomCourseEditor) {
        CustomCourseEditorSheet(
            editingEntry = editingCustomCourse,
            defaultWeek = contentState?.selectedWeek ?: 1,
            courses = contentState?.courses.orEmpty(),
            overlay = contentState?.overlay ?: TimetableOverlayStoreData(),
            termConfig = activeTermConfig,
            currentMonth = currentMonth,
            onSave = { entry -> viewModel.onEvent(AcademicUiEvent.SaveCustomCourse(entry)) },
            onDelete = editingCustomCourse?.let { entry ->
                { viewModel.onEvent(AcademicUiEvent.DeleteCustomCourse(entry.id)) }
            },
            onDismiss = {
                showCustomCourseEditor = false
                editingCustomCourse = null
            },
        )
    }

    singleWeekEditTarget?.let { (targetItem, targetWeek) ->
        if (contentState != null) {
            SingleWeekOverrideSheet(
                item = targetItem,
                targetWeek = targetWeek,
                courses = contentState.courses,
                overlay = contentState.overlay,
                termConfig = activeTermConfig,
                currentMonth = currentMonth,
                onSave = { rule: CourseOverrideRule -> viewModel.onEvent(AcademicUiEvent.UpsertCourseOverride(rule)) },
                onClearWeek = { key, week ->
                    viewModel.onEvent(AcademicUiEvent.ClearCourseOverride(targetCourseKey = key, applyWeek = week))
                },
                onDismiss = { singleWeekEditTarget = null },
            )
        }
    }

    styleEditTarget?.let { targetItem ->
        if (contentState != null) {
            CourseStyleOverrideSheet(
                item = targetItem,
                overlay = contentState.overlay,
                onSave = { rule: CourseOverrideRule -> viewModel.onEvent(AcademicUiEvent.UpsertCourseOverride(rule)) },
                onClearWholeCourse = { key ->
                    viewModel.onEvent(AcademicUiEvent.ClearCourseOverride(targetCourseKey = key, applyWeek = null))
                },
                onDismiss = { styleEditTarget = null },
            )
        }
    }

    if (showHolidaySwaps && contentState != null) {
        HolidaySwapManagerSheet(
            effectiveSwaps = contentState.effectiveHolidaySwaps,
            customSwaps = contentState.overlay.customHolidaySwaps,
            onSaveSwap = { rule -> viewModel.onEvent(AcademicUiEvent.SaveHolidaySwap(rule)) },
            onDeleteSwap = { dateIso -> viewModel.onEvent(AcademicUiEvent.DeleteHolidaySwap(dateIso)) },
            onDismiss = { showHolidaySwaps = false },
        )
    }

    ecosystemSheetTab?.let { initialTab ->
        if (contentState != null) {
            AcademicEcosystemSheet(
                content = contentState,
                initialTab = initialTab,
                onImportFriend = { shareCode, nicknameOverride ->
                    viewModel.onEvent(AcademicUiEvent.ImportFriendTimetable(shareCode, nicknameOverride))
                },
                onRenameFriend = { id, nickname ->
                    viewModel.onEvent(AcademicUiEvent.RenameFriendTimetable(id, nickname))
                },
                onRemoveFriend = { id ->
                    viewModel.onEvent(AcademicUiEvent.RemoveFriendTimetable(id))
                },
                onDismiss = { ecosystemSheetTab = null },
            )
        }
    }
}

@Composable
private fun AcademicContent(
    content: AcademicUiState.Content,
    nowEpochSeconds: Long,
    currentMinuteOfDay: Int,
    onItemClick: (RenderedCourseItem) -> Unit,
    onOverlapClick: (List<RenderedCourseItem>) -> Unit,
    onOpenWeekPicker: () -> Unit,
    onOpenGradesScopePicker: () -> Unit,
    onOpenGradesControls: () -> Unit,
    isGradesSearchOpen: Boolean,
    onToggleGradesSearch: () -> Unit,
    onOpenAddCustomCourse: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenAuthSheet: () -> Unit,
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
    val isViewingHomeWeek = content.selectedWeek == homeWeek

    Column(modifier = Modifier.fillMaxSize()) {
        if (content.activeTab == AcademicTab.GRADES) {
            GradesHeaderBar(
                gradesState = content.gradesState,
                isSearchOpen = isGradesSearchOpen,
                onOpenScopePicker = onOpenGradesScopePicker,
                onToggleCustomGpaMode = {
                    onEvent(AcademicUiEvent.SetCustomGpaMode(!content.gradesState.isCustomGpaMode))
                },
                onToggleSearch = onToggleGradesSearch,
                onOpenControls = onOpenGradesControls,
                onRefreshGrades = { onEvent(AcademicUiEvent.RefreshGrades) },
            )
        } else {
            // Compact header bar: week/month/term selector on left + quick tools on right
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = UjsSpacing.md, vertical = UjsSpacing.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = UjsRadius.capsuleShape,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .defaultMinSize(minHeight = UjsTouchTarget.minimum)
                    .clickable(onClick = onOpenWeekPicker),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = UjsSpacing.md, vertical = UjsSpacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                        ) {
                            Text(
                                text = if (content.activeTab == AcademicTab.TIMETABLE) {
                                    "第 ${content.selectedWeek} 周"
                                } else {
                                    content.termLabel.ifBlank { content.selectedTerm.displayLabel }
                                },
                                style = MaterialTheme.typography.titleSmall.tabularNumbers(),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (content.activeTab == AcademicTab.TIMETABLE) {
                                val badgeText = when {
                                    content.currentRealWeek == content.selectedWeek -> "本周"
                                    content.currentRealWeek != null -> "非本周"
                                    else -> null
                                }
                                if (badgeText != null) {
                                    Surface(
                                        color = if (isViewingHomeWeek) {
                                            MaterialTheme.colorScheme.primaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.secondaryContainer
                                        },
                                        contentColor = if (isViewingHomeWeek) {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSecondaryContainer
                                        },
                                        shape = UjsRadius.smallShape,
                                    ) {
                                        Text(
                                            text = badgeText,
                                            style = MaterialTheme.typography.labelSmall,
                                            modifier = Modifier.padding(horizontal = UjsSpacing.xs),
                                        )
                                    }
                                }
                            }
                            if (content.isRefreshing || content.isOfflineCached) {
                                Surface(
                                    color = if (content.isRefreshing) {
                                        MaterialTheme.colorScheme.secondaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHighest
                                    },
                                    contentColor = if (content.isRefreshing) {
                                        MaterialTheme.colorScheme.onSecondaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    shape = UjsRadius.smallShape,
                                ) {
                                    Text(
                                        text = if (content.isRefreshing) "同步中" else "本地",
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = UjsSpacing.xs),
                                    )
                                }
                            }
                        }
                        if (content.activeTab == AcademicTab.TIMETABLE) {
                            val sub = listOfNotNull(
                                content.renderedWeek?.monthLabel,
                                content.termLabel.ifBlank { content.selectedTerm.displayLabel },
                            ).joinToString(" · ")
                            Text(
                                text = sub,
                                style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Icon(
                        painter = painterResource(R.drawable.ic_expand_more),
                        contentDescription = stringResource(R.string.cd_week_picker),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(UjsSpacing.xl),
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                if (content.activeTab == AcademicTab.TIMETABLE) {
                    IconButton(
                        onClick = onOpenAddCustomCourse,
                        modifier = Modifier.defaultMinSize(
                            minWidth = UjsTouchTarget.minimum,
                            minHeight = UjsTouchTarget.minimum,
                        ),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_add),
                            contentDescription = stringResource(R.string.cd_add_custom_course),
                        )
                    }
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
                    IconButton(
                        onClick = onOpenSettings,
                        modifier = Modifier.defaultMinSize(
                            minWidth = UjsTouchTarget.minimum,
                            minHeight = UjsTouchTarget.minimum,
                        ),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_tune),
                            contentDescription = stringResource(R.string.cd_timetable_settings),
                        )
                    }
                }
                IconButton(
                    onClick = { onEvent(AcademicUiEvent.Refresh) },
                    enabled = !content.isRefreshing,
                    modifier = Modifier.defaultMinSize(
                        minWidth = UjsTouchTarget.minimum,
                        minHeight = UjsTouchTarget.minimum,
                    ),
                ) {
                    if (content.isRefreshing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(UjsSpacing.lg),
                            strokeWidth = UjsSpacing.xs / 2,
                        )
                    } else {
                        Icon(
                            painter = painterResource(R.drawable.ic_refresh),
                            contentDescription = stringResource(R.string.cd_refresh),
                        )
                    }
                }
            }
        }
        }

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

                    // Single-hand floating return-to-today capsule: only visible when browsing away from current week.
                    androidx.compose.animation.AnimatedVisibility(
                        visible = !isViewingHomeWeek,
                        enter = fadeIn() + slideInVertically { it / 2 },
                        exit = fadeOut() + slideOutVertically { it / 2 },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = UjsSpacing.md),
                    ) {
                        FloatingWeekReturnCapsule(
                            selectedWeek = content.selectedWeek,
                            homeWeek = homeWeek,
                            hasRealWeek = content.currentRealWeek != null,
                            onPreviousWeek = { onEvent(AcademicUiEvent.SelectWeek((content.selectedWeek - 1).coerceAtLeast(1))) },
                            onJumpToday = { onEvent(AcademicUiEvent.JumpToToday) },
                            onNextWeek = { onEvent(AcademicUiEvent.SelectWeek((content.selectedWeek + 1).coerceAtMost(30))) },
                        )
                    }
                }
            }

            AcademicTab.GRADES -> GradesPane(
                gradesState = content.gradesState,
                isSearchOpen = isGradesSearchOpen,
                onOpenControls = onOpenGradesControls,
                onOpenAuthSheet = onOpenAuthSheet,
                onEvent = onEvent,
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
private fun TodayContextBanner(
    summary: TodayScheduleSummary,
    onItemClick: (RenderedCourseItem) -> Unit,
) {
    val semantic = LocalUjsSemanticColors.current
    val renderedItem = summary.renderedItem
    val course = summary.course
    if (summary.phase == TodaySchedulePhase.NO_CLASS_TODAY) return

    Surface(
        color = when {
            summary.isExam && summary.phase != TodaySchedulePhase.FINISHED -> semantic.examContainer
            summary.phase == TodaySchedulePhase.ONGOING -> MaterialTheme.colorScheme.primaryContainer
            summary.phase == TodaySchedulePhase.UPCOMING -> MaterialTheme.colorScheme.secondaryContainer
            else -> MaterialTheme.colorScheme.surfaceContainerLow
        },
        contentColor = when {
            summary.isExam && summary.phase != TodaySchedulePhase.FINISHED -> semantic.onExamContainer
            summary.phase == TodaySchedulePhase.ONGOING -> MaterialTheme.colorScheme.onPrimaryContainer
            summary.phase == TodaySchedulePhase.UPCOMING -> MaterialTheme.colorScheme.onSecondaryContainer
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        },
        shape = UjsRadius.cardShape,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.xs)
            .defaultMinSize(minHeight = UjsTouchTarget.minimum)
            .clickable(enabled = renderedItem != null) { renderedItem?.let(onItemClick) },
    ) {
        if (summary.phase == TodaySchedulePhase.FINISHED || course == null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = UjsSpacing.md, vertical = UjsSpacing.sm),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "今日 ${summary.totalCountToday} 项日程已全部结束",
                    style = MaterialTheme.typography.labelLarge.tabularNumbers(),
                )
                Text(
                    text = "好好休息",
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        } else {
            val isOngoing = summary.phase == TodaySchedulePhase.ONGOING
            val statusLabel = when {
                summary.isExam && isOngoing -> "正在考试"
                summary.isExam -> "今日考试"
                isOngoing -> "正在上课"
                else -> "下节"
            }
            val titleLabel = summary.displayTitle.ifBlank { course.title }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = UjsSpacing.md, vertical = UjsSpacing.sm),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                    ) {
                        Text(
                            text = statusLabel,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "· $titleLabel",
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (course.room.isNotBlank()) {
                            Text(
                                text = course.room,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                        modifier = Modifier.padding(start = UjsSpacing.sm),
                    ) {
                        summary.staggerBadge?.let { badge ->
                            Text(
                                text = badge,
                                style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        summary.clockSlot?.let { slot ->
                            Text(
                                text = when {
                                    summary.isExam && isOngoing -> "${slot.endText}结束"
                                    summary.isExam -> "${slot.startText}开考"
                                    isOngoing -> "${slot.endText}下课"
                                    else -> "${slot.startText}上课"
                                },
                                style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
                val transition = summary.transitionHint
                val secondaryHint = when {
                    !summary.note.isNullOrBlank() -> summary.note!!
                    transition != null && transition.isCrossBuilding -> "跨楼换乘：${transition.label}"
                    else -> null
                }
                if (secondaryHint != null) {
                    Text(
                        text = secondaryHint,
                        style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun TimetableGridPage(
    rendered: RenderedWeekTimetable,
    displayPrefs: com.ujsbox.feature.academic.TimetableDisplayPrefs,
    ongoingItem: RenderedCourseItem?,
    currentMinuteOfDay: Int,
    homeWeek: Int,
    onItemClick: (RenderedCourseItem) -> Unit,
    onOverlapClick: (List<RenderedCourseItem>) -> Unit,
    onJumpToday: () -> Unit,
) {
    val semantic = LocalUjsSemanticColors.current
    val rowHeight = when (displayPrefs.gridDensity) {
        TimetableGridDensity.COMPACT -> UjsTimetableMetrics.rowCompact
        TimetableGridDensity.STANDARD -> UjsTimetableMetrics.rowStandard
        TimetableGridDensity.COMFORTABLE -> UjsTimetableMetrics.rowComfortable
    }
    val gutterWidth = UjsTimetableMetrics.gutterWidth
    val visiblePeriods = rendered.visiblePeriodCount.coerceIn(8, 11)
    val gutterMonth = rendered.days.firstOrNull()?.header?.month ?: UjsClassSchedule.currentShanghaiMonth()
    val hasAnySlots = rendered.days.any { it.slots.isNotEmpty() }
    val gridScrollState = rememberScrollState()

    Column(modifier = Modifier.fillMaxSize()) {
        // Real-date weekday header row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = UjsSpacing.sm, vertical = UjsSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = rendered.monthLabel,
                style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.width(gutterWidth),
            )
            rendered.days.forEach { dayColumn ->
                val header = dayColumn.header
                val isToday = header.isToday
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = UjsSpacing.xs),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                ) {
                    Text(
                        text = "周${weekdayLabel(header.weekday)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isToday) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        fontWeight = if (isToday) FontWeight.SemiBold else FontWeight.Normal,
                    )
                    Surface(
                        color = if (isToday) MaterialTheme.colorScheme.primary else Color.Transparent,
                        contentColor = if (isToday) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        shape = CircleShape,
                    ) {
                        Text(
                            text = "${header.dayOfMonth}",
                            style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                            fontWeight = if (isToday) FontWeight.SemiBold else FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = UjsSpacing.sm, vertical = UjsSpacing.xs),
                        )
                    }
                    header.holidayBadge?.let { badge ->
                        Text(
                            text = badge,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (header.isDayOff) {
                                semantic.onWarningContainer
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

        if (!hasAnySlots) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                UjsEmptyStateView(
                    iconRes = R.drawable.ic_calendar_today,
                    title = "第 ${rendered.week} 周暂无排课",
                    description = "可左右滑动切换周次，或在设置中开启「显示非本周课程」查看整学期排课。",
                    actionLabel = if (rendered.week != homeWeek) "回到第 $homeWeek 周" else null,
                    onAction = if (rendered.week != homeWeek) onJumpToday else null,
                )
            }
            return
        }

        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(gridScrollState)
                .padding(horizontal = UjsSpacing.sm)
                .padding(bottom = UjsSpacing.xxxl * 2),
        ) {
            // Period gutter
            Column(modifier = Modifier.width(gutterWidth)) {
                for (period in 1..visiblePeriods) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(rowHeight),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            text = "$period",
                            style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = UjsClassSchedule.periodStartLabel(period, gutterMonth),
                            style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            // Day columns
            rendered.days.forEach { dayColumn ->
                TimetableDayColumn(
                    dayColumn = dayColumn,
                    visiblePeriods = visiblePeriods,
                    rowHeight = rowHeight,
                    showClockTime = displayPrefs.showClockTimeOnGrid,
                    ongoingItem = ongoingItem,
                    currentMinuteOfDay = currentMinuteOfDay,
                    onItemClick = onItemClick,
                    onOverlapClick = onOverlapClick,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun TimetableDayColumn(
    dayColumn: RenderedDayColumn,
    visiblePeriods: Int,
    rowHeight: Dp,
    showClockTime: Boolean,
    ongoingItem: RenderedCourseItem?,
    currentMinuteOfDay: Int,
    onItemClick: (RenderedCourseItem) -> Unit,
    onOverlapClick: (List<RenderedCourseItem>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantic = LocalUjsSemanticColors.current
    val tones = semantic.courseTones
    val isToday = dayColumn.header.isToday
    val timeIndicatorY = remember(isToday, currentMinuteOfDay, visiblePeriods, rowHeight, dayColumn.header.month) {
        if (!isToday) null else computeCurrentTimeOffsetY(currentMinuteOfDay, visiblePeriods, rowHeight, dayColumn.header.month)
    }

    Box(
        modifier = modifier
            .height(rowHeight * visiblePeriods)
            .background(
                if (isToday) {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.12f)
                } else {
                    Color.Transparent
                },
            ),
    ) {
        // Horizontal period dividers with stronger morning/afternoon/evening breaks
        for (idx in 0 until visiblePeriods) {
            val isSessionBreak = idx == 4 || idx == 8
            HorizontalDivider(
                modifier = Modifier.offset(y = rowHeight * idx),
                thickness = if (isSessionBreak) 1.dp else 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(
                    alpha = if (isSessionBreak) 0.65f else 0.30f,
                ),
            )
        }

        dayColumn.slots.forEach { slot ->
            val clampedLast = slot.lastPeriod.coerceAtMost(visiblePeriods)
            if (slot.firstPeriod <= visiblePeriods && clampedLast >= slot.firstPeriod) {
                val span = (clampedLast - slot.firstPeriod + 1).coerceAtLeast(1)
                val topOffset = rowHeight * (slot.firstPeriod - 1)
                val primary = slot.primary
                val isGhost = primary.kind == CourseSlotKind.GHOST
                val isCancelled = primary.kind == CourseSlotKind.CANCELLED
                val isExam = primary.kind == CourseSlotKind.EXAM
                val isOngoing = isToday &&
                    (primary.kind == CourseSlotKind.ACTIVE || isExam) &&
                    ongoingItem != null &&
                    primary.origin == ongoingItem.origin &&
                    primary.course.courseId == ongoingItem.course.courseId &&
                    primary.course.firstPeriod == ongoingItem.course.firstPeriod &&
                    primary.course.weekday == ongoingItem.course.weekday
                val tone = tones[primary.toneIndex.coerceIn(0, tones.lastIndex)]
                val containerColor = when {
                    isExam -> semantic.examContainer
                    isCancelled -> MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.56f)
                    isGhost -> MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.55f)
                    else -> tone.container
                }
                val contentColor = when {
                    isExam -> semantic.onExamContainer
                    isCancelled || isGhost -> MaterialTheme.colorScheme.onSurfaceVariant
                    else -> tone.onContainer
                }
                val ghostOutline = MaterialTheme.colorScheme.outlineVariant

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .offset(y = topOffset)
                        .height(rowHeight * span)
                        .padding(start = UjsSpacing.xs, bottom = UjsSpacing.xs)
                        .alpha(
                            when {
                                isCancelled -> 0.58f
                                isGhost -> 0.72f
                                primary.isPassedToday -> 0.62f
                                else -> 1f
                            },
                        ),
                ) {
                    Surface(
                        color = containerColor,
                        contentColor = contentColor,
                        border = when {
                            isOngoing -> BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
                            isExam -> BorderStroke(1.dp, semantic.onExamContainer.copy(alpha = 0.35f))
                            else -> null
                        },
                        shape = UjsRadius.smallShape,
                        modifier = Modifier
                            .fillMaxSize()
                            .then(
                                if (isGhost || isCancelled) {
                                    Modifier.drawBehind {
                                        drawRoundRect(
                                            color = ghostOutline,
                                            cornerRadius = CornerRadius(UjsRadius.small.toPx()),
                                            style = Stroke(
                                                width = 1.dp.toPx(),
                                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)),
                                            ),
                                        )
                                    }
                                } else {
                                    Modifier
                                },
                            )
                            .clickable {
                                if (slot.items.size == 1) {
                                    onItemClick(primary)
                                } else {
                                    onOverlapClick(slot.items)
                                }
                            },
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(UjsSpacing.xs),
                        ) {
                            Column(
                                modifier = Modifier.fillMaxSize(),
                                verticalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                                    val cellTitle = when {
                                        isExam -> "[考] ${primary.displayTitle}"
                                        isCancelled -> "[停] ${primary.displayTitle}"
                                        isGhost -> "[非本周] ${primary.displayTitle}"
                                        primary.isRescheduled -> "[调] ${primary.displayTitle}"
                                        else -> primary.displayTitle
                                    }
                                    Text(
                                        text = cellTitle,
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            textDecoration = if (isCancelled) {
                                                TextDecoration.LineThrough
                                            } else {
                                                TextDecoration.None
                                            },
                                        ),
                                        fontWeight = if (isGhost || isCancelled) FontWeight.Normal else FontWeight.SemiBold,
                                        maxLines = if (span >= 2) 3 else 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val secondaryLine = when {
                                        isExam -> listOfNotNull(
                                            primary.course.room.takeIf { it.isNotBlank() },
                                            primary.note?.takeIf { it.isNotBlank() },
                                        ).joinToString(" ")
                                        else -> primary.course.room
                                    }
                                    if (secondaryLine.isNotBlank()) {
                                        Text(
                                            text = secondaryLine,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = contentColor.copy(alpha = 0.84f),
                                            maxLines = if (span >= 2) 2 else 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }

                                if (showClockTime && primary.clockSlot != null && (span >= 2 || primary.staggerBadge != null || isExam)) {
                                    val timeLabel = buildString {
                                        append(primary.clockSlot!!.startText)
                                        primary.staggerBadge?.let { append(" "); append(it) }
                                    }
                                    Text(
                                        text = timeLabel,
                                        style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                                        fontWeight = if (primary.staggerBadge != null || isExam) FontWeight.SemiBold else FontWeight.Normal,
                                        color = contentColor.copy(alpha = 0.8f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Clip,
                                    )
                                }
                            }

                            if (slot.items.size > 1) {
                                Surface(
                                    color = if (isGhost || isCancelled) {
                                        MaterialTheme.colorScheme.surfaceContainerHigh
                                    } else {
                                        contentColor.copy(alpha = 0.16f)
                                    },
                                    shape = UjsRadius.smallShape,
                                    modifier = Modifier.align(Alignment.BottomEnd),
                                ) {
                                    Text(
                                        text = "+${slot.items.size - 1}",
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

        // Current time horizontal indicator line on today's column
        if (timeIndicatorY != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .offset(y = timeIndicatorY - UjsSpacing.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(UjsSpacing.sm)
                        .background(semantic.currentTimeIndicator, CircleShape),
                )
                HorizontalDivider(
                    thickness = 2.dp,
                    color = semantic.currentTimeIndicator,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun FloatingWeekReturnCapsule(
    selectedWeek: Int,
    homeWeek: Int,
    hasRealWeek: Boolean,
    onPreviousWeek: () -> Unit,
    onJumpToday: () -> Unit,
    onNextWeek: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        shape = UjsRadius.capsuleShape,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = UjsSpacing.xs, vertical = UjsSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
        ) {
            IconButton(
                onClick = onPreviousWeek,
                enabled = selectedWeek > 1,
                modifier = Modifier.defaultMinSize(
                    minWidth = UjsTouchTarget.minimum,
                    minHeight = UjsTouchTarget.minimum,
                ),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_chevron_left),
                    contentDescription = stringResource(R.string.cd_previous_week),
                )
            }

            FilledTonalButton(
                onClick = onJumpToday,
                shape = UjsRadius.capsuleShape,
                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text(
                    text = if (hasRealWeek) "回本周 · 第 $homeWeek 周" else "回第 $homeWeek 周",
                    style = MaterialTheme.typography.labelLarge.tabularNumbers(),
                )
            }

            IconButton(
                onClick = onNextWeek,
                enabled = selectedWeek < 30,
                modifier = Modifier.defaultMinSize(
                    minWidth = UjsTouchTarget.minimum,
                    minHeight = UjsTouchTarget.minimum,
                ),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_chevron_right),
                    contentDescription = stringResource(R.string.cd_next_week),
                )
            }
        }
    }
}

@Composable
private fun TimetableListPane(
    rendered: RenderedWeekTimetable,
    homeWeek: Int,
    onItemClick: (RenderedCourseItem) -> Unit,
    onJumpToday: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantic = LocalUjsSemanticColors.current
    val tones = semantic.courseTones
    val daysWithItems = remember(rendered) {
        rendered.days.mapNotNull { col ->
            val flat = col.slots.flatMap { it.items }
            if (flat.isEmpty()) null else col.header to flat
        }
    }

    if (daysWithItems.isEmpty()) {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            UjsEmptyStateView(
                iconRes = R.drawable.ic_calendar_today,
                title = "第 ${rendered.week} 周暂无排课",
                description = "点击顶部周次可快速跳转其他教学周，或在设置中显示非本周课程。",
                actionLabel = if (rendered.week != homeWeek) "回到第 $homeWeek 周" else null,
                onAction = if (rendered.week != homeWeek) onJumpToday else null,
            )
        }
        return
    }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(
            start = UjsSpacing.lg,
            end = UjsSpacing.lg,
            top = UjsSpacing.md,
            bottom = UjsSpacing.xxxl * 2,
        ),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        daysWithItems.forEach { (header, items) ->
            item(key = "header-${header.dateIso}") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = UjsSpacing.xs),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "周${weekdayLabel(header.weekday)} · ${header.month}月${header.dayOfMonth}日${if (header.isToday) " · 今天" else ""}",
                        style = MaterialTheme.typography.titleSmall.tabularNumbers(),
                        color = if (header.isToday) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                    header.holidayBadge?.let { badge ->
                        Text(
                            text = badge,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
            itemsIndexed(
                items = items,
                key = { idx, item -> "${header.dateIso}-${item.origin}-${item.course.courseId}-${item.course.firstPeriod}-$idx" },
            ) { _, item ->
                val course = item.course
                val isGhost = item.kind == CourseSlotKind.GHOST
                val isCancelled = item.kind == CourseSlotKind.CANCELLED
                val isExam = item.kind == CourseSlotKind.EXAM
                val tone = tones[item.toneIndex.coerceIn(0, tones.lastIndex)]
                val creditText = formatCreditText(course.credit)
                Surface(
                    color = when {
                        isExam -> semantic.examContainer
                        isGhost || isCancelled -> MaterialTheme.colorScheme.surfaceContainer
                        else -> tone.container
                    },
                    contentColor = when {
                        isExam -> semantic.onExamContainer
                        isGhost || isCancelled -> MaterialTheme.colorScheme.onSurfaceVariant
                        else -> tone.onContainer
                    },
                    shape = UjsRadius.cardShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = UjsTouchTarget.minimum)
                        .alpha(
                            when {
                                isCancelled -> 0.62f
                                item.isPassedToday && !isGhost -> 0.68f
                                else -> 1f
                            },
                        )
                        .clickable { onItemClick(item) },
                ) {
                    Column(
                        modifier = Modifier.padding(UjsSpacing.lg),
                        verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = course.title,
                                style = MaterialTheme.typography.titleMedium.copy(
                                    textDecoration = if (isCancelled) TextDecoration.LineThrough else TextDecoration.None,
                                ),
                                modifier = Modifier.weight(1f),
                            )
                            val rightTag = when {
                                isExam -> "考试"
                                isCancelled -> "已停课"
                                isGhost -> "非本周"
                                item.origin == RenderedItemOrigin.CUSTOM -> "自定义"
                                item.isRescheduled -> "已调课"
                                creditText != null -> "$creditText 学分"
                                else -> null
                            }
                            if (rightTag != null) {
                                Text(
                                    text = rightTag,
                                    style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                                    modifier = Modifier.padding(start = UjsSpacing.sm),
                                )
                            }
                        }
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
                            val clock = item.clockSlot?.let { " · ${it.startText}–${it.endText}" }.orEmpty()
                            val stagger = item.staggerBadge?.let { " ($it)" }.orEmpty()
                            Text(
                                text = if (isExam && item.clockSlot != null) {
                                    "${item.clockSlot!!.startText}–${item.clockSlot!!.endText}"
                                } else {
                                    "$periodRange$clock$stagger"
                                },
                                style = MaterialTheme.typography.labelLarge.tabularNumbers(),
                            )
                        }
                        val meta = listOfNotNull(
                            item.note?.takeIf { it.isNotBlank() },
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

private fun computeCurrentTimeOffsetY(
    minuteOfDay: Int,
    visiblePeriods: Int,
    rowHeight: Dp,
    month: Int,
): Dp? {
    val slots = (1..visiblePeriods).mapNotNull { period ->
        UjsClassSchedule.slotForCourse(period, 1, "", month)?.let { period to it }
    }
    if (slots.isEmpty()) return null
    val firstStart = slots.first().second.startMinuteOfDay
    val lastEnd = slots.last().second.endMinuteOfDay
    if (minuteOfDay < firstStart || minuteOfDay > lastEnd) return null

    for ((index, pair) in slots.withIndex()) {
        val (period, slot) = pair
        if (minuteOfDay in slot.startMinuteOfDay..slot.endMinuteOfDay) {
            val duration = (slot.endMinuteOfDay - slot.startMinuteOfDay).coerceAtLeast(1)
            val fraction = (minuteOfDay - slot.startMinuteOfDay).toFloat() / duration.toFloat()
            return rowHeight * ((period - 1) + fraction)
        }
        val next = slots.getOrNull(index + 1)
        if (next != null && minuteOfDay > slot.endMinuteOfDay && minuteOfDay < next.second.startMinuteOfDay) {
            return rowHeight * period
        }
    }
    return null
}

internal fun formatPeriodLabel(weekday: Int, firstPeriod: Int, periodCount: Int): String =
    if (periodCount <= 1) {
        "周${weekdayLabel(weekday)} · 第${firstPeriod}节"
    } else {
        "周${weekdayLabel(weekday)} · 第${firstPeriod}-${firstPeriod + periodCount - 1}节"
    }

internal fun weekdayLabel(weekday: Int): String = when (weekday) {
    1 -> "一"
    2 -> "二"
    3 -> "三"
    4 -> "四"
    5 -> "五"
    6 -> "六"
    7 -> "日"
    else -> weekday.toString()
}

private fun formatCachedSyncTimestamp(epochMillis: Long?): String? {
    if (epochMillis == null || epochMillis <= 0L) return null
    return runCatching {
        SimpleDateFormat("M月d日 HH:mm", Locale.CHINA).apply {
            timeZone = TimeZone.getTimeZone("Asia/Shanghai")
        }.format(Date(epochMillis))
    }.getOrNull()
}
