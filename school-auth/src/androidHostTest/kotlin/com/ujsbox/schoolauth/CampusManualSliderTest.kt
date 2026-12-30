package com.ujsbox.schoolauth

import com.ujsbox.core.common.DiagnosticLogStore
import com.ujsbox.core.common.DomainError
import com.ujsbox.core.network.*
import com.ujsbox.core.storage.*
import io.ktor.client.*
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.client.request.*
import io.ktor.http.*
import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlin.test.*

private const val PNG = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="
internal const val MANUAL_SLIDER_IMAGES = """{"bigImage":"$PNG","smallImage":"$PNG"}"""

class CampusManualSliderTest {
    private val student = "fixture-student"
    private val password = "test-only-password"
    private val signature = "test-only-signature"
    private val verified = """{"code":0,"sign":"$signature"}"""
    private val cas = "https://pass.ujs.edu.cn/cas/login"
    private val form = """<input name="execution" value="step"><input id="pwdEncryptSalt" value="0123456789abcdef">"""
    private val sliderForm = form + "<input id='isSliderCaptcha' value='true'>"
    private val ns = StorageNamespace.SCHOOL_AUTH

    private inner class Fixture : AutoCloseable {
        val storage = InMemorySecureStorage()
        val logs = DiagnosticLogStore()
        val cookies = SecureCookiesStorage(storage, ns)
        var getImages: suspend () -> String = { MANUAL_SLIDER_IMAGES }
        var checkGesture: suspend () -> String = { verified }
        var submit: suspend () -> String = { "登录成功" }
        var postStatus = HttpStatusCode.OK
        var vpn = false
        var posts = 0
        var puzzles = 0
        val moves = mutableListOf<Int>()
        private val client = HttpClient(MockEngine { req ->
            assertEquals("pass.ujs.edu.cn", req.url.host)
            when (req.url.encodedPath) {
                "/cas/login" -> if (req.method == HttpMethod.Get) {
                    respond(sliderForm, headers = headersOf(HttpHeaders.SetCookie, "challenge=fixture; Path=/cas; Secure"))
                } else {
                    posts++
                    val params = parseQueryString(req.body.toByteArray().decodeToString())
                    assertEquals(student, params["username"])
                    assertEquals("userNamePasswordLogin", params["dllt"])
                    assertTrue(params["password"] != password)
                    assertTrue(params["sign"] == signature)
                    assertNull(params["captchaResponse"])
                    assertNull(storage.read(ns, "autoLoginPaused"))
                    val body = submit()
                    if (body == "登录成功") respond(body, headers = headersOf(HttpHeaders.SetCookie, "CASTGC=fixture; Path=/cas; Secure"))
                    else respond(body, postStatus)
                }
                "/cas/sliderCaptcha.do" -> {
                    assertContains(req.headers[HttpHeaders.Cookie].orEmpty(), "challenge=fixture")
                    puzzles++
                    respond(getImages())
                }
                "/cas/verifySliderImageCode.do" -> {
                    assertContains(req.headers[HttpHeaders.Cookie].orEmpty(), "challenge=fixture")
                    assertEquals("280", req.url.parameters["canvasLength"])
                    moves += requireNotNull(req.url.parameters["moveLength"]).toInt()
                    respond(checkGesture())
                }
                else -> error("Unexpected route")
            }
        }) {
            followRedirects = false
            install(HttpCookies) { storage = cookies }
        }
        private val http = CampusHttpExecutor(IsolatedHttpClient(NetworkNamespace.SCHOOL_AUTH, client, cookies),
            object : PlatformNetworkSignalProvider {
                override fun currentSignal() = NetworkSignal(vpn, false, false)
            }, VpnConflictProbe(), WrdWebVpnUrlRewriter(), logs)
        val repo = DefaultCampusAuthRepository(http, cookies, storage, logs).also {
            it.sliderCaptchaSolver = CampusSliderChallengeSolver { _, _ -> error("No auto matching in a manual login") }
        }
        val state get() = repo.authUiState.value
        val status get() = repo.autoLoginStatus.value
        val current get() = assertIs<CampusAuthUiState.SliderCaptchaRequired>(state)
        suspend fun start(): String {
            repo.setNetworkMode(CampusNetworkMode.CAMPUS_DIRECT)
            repo.login(student, password, true, null)
            assertFalse(current.isVerifying)
            assertEquals(student, current.studentId)
            assertNull(status.pendingCredentialSave)
            return current.challengeId
        }
        fun assertRedacted() {
            val visible = state.toString() + status + logs.exportText()
            for (value in listOf(password, signature, PNG)) assertFalse(value in visible)
        }
        override fun close() = client.close()
    }

