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
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.ujsbox.feature.feedback.FeedbackError
import com.ujsbox.feature.feedback.FeedbackReplyNotification
import com.ujsbox.feature.feedback.FeedbackSyncSource
import com.ujsbox.feature.feedback.FeedbackWatchUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val FEEDBACK_ALERT_CHANNEL = "feedback.replies"
private const val FEEDBACK_WATCH_JOB_ID = 20416
private const val FEEDBACK_WATCH_SCHEDULER_PREFS = "ujsbox.feedback_watch.scheduler"
private const val KEY_FEEDBACK_SCHEDULED_ACTIVE = "scheduled_active"
private const val KEY_FEEDBACK_SCHEDULED_INTERVAL_MIN = "scheduled_interval_min"
private const val FEEDBACK_MIN_WORK_INTERVAL_MINUTES = 15L
private const val FEEDBACK_READY_WAIT_TIMEOUT_MS = 5_000L

/**
 * Native Android JobScheduler, network-restore observer, and local notification bridge for Issue #16.
 * Delegates all outbox flushing, idempotency, spam filtering, and incremental sync to KMP FeedbackReplyMonitor.
 */
internal object FeedbackWatchBridge {
    fun needsPermission(context: Context): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED

    fun canNotify(context: Context): Boolean {
        if (needsPermission(context)) return false
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        if (!manager.areNotificationsEnabled()) return false
        val channel = manager.getNotificationChannel(FEEDBACK_ALERT_CHANNEL)
        return channel?.importance != NotificationManager.IMPORTANCE_NONE
    }

