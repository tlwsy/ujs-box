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
    private val service = "http://ehall.ujs.edu.cn/login?service=http://ehall.ujs.edu.cn/new/index.html"
    private class Fixture(val storage: InMemorySecureStorage = InMemorySecureStorage(), handler: MockRequestHandler) : AutoCloseable {
        val cookies = SecureCookiesStorage(storage, StorageNamespace.SCHOOL_AUTH)
        val client = HttpClient(MockEngine(handler)) { followRedirects = false; install(HttpCookies) { storage = cookies } }
        val http = CampusHttpExecutor(IsolatedHttpClient(NetworkNamespace.SCHOOL_AUTH, client, cookies), object : PlatformNetworkSignalProvider {
            override fun currentSignal() = NetworkSignal(true, false, false)
        }, VpnConflictProbe(), WrdWebVpnUrlRewriter())
        val repo = DefaultCampusAuthRepository(http, cookies, storage)
        override fun close() = client.close()
    }
    @Test fun zhengfangCleartextBoundaryAndLoginLanding() = runBlocking {
        assertTrue(allowedCampusAddress("http://jwxt.ujs.edu.cn/"))
        assertTrue(allowedCampusAddress("http://jwxt.ujs.edu.cn:80/"))
        assertFalse(allowedCampusAddress("http://jwxt.ujs.edu.cn:81/"))
        assertFalse(allowedCampusAddress("http://sub.jwxt.ujs.edu.cn/"))
        val login = "http://jwxt.ujs.edu.cn/xtgl/login_slogin.html"
        Fixture { respond("login") }.use { f ->
            for (mode in CampusNetworkMode.entries) assertTrue(f.http.get(login, mode, false).requiresLogin)
        }
    }
    @Test fun sliderHandsOffWithoutRequestingOrPostingChallenge(): Unit = runBlocking {
        val html = """<input type="hidden" id="isSliderCaptcha" value="true"/>"""
        assertFalse(CasLoginFormParser.parse(html)!!.captchaRequired)
        Fixture { req -> assertEquals(HttpMethod.Get, req.method); respond(html) }.use { f ->
            f.repo.login("fixture", "example", false, null)
            val handoff = assertIs<CampusAuthUiState.WebLoginRequired>(f.repo.authUiState.value)
            assertEquals(url, handoff.loginUrl); assertFalse(handoff.viaWebVpn)
            f.repo.cancelWebLogin(); assertIs<CampusAuthUiState.SignedOut>(f.repo.authUiState.value)
        }
    }

    @Test fun webLoginValidatesBatchBeforeImportAndRequiresServerConfirmation() = runBlocking {
        val grant = SyncedWebCookie("CASTGC", "fixture", ".pass.ujs.edu.cn", "/cas", true, true)
        var requests = 0
        Fixture { req ->
            requests++
            if (requests == 1) {
                assertNull(req.headers[HttpHeaders.Cookie]); respond(form)
            } else {
                assertContains(req.headers[HttpHeaders.Cookie].orEmpty(), "CASTGC=fixture")
                respond("登录成功")
            }
        }.use { f ->
            f.cookies.addCookie(Url(url), Cookie("old", "fixture"))
            f.repo.openWebLogin("  fixture  ", true)
            val handoff = assertIs<CampusAuthUiState.WebLoginRequired>(f.repo.authUiState.value)
            assertEquals("fixture", handoff.studentId)
            assertEquals(service, Url(handoff.loginUrl).parameters["service"])
            for (invalid in listOf(grant.copy(domain = "ujs.edu.cn.foreign.invalid"), grant.copy(name = "bad name"),
                grant.copy(value = "bad;value"), grant.copy(path = "/a\nb"))) {
                f.repo.completeWebLogin("fixture", true, false, url, listOf(grant, invalid))
                assertIs<DomainError.ParseFailure>(assertIs<CampusAuthUiState.Error>(f.repo.authUiState.value).error)
                assertTrue(f.cookies.get(Url(url)).isEmpty()); assertEquals(1, requests)
            }
            f.repo.completeWebLogin("  fixture  ", true, false, url, listOf(grant))
            assertEquals("fixture", assertIs<CampusAuthUiState.Authenticated>(f.repo.authUiState.value).studentId)
            assertEquals("fixture", f.repo.savedStudentId()); assertNotNull(f.repo.cacheScope.value); assertEquals(2, requests)
        }
    }

    @Test fun serviceRedirectAndImportedCookiesSurviveRepositoryRestart() = runBlocking {
        val storage = InMemorySecureStorage()
        val landing = "http://ehall.ujs.edu.cn/new/index.html"
        var verifications = 0
        val handler: MockRequestHandler = { request ->
            if (request.url.host == "pass.ujs.edu.cn") {
                assertEquals(service, request.url.parameters["service"])
                assertContains(request.headers[HttpHeaders.Cookie].orEmpty(), "CASTGC=fixture")
                verifications++
                respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, landing))
            } else {
                assertEquals(landing, request.url.toString())
                assertNull(request.headers[HttpHeaders.Cookie])
                respond("<script src='slidercaptcha.js'></script>")
            }
        }
        Fixture(storage, handler).use { f ->
            f.repo.completeWebLogin("fixture", true, false, landing, listOf(SyncedWebCookie("CASTGC", "fixture", "pass.ujs.edu.cn", "/cas", true, true)))
            assertIs<CampusAuthUiState.Authenticated>(f.repo.authUiState.value)
        }
        Fixture(storage, handler).use { f ->
            f.repo.restoreSession()
            assertIs<CampusAuthUiState.Authenticated>(f.repo.authUiState.value)
            f.repo.signOut()
        }
        assertEquals(2, verifications)
        Fixture(storage, handler).use { f -> assertTrue(f.cookies.get(Url(url)).isEmpty()) }
    }

    @Test fun webVpnConfirmsViaServiceAcrossLongRedirectChain() = runBlocking {
        val rewriter = WrdWebVpnUrlRewriter()
        val ehall = "http://ehall.ujs.edu.cn"
        var requests = 0
        Fixture { req ->
            assertEquals("webvpn.ujs.edu.cn", req.url.host)
            val upstream = Url(assertNotNull(rewriter.restore(req.url.toString())))
            val hop = requests++
            when (hop) {
                0, 1 -> {
                    assertEquals(service, upstream.parameters["service"])
                    if (hop == 0) respond(form) else respond("", HttpStatusCode.Found,
                        headersOf(HttpHeaders.Location, rewriter.rewrite("$ehall/hop/2")))
                }
                in 2..9 -> respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location,
                    rewriter.rewrite(if (hop == 9) "$ehall/new/index.html" else "$ehall/hop/${hop + 1}")))
                else -> { assertEquals("/new/index.html", upstream.encodedPath); respond("校园门户") }
            }
        }.use { f ->
            f.repo.setNetworkMode(CampusNetworkMode.WEBVPN)
            f.repo.openWebLogin("fixture", false)
            val page = assertIs<CampusAuthUiState.WebLoginRequired>(f.repo.authUiState.value)
            assertTrue(page.viaWebVpn)
            f.repo.completeWebLogin("fixture", false, true, page.loginUrl,
                listOf(SyncedWebCookie("CASTGC", "fixture", "webvpn.ujs.edu.cn", "/", true, true)))
            assertIs<CampusAuthUiState.Authenticated>(f.repo.authUiState.value)
            assertEquals(11, requests)
        }
    }

    @Test fun sliderScriptOnPostAuthShellIsNotALoginForm() {
        val shell = "<script src='slidercaptcha.js'></script><a href='/personCenter'>安全退出</a>"
        assertNull(CasLoginFormParser.parse(shell))
        assertNotNull(CasLoginFormParser.parse("$shell<input type='password'>"))
    }

    @Test fun rejectedOrUnrecognizedPageWipesEvenCapturedGrant() = runBlocking {
        for (body in listOf(form, "unknown response", "安全退出<input type=password>")) Fixture { respond(body) }.use { f ->
            f.repo.completeWebLogin("", false, false, "", listOf(SyncedWebCookie("CASTGC", "fixture", "pass.ujs.edu.cn", "/", true, true)))
            assertIs<DomainError.AuthExpired>(assertIs<CampusAuthUiState.Error>(f.repo.authUiState.value).error)
            assertEquals(CampusAuthSessionState.SignedOut, f.repo.state.value); assertNull(f.repo.cacheScope.value)
            assertNull(f.storage.read(StorageNamespace.SCHOOL_AUTH, "sessionStudentId")); assertTrue(f.cookies.get(Url(url)).isEmpty())
            assertTrue(SecureCookiesStorage(f.storage, StorageNamespace.SCHOOL_AUTH).get(Url(url)).isEmpty())
        }
    }

    @Test fun onlyEhallCanRedirectToCleartextAndSecureCookiesStayOnTls() = runBlocking {
        val tls = "https://ehall.ujs.edu.cn/"
        val plain = "http://ehall.ujs.edu.cn/"
        Fixture { req -> if (req.url.protocol == URLProtocol.HTTPS) respond("", HttpStatusCode.MovedPermanently, headersOf(HttpHeaders.Location, plain))
            else { assertFalse(req.headers[HttpHeaders.Cookie].orEmpty().contains("secret")); respond("ehall") }
        }.use { f ->
            val client = DefaultCampusSessionClient(f.http, f.cookies, f.repo, WrdWebVpnUrlRewriter())
            f.cookies.addCookie(Url(tls), Cookie("secret", "fixture", secure = true, path = "/"))
            f.cookies.addCookie(Url(tls), Cookie("ordinary", "fixture", path = "/"))
            assertEquals(plain, client.get(tls).finalUrl)
            assertEquals(listOf("ordinary"), client.exportCookiesForUrl(plain).map { it.name })
            assertEquals("http://ehall.ujs.edu.cn:80/", client.resolveTargetUrl("http://ehall.ujs.edu.cn:80/"))
            for (invalid in listOf("http://pass.ujs.edu.cn/", "http://foreign.invalid/", "http://ehall.ujs.edu.cn:81/", "http://webvpn.ujs.edu.cn/")) {
                assertFailsWith<IllegalArgumentException> { client.get(invalid) }
            }
        }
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
            assertIs<CampusAuthUiState.WebLoginRequired>(f.repo.authUiState.value)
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
                    CampusAuthPreset.WEB_LOGIN_REQUIRED -> it is CampusAuthUiState.WebLoginRequired
                    CampusAuthPreset.AUTHENTICATED -> it is CampusAuthUiState.Authenticated
                    CampusAuthPreset.VPN_CONFLICT -> it is CampusAuthUiState.VpnConflict
                    CampusAuthPreset.ERROR -> it is CampusAuthUiState.Error
                } }
            }
            assertEquals(CampusAuthSessionState.SignedOut, f.repo.state.value)
            vm.onEvent(CampusAuthUiEvent.SubmitLogin("fixture", "example", false, null)); await { it is CampusAuthUiState.VpnConflict }
            vm.onEvent(CampusAuthUiEvent.IgnoreVpnConflictAndRetry); await { it is CampusAuthUiState.Error }
            vm.onEvent(CampusAuthUiEvent.SignOut); await { it is CampusAuthUiState.SignedOut }
            vm.onEvent(CampusAuthUiEvent.OpenWebLogin("", false)); await { it is CampusAuthUiState.VpnConflict }
            vm.onEvent(CampusAuthUiEvent.IgnoreVpnConflictAndRetry); await { it is CampusAuthUiState.Error }
            Unit
        }
    }
}
