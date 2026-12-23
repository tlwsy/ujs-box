package com.ujsbox.feature.parcel

import com.ujsbox.core.common.CampusModuleEntry
import com.ujsbox.core.common.DomainError
import com.ujsbox.core.common.MaintenanceNotice
import com.ujsbox.core.common.ModuleId
import com.ujsbox.core.common.RemoteConfigStore
import kotlinx.serialization.Serializable

class ParcelModuleEntry(config: RemoteConfigStore) : CampusModuleEntry {
    override val id = ModuleId.PARCEL
    override val availability = config.availabilityFor(id)
}

enum class ParcelTab { IDENTITY_CODE, PICKUP_CODES }
enum class ParcelIdentitySource { TAOBAO, CAINIAO }
enum class ParcelPickupStatus { PENDING, PICKED_UP }
enum class ParcelRecordSource { MANUAL, SMS_PASTE }
enum class ParcelOverdueLevel { NORMAL, SOON, OVERDUE }
enum class ParcelWebSessionPhase { IDLE, LOADING, LOGIN_REQUIRED, CHALLENGE_REQUIRED, READY, EXPIRED, ERROR }

@Serializable
data class ParcelRecord(
    val id: String,
    val pickupCode: String,
    val stationName: String,
    val courier: String,
    val shelfOrLocker: String,
    val note: String,
    val arrivedAtEpochMillis: Long,
    val pickedUpAtEpochMillis: Long?,
    val status: ParcelPickupStatus,
    val source: ParcelRecordSource,
    val overdueLevel: ParcelOverdueLevel,
) {
    override fun toString() = "ParcelRecord(status=$status, source=$source)"
}

data class ParcelStationGroup(val stationName: String, val parcels: List<ParcelRecord>)
data class ParsedParcelDraft(
    val pickupCode: String,
    val stationName: String,
    val courier: String,
    val shelfOrLocker: String,
) {
    override fun toString() = "ParsedParcelDraft([redacted])"
}

data class ParcelHeadlineSnapshot(
    val pendingCount: Int,
    val overdueCount: Int,
    val latestParcel: ParcelRecord?,
    val isMaintenance: Boolean,
)

sealed interface ParcelUiState {
    data object Loading : ParcelUiState
    data class Maintenance(val notice: MaintenanceNotice) : ParcelUiState
    data class Error(val error: DomainError) : ParcelUiState
    data class Content(
        val activeTab: ParcelTab = ParcelTab.IDENTITY_CODE,
        val identitySource: ParcelIdentitySource = ParcelIdentitySource.TAOBAO,
        val pendingParcels: List<ParcelRecord> = emptyList(),
        val pickedUpParcels: List<ParcelRecord> = emptyList(),
        val stationGroups: List<ParcelStationGroup> = emptyList(),
        val pendingCount: Int = 0,
        val overdueCount: Int = 0,
        val showPickedUp: Boolean = false,
        val identityWebPhase: ParcelWebSessionPhase = ParcelWebSessionPhase.IDLE,
        val identityWebMessage: String? = null,
        val officialParcelsPhase: ParcelWebSessionPhase = ParcelWebSessionPhase.IDLE,
        val officialParcelsMessage: String? = null,
        val hasOfficialSessionHint: Boolean = false,
        val scanCodeVisible: Boolean = false,
        val logoutRequestToken: Long = 0,
        val isLoggingOutOfficialSession: Boolean = false,
        val inlineNotice: String? = null,
        val inlineError: String? = null,
    ) : ParcelUiState
}

sealed interface ParcelUiEvent {
    data class SelectTab(val tab: ParcelTab) : ParcelUiEvent
    data class SelectIdentitySource(val source: ParcelIdentitySource) : ParcelUiEvent
    data class ImportFromText(val rawText: String) : ParcelUiEvent {
        override fun toString() = "ImportFromText([redacted])"
    }
    data class AddManualParcel(
        val pickupCode: String, val stationName: String, val courier: String, val shelfOrLocker: String, val note: String,
    ) : ParcelUiEvent {
        override fun toString() = "AddManualParcel([redacted])"
    }
    data class UpdateParcel(
        val id: String, val pickupCode: String, val stationName: String, val courier: String,
        val shelfOrLocker: String, val note: String,
    ) : ParcelUiEvent {
        override fun toString() = "UpdateParcel([redacted])"
    }
    data class MarkPickedUp(val id: String) : ParcelUiEvent
    data class RestorePending(val id: String) : ParcelUiEvent
    data class DeleteParcel(val id: String) : ParcelUiEvent
    data object ClearPickedUp : ParcelUiEvent
    data object ToggleShowPickedUp : ParcelUiEvent
    data class ReportIdentityWebPhase(val phase: ParcelWebSessionPhase, val message: String? = null) : ParcelUiEvent
    data class ReportOfficialParcelsPhase(val phase: ParcelWebSessionPhase, val message: String? = null) : ParcelUiEvent
    data class ReportScanCodeVisibility(val visible: Boolean) : ParcelUiEvent
    data object RequestLogoutOfficialSession : ParcelUiEvent
    data class CompleteLogoutOfficialSession(
        val token: Long, val success: Boolean, val message: String? = null,
    ) : ParcelUiEvent
    data object DismissNotice : ParcelUiEvent
    data object Refresh : ParcelUiEvent
}
