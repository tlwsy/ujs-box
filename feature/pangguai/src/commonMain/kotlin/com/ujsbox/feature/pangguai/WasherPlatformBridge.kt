package com.ujsbox.feature.pangguai

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** Single-shot callback handed to platform location bridges (e.g. iOS CoreLocation). */
class WasherLocationCallback internal constructor(
    private val deliver: (String?, String?) -> Unit,
) {
    private val completed = MutableStateFlow(false)

    fun complete(latitude: String?, longitude: String?) {
        if (completed.compareAndSet(expect = false, update = true)) {
            deliver(latitude, longitude)
        }
    }
}

/** Single-shot callback handed to platform Alipay SDK bridges (e.g. iOS AlipaySDK). */
class WasherCashierCallback internal constructor(
    private val deliver: (String?) -> Unit,
) {
    private val completed = MutableStateFlow(false)

    fun complete(resultStatus: String?) {
        if (completed.compareAndSet(expect = false, update = true)) {
            deliver(resultStatus)
        }
    }
}

/**
 * Swift-friendly factory helpers for wiring platform location and Alipay SDK delegates
 * without requiring Swift to conform directly to Kotlin `suspend` Objective-C protocols.
 */
object WasherPlatformBridge {
    fun createOrderAuthority(
        requestLocation: (WasherLocationCallback) -> Unit,
    ): WasherOrderAuthority = object : WasherOrderAuthority {
        override suspend fun authorize(
            deviceId: String,
            machineId: String,
            modeId: String,
            amount: String,
            timestampMillis: Long,
        ): WasherOrderPermit? = suspendCancellableCoroutine { continuation ->
            val callback = WasherLocationCallback { latitude, longitude ->
                if (continuation.isActive) {
                    val permit = if (latitude != null && longitude != null) {
                        WasherOrderPermit(latitude = latitude, longitude = longitude)
                    } else {
                        null
                    }
                    continuation.resume(permit)
                }
            }
            requestLocation(callback)
        }
    }

    fun createCashier(
        presentOrder: (String, WasherCashierCallback) -> Unit,
    ): WasherCashier = WasherCashier { request ->
        request.launchOnce(object : WasherAlipayLauncher {
            override suspend fun launch(orderInfo: String): String? = suspendCancellableCoroutine { continuation ->
                val callback = WasherCashierCallback { resultStatus ->
                    if (continuation.isActive) {
                        continuation.resume(resultStatus)
                    }
                }
                presentOrder(orderInfo, callback)
            }
        })
    }
}
