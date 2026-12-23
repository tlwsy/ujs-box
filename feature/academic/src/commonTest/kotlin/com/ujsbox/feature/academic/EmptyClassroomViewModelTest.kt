package com.ujsbox.feature.academic

import kotlin.test.*
import com.ujsbox.feature.academic.EmptyClassroomUiEvent.*

class EmptyClassroomViewModelTest {
    private val vm = EmptyClassroomViewModel()
    private fun content() = assertIs<EmptyClassroomUiState.Content>(vm.state.value)
    private fun preset(p: EmptyClassroomDebugPreset) = vm.onEvent(DebugSetState(p))

    @Test fun fiveStatesAndHeadline() {
        assertIs<EmptyClassroomUiState.Loading>(vm.state.value)
        vm.onEvent(LoadInitial)
        assertEquals(3, content().totalMatchedCount)
        assertEquals("三山楼 2 间", vm.headline.value.topBuildingHint)
        preset(EmptyClassroomDebugPreset.EMPTY)
        assertIs<EmptyClassroomUiState.Empty>(vm.state.value)
        assertEquals(0, vm.headline.value.availableCount)
        preset(EmptyClassroomDebugPreset.ERROR)
        assertIs<EmptyClassroomUiState.Error>(vm.state.value)
        assertFalse(vm.headline.value.available)
        vm.onEvent(Retry)
        content()
        preset(EmptyClassroomDebugPreset.VPN_CONFLICT)
        assertTrue(assertIs<EmptyClassroomUiState.VpnConflict>(vm.state.value).error.canIgnore)
        vm.onEvent(RetryAfterVpnConflict)
        content()
        preset(EmptyClassroomDebugPreset.VPN_CONFLICT)
        vm.onEvent(IgnoreVpnConflictAndRetry)
        content()
    }

    @Test fun filterAndFavoriteOrdering() {
        vm.onEvent(LoadInitial)
        vm.onEvent(SelectPreset("p1_2"))
        assertEquals("三山楼201", content().rooms.first().name)
        vm.onEvent(ToggleFavoriteBuilding("三江楼"))
        assertEquals("三江楼203", content().rooms.first().name)
        vm.onEvent(ToggleOnlyFavorites(true))
        assertEquals(1, vm.headline.value.availableCount)
        vm.onEvent(ClearFilters)
        vm.onEvent(SelectBuilding("三山楼"))
        assertEquals(2, content().totalMatchedCount)
        vm.onEvent(SelectMinCapacity(80))
        assertEquals("三山楼201", content().rooms.single().name)
        vm.onEvent(UpdateSearchQuery("202"))
        assertIs<EmptyClassroomUiState.Empty>(vm.state.value)
        vm.onEvent(SelectMinCapacity(null))
        assertEquals("三山楼202", content().rooms.single().name)
        assertEquals(3, content().allFetchedCount)
        vm.onEvent(ClearFilters)
        assertEquals(3, content().totalMatchedCount)
        assertEquals(setOf("三江楼"), content().filter.favoriteBuildingIds)
    }

    @Test fun dayPresetAndSortedCustomPeriods() {
        vm.onEvent(LoadInitial)
        vm.onEvent(SelectQuickDay(2))
        assertEquals(2, content().filter.dayOffsetOrCustom)
        vm.onEvent(SelectDate("2026-09-01"))
        assertEquals(1, content().filter.selectedWeek)
        assertEquals(2, content().filter.selectedWeekday)
        vm.onEvent(SelectPreset("afternoon"))
        assertEquals(listOf(5, 6, 7, 8), content().filter.selectedPeriods)
        assertEquals("第 5-8 节", vm.headline.value.periodSummary)
        vm.onEvent(TogglePeriod(1))
        assertNull(content().filter.activePresetId)
        assertEquals(listOf(1, 5, 6, 7, 8), content().filter.selectedPeriods)
        vm.onEvent(SelectPreset("p3_4"))
        vm.onEvent(TogglePeriod(3))
        vm.onEvent(TogglePeriod(4))
        assertEquals(listOf(4), content().filter.selectedPeriods)
        vm.onEvent(SelectDate("2026-02-31"))
        assertIs<EmptyClassroomUiState.Error>(vm.state.value)
    }
}
