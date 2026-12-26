package com.ujsbox.feature.academic

import com.ujsbox.core.common.DomainError
import com.ujsbox.schoolauth.CampusAuthSessionState
import com.ujsbox.schoolauth.CampusFailure
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlin.test.*
import kotlin.time.Instant

class GradeReleaseMonitorTest {
    private fun millis(local: String) = Instant.parse("${local}+08:00").toEpochMilliseconds()
    private fun row(key: String, score: String = "88", gp: Double? = 3.8) =
        GradeItem(key, "课程$key", "秋", 2.0, score, gp, true, recordKey = key)
    private val enabled = GradeWatchSettings(enabled = true)
    private val background = GradeWatchCheckSource.BACKGROUND
    private val base = GradeBookSnapshot(listOf(row("a")))
    private val expanded = GradeBookSnapshot(base.grades + row("b", "97", 4.7))

    private inner class Repo : AcademicRepository, GradeWatchStore {
        override val cacheScope = MutableStateFlow<String?>("one")
        override val sessionState = MutableStateFlow<CampusAuthSessionState>(CampusAuthSessionState.Authenticated)
        val saved = mutableMapOf<String, GradeWatchAccount>()
        var now = millis("2026-10-12T09:00:00")
        var termBook: AcademicSnapshot? = null
        var cache: GradeBookSnapshot? = null
        var fresh = base
        var calls = 0
        var request: (suspend () -> GradeBookSnapshot)? = null
        override suspend fun read(scope: String) = saved[scope] ?: GradeWatchAccount(scope)
        override suspend fun save(account: GradeWatchAccount, saveSettings: Boolean) {
            assertEquals(cacheScope.value, account.scope)
            saved[account.scope] = account
        }
        override suspend fun cached(term: AcademicTerm) = termBook?.takeIf { it.term == term }
        override suspend fun refresh(term: AcademicTerm, ignoreVpnConflict: Boolean) =
            termBook ?: AcademicSnapshot(term, emptyList(), base.grades, emptyList(), now)
        override suspend fun cachedAllGrades() = cache
        override suspend fun refreshAllGrades(ignoreVpnConflict: Boolean): GradeBookSnapshot {
            calls++
            return request?.invoke() ?: fresh
        }
        fun monitor() = GradeReleaseMonitor(this, this) { now }
        fun advance(minutes: Int = 360) { now += minutes * 60_000L }
    }

    @Test fun firstFetchIsSilentAndChangesAreDeduplicatedAcrossRestartAndRollback() = runBlocking {
        val repo = Repo()
        val monitor = repo.monitor()
        assertIs<GradeWatchCheckOutcome.Disabled>(monitor.checkForNewGrades(background))
        monitor.updateSettings("one", enabled.copy(quietHoursEnabled = false))
        assertFalse(monitor.state.value.status.baselineInitialized)
        assertIs<GradeWatchCheckOutcome.BaselineInitialized>(monitor.checkForNewGrades(background))
        assertTrue(monitor.state.value.status.unseenNewGradeKeys.isEmpty())
        repo.fresh = expanded
        repo.advance()
        val release = assertIs<GradeWatchCheckOutcome.NewGradesFound>(monitor.checkForNewGrades(background))
        assertFalse(release.items.single().isScoreUpdate)
        assertEquals("《课程b》成绩已公布，轻触查看详情", release.notification.body)
        val restored = repo.monitor()
        repo.advance()
        assertIs<GradeWatchCheckOutcome.NoChanges>(restored.checkForNewGrades(background))
        repo.fresh = GradeBookSnapshot(listOf(row("b", "99", 4.9)))
        repo.advance()
        val corrected = assertIs<GradeWatchCheckOutcome.NewGradesFound>(restored.checkForNewGrades(background))
        assertTrue(corrected.items.single().isScoreUpdate)
        repo.fresh = expanded
        repo.advance()
        assertIs<GradeWatchCheckOutcome.NoChanges>(restored.checkForNewGrades(background))
        assertEquals(listOf("b"), restored.state.value.status.unseenNewGradeKeys)
        restored.acknowledge("one")
        assertTrue(restored.state.value.status.unseenNewGradeKeys.isEmpty())
    }

