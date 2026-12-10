package com.ujsbox.feature.portal

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ujsbox.core.common.*
import kotlinx.coroutines.flow.*

data class PortalServiceEntry(val serviceId: String, val title: String, val subtitle: String)
class PortalModuleEntry(config: RemoteConfigStore) : CampusModuleEntry {
    override val id = ModuleId.PORTAL
    override val availability = config.availabilityFor(id)
}
sealed interface PortalUiState {
    data object Loading : PortalUiState
    data object Empty : PortalUiState
    data class Error(val error: DomainError) : PortalUiState
    data class VpnConflict(val error: DomainError.VpnConflict) : PortalUiState
    data class Content(val services: List<PortalServiceEntry>) : PortalUiState
}
enum class PortalPreset { LOADING, EMPTY, ERROR, VPN_CONFLICT, CONTENT }
sealed interface PortalUiEvent {
    data object Refresh : PortalUiEvent
    data class DebugSetState(val preset: PortalPreset) : PortalUiEvent
    data object RetryAfterVpnConflict : PortalUiEvent
    data object IgnoreVpnConflictAndRetry : PortalUiEvent
}
class PortalViewModel() : ViewModel() {
    private val screen = MutableStateFlow<PortalUiState>(PortalUiState.Empty)
    val state: StateFlow<PortalUiState> = screen.asStateFlow()
    fun onEvent(event: PortalUiEvent) {
        screen.value = when (event) {
            PortalUiEvent.RetryAfterVpnConflict, PortalUiEvent.IgnoreVpnConflictAndRetry,
            PortalUiEvent.Refresh -> PortalUiState.Empty
            is PortalUiEvent.DebugSetState -> when (event.preset) {
                PortalPreset.EMPTY -> PortalUiState.Empty
                PortalPreset.LOADING -> PortalUiState.Loading
                PortalPreset.ERROR -> PortalUiState.Error(DomainError.NetworkUnavailable)
                PortalPreset.CONTENT -> PortalUiState.Content(listOf(PortalServiceEntry("preview", "图书馆", "校园服务")))
                PortalPreset.VPN_CONFLICT -> PortalUiState.VpnConflict(DomainError.VpnConflict("校园服务暂不可达", true))
            }
        }
    }
}
