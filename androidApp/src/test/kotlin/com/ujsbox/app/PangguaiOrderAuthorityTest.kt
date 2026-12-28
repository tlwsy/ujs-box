package com.ujsbox.app

import android.app.Application
import android.location.Location
import android.os.CancellationSignal
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, sdk = [35])
class PangguaiOrderAuthorityTest {
    private val providers = listOf("fused", "network", "gps")

    private fun fix(lat: Double = 1.0, lon: Double = 2.0) = Location("test").apply {
        latitude = lat
        longitude = lon
    }

    private fun locationTest(block: suspend CoroutineScope.() -> Unit) = runBlocking {
        withTimeout(5_000L, block)
    }

    private suspend fun race(vararg actions: () -> Unit) = coroutineScope {
        val start = CyclicBarrier(actions.size)
        for (action in actions) launch(Dispatchers.IO) {
            start.await(3, TimeUnit.SECONDS)
            action()
        }
    }

    @Test
    fun concurrentFixesChooseOneWinnerAndCancelEverySibling() = locationTest {
        val signals = mutableListOf<CancellationSignal>()
        val callbacks = mutableListOf<(Location?) -> Unit>()
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            awaitWasherLocation(providers) { _, signal, callback ->
                signals += signal
                callbacks += callback
                signal.setOnCancelListener { callback(null) }
            }
        }
        val first = fix()
        val second = fix(3.0)
        race({ callbacks[0](first) }, { callbacks[1](second) })
        val winner = result.await()
        assertTrue(winner === first || winner === second)
        val winnerIndex = if (winner === first) 0 else 1
        assertFalse(signals[winnerIndex].isCanceled)
        assertTrue(signals.filterIndexed { index, _ -> index != winnerIndex }.all { it.isCanceled })
        callbacks[2](fix())
        assertSame(winner, result.await())
    }

    @Test
    fun nullAndNonFiniteFixesWaitForAnotherProvider() = locationTest {
        val valid = fix()
        val result = awaitWasherLocation(providers) { provider, _, callback ->
            when (provider) {
                "fused" -> callback(null)
                "network" -> callback(fix(Double.NaN))
                else -> callback(valid)
            }
        }
        assertSame(valid, result)
    }

    @Test
    fun concurrentFailuresAndPermissionDenialExhaustProvidersOnce() = locationTest {
        val callbacks = mutableListOf<(Location?) -> Unit>()
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            awaitWasherLocation(providers) { provider, _, callback ->
                if (provider == "gps") throw SecurityException()
                callbacks += callback
            }
        }
        race({ callbacks[0](null) }, { callbacks[1](fix(lon = Double.POSITIVE_INFINITY)) })
        assertNull(result.await())
    }

    @Test
    fun permissionDenialFallsBackOrReturnsNullIfAllDenied() = locationTest {
        val valid = fix()
        assertSame(valid, awaitWasherLocation(providers) { provider, _, callback ->
            if (provider == "fused") throw SecurityException()
            callback(valid)
        })
        assertNull(awaitWasherLocation(providers) { _, _, _ -> throw SecurityException() })
    }

    @Test
    fun cancellationBeforeRegistrationStartsNoRequests() = locationTest {
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            cancel()
            awaitWasherLocation(providers) { _, _, _ -> error("Already cancelled") }
        }
        job.join()
        assertTrue(job.isCancelled)
    }

    @Test
    fun cancellationDuringRegistrationReachesLateListenerAndStopsRegistration() = locationTest {
        val started = CompletableDeferred<CancellationSignal>()
        val proceed = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        val job = launch(Dispatchers.IO) {
            awaitWasherLocation(providers) { provider, signal, callback ->
                check(provider == "fused")
                started.complete(signal)
                check(proceed.await(3, TimeUnit.SECONDS))
                signal.setOnCancelListener { cancelled.countDown() }
                callback(fix())
                signal.throwIfCanceled()
            }
        }
        val signal = started.await()
        job.cancel()
        proceed.countDown()
        job.join()
        assertTrue(job.isCancelled)
        assertTrue(signal.isCanceled)
        assertTrue(cancelled.count == 0L)
    }

    @Test
    fun cancellationRacingWithCallbacksCancelsAllPendingSignals() = locationTest {
        val signals = mutableListOf<CancellationSignal>()
        val callbacks = mutableListOf<(Location?) -> Unit>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            awaitWasherLocation(providers) { _, signal, callback ->
                signals += signal
                callbacks += callback
            }
        }
        race({ job.cancel() }, { callbacks[0](null) }, { callbacks[1](fix(Double.NaN)) })
        job.join()
        callbacks[2](fix())
        assertTrue(job.isCancelled)
        assertTrue(signals.all { it.isCanceled })
    }
}
