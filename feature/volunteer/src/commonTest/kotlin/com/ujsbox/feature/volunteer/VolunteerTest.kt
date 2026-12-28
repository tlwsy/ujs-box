package com.ujsbox.feature.volunteer

import androidx.lifecycle.viewModelScope
import com.ujsbox.core.common.DomainError
import com.ujsbox.core.storage.InMemorySecureStorage
import com.ujsbox.core.storage.SecureStorage
import com.ujsbox.core.storage.StorageNamespace
import com.ujsbox.schoolauth.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.*

private const val FIRST = """{"HDMC":"Park 清理","KSRQ":"2024-09-01","JSRQ":"2024-09-02","SC":"3.5h","JBDM_DISPLAY":"校级"}"""
private const val SECOND = """{"HDMC":"场馆服务","KSRQ":null,"JSRQ":"2025-02-02","SC":"90分钟","JBDM_DISPLAY":"院级"}"""
private const val THIRD = """{"HDMC":"巡查","KSRQ":null,"JSRQ":null,"SC":" 待确认 ","JBDM_DISPLAY":" "}"""
private const val FOURTH = """{"HDMC":"Park 巡查","KSRQ":"2025-01-31","SC":2,"JBDM_DISPLAY":"院级"}"""
private const val CACHE_KEY = "volunteer.v1"
private val ns = StorageNamespace.VOLUNTEER

private fun page(rows: String, total: Int = 1, number: Int = 1) =
    """{"code":"0","datas":{"cyhdxxcxbg":{"totalSize":"$total","pageNumber":$number,"pageSize":100,"rows":[$rows]}}}"""

private fun response(body: String = "", status: Int = 200, login: Boolean = false) =
    CampusResponse(status, "http://ehall.ujs.edu.cn/", body, false, requiresLogin = login)

private class CampusFake : CampusSessionClient {
    override val offlineAccess = MutableStateFlow(false)
    override val cacheScope = MutableStateFlow<String?>("scope-a")
    override val sessionState = MutableStateFlow<CampusAuthSessionState>(CampusAuthSessionState.Authenticated)
    override val networkMode = MutableStateFlow(CampusNetworkMode.WEBVPN)
    val gets = mutableListOf<String>()
    val pages = mutableListOf<Int>()
    val ignores = mutableListOf<Boolean>()
    var validations = 0
    var getResponse: () -> CampusResponse = { response() }
    var postResponse: suspend (Int) -> CampusResponse = { response(page(FIRST)) }

    override suspend fun get(campusUrl: String, ignoreVpnConflict: Boolean): CampusResponse {
        gets += campusUrl
        ignores += ignoreVpnConflict
        return getResponse()
    }

    override suspend fun postForm(campusUrl: String, formParams: Map<String, String>, ignoreVpnConflict: Boolean): CampusResponse {
        assertEquals("http://ehall.ujs.edu.cn/xsfw/sys/xgzyfwapp/modules/zyzxx2/cyhdxxcxbg.do", campusUrl)
        assertEquals(setOf("pageSize", "pageNumber"), formParams.keys)
        assertEquals("100", formParams["pageSize"])
        val number = formParams.getValue("pageNumber").toInt()
        pages += number
        ignores += ignoreVpnConflict
        return postResponse(number)
    }

    override suspend fun revalidateSession(expectedScope: String, expectedMode: CampusNetworkMode, ignoreVpnConflict: Boolean) {
        assertEquals(cacheScope.value, expectedScope)
        assertEquals(networkMode.value, expectedMode)
        ignores += ignoreVpnConflict
        validations++
    }

    override fun resolveTargetUrl(campusUrl: String): String = error("No WebView launch expected")
    override suspend fun exportCookiesForUrl(targetUrl: String): List<SyncedWebCookie> = error("No cookie export expected")
}

private fun CampusFake.viewModel(storage: SecureStorage = InMemorySecureStorage()) =
    VolunteerViewModel(DefaultVolunteerRepository(this, storage, Dispatchers.Unconfined), Dispatchers.Unconfined)

