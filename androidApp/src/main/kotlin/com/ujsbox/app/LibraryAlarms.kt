package com.ujsbox.app

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import com.ujsbox.feature.library.LibraryAlert
import com.ujsbox.feature.library.LibraryReminderPlan
import java.security.MessageDigest
import java.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

private const val LIBRARY_CHANNEL = "library.reminders"
private const val LIBRARY_CONSUMED = "done:"

/** Dedicated local alarm scheduler for library check-in and away-return deadlines. */
internal class LibraryAlarms(private val context: Context) {
    private val worker = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val registry by lazy { context.getSharedPreferences("library.alarms", Context.MODE_PRIVATE) }
    private val alarms = context.getSystemService(AlarmManager::class.java)!!
    private val notifications = context.getSystemService(NotificationManager::class.java)!!
    private val pending = mutableMapOf<String, Job>()
    private var scheduledExact: Boolean? = null
    private val problem = MutableStateFlow<AlarmIssue?>(null)
    val issue = problem.asStateFlow()

    fun needsPermission(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED

    fun canNotify(): Boolean = !needsPermission() && notifications.areNotificationsEnabled() &&
        notifications.getNotificationChannel(LIBRARY_CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE

    fun canScheduleExact(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()

    fun reconcile(plan: LibraryReminderPlan) = applyPlan(plan, retry = false)

    fun retry(plan: LibraryReminderPlan) = applyPlan(plan, retry = true)

    private fun applyPlan(plan: LibraryReminderPlan, retry: Boolean) {
        if (!plan.ready) return
        worker.launch {
            try {
                val desired = plan.alerts.associateBy { it.key }
                val previous = registry.all
                val now = System.currentTimeMillis()
                val exact = canScheduleExact()
                val timingChanged = scheduledExact != null && scheduledExact != exact
                scheduledExact = exact

                val next = desired.mapValues { (key, alert) ->
                    val version = alert.revision()
                    val unchanged = previous[key] == version
                    val elapsedNew = !unchanged && alert.fireAtMillis <= now
                    val expired = now >= alert.validUntilMillis || elapsedNew || (retry && alert.fireAtMillis <= now)
                    if (expired || previous[key] == LIBRARY_CONSUMED + version) LIBRARY_CONSUMED + version else version
                }
                if (previous != next) {
                    val update = registry.edit().clear()
                    next.forEach { (key, version) -> update.putString(key, version) }
                    check(update.commit())
                }

                var failed = false
                for ((key, old) in previous) {
                    if (old is String && next[key] != old) {
                        val oldVersion = old.removePrefix(LIBRARY_CONSUMED)
                        if (!old.startsWith(LIBRARY_CONSUMED)) {
                            pending.remove(oldVersion)?.cancel()
                            try {
                                cancelAlarm(oldVersion)
                            } catch (_: RuntimeException) {
                                failed = true
                            }
                        }
                        if (next[key] != LIBRARY_CONSUMED + oldVersion) {
                            try {
                                notifications.cancel(key, 2)
                            } catch (_: RuntimeException) {
                                failed = true
                            }
                        }
                    }
                }
                val active = next.filterValues { !it.startsWith(LIBRARY_CONSUMED) }
                if (active.isNotEmpty()) {
                    notifications.createNotificationChannel(
                        NotificationChannel(LIBRARY_CHANNEL, "图书馆签到提醒", NotificationManager.IMPORTANCE_DEFAULT),
                    )
                }
                for ((key, version) in active) {
                    if (timingChanged && desired.getValue(key).fireAtMillis > now) pending.remove(version)?.cancel()
                    if (pending[version]?.isActive == true) continue
                    try {
                        schedule(desired.getValue(key), version, exact)
                    } catch (_: RuntimeException) {
                        failed = true
                    }
                }
                problem.value = when {
                    active.isNotEmpty() && !canNotify() -> AlarmIssue.NotificationsOff
                    failed -> AlarmIssue.SchedulingFailed
                    else -> null
                }
            } catch (_: RuntimeException) {
                problem.value = AlarmIssue.SchedulingFailed
            }
        }
    }

    private fun LibraryAlert.revision(): String {
        val content = "${key.length}:$key:$fireAtMillis:$validUntilMillis:${title.length}:$title:$body"
        val digest = MessageDigest.getInstance("SHA-256").digest(content.toByteArray())
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }

    private fun alarmIntent(version: String) = Intent(context, LibraryAlarmReceiver::class.java)
        .setData(Uri.fromParts("library-alarm", version, null))

    private fun cancelAlarm(version: String) {
        val operation = PendingIntent.getBroadcast(
            context, 0, alarmIntent(version), PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
        ) ?: return
        alarms.cancel(operation)
        operation.cancel()
    }

    private fun schedule(alert: LibraryAlert, version: String, exact: Boolean) {
        val intent = alarmIntent(version)
            .putExtra("key", alert.key)
            .putExtra("at", alert.fireAtMillis)
            .putExtra("validUntilMillis", alert.validUntilMillis)
            .putExtra("title", alert.title)
            .putExtra("body", alert.body)
        val operation = PendingIntent.getBroadcast(
            context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        if (exact) {
            try {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, alert.fireAtMillis, operation)
            } catch (_: SecurityException) {
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, alert.fireAtMillis, operation)
            }
        } else {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, alert.fireAtMillis, operation)
        }
        pending[version] = worker.launch {
            val wait = alert.fireAtMillis - System.currentTimeMillis()
            if (wait > 0) delay(wait)
            deliver(intent)
        }
    }

    fun receive(intent: Intent, result: BroadcastReceiver.PendingResult) {
        worker.launch {
            try {
                deliver(intent)
            } finally {
                result.finish()
            }
        }
    }

    private fun deliver(intent: Intent) {
        val key = intent.getStringExtra("key") ?: return
        val version = intent.data?.schemeSpecificPart ?: return
        val at = intent.getLongExtra("at", Long.MAX_VALUE)
        val validUntilMillis = intent.getLongExtra("validUntilMillis", Long.MIN_VALUE)
        val now = System.currentTimeMillis()
        if (at > now) return
        try {
            if (registry.getString(key, null) != version) return
            pending.remove(version)?.cancel()
            if (now >= validUntilMillis) {
                check(registry.edit().putString(key, LIBRARY_CONSUMED + version).commit())
                cancelAlarm(version)
                return
            }
            if (!canNotify()) {
                problem.value = AlarmIssue.NotificationsOff
                return
            }
            val openApp = PendingIntent.getActivity(
                context,
                0,
                Intent(Intent.ACTION_VIEW, Uri.parse("ujsbox://study"), context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE,
            )
            val notification = Notification.Builder(context, LIBRARY_CHANNEL)
                .setSmallIcon(R.drawable.ic_local_library)
                .setContentTitle(intent.getStringExtra("title"))
                .setContentText(intent.getStringExtra("body"))
                .setStyle(Notification.BigTextStyle().bigText(intent.getStringExtra("body")))
                .setCategory(Notification.CATEGORY_REMINDER)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setContentIntent(openApp)
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .build()
            notifications.notify(key, 2, notification)
            check(registry.edit().putString(key, LIBRARY_CONSUMED + version).commit())
            cancelAlarm(version)
        } catch (_: SecurityException) {
            problem.value = AlarmIssue.NotificationsOff
        } catch (_: RuntimeException) {
            problem.value = AlarmIssue.SchedulingFailed
        }
    }
}

class LibraryAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        (context.applicationContext as UjsBoxApplication).libraryAlarms.receive(intent, goAsync())
    }
}
