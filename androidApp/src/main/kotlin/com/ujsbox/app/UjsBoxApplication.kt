package com.ujsbox.app

import android.app.Application
import android.os.Build
import com.ujsbox.core.network.NetworkPlatformContext
import com.ujsbox.core.storage.DatabaseDriverFactory
import com.ujsbox.app.ui.card.AndroidXProfileWebIsolationEngine
import com.ujsbox.feature.feedback.FeedbackRelayEndpointConfig
import com.ujsbox.feature.pangguai.QiekjRequestSigner
import com.ujsbox.shared.AppContainer
import com.ujsbox.shared.PlatformDependencies
import okhttp3.OkHttpClient
import org.maplibre.android.MapLibre
import org.maplibre.android.module.http.HttpRequestUtil

/**
 * Owns the single shared KMP dependency container and MapLibre runtime setup for Android.
 */
class UjsBoxApplication : Application() {
    internal val pangguaiAlarms by lazy { PangguaiAlarms(this) }
    internal val academicAlarms by lazy { AcademicAlarms(this) }
    internal val parcelAlarms by lazy { ParcelAlarms(this) }
    internal val crashReporter by lazy { AndroidCrashReporter.create(this) }

    val container: AppContainer by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        AppContainer(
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
            )
        ).also { appContainer ->
            crashReporter.attachBreadcrumbSink(appContainer.diagnosticLogStore)
        }
    }

    override fun onCreate() {
        super.onCreate()
        crashReporter.install()
        // Delete any leftover ephemeral card WebView profiles from prior runs before any are loaded in memory.
        AndroidXProfileWebIsolationEngine.sweepStaleProfiles()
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
        container.close()
        super.onTerminate()
    }
}
