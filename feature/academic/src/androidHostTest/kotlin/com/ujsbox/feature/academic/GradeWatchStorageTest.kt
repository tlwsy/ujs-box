package com.ujsbox.feature.academic

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.ujsbox.core.storage.NamespacedCacheStore
import com.ujsbox.core.storage.StorageNamespace
import com.ujsbox.core.storage.db.UjsBoxCache
import com.ujsbox.schoolauth.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlin.test.*
import kotlin.time.Instant

class GradeWatchStorageTest {
    private class Session : CampusSessionClient {
        override val cacheScope = MutableStateFlow<String?>("one")
        override val networkMode = MutableStateFlow(CampusNetworkMode.AUTO)
        override val sessionState = MutableStateFlow<CampusAuthSessionState>(CampusAuthSessionState.Authenticated)
        override suspend fun get(campusUrl: String, ignoreVpnConflict: Boolean) =
            CampusResponse(200, campusUrl, "ok", false)
        override suspend fun postForm(campusUrl: String, formParams: Map<String, String>, ignoreVpnConflict: Boolean) =
            CampusResponse(200, campusUrl, """{"items":[{"kch":"math","kcmc":"数学","cj":"99"}]}""", false)
        override suspend fun revalidateSession(expectedScope: String, expectedMode: CampusNetworkMode, ignoreVpnConflict: Boolean) =
            error("Unexpected authentication")
        override fun resolveTargetUrl(campusUrl: String) = campusUrl
        override suspend fun exportCookiesForUrl(targetUrl: String) = emptyList<SyncedWebCookie>()
    }

    @Test fun sqliteStateAndSettingsArePinnedAndSurviveRestarts() = runBlocking {
        val cache = NamespacedCacheStore(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { UjsBoxCache.Schema.create(it) })
        val session = Session()
        val repo = DefaultAcademicRepository(session, cache)
        val ns = StorageNamespace.ACADEMIC
        var now = Instant.parse("2026-10-12T10:00:00+08:00").toEpochMilliseconds()
        fun newMonitor() = GradeReleaseMonitor(repo) { now }
        val settings = GradeWatchSettings(true, GradeWatchCadence.MINUTES_30)
        try {
            cache.write(ns, "grades.all.v1.one", """{"grades":[]}""")
            val monitor = newMonitor()
            monitor.updateSettings("one", settings)
            assertTrue(monitor.state.value.status.baselineInitialized)
            assertNotNull(cache.read(ns, "grade_watch.settings.v1.one"))
            val outcome = monitor.checkForNewGrades(GradeWatchCheckSource.BACKGROUND)
            assertIs<GradeWatchCheckOutcome.NewGradesFound>(outcome)
            assertNotNull(cache.read(ns, "grade_watch.state.v1.one"))
            val restored = newMonitor()
            assertIs<GradeWatchCheckOutcome.SkippedQuietOrThrottled>(restored.checkForNewGrades(GradeWatchCheckSource.BACKGROUND))
            assertEquals(settings, restored.state.value.settings)
            assertEquals(1, restored.state.value.status.unseenNewGradeKeys.size)
            now += 1_800_000
            assertIs<GradeWatchCheckOutcome.NoChanges>(restored.checkForNewGrades(GradeWatchCheckSource.BACKGROUND))
            session.cacheScope.value = "two"
            assertIs<GradeWatchCheckOutcome.Disabled>(restored.checkForNewGrades(GradeWatchCheckSource.BACKGROUND))
            assertTrue(restored.state.value.status.unseenNewGradeKeys.isEmpty())
            for (invalid in listOf("global", "a.b", "x".repeat(129), "")) {
                session.cacheScope.value = invalid
                assertFailsWith<CampusFailure> { repo.gradeWatchStore.read(invalid) }
                assertNull(cache.read(ns, "grade_watch.settings.v1.$invalid"))
            }
            session.cacheScope.value = "one"
            cache.write(ns, "grade_watch.state.v1.one", "x".repeat(MAX_WATCH_LENGTH + 1))
            val damaged = newMonitor()
            assertIs<GradeWatchCheckOutcome.TransientFailure>(damaged.checkForNewGrades(GradeWatchCheckSource.BACKGROUND))
            assertEquals(GradeWatchPhase.ERROR, damaged.state.value.status.phase)
        } finally {
            cache.close()
        }
    }
}
