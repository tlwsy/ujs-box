package com.ujsbox.feature.quzhi

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ujsbox.core.common.*
import kotlinx.coroutines.flow.*

class QuzhiViewModel(private val controller: WaterSessionController, entry: QuzhiModuleEntry) : ViewModel() {
    val accountState = controller.accountState
    val bleScanResults = controller.bleScanResults
    private val preview = MutableStateFlow<WaterSessionUiState?>(null)
    private fun visible(live: WaterSessionUiState, flag: ModuleAvailability, sample: WaterSessionUiState?): WaterSessionUiState {
        if (live !is WaterSessionUiState.Idle && live !is WaterSessionUiState.Settled) return live
        if (flag is ModuleAvailability.Maintenance) return WaterSessionUiState.Maintenance(flag.notice)
        return if (live is WaterSessionUiState.Idle) sample ?: live else live
    }
    val state: StateFlow<WaterSessionUiState> = combine(controller.state, entry.availability, preview, ::visible)
        .stateIn(viewModelScope, SharingStarted.Eagerly, visible(controller.state.value, entry.availability.value, null))
    fun onEvent(event: WaterSessionUiEvent) {
        if (event is WaterSessionUiEvent.DebugSetState) {
            preview.value = sample(event.preset)
        } else {
            preview.value = null
            controller.dispatch(event)
        }
    }
    private fun sample(preset: WaterPreset): WaterSessionUiState {
        val s = WaterSessionSnapshot("preview", "preview", WaterChannel.CLOUD_4G, WaterPhase.DISPENSING, WaterStopTrigger.UNKNOWN, 12, 3)
        return when (preset) {
            WaterPreset.LOADING -> WaterSessionUiState.Loading
            WaterPreset.IDLE -> WaterSessionUiState.Idle(listOf(WaterDeviceSummary("preview", "饮水机")))
            WaterPreset.STARTING -> WaterSessionUiState.Starting(s.copy(phase = WaterPhase.STARTING))
            WaterPreset.DISPENSING -> WaterSessionUiState.Dispensing(s)
            WaterPreset.STOPPING -> WaterSessionUiState.StoppingConfirming(s.copy(phase = WaterPhase.STOPPING, stopTrigger = WaterStopTrigger.APP_BUTTON))
            WaterPreset.RECONCILING -> WaterSessionUiState.ReconcilingUnsettled(
                s.copy(phase = WaterPhase.RECONCILING), DomainError.Unknown(WaterRecoveryReason.BILL_NOT_FOUND.message),
                WaterRecoveryReason.BILL_NOT_FOUND, canBindOrder = true
            )
            WaterPreset.SETTLED -> WaterSessionUiState.Settled(s.copy(phase = WaterPhase.SETTLED, stopTrigger = WaterStopTrigger.DEVICE_PHYSICAL_BUTTON))
            WaterPreset.BLE_PERMISSION -> WaterSessionUiState.BlePermissionNeeded(s, DomainError.BluetoothPermissionDenied)
            WaterPreset.ERROR -> WaterSessionUiState.Error(DomainError.NetworkUnavailable)
            WaterPreset.MAINTENANCE -> WaterSessionUiState.Maintenance(MaintenanceNotice("维护中", "服务暂不可用", null))
        }
    }
}
