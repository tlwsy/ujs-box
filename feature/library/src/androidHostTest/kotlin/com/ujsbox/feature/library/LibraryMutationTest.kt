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
import kotlinx.serialization.json.*
import kotlin.test.*
import kotlin.time.Clock

class LibraryMutationTest {
    private class Server(val signedIn: Boolean) : AutoCloseable {
        val config = RemoteConfigStore()
        val log = DiagnosticLogStore()
        val cache = NamespacedCacheStore(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { UjsBoxCache.Schema.create(it) })
        val secure = InMemorySecureStorage()
        val grant = LibraryAuthorization("fixture-grant")
        val operations = mutableListOf<String>()
        val writes = mutableListOf<JsonObject>()
        var current: String? = null
        var writeStatus = HttpStatusCode.OK
        var writeError: String? = null
        var offline = false
        var failIndex = false
        var expireIndex = false
        var hold: CompletableDeferred<Unit>? = null
        val started = CompletableDeferred<Unit>()
        private fun overview(): String {
            val expires = Clock.System.now().toEpochMilliseconds() + 1_800_000
            val row = current?.let {
                """{"lib_id":1,"seat_key":"private-0","seat_name":"private-seat","status":"$it","deadline":$expires}"""
            } ?: "null"
            return """{"data":{"userAuth":{"reserve":{"libs":[
                {"lib_id":1,"lib_name":"东厅","lib_floor":"2F","is_open":true,"seats_total":20,"seats_used":4}
            ],"current":$row}}}}"""
        }
        private fun layout(): String {
            val seats = (0..12).joinToString(",") {
                """{"key":"private-$it","name":"座位$it","type":"seat","status":"free","power":1,"x":$it,"y":0}"""
            }
            return """{"data":{"userAuth":{"reserve":{"libLayout":{"rows":1,"cols":13,"seats":[$seats]}}}}}"""
        }
        private val http = HttpClient(MockEngine { request ->
            assertEquals("wechat.v2.traceint.com", request.url.host)
            assertEquals(HttpMethod.Post, request.method)
            assertNull(request.headers[HttpHeaders.Cookie])
            assertEquals(if (signedIn) "Bearer ${grant.token}" else null, request.headers[HttpHeaders.Authorization])
            val doc = Json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
            val op = doc.getValue("operationName").jsonPrimitive.content
            operations.add(op)
            when (op) {
                "index" -> {
                    assertEquals(signedIn, "deadline_epoch_millis" in doc.getValue("query").jsonPrimitive.content)
                    respond(overview(), when {
                        expireIndex -> HttpStatusCode.Unauthorized
                        failIndex -> HttpStatusCode.ServiceUnavailable
                        else -> HttpStatusCode.OK
                    })
                }
                "libLayout" -> respond(layout())
                else -> {
                    assertTrue(signedIn)
                    val query = doc.getValue("query").jsonPrimitive.content
                    assertTrue(query.startsWith("mutation $op"))
                    assertFalse("private" in query)
                    writes.add(doc.getValue("variables").jsonObject)
                    started.complete(Unit)
                    hold?.await()
                    if (offline) throw java.io.IOException("private exception")
                    val (group, field) = when (op) {
                        "reserveSeat" -> "reserve" to "reserueSeat"
                        "prereserveSeat" -> "prereserve" to "save"
                        "cancelReservation" -> "reserve" to "cancel"
                        "cancelPrereservation" -> "prereserve" to "cancel"
                        "holdSeatAway" -> "reserve" to "leave"
                        "releaseSeat" -> "reserve" to "release"
                        else -> fail("Unexpected operation")
                    }
                    assertTrue("userAuth { $group { $field" in query)
                    if (op == "reserveSeat" || op == "prereserveSeat") {
                        assertTrue("(libId: \$libId, key: \$key)" in query)
                    }
                    if (op == "holdSeatAway") assertTrue("(kind: \$kind)" in query)
                    respond(writeError ?: """{"data":{"userAuth":{"$group":{"$field":true}}}}""", writeStatus)
                }
            }
        }) { followRedirects = false }
        val repo = LibraryRepository(IsolatedHttpClient(NetworkNamespace.LIBRARY, http, ConstantCookiesStorage()),
            secure, cache, log, if (signedIn) LibrarySessionProvider { grant } else null)
        fun vm() = LibraryViewModel(LibraryModuleEntry(config), repo)
        suspend fun open(): LibraryViewModel {
            val vm = vm()
            vm.onEvent(if (signedIn) LoadInitial else Refresh)
            vm.state.filterIsInstance<LibraryUiState.Content>().first { !it.isRefreshing }
            vm.onEvent(OpenHallSeatMap(1))
            vm.state.filterIsInstance<LibraryUiState.Content>().first {
                val map = it.seatMapState as? LibrarySeatMapUiState.Content
                map != null && !map.fromCache && !map.isRefreshing
            }
            return vm
        }
        fun cached(key: String) = cache.read(StorageNamespace.LIBRARY, key)
        override fun close() { http.close(); cache.close() }
    }

