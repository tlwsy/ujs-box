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

enum class ParcelTab { PICKUP_CODES, IDENTITY_CODE }
enum class ParcelWaybillSearchPhase { IDLE, SEARCHING, RESULT, NOT_FOUND, LOGIN_REQUIRED, RISK_CONTROL, ERROR }
enum class ParcelIdentitySource { TAOBAO, CAINIAO }
enum class ParcelIdentityDisplayMode { NATIVE, H5_FALLBACK }
enum class ParcelNativeIdentityPhase { IDLE, LOADING, READY, EXPIRED, LOGIN_REQUIRED, RISK_CONTROL_FALLBACK, ERROR_FALLBACK }
enum class ParcelOfficialSyncPhase { IDLE, SYNCING, READY, LOGIN_REQUIRED, FALLBACK_H5, ERROR }
enum class ParcelSilentExtractFailure { LOGIN_REQUIRED, RISK_CONTROL, NETWORK_ERROR }
enum class ParcelPickupStatus { PENDING, IN_TRANSIT, PICKED_UP }
enum class ParcelRecordSource { MANUAL, SMS_PASTE, OFFICIAL_SYNC, WAYBILL_SEARCH }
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
    val waybillNo: String = "",
    val externalId: String = "",
    val transitStatusLabel: String = "",
    val traces: List<WaybillTraceNode> = emptyList(),
    val autoTrackOnArrival: Boolean = false,
    val stationOfficeTime: String = "",
    val stationAddress: String = "",
) {
    override fun toString() = "ParcelRecord(status=$status, source=$source)"
}

data class ParcelStationGroup(val stationName: String, val parcels: List<ParcelRecord>) {
    override fun toString() = "ParcelStationGroup(count=${parcels.size})"
}

data class ParsedParcelDraft(
    val pickupCode: String,
    val stationName: String,
    val courier: String,
    val shelfOrLocker: String,
    val waybillNo: String = "",
) {
    override fun toString() = "ParsedParcelDraft([redacted])"
}

data class NativeIdentityCodeState(
    val codeValue: String = "",
    val expiresAtEpochMillis: Long = 0L,
    val remainingSeconds: Int = 0,
    val refreshIntervalSeconds: Int = 60,
    val isExpired: Boolean = false,
    val isExpanded: Boolean = false,
    val lastSyncedAtEpochMillis: Long? = null,
) {
    val isRenderable: Boolean
        get() = codeValue.isNotBlank() && !isExpired && remainingSeconds > 0

    override fun toString() =
        "NativeIdentityCodeState(hasCode=${codeValue.isNotBlank()}, remainingSeconds=$remainingSeconds, isExpired=$isExpired)"
}

@Serializable
data class WaybillTraceNode(
    val actionDesc: String,
    val formatTime: String,
    val detail: String,
) {
    override fun toString() = "WaybillTraceNode([redacted])"
}

data class WaybillSearchResult(
    val waybillNo: String,
    val courier: String,
    val statusLabel: String,
    val isPickedUp: Boolean = false,
    val autoTrackOnArrival: Boolean = false,
    val stationParcel: OfficialParcelItem? = null,
    val stationAddress: String = "",
    val stationOfficeTime: String = "",
    val traces: List<WaybillTraceNode> = emptyList(),
) {
    override fun toString() =
        "WaybillSearchResult(hasStation=${stationParcel != null}, isPickedUp=$isPickedUp, traces=${traces.size})"
}

data class WaybillSearchState(
    val query: String = "",
    val phase: ParcelWaybillSearchPhase = ParcelWaybillSearchPhase.IDLE,
    val message: String? = null,
    val result: WaybillSearchResult? = null,
    val recentWaybills: List<String> = emptyList(),
) {
    override fun toString() =
        "WaybillSearchState(phase=$phase, hasResult=${result != null}, recentCount=${recentWaybills.size})"
}

data class ParcelHeadlineSnapshot(
    val pendingCount: Int,
    val overdueCount: Int,
    val latestParcel: ParcelRecord?,
    val isMaintenance: Boolean,
    val inTransitCount: Int = 0,
    val latestInTransit: ParcelRecord? = null,
)

