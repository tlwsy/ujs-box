package com.ujsbox.feature.quzhi

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.ujsbox.core.ble.*
import com.ujsbox.core.common.*
import com.ujsbox.core.network.*
import com.ujsbox.core.storage.*
import com.ujsbox.core.storage.db.UjsBoxCache
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.cookies.ConstantCookiesStorage
import io.ktor.http.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlin.test.*

class QuzhiIntegrationTest {
    @Test fun passwordAndReadOnlyFrames() {
        assertEquals("98ECF8427E", QzxyPasswordHasher.hash(""))
        assertEquals("7D28E17F72", QzxyPasswordHasher.hash("abc"))
        assertEquals("33D8FD0F98", QzxyPasswordHasher.hash("a".repeat(80)))
        val frame = "60000480230000a316"
        assertEquals("#$frame\n", QzxyBtProtocol.query().decodeToString())
        assertEquals(frame,QzxyBtProtocol.unwrap("#${frame.uppercase()}\n".encodeToByteArray())?.toHexString())
        for (invalid in listOf(frame.replace("60","61"),frame.replace("0004","0005"),frame.replace("a3","a4"),frame.dropLast(2)+"17"))
            assertNull(QzxyBtProtocol.unwrap("#$invalid\n".encodeToByteArray()))
    }
    @Test fun moneyScaleAndMissingFields() {
        assertEquals(MoneyProbe.Found(4),probeMoney("40",false))
        assertEquals(MoneyProbe.Found(4),probeMoney("0.04",true))
        assertEquals(MoneyProbe.KnownZero,probeMoney("0.00",true))
        for (value in listOf(null,"","-1","NaN","1e5")) assertEquals(MoneyProbe.Unknown,probeMoney(value,false))
    }
    @Test fun journalSurvivesNetworkFailureAndRetriesOnlyOutstandingSteps() = runBlocking {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY); UjsBoxCache.Schema.create(driver)
        val cache = NamespacedCacheStore(driver)
        var online = false; var canAcknowledge = false; var collects = 0; var uploads = 0; var clears = 0
        val port = object : WaterSettlementPort {
            override suspend fun collect(orderId: String, deviceId: String): String { collects++; return "fixture-record" }
            override suspend fun upload(orderId: String, deviceId: String, record: String): Boolean {
                assertContains(cache.read(quzhi,"pending-settlement").orEmpty(),record); uploads++; return online
            }
            override suspend fun acknowledge(orderId: String, deviceId: String, record: String): Boolean { clears++; return canAcknowledge }
        }
        try {
            suspend fun retry() = WaterSettlementOutbox(cache,port).flush("order","device")
            assertFalse(retry()); assertEquals(0,clears)
            online = true; assertFalse(retry()); assertEquals(1,clears)
            canAcknowledge = true; assertTrue(retry()); assertTrue(retry())
            assertEquals(1,collects); assertEquals(2,uploads); assertEquals(2,clears)
        } finally { cache.close() }
    }
    @Test fun cloudOnlyOrderPhysicalStopAndScopedSignOut() = runBlocking {
        var using = true; var billed = false
        val client = HttpClient(MockEngine { req ->
            assertEquals(URLProtocol.HTTPS,req.url.protocol); assertEquals("v3-api.china-qzxy.cn",req.url.host)
            val data = when (req.url.encodedPath) {
                "/user/login" -> """{"userId":"u","loginCode":"dummy-token","userAccount":{"accountId":"a","projectId":"p"}}"""
                "/device/info/mac" -> """{"snCode":"tap","deviceName":"fixture"}"""
                "/order/tcpDevice/downRate/rateOrder", "/order/tcpDevice/query/downRateResult" -> """{"orderNo":"v","snCode":"tap"}"""
                "/order/tcpDevice/query/rateOrder/using" -> if (using) """{"snCode":"tap","orderNo":"v","isOwner":true}""" else "{}"
                "/order/consumeOrder/result/query" -> """{"orderNo":"v","deviceSnCode":"tap","consumeMoney":0}"""
                "/order/query/account/bill/list" -> if (billed) """[{"consumeBillDTO":{"orderNo":"v","consumeMoney":"0.12"}}]""" else "[]"
                else -> error("unhandled fixture request")
            }
            respond("""{"success":true,"data":$data}""")
        })
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY); UjsBoxCache.Schema.create(driver)
        val cache = NamespacedCacheStore(driver); val secure = InMemorySecureStorage()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val api = QzxyCloudClient(IsolatedHttpClient(NetworkNamespace.QUZHI,client,ConstantCookiesStorage()))
        val accounts = QuzhiAccountRepository(api,secure,cache); val gateway = QuzhiWaterGateway(api,accounts,cache)
        val ble = object : BleClient {
            override val state = MutableStateFlow<BleState>(BleState.PermissionRequired)
            override suspend fun refreshState(): BleState = error("4G touched Bluetooth")
        }
        val controller = WaterSessionController(cache,QuzhiModuleEntry(RemoteConfigStore()),ble,gateway,scope,accounts)
        suspend fun dispatch(event: WaterSessionUiEvent, done: () -> Boolean) {
            controller.dispatch(event); withTimeout(3000) { while (!done()) yield() }
        }
        try {
            val login = WaterSessionUiEvent.Login("fixture-phone","fixture-password")
            assertFalse(login.toString().contains("fixture")); secure.write(StorageNamespace.PANGGUAI,"test","other")
            dispatch(login) { controller.accountState.value is QuzhiAccountState.SignedIn }
            dispatch(WaterSessionUiEvent.LookupDeviceByMac("001122334455")) { (controller.state.value as? WaterSessionUiState.Idle)?.devices?.size == 1 }
            dispatch(WaterSessionUiEvent.Start("tap")) { controller.state.value is WaterSessionUiState.Dispensing }
            dispatch(WaterSessionUiEvent.SignOut) { controller.accountState.value is QuzhiAccountState.Error }
            assertNotNull(secure.read(quzhi,"account")); using = false
            dispatch(WaterSessionUiEvent.SyncDeviceStop) { (controller.state.value as? WaterSessionUiState.ReconcilingUnsettled)?.error != null }
            billed = true
            dispatch(WaterSessionUiEvent.Reconcile) { controller.state.value is WaterSessionUiState.Settled }
            val settled = assertIs<WaterSessionUiState.Settled>(controller.state.value).session
            assertEquals(12,settled.chargeFen); assertEquals(WaterStopTrigger.DEVICE_PHYSICAL_BUTTON,settled.stopTrigger)
            dispatch(WaterSessionUiEvent.DismissSettled) { controller.state.value is WaterSessionUiState.Idle }
            dispatch(WaterSessionUiEvent.SignOut) { controller.accountState.value is QuzhiAccountState.SignedOut }
            assertNull(secure.read(quzhi,"account")); assertEquals("other",secure.read(StorageNamespace.PANGGUAI,"test"))
        } finally { scope.cancel(); client.close(); cache.close() }
    }
}