class VolunteerTest {
    @Test fun invalidGoalAndMalformedRefreshPreserveLastGoodSnapshotAcrossVpnRetry() {
        val storage = InMemorySecureStorage()
        val api = CampusFake()
        val vm = api.viewModel(storage)
        try {
            vm.updateGoal("12.25")
            for (invalid in listOf("0.001", "-1", "1e9", "21474836.48", "NaN")) {
                vm.updateGoal(invalid)
                assertIs<DomainError.ParseFailure>(vm.state.value.error)
                assertEquals(1225, vm.state.value.summary?.targetCentiHours)
            }
            api.postResponse = { response(page("null")) }
            vm.refresh(false)
            assertIs<DomainError.ParseFailure>(vm.state.value.error)
            assertEquals(350, vm.state.value.summary?.totalCentiHours)
        } finally { vm.viewModelScope.cancel() }
        api.getResponse = { throw CampusFailure(DomainError.VpnConflict("冲突", true)) }
        val restored = api.viewModel(storage)
        try {
            assertIs<DomainError.VpnConflict>(restored.state.value.error)
            assertTrue(assertNotNull(restored.state.value.summary).fromCache)
            assertEquals(1225, restored.state.value.summary?.targetCentiHours)
            api.getResponse = { response() }
            api.postResponse = { response(page(SECOND)) }
            restored.refresh(true)
            assertNull(restored.state.value.error)
            assertEquals(150, restored.state.value.summary?.totalCentiHours)
        } finally { restored.viewModelScope.cancel() }
    }

    @Test fun standalonePreviewExercisesAllStatesAndGoalEditsAreEphemeral() {
        val preview = VolunteerPreview(Dispatchers.Unconfined)
        try {
            val vm = preview.viewModel
            assertEquals(1700, vm.state.value.summary?.totalCentiHours)
            assertEquals(1, vm.state.value.summary?.unparsedCount)
            vm.updateGoal("20")
            vm.search("图书馆")
            assertEquals(150, vm.state.value.filteredSubtotal.totalCentiHours)
            assertEquals(2000, vm.state.value.summary?.targetCentiHours)
            preview.select(VolunteerPreset.EMPTY)
            assertEquals(0, vm.state.value.summary?.activityCount)
            preview.select(VolunteerPreset.LOADING)
            assertTrue(vm.state.value.loading)
            preview.select(VolunteerPreset.OFFLINE)
            assertTrue(assertNotNull(vm.state.value.summary).fromCache)
            preview.select(VolunteerPreset.ERROR)
            assertEquals(DomainError.NetworkUnavailable, vm.state.value.error)
            preview.select(VolunteerPreset.VPN_CONFLICT)
            assertIs<DomainError.VpnConflict>(vm.state.value.error)
            vm.refresh(true)
            assertEquals(4, vm.state.value.activities.size)
        } finally { preview.close() }
        val fresh = VolunteerPreview(Dispatchers.Unconfined)
        try { assertEquals(4000, fresh.viewModel.state.value.summary?.targetCentiHours) }
        finally { fresh.close() }
    }

    @Test fun localOfflineScopeCanReadAndFilterButCannotStartRequests() {
        val storage = InMemorySecureStorage()
        val api = CampusFake()
        api.viewModel(storage).viewModelScope.cancel()
        api.sessionState.value = CampusAuthSessionState.SignedOut
        api.offlineAccess.value = true
        val vm = api.viewModel(storage)
        assertTrue(assertNotNull(vm.state.value.summary).fromCache)
        assertFalse(vm.state.value.refreshing)
        vm.search("missing")
        assertTrue(vm.state.value.activities.isEmpty())
        vm.refresh(false)
        assertEquals(listOf(1), api.pages)
        vm.viewModelScope.cancel()
    }

