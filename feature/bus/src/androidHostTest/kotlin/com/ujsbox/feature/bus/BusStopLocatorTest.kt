package com.ujsbox.feature.bus

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.ujsbox.core.common.*
import com.ujsbox.core.network.IsolatedHttpClient
import com.ujsbox.core.network.NetworkNamespace
import com.ujsbox.core.storage.NamespacedCacheStore
import com.ujsbox.core.storage.StorageNamespace
import com.ujsbox.core.storage.db.UjsBoxCache
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.cookies.ConstantCookiesStorage
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlin.test.*

class BusStopLocatorTest {
    private val names = campusCatalog.first().stops.map { it.name.removeSuffix("（终点）") }.distinct()
    private fun fix(id: Int, lat: Double = 32.2074, lon: Double = 119.5053, accuracy: Double = 8.0, age: Double = 1.0) =
        BusUiEvent.LocationFix(id, lat, lon, accuracy, age)

    @Test fun nearestStopUsesPhysicalDistanceAndCoalescesLoopAndCrossLineDuplicates() = runBlocking {
        val locator = BusStopLocator(this, null)
        locator.enable()
        val first = assertNotNull(locator.state.value.request)
        locator.accept(fix(first.requestId), campusCatalog, names)
        assertEquals("京江楼", locator.boardingStop.value)
        assertEquals(12, locator.state.value.distanceMeters)
        assertNull(locator.state.value.request)
        locator.enable()
        val next = assertNotNull(locator.state.value.request)
        locator.accept(fix(next.requestId, 32.208544, 119.506708), campusCatalog, names)
        assertEquals("六食堂", locator.boardingStop.value)
        assertEquals(0, locator.state.value.distanceMeters)
    }

    @Test fun unusableLocationsNeverTriggerStationQueries() = runBlocking {
        val locator = BusStopLocator(this, null)
        fun check(issue: BusLocationIssue, result: (Int) -> BusUiEvent.LocationFix) {
            locator.enable()
            val id = assertNotNull(locator.state.value.request).requestId
            locator.accept(result(id), campusCatalog, names)
            assertEquals(issue, locator.state.value.issue)
            assertNull(locator.boardingStop.value)
            assertNull(locator.state.value.request)
        }
        check(BusLocationIssue.IMPRECISE) { fix(it, accuracy = 1_200.0) }
        check(BusLocationIssue.STALE) { fix(it, age = 61.0) }
        check(BusLocationIssue.STALE) { fix(it, age = -30.0) }
        check(BusLocationIssue.UNAVAILABLE) { fix(it, lat = Double.NaN) }
        check(BusLocationIssue.OUTSIDE) { fix(it, lat = 31.0) }
        check(BusLocationIssue.OUTSIDE) { fix(it, 32.210, 119.521) }
        check(BusLocationIssue.AMBIGUOUS) { fix(it, 32.207918, 119.5060185) }
        locator.enable()
        locator.accept(fix(locator.state.value.request!!.requestId), campusCatalog, listOf("没有坐标的站"))
        assertEquals(BusLocationIssue.NO_STOPS, locator.state.value.issue)
    }

    @Test fun delayedAvailabilityPreservesOptInRequestAndAcceptsItsFix() = runBlocking {
        val locator = BusStopLocator(this, null)
        locator.enable()
        val first = assertNotNull(locator.state.value.request)
        assertTrue(first.askPermission)
        locator.setAvailable(true)
        assertEquals(first, locator.state.value.request)
        locator.accept(fix(first.requestId), campusCatalog, names)
        assertEquals("京江楼", locator.boardingStop.value)
        assertEquals(12, locator.state.value.distanceMeters)
    }

    @Test fun delayedAvailabilityPreservesResolvedStopUntilTrackingRestarts() = runBlocking {
        val locator = BusStopLocator(this, null)
        locator.enable()
        val first = assertNotNull(locator.state.value.request)
        locator.accept(fix(first.requestId), campusCatalog, names)
        locator.setAvailable(true)
        assertNull(locator.state.value.request)
        assertEquals("京江楼", locator.boardingStop.value)
        assertEquals(12, locator.state.value.distanceMeters)

        locator.setAvailable(false)
        assertNull(locator.boardingStop.value)
        assertEquals(BusNearbyState(automatic = true), locator.state.value)
        locator.setAvailable(true)
        val next = assertNotNull(locator.state.value.request)
        assertNotEquals(first.requestId, next.requestId)
        assertFalse(next.askPermission)
        locator.setAvailable(false)
    }