    @Test fun directWaitsForInputRefreshesAndOnlySavesAfterConfirmation() = runBlocking {
        Fixture().use { f ->
            val first = f.start()
            assertTrue(f.moves.isEmpty())
            assertEquals(0, f.posts)
            val images = assertNotNull(f.repo.loadSliderCaptchaImages())
            assertEquals(first, images.challengeId)
            assertFalse(PNG in images.toString())
            images.backgroundPng.fill(0)
            assertTrue(assertNotNull(f.repo.loadSliderCaptchaImages()).backgroundPng.any { it.toInt() != 0 })
            f.assertRedacted()
            f.repo.submitSliderCaptcha("wrong", 55)
            f.repo.submitSliderCaptcha(first, -1)
            f.repo.submitSliderCaptcha(first, 279)
            assertTrue(f.moves.isEmpty())
            f.checkGesture = { """{"code":1,"sign":"$signature"}""" }
            f.repo.submitSliderCaptcha(first, 0)
            val second = f.current.challengeId
            assertNotEquals(first, second)
            assertContains(f.current.message, "未对齐")
            assertEquals(0, f.posts)
            f.repo.submitSliderCaptcha(first, 55)
            f.repo.refreshSliderCaptcha()
            val third = f.current.challengeId
            assertNotEquals(second, third)
            assertEquals(3, f.puzzles)
            f.repo.submitSliderCaptcha(second, 55)
            f.checkGesture = { verified }
            f.repo.submitSliderCaptcha(third, 278)
            assertEquals(listOf(0, 278), f.moves)
            assertEquals(1, f.posts)
            assertIs<CampusAuthUiState.Authenticated>(f.state)
            assertNull(f.repo.loadSliderCaptchaImages())
            assertEquals(student, f.repo.savedStudentId())
            assertNull(f.storage.read(ns, "autoLoginCredentials"))
            val offer = assertNotNull(f.status.pendingCredentialSave)
            assertFalse(offer.isUpdate)
            f.repo.confirmPendingAutoLoginSave(offer.promptId, true)
            assertTrue(f.status.autoLoginEnabled)
            f.repo.submitSliderCaptcha(third, 278)
            assertEquals(1, f.posts)
            f.assertRedacted()
        }
    }

    @Test fun captchaErrorAfterPasswordPostRefreshesTheChallengeWithoutLosingCredentials() = runBlocking {
        for (status in listOf(HttpStatusCode.OK, HttpStatusCode.Unauthorized)) {
            for (message in listOf("验证码认证失败", "滑块验证失败", "验证码错误", "Invalid CAPTCHA")) {
                Fixture().use { f ->
                    val original = f.start()
                    f.postStatus = status
                    f.submit = { multiTabCasPage + "<span id='msg' class='auth_error'>$message</span>" }
                    f.repo.submitSliderCaptcha(original, 45)
                    val next = f.current
                    assertNotEquals(original, next.challengeId)
                    assertContains(next.message, "重新拖动")
                    assertFalse(next.isVerifying)
                    assertEquals(2, f.puzzles)
                    assertEquals(1, f.posts)
                    assertNull(f.status.pendingCredentialSave)
                    f.repo.submitSliderCaptcha(original, 55)
                    assertEquals(1, f.posts)
                    f.postStatus = HttpStatusCode.OK
                    f.submit = { "登录成功" }
                    f.repo.submitSliderCaptcha(next.challengeId, 70)
                    assertIs<CampusAuthUiState.Authenticated>(f.state)
                    assertNotNull(f.status.pendingCredentialSave)
                    assertEquals(2, f.posts)
                    f.assertRedacted()
                    f.repo.signOut()
                }
            }
        }
    }

    @Test fun subsequentChallengesReplaceTheOriginalAndRejectionConsumesIt() = runBlocking {
        for (response in listOf(sliderForm, form + "<img id='captchaImg' src='picture'>", "<div id='msg'>密码错误</div>$form")) {
            Fixture().use { f ->
                val id = f.start()
                f.submit = { response }
                f.repo.submitSliderCaptcha(id, 45)
                when {
                    response == sliderForm -> {
                        assertNotEquals(id, f.current.challengeId)
                        assertEquals(2, f.puzzles)
                        f.repo.cancelSliderCaptcha()
                    }
                    "captchaImg" in response -> assertIs<CampusAuthUiState.CaptchaRequired>(f.state)
                    else -> assertIs<DomainError.AuthExpired>(assertIs<CampusAuthUiState.Error>(f.state).error)
                }
                f.repo.submitSliderCaptcha(id, 89)
                assertEquals(listOf(45), f.moves)
                assertNull(f.repo.loadSliderCaptchaImages())
                assertNull(f.status.pendingCredentialSave)
                assertFalse(f.status.isAutoLoginPaused)
                f.assertRedacted()
            }
        }
    }

