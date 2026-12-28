package com.ujsbox.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.ujsbox.feature.academic.GradeAlertNotification
import com.ujsbox.feature.academic.GradeWatchCheckOutcome
import com.ujsbox.feature.academic.GradeWatchCheckSource
import com.ujsbox.feature.academic.GradeWatchUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val GRADE_ALERT_CHANNEL = "academic.grade_alerts"
private const val GRADE_WATCH_JOB_ID = 20414
private const val GRADE_WATCH_SCHEDULER_PREFS = "ujsbox.grade_watch.scheduler"
private const val KEY_SCHEDULED_INTERVAL_MIN = "scheduled_interval_min"
private const val KEY_SCHEDULED_ACTIVE = "scheduled_active"
private const val MIN_WORK_INTERVAL_MINUTES = 30L
private const val READY_WAIT_TIMEOUT_MS = 5_000L

/**
 * Native Android JobScheduler & local notification bridge for background grade-release monitoring.
 * Strictly delegates diffing, privacy text formatting, throttling, and session-expiry state
 * to KMP `GradeReleaseMonitor`; never logs grade payloads, keys, or credentials.
 */
internal object GradeWatchBridge {
    fun needsPermission(context: Context): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED

    fun canNotify(context: Context): Boolean {
        if (needsPermission(context)) return false
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        if (!manager.areNotificationsEnabled()) return false
        val channel = manager.getNotificationChannel(GRADE_ALERT_CHANNEL)
        return channel?.importance != NotificationManager.IMPORTANCE_NONE
    }

