@file:OptIn(ExperimentalForeignApi::class)

package com.ujsbox.core.ble

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import platform.CoreBluetooth.*
import platform.Foundation.NSBundle
import platform.darwin.NSObject

actual class BlePlatformContext

actual fun createBleClient(context: BlePlatformContext): BleClient {
    // CoreBluetooth holds its delegate weakly. Keep it alive for the lifetime of this client.
    val delegate = CentralDelegate()
    return KableBleClient { withContext(Dispatchers.Main.immediate) { delegate.inspect() } }
}

private class CentralDelegate : NSObject(), CBCentralManagerDelegateProtocol {
    private val monitor = BleAuthorizationMonitor {
        when (CBManager.authorization) {
            CBManagerAuthorizationNotDetermined -> BleAuthorization.NOT_DETERMINED
            CBManagerAuthorizationAllowedAlways -> BleAuthorization.ALLOWED
            CBManagerAuthorizationRestricted -> BleAuthorization.RESTRICTED
            CBManagerAuthorizationDenied -> BleAuthorization.DENIED
            else -> BleAuthorization.DENIED
        }
    }
    // A null queue delivers delegate updates on main, serialized with inspect and initialization.
    private val manager by lazy {
        CBCentralManager(this, null, mapOf(CBCentralManagerOptionShowPowerAlertKey to false))
    }

    suspend fun inspect(): BleState {
        val usage = NSBundle.mainBundle.objectForInfoDictionaryKey("NSBluetoothAlwaysUsageDescription") as? String
        return monitor.inspect(usage) { manager }
    }

    override fun centralManagerDidUpdateState(central: CBCentralManager) {
        monitor.didUpdateState(when (central.state) {
            CBManagerStateUnknown -> BleManagerState.UNKNOWN
            CBManagerStatePoweredOn -> BleManagerState.POWERED_ON
            CBManagerStatePoweredOff -> BleManagerState.POWERED_OFF
            CBManagerStateUnauthorized -> BleManagerState.UNAUTHORIZED
            else -> BleManagerState.UNSUPPORTED
        })
    }
}
