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
    @Test fun qrParserRecognizesOnlyDeviceCodes() {
        val mac = "AABBCCDDEEFF"
        for (raw in listOf(mac, " aa:bb:cc:dd:ee:ff ", "AA-BB-CC-DD-EE-FF", "KLCXKJ-Water,M,$mac", "klcxkj-water,M,aa:bb:cc:dd:ee:ff"))
            assertEquals(mac, QuzhiQrParser.extractMac(raw))
        for (key in listOf("mac", "macAddress", "snCode", "sn", "deviceCode"))
            assertEquals(mac, QuzhiQrParser.extractMac("https://fixture.invalid/d?$key=aa%3Abb%3Acc%3Add%3Aee%3Aff"))
        for (raw in listOf("", "coupon,$mac", "https://fixture.invalid/$mac", "KLCXKJ-Water,M,not-a-mac"))
            assertNull(QuzhiQrParser.extractMac(raw))
    }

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
    @Test fun smsSecretVectors() {
        assertEquals("18cd336d35b00ab76974f7052d6732a6", QzxyPasswordHasher.smsSecret("13800000000"))
        assertEquals("f000554d9cb90c44bd0ae2ded9a847aa", QzxyPasswordHasher.smsSecret("13800138000"))
        assertFailsWith<IllegalArgumentException> { QzxyPasswordHasher.smsSecret("invalid") }
    }

    @Test fun smsLoginVerifiesCodeAndPreservesUnsettledOrderAccount() = runBlocking {
        val phone = "13800000000"
        var requests = 0
        var accountId = "fixture-account"
        var sendSuccess = false
        val client = HttpClient(MockEngine { req ->
            requests++
            when (req.url.encodedPath) {
                "/user/verification/code/get" -> {
                    assertEquals(HttpMethod.Get, req.method)
                    assertEquals(setOf("telephone", "secret", "platform", "typeId"), req.url.parameters.names())
                    assertEquals(phone, req.url.parameters["telephone"])
                    assertEquals("3", req.url.parameters["typeId"]); assertEquals("1", req.url.parameters["platform"])
                    assertEquals(QzxyPasswordHasher.smsSecret(phone), req.url.parameters["secret"])
                    respond(if (sendSuccess) """{"success":true}""" else """{"success":false,"errorCode":401}""")
                }
                "/user/registerAndLogin" -> {
                    assertEquals(HttpMethod.Post, req.method)
                    val fields = parseQueryString(req.body.toByteArray().decodeToString())
                    assertEquals(setOf("telephone", "smsCode", "type", "phoneSystem", "version"), fields.names())
                    assertEquals(phone, fields["telephone"]); assertEquals("123456", fields["smsCode"])
                    assertEquals("5", fields["type"]); assertEquals("android", fields["phoneSystem"]); assertEquals("6.5.28", fields["version"])
                    respond("""{"success":true,"data":{"userId":"u","loginCode":"fixture","userAccount":{"accountId":"$accountId","projectId":"p"}}}""")
                }
                "/device/info/mac" -> {
                    assertEquals("AABBCCDDEEFF", req.url.parameters["macAddress"])
                    respond("""{"success":true,"data":{"snCode":"fixture-device"}}""")
                }
                "/account/wallet" -> {
                    assertEquals(phone, req.url.parameters["telPhone"]); assertEquals(phone, req.url.parameters["telephone"])
                    respond("""{"success":true,"data":{"money":"1.00"}}""")
                }
                else -> error("Unexpected fixture route")
            }
        })
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY); UjsBoxCache.Schema.create(driver)
        val cache = NamespacedCacheStore(driver)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val api = QzxyCloudClient(IsolatedHttpClient(NetworkNamespace.QUZHI, client, ConstantCookiesStorage()))
            val accounts = QuzhiAccountRepository(api, InMemorySecureStorage(), cache)
            val ble = object : BleClient {
                override val state = MutableStateFlow<BleState>(BleState.PermissionRequired)
                override suspend fun refreshState(): BleState = error("Unexpected Bluetooth operation")
            }
            val controller = WaterSessionController(cache, QuzhiModuleEntry(RemoteConfigStore()), ble,
                QuzhiWaterGateway(api, accounts, cache), scope, accounts)
            val request = WaterSessionUiEvent.RequestSmsCode(phone)
            val login = WaterSessionUiEvent.LoginWithSms(phone, "123456")
            assertFalse(request.toString().contains(phone)); assertFalse(login.toString().contains("123456"))
            controller.dispatch(request)
            val error = withTimeout(3000) { controller.accountState.filterIsInstance<QuzhiAccountState.Error>().first() }
            assertIs<DomainError.Unknown>(error.error)
            sendSuccess = true
            controller.dispatch(request)
            val sent = withTimeout(3000) { controller.accountState.filterIsInstance<QuzhiAccountState.SmsCodeSent>().first() }
            assertEquals("138****0000", sent.maskedPhone)
            controller.dispatch(login)
            withTimeout(3000) { controller.accountState.filterIsInstance<QuzhiAccountState.SignedIn>().first() }
            controller.dispatch(WaterSessionUiEvent.RefreshAccount)
            withTimeout(3000) { controller.accountState.first { (it as? QuzhiAccountState.SignedIn)?.balanceText == "1.00" } }
            controller.dispatch(WaterSessionUiEvent.BindDeviceByQr("coupon,AABBCCDDEEFF"))
            withTimeout(3000) { controller.accountState.first { (it as? QuzhiAccountState.Error)?.error is DomainError.ParseFailure } }
            controller.dispatch(WaterSessionUiEvent.BindDeviceByQr("KLCXKJ-Water,M,AABBCCDDEEFF"))
            withTimeout(3000) { controller.accountState.first { (it as? QuzhiAccountState.SignedIn)?.balanceText == "1.00" } }
            assertEquals("fixture-device", accounts.devices().single().deviceId)
            val before = requests
            assertFailsWith<VendorError> { accounts.loginWithSms("13800138000", "123456", true) }
            assertEquals(before, requests)
            accountId = "different-account"
            assertFailsWith<VendorError> { accounts.loginWithSms(phone, "123456", true) }
            assertEquals("fixture-account", accounts.requiredSession().accountId)
        } finally { scope.cancel(); client.close(); cache.close() }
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
