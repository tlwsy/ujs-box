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
import kotlin.test.*
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TestTimeSource
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

abstract class CampusAutoLoginFixture {
    protected val ns = StorageNamespace.SCHOOL_AUTH
    protected val storage = InMemorySecureStorage()
    protected val clock = TestTimeSource()
    protected val logs = DiagnosticLogStore()
    protected val cas = "https://pass.ujs.edu.cn/cas/login"
    protected val form = """<input name="execution" value="fixture"><input id="pwdEncryptSalt" value="0123456789abcdef">"""
    protected val grant = headersOf(HttpHeaders.SetCookie, "CASTGC=fixture; Secure; Path=/cas; Max-Age=3600")
    protected val student = "fixture-account"
    protected val secret = "fixture-sensitive-value"
    protected val wrd = WrdWebVpnUrlRewriter()
    protected var vpnSignal = false

    protected inner class Fixture(backing: SecureStorage, handler: MockRequestHandler) : AutoCloseable {
        constructor(handler: MockRequestHandler) : this(storage, handler)
        val cookies = SecureCookiesStorage(backing, ns)
        private val client = HttpClient(MockEngine(handler)) {
            followRedirects = false
            install(HttpCookies) { storage = cookies }
        }
        private val executor = CampusHttpExecutor(IsolatedHttpClient(NetworkNamespace.SCHOOL_AUTH, client, cookies),
            object : PlatformNetworkSignalProvider {
                override fun currentSignal() = NetworkSignal(vpnSignal, false, false)
            }, VpnConflictProbe(), wrd, logs)
        val repo = DefaultCampusAuthRepository(executor, cookies, backing, logs).also { it.renewalClock = clock }
        val status get() = repo.autoLoginStatus.value
        suspend fun save(enable: Boolean = true, login: Boolean = false) =
            repo.saveAutoLoginCredentials(student, secret, enable, login)
        override fun close() = client.close()
    }
}

class CampusAutoLoginTest : CampusAutoLoginFixture() {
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
            assertFalse(it.status.shouldPromptSetup)
            assertNotNull(it.status.pendingCredentialSave)
            assertFalse(it.status.hasSavedCredentials)
            it.save(login = true)
            assertNull(it.status.pendingCredentialSave)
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

    private val successfulLogin: MockRequestHandler = { request ->
        if (request.method == HttpMethod.Post) respond("登录成功", headers = grant) else respond(form)
    }

    @Test fun captchaPromptsOnlyAfterVerificationAndViewModelSavesOnceWithoutResubmitting() = runBlocking {
        var posts = 0
        Fixture { request ->
            if (request.method == HttpMethod.Get) respond(form + "<img id='captchaImg' src='picture'>")
            else {
                posts++
                respond("登录成功", headers = grant)
            }
        }.use { f ->
            val vm = CampusAuthViewModel(f.repo)
            withTimeout(5_000) {
                vm.onEvent(CampusAuthUiEvent.SubmitLogin(student, "unused-fixture", false, null))
                vm.state.first { it is CampusAuthUiState.CaptchaRequired }
                assertNull(f.status.pendingCredentialSave)
                vm.onEvent(CampusAuthUiEvent.SubmitLogin(" $student ", secret, false, "code"))
                val status = vm.autoLoginStatus.first { it.pendingCredentialSave != null }
                val prompt = assertNotNull(status.pendingCredentialSave)
                assertFalse(prompt.isUpdate || status.shouldPromptSetup || status.hasSavedCredentials)
                assertEquals(studentHint(student), prompt.studentIdHint)
                assertFalse(student in status.toString())
                assertFalse(secret in status.toString() + f.repo.authUiState.value + logs.exportText())
                assertNull(storage.read(ns, "autoLoginCredentials"))
                vm.onEvent(CampusAuthUiEvent.ConfirmPendingAutoLoginSave(prompt.promptId, true))
                vm.autoLoginStatus.first { it.autoLoginEnabled }
                assertNull(f.status.pendingCredentialSave)
                f.repo.confirmPendingAutoLoginSave(prompt.promptId, false)
                assertTrue(f.status.autoLoginEnabled)
                assertTrue(CampusAutoLoginStore(storage, Mutex()).credentials()?.password == secret)
                assertEquals(1, posts)
                assertEquals("", f.repo.savedStudentId())
            }
        }
    }

