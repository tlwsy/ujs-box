package com.ujsbox.feature.quzhi

import com.ujsbox.core.common.*
import kotlinx.serialization.Serializable

class BathModuleEntry(config: RemoteConfigStore) : CampusModuleEntry {
    override val id = ModuleId.BATH
    override val availability = config.availabilityFor(id)
}

enum class BathAccountStatus { SIGNED_OUT, SIGNED_IN, EXPIRED }
@Serializable enum class BathCodeStatus { UNKNOWN, UNSET, DISABLED, NEEDS_PREFIX, ENABLED, CACHED_ENABLED, INVALID }
@Serializable enum class BathSource { LOGISTICS, CAMPUS }
@Serializable enum class BathBalanceSource { WALLET, LAST_TRANSACTION }
@Serializable enum class BathBillKind { BATH, DRYER, WATER_HEATER, RECHARGE, REFUND, OTHER }

@Serializable data class BathProject(val projectId: String, val label: String)
@Serializable data class BathBill(
    val source: BathSource,
    val kind: BathBillKind,
    val time: String?,
    val description: String,
    val amountFen: Long?,
    val afterMoneyFen: Long?,
)
@Serializable data class BathLedger(
    val bills: List<BathBill> = emptyList(),
    val balanceFen: Long? = null,
    val balanceSource: BathBalanceSource? = null,
    val page: Int = 0,
    val hasMore: Boolean = false,
    val isFromCache: Boolean = false,
    val lastSyncedEpochMillis: Long? = null,
)
@Serializable data class BathAlerts(val alertsEnabled: Boolean = true, val lowBalanceThresholdFen: Long = 1000L)

data class BathCode(
    val status: BathCodeStatus = BathCodeStatus.UNKNOWN,
    val fullCode: String? = null,
    val suffix: String? = null,
    val isFromCache: Boolean = false,
    val lastSyncedEpochMillis: Long? = null,
) {
    override fun toString() = "[REDACTED]"
}

data class BathLogistics(
    val account: BathAccountStatus = BathAccountStatus.SIGNED_OUT,
    val maskedPhone: String? = null,
    val projects: List<BathProject> = emptyList(),
    val selectedProjectId: String? = null,
    val code: BathCode = BathCode(),
    val ledger: BathLedger = BathLedger(),
    val busy: Boolean = false,
    val smsSent: Boolean = false,
    val error: DomainError? = null,
) {
    override fun toString() = "[REDACTED]"
}

data class BathDryer(
    val account: BathAccountStatus = BathAccountStatus.SIGNED_OUT,
    val code: BathCode = BathCode(),
    val ledger: BathLedger = BathLedger(),
    val randomEnabled: Boolean? = null,
    val resetAllowed: Boolean? = null,
    val resetWarning: String? = null,
    val remainTimes: Int? = null,
    val candidate: String? = null,
    val candidateSeconds: Int = 0,
    val busy: Boolean = false,
    val error: DomainError? = null,
) {
    override fun toString() = "[REDACTED]"
}

data class BathDashboard(
    val logistics: BathLogistics = BathLogistics(),
    val dryer: BathDryer = BathDryer(),
    val alerts: BathAlerts = BathAlerts(),
) {
    override fun toString() = "[REDACTED]"
}

data class BathHeadlineSnapshot(
    val available: Boolean = false,
    val logisticsBalanceFen: Long? = null,
    val campusBalanceFen: Long? = null,
    val isLowBalance: Boolean = false,
    val isFromCache: Boolean = false,
    val lastSyncedEpochMillis: Long? = null,
    val isMaintenance: Boolean = false,
)

sealed interface BathUiState {
    data object Loading : BathUiState
    data class Empty(val data: BathDashboard) : BathUiState {
        override fun toString() = "[REDACTED]"
    }
    data class Error(val error: DomainError, val data: BathDashboard) : BathUiState {
        override fun toString() = "[REDACTED]"
    }
    data class Content(val data: BathDashboard) : BathUiState {
        override fun toString() = "[REDACTED]"
    }
    data class Maintenance(val notice: MaintenanceNotice) : BathUiState
}

enum class BathPreset { LOADING, EMPTY, CONTENT, NEEDS_PREFIX, EXPIRED, OFFLINE, ERROR, MAINTENANCE }

sealed interface BathUiEvent {
    data object LoadInitial : BathUiEvent
    data object Refresh : BathUiEvent
    data class RequestSmsCode(val phone: String) : BathUiEvent {
        override fun toString() = "[REDACTED]"
    }
    data class LoginWithPassword(val phone: String, val password: String) : BathUiEvent {
        override fun toString() = "[REDACTED]"
    }
    data class LoginWithSms(val phone: String, val smsCode: String) : BathUiEvent {
        override fun toString() = "[REDACTED]"
    }
    data object SignOutLogistics : BathUiEvent
    data class SelectProject(val projectId: String) : BathUiEvent
    data class SaveLocalPrefix(val prefix: String) : BathUiEvent {
        override fun toString() = "[REDACTED]"
    }
    data class SetPrefix(val prefix: String) : BathUiEvent {
        override fun toString() = "[REDACTED]"
    }
    data class SetBathEnabled(val enabled: Boolean) : BathUiEvent
    data object LoadMoreBills : BathUiEvent
    data object RefreshDryer : BathUiEvent
    data class SetDryerEnabled(val enabled: Boolean) : BathUiEvent
    data object GenerateDryerCode : BathUiEvent
    data object ConfirmDryerCode : BathUiEvent
    data object CancelDryerCode : BathUiEvent
    data class UpdateAlerts(val alertsEnabled: Boolean, val lowBalanceThresholdFen: Long) : BathUiEvent
    data class DebugSetState(val preset: BathPreset) : BathUiEvent
}
