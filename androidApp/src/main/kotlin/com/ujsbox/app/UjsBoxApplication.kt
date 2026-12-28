package com.ujsbox.app

import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.webkit.CookieManager
import android.webkit.WebStorage
import androidx.core.content.edit
import com.ujsbox.app.ui.AndroidXCampusAuthWebIsolationEngine
import com.ujsbox.app.ui.AndroidXPortalWebIsolationEngine
import com.ujsbox.app.ui.card.AndroidXProfileWebIsolationEngine
import com.ujsbox.app.ui.parcel.ParcelWebSessionCoordinator
import com.ujsbox.app.ui.settings.ANDROID_UX_PREFS_NAME
import com.ujsbox.app.widget.ExamCountdownWidgetStore
import com.ujsbox.app.widget.ParcelWidgetStore
import com.ujsbox.app.widget.TimetableWidgetStore
import com.ujsbox.core.network.NetworkPlatformContext
import com.ujsbox.core.storage.DatabaseDriverFactory
import com.ujsbox.core.storage.StorageNamespace
import com.ujsbox.feature.academic.CourseReminderPlan
import com.ujsbox.feature.feedback.FeedbackRelayEndpointConfig
import com.ujsbox.feature.pangguai.LaundryReminderPlan
import com.ujsbox.feature.pangguai.QiekjRequestSigner
import com.ujsbox.feature.parcel.ParcelReminderPlan
import com.ujsbox.shared.AppContainer
import com.ujsbox.shared.AppDataWipeResult
import com.ujsbox.shared.PlatformDependencies
import com.ujsbox.shared.RemoteConfigEndpointConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import org.maplibre.android.MapLibre
import org.maplibre.android.module.http.HttpRequestUtil
import kotlin.coroutines.resume

/**
 * Owns the single shared KMP dependency container and MapLibre runtime setup for Android.
 */
class UjsBoxApplication : Application() {
    internal val pangguaiAlarms by lazy { PangguaiAlarms(this) }
    internal val academicAlarms by lazy { AcademicAlarms(this) }
    internal val parcelAlarms by lazy { ParcelAlarms(this) }
    internal val crashReporter by lazy { AndroidCrashReporter.create(this) }

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val wipeMutex = Mutex()
    private val containerLock = Any()

    private val _containerEpoch = MutableStateFlow(0)
    internal val containerEpoch: StateFlow<Int> = _containerEpoch.asStateFlow()

    private val _postWipeWarning = MutableStateFlow<String?>(null)
    internal val postWipeWarning: StateFlow<String?> = _postWipeWarning.asStateFlow()

    @Volatile
    private var currentContainer: AppContainer? = null

    val container: AppContainer
        get() = currentContainer ?: synchronized(containerLock) {
            currentContainer ?: createContainer().also { currentContainer = it }
        }

    internal fun dismissPostWipeWarning() {
        _postWipeWarning.value = null
    }

    private fun createContainer(): AppContainer = AppContainer(
        PlatformDependencies(
            database = DatabaseDriverFactory(applicationContext),
            network = NetworkPlatformContext(applicationContext),
            laundrySigner = QiekjRequestSigner.defaultClient(),
            laundryOrderAuthority = AndroidWasherOrderAuthority(applicationContext),
            laundryPhoneBrand = Build.MANUFACTURER.orEmpty().ifBlank { "Android" },
            feedbackRelayEndpoint = FeedbackRelayEndpointConfig(
                baseUrl = BuildConfig.FEEDBACK_RELAY_URL.takeIf { it.isNotBlank() },
                allowDebugLocalHttp = BuildConfig.DEBUG,
            ),
            remoteConfigEndpoint = RemoteConfigEndpointConfig(
                primaryUrl = BuildConfig.REMOTE_CONFIG_URL.takeIf { it.isNotBlank() },
            ),
            updateFeedUrl = BuildConfig.UPDATE_FEED_URL.takeIf { it.isNotBlank() },
        ),
    ).also { appContainer ->
        crashReporter.attachBreadcrumbSink(appContainer.diagnosticLogStore)
    }

    /**
     * Runs full wipe in the application scope so configuration changes or sheet dismissal cannot
     * cancel cleanup or strand a retired container.
     */
    internal suspend fun executeFullWipe(): AppDataWipeResult = appScope.async {
        wipeMutex.withLock {
            val result = container.wipeAllLocalData()
            if (result !is AppDataWipeResult.Success) {
                return@withLock result
            }
            withContext(NonCancellable) {
                val warnings = clearPlatformDataAfterWipe()
                rebuildContainerLocked()
                _postWipeWarning.value = if (warnings.isEmpty()) {
                    null
                } else {
                    "本机账号与业务数据已重置，但部分系统网页缓存未完全确认清理：${warnings.joinToString("；")}。建议彻底关闭并重启应用。"
                }
                _containerEpoch.value += 1
            }
            result
        }
    }.await()

