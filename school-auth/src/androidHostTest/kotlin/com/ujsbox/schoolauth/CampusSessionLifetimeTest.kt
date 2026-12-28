package com.ujsbox.schoolauth

import com.ujsbox.core.network.*
import com.ujsbox.core.storage.*
import io.ktor.client.*
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.http.*
import java.io.IOException
import kotlin.test.*
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

class CampusSessionLifetimeTest {
    private val ns = StorageNamespace.SCHOOL_AUTH
    private val cas = Url("https://pass.ujs.edu.cn/cas/login")
    private val gateway = Url("https://webvpn.ujs.edu.cn/")
    private val grant = SyncedWebCookie("CASTGC", "fixture", cas.host, "/cas", true, true)
    private val form = """<input name="execution" value="step"><input id="pwdDefaultEncryptSalt" value="0123456789abcdef">"""
    private val deletion = "CASTGC=; Path=/cas; Secure; Max-Age=0"
    private val storage = InMemorySecureStorage()
    private val clock = TestTimeSource()
    private var now = System.currentTimeMillis()
    private fun advance(duration: Duration) {
        clock += duration
        now += duration.inWholeMilliseconds
    }
    private fun reopen(secure: SecureStorage = storage) = SecureCookiesStorage(secure, ns, clockMillis = { now },
        sharedCookieDomains = setOf("ujs.edu.cn"), persistSessionCookiesTtlMillis = 7L * 24 * 3600 * 1000)

    private inner class Fixture(secure: SecureStorage = storage, handler: MockRequestHandler) : AutoCloseable {
        val jar = reopen(secure)
        private val client = HttpClient(MockEngine(handler)) {
            followRedirects = false
            install(HttpCookies) { storage = jar }
        }
        private val executor = CampusHttpExecutor(IsolatedHttpClient(NetworkNamespace.SCHOOL_AUTH, client, jar),
            object : PlatformNetworkSignalProvider {
                override fun currentSignal() = NetworkSignal(false, false, false)
            }, VpnConflictProbe(), WrdWebVpnUrlRewriter())
        val repo = DefaultCampusAuthRepository(executor, jar, secure).also { it.renewalClock = clock }
        val session = DefaultCampusSessionClient(executor, jar, repo, WrdWebVpnUrlRewriter())
        suspend fun login() {
            repo.completeWebLogin("fixture", false, false, cas.toString(), listOf(grant))
            assertEquals(CampusAuthSessionState.Authenticated, repo.state.value)
        }
        override fun close() = client.close()
    }

    @Test fun modeSwitchIsCancelledBySignOut() = interruptSwitch(CampusAuthUiEvent.SignOut)
    @Test fun modeSwitchIsCancelledByRefresh() = interruptSwitch(CampusAuthUiEvent.RefreshSession)
    @Test fun modeSwitchIsCancelledByNewRoute() =
        interruptSwitch(CampusAuthUiEvent.SelectNetworkMode(CampusNetworkMode.WEBVPN))
    @Test fun selectingSameRouteAfterCancellationFinishesTheCheck() =
        interruptSwitch(CampusAuthUiEvent.SelectNetworkMode(CampusNetworkMode.CAMPUS_DIRECT))

