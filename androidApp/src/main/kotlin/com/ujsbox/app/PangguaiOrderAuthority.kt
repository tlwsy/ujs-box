package com.ujsbox.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Looper
import android.os.OperationCanceledException
import androidx.core.content.ContextCompat
import com.ujsbox.feature.pangguai.WasherOrderAuthority
import com.ujsbox.feature.pangguai.WasherOrderPermit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.coroutines.resume

/**
 * Provides fresh, user-consented location coordinates for Pangguai order risk signing.
 * Never accesses or handles account credentials, tokens, or payment payloads.
 */
internal class AndroidWasherOrderAuthority(
    private val context: Context,
) : WasherOrderAuthority {

    companion object {
        fun hasLocationPermission(context: Context): Boolean =
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }

    override suspend fun authorize(
        deviceId: String,
        machineId: String,
        modeId: String,
        amount: String,
        timestampMillis: Long,
    ): WasherOrderPermit? {
        if (!hasLocationPermission(context)) return null
        val manager = context.getSystemService(LocationManager::class.java) ?: return null
        val providers = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                manager.isProviderEnabled(LocationManager.FUSED_PROVIDER)
            ) add(LocationManager.FUSED_PROVIDER)
            if (manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) add(LocationManager.NETWORK_PROVIDER)
            if (manager.isProviderEnabled(LocationManager.GPS_PROVIDER)) add(LocationManager.GPS_PROVIDER)
        }
        if (providers.isEmpty()) return null

        val now = System.currentTimeMillis()
        val cached = providers.mapNotNull { provider ->
            try { manager.getLastKnownLocation(provider) } catch (_: SecurityException) { null }
        }.filter {
            now - it.time in 0L..300_000L && it.accuracy <= 1500f &&
                it.latitude.isFinite() && it.longitude.isFinite()
        }.maxByOrNull { it.time }

        val location = cached ?: requestFreshLocation(manager, providers) ?: return null
        val lat = formatCoordinate(location.latitude)
        val lng = formatCoordinate(location.longitude)
        return WasherOrderPermit(latitude = lat, longitude = lng)
    }

    private suspend fun requestFreshLocation(
        manager: LocationManager,
        providers: List<String>,
    ): Location? = withTimeoutOrNull(20_000L) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            requestCurrentLocationApi30(manager, providers)
        } else {
            requestSingleUpdateLegacy(manager, providers)
        }
    }

    private suspend fun requestCurrentLocationApi30(
        manager: LocationManager,
        providers: List<String>,
    ): Location? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val executor = ContextCompat.getMainExecutor(context)
        return awaitWasherLocation(providers) { provider, signal, callback ->
            manager.getCurrentLocation(provider, signal, executor, callback)
        }
    }

    @Suppress("DEPRECATION")
    private suspend fun requestSingleUpdateLegacy(
        manager: LocationManager,
        providers: List<String>,
    ): Location? = withContext(Dispatchers.Main.immediate) {
        suspendCancellableCoroutine { continuation ->
            val listener = object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    if (continuation.isActive) {
                        manager.removeUpdates(this)
                        continuation.resume(location)
                    }
                }
                override fun onProviderEnabled(provider: String) = Unit
                override fun onProviderDisabled(provider: String) = Unit
                @Suppress("OVERRIDE_DEPRECATION")
                override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
            }
            continuation.invokeOnCancellation { manager.removeUpdates(listener) }
            var registered = false
            providers.forEach { provider ->
                try {
                    manager.requestSingleUpdate(provider, listener, Looper.getMainLooper())
                    registered = true
                } catch (_: SecurityException) {
                    // Approximate location permission may exclude GPS provider.
                }
            }
            if (!registered && continuation.isActive) continuation.resume(null)
        }
    }

    private fun formatCoordinate(value: Double): String =
        String.format(Locale.US, "%.6f", value)
}

internal suspend fun awaitWasherLocation(
    providers: List<String>,
    register: (String, CancellationSignal, (Location?) -> Unit) -> Unit,
): Location? = suspendCancellableCoroutine { continuation ->
    // Publish every signal before cancellation can run, including those still being registered.
    val signals = List(providers.size) { CancellationSignal() }
    val pending = signals.toMutableSet()
    continuation.invokeOnCancellation {
        synchronized(pending) { pending.clear() }
        signals.forEach(CancellationSignal::cancel)
    }

    fun complete(signal: CancellationSignal, location: Location?) {
        val valid = location?.takeIf { it.latitude.isFinite() && it.longitude.isFinite() }
        synchronized(pending) {
            if (!pending.remove(signal)) return
            if (valid == null && pending.isNotEmpty()) return
            pending.clear()
        }
        // Cancellation listeners may call back synchronously. Keep them outside the lock.
        if (valid != null) signals.forEach { if (it !== signal) it.cancel() }
        continuation.resume(valid)
    }

    providers.forEachIndexed { index, provider ->
        val signal = signals[index]
        if (synchronized(pending) { pending.isEmpty() }) return@suspendCancellableCoroutine
        try {
            register(provider, signal) { complete(signal, it) }
        } catch (_: SecurityException) {
            complete(signal, null)
        } catch (e: OperationCanceledException) {
            // A sibling or the caller can cancel between the check and getCurrentLocation.
            if (!signal.isCanceled) throw e
            return@suspendCancellableCoroutine
        }
    }
}
