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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.IOException
import kotlin.test.*

class Phase3SchoolRepositoryTest {
    private class Fixture(
        vpn: Boolean = false,
        val store: InMemorySecureStorage = InMemorySecureStorage().apply {
            runBlocking { write(StorageNamespace.SCHOOL_AUTH, "academicCacheScope", "fixture-scope") }
        },
        handler: MockRequestHandler,
    ) : AutoCloseable {
        private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { UjsBoxCache.Schema.create(it) }
        val cache = NamespacedCacheStore(driver)
        var now = System.currentTimeMillis()
        val jar = SecureCookiesStorage(store, StorageNamespace.SCHOOL_AUTH, clockMillis = { now }, sharedCookieDomains = setOf("ujs.edu.cn"))
        private val http = HttpClient(MockEngine(handler)) { followRedirects = false; install(HttpCookies) { storage = jar } }
        val rewriter = WrdWebVpnUrlRewriter()
        private val executor = CampusHttpExecutor(IsolatedHttpClient(NetworkNamespace.SCHOOL_AUTH, http, jar),
            object : PlatformNetworkSignalProvider { override fun currentSignal() = NetworkSignal(vpn, false, false) }, VpnConflictProbe(), rewriter)
        val auth = DefaultCampusAuthRepository(executor, jar, store)
        val session = DefaultCampusSessionClient(executor, jar, auth, rewriter)
        val diagnostics = com.ujsbox.core.common.DiagnosticLogStore()
        val academic = DefaultAcademicRepository(session, cache, diagnostics = diagnostics)
        val portal = DefaultPortalRepository(session, cache)
        override fun close() { http.close(); cache.close() }
    }
    private val term = AcademicTerm.forSemester(2026, "3")
    private suspend fun Fixture.login(): String {
        auth.completeWebLogin("fixture", true, false, "https://pass.ujs.edu.cn/cas/login",
            listOf(SyncedWebCookie("CASTGC", "fixture", "pass.ujs.edu.cn", "/cas", true, true)))
        assertEquals(CampusAuthSessionState.Authenticated, auth.state.value)
        return assertNotNull(auth.cacheScope.value)
    }

    @Test fun expiredRestartDisplaysLocalSqliteProfileAndAnonymousLoginResyncsIt() = runBlocking {
        withTimeout(10000) {
            var rejectCas = false
            var timetableQueries = 0
            val handler: MockRequestHandler = { req ->
                when {
                    req.url.host == "pass.ujs.edu.cn" -> if (rejectCas) respond("", HttpStatusCode.Unauthorized)
                        else respond("登录成功")
                    req.url.encodedPath == "/sso/jziotlogin" -> respond("ok")
                    "kbcx" in req.url.encodedPath -> {
                        timetableQueries++
                        respond("""{"kbList":[{"kcmc":"课表$timetableQueries","jcs":"1-2","xqj":1,"zcd":"1-30周"}]}""")
                    }
                    else -> respond("""{"items":[]}""")
                }
            }
            Fixture(store = InMemorySecureStorage(), handler = handler).use { first ->
                val scope = first.login()
                val current = AcademicUiState.Content(1, emptyList()).selectedTerm
                val original = first.academic.refresh(current)
                val calendar = UjsAcademicCalendar.defaultConfigFor(current).copy(
                    firstMondayIso = UjsAcademicCalendar.calibrateFirstMondayFromCurrentWeek(3),
                    source = CalendarSource.USER_CALIBRATED,
                )
                val overlay = TimetableOverlayStoreData(customCourses = listOf(
                    CustomCourseEntry("custom:1", "自习", weekday = 3, firstPeriod = 5),
                ))
                first.academic.writeCalendar(scope, current, calendar)
                first.academic.writeOverlay(scope, current, overlay)
                first.academic.writeReminderSettings(scope, CourseReminderSettings(enabled = true))
                // Reopen the encrypted jar and auth clients against the same persisted SQLite data.
                Fixture(store = first.store, handler = handler).use { restarted ->
                    val academic = DefaultAcademicRepository(restarted.session, first.cache)
                    rejectCas = true
                    restarted.auth.restoreSession()
                    assertEquals(CampusAuthSessionState.Expired, academic.sessionState.value)
                    assertEquals(scope, academic.cacheScope.value)
                    val vm = AcademicViewModel(academic)
                    val offline = assertIs<AcademicUiState.Content>(vm.state.first { it is AcademicUiState.Content })
                    assertTrue(offline.isOfflineCached && offline.needsReauth && !offline.isRefreshing)
                    assertEquals(original.updatedAtEpochMillis, offline.cachedAtEpochMillis)
                    assertEquals("课表1", offline.courses.single().title)
                    assertEquals(overlay, offline.overlay)
                    assertEquals(3, vm.widgetSnapshot.value?.currentWeek)
                    assertTrue(vm.reminderPlan.value.alerts.isNotEmpty())
                    assertEquals(1, timetableQueries)
                    rejectCas = false
                    restarted.auth.completeWebLogin("", false, false, "https://pass.ujs.edu.cn/cas/login",
                        listOf(SyncedWebCookie("CASTGC", "fixture", "pass.ujs.edu.cn", "/cas", true, true)))
                    assertEquals(scope, academic.cacheScope.value)
                    val live = assertIs<AcademicUiState.Content>(vm.state.first {
                        it is AcademicUiState.Content && !it.isOfflineCached && !it.isRefreshing
                    })
                    assertFalse(live.needsReauth)
                    assertEquals("课表2", live.courses.single().title)
                    assertEquals(2, timetableQueries)
                    assertEquals(overlay, live.overlay)
                    assertEquals(calendar.firstMondayIso, live.calendarState?.firstMondayIso)
                    assertEquals(CalendarSource.USER_CALIBRATED, live.calendarState?.source)
                    restarted.auth.signOut()
                    vm.state.first { it is AcademicUiState.Empty }
                    assertNull(vm.widgetSnapshot.value)
                    assertEquals(CourseReminderPlan(true, emptyList()), vm.reminderPlan.value)
                    assertNull(academic.cached(current))
                }
            }
        }
    }

