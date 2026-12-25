package com.ujsbox.feature.library

import com.ujsbox.core.common.DomainError
import com.ujsbox.core.common.MaintenanceNotice

sealed interface LibrarySeatMapUiState {
    data class Loading(val hall: LibraryHallSummary) : LibrarySeatMapUiState
    data class Error(
        val hall: LibraryHallSummary,
        val error: DomainError,
        val message: String,
        val canRetry: Boolean = true,
    ) : LibrarySeatMapUiState
    data class Content(
        val hall: LibraryHallSummary,
        val layout: LibrarySeatLayout,
        val selectedSeatKey: String?,
        val updatedAtEpochMillis: Long,
        val fromCache: Boolean,
        val isRefreshing: Boolean,
    ) : LibrarySeatMapUiState {
        override fun toString() = "LibrarySeatMapUiState.Content([REDACTED])"
    }
}

sealed interface LibraryUiState {
    data object Loading : LibraryUiState
    data class Maintenance(val notice: MaintenanceNotice) : LibraryUiState
    data class AuthRequired(
        val isExpired: Boolean,
        val reason: String?,
        val authError: String? = null,
        val lastCachedSummary: LibraryCachedOverview? = null,
    ) : LibraryUiState
    data class Empty(
        val title: String,
        val message: String,
        val updatedAtEpochMillis: Long? = null,
        val fromCache: Boolean = false,
    ) : LibraryUiState
    data class Error(val error: DomainError, val message: String, val canRetry: Boolean = true) : LibraryUiState
    data class Content(
        val halls: List<LibraryHallSummary>,
        val allHallCount: Int,
        val openHallCount: Int,
        val totalAvailableSeats: Int,
        val totalReservedSeats: Int,
        val overallCrowding: LibraryCrowdingAssessment,
        val currentReservation: LibraryReservationSummary?,
        val availableFloors: List<String>,
        val selectedFloor: String,
        val onlyOpenHalls: Boolean,
        val favoriteHallIds: Set<Int>,
        val searchQuery: String,
        val sessionInfo: LibrarySessionInfo,
        val seatMapState: LibrarySeatMapUiState?,
        val dataSourceLabel: String = "我去图书馆（traceint）实时数据",
        val crowdingDisclaimer: String,
        val updatedAtEpochMillis: Long?,
        val fromCache: Boolean,
        val isRefreshing: Boolean,
        val inlineWarning: String?,
        val favoriteSeats: List<FavoriteLibrarySeat> = emptyList(),
        val mutationState: LibraryMutationState = LibraryMutationState.Idle,
        val reminderSettings: LibraryReminderSettings = LibraryReminderSettings(),
    ) : LibraryUiState {
        override fun toString() = "LibraryUiState.Content([REDACTED])"
    }
}
