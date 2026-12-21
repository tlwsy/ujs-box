package com.ujsbox.app

import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import com.alipay.sdk.app.PayTask
import com.ujsbox.feature.pangguai.WasherAlipayLauncher
import com.ujsbox.feature.pangguai.WasherAlipayRequest
import com.ujsbox.feature.pangguai.WasherCashier
import com.ujsbox.feature.pangguai.WasherPaymentHint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference

/**
 * Production SDK boundary. No code in the simulation can construct a merchant
 * request. There is intentionally no Intent/QR entry point to submit raw orders.
 */
internal object PangguaiAlipay {
    private val inFlight = Mutex()

    // The shared layer may still be preparing the order when the host is recreated.
    fun cashier(activity: ComponentActivity): WasherCashier? {
        if (activity.isFinishing || activity.isDestroyed) return null
        val host = WeakReference(activity)
        return WasherCashier { request ->
            val current = host.get() ?: return@WasherCashier WasherPaymentHint.UNCERTAIN
            present(current, request)
        }
    }

    private fun ComponentActivity.canPresent() =
        !isFinishing && !isDestroyed && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)

    suspend fun present(activity: ComponentActivity, request: WasherAlipayRequest): WasherPaymentHint {
        if (!inFlight.tryLock()) return WasherPaymentHint.UNCERTAIN
        try {
            return request.launchOnce(object : WasherAlipayLauncher {
                override suspend fun launch(orderInfo: String): String? {
                    val task = withContext(Dispatchers.Main.immediate) {
                        if (activity.canPresent()) PayTask(activity) else null
                    } ?: return null
                    return withContext(Dispatchers.IO) {
                        task.payV2(orderInfo, true)?.get("resultStatus")
                    }
                }
            })
        } finally {
            inFlight.unlock()
        }
    }
}
