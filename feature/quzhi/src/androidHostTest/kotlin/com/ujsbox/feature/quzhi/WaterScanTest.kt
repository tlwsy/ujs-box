package com.ujsbox.feature.quzhi

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.ujsbox.core.ble.BleState
import com.ujsbox.core.ble.StubBleClient
import com.ujsbox.core.common.DomainError
import com.ujsbox.core.common.RemoteConfigStore
import com.ujsbox.core.network.IsolatedHttpClient
import com.ujsbox.core.network.NetworkNamespace
import com.ujsbox.core.storage.InMemorySecureStorage
import com.ujsbox.core.storage.NamespacedCacheStore
import com.ujsbox.core.storage.db.UjsBoxCache
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.cookies.ConstantCookiesStorage
import kotlinx.coroutines.*
import kotlin.test.*

class WaterScanTest : WaterGateway {
    private val cache = NamespacedCacheStore(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also {
        UjsBoxCache.Schema.create(it)
    })
    private val secure = InMemorySecureStorage()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val mac = "AABBCCDDEEFF"
    private val scan = WaterSessionUiEvent.BindDeviceByQr("KLCXKJ-Water,M,$mac")
    private val secondScan = WaterSessionUiEvent.BindDeviceByQr("00:11:22:33:44:55")
    private val login = WaterSessionUiEvent.Login("00000000000", "fixture")
    private val sms = WaterSessionUiEvent.LoginWithSms("00000000000", "123456")
    private var owner = "first"
    private var lookups = 0
    private var starts = 0
    private var lookupGate: CompletableDeferred<Unit>? = null
    private var failLookup = false
    private val http = HttpClient(MockEngine { request ->
        val data = when (request.url.encodedPath) {
            "/user/login", "/user/registerAndLogin" ->
                """{"userId":"u","loginCode":"fixture","userAccount":{"accountId":"$owner","projectId":"p"}}"""
            "/device/info/mac" -> {
                lookups++
                lookupGate?.await()
                val id = if (request.url.parameters["macAddress"] == mac) "one" else "two"
                if (failLookup) "{}" else """{"snCode":"$id","deviceName":"tap-$id"}"""
            }
            "/account/wallet" -> """{"money":"1.00"}"""
            else -> fail("Unexpected vendor request")
        }
        respond("""{"success":true,"data":$data}""")
    })
    private val api = QzxyCloudClient(IsolatedHttpClient(NetworkNamespace.QUZHI, http, ConstantCookiesStorage()))
    private fun create() = WaterSessionController(cache, QuzhiModuleEntry(RemoteConfigStore()),
        StubBleClient(BleState.PermissionRequired), this, scope, QuzhiAccountRepository(api, secure, cache))
        .also { it.pollDelay = { awaitCancellation() } }
    private var controller = create()
    private val idle get() = assertIs<WaterSessionUiState.Idle>(controller.state.value)
    private val first = WaterDeviceSummary("one", "tap-one")
    private var startGate: CompletableDeferred<Unit>? = null
    private var stopGate: CompletableDeferred<Unit>? = null
    private var unsettled = false

    override suspend fun start(session: WaterSessionSnapshot): WaterReply {
        starts++
        startGate?.await()
        return WaterReply.Dispensing(session.orderId, session.deviceId, 0, 0)
    }

    override suspend fun stop(session: WaterSessionSnapshot): WaterReply {
        stopGate?.await()
        return lookup(session)
    }

    override suspend fun lookup(session: WaterSessionSnapshot): WaterReply =
        if (unsettled) WaterReply.Unconfirmed(DomainError.ParseFailure("fixture"))
        else WaterReply.Settled(session.orderId, session.deviceId, 12, 3, WaterStopTrigger.APP_BUTTON)

    @AfterTest fun close() {
        scope.cancel()
        http.close()
        cache.close()
    }

    // Use only for account actions with no active poll.
    private suspend fun send(event: WaterSessionUiEvent) {
        controller.dispatch(event)
        withTimeout(4000) { scope.coroutineContext.job.children.toList().joinAll() }
    }

    @Test fun lookupShowsProgressThenCachedRescanFocusSurvivesRefreshAndCanBeCleared() = runBlocking {
        send(login)
        val gate = CompletableDeferred<Unit>()
        lookupGate = gate
        controller.dispatch(scan)
        assertTrue(idle.isResolvingScan)
        assertNull(idle.focusedDevice)
        gate.complete(Unit)
        withTimeout(4000) { scope.coroutineContext.job.children.toList().joinAll() }
        assertEquals(first, idle.focusedDevice)
        assertEquals(listOf(first), idle.devices)
        assertFalse(idle.isResolvingScan)
        send(WaterSessionUiEvent.RefreshAccount)
        assertEquals(first, idle.focusedDevice)
        send(WaterSessionUiEvent.ClearFocusedDevice)
        assertNull(idle.focusedDevice)
        controller = create()
        controller.dispatch(WaterSessionUiEvent.BindDeviceByQr("aa:bb:cc:dd:ee:ff"))
        assertEquals(first, idle.focusedDevice)
        assertEquals(1, lookups)
        send(WaterSessionUiEvent.RemoveSavedDevice("one"))
        assertNull(idle.focusedDevice)
        assertTrue(idle.devices.isEmpty())
        send(scan)
        assertEquals(2, lookups)
        owner = "second"
        send(login)
        assertTrue(idle.devices.isEmpty())
        assertNull(idle.focusedDevice)
        send(scan)
        assertEquals(3, lookups)
        send(WaterSessionUiEvent.SignOut)
        assertNull(idle.focusedDevice)
        assertNull(cache.read(quzhi, "water-mac-bindings"))
        assertEquals(0, starts)
    }

