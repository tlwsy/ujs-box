package com.ujsbox.app.ui

import android.app.Application
import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebStorage
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ujsbox.core.network.IsolatedHttpClient
import com.ujsbox.core.network.NetworkNamespace
import com.ujsbox.core.network.NetworkSignal
import com.ujsbox.core.network.PlatformNetworkSignalProvider
import com.ujsbox.core.network.SecureCookiesStorage
import com.ujsbox.core.storage.InMemorySecureStorage
import com.ujsbox.core.storage.StorageNamespace
import com.ujsbox.schoolauth.CampusHttpExecutor
import com.ujsbox.schoolauth.DefaultCampusAuthRepository
import com.ujsbox.schoolauth.DefaultCampusSessionClient
import com.ujsbox.schoolauth.SyncedWebCookie
import com.ujsbox.schoolauth.VpnConflictProbe
import com.ujsbox.schoolauth.WrdWebVpnUrlRewriter
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, sdk = [35])
class PortalWebIsolationTest {
    private val landing = "https://ehall.ujs.edu.cn/"
    private val cookie = SyncedWebCookie("test", "sample", ".pass.ujs.edu.cn", "/cas", true, true)

    @Test
    fun probeAndCreationErrorsNeverUseDefaultStorage() {
        val store = Store()
        val engine = PortalWebIsolationEngine(store)
        store.support = CampusAuthMultiProfileSupport.PROBE_FAILED
        assertEquals(PortalWebSessionAcquisition.Failed, engine.acquireSession())
        store.support = null
        assertEquals(PortalWebSessionAcquisition.Failed, engine.acquireSession())
        assertEquals(0, store.sweeps)
        store.support = CampusAuthMultiProfileSupport.SUPPORTED
        store.create = { null }
        assertEquals(PortalWebSessionAcquisition.Failed, engine.acquireSession())
        store.create = { error("Creation failed") }
        assertEquals(PortalWebSessionAcquisition.Failed, engine.acquireSession())
        store.create = { Runtime("Default") }
        assertEquals(PortalWebSessionAcquisition.Failed, engine.acquireSession())
        assertTrue(store.deleted.all { it.startsWith(PORTAL_PROFILE_PREFIX) })
    }

    @Test
    fun onlyStalePortalProfilesAreSweptOnceEvenWhenOneIsLoaded() = runBlocking {
        val store = Store()
        store.names += listOf(
            "Default", "ujs_card_1", "ujs_campus_auth_2", "ujsbox_parcel", "ujs_portal",
            "other_ujs_portal_1", "ujs_portal_loaded", "ujs_portal_stale",
        )
        store.loaded = "ujs_portal_loaded"
        val engine = PortalWebIsolationEngine(store)
        val first = engine.acquire()
        val second = engine.acquire()
        assertTrue(first.isIsolatedProfile && second.isIsolatedProfile)
        assertEquals(0, engine.sweepStaleProfiles())
        assertEquals(1, store.sweeps)
        assertEquals(listOf("ujs_portal_loaded", "ujs_portal_stale"), store.deleted)
        assertNotEquals(store.created.first(), store.created.last())
        assertTrue(store.created.all { it.startsWith("ujs_portal_") })
        store.loaded = store.created.first()
        assertTrue(first.cleanup())
        assertTrue(first.cleanup())
        assertTrue(second.cleanup())
        assertEquals(4, store.deleted.size)
    }

