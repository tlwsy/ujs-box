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
        return suspendCancellableCoroutine { continuation ->
            val signals = mutableListOf<CancellationSignal>()
            var remaining = providers.size
            continuation.invokeOnCancellation { signals.forEach(CancellationSignal::cancel) }
            providers.forEach { provider ->
                val signal = CancellationSignal()
                signals.add(signal)
                try {
                    manager.getCurrentLocation(provider, signal, executor) { location ->
                        if (location != null && location.latitude.isFinite() && location.longitude.isFinite()) {
                            if (continuation.isActive) {
                                signals.forEach { if (it !== signal) it.cancel() }
                                continuation.resume(location)
                            }
                        } else {
                            remaining -= 1
                            if (remaining <= 0 && continuation.isActive) {
                                continuation.resume(null)
                            }
                        }
                    }
                } catch (_: SecurityException) {
                    remaining -= 1
                    if (remaining <= 0 && continuation.isActive) continuation.resume(null)
                }
            }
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
