package com.ujsbox.shared

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.ujsbox.core.common.*
import com.ujsbox.core.storage.*
import com.ujsbox.core.storage.db.UjsBoxCache
import com.ujsbox.feature.academic.*
import com.ujsbox.feature.academic.EmptyClassroomUiEvent.*
import com.ujsbox.schoolauth.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlin.test.*

class EmptyClassroomIntegrationTest {
    private class Session : CampusSessionClient {
        override val cacheScope = MutableStateFlow<String?>("one")
        override val networkMode = MutableStateFlow(CampusNetworkMode.AUTO)
        override val sessionState = MutableStateFlow<CampusAuthSessionState>(CampusAuthSessionState.Authenticated)
        val gets = mutableListOf<String>()
        val forms = mutableListOf<Map<String, String>>()
        var retries = 0
        var menu = "<html></html>"
        var index = """<select id="xnm"><option selected value="2026">年</option></select>
            <select name="xqm"><option selected value="3">秋</option></select>"""
        var answer: suspend (Map<String, String>, Boolean) -> String = { _, _ -> rooms() }

        fun rooms() = """{"items":[{"cd_id":"A","cdmc":"三山楼201","xqmc":"本部","xqh_id":"M","lh":"S"}]}"""

        override suspend fun revalidateSession(expectedScope: String, expectedMode: CampusNetworkMode, ignoreVpnConflict: Boolean) {
            assertEquals(cacheScope.value, expectedScope)
            assertEquals(networkMode.value, expectedMode)
            retries++
        }

        override suspend fun get(campusUrl: String, ignoreVpnConflict: Boolean): CampusResponse {
            gets.add(campusUrl)
            val body = if ("sso" in campusUrl) menu else index
            return CampusResponse(200, "$campusUrl&ticket=hidden", body, false)
        }

        override suspend fun postForm(campusUrl: String, formParams: Map<String, String>, ignoreVpnConflict: Boolean): CampusResponse {
            assertTrue("/cdjy/cdjy_cxKxcdlb.html?doType=query&gnmkdm=" in campusUrl)
            forms.add(formParams)
            return CampusResponse(200, campusUrl, answer(formParams, ignoreVpnConflict), false)
        }

        override fun resolveTargetUrl(campusUrl: String) = campusUrl
        override suspend fun exportCookiesForUrl(targetUrl: String) = emptyList<SyncedWebCookie>()
    }

