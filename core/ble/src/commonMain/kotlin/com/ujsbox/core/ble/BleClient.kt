package com.ujsbox.core.ble

import kotlinx.coroutines.flow.*
sealed interface BleState {
    data object Ready : BleState
    data object BluetoothDisabled : BleState
    data object PermissionRequired : BleState
    data object Unsupported : BleState
}
interface BleClient { val state: StateFlow<BleState>; suspend fun refreshState(): BleState }
class StubBleClient(initial: BleState) : BleClient {
    override val state = MutableStateFlow(initial).asStateFlow()
    override suspend fun refreshState(): BleState = state.value
}
