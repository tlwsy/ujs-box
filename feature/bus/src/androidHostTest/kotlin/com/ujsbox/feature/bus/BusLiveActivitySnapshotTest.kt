package com.ujsbox.feature.bus

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.ujsbox.core.network.IsolatedHttpClient
import com.ujsbox.core.network.NetworkNamespace
import com.ujsbox.core.storage.NamespacedCacheStore
import com.ujsbox.core.storage.StorageNamespace
import com.ujsbox.core.storage.db.UjsBoxCache
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.cookies.ConstantCookiesStorage
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

class BusLiveActivitySnapshotTest {
    private val empty = """{"success":true,"linePipeBeans":[]}"""

    private fun station(ageSeconds: Int): String {
        val time = (Clock.System.now() + 8.hours - ageSeconds.seconds).toString().take(19).replace('T', ' ')
        return """{"success":true,"linePipeBeans":[{"lineId":"8821","direction":"0","vehicleId":"bus"}],
            "busGPS":{"bus":{"gprsid":"8821","onboardid":"bus","latitude":32.203,"longitude":119.508,"occurtime":"$time"}},
            "busPosition":{"bus":{"vehicleId":"bus","stationOrder":6,"surplusStationNum":2,"surplusTime":"4.3"}}}"""
    }

    private fun checkRepository(
        engine: MockEngine,
        endpoint: BusRealtimeEndpointConfig? = null,
        block: suspend (DefaultBusRepository, NamespacedCacheStore) -> Unit,
    ) = runBlocking {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { UjsBoxCache.Schema.create(it) }
        val cache = NamespacedCacheStore(driver)
        val transport = IsolatedHttpClient(NetworkNamespace.BUS, HttpClient(engine), ConstantCookiesStorage())
        try {
            block(DefaultBusRepository(transport, cache, endpoint), cache)
        } finally {
            transport.close()
            engine.close()
            cache.close()
        }
    }

    @Test fun liveArrivalUsesBothDirectionsAndOnlyPublicStationParameters() {
        val engine = MockEngine { req -> respond(if (req.url.parameters["upOrDownStr"] == "0") station(5) else empty) }
        checkRepository(engine) { repo, _ ->
            val result = repo.fetchLiveActivitySnapshot("campus-boxue", "图书馆")
            assertTrue(result.isLive)
            assertFalse(result.isError)
            assertEquals("博学线", result.lineNumber)
            assertEquals("图书馆", result.boardingStop)
            assertEquals(2, result.stopsAway)
            assertEquals(4, result.etaMinutes)
            assertEquals("约 4 分钟", result.etaText)
            assertEquals("距图书馆 2 站 · 约 4 分钟", result.statusSummary)
            assertTrue(result.updatedAtText.matches(Regex("""\d\d:\d\d:\d\d""")))
            assertEquals(listOf("0", "1"), engine.requestHistory.map { it.url.parameters["upOrDownStr"].orEmpty() }.sorted())
            for (request in engine.requestHistory) {
                assertEquals(setOf("lineId", "upOrDownStr", "stationOrderStr"), request.url.parameters.names())
                assertEquals("6", request.url.parameters["stationOrderStr"])
                assertNull(request.headers[HttpHeaders.Authorization])
                assertNull(request.headers[HttpHeaders.Cookie])
            }
        }
    }

    @Test fun repeatedStationVisitsAreQueriedInParallelJustOnce() {
        val requests = AtomicInteger()
        val ready = CompletableDeferred<Unit>()
        val engine = MockEngine {
            if (requests.incrementAndGet() == 4) ready.complete(Unit)
            ready.await()
            respond(empty)
        }
        checkRepository(engine) { repo, _ ->
            val result = withTimeout(3000) { repo.fetchLiveActivitySnapshot("campus-mingde", "流体中心") }
            assertEquals("暂无来车", result.statusSummary)
            assertEquals(listOf("6", "6", "9", "9"), engine.requestHistory.map { it.url.parameters["stationOrderStr"].orEmpty() }.sorted())
        }
    }

