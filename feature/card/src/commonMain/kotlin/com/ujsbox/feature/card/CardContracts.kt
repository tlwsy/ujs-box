package com.ujsbox.feature.card

import com.ujsbox.core.common.DomainError
import com.ujsbox.schoolauth.SyncedWebCookie
import kotlinx.serialization.Serializable

enum class CardSection { OVERVIEW, BILLS, ELECTRICITY }
enum class BillDirectionFilter { ALL, EXPENSE, INCOME }
enum class CardRechargeKind { CARD, ELECTRICITY }
enum class CardPreset { LOADING, SIGNED_OUT, AUTH_REQUIRED, EMPTY, ERROR, VPN_CONFLICT, CONTENT, LOW_BALANCE }

data class CardHeadlineSnapshot(
    val available: Boolean = false,
    val balanceFen: Long? = null,
    val isLowBalance: Boolean = false,
    val boundDormTitle: String? = null,
    val remainingKwh: Double? = null,
    val isLowElectricity: Boolean = false,
    val fromCache: Boolean = false,
)

@Serializable
data class CardSummary(
    val id: String, val name: String, val maskedOwner: String, val maskedNumber: String,
    val displayBalanceFen: Long?, val electronicBalanceFen: Long?, val physicalBalanceFen: Long?,
    val unsettledFen: Long?, val isBlocked: Boolean,
)

@Serializable
data class CardBill(
    val orderId: String, val title: String, val time: String, val amountFen: Long?,
    val balanceFen: Long?, val direction: BillDirectionFilter, val category: String,
    val merchant: String, val payment: String, val description: String,
) {
    override fun toString() = "CardBill([REDACTED])"
}

data class CardRechargeRules(
    val minFen: Long?, val maxFen: Long?, val amounts: List<Long>, val allowCustom: Boolean, val wholeYuanOnly: Boolean,
)
data class CodeMethod(val id: String, val name: String)
sealed interface PaymentCodeUiState {
    data object Hidden : PaymentCodeUiState
    data object Loading : PaymentCodeUiState
    data class Ready(
        val codeValue: String, val methodName: String, val methods: List<CodeMethod>, val selectedMethodId: String,
        val remainingSeconds: Int, val totalSeconds: Int,
    ) : PaymentCodeUiState {
        override fun toString() = "PaymentCodeUiState.Ready([REDACTED])"
    }
    data class Expired(val reason: String) : PaymentCodeUiState
    data class Error(val error: DomainError) : PaymentCodeUiState
}

@Serializable
data class DormOption(val id: String, val name: String)
@Serializable
data class DormBinding(val campus: DormOption, val building: DormOption, val floor: DormOption, val room: DormOption) {
    val title get() = listOf(campus, building, floor, room).joinToString(" · ") { it.name }
    override fun toString() = "DormBinding([REDACTED])"
}
data class DormPickerUiState(
    val isOpen: Boolean = false, val selected: List<DormOption> = emptyList(), val options: List<DormOption> = emptyList(),
    val isLoading: Boolean = false, val error: DomainError? = null,
) {
    val level get() = selected.size
}
data class ElectricityRules(val price: String, val minFen: Long?, val maxFen: Long?, val remark: String)
data class ElectricityDetailItem(val label: String, val value: String)
data class ElectricityUiState(
    val boundDorm: DormBinding? = null,
    val remainingKwh: Double? = null,
    val showDetails: List<ElectricityDetailItem> = emptyList(),
    val estimatedDaysRemaining: Double? = null,
    val lowElectricityThresholdKwh: Double = 15.0,
    val alertsEnabled: Boolean = true,
    val rules: ElectricityRules? = null,
    val lastCheckedEpochMillis: Long? = null,
    val isLoading: Boolean = false,
    val error: DomainError? = null,
    val picker: DormPickerUiState = DormPickerUiState(),
    val customPrice: String? = null,
    val rechargeBlocked: Boolean = false,
    val tip: String? = null,
    val minFen: Long? = null,
    val fixedFen: Long? = null,
) {
    val isLowElectricity get() = alertsEnabled && remainingKwh != null && remainingKwh <= lowElectricityThresholdKwh
}

