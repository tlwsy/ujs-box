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
import android.provider.Settings
import com.ujsbox.feature.pangguai.LaundryAlert
import com.ujsbox.feature.pangguai.LaundryReminderPlan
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

private const val CHANNEL = "pangguai.reminders"
private const val CONSUMED = "done:"

internal enum class AlarmIssue { NotificationsOff, SchedulingFailed }

/** All registry writes, plan changes and deliveries run on one application-owned queue. */
internal class PangguaiAlarms(private val context: Context) {
    private val worker = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val registry by lazy { context.getSharedPreferences("pangguai.alarms", Context.MODE_PRIVATE) }
    private val alarms = context.getSystemService(AlarmManager::class.java)!!
    private val notifications = context.getSystemService(NotificationManager::class.java)!!
    private val pending = mutableMapOf<String, Job>()
    private var scheduledExact: Boolean? = null
    private val problem = MutableStateFlow<AlarmIssue?>(null)
    val issue = problem.asStateFlow()

    fun needsPermission(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED

    fun canNotify(): Boolean = !needsPermission() && notifications.areNotificationsEnabled() &&
        notifications.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE

    fun canScheduleExact(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()

    fun exactAlarmSettings(): Intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
        .setData(Uri.fromParts("package", context.packageName, null))

    fun notificationSettings(): Intent {
        val channelBlocked = notifications.areNotificationsEnabled() &&
            notifications.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE
        return Intent(if (channelBlocked) Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS else Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            .putExtra(Settings.EXTRA_CHANNEL_ID, CHANNEL)
    }

    fun reconcile(plan: LaundryReminderPlan) = applyPlan(plan, retry = false)

    fun retry(plan: LaundryReminderPlan) = applyPlan(plan, retry = true)

    private fun applyPlan(plan: LaundryReminderPlan, retry: Boolean) {
        if (!plan.ready) return
        worker.launch {
            try {
                val desired = plan.alerts.associateBy { it.key }
                val previous = registry.all
                val now = System.currentTimeMillis()
                val exact = canScheduleExact()
                val timingChanged = scheduledExact != null && scheduledExact != exact
                scheduledExact = exact
                // A retry after Settings/backgrounding may see an old snapshot. Never re-arm an
                // elapsed deadline. Keep receipts until KMP removes the key, even on rotation.
                val next = desired.mapValues { (key, alert) ->
                    val version = alert.revision()
                    val expired = now >= alert.validUntilMillis || (retry && alert.fireAtMillis <= now)
                    if (expired || previous[key] == CONSUMED + version) CONSUMED + version else version
                }
                // Invalidate obsolete broadcasts before touching AlarmManager.
                if (previous != next) {
                    val update = registry.edit().clear()
                    next.forEach { (key, version) -> update.putString(key, version) }
                    check(update.commit())
                }

                var failed = false
                for ((key, old) in previous) {
                    if (old is String && !old.startsWith(CONSUMED) && next[key] != old) {
                        pending.remove(old)?.cancel()
                        try {
                            cancelAlarm(old)
                        } catch (_: RuntimeException) {
                            // The registry still prevents delivery of this obsolete version.
                            failed = true
                        }
                    }
                }
                val active = next.filterValues { !it.startsWith(CONSUMED) }
                if (active.isNotEmpty()) {
                    notifications.createNotificationChannel(
                        NotificationChannel(CHANNEL, "胖乖生活提醒", NotificationManager.IMPORTANCE_DEFAULT),
                    )
                }
                for ((key, version) in active) {
                    // Returning from special access settings: replace only future, undelivered alarms.
                    // The same PendingIntent identity replaces the old alarm without a second delivery.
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

    // PendingIntent identity ignores extras. Include every field in the revision, not just the
    // shared key: ETA changes and renames must both invalidate an already queued broadcast.
    private fun LaundryAlert.revision(): String {
        val content = "${key.length}:$key:$fireAtMillis:$validUntilMillis:${title.length}:$title:$body"
        val digest = MessageDigest.getInstance("SHA-256").digest(content.toByteArray())
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }

    private fun alarmIntent(version: String) = Intent(context, PangguaiAlarmReceiver::class.java)
        .setData(Uri.fromParts("pangguai-alarm", version, null))

    private fun cancelAlarm(version: String) {
        val operation = PendingIntent.getBroadcast(
            context, 0, alarmIntent(version), PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
        ) ?: return
        alarms.cancel(operation)
        operation.cancel()
    }

    private fun schedule(alert: LaundryAlert, version: String, exact: Boolean) {
        val intent = alarmIntent(version)
            .putExtra("key", alert.key).putExtra("at", alert.fireAtMillis)
            .putExtra("validUntilMillis", alert.validUntilMillis)
            .putExtra("title", alert.title).putExtra("body", alert.body)
        val operation = PendingIntent.getBroadcast(
            context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        if (exact) {
            try {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, alert.fireAtMillis, operation)
            } catch (_: SecurityException) {
                // Access can change after the capability check. Keep a best-effort notification.
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, alert.fireAtMillis, operation)
            }
        } else {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, alert.fireAtMillis, operation)
        }
        // Inexact alarms may be batched by Android. While alive, also dispatch at the shared
        // deadline; both paths consume the same registration, never a second notification.
        pending[version] = worker.launch {
            delay(alert.fireAtMillis - System.currentTimeMillis())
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
                check(registry.edit().putString(key, CONSUMED + version).commit())
                cancelAlarm(version)
                return
            }
            if (!canNotify()) {
                problem.value = AlarmIssue.NotificationsOff
                return
            }
            val openApp = PendingIntent.getActivity(
                context, 0, Intent(Intent.ACTION_VIEW, Uri.parse("ujsbox://laundry"), context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE,
            )
            val notification = Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_local_laundry_service)
                .setContentTitle(intent.getStringExtra("title"))
                .setContentText(intent.getStringExtra("body"))
                .setStyle(Notification.BigTextStyle().bigText(intent.getStringExtra("body")))
                .setCategory(Notification.CATEGORY_REMINDER)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setContentIntent(openApp)
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .build()
            notifications.notify(key, 1, notification)
            check(registry.edit().putString(key, CONSUMED + version).commit())
            cancelAlarm(version)
        } catch (_: SecurityException) {
            problem.value = AlarmIssue.NotificationsOff
        } catch (_: RuntimeException) {
            problem.value = AlarmIssue.SchedulingFailed
        }
    }
}

class PangguaiAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        (context.applicationContext as UjsBoxApplication).pangguaiAlarms.receive(intent, goAsync())
    }
}
