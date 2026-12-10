package com.ujsbox.feature.pangguai

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ujsbox.core.common.*
import kotlinx.coroutines.flow.*

data class LaundryDeviceSummary(val deviceId: String, val name: String, val available: Boolean, val remainingMinutes: Int?)
class PangguaiModuleEntry(config: RemoteConfigStore) : CampusModuleEntry {
    override val id = ModuleId.PANGGUAI
    override val availability = config.availabilityFor(id)
}
sealed interface PangguaiUiState {
    data object Loading : PangguaiUiState
    data object Empty : PangguaiUiState
    data class Error(val error: DomainError) : PangguaiUiState
    data class Maintenance(val notice: MaintenanceNotice) : PangguaiUiState
    data class Content(val devices: List<LaundryDeviceSummary>) : PangguaiUiState
}
enum class PangguaiPreset { LOADING, EMPTY, ERROR, MAINTENANCE, CONTENT }
sealed interface PangguaiUiEvent {
    data object Refresh : PangguaiUiEvent
    data class DebugSetState(val preset: PangguaiPreset) : PangguaiUiEvent
}
class PangguaiViewModel(entry: PangguaiModuleEntry) : ViewModel() {
    private val screen = MutableStateFlow<PangguaiUiState>(PangguaiUiState.Empty)
    private fun visible(local: PangguaiUiState, flag: ModuleAvailability): PangguaiUiState =
        if (flag is ModuleAvailability.Maintenance) PangguaiUiState.Maintenance(flag.notice) else local
    val state: StateFlow<PangguaiUiState> = combine(screen, entry.availability, ::visible)
        .stateIn(viewModelScope, SharingStarted.Eagerly, visible(screen.value, entry.availability.value))
    fun onEvent(event: PangguaiUiEvent) {
        screen.value = when (event) {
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