    fun notificationSettingsIntent(context: Context): Intent {
        val manager = context.getSystemService(NotificationManager::class.java)
        val channelBlocked = manager?.areNotificationsEnabled() == true &&
            manager.getNotificationChannel(FEEDBACK_ALERT_CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE
        return Intent(
            if (channelBlocked) Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS else Settings.ACTION_APP_NOTIFICATION_SETTINGS,
        )
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            .putExtra(Settings.EXTRA_CHANNEL_ID, FEEDBACK_ALERT_CHANNEL)
    }

    fun reconcileSchedule(context: Context, state: FeedbackWatchUiState) {
        if (!state.ready) return
        val appContext = context.applicationContext
        val scheduler = appContext.getSystemService(JobScheduler::class.java) ?: return
        val prefs = appContext.getSharedPreferences(FEEDBACK_WATCH_SCHEDULER_PREFS, Context.MODE_PRIVATE)

        if (!state.shouldRunBackgroundChecks) {
            scheduler.cancel(FEEDBACK_WATCH_JOB_ID)
            prefs.edit()
                .putBoolean(KEY_FEEDBACK_SCHEDULED_ACTIVE, false)
                .remove(KEY_FEEDBACK_SCHEDULED_INTERVAL_MIN)
                .apply()
            return
        }

        val intervalMinutes = state.recommendedIntervalMinutes.toLong()
            .coerceIn(FEEDBACK_MIN_WORK_INTERVAL_MINUTES, 360L)
        val intervalMillis = intervalMinutes * 60_000L
        val existing = scheduler.getPendingJob(FEEDBACK_WATCH_JOB_ID)
        val wasActive = prefs.getBoolean(KEY_FEEDBACK_SCHEDULED_ACTIVE, false)
        val prevInterval = prefs.getLong(KEY_FEEDBACK_SCHEDULED_INTERVAL_MIN, -1L)
        if (existing != null && wasActive && prevInterval == intervalMinutes) {
            return
        }

        val jobInfo = JobInfo.Builder(
            FEEDBACK_WATCH_JOB_ID,
            ComponentName(appContext, FeedbackWatchJobService::class.java),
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
                .putBoolean(KEY_FEEDBACK_SCHEDULED_ACTIVE, true)
                .putLong(KEY_FEEDBACK_SCHEDULED_INTERVAL_MIN, intervalMinutes)
                .apply()
        } else {
            prefs.edit()
                .putBoolean(KEY_FEEDBACK_SCHEDULED_ACTIVE, false)
                .remove(KEY_FEEDBACK_SCHEDULED_INTERVAL_MIN)
                .apply()
        }
    }

    fun cancelSchedule(context: Context) {
        val appContext = context.applicationContext
        val scheduler = appContext.getSystemService(JobScheduler::class.java)
        scheduler?.cancel(FEEDBACK_WATCH_JOB_ID)
        appContext.getSharedPreferences(FEEDBACK_WATCH_SCHEDULER_PREFS, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .apply()
    }

    fun clearDeliveredNotifications(context: Context) {
        val manager = context.applicationContext.getSystemService(NotificationManager::class.java) ?: return
        runCatching {
            manager.activeNotifications
                .filter { it.tag?.startsWith("feedback-reply:") == true }
                .forEach { manager.cancel(it.tag, it.id) }
        }
    }

    fun postNotification(context: Context, payload: FeedbackReplyNotification): Boolean {
        val appContext = context.applicationContext
        if (!canNotify(appContext)) return false
        val manager = appContext.getSystemService(NotificationManager::class.java) ?: return false
        manager.createNotificationChannel(
            NotificationChannel(FEEDBACK_ALERT_CHANNEL, "意见反馈回复", NotificationManager.IMPORTANCE_DEFAULT),
        )

        val deepLink = payload.deepLink.takeIf { it.startsWith("ujsbox://feedback") }
            ?: "ujsbox://feedback"
        val openIntent = Intent(Intent.ACTION_VIEW, Uri.parse(deepLink), appContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pendingIntent = PendingIntent.getActivity(
            appContext,
            payload.id.hashCode(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = Notification.Builder(appContext, FEEDBACK_ALERT_CHANNEL)
            .setSmallIcon(R.drawable.ic_notifications)
            .setContentTitle(payload.title)
            .setContentText(payload.body)
            .setStyle(Notification.BigTextStyle().bigText(payload.body))
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build()

        return runCatching {
            manager.notify("feedback-reply:${payload.id}", 16, notification)
            true
        }.getOrDefault(false)
    }

    /**
     * Registers a default network callback that invokes [onRestored] when connectivity returns
     * after an offline interval or when validated internet becomes available.
     */
    fun registerNetworkRestoreCallback(
        context: Context,
        onRestored: () -> Unit,
    ): (() -> Unit)? {
        val manager = context.applicationContext.getSystemService(ConnectivityManager::class.java) ?: return null
        val currentlyConnected = runCatching {
            val active = manager.activeNetwork
            val caps = active?.let { manager.getNetworkCapabilities(it) }
            caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        }.getOrDefault(false)
        var sawUnavailable = !currentlyConnected
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (sawUnavailable) {
                    sawUnavailable = false
                    onRestored()
                }
            }

            override fun onLost(network: Network) {
                sawUnavailable = true
            }

            override fun onUnavailable() {
                sawUnavailable = true
            }
        }
        return runCatching<() -> Unit> {
            manager.registerDefaultNetworkCallback(callback)
            return@runCatching {
                runCatching { manager.unregisterNetworkCallback(callback) }
            }
        }.getOrNull()
    }
}

class FeedbackWatchJobService : JobService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var runningJob: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val app = applicationContext as? UjsBoxApplication ?: return false
        runningJob?.cancel()
        runningJob = serviceScope.launch {
            var shouldReschedule = false
            try {
                val monitor = app.container.feedbackReplyMonitor
                val readyState = withTimeoutOrNull(FEEDBACK_READY_WAIT_TIMEOUT_MS) {
                    monitor.state.first { it.ready }
                } ?: monitor.state.value

                if (!readyState.ready) {
                    shouldReschedule = true
                    return@launch
                }

                val outcome = runCatching {
                    monitor.checkAndSync(source = FeedbackSyncSource.BACKGROUND, force = false)
                }.getOrNull()

                outcome?.notification?.let { payload ->
                    FeedbackWatchBridge.postNotification(applicationContext, payload)
                }

                FeedbackWatchBridge.reconcileSchedule(applicationContext, monitor.state.value)
                shouldReschedule = outcome?.error in setOf(
                    FeedbackError.NETWORK,
                    FeedbackError.TIMEOUT,
                    FeedbackError.SERVER,
                    FeedbackError.RATE_LIMITED,
                )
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
