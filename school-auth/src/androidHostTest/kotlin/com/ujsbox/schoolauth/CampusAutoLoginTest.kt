package com.ujsbox.schoolauth

import com.ujsbox.core.common.DiagnosticLogStore
import com.ujsbox.core.common.DomainError
import com.ujsbox.core.network.*
import com.ujsbox.core.storage.*
import io.ktor.client.*
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.client.request.*
import io.ktor.http.*
import java.io.IOException
import kotlin.test.*
import kotlin.time.Duration.Companion.hours
import kotlin.time.TestTimeSource
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first

class CampusAutoLoginTest {
    private val ns = StorageNamespace.SCHOOL_AUTH
    private val storage = InMemorySecureStorage()
    private val clock = TestTimeSource()
    private val logs = DiagnosticLogStore()
    private val cas = "https://pass.ujs.edu.cn/cas/login"
    private val form = """<input name="execution" value="fixture"><input id="pwdEncryptSalt" value="0123456789abcdef">"""
    private val grant = headersOf(HttpHeaders.SetCookie, "CASTGC=fixture; Secure; Path=/cas; Max-Age=3600")
    private val student = "fixture-account"
    private val secret = "fixture-sensitive-value"
    private val wrd = WrdWebVpnUrlRewriter()
    private var vpnSignal = false

    private inner class Fixture(handler: MockRequestHandler) : AutoCloseable {
        val cookies = SecureCookiesStorage(storage, ns)
        private val client = HttpClient(MockEngine(handler)) {
            followRedirects = false
            install(HttpCookies) { storage = cookies }
        }
        private val executor = CampusHttpExecutor(IsolatedHttpClient(NetworkNamespace.SCHOOL_AUTH, client, cookies),
            object : PlatformNetworkSignalProvider {
                override fun currentSignal() = NetworkSignal(vpnSignal, false, false)
            }, VpnConflictProbe(), wrd, logs)
        val repo = DefaultCampusAuthRepository(executor, cookies, storage, logs).also { it.renewalClock = clock }
        val status get() = repo.autoLoginStatus.value
        suspend fun save(enable: Boolean = true, login: Boolean = false) =
            repo.saveAutoLoginCredentials(student, secret, enable, login)
        override fun close() = client.close()
    }

    @Test fun upgradeAndPromptSurviveRestartUntilDismissalOrSignOut() = runBlocking {
        for (key in listOf("academicCacheScope", "sessionStudentId", "lastScopeStudentId")) {
            storage.write(ns, key, "fixture")
            Fixture { error("No network") }.use {
                assertTrue(it.repo.autoLoginStatus.first().shouldPromptSetup)
                it.repo.restoreSession()
                assertTrue(it.status.hasLoggedInBefore && it.status.sessionKickedOut)
                val notice = assertNotNull(assertIs<CampusAuthUiState.SignedOut>(it.repo.authUiState.value).noticeMessage)
                assertContains(notice, "其他设备或网页")
                assertContains(notice, "本地数据未丢失")
                it.repo.dismissAutoLoginPrompt()
            }
            Fixture { error("No network") }.use {
                it.repo.restoreSession()
                assertTrue(it.status.hasLoggedInBefore)
                assertFalse(it.status.shouldPromptSetup)
                it.repo.signOut()
                assertEquals(CampusAutoLoginStatus(), it.status)
                assertNull(storage.read(ns, "autoLoginPromptDismissed"))
            }
        }
    }