    private fun scenario(signedIn: Boolean = true, block: suspend Server.() -> Unit) = runBlocking {
        withTimeout(8000) { Server(signedIn).use { it.block() } }
    }
    private suspend fun LibraryViewModel.content(predicate: (LibraryUiState.Content) -> Boolean) =
        state.filterIsInstance<LibraryUiState.Content>().first(predicate)
    private suspend fun LibraryViewModel.success() = content { it.mutationState is LibraryMutationState.Succeeded }
    private suspend fun LibraryViewModel.failure() = assertIs<LibraryMutationState.Failed>(
        content { it.mutationState is LibraryMutationState.Failed }.mutationState).error
    private suspend fun LibraryViewModel.auth() = state.filterIsInstance<LibraryUiState.AuthRequired>().first()
    private val reserve = ReserveSeat(1, "private-0")

    @Test fun anonymousQueriesNeverGrantWriteAccess() = scenario(false) {
        val vm = open()
        for (input in listOf(reserve, CancelReservation, HoldSeatAway(LibraryAwayKind.MEAL), ReleaseSeat,
            QuickReserveFavoriteSeat(1, "private-0"))) {
            vm.onEvent(input)
            assertFalse(vm.auth().isExpired)
        }
        assertEquals(listOf("index", "libLayout"), operations)
        assertTrue(writes.isEmpty())
        assertNull(secure.read(StorageNamespace.LIBRARY, "library.authorization.v1"))
    }

    @Test fun singleFlightAcrossViewsAuthoritativeSyncAndNoLeaks() = scenario {
        val other = open()
        val vm = open()
        operations.clear()
        hold = CompletableDeferred()
        vm.onEvent(reserve)
        started.await()
        vm.onEvent(reserve)
        vm.onEvent(Refresh)
        vm.onEvent(DismissMutationFeedback)
        other.onEvent(reserve)
        val pending = vm.content { it.mutationState is LibraryMutationState.Submitting }
        assertNull(pending.currentReservation)
        assertTrue(vm.reminderPlan.value.alerts.isEmpty())
        current = "待签到"
        hold?.complete(Unit)
        val synced = vm.success()
        assertEquals("private-seat", synced.currentReservation?.seatName)
        assertEquals(LibrarySeatStatus.MY_SEAT,
            assertIs<LibrarySeatMapUiState.Content>(synced.seatMapState).layout.seats.first().seatStatus)
        assertEquals(listOf("reserveSeat", "index", "libLayout"), operations)
        assertEquals(2, vm.reminderPlan.value.alerts.size)
        assertEquals(buildJsonObject { put("libId", 1); put("key", "private-0") }, writes.single())
        assertTrue(secure.read(StorageNamespace.LIBRARY, "library.authorization.v1").orEmpty().contains(grant.token))
        for (text in listOf(log.exportText(), cached("library.overview.v1"), cached("library.seatmap.v1.1"),
            cached("library.crowding.samples.v1"), reserve.toString(), grant.toString(), synced.toString(),
            ToggleFavoriteSeat(1, reserve.seatKey).toString(), QuickReserveFavoriteSeat(1, reserve.seatKey).toString())) {
            assertNotNull(text)
            assertFalse("private" in text || grant.token in text)
        }
        current = null
        vm.onEvent(CancelReservation)
        assertNull(vm.success().currentReservation)
        assertEquals(LibraryReminderPlan(true), vm.reminderPlan.value)
        assertEquals(listOf("cancelReservation", "index", "libLayout"), operations.takeLast(3))
        assertTrue(writes.last().isEmpty())
    }