    @Test
    fun controlledFallbackCannotWipeAnotherSessionOrReuseClosedHandle() = runBlocking {
        val store = Store().apply { support = CampusAuthMultiProfileSupport.UNSUPPORTED }
        val engine = PortalWebIsolationEngine(store)
        val portal = engine.acquire()
        val auth = (CampusAuthWebIsolationEngine(store).acquireSession() as CampusAuthWebSessionAcquisition.Ready).handle
        assertFalse(portal.isIsolatedProfile)
        assertEquals(0, store.sweeps)
        val view = WebView(ApplicationProvider.getApplicationContext())
        val manager = CookieManager.getInstance()
        try {
            assertTrue(portal.seedCookies(listOf(cookie), landing))
            assertTrue(portal.attach(view))
            assertFalse(auth.clearState())
            assertTrue(manager.hasCookies())
            assertTrue(portal.cleanup())
            assertFalse(manager.hasCookies())
            assertTrue(auth.clearState())
            manager.setCookie(landing, "next=sample")
            assertTrue(portal.cleanup())
            assertFalse(portal.seedCookies(listOf(cookie), landing))
            assertFalse(portal.attach(view))
            assertTrue(manager.hasCookies())
        } finally {
            view.destroy()
            portal.cleanup()
            auth.cleanup()
        }
        assertTrue(store.deleted.isEmpty())
    }

    @Test
    fun fallbackHoldsLeaseWhileRetryingTransientStorageFailure() = runBlocking {
        val runtime = Runtime("Default")
        val owner = CampusWebSession(runtime)
        val contender = CampusWebSession(runtime)
        try {
            assertTrue(owner.clearState())
            runtime.storageOk = false
            val cleanup = async(start = CoroutineStart.UNDISPATCHED) { owner.cleanup() }
            assertFalse(cleanup.isCompleted)
            assertTrue(owner.closed)
            assertFalse(contender.clearState())
            assertEquals(2, runtime.storageClears)

            runtime.storageOk = true
            assertTrue(cleanup.await())
            assertEquals(3, runtime.cookieClears)
            assertEquals(3, runtime.storageClears)
            assertTrue(contender.clearState())
            assertTrue(owner.cleanup())
            assertEquals(4, runtime.storageClears)
        } finally {
            runtime.storageOk = true
            owner.cleanup()
            contender.cleanup()
        }
    }

    @Test
    fun exhaustedFallbackRetriesKeepProfileClosedUntilOwnerSuccessfullyRetries() = runBlocking {
        val runtime = Runtime("Default")
        val owner = CampusWebSession(runtime)
        val contender = CampusWebSession(runtime)
        try {
            assertTrue(owner.clearState())
            runtime.cookieClearFails = true
            assertFalse(owner.cleanup())
            assertEquals(3, runtime.cookieClears)
            assertEquals(3, runtime.storageClears)
            assertTrue(owner.closed)
            assertTrue(runCatching { owner.cookieManager }.isFailure)
            runtime.cookieClearFails = false
            assertFalse(owner.clearState())
            assertFalse(contender.clearState())
            assertEquals(3, runtime.cookieClears)

            assertTrue(owner.cleanup())
            assertTrue(contender.clearState())
            assertTrue(owner.cleanup())
            assertEquals(5, runtime.cookieClears)
            assertEquals(5, runtime.storageClears)
        } finally {
            runtime.cookieClearFails = false
            owner.cleanup()
            contender.cleanup()
        }
    }

    @Test
    fun attachDisablesThirdPartyCookiesAndExceptionsFailClosed() = runBlocking {
        val view = WebView(ApplicationProvider.getApplicationContext())
        val store = Store()
        val handle = PortalWebIsolationEngine(store).acquire()
        try {
            val manager = RecordingCookies()
            val runtime = AndroidCampusProfile("Default", { manager }, WebStorage::getInstance)
            assertTrue(runtime.attach(view))
            assertTrue(manager.acceptCookie())
            assertEquals(false, manager.thirdParty)
            assertTrue(handle.seedCookies(emptyList(), landing))
            store.runtime.throwOnAttach = true
            assertFalse(handle.attach(view))
            assertEquals(1, store.runtime.attachCalls)
        } finally {
            view.destroy()
            handle.cleanup()
        }
    }