    @Test fun manualSelectionVisibilityAndPermissionFailureInvalidateOldCallbacks() = runBlocking {
        val locator = BusStopLocator(this, null)
        locator.enable()
        val first = assertNotNull(locator.state.value.request)
        assertTrue(first.askPermission)
        locator.setAvailable(false)
        locator.accept(fix(first.requestId), campusCatalog, names)
        assertNull(locator.boardingStop.value)
        locator.setAvailable(true)
        val second = assertNotNull(locator.state.value.request)
        assertFalse(second.askPermission)
        locator.fail(first.requestId, BusLocationIssue.DENIED)
        assertEquals(second, locator.state.value.request)
        locator.selectManually("图书馆")
        locator.accept(fix(second.requestId), campusCatalog, names)
        assertEquals("图书馆", locator.boardingStop.value)
        locator.setAvailable(false)
        locator.setAvailable(true)
        assertNull(locator.state.value.request)
        assertEquals("图书馆", locator.boardingStop.value)
        locator.enable()
        locator.fail(locator.state.value.request!!.requestId, BusLocationIssue.DENIED)
        assertFalse(locator.state.value.automatic)
        assertEquals(BusLocationIssue.DENIED, locator.state.value.issue)
    }

    @Test fun foregroundOptInSelectsArrivalWithoutTransmittingPositionOrRelocatingOnSearch() = runBlocking {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { UjsBoxCache.Schema.create(it) }
        val cache = NamespacedCacheStore(driver)
        val engine = MockEngine { respond("""{"success":true,"linePipeBeans":[]}""") }
        val transport = IsolatedHttpClient(NetworkNamespace.BUS, HttpClient(engine), ConstantCookiesStorage())
        val repo = DefaultBusRepository(transport, cache)
        val config = RemoteConfigStore()
        val vm = BusViewModel(BusModuleEntry(config), repo)
        suspend fun awaitContent(predicate: (BusUiState.Content) -> Boolean) = withTimeout(3_000) {
            vm.state.filterIsInstance<BusUiState.Content>().first(predicate)
        }
        try {
            vm.onEvent(BusUiEvent.SetTrackingVisible(true))
            val ready = awaitContent { it.boardingStops.isNotEmpty() }
            assertNull(ready.nearby.request)
            vm.onEvent(BusUiEvent.LocateNearestStop)
            val first = awaitContent { it.nearby.request != null }.nearby.request!!
            vm.onEvent(BusUiEvent.UpdateQuery("明德线"))
            vm.onEvent(fix(first.requestId))
            val arrival = awaitContent { it.boardingStop == "京江楼" && it.lines.singleOrNull()?.arrivalNotice == "不经本站" }
            assertEquals(12, arrival.nearby.distanceMeters)
            assertNull(arrival.nearby.request)
            assertTrue(engine.requestHistory.any { it.url.parameters["stationOrderStr"] == "2" })
            assertTrue(engine.requestHistory.all { it.url.parameters.names().all { key -> key in setOf("lineId", "upOrDownStr", "stationOrderStr") } })
            withTimeout(3_000) { while (!repo.autoStopEnabled()) delay(10) }
            assertEquals("true", cache.read(StorageNamespace.BUS, "auto_boarding_stop.v1"))
            assertNull(cache.read(StorageNamespace.SCHOOL_AUTH, "auto_boarding_stop.v1"))
            vm.onEvent(BusUiEvent.SetTrackingVisible(false))
            awaitContent { it.boardingStops.isEmpty() }
            val restored = BusStopLocator(this, repo)
            restored.setAvailable(true)
            assertFalse(assertNotNull(restored.state.value.request).askPermission)
            assertNull(restored.boardingStop.value)
            restored.setAvailable(false)
            vm.onEvent(BusUiEvent.SetTrackingVisible(true))
            val next = awaitContent { it.nearby.request != null }.nearby.request!!
            assertFalse(next.askPermission)
            config.setModuleAvailabilityOverride(ModuleId.BUS, ModuleAvailability.Maintenance(MaintenanceNotice("维护", "暂停", null)))
            withTimeout(3_000) { vm.state.first { it is BusUiState.Maintenance } }
            vm.onEvent(fix(next.requestId))
            config.setModuleAvailabilityOverride(ModuleId.BUS, null)
            awaitContent { it.nearby.request?.let { r -> r.requestId != next.requestId } == true }
            vm.onEvent(BusUiEvent.SelectBoardingStop(null))
            awaitContent { !it.nearby.automatic && it.nearby.request == null }
            withTimeout(3_000) { while (repo.autoStopEnabled()) delay(10) }
        } finally {
            vm.onEvent(BusUiEvent.SetTrackingVisible(false))
            transport.close()
            cache.close()
        }
    }
}
