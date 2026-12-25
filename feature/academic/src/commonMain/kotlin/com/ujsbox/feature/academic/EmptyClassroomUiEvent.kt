package com.ujsbox.feature.academic

enum class EmptyClassroomDebugPreset { LOADING, EMPTY, ERROR, VPN_CONFLICT, CONTENT }

sealed interface EmptyClassroomUiEvent {
    data object LoadInitial : EmptyClassroomUiEvent
    data object Refresh : EmptyClassroomUiEvent
    data object Retry : EmptyClassroomUiEvent
    data object RetryAfterVpnConflict : EmptyClassroomUiEvent
    data object IgnoreVpnConflictAndRetry : EmptyClassroomUiEvent
    data class SelectQuickDay(val dayOffset: Int) : EmptyClassroomUiEvent
    data class SelectDate(val dateIso: String) : EmptyClassroomUiEvent
    data class SelectPreset(val presetId: String) : EmptyClassroomUiEvent
    data class TogglePeriod(val period: Int) : EmptyClassroomUiEvent
    data class SelectCampus(val campusId: String) : EmptyClassroomUiEvent
    data class SelectBuilding(val buildingId: String) : EmptyClassroomUiEvent
    data class ToggleFavoriteBuilding(val buildingId: String) : EmptyClassroomUiEvent
    data class ToggleOnlyFavorites(val enabled: Boolean) : EmptyClassroomUiEvent
    data class UpdateSearchQuery(val query: String) : EmptyClassroomUiEvent
    data class SelectMinCapacity(val minCapacity: Int?) : EmptyClassroomUiEvent
    data object ClearFilters : EmptyClassroomUiEvent
    data object ApplyScheduleGapFilter : EmptyClassroomUiEvent
    data class DebugSetState(val preset: EmptyClassroomDebugPreset) : EmptyClassroomUiEvent
}
