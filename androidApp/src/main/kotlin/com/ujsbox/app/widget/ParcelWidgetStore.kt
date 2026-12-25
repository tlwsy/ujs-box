package com.ujsbox.app.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.glance.appwidget.updateAll
import com.ujsbox.feature.parcel.ParcelWidgetSnapshot
import com.ujsbox.feature.parcel.ParcelWidgetSnapshotCodec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val PARCEL_WIDGET_PREFS = "ujsbox.parcel.widget"
private const val PARCEL_SNAPSHOT_KEY = "snapshot_v1"
private const val PARCEL_REFRESH_REQUEST_CODE = 20402
private const val PARCEL_SOON_MS = 48L * 3_600_000L
private const val PARCEL_OVERDUE_MS = 72L * 3_600_000L

/**
 * Non-secret local snapshot store and overdue-boundary refresh scheduler for Glance parcel widgets.
 * Never persists Taobao cookies, tokens, dynamic identity codes, or raw SMS text.
 */
internal object ParcelWidgetStore {
    private val refreshScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun readSnapshot(context: Context): ParcelWidgetSnapshot? {
        val raw = context.applicationContext
            .getSharedPreferences(PARCEL_WIDGET_PREFS, Context.MODE_PRIVATE)
            .getString(PARCEL_SNAPSHOT_KEY, null)
            ?: return null
        return ParcelWidgetSnapshotCodec.decode(raw)
    }

    suspend fun sync(context: Context, snapshot: ParcelWidgetSnapshot?) {
        val appContext = context.applicationContext
        if (snapshot == null) return
        withContext(Dispatchers.IO) {
            val prefs = appContext.getSharedPreferences(PARCEL_WIDGET_PREFS, Context.MODE_PRIVATE)
            val encoded = ParcelWidgetSnapshotCodec.encode(snapshot)
            val changed = prefs.getString(PARCEL_SNAPSHOT_KEY, null) != encoded
            if (changed) {
                prefs.edit().putString(PARCEL_SNAPSHOT_KEY, encoded).commit()
            }
            scheduleNextTransition(appContext, snapshot)
            runCatching { ParcelPickupWidget().updateAll(appContext) }
        }
    }

    suspend fun refreshFromCache(context: Context) {
        val appContext = context.applicationContext
        withContext(Dispatchers.IO) {
            val snapshot = readSnapshot(appContext)
            if (snapshot != null) {
                scheduleNextTransition(appContext, snapshot)
            } else {
                cancelNextTransition(appContext)
            }
            runCatching { ParcelPickupWidget().updateAll(appContext) }
        }
    }

    internal fun handleRefreshBroadcast(context: Context, pendingResult: BroadcastReceiver.PendingResult) {
        refreshScope.launch {
            try {
                refreshFromCache(context)
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun scheduleNextTransition(context: Context, snapshot: ParcelWidgetSnapshot) {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        if (snapshot.isMaintenance || snapshot.pendingItems.isEmpty()) {
            cancelNextTransition(context)
            return
        }
        val nowMs = System.currentTimeMillis()
        val candidates = buildList {
            snapshot.pendingItems.forEach { item ->
                if (item.arrivedAtEpochMillis > 0L) {
                    val soonAt = item.arrivedAtEpochMillis + PARCEL_SOON_MS
                    val overdueAt = item.arrivedAtEpochMillis + PARCEL_OVERDUE_MS
                    if (soonAt > nowMs) add(soonAt)
                    if (overdueAt > nowMs) add(overdueAt)
                }
            }
        }
        val nextTriggerMs = candidates.minOrNull() ?: run {
            cancelNextTransition(context)
            return
        }
        val operation = refreshPendingIntent(context, create = true) ?: return
        runCatching {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, nextTriggerMs + 2_000L, operation)
        }
    }

    private fun cancelNextTransition(context: Context) {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        val operation = refreshPendingIntent(context, create = false) ?: return
        runCatching {
            alarmManager.cancel(operation)
            operation.cancel()
        }
    }

    private fun refreshPendingIntent(context: Context, create: Boolean): PendingIntent? {
        val intent = Intent(context, ParcelWidgetRefreshReceiver::class.java)
        val flags = if (create) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        }
        return PendingIntent.getBroadcast(context, PARCEL_REFRESH_REQUEST_CODE, intent, flags)
    }
}

class ParcelWidgetRefreshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        ParcelWidgetStore.handleRefreshBroadcast(context.applicationContext, goAsync())
    }
}
