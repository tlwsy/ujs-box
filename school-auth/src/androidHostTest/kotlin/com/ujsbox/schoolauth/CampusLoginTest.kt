package com.ujsbox.schoolauth

import com.ujsbox.core.common.DiagnosticLogStore
import com.ujsbox.core.common.DomainError
import com.ujsbox.core.network.*
import com.ujsbox.core.storage.*
import io.ktor.client.*
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.cookies.*
import io.ktor.client.request.*
import io.ktor.http.*
import java.io.IOException
import java.util.Base64
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlin.test.*

class CampusLoginTest {
    private val form = """<form><input name='execution' value='fixture-step'><input id='pwdEncryptSalt' value='0123456789abcdef'></form>"""
    private val url = "https://pass.ujs.edu.cn/cas/login"
    private val service = "http://ehall.ujs.edu.cn/login?service=http://ehall.ujs.edu.cn/new/index.html"
    private val gateway = "https://webvpn.ujs.edu.cn"
    private val gatewayEntry = "$gateway/login?cas_login=true"
    private val gatewayCookie = SyncedWebCookie("wengine_vpn_ticketwebvpn_ujs_edu_cn", "fixture", "webvpn.ujs.edu.cn", "/", true, true)
    private class Fixture(val storage: InMemorySecureStorage = InMemorySecureStorage(), handler: MockRequestHandler) : AutoCloseable {
        var nowMillis = System.currentTimeMillis()
        val cookies = SecureCookiesStorage(storage, StorageNamespace.SCHOOL_AUTH, clockMillis = { nowMillis })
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
    @Test fun interactiveSliderFallsBackToWebWhenImagesAreUnavailable(): Unit = runBlocking {
        val html = """<input type="hidden" id="isSliderCaptcha" value="true"/>"""
        assertFalse(CasLoginFormParser.parse(html)!!.captchaRequired)
        Fixture { req -> assertEquals(HttpMethod.Get, req.method); respond(html) }.use { f ->
            f.repo.sliderCaptchaSolver = CampusSliderChallengeSolver { _, _ -> error("Manual login must wait for a gesture") }
            f.repo.login("fixture", "example", false, null)
            val handoff = assertIs<CampusAuthUiState.WebLoginRequired>(f.repo.authUiState.value)
            assertEquals(url, handoff.loginUrl); assertFalse(handoff.viaWebVpn)
            f.repo.cancelWebLogin(); assertIs<CampusAuthUiState.SignedOut>(f.repo.authUiState.value)
        }
    }

    @Test fun sliderSolverUsesScopedSessionRefreshesOnceAndSupportsWebVpn() = runBlocking {
        val rewriter = WrdWebVpnUrlRewriter()
        val backgroundBytes = "fixture-background-image-data-at-least-32-bytes".encodeToByteArray()
        val pieceBytes = "fixture-piece-image-data-at-least-32-bytes".encodeToByteArray()
        for (vpn in listOf(false, true)) {
            var challenges = 0
            var verifications = 0
            Fixture { req ->
                assertEquals(HttpMethod.Get, req.method)
                assertEquals(if (vpn) "webvpn.ujs.edu.cn" else "pass.ujs.edu.cn", req.url.host)
                when (Url(rewriter.restore(req.url.toString()) ?: req.url.toString()).encodedPath) {
                    "/cas/sliderCaptcha.do" -> {
                        challenges++
                        val big = Base64.getEncoder().encodeToString(backgroundBytes)
                        val small = Base64.getEncoder().encodeToString(pieceBytes)
                        respond("""{"bigImage":"$big","smallImage":"$small"}""")
                    }
                    "/cas/verifySliderImageCode.do" -> {
                        verifications++
                        assertEquals("280", req.url.parameters["canvasLength"])
                        assertEquals("50", req.url.parameters["moveLength"])
                        if (verifications == 1) respond("""{"code":1}""")
                        else respond("""{"code":0,"sign":"fixture-signature"}""")
                    }
                    else -> error("Unexpected slider endpoint")
                }
            }.use { f ->
                val solver = CampusSliderCaptchaSolver(f.http) { bytes ->
                    decodeFixture(bytes, backgroundBytes, pieceBytes)
                }
                val finalUrl = if (vpn) rewriter.rewrite(url) else url
                assertEquals("fixture-signature", solver.solve(CampusResponse(200, finalUrl, "", vpn), false))
                assertEquals(2, challenges)
                assertEquals(2, verifications)
            }
        }
    }

    private fun decodeFixture(bytes: ByteArray, backgroundBytes: ByteArray, pieceBytes: ByteArray): CampusSliderImage? =
        when {
            bytes.contentEquals(backgroundBytes) -> {
                val pixels = IntArray(500 * 332) { 0xff808080.toInt() }
                for (y in 100..200) for (x in 10..82) {
                    val edge = x == 10 || x == 82 || y == 100 || y == 200
                    pixels[y * 500 + 263 + x] = 0xff808080.toInt()
                    pixels[y * 500 + x] = if (edge) 0xffffffff.toInt() else 0xff202020.toInt()
                }
                CampusSliderImage(500, 332, pixels)
            }
            bytes.contentEquals(pieceBytes) -> {
                val pixels = IntArray(93 * 332)
                for (y in 100..200) for (x in 10..82) pixels[y * 93 + x] = 0xff808080.toInt()
                CampusSliderImage(93, 332, pixels)
            }
            else -> null
        }

