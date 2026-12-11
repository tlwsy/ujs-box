package com.ujsbox.shared

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.ujsbox.core.ble.*
import com.ujsbox.core.common.*
import com.ujsbox.core.network.*
import com.ujsbox.core.storage.*
import com.ujsbox.core.storage.db.UjsBoxCache
import com.ujsbox.feature.bus.*
import com.ujsbox.feature.pangguai.*
import com.ujsbox.feature.quzhi.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.cookies.ConstantCookiesStorage
import io.ktor.http.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlin.test.*

class Phase3VendorContainerTest {
    @Test fun productionFactoryHydratesIsolatedScreensWithoutBluetooth() = runBlocking {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { UjsBoxCache.Schema.create(it) }
        val cache = NamespacedCacheStore(driver)
        cache.write(StorageNamespace.QUZHI,"devices","""[{"deviceId":"fixture","name":"饮水机"}]""")
        cache.write(StorageNamespace.PANGGUAI,"devices","bad fixture")
        val signals = object : PlatformNetworkSignalProvider { override fun currentSignal() = NetworkSignal(false,false,false) }
        val container = AppContainer(PlatformDependencies(cache,InMemorySecureStorage(),signals,StubBleClient(BleState.PermissionRequired),null))
        try {
            val laundry = container.makePangguaiViewModel(); val water = container.makeQuzhiViewModel(); val bus = container.makeBusViewModel()
            withTimeout(3000) {
                assertEquals("fixture",assertIs<WaterSessionUiState.Idle>(water.state.first { it is WaterSessionUiState.Idle }).devices.single().deviceId)
                assertIs<QuzhiAccountState.SignedOut>(water.accountState.value); assertTrue(water.bleScanResults.value.isEmpty())
                assertIs<PangguaiAuthState.SignedOut>(laundry.authState.value)
                assertFalse(assertIs<BusUiState.Content>(bus.state.first { it is BusUiState.Content }).isLiveTelemetry)
            }
            val url = Url("https://fixture.invalid/")
            val clients = listOf(NetworkNamespace.QUZHI,NetworkNamespace.BUS,NetworkNamespace.PANGGUAI).map { container.clients.getValue(it) }
            assertEquals(3,clients.map { it.client }.toSet().size); assertEquals(3,clients.map { it.cookies }.toSet().size)
            clients.forEach { client -> client.cookies.addCookie(url,Cookie("fixture","test")); assertTrue(client.cookies.get(url).isEmpty()) }
        } finally { container.close() }
    }

