package com.ujsbox.app.ui

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.ujsbox.core.ble.BleState
import com.ujsbox.core.ble.StubBleClient
import com.ujsbox.core.network.NetworkSignal
import com.ujsbox.core.network.PlatformNetworkSignalProvider
import com.ujsbox.core.storage.InMemorySecureStorage
import com.ujsbox.core.storage.NamespacedCacheStore
import com.ujsbox.core.storage.db.UjsBoxCache
import com.ujsbox.shared.AppContainer
import com.ujsbox.shared.PlatformDependencies

/**
 * Provides an isolated, zero-disk, zero-Keystore in-memory [AppContainer] for JVM Compose UI tests.
 */
internal object TestUiFixtures {
    fun createInMemoryContainer(): AppContainer {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { UjsBoxCache.Schema.create(it) }
        val cache = NamespacedCacheStore(driver)
        val secure = InMemorySecureStorage()
        val signals = object : PlatformNetworkSignalProvider {
            override fun currentSignal() = NetworkSignal(
                hasActiveVpnTransport = false,
                hasSystemProxy = false,
                isMetered = false,
            )
        }
        return AppContainer(
            PlatformDependencies(
                cache = cache,
                secureStorage = secure,
                networkSignalProvider = signals,
                bleClient = StubBleClient(BleState.Ready),
                waterGateway = null,
            ),
        )
    }
}