    private fun interruptSwitch(next: CampusAuthUiEvent) = runBlocking<Unit> {
        val entered = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        var calls = 0
        Fixture {
            if (++calls == 2) {
                entered.complete(Unit)
                try { awaitCancellation() } finally { cancelled.complete(Unit) }
            }
            respond("登录成功")
        }.use { f ->
            f.login()
            f.jar.addCookie(gateway, Cookie("gateway", "fixture", path = "/", secure = true))
            val scope = assertNotNull(f.repo.cacheScope.value)
            val generation = assertNotNull(f.repo.privateCacheScope.value)
            val vm = CampusAuthViewModel(f.repo)
            vm.onEvent(CampusAuthUiEvent.SelectNetworkMode(CampusNetworkMode.CAMPUS_DIRECT))
            withTimeout(5_000) { entered.await() }
            vm.onEvent(next)
            withTimeout(5_000) {
                cancelled.await()
                if (next == CampusAuthUiEvent.SignOut) {
                    vm.state.first { it is CampusAuthUiState.SignedOut }
                    assertEquals(CampusAuthSessionState.SignedOut, f.repo.state.value)
                    assertNull(f.repo.cacheScope.first())
                    assertNull(f.repo.privateCacheScope.first())
                    assertNull(storage.read(ns, "sessionStudentId"))
                    assertTrue(reopen().get(cas).isEmpty())
                    assertEquals(2, calls)
                } else {
                    val route = (next as? CampusAuthUiEvent.SelectNetworkMode)?.mode ?: CampusNetworkMode.CAMPUS_DIRECT
                    vm.state.first { it is CampusAuthUiState.Authenticated && it.networkMode == route }
                    assertEquals(route, f.repo.sessionRoute)
                    assertEquals(scope, f.repo.cacheScope.value)
                    assertEquals(generation, f.repo.privateCacheScope.value)
                    assertEquals(3, calls)
                }
            }
        }
    }

    @Test fun coldStartWaitsForBothScopesAndDoesNotWaitForCas() = runBlocking {
        Fixture { respond("登录成功") }.use { it.login() }
        val profile = assertNotNull(storage.read(ns, "academicCacheScope"))
        val generation = assertNotNull(storage.read(ns, "privateCacheScope"))
        val reading = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val validating = CompletableDeferred<Unit>()
        val delayed = object : SecureStorage by storage {
            override suspend fun read(namespace: StorageNamespace, key: String): String? {
                if (key == "privateCacheScope") {
                    reading.complete(Unit)
                    resume.await()
                }
                return storage.read(namespace, key)
            }
        }
        Fixture(delayed) {
            validating.complete(Unit)
            awaitCancellation()
        }.use { f ->
            withTimeout(5_000) {
                val first = async(start = CoroutineStart.UNDISPATCHED) { f.session.cacheScope.first() }
                val privateFirst = async(start = CoroutineStart.UNDISPATCHED) { f.repo.privateCacheScope.first() }
                val restore = launch { f.repo.restoreSession() }
                reading.await()
                assertFalse(first.isCompleted)
                assertTrue(f.session.cacheScope.replayCache.isEmpty())
                assertTrue(f.repo.privateCacheScope.replayCache.isEmpty())
                assertFalse(privateFirst.isCompleted)
                assertFalse(validating.isCompleted)
                resume.complete(Unit)
                validating.await()
                assertEquals(profile, first.await())
                assertEquals(generation, privateFirst.await())
                assertEquals(profile, f.session.cacheScope.value)
                restore.cancelAndJoin()
                f.repo.signOut()
                assertNull(f.session.cacheScope.first())
                assertNull(f.repo.privateCacheScope.first())
            }
        }
    }

