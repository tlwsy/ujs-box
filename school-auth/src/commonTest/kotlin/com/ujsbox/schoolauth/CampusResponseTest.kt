package com.ujsbox.schoolauth

import com.ujsbox.core.common.DomainError
import com.ujsbox.core.network.*
import com.ujsbox.core.storage.InMemorySecureStorage
import com.ujsbox.core.storage.StorageNamespace
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.cookies.CookiesStorage
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.http.*
import kotlinx.coroutines.runBlocking
import kotlinx.io.IOException
import kotlin.test.*

class CampusResponseTest {
    private val cas = "https://pass.ujs.edu.cn/cas/login"
    private val login = "https://mail.ujs.edu.cn/cgi-bin/login"
    private val frame = "https://mail.ujs.edu.cn/cgi-bin/frame_html"
    private val rewriter = WrdWebVpnUrlRewriter()
    private val storage = InMemorySecureStorage()
    private val parent = SecureCookiesStorage(storage, StorageNamespace.SCHOOL_AUTH)
    private var vpn = false

    private fun executor(namespace: NetworkNamespace, jar: CookiesStorage, client: HttpClient) =
        CampusHttpExecutor(IsolatedHttpClient(namespace, client, jar), object : PlatformNetworkSignalProvider {
            override fun currentSignal() = NetworkSignal(vpn, false, false)
        }, VpnConflictProbe(), rewriter)

    private suspend fun withSession(namespace: NetworkNamespace, handler: MockRequestHandler,
        check: suspend (CampusSessionClient) -> Unit) {
        val authClient = HttpClient(MockEngine { respond("登录成功") }) {
            install(HttpCookies) { storage = parent }
        }
        try {
            val repo = DefaultCampusAuthRepository(executor(NetworkNamespace.SCHOOL_AUTH, parent, authClient), parent, storage)
            val jar = CampusFeatureCookies(parent, StorageNamespace.valueOf(namespace.name), repo)
            if (namespace != NetworkNamespace.PORTAL) {
                repo.completeWebLogin("fixture", false, false, cas,
                    listOf(SyncedWebCookie("CASTGC", "fixture", "pass.ujs.edu.cn", "/cas", true, true)))
                assertEquals(CampusAuthSessionState.Authenticated, repo.state.value)
            }
            val client = HttpClient(MockEngine(handler)) {
                followRedirects = false
                install(HttpCookies) { storage = jar }
            }
            try {
                check(DefaultCampusSessionClient(executor(namespace, jar, client), jar, repo, rewriter))
            } finally { client.close() }
        } finally { authClient.close() }
    }

    @Test fun mailLoginDecodesDeclaredCharsetAndReplacesBadInput() = runBlocking {
        val title = "正在登录腾讯企业邮箱"
        val chinese = "d5fdd4dab5c7c2bcccdad1b6c6f3d2b5d3cacfe4".hexToByteArray()
        val redirect = "</title><script>location='frame_html?sid=fixture'</script>"
        val cases = listOf(
            Triple("GB18030", chinese + "9439fc36".hexToByteArray(), "$title😀"),
            Triple("gbK", chinese, title),
            Triple("\"GB2312\"", chinese, title),
            Triple("ISO-8859-1", byteArrayOf(-23), "é"),
            Triple("UTF-8", byteArrayOf(-1), "�"),
            Triple("unknown-charset", byteArrayOf(-1), "�"),
            Triple("GB18030", byteArrayOf(-1), "�"),
        )
        for ((name, bytes, expected) in cases) {
            withSession(NetworkNamespace.MAIL, { request ->
                assertEquals(login, request.url.toString())
                respond("<title>".encodeToByteArray() + bytes + redirect.encodeToByteArray(),
                    headers = headersOf(HttpHeaders.ContentType, "text/html; charset=$name"))
            }) { api ->
                assertEquals("<title>$expected$redirect", api.get(login).body, name)
            }
        }
    }

