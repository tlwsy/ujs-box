package com.ujsbox.feature.pangguai

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ujsbox.core.common.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.*
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** A single-use OS handoff for a fresh scan, not a receipt or a device binding. */
class PangguaiHandoff internal constructor(
    val deviceName: String,
    uri: String,
    private val created: kotlin.time.TimeMark = TimeSource.Monotonic.markNow(),
    internal val scanKey: String? = null,
) {
    private val target = MutableStateFlow<String?>(uri)
    internal val expired get() = created.elapsedNow() >= 90.seconds

    fun takeLaunchUri(): String? = target.getAndUpdate { null }?.takeUnless { expired }
    internal fun revoke() { target.value = null }
    override fun toString() = "PangguaiHandoff([redacted])"
}

@kotlinx.serialization.Serializable
@ConsistentCopyVisibility
data class LaundryDeviceSummary internal constructor(
    val deviceId: String, val name: String, val available: Boolean, val remainingMinutes: Int?,
    val locationLabel: String = "", val categoryLabel: String = "",
    val statusKnown: Boolean = false, val lastUpdatedMillis: Long = 0,
    val isSaved: Boolean = false, val isLocalOnly: Boolean = false, val isStale: Boolean = false,
    internal val scanKey: String? = null, internal val estimatedEndMillis: Long? = null,
    internal val hasCountdown: Boolean? = null,
    val hasFault: Boolean = false,
    internal val isResting: Boolean = false,
    internal val isOccupied: Boolean = false,
    @kotlinx.serialization.Transient val reminder: LaundryTimerUi? = null,
    internal val categoryCode: String? = null,
) {
    // Keep the original exported initializer and copy signatures. An internal property
    // alone would still add a parameter to both generated Swift entry points.
    constructor(
        deviceId: String, name: String, available: Boolean, remainingMinutes: Int?,
        locationLabel: String = "", categoryLabel: String = "",
        statusKnown: Boolean = false, lastUpdatedMillis: Long = 0,
        isSaved: Boolean = false, isLocalOnly: Boolean = false, isStale: Boolean = false,
        scanKey: String? = null, estimatedEndMillis: Long? = null, hasCountdown: Boolean? = null,
        hasFault: Boolean = false, isResting: Boolean = false, isOccupied: Boolean = false,
        reminder: LaundryTimerUi? = null,
    ) : this(
        deviceId, name, available, remainingMinutes, locationLabel, categoryLabel, statusKnown,
        lastUpdatedMillis, isSaved, isLocalOnly, isStale, scanKey, estimatedEndMillis, hasCountdown,
        hasFault, isResting, isOccupied, reminder, categoryCode = null,
    )

    fun copy(
        deviceId: String = this.deviceId, name: String = this.name, available: Boolean = this.available,
        remainingMinutes: Int? = this.remainingMinutes, locationLabel: String = this.locationLabel,
        categoryLabel: String = this.categoryLabel, statusKnown: Boolean = this.statusKnown,
        lastUpdatedMillis: Long = this.lastUpdatedMillis, isSaved: Boolean = this.isSaved,
        isLocalOnly: Boolean = this.isLocalOnly, isStale: Boolean = this.isStale,
        scanKey: String? = this.scanKey, estimatedEndMillis: Long? = this.estimatedEndMillis,
        hasCountdown: Boolean? = this.hasCountdown, hasFault: Boolean = this.hasFault,
        isResting: Boolean = this.isResting, isOccupied: Boolean = this.isOccupied,
        reminder: LaundryTimerUi? = this.reminder,
    ) = copy(
        deviceId, name, available, remainingMinutes, locationLabel, categoryLabel, statusKnown,
        lastUpdatedMillis, isSaved, isLocalOnly, isStale, scanKey, estimatedEndMillis, hasCountdown,
        hasFault, isResting, isOccupied, reminder, categoryCode = categoryCode,
    )

    val canFollow: Boolean get() = statusKnown && !hasFault && !isResting && !available && !isLocalOnly && !isStale && (remainingMinutes ?: 0) > 0
    val statusText: String get() = when {
        isLocalOnly -> "本地设备"
        isStale -> "状态待刷新"
        hasFault -> "设备故障"
        isResting -> "休息中"
        !statusKnown && hasCountdown == false -> "当前未运行"
        !statusKnown && hasCountdown == true -> "运行中 · 时间同步中"
        !statusKnown -> "状态待确认"
        available -> "空闲"
        canFollow -> "使用中 · 预计剩余 $remainingMinutes 分钟"
        isOccupied -> "使用中 · 剩余时间未知"
        else -> "暂不可用"
    }
}

data class LaundryTimerUi(val isPickup: Boolean, val manual: Boolean, val countdownText: String)

/** Reference prices, not an order or a quote for a particular payment method. */
class LaundryServiceOption internal constructor(
    val title: String, val durationText: String, val priceText: String, val detailText: String,
    internal val pickupMinutes: Int = 0,
    internal val quoteItem: WasherItem? = null,
) {
    val supportsSinglePayment: Boolean get() = quoteItem != null && quoteItem.amount != "0.00"
    val canSimulatePayment: Boolean get() = supportsSinglePayment
}

