package com.ujsbox.app.ui.bus

import android.content.Context
import android.util.Log
import com.ujsbox.core.storage.StorageNamespace
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.maplibre.android.MapLibre
import org.maplibre.android.offline.OfflineManager

private const val LAST_INVALIDATION = "last_invalidation_ms"

/** On map entry, let the SDK revalidate the style and latest TileJSON before choosing tiles.
 * Invalidation is local and does not delete tiles. Never tie it to vehicle polling.
 */
internal suspend fun revalidateCampusMapCache(context: Context) {
    if (MapLibre.isConnected() != true) return
    val prefs = context.getSharedPreferences("${StorageNamespace.BUS.name}.maplibre", Context.MODE_PRIVATE)
    val last = withContext(Dispatchers.IO) { prefs.getLong(LAST_INVALIDATION, 0L) }
    val now = System.currentTimeMillis()
    if (now - last in 0L until TimeUnit.DAYS.toMillis(1)) return

    // Bound the local cache operation, not the SDK's network requests. A failure must not
    // block the map or consume the next opportunity to revalidate.
    val invalidated = withTimeoutOrNull(1_000L) {
        suspendCancellableCoroutine { continuation ->
            OfflineManager.getInstance(context).invalidateAmbientCache(object : OfflineManager.FileSourceCallback {
                override fun onSuccess() = continuation.resume(true)
                override fun onError(message: String) = continuation.resume(false)
            })
        }
    }
    if (invalidated == true) {
        prefs.edit().putLong(LAST_INVALIDATION, now).apply()
    } else {
        Log.w("BusMap", "Map cache revalidation deferred; using normal SDK cache policy")
    }
}
