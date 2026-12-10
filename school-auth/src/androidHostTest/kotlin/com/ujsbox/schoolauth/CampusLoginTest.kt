package com.ujsbox.schoolauth

import com.ujsbox.core.common.DomainError
import com.ujsbox.core.network.*
import com.ujsbox.core.storage.*
import io.ktor.client.*
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.cookies.*
import io.ktor.client.request.*
import io.ktor.http.*
import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlin.test.*

class CampusLoginTest {
    private val form = """<form><input name='execution' value='fixture-step'><input id='pwdEncryptSalt' value='0123456789abcdef'></form>"""
    private val url = "https://pass.ujs.edu.cn/cas/login"
    private class Fixture(handler: MockRequestHandler) : AutoCloseable {
        val storage = InMemorySecureStorage()
        val cookies = SecureCookiesStorage(storage, StorageNamespace.SCHOOL_AUTH)
        val client = HttpClient(MockEngine(handler)) { followRedirects = false; install(HttpCookies) { storage = cookies } }
        val http = CampusHttpExecutor(IsolatedHttpClient(NetworkNamespace.SCHOOL_AUTH, client, cookies), object : PlatformNetworkSignalProvider {
            override fun currentSignal() = NetworkSignal(true, false, false)
        }, VpnConflictProbe(), WrdWebVpnUrlRewriter())
        val repo = DefaultCampusAuthRepository(http, cookies, storage)
        override fun close() = client.close()
    }
    @Test fun autoFallsBackOnlyOnTransportFailure() = runBlocking {
        val hosts = mutableListOf<String>()
        Fixture { req ->
            hosts += req.url.host
            if (hosts.size == 1) throw IOException("synthetic disconnect")
            respond("ok")
        }.use { f ->
            assertTrue(f.http.get(url, CampusNetworkMode.AUTO, false).viaWebVpn)
            assertEquals(listOf("pass.ujs.edu.cn", "webvpn.ujs.edu.cn"), hosts)
        }
        Fixture { respond("down", HttpStatusCode.ServiceUnavailable) }.use { f ->
            assertFalse(f.http.get(url, CampusNetworkMode.AUTO, false).viaWebVpn)
        }
    }
    @Test fun vpnConflictAndManualIgnore() = runBlocking {
        Fixture { throw IOException("synthetic disconnect") }.use { f ->
            assertTrue(assertFailsWith<VpnConflictException> { f.http.get(url, CampusNetworkMode.AUTO, false) }.canIgnore)
            assertEquals(DomainError.NetworkUnavailable, assertFailsWith<CampusFailure> { f.http.get(url, CampusNetworkMode.AUTO, true) }.error)
        }
    }
    @Test fun loginStoresAccountAndLogoutOnlyClearsSchool() = runBlocking {
        Fixture { req ->
            if (req.method == HttpMethod.Get) respond(form) else {
                assertEquals("https://pass.ujs.edu.cn", req.headers[HttpHeaders.Origin]); assertEquals(url, req.headers[HttpHeaders.Referrer])
                val params = parseQueryString(req.body.toByteArray().decodeToString())
                assertEquals("fixture-id", params["username"]); assertEquals("fixture-step", params["execution"])
                assertNotEquals("fixture-password", params["password"])
                respond("登录成功", headers = headersOf(HttpHeaders.SetCookie, "CASTGC=fixture; Path=/cas; Secure; Max-Age=60"))
            }
        }.use { f ->
            f.storage.write(StorageNamespace.QUZHI, "unrelated", "retained")
            f.repo.login("fixture-id", "fixture-password", true, null)
            assertIs<CampusAuthUiState.Authenticated>(f.repo.authUiState.value)
            assertEquals("fixture-id", f.repo.savedStudentId())
            f.repo.signOut(); assertIs<CampusAuthUiState.SignedOut>(f.repo.authUiState.value)
            assertTrue(f.cookies.get(Url(url)).isEmpty()); assertEquals("", f.repo.savedStudentId())
            assertEquals("retained", f.storage.read(StorageNamespace.QUZHI, "unrelated"))
        }
    }
    @Test fun incorrectPasswordAndLockedAccount() = runBlocking {
        for (error in listOf("密码错误", "账户已锁定")) Fixture { req ->
            respond(if (req.method == HttpMethod.Get) form else "<div id='msg'>$error</div>$form")
        }.use { f ->
            f.repo.login("fixture", "invalid", true, null)
            val detail = assertIs<DomainError.AuthExpired>(assertIs<CampusAuthUiState.Error>(f.repo.authUiState.value).error)
            assertTrue(detail.userMessage.contains(if ("锁" in error) "锁" else "密码"))
            assertEquals("", f.repo.savedStudentId())
        }
    }
    @Test fun humanCaptchaUsesSameFormAndCookiesOverWebVpn() = runBlocking {
        val methods = mutableListOf<HttpMethod>()
        Fixture { req ->
            assertEquals("webvpn.ujs.edu.cn", req.url.host)
            methods += req.method
            when {
                req.url.encodedPath.endsWith("/picture") -> {
                    assertTrue(req.headers[HttpHeaders.Cookie].orEmpty().contains("challenge=fixture"))
                    respond(byteArrayOf(1, 2, 3), headers = headersOf(HttpHeaders.ContentType, "image/png"))
                }
                req.method == HttpMethod.Get -> respond(form + "<img id='captchaImg' src='picture'>", headers = headersOf(HttpHeaders.SetCookie, "challenge=fixture; Path=/; Secure"))
                else -> {
                    assertEquals("human-input", parseQueryString(req.body.toByteArray().decodeToString())["captchaResponse"])
                    respond("登录成功", headers = headersOf(HttpHeaders.SetCookie, "CASTGC=fixture; Path=/; Secure"))
                }
            }
        }.use { f ->
            f.repo.setNetworkMode(CampusNetworkMode.WEBVPN)
            f.repo.login("fixture", "example", false, null)
            val challenge = assertIs<CampusAuthUiState.CaptchaRequired>(f.repo.authUiState.value)
            assertTrue(challenge.captchaImageUrl!!.endsWith("/cas/picture"))
            assertEquals(listOf(HttpMethod.Get), methods)
            assertContentEquals(byteArrayOf(1, 2, 3), f.repo.loadCaptchaImage())
            f.repo.login("fixture", "example", false, "human-input")
            assertIs<CampusAuthUiState.Authenticated>(f.repo.authUiState.value)
            assertEquals(listOf(HttpMethod.Get, HttpMethod.Get, HttpMethod.Post), methods)
        }
    }
    @Test fun captchaCheckResponseStopsBeforePosting() = runBlocking {
        val paths = mutableListOf<String>()
        Fixture { req ->
            assertEquals(HttpMethod.Get, req.method)
            paths += req.url.encodedPath
            if (paths.size == 1) respond(form + "<script src='checkNeedCaptcha.js'></script>")
            else respond("""{"isNeed":true}""")
        }.use { f ->
            f.repo.login("fixture", "example", false, null)
            assertIs<CampusAuthUiState.CaptchaRequired>(f.repo.authUiState.value)
            assertEquals(listOf("/cas/login", "/cas/checkNeedCaptcha.htl"), paths)
        }
    }
    @Test fun serviceRedirectAfterPostUsesGet() = runBlocking {
        val methods = mutableListOf<HttpMethod>()
        Fixture { req ->
            methods += req.method
            when {
                req.method == HttpMethod.Post -> respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://portal.ujs.edu.cn/home"))
                req.url.host == "portal.ujs.edu.cn" -> respond("Portal")
                else -> respond(form)
            }
        }.use { f ->
            f.repo.login("fixture", "example", false, null)
            assertIs<CampusAuthUiState.Authenticated>(f.repo.authUiState.value)
            assertEquals(listOf(HttpMethod.Get, HttpMethod.Post, HttpMethod.Get), methods)
        }
    }
    @Test fun rejectForeignRedirectAndPostReplay() = runBlocking {
        for (status in listOf(HttpStatusCode.Found, HttpStatusCode.TemporaryRedirect)) {
            var calls = 0
            Fixture { req ->
                calls++; assertEquals("pass.ujs.edu.cn", req.url.host)
                if (req.method == HttpMethod.Get) respond(form) else respond("", status, headersOf(HttpHeaders.Location, "https://foreign.invalid/"))
            }.use { f ->
                f.repo.login("fixture", "example", false, null)
                assertIs<DomainError.ParseFailure>(assertIs<CampusAuthUiState.Error>(f.repo.authUiState.value).error)
                assertEquals(2, calls)
            }
        }
    }
    @Test fun expiredSessionDoesNotRestoreFromLocalIdAlone(): Unit = runBlocking {
        Fixture { respond(form) }.use { f ->
            f.storage.write(StorageNamespace.SCHOOL_AUTH, "sessionStudentId", "fixture")
            f.repo.restoreSession()
            assertEquals(CampusAuthSessionState.Expired, f.repo.state.value)
            assertIs<CampusAuthUiState.SignedOut>(f.repo.authUiState.value)
        }
    }
    @Test fun restoreRequiresServerConfirmationWithPersistedCookies() = runBlocking {
        var expired = false
        Fixture { respond(if (expired) form else "成功 /cas/logout") }.use { f ->
            val ns = StorageNamespace.SCHOOL_AUTH
            f.storage.write(ns, "sessionStudentId", "fixture")
            f.cookies.addCookie(Url(url), Cookie("CASTGC", "fixture", maxAge = 60, path = "/cas", secure = true))
            f.repo.restoreSession()
            assertIs<CampusAuthUiState.Authenticated>(f.repo.authUiState.value)
            expired = true
            f.repo.restoreSession()
            assertEquals(CampusAuthSessionState.Expired, f.repo.state.value)
            assertTrue(f.cookies.get(Url(url)).isEmpty())
        }
    }
    @Test fun viewModelPresetsNeverGrantSessionAndIgnoreRetries() = runBlocking {
        Fixture { throw IOException("synthetic disconnect") }.use { f ->
            val vm = CampusAuthViewModel(f.repo)
            suspend fun await(check: (CampusAuthUiState) -> Boolean) = withTimeout(5000) { vm.state.first(check) }
            for (p in CampusAuthPreset.entries) {
                vm.onEvent(CampusAuthUiEvent.DebugSetState(p))
                await { when (p) {
                    CampusAuthPreset.SIGNED_OUT -> it is CampusAuthUiState.SignedOut
                    CampusAuthPreset.SIGNING_IN -> it is CampusAuthUiState.SigningIn
                    CampusAuthPreset.CAPTCHA_REQUIRED -> it is CampusAuthUiState.CaptchaRequired
                    CampusAuthPreset.AUTHENTICATED -> it is CampusAuthUiState.Authenticated
                    CampusAuthPreset.VPN_CONFLICT -> it is CampusAuthUiState.VpnConflict
                    CampusAuthPreset.ERROR -> it is CampusAuthUiState.Error
                } }
            }
            assertEquals(CampusAuthSessionState.SignedOut, f.repo.state.value)
            vm.onEvent(CampusAuthUiEvent.SubmitLogin("fixture", "example", false, null)); await { it is CampusAuthUiState.VpnConflict }
            vm.onEvent(CampusAuthUiEvent.IgnoreVpnConflictAndRetry); await { it is CampusAuthUiState.Error }
            vm.onEvent(CampusAuthUiEvent.SignOut); await { it is CampusAuthUiState.SignedOut }
            Unit
        }
    }
}