    @Test fun academicReadReestablishesServiceOnceWithoutChangingCacheScope() = runBlocking {
        var checks = 0
        var entries = 0
        var queries = 0
        Fixture { req ->
            when {
                req.url.host == "pass.ujs.edu.cn" -> { checks++; respond("登录成功") }
                req.url.encodedPath == "/sso/jziotlogin" -> { entries++; respond("ok") }
                "kbcx" in req.url.encodedPath -> {
                    if (++queries == 1) respond("", HttpStatusCode.Unauthorized)
                    else respond("""{"kbList":[]}""")
                }
                else -> respond("""{"items":[]}""")
            }
        }.use { f ->
            val scope = f.login()
            val snapshot = f.academic.refresh(term)
            assertEquals(snapshot, f.academic.cached(term))
            assertEquals(scope, f.session.cacheScope.value)
            assertEquals(2, checks) // Initial confirmation and one recovery.
            assertEquals(2, entries)
            assertEquals(2, queries)
        }
    }

    @Test fun academicDenialStopsAfterOneRetryAndOnlyCasCanExpireTheWholeLogin() = runBlocking {
        for (casExpired in listOf(false, true)) {
            var checks = 0
            var entries = 0
            Fixture { req ->
                when (req.url.encodedPath) {
                    "/cas/login" -> respond(if (++checks > 1 && casExpired)
                        "<input type='password'><input name='execution' value='step'><input id='pwdDefaultEncryptSalt' value='fixture'>"
                        else "登录成功")
                    "/sso/jziotlogin" -> {
                        entries++
                        respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "http://jwxt.ujs.edu.cn/xtgl/login_slogin.html"))
                    }
                    "/xtgl/login_slogin.html" -> respond("教务登录")
                    else -> error("unexpected request")
                }
            }.use { f ->
                val scope = f.login()
                val error = assertIs<DomainError.AuthExpired>(assertFailsWith<CampusFailure> { f.academic.refresh(term) }.error)
                assertContains(error.userMessage, if (casExpired) "重新认证" else "教务系统")
                assertEquals(2, checks)
                assertEquals(if (casExpired) 1 else 2, entries)
                assertEquals(scope, f.session.cacheScope.value)
                if (casExpired) {
                    assertEquals(CampusAuthSessionState.Expired, f.session.sessionState.value)
                    assertTrue(f.jar.get(Url("https://pass.ujs.edu.cn/cas/login")).isEmpty())
                }
                assertEquals(if (casExpired) CampusAuthSessionState.Expired else CampusAuthSessionState.Authenticated, f.auth.state.value)
            }
        }
    }

    @Test fun portalRenewsEhallBeforePublicShellAndRetriesOnlyJwxtEntry() = runBlocking {
        var checks = 0
        var entries = 0
        Fixture { req ->
            when (req.url.host) {
                "pass.ujs.edu.cn" -> {
                    assertEquals(HttpMethod.Get, req.method)
                    checks++
                    respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "http://ehall.ujs.edu.cn/new/index.html"))
                }
                "ehall.ujs.edu.cn" -> if (req.url.encodedPath == "/new/index.html") {
                    respond("ok", headers = headersOf(HttpHeaders.SetCookie, "portal=fixture-$checks; Path=/; HttpOnly; Max-Age=3600"))
                } else respond("public shell")
                "jwxt.ujs.edu.cn" -> if (++entries == 1) respond("", HttpStatusCode.Unauthorized) else respond("ok")
                else -> respond("public")
            }
        }.use { f ->
            val scope = f.login()
            val ehall = Url("https://ehall.ujs.edu.cn/")
            assertEquals("fixture-1", f.jar.get(ehall).single().value)
            f.now += 3 * 60 * 60 * 1000L
            assertTrue(f.jar.get(ehall).isEmpty())
            f.portal.open("jwc")
            assertEquals(1, checks)
            val plan = f.portal.open("ehall")
            assertEquals("fixture-2", plan.syncedCookies.single { it.name == "portal" }.value)
            assertEquals("jwxt", f.portal.open("jwxt").serviceId)
            assertEquals(3, checks)
            assertEquals(2, entries)
            assertEquals(scope, f.session.cacheScope.value)
        }
    }

    @Test fun failedRevalidationPreservesLoginAndPropagatesVpnChoice() = runBlocking {
        var checks = 0
        Fixture(true) { req ->
            if (req.url.host == "jwxt.ujs.edu.cn") respond("", HttpStatusCode.Unauthorized)
            else if (++checks == 1) respond("登录成功") else throw IOException("synthetic offline")
        }.use { f ->
            val scope = f.login()
            assertIs<DomainError.VpnConflict>(assertFailsWith<CampusFailure> { f.academic.refresh(term) }.error)
            assertEquals(DomainError.NetworkUnavailable, assertFailsWith<CampusFailure> { f.portal.open("ehall", true) }.error)
            assertEquals(scope, f.session.cacheScope.value)
            assertEquals(CampusAuthSessionState.Authenticated, f.auth.state.value)
            assertEquals(3, checks)
        }
    }

    @Test fun sessionClientDoesNotReplayAnArbitraryRejectedForm() = runBlocking {
        val calls = mutableListOf<HttpMethod>()
        Fixture { req ->
            calls += req.method
            if (req.method == HttpMethod.Get) respond("登录成功") else respond("", HttpStatusCode.Unauthorized)
        }.use { f ->
            f.login()
            assertEquals(401, f.session.postForm("https://ehall.ujs.edu.cn/fixture", emptyMap()).statusCode)
            assertEquals(listOf(HttpMethod.Get, HttpMethod.Post), calls)
        }
    }
    private val evaluationWarning = "【2026-2027学年1学期 未完全评价】正常考成绩未开放查询!"
    private val gradesKey = "grades.all.v1.fixture-scope"
    private val legacyBook = """{"grades":[
        {"courseId":"A","courseName":"数学","termLabel":"2026-2027 第一学期","credit":3.0,"scoreText":"85",
         "gradePoint":3.5,"isPassed":true,"recordKey":"A|2026-3||a","academicYear":2026,"semesterCode":"3"},
        {"courseId":"B","courseName":"实验","termLabel":"2026-2027 第一学期","credit":2.0,"scoreText":"90",
         "gradePoint":4.0,"isPassed":true,"recordKey":"B|2026-3||b","isOutsidePlanOther":true},
        {"courseId":"C","courseName":"写作","termLabel":"2026-2027 第二学期","credit":1.0,"scoreText":"80",
         "gradePoint":3.0,"isPassed":true,"recordKey":"C|2026-12||c"}],
        "auditSource":"ACADEMIC_AUDIT_SYNCED","outsidePlanCourseKeys":["B"],"updatedAtEpochMillis":123}"""

    @Test fun gradeWatchSkipsAuditRetainsClassificationAndHandlesBlockedPagination() = runBlocking {
        var pages = 0
        var blocked = false
        val requests = mutableListOf<String>()
        Fixture { req ->
            requests += req.url.encodedPath
            when (req.url.encodedPath) {
                "/sso/jziotlogin" -> respond("ok")
                "/cjcx/cjcx_cxXscjIndex.html" -> respond("成绩查询")
                "/cjcx/cjcx_cxDgXscj.html" -> {
                    pages++
                    when {
                        pages % 2 == 1 -> respond("""{"totalPage":2,"items":[{"kcmc":"物理","kch":"A","cj":"88"}]}""")
                        blocked -> respond(evaluationWarning, HttpStatusCode.Forbidden)
                        else -> respond("""{"items":[{"kcmc":"实验","kch":"B","cj":"90"}]}""")
                    }
                }
                else -> error("Unexpected request")
            }
        }.use { f ->
            f.cache.write(StorageNamespace.ACADEMIC, gradesKey, legacyBook)
            val book = f.academic.refreshGradesForWatch()
            assertEquals(2, pages)
            assertEquals(AuditClassificationSource.ACADEMIC_AUDIT_SYNCED, book.auditSource)
            assertEquals(setOf("B"), book.outsidePlanCourseKeys)
            assertTrue(book.grades.last().isOutsidePlanOther)
            assertEquals(book, f.academic.cachedAllGrades())
            blocked = true
            val restricted = f.academic.refreshGradesForWatch()
            assertEquals(4, pages)
            assertTrue(restricted.evaluationNotice?.queryBlocked == true)
            assertEquals(book.grades, restricted.grades)
            assertTrue(requests.none { "xsxy" in it })
        }
    }

    @Test fun gradeIndexPrimesOnceAndFullBlocksPreserveLegacyBookUntilRecovery() = runBlocking {
        var index = "<p>fixture-private $evaluationWarning</p>"
        var data = """{"items":[]}"""
        val methods = mutableListOf<HttpMethod>()
        Fixture { req ->
            when (req.url.encodedPath) {
                "/sso/jziotlogin" -> respond("""<a href="/cjcx/cjcx_menu.html?gnmkdm=N4500"></a>""")
                "/cjcx/cjcx_menu.html" -> {
                    methods += req.method
                    assertEquals("N4500", req.url.parameters["gnmkdm"])
                    assertEquals("default", req.url.parameters["layout"])
                    respond(index)
                }
                "/cjcx/cjcx_cxDgXscj.html" -> {
                    methods += req.method
                    assertEquals("N4500", req.url.parameters["gnmkdm"])
                    respond(data)
                }
                else -> respond("", HttpStatusCode.NotFound)
            }
        }.use { f ->
            f.cache.write(StorageNamespace.ACADEMIC, gradesKey, legacyBook)
            val previous = assertNotNull(f.academic.cachedAllGrades())
            assertNull(previous.evaluationNotice)
            val expected = previous.copy(evaluationNotice = GradeEvaluationNotice(listOf("2026-2027学年1学期"), true, true))
            for (body in listOf("""{"items":[]}""", "<html>fixture-denied</html>")) {
                data = body
                methods.clear()
                assertEquals(expected, f.academic.refreshAllGrades())
                assertEquals(listOf(HttpMethod.Get, HttpMethod.Post), methods)
                assertEquals(expected, f.academic.cachedAllGrades())
            }
            assertFalse("fixture-" in f.diagnostics.exportText())
            index = "成绩查询"
            data = """{"items":[]}"""
            val recovered = f.academic.refreshAllGrades()
            assertTrue(recovered.grades.isEmpty())
            assertNull(recovered.evaluationNotice)
            assertEquals(recovered, f.academic.cachedAllGrades())
        }
    }

    @Test fun partialGradeBlockKeepsOnlyMissingAffectedRecordsAndUsesFreshScores() = runBlocking {
        val gets = mutableListOf<String>()
        Fixture { req ->
            val path = req.url.encodedPath
            when {
                path == "/sso/jziotlogin" -> respond("ok")
                !path.startsWith("/cjcx/") -> respond("", HttpStatusCode.NotFound)
                req.method == HttpMethod.Get -> {
                    gets += path
                    assertEquals("N305005", req.url.parameters["gnmkdm"])
                    if (path.endsWith("Index.html")) respond("", HttpStatusCode.MethodNotAllowed)
                    else respond(evaluationWarning)
                }
                else -> respond("""{"items":[
                    {"kch":"A","kcmc":"数学","xnm":"2026","xqm":"3","jxb_id":"a","cj":98},
                    {"kch":"D","kcmc":"算法","xnm":"2025","xqm":"12","cj":92}]}""")
            }
        }.use { f ->
            val duplicate = """{"courseId":"B","courseName":"实验","termLabel":"2026-2027 第一学期","credit":2.0,
                "scoreText":"90","gradePoint":4.0,"isPassed":true,"recordKey":"B|2026-3||b"}"""
            f.cache.write(StorageNamespace.ACADEMIC, gradesKey, legacyBook.replace("}],", "},$duplicate],"))
            repeat(2) {
                gets.clear()
                val book = f.academic.refreshAllGrades()
                assertEquals(listOf("/cjcx/cjcx_cxXscjIndex.html", "/cjcx/cjcx_cxDgXscj.html"), gets)
                assertEquals(listOf("A", "D", "B"), book.grades.map { it.courseId })
                assertEquals("98", book.grades.first().scoreText)
                assertTrue(book.grades.last().isOutsidePlanOther)
                assertEquals(setOf("B"), book.outsidePlanCourseKeys)
                assertEquals(123L, book.updatedAtEpochMillis)
                assertTrue(book.evaluationNotice!!.preservedCachedGrades)
                assertEquals(book, f.academic.cachedAllGrades())
            }
        }
    }

    @Test fun gradePostWarningsSurviveUnavailableIndexCorruptCacheAndBlockedPagination() = runBlocking {
        var status = HttpStatusCode.OK
        var body = """{"message":"$evaluationWarning","items":[]}"""
        var paged = false
        var posts = 0
        Fixture { req ->
            when {
                req.url.encodedPath == "/sso/jziotlogin" -> respond("ok")
                req.method == HttpMethod.Get -> respond("", HttpStatusCode.ServiceUnavailable)
                paged && ++posts == 1 -> respond("""{"items":[{"kcmc":"数学","cj":90}],"totalPage":2}""")
                else -> respond(body, status)
            }
        }.use { f ->
            f.cache.write(StorageNamespace.ACADEMIC, gradesKey, "{")
            val empty = f.academic.refreshAllGrades()
            assertTrue(empty.grades.isEmpty())
            assertEquals(GradeEvaluationNotice(listOf("2026-2027学年1学期"), true), empty.evaluationNotice)
            assertEquals(empty, f.academic.cachedAllGrades())
            f.cache.write(StorageNamespace.ACADEMIC, gradesKey, legacyBook)
            val previous = assertNotNull(f.academic.cachedAllGrades())
            for (code in listOf(HttpStatusCode.OK, HttpStatusCode.Forbidden)) {
                status = code
                body = "<div class='error'>未完全评价</div>"
                paged = code == HttpStatusCode.OK
                val book = f.academic.refreshAllGrades()
                assertEquals(previous.copy(evaluationNotice = GradeEvaluationNotice(queryBlocked = true, preservedCachedGrades = true)), book)
                assertEquals(book, f.academic.cachedAllGrades())
            }
            assertEquals(2, posts)
            body = "fixture-denied"
            assertIs<DomainError.HttpFailure>(assertFailsWith<CampusFailure> { f.academic.refreshAllGrades() }.error)
            status = HttpStatusCode.OK
            assertIs<DomainError.ParseFailure>(assertFailsWith<CampusFailure> { f.academic.refreshAllGrades() }.error)
            assertEquals(previous.grades, f.academic.cachedAllGrades()?.grades)
        }
    }

    @Test fun gradeIndexAccountChangeStopsBeforePostAndLeavesBothScopesUntouched() = runBlocking {
        val scope = MutableStateFlow<String?>("fixture-scope")
        Fixture { req ->
            assertEquals(HttpMethod.Get, req.method)
            if (req.url.encodedPath == "/sso/jziotlogin") respond("ok") else {
                scope.value = "other-scope"
                respond(evaluationWarning)
            }
        }.use { f ->
            val session = object : CampusSessionClient by f.session {
                override val cacheScope = scope
            }
            val repo = DefaultAcademicRepository(session, f.cache)
            f.cache.write(StorageNamespace.ACADEMIC, gradesKey, legacyBook)
            assertIs<DomainError.AuthExpired>(assertFailsWith<CampusFailure> { repo.refreshAllGrades() }.error)
            assertEquals(legacyBook, f.cache.read(StorageNamespace.ACADEMIC, gradesKey))
            assertNull(repo.cachedAllGrades())
        }
    }

    @Test fun optionalGradeProbePropagatesVpnAndAuthButAllowsTransientFailures() = runBlocking<Unit> {
        var posts = 0
        var denied = false
        Fixture(vpn = true) { req ->
            when {
                req.url.host == "pass.ujs.edu.cn" -> respond("登录成功")
                req.url.encodedPath == "/sso/jziotlogin" -> respond("ok")
                req.method == HttpMethod.Post -> { posts++; respond("""{"items":[{"kcmc":"数学","cj":90}]}""") }
                denied -> respond("", HttpStatusCode.Unauthorized)
                else -> throw IOException("synthetic offline")
            }
        }.use { f ->
            f.login()
            f.auth.setNetworkMode(CampusNetworkMode.CAMPUS_DIRECT)
            assertIs<DomainError.VpnConflict>(assertFailsWith<CampusFailure> { f.academic.refreshAllGrades() }.error)
            assertEquals(0, posts)
            val book = f.academic.refreshAllGrades(ignoreVpnConflict = true)
            assertEquals(1, book.grades.size)
            assertNull(book.evaluationNotice)
            denied = true
            assertIs<DomainError.AuthExpired>(assertFailsWith<CampusFailure> { f.academic.refreshAllGrades() }.error)
            assertEquals(1, posts)
            assertEquals(book, f.academic.cachedAllGrades())
        }
    }

    @Test fun grantedMenusPrimeFirstQueryOnceAndKeepPrivateFieldsLocal() = runBlocking {
        val menu = """<a onclick="clickMenu('N2151','/kbcx/xskbcx_menu.html','fixture-title')"></a>
            <a href="cjcx/cjcx_menu.html?su=fixture-person&amp;gnmkdm=N4500"></a>
            <a href="kwgl/kscx_menu.html?gnmkdm=N8800"></a>"""
        for (denial in listOf("\"nopermit\"", "null")) {
            val timetableMethods = mutableListOf<HttpMethod>()
            Fixture { req ->
                val path = req.url.encodedPath
                assertNull(req.url.parameters["su"])
                when {
                    path == "/sso/jziotlogin" -> respond(menu)
                    path.startsWith("/kbcx/") -> {
                        timetableMethods += req.method
                        assertEquals("N2151", req.url.parameters["gnmkdm"])
                        if (req.method == HttpMethod.Get) {
                            assertEquals("/kbcx/xskbcx_menu.html", path)
                            assertEquals("default", req.url.parameters["layout"])
                            respond("ok")
                        } else {
                            assertEquals("/kbcx/xskbcx_cxXsgrkb.html", path)
                            val form = parseQueryString(req.body.toByteArray().decodeToString())
                            assertEquals("", form["xsdm"])
                            respond(if (timetableMethods.size == 1) denial else """{"kbList":[]}""")
                        }
                    }
                    path.startsWith("/cjcx/") -> {
                        assertEquals(HttpMethod.Post, req.method)
                        assertEquals("/cjcx/cjcx_cxDgXscj.html", path)
                        assertEquals("N4500", req.url.parameters["gnmkdm"])
                        respond("""{"items":[]}""")
                    }
                    else -> {
                        assertEquals(HttpMethod.Post, req.method)
                        assertEquals("/kwgl/kscx_cxXsksxxIndex.html", path)
                        assertEquals("N8800", req.url.parameters["gnmkdm"])
                        respond("""{"items":null}""")
                    }
                }
            }.use { f ->
                val snapshot = f.academic.refresh(term)
                assertTrue(snapshot.courses.isEmpty() && snapshot.grades.isEmpty() && snapshot.exams.isEmpty())
                assertEquals(listOf(HttpMethod.Post, HttpMethod.Get, HttpMethod.Post), timetableMethods)
                val text = f.diagnostics.exportText()
                assertTrue("menu codes timetable=N2151 grades=N4500 exams=N8800" in text)
                assertTrue((if (denial == "null") "keys=JSON_NULL" else "keys=JSON_STRING(len=10)") in text)
                assertFalse("fixture-" in text)
            }
        }
    }
    @Test fun rejectedDiscoveredCodeFallsBackWithoutPrimingTwice() = runBlocking {
        val postedCodes = mutableListOf<String>()
        var primed = 0
        Fixture { req ->
            when {
                req.url.encodedPath == "/sso/jziotlogin" -> respond("""<a onclick="clickMenu('N2151','/kbcx/xskbcx_menu.html')"></a>""")
                req.method == HttpMethod.Get -> { primed++; respond("ok") }
                req.url.encodedPath.startsWith("/kbcx/") -> {
                    postedCodes += assertNotNull(req.url.parameters["gnmkdm"])
                    respond(if (postedCodes.last() == "N253508") """{"kbList":null}""" else "null")
                }
                else -> respond("""{"items":[]}""")
            }
        }.use { f ->
            assertTrue(f.academic.refresh(term).courses.isEmpty())
            assertEquals(listOf("N2151", "N2151", "N253508"), postedCodes)
            assertEquals(1, primed)
        }
    }
    @Test fun academicCandidateFallbackKeepsTimetableAndHidesPayload() = runBlocking {
        val calls = mutableListOf<String>()
        Fixture { req ->
            val path = req.url.encodedPath
            calls += path
            when {
                path == "/sso/jziotlogin" -> respond("ok")
                "xskbcx" in path -> respond("", HttpStatusCode.NotFound)
                "kbcx" in path -> {
                    assertEquals("ck", parseQueryString(req.body.toByteArray().decodeToString())["kzlx"])
                    respond("""{"kbList":[{"kcmc":"fixture-course","xqj":1,"jcs":"1"}]}""")
                }
                "cjcx" in path -> respond("""{"data":"fixture-grade","fixture-private-key":true}""")
                else -> respond("Method", HttpStatusCode.MethodNotAllowed)
            }
        }.use { f ->
            val snapshot = f.academic.refresh(term)
            assertEquals(1, snapshot.courses.size)
            assertTrue(snapshot.grades.isEmpty() && snapshot.exams.isEmpty())
            assertEquals("/sso/jziotlogin", calls.first())
            assertEquals(8, calls.size)
            val log = f.diagnostics.exportText()
            assertTrue("keys=data,[other]" in log && "courses=1 grades=0 exams=0" in log)
            assertFalse("fixture-" in log)
        }
    }
    @Test fun portalLandingAvoidsTicketsAndUsesFinalPathGrant() = runBlocking {
        val host = "http://jwxt.ujs.edu.cn"
        var landing = "$host/xtgl/index_initMenu.html"
        Fixture { req -> if (req.url.encodedPath == "/sso/jziotlogin") respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, landing))
            else respond("ok") }.use { f ->
            f.jar.addCookie(Url(landing), Cookie("fixture", "sample", path = "/xtgl"))
            val plan = f.portal.open("jwxt")
            assertEquals(landing, plan.resolvedUrl)
            assertTrue(plan.syncedCookies.any { it.name == "fixture" })
            landing += "?ticket=ST-example"
            assertEquals("$host/sso/jziotlogin", f.portal.open("jwxt").resolvedUrl)
        }
    }
    @Test fun atomicCacheSurvivesPartialFetchAndOfflineReconstruction() = runBlocking {
        var offline = false
        var rejectExams = false
        Fixture { req ->
            if (offline) throw IOException("synthetic offline")
            if (req.url.encodedPath == "/sso/jziotlogin") {
                assertEquals(HttpMethod.Get, req.method)
                return@Fixture respond("ok")
            }
            assertEquals("XMLHttpRequest", req.headers["X-Requested-With"])
            assertTrue(req.headers[HttpHeaders.Accept].orEmpty().contains("application/json"))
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
            assertEquals(listOf("jwxt", "ehall", "jwc", "lib", "cas"), f.portal.catalog.map { it.serviceId })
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
                assertEquals(if (via) setOf("shared", "gateway") else setOf("shared", "cas", "lib"), plan.syncedCookies.map { it.name }.toSet())
                assertEquals(if (via) setOf(Url(url).host) else setOf("lib.ujs.edu.cn", "pass.ujs.edu.cn"), plan.syncedCookies.map { it.domain }.toSet())
                assertEquals(plan.syncedCookies.distinctBy { Triple(it.domain, it.path, it.name) }, plan.syncedCookies)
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
        val httpRequests = java.util.concurrent.atomic.AtomicInteger(0)
        Fixture { req ->
            httpRequests.incrementAndGet()
            when {
                req.url.host == "pass.ujs.edu.cn" -> respond("登录成功")
                "kbcx" in req.url.encodedPath -> respond("""{"kbList":[{"kcmc":"算法","cdmc":"三江楼","jcs":"1-2","xqj":1,"zcd":"1-30周"}]}""")
                "cjcx" in req.url.encodedPath -> respond("""{"items":[{"kch":"CS1","kcmc":"算法","xf":"3.0","cj":95,"jd":"4.5"}],"totalPage":1}""")
                else -> respond("""{"items":[{"kch":"CS1","kcmc":"算法","kssj":"第18周","cdmc":"三江楼","zwh":"08"}],"totalPage":1}""")
            }
        }.use { f ->
            f.login()
            val vm = AcademicViewModel(f.academic)
            val initial = withTimeout(3000) {
                assertIs<AcademicUiState.Content>(vm.state.first { it is AcademicUiState.Content })
            }
            assertEquals(AcademicTab.TIMETABLE, initial.activeTab)
            assertTrue(httpRequests.get() >= 3)

            // First switch to GRADES lazily loads full-history grades once; await completion before asserting cache reuse.
            vm.onEvent(AcademicUiEvent.SelectTab(AcademicTab.GRADES))
            val loadedGrades = withTimeout(3000) {
                assertIs<AcademicUiState.Content>(vm.state.first { state ->
                    state is AcademicUiState.Content &&
                        state.activeTab == AcademicTab.GRADES &&
                        !state.gradesState.isLoading &&
                        !state.gradesState.isRefreshing &&
                        !state.gradesState.isOfflineCached &&
                        state.grades.isNotEmpty()
                })
            }
            assertEquals(AcademicTab.GRADES, loadedGrades.activeTab)
            val requestsAfterInitialLoad = httpRequests.get()

            vm.onEvent(AcademicUiEvent.SelectTab(AcademicTab.EXAMS))
            assertEquals(AcademicTab.EXAMS, assertIs<AcademicUiState.Content>(vm.state.value).activeTab)

            vm.onEvent(AcademicUiEvent.SelectTab(AcademicTab.TIMETABLE))
            assertEquals(AcademicTab.TIMETABLE, assertIs<AcademicUiState.Content>(vm.state.value).activeTab)

            vm.onEvent(AcademicUiEvent.SelectTab(AcademicTab.GRADES))
            assertEquals(AcademicTab.GRADES, assertIs<AcademicUiState.Content>(vm.state.value).activeTab)

            vm.onEvent(AcademicUiEvent.SelectTab(AcademicTab.TIMETABLE))
            assertEquals(AcademicTab.TIMETABLE, assertIs<AcademicUiState.Content>(vm.state.value).activeTab)

            vm.onEvent(AcademicUiEvent.SelectWeek(31))
            assertEquals(30, assertIs<AcademicUiState.Content>(vm.state.value).selectedWeek)

            assertEquals(requestsAfterInitialLoad, httpRequests.get())

            vm.onEvent(AcademicUiEvent.SelectTerm(2026, "invalid"))
            assertIs<DomainError.ParseFailure>(assertIs<AcademicUiState.Error>(vm.state.value).error)
            assertEquals(requestsAfterInitialLoad, httpRequests.get())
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