    @Test fun malformedImagesAndInvalidVerificationNeverSubmitCredentials() = runBlocking {
        val invalid = listOf("not-json", "[]", """{"bigImage":"$PNG","smallImage":"YQ=="}""",
            """{"bigImage":"$PNG","smallImage":"${"!".repeat(64)}"}""")
        for (body in invalid) {
            Fixture().use { f ->
                f.getImages = { body }
                f.repo.login(student, password, false, null)
                assertIs<CampusAuthUiState.WebLoginRequired>(f.state)
                assertNull(f.repo.loadSliderCaptchaImages())
                assertEquals(0, f.posts)
                assertTrue(f.moves.isEmpty())
            }
        }
        for (body in listOf("invalid", """{"code":0}""", """{"code":0,"sign":" "}""",
            """{"code":0,"sign":"bad\nvalue"}""", """{"code":0,"sign":"${"x".repeat(2049)}"}""")) {
            Fixture().use { f ->
                val id = f.start()
                f.checkGesture = { body }
                f.repo.submitSliderCaptcha(id, 90)
                assertIs<CampusAuthUiState.WebLoginRequired>(f.state)
                assertNull(f.repo.loadSliderCaptchaImages())
                assertEquals(0, f.posts)
            }
        }
        Fixture().use { f ->
            val id = f.start()
            f.checkGesture = { """{"code":2}""" }
            f.getImages = { throw IOException("offline") }
            f.repo.submitSliderCaptcha(id, 90)
            assertIs<CampusAuthUiState.WebLoginRequired>(f.state)
            assertNull(f.repo.loadSliderCaptchaImages())
            assertEquals(0, f.posts)
        }
    }

    @Test fun lifecycleChangesRevokeAChallengeAndRejectLateGestures() = runBlocking {
        val transitions = listOf<suspend Fixture.() -> Unit>(
            { repo.cancelSliderCaptcha(); assertTrue(cookies.get(Url(cas)).isEmpty()); assertIs<CampusAuthUiState.SignedOut>(state) },
            { repo.signOut() }, { repo.openWebLogin("", false) }, { repo.cancelWebLogin() },
            { repo.completeWebLogin("", false, false, cas, emptyList()) },
            { repo.login("", "", false, null) }, { repo.setNetworkMode(CampusNetworkMode.AUTO) },
            { repo.setNetworkMode(CampusNetworkMode.CAMPUS_DIRECT) }, { repo.restoreSession() },
            { repo.triggerAutoLogin() },
        )
        for (transition in transitions) Fixture().use { f ->
            val id = f.start()
            f.transition()
            f.repo.submitSliderCaptcha(id, 68)
            f.repo.refreshSliderCaptcha()
            assertTrue(f.moves.isEmpty())
            assertEquals(1, f.puzzles)
            assertNull(f.repo.loadSliderCaptchaImages())
            assertNull(f.status.pendingCredentialSave)
            f.assertRedacted()
        }
    }

    @Test fun leavingWhileImagesAreInFlightNeverReopensTheChallenge() = runBlocking {
        Fixture().use { f ->
            val entered = CompletableDeferred<Unit>()
            val resume = CompletableDeferred<Unit>()
            f.getImages = { entered.complete(Unit); resume.await(); MANUAL_SLIDER_IMAGES }
            val vm = CampusAuthViewModel(f.repo)
            vm.onEvent(CampusAuthUiEvent.SubmitLogin(student, password, false, null))
            withTimeout(5_000) { entered.await() }
            vm.clearPendingLoginRetry()
            resume.complete(Unit)
            val state = withTimeout(5_000) { f.repo.authUiState.first { it !is CampusAuthUiState.SigningIn } }
            assertIs<CampusAuthUiState.SignedOut>(state)
            assertNull(vm.loadSliderCaptchaImages())
            assertTrue(f.cookies.get(Url(cas)).isEmpty())
            assertEquals(0, f.posts)
        }
    }

