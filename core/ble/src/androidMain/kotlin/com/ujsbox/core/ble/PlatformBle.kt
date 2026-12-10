package com.ujsbox.core.ble

import android.Manifest.permission
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

actual class BlePlatformContext(val context: Context)
actual fun createBleClient(context: BlePlatformContext): BleClient = KableBleClient {
    val app = context.context.applicationContext
    val manager = app.getSystemService(BluetoothManager::class.java)
    val permissions = if (Build.VERSION.SDK_INT >= 31) listOf(permission.BLUETOOTH_SCAN, permission.BLUETOOTH_CONNECT)
        else listOf(permission.ACCESS_FINE_LOCATION)
    when {
        !app.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE) -> BleState.Unsupported
        permissions.any { app.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED } -> BleState.PermissionRequired
        else -> try {
            when (manager?.adapter?.isEnabled) {
                true -> BleState.Ready
                false -> BleState.BluetoothDisabled
                null -> BleState.Unsupported
            }
        } catch (_: SecurityException) { BleState.PermissionRequired }
    }
}