    @Test fun sliderSolverRejectsMalformedChallengeWithoutVerification() = runBlocking {
        var requests = 0
        Fixture { req ->
            requests++
            assertEquals("/cas/sliderCaptcha.do", req.url.encodedPath)
            respond("{not-json")
        }.use { f ->
            val solver = CampusSliderCaptchaSolver(f.http) { _ -> error("Malformed data reached decoder") }
            assertNull(solver.solve(CampusResponse(200, url, "", false), false))
            assertEquals(1, requests)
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

    @Test fun webLoginPreflightUsesGatewayCasServiceOnlyOnActualVpnRoute() = runBlocking {
        val cas = WrdWebVpnUrlRewriter().rewrite("$url?service=" + gatewayEntry.encodeURLParameter())
        for (mode in CampusNetworkMode.entries) {
            val viaVpn = mode != CampusNetworkMode.CAMPUS_DIRECT
            val requests = mutableListOf<String>()
            Fixture { req ->
                requests += req.url.toString()
                assertEquals(HttpMethod.Get, req.method)
                when {
                    req.url.host == "pass.ujs.edu.cn" -> {
                        assertEquals(service, req.url.parameters["service"])
                        if (mode == CampusNetworkMode.AUTO) throw IOException("synthetic disconnect")
                        respond(form)
                    }
                    req.url.toString() == gatewayEntry -> respond("", HttpStatusCode.Found,
                        headersOf(HttpHeaders.Location, cas.removePrefix(gateway)))
                    else -> {
                        assertEquals(gatewayEntry, req.url.parameters["service"])
                        respond(form)
                    }
                }
            }.use { f ->
                f.repo.setNetworkMode(mode)
                f.repo.openWebLogin("fixture", false)
                val page = assertIs<CampusAuthUiState.WebLoginRequired>(f.repo.authUiState.value)
                assertEquals(mode, page.networkMode)
                assertEquals(viaVpn, page.viaWebVpn)
                if (viaVpn) {
                    assertEquals(gatewayEntry, page.loginUrl)
                    assertEquals(listOf(gatewayEntry, cas), requests.takeLast(2))
                    assertEquals(if (mode == CampusNetworkMode.AUTO) 3 else 2, requests.size)
                } else assertEquals(requests.single(), page.loginUrl)
            }
        }
    }

    @Test fun webVpnPreflightRejectsCasWithTheWrongService(): Unit = runBlocking {
        val wrongCas = WrdWebVpnUrlRewriter().rewrite("$url?service=" + service.encodeURLParameter())
        Fixture { req ->
            if (req.url.toString() == gatewayEntry) respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, wrongCas))
            else respond(form)
        }.use { f ->
            f.repo.setNetworkMode(CampusNetworkMode.WEBVPN)
            f.repo.openWebLogin("", false)
            assertIs<DomainError.ParseFailure>(assertIs<CampusAuthUiState.Error>(f.repo.authUiState.value).error)
        }
    }

    @Test fun webVpnSliderFallsBackAtGatewayWithoutPostingPassword() = runBlocking {
        val gatewayCas = WrdWebVpnUrlRewriter().rewrite("$url?service=" + gatewayEntry.encodeURLParameter())
        Fixture { req ->
            assertEquals(HttpMethod.Get, req.method)
            when (req.url.toString()) {
                gatewayEntry -> respondRedirect(gatewayCas)
                gatewayCas -> respond(form + """<input type="hidden" id="isSliderCaptcha" value="true"/>""")
                WrdWebVpnUrlRewriter().rewrite("https://pass.ujs.edu.cn/cas/sliderCaptcha.do") ->
                    respond("unavailable", HttpStatusCode.ServiceUnavailable)
                else -> error("Unexpected request during browser handoff")
            }
        }.use { f ->
            f.repo.setNetworkMode(CampusNetworkMode.WEBVPN)
            f.repo.login("fixture", "example", false, null)
            val page = assertIs<CampusAuthUiState.WebLoginRequired>(f.repo.authUiState.value)
            assertTrue(page.viaWebVpn)
            assertEquals(gatewayEntry, page.loginUrl)
            assertNull(f.repo.autoLoginStatus.value.pendingCredentialSave)
        }
    }

    @Test fun passwordPreflightRejectsUnexpectedDirectAndGatewayServicesWithoutPosting() = runBlocking {
        val wrd = WrdWebVpnUrlRewriter()
        val gatewayService = gatewayEntry.encodeURLParameter()
        for ((entry, target) in listOf(
            url to "$url?service=$gatewayService",
            gatewayEntry to wrd.rewrite(url),
            gatewayEntry to wrd.rewrite("$url?service=" + service.encodeURLParameter()),
            gatewayEntry to wrd.rewrite("$url?service=$gatewayService&service=$gatewayService"),
        )) {
            Fixture { req ->
                assertEquals(HttpMethod.Get, req.method)
                when (req.url.toString()) {
                    entry -> respondRedirect(target)
                    target -> respond(form)
                    else -> error("Unexpected preflight route")
                }
            }.use { f ->
                f.repo.setNetworkMode(if (entry == url) CampusNetworkMode.CAMPUS_DIRECT else CampusNetworkMode.WEBVPN)
                f.repo.login("fixture", "example", false, null)
                assertIs<DomainError.ParseFailure>(assertIs<CampusAuthUiState.Error>(f.repo.authUiState.value).error)
                assertNull(f.repo.autoLoginStatus.value.pendingCredentialSave)
            }
        }
    }

