package com.ujsbox.feature.library

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.ujsbox.core.common.*
import com.ujsbox.core.network.*
import com.ujsbox.core.storage.*
import com.ujsbox.core.storage.db.UjsBoxCache
import com.ujsbox.feature.library.LibraryUiEvent.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.cookies.ConstantCookiesStorage
import io.ktor.http.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlin.test.*

private const val OVERVIEW_JSON = """{"data":{"userAuth":{"reserve":{
  "libs":[
    {"lib_id":1,"lib_name":"东厅","lib_floor":"2F","is_open":true,"seats_total":100,"seats_used":40},
    {"lib_id":2,"lib_name":"南厅","lib_floor":"1F","is_open":true,"seats_total":120,"seats_has":75},
    {"lib_id":3,"lib_name":"北厅","lib_floor":"2F","is_open":false,"seats_total":500,"seats_has":450}],
  "current":{"lib_id":1,"seat_key":"private-key","seat_name":"private-seat","status":"已预约"}
}}}}"""
private const val LAYOUT_JSON = """{"data":{"userAuth":{"reserve":{"libLayout":{"rows":1,"cols":2,"seats":[
  {"key":"private-key","type":"seat","status":"used","x":0,"y":0},
  {"key":"other-key","type":"seat","status":"free","x":1,"y":0}]}}}}}"""

class LibraryViewModelTest {
    private class Fixture : AutoCloseable {
        val cache = NamespacedCacheStore(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { UjsBoxCache.Schema.create(it) })
        val secure = InMemorySecureStorage()
        val config = RemoteConfigStore()
        val entry = LibraryModuleEntry(config)
        val log = DiagnosticLogStore()
        var status = HttpStatusCode.OK
        var body = OVERVIEW_JSON
        var layout = LAYOUT_JSON
        val requests = mutableListOf<String>()
        var hold: CompletableDeferred<Unit>? = null
        val http = HttpClient(MockEngine { request ->
            assertEquals("wechat.v2.traceint.com", request.url.host)
            assertEquals(HttpMethod.Post, request.method)
            assertNull(request.headers[HttpHeaders.Cookie])
            assertNull(request.headers[HttpHeaders.Authorization])
            val text = request.body.toByteArray().decodeToString()
            assertFalse(text.contains("mutation"))
            assertFalse(text.contains("private-key"))
            requests.add(text)
            hold?.await()
            val headers = if (status == HttpStatusCode.Found) headersOf(HttpHeaders.Location, "https://outside.invalid/")
                else Headers.Empty
            respond(if ("libLayout" in text) layout else body, status, headers)
        }) { followRedirects = false }
        val repo = LibraryRepository(IsolatedHttpClient(NetworkNamespace.LIBRARY, http, ConstantCookiesStorage()),
            secure, cache, log)
        fun vm() = LibraryViewModel(entry, repo)
        fun read(key: String) = cache.read(StorageNamespace.LIBRARY, key)
        override fun close() { http.close(); cache.close() }
    }

    private fun scenario(test: suspend Fixture.() -> Unit) = runBlocking {
        withTimeout(8000) { Fixture().use { it.test() } }
    }
    private suspend fun LibraryViewModel.content() =
        state.filterIsInstance<LibraryUiState.Content>().first { !it.isRefreshing }
    private suspend fun LibraryViewModel.map() = state.filterIsInstance<LibraryUiState.Content>().mapNotNull {
        it.seatMapState as? LibrarySeatMapUiState.Content
    }.first { !it.isRefreshing }
    private suspend fun LibraryViewModel.auth() = state.filterIsInstance<LibraryUiState.AuthRequired>().first()

    @Test fun initialAccessAndRejectedInputDoNotSendOrStoreAnything() = scenario {
        val vm = vm()
        assertIs<LibraryUiState.Loading>(vm.state.value)
        vm.onEvent(LoadInitial)
        assertFalse(vm.auth().isExpired)
        vm.onEvent(DebugSetState(LibraryDebugPreset.CONTENT))
        assertTrue(vm.headline.value.needsAuth)
        for (input in listOf("", "untrusted input", "Cookie: unrelated=fixture", "Bearer invalid")) {
            vm.onEvent(ImportSessionCredential(input))
            val error = assertNotNull(vm.auth().authError)
            if (input.isNotEmpty()) assertFalse(input in error)
            assertTrue("江苏大学图书馆" in error)
        }
        assertTrue(requests.isEmpty())
        assertNull(read("library.overview.v1"))
        assertNull(secure.read(StorageNamespace.LIBRARY, "library.access.status.v1"))
        assertTrue(log.entries.value.isEmpty())
    }

