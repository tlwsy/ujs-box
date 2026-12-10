package com.ujsbox.feature.bus

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.ujsbox.core.common.*
import com.ujsbox.core.network.*
import com.ujsbox.core.storage.*
import com.ujsbox.core.storage.db.UjsBoxCache
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.cookies.ConstantCookiesStorage
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.*

class BusRepositoryTest {
    @Test fun feedFilteringAndOfflineSnapshot() = runBlocking {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY); UjsBoxCache.Schema.create(driver)
        var online = true
        val http = HttpClient(MockEngine {
            if (!online) error("offline")
            respond("""{"lines":[{"lineId":"inbound","lineNumber":"202","directionLabel":"江大","stopsAway":3,"etaMinutes":5,"nearestVehicleLocation":{"latitude":32.19,"longitude":119.52,"coordinateSystem":"WGS84"}}]}""")
        })
        val transport = IsolatedHttpClient(NetworkNamespace.BUS,http,ConstantCookiesStorage())
        val cache = NamespacedCacheStore(driver)
        try {
            val catalog = DefaultBusRepository(transport,cache).refresh()
            assertEquals(setOf("D1","201","202","208","218"),catalog.lines.map { it.lineNumber }.toSet())
            assertFalse(catalog.isLiveTelemetry); assertNotNull(catalog.inlineNotice)
            assertTrue(catalog.lines.flatMap { it.stops }.all { it.location?.coordinateSystem == CoordinateSystem.GCJ02 })
            val config = BusRealtimeEndpointConfig("https://bus.invalid/feed")
            val repo = DefaultBusRepository(transport,cache,config)
            val live = repo.refresh(); assertTrue(live.isLiveTelemetry)
            assertEquals(5,live.lines.single().etaMinutes); assertEquals(CoordinateSystem.WGS84,live.lines.single().nearestVehicleLocation?.coordinateSystem)
            online = false
            val restored = DefaultBusRepository(transport,cache,config).refresh()
            assertFalse(restored.isLiveTelemetry); assertTrue(restored.isOfflineCached); assertNull(restored.lines.single().etaMinutes)
            assertNull(cache.read(StorageNamespace.PANGGUAI,"feed:${config.url}"))
        } finally { http.close(); cache.close() }
    }
    @Test fun queryAndSelection() {
        val vm = BusViewModel(BusModuleEntry(RemoteConfigStore())); vm.onEvent(BusUiEvent.DebugSetState(BusPreset.CONTENT))
        vm.onEvent(BusUiEvent.SelectLine("preview")); assertEquals("preview",assertIs<BusUiState.Content>(vm.state.value).selectedLineId)
        vm.onEvent(BusUiEvent.UpdateQuery("不存在")); val result = assertIs<BusUiState.Content>(vm.state.value)
        assertTrue(result.lines.isEmpty()); assertEquals("不存在",result.query); assertNull(result.selectedLineId)
        vm.onEvent(BusUiEvent.UpdateQuery("")); val restored = assertIs<BusUiState.Content>(vm.state.value)
        assertEquals(1,restored.lines.size); assertEquals("",restored.query)
        assertFailsWith<IllegalArgumentException> { BusRealtimeEndpointConfig("http://bus.invalid/feed") }
    }
    @Test fun viewModelFilteringSelectionAndMaintenancePrecedenceOverLiveAndCachedContent() = runBlocking {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY); UjsBoxCache.Schema.create(driver)
        var online = true
        val http = HttpClient(MockEngine {
            if (!online) error("offline")
            respond("""{"lines":[{"lineId":"l201","lineNumber":"201","directionLabel":"镇江火车站","stopsAway":1,"etaMinutes":3,"nearestVehicleLocation":{"latitude":32.19,"longitude":119.51,"coordinateSystem":"WGS84"}},{"lineId":"l202","lineNumber":"202","directionLabel":"京口区","stopsAway":4,"etaMinutes":9,"nearestVehicleLocation":{"latitude":32.20,"longitude":119.52,"coordinateSystem":"WGS84"}}]}""")
        })
        val transport = IsolatedHttpClient(NetworkNamespace.BUS,http,ConstantCookiesStorage())
        val cache = NamespacedCacheStore(driver)
        val config = RemoteConfigStore()
        val entry = BusModuleEntry(config)
        try {
            val repo = DefaultBusRepository(transport,cache,BusRealtimeEndpointConfig("https://bus.invalid/feed"))
            val vm = BusViewModel(entry,repo)
            val live = withTimeout(3000) {
                assertIs<BusUiState.Content>(vm.state.first { it is BusUiState.Content })
            }
            assertEquals(2,live.lines.size); assertTrue(live.isLiveTelemetry)

            vm.onEvent(BusUiEvent.SelectLine("l201"))
            assertEquals("l201",assertIs<BusUiState.Content>(vm.state.value).selectedLineId)

            vm.onEvent(BusUiEvent.UpdateQuery("202"))
            val only202 = assertIs<BusUiState.Content>(vm.state.value)
            assertEquals(listOf("l202"),only202.lines.map { it.lineId })
            assertNull(only202.selectedLineId)

            vm.onEvent(BusUiEvent.UpdateQuery("无匹配"))
            val zero = assertIs<BusUiState.Content>(vm.state.value)
            assertTrue(zero.lines.isEmpty()); assertEquals("无匹配",zero.query)

            vm.onEvent(BusUiEvent.UpdateQuery(""))
            assertEquals(2,assertIs<BusUiState.Content>(vm.state.value).lines.size)

            val notice = MaintenanceNotice("公交维护","接口维护中",null)
            config.setModuleAvailabilityOverride(ModuleId.BUS,ModuleAvailability.Maintenance(notice))
            assertEquals(notice,assertIs<BusUiState.Maintenance>(vm.state.value).notice)

            config.setModuleAvailabilityOverride(ModuleId.BUS,null)
            online = false
            vm.onEvent(BusUiEvent.Refresh)
            val cached = withTimeout(3000) {
                assertIs<BusUiState.Content>(vm.state.first { it is BusUiState.Content && it.isOfflineCached })
            }
            assertTrue(cached.isOfflineCached); assertEquals(2,cached.lines.size)

            config.setModuleAvailabilityOverride(ModuleId.BUS,ModuleAvailability.Maintenance(notice))
            assertEquals(notice,assertIs<BusUiState.Maintenance>(vm.state.value).notice)
        } finally { http.close(); cache.close() }
    }
}
