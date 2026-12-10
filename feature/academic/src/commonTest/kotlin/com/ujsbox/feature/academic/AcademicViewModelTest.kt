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

    @Test
    fun clampsUpperWeekBoundaryRetainsEmptyWeeksAndRejectsInvalidTerms() {
        val viewModel = AcademicViewModel()
        viewModel.onEvent(AcademicUiEvent.DebugSetState(AcademicPreset.CONTENT))

        viewModel.onEvent(AcademicUiEvent.SelectWeek(30))
        assertEquals(30, assertIs<AcademicUiState.Content>(viewModel.state.value).selectedWeek)

        viewModel.onEvent(AcademicUiEvent.SelectWeek(31))
        assertEquals(30, assertIs<AcademicUiState.Content>(viewModel.state.value).selectedWeek)

        viewModel.onEvent(AcademicUiEvent.SelectWeek(999))
        assertEquals(30, assertIs<AcademicUiState.Content>(viewModel.state.value).selectedWeek)

        assertEquals("2026-2027 第一学期", AcademicTerm.forSemester(2026, "3").displayLabel)
        assertEquals("2026-2027 第二学期", AcademicTerm.forSemester(2026, "12").displayLabel)
        for ((year, code) in listOf(1899 to "3", 9999 to "12", 2026 to "1", 2026 to "", 2026 to "03")) {
            assertFailsWith<IllegalArgumentException> { AcademicTerm.forSemester(year, code) }
        }

        val alwaysVisible = CourseBlockSummary("all", "通识课", "三江楼", 1, 1, 2, weeks = emptyList())
        val weekSpecific = CourseBlockSummary("odd", "实验课", "实验楼", 2, 3, 2, weeks = listOf(1, 30))
        val courses = listOf(alwaysVisible, weekSpecific)
        fun visibleFor(week: Int) = courses.filter { it.weeks.isEmpty() || week in it.weeks }

        assertEquals(listOf("all", "odd"), visibleFor(1).map { it.courseId })
        assertEquals(listOf("all"), visibleFor(2).map { it.courseId })
        assertEquals(listOf("all", "odd"), visibleFor(30).map { it.courseId })
    }
}