    @Test fun readsFiltersFavoritesMapAndOfflineRestore() = scenario {
        val vm = vm()
        vm.onEvent(Refresh)
        val data = vm.content()
        assertEquals(listOf(2, 1, 3), data.halls.map { it.libId })
        assertEquals(135, data.totalAvailableSeats)
        assertEquals(220, data.totalReservedSeats)
        assertEquals(2, data.openHallCount)
        assertNull(data.overallCrowding.reservedOccupancyPercent)
        assertEquals("private-seat", data.currentReservation?.seatName)
        assertTrue(vm.headline.value.quietestHallHint.orEmpty().startsWith("南厅"))
        assertTrue(vm.headline.value.myReservationSummary.orEmpty().contains("已预约"))
        vm.onEvent(ToggleFavoriteHall(1))
        val favorite = vm.state.filterIsInstance<LibraryUiState.Content>().first { 1 in it.favoriteHallIds }
        assertEquals(1, favorite.halls.first().libId)
        vm.onEvent(SelectFloor("2F"))
        vm.onEvent(ToggleOnlyOpenHalls(true))
        assertEquals("东厅", vm.content().halls.single().name)
        vm.onEvent(UpdateSearchQuery("北厅"))
        assertTrue(vm.content().halls.isEmpty())
        vm.onEvent(ClearFilters)
        assertEquals(3, vm.content().halls.size)
        vm.onEvent(OpenHallSeatMap(3))
        assertFalse(assertIs<LibrarySeatMapUiState.Error>(vm.content().seatMapState).canRetry)
        assertEquals(1, requests.size)
        vm.onEvent(OpenHallSeatMap(1))
        assertEquals(LibrarySeatStatus.MY_SEAT, vm.map().layout.seats.first().seatStatus)
        assertTrue(requests.last().contains(""""variables":{"libId":1}"""))
        vm.onEvent(SelectSeat("other-key"))
        assertEquals("other-key", vm.map().selectedSeatKey)
        assertFalse("other-key" in vm.map().toString())
        assertFalse("private-seat" in vm.content().toString())
        vm.onEvent(SelectSeat(null))
        assertNull(vm.map().selectedSeatKey)
        assertEquals(2, requests.size)
        vm.onEvent(CloseHallSeatMap)
        assertNull(vm.content().seatMapState)
        for (raw in listOf(log.exportText(), read("library.overview.v1"), read("library.seatmap.v1.1"),
            read("library.crowding.samples.v1"), read("library.favorites.v1"))) {
            assertNotNull(raw)
            assertFalse("private" in raw || "MY_SEAT" in raw || "other-key" in raw || "已预约" in raw)
        }
        status = HttpStatusCode.ServiceUnavailable
        val reopened = vm()
        reopened.onEvent(LoadInitial)
        val offline = reopened.content()
        assertTrue(offline.fromCache && reopened.headline.value.fromCache)
        assertEquals(data.updatedAtEpochMillis, offline.updatedAtEpochMillis)
        assertEquals(setOf(1), offline.favoriteHallIds)
        assertNull(offline.currentReservation)
        assertNull(reopened.headline.value.myReservationSummary)
        reopened.onEvent(OpenHallSeatMap(1))
        val map = reopened.map()
        assertTrue(map.fromCache)
        assertEquals(LibrarySeatStatus.OCCUPIED, map.layout.seats.first().seatStatus)
    }

    @Test fun noRedirectsAuthErrorsAndEmptyOverview() = scenario {
        val vm = vm()
        status = HttpStatusCode.Found
        vm.onEvent(Refresh)
        val error = vm.state.filterIsInstance<LibraryUiState.Error>().first()
        assertEquals(302, assertIs<DomainError.HttpFailure>(error.error).statusCode)
        assertEquals(1, requests.size)
        status = HttpStatusCode.OK
        body = """{"data":{"userAuth":{"libs":[]}}}"""
        vm.onEvent(Retry)
        assertNotNull(vm.state.filterIsInstance<LibraryUiState.Empty>().first().updatedAtEpochMillis)
        for (code in listOf(HttpStatusCode.Unauthorized, HttpStatusCode.Forbidden)) {
            status = code
            vm.onEvent(Refresh)
            assertTrue(vm.auth().isExpired)
            assertFalse(vm.headline.value.available)
        }
    }

    @Test fun mapFailureRecoveryAndGraphQlExpiryResetAllViews() = scenario {
        val vm = vm()
        val second = vm()
        vm.onEvent(Refresh)
        vm.content()
        second.onEvent(LoadInitial)
        second.content()
        layout = "{}"
        vm.onEvent(OpenHallSeatMap(1))
        vm.state.filterIsInstance<LibraryUiState.Content>().first { it.seatMapState is LibrarySeatMapUiState.Error }
        layout = LAYOUT_JSON
        vm.onEvent(RefreshSeatMap)
        vm.map()
        layout = """{"errors":[{"extensions":{"code":40001}}]}"""
        vm.onEvent(RefreshSeatMap)
        assertTrue(vm.auth().isExpired)
        assertTrue(second.auth().isExpired)
        assertNull(second.headline.value.myReservationSummary)
    }