    @Test fun updatesCompareBothFieldsAndOldConfirmationsCannotSaveAnotherAccount() = runBlocking {
        Fixture(successfulLogin).use { f ->
            f.save()
            f.repo.login(student, secret, false, null)
            assertNull(f.status.pendingCredentialSave)
            assertFalse(f.status.shouldPromptSetup)
            assertTrue(f.status.autoLoginEnabled)
            val generation = f.repo.privateCacheScope.value
            f.repo.login(student, "$secret-new", false, null)
            val first = assertNotNull(f.status.pendingCredentialSave)
            assertTrue(first.isUpdate)
            assertFalse(f.status.autoLoginEnabled)
            assertTrue(CampusAutoLoginStore(storage, Mutex()).credentials()?.password == secret)
            f.repo.login("other-fixture", secret, false, null)
            val second = assertNotNull(f.status.pendingCredentialSave)
            assertTrue(second.isUpdate)
            assertNotEquals(first.promptId, second.promptId)
            assertNotEquals(generation, f.repo.privateCacheScope.value)
            assertEquals("other-fixture", storage.read(ns, "lastScopeStudentId"))
            f.repo.confirmPendingAutoLoginSave(first.promptId, true)
            f.repo.discardPendingAutoLoginSave(first.promptId)
            assertEquals(second, f.status.pendingCredentialSave)
            assertNull(storage.read(ns, "autoLoginCredentials"))
            f.repo.confirmPendingAutoLoginSave(second.promptId, false)
            assertTrue(f.status.hasSavedCredentials)
            assertFalse(f.status.autoLoginEnabled || f.status.isAutoLoginPaused || f.status.shouldPromptSetup)
            assertEquals("other-fixture", CampusAutoLoginStore(storage, Mutex()).credentials()?.id)
        }
    }

    @Test fun decliningSaveDismissesSetupButDoesNotPreventFutureVerifiedOffers() = runBlocking {
        Fixture(successfulLogin).use { f ->
            f.repo.login(student, secret, false, null)
            val id = assertNotNull(f.status.pendingCredentialSave).promptId
            val vm = CampusAuthViewModel(f.repo)
            vm.onEvent(CampusAuthUiEvent.DiscardPendingAutoLoginSave(id))
            withTimeout(5_000) { f.repo.autoLoginStatus.first { it.pendingCredentialSave == null } }
            f.repo.confirmPendingAutoLoginSave(id, true)
            assertFalse(f.status.shouldPromptSetup || f.status.hasSavedCredentials)
            assertEquals("true", storage.read(ns, "autoLoginPromptDismissed"))
            assertNull(storage.read(ns, "autoLoginCredentials"))
        }
        Fixture(successfulLogin).use { f ->
            assertFalse(f.repo.autoLoginStatus.first().shouldPromptSetup)
            f.repo.login(student, secret, false, null)
            val id = assertNotNull(f.status.pendingCredentialSave).promptId
            f.repo.confirmPendingAutoLoginSave(id, true)
            f.repo.login(student, "$secret-new", false, null)
            f.repo.discardPendingAutoLoginSave(assertNotNull(f.status.pendingCredentialSave).promptId)
            assertTrue(CampusAutoLoginStore(storage, Mutex()).credentials()?.password == secret)
        }
    }

    @Test fun replacementFailureCancellationAndLogoutRevokeEveryPriorOffer() = runBlocking {
        Fixture { request ->
            when {
                request.method == HttpMethod.Get -> respond(form)
                parseQueryString(request.body.toByteArray().decodeToString())["username"] == student ->
                    respond("登录成功", headers = grant)
                else -> respond("<div id='msg'>密码错误 $secret</div>$form")
            }
        }.use { f ->
            val transitions = listOf<suspend () -> Unit>(
                { f.repo.login("rejected", secret, false, null) },
                { f.repo.login("", "", false, null) },
                { f.repo.openWebLogin("", false) },
                { f.repo.completeWebLogin("", false, false, cas, emptyList()) },
                { f.repo.cancelWebLogin() },
                { f.repo.clearSavedAutoLoginCredentials() },
                { f.repo.signOut() },
            )
            for (transition in transitions) {
                f.repo.login(student, secret, false, null)
                val id = assertNotNull(f.status.pendingCredentialSave).promptId
                transition()
                assertNull(f.status.pendingCredentialSave)
                assertFalse(f.status.shouldPromptSetup)
                assertFalse(secret in f.repo.authUiState.value.toString() + f.status + logs.exportText())
                f.repo.confirmPendingAutoLoginSave(id, true)
                assertNull(storage.read(ns, "autoLoginCredentials"))
            }
        }
    }

