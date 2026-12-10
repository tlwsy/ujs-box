package com.ujsbox.core.ble

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.delay
import platform.CoreBluetooth.*
import platform.Foundation.NSBundle

actual class BlePlatformContext
@OptIn(ExperimentalForeignApi::class)
actual fun createBleClient(context: BlePlatformContext): BleClient {
    val manager by lazy { CBCentralManager(null, null, mapOf(CBCentralManagerOptionShowPowerAlertKey to false)) }
    return KableBleClient {
        if ((NSBundle.mainBundle.objectForInfoDictionaryKey("NSBluetoothAlwaysUsageDescription") as? String).isNullOrBlank()) BleState.PermissionRequired
        else if (CBManager.authorization != CBManagerAuthorizationAllowedAlways) BleState.PermissionRequired
        else {
            var retries = 20
            while (manager.state == CBManagerStateUnknown && retries-- > 0) delay(50)
            when (manager.state) {
                CBManagerStatePoweredOn -> BleState.Ready
                CBManagerStatePoweredOff -> BleState.BluetoothDisabled
                CBManagerStateUnauthorized -> BleState.PermissionRequired
                else -> BleState.Unsupported
            }
        }
    }
}