    private class Fixture : AutoCloseable {
        val client = Session()
        val cache = NamespacedCacheStore(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { UjsBoxCache.Schema.create(it) })
        val academic = DefaultAcademicRepository(client, cache)
        val log = DiagnosticLogStore()
        val today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).toString()
        val term = AcademicTerm.forSemester(2026, "3")
        val config = UjsAcademicCalendar.defaultConfigFor(term).copy(
            source = CalendarSource.USER_CALIBRATED,
            firstMondayIso = UjsAcademicCalendar.calibrateFirstMondayFromCurrentWeek(3),
            holidaySwaps = listOf(HolidaySwapRule(today, HolidaySwapKind.FOLLOW_WEEKDAY, 6, 7)),
        )
        fun start() = EmptyClassroomViewModel(DefaultEmptyClassroomRepository(client, academic, cache, log))
            .also { it.onEvent(LoadInitial) }
        override fun close() = cache.close()
    }

    private fun scenario(block: suspend Fixture.() -> Unit) = runBlocking {
        withTimeout(10000) {
            Fixture().use {
                it.academic.writeCalendar("one", it.term, it.config)
                it.block()
            }
        }
    }

    private suspend fun EmptyClassroomViewModel.content() =
        state.filterIsInstance<EmptyClassroomUiState.Content>().first { !it.isRefreshing }

    @Test fun paginationCalendarDiscoveryRetryAndDayOff() = scenario {
        client.menu = """<a data-gnmkdm="N9999" data-url="/cdjy/kxcd.html">查询</a>"""
        client.answer = { form, _ ->
            if (client.retries == 0) "<html><input type=password></html>" else {
                val n = form.getValue("queryModel.currentPage")
                """{"totalPage":99,"items":[{"cdmc":"三山楼20$n","xqh_id":"M","xqmc":"本部"}]}"""
            }
        }
        val vm = start()
        val data = vm.content()
        assertEquals(1, client.retries)
        assertTrue(client.gets.last().endsWith("/cdjy/kxcd.html?gnmkdm=N9999&layout=default"))
        assertEquals(10, data.rooms.size)
        assertEquals(10, client.forms.maxOf { it.getValue("queryModel.currentPage").toInt() })
        assertTrue(data.inlineWarning.orEmpty().contains("10 页"))
        assertTrue(client.forms.all { it["zcd"] == "32" && it["xqj"] == "7" })
        assertEquals(CalendarSource.USER_CALIBRATED, data.filter.calendarSource)
        assertEquals("本部", data.filter.campuses.single().name)
        assertEquals("三山楼", data.filter.buildings.single().name)
        assertFalse("hidden" in log.exportText() || "三山楼" in log.exportText())
        val count = client.forms.size
        academic.writeCalendar("one", term, config.copy(holidaySwaps = listOf(HolidaySwapRule(today, HolidaySwapKind.DAY_OFF))))
        vm.onEvent(Refresh)
        val off = vm.state.filterIsInstance<EmptyClassroomUiState.Empty>().first()
        assertTrue(off.filter.isHolidayDayOff)
        assertNull(off.filter.selectedWeek)
        assertEquals(count, client.forms.size)
        assertEquals(4, client.gets.size)
    }

    @Test fun favoritesLastSnapshotAndAccountIsolation() = scenario {
        cache.write(StorageNamespace.PORTAL, "classroom.last.v1.one", "untouched")
        val vm = start()
        val data = vm.content()
        assertTrue(client.gets.last().endsWith("/cdjy/cdjy_cxKxcdIndex.html?gnmkdm=N2155&layout=default"))
        vm.onEvent(ToggleFavoriteBuilding("S"))
        while (cache.read(StorageNamespace.ACADEMIC, "classroom.favorites.v1.one") == null) delay(5)
        val count = client.forms.size
        client.sessionState.value = CampusAuthSessionState.Expired
        val reopened = start()
        val offline = reopened.content()
        assertTrue(offline.fromCache)
        assertTrue(reopened.headline.value.fromCache)
        assertEquals(data.updatedAtEpochMillis, offline.updatedAtEpochMillis)
        assertEquals(setOf("S"), offline.filter.favoriteBuildingIds)
        assertEquals(count, client.forms.size)
        client.cacheScope.value = "two"
        val error = reopened.state.filterIsInstance<EmptyClassroomUiState.Error>().first()
        assertIs<DomainError.AuthExpired>(error.error)
        assertTrue(error.filter!!.favoriteBuildingIds.isEmpty())
        assertNull(reopened.headline.value.availableCount)
        assertNull(cache.read(StorageNamespace.ACADEMIC, "classroom.last.v1.two"))
        assertEquals("untouched", cache.read(StorageNamespace.PORTAL, "classroom.last.v1.one"))
    }

    @Test fun probesAreCachedPerQueryAndFailurePreservesPrimary() = scenario {
        client.index += """<select id="lh"><option value="S">三山楼</option></select>"""
        val vm = start()
        vm.content()
        vm.onEvent(SelectPreset("p1_2"))
        assertTrue(vm.content().rooms.single().isRemainingDayFree)
        client.forms.clear()
        vm.onEvent(Refresh)
        assertTrue(vm.content().availabilityProbed)
        assertEquals(listOf("3"), client.forms.map { it["jcd"] })
        client.forms.clear()
        val reopened = start()
        assertTrue(reopened.content().availabilityProbed)
        assertEquals(listOf("3"), client.forms.map { it["jcd"] })
        client.answer = { form, _ ->
            if (form["jcd"] == "12") throw CampusFailure(DomainError.Timeout)
            client.rooms()
        }
        reopened.onEvent(SelectBuilding("S"))
        val partial = reopened.content()
        assertEquals("S", client.forms.last()["lh"])
        assertFalse(partial.availabilityProbed)
        assertNotNull(partial.inlineWarning)
        assertFalse(partial.rooms.single().isRemainingDayFree)
        assertEquals(2, partial.rooms.single().freeUntilPeriod)
        assertEquals(4, client.gets.size)
    }

    @Test fun vpnIsExplicitAndExpiredReadRetriesOnlyOnce() = scenario {
        client.answer = { _, ignore ->
            if (!ignore) throw CampusFailure(DomainError.VpnConflict("VPN", true))
            client.rooms()
        }
        val vm = start()
        vm.state.filterIsInstance<EmptyClassroomUiState.VpnConflict>().first()
        vm.onEvent(IgnoreVpnConflictAndRetry)
        assertEquals(1, vm.content().rooms.size)
        client.answer = { _, _ -> "<html><script>location='/cas/login'</script></html>" }
        vm.onEvent(SelectPreset("p3_4"))
        assertIs<DomainError.AuthExpired>(vm.state.filterIsInstance<EmptyClassroomUiState.Error>().first().error)
        assertEquals(1, client.retries)
    }

    @Test fun staleResponseCannotWriteIntoNextAccount() = scenario {
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        client.answer = { _, _ ->
            started.complete(Unit)
            withContext(NonCancellable) { finish.await() }
            client.rooms()
        }
        val vm = start()
        started.await()
        client.sessionState.value = CampusAuthSessionState.Expired
        client.cacheScope.value = "two"
        finish.complete(Unit)
        vm.state.filterIsInstance<EmptyClassroomUiState.Error>().first()
        assertNull(cache.read(StorageNamespace.ACADEMIC, "classroom.last.v1.one"))
        assertNull(cache.read(StorageNamespace.ACADEMIC, "classroom.last.v1.two"))
        assertFalse(vm.headline.value.available)
        assertEquals(0, client.retries)
    }

    @Test fun followUpVpnAndAuthenticationFailuresAreNeverReportedAsFree() = scenario {
        val vm = start()
        vm.content()
        vm.onEvent(SelectPreset("p1_2"))
        vm.content()
        // Use a different query key so the initial "now" probes cannot satisfy this request.
        client.answer = { form, ignore ->
            if (form["jcd"] == "12") {
                if (!ignore) throw CampusFailure(DomainError.VpnConflict("VPN", true))
                throw CampusFailure(DomainError.AuthExpired("教务会话过期"))
            }
            client.rooms()
        }
        vm.onEvent(SelectBuilding("S"))
        vm.state.filterIsInstance<EmptyClassroomUiState.VpnConflict>().first()
        assertFalse(vm.headline.value.available)
        vm.onEvent(IgnoreVpnConflictAndRetry)
        assertIs<DomainError.AuthExpired>(vm.state.filterIsInstance<EmptyClassroomUiState.Error>().first().error)
        assertEquals(1, client.retries)
        assertEquals("S", client.forms.last()["lh"])
    }

    @Test fun changedNetworkModeCannotReplayAnExpiredRequest() = scenario {
        client.answer = { _, _ ->
            client.networkMode.value = CampusNetworkMode.WEBVPN
            throw CampusFailure(DomainError.AuthExpired("已切换网络"))
        }
        val vm = start()
        assertIs<DomainError.AuthExpired>(vm.state.filterIsInstance<EmptyClassroomUiState.Error>().first().error)
        assertEquals(0, client.retries)
        assertEquals(1, client.forms.size)
        assertNull(cache.read(StorageNamespace.ACADEMIC, "classroom.last.v1.one"))
    }
}