data class LaundryCatalog(
    val deviceId: String, val deviceName: String, val loading: Boolean,
    val options: List<LaundryServiceOption> = emptyList(),
    val errorMessage: String? = null, val selected: LaundryServiceOption? = null,
    val handoff: PangguaiHandoff? = null, val notice: String? = null,
    val canSetPickup: Boolean = false,
    val checkingPrice: Boolean = false,
    val priceNotice: String? = null,
    val checkout: WasherCheckout? = null,
    val directPaymentAvailable: Boolean = false,
)

enum class WasherCheckoutStage { PREPARING, CASHIER, CHECKING, PENDING, PAID, CANCELLED, FAILED }

/** An immutable view of a single attempt. Never exposes merchant order strings. */
class WasherCheckout internal constructor(
    val deviceName: String, val modeName: String, val priceText: String, val durationText: String,
    val stage: WasherCheckoutStage, val simulated: Boolean, val message: String,
    val canCheck: Boolean = true,
    val canResume: Boolean = false,
    val canCancel: Boolean = false,
)

enum class WasherSimulationResult { SUCCESS, CANCEL, PENDING }

data class LaundryAlert(
    val key: String, val fireAtMillis: Long, val title: String, val body: String,
    val validUntilMillis: Long,
)
data class LaundryReminderPlan(val ready: Boolean, val alerts: List<LaundryAlert>)
class PangguaiModuleEntry(config: RemoteConfigStore) : CampusModuleEntry {
    override val id = ModuleId.PANGGUAI
    override val availability = config.availabilityFor(id)
}
sealed interface PangguaiUiState {
    data object Loading : PangguaiUiState
    data object Empty : PangguaiUiState
    data class Error(val error: DomainError) : PangguaiUiState
    data class Maintenance(val notice: MaintenanceNotice) : PangguaiUiState
    data class Content(
        val devices: List<LaundryDeviceSummary>, val balanceText: String? = null,
        val isOfflineCached: Boolean = false, val inlineNotice: String? = null,
        val isRefreshing: Boolean = false, val handoff: PangguaiHandoff? = null,
        val catalog: LaundryCatalog? = null,
        val payment: WasherCheckout? = null,
        val pendingPayment: WasherCheckout? = null,
    ) : PangguaiUiState
}
enum class PangguaiPreset { LOADING, EMPTY, ERROR, MAINTENANCE, CONTENT }
sealed interface PangguaiAuthState {
    data object SignedOut : PangguaiAuthState
    data object CodeSent : PangguaiAuthState
    data object SignedIn : PangguaiAuthState
    data class Error(val error: DomainError) : PangguaiAuthState
}
sealed interface PangguaiUiEvent {
    class SendSmsCode(val phone: String) : PangguaiUiEvent { override fun toString() = "SendSmsCode([redacted])" }
    class VerifySmsLogin(val phone: String, val code: String) : PangguaiUiEvent { override fun toString() = "VerifySmsLogin([redacted])" }
    data class BindDeviceByQr(val qrContent: String) : PangguaiUiEvent { override fun toString() = "BindDeviceByQr([redacted])" }
    /** Only reports whether the OS accepted the handoff; never an order or payment result. */
    class HandoffResult(val handoff: PangguaiHandoff, val opened: Boolean) : PangguaiUiEvent
    data class OpenCatalog(val deviceId: String) : PangguaiUiEvent
    data object CloseCatalog : PangguaiUiEvent
    class SelectService(val option: LaundryServiceOption) : PangguaiUiEvent
    class PayWithAlipay(val option: LaundryServiceOption, val cashier: WasherCashier) : PangguaiUiEvent
    class ResumePayment(val checkout: WasherCheckout, val cashier: WasherCashier) : PangguaiUiEvent
    class CancelPayment(val checkout: WasherCheckout) : PangguaiUiEvent
    data object OpenPayment : PangguaiUiEvent
    class SimulatePayment(val option: LaundryServiceOption) : PangguaiUiEvent
    class SimulationResult(val checkout: WasherCheckout, val result: WasherSimulationResult) : PangguaiUiEvent
    class CheckPayment(val checkout: WasherCheckout) : PangguaiUiEvent
    class DismissCheckout(val checkout: WasherCheckout) : PangguaiUiEvent
    class StartModeTimer(val option: LaundryServiceOption) : PangguaiUiEvent
    data class RemoveSavedDevice(val deviceId: String) : PangguaiUiEvent
    data class RenameDevice(val deviceId: String, val name: String) : PangguaiUiEvent
    data class LinkDevice(val deviceId: String, val targetId: String) : PangguaiUiEvent
    // Zero follows the online estimate; 1..240 minutes is an explicit local estimate.
    data class StartReminder(val deviceId: String, val isPickup: Boolean, val minutes: Int) : PangguaiUiEvent
    data class CancelReminder(val deviceId: String) : PangguaiUiEvent
    data object SignOut : PangguaiUiEvent
    data object Refresh : PangguaiUiEvent
    data class DebugSetState(val preset: PangguaiPreset) : PangguaiUiEvent
}
class PangguaiViewModel(private val entry: PangguaiModuleEntry, private val repository: PangguaiRepository?) : ViewModel() {
    constructor(entry: PangguaiModuleEntry) : this(entry, null)
    val authState: StateFlow<PangguaiAuthState> = repository?.authState ?: MutableStateFlow(PangguaiAuthState.SignedOut).asStateFlow()
    val reminderPlan: StateFlow<LaundryReminderPlan> = repository?.reminderPlan
        ?: MutableStateFlow(LaundryReminderPlan(false, emptyList())).asStateFlow()
    private val monitoring = MutableStateFlow(false)
    fun setMonitoring(active: Boolean) { monitoring.value = active }
    private val screen = MutableStateFlow<PangguaiUiState>(PangguaiUiState.Empty)
    private fun visible(local: PangguaiUiState, flag: ModuleAvailability): PangguaiUiState =
        if (flag is ModuleAvailability.Maintenance) PangguaiUiState.Maintenance(flag.notice) else local
    val state: StateFlow<PangguaiUiState> = combine(screen, entry.availability, ::visible)
        .stateIn(viewModelScope, SharingStarted.Eagerly, visible(screen.value, entry.availability.value))
    init {
        if (repository != null) {
            viewModelScope.launch { repository.state.collect { screen.value = it } }
            viewModelScope.launch(Dispatchers.Default) {
                combine(monitoring, authState, entry.availability, repository.state) { visible, auth, flag, page ->
                    visible && auth == PangguaiAuthState.SignedIn && flag == ModuleAvailability.Active &&
                        page is PangguaiUiState.Content && !page.isRefreshing
                }.distinctUntilChanged().collectLatest { active ->
                    if (!active) return@collectLatest
                    coroutineScope {
                        launch {
                            while (isActive) {
                                repository.pollIfDue()
                                delay(30_000)
                            }
                        }
                        while (isActive) {
                            repository.tick()
                            delay(1_000)
                        }
                    }
                }
            }
            onEvent(PangguaiUiEvent.Refresh)
        }
    }
    fun onEvent(event: PangguaiUiEvent) {
        if (repository != null && event !is PangguaiUiEvent.DebugSetState) {
            if (event == PangguaiUiEvent.SignOut || entry.availability.value == ModuleAvailability.Active) {
                viewModelScope.launch(Dispatchers.Default) {
                    repository.handle(event) { entry.availability.value == ModuleAvailability.Active }
                    if ((event is PangguaiUiEvent.OpenCatalog || event is PangguaiUiEvent.BindDeviceByQr) &&
                        entry.availability.value == ModuleAvailability.Active) repository.loadPendingCatalog()
                    if (event is PangguaiUiEvent.SelectService && entry.availability.value == ModuleAvailability.Active) {
                        repository.checkSelectedPrice(event.option)
                    }
                }
            }
            return
        }
        screen.value = when (event) {
            is PangguaiUiEvent.SendSmsCode, is PangguaiUiEvent.VerifySmsLogin, PangguaiUiEvent.SignOut -> PangguaiUiState.Empty
            is PangguaiUiEvent.SimulatePayment, is PangguaiUiEvent.SimulationResult, is PangguaiUiEvent.CheckPayment,
            is PangguaiUiEvent.PayWithAlipay, is PangguaiUiEvent.ResumePayment, is PangguaiUiEvent.CancelPayment,
            PangguaiUiEvent.OpenPayment,
            is PangguaiUiEvent.DismissCheckout, is PangguaiUiEvent.OpenCatalog, PangguaiUiEvent.CloseCatalog,
            is PangguaiUiEvent.SelectService, is PangguaiUiEvent.StartModeTimer,
            is PangguaiUiEvent.BindDeviceByQr, is PangguaiUiEvent.HandoffResult, is PangguaiUiEvent.RemoveSavedDevice, is PangguaiUiEvent.RenameDevice,
            is PangguaiUiEvent.LinkDevice, is PangguaiUiEvent.StartReminder, is PangguaiUiEvent.CancelReminder -> screen.value
            PangguaiUiEvent.Refresh -> PangguaiUiState.Empty
            is PangguaiUiEvent.DebugSetState -> when (event.preset) {
                PangguaiPreset.EMPTY -> PangguaiUiState.Empty
                PangguaiPreset.LOADING -> PangguaiUiState.Loading
                PangguaiPreset.ERROR -> PangguaiUiState.Error(DomainError.NetworkUnavailable)
                PangguaiPreset.CONTENT -> PangguaiUiState.Content(listOf(LaundryDeviceSummary("preview", "洗衣机", true, null)))
                PangguaiPreset.MAINTENANCE -> PangguaiUiState.Maintenance(MaintenanceNotice("维护中", "服务暂不可用", null))
            }
        }
    }
}