    @Test fun cancellingSignOutAfterRevocationStartsCannotResurrectTheSession() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val delayed = object : SecureStorage by storage {
            override suspend fun delete(namespace: StorageNamespace, key: String) {
                if (key == "privateCacheScope") {
                    started.complete(Unit)
                    release.await()
                }
                storage.delete(namespace, key)
            }
        }
        Fixture { respond("登录成功") }.use { it.login() }
        Fixture(delayed) { error("A signed-out session cannot revalidate") }.use { f ->
            val logout = launch { f.repo.signOut() }
            try {
                withTimeout(5_000) { started.await() }
                logout.cancel()
            } finally {
                release.complete(Unit)
            }
            logout.join()
            assertTrue(logout.isCancelled)
            f.repo.restoreSession()
            assertIs<CampusAuthUiState.SignedOut>(f.repo.authUiState.value)
            assertNull(storage.read(ns, "sessionStudentId"))
            assertNull(storage.read(ns, "academicCacheScope"))
            assertNull(storage.read(ns, "privateCacheScope"))
            assertTrue(reopen().get(cas).isEmpty())
        }
    }

    @Test fun storageFailureOnFirstReadDoesNotEmitSignOutAndRefreshRetries() = runBlocking {
        storage.write(ns, "academicCacheScope", "fixture-scope")
        var unavailable = true
        val flaky = object : SecureStorage by storage {
            override suspend fun read(namespace: StorageNamespace, key: String): String? {
                if (unavailable) throw IOException("fixture")
                return storage.read(namespace, key)
            }
        }
        Fixture(flaky) { error("No network expected") }.use { f ->
            withTimeout(5_000) {
                val first = async { f.session.cacheScope.first() }
                f.repo.authUiState.first { it is CampusAuthUiState.Error }
                assertFalse(first.isCompleted)
                unavailable = false
                f.repo.restoreSession()
                assertEquals("fixture-scope", first.await())
                assertNull(f.repo.privateCacheScope.first())
            }
        }
    }

    @Test fun cancelledScopeReadCanRetryAndSavedIdReadIsCancellable() = runBlocking {
        val delayed = object : SecureStorage by storage {
            var blocked = true
            override suspend fun read(namespace: StorageNamespace, key: String): String? {
                if (blocked) awaitCancellation()
                return storage.read(namespace, key)
            }
        }
        Fixture(delayed) { error("No network expected") }.use { f ->
            withTimeout(5_000) {
                val scope = async(start = CoroutineStart.UNDISPATCHED) { f.repo.cacheScope.first() }
                val id = async(start = CoroutineStart.UNDISPATCHED) { f.repo.savedStudentId() }
                assertFalse(scope.isCompleted)
                assertFalse(id.isCompleted)
                scope.cancelAndJoin()
                id.cancelAndJoin()
                delayed.blocked = false
                assertNull(f.repo.cacheScope.first())
                assertEquals("", f.repo.savedStudentId())
            }
        }
    }

    @Test fun errorsAndCaptivePortalCannotReplaceOrDeletePersistedGrant() = runBlocking {
        var calls = 0
        Fixture { request ->
            assertEquals("CASTGC=fixture", request.headers[HttpHeaders.Cookie])
            val clear = headersOf(HttpHeaders.SetCookie, deletion)
            when (++calls) {
                1, 7 -> respond("登录成功")
                2 -> respond(form, HttpStatusCode.Forbidden, clear)
                3 -> respond(form, HttpStatusCode.ServiceUnavailable, clear)
                4 -> respond("<input type=password>", headers = clear)
                5 -> respond("maintenance", headers = headersOf(HttpHeaders.SetCookie,
                    "CASTGC=replacement; Path=/cas; Secure; Max-Age=5"))
                else -> throw IOException("synthetic disconnect")
            }
        }.use { f ->
            f.login()
            val profile = assertNotNull(f.repo.cacheScope.value)
            val data = storage.read(ns, "http_cookies")
            repeat(5) {
                assertFailsWith<CampusFailure> { f.repo.revalidateSession(profile, CampusNetworkMode.AUTO, false) }
                assertEquals(CampusAuthSessionState.Authenticated, f.repo.state.value)
                assertEquals(data, storage.read(ns, "http_cookies"))
                assertEquals("fixture", reopen().get(cas).single().value)
                assertEquals("fixture", storage.read(ns, "sessionStudentId"))
            }
            f.repo.restoreSession()
            assertIs<CampusAuthUiState.Authenticated>(f.repo.authUiState.value)
            assertEquals(7, calls)
        }
    }

    @Test fun redirectCookieIsVisibleToNextHopButNotCommittedOnDisconnectOrCancellation() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        var calls = 0
        Fixture { request ->
            when (++calls) {
                1 -> respond("登录成功")
                2, 4, 6 -> {
                    assertEquals("CASTGC=fixture", request.headers[HttpHeaders.Cookie])
                    respond("", HttpStatusCode.Found, headersOf(
                        HttpHeaders.SetCookie to listOf("CASTGC=rotated; Path=/cas; Secure; Max-Age=3600"),
                        HttpHeaders.Location to listOf("/cas/continue")))
                }
                else -> {
                    assertEquals("CASTGC=rotated", request.headers[HttpHeaders.Cookie])
                    assertEquals("fixture", reopen().get(cas).single().value)
                    when (calls) {
                        3 -> throw IOException("interrupted")
                        5 -> { entered.complete(Unit); awaitCancellation() }
                        else -> respond("登录成功")
                    }
                }
            }
        }.use { f ->
            f.login()
            f.repo.restoreSession()
            assertIs<CampusAuthUiState.Error>(f.repo.authUiState.value)
            val check = launch { f.repo.restoreSession() }
            withTimeout(5_000) { entered.await() }
            assertEquals("fixture", f.jar.get(cas).single().value)
            check.cancelAndJoin()
            assertEquals("fixture", reopen().get(cas).single().value)
            f.repo.restoreSession()
            assertEquals("rotated", reopen().get(cas).single().value)
        }
    }

    @Test fun autoUsesExistingGatewayAfterServiceFailureAndPreservesBothOnGateway401() = runBlocking {
        var calls = 0
        Fixture { request ->
            when (++calls) {
                1 -> respond("登录成功")
                2, 5 -> {
                    assertEquals("CASTGC=fixture", request.headers[HttpHeaders.Cookie])
                    respond("", HttpStatusCode.ServiceUnavailable, headersOf(HttpHeaders.SetCookie, deletion))
                }
                else -> {
                    assertEquals("gateway=fixture", request.headers[HttpHeaders.Cookie])
                    if (calls == 3) respond("登录成功")
                    else respond("", HttpStatusCode.Unauthorized,
                        headersOf(HttpHeaders.SetCookie, "gateway=; Secure; Path=/; Max-Age=0"))
                }
            }
        }.use { f ->
            f.login()
            f.jar.addCookie(gateway, Cookie("gateway", "fixture", path = "/", secure = true))
            f.repo.restoreSession()
            assertEquals(CampusNetworkMode.WEBVPN, f.repo.sessionRoute)
            f.repo.restoreSession()
            assertEquals(5, calls)
            assertEquals(CampusAuthSessionState.Authenticated, f.repo.state.value)
            assertEquals("fixture", reopen().get(cas).single().value)
            assertEquals("fixture", reopen().get(gateway).single().value)
        }
    }

    @Test fun backgroundingCancelsAnInFlightRenewalWithoutLosingTheGrant() = runBlocking {
        var calls = 0
        val entered = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        Fixture {
            if (++calls == 1) respond("登录成功") else {
                entered.complete(Unit)
                try { awaitCancellation() } finally { stopped.complete(Unit) }
            }
        }.use { f ->
            f.login()
            val vm = CampusAuthViewModel(f.repo)
            advance(1.hours)
            vm.setForeground(true)
            vm.setForeground(true)
            withTimeout(5_000) { entered.await() }
            vm.setForeground(false)
            withTimeout(5_000) { stopped.await() }
            assertEquals(2, calls)
            assertEquals("fixture", reopen().get(cas).single().value)
            assertEquals(CampusAuthSessionState.Authenticated, f.repo.state.value)
        }
    }

    @Test fun shortGrantIsCheckedBeforeExpiryAndNoServerRenewalMeansNoExtension() = runBlocking {
        var calls = 0
        Fixture {
            if (++calls == 1) respond("登录成功", headers = headersOf(HttpHeaders.SetCookie,
                "CASTGC=fixture; Path=/cas; Secure; Max-Age=60"))
            else respond("登录成功")
        }.use { f ->
            f.login()
            assertEquals(30_000L, f.repo.refreshIfDue())
            advance(30.seconds)
            f.repo.refreshIfDue()
            assertEquals(2, calls)
            assertEquals(30_000L, reopen().timingFor(cas, "CASTGC")?.remainingMillis)
            advance(30.seconds)
            f.repo.refreshIfDue()
            assertEquals(CampusAuthSessionState.Expired, f.repo.state.value)
            assertEquals(2, calls)
        }
    }

    @Test fun foregroundRenewsOnlyWhenDueAndHonorsRealExpiry() = runBlocking {
        var calls = 0
        Fixture {
            when (++calls) {
                2 -> respond("", HttpStatusCode.BadGateway, headersOf(HttpHeaders.SetCookie, deletion))
                4 -> respond(form)
                else -> respond("登录成功", headers = headersOf(HttpHeaders.SetCookie,
                    "CASTGC=fixture; Path=/cas; Secure; Max-Age=3600"))
            }
        }.use { f ->
            f.login()
            advance(29.minutes)
            f.repo.refreshIfDue()
            assertEquals(1, calls)
            advance(1.minutes)
            f.repo.refreshIfDue()
            assertIs<CampusAuthUiState.Authenticated>(f.repo.authUiState.value)
            assertContains(assertIs<CampusSessionDiagnosticsUiState.Content>(
                f.repo.sessionDiagnostics.first()).lastFailureText, "502")
            f.repo.refreshIfDue()
            assertEquals(2, calls)
            advance(5.minutes)
            f.repo.refreshIfDue()
            advance(26.minutes)
            assertEquals(34.minutes.inWholeMilliseconds, reopen().timingFor(cas, "CASTGC")?.remainingMillis)
            advance(4.minutes)
            f.repo.refreshIfDue()
            assertEquals(CampusAuthSessionState.Expired, f.repo.state.value)
            assertTrue(reopen().get(cas).isEmpty())
            assertNull(storage.read(ns, "sessionStudentId"))
            assertContains(assertIs<CampusAuthUiState.SignedOut>(f.repo.authUiState.value).noticeMessage.orEmpty(), "重新认证")
        }
    }

    @Test fun actualServerReissueSurvivesDaysAndRestartWithoutExtendingLastGrant() = runBlocking {
        val handler: MockRequestHandler = {
            respond("登录成功", headers = headersOf(HttpHeaders.SetCookie,
                "CASTGC=fixture; Path=/cas; Secure; Max-Age=86400"))
        }
        Fixture(handler = handler).use { f ->
            f.login()
            repeat(6) {
                advance(12.hours)
                f.repo.refreshIfDue()
                assertEquals(CampusAuthSessionState.Authenticated, f.repo.state.value)
                assertEquals(24.hours.inWholeMilliseconds, reopen().timingFor(cas, "CASTGC")?.remainingMillis)
            }
        }
        advance(23.hours)
        Fixture { respond("登录成功") }.use { f ->
            f.repo.restoreSession()
            assertEquals(CampusAuthSessionState.Authenticated, f.repo.state.value)
            advance(1.hours)
            f.repo.restoreSession()
            assertEquals(CampusAuthSessionState.Expired, f.repo.state.value)
        }
    }

    @Test fun failedLoginAttemptNeverReusesOrErasesPreviousOwner() = runBlocking {
        var calls = 0
        Fixture { request ->
            when (++calls) {
                1 -> respond("登录成功")
                2 -> { assertNull(request.headers[HttpHeaders.Cookie]); respond("", HttpStatusCode.BadGateway) }
                3 -> { assertNull(request.headers[HttpHeaders.Cookie]); respond(form) }
                4 -> throw IOException("interrupted")
                else -> {
                    assertEquals("CASTGC=other", request.headers[HttpHeaders.Cookie])
                    respond("", HttpStatusCode.ServiceUnavailable)
                }
            }
        }.use { f ->
            f.login()
            val generation = assertNotNull(f.repo.privateCacheScope.value)
            f.repo.openWebLogin("other", false)
            f.repo.login("other", "example", false, null)
            f.repo.completeWebLogin("other", false, false, cas.toString(), listOf(grant.copy(value = "other")))
            assertEquals(5, calls)
            assertEquals(generation, f.repo.privateCacheScope.value)
            assertEquals("fixture", storage.read(ns, "sessionStudentId"))
            assertEquals("fixture", reopen().get(cas).single().value)
        }
    }
}
