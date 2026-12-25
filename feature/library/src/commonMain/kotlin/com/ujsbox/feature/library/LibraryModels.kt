package com.ujsbox.feature.library

import com.ujsbox.core.common.*
import kotlinx.serialization.Serializable

class LibraryModuleEntry(config: RemoteConfigStore) : CampusModuleEntry {
    override val id = ModuleId.LIBRARY
    override val availability = config.availabilityFor(id)
}

@Serializable enum class LibraryCellKind { SEAT, AISLE, DESK, WALL, OTHER }
@Serializable enum class LibrarySeatStatus { AVAILABLE, OCCUPIED, AWAY, BOOKED, UNAVAILABLE, MY_SEAT }
@Serializable enum class LibraryCrowdingLevel { RELAXED, MODERATE, CROWDED, FULL, CLOSED }
@Serializable enum class CrowdingConfidence { COLD_START_ESTIMATE, CALIBRATED_REALTIME, HISTORICAL_FORECAST }

data class HallCalibrationProfile(
    val libId: Int?, val reservedShareEstimate: Double = 0.65, val isCalibrated: Boolean = false,
)

@Serializable
data class LibraryCrowdingAssessment(
    val level: LibraryCrowdingLevel,
    val label: String,
    val reservedOccupancyPercent: Int?,
    val confidence: CrowdingConfidence,
    val confidenceNote: String,
)

@Serializable
data class LibraryHallSummary(
    val libId: Int,
    val name: String,
    val floor: String,
    val isOpen: Boolean,
    val seatsTotal: Int,
    val seatsUsed: Int,
    val seatsBooking: Int,
    val seatsAvailable: Int,
    val seatsLeave: Int,
    val crowding: LibraryCrowdingAssessment,
)

@Serializable
data class LibrarySeatCell(
    val key: String,
    val name: String,
    val x: Int,
    val y: Int,
    val cellKind: LibraryCellKind,
    val seatStatus: LibrarySeatStatus,
    val hasPower: Boolean,
    val nearWindow: Boolean,
) {
    override fun toString() = "LibrarySeatCell([REDACTED])"
}

@Serializable
data class LibrarySeatLayout(
    val libId: Int, val rows: Int, val cols: Int, val seats: List<LibrarySeatCell>,
)

data class LibraryReservationSummary(
    val libId: Int,
    val libName: String,
    val seatKey: String?,
    val seatName: String?,
    val status: String,
    val deadlineText: String?,
    val timeText: String?,
    val phase: LibraryReservationPhase = LibraryReservationPhase.UNKNOWN,
    val deadlineEpochMillis: Long? = null,
    val awayKind: LibraryAwayKind? = null,
) {
    val canCancel: Boolean get() = phase == LibraryReservationPhase.PENDING_CHECKIN ||
        phase == LibraryReservationPhase.PRERESERVED
    val canHoldAway: Boolean get() = phase == LibraryReservationPhase.CHECKED_IN
    val canRelease: Boolean get() = phase == LibraryReservationPhase.CHECKED_IN || phase == LibraryReservationPhase.AWAY
    val summary: String get() = listOfNotNull(libName, seatName, status).joinToString(" · ")
    override fun toString() = "LibraryReservationSummary([REDACTED])"
}

data class LibrarySessionInfo(
    val expiresAtEpochMillis: Long?,
    val isExpiringSoon: Boolean,
)

@Serializable
data class LibraryCachedOverview(
    val halls: List<LibraryHallSummary>,
    val updatedAtEpochMillis: Long,
)

data class LibraryHeadline(
    val available: Boolean = false,
    val totalAvailableSeats: Int? = null,
    val overallCrowdingLevel: LibraryCrowdingLevel? = null,
    val overallCrowdingLabel: String = "",
    val quietestHallHint: String? = null,
    val myReservationSummary: String? = null,
    val needsAuth: Boolean = false,
    val isMaintenance: Boolean = false,
    val updatedAtEpochMillis: Long? = null,
    val fromCache: Boolean = false,
) {
    override fun toString() = "LibraryHeadline(available=$available, fromCache=$fromCache)"
}

enum class LibraryReserveMode { TODAY, PRERESERVE }
enum class LibraryAwayKind { REGULAR, MEAL }
enum class LibraryReservationPhase { PENDING_CHECKIN, PRERESERVED, CHECKED_IN, AWAY, UNKNOWN }

@Serializable
data class FavoriteLibrarySeat(
    val libId: Int, val libName: String, val floor: String, val seatKey: String,
    val seatName: String, val hasPower: Boolean, val nearWindow: Boolean,
) {
    override fun toString() = "FavoriteLibrarySeat([REDACTED])"
}

enum class LibraryMutationAction { RESERVE_SEAT, CANCEL_RESERVATION, HOLD_SEAT_AWAY, RELEASE_SEAT }

sealed interface LibraryMutationState {
    data object Idle : LibraryMutationState
    data class Submitting(val action: LibraryMutationAction) : LibraryMutationState
    data class Succeeded(val action: LibraryMutationAction, val message: String) : LibraryMutationState
    data class Failed(val action: LibraryMutationAction, val error: LibraryActionError) : LibraryMutationState
}

sealed interface LibraryActionError {
    val message: String
    data class SeatAlreadyTaken(override val message: String) : LibraryActionError
    data class HallClosed(override val message: String) : LibraryActionError
    data class OutsideBookingWindow(override val message: String) : LibraryActionError
    data class AlreadyHasReservation(override val message: String) : LibraryActionError
    data class AwayLimitReached(override val message: String) : LibraryActionError
    data class BlacklistRestricted(override val message: String) : LibraryActionError
    data class SessionExpired(override val message: String) : LibraryActionError
    data class NetworkOrServer(val error: DomainError, override val message: String) : LibraryActionError
}