    @Test fun pendingAndInvalidatedGradesAndLegacyFallbackKeys() {
        val cached = GradeBookSnapshot(listOf(row("first", "待公布"), row("blank", ""), row("old", "88").copy(
            courseId = "old", recordKey = "old|秋||88")))
        val seeded = GradeReleaseDetector.detect(GradeWatchData(), cached, 1)
        assertTrue(seeded.items.isEmpty())
        val upcoming = GradeBookSnapshot(listOf(row("first"), row("blank"), row("old", "94").copy(recordKey = ""),
            row("skip").copy(isInvalidated = true), row("pending", "--")))
        val diff = GradeReleaseDetector.detect(seeded.data, upcoming, 2)
        assertEquals(3, diff.items.size)
        assertTrue(diff.items.all { it.isScoreUpdate })
        assertEquals("old|秋||", diff.items.first { it.courseId == "old" }.recordKey)
        val parsed = ZfAcademicParser.parseGrades("""{"items":[{"kcmc":"物理","cj":"94"}]}""", "秋").single()
        assertFalse("94" in parsed.recordKey)
        val many = GradeBookSnapshot((1..800).map { row("id$it") })
        val baseline = GradeReleaseDetector.detect(GradeWatchData(), many, 3)
        assertEquals(600, baseline.data.knownFingerprints.size)
        assertEquals(600, baseline.data.notifiedFingerprints.size)
        assertTrue(GradeReleaseDetector.detect(baseline.data, many.copy(grades = many.grades.reversed()), 4).items.isEmpty())
    }

    @Test fun notificationPrivacyAndEncodedLinks() {
        val item = GradeReleaseItem("课 a&=#/?", "id", "高数", "秋", 2.0, "97", 4.7, true, detectedAtEpochMillis = 10)
        val items = listOf(item, item.copy(recordKey = "b", courseName = "物理", scoreText = "89"),
            item.copy(recordKey = "c", courseName = "英语"))
        val builder = GradeAlertNotificationBuilder
        assertFalse(GradeWatchSettings().showScoreInNotification)
        val single = builder.grades(listOf(item), false)
        assertEquals("新成绩发布", single.title)
        assertEquals("《高数》成绩已公布，轻触查看详情", single.body)
        assertEquals("ujsbox://academic?tab=grades&highlight=%E8%AF%BE%20a%26%3D%23%2F%3F", single.deepLink)
        val group = builder.grades(items, false)
        assertEquals("新发布 3 门成绩", group.title)
        assertEquals("《高数》等 3 门课程已出分，轻触查看", group.body)
        assertEquals("ujsbox://academic?tab=grades&highlight=unseen", group.deepLink)
        assertEquals("《高数》：97（绩点 4.7）", builder.grades(listOf(item), true).body)
        assertEquals("《高数》：97", builder.grades(listOf(item.copy(gradePoint = null)), true).body)
        assertEquals("《高数》：97、《物理》：89等 3 门", builder.grades(items, true).body)
    }

    @Test fun evaluationBlockCannotReplaceTheBaselineOrConsumeReleases() = runBlocking {
        val repo = Repo().apply { cache = base }
        val monitor = repo.monitor()
        monitor.updateSettings("one", enabled)
        assertTrue(monitor.state.value.status.baselineInitialized)
        for (blocked in listOf(expanded.copy(evaluationNotice = GradeEvaluationNotice(queryBlocked = true)),
            GradeBookSnapshot(emptyList(), evaluationNotice = GradeEvaluationNotice()))) {
            repo.fresh = blocked
            assertIs<GradeWatchCheckOutcome.EvaluationBlocked>(monitor.checkForNewGrades(background))
            assertEquals(GradeWatchPhase.EVALUATION_BLOCKED, monitor.state.value.status.phase)
            assertEquals(setOf("a"), repo.saved.getValue("one").data.knownFingerprints.keys)
            repo.advance()
        }
        repo.fresh = expanded
        val outcome = assertIs<GradeWatchCheckOutcome.NewGradesFound>(monitor.checkForNewGrades(background))
        assertEquals("b", outcome.items.single().recordKey)
    }

