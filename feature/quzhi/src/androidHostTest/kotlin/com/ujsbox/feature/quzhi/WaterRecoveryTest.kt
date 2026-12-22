package com.ujsbox.feature.quzhi

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.ujsbox.core.ble.*
import com.ujsbox.core.common.*
import com.ujsbox.core.storage.*
import com.ujsbox.core.storage.db.UjsBoxCache
import kotlinx.coroutines.*
import kotlin.test.*

class WaterRecoveryTest {
    @Test fun commitBeforeStartAndRequireMatchingReceiptAfterRestart() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            UjsBoxCache.Schema.create(driver)
            val cache = NamespacedCacheStore(driver)
            val entry = QuzhiModuleEntry(RemoteConfigStore())
            var physicalStop = false
            var starts = 0
            var stops = 0
            var lookups = 0
            val gateway = object : WaterGateway {
                override suspend fun start(session: WaterSessionSnapshot): WaterReply {
                    starts++
                    assertContains(cache.read(StorageNamespace.QUZHI, "water-session").orEmpty(), session.orderId)
                    assertTrue(session.startedAtEpochMillis > 0)
                    assertContains(cache.read(StorageNamespace.QUZHI, "water-session").orEmpty(), session.startedAtEpochMillis.toString())
                    assertEquals(WaterChannel.CLOUD_4G, session.channel)
                    return WaterReply.Dispensing(session.orderId, session.deviceId, 0, 0)
                }
                override suspend fun stop(session: WaterSessionSnapshot): WaterReply {
                    stops++
                    assertEquals(WaterPhase.STOPPING, session.phase)
                    return WaterReply.Unconfirmed(DomainError.Timeout)
                }
                override suspend fun lookup(session: WaterSessionSnapshot): WaterReply {
                    lookups++
                    return WaterReply.Settled(if (physicalStop) session.orderId else "other", session.deviceId,
                        30, 10, WaterStopTrigger.DEVICE_PHYSICAL_BUTTON)
                }
            }
            fun restore() = WaterSessionController(cache, entry, StubBleClient(BleState.BluetoothDisabled), gateway, scope)
            val first = restore()
            first.dispatch(WaterSessionUiEvent.Start("fixture"))
            val order = assertIs<WaterSessionUiState.Dispensing>(first.state.value).session.orderId
            first.dispatch(WaterSessionUiEvent.Start("duplicate"))
            assertEquals(1, starts)
            first.dispatch(WaterSessionUiEvent.SwitchToBleFallback)
            assertEquals(DomainError.BluetoothOff, assertIs<WaterSessionUiState.BlePermissionNeeded>(first.state.value).reason)
            first.dispatch(WaterSessionUiEvent.Stop)
            assertEquals(order, assertIs<WaterSessionUiState.ReconcilingUnsettled>(first.state.value).session.orderId)
            first.dispatch(WaterSessionUiEvent.Stop)
            assertEquals(1, stops)
            assertEquals(1, lookups)
            val restarted = restore()
            assertIs<WaterSessionUiState.ReconcilingUnsettled>(restarted.state.value)
            assertEquals(2, lookups)
            physicalStop = true
            restarted.dispatch(WaterSessionUiEvent.SyncDeviceStop)
            val settled = assertIs<WaterSessionUiState.Settled>(restarted.state.value).session
            assertEquals(order, settled.orderId)
            assertEquals(WaterStopTrigger.DEVICE_PHYSICAL_BUTTON, settled.stopTrigger)
            assertEquals(settled, assertIs<WaterSessionUiState.Settled>(restore().state.value).session)
        } finally { scope.cancel(); driver.close() }
    }
}