    @Test fun favoriteCapPersistenceQuickPreReserveAndClear() = scenario {
        val vm = open()
        for (i in 0..12) {
            vm.onEvent(ToggleFavoriteSeat(1, "private-$i"))
            vm.content { it.favoriteSeats.firstOrNull()?.seatKey == "private-$i" }
        }
        vm.onEvent(UpdateReminderSettings(true, 99))
        vm.content { it.reminderSettings.leadMinutesBeforeDeadline == 25 }
        val reopened = vm()
        reopened.onEvent(LoadInitial)
        val restored = reopened.content { !it.isRefreshing }
        assertEquals((12 downTo 1).map { "private-$it" }, restored.favoriteSeats.map { it.seatKey })
        assertFalse("private" in restored.favoriteSeats.toString())
        assertEquals(25, restored.reminderSettings.leadMinutesBeforeDeadline)
        assertNull(restored.seatMapState)
        reopened.onEvent(ToggleFavoriteSeat(1, "private-12"))
        reopened.content { it.favoriteSeats.size == 11 }
        reopened.onEvent(QuickReserveFavoriteSeat(1, "private-12"))
        assertTrue(writes.isEmpty())
        current = "已预选"
        reopened.onEvent(QuickReserveFavoriteSeat(1, "private-1", LibraryReserveMode.PRERESERVE))
        assertEquals(LibraryReservationPhase.PRERESERVED, reopened.success().currentReservation?.phase)
        assertEquals(listOf("prereserveSeat", "index"), operations.takeLast(2))
        assertEquals(buildJsonObject { put("libId", 1); put("key", "private-1") }, writes.single())
        current = null
        reopened.onEvent(CancelReservation)
        assertNull(reopened.success().currentReservation)
        assertEquals(listOf("cancelPrereservation", "index"), operations.takeLast(2))
        reopened.onEvent(ClearSession)
        repo.access.first { it.generation > 0 && !it.clearing }
        assertNull(cached("library.favorite_seats.v1"))
        assertNull(cached("library.reminders.v1"))
        assertNull(secure.read(StorageNamespace.LIBRARY, "library.authorization.v1"))
        assertEquals(LibraryReminderPlan(true), reopened.reminderPlan.value)
    }

    @Test fun refreshShowsPhysicalCheckInAndCancelsOldAlerts() = scenario {
        current = "待签到"
        val vm = open()
        assertEquals(2, vm.reminderPlan.value.alerts.size)
        vm.onEvent(ReleaseSeat)
        assertIs<LibraryActionError.NetworkOrServer>(vm.failure())
        current = "已签到"
        vm.onEvent(Refresh)
        vm.content { it.currentReservation?.canHoldAway == true }
        assertEquals(LibraryReminderPlan(true), vm.reminderPlan.value)
        vm.onEvent(CancelReservation)
        assertIs<LibraryActionError.NetworkOrServer>(vm.failure())
        assertTrue(writes.isEmpty())
    }

    @Test fun expiryDuringSyncDiscardsConfirmationAndSelection() = scenario {
        val vm = open()
        vm.onEvent(SelectSeat("private-0"))
        expireIndex = true
        vm.onEvent(reserve)
        assertTrue(vm.auth().isExpired)
        assertEquals(listOf("index", "libLayout", "reserveSeat", "index"), operations)
        assertEquals(LibraryReminderPlan(true), vm.reminderPlan.value)
        assertNull(secure.read(StorageNamespace.LIBRARY, "library.authorization.v1"))
    }

