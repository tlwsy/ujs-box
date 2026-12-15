package com.ujsbox.app.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.glance.appwidget.updateAll
import com.ujsbox.feature.academic.TimetableWidgetSnapshot
import com.ujsbox.feature.academic.TimetableWidgetSnapshotCodec
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val WIDGET_PREFS = "ujsbox.timetable.widget"
private const val SNAPSHOT_KEY = "snapshot_v1"
private const val REFRESH_REQUEST_CODE = 20401
private val SHANGHAI_ZONE: ZoneId = ZoneId.of("Asia/Shanghai")

/**
 * Non-secret local snapshot store and transition refresh scheduler for Glance timetable widgets.
 * Stores only display-safe course/time fields encoded by KMP; never writes student IDs or cookies.
 */
internal object TimetableWidgetStore {
    private val refreshScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun readSnapshot(context: Context): TimetableWidgetSnapshot? {
        val raw = context.applicationContext
            .getSharedPreferences(WIDGET_PREFS, Context.MODE_PRIVATE)
            .getString(SNAPSHOT_KEY, null)
            ?: return null
        return TimetableWidgetSnapshotCodec.decode(raw)
    }

    suspend fun sync(context: Context, snapshot: TimetableWidgetSnapshot?, ready: Boolean) {
        val appContext = context.applicationContext
        if (snapshot == null && !ready) return
        withContext(Dispatchers.IO) {
            val prefs = appContext.getSharedPreferences(WIDGET_PREFS, Context.MODE_PRIVATE)
            if (snapshot == null) {
                val hadCached = prefs.contains(SNAPSHOT_KEY)
                if (hadCached) {
                    prefs.edit().remove(SNAPSHOT_KEY).commit()
                }
                cancelNextTransition(appContext)
                if (hadCached) {
                    runCatching { TodayTimetableWidget().updateAll(appContext) }
                }
                return@withContext
            }

            val encoded = TimetableWidgetSnapshotCodec.encode(snapshot)
            val changed = prefs.getString(SNAPSHOT_KEY, null) != encoded
            if (changed) {
                prefs.edit().putString(SNAPSHOT_KEY, encoded).commit()
            }
            scheduleNextTransition(appContext, snapshot)
            runCatching { TodayTimetableWidget().updateAll(appContext) }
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
            runCatching { TodayTimetableWidget().updateAll(appContext) }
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

    private fun scheduleNextTransition(context: Context, snapshot: TimetableWidgetSnapshot) {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        val nowSec = System.currentTimeMillis() / 1000L
        val nextMidnightSec = Instant.ofEpochSecond(nowSec)
            .atZone(SHANGHAI_ZONE)
            .toLocalDate()
            .plusDays(1)
            .atStartOfDay(SHANGHAI_ZONE)
            .toEpochSecond() + 15L

        val candidates = buildList {
            snapshot.todayItems.forEach { item ->
                if (item.startEpochSeconds > nowSec) add(item.startEpochSeconds)
                if (item.endEpochSeconds > nowSec) add(item.endEpochSeconds)
            }
            snapshot.tomorrowPreviewItems.forEach { item ->
                if (item.startEpochSeconds > nowSec) add(item.startEpochSeconds)
                if (item.endEpochSeconds > nowSec) add(item.endEpochSeconds)
            }
            add(nextMidnightSec)
        }
        val nextTriggerSec = candidates.minOrNull() ?: return
        val triggerAtMillis = (nextTriggerSec + 2L) * 1000L
        val operation = refreshPendingIntent(context, create = true) ?: return
        runCatching {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, operation)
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
        val intent = Intent(context, TimetableWidgetRefreshReceiver::class.java)
        val flags = if (create) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        }
        return PendingIntent.getBroadcast(context, REFRESH_REQUEST_CODE, intent, flags)
    }
}

class TimetableWidgetRefreshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        TimetableWidgetStore.handleRefreshBroadcast(context.applicationContext, goAsync())
    }
}
