package com.ujsbox.shared

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.ujsbox.core.common.DomainError
import com.ujsbox.core.network.*
import com.ujsbox.core.storage.*
import com.ujsbox.core.storage.db.UjsBoxCache
import com.ujsbox.feature.academic.*
import com.ujsbox.feature.portal.*
import com.ujsbox.schoolauth.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.http.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.IOException
import kotlin.test.*

class Phase3SchoolRepositoryTest {
    private class Fixture(vpn: Boolean = false, handler: MockRequestHandler) : AutoCloseable {
        private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { UjsBoxCache.Schema.create(it) }
        val cache = NamespacedCacheStore(driver)
        private val store = InMemorySecureStorage().apply { write(StorageNamespace.SCHOOL_AUTH, "academicCacheScope", "fixture-scope") }
        val jar = SecureCookiesStorage(store, StorageNamespace.SCHOOL_AUTH, sharedCookieDomains = setOf("ujs.edu.cn"))
        private val http = HttpClient(MockEngine(handler)) { followRedirects = false; install(HttpCookies) { storage = jar } }
        val rewriter = WrdWebVpnUrlRewriter()
        private val executor = CampusHttpExecutor(IsolatedHttpClient(NetworkNamespace.SCHOOL_AUTH, http, jar),
            object : PlatformNetworkSignalProvider { override fun currentSignal() = NetworkSignal(vpn, false, false) }, VpnConflictProbe(), rewriter)
        val auth = DefaultCampusAuthRepository(executor, jar, store)
        val session = DefaultCampusSessionClient(executor, jar, auth, rewriter)
        val academic = DefaultAcademicRepository(session, cache)
        val portal = DefaultPortalRepository(session, cache)
        override fun close() { http.close(); cache.close() }
    }
    private val term = AcademicTerm.forSemester(2026, "3")
    @Test fun atomicCacheSurvivesPartialFetchAndOfflineReconstruction() = runBlocking {
        var offline = false
        var rejectExams = false
        Fixture { req ->
            if (offline) throw IOException("synthetic offline")
            assertEquals(HttpMethod.Post, req.method)
            val form = parseQueryString(req.body.toByteArray().decodeToString())
            assertEquals("2026", form["xnm"]); assertEquals("3", form["xqm"])
            when {
                "kbcx" in req.url.encodedPath -> respond("""{"kbList":[{"kcmc":"教务样例","jcs":"1-2","xqj":1}]}""")
                "cjcx" in req.url.encodedPath -> respond("""{"items":[{"kcmc":"成绩${form["queryModel.currentPage"]}","cj":90}],"totalPage":2}""")
                rejectExams -> respond("unavailable", HttpStatusCode.ServiceUnavailable)
                else -> respond("""{"items":[]}""")
            }
        }.use { f ->
            assertNull(f.academic.cached(term))
            val online = f.academic.refresh(term)
            assertEquals(listOf("成绩1", "成绩2"), online.grades.map { it.courseName })
            val reopened = DefaultAcademicRepository(f.session, f.cache)
            assertEquals(online, reopened.cached(term)); assertNull(reopened.cached(AcademicTerm.forSemester(2026, "12")))
            rejectExams = true
            assertIs<DomainError.HttpFailure>(assertFailsWith<CampusFailure> { reopened.refresh(term) }.error)
            offline = true
            assertEquals(DomainError.NetworkUnavailable, assertFailsWith<CampusFailure> { reopened.refresh(term) }.error)
            assertEquals(online, reopened.cached(term))
            f.auth.signOut()
            assertNull(reopened.cached(term))
        }
    }
    @Test fun vpnConflictAndOneRequestIgnore() = runBlocking<Unit> {
        Fixture(true) { throw IOException("synthetic offline") }.use { f ->
            assertIs<DomainError.VpnConflict>(assertFailsWith<CampusFailure> { f.academic.refresh(term) }.error)
            assertEquals(DomainError.NetworkUnavailable, assertFailsWith<CampusFailure> { f.academic.refresh(term, true) }.error)
            assertIs<DomainError.VpnConflict>(assertFailsWith<CampusFailure> { f.portal.refresh() }.error)
        }
    }
    @Test fun directAndRewrittenCasFormsExpireTheAcademicSession() = runBlocking {
        for (mode in listOf(CampusNetworkMode.CAMPUS_DIRECT, CampusNetworkMode.WEBVPN)) {
            val cas = "https://pass.ujs.edu.cn/cas/login"
            val landing = if (mode == CampusNetworkMode.WEBVPN) WrdWebVpnUrlRewriter().rewrite(cas) else cas
            val seen = mutableListOf<String>()
            Fixture { req -> seen += req.url.toString(); if (req.url.toString() == landing) respond("<form><input name='p' type='password'></form>")
                else respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, landing)) }.use { f ->
                f.auth.setNetworkMode(mode)
                assertIs<DomainError.AuthExpired>(assertFailsWith<CampusFailure> { f.academic.refresh(term) }.error, seen.toString())
                assertNull(f.academic.cached(term))
            }
        }
    }
    @Test fun curatedLinksAndHostPathCookieSelectionInAllModes() = runBlocking {
        Fixture { respond("ok") }.use { f ->
            val target = "https://lib.ujs.edu.cn/"
            assertEquals(listOf("ehall", "jwc", "lib", "card", "cas"), f.portal.catalog.map { it.serviceId })
            f.jar.addCookie(Url(target), Cookie("lib", "fixture", path = "/", secure = true, httpOnly = true))
            f.jar.addCookie(Url(target), Cookie("nested", "fixture", path = "/private"))
            f.jar.addCookie(Url(target), Cookie("shared", "fixture", domain = ".ujs.edu.cn", path = "/"))
            f.jar.addCookie(Url("https://pass.ujs.edu.cn/cas/login"), Cookie("cas", "fixture", path = "/"))
            f.jar.addCookie(Url(f.rewriter.rewrite(target)), Cookie("gateway", "fixture", path = "/"))
            for (mode in CampusNetworkMode.entries) {
                f.auth.setNetworkMode(mode)
                val via = mode == CampusNetworkMode.WEBVPN
                val url = if (via) f.rewriter.rewrite(target) else target
                assertEquals(url, f.session.resolveTargetUrl(target))
                val plan = f.portal.open("lib")
                assertEquals(url, plan.resolvedUrl); assertEquals(via, plan.viaWebVpn)
                assertEquals(setOf("shared", if (via) "gateway" else "lib"), plan.syncedCookies.map { it.name }.toSet())
                assertTrue(plan.syncedCookies.all { it.domain == Url(url).host })
                if (!via) assertTrue(plan.syncedCookies.single { it.name == "lib" }.let { it.secure && it.httpOnly })
                assertEquals("lib", f.cache.read(StorageNamespace.PORTAL, "lastService.v1"))
            }
        }
    }
    @Test fun autoLaunchUsesGatewayWhenDirectTransportFails() = runBlocking {
        Fixture { req -> if (req.url.host == "lib.ujs.edu.cn") throw IOException("synthetic offline") else respond("ok") }.use { f ->
            val plan = f.portal.open("lib")
            assertEquals(f.rewriter.rewrite("https://lib.ujs.edu.cn/"), plan.resolvedUrl)
            assertTrue(plan.viaWebVpn)
        }
    }
    @Test fun rejectsForeignTargetsAndRedirectsBeforeSending() = runBlocking {
        val observed = mutableListOf<String>()
        Fixture { req -> observed += req.url.host
            respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://foreign.invalid/")) }.use { f ->
            for (url in listOf("https://foreign.invalid/", "https://lib.ujs.edu.cn.foreign.invalid/", "https://user@lib.ujs.edu.cn/",
                "http://lib.ujs.edu.cn/", "https://lib.ujs.edu.cn:8443/", f.rewriter.rewrite("https://foreign.invalid/"),
                "https://webvpn.ujs.edu.cn/https/malformed/", f.rewriter.rewrite("https://lib.ujs.edu.cn/") + "../x")) {
                assertFailsWith<IllegalArgumentException> { f.session.resolveTargetUrl(url) }
                assertFailsWith<IllegalArgumentException> { f.session.exportCookiesForUrl(url) }
                assertFailsWith<IllegalArgumentException> { f.session.postForm(url, emptyMap()) }
            }
            assertFailsWith<CampusFailure> { f.portal.open("unknown") }
            assertTrue(observed.isEmpty())
            assertFailsWith<IllegalArgumentException> { f.portal.open("lib") }
            assertEquals(listOf("lib.ujs.edu.cn"), observed)
        }
    }

    @Test fun academicViewModelTabSwitchDoesNotFireExtraHttpRequests() = runBlocking {
        var httpRequests = 0
        Fixture { req ->
            httpRequests++
            when {
                "kbcx" in req.url.encodedPath -> respond("""{"kbList":[{"kcmc":"算法","cdmc":"三江楼","jcs":"1-2","xqj":1,"zcd":"1-30周"}]}""")
                "cjcx" in req.url.encodedPath -> respond("""{"items":[{"kch":"CS1","kcmc":"算法","xf":"3.0","cj":95,"jd":"4.5"}],"totalPage":1}""")
                else -> respond("""{"items":[{"kch":"CS1","kcmc":"算法","kssj":"第18周","cdmc":"三江楼","zwh":"08"}],"totalPage":1}""")
            }
        }.use { f ->
            val vm = AcademicViewModel(f.academic)
            val initial = withTimeout(3000) {
                assertIs<AcademicUiState.Content>(vm.state.first { it is AcademicUiState.Content })
            }
            assertEquals(AcademicTab.TIMETABLE, initial.activeTab)
            val requestsAfterLoad = httpRequests
            assertTrue(requestsAfterLoad >= 3)

            vm.onEvent(AcademicUiEvent.SelectTab(AcademicTab.GRADES))
            assertEquals(AcademicTab.GRADES, assertIs<AcademicUiState.Content>(vm.state.value).activeTab)

            vm.onEvent(AcademicUiEvent.SelectTab(AcademicTab.EXAMS))
            assertEquals(AcademicTab.EXAMS, assertIs<AcademicUiState.Content>(vm.state.value).activeTab)

            vm.onEvent(AcademicUiEvent.SelectTab(AcademicTab.TIMETABLE))
            assertEquals(AcademicTab.TIMETABLE, assertIs<AcademicUiState.Content>(vm.state.value).activeTab)

            vm.onEvent(AcademicUiEvent.SelectWeek(31))
            assertEquals(30, assertIs<AcademicUiState.Content>(vm.state.value).selectedWeek)

            assertEquals(requestsAfterLoad, httpRequests)

            vm.onEvent(AcademicUiEvent.SelectTerm(2026, "invalid"))
            assertIs<DomainError.ParseFailure>(assertIs<AcademicUiState.Error>(vm.state.value).error)
            assertEquals(requestsAfterLoad, httpRequests)
        }
    }

    @Test fun portalViewModelOpenServiceDismissLaunchPlanAndRejectsUnsafeTargets() = runBlocking {
        var redirectTarget: String? = null
        Fixture {
            val target = redirectTarget
            if (target == null) respond("ok")
            else respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, target))
        }.use { f ->
            val vm = PortalViewModel(f.portal)
            assertIs<PortalUiState.Content>(vm.state.value)
            assertNull(vm.activeLaunchPlan.value)

            vm.onEvent(PortalUiEvent.OpenService("lib"))
            val plan = withTimeout(3000) { assertNotNull(vm.activeLaunchPlan.first { it != null }) }
            assertEquals("lib", plan.serviceId)
            assertEquals("https://lib.ujs.edu.cn/", plan.resolvedUrl)

            vm.onEvent(PortalUiEvent.DismissLaunchPlan)
            assertNull(vm.activeLaunchPlan.value)
            assertIs<PortalUiState.Content>(vm.state.value)

            val unsafeRedirects = listOf(
                "http://lib.ujs.edu.cn/",
                "https://foreign.invalid/",
                "https://lib.ujs.edu.cn.foreign.invalid/",
                f.rewriter.rewrite("https://lib.ujs.edu.cn/") + "../escape",
            )
            for (unsafe in unsafeRedirects) {
                redirectTarget = unsafe
                vm.onEvent(PortalUiEvent.OpenService("lib"))
                withTimeout(3000) { assertIs<PortalUiState.Error>(vm.state.first { it is PortalUiState.Error }) }
                assertNull(vm.activeLaunchPlan.value)
            }
        }
    }
}