    @Test fun sameAccountChangedPasswordUsesNormalUpdateAndRememberRules() = runBlocking {
        Fixture().use { f ->
            f.repo.saveAutoLoginCredentials(student, "previous-fixture", true, false)
            f.repo.login(student, password, false, null)
            val id = f.current.challengeId
            f.repo.submitSliderCaptcha(id, 97)
            assertIs<CampusAuthUiState.Authenticated>(f.state)
            assertEquals("", f.repo.savedStudentId())
            val prompt = assertNotNull(f.status.pendingCredentialSave)
            assertTrue(prompt.isUpdate)
            assertFalse(f.status.autoLoginEnabled)
            f.repo.confirmPendingAutoLoginSave(prompt.promptId, true)
            assertTrue(f.status.autoLoginEnabled)
            f.assertRedacted()
        }
    }

    @Test fun oversizedInputIsRejectedAndInternalValuesAreRedacted() {
        val oversized = "A".repeat(5_592_412)
        assertNull(CampusSliderResponses.parseChallenge("""{"bigImage":"$oversized","smallImage":"$PNG"}"""))
        val pending = PendingSliderChallenge(SavedCampusLogin(student, password), false,
            CampusResponse(200, cas, sliderForm, false), assertNotNull(CasLoginFormParser.parse(sliderForm)),
            assertNotNull(CampusSliderResponses.parseChallenge(MANUAL_SLIDER_IMAGES)))
        assertEquals("[REDACTED]", pending.toString())
        assertEquals("[REDACTED]", assertNotNull(CampusSliderResponses.parseVerification(verified)).toString())
    }

    @Test fun leavingDuringVerificationCancelsTheOutstandingGesture() = runBlocking {
        Fixture().use { f ->
            val id = f.start()
            val vm = CampusAuthViewModel(f.repo)
            val entered = CompletableDeferred<Unit>()
            f.checkGesture = { entered.complete(Unit); awaitCancellation() }
            vm.onEvent(CampusAuthUiEvent.SubmitSliderCaptcha(id, 47))
            withTimeout(5_000) { entered.await() }
            assertTrue(f.current.isVerifying)
            vm.clearPendingLoginRetry()
            withTimeout(5_000) { vm.state.first { it is CampusAuthUiState.SignedOut } }
            f.repo.submitSliderCaptcha(id, 48)
            assertEquals(listOf(47), f.moves)
            assertEquals(0, f.posts)
            assertNull(vm.loadSliderCaptchaImages())
            assertTrue(f.cookies.get(Url(cas)).isEmpty())
        }
    }

    @Test fun vpnRetryDistinguishesGestureRefreshAndAnUncertainPasswordPost() = runBlocking {
        for (stage in listOf("gesture", "refresh", "post", "leave")) Fixture().use { f ->
            val id = f.start()
            val vm = CampusAuthViewModel(f.repo)
            f.vpn = true
            when (stage) {
                "refresh" -> f.getImages = { throw IOException("fixture") }
                "post" -> f.submit = { throw IOException("fixture") }
                else -> f.checkGesture = { throw IOException("fixture") }
            }
            vm.onEvent(if (stage == "refresh") CampusAuthUiEvent.RefreshSliderCaptcha
                else CampusAuthUiEvent.SubmitSliderCaptcha(id, 57))
            withTimeout(5_000) { vm.state.first { it is CampusAuthUiState.VpnConflict } }
            f.getImages = { MANUAL_SLIDER_IMAGES }
            f.checkGesture = { verified }
            f.submit = { "登录成功" }
            when (stage) {
                "leave" -> {
                    vm.clearPendingLoginRetry()
                    withTimeout(5_000) { vm.state.first { it is CampusAuthUiState.SignedOut } }
                    f.repo.submitSliderCaptcha(id, 33)
                    assertEquals(listOf(57), f.moves)
                    assertEquals(0, f.posts)
                }
                "gesture" -> {
                    vm.onEvent(CampusAuthUiEvent.IgnoreVpnConflictAndRetry)
                    withTimeout(5_000) { vm.state.first { it is CampusAuthUiState.Authenticated } }
                    assertNotNull(f.status.pendingCredentialSave)
                    f.repo.signOut()
                }
                else -> {
                    vm.onEvent(CampusAuthUiEvent.RetryAfterVpnConflict)
                    withTimeout(5_000) { vm.state.first { it is CampusAuthUiState.SliderCaptchaRequired && it.challengeId != id } }
                    assertEquals(if (stage == "post") 1 else 0, f.posts)
                    vm.onEvent(CampusAuthUiEvent.CancelSliderCaptcha)
                    withTimeout(5_000) { vm.state.first { it is CampusAuthUiState.SignedOut } }
                }
            }
            f.assertRedacted()
        }
    }
}
