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
    @Test fun customCatalogPersistenceTelemetryAndViewModel() = runBlocking {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { UjsBoxCache.Schema.create(it) }
        val cache = NamespacedCacheStore(driver)
        val http = HttpClient(MockEngine { respond("""{"lines":[{"lineId":"local","lineNumber":"test","directionLabel":"","etaMinutes":3}]}""") })
        val transport = IsolatedHttpClient(NetworkNamespace.BUS, http, ConstantCookiesStorage())
        val config = BusRealtimeEndpointConfig("https://bus.invalid/feed")
        val raw = """{"version":1,"coordinateSystem":"gcj02","lines":[{"lineId":"local","lineNumber":"校内","stops":[{"name":"站","lat":32.201,"lon":119.511}],"routePath":[{"lat":32.201,"lon":119.511},{"lat":32.202,"lon":119.512},{"lat":32.203,"lon":119.513}]}]}"""
        try {
            val repo = DefaultBusRepository(transport, cache, config)
            val builtIn = repo.exportActiveCatalogJson()
            val vm = BusViewModel(BusModuleEntry(RemoteConfigStore()), repo)
            vm.onEvent(BusUiEvent.ImportCustomCatalog(raw))
            val result = withTimeout(3000) { vm.state.first { it is BusUiState.Content && it.isCustomCatalog } as BusUiState.Content }
            val line = result.lines.single()
            val firstPoint = CoordinateConverter.gcj02ToWgs84(GeoPoint(32.201, 119.511, CoordinateSystem.GCJ02))
            assertEquals(firstPoint, line.stops.single().location)
            assertEquals(firstPoint, line.routePath.first())
            assertEquals(3, line.routePath.size)
            assertEquals(3, line.etaMinutes)
            assertTrue(line.isLiveTelemetry)
            val exported = vm.exportActiveCatalogJson()
            val reopened = DefaultBusRepository(transport, cache, config)
            assertEquals(exported, reopened.exportActiveCatalogJson())
            assertEquals(line.routePath, reopened.importCustomCatalog(exported).getOrThrow().single().routePath)
            for (invalid in listOf(raw.replace("32.203", "33.0"), raw.replace("gcj02", "unknown"), raw.replace("\"lon\":119.511", "\"lon\":null"), raw.replace("\"version\":1", "\"version\":2"))) {
                assertTrue(repo.importCustomCatalog(invalid).isFailure)
                assertEquals(exported, repo.exportActiveCatalogJson())
            }
            vm.onEvent(BusUiEvent.ImportCustomCatalog("{}"))
            withTimeout(3000) { vm.catalogFeedback.first { it?.contains("格式错误") == true } }
            vm.onEvent(BusUiEvent.ResetCustomCatalog)
            withTimeout(3000) { vm.catalogFeedback.first { it?.contains("已恢复") == true } }
            withTimeout(3000) { vm.state.first { it is BusUiState.Content && !it.isCustomCatalog } }
            assertEquals(builtIn, repo.exportActiveCatalogJson())
            vm.onEvent(BusUiEvent.ClearCatalogFeedback)
            assertNull(vm.catalogFeedback.value)
        } finally { http.close(); cache.close() }
    }
    @Test fun feedFilteringAndOfflineSnapshot() = runBlocking {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY); UjsBoxCache.Schema.create(driver)
        var online = true
        var municipalOnly = false
        val http = HttpClient(MockEngine {
            if (!online) error("offline")
            val city = listOf("201", "202", "D1", "1").map { """{"lineId":"$it","lineNumber":"$it","directionLabel":"校内"}""" }
            val campus = """{"lineId":"inbound","lineNumber":"校内1号线","directionLabel":"江大","stopsAway":3,"etaMinutes":5,"nearestVehicleLocation":{"latitude":32.20,"longitude":119.51,"coordinateSystem":"WGS84"}}"""
            val rows = if (municipalOnly) city else city + campus
            respond("""{"lines":[${rows.joinToString(",")}]}""")
        })
        val transport = IsolatedHttpClient(NetworkNamespace.BUS,http,ConstantCookiesStorage())
        val cache = NamespacedCacheStore(driver)
        try {
            val catalog = DefaultBusRepository(transport,cache).refresh()
            assertEquals(setOf("博学线","求是线","明德线"),catalog.lines.map { it.lineNumber }.toSet())
            assertFalse(catalog.isLiveTelemetry); assertNotNull(catalog.inlineNotice)
            assertFalse(catalog.isCustomCatalog)
            for (line in catalog.lines) {
                assertEquals(line.stops.size, line.stops.distinctBy { it.stopId }.size)
                for (stop in line.stops) assertTrue(catalog.campusBounds.containsWgs84(assertNotNull(stop.location, stop.name)))
                assertTrue(line.routePath.all(catalog.campusBounds::containsWgs84), line.lineId)
            }
            val linesById = catalog.lines.associateBy { it.lineId }
            val boxuePath = linesById.getValue("campus-boxue").routePath
            assertEquals(104, boxuePath.size)
            assertEquals(68, linesById.getValue("campus-mingde").routePath.size)
            assertEquals(boxuePath.reversed(), linesById.getValue("campus-qiushi").routePath)
            val config = BusRealtimeEndpointConfig("https://bus.invalid/feed")
            val repo = DefaultBusRepository(transport,cache,config)
            val live = repo.refresh(); assertTrue(live.isLiveTelemetry)
            assertEquals(5,live.lines.single().etaMinutes); assertEquals(CoordinateSystem.WGS84,live.lines.single().nearestVehicleLocation?.coordinateSystem)
            val snapshot = assertNotNull(cache.read(StorageNamespace.BUS, "feed:${config.url}"))
            assertFalse(snapshot.contains("D1")); assertFalse(snapshot.contains("201"))
            online = false
            val restored = DefaultBusRepository(transport,cache,config).refresh()
            assertFalse(restored.isLiveTelemetry); assertTrue(restored.isOfflineCached); assertNull(restored.lines.single().etaMinutes)
            online = true; municipalOnly = true
            val fallback = repo.refresh(); assertEquals(catalog.lines, fallback.lines)
            assertEquals("实时源暂未返回校内公交车辆，当前显示校内线路目录。", fallback.inlineNotice)
            assertNull(cache.read(StorageNamespace.PANGGUAI,"feed:${config.url}"))
        } finally { http.close(); cache.close() }
    }
    @Test fun queryAndSelection() {
        val vm = BusViewModel(BusModuleEntry(RemoteConfigStore())); vm.onEvent(BusUiEvent.DebugSetState(BusPreset.CONTENT))
        vm.onEvent(BusUiEvent.SelectLine("campus-boxue")); assertEquals("campus-boxue",assertIs<BusUiState.Content>(vm.state.value).selectedLineId)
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
            respond("""{"lines":[{"lineId":"campus-boxue","lineNumber":"博学线","directionLabel":"校内","stopsAway":1,"etaMinutes":3,"nearestVehicleLocation":{"latitude":32.19,"longitude":119.51,"coordinateSystem":"WGS84"}},{"lineId":"campus-qiushi","lineNumber":"求是线","directionLabel":"校内","stopsAway":4,"etaMinutes":9,"nearestVehicleLocation":{"latitude":32.20,"longitude":119.52,"coordinateSystem":"GCJ02"}}]}""")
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
            assertNull(live.lines.first().nearestVehicleLocation)
            assertTrue(live.campusBounds.containsWgs84(assertNotNull(live.lines.last().nearestVehicleLocation)))

            vm.onEvent(BusUiEvent.SelectLine("campus-boxue"))
            assertEquals("campus-boxue",assertIs<BusUiState.Content>(vm.state.value).selectedLineId)

            vm.onEvent(BusUiEvent.UpdateQuery("求是线"))
            val onlyQiushi = assertIs<BusUiState.Content>(vm.state.value)
            assertEquals(listOf("campus-qiushi"),onlyQiushi.lines.map { it.lineId })
            assertNull(onlyQiushi.selectedLineId)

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
