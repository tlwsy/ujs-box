package com.ujsbox.feature.academic

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ujsbox.core.common.*
import kotlinx.coroutines.flow.*

data class CourseBlockSummary(val courseId: String, val title: String, val room: String, val weekday: Int, val firstPeriod: Int, val periodCount: Int)
class AcademicModuleEntry(config: RemoteConfigStore) : CampusModuleEntry {
    override val id = ModuleId.ACADEMIC
    override val availability = config.availabilityFor(id)
}
sealed interface AcademicUiState {
    data object Loading : AcademicUiState
    data object Empty : AcademicUiState
    data class Error(val error: DomainError) : AcademicUiState
    data class VpnConflict(val error: DomainError.VpnConflict) : AcademicUiState
    data class Content(val selectedWeek: Int, val courses: List<CourseBlockSummary>) : AcademicUiState
}
enum class AcademicPreset { LOADING, EMPTY, ERROR, VPN_CONFLICT, CONTENT }
sealed interface AcademicUiEvent {
    data object Refresh : AcademicUiEvent
    data class DebugSetState(val preset: AcademicPreset) : AcademicUiEvent
    data object RetryAfterVpnConflict : AcademicUiEvent
    data object IgnoreVpnConflictAndRetry : AcademicUiEvent
    data class SelectWeek(val week: Int) : AcademicUiEvent
    data object JumpToToday : AcademicUiEvent
}
class AcademicViewModel() : ViewModel() {
    private val screen = MutableStateFlow<AcademicUiState>(AcademicUiState.Empty)
    val state: StateFlow<AcademicUiState> = screen.asStateFlow()
    fun onEvent(event: AcademicUiEvent) {
        screen.value = when (event) {
            AcademicUiEvent.RetryAfterVpnConflict, AcademicUiEvent.IgnoreVpnConflictAndRetry,
            AcademicUiEvent.Refresh -> AcademicUiState.Empty
            is AcademicUiEvent.SelectWeek -> (screen.value as? AcademicUiState.Content)?.copy(selectedWeek = event.week.coerceAtLeast(1)) ?: screen.value
            AcademicUiEvent.JumpToToday -> (screen.value as? AcademicUiState.Content)?.copy(selectedWeek = 1) ?: screen.value
            is AcademicUiEvent.DebugSetState -> when (event.preset) {
                AcademicPreset.EMPTY -> AcademicUiState.Empty
                AcademicPreset.LOADING -> AcademicUiState.Loading
                AcademicPreset.ERROR -> AcademicUiState.Error(DomainError.NetworkUnavailable)
                AcademicPreset.CONTENT -> AcademicUiState.Content(1, listOf(CourseBlockSummary("preview", "高等数学", "三江楼", 1, 1, 2)))
                AcademicPreset.VPN_CONFLICT -> AcademicUiState.VpnConflict(DomainError.VpnConflict("校园服务暂不可达", true))
            }
        }
    }
}
