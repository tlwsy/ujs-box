package com.ujsbox.app.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.glance.appwidget.updateAll
import com.ujsbox.feature.academic.ExamCountdownWidgetSnapshot
import com.ujsbox.feature.academic.ExamCountdownWidgetSnapshotCodec
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val EXAM_WIDGET_PREFS = "ujsbox.exam.widget"
private const val EXAM_SNAPSHOT_KEY = "snapshot_v1"
private const val EXAM_REFRESH_REQUEST_CODE = 20402
private val EXAM_SHANGHAI_ZONE: ZoneId = ZoneId.of("Asia/Shanghai")

/**
 * Non-secret local snapshot store and transition refresh scheduler for the Exam Countdown Glance widget.
 * Never persists student IDs, cookies, or grades.
 */
internal object ExamCountdownWidgetStore {
    private val refreshScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun readSnapshot(context: Context): ExamCountdownWidgetSnapshot? {
        val raw = context.applicationContext
            .getSharedPreferences(EXAM_WIDGET_PREFS, Context.MODE_PRIVATE)
            .getString(EXAM_SNAPSHOT_KEY, null)
            ?: return null
        return ExamCountdownWidgetSnapshotCodec.decode(raw)
    }

    suspend fun sync(context: Context, snapshot: ExamCountdownWidgetSnapshot?, ready: Boolean) {
        val appContext = context.applicationContext
        if (snapshot == null && !ready) return
        withContext(Dispatchers.IO) {
            val prefs = appContext.getSharedPreferences(EXAM_WIDGET_PREFS, Context.MODE_PRIVATE)
            if (snapshot == null) {
                val hadCached = prefs.contains(EXAM_SNAPSHOT_KEY)
                if (hadCached) {
                    prefs.edit().remove(EXAM_SNAPSHOT_KEY).commit()
                }
                cancelNextTransition(appContext)
                if (hadCached) {
                    runCatching { ExamCountdownWidget().updateAll(appContext) }
                }
                return@withContext
            }

            val encoded = ExamCountdownWidgetSnapshotCodec.encode(snapshot)
            val changed = prefs.getString(EXAM_SNAPSHOT_KEY, null) != encoded
            if (changed) {
                prefs.edit().putString(EXAM_SNAPSHOT_KEY, encoded).commit()
            }
            scheduleNextTransition(appContext, snapshot)
            runCatching { ExamCountdownWidget().updateAll(appContext) }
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
            runCatching { ExamCountdownWidget().updateAll(appContext) }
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

    private fun scheduleNextTransition(context: Context, snapshot: ExamCountdownWidgetSnapshot) {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        val nowSec = System.currentTimeMillis() / 1000L
        val nextMidnightSec = Instant.ofEpochSecond(nowSec)
            .atZone(EXAM_SHANGHAI_ZONE)
            .toLocalDate()
            .plusDays(1)
            .atStartOfDay(EXAM_SHANGHAI_ZONE)
            .toEpochSecond() + 15L

        val candidates = buildList {
            snapshot.upcomingExams.forEach { exam ->
                val start = exam.startEpochSeconds
                val end = exam.endEpochSeconds
                if (start != null && start > nowSec) {
                    add(start)
                    // Refresh hourly during the final 24 hours so hour/minute countdown stays accurate.
                    val delta = start - nowSec
                    if (delta in 3_601L..86_400L) {
                        add(nowSec + 3_600L)
                    } else if (delta in 601L..3_600L) {
                        add(nowSec + 600L)
                    }
                }
                if (end != null && end > nowSec) add(end)
            }
            snapshot.fallbackNextCourse?.let { course ->
                if (course.startEpochSeconds > nowSec) add(course.startEpochSeconds)
                if (course.endEpochSeconds > nowSec) add(course.endEpochSeconds)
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
        val intent = Intent(context, ExamWidgetRefreshReceiver::class.java)
        val flags = if (create) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        }
        return PendingIntent.getBroadcast(context, EXAM_REFRESH_REQUEST_CODE, intent, flags)
    }
}

class ExamWidgetRefreshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        ExamCountdownWidgetStore.handleRefreshBroadcast(context.applicationContext, goAsync())
    }
}
