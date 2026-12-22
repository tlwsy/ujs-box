package com.ujsbox.feature.academic

import com.ujsbox.core.common.DomainError

sealed interface AcademicUiState {
    data object Loading : AcademicUiState
    data object Empty : AcademicUiState
    data class Error(val error: DomainError) : AcademicUiState
    data class VpnConflict(val error: DomainError.VpnConflict) : AcademicUiState

    data class Content(
        // Timetable & Navigation
        val selectedWeek: Int,
        val courses: List<CourseBlockSummary>,
        val activeTab: AcademicTab = AcademicTab.TIMETABLE,
        val termLabel: String = "",
        val grades: List<GradeItem> = emptyList(),
        val exams: List<ExamItem> = emptyList(),
        val isOfflineCached: Boolean = false,
        val inlineNotice: String? = null,
        val currentRealWeek: Int? = null,
        val calendarState: CalendarCalibrationState? = null,
        val renderedWeek: RenderedWeekTimetable? = null,
        val todaySummary: TodayScheduleSummary? = null,
        val displayPrefs: TimetableDisplayPrefs = TimetableDisplayPrefs(),
        val selectedTerm: AcademicTerm = AcademicTerm.current(),
        // Reminders
        val reminderSettings: CourseReminderSettings = CourseReminderSettings(),
        // Editors & Overlays
        val overlay: TimetableOverlayStoreData = TimetableOverlayStoreData(),
        val effectiveHolidaySwaps: List<HolidaySwapRule> = emptyList(),
        // Share & Friends
        val friendTimetables: List<SharedTimetable> = emptyList(),
        // Sync Status
        val isRefreshing: Boolean = false,
        val needsReauth: Boolean = false,
        val cachedAtEpochMillis: Long? = null,
        // Grades & GPA
        val gradesState: GradesUiState = GradesUiState(),
    ) : AcademicUiState
}

enum class AcademicPreset { LOADING, EMPTY, ERROR, VPN_CONFLICT, CONTENT }