    @Test fun unknownLineMakesNoRequestsAndInvalidStopCannotLeak() {
        val engine = MockEngine { respond(empty) }
        checkRepository(engine) { repo, _ ->
            val unknown = repo.fetchLiveActivitySnapshot("missing")
            assertTrue(unknown.isError)
            assertFalse(unknown.isLive)
            assertEquals("未找到对应校内公交线路", unknown.statusSummary)
            assertTrue(engine.requestHistory.isEmpty())
            val result = repo.fetchLiveActivitySnapshot("campus-qiushi", "not a station")
            assertFalse(result.isLive || result.isError)
            assertNull(result.boardingStop)
            assertEquals("暂无车辆上报实时定位", result.statusSummary)
            assertEquals(2, engine.requestHistory.size)
            assertTrue(engine.requestHistory.all { it.url.parameters.names() == setOf("lineId", "upOrDownStr") })
        }
    }

    @Test fun delayedAndStaleForecastsNeverProduceAnEta() {
        for (age in listOf(90, 150)) {
            val engine = MockEngine { req -> respond(if (req.url.parameters["upOrDownStr"] == "0") station(age) else empty) }
            checkRepository(engine) { repo, _ ->
                val result = repo.fetchLiveActivitySnapshot("campus-boxue", "图书馆")
                assertFalse(result.isLive || result.isError)
                assertNull(result.stopsAway)
                assertNull(result.etaMinutes)
                assertNull(result.etaText)
                assertEquals("暂无实时定位", result.statusSummary)
            }
        }
    }

    @Test fun lineOnlySnapshotDistinguishesLiveHistoryAndPartialFailure() {
        for (age in listOf(5, 150)) {
            val engine = MockEngine { req ->
                if (req.url.parameters["upOrDownStr"] == "0") respond(station(age).replace("busGPS", "gpsMap"))
                else if (age == 5) respondError(HttpStatusCode.BadGateway) else respond(empty)
            }
            checkRepository(engine) { repo, _ ->
                val result = repo.fetchLiveActivitySnapshot("campus-boxue")
                assertEquals(age == 5, result.isLive)
                assertFalse(result.isError)
                assertNull(result.etaText)
                assertEquals(if (age == 5) "1 辆实时运行中" else "暂无实时定位，仅见历史位置", result.statusSummary)
            }
        }
    }

    @Test fun httpAndTimeoutFailuresAreNotEmptySuccesses() {
        for (engine in listOf(MockEngine { respondError(HttpStatusCode.ServiceUnavailable) },
            MockEngine { request -> throw HttpRequestTimeoutException(request) })) {
            checkRepository(engine) { repo, _ ->
                val result = repo.fetchLiveActivitySnapshot("campus-boxue")
                assertFalse(result.isLive)
                assertTrue(result.isError)
                assertEquals("定位服务暂不可用", result.statusSummary)
                assertNull(result.etaMinutes)
            }
        }
    }

    @Test fun httpsSourceTakesPriorityAndNeverReadsOrWritesTheFeedCache() {
        val source = BusRealtimeEndpointConfig("https://bus.invalid/feed")
        val engine = MockEngine { request ->
            assertEquals(source.url, request.url.toString())
            respond("""{"lines":[{"lineId":"local","lineNumber":"本地","directionLabel":"","stopsAway":3}]}""")
        }
        checkRepository(engine, source) { repo, cache ->
            val key = "feed:${source.url}"
            cache.write(StorageNamespace.BUS, key, "untouched")
            repo.importCustomCatalog("""{"lines":[{"lineId":"local","lineNumber":"本地","stops":[{"name":"东门"}]}]}""").getOrThrow()
            assertTrue(repo.fetchLiveActivitySnapshot("campus-boxue").isError)
            val result = repo.fetchLiveActivitySnapshot("local", "东门")
            assertTrue(result.isLive)
            assertNull(result.etaText)
            assertEquals("距东门 3 站", result.statusSummary)
            assertEquals(1, engine.requestHistory.size)
            assertEquals("untouched", cache.read(StorageNamespace.BUS, key))
        }
    }

    @Test fun configuredFeedFailureNeverFallsBackToOperatorOrCachedVehicle() {
        val source = BusRealtimeEndpointConfig("https://bus.invalid/feed")
        val engine = MockEngine { respondError(HttpStatusCode.BadGateway) }
        checkRepository(engine, source) { repo, cache ->
            cache.write(StorageNamespace.BUS, "feed:${source.url}",
                """{"lines":[{"lineId":"campus-boxue","lineNumber":"博学线","directionLabel":"","etaMinutes":1}]}""")
            val result = repo.fetchLiveActivitySnapshot("campus-boxue")
            assertTrue(result.isError)
            assertFalse(result.isLive)
            assertNull(result.etaText)
            assertEquals(source.url, engine.requestHistory.single().url.toString())
        }
    }
}
