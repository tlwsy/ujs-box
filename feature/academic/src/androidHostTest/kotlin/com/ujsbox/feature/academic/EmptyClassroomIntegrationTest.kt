package com.ujsbox.feature.academic

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.ujsbox.core.storage.NamespacedCacheStore
import com.ujsbox.core.storage.StorageNamespace
import com.ujsbox.core.storage.db.UjsBoxCache
import com.ujsbox.feature.academic.EmptyClassroomUiEvent.*
import com.ujsbox.schoolauth.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.datetime.*
import kotlinx.serialization.json.Json
import kotlin.test.*

class EmptyClassroomIntegrationTest {
    private class Session : CampusSessionClient {
        override val cacheScope = MutableStateFlow<String?>("one")
        override val networkMode = MutableStateFlow(CampusNetworkMode.AUTO)
        override val sessionState = MutableStateFlow<CampusAuthSessionState>(CampusAuthSessionState.Authenticated)
        val requests = mutableListOf<String>()

        override suspend fun get(campusUrl: String, ignoreVpnConflict: Boolean): CampusResponse {
            requests += campusUrl
            val body = if ("sso" in campusUrl) "<html></html>" else
                """<select id="xnm"><option selected value="2026">年</option></select>
                   <select name="xqm"><option selected value="3">秋</option></select>"""
            return CampusResponse(200, campusUrl, body, false)
        }

        override suspend fun postForm(campusUrl: String, formParams: Map<String, String>, ignoreVpnConflict: Boolean): CampusResponse {
            requests += campusUrl
            val body = """{"items":[{"cd_id":"A","cdmc":"三山楼201","xqmc":"本部","xqh_id":"M","lh":"S"}]}"""
            return CampusResponse(200, campusUrl, body, false)
        }

        override suspend fun revalidateSession(expectedScope: String, expectedMode: CampusNetworkMode, ignoreVpnConflict: Boolean) =
            error("Unexpected authentication")
        override fun resolveTargetUrl(campusUrl: String) = campusUrl
        override suspend fun exportCookiesForUrl(targetUrl: String) = emptyList<SyncedWebCookie>()
    }

    private val client = Session()
    private lateinit var scope: CoroutineScope
    private val term = AcademicTerm.forSemester(2026, "3")
    private val tomorrow = UjsAcademicCalendar.currentShanghaiDate().plus(1, DateTimeUnit.DAY).toString()
    private val config = UjsAcademicCalendar.defaultConfigFor(term).copy(
        firstMondayIso = UjsAcademicCalendar.calibrateFirstMondayFromCurrentWeek(3),
        holidaySwaps = listOf(HolidaySwapRule(tomorrow, HolidaySwapKind.FOLLOW_WEEKDAY, 6, 7)),
    )
    private val course = CourseBlockSummary("a", "课程", "主楼101", 7, 5, 2, weeks = listOf(6))
    private val snapshot = AcademicSnapshot(term, listOf(course), emptyList(),
        listOf(ExamItem("exam", "考试", "$tomorrow(12:30-13:30)", "机械楼", "", "")), 1)

    private fun scenario(block: suspend (NamespacedCacheStore, DefaultAcademicRepository) -> Unit) = runBlocking {
        scope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext.job))
        val cache = NamespacedCacheStore(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { UjsBoxCache.Schema.create(it) })
        try {
            val academic = DefaultAcademicRepository(client, cache)
            client.cacheScope.value = "two"
            academic.writeCalendar("two", term, config)
            client.cacheScope.value = "one"
            academic.writeCalendar("one", term, config)
            withTimeout(10000) { block(cache, academic) }
        } finally {
            scope.coroutineContext.job.cancelAndJoin()
            cache.close()
        }
    }

    private fun start(cache: NamespacedCacheStore, academic: AcademicRepository) =
        EmptyClassroomViewModel(DefaultEmptyClassroomRepository(client, academic, cache), scope).also { it.onEvent(LoadInitial) }

    private suspend fun EmptyClassroomViewModel.content(waitForSchedule: Boolean = true) =
        state.filterIsInstance<EmptyClassroomUiState.Content>().first {
            !it.isRefreshing && (!waitForSchedule || it.recommendation != null)
        }

    @Test fun calibratedCacheOverlayPreferencesAndAccountIsolationWithoutTimetableNetwork() = scenario { cache, academic ->
        cache.write(StorageNamespace.ACADEMIC, "snapshot.v1.one.2026.3", Json.encodeToString(snapshot))
        academic.writeOverlay("one", term, TimetableOverlayStoreData(courseOverrides = listOf(
            CourseOverrideRule(TimetableOverlayKeys.courseKey(course), customRoom = "三山楼305"),
        )))
        academic.writeDisplayPrefs("one", TimetableDisplayPrefs(showExamOverlay = false))
        val vm = start(cache, academic)
        vm.content()
        vm.onEvent(SelectQuickDay(1))
        vm.content()
        vm.onEvent(SelectPreset("p1_2"))
        val gap = assertNotNull(vm.content().recommendation)
        assertEquals("三山楼305", gap.anchorRoom)
        assertEquals("S", gap.anchorBuildingOptionId)
        assertTrue(assertNotNull(vm.headline.value.recommendationHint).contains("同楼 1 间"))
        assertTrue(client.requests.all { "/sso/" in it || "/cdjy/" in it })
        assertEquals(2, client.requests.count { "/sso/" in it || "Index.html" in it })
        val count = client.requests.size
        vm.onEvent(UpdateSearchQuery("无匹配"))
        vm.onEvent(ApplyScheduleGapFilter)
        assertEquals((1..4).toList(), vm.content().filter.selectedPeriods)
        assertTrue(client.requests.size > count)
        client.cacheScope.value = "two"
        val clean = vm.state.filterIsInstance<EmptyClassroomUiState.Content>().first {
            it.recommendation?.phase == StudyGapPhase.NO_TIMETABLE
        }
        assertNull(clean.recommendation?.anchorRoom)
        assertNull(vm.headline.value.recommendationHint)
        assertFalse(cache.read(StorageNamespace.ACADEMIC, "classroom.last.v1.one").orEmpty().contains("305"))
    }

    @Test fun delayedCacheIsIndependentAndCancelledOnAccountChange() = scenario { cache, academic ->
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val slow = object : AcademicRepository by academic {
            override suspend fun cached(term: AcademicTerm): AcademicSnapshot? {
                if (cacheScope.value != "one") return null
                started.complete(Unit)
                try {
                    awaitCancellation()
                } finally {
                    cancelled.complete(Unit)
                }
            }
        }
        val vm = start(cache, slow)
        started.await()
        assertNull(vm.content(waitForSchedule = false).recommendation)
        client.cacheScope.value = "two"
        cancelled.await()
        assertEquals(StudyGapPhase.NO_TIMETABLE, vm.content().recommendation?.phase)
        assertNull(vm.headline.value.recommendationHint)
    }

    @Test fun damagedTimetableDoesNotFailRoomQuery() = scenario { cache, academic ->
        cache.write(StorageNamespace.ACADEMIC, "snapshot.v1.one.2026.3", "{")
        val vm = start(cache, academic)
        val data = vm.content()
        assertEquals("三山楼201", data.rooms.single().name)
        assertTrue(assertNotNull(data.recommendation).detail.contains("读取失败"))
        val count = client.requests.size
        vm.onEvent(ApplyScheduleGapFilter)
        assertEquals(count, client.requests.size)
        assertNull(vm.headline.value.recommendationHint)
    }
}
