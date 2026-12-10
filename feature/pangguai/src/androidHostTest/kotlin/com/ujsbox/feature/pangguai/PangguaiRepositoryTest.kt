package com.ujsbox.feature.pangguai

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.ujsbox.core.network.*
import com.ujsbox.core.storage.*
import com.ujsbox.core.storage.db.UjsBoxCache
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.cookies.ConstantCookiesStorage
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class PangguaiRepositoryTest {
    @Test fun signingVector() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",sha256("abc"))
        assertEquals("7fe4757ca31acc39c5726a4844468808a050fbfd45d1bc89fa5bef662663e399",QiekjRequestSigner("fixture").sign("channel","123","session","1","/path"))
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
