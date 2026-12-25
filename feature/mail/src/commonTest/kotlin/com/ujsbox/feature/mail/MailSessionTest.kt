package com.ujsbox.feature.mail

import com.ujsbox.core.common.DiagnosticLogStore
import com.ujsbox.core.common.DomainError
import com.ujsbox.core.network.*
import com.ujsbox.core.storage.*
import com.ujsbox.schoolauth.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.cookies.*
import io.ktor.http.*
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class MailSessionTest {
    @Test fun nativeCasPathDoesNotShadowRenewedGrant() = runBlocking {
        exercise(importPath = "/cas/", domain = ".mail.ujs.edu.cn", folded = true)
    }

    @Test fun parentDomainMailCookieStaysOnMailOrigin() = runBlocking {
        exercise(importPath = "/cas", domain = ".ujs.edu.cn", folded = true)
    }

    @Test fun separateHeadersAndGatewayKeepWorking() = runBlocking {
        exercise(importPath = "/cas", domain = ".mail.ujs.edu.cn", folded = false)
        exercise(importPath = "/", domain = "webvpn.ujs.edu.cn", folded = true, vpn = true)
    }

    @Test fun genuineDenialStillExpiresAfterOneRevalidation() = runBlocking {
        exercise(importPath = "/cas", domain = ".mail.ujs.edu.cn", folded = true, deny = true)
    }

    @Test fun casLoginFormOnRevalidationExpiresTheCampusSession() = runBlocking {
        exercise(importPath = "/cas/", domain = ".mail.ujs.edu.cn", folded = true, expireCas = true)
    }

    private suspend fun exercise(importPath: String, domain: String, folded: Boolean, vpn: Boolean = false,
        deny: Boolean = false, expireCas: Boolean = false) {
        val store = InMemorySecureStorage()
        val parent = SecureCookiesStorage(store, StorageNamespace.SCHOOL_AUTH, sharedCookieDomains = setOf("ujs.edu.cn"))
        val logs = DiagnosticLogStore()
        val signals = object : PlatformNetworkSignalProvider {
            override fun currentSignal() = NetworkSignal(false, false, false)
        }
        val rewriter = WrdWebVpnUrlRewriter()
        fun route(url: String) = if (vpn) rewriter.rewrite(url) else url
        fun isolated(ns: NetworkNamespace, jar: CookiesStorage, handler: MockRequestHandler) =
            IsolatedHttpClient(ns, HttpClient(MockEngine(handler)) {
                followRedirects = false
                install(HttpCookies) { storage = jar }
            }, jar)
        val login = "https://pass.ujs.edu.cn/cas/login"
        var verifications = 0
        val school = isolated(NetworkNamespace.SCHOOL_AUTH, parent) { request ->
            verifications++
            assertContains(request.headers[HttpHeaders.Cookie].orEmpty(), "CASTGC=")
            if (expireCas && verifications > 1) return@isolated respond(
                "<input type='password'><input name='execution' value='step'><input id='pwdDefaultEncryptSalt' value='fixture'>")
            val path = if (vpn) "/" else "/cas"
            respond("登录成功", headers = headersOf("set-cookie", "CASTGC=renewed; Path=$path; Secure; HttpOnly; Max-Age=60"))
        }
        val auth = DefaultCampusAuthRepository(CampusHttpExecutor(school, signals, VpnConflictProbe(), rewriter), parent, store)
        val jar = CampusFeatureCookies(parent, StorageNamespace.MAIL, auth)
        var attempts = 0
        val mail = isolated(NetworkNamespace.MAIL, jar) { request ->
            val url = if (vpn) Url(assertNotNull(rewriter.restore(request.url.toString()))) else request.url
            val cookies = request.headers[HttpHeaders.Cookie].orEmpty()
            when (url.host) {
                "pass.ujs.edu.cn" -> {
                    attempts++
                    assertEquals("http://mailqzj.ujs.edu.cn/", url.parameters["service"])
                    if (expireCas || parseClientCookies(cookies).firstOrNull { it.first == "CASTGC" }?.second != "renewed")
                        respond("<input type='password'>")
                    else respond("", HttpStatusCode.Found, headersOf("location", route("http://mailqzj.ujs.edu.cn/?ticket=hidden-ticket")))
                }
                "mailqzj.ujs.edu.cn" -> {
                    if (!vpn) assertEquals("", cookies)
                    respond("", HttpStatusCode.Found, headersOf("Location", route("http://mail.ujs.edu.cn/cgi-bin/login")))
                }
                "mail.ujs.edu.cn" -> {
                    assertEquals(URLProtocol.HTTPS, url.protocol)
                    if (!vpn) assertFalse("CASTGC" in cookies)
                    if (url.encodedPath == "/cgi-bin/login") {
                        val path = if (vpn) Url(route("https://mail.ujs.edu.cn/cgi-bin/")).encodedPath else "/cgi-bin/"
                        val fields = listOf(
                            "first=ok; Path=$path; Expires=Wed, 09 Jun 2038 10:18:14 GMT; Secure",
                            "mailSession=hidden-value==; Domain=$domain; Path=$path; Secure; HttpOnly",
                        )
                        respond("""<script>var next = "frame_html?sid=hidden-sid"</script>""",
                            headers = headersOf("sEt-CoOkIe", if (folded) listOf(fields.joinToString(", ")) else fields))
                    } else {
                        assertEquals("hidden-sid", url.parameters["sid"])
                        if (deny || "first=ok" !in cookies || "mailSession=hidden-value==" !in cookies) {
                            respond("", HttpStatusCode.Forbidden)
                        } else when (url.encodedPath) {
                            "/cgi-bin/frame_html" -> respond("ok")
                            "/cgi-bin/folderlist" -> respond("""{"alias":"fixture","folders":[{"totalnew":1,"sysfolders":[{"folder":[{"id":1,"DATA":"收件箱","unread":1,"total":1}]}]}]}""")
                            "/cgi-bin/mail_list" -> respond("""{"mails":[{"items":[{"item":[{"id":"fixture","folderid":1}]}]}]}""")
                            else -> error("Unexpected mail action")
                        }
                    }
                }
                else -> error("Unexpected host")
            }
        }
        try {
            auth.completeWebLogin("", false, vpn, route(login), listOf(
                SyncedWebCookie("CASTGC", "imported", Url(route(login)).host, importPath, true, true)))
            assertEquals(CampusAuthSessionState.Authenticated, auth.state.value)
            val client = DefaultCampusSessionClient(CampusHttpExecutor(mail, signals, VpnConflictProbe(), rewriter, logs), jar, auth, rewriter)
            val repo = DefaultMailRepository(client, store)
            val owner = repo.current()
            if (deny || expireCas) {
                assertIs<DomainError.AuthExpired>(assertFailsWith<CampusFailure> { repo.folders(owner, false) }.error)
                if (expireCas) {
                    assertEquals(CampusAuthSessionState.Expired, auth.state.value)
                    assertEquals(1, attempts)
                    assertEquals(2, verifications)
                    assertTrue(parent.get(Url(login)).isEmpty())
                    assertContains(logs.exportText(), "final=mail.cas hops=0 status=200 requiresLogin=true")
                    return
                }
            } else {
                val inbox = repo.folders(owner, false).folders.single().id
                assertEquals("fixture", repo.page(owner, false, inbox, "", 0).messages.single().mailId)
            }
            assertEquals(if (deny) 2 else 1, attempts)
            assertEquals(attempts, verifications)
            assertEquals(CampusAuthSessionState.Authenticated, auth.state.value)
            assertEquals(listOf("renewed"), parent.get(Url(route(login))).map { it.value })
            assertTrue(client.exportCookiesForUrl(route(login)).none { it.name == "mailSession" })
            assertTrue(client.exportCookiesForUrl(route("http://mailqzj.ujs.edu.cn/")).none { it.name == "mailSession" })
            val trace = logs.exportText()
            assertContains(trace, "start=mail.cas final=mail.login hops=2")
            assertContains(trace, if (deny) "status=403" else "final=mail.list")
            for (secret in listOf("hidden-", "CASTGC", "renewed", "imported", "mailSession", "fixture")) {
                assertFalse(secret in trace)
            }
        } finally {
            mail.close()
            school.close()
        }
    }
}