    @Test fun expiryBeforeOrDuringRequestWinsOverThrottleAndRecoversOnAuth() = runBlocking {
        withTimeout(5000) {
            val repo = Repo().apply { cache = base; fresh = expanded }
            val monitor = repo.monitor()
            val observer = launch { monitor.observeSession() }
            monitor.updateSettings("one", enabled)
            assertIs<GradeWatchCheckOutcome.NewGradesFound>(monitor.checkForNewGrades(background))
            repo.sessionState.value = CampusAuthSessionState.Expired
            val paused = monitor.state.first { it.status.phase == GradeWatchPhase.SESSION_EXPIRED }
            assertFalse(paused.shouldRunBackgroundChecks)
            val expired = assertIs<GradeWatchCheckOutcome.SessionExpired>(monitor.checkForNewGrades(background))
            assertTrue(expired.shouldNotifyUser)
            assertEquals("ujsbox://academic?tab=grades&reauth=1", expired.notification?.deepLink)
            assertTrue(monitor.state.value.status.sessionExpiredNotified)
            assertFalse(assertIs<GradeWatchCheckOutcome.SessionExpired>(repo.monitor().checkForNewGrades(background)).shouldNotifyUser)
            assertEquals(1, repo.calls)
            repo.sessionState.value = CampusAuthSessionState.Authenticated
            val recovered = monitor.state.first { it.shouldRunBackgroundChecks }
            assertFalse(recovered.status.sessionExpiredNotified)
            assertEquals(listOf("b"), recovered.status.unseenNewGradeKeys)
            repo.advance()
            repo.request = { throw CampusFailure(DomainError.AuthExpired("private")) }
            assertTrue(assertIs<GradeWatchCheckOutcome.SessionExpired>(monitor.checkForNewGrades(background)).shouldNotifyUser)
            assertFalse(assertIs<GradeWatchCheckOutcome.SessionExpired>(monitor.checkForNewGrades(background)).shouldNotifyUser)
            assertEquals(2, repo.calls)
            assertFalse(monitor.state.value.shouldRunBackgroundChecks)
            repo.cacheScope.value = null
            assertIs<GradeWatchCheckOutcome.SessionExpired>(monitor.checkForNewGrades(background))
            assertTrue(monitor.state.value.status.unseenNewGradeKeys.isEmpty())
            observer.cancelAndJoin()
        }
    }

    @Test fun concurrentWorkersShareReservationAndSignOutConsumesOneNotice() = runBlocking {
        withTimeout(5000) {
            val repo = Repo().apply { cache = base }
            val monitor = repo.monitor()
            monitor.updateSettings("one", enabled)
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            repo.request = { started.complete(Unit); release.await(); expanded }
            val first = async { monitor.checkForNewGrades(background) }
            started.await()
            val second = async { monitor.checkForNewGrades(background, true) }
            release.complete(Unit)
            assertIs<GradeWatchCheckOutcome.NewGradesFound>(first.await())
            assertIs<GradeWatchCheckOutcome.SkippedQuietOrThrottled>(second.await())
            assertEquals(1, repo.calls)
            repo.cacheScope.value = null
            val signedOut = assertIs<GradeWatchCheckOutcome.SessionExpired>(monitor.checkForNewGrades(background))
            assertTrue(signedOut.shouldNotifyUser)
            assertTrue(monitor.state.value.status.sessionExpiredNotified)
            assertNull(monitor.checkForNewGrades(background).notification)
            assertFalse(monitor.state.value.shouldRunBackgroundChecks)
            assertTrue(monitor.state.value.status.recentNewGrades.isEmpty())
        }
    }

    @Test fun smartCadenceQuietBoundariesAndThirtyMinuteFloor() = runBlocking {
        val repo = Repo().apply { now = millis("2026-10-12T23:00:00") }
        val monitor = repo.monitor()
        monitor.updateSettings("one", enabled)
        assertEquals(360, monitor.state.value.recommendedIntervalMinutes)
        assertIs<GradeWatchCheckOutcome.SkippedQuietOrThrottled>(monitor.checkForNewGrades(background, true))
        repo.advance(479)
        assertIs<GradeWatchCheckOutcome.SkippedQuietOrThrottled>(monitor.checkForNewGrades(background))
        assertEquals(0, repo.calls)
        repo.advance(1)
        assertIs<GradeWatchCheckOutcome.BaselineInitialized>(monitor.checkForNewGrades(background))
        repo.advance(29)
        assertIs<GradeWatchCheckOutcome.SkippedQuietOrThrottled>(monitor.checkForNewGrades(GradeWatchCheckSource.MANUAL, true))
        repo.advance(1)
        assertIs<GradeWatchCheckOutcome.SkippedQuietOrThrottled>(monitor.checkForNewGrades(background))
        assertIs<GradeWatchCheckOutcome.NoChanges>(monitor.checkForNewGrades(GradeWatchCheckSource.MANUAL, true))
        val term = AcademicTerm.forSemester(2026, "3")
        repo.termBook = AcademicSnapshot(term, emptyList(), emptyList(),
            listOf(ExamItem("x", "物理", "2026-10-20 09:00-11:00", "", "", "")), 0)
        repo.advance(60)
        assertIs<GradeWatchCheckOutcome.NoChanges>(monitor.checkForNewGrades(background))
        assertEquals(60, monitor.state.value.recommendedIntervalMinutes)
        assertTrue(monitor.state.value.status.isPeakSeason)
        repo.termBook = null
        for (day in listOf("2026-12-21", "2027-02-07", "2027-02-08")) {
            repo.now = millis("${day}T12:00:00")
            monitor.checkForNewGrades(background)
            assertEquals(day != "2027-02-08", monitor.state.value.status.isPeakSeason)
        }
        for ((cadence, interval) in GradeWatchCadence.entries.drop(1).zip(listOf(30, 60, 180, 360))) {
            monitor.updateSettings("one", enabled.copy(cadence = cadence))
            assertEquals(interval, monitor.state.value.recommendedIntervalMinutes)
        }
    }

