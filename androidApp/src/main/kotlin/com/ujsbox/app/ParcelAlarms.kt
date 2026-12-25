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
import com.ujsbox.app.widget.ParcelWidgetStore
import com.ujsbox.feature.parcel.ParcelAlert
import com.ujsbox.feature.parcel.ParcelReminderPlan
import com.ujsbox.feature.parcel.ParcelReminderPlanCodec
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

private const val PARCEL_CHANNEL = "parcel.reminders"
private const val PARCEL_CONSUMED = "done:"
private const val PARCEL_PLAN_KEY = "last_plan_json"
private const val PARCEL_IN_PROCESS_HORIZON_MS = 24L * 3_600_000L

/**
 * Isolated single-queue alarm scheduler for local parcel retention/overdue reminders (48h / 72h / 96h).
 * Completely independent from academic & laundry reminders (separate channel, prefs, URI scheme).
 */
internal class ParcelAlarms(private val context: Context) {
    private val worker = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val registry by lazy { context.getSharedPreferences("parcel.alarms", Context.MODE_PRIVATE) }
    private val planStore by lazy { context.getSharedPreferences("parcel.alarms.plan", Context.MODE_PRIVATE) }
    private val alarms = context.getSystemService(AlarmManager::class.java)!!
    private val notifications = context.getSystemService(NotificationManager::class.java)!!
    private val pending = mutableMapOf<String, Job>()
    private val problem = MutableStateFlow<AlarmIssue?>(null)
    val issue = problem.asStateFlow()

