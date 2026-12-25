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

    @Test fun academicAndPortalResponsesCannotMutateTheSchoolJarOrEachOther() = runBlocking {
        val portal = CampusFeatureCookies(parent, StorageNamespace.PORTAL, auth)
        val academic = CampusFeatureCookies(parent, StorageNamespace.ACADEMIC, auth)
        val grant = Cookie("CASTGC", "fixture", path = "/cas", secure = true)
        parent.addCookie(cas, grant)
        parent.addCookie(ehall, Cookie("campus", "fixture", path = "/"))
        academic.lease {
            academic.addCookie(cas, grant.copy(value = "", maxAge = 0))
            academic.addCookie(ehall, Cookie("academic", "private", path = "/"))
        }
        portal.lease {
            assertEquals("fixture", portal.get(cas).single().value)
            assertEquals("campus", portal.get(ehall).single().name)
            portal.addCookie(cas, grant.copy(value = "local"))
        }
        assertEquals("fixture", parent.get(cas).single().value)
        academic.lease { assertEquals("fixture", academic.get(cas).single().value) }
        auth.state.value = CampusAuthSessionState.SignedOut
        portal.lease {
            assertTrue(portal.get(cas).isEmpty())
            assertTrue(portal.get(ehall).isEmpty())
        }
        assertFailsWith<CampusFailure> { academic.lease { academic.get(cas) } }
        auth.state.value = CampusAuthSessionState.Authenticated
        generation.value = "local-b"
        academic.lease { assertEquals("campus", academic.get(ehall).single().name) }
    }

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

    @Test fun mailParentDomainIsPinnedToIssuerAndObeysDeletionAndOwnerChanges() = runBlocking {
        val login = Url("https://mail.ujs.edu.cn/cgi-bin/login")
        val broker = Url("http://mailqzj.ujs.edu.cn/")
        val broad = Cookie("app", "fixture", domain = ".ujs.edu.cn", path = "/")
        mail.lease {
            mail.addCookie(broker, broad)
            mail.addCookie(cas, broad)
            mail.addCookie(login, broad.copy(domain = ".edu.cn"))
            assertTrue(mail.get(login).isEmpty())
            mail.addCookie(login, broad)
            assertTrue(mail.get(login).single().secure)
            for (other in listOf(cas, broker, Url("https://webvpn.ujs.edu.cn/"), Url("http://mail.ujs.edu.cn/"),
                Url("https://sub.mail.ujs.edu.cn/"))) assertTrue(mail.get(other).isEmpty())
            assertTrue(parent.get(login).isEmpty())
            mail.addCookie(login, broad.copy(maxAge = 0))
            assertTrue(mail.get(login).isEmpty())
            mail.addCookie(login, broad.copy(domain = null, value = "host"))
            mail.addCookie(login, broad.copy(maxAge = 0))
            assertEquals("host", mail.get(login).single().value)
            mail.addCookie(login, broad)
        }
        generation.value = "local-b"
        mail.lease { assertTrue(mail.get(login).isEmpty()) }
    }

    @Test fun multipartMailStaysOnThePinnedHttpsActionAndCannotReplay() = runBlocking {
        var posts = 0
        val engine = MockEngine { req ->
            posts++
            assertEquals(HttpMethod.Post, req.method)
            assertEquals(URLProtocol.HTTPS, req.url.protocol)
            assertEquals("mail.ujs.edu.cn", req.url.host)
            assertEquals("/cgi-bin/compose_send", req.url.encodedPath)
            assertTrue(req.url.parameters.isEmpty())
            assertTrue(req.body.contentType?.match(ContentType.MultiPart.FormData) == true)
            respond("", HttpStatusCode.TemporaryRedirect, headersOf(HttpHeaders.Location, "https://pass.ujs.edu.cn/cas/login"))
        }
        val client = HttpClient(engine) { followRedirects = false; install(HttpCookies) { storage = mail } }
        try {
            val rewriter = WrdWebVpnUrlRewriter()
            val executor = CampusHttpExecutor(IsolatedHttpClient(NetworkNamespace.MAIL, client, mail),
                object : PlatformNetworkSignalProvider { override fun currentSignal() = NetworkSignal(false, false, false) },
                VpnConflictProbe(), rewriter)
            val api = DefaultCampusSessionClient(executor, mail, auth, rewriter)
            val target = "https://mail.ujs.edu.cn/cgi-bin/compose_send"
            val fields = mapOf("subject" to "fixture")
            for (other in listOf(cas.toString(), "https://mail.ujs.edu.cn/cgi-bin/readmail", "$target?other=1")) {
                assertFailsWith<CampusFailure> { api.postMultipart(other, fields, false) }
            }
            assertFailsWith<CampusFailure> { api.postMultipart(target, mapOf("bad\r\nname" to "data"), false) }
            assertEquals(0, posts)
            assertFailsWith<CampusFailure> { api.postMultipart(target, fields, false) }
            assertEquals(1, posts)
        } finally { client.close() }
    }

    @Test fun binaryTransfersPinTheHostAndActionRejectRedirectsAndBoundTheBody() = runBlocking {
        var calls = 0
        val engine = MockEngine { req ->
            calls++
            assertEquals("mail.ujs.edu.cn", req.url.host)
            when (calls) {
                1 -> {
                    assertEquals(HttpMethod.Post, req.method)
                    assertEquals("file%20a.txt", req.headers["X-QQMAIL-FILENAME"])
                    respond("", HttpStatusCode.TemporaryRedirect, headersOf(HttpHeaders.Location, "https://pass.ujs.edu.cn/"))
                }
                2 -> respond("login", headers = headersOf(HttpHeaders.ContentType, "text/html"))
                3 -> respond(ByteArray(65537))
                else -> respond(byteArrayOf(0, -1, 42), headers = headersOf(HttpHeaders.ContentDisposition, "attachment"))
            }
        }
        val client = HttpClient(engine) { followRedirects = false; install(HttpCookies) { storage = mail } }
        try {
            val rewriter = WrdWebVpnUrlRewriter()
            val executor = CampusHttpExecutor(IsolatedHttpClient(NetworkNamespace.MAIL, client, mail),
                object : PlatformNetworkSignalProvider { override fun currentSignal() = NetworkSignal(false, false, false) },
                VpnConflictProbe(), rewriter)
            val api = DefaultCampusSessionClient(executor, mail, auth, rewriter)
            val upload = "https://mail.ujs.edu.cn/cgi-bin/upload?sid=fixture"
            val download = "https://mail.ujs.edu.cn/cgi-bin/download?sid=fixture"
            val bytes = byteArrayOf(1)
            for (target in listOf(download, cas.toString(), upload + "&sid=duplicate")) {
                assertFailsWith<CampusFailure> { api.uploadMailFile(target, "file", bytes, false) }
            }
            assertFailsWith<CampusFailure> { api.uploadMailFile(upload, "bad\r\nname", bytes, false) }
            assertFailsWith<CampusFailure> { api.downloadMailFile(upload, false) }
            assertEquals(0, calls)
            assertFailsWith<CampusFailure> { api.uploadMailFile(upload, "file a.txt", bytes, false) }
            assertEquals(1, calls)
            assertFailsWith<CampusFailure> { api.downloadMailFile(download, false) }
            assertFailsWith<CampusFailure> { api.uploadMailFile(upload, "file", bytes, false) }
            assertContentEquals(byteArrayOf(0, -1, 42), api.downloadMailFile(download, false))
            assertEquals(4, calls)
        } finally { client.close() }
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