    @Test fun decimalConversionRoundsHalfUpAndRejectsAmbiguousOrOverflowingDurations() {
        val inputs = mapOf("2" to 200, " 3.5h " to 350, "5.5 小时" to 550, "3H" to 300, "2.0时" to 200,
            ".5 Hr" to 50, "1.005hours" to 101, "1.00499" to 100, "0" to 0, "90分钟" to 150,
            "60 MIN" to 100, "1分" to 2, "2m" to 3, "0.3min" to 1, "21474836.47" to Int.MAX_VALUE)
        for ((raw, expected) in inputs) assertEquals(expected, VolunteerDurationParser.parse(raw), raw)
        listOf(null, "", " ", "小时", "-1", "3h2", "1.5.5", "NaN", "1e3", "未核实", "21474836.475", "9999999999999999")
            .forEach { assertNull(VolunteerDurationParser.parse(it), it) }
    }

    @Test fun rowsKeepOriginalTextNullsAndDuplicateActivitiesWithoutCountingUnparsedHours() {
        val parser = VolunteerResponseParser()
        val rows = parser.parse(page("$FIRST,$SECOND,$THIRD,$FOURTH,$FIRST", 5), 1).rows
        assertEquals(5, rows.distinctBy { it.id }.size)
        assertEquals("", rows[2].startDate)
        assertEquals("", rows[2].endDate)
        assertEquals(" 待确认 ", rows[2].rawDuration)
        assertEquals(VolunteerHourStatus.UNPARSED, rows[2].hourStatus)
        assertEquals("—", rows[2].hours)
        assertEquals("2.0", rows[3].hours)
        val summary = VolunteerSummaryCalculator.calculate(rows, 500, 123L, false)
        assertEquals(1050, summary.totalCentiHours)
        assertEquals(5, summary.activityCount)
        assertEquals(1, summary.unparsedCount)
        assertEquals(2.1f, summary.progress)
        assertEquals("10.5", summary.totalHours)
        assertEquals("5.0", summary.goalHours)
        assertEquals(listOf(VolunteerGroupSubtotal("2024-2025 学年", 4, 1050), VolunteerGroupSubtotal("日期未标注", 1, 0)), summary.byAcademicYear)
        assertEquals(listOf(900, 150, 0), summary.byTerm.map { it.totalCentiHours })
        assertEquals(listOf("校级", "院级", "未分级"), summary.byLevel.map { it.label })
        assertEquals(listOf(700, 350, 0), summary.byLevel.map { it.totalCentiHours })
    }

    @Test fun academicYearUsesSeptemberAndFallsBackToEndDateForInvalidStarts() {
        val dates = listOf("2024-08-31", "2024-09-01", "2025-01-31", "2025-02-01", "2025-02-29")
        val rows = VolunteerResponseParser().parse(page(dates.joinToString(",") {
            """{"KSRQ":"$it","JSRQ":"2025-09-01","SC":null}"""
        }, dates.size), 1).rows
        assertEquals(listOf("春季学期", "秋季学期", "秋季学期", "春季学期", "秋季学期"), rows.map { it.termLabel })
        assertEquals(listOf("2023", "2024", "2024", "2024", "2025"), rows.map { it.academicYearLabel.take(4) })
        assertTrue(rows.all { it.hourStatus == VolunteerHourStatus.UNPARSED && it.rawDuration.isEmpty() })
    }

    @Test fun malformedPagesAndOverflowDoNotBecomeSuccessfulEmptyOrNegativeTotals() {
        for (body in listOf("not JSON", "{}", """{"code":"9","msg":"private"}""", page("{}"), page(FIRST, -1), page(FIRST, 2, 2))) {
            val error = assertFailsWith<CampusFailure> { VolunteerResponseParser().parse(body, 1) }.error
            assertIs<DomainError.ParseFailure>(error)
            assertFalse("private" in error.userMessage)
        }
        val huge = FIRST.replace("3.5h", "21474836.47")
        val rows = VolunteerResponseParser().parse(page("$huge,$FIRST", 2), 1).rows
        assertIs<DomainError.ParseFailure>(assertFailsWith<CampusFailure> {
            VolunteerSummaryCalculator.calculate(rows, 4000, 1L, false)
        }.error)
    }