    fun needsPermission(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED

    fun canNotify(): Boolean = !needsPermission() && notifications.areNotificationsEnabled() &&
        notifications.getNotificationChannel(PARCEL_CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE

    fun notificationSettings(): Intent {
        val channelBlocked = notifications.areNotificationsEnabled() &&
            notifications.getNotificationChannel(PARCEL_CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE
        return Intent(
            if (channelBlocked) Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS else Settings.ACTION_APP_NOTIFICATION_SETTINGS,
        )
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            .putExtra(Settings.EXTRA_CHANNEL_ID, PARCEL_CHANNEL)
    }

    fun reconcile(plan: ParcelReminderPlan) = applyPlan(plan, retry = false)

    fun retry(plan: ParcelReminderPlan) = applyPlan(plan, retry = true)

    fun restoreAfterSystemEvent(result: BroadcastReceiver.PendingResult) {
        worker.launch {
            try {
                val cachedPlan = planStore.getString(PARCEL_PLAN_KEY, null)
                    ?.let(ParcelReminderPlanCodec::decode)
                if (cachedPlan != null && cachedPlan.ready) {
                    applyPlanLocked(cachedPlan, retry = true, persistPlan = false)
                }
                ParcelWidgetStore.refreshFromCache(context.applicationContext)
            } catch (_: RuntimeException) {
                problem.value = AlarmIssue.SchedulingFailed
            } finally {
                result.finish()
            }
        }
    }

    private fun applyPlan(plan: ParcelReminderPlan, retry: Boolean) {
        if (!plan.ready) return
        worker.launch {
            applyPlanLocked(plan, retry = retry, persistPlan = true)
        }
    }

    private fun applyPlanLocked(plan: ParcelReminderPlan, retry: Boolean, persistPlan: Boolean) {
        try {
            if (persistPlan) {
                val editor = planStore.edit()
                if (plan.alerts.isEmpty()) {
                    editor.remove(PARCEL_PLAN_KEY)
                } else {
                    editor.putString(PARCEL_PLAN_KEY, ParcelReminderPlanCodec.encode(plan))
                }
                check(editor.commit())
            }

            val desired = plan.alerts.associateBy { it.key }
            val previous = registry.all
            val now = System.currentTimeMillis()

            val next = desired.mapValues { (key, alert) ->
                val version = alert.revision()
                val expired = now >= alert.validUntilMillis || (retry && alert.fireAtMillis <= now)
                if (expired || previous[key] == PARCEL_CONSUMED + version) PARCEL_CONSUMED + version else version
            }

            if (previous != next) {
                val update = registry.edit().clear()
                next.forEach { (key, version) -> update.putString(key, version) }
                check(update.commit())
            }

            var failed = false
            for ((key, old) in previous) {
                if (old is String && !old.startsWith(PARCEL_CONSUMED) && next[key] != old) {
                    pending.remove(old)?.cancel()
                    try {
                        cancelAlarm(old)
                    } catch (_: RuntimeException) {
                        failed = true
                    }
                }
            }

            val active = next.filterValues { !it.startsWith(PARCEL_CONSUMED) }
            if (active.isNotEmpty()) {
                notifications.createNotificationChannel(
                    NotificationChannel(PARCEL_CHANNEL, "驿站取件滞留提醒", NotificationManager.IMPORTANCE_DEFAULT),
                )
            }
            for ((key, version) in active) {
                val alert = desired.getValue(key)
                if (pending[version]?.isActive == true) continue
                try {
                    schedule(alert, version)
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

    private fun ParcelAlert.revision(): String {
        val content = "${key.length}:$key:$fireAtMillis:$validUntilMillis:${title.length}:$title:${body.length}:$body:$deepLink"
        val digest = MessageDigest.getInstance("SHA-256").digest(content.toByteArray())
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }

    private fun alarmIntent(version: String) = Intent(context, ParcelAlarmReceiver::class.java)
        .setData(Uri.fromParts("parcel-alarm", version, null))

    private fun cancelAlarm(version: String) {
        val operation = PendingIntent.getBroadcast(
            context, 0, alarmIntent(version), PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
        ) ?: return
        alarms.cancel(operation)
        operation.cancel()
    }

    private fun schedule(alert: ParcelAlert, version: String) {
        val intent = alarmIntent(version)
            .putExtra("key", alert.key)
            .putExtra("at", alert.fireAtMillis)
            .putExtra("validUntilMillis", alert.validUntilMillis)
            .putExtra("title", alert.title)
            .putExtra("body", alert.body)
            .putExtra("deepLink", alert.deepLink)
        val operation = PendingIntent.getBroadcast(
            context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        // Retention reminders are hour-scale; inexact allow-while-idle avoids requiring exact-alarm special access.
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, alert.fireAtMillis, operation)
        val delayMs = alert.fireAtMillis - System.currentTimeMillis()
        if (delayMs in 0..PARCEL_IN_PROCESS_HORIZON_MS) {
            pending[version] = worker.launch {
                delay(delayMs)
                deliver(intent)
            }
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
                check(registry.edit().putString(key, PARCEL_CONSUMED + version).commit())
                cancelAlarm(version)
                return
            }
            if (!canNotify()) {
                problem.value = AlarmIssue.NotificationsOff
                return
            }
            val deepLink = intent.getStringExtra("deepLink")?.takeIf { it.startsWith("ujsbox://") }
                ?: "ujsbox://parcel"
            val openAppIntent = Intent(Intent.ACTION_VIEW, Uri.parse(deepLink), context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val openApp = PendingIntent.getActivity(
                context,
                key.hashCode(),
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val title = intent.getStringExtra("title") ?: "驿站取件提醒"
            val body = intent.getStringExtra("body").orEmpty()
            val notification = Notification.Builder(context, PARCEL_CHANNEL)
                .setSmallIcon(R.drawable.ic_inventory_2)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(Notification.BigTextStyle().bigText(body))
                .setCategory(Notification.CATEGORY_REMINDER)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setContentIntent(openApp)
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .build()
            notifications.notify(key, 3, notification)
            check(registry.edit().putString(key, PARCEL_CONSUMED + version).commit())
            cancelAlarm(version)
        } catch (_: SecurityException) {
            problem.value = AlarmIssue.NotificationsOff
        } catch (_: RuntimeException) {
            problem.value = AlarmIssue.SchedulingFailed
        }
    }
}

class ParcelAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        (context.applicationContext as UjsBoxApplication).parcelAlarms.receive(intent, goAsync())
    }
}

class ParcelBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action !in setOf(
                Intent.ACTION_BOOT_COMPLETED,
                Intent.ACTION_TIME_CHANGED,
                Intent.ACTION_TIMEZONE_CHANGED,
                Intent.ACTION_MY_PACKAGE_REPLACED,
            )
        ) return
        (context.applicationContext as UjsBoxApplication).parcelAlarms.restoreAfterSystemEvent(goAsync())
    }
}
