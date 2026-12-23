package com.ujsbox.app

import android.app.Application
import android.os.Build
import com.ujsbox.core.network.NetworkPlatformContext
import com.ujsbox.core.storage.DatabaseDriverFactory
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
    internal val libraryAlarms by lazy { LibraryAlarms(this) }

    val container: AppContainer by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        AppContainer(
            PlatformDependencies(
                database = DatabaseDriverFactory(applicationContext),
                network = NetworkPlatformContext(applicationContext),
                laundrySigner = QiekjRequestSigner.defaultClient(),
                laundryOrderAuthority = AndroidWasherOrderAuthority(applicationContext),
                laundryPhoneBrand = Build.MANUFACTURER.orEmpty().ifBlank { "Android" },
            )
        )
    }

    override fun onCreate() {
        super.onCreate()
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
