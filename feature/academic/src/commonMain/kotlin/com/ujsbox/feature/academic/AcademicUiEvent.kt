package com.ujsbox.feature.academic

sealed interface AcademicUiEvent {
    // Timetable & Navigation
    data object Refresh : AcademicUiEvent
    data object RetryAfterVpnConflict : AcademicUiEvent
    data object IgnoreVpnConflictAndRetry : AcademicUiEvent
    data class SelectTab(val tab: AcademicTab) : AcademicUiEvent
    data class SelectTerm(val year: Int, val semesterCode: String) : AcademicUiEvent
    data class SelectWeek(val week: Int) : AcademicUiEvent
    data object JumpToToday : AcademicUiEvent
    data object RefreshTimeOutputs : AcademicUiEvent

    // Calendar, Display & Reminders
    data class CalibrateCurrentWeek(val week: Int) : AcademicUiEvent
    data class SetSemesterStartDate(val firstMondayIso: String) : AcademicUiEvent
    data object ResetCalendarCalibration : AcademicUiEvent
    data class UpdateDisplayPrefs(val prefs: TimetableDisplayPrefs) : AcademicUiEvent
    data class UpdateReminderSettings(val settings: CourseReminderSettings) : AcademicUiEvent
    data class ToggleExamOverlay(val enabled: Boolean) : AcademicUiEvent

    // Editors & Overlays
    data class SaveCustomCourse(val entry: CustomCourseEntry) : AcademicUiEvent
    data class DeleteCustomCourse(val id: String) : AcademicUiEvent
    data class UpsertCourseOverride(val rule: CourseOverrideRule) : AcademicUiEvent
    data class ClearCourseOverride(
        val targetCourseKey: String,
        val applyWeek: Int? = null,
        val clearAllWeeks: Boolean = false,
    ) : AcademicUiEvent
    data class SaveHolidaySwap(val rule: HolidaySwapRule) : AcademicUiEvent
    data class DeleteHolidaySwap(val dateIso: String) : AcademicUiEvent

    // Share & Friends
    data class ImportFriendTimetable(
        val shareCode: String,
        val nicknameOverride: String? = null,
    ) : AcademicUiEvent
    data class RemoveFriendTimetable(val id: String) : AcademicUiEvent
    data class RenameFriendTimetable(val id: String, val nickname: String) : AcademicUiEvent

    // Grades & GPA
    data class UpdateGradeWatchSettings(val settings: GradeWatchSettings) : AcademicUiEvent
    data object CheckGradeWatchNow : AcademicUiEvent
    data class FocusHighlightedGrade(val recordKey: String?) : AcademicUiEvent
    data object AcknowledgeNewGrades : AcademicUiEvent
    data object SyncGradeWatchOnForeground : AcademicUiEvent
    data object RefreshGrades : AcademicUiEvent
    data object RetryGradesAfterVpnConflict : AcademicUiEvent
    data object IgnoreGradesVpnConflictAndRetry : AcademicUiEvent
    data class SelectGradesScope(val scope: GradesScope) : AcademicUiEvent
    data class SetGpaAttemptPolicy(val policy: GpaAttemptPolicy) : AcademicUiEvent
    data class SetGradeFilterPreset(val preset: GradeFilterPreset) : AcademicUiEvent
    data class SetGradeSortMode(val mode: GradeSortMode) : AcademicUiEvent
    data class SetGradeSearchQuery(val query: String) : AcademicUiEvent
    data class SetCustomGpaMode(val enabled: Boolean) : AcademicUiEvent
    data class ToggleCustomGpaCourse(val recordKey: String) : AcademicUiEvent
    data class ApplyCustomGpaPreset(val preset: CustomGpaPreset) : AcademicUiEvent

    // Debug
    data class DebugSetState(val preset: AcademicPreset) : AcademicUiEvent
}
