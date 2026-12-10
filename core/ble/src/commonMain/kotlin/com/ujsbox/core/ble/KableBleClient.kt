package com.ujsbox.core.ble

import com.juul.kable.*
import kotlin.uuid.Uuid
import kotlinx.coroutines.flow.*

internal class KableBleClient(private val inspect: suspend () -> BleState) : BleClient {
    private val status = MutableStateFlow<BleState>(BleState.Unsupported)
    override val state = status.asStateFlow()
    private val seen = MutableStateFlow(emptyMap<String, Advertisement>())
    override suspend fun refreshState() = inspect().also { status.value = it }

    override fun scan(namePrefix: String?) = flow {
        check(refreshState() == BleState.Ready) { "Bluetooth is unavailable" }
        Scanner().advertisements.collect { item ->
            if (namePrefix == null || item.name?.startsWith(namePrefix, ignoreCase = true) == true) {
                val id = "${item.identifier}"
                seen.update { (it - id + (id to item)).entries.toList().takeLast(128).associate { entry -> entry.toPair() } }
                emit(BleAdvertisement(id, item.name, item.rssi))
            }
        }
    }
    override suspend fun connect(identifier: String): BleGattSession {
        check(refreshState() == BleState.Ready) { "Bluetooth is unavailable" }
        val device = Peripheral(requireNotNull(seen.value[identifier]) { "Scan the device before connecting" })
        try {
            device.connect()
            return Gatt(device)
        } catch (failure: Throwable) {
            device.close()
            throw failure
        }
    }
    private class Gatt(val device: Peripheral) : BleGattSession {
        override suspend fun write(serviceUuid: String, characteristicUuid: String, data: ByteArray, withResponse: Boolean) =
            device.write(characteristicOf(Uuid.parse(serviceUuid), Uuid.parse(characteristicUuid)), data,
                if (withResponse) WriteType.WithResponse else WriteType.WithoutResponse)
        override fun observe(serviceUuid: String, characteristicUuid: String) = device.observe(characteristicOf(Uuid.parse(serviceUuid), Uuid.parse(characteristicUuid)))
        override suspend fun disconnect() { try { device.disconnect() } finally { device.close() } }
    }
}