    @Test fun loadsAllPagesAndFiltersLocallyWithoutChangingTheDashboard() {
        val api = CampusFake()
        api.postResponse = { n -> response(page(if (n == 1) "$FIRST,$SECOND" else "$THIRD,$FOURTH", 4, n)) }
        val vm = api.viewModel()
        assertEquals(listOf("http://ehall.ujs.edu.cn/appShow?appId=5540818782588524",
            "http://ehall.ujs.edu.cn/xsfw/sys/swpubapp/indexmenu/getAppConfig.do?appId=5540818782588524&appName=xgzyfwapp"), api.gets)
        assertEquals(listOf(1, 2), api.pages)
        val headline = vm.headline.value
        assertEquals("场馆服务", headline.latestActivity?.title)
        assertEquals(4000, headline.summary?.targetCentiHours)
        assertEquals(700, headline.summary?.totalCentiHours)
        assertTrue(assertNotNull(headline.summary).lastSyncedAtMillis > 0)
        vm.search(" park ")
        vm.selectYear("2024-2025 学年")
        vm.selectLevel("院级")
        val match = vm.state.value.activities.single()
        assertEquals("Park 巡查", match.title)
        assertEquals(200, vm.state.value.filteredSubtotal.totalCentiHours)
        vm.selectActivity(match.id)
        assertEquals(match, vm.state.value.selected)
        vm.selectActivity("")
        assertNull(vm.state.value.selected)
        vm.selectActivity(match.id)
        vm.selectYear("日期未标注")
        assertNull(vm.state.value.selected)
        assertTrue(vm.state.value.activities.isEmpty())
        vm.selectLevel("")
        vm.selectYear("")
        vm.search("")
        assertEquals(4, vm.state.value.activities.size)
        assertEquals(headline, vm.headline.value)
        assertEquals(listOf(1, 2), api.pages)
        vm.viewModelScope.cancel()
    }

    @Test fun stopsAtEmptyPageAndRepresentsZeroRecordsAsSuccessfulContent() {
        val api = CampusFake()
        api.postResponse = { n -> response(page(if (n == 1) FIRST else "", 20, n)) }
        val vm = api.viewModel()
        assertEquals(listOf(1, 2), api.pages)
        assertEquals(1, vm.state.value.activities.size)
        api.postResponse = { response(page("", 0)) }
        vm.refresh(false)
        assertEquals(0, vm.state.value.summary?.activityCount)
        assertNull(vm.headline.value.latestActivity)
        assertNull(vm.state.value.error)
        vm.viewModelScope.cancel()
    }

    @Test fun expiredSecondPageRevalidatesAndRestartsTheEntireReadExactlyOnce() {
        val api = CampusFake()
        api.postResponse = { n -> when {
            api.validations > 0 -> response(page(SECOND))
            n == 1 -> response(page(FIRST, 2))
            else -> response(login = true)
        } }
        val vm = api.viewModel()
        assertEquals(listOf(1, 2, 1), api.pages)
        assertEquals(4, api.gets.size)
        assertEquals(1, api.validations)
        assertEquals("场馆服务", vm.state.value.activities.single().title)
        api.postResponse = { response("""{"code":"401"}""") }
        vm.refresh(false)
        assertIs<DomainError.AuthExpired>(vm.state.value.error)
        assertEquals(2, api.validations)
        assertEquals(150, vm.state.value.summary?.totalCentiHours)
        vm.viewModelScope.cancel()
    }

