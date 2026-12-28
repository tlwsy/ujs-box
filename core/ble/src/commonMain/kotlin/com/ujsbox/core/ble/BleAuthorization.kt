package com.ujsbox.core.ble

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

internal enum class BleAuthorization { NOT_DETERMINED, DENIED, RESTRICTED, ALLOWED }
internal enum class BleManagerState { UNKNOWN, POWERED_ON, POWERED_OFF, UNAUTHORIZED, UNSUPPORTED }

/** One monitor per central. A cancelled waiter must not consume another waiter's callback. */
internal class BleAuthorizationMonitor(private val authorization: () -> BleAuthorization) {
    private val updates = MutableStateFlow<BleState?>(null)

    fun didUpdateState(state: BleManagerState) {
        updates.value = when (authorization()) {
            BleAuthorization.DENIED, BleAuthorization.RESTRICTED -> BleState.PermissionRequired
            // Do not treat a provisional unauthorized state as the user's response to the prompt.
            BleAuthorization.NOT_DETERMINED -> if (state == BleManagerState.UNSUPPORTED) BleState.Unsupported else null
            BleAuthorization.ALLOWED -> when (state) {
                BleManagerState.UNKNOWN -> null
                BleManagerState.POWERED_ON -> BleState.Ready
                BleManagerState.POWERED_OFF -> BleState.BluetoothDisabled
                BleManagerState.UNAUTHORIZED -> BleState.PermissionRequired
                BleManagerState.UNSUPPORTED -> BleState.Unsupported
            }
        }
    }

    suspend fun inspect(usageDescription: String?, timeoutMillis: Long = 60_000, ensureManager: () -> Unit): BleState {
        if (usageDescription.isNullOrBlank()) return BleState.PermissionRequired
        when (authorization()) {
            BleAuthorization.DENIED, BleAuthorization.RESTRICTED -> return BleState.PermissionRequired
            BleAuthorization.NOT_DETERMINED -> updates.value = null
            BleAuthorization.ALLOWED -> Unit
        }
        ensureManager()
        return withTimeoutOrNull(timeoutMillis) { updates.filterNotNull().first() }
            ?: if (authorization() == BleAuthorization.ALLOWED) BleState.Unsupported else BleState.PermissionRequired
    }
}