    fun notificationSettingsIntent(context: Context): Intent {
        val manager = context.getSystemService(NotificationManager::class.java)
        val channelBlocked = manager?.areNotificationsEnabled() == true &&
            manager.getNotificationChannel(GRADE_ALERT_CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE
        return Intent(
            if (channelBlocked) Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS else Settings.ACTION_APP_NOTIFICATION_SETTINGS,
        )
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            .putExtra(Settings.EXTRA_CHANNEL_ID, GRADE_ALERT_CHANNEL)
    }

    fun batterySettingsIntent(context: Context): Intent = Intent(
        Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS,
    ).takeIf { it.resolveActivity(context.packageManager) != null }
        ?: Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            .setData(Uri.fromParts("package", context.packageName, null))

    fun reconcileSchedule(context: Context, state: GradeWatchUiState) {
        if (!state.ready) return
        val appContext = context.applicationContext
        val scheduler = appContext.getSystemService(JobScheduler::class.java) ?: return
        val prefs = appContext.getSharedPreferences(GRADE_WATCH_SCHEDULER_PREFS, Context.MODE_PRIVATE)

        if (!state.shouldRunBackgroundChecks) {
            scheduler.cancel(GRADE_WATCH_JOB_ID)
            prefs.edit()
                .putBoolean(KEY_SCHEDULED_ACTIVE, false)
                .remove(KEY_SCHEDULED_INTERVAL_MIN)
                .apply()
            return
        }

        val intervalMinutes = state.recommendedIntervalMinutes.toLong().coerceIn(MIN_WORK_INTERVAL_MINUTES, 360L)
        val intervalMillis = intervalMinutes * 60_000L
        val existing = scheduler.getPendingJob(GRADE_WATCH_JOB_ID)
        val wasActive = prefs.getBoolean(KEY_SCHEDULED_ACTIVE, false)
        val prevInterval = prefs.getLong(KEY_SCHEDULED_INTERVAL_MIN, -1L)
        if (existing != null && wasActive && prevInterval == intervalMinutes) {
            return
        }

        val jobInfo = JobInfo.Builder(
            GRADE_WATCH_JOB_ID,
            ComponentName(appContext, GradeWatchJobService::class.java),
        )
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPeriodic(intervalMillis)
            .setPersisted(true)
            .build()

        val scheduled = runCatching {
            scheduler.schedule(jobInfo) == JobScheduler.RESULT_SUCCESS
        }.getOrDefault(false)
        if (scheduled) {
            prefs.edit()
                .putBoolean(KEY_SCHEDULED_ACTIVE, true)
                .putLong(KEY_SCHEDULED_INTERVAL_MIN, intervalMinutes)
                .apply()
        } else {
            prefs.edit()
                .putBoolean(KEY_SCHEDULED_ACTIVE, false)
                .remove(KEY_SCHEDULED_INTERVAL_MIN)
                .apply()
        }
    }

    fun cancelSchedule(context: Context) {
        val appContext = context.applicationContext
        val scheduler = appContext.getSystemService(JobScheduler::class.java)
        scheduler?.cancel(GRADE_WATCH_JOB_ID)
        appContext.getSharedPreferences(GRADE_WATCH_SCHEDULER_PREFS, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .apply()
    }

    fun clearDeliveredNotifications(context: Context) {
        val manager = context.applicationContext.getSystemService(NotificationManager::class.java) ?: return
        runCatching {
            manager.activeNotifications
                .filter { sbn ->
                    val tag = sbn.tag
                    tag != null && (tag == "grade-watch-expired" || tag.startsWith("grade-watch:"))
                }
                .forEach { sbn ->
                    manager.cancel(sbn.tag, sbn.id)
                }
        }
    }

    fun postNotification(context: Context, payload: GradeAlertNotification): Boolean {
        val appContext = context.applicationContext
        if (!canNotify(appContext)) return false
        val manager = appContext.getSystemService(NotificationManager::class.java) ?: return false
        manager.createNotificationChannel(
            NotificationChannel(GRADE_ALERT_CHANNEL, "出分提醒", NotificationManager.IMPORTANCE_DEFAULT),
        )

        val deepLink = payload.deepLink.takeIf { it.startsWith("ujsbox://") }
            ?: "ujsbox://academic?tab=grades"
        val openIntent = Intent(Intent.ACTION_VIEW, Uri.parse(deepLink), appContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pendingIntent = PendingIntent.getActivity(
            appContext,
            payload.id.hashCode(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val publicVersion = Notification.Builder(appContext, GRADE_ALERT_CHANNEL)
            .setSmallIcon(R.drawable.ic_school)
            .setContentTitle(if (payload.isSessionExpired) "出分提醒已暂停" else "新成绩发布")
            .setContentText(if (payload.isSessionExpired) "请解锁查看教务登录状态" else "有新成绩已公布，解锁后查看详情")
            .setCategory(Notification.CATEGORY_STATUS)
            .build()

        val notification = Notification.Builder(appContext, GRADE_ALERT_CHANNEL)
            .setSmallIcon(R.drawable.ic_school)
            .setContentTitle(payload.title)
            .setContentText(payload.body)
            .setStyle(Notification.BigTextStyle().bigText(payload.body))
            .setCategory(Notification.CATEGORY_STATUS)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build()

        return runCatching {
            val tag = if (payload.isSessionExpired) "grade-watch-expired" else "grade-watch:${payload.id}"
            manager.notify(tag, 3, notification)
            true
        }.getOrDefault(false)
    }
}

class GradeWatchJobService : JobService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var runningJob: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val app = applicationContext as? UjsBoxApplication ?: return false
        runningJob?.cancel()
        runningJob = serviceScope.launch {
            var shouldReschedule = false
            try {
                val container = app.container
                val currentHour = java.time.ZonedDateTime.now(java.time.ZoneId.of("Asia/Shanghai")).hour
                if (container.readAppUxPreferences().isQuietHour(currentHour)) {
                    return@launch
                }
                // Restore persisted CAS session before inspecting or polling grades on background wake.
                runCatching { container.campusAuthRepository.restoreSession() }

                val monitor = container.gradeReleaseMonitor
                val readyState = withTimeoutOrNull(READY_WAIT_TIMEOUT_MS) {
                    monitor.state.first { it.ready }
                } ?: monitor.state.value

                if (!readyState.ready) {
                    shouldReschedule = true
                    return@launch
                }

                val scopeBefore = container.campusSessionClient.cacheScope.value
                val outcome = runCatching {
                    monitor.checkForNewGrades(source = GradeWatchCheckSource.BACKGROUND, force = false)
                }.getOrNull()

                val scopeAfter = container.campusSessionClient.cacheScope.value
                outcome?.notification?.let { payload ->
                    val sameAccount = scopeBefore != null && scopeAfter == scopeBefore
                    if (payload.isSessionExpired || sameAccount) {
                        GradeWatchBridge.postNotification(applicationContext, payload)
                    }
                }

                // Immediately cancel or update periodic job based on the freshest monitor state
                // (e.g. SESSION_EXPIRED stops further background polling until re-authenticated).
                GradeWatchBridge.reconcileSchedule(applicationContext, monitor.state.value)
                shouldReschedule = outcome is GradeWatchCheckOutcome.TransientFailure
            } finally {
                jobFinished(params, shouldReschedule)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        runningJob?.cancel()
        runningJob = null
        return false
    }
}