    @Test fun foldedMailboxCookiesSurviveParsingAndStayInTheHttpsMailbox() = runBlocking {
        val folded = "tgw_l7_route=fixture; Expires=Mon, 28-Dec-2026 07:32:36 GMT; Path=/; sameSite=None; Secure, " +
            "tinfo=1234.0000*; Domain=mail.ujs.edu.cn; Path=/, " +
            "sms_id=YWJj+/8=; Domain=mail.ujs.edu.cn; Path=/"
        val message = object : HttpMessage {
            override val headers = headersOf(HttpHeaders.SetCookie, folded)
        }
        val cookies = message.setCookie()
        assertEquals(3, cookies.size)
        assertEquals(1798443156000L, cookies.first().expires?.timestamp)
        val expected = setOf("tgw_l7_route=fixture", "tinfo=1234.0000*", "sms_id=YWJj+/8=")
        withSession(NetworkNamespace.MAIL, { request ->
            if (request.url.toString() == login) {
                // Keep the live jar independent of the captured header's historical expiry.
                respond(byteArrayOf(), headers = headersOf(
                    HttpHeaders.ContentType to listOf("text/html; charset=GB18030"),
                    HttpHeaders.SetCookie to listOf(folded.replace("2026", "2099"))))
            } else {
                assertEquals(frame, request.url.toString())
                assertEquals(expected, request.headers[HttpHeaders.Cookie]?.split("; ")?.toSet())
                respond("ok")
            }
        }) { api ->
            assertEquals("", api.get(login).body)
            assertEquals("ok", api.get(frame).body)
            assertTrue(api.exportCookiesForUrl(frame).all { it.secure })
            assertTrue(api.exportCookiesForUrl("http://mailqzj.ujs.edu.cn/").isEmpty())
            assertTrue(parent.get(Url(frame)).isEmpty())
        }
    }

    @Test fun autoVerifiedDirectKeepsOriginalFailuresWithoutProbingTheGateway() = runBlocking {
        for (namespace in listOf(NetworkNamespace.MAIL, NetworkNamespace.ACADEMIC)) {
            val target = if (namespace == NetworkNamespace.MAIL) cas else "http://jwxt.ujs.edu.cn/sso/jziotlogin"
            val requests = mutableListOf<String>()
            withSession(namespace, { request ->
                requests += request.url.toString()
                if (request.url.host == "webvpn.ujs.edu.cn") respond("<input type=password>")
                else if (namespace == NetworkNamespace.ACADEMIC) throw HttpRequestTimeoutException(request)
                else throw IOException("synthetic disconnect")
            }) { api ->
                assertEquals(CampusNetworkMode.AUTO, api.networkMode.value)
                val error = if (namespace == NetworkNamespace.MAIL) DomainError.NetworkUnavailable else DomainError.Timeout
                vpn = false
                assertEquals(error, assertFailsWith<CampusFailure> { api.get(target) }.error)
                vpn = true
                assertIs<DomainError.VpnConflict>(assertFailsWith<CampusFailure> { api.get(target) }.error)
                assertEquals(error, assertFailsWith<CampusFailure> { api.get(target, true) }.error)
                assertEquals(listOf(target, target, target), requests)
                assertEquals(CampusAuthSessionState.Authenticated, api.sessionState.value)
            }
        }
    }

    @Test fun autoAnonymousPortalCanStillTryWebVpnAfterDirectDisconnect() = runBlocking {
        val target = "http://ehall.ujs.edu.cn/new/index.html"
        val requests = mutableListOf<String>()
        withSession(NetworkNamespace.PORTAL, { request ->
            requests += request.url.toString()
            assertNull(request.headers[HttpHeaders.Cookie])
            if (request.url.host == "ehall.ujs.edu.cn") throw IOException("synthetic disconnect")
            respond("public")
        }) { api ->
            assertTrue(api.get(target).viaWebVpn)
            assertEquals(listOf(target, rewriter.rewrite(target)), requests)
        }
    }
}