    @Test fun webVpnConfirmsViaServiceAcrossLongRedirectChain() = runBlocking {
        val rewriter = WrdWebVpnUrlRewriter()
        val ehall = "http://ehall.ujs.edu.cn"
        val casPath = Url(rewriter.rewrite(url)).encodedPath.substringBeforeLast('/')
        var requests = 0
        Fixture { req ->
            assertEquals("webvpn.ujs.edu.cn", req.url.host)
            val upstream = Url(assertNotNull(rewriter.restore(req.url.toString())))
            val cookies = req.headers[HttpHeaders.Cookie].orEmpty()
            assertContains(cookies, "${gatewayCookie.name}=fixture")
            assertEquals(upstream.host == "pass.ujs.edu.cn", "CASTGC=fixture" in cookies)
            val hop = ++requests
            when (hop) {
                1 -> {
                    assertEquals(service, upstream.parameters["service"])
                    respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, rewriter.rewrite("$ehall/hop/2")))
                }
                in 2..9 -> respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location,
                    rewriter.rewrite(if (hop == 9) "$ehall/new/index.html" else "$ehall/hop/${hop + 1}")))
                else -> { assertEquals("/new/index.html", upstream.encodedPath); respond("校园门户") }
            }
        }.use { f ->
            f.repo.setNetworkMode(CampusNetworkMode.WEBVPN)
            f.repo.completeWebLogin("fixture", false, true, "$gateway/",
                listOf(gatewayCookie, gatewayCookie.copy(name = "CASTGC", path = casPath)))
            assertIs<CampusAuthUiState.Authenticated>(f.repo.authUiState.value)
            assertEquals(10, requests)
        }
    }

    @Test fun interactiveGatewayExceptionsNeverAuthorizeCampusRequests() = runBlocking {
        val wrd = WrdWebVpnUrlRewriter()
        Fixture { error("invalid landing or API target reached the network") }.use { f ->
            val client: CampusSessionClient = DefaultCampusSessionClient(f.http, f.cookies, f.repo, wrd)
            for (direct in listOf(url, "http://ehall.ujs.edu.cn/", "http://jwxt.ujs.edu.cn/", "http://mailqzj.ujs.edu.cn/")) {
                assertTrue(client.isAllowedWebLoginUrl(direct, false))
                assertFalse(client.isAllowedWebLoginUrl(direct, true))
                assertTrue(client.isAllowedWebLoginUrl(wrd.rewrite(direct), true))
            }
            for (candidate in listOf(
                "$gateway/",
                "$gateway/#/home",
                "$gateway/m/portal",
                "$gateway/m/portal/",
                "$gateway/portal",
                "$gateway/login",
                gatewayEntry,
                "$gatewayEntry&ticket=ST-1",
                "$gateway/login?ticket=ST-1&cas_login=true",
                "$gateway/wengine-vpn-token-login?token=11111111-2222-3333-4444-555555555555",
                "$gateway/wengine-vpn-token-login?token=eyJ0eXAiOiJKV1Qi.abc_123-xyz",
                "$gateway:443/wengine-vpn-token-login?token=abc_123&",
            )) {
                assertTrue(client.isAllowedWebLoginUrl(candidate, true))
                assertFalse(client.isAllowedWebLoginUrl(candidate, false))
                assertNull(client.unwrapWebVpnLoginCallbackUrl(candidate, true))
                assertFailsWith<IllegalArgumentException> { client.resolveTargetUrl(candidate) }
                assertFailsWith<IllegalArgumentException> { client.get(candidate) }
                f.repo.completeWebLogin("", false, false, candidate, listOf(gatewayCookie))
                assertIs<DomainError.ParseFailure>(assertIs<CampusAuthUiState.Error>(f.repo.authUiState.value).error)
            }
            val encGateway = "77726476706e69737468656265737421e7f2438a373e2645741bc7a99c406d3610"
            for (directCallback in listOf(
                "$gatewayEntry&ticket=ST-1",
                "$gateway/login?ticket=ST-1&cas_login=true",
                "$gateway/wengine-vpn-token-login?token=11111111-2222-3333-4444-555555555555",
            )) {
                val wrappedCallback = "$gateway/https/$encGateway${directCallback.removePrefix(gateway)}"
                assertTrue(client.isAllowedWebLoginUrl(wrappedCallback, true))
                assertFalse(client.isAllowedWebLoginUrl(wrappedCallback, false))
                assertEquals(directCallback, client.unwrapWebVpnLoginCallbackUrl(wrappedCallback, true))
                assertNull(client.unwrapWebVpnLoginCallbackUrl(wrappedCallback, false))
                assertFailsWith<IllegalArgumentException> { client.resolveTargetUrl(wrappedCallback) }
                assertFailsWith<IllegalArgumentException> { client.get(wrappedCallback) }
            }
            for (invalidWrapped in listOf(
                "$gateway/https/$encGateway/",
                "$gateway/https/$encGateway/login",
                "$gateway/https/$encGateway/login?cas_login=true",
                "$gateway/https/$encGateway/login?cas_login=true&ticket=",
                "$gateway/https/$encGateway/login?cas_login=true&ticket=ST-1&ticket=ST-2",
                "$gateway/https/$encGateway/login?redirect=https://graph.qq.com/",
                "$gateway/https/$encGateway/arbitrary",
                "$gateway/https/$encGateway/..%2flogin?cas_login=true&ticket=ST-1",
            )) {
                assertFalse(client.isAllowedWebLoginUrl(invalidWrapped, true), invalidWrapped)
                assertNull(client.unwrapWebVpnLoginCallbackUrl(invalidWrapped, true), invalidWrapped)
            }
            for (invalid in listOf("http://webvpn.ujs.edu.cn/login", "https://graph.qq.com/", "javascript:alert(1)",
                "about:blank", "$gateway/..%2flogin", "$gateway/arbitrary", "$gateway:444/login", "$gateway@other.invalid/login",
                "$gateway/login/", "$gateway/login#fragment", "$gateway/login?redirect=https://graph.qq.com/",
                "$gateway/wengine-vpn-auth-login?token=abc",
                "$gateway/wengine-vpn-token-login", "$gateway/wengine-vpn-token-login?token=",
                "$gateway/wengine-vpn-token-login?token=a&token=b",
                "$gateway/wengine-vpn-token-login?token=abc&redirect=https://graph.qq.com/",
                "$gateway/wengine-vpn-token-login?token=abc%0a", "$gateway/wengine-vpn-token-login?token=abc#frag",
                "$gatewayEntry&ticket=", "$gatewayEntry&ticket=ST-1&ticket=ST-2", "$gatewayEntry&ticket=ST-1%0a",
                wrd.rewrite("https://graph.qq.com/"), wrd.rewrite("$url/..%2flogin"), "$gateway/https/bad/cas/login")) {
                for (vpn in listOf(false, true)) assertFalse(client.isAllowedWebLoginUrl(invalid, vpn), invalid)
                f.repo.completeWebLogin("", false, true, invalid, listOf(gatewayCookie))
                assertIs<DomainError.ParseFailure>(assertIs<CampusAuthUiState.Error>(f.repo.authUiState.value).error)
            }
            assertTrue(f.cookies.get(Url(gateway)).isEmpty())
        }
    }

    @Test fun blockedWebLoginDiagnosticsSanitizeSecretsAndClassifyCombinedLogin() {
        val wrd = WrdWebVpnUrlRewriter()
        val store = DiagnosticLogStore()
        val secretTicket = "ST-secret-fixture-99887766"
        val secretUser = "2026998877"
        val secretPwd = "FixtureSecretPass99"

        val gatewayBlocked = "https://webvpn.ujs.edu.cn/portal/step;jsessionid=SECRET_SESS_01" +
            "?cas_login=true&ticket=$secretTicket&username=$secretUser&password=$secretPwd&ticket=ST-dup"
        val line = CampusWebLoginDiagnostics.recordBlockedNavigation(
            diagnostics = store,
            platform = "iOS",
            viaWebVpn = true,
            frameKind = WebLoginFrameKind.MAIN_FRAME,
            method = "GET",
            phase = WebLoginNavigationPhase.POST_LOGIN_CALLBACK,
            rawUrl = gatewayBlocked,
            callbackSource = "action",
        )
        val banner = CampusWebLoginDiagnostics.formatBlockedBannerDetail(
            frameKind = WebLoginFrameKind.MAIN_FRAME,
            method = "GET",
            phase = WebLoginNavigationPhase.POST_LOGIN_CALLBACK,
            rawUrl = gatewayBlocked,
        )
        val exported = store.exportText()
        assertFalse(exported.contains("[REDACTED]"), exported)
        assertContains(exported, "platform=iOS")
        assertContains(exported, "channel=WEBVPN")
        assertContains(exported, "phase=post_login_callback")
        assertContains(exported, "frame=MAIN_FRAME")
        assertContains(exported, "method=GET")
        assertContains(exported, "scheme=https")
        assertContains(exported, "host=webvpn.ujs.edu.cn")
        assertContains(exported, "path=/portal/step;[m]")
        assertContains(exported, "keys=cas_login,grant_key*2,acct_key,cred_key")
        assertContains(banner, "主框架 GET")
        assertContains(banner, "登录后回调")
        assertContains(banner, "https://webvpn.ujs.edu.cn/portal/step;[m]")
        for (secret in listOf(secretTicket, secretUser, secretPwd, "SECRET_SESS_01", "ST-dup")) {
            assertFalse(line.contains(secret), secret)
            assertFalse(exported.contains(secret), secret)
            assertFalse(banner.contains(secret), secret)
        }

        val qqDirect = "https://graph.qq.com/oauth2.0/authorize?client_id=123456&redirect_uri=https://pass.ujs.edu.cn/cas/login"
        val qqRewritten = wrd.rewrite(qqDirect)
        assertEquals(WebLoginBlockCategory.EXTERNAL_COMBINED_LOGIN, CampusWebLoginDiagnostics.classifyBlockedNavigation(qqDirect))
        assertEquals(WebLoginBlockCategory.EXTERNAL_COMBINED_LOGIN, CampusWebLoginDiagnostics.classifyBlockedNavigation(qqRewritten))
        assertContains(CampusWebLoginDiagnostics.blockedUserNotice(qqDirect), "QQ")
        assertContains(CampusWebLoginDiagnostics.blockedUserNotice(qqRewritten), "QQ")
        val rewrittenRecord = CampusWebLoginDiagnostics.recordBlockedNavigation(
            diagnostics = store,
            platform = "iOS",
            viaWebVpn = true,
            frameKind = WebLoginFrameKind.NEW_WINDOW,
            method = "GET",
            phase = WebLoginNavigationPhase.SLIDER_CAPTCHA,
            rawUrl = qqRewritten,
            callbackSource = "create_webview",
        )
        assertContains(rewrittenRecord, "frame=NEW_WINDOW")
        assertContains(rewrittenRecord, "path=/https/<enc_ext:graph.qq.com>/oauth2.0/authorize")
        assertContains(rewrittenRecord, "cat=EXTERNAL_COMBINED_LOGIN")
        assertFalse(store.exportText().contains("[REDACTED]"))
    }

    @Test fun ordinaryWebVpnRequestsCannotFollowGatewayLoginRedirects(): Unit = runBlocking {
        val wrd = WrdWebVpnUrlRewriter()
        Fixture { req ->
            assertEquals(wrd.rewrite(url), req.url.toString())
            respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "/login"))
        }.use { f ->
            f.repo.setNetworkMode(CampusNetworkMode.WEBVPN)
            val client = DefaultCampusSessionClient(f.http, f.cookies, f.repo, wrd)
            assertFailsWith<IllegalArgumentException> { client.get(url) }
            assertIs<DomainError.ParseFailure>(assertFailsWith<CampusFailure> {
                f.http.get(url, CampusNetworkMode.WEBVPN, false)
            }.error)
        }
    }

    @Test fun gatewayRedirectsCannotProveLoginOrLeaveAllowedPaths() = runBlocking {
        for (path in listOf("/login", "/", "/arbitrary")) {
            var requests = 0
            Fixture { req ->
                if (++requests == 1) respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, path))
                else {
                    assertEquals(path, req.url.encodedPath)
                    assertNull(req.url.parameters["service"])
                    respond("登录成功 /cas/logout")
                }
            }.use { f ->
                f.repo.completeWebLogin("", false, true, "$gatewayEntry&ticket=ST-1", listOf(gatewayCookie))
                val error = assertIs<CampusAuthUiState.Error>(f.repo.authUiState.value).error
                if (path == "/arbitrary") {
                    assertIs<DomainError.ParseFailure>(error)
                    assertEquals(1, requests)
                } else {
                    assertIs<DomainError.AuthExpired>(error)
                    assertEquals(2, requests)
                }
                assertEquals(CampusAuthSessionState.SignedOut, f.repo.state.value)
                assertTrue(f.cookies.get(Url(gateway)).isEmpty())
            }
        }
    }

    @Test fun autoRestoresGatewayOnlyLoginAndUsesItForCampusRequests() = runBlocking {
        val storage = InMemorySecureStorage()
        val rewriter = WrdWebVpnUrlRewriter()
        val target = "http://jwxt.ujs.edu.cn/sso/jziotlogin"
        val paths = mutableListOf<String>()
        val handler: MockRequestHandler = { req ->
            assertEquals("webvpn.ujs.edu.cn", req.url.host)
            val upstream = Url(assertNotNull(rewriter.restore(req.url.toString())))
            paths += upstream.encodedPath
            respond(if (upstream.host == "pass.ujs.edu.cn") "成功 /cas/logout" else "ok")
        }
        Fixture(storage, handler).use { f ->
            f.repo.completeWebLogin("fixture", true, true, rewriter.rewrite(url),
                listOf(SyncedWebCookie("gateway", "fixture", "webvpn.ujs.edu.cn", "/", true, true)))
            assertEquals(CampusAuthSessionState.Authenticated, f.repo.state.value)
        }
        Fixture(storage, handler).use { f ->
            f.repo.restoreSession()
            assertEquals(CampusAuthSessionState.Authenticated, f.repo.state.value)
            assertEquals(CampusNetworkMode.AUTO, f.repo.networkMode.value)
            val session = DefaultCampusSessionClient(f.http, f.cookies, f.repo, rewriter)
            assertEquals(rewriter.rewrite(target), session.resolveTargetUrl(target))
            assertTrue(session.get(target).viaWebVpn)
            f.repo.signOut()
            assertEquals(target, session.resolveTargetUrl(target))
        }
        assertEquals(listOf("/cas/login", "/cas/login", "/sso/jziotlogin"), paths)
    }

    @Test fun ambiguousRestoreDoesNotDestroyTheLoginButCasRejectionDoes() = runBlocking {
        var response = 0
        Fixture {
            when (response++) {
                0, 3 -> respond("成功 /cas/logout")
                1 -> respond("临时维护中")
                2 -> respond(form, HttpStatusCode.ServiceUnavailable)
                else -> respond("", HttpStatusCode.Unauthorized)
            }
        }.use { f ->
            f.repo.completeWebLogin("fixture", true, false, url, listOf(SyncedWebCookie("CASTGC", "fixture", "pass.ujs.edu.cn", "/cas", true, true)))
            val scope = assertNotNull(f.repo.cacheScope.value)
            f.repo.restoreSession()
            assertIs<DomainError.ParseFailure>(assertIs<CampusAuthUiState.Error>(f.repo.authUiState.value).error)
            f.repo.restoreSession()
            assertIs<DomainError.HttpFailure>(assertIs<CampusAuthUiState.Error>(f.repo.authUiState.value).error)
            assertTrue(f.cookies.get(Url(url)).isNotEmpty())
            f.repo.restoreSession()
            assertIs<CampusAuthUiState.Authenticated>(f.repo.authUiState.value)
            assertEquals(scope, f.repo.cacheScope.value)
            f.repo.restoreSession()
            assertEquals(CampusAuthSessionState.Expired, f.repo.state.value)
            assertEquals(scope, f.repo.cacheScope.value)
            assertTrue(f.cookies.get(Url(url)).isEmpty())
            assertEquals("fixture", f.repo.savedStudentId())
        }
    }

    @Test fun profileSurvivesExpiryAndAnonymousWebLoginButRotatesForDifferentOwner() = runBlocking {
        val ns = StorageNamespace.SCHOOL_AUTH
        var expired = false
        Fixture { if (expired) respond("", HttpStatusCode.Unauthorized) else respond("登录成功") }.use { f ->
            suspend fun signIn(id: String): String {
                f.repo.completeWebLogin(id, false, false, url,
                    listOf(SyncedWebCookie("CASTGC", "fixture", "pass.ujs.edu.cn", "/cas", true, true)))
                assertEquals(CampusAuthSessionState.Authenticated, f.repo.state.value)
                return assertNotNull(f.repo.cacheScope.value)
            }
            val scope = signIn("fixture-a")
            for (next in listOf("fixture-a", "", "校内已认证账号")) {
                val generation = assertNotNull(f.repo.privateCacheScope.value)
                expired = true
                assertIs<DomainError.AuthExpired>(assertFailsWith<CampusFailure> {
                    f.repo.revalidateSession(scope, CampusNetworkMode.AUTO, false)
                }.error)
                assertEquals(CampusAuthSessionState.Expired, f.repo.state.value)
                assertTrue(f.cookies.get(Url(url)).isEmpty())
                assertNull(f.storage.read(ns, "sessionStudentId"))
                assertEquals(scope, f.storage.read(ns, "academicCacheScope"))
                assertIs<DomainError.AuthExpired>(assertFailsWith<CampusFailure> {
                    f.repo.revalidateSession(scope, CampusNetworkMode.AUTO, false)
                }.error)
                expired = false
                assertEquals(scope, signIn(next))
                assertNotEquals(generation, assertNotNull(f.repo.privateCacheScope.value))
                assertEquals("fixture-a", f.storage.read(ns, "lastScopeStudentId"))
            }
            assertNotEquals(scope, signIn("fixture-b"))
            assertEquals("fixture-b", f.storage.read(ns, "lastScopeStudentId"))
            f.repo.signOut()
            assertNull(f.repo.cacheScope.value)
            assertNull(f.storage.read(ns, "academicCacheScope"))
            assertNull(f.repo.privateCacheScope.value)
            assertNull(f.storage.read(ns, "privateCacheScope"))
            assertNull(f.storage.read(ns, "lastScopeStudentId"))
            assertNotEquals(scope, signIn("fixture-a"))
        }
    }

    @Test fun cancelledOrRejectedWebLoginRetainsPreviousProfile() = runBlocking {
        var showForm = false
        Fixture { respond(if (showForm) form else "登录成功") }.use { f ->
            val imported = listOf(SyncedWebCookie("CASTGC", "fixture", "pass.ujs.edu.cn", "/cas", true, true))
            f.repo.completeWebLogin("fixture-a", false, false, url, imported)
            val scope = assertNotNull(f.repo.cacheScope.value)
            showForm = true
            f.repo.openWebLogin("", false, false)
            assertIs<CampusAuthUiState.WebLoginRequired>(f.repo.authUiState.value)
            assertEquals(scope, f.repo.cacheScope.value)
            f.repo.cancelWebLogin()
            assertEquals(CampusAuthSessionState.SignedOut, f.repo.state.value)
            assertEquals(scope, f.repo.cacheScope.value)
            f.repo.completeWebLogin("fixture-b", false, false, url, imported)
            assertIs<CampusAuthUiState.Error>(f.repo.authUiState.value)
            assertEquals(scope, f.repo.cacheScope.value)
            assertTrue(f.cookies.get(Url(url)).isEmpty())
            assertEquals("fixture-a", f.storage.read(StorageNamespace.SCHOOL_AUTH, "lastScopeStudentId"))
        }
    }

    @Test fun manualSwitchToUnusedRouteKeepsScopeWithoutDeletingTheOtherLogin() = runBlocking {
        var checks = 0
        Fixture { req ->
            assertEquals("pass.ujs.edu.cn", req.url.host)
            checks++
            respond("登录成功")
        }.use { f ->
            f.repo.completeWebLogin("fixture", true, false, url, listOf(SyncedWebCookie("CASTGC", "fixture", "pass.ujs.edu.cn", "/cas", true, true)))
            val scope = assertNotNull(f.repo.cacheScope.value)
            f.repo.setNetworkMode(CampusNetworkMode.WEBVPN)
            assertEquals(CampusAuthSessionState.SignedOut, f.repo.state.value)
            assertEquals(scope, f.repo.cacheScope.value)
            assertEquals(1, checks)
            f.repo.cancelWebLogin()
            assertEquals("fixture", f.cookies.get(Url(url)).single().value)
            f.repo.setNetworkMode(CampusNetworkMode.AUTO)
            assertEquals(2, checks)
            assertEquals(scope, f.repo.cacheScope.value)
            assertEquals(CampusAuthSessionState.Authenticated, f.repo.state.value)
        }
    }

    @Test fun anUnreachableRouteCannotBeRevokedByADifferentLoginPage() = runBlocking {
        var gatewayValid = false
        Fixture { req ->
            if (req.url.host == "pass.ujs.edu.cn") throw IOException("synthetic disconnect")
            respond(if (gatewayValid) "登录成功" else form)
        }.use { f ->
            f.storage.write(StorageNamespace.SCHOOL_AUTH, "sessionStudentId", "fixture")
            f.cookies.addCookie(Url(url), Cookie("CASTGC", "fixture", path = "/cas", secure = true))
            f.cookies.addCookie(Url("https://webvpn.ujs.edu.cn/"), Cookie("gateway", "fixture", path = "/", secure = true))
            f.repo.restoreSession()
            assertIs<CampusAuthUiState.VpnConflict>(f.repo.authUiState.value)
            assertTrue(f.cookies.get(Url(url)).isNotEmpty())
            gatewayValid = true
            f.repo.restoreSession()
            assertEquals(CampusAuthSessionState.Authenticated, f.repo.state.value)
            assertEquals(CampusNetworkMode.WEBVPN, f.repo.sessionRoute)
        }
    }

    @Test fun concurrentRevalidationSharesOneCheckAndRejectsStaleContexts() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var checks = 0
        Fixture {
            if (++checks == 2) {
                started.complete(Unit)
                release.await()
            }
            respond("成功 /cas/logout")
        }.use { f ->
            f.repo.completeWebLogin("fixture", true, false, url, listOf(SyncedWebCookie("CASTGC", "fixture", "pass.ujs.edu.cn", "/cas", true, true)))
            val scope = assertNotNull(f.repo.cacheScope.value)
            val mode = f.repo.networkMode.value
            withTimeout(5000) {
                val first = async { f.repo.revalidateSession(scope, mode, false) }
                started.await()
                val second = async(start = CoroutineStart.UNDISPATCHED) { f.repo.revalidateSession(scope, mode, false) }
                release.complete(Unit)
                first.await(); second.await()
            }
            assertIs<DomainError.AuthExpired>(assertFailsWith<CampusFailure> { f.repo.revalidateSession("stale", mode, false) }.error)
            assertIs<DomainError.AuthExpired>(assertFailsWith<CampusFailure> { f.repo.revalidateSession(scope, CampusNetworkMode.WEBVPN, false) }.error)
            f.repo.signOut()
            assertIs<DomainError.AuthExpired>(assertFailsWith<CampusFailure> { f.repo.revalidateSession(scope, mode, false) }.error)
            assertEquals(2, checks)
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
            val scope = assertNotNull(f.repo.cacheScope.value)
            f.cookies.clear()
            f.repo.restoreSession()
            assertEquals(CampusAuthSessionState.Expired, f.repo.state.value)
            f.repo.login("fixture-id", "fixture-password", true, null)
            assertEquals(CampusAuthSessionState.Authenticated, f.repo.state.value)
            assertEquals(scope, f.repo.cacheScope.value)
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
        val gatewayCas = WrdWebVpnUrlRewriter().rewrite("$url?service=" + gatewayEntry.encodeURLParameter())
        val methods = mutableListOf<HttpMethod>()
        Fixture { req ->
            assertEquals("webvpn.ujs.edu.cn", req.url.host)
            methods += req.method
            when {
                req.url.toString() == gatewayEntry -> respondRedirect(gatewayCas)
                req.url.encodedPath.endsWith("/picture") -> {
                    assertTrue(req.headers[HttpHeaders.Cookie].orEmpty().contains("challenge=fixture"))
                    respond(byteArrayOf(1, 2, 3), headers = headersOf(HttpHeaders.ContentType, "image/png"))
                }
                req.url.toString() != gatewayCas -> {
                    assertEquals(HttpMethod.Get, req.method)
                    assertEquals(service, req.url.parameters["service"])
                    assertContains(req.headers[HttpHeaders.Cookie].orEmpty(), "gateway=fixture")
                    respond("登录成功")
                }
                req.method == HttpMethod.Get -> respond(form + "<img id='captchaImg' src='picture'>",
                    headers = headersOf(HttpHeaders.SetCookie, "challenge=fixture; Path=/; Secure"))
                else -> {
                    assertContains(req.headers[HttpHeaders.Cookie].orEmpty(), "challenge=fixture")
                    assertEquals("human-input", parseQueryString(req.body.toByteArray().decodeToString())["captchaResponse"])
                    respond("portal", headers = headersOf(HttpHeaders.SetCookie, "gateway=fixture; Path=/; Secure"))
                }
            }
        }.use { f ->
            f.repo.setNetworkMode(CampusNetworkMode.WEBVPN)
            f.repo.login("fixture", "example", false, null)
            val challenge = assertIs<CampusAuthUiState.CaptchaRequired>(f.repo.authUiState.value)
            assertTrue(challenge.captchaImageUrl!!.endsWith("/cas/picture"))
            assertNull(f.repo.autoLoginStatus.value.pendingCredentialSave)
            assertEquals(listOf(HttpMethod.Get, HttpMethod.Get), methods)
            assertContentEquals(byteArrayOf(1, 2, 3), f.repo.loadCaptchaImage())
            f.repo.login("fixture", "example", false, "human-input")
            assertIs<CampusAuthUiState.Authenticated>(f.repo.authUiState.value)
            assertNotNull(f.repo.autoLoginStatus.value.pendingCredentialSave)
            assertEquals(listOf(HttpMethod.Get, HttpMethod.Get, HttpMethod.Get, HttpMethod.Post, HttpMethod.Get), methods)
            f.repo.signOut()
        }
    }
    @Test fun renewedGatewayCaptchaCannotChangeTheCasService() = runBlocking {
        val wrd = WrdWebVpnUrlRewriter()
        val login = wrd.rewrite("$url?service=" + gatewayEntry.encodeURLParameter())
        val changed = wrd.rewrite("$url?service=" + service.encodeURLParameter())
        val imageForm = form + "<img id='captchaImg' src='picture'>"
        var posts = 0
        Fixture { req ->
            when (req.url.toString()) {
                gatewayEntry -> respondRedirect(login)
                login -> if (req.method == HttpMethod.Get) respond(imageForm) else {
                    posts++
                    respondRedirect(changed)
                }
                changed -> {
                    assertEquals(HttpMethod.Get, req.method)
                    respond(imageForm)
                }
                else -> error("Unexpected request after a replaced challenge")
            }
        }.use { f ->
            f.repo.setNetworkMode(CampusNetworkMode.WEBVPN)
            f.repo.login("fixture", "example", false, null)
            assertIs<CampusAuthUiState.CaptchaRequired>(f.repo.authUiState.value)
            f.repo.login("fixture", "example", false, "human-input")
            assertIs<DomainError.ParseFailure>(assertIs<CampusAuthUiState.Error>(f.repo.authUiState.value).error)
            assertNull(f.repo.autoLoginStatus.value.pendingCredentialSave)
            assertNull(f.repo.loadCaptchaImage())
            assertEquals(1, posts)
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
            f.storage.write(StorageNamespace.SCHOOL_AUTH, "academicCacheScope", "legacy-scope")
            f.repo.restoreSession()
            assertEquals("legacy-scope", f.repo.cacheScope.value)
            assertEquals("fixture", f.storage.read(StorageNamespace.SCHOOL_AUTH, "lastScopeStudentId"))
            assertEquals(CampusAuthSessionState.Expired, f.repo.state.value)
            assertIs<CampusAuthUiState.SignedOut>(f.repo.authUiState.value)
        }
    }
    @Test fun diagnosticsFollowRealChecksWithoutProbingOrExposingAccountData() = runBlocking {
        var checks = 0
        Fixture {
            when (++checks) {
                1 -> respond("登录成功")
                2 -> throw IOException("fixture-private-error")
                3 -> respond("登录成功", headers = headersOf(HttpHeaders.SetCookie,
                    "CASTGC=fixture-private-grant; Path=/cas; Secure; HttpOnly; Max-Age=7200"))
                4 -> respond(form)
                else -> error("reading diagnostics must not send requests")
            }
        }.use { f ->
            val vm = CampusAuthViewModel(f.repo)
            suspend fun report() = assertIs<CampusSessionDiagnosticsUiState.Content>(f.repo.sessionDiagnostics.first())
            vm.onEvent(CampusAuthUiEvent.DebugSetState(CampusAuthPreset.AUTHENTICATED))
            withTimeout(5000) {
                vm.state.first { it is CampusAuthUiState.Authenticated }
                vm.sessionDiagnostics.first { it == CampusSessionDiagnosticsUiState.Empty }
            }
            assertEquals(0, checks)
            f.repo.completeWebLogin("fixture-private-id", true, false, url,
                listOf(SyncedWebCookie("CASTGC", "fixture-private-grant", "pass.ujs.edu.cn", "/cas", true, true)))
            val imported = report()
            assertTrue(imported.lastVerifiedAtMillis > 0)
            assertEquals(0L, imported.lastCookieUpdateAtMillis)
            assertContains(imported.localLifetimeText, "7 天")
            assertTrue(imported.lastFailureText.isEmpty())
            assertEquals(1, checks)
            val scope = assertNotNull(f.repo.cacheScope.value)
            assertFailsWith<VpnConflictException> { f.repo.revalidateSession(scope, CampusNetworkMode.AUTO, false) }
            val failure = report()
            assertContains(failure.lastFailureText, "VPN")
            assertTrue(failure.lastFailureAtMillis > 0)
            assertEquals(imported.lastVerifiedAtMillis, failure.lastVerifiedAtMillis)
            f.nowMillis += 60_000
            f.repo.restoreSession()
            val renewed = report()
            assertEquals(f.nowMillis, renewed.lastCookieUpdateAtMillis)
            assertEquals("2 小时 0 分钟", renewed.localLifetimeText)
            assertEquals(failure.lastFailureAtMillis, renewed.lastFailureAtMillis)
            f.nowMillis += 3_600_000
            assertEquals("1 小时 0 分钟", report().localLifetimeText)
            f.repo.restoreSession()
            val rejected = report()
            assertEquals("会话已过期", rejected.statusText)
            assertEquals(renewed.lastVerifiedAtMillis, rejected.lastVerifiedAtMillis)
            assertEquals(renewed.lastCookieUpdateAtMillis, rejected.lastCookieUpdateAtMillis)
            assertEquals("统一认证要求重新登录", rejected.lastFailureText)
            for (snapshot in listOf(imported, failure, renewed, rejected)) {
                for (secret in listOf("fixture-private", scope, "CASTGC", "ujs.edu.cn", "https://"))
                    assertFalse(snapshot.toString().contains(secret))
            }
            f.repo.signOut()
            assertEquals(CampusSessionDiagnosticsUiState.Empty, f.repo.sessionDiagnostics.first())
            assertEquals(4, checks)
        }
    }

    @Test fun diagnosticsDetectLocalExpiryAndDoNotInferCasLifetimeFromGatewayCookies() = runBlocking {
        Fixture { respond("登录成功") }.use { f ->
            f.storage.write(StorageNamespace.SCHOOL_AUTH, "sessionStudentId", "fixture")
            f.cookies.addCookie(Url(url), Cookie("CASTGC", "fixture", path = "/cas", secure = true, maxAge = 30))
            f.repo.restoreSession()
            suspend fun report() = assertIs<CampusSessionDiagnosticsUiState.Content>(f.repo.sessionDiagnostics.first())
            assertEquals("不足 1 分钟", report().localLifetimeText)
            f.nowMillis += 30_000
            assertEquals("已过期", report().localLifetimeText)
            assertContains(report().statusText, "待校验")
            f.repo.restoreSession()
            assertEquals("本地认证凭据缺失或已过期", report().lastFailureText)
            f.repo.completeWebLogin("other", true, true, WrdWebVpnUrlRewriter().rewrite(url),
                listOf(SyncedWebCookie("gateway", "fixture", "webvpn.ujs.edu.cn", "/", true, true)))
            val gateway = report()
            assertContains(gateway.statusText, "WebVPN")
            assertEquals("网关未提供认证期限", gateway.localLifetimeText)
            assertEquals(0L, gateway.lastCookieUpdateAtMillis)
            assertEquals(0L, gateway.lastFailureAtMillis)
            assertTrue(gateway.lastFailureText.isEmpty())
        }
    }

    @Test fun upgradeRetiresPersistedImportWithoutRequiringGrantRotation() = runBlocking {
        for (reissue in listOf(false, true)) {
            val storage = InMemorySecureStorage()
            val ns = StorageNamespace.SCHOOL_AUTH
            val cas = Url(url)
            val start = System.currentTimeMillis()
            storage.write(ns, "sessionStudentId", "fixture")
            val legacy = SecureCookiesStorage(storage, ns, clockMillis = { start })
            legacy.importCookie(cas, Cookie("CASTGC", "old", domain = cas.host, path = "/cas/", secure = true, maxAge = 600))
            legacy.addCookie(cas, Cookie("CASTGC", "renewed", path = "/cas", secure = true, maxAge = 60))

            Fixture(storage) { req ->
                assertEquals("CASTGC=renewed", req.headers[HttpHeaders.Cookie])
                if (reissue) respond("登录成功", headers = headersOf(HttpHeaders.SetCookie,
                    "CASTGC=renewed; Path=/cas; Secure; HttpOnly; Max-Age=120"))
                else respond("登录成功")
            }.use { f ->
                f.nowMillis = start + 30_000
                f.repo.restoreSession()
                assertEquals(CampusAuthSessionState.Authenticated, f.repo.state.value)
                val mail = CampusFeatureCookies(f.cookies, StorageNamespace.MAIL, f.repo)
                mail.lease { assertEquals(listOf("renewed"), mail.get(cas).map { it.value }) }
            }
            // Reopen again to check that cleanup persisted and did not extend the server lifetime.
            var now = start + 30_000
            val reopened = SecureCookiesStorage(storage, ns, clockMillis = { now })
            assertEquals(listOf("renewed"), reopened.get(cas).map { it.value })
            now = start + if (reissue) 150_000L else 60_000L
            assertTrue(reopened.get(cas).isEmpty())
        }
    }

    @Test fun verifiedWebLoginRetiresSameValueImportAtLongerPath() = runBlocking {
        Fixture { respond("登录成功", headers = headersOf(HttpHeaders.SetCookie,
            "CASTGC=fixture; Path=/cas; Secure; Max-Age=60")) }.use { f ->
            f.repo.completeWebLogin("", false, false, url,
                listOf(SyncedWebCookie("CASTGC", "fixture", "pass.ujs.edu.cn", "/cas/", true, true)))
            assertEquals(CampusAuthSessionState.Authenticated, f.repo.state.value)
            assertEquals("/cas", f.cookies.get(Url(url)).single().path)
            f.nowMillis += 60_000
            assertTrue(f.cookies.get(Url(url)).isEmpty())
        }
    }

    @Test fun sameValueRenewalDoesNotValidateAnUnrecognizedCasResponse() = runBlocking {
        Fixture { respond("maintenance", headers = headersOf(HttpHeaders.SetCookie,
            "CASTGC=fixture; Path=/cas; Secure; Max-Age=60")) }.use { f ->
            f.storage.write(StorageNamespace.SCHOOL_AUTH, "sessionStudentId", "fixture")
            f.cookies.importCookie(Url(url), Cookie("CASTGC", "fixture", path = "/cas/", secure = true, maxAge = 600))
            f.repo.restoreSession()
            assertIs<CampusAuthUiState.Error>(f.repo.authUiState.value)
            assertEquals(CampusAuthSessionState.SignedOut, f.repo.state.value)
            assertEquals(listOf("/cas/"), f.cookies.get(Url(url)).map { it.path })
        }
    }

    @Test fun casRenewalUsesOnlyTheServerIssuedLifetimeAcrossRestart() = runBlocking {
        for (issued in listOf("fixture", "rotated", null)) {
            val storage = InMemorySecureStorage()
            val start = System.currentTimeMillis()
            Fixture(storage) { req ->
                assertEquals("CASTGC=fixture", req.headers[HttpHeaders.Cookie])
                if (issued == null) respond("登录成功") else respond("登录成功", headers = headersOf(
                    HttpHeaders.SetCookie, "CASTGC=$issued; Path=/cas; Secure; HttpOnly; Max-Age=120"))
            }.use { f ->
                storage.write(StorageNamespace.SCHOOL_AUTH, "sessionStudentId", "fixture")
                f.nowMillis = start
                f.cookies.addCookie(Url(url), Cookie("CASTGC", "fixture", maxAge = 60, path = "/cas", secure = true))
                f.nowMillis += 30_000
                f.repo.restoreSession()
                assertEquals(CampusAuthSessionState.Authenticated, f.repo.state.value)
            }
            var requests = 0
            Fixture(storage) { req ->
                requests++
                assertEquals("CASTGC=$issued", req.headers[HttpHeaders.Cookie])
                respond("登录成功")
            }.use { f ->
                // The original grant expired at t=60, the server-issued renewal at t=150.
                f.nowMillis = start + 90_000
                f.repo.restoreSession()
                assertEquals(if (issued == null) CampusAuthSessionState.Expired else CampusAuthSessionState.Authenticated, f.repo.state.value)
                if (issued != null) {
                    f.nowMillis = start + 150_000
                    f.repo.restoreSession()
                    assertEquals(CampusAuthSessionState.Expired, f.repo.state.value)
                }
                assertEquals(if (issued == null) 0 else 1, requests)
                assertTrue(f.cookies.get(Url(url)).isEmpty())
            }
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
            // Hold the first call open after the repository publishes the conflict. The next
            // intent must cancel it and retry the original login, not restore a session.
            val repository = object : CampusAuthRepository by f.repo {
                override suspend fun login(studentId: String, password: String, rememberAccount: Boolean,
                    captchaCode: String?, ignoreVpnConflict: Boolean) {
                    f.repo.login(studentId, password, rememberAccount, captchaCode, ignoreVpnConflict)
                    if (!ignoreVpnConflict) awaitCancellation()
                }
                override suspend fun openWebLogin(studentId: String, rememberAccount: Boolean, ignoreVpnConflict: Boolean) {
                    f.repo.openWebLogin(studentId, rememberAccount, ignoreVpnConflict)
                    if (!ignoreVpnConflict) awaitCancellation()
                }
            }
            val vm = CampusAuthViewModel(repository)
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
