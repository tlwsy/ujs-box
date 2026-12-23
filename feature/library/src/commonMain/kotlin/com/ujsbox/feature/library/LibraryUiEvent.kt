package com.ujsbox.feature.library

enum class LibraryDebugPreset { LOADING, AUTH_REQUIRED, AUTH_EXPIRED, MAINTENANCE, EMPTY, ERROR, CONTENT, SEAT_MAP }

sealed interface LibraryUiEvent {
    data object LoadInitial : LibraryUiEvent
    data object Refresh : LibraryUiEvent
    data object Retry : LibraryUiEvent
    data class ImportSessionCredential(val rawInput: String) : LibraryUiEvent {
        override fun toString() = "ImportSessionCredential([REDACTED])"
    }
    data object ClearSession : LibraryUiEvent
    data class SelectFloor(val floor: String) : LibraryUiEvent
    data class ToggleOnlyOpenHalls(val enabled: Boolean) : LibraryUiEvent
    data class UpdateSearchQuery(val query: String) : LibraryUiEvent
    data class ToggleFavoriteHall(val libId: Int) : LibraryUiEvent
    data object ClearFilters : LibraryUiEvent
    data class OpenHallSeatMap(val libId: Int) : LibraryUiEvent
    data object RefreshSeatMap : LibraryUiEvent
    data object CloseHallSeatMap : LibraryUiEvent
    data class SelectSeat(val seatKey: String?) : LibraryUiEvent {
        override fun toString() = "SelectSeat([REDACTED])"
    }
    data class DebugSetState(val preset: LibraryDebugPreset) : LibraryUiEvent
}
