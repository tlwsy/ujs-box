package com.ujsbox.feature.academic

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ujsbox.core.common.*
import com.ujsbox.schoolauth.CampusFailure
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

class AcademicModuleEntry(config: RemoteConfigStore) : CampusModuleEntry {
    override val id = ModuleId.ACADEMIC
    override val availability = config.availabilityFor(id)
}
sealed interface AcademicUiState {
    data object Loading : AcademicUiState
    data object Empty : AcademicUiState
    data class Error(val error: DomainError) : AcademicUiState
    data class VpnConflict(val error: DomainError.VpnConflict) : AcademicUiState
    data class Content(val selectedWeek: Int, val courses: List<CourseBlockSummary>,
        val activeTab: AcademicTab = AcademicTab.TIMETABLE, val termLabel: String = "",
        val grades: List<GradeItem> = emptyList(), val exams: List<ExamItem> = emptyList(),
        val isOfflineCached: Boolean = false, val inlineNotice: String? = null) : AcademicUiState
}
enum class AcademicPreset { LOADING, EMPTY, ERROR, VPN_CONFLICT, CONTENT }
sealed interface AcademicUiEvent {
    data object Refresh : AcademicUiEvent
    data class DebugSetState(val preset: AcademicPreset) : AcademicUiEvent
    data object RetryAfterVpnConflict : AcademicUiEvent
    data object IgnoreVpnConflictAndRetry : AcademicUiEvent
    data class SelectWeek(val week: Int) : AcademicUiEvent
    data object JumpToToday : AcademicUiEvent
    data class SelectTab(val tab: AcademicTab) : AcademicUiEvent
    data class SelectTerm(val year: Int, val semesterCode: String) : AcademicUiEvent
}

class AcademicViewModel(private val repository: AcademicRepository?) : ViewModel() {
    constructor() : this(null)
    private val screen = MutableStateFlow<AcademicUiState>(AcademicUiState.Empty)
    val state = screen.asStateFlow()
    private var activeTab = AcademicTab.TIMETABLE
    private var week = 1
    private var term = AcademicTerm.current()
    private var load: Job? = null

    init {
        if (repository != null) viewModelScope.launch {
            try {
                withContext(Dispatchers.Default) { repository.cacheScope }.collect { refresh(false) }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { screen.value = AcademicUiState.Error(DomainError.Unknown("无法读取本机校园会话")) }
        }
    }
    /** Native shells send intents on the main thread. Cache and HTTP work runs in the repository. */
    fun onEvent(event: AcademicUiEvent) {
        when (event) {
            AcademicUiEvent.Refresh, AcademicUiEvent.RetryAfterVpnConflict -> refresh(false)
            AcademicUiEvent.IgnoreVpnConflictAndRetry -> refresh(true)
            is AcademicUiEvent.SelectWeek -> selectWeek(event.week)
            AcademicUiEvent.JumpToToday -> selectWeek(1)
            is AcademicUiEvent.SelectTab -> {
                activeTab = event.tab
                (screen.value as? AcademicUiState.Content)?.let { screen.value = it.copy(activeTab = activeTab) }
            }
            is AcademicUiEvent.SelectTerm -> {
                load?.cancel()
                try { term = AcademicTerm.forSemester(event.year, event.semesterCode) }
                catch (_: IllegalArgumentException) {
                    screen.value = AcademicUiState.Error(DomainError.ParseFailure("无效的学年或学期")); return
                }
                week = 1
                refresh(false)
            }
            is AcademicUiEvent.DebugSetState -> {
                load?.cancel()
                screen.value = when (event.preset) {
                    AcademicPreset.EMPTY -> AcademicUiState.Empty
                    AcademicPreset.LOADING -> AcademicUiState.Loading
                    AcademicPreset.ERROR -> AcademicUiState.Error(DomainError.NetworkUnavailable)
                    AcademicPreset.CONTENT -> AcademicUiState.Content(1, listOf(CourseBlockSummary("preview", "高等数学", "三江楼", 1, 1, 2)))
                    AcademicPreset.VPN_CONFLICT -> AcademicUiState.VpnConflict(DomainError.VpnConflict("校园服务暂不可达", true))
                }
            }
        }
    }
    private fun selectWeek(value: Int) {
        week = value.coerceIn(1, 30)
        (screen.value as? AcademicUiState.Content)?.let { screen.value = it.copy(selectedWeek = week) }
    }
    private fun refresh(ignore: Boolean) {
        load?.cancel()
        val repo = repository ?: run { screen.value = AcademicUiState.Empty; return }
        val selectedTerm = term
        screen.value = AcademicUiState.Loading
        load = viewModelScope.launch {
            val scope = try { withContext(Dispatchers.Default) { repo.cacheScope }.value }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) {
                screen.value = AcademicUiState.Error(DomainError.Unknown("无法读取本机校园会话"))
                return@launch
            }
            var cached: AcademicSnapshot? = null
            try {
                cached = try { repo.cached(selectedTerm) } catch (e: CampusFailure) {
                    if (e.error !is DomainError.ParseFailure) throw e
                    null // A network refresh can repair an unreadable record.
                }
                if (cached != null && repo.cacheScope.value == scope) screen.value = content(cached, true)
                val fresh = repo.refresh(selectedTerm, ignore)
                if (repo.cacheScope.value == scope) screen.value = if (fresh.courses.isEmpty() && fresh.grades.isEmpty() && fresh.exams.isEmpty())
                    AcademicUiState.Empty else content(fresh, false)
            } catch (cancel: CancellationException) { throw cancel }
            catch (e: Exception) {
                if (repo.cacheScope.value != scope) return@launch
                val error = (e as? CampusFailure)?.error ?: DomainError.Unknown("教务数据暂不可用")
                screen.value = when {
                    error is DomainError.AuthExpired -> AcademicUiState.Error(error)
                    error is DomainError.VpnConflict -> AcademicUiState.VpnConflict(error)
                    cached != null -> content(cached, true, "刷新失败，正在显示上次保存的数据")
                    else -> AcademicUiState.Error(error)
                }
            }
        }
    }
    private fun content(snapshot: AcademicSnapshot, offline: Boolean, notice: String? = null) = AcademicUiState.Content(
        week, snapshot.courses, activeTab, snapshot.term.displayLabel, snapshot.grades, snapshot.exams, offline, notice)
}