    @Test fun savingDisablingClearingAndOneTapAreIndependentOfRememberAccount() = runBlocking {
        var posts = 0
        val handler: MockRequestHandler = { request ->
            if (request.method == HttpMethod.Post) {
                posts++
                val fields = parseQueryString(request.body.toByteArray().decodeToString())
                assertEquals(student, fields["username"])
                assertNotEquals(secret, fields["password"])
                respond("登录成功", headers = grant)
            } else respond(form)
        }
        Fixture(handler).use {
            it.repo.restoreSession()
            assertEquals(CampusAutoLoginStatus(), it.status)
            it.repo.login(student, secret, false, null)
            assertTrue(it.status.shouldPromptSetup)
            assertFalse(it.status.hasSavedCredentials)
            it.save(login = true)
            assertTrue(it.status.autoLoginEnabled)
            assertFalse(it.status.shouldPromptSetup)
            assertFalse(student in it.status.savedStudentIdHint)
            it.repo.setAutoLoginEnabled(false)
            assertTrue(it.status.hasSavedCredentials)
            assertEquals("", it.repo.savedStudentId())
            assertEquals(1, posts)
        }
        Fixture(handler).use {
            it.repo.restoreSession()
            assertEquals(1, posts)
            assertTrue(it.status.sessionKickedOut)
            assertFalse(it.status.autoLoginEnabled)
            it.repo.triggerAutoLogin()
            assertEquals(2, posts)
            assertFalse(it.status.sessionKickedOut)
            assertEquals(CampusAuthSessionState.Authenticated, it.repo.state.value)
            it.repo.clearSavedAutoLoginCredentials()
            assertFalse(it.status.hasSavedCredentials)
            assertNull(storage.read(ns, "autoLoginCredentials"))
            assertFalse(it.status.shouldPromptSetup)
            assertEquals(CampusAuthSessionState.Authenticated, it.repo.state.value)
            it.save()
            it.repo.signOut()
            assertNull(storage.read(ns, "autoLoginCredentials"))
            assertNull(storage.read(ns, "autoLoginEnabled"))
            assertNull(storage.read(ns, "autoLoginPromptDismissed"))
        }
    }

    @Test fun directRestorationMaintenanceAndFeatureRevalidationPreserveSameOwner() = runBlocking {
        var posts = 0
        val handler: MockRequestHandler = { request ->
            assertEquals("pass.ujs.edu.cn", request.url.host)
            if (request.method == HttpMethod.Post) {
                posts++
                respond("登录成功", headers = grant)
            } else respond(form)
        }
        Fixture(handler).use {
            it.repo.setNetworkMode(CampusNetworkMode.CAMPUS_DIRECT)
            it.save(login = true)
            val scope = assertNotNull(it.repo.cacheScope.value)
            val generation = assertNotNull(it.repo.privateCacheScope.value)
            clock += 1.hours
            it.repo.refreshIfDue()
            assertEquals(2, posts)
            it.repo.revalidateSession(scope, CampusNetworkMode.CAMPUS_DIRECT, false)
            assertEquals(3, posts)
            assertEquals(generation, it.repo.privateCacheScope.value)
            assertEquals(scope, it.repo.cacheScope.value)
            assertFalse(it.status.sessionKickedOut || it.status.isAutoLoggingIn)
        }
        Fixture(handler).use {
            it.repo.restoreSession()
            assertEquals(4, posts)
            assertEquals(CampusAuthSessionState.Authenticated, it.repo.state.value)
        }
    }

    @Test fun passwordRecoveryCannotInheritPrivateDataFromUnidentifiedBrowserSession() = runBlocking {
        for (captcha in listOf(false, true)) {
            val handler: MockRequestHandler = { request ->
                when {
                    request.method == HttpMethod.Post -> respond("登录成功", headers = grant)
                    request.headers[HttpHeaders.Cookie].orEmpty().contains("CASTGC=browser") -> respond("登录成功")
                    captcha -> respond(form + "<img id='captchaImg' src='picture'>")
                    else -> respond(form)
                }
            }
            val (profile, browserGeneration) = Fixture(handler).use { f ->
                f.save(login = true)
                if (captcha) f.repo.login(student, secret, false, "code")
                val profile = assertNotNull(f.repo.cacheScope.value)
                f.repo.completeWebLogin("", false, false, cas,
                    listOf(SyncedWebCookie("CASTGC", "browser", "pass.ujs.edu.cn", "/cas", true, true)))
                assertEquals(CampusAuthSessionState.Authenticated, f.repo.state.value)
                assertEquals(student, storage.read(ns, "lastScopeStudentId"))
                f.cookies.clear()
                profile to assertNotNull(f.repo.privateCacheScope.value)
            }
            Fixture(handler).use { f ->
                f.repo.restoreSession()
                if (captcha) {
                    f.repo.triggerAutoLogin()
                    assertIs<CampusAuthUiState.CaptchaRequired>(f.repo.authUiState.value)
                    f.repo.login(student, secret, false, "code")
                }
                assertEquals(CampusAuthSessionState.Authenticated, f.repo.state.value)
                assertEquals(profile, f.repo.cacheScope.value)
                assertNotEquals(browserGeneration, assertNotNull(f.repo.privateCacheScope.value))
                f.repo.signOut()
            }
        }
    }