    @Test fun cancellingNativeLoginInFlightCannotRestoreThePreviousOffer() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        var posts = 0
        Fixture { request ->
            when {
                request.method == HttpMethod.Get -> respond(form)
                ++posts == 1 -> respond("登录成功", headers = grant)
                else -> {
                    entered.complete(Unit)
                    awaitCancellation()
                }
            }
        }.use { f ->
            f.repo.login(student, secret, false, null)
            val id = assertNotNull(f.status.pendingCredentialSave).promptId
            val attempt = launch { f.repo.login(student, "$secret-next", false, null) }
            withTimeout(5_000) { entered.await() }
            assertNull(f.status.pendingCredentialSave)
            attempt.cancelAndJoin()
            f.repo.confirmPendingAutoLoginSave(id, true)
            assertNull(f.status.pendingCredentialSave)
            assertFalse(f.status.shouldPromptSetup)
            assertNull(storage.read(ns, "autoLoginCredentials"))
        }
    }

    @Test fun manualSaveAndSessionExpiryInvalidateTheVisibleConfirmation() = runBlocking {
        Fixture(successfulLogin).use { f ->
            f.repo.login(student, secret, false, null)
            val original = assertNotNull(f.status.pendingCredentialSave).promptId
            f.repo.saveAutoLoginCredentials(student, "$secret-manual", false, false)
            f.repo.confirmPendingAutoLoginSave(original, true)
            assertTrue(CampusAutoLoginStore(storage, Mutex()).credentials()?.password == "$secret-manual")
            assertFalse(f.status.autoLoginEnabled)
            f.repo.login(student, secret, false, null)
            val update = assertNotNull(f.status.pendingCredentialSave)
            assertTrue(update.isUpdate)
            f.repo.restoreSession()
            assertEquals(CampusAuthSessionState.Expired, f.repo.state.value)
            assertNull(f.status.pendingCredentialSave)
            f.repo.confirmPendingAutoLoginSave(update.promptId, true)
            assertFalse(f.status.autoLoginEnabled)
            assertTrue(CampusAutoLoginStore(storage, Mutex()).credentials()?.password == "$secret-manual")
        }
    }

    @Test fun verifiedBrowserLoginOnlyOffersManualSetupAndRotatesPrivateScope() = runBlocking {
        Fixture { request ->
            when {
                request.method == HttpMethod.Post -> respond("登录成功", headers = grant)
                request.headers[HttpHeaders.Cookie].orEmpty().contains("CASTGC=browser") -> respond("登录成功")
                else -> respond(form)
            }
        }.use { f ->
            f.repo.login(student, secret, false, null)
            val id = assertNotNull(f.status.pendingCredentialSave).promptId
            val generation = assertNotNull(f.repo.privateCacheScope.value)
            f.repo.completeWebLogin("", false, false, cas,
                listOf(SyncedWebCookie("CASTGC", "browser", "pass.ujs.edu.cn", "/cas", true, true)))
            assertIs<CampusAuthUiState.Authenticated>(f.repo.authUiState.value)
            assertTrue(f.status.shouldPromptSetup)
            assertNull(f.status.pendingCredentialSave)
            assertNotEquals(generation, f.repo.privateCacheScope.value)
            assertNull(storage.read(ns, "passwordPrivateScope"))
            assertEquals(student, storage.read(ns, "lastScopeStudentId"))
            assertNotEquals(student, storage.read(ns, "sessionStudentId"))
            f.repo.confirmPendingAutoLoginSave(id, true)
            assertNull(storage.read(ns, "autoLoginCredentials"))
        }
    }

    @Test fun failedSecureWritesConsumeTheOfferAndNeverEchoStorageErrors() = runBlocking {
        for (keyToFail in listOf("autoLoginCredentials", "autoLoginPromptDismissed")) {
            val flaky = object : SecureStorage by storage {
                override suspend fun write(namespace: StorageNamespace, key: String, value: String) {
                    if (key == keyToFail) throw IOException("fixture $secret $value")
                    storage.write(namespace, key, value)
                }
            }
            Fixture(flaky, successfulLogin).use { f ->
                f.repo.login(student, secret, false, null)
                val id = assertNotNull(f.status.pendingCredentialSave).promptId
                if (keyToFail == "autoLoginCredentials") f.repo.confirmPendingAutoLoginSave(id, true)
                else f.repo.discardPendingAutoLoginSave(id)
                assertNull(f.status.pendingCredentialSave)
                assertFalse(f.status.shouldPromptSetup || f.status.autoLoginEnabled)
                assertIs<CampusAuthUiState.Error>(f.repo.authUiState.value)
                assertFalse(secret in f.repo.authUiState.value.toString() + f.status + logs.exportText())
                f.repo.confirmPendingAutoLoginSave(id, true)
                assertNull(storage.read(ns, "autoLoginCredentials"))
            }
            Fixture(successfulLogin).use { f -> assertTrue(f.repo.autoLoginStatus.first().shouldPromptSetup) }
        }
    }

    @Test fun unconfirmedOfferExpiresEvenWithoutFurtherUserActions() = runBlocking {
        val lock = Mutex()
        val store = CampusAutoLoginStore(storage, lock, 50.milliseconds)
        val id = lock.withLock {
            store.authenticated(SavedCampusLogin(student, secret))
            assertNotNull(store.status.value.pendingCredentialSave).promptId
        }
        withTimeout(5_000) { store.status.first { it.pendingCredentialSave == null } }
        lock.withLock { store.confirmPending(id, true) }
        assertNull(storage.read(ns, "autoLoginCredentials"))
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
        val store = CampusAutoLoginStore(flaky, Mutex())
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