    @Test fun expiredProviderGrantNeverReachesNetwork() = scenario {
        secure.write(StorageNamespace.LIBRARY, "library.authorization.v1",
            Json.encodeToString(grant.copy(expiresAtEpochMillis = 1)))
        val vm = vm()
        vm.onEvent(LoadInitial)
        assertTrue(vm.auth().isExpired)
        vm.onEvent(reserve)
        assertTrue(operations.isEmpty())
        assertNull(secure.read(StorageNamespace.LIBRARY, "library.authorization.v1"))
    }

    @Test fun temporaryLeaveAndRelease() = scenario {
        for (kind in LibraryAwayKind.entries) {
            current = "已签到"
            val vm = open()
            current = "暂离"
            vm.onEvent(HoldSeatAway(kind))
            assertEquals(LibraryReservationPhase.AWAY, vm.success().currentReservation?.phase)
            assertEquals(buildJsonObject { put("kind", kind.name) }, writes.last())
            assertEquals(2, vm.reminderPlan.value.alerts.size)
            current = null
            vm.onEvent(ReleaseSeat)
            assertNull(vm.success().currentReservation)
            assertTrue(writes.last().isEmpty())
            assertEquals(LibraryReminderPlan(true), vm.reminderPlan.value)
        }
        assertEquals(4, writes.size)
    }

    @Test fun failedWritesNeverReplayOrAssumeSuccess() = scenario {
        val vm = open()
        writeStatus = HttpStatusCode.ServiceUnavailable
        vm.onEvent(reserve)
        val server = assertIs<LibraryActionError.NetworkOrServer>(vm.failure())
        assertEquals(503, assertIs<DomainError.HttpFailure>(server.error).statusCode)
        offline = true
        vm.onEvent(reserve)
        assertEquals(DomainError.NetworkUnavailable, assertIs<LibraryActionError.NetworkOrServer>(vm.failure()).error)
        offline = false
        writeStatus = HttpStatusCode.OK
        writeError = """{"errors":[{"message":"座位已被占用 private"}]}"""
        vm.onEvent(reserve)
        assertIs<LibraryActionError.SeatAlreadyTaken>(vm.failure())
        assertEquals(3, writes.size)
        assertEquals(1, operations.count { it == "index" })
        assertFalse("private" in log.exportText())
        writeError = null
        failIndex = true
        vm.onEvent(reserve)
        assertIs<LibraryActionError.NetworkOrServer>(vm.failure())
        val stale = vm.content { it.fromCache }
        assertNull(stale.currentReservation)
        assertNull(stale.seatMapState)
        assertNotNull(stale.inlineWarning)
        assertEquals(4, writes.size)
    }

    @Test fun writeExpiryClearsAllObservers() {
        for (code in listOf(HttpStatusCode.Unauthorized, HttpStatusCode.Forbidden, HttpStatusCode.OK)) scenario {
            current = "待签到"
            val vm = open()
            val other = open()
            vm.onEvent(SelectSeat("private-0"))
            writeStatus = code
            writeError = """{"errors":[{"extensions":{"code":"UNAUTHENTICATED"}}]}"""
            vm.onEvent(CancelReservation)
            assertTrue(vm.auth().isExpired)
            assertTrue(other.auth().isExpired)
            assertEquals(LibraryReminderPlan(true), vm.reminderPlan.value)
            assertNull(vm.headline.value.myReservationSummary)
            assertNull(secure.read(StorageNamespace.LIBRARY, "library.authorization.v1"))
            vm.onEvent(CancelReservation)
            assertEquals(1, writes.size)
        }
    }

    @Test fun maintenanceDuringSubmissionClearsPlanAndDropsLateResult() = scenario {
        current = "暂离"
        val vm = open()
        assertEquals(2, vm.reminderPlan.value.alerts.size)
        hold = CompletableDeferred()
        vm.onEvent(ReleaseSeat)
        started.await()
        config.applyJson("""{"modules":[{"key":"library","active":false,"title":"维护"}]}""")
        vm.state.first { it is LibraryUiState.Maintenance }
        assertEquals(LibraryReminderPlan(true), vm.reminderPlan.value)
        hold?.complete(Unit)
        assertEquals(listOf("index", "libLayout", "releaseSeat"), operations)
        assertNull(vm.headline.value.myReservationSummary)
    }
}