    @Test fun hardRejectionStopsRetriesAcrossRestartAndSwitchToggleUntilUpdateOrManualLogin() = runBlocking {
        for ((message, reason) in listOf("密码错误" to AutoLoginFailureReason.INVALID_CREDENTIALS,
            "账号已锁定" to AutoLoginFailureReason.ACCOUNT_LOCKED, "触发风控" to AutoLoginFailureReason.ACCOUNT_LOCKED)) {
            var posts = 0
            var reject = true
            storage.write(ns, "academicCacheScope", "kept")
            val handler: MockRequestHandler = { request ->
                when {
                    request.method == HttpMethod.Get -> respond(form)
                    !reject -> respond("登录成功", headers = grant)
                    else -> {
                        posts++
                        respond("<div id='msg'>$message $secret $student</div>$form")
                    }
                }
            }
            Fixture(handler).use {
                it.save()
                it.repo.restoreSession()
                assertTrue(it.status.isAutoLoginPaused)
                assertEquals(reason, it.status.lastFailure?.reason)
                assertEquals("kept", it.repo.cacheScope.value)
                assertFalse(secret in it.repo.authUiState.value.toString() + it.status + logs.exportText())
                assertFalse(student in logs.exportText())
            }
            Fixture(handler).use {
                it.repo.setAutoLoginEnabled(false)
                it.repo.setAutoLoginEnabled(true)
                repeat(3) { _ -> it.repo.restoreSession() }
                assertEquals(1, posts)
                assertEquals(reason, it.status.lastFailure?.reason)
                it.repo.saveAutoLoginCredentials(student, "fixture-update", true, false)
                assertFalse(it.status.isAutoLoginPaused)
                assertNull(it.status.lastFailure)
                assertEquals(CAMPUS_SESSION_EXPIRED_NOTICE,
                    assertIs<CampusAuthUiState.SignedOut>(it.repo.authUiState.value).noticeMessage)
                it.repo.restoreSession()
                assertEquals(2, posts)
                reject = false
                it.repo.login(student, "fixture-corrected", false, null)
                assertNull(it.status.lastFailure)
                assertFalse(it.status.isAutoLoginPaused)
                assertEquals("kept", it.repo.cacheScope.value)
                it.repo.signOut()
            }
        }
    }

    @Test fun sliderSignatureIsObtainedBeforeSilentPasswordSubmission() = runBlocking {
        storage.write(ns, "academicCacheScope", "kept")
        var posts = 0
        var solved = 0
        Fixture { request ->
            when (request.method) {
                HttpMethod.Get -> respond(form + "<input id='isSliderCaptcha' value='true'>")
                HttpMethod.Post -> {
                    posts++
                    val fields = parseQueryString(request.body.toByteArray().decodeToString())
                    assertEquals(student, fields["username"])
                    assertNotEquals(secret, fields["password"])
                    assertEquals("fixture-slider-signature", fields["sign"])
                    respond("登录成功", headers = grant)
                }
                else -> error("Unexpected method")
            }
        }.use {
            it.save()
            it.repo.sliderCaptchaSolver = CampusSliderChallengeSolver { page, ignore ->
                solved++
                assertEquals(cas, page.finalUrl)
                assertFalse(ignore)
                "fixture-slider-signature"
            }
            it.repo.restoreSession()

            assertEquals(1, solved)
            assertEquals(1, posts)
            assertEquals(CampusAuthSessionState.Authenticated, it.repo.state.value)
            assertIs<CampusAuthUiState.Authenticated>(it.repo.authUiState.value)
            assertFalse(it.status.sessionKickedOut || it.status.isAutoLoggingIn)
            assertNull(it.status.lastFailure)
        }
    }

