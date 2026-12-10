package com.ujsbox.feature.portal

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ujsbox.core.common.*
import com.ujsbox.schoolauth.CampusFailure
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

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
    data class OpenService(val serviceId: String) : PortalUiEvent
    data object DismissLaunchPlan : PortalUiEvent
}
class PortalViewModel(private val repository: PortalRepository?) : ViewModel() {
    constructor() : this(null)
    private val screen = MutableStateFlow<PortalUiState>(repository?.let { PortalUiState.Content(it.catalog) } ?: PortalUiState.Empty)
    val state = screen.asStateFlow()
    private val plan = MutableStateFlow<PortalLaunchPlan?>(null)
    val activeLaunchPlan = plan.asStateFlow()
    private var operation: Job? = null
    private var pendingService: String? = null
    init {
        if (repository != null) viewModelScope.launch {
            try {
                withContext(Dispatchers.Default) { repository.launchContext }.drop(1).collect {
                    dismiss()
                    screen.value = PortalUiState.Content(repository.catalog)
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) {
                dismiss()
                screen.value = PortalUiState.Error(DomainError.Unknown("无法读取本机校园会话"))
            }
        }
    }
    fun onEvent(event: PortalUiEvent) {
        when (event) {
            PortalUiEvent.Refresh -> load(null, false)
            PortalUiEvent.RetryAfterVpnConflict -> load(pendingService, false)
            PortalUiEvent.IgnoreVpnConflictAndRetry -> load(pendingService, true)
            is PortalUiEvent.OpenService -> load(event.serviceId, false)
            PortalUiEvent.DismissLaunchPlan -> {
                dismiss()
                repository?.let { screen.value = PortalUiState.Content(it.catalog) }
            }
            is PortalUiEvent.DebugSetState -> {
                dismiss()
                screen.value = when (event.preset) {
                    PortalPreset.EMPTY -> PortalUiState.Empty
                    PortalPreset.LOADING -> PortalUiState.Loading
                    PortalPreset.ERROR -> PortalUiState.Error(DomainError.NetworkUnavailable)
                    PortalPreset.CONTENT -> PortalUiState.Content(repository?.catalog ?: listOf(PortalServiceEntry("preview", "图书馆", "校园服务")))
                    PortalPreset.VPN_CONFLICT -> PortalUiState.VpnConflict(DomainError.VpnConflict("校园服务暂不可达", true))
                }
            }
        }
    }
    private fun dismiss() {
        operation?.cancel()
        plan.value = null
        pendingService = null
    }
    private fun load(serviceId: String?, ignore: Boolean) {
        dismiss()
        val repo = repository ?: run { screen.value = PortalUiState.Empty; return }
        screen.value = PortalUiState.Loading
        operation = viewModelScope.launch {
            try {
                if (serviceId == null) screen.value = PortalUiState.Content(repo.refresh(ignore))
                else {
                    val launch = repo.open(serviceId, ignore)
                    screen.value = PortalUiState.Content(repo.catalog)
                    plan.value = launch
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (e: Exception) {
                val error = (e as? CampusFailure)?.error ?: DomainError.Unknown("校园服务暂不可用")
                screen.value = if (error is DomainError.VpnConflict) {
                    pendingService = serviceId
                    PortalUiState.VpnConflict(error)
                } else PortalUiState.Error(error)
            }
        }
    }
}
