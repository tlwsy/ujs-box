package com.ujsbox.feature.pangguai

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ujsbox.core.common.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.*

@kotlinx.serialization.Serializable
data class LaundryDeviceSummary(val deviceId: String, val name: String, val available: Boolean, val remainingMinutes: Int?,
    val locationLabel: String = "", val categoryLabel: String = "")
class PangguaiModuleEntry(config: RemoteConfigStore) : CampusModuleEntry {
    override val id = ModuleId.PANGGUAI
    override val availability = config.availabilityFor(id)
}
sealed interface PangguaiUiState {
    data object Loading : PangguaiUiState
    data object Empty : PangguaiUiState
    data class Error(val error: DomainError) : PangguaiUiState
    data class Maintenance(val notice: MaintenanceNotice) : PangguaiUiState
    data class Content(val devices: List<LaundryDeviceSummary>, val balanceText: String? = null, val isOfflineCached: Boolean = false, val inlineNotice: String? = null) : PangguaiUiState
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
    data object SignOut : PangguaiUiEvent
    data object Refresh : PangguaiUiEvent
    data class DebugSetState(val preset: PangguaiPreset) : PangguaiUiEvent
}
class PangguaiViewModel(private val entry: PangguaiModuleEntry, private val repository: PangguaiRepository?) : ViewModel() {
    constructor(entry: PangguaiModuleEntry) : this(entry, null)
    val authState: StateFlow<PangguaiAuthState> = repository?.authState ?: MutableStateFlow(PangguaiAuthState.SignedOut).asStateFlow()
    private val screen = MutableStateFlow<PangguaiUiState>(PangguaiUiState.Empty)
    private fun visible(local: PangguaiUiState, flag: ModuleAvailability): PangguaiUiState =
        if (flag is ModuleAvailability.Maintenance) PangguaiUiState.Maintenance(flag.notice) else local
    val state: StateFlow<PangguaiUiState> = combine(screen, entry.availability, ::visible)
        .stateIn(viewModelScope, SharingStarted.Eagerly, visible(screen.value, entry.availability.value))
    init {
        if (repository != null) {
            viewModelScope.launch { repository.state.collect { screen.value = it } }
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
            is PangguaiUiEvent.BindDeviceByQr, is PangguaiUiEvent.RemoveSavedDevice -> screen.value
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
