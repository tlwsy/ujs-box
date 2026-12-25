package com.ujsbox.app.ui.bus

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.ujsbox.feature.bus.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull

/** Foreground, cancellable system bridge. No platform location is passed to the map SDK. */
@Composable
internal fun BusLocationEffect(request: BusLocationRequest?, viewModel: BusViewModel) {
    val context = LocalContext.current
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    var permissionReply by remember { mutableStateOf<CompletableDeferred<Unit>?>(null) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        permissionReply?.complete(Unit)
    }
    LaunchedEffect(request?.requestId, lifecycle, viewModel) {
        if (request == null || lifecycle != Lifecycle.State.RESUMED) return@LaunchedEffect
        if ((viewModel.state.value as? BusUiState.Content)?.nearby?.request != request) return@LaunchedEffect
        fun granted(name: String) = context.checkSelfPermission(name) == PackageManager.PERMISSION_GRANTED
        fun fail(issue: BusLocationIssue) = viewModel.onEvent(BusUiEvent.LocationFailed(request.requestId, issue))
        if (!granted(ACCESS_FINE_LOCATION) && request.askPermission) {
            val reply = CompletableDeferred<Unit>()
            permissionReply = reply
            try {
                permission.launch(arrayOf(ACCESS_COARSE_LOCATION, ACCESS_FINE_LOCATION))
                reply.await()
            } finally { permissionReply = null }
        }
        val fine = granted(ACCESS_FINE_LOCATION)
        if (!fine && !granted(ACCESS_COARSE_LOCATION)) return@LaunchedEffect fail(BusLocationIssue.DENIED)
        val manager = context.getSystemService(LocationManager::class.java)
            ?: return@LaunchedEffect fail(BusLocationIssue.UNAVAILABLE)
        try {
            if (!LocationManagerCompat.isLocationEnabled(manager)) return@LaunchedEffect fail(BusLocationIssue.DISABLED)
            val providers = if (Build.VERSION.SDK_INT >= 31 && manager.isProviderEnabled(LocationManager.FUSED_PROVIDER)) {
                listOf(LocationManager.FUSED_PROVIDER)
            } else {
                listOfNotNull(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER.takeIf { fine })
                    .filter(manager::isProviderEnabled)
            }
            if (providers.isEmpty()) return@LaunchedEffect fail(BusLocationIssue.DISABLED)
            val location = manager.readBusLocation(context, providers) ?: return@LaunchedEffect fail(BusLocationIssue.UNAVAILABLE)
            viewModel.onEvent(BusUiEvent.LocationFix(request.requestId, location.latitude, location.longitude,
                location.accuracy.toDouble(), location.ageSeconds()))
        } catch (_: SecurityException) {
            fail(BusLocationIssue.DENIED)
        } catch (_: IllegalArgumentException) {
            fail(BusLocationIssue.UNAVAILABLE)
        }
    }
}

private fun Location.ageSeconds() = (SystemClock.elapsedRealtimeNanos() - elapsedRealtimeNanos) / 1e9

private suspend fun LocationManager.readBusLocation(context: Context, providers: List<String>): Location? {
    val replies = Channel<Location?>(providers.size)
    val signals = providers.map { CancellationSignal() }
    var best: Location? = null
    try {
        providers.forEachIndexed { index, provider ->
            LocationManagerCompat.getCurrentLocation(this, provider, signals[index], ContextCompat.getMainExecutor(context)) {
                replies.trySend(it)
            }
        }
        // On older devices allow GPS to improve an imprecise network result, but never keep listening.
        withTimeoutOrNull(15_000L) {
            repeat(providers.size) {
                val fix = replies.receive() ?: return@repeat
                if (!fix.hasAccuracy()) return@repeat
                val previous = best
                if (previous == null || previous.ageSeconds() > 60 ||
                    (fix.ageSeconds() in 0.0..60.0 && fix.accuracy < previous.accuracy)) best = fix
                if (fix.accuracy <= 30 && fix.ageSeconds() in 0.0..30.0) return@withTimeoutOrNull
            }
        }
        return best
    } finally {
        signals.forEach { it.cancel() }
        replies.close()
    }
}
