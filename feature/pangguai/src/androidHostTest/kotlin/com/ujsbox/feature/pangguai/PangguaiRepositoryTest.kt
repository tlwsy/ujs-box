package com.ujsbox.feature.pangguai

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.ujsbox.core.common.DomainError
import com.ujsbox.core.network.*
import com.ujsbox.core.storage.*
import com.ujsbox.core.storage.db.UjsBoxCache
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.cookies.ConstantCookiesStorage
import io.ktor.http.*
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class PangguaiRepositoryTest {
    private suspend fun withDefaultClient(
        engine: MockEngine,
        test: suspend (PangguaiRepository, SecureStorage, NamespacedCacheStore) -> Unit,
    ) {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        UjsBoxCache.Schema.create(driver)
        val cache = NamespacedCacheStore(driver)
        val secure = InMemorySecureStorage()
        val http = HttpClient(engine)
        val transport = IsolatedHttpClient(NetworkNamespace.PANGGUAI, http, ConstantCookiesStorage())
        try {
            test(PangguaiRepository(QiekjApiClient(transport, null), secure, cache), secure, cache)
        } finally {
            http.close()
            cache.close()
        }
    }

    @Test fun defaultClientUsesSmsThenAccountTokenForReadsAndBinding() = runBlocking {
        val engine = MockEngine { request ->
            assertEquals("userapi.qiekj.com", request.url.host)
            assertEquals(URLProtocol.HTTPS, request.url.protocol)
            assertEquals("1.59.3", request.headers["Version"])
            assertNull(request.headers["sign"])
            val fields = parseQueryString(request.body.toByteArray().decodeToString())
            val path = request.url.encodedPath
            if (path == "/common/sms/sendCode" || path == "/user/reg") {
                assertEquals("android_app", request.headers["channel"])
                assertNull(request.headers["Authorization"])
                assertNull(request.headers["token"])
                assertNull(fields["token"])
                assertEquals("fixture-phone", fields["phone"])
            } else {
                assertEquals("channel", request.headers["channel"])
                assertEquals("fixture-session", request.headers["token"])
                assertEquals("fixture-session", request.headers["Authorization"])
                assertEquals("fixture-session", fields["token"])
                assertNull(fields["phone"])
                assertNull(fields["verify"])
            }
            val data = when (path) {
                "/common/sms/sendCode" -> {
                    assertEquals("reg", fields["template"])
                    "null"
                }
                "/user/reg" -> {
                    assertEquals("android_app", fields["channel"])
                    assertEquals("fixture-code", fields["verify"])
                    """{"token":"fixture-session"}"""
                }
                "/goods/latestUsed" -> """[{"goodsId":"recent"}]"""
                "/user/balance" -> """{"tokenCoin":250}"""
                "/goods/normal/details" -> """{"goodsId":"1234"}"""
                else -> fail("Unexpected request: $path")
            }
            respond("""{"code":0,"data":$data}""")
        }
        withDefaultClient(engine) { repo, secure, cache ->
            repo.handle(PangguaiUiEvent.SendSmsCode("fixture-phone"))
            assertIs<PangguaiAuthState.CodeSent>(repo.authState.value)
            repo.handle(PangguaiUiEvent.VerifySmsLogin("fixture-phone", "fixture-code"))
            assertIs<PangguaiAuthState.SignedIn>(repo.authState.value)
            assertNotNull(secure.read(StorageNamespace.PANGGUAI, "account"))
            assertFalse(cache.read(StorageNamespace.PANGGUAI, "snapshot").orEmpty().contains("fixture-session"))
            repo.handle(PangguaiUiEvent.BindDeviceByQr("1234"))
            val content = assertIs<PangguaiUiState.Content>(repo.state.value)
            assertEquals("2.50", content.balanceText)
            assertEquals(listOf("1234", "recent"), content.devices.map { it.deviceId })
        }
    }

    @Test fun failedSyncPreservesLoginAndSuccessfulReadsUntilSessionExpires() = runBlocking {
        var devicesStatus = HttpStatusCode.ServiceUnavailable
        var balanceStatus = HttpStatusCode.ServiceUnavailable
        val engine = MockEngine { request ->
            when (request.url.encodedPath) {
                "/user/reg" -> respond("""{"code":0,"data":{"token":"fixture-session"}}""")
                "/goods/latestUsed" -> respond("""{"code":0,"data":[{"goodsId":"recent"}]}""", devicesStatus)
                "/goods/normal/details" -> respond("""{"code":0,"data":{"goodsId":"recent","available":false,"remainingSeconds":317}}""")
                "/user/balance" -> respond("""{"code":0,"data":{"tokenCoin":250}}""", balanceStatus)
                else -> fail("Unexpected request")
            }
        }
        withDefaultClient(engine) { repo, secure, cache ->
            fun content() = assertIs<PangguaiUiState.Content>(repo.state.value)
            repo.handle(PangguaiUiEvent.VerifySmsLogin("fixture-phone", "fixture-code"))
            assertIs<PangguaiAuthState.SignedIn>(repo.authState.value)
            assertNotNull(secure.read(StorageNamespace.PANGGUAI, "account"))
            assertNull(cache.read(StorageNamespace.PANGGUAI, "snapshot"))
            assertFalse(content().isOfflineCached)
            assertNotNull(content().inlineNotice)

            balanceStatus = HttpStatusCode.OK
            repo.handle(PangguaiUiEvent.Refresh)
            assertEquals("2.50", content().balanceText)
            assertContains(content().inlineNotice.orEmpty(), "设备")
            devicesStatus = HttpStatusCode.OK
            balanceStatus = HttpStatusCode.ServiceUnavailable
            repo.handle(PangguaiUiEvent.Refresh)
            assertEquals("recent", content().devices.single().deviceId)
            assertTrue(content().devices.single().canFollow)
            assertEquals(6, content().devices.single().remainingMinutes)
            val device = content().devices.single()
            assertEquals(device.lastUpdatedMillis + 317_000, LaundryTimer.start(device, true, 0, device.lastUpdatedMillis)?.endMillis)
            assertEquals("2.50", content().balanceText)
            assertTrue(content().isOfflineCached)
            assertContains(content().inlineNotice.orEmpty(), "余额")

            balanceStatus = HttpStatusCode.OK
            repo.handle(PangguaiUiEvent.Refresh)
            assertNull(content().inlineNotice)
            assertFalse(content().isOfflineCached)
            assertEquals(1, engine.requestHistory.count { it.url.encodedPath == "/user/reg" })

            balanceStatus = HttpStatusCode.Unauthorized
            repo.handle(PangguaiUiEvent.Refresh)
            assertIs<DomainError.AuthExpired>(assertIs<PangguaiAuthState.Error>(repo.authState.value).error)
            assertIs<PangguaiUiState.Error>(repo.state.value)
            assertNull(secure.read(StorageNamespace.PANGGUAI, "account"))
        }
    }

    @Test fun rejectedOrIncompleteSmsLoginNeverCreatesASession() = runBlocking {
        var body = """{"code":1,"msg":"invalid fixture-code"}"""
        val engine = MockEngine { request ->
            assertEquals("/user/reg", request.url.encodedPath)
            respond(body)
        }
        withDefaultClient(engine) { repo, secure, _ ->
            val login = PangguaiUiEvent.VerifySmsLogin("fixture-phone", "fixture-code")
            repo.handle(login)
            val error = assertIs<PangguaiAuthState.Error>(repo.authState.value)
            assertFalse(error.toString().contains("fixture-code"))
            assertNull(secure.read(StorageNamespace.PANGGUAI, "account"))
            body = """{"code":0,"data":{"token":" "}}"""
            repo.handle(login)
            assertIs<DomainError.ParseFailure>(assertIs<PangguaiAuthState.Error>(repo.authState.value).error)
            assertNull(secure.read(StorageNamespace.PANGGUAI, "account"))
        }
    }

    @Test fun signingVector() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", sha256("abc"))
        assertEquals(
            "a1114633c7431c9dd85b46077bff831dffe57a798bff9e0e8b95803d98cb76d1",
            QiekjRequestSigner.defaultClient().sign("android_app", "1700000000000", "test-token", "1.144.0", "/goods/normal/details"),
        )
        assertEquals(
            "304612052b2b8b47831abf7cda1d1e6e4d2ec550a05f1bfcb6dd8879ce312d84",
            QiekjRequestSigner.defaultClient().riskSign(
                "android_app", "1700000000000", "test-token", "1.144.0", "/trade/create",
                "123456789", "WASH", "30.2", "120.1",
            ),
        )
    }
    @Test fun parsesDeviceQrAndSticker() {
        for (key in listOf("goodsId", "goods_id", "deviceId", "equipmentId", "id"))
            assertEquals("AB-21", PangguaiQrParser.extractGoodsId("https://qiekj.com/scan?$key=AB%2D21"))
        for (path in listOf("goods", "device")) assertEquals("m_1", PangguaiQrParser.extractGoodsId("https://qiekj.com/$path/m_1"))
        assertEquals("0012", PangguaiQrParser.extractGoodsId(" 0012 "))
        for (raw in listOf("", "coupon,0012", "coupon", "https://qiekj.com/coupon", "https://qiekj.com/?goodsId=a%2Fb"))
            assertNull(PangguaiQrParser.extractGoodsId(raw))
    }

    @Test fun boundDevicesMergePersistAndPreserveContentOnErrors() = runBlocking {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY); UjsBoxCache.Schema.create(driver)
        val secure = InMemorySecureStorage(); val cache = NamespacedCacheStore(driver)
        var status = HttpStatusCode.OK
        var detail = """{"code":0,"data":{"id":"1234","goodsName":"绑定","available":1}}"""
        val http = HttpClient(MockEngine { request ->
            when (request.url.encodedPath) {
                "/user/reg" -> {
                    assertNull(request.headers["token"])
                    assertEquals("", request.headers["Authorization"])
                    assertNotNull(request.headers["sign"])
                    respond("""{"code":0,"data":{"token":"fixture"}}""")
                }
                "/goods/latestUsed" -> respond("""{"code":0,"data":[{"goodsId":"2345"},{"goodsId":"1234","goodsName":"最近"}]}""")
                "/user/balance" -> respond("""{"code":0,"data":{"tokenCoin":123}}""")
                "/goods/normal/details" -> {
                    assertEquals("1234", parseQueryString(request.body.toByteArray().decodeToString())["goodsId"])
                    respond(detail, status)
                }
                else -> error("unexpected route")
            }
        })
        val api = QiekjApiClient(IsolatedHttpClient(NetworkNamespace.PANGGUAI,http,ConstantCookiesStorage()),QiekjRequestSigner("fixture"))
        fun repository() = PangguaiRepository(api, secure, cache)
        val bind = PangguaiUiEvent.BindDeviceByQr("1234")
        val login = PangguaiUiEvent.VerifySmsLogin("fixture", "fixture")
        var repo = repository()
        fun content() = assertIs<PangguaiUiState.Content>(repo.state.value)
        try {
            repo.handle(bind)
            assertIs<DomainError.AuthExpired>(assertIs<PangguaiAuthState.Error>(repo.authState.value).error)
            repo.handle(login); repo.handle(bind)
            assertEquals("已绑定设备：绑定", content().inlineNotice)
            assertEquals(listOf("1234", "2345"), content().devices.map { it.deviceId })
            assertTrue(content().devices.first().available)
            assertFalse(content().devices.last().statusKnown)
            assertFalse(content().devices.last().available)
            assertEquals("1.23", content().balanceText)
            repo = repository(); repo.handle(PangguaiUiEvent.Refresh)
            val devices = content().devices
            repo.handle(PangguaiUiEvent.BindDeviceByQr("coupon"))
            assertContains(content().inlineNotice.orEmpty(), "未识别"); assertEquals(devices, content().devices)
            status = HttpStatusCode.ServiceUnavailable; repo.handle(bind)
            assertEquals(devices, content().devices); assertEquals("1.23", content().balanceText)
            repo.handle(PangguaiUiEvent.RemoveSavedDevice("1234"))
            assertEquals(listOf("2345", "1234"), content().devices.map { it.deviceId }); assertEquals("最近", content().devices.last().name)
            for ((httpStatus, body) in listOf(HttpStatusCode.Unauthorized to "", HttpStatusCode.OK to """{"code":401}""",
                HttpStatusCode.OK to """{"code":1,"msg":"未登陆"}""", HttpStatusCode.OK to """{"code":1,"message":"token expired"}""")) {
                repo.handle(login); status = httpStatus; detail = body; repo.handle(bind)
                assertEquals("登录已过期，请重新短信登录", assertIs<DomainError.AuthExpired>(assertIs<PangguaiUiState.Error>(repo.state.value).error).userMessage)
            }
            // HTTP 403 must not wipe the login session.
            repo.handle(login); status = HttpStatusCode.Forbidden; detail = ""; repo.handle(bind)
            assertIs<PangguaiAuthState.SignedIn>(repo.authState.value)
            assertNotNull(secure.read(StorageNamespace.PANGGUAI, "account"))
            status = HttpStatusCode.OK; detail = """{"code":0,"data":{"id":"1234"}}"""
            repo.handle(login); repo.handle(bind); assertEquals("胖乖设备 1234", content().devices.first().name)
            repo.handle(PangguaiUiEvent.SignOut); assertNull(cache.read(StorageNamespace.PANGGUAI, "bound_devices"))
        } finally { http.close(); cache.close() }
    }

    @Test fun smsCacheAndScopedLogout() = runBlocking {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY); UjsBoxCache.Schema.create(driver)
        var online = true; var empty = false
        val signer = QiekjRequestSigner("fixture")
        val http = HttpClient(MockEngine { req ->
            if (!online) error("offline")
            val path = req.url.encodedPath
            val data = when(path) {
                "/common/sms/sendCode" -> "\"\""
                "/user/reg" -> """{"token":"test-token"}"""
                else -> {
                    assertEquals("test-token",req.headers["Authorization"]); assertEquals("test-token",req.headers["token"])
                    assertEquals(signer.sign("android_app",req.headers["timestamp"]!!,"test-token",QiekjRequestSigner.PROTOCOL_VERSION,path), req.headers["sign"])
                    when(path) {
                        "/user/balance" -> """{"tokenCoin":"123"}"""
                        "/goods/latestUsed" -> if (empty) "\"\"" else """[{"goodsId":10,"goodsName":"洗衣机"}]"""
                        else -> error("unexpected URL")
                    }
                }
            }
            respond("""{"code":0,"data":$data}""")
        })
        val cache = NamespacedCacheStore(driver); val secure = InMemorySecureStorage()
        val repo = PangguaiRepository(QiekjApiClient(IsolatedHttpClient(NetworkNamespace.PANGGUAI,http,ConstantCookiesStorage()),signer),secure,cache)
        try {
            secure.write(StorageNamespace.QUZHI,"account","other")
            val send = PangguaiUiEvent.SendSmsCode("fixture-phone"); val verify = PangguaiUiEvent.VerifySmsLogin("fixture-phone","fixture-code")
            assertFalse(send.toString().contains("fixture")); assertFalse(verify.toString().contains("fixture"))
            repo.handle(send); assertIs<PangguaiAuthState.CodeSent>(repo.authState.value)
            repo.handle(verify); assertIs<PangguaiAuthState.SignedIn>(repo.authState.value)
            val content = assertIs<PangguaiUiState.Content>(repo.state.value)
            assertEquals("1.23",content.balanceText); assertEquals("10",content.devices.single().deviceId)
            online = false; repo.handle(PangguaiUiEvent.Refresh); assertTrue(assertIs<PangguaiUiState.Content>(repo.state.value).isOfflineCached)
            assertFalse(cache.read(StorageNamespace.PANGGUAI,"snapshot").orEmpty().contains("test-token"))
            online = true; empty = true; repo.handle(PangguaiUiEvent.Refresh); assertTrue(assertIs<PangguaiUiState.Content>(repo.state.value).devices.isEmpty())
            repo.handle(PangguaiUiEvent.SignOut); assertIs<PangguaiAuthState.SignedOut>(repo.authState.value)
            assertNull(secure.read(StorageNamespace.PANGGUAI,"account")); assertNull(cache.read(StorageNamespace.PANGGUAI,"snapshot")); assertEquals("other",secure.read(StorageNamespace.QUZHI,"account"))
        } finally { http.close(); cache.close() }
    }
}
