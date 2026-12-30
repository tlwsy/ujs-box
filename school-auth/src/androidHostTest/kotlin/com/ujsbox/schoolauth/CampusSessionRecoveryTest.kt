package com.ujsbox.schoolauth

import com.ujsbox.core.network.*
import com.ujsbox.core.storage.*
import io.ktor.client.*
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.request.*
import io.ktor.http.*
import java.io.IOException
import kotlin.test.*
import kotlin.time.Duration.Companion.hours
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

class CampusSessionRecoveryTest : CampusAutoLoginFixture() {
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

    @Test fun renewedChallengesDoNotPauseSavedLoginButCredentialsAndLockoutStillDo() = runBlocking {
        val imageForm = form + "<img id='captchaImg' src='picture'>"
        suspend fun checkResponse(status: HttpStatusCode, message: String, renewed: String, expected: AutoLoginFailureReason) {
            var posts = 0
            Fixture { request ->
                if (request.method == HttpMethod.Get) respond(form)
                else {
                    posts++
                    respond(renewed + "<span class='auth_error'>$message</span>", status)
                }
            }.use { f ->
                f.save(login = true)
                assertEquals(1, posts)
                assertEquals(expected, f.status.lastFailure?.reason, "$status $message")
                val pause = expected == AutoLoginFailureReason.INVALID_CREDENTIALS || expected == AutoLoginFailureReason.ACCOUNT_LOCKED
                assertEquals(pause, f.status.isAutoLoginPaused)
                assertEquals(expected.name.takeIf { pause }, storage.read(ns, "autoLoginPaused"))
                assertNotEquals(CampusAuthSessionState.Authenticated, f.repo.state.value)
                assertNull(f.status.pendingCredentialSave)
                f.repo.signOut()
            }
        }
        for (status in listOf(HttpStatusCode.OK, HttpStatusCode.Unauthorized)) {
            checkResponse(status, "验证码认证失败", multiTabCasPage, AutoLoginFailureReason.WEB_VERIFICATION)
            checkResponse(status, "滑块验证失败", multiTabCasPage, AutoLoginFailureReason.WEB_VERIFICATION)
            checkResponse(status, "验证码错误", imageForm, AutoLoginFailureReason.IMAGE_CAPTCHA)
            checkResponse(status, "用户名或密码错误", multiTabCasPage, AutoLoginFailureReason.INVALID_CREDENTIALS)
        }
        checkResponse(HttpStatusCode.Unauthorized, "", multiTabCasPage, AutoLoginFailureReason.INVALID_CREDENTIALS)
        checkResponse(HttpStatusCode.Unauthorized, "", "", AutoLoginFailureReason.INVALID_CREDENTIALS)
        checkResponse(HttpStatusCode.TooManyRequests, "验证码错误", imageForm, AutoLoginFailureReason.ACCOUNT_LOCKED)
        checkResponse(HttpStatusCode.OK, "验证码错误次数过多，账号已锁定", imageForm, AutoLoginFailureReason.ACCOUNT_LOCKED)
        checkResponse(HttpStatusCode.BadGateway, "验证码认证失败", imageForm, AutoLoginFailureReason.SERVICE)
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
}