    @Test fun maintenanceCancelsInFlightAndClearRemovesOnlyLibraryData() = scenario {
        val vm = vm()
        vm.onEvent(Refresh)
        vm.content()
        hold = CompletableDeferred()
        vm.onEvent(OpenHallSeatMap(1))
        vm.state.filterIsInstance<LibraryUiState.Content>().first { it.seatMapState is LibrarySeatMapUiState.Loading }
        config.applyJson("""{"modules":[{"key":"library","active":false,"title":"维护"}]}""")
        assertEquals("维护", vm.state.filterIsInstance<LibraryUiState.Maintenance>().first().notice.title)
        assertTrue(vm.headline.value.isMaintenance)
        hold?.complete(Unit)
        hold = null
        assertNull(read("library.seatmap.v1.1"))
        config.applyJson("""{"modules":[]}""")
        vm.content()
        vm.onEvent(OpenHallSeatMap(1))
        vm.map()
        cache.write(StorageNamespace.BUS, "keep", "test")
        secure.write(StorageNamespace.BUS, "keep", "test")
        vm.onEvent(ClearSession)
        vm.state.first { it is LibraryUiState.AuthRequired && !repo.access.value.clearing }
        assertNull(read("library.overview.v1"))
        assertNull(read("library.seatmap.v1.1"))
        assertNull(read("library.crowding.samples.v1"))
        assertNull(secure.read(StorageNamespace.LIBRARY, "library.access.status.v1"))
        assertEquals("test", cache.read(StorageNamespace.BUS, "keep"))
        assertEquals("test", secure.read(StorageNamespace.BUS, "keep"))
    }

    @Test fun fixturesExposeEveryPreset() {
        val vm = LibraryViewModel()
        for (preset in LibraryDebugPreset.entries) {
            vm.onEvent(DebugSetState(preset))
            when (preset) {
                LibraryDebugPreset.LOADING -> assertIs<LibraryUiState.Loading>(vm.state.value)
                LibraryDebugPreset.AUTH_REQUIRED -> assertFalse(assertIs<LibraryUiState.AuthRequired>(vm.state.value).isExpired)
                LibraryDebugPreset.AUTH_EXPIRED -> assertTrue(assertIs<LibraryUiState.AuthRequired>(vm.state.value).isExpired)
                LibraryDebugPreset.MAINTENANCE -> assertIs<LibraryUiState.Maintenance>(vm.state.value)
                LibraryDebugPreset.EMPTY -> assertIs<LibraryUiState.Empty>(vm.state.value)
                LibraryDebugPreset.ERROR -> assertIs<LibraryUiState.Error>(vm.state.value)
                LibraryDebugPreset.RESERVED_PENDING_CHECKIN, LibraryDebugPreset.CHECKED_IN,
                LibraryDebugPreset.AWAY, LibraryDebugPreset.CONTENT -> assertTrue(vm.headline.value.available)
                LibraryDebugPreset.SEAT_MAP -> assertIs<LibrarySeatMapUiState.Content>(
                    assertIs<LibraryUiState.Content>(vm.state.value).seatMapState)
            }
        }
    }

    @Test fun clearingSessionInvalidatesAnotherViewAndPendingQueries() = scenario {
        val first = vm()
        val other = vm()
        first.onEvent(Refresh)
        first.content()
        first.onEvent(ToggleFavoriteHall(1))
        first.state.filterIsInstance<LibraryUiState.Content>().first { 1 in it.favoriteHallIds }
        other.onEvent(LoadInitial)
        other.content()
        hold = CompletableDeferred()
        other.onEvent(Refresh)
        other.state.filterIsInstance<LibraryUiState.Content>().first { it.isRefreshing }
        first.onEvent(ClearSession)
        other.state.first { it is LibraryUiState.AuthRequired && !repo.access.value.clearing }
        hold?.complete(Unit)
        assertFalse(first.headline.value.available)
        assertNull(other.headline.value.myReservationSummary)
        assertNull(read("library.favorites.v1"))
        assertNull(read("library.crowding.samples.v1"))
        assertNull(read("library.overview.v1"))
    }

    @Test fun expiredAccessIsNotRestoredOrSilentlyRenewed() = scenario {
        secure.write(StorageNamespace.LIBRARY, "library.access.status.v1", "1000")
        val vm = vm()
        vm.onEvent(LoadInitial)
        assertTrue(vm.auth().isExpired)
        vm.onEvent(LoadInitial)
        assertTrue(requests.isEmpty())
        assertTrue(vm.headline.value.needsAuth)
    }
}
