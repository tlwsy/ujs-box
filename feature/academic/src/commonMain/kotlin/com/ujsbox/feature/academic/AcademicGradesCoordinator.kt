package com.ujsbox.feature.academic

import com.ujsbox.core.common.DomainError
import com.ujsbox.schoolauth.CAMPUS_SESSION_EXPIRED_NOTICE
import com.ujsbox.schoolauth.CampusAuthSessionState
import com.ujsbox.schoolauth.CampusFailure
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow

/** All-term grades have a separate load and selection lifetime from the displayed timetable. */
internal class AcademicGradesCoordinator(
    private val repository: AcademicRepository?,
    private val watch: GradeReleaseMonitor?,
    private val viewModelScope: CoroutineScope,
    private val screen: MutableStateFlow<AcademicUiState>,
    private val activeTab: () -> AcademicTab,
    private val debug: () -> Boolean,
    private val settingsScope: () -> String?,
    private val readScope: suspend (AcademicRepository) -> String?,
    private val scopeChanged: (String?) -> Boolean,
    private val makeContent: () -> AcademicUiState.Content,
    private val authExpiredNotice: String,
) {
    private var gradesLoad: Job? = null
    private var gradeBook: GradeBookSnapshot? = null
    private var gradesLiveSyncedScope: String? = null
    private var gradesIsLoading: Boolean = false
    private var gradesIsRefreshing: Boolean = false
    private var gradesError: DomainError? = null
    private var gradesVpnConflict: DomainError.VpnConflict? = null
    private var gradesInlineNotice: String? = null
    private var gradesScope: GradesScope = GradesScope.All
    private var gpaAttemptPolicy: GpaAttemptPolicy = GpaAttemptPolicy.FIRST_ATTEMPT
    private var gradeFilterPreset: GradeFilterPreset = GradeFilterPreset.ALL
    private var gradeSortMode: GradeSortMode = GradeSortMode.TERM_DESC
    private var gradeSearchQuery: String = ""
    private var isCustomGpaMode: Boolean = false
    private var customSelectedKeys: Set<String> = emptySet()

    init {
        if (watch != null) viewModelScope.launch {
            var appliedBook: GradeBookSnapshot? = null
            watch.frames.collect { frame ->
                if (debug() || frame.scope == null || frame.scope != settingsScope() ||
                    frame.scope != repository?.cacheScope?.value) {
                    appliedBook = null
                    return@collect
                }
                if (frame.book != null && frame.book !== appliedBook) {
                    gradeBook = preserveLocalGrades(frame.book)
                    gradesLiveSyncedScope = frame.scope
                    gradesError = null
                    gradesVpnConflict = null
                    gradesInlineNotice = null
                }
                appliedBook = frame.book
                publishGradesState()
            }
        }
    }

    internal fun resetFiltersForFocus() {
        gradesScope = GradesScope.All
        gradeFilterPreset = GradeFilterPreset.ALL
        gradeSearchQuery = ""
        publishGradesState()
    }

    internal val isLoadActive: Boolean get() = gradesLoad?.isActive == true

    internal fun invalidateSync() {
        gradesLiveSyncedScope = null
    }

    internal fun cancelLoad() {
        gradesLoad?.cancel()
    }

    internal fun setDebugBook(book: GradeBookSnapshot) {
        gradeBook = book
    }

    internal fun onTabSelected() {
        ensureGradesContentIfNeeded()
        if (!debug() && repository != null && gradesLiveSyncedScope != settingsScope() && gradesLoad?.isActive != true) {
            refresh(ignore = false, manual = false)
        } else {
            publishGradesState()
        }
    }

    internal fun selectScope(event: AcademicUiEvent.SelectGradesScope) {
        val previousKeys = customSelectedKeys
        gradesScope = event.scope
        if (isCustomGpaMode) {
            val scoped = scopedGradesForCurrent()
            val eligibleKeys = scoped.filter(GradeGpaCalculator::isEligibleForGpa).map { it.recordKey }.toSet()
            val kept = previousKeys.intersect(eligibleKeys)
            customSelectedKeys = if (kept.isNotEmpty() || previousKeys.isEmpty()) {
                kept
            } else {
                GradeGpaCalculator.buildCustomPresetKeys(
                    scoped,
                    effectiveAuditSource(),
                    gpaAttemptPolicy,
                    CustomGpaPreset.SELECT_ALL,
                )
            }
        }
        publishGradesState()
    }

    internal fun setAttemptPolicy(event: AcademicUiEvent.SetGpaAttemptPolicy) {
        gpaAttemptPolicy = event.policy
        publishGradesState()
    }

    internal fun setFilterPreset(event: AcademicUiEvent.SetGradeFilterPreset) {
        gradeFilterPreset = event.preset
        publishGradesState()
    }

    internal fun setSortMode(event: AcademicUiEvent.SetGradeSortMode) {
        gradeSortMode = event.mode
        publishGradesState()
    }

    internal fun setSearchQuery(event: AcademicUiEvent.SetGradeSearchQuery) {
        gradeSearchQuery = event.query
        publishGradesState()
    }

    internal fun setCustomMode(event: AcademicUiEvent.SetCustomGpaMode) {
        isCustomGpaMode = event.enabled
        customSelectedKeys = if (event.enabled) {
            GradeGpaCalculator.buildCustomPresetKeys(
                scopedGradesForCurrent(),
                effectiveAuditSource(),
                gpaAttemptPolicy,
                CustomGpaPreset.SELECT_ALL,
            )
        } else {
            emptySet()
        }
        publishGradesState()
    }

    internal fun toggleCourse(event: AcademicUiEvent.ToggleCustomGpaCourse) {
        if (!isCustomGpaMode) return
        val eligibleKeys = scopedGradesForCurrent()
            .filter(GradeGpaCalculator::isEligibleForGpa)
            .map { it.recordKey }
            .toSet()
        if (event.recordKey !in eligibleKeys) return
        customSelectedKeys = if (event.recordKey in customSelectedKeys) {
            customSelectedKeys - event.recordKey
        } else {
            customSelectedKeys + event.recordKey
        }
        publishGradesState()
    }

    internal fun applyPreset(event: AcademicUiEvent.ApplyCustomGpaPreset) {
        isCustomGpaMode = true
        customSelectedKeys = GradeGpaCalculator.buildCustomPresetKeys(
            scopedGradesForCurrent(),
            effectiveAuditSource(),
            gpaAttemptPolicy,
            event.preset,
        )
        publishGradesState()
    }

    internal fun reset() {
        gradesLoad?.cancel()
        gradesLoad = null
        gradeBook = null
        gradesLiveSyncedScope = null
        gradesIsLoading = false
        gradesIsRefreshing = false
        gradesError = null
        gradesVpnConflict = null
        gradesInlineNotice = null
        gradesScope = GradesScope.All
        gpaAttemptPolicy = GpaAttemptPolicy.FIRST_ATTEMPT
        gradeFilterPreset = GradeFilterPreset.ALL
        gradeSortMode = GradeSortMode.TERM_DESC
        gradeSearchQuery = ""
        isCustomGpaMode = false
        customSelectedKeys = emptySet()
    }

    private fun effectiveAllGrades(fallbackTermGrades: List<GradeItem> = (screen.value as? AcademicUiState.Content)?.grades.orEmpty()): List<GradeItem> =
        GradeGpaCalculator.ensureRecordKeys(gradeBook?.grades ?: fallbackTermGrades)

    private fun effectiveAuditSource(): AuditClassificationSource =
        gradeBook?.auditSource ?: AuditClassificationSource.FALLBACK_KEYWORD_ONLY

    private fun scopedGradesForCurrent(): List<GradeItem> {
        val all = effectiveAllGrades()
        val scopes = GradeGpaCalculator.buildAvailableScopes(all)
        val effectiveScope = if (scopes.any { it.scope == gradesScope }) gradesScope else GradesScope.All
        return GradeGpaCalculator.filterByScope(all, effectiveScope)
    }

    internal fun project(fallbackTermGrades: List<GradeItem>): GradesUiState {
        val book = gradeBook
        val rawGrades = book?.grades ?: fallbackTermGrades
        val offline = when {
            debug() -> false
            book == null && fallbackTermGrades.isEmpty() -> false
            else -> gradesLiveSyncedScope == null || gradesLiveSyncedScope != settingsScope()
        }
        return GradeGpaCalculator.projectState(
            allGradesRaw = rawGrades,
            auditSource = book?.auditSource ?: AuditClassificationSource.FALLBACK_KEYWORD_ONLY,
            selectedScope = gradesScope,
            attemptPolicy = gpaAttemptPolicy,
            filterPreset = gradeFilterPreset,
            sortMode = gradeSortMode,
            searchQuery = gradeSearchQuery,
            isCustomGpaMode = isCustomGpaMode,
            customSelectedKeys = customSelectedKeys,
            isLoading = gradesIsLoading,
            isRefreshing = gradesIsRefreshing,
            isOfflineCached = offline,
            cachedAtEpochMillis = book?.updatedAtEpochMillis?.takeIf { it > 0L },
            error = gradesError,
            vpnConflict = gradesVpnConflict,
            inlineNotice = gradesInlineNotice,
            evaluationNotice = book?.evaluationNotice,
            gradeWatch = watch?.frames?.value?.takeIf {
                !debug() && it.scope == settingsScope() && it.scope == repository?.cacheScope?.value
            }?.ui ?: GradeWatchUiState(),
        )
    }

    private fun ensureGradesContentIfNeeded() {
        val current = screen.value
        if (current is AcademicUiState.Content) {
            screen.value = current.copy(
                activeTab = activeTab(),
                gradesState = project(current.grades),
            )
            return
        }
        if (activeTab() == AcademicTab.GRADES && (debug() || settingsScope() != null)) {
            val base = makeContent()
            screen.value = base.copy(gradesState = project(base.grades))
        }
    }

    private fun publishGradesState() {
        val current = screen.value as? AcademicUiState.Content
        if (current != null) {
            screen.value = current.copy(
                activeTab = activeTab(),
                gradesState = project(current.grades),
            )
        } else if (activeTab() == AcademicTab.GRADES && (gradeBook != null || gradesIsLoading || gradesError != null || gradesVpnConflict != null)) {
            ensureGradesContentIfNeeded()
        }
    }

    internal fun refresh(ignore: Boolean, manual: Boolean) {
        gradesLoad?.cancel()
        if (manual) gradesLiveSyncedScope = null
        if (debug()) {
            gradesIsLoading = false
            gradesIsRefreshing = false
            gradesError = null
            gradesVpnConflict = null
            gradesInlineNotice = null
            publishGradesState()
            return
        }
        val repo = repository ?: return
        gradesLoad = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val scope = try {
                readScope(repo)
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) {
                gradesError = DomainError.Unknown("无法读取本机校园会话")
                gradesIsLoading = false
                gradesIsRefreshing = false
                publishGradesState()
                return@launch
            }
            if (repo.cacheScope.value != scope || scopeChanged(scope)) return@launch
            if (scope == null) {
                gradesError = if (manual) DomainError.AuthExpired("请先登录统一身份认证后再同步成绩") else null
                gradesIsLoading = false
                gradesIsRefreshing = false
                publishGradesState()
                return@launch
            }
            fun stillCurrent(): Boolean {
                ensureActive()
                return repo.cacheScope.value == scope
            }
            try {
                if (gradeBook == null) {
                    val cachedBook = try {
                        repo.cachedAllGrades()
                    } catch (e: CampusFailure) {
                        if (e.error !is DomainError.ParseFailure) throw e
                        null
                    }
                    if (!stillCurrent()) return@launch
                    if (cachedBook != null) {
                        gradeBook = preserveLocalGrades(cachedBook)
                    }
                }
                val auth = repo.sessionState.value
                val expired = auth == CampusAuthSessionState.Expired
                val sync = manual || (auth == CampusAuthSessionState.Authenticated && gradesLiveSyncedScope != scope)
                val hasLocalGrades = gradeBook != null ||
                    (screen.value as? AcademicUiState.Content)?.grades?.isNotEmpty() == true
                gradesError = when {
                    hasLocalGrades || sync -> null
                    expired -> DomainError.AuthExpired("暂无本地成绩缓存。$CAMPUS_SESSION_EXPIRED_NOTICE")
                    else -> null
                }
                gradesVpnConflict = null
                gradesIsLoading = !hasLocalGrades && sync
                gradesIsRefreshing = hasLocalGrades && sync
                gradesInlineNotice = when {
                    sync -> null
                    expired && hasLocalGrades -> authExpiredNotice
                    else -> gradesInlineNotice
                }
                publishGradesState()
                if (!sync || !stillCurrent()) return@launch

                val fresh = watch?.refreshFromTab(scope, ignore) ?: repo.refreshAllGrades(ignore)
                if (!stillCurrent()) return@launch
                gradeBook = preserveLocalGrades(fresh)
                gradesLiveSyncedScope = scope
                gradesIsLoading = false
                gradesIsRefreshing = false
                gradesError = null
                gradesVpnConflict = null
                gradesInlineNotice = null
                publishGradesState()
            } catch (cancel: CancellationException) { throw cancel }
            catch (e: Exception) {
                if (!stillCurrent()) return@launch
                val error = (e as? CampusFailure)?.error ?: DomainError.Unknown("成绩数据暂不可用")
                val hasLocalGrades = gradeBook != null ||
                    (screen.value as? AcademicUiState.Content)?.grades?.isNotEmpty() == true
                gradesIsLoading = false
                gradesIsRefreshing = false
                if (hasLocalGrades) {
                    gradesError = null
                    gradesVpnConflict = null
                    gradesInlineNotice = when (error) {
                        is DomainError.AuthExpired -> authExpiredNotice
                        is DomainError.VpnConflict -> "校园网或 VPN 可能冲突，当前显示本地缓存成绩"
                        else -> "成绩刷新失败，正在显示本地保存的数据"
                    }
                } else if (error is DomainError.VpnConflict) {
                    gradesError = null
                    gradesVpnConflict = error
                    gradesInlineNotice = null
                } else {
                    gradesError = error
                    gradesVpnConflict = null
                    gradesInlineNotice = null
                }
                publishGradesState()
            }
        }
        gradesLoad?.start()
    }

    private fun preserveLocalGrades(fresh: GradeBookSnapshot): GradeBookSnapshot {
        val notice = fresh.evaluationNotice ?: return fresh
        if (fresh.grades.isNotEmpty()) return fresh
        val local = gradeBook?.takeIf { it.grades.isNotEmpty() } ?: run {
            val content = screen.value as? AcademicUiState.Content ?: return fresh
            if (content.grades.isEmpty()) return fresh
            GradeBookSnapshot(content.grades, updatedAtEpochMillis = content.cachedAtEpochMillis ?: 0L)
        }
        return local.copy(evaluationNotice = notice.copy(preservedCachedGrades = true))
    }
}
