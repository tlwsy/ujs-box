package com.ujsbox.core.ble

import kotlinx.coroutines.flow.*
sealed interface BleState {
    data object Ready : BleState
    data object BluetoothDisabled : BleState
    data object PermissionRequired : BleState
    data object Unsupported : BleState
}
data class BleAdvertisement(val identifier: String, val name: String?, val rssi: Int)
interface BleGattSession {
    suspend fun write(serviceUuid: String, characteristicUuid: String, data: ByteArray, withResponse: Boolean = true)
    fun observe(serviceUuid: String, characteristicUuid: String): Flow<ByteArray>
    suspend fun disconnect()
}
interface BleClient {
    val state: StateFlow<BleState>
    suspend fun refreshState(): BleState
    fun scan(namePrefix: String? = null): Flow<BleAdvertisement> = emptyFlow()
    suspend fun connect(identifier: String): BleGattSession = throw UnsupportedOperationException("BLE GATT is unavailable")
}
expect class BlePlatformContext
expect fun createBleClient(context: BlePlatformContext): BleClient
class StubBleClient(initial: BleState) : BleClient {
    override val state = MutableStateFlow(initial).asStateFlow()
    override suspend fun refreshState(): BleState = state.value
    override fun scan(namePrefix: String?): Flow<BleAdvertisement> = flow {
        check(refreshState() == BleState.Ready) { "Bluetooth is unavailable" }
    }
}