    @Test fun quzhiAndPangguaiCrossNamespaceIsolationAndActiveOrderSignOutBlock() = runBlocking {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { UjsBoxCache.Schema.create(it) }
        val cache = NamespacedCacheStore(driver)
        val secure = InMemorySecureStorage()
        secure.write(StorageNamespace.SCHOOL_AUTH, "school-cred", "cas-secret")
        cache.write(StorageNamespace.SCHOOL_AUTH, "school-cache", "cas-snapshot")

        var using = true
        val quzhiHttp = HttpClient(MockEngine { req ->
            val data = when (req.url.encodedPath) {
                "/user/login" -> """{"userId":"qu","loginCode":"q-token","userAccount":{"accountId":"qa","projectId":"qp"}}"""
                "/device/info/mac" -> """{"snCode":"tap1","deviceName":"饮水机1"}"""
                "/order/tcpDevice/downRate/rateOrder", "/order/tcpDevice/query/downRateResult" -> """{"orderNo":"ord1","snCode":"tap1"}"""
                "/order/tcpDevice/query/rateOrder/using" -> if (using) """{"snCode":"tap1","orderNo":"ord1","isOwner":true}""" else "{}"
                "/order/consumeOrder/result/query" -> """{"orderNo":"ord1","deviceSnCode":"tap1","consumeMoney":0}"""
                "/order/query/account/bill/list" -> """[{"consumeBillDTO":{"orderNo":"ord1","consumeMoney":"0.08"}}]"""
                else -> error("unexpected quzhi url: ${req.url.encodedPath}")
            }
            respond("""{"success":true,"data":$data}""")
        })
        val pangguaiHttp = HttpClient(MockEngine { req ->
            val data = when (req.url.encodedPath) {
                "/common/sms/sendCode" -> "\"\""
                "/user/reg" -> """{"token":"pg-token"}"""
                "/user/balance" -> """{"tokenCoin":"250"}"""
                "/goods/normal/details" -> """{"goodsId":"3321", "goodsName":"绑定洗衣机"}"""
                "/goods/latestUsed" -> """[{"goodsId":21,"goodsName":"烘干机"}]"""
                else -> error("unexpected pangguai url: ${req.url.encodedPath}")
            }
            respond("""{"code":0,"data":$data}""")
        })

        val config = RemoteConfigStore()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val quzhiClient = QzxyCloudClient(IsolatedHttpClient(NetworkNamespace.QUZHI, quzhiHttp, io.ktor.client.plugins.cookies.ConstantCookiesStorage()))
        val quzhiAccounts = QuzhiAccountRepository(quzhiClient, secure, cache)
        val quzhiGateway = QuzhiWaterGateway(quzhiClient, quzhiAccounts, cache)
        val quzhiVm = QuzhiViewModel(
            WaterSessionController(cache, QuzhiModuleEntry(config), StubBleClient(BleState.PermissionRequired), quzhiGateway, scope, quzhiAccounts),
            QuzhiModuleEntry(config),
        )
        val pangguaiRepo = PangguaiRepository(
            QiekjApiClient(IsolatedHttpClient(NetworkNamespace.PANGGUAI, pangguaiHttp, io.ktor.client.plugins.cookies.ConstantCookiesStorage()), QiekjRequestSigner("fixture")),
            secure,
            cache,
        )
        val pangguaiVm = PangguaiViewModel(PangguaiModuleEntry(config), pangguaiRepo)

        try {
            withTimeout(3000) {
                quzhiVm.onEvent(WaterSessionUiEvent.Login("13800000001", "pass1"))
                quzhiVm.accountState.first { it is QuzhiAccountState.SignedIn }
                quzhiVm.onEvent(WaterSessionUiEvent.LookupDeviceByMac("AABBCCDDEEFF"))
                quzhiVm.state.first { (it as? WaterSessionUiState.Idle)?.devices?.isNotEmpty() == true }

                pangguaiVm.onEvent(PangguaiUiEvent.VerifySmsLogin("13800000002", "1234"))
                pangguaiVm.authState.first { it is PangguaiAuthState.SignedIn }
                pangguaiVm.state.first { it is PangguaiUiState.Content }
                pangguaiVm.onEvent(PangguaiUiEvent.BindDeviceByQr("3321"))
                pangguaiVm.state.first { (it as? PangguaiUiState.Content)?.devices?.firstOrNull()?.deviceId == "3321" }
                assertNotNull(cache.read(StorageNamespace.PANGGUAI, "bound_devices"))

                // Start a water order and verify Quzhi SignOut is blocked while order is active/unsettled
                quzhiVm.onEvent(WaterSessionUiEvent.Start("tap1"))
                quzhiVm.state.first { it is WaterSessionUiState.Dispensing }
                quzhiVm.onEvent(WaterSessionUiEvent.SignOut)
                quzhiVm.accountState.first { it is QuzhiAccountState.Error }
                assertNotNull(secure.read(StorageNamespace.QUZHI, "account"))
                assertNotNull(cache.read(StorageNamespace.QUZHI, "water-session"))

                // Pangguai SignOut clears ONLY PANGGUAI and preserves SCHOOL_AUTH and QUZHI
                pangguaiVm.onEvent(PangguaiUiEvent.SignOut)
                pangguaiVm.authState.first { it is PangguaiAuthState.SignedOut }
                assertNull(secure.read(StorageNamespace.PANGGUAI, "account"))
                assertNull(cache.read(StorageNamespace.PANGGUAI, "snapshot"))
                assertNull(cache.read(StorageNamespace.PANGGUAI, "bound_devices"))
                assertEquals("cas-secret", secure.read(StorageNamespace.SCHOOL_AUTH, "school-cred"))
                assertEquals("cas-snapshot", cache.read(StorageNamespace.SCHOOL_AUTH, "school-cache"))
                assertNotNull(secure.read(StorageNamespace.QUZHI, "account"))
                assertNotNull(cache.read(StorageNamespace.QUZHI, "water-session"))

                // Settle & dismiss Quzhi order, then SignOut clears ONLY QUZHI and preserves SCHOOL_AUTH and PANGGUAI
                using = false
                quzhiVm.onEvent(WaterSessionUiEvent.SyncDeviceStop)
                quzhiVm.state.first { it is WaterSessionUiState.Settled }
                quzhiVm.onEvent(WaterSessionUiEvent.DismissSettled)
                quzhiVm.state.first { it is WaterSessionUiState.Idle }

                secure.write(StorageNamespace.PANGGUAI, "sentinel", "pg-keep")
                cache.write(StorageNamespace.PANGGUAI, "sentinel", "pg-cache-keep")
                quzhiVm.onEvent(WaterSessionUiEvent.SignOut)
                quzhiVm.accountState.first { it is QuzhiAccountState.SignedOut }
                assertNull(secure.read(StorageNamespace.QUZHI, "account"))
                assertEquals("cas-secret", secure.read(StorageNamespace.SCHOOL_AUTH, "school-cred"))
                assertEquals("cas-snapshot", cache.read(StorageNamespace.SCHOOL_AUTH, "school-cache"))
                assertEquals("pg-keep", secure.read(StorageNamespace.PANGGUAI, "sentinel"))
                assertEquals("pg-cache-keep", cache.read(StorageNamespace.PANGGUAI, "sentinel"))
            }
        } finally {
            scope.cancel()
            quzhiHttp.close()
            pangguaiHttp.close()
            cache.close()
        }
    }
}
