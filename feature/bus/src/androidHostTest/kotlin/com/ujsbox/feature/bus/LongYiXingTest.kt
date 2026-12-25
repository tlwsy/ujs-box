package com.ujsbox.feature.bus

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.ujsbox.core.common.*
import com.ujsbox.core.network.IsolatedHttpClient
import com.ujsbox.core.network.NetworkNamespace
import com.ujsbox.core.storage.NamespacedCacheStore
import com.ujsbox.core.storage.db.UjsBoxCache
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.cookies.ConstantCookiesStorage
import io.ktor.http.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class LongYiXingTest {
    private val clock = object : Clock {
        override fun now() = Instant.parse("2026-01-01T04:00:00Z")
    }
    private val empty = """{"success":true,"linePipeBeans":[]}"""
    private val catalog = BusUiState.Content(campusCatalog)

    private fun sample(direction: String, time: String, vararg ids: String): String {
        val trips = ids.joinToString { """{"lineId":"8821","direction":"$direction","vehicleId":"$it"}""" }
        val fixes = ids.joinToString {
            """"$it":{"gprsid":"8821","onboardid":"$it","latitude":"32.203","longitude":119.508,"nextstopno":"12","occurtime":"$time"}"""
        }
        return """{"success":"true","linePipeBeans":[$trips],"gpsMap":{$fixes}}"""
    }

    private fun client(engine: MockEngine) = IsolatedHttpClient(NetworkNamespace.BUS, HttpClient(engine), ConstantCookiesStorage())

    private fun stationSample(order: Int, vararg forecasts: Pair<Int, String>, line: String = "8821",
                              time: String = "2026-01-01 12:00:00"): String {
        val ids = forecasts.indices.map { "bus$it" }.toTypedArray()
        val gps = sample("0", time, *ids).replace("gpsMap", "busGPS").replace("8821", line)
        val positions = forecasts.mapIndexed { i, (stops, minutes) ->
            """"${ids[i]}":{"vehicleId":"${ids[i]}","stationOrder":"$order","surplusStationNum":$stops,"surplusTime":"$minutes"}"""
        }
        return gps.dropLast(1) + ""","busPosition":{${positions.joinToString()}}}"""
    }

    @Test fun stationOrdersAreRouteSpecificAndEtaAndStopsComeFromOneUpcomingVehicle() = runBlocking {
        val engine = MockEngine { request ->
            val p = request.url.parameters
            respond(when {
                p["upOrDownStr"] == "1" -> empty
                p["lineId"] == "8821" -> stationSample(6, -2 to "0", 2 to "5.28", 3 to "4.3")
                p["lineId"] == "8822" -> stationSample(12, 0 to "0", line = "8822")
                else -> empty
            })
        }
        val transport = client(engine)
        try {
            val content = withTimeout(3_000) { LongYiXing(transport, clock).observe(catalog, "图书馆").drop(1).first() }
            assertEquals("图书馆", content.boardingStop)
            val (boxue, qiushi, mingde) = content.lines
            assertEquals(3, boxue.vehicles.size)
            assertEquals(3, boxue.stopsAway)
            assertEquals(4, boxue.etaMinutes)
            assertTrue(boxue.vehicles.any { it.arrivalText == "已过本站" })
            assertEquals("已过本站", qiushi.arrivalNotice)
            assertTrue(qiushi.isLiveTelemetry)
            assertNull(qiushi.stopsAway)
            assertNull(qiushi.etaMinutes)
            assertEquals("不经本站", mingde.arrivalNotice)
            assertEquals(6, engine.requestHistory.size)
            for (request in engine.requestHistory) {
                val p = request.url.parameters
                val order = mapOf("8821" to "6", "8822" to "12")[p["lineId"]]
                assertEquals(order, p["stationOrderStr"])
                assertEquals(if (order == null) "getLinePipe" else "toLineDetails4StationId", request.url.encodedPath.substringAfterLast('/'))
                assertEquals(setOfNotNull("lineId", "upOrDownStr", order?.let { "stationOrderStr" }), p.names())
            }
        } finally { transport.close() }
    }

    @Test fun resolvesRepeatedStopsAndSubMinuteEstimatesWithoutDuplicatingMarkers() = runBlocking {
        val engine = MockEngine { request ->
            val p = request.url.parameters
            val order = p["stationOrderStr"]?.toInt()
            if (order == null || p["upOrDownStr"] == "1") respond(empty)
            else respond(stationSample(order, (if (order == 3) -8 else 1) to "0.7", line = "8823"))
        }
        val transport = client(engine)
        try {
            val night = catalog.copy(lines = listOf(campusCatalog.last()))
            for ((name, orders) in listOf("新1区" to setOf("3", "12"), "五棵松" to setOf("7"), "六食堂" to setOf("15"))) {
                val before = engine.requestHistory.size
                val result = withTimeout(3_000) { LongYiXing(transport, clock).observe(night, name).drop(1).first() }
                val line = result.lines.single()
                assertEquals(orders, engine.requestHistory.drop(before).map { it.url.parameters["stationOrderStr"] }.toSet())
                assertEquals(1, line.diagnostics?.vehicleCount)
                assertEquals(1, line.diagnostics?.gpsCount)
                assertEquals(1, line.stopsAway)
                assertEquals("1 分钟内", line.etaText)
                assertEquals("距本站 1 站 · 1 分钟内", line.vehicles.single().arrivalText)
            }
        } finally { transport.close() }
    }

    @Test fun missingOrInvalidForecastCannotInventArrivalOrHideGoodGps() = runBlocking {
        val good = stationSample(2, 1 to "1.7")
        for (body in listOf(good.replace("stationOrder\":\"2", "stationOrder\":\"8"),
                good.replace("busPosition", "missing"), good.replace("1.7", "NaN"), good.replace("1.7", "-5"))) {
            val transport = client(MockEngine { request -> respond(if (request.url.parameters["upOrDownStr"] == "0") body else empty) })
            try {
                val local = catalog.copy(lines = listOf(campusCatalog.first()))
                val result = withTimeout(3_000) { LongYiXing(transport, clock).observe(local, "京江楼").drop(1).first() }
                val line = result.lines.single()
                assertTrue(line.isLiveTelemetry)
                assertNull(line.etaMinutes)
                if (line.telemetryError != null) assertNull(line.stopsAway) else assertEquals(1, line.stopsAway)
            } finally { transport.close() }
        }
    }

    @Test fun changingBoardingStopCancelsEarlierRequestAndClearingRestoresGpsOnly() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        val transport = client(MockEngine { request ->
            val p = request.url.parameters
            val stamp = (Clock.System.now() + 8.hours).toString().take(19).replace('T', ' ')
            when {
                p["lineId"] != "8821" || p["upOrDownStr"] != "0" -> respond(empty)
                p["stationOrderStr"] == "2" -> {
                    started.complete(Unit)
                    try { awaitCancellation() } finally { stopped.complete(Unit) }
                }
                p["stationOrderStr"] == "6" -> respond(stationSample(6, 2 to "3.2", time = stamp))
                else -> respond(sample("0", stamp, "a"))
            }
        })
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { UjsBoxCache.Schema.create(it) }
        val cache = NamespacedCacheStore(driver)
        val vm = BusViewModel(BusModuleEntry(RemoteConfigStore()), DefaultBusRepository(transport, cache))
        suspend fun live(stop: String?) = withTimeout(3_000) {
            vm.state.filterIsInstance<BusUiState.Content>().first { it.isLiveTelemetry && it.boardingStop == stop }
        }
        try {
            vm.onEvent(BusUiEvent.SetTrackingVisible(true))
            live(null)
            vm.onEvent(BusUiEvent.SelectBoardingStop("京江楼"))
            withTimeout(3_000) { started.await() }
            vm.onEvent(BusUiEvent.SelectBoardingStop("图书馆"))
            withTimeout(3_000) { stopped.await() }
            assertEquals(2, live("图书馆").lines.first().stopsAway)
            vm.onEvent(BusUiEvent.SelectBoardingStop("不存在"))
            assertEquals("图书馆", assertIs<BusUiState.Content>(vm.state.value).boardingStop)
            vm.onEvent(BusUiEvent.SelectBoardingStop(null))
            assertNull(live(null).lines.first().etaMinutes)
        } finally {
            vm.onEvent(BusUiEvent.SetTrackingVisible(false))
            transport.close()
            cache.close()
        }
    }

    @Test fun correlatesTripsDeduplicatesDirectionsAndOnlySendsPublicRouteParameters() = runBlocking {
        val engine = MockEngine { request ->
            val p = request.url.parameters
            respond(when (p["lineId"]) {
                "8821" -> if (p["upOrDownStr"] == "0") sample("0", "2026-01-01 11:59:45", "a", "b")
                    else sample("1", "2026-01-01 12:00:00", "a")
                else -> empty
            })
        }
        val transport = client(engine)
        try {
            val content = withTimeout(3_000) { LongYiXing(transport, clock).observe(catalog).drop(1).first() }
            assertTrue(content.isLiveTelemetry)
            assertNull(content.inlineNotice)
            assertEquals(3, content.lines.size)
            val line = content.lines.first()
            assertEquals(listOf("12:00:00", "11:59:45"), line.vehicles.map { it.reportedTime })
            assertEquals(2, line.diagnostics?.vehicleCount)
            assertEquals(2, line.diagnostics?.liveCount)
            assertEquals("流体中心", line.vehicles.first().nextStopName)
            assertEquals(GeoPoint(32.203, 119.508, CoordinateSystem.WGS84), line.vehicles.first().location)
            assertNull(line.etaMinutes)
            assertNull(line.stopsAway)
            assertEquals(6, engine.requestHistory.size)
            for (request in engine.requestHistory) {
                assertEquals(HttpMethod.Get, request.method)
                assertEquals("http://121.40.11.192:8080/lyx/lineBus/getLinePipe", request.url.toString().substringBefore('?'))
                assertEquals(setOf("lineId", "upOrDownStr"), request.url.parameters.names())
                assertNull(request.headers[HttpHeaders.Cookie])
                assertNull(request.headers[HttpHeaders.Authorization])
            }
        } finally { transport.close() }
    }

    @Test fun rejectsBadFixesAndKeepsGoodLinesOnPartialFailure() = runBlocking {
        val valid = sample("0", "2026-01-01 12:00:00", "a")
        val cases = listOf(
            valid.replace("12:00:00", "11:56:59"), valid.replace("12:00:00", "12:05:00"),
            valid.replace("32.203", "NaN"), valid.replace("119.508", "118.508"),
            valid.replace("\"onboardid\":\"a\"", "\"onboardid\":\"b\""),
            valid.replace("8821", "8822"), valid.replace("12:00:00", "25:00:00"),
            "<html>error</html>", " ".repeat(66_000) + valid, """{"success":false}""", valid,
        )
        for (payload in cases) {
            val transport = client(MockEngine { request ->
                when (request.url.parameters["lineId"]) {
                    "8821" -> respond(if (request.url.parameters["upOrDownStr"] == "0") payload else empty)
                    "8822" -> respond("unavailable", HttpStatusCode.ServiceUnavailable)
                    else -> respond(empty)
                }
            })
            try {
                val result = withTimeout(3_000) { LongYiXing(transport, clock).observe(catalog).drop(1).first() }
                assertEquals(payload == valid, result.isLiveTelemetry)
                assertEquals(payload == valid, result.lines.first().vehicles.isNotEmpty())
                assertIs<DomainError.HttpFailure>(result.lines[1].telemetryError)
                assertNotNull(result.inlineNotice)
                assertEquals(campusCatalog.last(), result.lines.last().copy(diagnostics = null))
            } finally { transport.close() }
        }
    }

    @Test fun ageBandsCountUniqueTripsAndSeparateMissingInvalidAndExpiredGps() = runBlocking {
        val times = listOf("12:00:15", "12:00:00", "11:59:30", "11:59:00", "11:58:59", "11:58:00",
            "11:57:59", "11:57:00", "11:56:59", "12:00:16", "12:00:00")
        var payload = sample("0", "2026-01-01 STAMP", *times.indices.map { "bus$it" }.toTypedArray())
        for (stamp in times) payload = payload.replaceFirst("STAMP", stamp)
        payload = payload.replace("\"bus10\":{", "\"unmatched\":{")
        val transport = client(MockEngine { request ->
            respond(if (request.url.parameters["upOrDownStr"] == "0") payload else empty)
        })
        try {
            val line = withTimeout(3_000) {
                LongYiXing(transport, clock).observe(catalog.copy(lines = listOf(campusCatalog.first()))).drop(1).first().lines.single()
            }
            assertEquals(4, line.liveVehicleCount)
            assertEquals(List(4) { BusFixStatus.LIVE } + List(2) { BusFixStatus.DELAYED } + List(2) { BusFixStatus.STALE },
                line.vehicles.map { it.status })
            val row = assertNotNull(line.diagnostics)
            assertEquals(11, row.vehicleCount)
            assertEquals(10, row.gpsCount)
            assertEquals(1, row.missingCount)
            assertEquals(1, row.invalidCount)
            assertEquals(1, row.expiredCount)
            assertEquals(2, row.delayedCount)
            assertEquals(2, row.staleCount)
            assertEquals("2026-01-01 12:00:00", row.requestTime)
            assertTrue(row.requestStatus.contains("异常"))
            assertTrue(line.positionNotice.orEmpty().contains("1 辆车暂无定位"))
        } finally { transport.close() }
    }

    @Test fun tripsWithoutGpsAreNotReportedAsNoServiceOrParseFailure() = runBlocking {
        val payload = sample("0", "2026-01-01 12:00:00", "a", "b").substringBefore(",\"gpsMap") + "}"
        val transport = client(MockEngine { request ->
            respond(if (request.url.parameters["upOrDownStr"] == "0") payload else empty)
        })
        try {
            val line = withTimeout(3_000) {
                LongYiXing(transport, clock).observe(catalog.copy(lines = listOf(campusCatalog.first())), "京江楼")
                    .drop(1).first().lines.single()
            }
            assertEquals(2, line.diagnostics?.missingCount)
            assertEquals("成功", line.diagnostics?.requestStatus)
            assertEquals("暂无实时定位", line.arrivalNotice)
            assertNull(line.telemetryError)
            assertTrue(line.vehicles.isEmpty())
        } finally { transport.close() }
    }

    @Test fun delayedForecastCannotBeatLiveVehicle() = runBlocking {
        val payload = stationSample(6, 1 to "1.0", 4 to "7.0").replaceFirst("12:00:00", "11:58:59")
        val transport = client(MockEngine { request ->
            respond(if (request.url.parameters["upOrDownStr"] == "0") payload else empty)
        })
        try {
            val line = withTimeout(3_000) {
                LongYiXing(transport, clock).observe(catalog.copy(lines = listOf(campusCatalog.first())), "图书馆")
                    .drop(1).first().lines.single()
            }
            assertEquals(7, line.etaMinutes)
            assertEquals(4, line.stopsAway)
            assertEquals(1, line.liveVehicleCount)
            val delayed = line.vehicles.single { it.isDelayed }
            assertNull(delayed.arrivalText)
            assertNull(delayed.nextStopName)
        } finally { transport.close() }
    }

    @Test fun pollingKeepsOnlyTheLastPositionOnFailure() = runBlocking {
        val round = AtomicInteger()
        val transport = client(MockEngine { request ->
            if (request.url.parameters["upOrDownStr"] == "1") respond(empty)
            else when (round.incrementAndGet()) {
                1 -> respond(sample("0", "2026-01-01 11:59:40", "a"))
                2 -> respond(sample("0", "2026-01-01 11:59:50", "a").replace("32.203", "32.204"))
                else -> respond("invalid")
            }
        })
        try {
            val line = campusCatalog.first().copy(lineNumber = "自定义名称")
            val local = line.copy(lineId = "local", lineNumber = "本地线路")
            val updates = withTimeout(3_000) {
                LongYiXing(transport, clock, 40.milliseconds)
                    .observe(BusUiState.Content(listOf(line, local), isCustomCatalog = true))
                    .drop(1).distinctUntilChanged().take(3).toList()
            }
            assertTrue(updates.all { it.lines.last() == local && it.lines.first().lineNumber == line.lineNumber })
            assertEquals(listOf(32.203, 32.204, 32.204), updates.map { it.lines.first().vehicles.singleOrNull()?.location?.latitude })
            assertIs<DomainError.ParseFailure>(updates.last().lines.first().telemetryError)
            assertFalse(updates.last().isLiveTelemetry)
            val last = updates.last().lines.first()
            assertEquals(BusFixStatus.CACHED, last.vehicles.single().status)
            assertEquals(1, last.diagnostics?.cachedCount)
            assertEquals(0, last.diagnostics?.vehicleCount)
            assertEquals(0, last.liveVehicleCount)
        } finally { transport.close() }
    }

    @Test fun historyExpiresBetweenPollsWithoutASecondRequest() = runBlocking {
        val elapsed = AtomicInteger()
        val localClock = object : Clock {
            override fun now() = clock.now() + elapsed.get().milliseconds
        }
        val engine = MockEngine { request ->
            respond(if (request.url.parameters["upOrDownStr"] == "0") sample("0", "2026-01-01 11:57:00", "a") else empty)
        }
        val transport = client(engine)
        try {
            val lines = withTimeout(3_000) {
                LongYiXing(transport, localClock).observe(catalog.copy(lines = listOf(campusCatalog.first())))
                    .drop(1).map { it.lines.single() }.onEach { elapsed.set(1) }.take(2).toList()
            }
            assertEquals(BusFixStatus.STALE, lines.first().vehicles.single().status)
            assertTrue(lines.last().vehicles.isEmpty())
            assertEquals(1, lines.last().diagnostics?.expiredCount)
            assertEquals(2, engine.requestHistory.size) // one per direction, no additional polling
        } finally { transport.close() }
    }

    @Test fun failedRequestsDoNotRenewGpsAgeAndAuthoritativeEmptyClearsHistory() = runBlocking {
        val rounds = AtomicInteger()
        val localClock = object : Clock {
            override fun now() = clock.now() + (if (rounds.get() >= 3) 181 else 0).seconds
        }
        val transport = client(MockEngine { request ->
            if (request.url.parameters["upOrDownStr"] == "1") respond(empty)
            else when (rounds.incrementAndGet()) {
                1 -> respond(stationSample(6, 2 to "4"))
                2, 3 -> respond("unavailable", HttpStatusCode.ServiceUnavailable)
                4 -> respond(stationSample(6, 1 to "1", time = "2026-01-01 12:03:01"))
                else -> respond(empty)
            }
        })
        try {
            val lines = withTimeout(4_000) {
                LongYiXing(transport, localClock, 50.milliseconds)
                    .observe(catalog.copy(lines = listOf(campusCatalog.first())), "图书馆").drop(1)
                    .map { it.lines.single() }.distinctUntilChangedBy { it.vehicles }.take(5).toList()
            }
            assertEquals(listOf(4, null, null, 1, null), lines.map { it.etaMinutes })
            assertEquals(listOf(1, 1, 0, 1, 0), lines.map { it.vehicles.size })
            assertNull(lines[1].vehicles.single().arrivalText)
            assertIs<DomainError.HttpFailure>(lines[1].telemetryError)
            assertNull(lines.last().telemetryError)
        } finally { transport.close() }
    }

    @Test fun leavingMapCancelsPendingRequestEvenWhenStateIsStillObserved() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        val transport = client(MockEngine { request ->
            if (request.url.parameters["lineId"] == "8821" && request.url.parameters["upOrDownStr"] == "0") {
                started.complete(Unit)
                try { awaitCancellation() } finally { stopped.complete(Unit) }
            } else respond(empty)
        })
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { UjsBoxCache.Schema.create(it) }
        val cache = NamespacedCacheStore(driver)
        val vm = BusViewModel(BusModuleEntry(RemoteConfigStore()), DefaultBusRepository(transport, cache))
        val observer = launch { vm.state.collect() }
        try {
            vm.onEvent(BusUiEvent.SetTrackingVisible(true))
            withTimeout(3_000) { started.await() }
            vm.onEvent(BusUiEvent.SetTrackingVisible(false))
            withTimeout(3_000) { stopped.await() }
        } finally {
            observer.cancel()
            vm.onEvent(BusUiEvent.SetTrackingVisible(false))
            transport.close()
            cache.close()
        }
    }

    @Test fun followsVisibilityMaintenanceAndSelectionWithoutPollingForDebugOrSearch() = runBlocking {
        val requests = AtomicInteger()
        val transport = client(MockEngine { request ->
            requests.incrementAndGet()
            val p = request.url.parameters
            val stamp = (Clock.System.now() + 8.hours).toString().take(19).replace('T', ' ')
            respond(if (p["lineId"] == "8821" && p["upOrDownStr"] == "0") sample("0", stamp, "a") else empty)
        })
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { UjsBoxCache.Schema.create(it) }
        val cache = NamespacedCacheStore(driver)
        val config = RemoteConfigStore()
        val vm = BusViewModel(BusModuleEntry(config), DefaultBusRepository(transport, cache))
        suspend fun awaitContent(live: Boolean) = withTimeout(3_000) {
            vm.state.filterIsInstance<BusUiState.Content>().first { it.isLiveTelemetry == live }
        }
        try {
            awaitContent(false)
            assertTrue(vm.diagnostics.value.lines.isEmpty())
            assertEquals(0, requests.get())
            vm.onEvent(BusUiEvent.SetTrackingVisible(true))
            awaitContent(true)
            vm.onEvent(BusUiEvent.SetTrackingVisible(true))
            vm.onEvent(BusUiEvent.UpdateQuery("京江楼"))
            vm.onEvent(BusUiEvent.SelectLine("campus-boxue"))
            val filtered = withTimeout(3_000) {
                vm.state.filterIsInstance<BusUiState.Content>().first {
                    it.isLiveTelemetry && it.query == "京江楼" && it.selectedLineId == "campus-boxue"
                }
            }
            assertEquals("campus-boxue", filtered.mapLines.single().lineId)
            assertEquals(6, requests.get())
            val notice = MaintenanceNotice("维护", "暂停", null)
            config.setModuleAvailabilityOverride(ModuleId.BUS, ModuleAvailability.Maintenance(notice))
            withTimeout(3_000) { vm.state.first { it is BusUiState.Maintenance } }
            vm.onEvent(BusUiEvent.Refresh)
            assertEquals(6, requests.get())
            config.setModuleAvailabilityOverride(ModuleId.BUS, null)
            assertEquals("京江楼", awaitContent(true).query)
            assertEquals(12, requests.get())
            vm.onEvent(BusUiEvent.SetTrackingVisible(false))
            assertTrue(awaitContent(false).lines.all { it.vehicles.isEmpty() })
            val snapshot = vm.diagnostics.value
            assertEquals(3, snapshot.lines.size)
            assertEquals(1, snapshot.lines.first().liveCount)
            vm.onEvent(BusUiEvent.DebugSetState(BusPreset.CONTENT))
            vm.onEvent(BusUiEvent.SetTrackingVisible(true))
            assertFalse(awaitContent(false).isLiveTelemetry)
            assertEquals(12, requests.get())
        } finally {
            vm.onEvent(BusUiEvent.SetTrackingVisible(false))
            transport.close()
            cache.close()
        }
    }
}