    @Test
    fun seedClearsBothStoresAndFlushesOnlyAcceptedCookiesThenCleanupIsIdempotent() = runBlocking {
        val store = Store()
        val session = PortalWebIsolationEngine(store).acquire()
        val runtime = store.runtime
        val manager = runtime.cookieManager
        assertTrue(session.seedCookies(listOf(cookie), landing))
        assertTrue(session.seedCookies(listOf(cookie), landing))
        assertEquals(2, runtime.cookieClears)
        assertEquals(2, runtime.storageClears)
        assertEquals(2, manager.flushes)
        assertEquals(
            listOf("https://pass.ujs.edu.cn/cas" to "test=sample; Path=/cas; Secure; HttpOnly"),
            manager.writes,
        )
        manager.acceptWrites = false
        assertFalse(session.seedCookies(listOf(cookie), landing))
        assertEquals(2, manager.flushes)
        assertTrue(session.cleanup())
        assertTrue(session.cleanup())
        assertEquals(4, runtime.cookieClears)
        assertEquals(4, runtime.storageClears)
        assertEquals(store.created, store.deleted)
        assertFalse(session.seedCookies(listOf(cookie), landing))
    }

    @Test
    fun timedOutClearStillClearsStorageAndFailedCleanupCanRetry() = runBlocking {
        val store = Store()
        val session = PortalWebIsolationEngine(store).acquire()
        val runtime = store.runtime
        runtime.stallClear = true
        assertFalse(session.seedCookies(listOf(cookie), landing))
        assertEquals(1, runtime.storageClears)
        assertTrue(runtime.cookieManager.writes.isEmpty())
        runtime.stallClear = false
        runtime.storageOk = false
        assertFalse(session.cleanup())
        assertTrue(store.deleted.isEmpty())
        runtime.storageOk = true
        assertTrue(session.cleanup())
        assertEquals(store.created, store.deleted)
    }

    @Test
    fun missingCookieCallbackTimesOutAndLateSuccessCannotReopenSession() = runBlocking {
        val store = Store()
        val session = PortalWebIsolationEngine(store).acquire()
        val manager = store.runtime.cookieManager
        manager.delayWrite = true
        assertFalse(session.seedCookies(listOf(cookie), landing))
        assertTrue(session.cleanup())
        manager.pending!!.onReceiveValue(true)
        assertEquals(0, manager.flushes)
        assertTrue(manager.writes.isEmpty())
        assertFalse(session.seedCookies(emptyList(), landing))
    }

    @Test
    fun cleanupWaitsForPendingCookieAndRevokesReadinessImmediately() = runBlocking {
        val store = Store()
        val session = PortalWebIsolationEngine(store).acquire()
        val manager = store.runtime.cookieManager
        manager.delayWrite = true
        val seed = async(start = CoroutineStart.UNDISPATCHED) {
            session.seedCookies(listOf(cookie, cookie.copy(name = "second")), landing)
        }
        val cleanup = async(start = CoroutineStart.UNDISPATCHED) { session.cleanup() }
        assertFalse(cleanup.isCompleted)
        manager.pending!!.onReceiveValue(true)
        assertFalse(seed.await())
        assertTrue(cleanup.await())
        assertEquals(0, manager.flushes)
        assertTrue(manager.writes.isEmpty())
        assertEquals(store.created, store.deleted)
    }

    @Test
    fun cookieOriginsAndAttributesRemainHostOnly() {
        assertEquals("https://pass.ujs.edu.cn/cas", portalCookieOriginUrl(cookie, landing))
        val plain = cookie.copy(domain = ".jwxt.ujs.edu.cn", path = "sso", secure = false, httpOnly = false)
        assertEquals("http://jwxt.ujs.edu.cn/sso", portalCookieOriginUrl(plain, landing))
        assertEquals("test=sample; Path=/sso", formatPortalHostOnlyCookieHeader(plain))
        assertEquals(landing, portalCookieOriginUrl(cookie.copy(domain = ""), landing))
        assertEquals("test=sample; Path=/; Secure; HttpOnly", formatPortalHostOnlyCookieHeader(cookie.copy(path = "")))
        assertTrue(runCatching { portalCookieOriginUrl(cookie.copy(domain = "other.example"), landing) }.isFailure)
        assertTrue(runCatching { portalCookieOriginUrl(cookie.copy(domain = ""), "https://other.example/") }.isFailure)
        assertTrue(runCatching { formatPortalHostOnlyCookieHeader(cookie.copy(value = "v; Domain=ujs.edu.cn")) }.isFailure)
        assertTrue(runCatching { formatPortalHostOnlyCookieHeader(cookie.copy(path = "/; Domain=ujs.edu.cn")) }.isFailure)
    }