sealed interface CardUiState {
    data object Loading : CardUiState
    data object SignedOut : CardUiState
    data class CardAuthRequired(val reason: String, val canUseWebAuth: Boolean) : CardUiState
    data class Empty(val message: String) : CardUiState
    data class Error(val error: DomainError) : CardUiState
    data class VpnConflict(val error: DomainError.VpnConflict) : CardUiState
    data class Content(
        val cards: List<CardSummary>,
        val selectedCard: CardSummary,
        val section: CardSection = CardSection.OVERVIEW,
        val lowBalanceThresholdFen: Long = 2000L,
        val alertsEnabled: Boolean = true,
        val lastSyncedEpochMillis: Long? = null,
        val isFromCache: Boolean = false,
        val isRefreshing: Boolean = false,
        val inlineNotice: String? = null,
        val cardRechargeRules: CardRechargeRules? = null,
        val bills: List<CardBill> = emptyList(),
        val billFilter: BillDirectionFilter = BillDirectionFilter.ALL,
        val billMonth: String? = null,
        val billsPage: Int = 0,
        val hasMoreBills: Boolean = false,
        val billsLoading: Boolean = false,
        val billsError: DomainError? = null,
        val paymentCode: PaymentCodeUiState = PaymentCodeUiState.Hidden,
        val electricity: ElectricityUiState = ElectricityUiState(),
        val rechargeNotice: String? = null,
    ) : CardUiState {
        val displayBalanceFen get() = selectedCard.displayBalanceFen
        val electronicBalanceFen get() = selectedCard.electronicBalanceFen
        val physicalBalanceFen get() = selectedCard.physicalBalanceFen
        val unsettledFen get() = selectedCard.unsettledFen
        val isBlocked get() = selectedCard.isBlocked
        val isLowBalance get() = alertsEnabled && displayBalanceFen?.let { it <= lowBalanceThresholdFen } == true
        override fun toString() = "CardUiState.Content([REDACTED])"
    }
}

class CardWebAuthPlan(val loginUrl: String, val viaWebVpn: Boolean, val syncedCookies: List<SyncedWebCookie>) {
    override fun toString() = "CardWebAuthPlan([REDACTED])"
}
class CardRechargeLaunchPlan(
    val kind: CardRechargeKind, val title: String, val targetUrl: String, val originUrl: String,
    val viaWebVpn: Boolean, val accessToken: String, val allowedHosts: Set<String>,
) {
    override fun toString() = "CardRechargeLaunchPlan([REDACTED])"
}

sealed interface CardUiEvent {
    data object Refresh : CardUiEvent
    data object RetryAfterVpnConflict : CardUiEvent
    data object IgnoreVpnConflictAndRetry : CardUiEvent
    data object StartWebAuth : CardUiEvent
    data object CancelWebAuth : CardUiEvent
    class CompleteWebAuth(val token: String) : CardUiEvent {
        override fun toString() = "CompleteWebAuth([REDACTED])"
    }
    data class SelectSection(val section: CardSection) : CardUiEvent
    data class SelectCard(val id: String) : CardUiEvent
    data class SetBillFilter(val filter: BillDirectionFilter, val month: String?) : CardUiEvent
    data object LoadMoreBills : CardUiEvent
    data object OpenPaymentCode : CardUiEvent
    data object ClosePaymentCode : CardUiEvent
    data class SetPaymentCodeForeground(val active: Boolean) : CardUiEvent
    data class SelectCodeMethod(val id: String) : CardUiEvent
    data class SetBalanceAlert(val enabled: Boolean, val thresholdFen: Long) : CardUiEvent
    data class SetElectricityAlert(val enabled: Boolean, val thresholdKwh: Double) : CardUiEvent
    data object RefreshElectricity : CardUiEvent
    data object OpenDormPicker : CardUiEvent
    data object CloseDormPicker : CardUiEvent
    data class SelectDormOption(val id: String) : CardUiEvent
    data object PreviousDormLevel : CardUiEvent
    data object UnbindDorm : CardUiEvent
    data class OpenRecharge(val kind: CardRechargeKind) : CardUiEvent
    class OnRechargeReturned(val kind: CardRechargeKind, val capturedOrderId: String? = null) : CardUiEvent
    data object DismissRechargeNotice : CardUiEvent
    data class DebugSetState(val preset: CardPreset) : CardUiEvent
}
