package com.ujsbox.feature.card

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlin.time.TimeSource

/** A slow request consumes the lifetime too. Withdraw the old value before each refresh starts. */
internal suspend fun displayCodes(
    methods: List<PayMethod>, selected: PayMethod,
    issue: suspend () -> PaymentPayload, publish: (PaymentCodeUiState) -> Unit,
) {
    while (true) {
        currentCoroutineContext().ensureActive()
        publish(PaymentCodeUiState.Loading)
        val start = TimeSource.Monotonic.markNow()
        val code = issue()
        val refreshAt = minOf(4, code.ttl / 3)
        var displayed = false
        while (true) {
            currentCoroutineContext().ensureActive()
            val left = code.ttl * 1000L - start.elapsedNow().inWholeMilliseconds
            val remaining = ((left + 999L) / 1000L).toInt()
            if (remaining <= refreshAt) break
            displayed = true
            publish(PaymentCodeUiState.Ready(code.value, selected.choice.name, methods.map { it.choice },
                selected.choice.id, remaining, code.ttl))
            delay(left - (remaining - 1) * 1000L)
        }
        if (!displayed) {
            publish(PaymentCodeUiState.Expired("付款码已失效，请重新获取"))
            return
        }
    }
}
