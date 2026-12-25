package com.ujsbox.feature.quzhi

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ujsbox.core.common.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

class BathViewModel(
    private val entry: BathModuleEntry,
    private val repository: BathRepository,
) : ViewModel() {
    private val scope = CoroutineScope(viewModelScope.coroutineContext + Dispatchers.Default.limitedParallelism(1))
    private val operations = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext.job))
    private val preview = MutableStateFlow<BathUiState?>(null)
    private val started = MutableStateFlow(false)
    private val dryer = repository.dryer
    private val live = combine(repository.logistics, dryer.state, repository.alerts, ::BathDashboard)

    private fun present(data: BathDashboard): BathUiState {
        val bath = data.logistics
        val campus = data.dryer
        if (bath.account == BathAccountStatus.SIGNED_IN || campus.account == BathAccountStatus.SIGNED_IN)
            return BathUiState.Content(data)
        if (bath.busy || campus.busy) return BathUiState.Loading
        val error = bath.error ?: campus.error
        return if (error != null) BathUiState.Error(error, data) else BathUiState.Empty(data)
    }

    val state: StateFlow<BathUiState> = combine(live, entry.availability, preview, started) { data, flag, sample, ready ->
        when {
            flag is ModuleAvailability.Maintenance -> BathUiState.Maintenance(flag.notice)
            sample != null -> sample
            !ready -> BathUiState.Loading
            else -> present(data)
        }
    }.stateIn(scope, SharingStarted.Eagerly, BathUiState.Loading)

    val headline: StateFlow<BathHeadlineSnapshot> = state.map {
        when (it) {
            is BathUiState.Content -> it.data.headline()
            is BathUiState.Maintenance -> BathHeadlineSnapshot(isMaintenance = true)
            else -> BathHeadlineSnapshot()
        }
    }.stateIn(scope, SharingStarted.Eagerly, BathHeadlineSnapshot())

    init {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            entry.availability.collect { flag ->
                if (flag is ModuleAvailability.Maintenance) {
                    preview.value = null
                    operations.coroutineContext.cancelChildren()
                    repository.pause()
                    dryer.clear()
                } else if (started.value) onEvent(BathUiEvent.Refresh)
            }
        }
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            dryer.revision.collect {
                if (started.value && entry.availability.value == ModuleAvailability.Active)
                    operations.launch { dryer.handle(BathUiEvent.RefreshDryer) }
            }
        }
        scope.launch {
            dryer.state.map { it.candidate }.distinctUntilChanged().collectLatest { candidate ->
                if (candidate != null) while (isActive) {
                    delay(1000)
                    dryer.tick()
                }
            }
        }
    }

    fun onEvent(event: BathUiEvent) {
        if (entry.availability.value != ModuleAvailability.Active) return
        if (event is BathUiEvent.DebugSetState) {
            preview.value = bathSample(event.preset)
            return
        }
        preview.value = null
        if (event == BathUiEvent.LoadInitial && started.value) return
        started.value = true
        when (event) {
            BathUiEvent.LoadInitial, BathUiEvent.Refresh -> {
                loadLogistics(event)
                operations.launch { dryer.handle(BathUiEvent.RefreshDryer) }
            }
            BathUiEvent.RefreshDryer, BathUiEvent.GenerateDryerCode, BathUiEvent.CancelDryerCode,
            BathUiEvent.ConfirmDryerCode, is BathUiEvent.SetDryerEnabled -> operations.launch { dryer.handle(event) }
            else -> loadLogistics(event)
        }
    }

    private fun loadLogistics(event: BathUiEvent) {
        operations.launch {
            try {
                if (event is BathUiEvent.UpdateAlerts)
                    repository.updateAlerts(BathAlerts(event.alertsEnabled, event.lowBalanceThresholdFen))
                else repository.handle(event)
            } catch (e: Exception) {
                val error = e.bathError()
                repository.logistics.update { it.copy(error = error, busy = false) }
            }
        }
    }
}

private fun bathSample(preset: BathPreset): BathUiState {
    val data = BathDashboard()
    val offline = preset == BathPreset.OFFLINE
    val time = 1_780_000_000_000L
    val code = when (preset) {
        BathPreset.NEEDS_PREFIX -> BathCode(BathCodeStatus.NEEDS_PREFIX, suffix = "789", lastSyncedEpochMillis = time)
        BathPreset.OFFLINE -> BathCode(BathCodeStatus.CACHED_ENABLED, isFromCache = true, lastSyncedEpochMillis = time)
        else -> BathCode(BathCodeStatus.ENABLED, "24680789", lastSyncedEpochMillis = time)
    }
    val bill = BathBill(BathSource.LOGISTICS, BathBillKind.BATH, bathDate(time), "洗浴", -125L, 850L)
    val ledger = BathLedger(listOf(bill), 850L, BathBalanceSource.LAST_TRANSACTION, 1, false, offline, time)
    val logistics = BathLogistics(BathAccountStatus.SIGNED_IN, "1** **** ****",
        listOf(BathProject("43", "一区"), BathProject("44", "二区")), "43", code, ledger,
        error = if (offline) DomainError.NetworkUnavailable else null)
    return when (preset) {
        BathPreset.LOADING -> BathUiState.Loading
        BathPreset.EMPTY -> BathUiState.Empty(data)
        BathPreset.ERROR -> BathUiState.Error(DomainError.NetworkUnavailable, data)
        BathPreset.EXPIRED -> {
            val error = DomainError.AuthExpired("趣智后勤登录已失效，请重新登录")
            BathUiState.Error(error, data.copy(logistics = BathLogistics(BathAccountStatus.EXPIRED, error = error)))
        }
        BathPreset.MAINTENANCE -> BathUiState.Maintenance(MaintenanceNotice("维护中", "洗浴热水暂不可用", null))
        else -> BathUiState.Content(data.copy(logistics = logistics, dryer = if (offline) BathDryer() else
            BathDryer(BathAccountStatus.SIGNED_IN, BathCode(BathCodeStatus.DISABLED), resetAllowed = true, remainTimes = 2)))
    }
}
