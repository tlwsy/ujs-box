package com.ujsbox.schoolauth

import com.ujsbox.core.common.DomainError
import com.ujsbox.core.network.*
import com.ujsbox.core.storage.*
import io.ktor.client.*
import io.ktor.client.engine.mock.*
import io.ktor.client.request.*
import io.ktor.http.*
import java.io.IOException
import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex

class CampusGatewayLoginTest : CampusAutoLoginFixture() {
    private enum class GatewayLogin { SAVED, MANUAL, IMAGE_CAPTCHA, MANUAL_SLIDER }

    @Test fun autoAndForcedVpnStartAtGatewayFollowTicketAndValidateEhallBeforeSuccess() = runBlocking {
        for (mode in listOf(CampusNetworkMode.AUTO, CampusNetworkMode.WEBVPN)) for (login in GatewayLogin.entries) {
            GatewayExchange(mode, login).checkLogin()
        }
    }

    private inner class GatewayExchange(private val mode: CampusNetworkMode, private val login: GatewayLogin) {
        private val gatewayCas = wrd.rewrite("$cas?service=" + WEBVPN_LOGIN_URL.encodeURLParameter())
        private val callback = "$WEBVPN_LOGIN_URL&ticket=ST-fixture"
        private var directAttempts = 0
        private var preflights = 0
        private var posts = 0
        private val validating = CompletableDeferred<Unit>()
        private val allowValidation = CompletableDeferred<Unit>()

        private val handler: MockRequestHandler = { request ->
            when (request.url.toString()) {
                cas -> {
                    assertEquals(CampusNetworkMode.AUTO, mode)
                    assertEquals(HttpMethod.Get, request.method)
                    directAttempts++
                    throw IOException("direct unavailable")
                }
                WEBVPN_LOGIN_URL -> {
                    preflights++
                    respondRedirect(gatewayCas)
                }
                wrd.rewrite("https://pass.ujs.edu.cn/cas/sliderCaptcha.do") -> {
                    assertEquals(GatewayLogin.MANUAL_SLIDER, login)
                    respond(MANUAL_SLIDER_IMAGES)
                }
                wrd.rewrite("https://pass.ujs.edu.cn/cas/verifySliderImageCode.do") + "?canvasLength=280&moveLength=87" -> {
                    assertEquals(GatewayLogin.MANUAL_SLIDER, login)
                    respond("""{"code":0,"sign":"fixture-human-grant"}""")
                }
                gatewayCas -> submit(this, request)
                callback -> respond("portal", headers = headersOf(HttpHeaders.SetCookie, "gateway=fixture; Secure; Path=/"))
                else -> {
                    assertEquals(HttpMethod.Get, request.method)
                    assertTrue(request.url.parameters["service"].orEmpty().startsWith("http://ehall.ujs.edu.cn/"))
                    assertContains(request.headers[HttpHeaders.Cookie].orEmpty(), "gateway=fixture")
                    validating.complete(Unit)
                    withTimeout(5_000) { allowValidation.await() }
                    respond("登录成功")
                }
            }
        }

        private val submit: MockRequestHandler = { request ->
            if (request.method == HttpMethod.Get) {
                respond(form + when (login) {
                    GatewayLogin.IMAGE_CAPTCHA -> "<img id='captchaImg' src='picture'>"
                    GatewayLogin.MANUAL_SLIDER -> "<input id='isSliderCaptcha' value='true'>"
                    else -> ""
                })
            } else {
                posts++
                val params = parseQueryString(request.body.toByteArray().decodeToString())
                assertEquals(if (login == GatewayLogin.IMAGE_CAPTCHA) "human-input" else null, params["captchaResponse"])
                assertEquals(if (login == GatewayLogin.MANUAL_SLIDER) "fixture-human-grant" else null, params["sign"])
                assertEquals(if (login == GatewayLogin.SAVED) "pending" else null, storage.read(ns, "autoLoginPaused"))
                val encodedGateway = "77726476706e69737468656265737421e7f2438a373e2645741bc7a99c406d3610"
                val location = if (mode == CampusNetworkMode.AUTO) callback else
                    "https://webvpn.ujs.edu.cn/https/$encodedGateway/login?cas_login=true&ticket=ST-fixture"
                respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, location))
            }
        }

        suspend fun checkLogin() {
            if (login == GatewayLogin.SAVED) allowValidation.complete(Unit)
            Fixture(handler).use {
                it.repo.setNetworkMode(mode)
                if (login == GatewayLogin.SAVED) {
                    it.save(login = true)
                    assertNull(it.status.pendingCredentialSave)
                } else {
                    checkManualLogin(it)
                }
                assertTrue(validating.isCompleted, "route=$mode login=$login posts=$posts ${it.status.lastFailure}")
                assertEquals(if (mode == CampusNetworkMode.AUTO) 1 else 0, directAttempts)
                assertEquals(1, preflights)
                assertEquals(1, posts)
                assertEquals(CampusNetworkMode.WEBVPN, it.repo.sessionRoute)
                assertEquals(CampusAuthSessionState.Authenticated, it.repo.state.value)
                it.repo.signOut()
            }
        }

        private suspend fun checkManualLogin(fixture: Fixture) {
            val vm = CampusAuthViewModel(fixture.repo)
            fixture.repo.sliderCaptchaSolver = CampusSliderChallengeSolver { _, _ -> error("Expected a user gesture") }
            withTimeout(5_000) {
                vm.onEvent(CampusAuthUiEvent.SubmitLogin(student, secret, false, null))
                if (login == GatewayLogin.IMAGE_CAPTCHA) {
                    vm.state.first { state -> state is CampusAuthUiState.CaptchaRequired }
                    assertNull(fixture.status.pendingCredentialSave)
                    assertEquals(0, posts)
                    vm.onEvent(CampusAuthUiEvent.SubmitLogin(student, secret, false, "human-input"))
                } else if (login == GatewayLogin.MANUAL_SLIDER) {
                    val slider = assertIs<CampusAuthUiState.SliderCaptchaRequired>(
                        vm.state.first { state -> state is CampusAuthUiState.SliderCaptchaRequired })
                    assertEquals(slider.challengeId, vm.loadSliderCaptchaImages()?.challengeId)
                    assertEquals(0, posts)
                    vm.onEvent(CampusAuthUiEvent.SubmitSliderCaptcha(slider.challengeId, 87))
                }
                validating.await()
                assertNull(fixture.status.pendingCredentialSave)
                assertNotEquals(CampusAuthSessionState.Authenticated, fixture.repo.state.value)
                allowValidation.complete(Unit)
                vm.state.first { state -> state is CampusAuthUiState.Authenticated }
                val status = vm.autoLoginStatus.first { state -> state.pendingCredentialSave != null }
                assertFalse(assertNotNull(status.pendingCredentialSave).isUpdate)
                assertFalse(status.isAutoLoginPaused || status.shouldPromptSetup)
                assertNull(storage.read(ns, "autoLoginCredentials"))
            }
        }
    }

    @Test fun gatewayRenewsThePasswordTabOnCaptcha401AndStillRequiresEhallConfirmation() = runBlocking {
        val gatewayCas = wrd.rewrite("$cas?service=" + WEBVPN_LOGIN_URL.encodeURLParameter())
        val images = wrd.rewrite("https://pass.ujs.edu.cn/cas/sliderCaptcha.do")
        val verify = wrd.rewrite("https://pass.ujs.edu.cn/cas/verifySliderImageCode.do")
        val hidden = "<span class='auth_error' hidden>请输入用户名</span>"
        var posts = 0
        var checks = 0
        Fixture { request ->
            val target = request.url.toString()
            when {
                target == cas -> throw IOException("direct unavailable")
                target == WEBVPN_LOGIN_URL -> respondRedirect(gatewayCas)
                target == gatewayCas && request.method == HttpMethod.Get -> respond(multiTabCasPage)
                target == images -> respond(MANUAL_SLIDER_IMAGES)
                target.substringBefore('?') == verify -> respond("""{"code":0,"sign":"fixture-human-grant"}""")
                target == gatewayCas -> {
                    assertEquals(HttpMethod.Post, request.method)
                    val fields = parseQueryString(request.body.toByteArray().decodeToString())
                    assertEquals("userNamePasswordLogin", fields["dllt"])
                    assertEquals(if (posts == 0) "e1s1" else "e1s2", fields["execution"])
                    if (++posts == 1) respond(multiTabCasPage.replace("e1s1", "e1s2") +
                        "<span class='auth_error'>验证码认证失败</span>", HttpStatusCode.Unauthorized)
                    else respond("portal$hidden", headers = headersOf(HttpHeaders.SetCookie, "gateway=fixture; Secure; Path=/"))
                }
                else -> {
                    assertEquals(HttpMethod.Get, request.method)
                    assertTrue(request.url.parameters["service"].orEmpty().startsWith("http://ehall.ujs.edu.cn/"))
                    assertContains(request.headers[HttpHeaders.Cookie].orEmpty(), "gateway=fixture")
                    checks++
                    respond("登录成功$hidden")
                }
            }
        }.use { f ->
            f.repo.sliderCaptchaSolver = CampusSliderChallengeSolver { _, _ -> error("Expected a user gesture") }
            f.repo.login(student, secret, false, null)
            val first = assertIs<CampusAuthUiState.SliderCaptchaRequired>(f.repo.authUiState.value)
            f.repo.submitSliderCaptcha(first.challengeId, 53)
            val next = assertIs<CampusAuthUiState.SliderCaptchaRequired>(f.repo.authUiState.value)
            assertNotEquals(first.challengeId, next.challengeId)
            assertContains(next.message, "重新拖动")
            assertNull(f.status.pendingCredentialSave)
            assertEquals(0, checks)
            f.repo.submitSliderCaptcha(first.challengeId, 78)
            assertEquals(1, posts)
            f.repo.submitSliderCaptcha(next.challengeId, 78)
            assertEquals(2, posts)
            assertEquals(1, checks)
            assertEquals(CampusNetworkMode.WEBVPN, f.repo.sessionRoute)
            assertIs<CampusAuthUiState.Authenticated>(f.repo.authUiState.value)
            assertNotNull(f.status.pendingCredentialSave)
            assertFalse(secret in logs.exportText())
            f.repo.signOut()
        }
    }

    @Test fun manualGatewayRejectionNeverArmsOrPausesSavedCredentials() = runBlocking {
        val gatewayCas = wrd.rewrite("$cas?service=" + WEBVPN_LOGIN_URL.encodeURLParameter())
        for (message in listOf("密码错误", "账号已锁定")) {
            var posts = 0
            Fixture { request ->
                when (request.url.toString()) {
                    WEBVPN_LOGIN_URL -> respondRedirect(gatewayCas)
                    gatewayCas -> if (request.method == HttpMethod.Get) respond(form) else {
                        posts++
                        assertNull(storage.read(ns, "autoLoginPaused"))
                        respond("<div id='msg'>$message</div>$form")
                    }
                    else -> error("Rejected credentials must not trigger a second request")
                }
            }.use { f ->
                f.repo.setNetworkMode(CampusNetworkMode.WEBVPN)
                f.save()
                val before = f.status
                f.repo.login(student, "$secret-manual", false, null)
                assertIs<DomainError.AuthExpired>(assertIs<CampusAuthUiState.Error>(f.repo.authUiState.value).error)
                assertEquals(1, posts)
                assertEquals(before, f.status)
                assertNull(storage.read(ns, "autoLoginPaused"))
                assertTrue(CampusAutoLoginStore(storage, Mutex()).credentials()?.password == secret)
                f.repo.signOut()
            }
        }
    }

    @Test fun gatewayExpiryRedirectRequiresExactCasServiceBeforeSilentLogin() = runBlocking {
        val gatewayCas = wrd.rewrite("$cas?service=" + WEBVPN_LOGIN_URL.encodeURLParameter())
        var target = wrd.rewrite("$cas?service=" + "https://ehall.ujs.edu.cn".encodeURLParameter())
        var posts = 0
        Fixture { request ->
            when (request.url.toString()) {
                WEBVPN_LOGIN_URL -> respondRedirect(gatewayCas)
                gatewayCas -> if (request.method == HttpMethod.Get) respond(form) else {
                    posts++
                    respond("gateway", headers = headersOf(HttpHeaders.SetCookie, "gateway=fixture; Secure; Path=/"))
                }
                target -> respond(form)
                else -> if (posts == 0) respondRedirect(target) else respond("成功 /cas/logout")
            }
        }.use { f ->
            f.repo.setNetworkMode(CampusNetworkMode.WEBVPN)
            f.save()
            storage.write(ns, "sessionStudentId", student)
            f.cookies.addCookie(Url(WEBVPN_LOGIN_URL), Cookie("gateway", "old", path = "/", secure = true))
            f.repo.restoreSession()
            assertEquals(0, posts)
            assertFalse(f.status.sessionKickedOut)
            target = gatewayCas
            f.repo.restoreSession()
            assertEquals(1, posts)
            assertEquals(CampusAuthSessionState.Authenticated, f.repo.state.value)
        }
    }

    @Test fun gatewayRejectsWrongServiceUntrustedCallbackAndUnconfirmedPortal() = runBlocking {
        for (scenario in listOf("wrong", "callback", "portal")) for (manual in listOf(false, true)) {
            val service = if (scenario == "wrong") "https://ehall.ujs.edu.cn/" else WEBVPN_LOGIN_URL
            val gatewayCas = wrd.rewrite("$cas?service=" + service.encodeURLParameter())
            var posts = 0
            Fixture { request ->
                when (request.url.toString()) {
                    WEBVPN_LOGIN_URL -> respondRedirect(gatewayCas)
                    gatewayCas -> if (request.method == HttpMethod.Get) respond(form) else {
                        posts++
                        if (scenario == "callback") respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location,
                            "https://webvpn.ujs.edu.cn/login?cas_login=true&extra=bad"))
                        else respond("portal")
                    }
                    else -> {
                        assertEquals("portal", scenario)
                        respond("portal")
                    }
                }
            }.use {
                it.repo.setNetworkMode(CampusNetworkMode.WEBVPN)
                if (manual) {
                    it.repo.login(student, secret, false, null)
                    assertIs<CampusAuthUiState.Error>(it.repo.authUiState.value)
                    assertNull(it.status.pendingCredentialSave)
                    assertNull(it.status.lastFailure)
                } else {
                    it.save(login = true)
                    assertEquals(AutoLoginFailureReason.SERVICE, it.status.lastFailure?.reason)
                }
                assertEquals(if (scenario == "wrong") 0 else 1, posts)
                assertNull(it.repo.cacheScope.value)
                assertNotEquals(CampusAuthSessionState.Authenticated, it.repo.state.value)
                it.repo.signOut()
            }
        }
    }
}
