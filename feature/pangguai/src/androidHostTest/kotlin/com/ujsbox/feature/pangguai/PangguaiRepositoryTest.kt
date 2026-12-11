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
    @Test fun signingVector() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",sha256("abc"))
        assertEquals("7fe4757ca31acc39c5726a4844468808a050fbfd45d1bc89fa5bef662663e399",QiekjRequestSigner("fixture").sign("channel","123","session","1","/path"))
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
                    for (key in listOf("token", "Authorization", "sign")) assertNull(request.headers[key])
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
            assertTrue(content().devices.all { it.available }); assertEquals("1.23", content().balanceText)
            repo = repository(); repo.handle(PangguaiUiEvent.Refresh)
            val devices = content().devices
            repo.handle(PangguaiUiEvent.BindDeviceByQr("coupon"))
            assertContains(content().inlineNotice.orEmpty(), "未识别"); assertEquals(devices, content().devices)
            status = HttpStatusCode.ServiceUnavailable; repo.handle(bind)
            assertEquals(devices, content().devices); assertEquals("1.23", content().balanceText)
            repo.handle(PangguaiUiEvent.RemoveSavedDevice("1234"))
            assertEquals(listOf("2345", "1234"), content().devices.map { it.deviceId }); assertEquals("最近", content().devices.last().name)
            for ((httpStatus, body) in listOf(HttpStatusCode.Unauthorized to "", HttpStatusCode.OK to """{"code":403}""",
                HttpStatusCode.OK to """{"code":1,"msg":"未登陆"}""", HttpStatusCode.OK to """{"code":1,"message":"token expired"}""")) {
                repo.handle(login); status = httpStatus; detail = body; repo.handle(bind)
                assertEquals("登录已过期，请重新短信登录", assertIs<DomainError.AuthExpired>(assertIs<PangguaiUiState.Error>(repo.state.value).error).userMessage)
            }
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
                    assertEquals(signer.sign("android_app",req.headers["timestamp"]!!,"test-token","1.60.3",path), req.headers["sign"])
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