    @Test
    fun portalUrlAndRequestPolicyEnforceRouteAndBlockExternalOrTraversalTargets() {
        val rewriter = WrdWebVpnUrlRewriter()
        val storage = InMemorySecureStorage()
        val cookies = SecureCookiesStorage(storage, StorageNamespace.SCHOOL_AUTH)
        val rawClient = HttpClient(MockEngine { respond("", HttpStatusCode.OK) }) {
            followRedirects = false
            install(HttpCookies) { this.storage = cookies }
        }
        val http = CampusHttpExecutor(
            httpClient = IsolatedHttpClient(NetworkNamespace.SCHOOL_AUTH, rawClient, cookies),
            signalProvider = object : PlatformNetworkSignalProvider {
                override fun currentSignal() = NetworkSignal(
                    hasActiveVpnTransport = false,
                    hasSystemProxy = false,
                    isMetered = false,
                )
            },
            vpnProbe = VpnConflictProbe(),
            urlRewriter = rewriter,
        )
        val repo = DefaultCampusAuthRepository(http, cookies, storage)
        val client = DefaultCampusSessionClient(http, cookies, repo, rewriter)

        val directEhall = "https://ehall.ujs.edu.cn/new/index.html"
        val directJwxtHttp = "http://jwxt.ujs.edu.cn/sso/jziotlogin"
        val vpnEhall = rewriter.rewrite(directEhall)

        assertTrue(isAllowedPortalUrl(directEhall, viaWebVpn = false, campusSessionClient = client))
        assertTrue(isAllowedPortalUrl(directJwxtHttp, viaWebVpn = false, campusSessionClient = client))
        assertFalse(isAllowedPortalUrl(vpnEhall, viaWebVpn = false, campusSessionClient = client))
        assertFalse(isAllowedPortalUrl("https://evil.example.com/", viaWebVpn = false, campusSessionClient = client))

        assertTrue(isAllowedPortalUrl(vpnEhall, viaWebVpn = true, campusSessionClient = client))
        assertFalse(isAllowedPortalUrl(directEhall, viaWebVpn = true, campusSessionClient = client))
        assertFalse(isAllowedPortalUrl("https://webvpn.ujs.edu.cn/login?cas_login=true", viaWebVpn = true, campusSessionClient = client))
        assertFalse(isAllowedPortalUrl(" https://ehall.ujs.edu.cn/", viaWebVpn = false, campusSessionClient = client))

        assertFalse(shouldBlockPortalWebRequest("about:blank", "GET", true, "document", false, client))
        assertFalse(shouldBlockPortalWebRequest(directEhall, "GET", true, "document", false, client))
        assertFalse(shouldBlockPortalWebRequest(vpnEhall, "GET", true, "document", true, client))
        assertFalse(shouldBlockPortalWebRequest("https://webvpn.ujs.edu.cn/wengine-vpn/js/main.js?v=1", "GET", false, "script", true, client))
        assertFalse(shouldBlockPortalWebRequest("https://webvpn.ujs.edu.cn/wengine-vpn/js/main.js", "GET", false, null, true, client))
        assertTrue(shouldBlockPortalWebRequest("https://webvpn.ujs.edu.cn/wengine-vpn/js/main.js", "GET", false, "document", true, client))
        assertTrue(shouldBlockPortalWebRequest("https://webvpn.ujs.edu.cn/wengine-vpn/arbitrary", "GET", false, null, true, client))
        assertTrue(shouldBlockPortalWebRequest("https://webvpn.ujs.edu.cn/wengine-vpn/js/main.js", "POST", false, "script", true, client))
        assertTrue(shouldBlockPortalWebRequest("https://webvpn.ujs.edu.cn/wengine-vpn/../login", "GET", false, "script", true, client))
        assertTrue(shouldBlockPortalWebRequest("https://webvpn.ujs.edu.cn/wengine-vpn/js/main.js", "GET", false, "script", false, client))
        assertTrue(shouldBlockPortalWebRequest(directEhall, "GET", true, "document", true, client))
        assertTrue(shouldBlockPortalWebRequest(vpnEhall, "GET", true, "document", false, client))
        assertTrue(shouldBlockPortalWebRequest("https://evil.example.com/app.js", "GET", false, "script", false, client))
    }