    @Test fun pendingScanIsMemoryOnlyAndResumesOnceWithEitherLogin() = runBlocking {
        send(scan)
        controller = create()
        send(login)
        assertEquals(0, lookups)
        send(WaterSessionUiEvent.SignOut)
        send(scan)
        send(WaterSessionUiEvent.SignOut)
        send(sms)
        assertEquals(0, lookups)
        for (event in listOf(login, sms)) {
            send(WaterSessionUiEvent.SignOut)
            send(scan)
            assertEquals(QuzhiAccountState.SignedOut, controller.accountState.value)
            assertNull(cache.read(quzhi, "devices"))
            assertNull(cache.read(quzhi, "water-mac-bindings"))
            assertNull(idle.focusedDevice)
            send(event)
            assertEquals(first, idle.focusedDevice)
            send(WaterSessionUiEvent.ClearFocusedDevice)
            send(event)
            assertNull(idle.focusedDevice)
        }
        assertEquals(2, lookups)
        assertEquals(0, starts)
    }

    @Test fun failedLookupStopsResolvingAndDoesNotCacheOrStart() = runBlocking {
        send(login)
        failLookup = true
        send(scan)
        assertIs<QuzhiAccountState.Error>(controller.accountState.value)
        assertFalse(idle.isResolvingScan)
        assertNull(idle.focusedDevice)
        assertTrue(idle.devices.isEmpty())
        failLookup = false
        send(scan)
        assertEquals(first, idle.focusedDevice)
        assertEquals(2, lookups)
        assertEquals(0, starts)
    }

    @Test fun scanDuringInFlightStartOrStopCannotQueueAndDismissANewReceipt() = runBlocking {
        send(login)
        send(scan)
        val starting = CompletableDeferred<Unit>()
        startGate = starting
        controller.dispatch(WaterSessionUiEvent.Start("one"))
        assertIs<WaterSessionUiState.Starting>(controller.state.value)
        controller.dispatch(secondScan)
        starting.complete(Unit)
        assertIs<WaterSessionUiState.Dispensing>(controller.state.value)
        val stopping = CompletableDeferred<Unit>()
        stopGate = stopping
        controller.dispatch(WaterSessionUiEvent.Stop)
        assertIs<WaterSessionUiState.StoppingConfirming>(controller.state.value)
        controller.dispatch(secondScan)
        stopping.complete(Unit)
        withTimeout(4000) { scope.coroutineContext.job.children.toList().joinAll() }
        assertIs<WaterSessionUiState.Settled>(controller.state.value)
        assertEquals(1, lookups)
        assertEquals(1, starts)
    }

    @Test fun scansCannotReplaceLiveStoppingUnsettledOrBleSessionsButCanDismissAReceipt() = runBlocking {
        send(login)
        send(scan)
        assertEquals(0, starts)
        controller.dispatch(WaterSessionUiEvent.Start("one"))
        fun assertIgnored() {
            val before = controller.state.value
            val journal = cache.read(quzhi, "water-session")
            controller.dispatch(secondScan)
            assertSame(before, controller.state.value)
            assertEquals(journal, cache.read(quzhi, "water-session"))
            assertEquals(1, lookups)
            assertEquals(1, starts)
        }
        assertIs<WaterSessionUiState.Dispensing>(controller.state.value)
        assertIgnored()
        unsettled = true
        val gate = CompletableDeferred<Unit>()
        stopGate = gate
        controller.dispatch(WaterSessionUiEvent.Stop)
        assertIs<WaterSessionUiState.StoppingConfirming>(controller.state.value)
        assertIgnored()
        gate.complete(Unit)
        assertIs<WaterSessionUiState.ReconcilingUnsettled>(controller.state.value)
        assertIgnored()
        controller.dispatch(WaterSessionUiEvent.SwitchToBleFallback)
        assertIs<WaterSessionUiState.BlePermissionNeeded>(controller.state.value)
        assertIgnored()
        unsettled = false
        controller.dispatch(WaterSessionUiEvent.Reconcile)
        assertIs<WaterSessionUiState.Settled>(controller.state.value)
        send(secondScan)
        assertEquals("two", idle.focusedDevice?.deviceId)
        assertEquals("null", cache.read(quzhi, "water-session"))
        assertEquals(1, starts)
        assertEquals(2, lookups)
    }
}