    @Test fun silentCaptchaWaitsForOneTapToPresentChallengeAndNeverPosts() = runBlocking {
        for (slider in listOf(true, false)) {
            storage.write(ns, "academicCacheScope", "kept")
            val marker = if (slider) "<input id='isSliderCaptcha' value='true'>" else "<img id='captchaImg' src='picture'>"
            Fixture { request ->
                assertEquals(HttpMethod.Get, request.method)
                respond(form + marker)
            }.use {
                it.save()
                it.repo.restoreSession()
                assertIs<CampusAuthUiState.SignedOut>(it.repo.authUiState.value)
                assertEquals(if (slider) AutoLoginFailureReason.WEB_VERIFICATION else AutoLoginFailureReason.IMAGE_CAPTCHA,
                    it.status.lastFailure?.reason)
                it.repo.triggerAutoLogin()
                if (slider) {
                    val web = assertIs<CampusAuthUiState.WebLoginRequired>(it.repo.authUiState.value)
                    assertEquals(cas, web.loginUrl)
                    assertEquals("", web.studentId)
                } else {
                    val image = assertIs<CampusAuthUiState.CaptchaRequired>(it.repo.authUiState.value)
                    assertEquals(student, image.studentId)
                    it.repo.openWebLogin(image.studentId, true)
                    assertEquals("", assertIs<CampusAuthUiState.WebLoginRequired>(it.repo.authUiState.value).studentId)
                }
                assertFalse(it.status.isAutoLoginPaused)
                assertEquals("kept", it.repo.cacheScope.value)
                it.repo.signOut()
            }
        }
    }

    @Test fun intermittentFailuresAreSanitizedAndCanBeRetried() = runBlocking {
        storage.write(ns, "academicCacheScope", "kept")
        var failure: AutoLoginFailureReason? = null
        Fixture { request ->
            when (failure) {
                AutoLoginFailureReason.VPN_CONFLICT, AutoLoginFailureReason.NETWORK -> throw IOException(secret)
                AutoLoginFailureReason.TIMEOUT -> throw HttpRequestTimeoutException(request)
                AutoLoginFailureReason.SERVICE -> respond(secret, HttpStatusCode.ServiceUnavailable)
                else -> if (request.method == HttpMethod.Get) respond(form) else respond("登录成功", headers = grant)
            }
        }.use {
            it.save()
            for (reason in listOf(AutoLoginFailureReason.NETWORK, AutoLoginFailureReason.TIMEOUT,
                AutoLoginFailureReason.SERVICE, AutoLoginFailureReason.VPN_CONFLICT)) {
                failure = reason
                vpnSignal = reason == AutoLoginFailureReason.VPN_CONFLICT
                it.repo.restoreSession()
                assertEquals(reason, it.status.lastFailure?.reason)
                assertFalse(it.status.isAutoLoginPaused)
                assertFalse(secret in it.repo.authUiState.value.toString() + it.status + logs.exportText())
                assertEquals("kept", it.repo.cacheScope.value)
            }
            assertIs<CampusAuthUiState.VpnConflict>(it.repo.authUiState.value)
            failure = null
            it.repo.triggerAutoLogin()
            assertNull(it.status.lastFailure)
            assertEquals(CampusAuthSessionState.Authenticated, it.repo.state.value)
        }
    }