    @Test fun loginOnEntryVpnRetryAndHttpFailureAreExplicit() {
        val api = CampusFake()
        api.getResponse = { throw CampusFailure(DomainError.VpnConflict("网络冲突", true)) }
        val vm = api.viewModel()
        assertTrue(assertIs<DomainError.VpnConflict>(vm.state.value.error).canIgnore)
        assertFalse(vm.state.value.loading)
        api.ignores.clear()
        api.getResponse = { if (api.validations == 0) response(status = 401) else response() }
        vm.refresh(true)
        assertEquals(1, api.validations)
        assertTrue(api.ignores.all { it })
        assertNull(vm.state.value.error)
        api.getResponse = { response(status = 503) }
        vm.refresh(false)
        assertEquals(503, assertIs<DomainError.HttpFailure>(vm.state.value.error).statusCode)
        assertEquals(1, api.validations)
        vm.viewModelScope.cancel()
    }

    @Test fun coldStartWaitsForLoginRestoresEncryptedGoalAndNeverMixesAccounts() = kotlinx.coroutines.runBlocking<Unit> {
        val storage = InMemorySecureStorage()
        storage.write(StorageNamespace.PORTAL, "unrelated", "intact")
        val api = CampusFake()
        val first = api.viewModel(storage)
        first.updateGoal("0")
        assertIs<DomainError.ParseFailure>(first.state.value.error)
        assertEquals("40.0", first.state.value.summary?.goalHours)
        first.updateGoal("7.00")
        assertEquals(0.5f, first.headline.value.summary?.progress)
        assertNull(first.state.value.error)
        val timestamp = first.state.value.summary?.lastSyncedAtMillis
        first.viewModelScope.cancel()
        api.sessionState.value = CampusAuthSessionState.SignedOut
        api.postResponse = { throw CampusFailure(DomainError.NetworkUnavailable) }
        val vm = api.viewModel(storage)
        assertNull(vm.state.value.summary)
        assertNotNull(storage.read(ns, CACHE_KEY))
        api.sessionState.value = CampusAuthSessionState.Authenticated
        val saved = assertNotNull(vm.state.value.summary)
        assertTrue(saved.fromCache)
        assertEquals(timestamp, saved.lastSyncedAtMillis)
        assertEquals("7.0", saved.goalHours)
        assertEquals(DomainError.NetworkUnavailable, vm.state.value.error)
        vm.search("Park")
        vm.selectActivity(vm.state.value.activities.single().id)
        api.cacheScope.value = "scope-b"
        assertNull(vm.state.value.selected)
        assertEquals("", vm.state.value.query)
        assertTrue(vm.state.value.activities.isEmpty())
        assertNull(vm.headline.value.summary)
        assertNull(storage.read(ns, CACHE_KEY))
        api.postResponse = { response(page(SECOND)) }
        vm.refresh(false)
        assertEquals("40.0", vm.state.value.summary?.goalHours)
        api.sessionState.value = CampusAuthSessionState.SignedOut
        assertNull(vm.state.value.summary)
        assertNull(storage.read(ns, CACHE_KEY))
        assertEquals("intact", storage.read(StorageNamespace.PORTAL, "unrelated"))
        vm.viewModelScope.cancel()
    }

    @Test fun partialFailureNeverReplacesACompleteSnapshotOrLeaksServerText() = kotlinx.coroutines.runBlocking<Unit> {
        val api = CampusFake()
        val storage = InMemorySecureStorage()
        val vm = api.viewModel(storage)
        val before = storage.read(ns, CACHE_KEY)
        api.postResponse = { n -> if (n == 1) response(page(SECOND, 2)) else response("private error") }
        vm.refresh(false)
        assertIs<DomainError.ParseFailure>(vm.state.value.error)
        assertEquals(before, storage.read(ns, CACHE_KEY))
        assertEquals(350, vm.state.value.summary?.totalCentiHours)
        assertTrue(vm.state.value.summary?.fromCache == true)
        assertFalse(vm.state.value.toString().contains("private"))
        assertFalse(vm.state.value.activities.single().toString().contains("Park"))
        vm.viewModelScope.cancel()
    }

