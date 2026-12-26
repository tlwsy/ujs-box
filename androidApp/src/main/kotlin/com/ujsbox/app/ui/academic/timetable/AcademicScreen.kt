package com.ujsbox.app.ui.academic.timetable

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ujsbox.app.BuildConfig
import com.ujsbox.app.R
import com.ujsbox.app.UjsBoxApplication
import com.ujsbox.app.design.UjsEmptyStateView
import com.ujsbox.app.design.UjsErrorStateView
import com.ujsbox.app.design.UjsLoadingSkeleton
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.UjsVpnConflictStateView
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.core.common.DomainError
import com.ujsbox.feature.academic.AcademicPreset
import com.ujsbox.feature.academic.AcademicTab
import com.ujsbox.feature.academic.AcademicUiEvent
import com.ujsbox.feature.academic.AcademicUiState
import com.ujsbox.feature.academic.AcademicViewModel
import com.ujsbox.feature.academic.CourseOverrideRule
import com.ujsbox.feature.academic.CustomCourseEntry
import com.ujsbox.feature.academic.GpaAttemptPolicy
import com.ujsbox.feature.academic.GradeFilterPreset
import com.ujsbox.feature.academic.GradeSortMode
import com.ujsbox.feature.academic.RenderedCourseItem
import com.ujsbox.feature.academic.TermCalendarConfig
import com.ujsbox.feature.academic.TimetableOverlayStoreData
import com.ujsbox.feature.academic.UjsAcademicCalendar
import com.ujsbox.feature.academic.UjsClassSchedule
import kotlinx.coroutines.delay
import com.ujsbox.app.ui.academic.components.*
import com.ujsbox.app.ui.academic.editors.*
import com.ujsbox.app.ui.academic.grades.*
import com.ujsbox.app.ui.academic.reminders.*
import com.ujsbox.app.ui.academic.share.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AcademicScreen(
    viewModel: AcademicViewModel,
    modifier: Modifier = Modifier,
    hasLocalCampusScope: Boolean = true,
    onOpenAuthSheet: () -> Unit = {},
    onOpenEvaluationPortal: (() -> Unit)? = null,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var selectedItem by remember { mutableStateOf<RenderedCourseItem?>(null) }
    var overlappingSlotItems by remember { mutableStateOf<List<RenderedCourseItem>?>(null) }
    var showWeekPicker by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showGradesScopePicker by remember { mutableStateOf(false) }
    var showGradesControls by remember { mutableStateOf(false) }
    var showGradeWatchSheet by remember { mutableStateOf(false) }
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
                    onOpenGradeWatch = { showGradeWatchSheet = true },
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
                    onOpenEvaluationPortal = onOpenEvaluationPortal,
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

    if (showGradeWatchSheet && contentState != null) {
        val gs = contentState.gradesState
        GradeWatchSheet(
            watchState = gs.gradeWatch,
            isRefreshing = gs.isRefreshing || gs.isLoading,
            onUpdateSettings = { viewModel.onEvent(AcademicUiEvent.UpdateGradeWatchSettings(it)) },
            onCheckNow = { viewModel.onEvent(AcademicUiEvent.CheckGradeWatchNow) },
            onOpenAuthSheet = onOpenAuthSheet,
            onDismiss = { showGradeWatchSheet = false },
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
