package com.ujsbox.schoolauth

import com.ujsbox.core.network.*
import com.ujsbox.core.storage.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.http.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class CampusFeatureIsolationTest {
    private val parent = SecureCookiesStorage(InMemorySecureStorage(), StorageNamespace.SCHOOL_AUTH)
    private val generation = MutableStateFlow<String?>("local-a")
    private val auth = object : CampusAuthRepository by StubCampusAuthRepository() {
        override val privateCacheScope = generation
        override val state = MutableStateFlow<CampusAuthSessionState>(CampusAuthSessionState.Authenticated)
    }
    private val mail = CampusFeatureCookies(parent, StorageNamespace.MAIL, auth)
    private val volunteer = CampusFeatureCookies(parent, StorageNamespace.VOLUNTEER, auth)
    private val cas = Url("https://pass.ujs.edu.cn/cas/login")
    private val ehall = Url("http://ehall.ujs.edu.cn/appShow")

    @Test fun applicationCookiesAreLocalAndInvalidatedOnOwnerChange() = runBlocking {
        parent.addCookie(cas, Cookie("parent", "fixture", path = "/cas", secure = true))
        parent.addCookie(ehall, Cookie("campus", "fixture", path = "/"))
        volunteer.lease {
            assertEquals(listOf("campus"), volunteer.get(ehall).map { it.name })
            volunteer.addCookie(ehall, Cookie("app", "fixture", path = "/"))
            assertEquals(2, volunteer.get(ehall).size)
        }
        mail.lease {
            assertEquals(listOf("parent"), mail.get(cas).map { it.name })
            assertTrue(mail.get(ehall).isEmpty())
        }
        assertEquals(1, parent.get(ehall).size)
        assertFailsWith<CampusFailure> {
            volunteer.lease { generation.value = "local-b" }
        }
        volunteer.lease { assertEquals(listOf("campus"), volunteer.get(ehall).map { it.name }) }
    }

    @Test fun brokerRedirectUpgradesBeforeMailRequestAndNeverImportsAnApplicationCookie() = runBlocking {
        val seen = mutableListOf<String>()
        val engine = MockEngine { req ->
            seen += req.url.host
            when (req.url.host) {
                "pass.ujs.edu.cn" -> respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "http://mailqzj.ujs.edu.cn/"))
                "mailqzj.ujs.edu.cn" -> {
                    assertNull(req.headers[HttpHeaders.Cookie])
                    respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "http://mail.ujs.edu.cn/cgi-bin/frame_html"))
                }
                else -> {
                    assertEquals(URLProtocol.HTTPS, req.url.protocol)
                    respond("ok", headers = headersOf(HttpHeaders.SetCookie, "app=fixture; Path=/; Secure"))
                }
            }
        }
        val client = HttpClient(engine) { followRedirects = false; install(HttpCookies) { storage = mail } }
        try {
            val rewriter = WrdWebVpnUrlRewriter()
            val executor = CampusHttpExecutor(IsolatedHttpClient(NetworkNamespace.MAIL, client, mail),
                object : PlatformNetworkSignalProvider { override fun currentSignal() = NetworkSignal(false, false, false) },
                VpnConflictProbe(), rewriter)
            val api = DefaultCampusSessionClient(executor, mail, auth, rewriter)
            val response = api.get(cas.toString())
            assertEquals(listOf("pass.ujs.edu.cn", "mailqzj.ujs.edu.cn", "mail.ujs.edu.cn"), seen)
            assertTrue(parent.get(Url(response.finalUrl)).isEmpty())
            assertEquals(listOf("app"), api.exportCookiesForUrl(response.finalUrl).map { it.name })
            assertFailsWith<CampusFailure> { api.get("https://other.ujs.edu.cn/") }
            assertEquals(3, seen.size)
        } finally { client.close() }
    }
}
