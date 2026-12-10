package com.ujsbox.feature.academic

import kotlin.test.*

class AcademicViewModelTest {
    @Test
    fun supportsAllPresetsWeekSelectionAndVpnConflictActions() {
        val viewModel = AcademicViewModel()
        assertIs<AcademicUiState.Empty>(viewModel.state.value)

        viewModel.onEvent(AcademicUiEvent.DebugSetState(AcademicPreset.LOADING))
        assertIs<AcademicUiState.Loading>(viewModel.state.value)

        viewModel.onEvent(AcademicUiEvent.DebugSetState(AcademicPreset.EMPTY))
        assertIs<AcademicUiState.Empty>(viewModel.state.value)

        viewModel.onEvent(AcademicUiEvent.DebugSetState(AcademicPreset.ERROR))
        assertIs<AcademicUiState.Error>(viewModel.state.value)

        viewModel.onEvent(AcademicUiEvent.DebugSetState(AcademicPreset.VPN_CONFLICT))
        val conflict = assertIs<AcademicUiState.VpnConflict>(viewModel.state.value)
        assertTrue(conflict.error.canIgnore)

        // RetryAfterVpnConflict clears conflict back to Empty (refresh trigger)
        viewModel.onEvent(AcademicUiEvent.RetryAfterVpnConflict)
        assertIs<AcademicUiState.Empty>(viewModel.state.value)

        // IgnoreVpnConflictAndRetry also exits VpnConflict
        viewModel.onEvent(AcademicUiEvent.DebugSetState(AcademicPreset.VPN_CONFLICT))
        assertIs<AcademicUiState.VpnConflict>(viewModel.state.value)
        viewModel.onEvent(AcademicUiEvent.IgnoreVpnConflictAndRetry)
        assertIs<AcademicUiState.Empty>(viewModel.state.value)

        // Content preset, week clamping, and JumpToToday
        viewModel.onEvent(AcademicUiEvent.DebugSetState(AcademicPreset.CONTENT))
        val initialContent = assertIs<AcademicUiState.Content>(viewModel.state.value)
        assertEquals(1, initialContent.selectedWeek)
        assertTrue(initialContent.courses.isNotEmpty())

        viewModel.onEvent(AcademicUiEvent.SelectWeek(5))
        assertEquals(5, assertIs<AcademicUiState.Content>(viewModel.state.value).selectedWeek)

        viewModel.onEvent(AcademicUiEvent.SelectWeek(0))
        assertEquals(1, assertIs<AcademicUiState.Content>(viewModel.state.value).selectedWeek)

        viewModel.onEvent(AcademicUiEvent.SelectWeek(-3))
        assertEquals(1, assertIs<AcademicUiState.Content>(viewModel.state.value).selectedWeek)

        viewModel.onEvent(AcademicUiEvent.SelectWeek(8))
        assertEquals(8, assertIs<AcademicUiState.Content>(viewModel.state.value).selectedWeek)

        viewModel.onEvent(AcademicUiEvent.JumpToToday)
        assertEquals(1, assertIs<AcademicUiState.Content>(viewModel.state.value).selectedWeek)
    }
}
