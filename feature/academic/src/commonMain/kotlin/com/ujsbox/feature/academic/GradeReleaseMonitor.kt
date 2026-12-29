package com.ujsbox.feature.academic

import com.ujsbox.core.common.DomainError
import com.ujsbox.schoolauth.CAMPUS_SESSION_EXPIRED_NOTICE
import com.ujsbox.schoolauth.CampusAuthSessionState
import com.ujsbox.schoolauth.CampusFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.time.Clock

internal data class GradeWatchFrame(
    val scope: String? = null, val ui: GradeWatchUiState = GradeWatchUiState(), val book: GradeBookSnapshot? = null,
)

/** One instance per app container. Network calls are serialized separately from settings and sign-out. */
class GradeReleaseMonitor internal constructor(
    private val repository: AcademicRepository,
    private val store: GradeWatchStore? = (repository as? DefaultAcademicRepository)?.gradeWatchStore,
    private val nowMillis: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    constructor(repository: AcademicRepository, scope: CoroutineScope) : this(repository) {
        scope.launch { observeSession() }
    }

    private val scopePattern = Regex("[A-Za-z0-9_-]{1,128}")
    private val requests = Mutex()
    private val changes = Mutex()
    private val ui = MutableStateFlow(GradeWatchUiState())
    val state: StateFlow<GradeWatchUiState> = ui.asStateFlow()
    private val current = MutableStateFlow(GradeWatchFrame())
    internal val frames = current.asStateFlow()
    private var account: GradeWatchAccount? = null
    private var lastAuth: CampusAuthSessionState? = null
    private var pendingSignOutNotice = false

    internal suspend fun observeSession() {
        try {
            val scopes = withContext(Dispatchers.Default) { repository.cacheScope }
            combine(scopes, repository.sessionState) { scope, auth -> scope to auth }.collect { (scope, auth) ->
                update {
                    if (scope == scopes.value && auth == repository.sessionState.value) {
                        reconcile(scope)
                    }
                }
            }
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { changes.withLock { storageFailure() } }
    }

    private fun publish(frame: GradeWatchFrame) {
        current.value = frame
        ui.value = frame.ui
    }

    private fun storageFailure(): GradeWatchCheckOutcome.TransientFailure {
        val message = "无法读写出分提醒设置，请重试"
        val phase = if (repository.sessionState.value == CampusAuthSessionState.Expired ||
            ui.value.status.phase == GradeWatchPhase.SESSION_EXPIRED)
            GradeWatchPhase.SESSION_EXPIRED else GradeWatchPhase.ERROR
        val status = ui.value.status.copy(phase = phase, lastErrorMessage = message)
        publish(current.value.copy(ui = ui.value.copy(status = status)))
        return GradeWatchCheckOutcome.TransientFailure(message)
    }

    private suspend fun update(block: suspend () -> Unit) {
        guarded {
            block()
            null
        }
    }

    private suspend fun guarded(block: suspend () -> GradeWatchCheckOutcome?): GradeWatchCheckOutcome? = changes.withLock {
        try { block() }
        catch (cancel: CancellationException) { throw cancel }
        catch (e: Exception) {
            if ((e as? CampusFailure)?.error is DomainError.AuthExpired) {
                signOut()
                expiredOutcome(false)
            } else storageFailure()
        }
    }

    private fun signOut() {
        account?.let { pendingSignOutNotice = it.settings.enabled && !it.status.sessionExpiredNotified }
        account = null
        lastAuth = null
        publish(GradeWatchFrame(ui = GradeWatchUiState(
            status = GradeWatchStatus(phase = GradeWatchPhase.SESSION_EXPIRED,
                lastErrorMessage = "请重新登录统一身份认证", sessionExpiredNotified = !pendingSignOutNotice),
            ready = true,
        )))
    }

    private fun consumeSignOutNotice(): GradeWatchCheckOutcome.SessionExpired {
        val notify = pendingSignOutNotice
        pendingSignOutNotice = false
        signOut()
        return expiredOutcome(notify)
    }

    private fun expiredOutcome(notify: Boolean) = GradeWatchCheckOutcome.SessionExpired(
        notify, if (notify) GradeAlertNotificationBuilder.expired() else null,
    )

    private suspend fun save(
        next: GradeWatchAccount, saveSettings: Boolean = false, book: GradeBookSnapshot? = current.value.book,
        focus: String? = current.value.ui.focusedRecordKey,
    ) {
        checkScope(next.scope)
        if (saveSettings || next != account) store?.save(next, saveSettings)
        checkScope(next.scope)
        account = next
        val visible = book.takeIf { next.settings.enabled && next.status.phase != GradeWatchPhase.SESSION_EXPIRED }
        publish(GradeWatchFrame(next.scope, GradeWatchUiState(next.settings, next.status, focus, ready = true), visible))
    }

    private fun checkScope(scope: String) {
        if (repository.cacheScope.value != scope || scope == "global" || !scope.matches(scopePattern))
            throw CampusFailure(DomainError.AuthExpired("校园账号已变更"))
    }

    private fun GradeWatchAccount.expired(notified: Boolean = status.sessionExpiredNotified) =
        withStatus(status.copy(phase = GradeWatchPhase.SESSION_EXPIRED, sessionExpiredNotified = notified,
            nextRecommendedCheckAtEpochMillis = null, lastErrorMessage = "请重新登录统一身份认证"))

    private suspend fun reconcile(scope: String?): GradeWatchAccount? {
        if (scope == null) {
            signOut()
            return null
        }
        val changed = account?.scope != scope
        if (changed) {
            account = null
            lastAuth = null
            pendingSignOutNotice = false
            checkScope(scope)
            publish(GradeWatchFrame(scope))
            account = store?.read(scope) ?: GradeWatchAccount(scope)
        }
        val active = requireNotNull(account)
        val auth = repository.sessionState.value
        val recovered = auth == CampusAuthSessionState.Authenticated && lastAuth != auth
        lastAuth = auth
        var next = when {
            auth == CampusAuthSessionState.Expired -> active.expired()
            !active.settings.enabled -> active.withStatus(active.status.copy(phase = GradeWatchPhase.DISABLED,
                sessionExpiredNotified = false, nextRecommendedCheckAtEpochMillis = null, lastErrorMessage = null))
            recovered && active.status.phase == GradeWatchPhase.SESSION_EXPIRED ||
                active.status.phase == GradeWatchPhase.DISABLED -> active.withStatus(active.status.copy(
                    phase = GradeWatchPhase.ACTIVE, sessionExpiredNotified = false, lastErrorMessage = null))
            else -> active
        }
        if (next.settings.enabled && next.status.phase != GradeWatchPhase.SESSION_EXPIRED && (changed || recovered))
            next = GradeWatchSchedule.project(repository, next, nowMillis())
        save(next)
        return next
    }

    private suspend fun expire(active: GradeWatchAccount, consume: Boolean): GradeWatchCheckOutcome {
        val notify = consume && active.settings.enabled && !active.status.sessionExpiredNotified
        save(active.expired(active.status.sessionExpiredNotified || notify))
        return expiredOutcome(notify)
    }

    internal suspend fun updateSettings(scope: String, settings: GradeWatchSettings) {
        update {
            if (scope != repository.cacheScope.value) return@update
            val old = requireNotNull(reconcile(scope))
            var next = old.copy(settings = settings)
            if (settings.enabled) {
                if (!next.status.baselineInitialized) {
                    val cached = try { repository.cachedAllGrades() }
                    catch (e: CampusFailure) {
                        if (e.error !is DomainError.ParseFailure) throw e
                        null
                    }
                    if (cached != null) next = next.copy(data = GradeReleaseDetector.detect(next.data, cached, nowMillis()).data)
                }
                if (next.status.phase == GradeWatchPhase.DISABLED)
                    next = next.withStatus(next.status.copy(phase = GradeWatchPhase.ACTIVE))
                next = GradeWatchSchedule.project(repository, next, nowMillis())
            } else {
                next = next.withStatus(next.status.copy(phase = GradeWatchPhase.DISABLED,
                    nextRecommendedCheckAtEpochMillis = null, lastErrorMessage = null))
            }
            if (repository.sessionState.value == CampusAuthSessionState.Expired ||
                old.status.phase == GradeWatchPhase.SESSION_EXPIRED && settings.enabled)
                next = next.expired(old.status.sessionExpiredNotified)
            save(next, saveSettings = true)
        }
    }

    internal suspend fun acknowledge(scope: String) {
        update {
            if (scope != repository.cacheScope.value) return@update
            val active = requireNotNull(reconcile(scope))
            save(active.withStatus(active.status.copy(unseenNewGradeKeys = emptyList())), focus = null)
        }
    }

    internal suspend fun focus(scope: String, key: String?) {
        update {
            if (scope != repository.cacheScope.value) return@update
            val active = requireNotNull(reconcile(scope))
            val target = key?.takeUnless { it == "unseen" } ?: active.status.unseenNewGradeKeys.firstOrNull()
            save(active, focus = target?.takeIf { it in active.data.knownFingerprints })
        }
    }

    suspend fun checkForNewGrades(
        source: GradeWatchCheckSource, force: Boolean = false,
    ): GradeWatchCheckOutcome = requests.withLock {
        var targetScope: String? = null
        val gate = guarded {
            val scope = repository.cacheScope.first()
            val active = reconcile(scope)
            if (active == null) return@guarded consumeSignOutNotice()
            if (active.status.phase == GradeWatchPhase.SESSION_EXPIRED) return@guarded expire(active, consume = true)
            if (!active.settings.enabled) return@guarded GradeWatchCheckOutcome.Disabled
            if (repository.sessionState.value != CampusAuthSessionState.Authenticated)
                return@guarded GradeWatchCheckOutcome.SkippedQuietOrThrottled
            val now = nowMillis()
            val scheduled = GradeWatchSchedule.project(repository, active, now)
            if (repository.sessionState.value == CampusAuthSessionState.Expired)
                return@guarded expire(scheduled, consume = true)
            if (GradeWatchSchedule.skip(scheduled, source, force, now)) {
                save(scheduled)
                return@guarded GradeWatchCheckOutcome.SkippedQuietOrThrottled
            }
            // Reserve the interval before I/O, even if the OS cancels the worker mid-request.
            save(scheduled.checked(now))
            targetScope = scheduled.scope
            null
        }
        if (gate != null) return@withLock gate
        val scope = requireNotNull(targetScope)
        val fresh = try {
            checkScope(scope)
            if (repository.sessionState.value == CampusAuthSessionState.Expired)
                throw CampusFailure(DomainError.AuthExpired(CAMPUS_SESSION_EXPIRED_NOTICE))
            repository.refreshGradesForWatch()
        } catch (cancel: CancellationException) { throw cancel }
        catch (e: Exception) { return@withLock finish(scope, null, e, fromTab = false) }
        finish(scope, fresh, null, fromTab = false)
    }

    /** Serialize with workers so a slower tab response cannot roll the baseline back. */
    internal suspend fun refreshFromTab(scope: String, ignore: Boolean): GradeBookSnapshot = requests.withLock {
        checkScope(scope)
        val book = try { repository.refreshAllGrades(ignore) }
        catch (cancel: CancellationException) { throw cancel }
        catch (e: Exception) {
            finish(scope, null, e, fromTab = true)
            throw e
        }
        finish(scope, book, null, fromTab = true)
        book
    }

    private fun GradeWatchAccount.checked(now: Long) = withStatus(status.copy(
        lastCheckedAtEpochMillis = now, nextRecommendedCheckAtEpochMillis = now + status.effectiveIntervalMinutes * 60_000L,
    ))

    private suspend fun finish(
        scope: String, book: GradeBookSnapshot?, error: Exception?, fromTab: Boolean,
    ): GradeWatchCheckOutcome = requireNotNull(guarded {
        if (repository.cacheScope.value != scope) {
            if (repository.cacheScope.value == null) {
                signOut()
                return@guarded consumeSignOutNotice()
            }
            if (account?.scope == scope) {
                account = null
                publish(GradeWatchFrame())
            }
            return@guarded expiredOutcome(false)
        }
        val active = requireNotNull(reconcile(scope))
        val failure = (error as? CampusFailure)?.error
        if (failure is DomainError.AuthExpired || repository.sessionState.value == CampusAuthSessionState.Expired ||
            active.status.phase == GradeWatchPhase.SESSION_EXPIRED && book == null)
            return@guarded expire(active, consume = !fromTab)
        if (!active.settings.enabled) return@guarded GradeWatchCheckOutcome.Disabled
        if (book == null) {
            val vpn = failure is DomainError.VpnConflict
            val phase = if (vpn) GradeWatchPhase.VPN_CONFLICT else GradeWatchPhase.ERROR
            val message = if (vpn) "校园网或 VPN 可能冲突，请重试" else "暂时无法检查新成绩，请稍后重试"
            save(active.withStatus(active.status.copy(phase = phase, lastErrorMessage = message)))
            return@guarded if (vpn) GradeWatchCheckOutcome.VpnConflict else GradeWatchCheckOutcome.TransientFailure(message)
        }
        val now = nowMillis()
        val checked = if (fromTab) active.checked(now) else active
        val diff = GradeReleaseDetector.detect(checked.data, book, now)
        val next = checked.copy(data = diff.data)
        if (book.watchBlocked) {
            save(next)
            return@guarded GradeWatchCheckOutcome.EvaluationBlocked
        }
        save(next.withStatus(next.status.copy(lastSucceededAtEpochMillis = now)), book = book)
        when {
            !active.status.baselineInitialized -> GradeWatchCheckOutcome.BaselineInitialized
            diff.items.isEmpty() -> GradeWatchCheckOutcome.NoChanges
            else -> GradeWatchCheckOutcome.NewGradesFound(diff.items,
                GradeAlertNotificationBuilder.grades(diff.items, active.settings.showScoreInNotification))
        }
    })
}