    @Test fun changedScopeDuringRequestCannotPublishOrSaveAnOldResponse() = kotlinx.coroutines.runBlocking<Unit> {
        val api = CampusFake()
        val storage = InMemorySecureStorage()
        val gate = CompletableDeferred<Unit>()
        api.postResponse = {
            if (api.cacheScope.value == "scope-a") {
                withContext(NonCancellable) { gate.await() }
                response(page(FIRST))
            } else response(page(SECOND))
        }
        val vm = api.viewModel(storage)
        assertTrue(vm.state.value.loading)
        api.cacheScope.value = "scope-b"
        assertEquals(150, vm.state.value.summary?.totalCentiHours)
        val before = assertNotNull(storage.read(ns, CACHE_KEY))
        gate.complete(Unit)
        assertEquals(before, storage.read(ns, CACHE_KEY))
        assertEquals(150, vm.headline.value.summary?.totalCentiHours)
        api.cacheScope.value = null
        assertNull(storage.read(ns, CACHE_KEY))
        assertNull(vm.state.value.summary)
        assertNull(vm.headline.value.latestActivity)
        vm.viewModelScope.cancel()
    }

    @Test fun pendingRefreshPreservesContentFiltersAndConcurrentGoalEdit() {
        val api = CampusFake()
        val vm = api.viewModel()
        val gate = CompletableDeferred<Unit>()
        api.postResponse = { gate.await(); response(page("$FIRST,$SECOND", 2)) }
        vm.refresh(false)
        assertTrue(vm.state.value.refreshing)
        assertFalse(vm.state.value.loading)
        vm.search("park")
        vm.updateGoal("10.25")
        gate.complete(Unit)
        assertEquals("10.25", vm.state.value.summary?.goalHours)
        assertFalse(vm.state.value.refreshing)
        assertEquals(2, vm.headline.value.summary?.activityCount)
        assertEquals(1, vm.state.value.activities.size)
        api.sessionState.value = CampusAuthSessionState.Expired
        assertIs<DomainError.AuthExpired>(vm.state.value.error)
        assertNull(vm.headline.value.summary)
        vm.viewModelScope.cancel()
    }

    @Test fun redirectedLoginFormIsNotTreatedAsAnEmptyResponse() {
        val api = CampusFake()
        api.postResponse = { response("""<html><form><input type="password"></form></html>""") }
        val vm = api.viewModel()
        assertIs<DomainError.AuthExpired>(vm.state.value.error)
        assertNull(vm.state.value.summary)
        assertEquals(1, api.validations)
        assertEquals(listOf(1, 1), api.pages)
        vm.viewModelScope.cancel()
    }

    @Test fun unavailableStorageIsExplicitAndNeverFallsBackToAnUnprotectedStore() = kotlinx.coroutines.runBlocking<Unit> {
        val api = CampusFake()
        val storage = object : SecureStorage by InMemorySecureStorage() {
            override suspend fun write(namespace: StorageNamespace, key: String, value: String) {
                assertEquals(ns, namespace)
                error("secure write failed")
            }
        }
        val vm = api.viewModel(storage)
        assertIs<DomainError.Unknown>(vm.state.value.error)
        assertNull(vm.state.value.summary)
        assertNull(storage.read(ns, CACHE_KEY))
        assertFalse(vm.state.value.loading)
        assertFalse(vm.state.value.refreshing)
        vm.viewModelScope.cancel()
    }

    @Test fun replacementOfCorruptSecureDataRequiresAValidNetworkResponse() = kotlinx.coroutines.runBlocking<Unit> {
        val api = CampusFake()
        val storage = InMemorySecureStorage()
        storage.write(ns, CACHE_KEY, "broken")
        api.postResponse = { throw CampusFailure(DomainError.Timeout) }
        val vm = api.viewModel(storage)
        assertEquals(DomainError.Timeout, vm.state.value.error)
        assertNull(storage.read(ns, CACHE_KEY))
        assertNull(vm.state.value.summary)
        api.postResponse = { response(page(FIRST)) }
        vm.refresh(false)
        assertNotNull(storage.read(ns, CACHE_KEY))
        assertNull(vm.state.value.error)
        vm.viewModelScope.cancel()
    }
}