sealed interface ParcelUiState {
    data object Loading : ParcelUiState
    data class Maintenance(val notice: MaintenanceNotice) : ParcelUiState {
        override fun toString() = "Maintenance([redacted])"
    }
    data class Error(val error: DomainError) : ParcelUiState {
        override fun toString() = "Error([redacted])"
    }
    data class Content(
        val activeTab: ParcelTab = ParcelTab.PICKUP_CODES,
        val identitySource: ParcelIdentitySource = ParcelIdentitySource.TAOBAO,
        val identityDisplayMode: ParcelIdentityDisplayMode = ParcelIdentityDisplayMode.NATIVE,
        val nativeIdentityPhase: ParcelNativeIdentityPhase = ParcelNativeIdentityPhase.LOGIN_REQUIRED,
        val nativeIdentityMessage: String? = null,
        val nativeIdentity: NativeIdentityCodeState = NativeIdentityCodeState(),
        val officialSyncPhase: ParcelOfficialSyncPhase = ParcelOfficialSyncPhase.IDLE,
        val officialSyncMessage: String? = null,
        val lastOfficialSyncEpochMillis: Long? = null,
        val hasNativeSession: Boolean = false,
        val silentIdentityExtractionToken: Long = 0L,
        val silentParcelsExtractionToken: Long = 0L,
        val silentWaybillExtractionToken: Long = 0L,
        val silentWaybillQuery: String = "",
        val waybillSearch: WaybillSearchState = WaybillSearchState(),
        val pendingParcels: List<ParcelRecord> = emptyList(),
        val inTransitParcels: List<ParcelRecord> = emptyList(),
        val pickedUpParcels: List<ParcelRecord> = emptyList(),
        val stationGroups: List<ParcelStationGroup> = emptyList(),
        val pendingCount: Int = 0,
        val inTransitCount: Int = 0,
        val overdueCount: Int = 0,
        val overdueReminderEnabled: Boolean = false,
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
    ) : ParcelUiState {
        override fun toString() =
            "Content(activeTab=$activeTab, phase=$nativeIdentityPhase, pendingCount=$pendingCount, overdueCount=$overdueCount)"
    }
}

sealed interface ParcelUiEvent {
    data class SelectTab(val tab: ParcelTab) : ParcelUiEvent
    data class SelectIdentitySource(val source: ParcelIdentitySource) : ParcelUiEvent
    data class SelectIdentityDisplayMode(val mode: ParcelIdentityDisplayMode) : ParcelUiEvent
    data class SetIdentityForegroundActive(val active: Boolean) : ParcelUiEvent
    data class SyncOfficialSessionCookies(val cookies: List<ParcelSessionCookie>) : ParcelUiEvent {
        override fun toString() = "SyncOfficialSessionCookies(count=${cookies.size})"
    }
    data class ReportSilentIdentityResult(
        val token: Long,
        val rawMtopJson: String? = null,
        val failure: ParcelSilentExtractFailure? = null,
    ) : ParcelUiEvent {
        override fun toString() = "ReportSilentIdentityResult(token=$token, hasJson=${rawMtopJson != null}, failure=$failure)"
    }
    data class ReportSilentParcelsResult(
        val token: Long,
        val rawMtopJson: String? = null,
        val failure: ParcelSilentExtractFailure? = null,
    ) : ParcelUiEvent {
        override fun toString() = "ReportSilentParcelsResult(token=$token, hasJson=${rawMtopJson != null}, failure=$failure)"
    }
    data class UpdateWaybillQuery(val query: String) : ParcelUiEvent {
        override fun toString() = "UpdateWaybillQuery([redacted])"
    }
    data class SearchWaybill(val waybillNo: String? = null) : ParcelUiEvent {
        override fun toString() = "SearchWaybill([redacted])"
    }
    data class ReportSilentWaybillResult(
        val token: Long,
        val rawMtopJson: String? = null,
        val failure: ParcelSilentExtractFailure? = null,
    ) : ParcelUiEvent {
        override fun toString() = "ReportSilentWaybillResult(token=$token, hasJson=${rawMtopJson != null}, failure=$failure)"
    }
    data object ClearWaybillSearch : ParcelUiEvent
    data class RemoveRecentWaybill(val waybillNo: String) : ParcelUiEvent {
        override fun toString() = "RemoveRecentWaybill([redacted])"
    }
    data object SaveSearchedStationParcel : ParcelUiEvent
    data object RefreshNativeIdentity : ParcelUiEvent
    data object ToggleNativeCodeExpanded : ParcelUiEvent
    data object SyncOfficialParcels : ParcelUiEvent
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
    data class MarkPickedUp(val id: String) : ParcelUiEvent {
        override fun toString() = "MarkPickedUp([redacted])"
    }
    data class RestorePending(val id: String) : ParcelUiEvent {
        override fun toString() = "RestorePending([redacted])"
    }
    data class DeleteParcel(val id: String) : ParcelUiEvent {
        override fun toString() = "DeleteParcel([redacted])"
    }
    data object ClearPickedUp : ParcelUiEvent
    data object ToggleShowPickedUp : ParcelUiEvent
    data class ReportIdentityWebPhase(val phase: ParcelWebSessionPhase, val message: String? = null) : ParcelUiEvent {
        override fun toString() = "ReportIdentityWebPhase(phase=$phase)"
    }
    data class ReportOfficialParcelsPhase(val phase: ParcelWebSessionPhase, val message: String? = null) : ParcelUiEvent {
        override fun toString() = "ReportOfficialParcelsPhase(phase=$phase)"
    }
    data class ReportScanCodeVisibility(val visible: Boolean) : ParcelUiEvent
    data object RequestLogoutOfficialSession : ParcelUiEvent
    data class CompleteLogoutOfficialSession(
        val token: Long, val success: Boolean, val message: String? = null,
    ) : ParcelUiEvent {
        override fun toString() = "CompleteLogoutOfficialSession(success=$success)"
    }
    data object DismissNotice : ParcelUiEvent
    data class SetOverdueReminderEnabled(val enabled: Boolean) : ParcelUiEvent
    data object Refresh : ParcelUiEvent
}