    private fun rebuildContainerLocked(): AppContainer = synchronized(containerLock) {
        val old = currentContainer
        currentContainer = null
        old?.close()
        createContainer().also { currentContainer = it }
    }

    /**
     * Clears platform-side state strictly after [AppContainer.wipeAllLocalData] returns Success.
     * Returns non-empty warning messages if any WebView cleanup could not be verified.
     */
    private suspend fun clearPlatformDataAfterWipe(): List<String> {
        val warnings = mutableListOf<String>()
        runCatching { pangguaiAlarms.reconcile(LaundryReminderPlan(ready = true, alerts = emptyList())) }
        runCatching { academicAlarms.reconcile(CourseReminderPlan(ready = true, alerts = emptyList())) }
        runCatching { parcelAlarms.reconcile(ParcelReminderPlan(ready = true, alerts = emptyList())) }
        runCatching { GradeWatchBridge.cancelSchedule(this) }
        runCatching { GradeWatchBridge.clearDeliveredNotifications(this) }
        runCatching { FeedbackWatchBridge.cancelSchedule(this) }
        runCatching { FeedbackWatchBridge.clearDeliveredNotifications(this) }
        runCatching { getSystemService(NotificationManager::class.java)?.cancelAll() }

        runCatching { TimetableWidgetStore.sync(this, null, ready = true) }
        runCatching { ExamCountdownWidgetStore.sync(this, null, ready = true) }
        runCatching { ParcelWidgetStore.sync(this, null) }
        runCatching { AcademicCalendarBridge.clearLocalExportFilesAndMetadata(this) }

        val (parcelCleared, parcelError) = runCatching {
            ParcelWebSessionCoordinator.clearIsolatedSession()
        }.getOrElse { false to "驿站隔离网页会话清理异常" }
        if (!parcelCleared) {
            warnings += parcelError ?: "驿站隔离网页会话未完全清除"
        }

        withContext(Dispatchers.Main.immediate) {
            val cardWiped = runCatching { AndroidXProfileWebIsolationEngine.wipeOwnedProfiles() }.getOrDefault(false)
            if (!cardWiped) warnings += "校园卡隔离网页会话未完全清除"
            val portalWiped = runCatching { AndroidXPortalWebIsolationEngine.wipeOwnedProfiles() }.getOrDefault(false)
            if (!portalWiped) warnings += "办事大厅隔离网页会话未完全清除"
            val authWiped = runCatching { AndroidXCampusAuthWebIsolationEngine.wipeOwnedProfiles() }.getOrDefault(false)
            if (!authWiped) warnings += "统一认证隔离网页会话未完全清除"
            val defaultCookiesCleared = runCatching {
                val cookieManager = CookieManager.getInstance()
                val completed = withTimeoutOrNull(DEFAULT_COOKIE_WIPE_TIMEOUT_MS) {
                    suspendCancellableCoroutine { continuation ->
                        cookieManager.removeAllCookies {
                            if (continuation.isActive) continuation.resume(true)
                        }
                    }
                }
                cookieManager.flush()
                completed == true
            }.getOrDefault(false)
            if (!defaultCookiesCleared) {
                warnings += "默认网页 Cookie 清理超时或失败"
            }
            val storageCleared = runCatching {
                WebStorage.getInstance().deleteAllData()
                true
            }.getOrDefault(false)
            if (!storageCleared) {
                warnings += "默认网页本地存储清理失败"
            }
        }

        listOf(
            ANDROID_UX_PREFS_NAME,
            "ujs_dev_prefs",
            "${StorageNamespace.BUS.name}.maplibre",
        ).forEach { name ->
            runCatching { getSharedPreferences(name, Context.MODE_PRIVATE).edit { clear() } }
        }

        runCatching { crashReporter.clearAll() }
        return warnings
    }

    override fun onCreate() {
        super.onCreate()
        crashReporter.install()
        // Delete any leftover ephemeral WebView profiles from prior runs before any are loaded in memory.
        AndroidXProfileWebIsolationEngine.sweepStaleProfiles()
        AndroidXPortalWebIsolationEngine.sweepStaleProfiles()
        AndroidXCampusAuthWebIsolationEngine.sweepStaleProfiles()
        MapLibre.getInstance(this)
        val tileHttpClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request().newBuilder()
                    .header("User-Agent", "UJSBox/${BuildConfig.VERSION_NAME} (Android; ${BuildConfig.APPLICATION_ID})")
                    .build()
                chain.proceed(request)
            }
            .build()
        HttpRequestUtil.setOkHttpClient(tileHttpClient)
    }

    override fun onTerminate() {
        synchronized(containerLock) {
            currentContainer?.close()
            currentContainer = null
        }
        super.onTerminate()
    }

    companion object {
        private const val DEFAULT_COOKIE_WIPE_TIMEOUT_MS = 4_000L
    }
}
