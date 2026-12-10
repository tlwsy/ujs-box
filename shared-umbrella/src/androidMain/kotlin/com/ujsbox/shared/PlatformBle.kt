package com.ujsbox.shared

import com.ujsbox.core.ble.*
import com.ujsbox.core.network.NetworkPlatformContext

internal actual fun createPlatformBleClient(network: NetworkPlatformContext): BleClient = createBleClient(BlePlatformContext(network.context))
