package com.ujsbox.app.ui

import android.webkit.CookieManager
import android.webkit.WebView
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
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CampusAuthWebPolicyTest {
    private val rewriter = WrdWebVpnUrlRewriter()
    private val gatewayEntry = "https://webvpn.ujs.edu.cn/login?cas_login=true"
    private val directLogin = "https://pass.ujs.edu.cn/cas/login"

    private fun newClient(): DefaultCampusSessionClient {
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
        return DefaultCampusSessionClient(http, cookies, repo, rewriter)
    }

    @Test
    fun sanitizeLandingUrlAcceptsGatewayRootOnlyInWebVpnMode() {
        val client = newClient()
        assertEquals(
            WEBVPN_GATEWAY_ROOT_URL,
            sanitizeLandingUrl(WEBVPN_GATEWAY_ROOT_URL, gatewayEntry, viaWebVpn = true, campusSessionClient = client),
        )
        assertEquals(
            gatewayEntry,
            sanitizeLandingUrl("https://graph.qq.com/oauth2.0/authorize", gatewayEntry, viaWebVpn = true, campusSessionClient = client),
        )
        assertEquals(
            directLogin,
            sanitizeLandingUrl(WEBVPN_GATEWAY_ROOT_URL, directLogin, viaWebVpn = false, campusSessionClient = client),
        )
    }

    @Test
    fun shouldAutoSubmitWebLoginRequiresExactCaseRootTicketInWebVpnMode() {
        val client = newClient()
        val ticket = SyncedWebCookie(
            name = WEBVPN_TICKET_COOKIE_NAME,
            value = "fixture-ticket",
            domain = "webvpn.ujs.edu.cn",
            path = "/",
            secure = true,
            httpOnly = true,
        )
        val wrongCase = ticket.copy(name = WEBVPN_TICKET_COOKIE_NAME.uppercase())
        val wrongPath = ticket.copy(path = "/login")
        val blankValue = ticket.copy(value = "   ")
        val ordinary = ticket.copy(name = "show_vpn", value = "1")

        assertTrue(shouldAutoSubmitWebLogin(WEBVPN_GATEWAY_ROOT_URL, viaWebVpn = true, cookies = listOf(ticket), campusSessionClient = client))
        assertTrue(
            shouldAutoSubmitWebLogin(
                "https://webvpn.ujs.edu.cn/m/portal",
                viaWebVpn = true,
                cookies = listOf(ticket),
                campusSessionClient = client,
            ),
        )
        assertTrue(
            shouldAutoSubmitWebLogin(
                "https://webvpn.ujs.edu.cn/wengine-vpn-token-login?token=11111111-2222-3333-4444-555555555555",
                viaWebVpn = true,
                cookies = listOf(ticket),
                campusSessionClient = client,
            ),
        )
        assertFalse(
            shouldAutoSubmitWebLogin(
                "https://webvpn.ujs.edu.cn/wengine-vpn-token-login",
                viaWebVpn = true,
                cookies = listOf(ticket),
                campusSessionClient = client,
            ),
        )
        assertFalse(shouldAutoSubmitWebLogin(WEBVPN_GATEWAY_ROOT_URL, viaWebVpn = true, cookies = listOf(wrongCase), campusSessionClient = client))
        assertFalse(shouldAutoSubmitWebLogin(WEBVPN_GATEWAY_ROOT_URL, viaWebVpn = true, cookies = listOf(wrongPath), campusSessionClient = client))
        assertFalse(shouldAutoSubmitWebLogin(WEBVPN_GATEWAY_ROOT_URL, viaWebVpn = true, cookies = listOf(blankValue), campusSessionClient = client))
        assertFalse(shouldAutoSubmitWebLogin(WEBVPN_GATEWAY_ROOT_URL, viaWebVpn = true, cookies = listOf(ordinary), campusSessionClient = client))
        assertFalse(shouldAutoSubmitWebLogin("https://webvpn.ujs.edu.cn/login", viaWebVpn = true, cookies = listOf(ticket), campusSessionClient = client))
        assertFalse(shouldAutoSubmitWebLogin("$gatewayEntry&ticket=ST-1", viaWebVpn = true, cookies = listOf(ticket), campusSessionClient = client))
        assertFalse(shouldAutoSubmitWebLogin(rewriter.rewrite(directLogin), viaWebVpn = true, cookies = listOf(ticket), campusSessionClient = client))

        val castgc = SyncedWebCookie("CASTGC", "fixture", "pass.ujs.edu.cn", "/cas", secure = true, httpOnly = true)
        assertTrue(shouldAutoSubmitWebLogin("http://ehall.ujs.edu.cn/new/index.html", viaWebVpn = false, cookies = listOf(castgc), campusSessionClient = client))
        assertFalse(shouldAutoSubmitWebLogin(directLogin, viaWebVpn = false, cookies = listOf(castgc), campusSessionClient = client))
    }

    @Test
    fun shouldBlockCampusWebLoginRequestFailsClosedOnUnknownAndMissingSecFetchDest() {
        val client = newClient()
        val rewrittenCas = rewriter.rewrite(directLogin)

        assertFalse(shouldBlockCampusWebLoginRequest(gatewayEntry, "GET", true, "document", true, client))
        assertFalse(shouldBlockCampusWebLoginRequest(rewrittenCas, "POST", true, "document", true, client))
        assertFalse(shouldBlockCampusWebLoginRequest(rewrittenCas, "GET", false, null, true, client))
        assertFalse(shouldBlockCampusWebLoginRequest("https://webvpn.ujs.edu.cn/wengine-vpn/js/main.js?ver=1", "GET", false, "script", true, client))
        assertFalse(shouldBlockCampusWebLoginRequest("https://webvpn.ujs.edu.cn/wengine-vpn/js/main.js?ver=20211207", "GET", false, null, true, client))
        assertFalse(shouldBlockCampusWebLoginRequest("https://webvpn.ujs.edu.cn/wengine-vpn/js/css/login.css", "GET", false, "style", true, client))
        assertFalse(
            shouldBlockCampusWebLoginRequest(
                "https://webvpn.ujs.edu.cn/wengine-vpn/cookie?method=get&host=pass.ujs.edu.cn&scheme=https&path=/cas/login&vpn_timestamp=1700000000000",
                "GET",
                false,
                null,
                true,
                client,
            ),
        )
        assertFalse(
            shouldBlockCampusWebLoginRequest(
                "https://webvpn.ujs.edu.cn/wengine-vpn/cookie?method=set&host=pass.ujs.edu.cn&scheme=https&path=/cas/login&ck_data=LOCALE%3Dzh_CN",
                "POST",
                false,
                "empty",
                true,
                client,
            ),
        )

        // Missing or unknown Sec-Fetch-Dest on non-allowed URLs and unsafe /wengine-vpn paths must fail closed
        assertTrue(shouldBlockCampusWebLoginRequest("https://graph.qq.com/frame", "GET", false, null, true, client))
        assertTrue(shouldBlockCampusWebLoginRequest("https://graph.qq.com/script.js", "GET", false, "script", true, client))
        assertTrue(shouldBlockCampusWebLoginRequest("https://webvpn.ujs.edu.cn/arbitrary", "GET", false, null, true, client))
        assertTrue(shouldBlockCampusWebLoginRequest("https://webvpn.ujs.edu.cn/wengine-vpn/arbitrary", "GET", false, null, true, client))
        assertTrue(shouldBlockCampusWebLoginRequest("https://webvpn.ujs.edu.cn/wengine-vpn/js/main.js", "GET", false, "document", true, client))
        assertTrue(shouldBlockCampusWebLoginRequest("https://webvpn.ujs.edu.cn/wengine-vpn/js/main.js", "GET", false, "iframe", true, client))
        assertTrue(shouldBlockCampusWebLoginRequest("https://webvpn.ujs.edu.cn/wengine-vpn/js/main.js", "GET", true, null, true, client))
        assertTrue(shouldBlockCampusWebLoginRequest("https://webvpn.ujs.edu.cn/wengine-vpn/js/main.js", "POST", false, "script", true, client))
        assertTrue(shouldBlockCampusWebLoginRequest("https://webvpn.ujs.edu.cn/wengine-vpn/../login", "GET", false, "script", true, client))
        assertTrue(shouldBlockCampusWebLoginRequest("https://webvpn.ujs.edu.cn/wengine-vpn/.%2e/login", "GET", false, "script", true, client))
        assertTrue(shouldBlockCampusWebLoginRequest("https://webvpn.ujs.edu.cn/wengine-vpn/%2e./login", "GET", false, "script", true, client))
        assertTrue(shouldBlockCampusWebLoginRequest("https://webvpn.ujs.edu.cn/wengine-vpn/%2E/main.js", "GET", false, "script", true, client))
        assertTrue(shouldBlockCampusWebLoginRequest("https://webvpn.ujs.edu.cn/wengine-vpn/js/main.js", "GET", false, "script", false, client))
        assertTrue(
            shouldBlockCampusWebLoginRequest(
                "https://webvpn.ujs.edu.cn/wengine-vpn/cookie?method=get&host=graph.qq.com&scheme=https&path=/",
                "GET",
                false,
                null,
                true,
                client,
            ),
        )
        assertTrue(
            shouldBlockCampusWebLoginRequest(
                "https://webvpn.ujs.edu.cn/wengine-vpn/cookie?method=set&host=pass.ujs.edu.cn&scheme=https&path=/cas/login",
                "GET",
                false,
                null,
                true,
                client,
            ),
        )
        assertTrue(
            shouldBlockCampusWebLoginRequest(
                "https://webvpn.ujs.edu.cn/wengine-vpn/cookie?method=get&host=pass.ujs.edu.cn&scheme=https&path=/cas/login",
                "GET",
                true,
                "document",
                true,
                client,
            ),
        )
        assertTrue(
            shouldBlockCampusWebLoginRequest(
                "https://webvpn.ujs.edu.cn/wengine-vpn/cookie?method=get&host=pass.ujs.edu.cn&scheme=https&path=/cas/login",
                "GET",
                false,
                "script",
                true,
                client,
            ),
        )
        assertTrue(
            shouldBlockCampusWebLoginRequest(
                "https://webvpn.ujs.edu.cn/wengine-vpn/cookie?method=get&host=pass.ujs.edu.cn&scheme=https&path=/cas/login",
                "GET",
                false,
                null,
                false,
                client,
            ),
        )
        assertTrue(shouldBlockCampusWebLoginRequest("https://graph.qq.com/oauth2.0/authorize", "GET", true, "document", true, client))
        assertTrue(shouldBlockCampusWebLoginRequest("https://graph.qq.com/submit", "POST", true, "document", true, client))
        assertTrue(shouldBlockCampusWebLoginRequest("https://graph.qq.com/api", "POST", false, "empty", true, client))
        assertTrue(shouldBlockCampusWebLoginRequest("https://graph.qq.com/frame", "GET", false, "iframe", true, client))
        assertTrue(shouldBlockCampusWebLoginRequest("https://webvpn.ujs.edu.cn/login", "GET", true, "document", false, client))
    }

    @Test
    fun extractValidatedWebVpnCasPathStripsQueryFragmentAndMatrixParams() {
        val client = newClient()
        val casLogin = rewriter.rewrite("$directLogin;jsessionid=ABC123?service=https%3A%2F%2Fwebvpn.ujs.edu.cn%2Flogin%3Fcas_login%3Dtrue")
        val expectedCasPath = rewriter.rewrite("https://pass.ujs.edu.cn/cas").removePrefix("https://webvpn.ujs.edu.cn")

        assertEquals(expectedCasPath, extractValidatedWebVpnCasPath(casLogin, client))
        assertNull(extractValidatedWebVpnCasPath(gatewayEntry, client))
        assertNull(extractValidatedWebVpnCasPath("https://webvpn.ujs.edu.cn/https/bad/cas/login", client))
        assertNull(extractValidatedWebVpnCasPath("https://graph.qq.com/https/deadbeef/cas/login", client))
    }

    @Test
    fun captureNativeCampusCookiesPreservesGatewayRootCasDirAndLoginOnlyPaths() {
        val casPath = rewriter.rewrite("https://pass.ujs.edu.cn/cas").removePrefix("https://webvpn.ujs.edu.cn")
        val cookies = captureNativeCampusCookiesFromReader(
            viaWebVpn = true,
            currentUrl = WEBVPN_GATEWAY_ROOT_URL,
            validatedWebVpnCasPaths = setOf(casPath, "/invalid/path"),
        ) { target ->
            when (target) {
                WEBVPN_GATEWAY_ROOT_URL -> "$WEBVPN_TICKET_COOKIE_NAME=gw-ticket; show_vpn=0"
                "https://webvpn.ujs.edu.cn$casPath/" -> "$WEBVPN_TICKET_COOKIE_NAME=gw-ticket; CASTGC=cas-grant"
                "https://webvpn.ujs.edu.cn$casPath/login" -> "$WEBVPN_TICKET_COOKIE_NAME=gw-ticket; CASTGC=cas-grant; LOGIN_ONLY=login-val"
                else -> null
            }
        }

        val byKey = cookies.associateBy { Triple(it.domain, it.path, it.name) }
        assertEquals("gw-ticket", byKey[Triple("webvpn.ujs.edu.cn", "/", WEBVPN_TICKET_COOKIE_NAME)]?.value)
        assertEquals("cas-grant", byKey[Triple("webvpn.ujs.edu.cn", casPath, "CASTGC")]?.value)
        assertEquals("login-val", byKey[Triple("webvpn.ujs.edu.cn", "$casPath/login", "LOGIN_ONLY")]?.value)
        assertNull(byKey[Triple("webvpn.ujs.edu.cn", "/", "CASTGC")])
        assertNull(byKey[Triple("webvpn.ujs.edu.cn", casPath, "LOGIN_ONLY")])
        assertNull(byKey[Triple("webvpn.ujs.edu.cn", "$casPath/login", "CASTGC")])
        assertNull(byKey[Triple("webvpn.ujs.edu.cn", casPath, WEBVPN_TICKET_COOKIE_NAME)])
    }

    @Test
    fun captureNativeCampusCookiesDirectBranchPreservesSpecificLandingPathAndExcludesWebVpn() {
        val rewrittenCas = rewriter.rewrite(directLogin)
        val vpnCookies = captureNativeCampusCookiesFromReader(
            viaWebVpn = false,
            currentUrl = rewrittenCas,
        ) { target ->
            when (target) {
                rewrittenCas -> "CASTGC=leaked-from-vpn-url"
                "https://pass.ujs.edu.cn/cas/" -> "CASTGC=direct-grant"
                else -> null
            }
        }
        assertTrue(vpnCookies.none { it.domain == "webvpn.ujs.edu.cn" })

        val landingCookies = captureNativeCampusCookiesFromReader(
            viaWebVpn = false,
            currentUrl = "https://portal.ujs.edu.cn/app/session",
        ) { target ->
            when (target) {
                "https://portal.ujs.edu.cn/" -> "ROOT_SID=root-val"
                "https://portal.ujs.edu.cn/app/session" -> "ROOT_SID=root-val; PATH_ONLY=sub-val"
                else -> null
            }
        }
        val byKey = landingCookies.associateBy { Triple(it.domain, it.path, it.name) }
        assertEquals("root-val", byKey[Triple("portal.ujs.edu.cn", "/", "ROOT_SID")]?.value)
        assertEquals("sub-val", byKey[Triple("portal.ujs.edu.cn", "/app/session", "PATH_ONLY")]?.value)
        assertNull(byKey[Triple("portal.ujs.edu.cn", "/", "PATH_ONLY")])
    }

    @Test
    fun campusAuthWebIsolationFailsClosedOnProbeOrProfileCreationFailureAndAllowsControlledUnsupportedFallback() = runBlocking {
        val probeFailedEngine = CampusAuthWebIsolationEngine(
            object : CampusAuthProfileStoreGateway {
                override fun probeMultiProfileSupport() = CampusAuthMultiProfileSupport.PROBE_FAILED
                override fun allProfileNames() = emptyList<String>()
                override fun getOrCreateProfile(name: String) = null
                override fun deleteProfile(name: String) = false
            },
        )
        assertEquals(CampusAuthWebSessionAcquisition.Failed, probeFailedEngine.acquireSession())

        val createFailedEngine = CampusAuthWebIsolationEngine(
            object : CampusAuthProfileStoreGateway {
                override fun probeMultiProfileSupport() = CampusAuthMultiProfileSupport.SUPPORTED
                override fun allProfileNames() = emptyList<String>()
                override fun getOrCreateProfile(name: String) = null
                override fun deleteProfile(name: String) = false
            },
        )
        assertEquals(CampusAuthWebSessionAcquisition.Failed, createFailedEngine.acquireSession())

        val throwOnCreateEngine = CampusAuthWebIsolationEngine(
            object : CampusAuthProfileStoreGateway {
                override fun probeMultiProfileSupport() = CampusAuthMultiProfileSupport.SUPPORTED
                override fun allProfileNames() = emptyList<String>()
                override fun getOrCreateProfile(name: String): CampusAuthProfileRuntime {
                    throw IllegalStateException("profile cookieManager unavailable")
                }
                override fun deleteProfile(name: String) = false
            },
        )
        assertEquals(CampusAuthWebSessionAcquisition.Failed, throwOnCreateEngine.acquireSession())

        val unsupportedEngine = CampusAuthWebIsolationEngine(
            object : CampusAuthProfileStoreGateway {
                override fun probeMultiProfileSupport() = CampusAuthMultiProfileSupport.UNSUPPORTED
                override fun allProfileNames() = emptyList<String>()
                override fun getOrCreateProfile(name: String) = null
                override fun deleteProfile(name: String) = false
            },
        )
        val fallback = unsupportedEngine.acquireSession()
        assertTrue(fallback is CampusAuthWebSessionAcquisition.Ready && !fallback.handle.isIsolatedProfile)

        val existingProfiles = linkedSetOf("Default", "ujs_card_keep", "${CAMPUS_AUTH_PROFILE_PREFIX}stale-1")
        val deleted = mutableListOf<String>()
        var cookiesCleared = 0
        var storageCleared = 0
        val clearFailFlag = booleanArrayOf(true)

        val gateway = object : CampusAuthProfileStoreGateway {
            override fun probeMultiProfileSupport() = CampusAuthMultiProfileSupport.SUPPORTED
            override fun allProfileNames(): List<String> = existingProfiles.toList()
            override fun getOrCreateProfile(name: String): CampusAuthProfileRuntime {
                existingProfiles += name
                return object : CampusAuthProfileRuntime {
                    override val name: String = name
                    override val cookieManager: CookieManager
                        get() = error("unused in unit test")
                    override fun attach(webView: WebView): Boolean = true
                    override suspend fun clearCookies(): Boolean {
                        cookiesCleared += 1
                        return !clearFailFlag[0]
                    }
                    override fun clearWebStorage(): Boolean {
                        storageCleared += 1
                        return true
                    }
                }
            }
            override fun deleteProfile(name: String): Boolean {
                deleted += name
                return existingProfiles.remove(name)
            }
        }

        val engine = CampusAuthWebIsolationEngine(gateway)
        val acquired = engine.acquireSession()
        assertTrue(acquired is CampusAuthWebSessionAcquisition.Ready)
        val session = (acquired as CampusAuthWebSessionAcquisition.Ready).handle
        assertTrue(session.isIsolatedProfile)
        assertFalse(session.clearState())
        clearFailFlag[0] = false
        assertTrue(session.clearState())
        assertTrue(session.cleanup())

        assertTrue("Default" in existingProfiles)
        assertTrue("ujs_card_keep" in existingProfiles)
        assertFalse("${CAMPUS_AUTH_PROFILE_PREFIX}stale-1" in existingProfiles)
        assertTrue(existingProfiles.none { it.startsWith(CAMPUS_AUTH_PROFILE_PREFIX) })
        assertEquals(3, cookiesCleared)
        assertEquals(3, storageCleared)
        assertEquals(2, deleted.size)
    }

    @Test
    fun attachFailureAndSystemBackPreventLateCompletionWhileAllowingSingleCancel() {
        val attachFailedGate = CampusAuthWebSubmitGate()
        attachFailedGate.blockSubmission()
        assertFalse(attachFailedGate.tryBeginSubmit())
        assertTrue(attachFailedGate.tryCloseForCancel())
        assertFalse(attachFailedGate.tryCloseForCancel())

        var cancelEvents = 0
        var completeEvents = 0
        val systemBackGate = CampusAuthWebSubmitGate()
        // System back (onDismissRequest) runs synchronously before child onDispose
        if (systemBackGate.tryCloseForCancel()) {
            cancelEvents += 1
        }
        // Duplicate close button tap must not dispatch a second cancel
        if (systemBackGate.tryCloseForCancel()) {
            cancelEvents += 1
        }
        // Late onPageFinished / manual sync callback after system back must not complete
        if (systemBackGate.tryBeginSubmit() && !systemBackGate.cancelled) {
            completeEvents += 1
        }
        assertEquals(1, cancelEvents)
        assertEquals(0, completeEvents)
    }

    @Test
    fun submitGatePreventsCompletionAfterCancelOrPriorSubmit() {
        val cancelledGate = CampusAuthWebSubmitGate()
        cancelledGate.closeForCancel()
        assertTrue(cancelledGate.closed)
        assertTrue(cancelledGate.cancelled)
        assertFalse(cancelledGate.tryBeginSubmit())

        val submittedGate = CampusAuthWebSubmitGate()
        assertTrue(submittedGate.tryBeginSubmit())
        assertFalse(submittedGate.cancelled)
        assertFalse(submittedGate.tryBeginSubmit())
        assertFalse(submittedGate.tryCloseForCancel())
    }
}
