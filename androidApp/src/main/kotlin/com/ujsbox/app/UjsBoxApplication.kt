package com.ujsbox.app

import android.app.Application
import com.ujsbox.core.network.NetworkPlatformContext
import com.ujsbox.core.storage.DatabaseDriverFactory
import com.ujsbox.shared.AppContainer
import com.ujsbox.shared.PlatformDependencies

/**
 * Owns the single shared KMP dependency container for the Android process.
 */
class UjsBoxApplication : Application() {
    val container: AppContainer by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        AppContainer(
            PlatformDependencies(
                database = DatabaseDriverFactory(applicationContext),
                network = NetworkPlatformContext(applicationContext),
            )
        )
    }

    override fun onTerminate() {
        container.close()
        super.onTerminate()
    }
}
