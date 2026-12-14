package com.ujsbox.shared

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.ujsbox.core.ble.BleState
import com.ujsbox.core.ble.StubBleClient
import com.ujsbox.core.network.*
import com.ujsbox.core.storage.*
import com.ujsbox.core.storage.db.UjsBoxCache
import com.ujsbox.feature.quzhi.OfflineWaterGateway
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.cookies.ConstantCookiesStorage
import io.ktor.http.*
import kotlinx.coroutines.*
import kotlin.test.*

class BusLiveActivityBridgeTest {
    @Test fun foregroundUsesTheContainersActiveCatalog() = runBlocking {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { UjsBoxCache.Schema.create(it) }
        val cache = NamespacedCacheStore(driver)
        cache.write(StorageNamespace.BUS, "custom_campus_catalog.v1",
            """{"lines":[{"lineId":"local","lineNumber":"本地","stops":[{"name":"东门"}]}]}""")
        val signals = object : PlatformNetworkSignalProvider { override fun currentSignal() = NetworkSignal(false, false, false) }
        val container = AppContainer(PlatformDependencies(cache, InMemorySecureStorage(), signals,
            StubBleClient(BleState.Unsupported), OfflineWaterGateway))
        try {
            val result = container.fetchBusLiveActivitySnapshot("local")
            assertEquals("本地", result.lineNumber)
            assertFalse(result.isLive || result.isError)
            assertTrue(container.fetchBusLiveActivitySnapshot("campus-boxue").isError)
        } finally { container.close() }
    }

    @Test fun backgroundUnknownLineNeedsNoPlatformDependencies() = runBlocking {
        val result = BusLiveActivityBridge.fetchSnapshot("local", "东门")
        assertTrue(result.isError)
        assertFalse(result.isLive)
        assertEquals("未找到对应校内公交线路", result.statusSummary)
    }

    @Test fun backgroundDisallowsRedirectsAndClosesClient() = runBlocking {
        val engine = MockEngine {
            respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://other.invalid/"))
        }
        val base = IsolatedHttpClient(NetworkNamespace.BUS, HttpClient(engine), ConstantCookiesStorage())
        try {
            val result = BusLiveActivityBridge.fetchAndClose(base, "campus-boxue", null)
            assertTrue(result.isError)
            assertEquals(2, engine.requestHistory.size)
            assertTrue(engine.requestHistory.none { it.url.host == "other.invalid" })
            assertFalse(base.client.coroutineContext.job.isActive)
        } finally { engine.close() }
    }

    @Test fun cancellationPropagatesAndClosesClient() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val engine = MockEngine { started.complete(Unit); awaitCancellation() }
        val base = IsolatedHttpClient(NetworkNamespace.BUS, HttpClient(engine), ConstantCookiesStorage())
        try {
            val pending = async { BusLiveActivityBridge.fetchAndClose(base, "campus-boxue", null) }
            withTimeout(3_000) { started.await(); pending.cancelAndJoin() }
            assertTrue(pending.isCancelled)
            assertFalse(base.client.coroutineContext.job.isActive)
        } finally { engine.close() }
    }
}
