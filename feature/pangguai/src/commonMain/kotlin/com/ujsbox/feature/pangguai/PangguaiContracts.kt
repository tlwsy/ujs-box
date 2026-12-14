package com.ujsbox.feature.pangguai

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ujsbox.core.common.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.*

@kotlinx.serialization.Serializable
data class LaundryDeviceSummary(val deviceId: String, val name: String, val available: Boolean, val remainingMinutes: Int?,
    val locationLabel: String = "", val categoryLabel: String = "",
    val statusKnown: Boolean = false, val lastUpdatedMillis: Long = 0,
    val isSaved: Boolean = false, val isLocalOnly: Boolean = false, val isStale: Boolean = false,
    internal val scanKey: String? = null, internal val estimatedEndMillis: Long? = null,
    internal val hasCountdown: Boolean? = null,
    val hasFault: Boolean = false,
    @kotlinx.serialization.Transient val reminder: LaundryTimerUi? = null,
) {
    val canFollow: Boolean get() = statusKnown && !hasFault && !available && !isLocalOnly && !isStale && (remainingMinutes ?: 0) > 0
    val statusText: String get() = when {
        isLocalOnly -> "仅本机识别 · 未关联在线设备"
        isStale -> "状态待更新"
        hasFault -> "设备故障 · 暂不可用"
        !statusKnown && hasCountdown == false -> "暂无倒计时 · 空闲待确认"
        !statusKnown && hasCountdown == true -> "检测到计时 · 剩余时间待确认"
        !statusKnown -> "状态未知"
        available -> "空闲"
        canFollow -> "使用中 · 预计剩余 $remainingMinutes 分钟"
        else -> "暂不可用 · 剩余时间未知"
    }
}

data class LaundryTimerUi(val isPickup: Boolean, val manual: Boolean, val countdownText: String)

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
    data class Content(val devices: List<LaundryDeviceSummary>, val balanceText: String? = null, val isOfflineCached: Boolean = false, val inlineNotice: String? = null, val isRefreshing: Boolean = false) : PangguaiUiState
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
                combine(monitoring, authState, entry.availability) { visible, auth, flag ->
                    visible && auth == PangguaiAuthState.SignedIn && flag == ModuleAvailability.Active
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
                viewModelScope.launch(Dispatchers.Default) { repository.handle(event) }
            }
            return
        }
        screen.value = when (event) {
            is PangguaiUiEvent.SendSmsCode, is PangguaiUiEvent.VerifySmsLogin, PangguaiUiEvent.SignOut -> PangguaiUiState.Empty
            is PangguaiUiEvent.BindDeviceByQr, is PangguaiUiEvent.RemoveSavedDevice, is PangguaiUiEvent.RenameDevice,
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