    private fun PortalWebIsolationEngine.acquire() = (acquireSession() as PortalWebSessionAcquisition.Ready).handle

    private class Store : CampusAuthProfileStoreGateway {
        var support: CampusAuthMultiProfileSupport? = CampusAuthMultiProfileSupport.SUPPORTED
        var sweeps = 0
        var loaded: String? = null
        val names = mutableListOf<String>()
        val created = mutableListOf<String>()
        val deleted = mutableListOf<String>()
        lateinit var runtime: Runtime
        var create: (String) -> Runtime? = { Runtime(it) }

        override fun probeMultiProfileSupport() = checkNotNull(support)
        override fun allProfileNames(): List<String> {
            sweeps++
            return names.toList()
        }

        override fun getOrCreateProfile(name: String): CampusAuthProfileRuntime? {
            created += name
            names += name
            return create(name)?.also { runtime = it }
        }

        override fun deleteProfile(name: String): Boolean {
            deleted += name
            check(name != loaded)
            return names.remove(name)
        }
    }

    private class Runtime(override val name: String) : CampusAuthProfileRuntime {
        override val cookieManager = RecordingCookies()
        var attachCalls = 0
        var throwOnAttach = false
        var cookieClears = 0
        var cookieClearFails = false
        var storageClears = 0
        var storageOk = true
        var stallClear = false

        override fun attach(webView: WebView): Boolean {
            attachCalls++
            check(!throwOnAttach)
            return true
        }

        override suspend fun clearCookies(): Boolean {
            cookieClears++
            check(!cookieClearFails)
            if (stallClear) awaitCancellation()
            cookieManager.writes.clear()
            return true
        }

        override fun clearWebStorage(): Boolean {
            storageClears++
            return storageOk
        }
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    private class RecordingCookies : CookieManager() {
        val writes = mutableListOf<Pair<String, String>>()
        var acceptWrites = true
        var delayWrite = false
        var pending: ValueCallback<Boolean>? = null
        var flushes = 0
        var thirdParty: Boolean? = null
        private var enabled = false

        override fun setCookie(url: String, value: String, callback: ValueCallback<Boolean>?) {
            writes += url to value
            if (delayWrite) pending = callback else callback?.onReceiveValue(acceptWrites)
        }

        override fun flush() { flushes++ }
        override fun setAcceptCookie(accept: Boolean) { enabled = accept }
        override fun acceptCookie() = enabled
        override fun setAcceptThirdPartyCookies(webview: WebView, accept: Boolean) { thirdParty = accept }
        override fun acceptThirdPartyCookies(webview: WebView) = thirdParty == true
        override fun hasCookies() = writes.isNotEmpty()
        override fun getCookie(url: String): String? = error("Unexpected read")
        override fun setCookie(url: String, value: String) = error("Missing callback")
        override fun removeAllCookies(callback: ValueCallback<Boolean>?) = error("Unexpected wipe")
        override fun removeAllCookie() = error("Unexpected wipe")
        override fun removeExpiredCookie() = error("Unexpected wipe")
        override fun removeSessionCookies(callback: ValueCallback<Boolean>?) = error("Unexpected wipe")
        override fun removeSessionCookie() = error("Unexpected wipe")
    }
}