    @Test fun autoAndForcedVpnStartAtGatewayFollowTicketAndValidateEhallBeforeSuccess() = runBlocking {
        val gatewayCas = wrd.rewrite("$cas?service=" + WEBVPN_LOGIN_URL.encodeURLParameter())
        val callback = "$WEBVPN_LOGIN_URL&ticket=ST-fixture"
        for (mode in listOf(CampusNetworkMode.AUTO, CampusNetworkMode.WEBVPN)) {
            var posts = 0
            var validated = false
            Fixture { request ->
                when (request.url.toString()) {
                    cas -> {
                        assertEquals(CampusNetworkMode.AUTO, mode)
                        throw IOException("direct unavailable")
                    }
                    WEBVPN_LOGIN_URL -> respondRedirect(gatewayCas)
                    gatewayCas -> if (request.method == HttpMethod.Get) respond(form) else {
                        posts++
                        val encodedGateway = "77726476706e69737468656265737421e7f2438a373e2645741bc7a99c406d3610"
                        val location = if (mode == CampusNetworkMode.AUTO) callback else
                            "https://webvpn.ujs.edu.cn/https/$encodedGateway/login?cas_login=true&ticket=ST-fixture"
                        respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, location))
                    }
                    callback -> respond("portal", headers = headersOf(HttpHeaders.SetCookie, "gateway=fixture; Secure; Path=/"))
                    else -> {
                        assertEquals(HttpMethod.Get, request.method)
                        assertTrue(request.url.parameters["service"].orEmpty().startsWith("http://ehall.ujs.edu.cn/"))
                        assertContains(request.headers[HttpHeaders.Cookie].orEmpty(), "gateway=fixture")
                        validated = true
                        respond("登录成功")
                    }
                }
            }.use {
                it.repo.setNetworkMode(mode)
                it.save(login = true)
                assertTrue(validated, "route=$mode posts=$posts ${it.status.lastFailure} ${logs.exportText()}")
                assertEquals(1, posts)
                assertEquals(CampusNetworkMode.WEBVPN, it.repo.sessionRoute)
                assertEquals(CampusAuthSessionState.Authenticated, it.repo.state.value)
                it.repo.signOut()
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
        for (scenario in listOf("wrong", "callback", "portal")) {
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
                it.save(login = true)
                assertEquals(if (scenario == "wrong") 0 else 1, posts)
                assertEquals(AutoLoginFailureReason.SERVICE, it.status.lastFailure?.reason)
                assertNull(it.repo.cacheScope.value)
                assertNotEquals(CampusAuthSessionState.Authenticated, it.repo.state.value)
                it.repo.signOut()
            }
        }
    }

    @Test fun overlappingRecoveryDoesNotRepeatPostOrExposeRevokedLease() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var posts = 0
        Fixture { request ->
            if (request.method == HttpMethod.Get) respond(form) else {
                if (++posts == 2) {
                    entered.complete(Unit)
                    release.await()
                }
                respond("登录成功", headers = grant)
            }
        }.use { f ->
            f.save(login = true)
            val scope = assertNotNull(f.repo.cacheScope.value)
            val feature = CampusFeatureCookies(f.cookies, StorageNamespace.ACADEMIC, f.repo)
            val first = async { f.repo.revalidateSession(scope, CampusNetworkMode.AUTO, false) }
            try {
                withTimeout(5_000) { entered.await() }
                assertTrue(f.status.isAutoLoggingIn)
                assertFailsWith<CampusFailure> { feature.lease { error("Revoked lease") } }
                val second = async(start = CoroutineStart.UNDISPATCHED) {
                    f.repo.revalidateSession(scope, CampusNetworkMode.AUTO, false)
                }
                release.complete(Unit)
                awaitAll(first, second)
            } finally {
                release.complete(Unit)
            }
            assertEquals(2, posts)
            assertEquals(CampusAuthSessionState.Authenticated, f.repo.state.value)
            assertFalse(f.status.isAutoLoggingIn)
            assertNull(storage.read(ns, "autoLoginPaused"))
        }
    }

    @Test fun cancellationDuringSubmissionCannotRetryUnconfirmedPasswordAfterRestart() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        storage.write(ns, "academicCacheScope", "kept")
        Fixture { request ->
            if (request.method == HttpMethod.Get) respond(form) else {
                entered.complete(Unit)
                awaitCancellation()
            }
        }.use { f ->
            f.save()
            val attempt = launch { f.repo.restoreSession() }
            withTimeout(5_000) { entered.await() }
            attempt.cancelAndJoin()
            assertFalse(f.status.isAutoLoggingIn)
            assertTrue(f.status.isAutoLoginPaused)
            assertEquals(CampusAuthSessionState.Expired, f.repo.state.value)
        }
        Fixture { error("Must await explicit action") }.use { f ->
            f.repo.restoreSession()
            assertTrue(f.status.isAutoLoginPaused)
            assertEquals("kept", f.repo.cacheScope.value)
            f.save()
            assertFalse(f.status.isAutoLoginPaused)
        }
    }

    @Test fun failedPostNeverReplaysOnWebVpnAndRemainsRetryable() = runBlocking {
        var posts = 0
        Fixture { request ->
            assertEquals("pass.ujs.edu.cn", request.url.host)
            if (request.method == HttpMethod.Get) respond(form) else {
                if (++posts == 1) throw IOException(secret)
                respond("登录成功", headers = grant)
            }
        }.use { f ->
            f.save(login = true)
            assertEquals(1, posts)
            assertEquals(AutoLoginFailureReason.NETWORK, f.status.lastFailure?.reason)
            assertNull(storage.read(ns, "autoLoginPaused"))
            f.repo.triggerAutoLogin()
            assertEquals(2, posts)
            assertNull(f.status.lastFailure)
        }
    }

    @Test fun corruptedRecordCannotLeakOrBlockLogout() = runBlocking {
        storage.write(ns, "autoLoginCredentials", "{invalid-$secret")
        storage.write(ns, "autoLoginEnabled", "true")
        storage.write(ns, "academicCacheScope", "kept")
        Fixture { error("No valid password") }.use { f ->
            f.repo.restoreSession()
            assertFalse(f.status.hasSavedCredentials || f.status.autoLoginEnabled)
            assertFalse(secret in logs.exportText() + f.status + f.repo.authUiState.value)
            assertTrue(f.status.shouldPromptSetup)
            f.repo.signOut()
            assertNull(storage.read(ns, "autoLoginCredentials"))
        }
    }

    @Test fun leavingAuthDiscardsOnlyThePasswordRetryWithoutChangingState() = runBlocking {
        val conflict = CampusAuthUiState.VpnConflict(DomainError.VpnConflict("fixture", true), CampusNetworkMode.AUTO)
        val ui = MutableStateFlow<CampusAuthUiState>(conflict)
        val calls = Channel<String>(Channel.UNLIMITED)
        val repo = object : CampusAuthRepository by StubCampusAuthRepository() {
            override val authUiState = ui
            override suspend fun login(studentId: String, password: String, rememberAccount: Boolean,
                captchaCode: String?, ignoreVpnConflict: Boolean) {
                calls.send("native-$ignoreVpnConflict")
            }
            override suspend fun openWebLogin(studentId: String, rememberAccount: Boolean, ignoreVpnConflict: Boolean) {
                calls.send("web-$ignoreVpnConflict")
            }
            override suspend fun triggerAutoLogin(ignoreVpnConflict: Boolean) { calls.send("auto-$ignoreVpnConflict") }
            override suspend fun restoreSession() { calls.send("restore") }
            override suspend fun restoreSessionIgnoringVpnConflict() { calls.send("restore-ignored") }
        }
        val vm = CampusAuthViewModel(repo)
        suspend fun dispatch(event: CampusAuthUiEvent, expected: String) {
            vm.onEvent(event)
            assertEquals(expected, withTimeout(5_000) { calls.receive() })
        }
        dispatch(CampusAuthUiEvent.SubmitLogin(student, secret, false, "code"), "native-false")
        dispatch(CampusAuthUiEvent.RetryAfterVpnConflict, "native-false")
        vm.clearPendingLoginRetry()
        vm.clearPendingLoginRetry()
        assertSame(conflict, vm.state.value)
        dispatch(CampusAuthUiEvent.IgnoreVpnConflictAndRetry, "restore-ignored")
        dispatch(CampusAuthUiEvent.SubmitLogin(student, secret, false, null), "native-false")
        dispatch(CampusAuthUiEvent.IgnoreVpnConflictAndRetry, "native-true")
        vm.clearPendingLoginRetry()
        dispatch(CampusAuthUiEvent.RetryAfterVpnConflict, "restore")
        dispatch(CampusAuthUiEvent.OpenWebLogin("", false), "web-false")
        vm.clearPendingLoginRetry()
        dispatch(CampusAuthUiEvent.IgnoreVpnConflictAndRetry, "web-true")
        dispatch(CampusAuthUiEvent.TriggerAutoLogin, "auto-false")
        vm.clearPendingLoginRetry()
        dispatch(CampusAuthUiEvent.IgnoreVpnConflictAndRetry, "auto-true")
        val active = CampusAuthUiState.Authenticated(student, CampusNetworkMode.AUTO)
        ui.value = active
        withTimeout(5_000) { vm.state.first { it === active } }
        vm.clearPendingLoginRetry()
        assertSame(active, vm.state.value)
    }

    @Test fun dismissingWhileLoginIsQueuedCannotRearmAPasswordRetry() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val submitted = CompletableDeferred<Unit>()
        val retried = CompletableDeferred<Boolean>()
        val repo = object : CampusAuthRepository by StubCampusAuthRepository() {
            override val authUiState = MutableStateFlow<CampusAuthUiState>(
                CampusAuthUiState.VpnConflict(DomainError.VpnConflict("fixture", true), CampusNetworkMode.AUTO))
            override suspend fun dismissAutoLoginPrompt() = gate.await()
            override suspend fun login(studentId: String, password: String, rememberAccount: Boolean,
                captchaCode: String?, ignoreVpnConflict: Boolean) {
                if (!submitted.complete(Unit)) retried.complete(true)
            }
            override suspend fun restoreSession() { retried.complete(false) }
        }
        val vm = CampusAuthViewModel(repo)
        vm.onEvent(CampusAuthUiEvent.DismissAutoLoginPrompt)
        vm.onEvent(CampusAuthUiEvent.SubmitLogin(student, secret, false, null))
        vm.clearPendingLoginRetry()
        gate.complete(Unit)
        withTimeout(5_000) { submitted.await() }
        vm.onEvent(CampusAuthUiEvent.RetryAfterVpnConflict)
        assertFalse(withTimeout(5_000) { retried.await() })
    }

    @Test fun failedDismissalRemainsPendingUntilSecureWriteSucceeds() = runBlocking {
        storage.write(ns, "academicCacheScope", "fixture")
        var unavailable = true
        val flaky = object : SecureStorage by storage {
            override suspend fun write(namespace: StorageNamespace, key: String, value: String) {
                if (unavailable && key == "autoLoginPromptDismissed") throw IOException("fixture")
                storage.write(namespace, key, value)
            }
        }
        val store = CampusAutoLoginStore(flaky)
        store.hydrate("fixture")
        assertFailsWith<IOException> { store.dismiss() }
        store.authenticated()
        assertTrue(store.status.value.shouldPromptSetup)
        assertNull(storage.read(ns, "autoLoginPromptDismissed"))
        unavailable = false
        store.dismiss()
        assertFalse(store.status.value.shouldPromptSetup)
        assertEquals("true", storage.read(ns, "autoLoginPromptDismissed"))
    }

    @Test fun viewModelDispatchAndPreviewAreSecretFree() = runBlocking {
        val submit = CampusAuthUiEvent.SubmitLogin(student, secret, false, null)
        val save = CampusAuthUiEvent.SaveAutoLoginCredentials(student, secret, false, false)
        for (event in listOf(submit, save, SavedCampusLogin(student, secret))) {
            assertContains(event.toString(), "[REDACTED]")
            assertFalse(secret in event.toString() || student in event.toString())
        }
        val repo = StubCampusAuthRepository()
        val vm = CampusAuthViewModel(repo)
        withTimeout(5_000) {
            vm.onEvent(CampusAuthUiEvent.DebugSetState(CampusAuthPreset.AUTHENTICATED))
            vm.autoLoginStatus.first { it.shouldPromptSetup }
            assertFalse(repo.autoLoginStatus.value.hasLoggedInBefore)
            vm.onEvent(save)
            vm.autoLoginStatus.first { it.hasSavedCredentials }
            vm.onEvent(CampusAuthUiEvent.SetAutoLoginEnabled(true))
            vm.autoLoginStatus.first { it.autoLoginEnabled }
            vm.onEvent(CampusAuthUiEvent.TriggerAutoLogin)
            vm.autoLoginStatus.first { it.lastFailure != null }
            vm.onEvent(CampusAuthUiEvent.ClearSavedAutoLoginCredentials)
            vm.autoLoginStatus.first { !it.hasSavedCredentials }
        }
        Unit
    }
}