    @Test fun viewModelTabAndWorkerShareOneBookAndUnreadMarkersAcrossEvents() = runBlocking {
        withTimeout(5000) {
            val repo = Repo().apply { cache = base }
            val monitor = repo.monitor()
            val observer = launch { monitor.observeSession() }
            val vm = AcademicViewModel(repo, Dispatchers.Unconfined, monitor) { repo.now / 1000 }
            suspend fun grades(ready: (GradesUiState) -> Boolean): GradesUiState {
                val content = vm.state.first { it is AcademicUiState.Content && ready(it.gradesState) }
                return (content as AcademicUiState.Content).gradesState
            }
            grades { it.gradeWatch.ready }
            vm.onEvent(AcademicUiEvent.SelectTab(AcademicTab.GRADES))
            grades { it.totalAllGradesCount == 1 && !it.isRefreshing }
            vm.onEvent(AcademicUiEvent.UpdateGradeWatchSettings(enabled))
            grades { it.gradeWatch.status.baselineInitialized }
            repo.fresh = expanded
            vm.onEvent(AcademicUiEvent.RefreshGrades)
            val fresh = grades { !it.isRefreshing && it.gradeWatch.status.unseenNewGradeKeys == listOf("b") }
            assertEquals("b", fresh.groupedItems.flatMap { it.items }.single { it.isNewlyReleased }.recordKey)
            vm.onEvent(AcademicUiEvent.SetGradeSearchQuery("missing"))
            vm.onEvent(AcademicUiEvent.FocusHighlightedGrade(null))
            assertEquals("", grades { it.gradeWatch.focusedRecordKey == "b" }.searchQuery)
            vm.onEvent(AcademicUiEvent.AcknowledgeNewGrades)
            val read = grades { it.gradeWatch.status.unseenNewGradeKeys.isEmpty() }
            assertNull(read.gradeWatch.focusedRecordKey)
            assertFalse(read.groupedItems.flatMap { it.items }.any { it.isNewlyReleased })
            repo.advance()
            assertIs<GradeWatchCheckOutcome.NoChanges>(monitor.checkForNewGrades(background))
            repo.fresh = expanded.copy(grades = expanded.grades + row("c"))
            repo.advance(30)
            vm.onEvent(AcademicUiEvent.CheckGradeWatchNow)
            grades { it.totalAllGradesCount == 3 && it.gradeWatch.status.unseenNewGradeKeys == listOf("c") }
            repo.advance()
            repo.fresh = expanded.copy(grades = expanded.grades + row("d"))
            vm.onEvent(AcademicUiEvent.SyncGradeWatchOnForeground)
            grades { "d" in it.gradeWatch.status.unseenNewGradeKeys }
            repo.cache = null
            repo.fresh = GradeBookSnapshot(emptyList())
            repo.cacheScope.value = "two"
            val next = grades { it.gradeWatch.ready && !it.gradeWatch.settings.enabled }
            assertTrue(next.gradeWatch.status.unseenNewGradeKeys.isEmpty())
            assertTrue(next.gradeWatch.status.recentNewGrades.isEmpty())
            observer.cancelAndJoin()
        }
    }

    @Test fun failuresAreSanitizedAndAccountChangesDiscardLateResults() = runBlocking {
        val repo = Repo().apply { cache = base }
        val monitor = repo.monitor()
        monitor.updateSettings("one", enabled)
        repo.request = { throw CampusFailure(DomainError.VpnConflict("private", true)) }
        assertIs<GradeWatchCheckOutcome.VpnConflict>(monitor.checkForNewGrades(background))
        assertEquals(GradeWatchPhase.VPN_CONFLICT, monitor.state.value.status.phase)
        repo.advance()
        repo.request = { error("private") }
        assertIs<GradeWatchCheckOutcome.TransientFailure>(monitor.checkForNewGrades(background))
        assertFalse("private" in monitor.state.value.status.lastErrorMessage.orEmpty())
        repo.advance()
        repo.request = { repo.cacheScope.value = "two"; expanded }
        assertIs<GradeWatchCheckOutcome.SessionExpired>(monitor.checkForNewGrades(background))
        assertIs<GradeWatchCheckOutcome.Disabled>(monitor.checkForNewGrades(background))
        assertFalse(monitor.state.value.settings.enabled)
        assertTrue(repo.saved.getValue("one").status.unseenNewGradeKeys.isEmpty())
        assertNull(repo.saved["two"])
    }
}
