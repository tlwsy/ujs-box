package com.ujsbox.feature.pangguai

import com.ujsbox.core.common.*
import kotlin.test.*

class PangguaiViewModelTest {
    @Test
    fun supportsAllPresetsAndIsolatedMaintenanceOverride() {
        val config = RemoteConfigStore()
        val entry = PangguaiModuleEntry(config)
        val busAvailability = config.availabilityFor(ModuleId.BUS)
        val viewModel = PangguaiViewModel(entry)

        assertIs<PangguaiUiState.Empty>(viewModel.state.value)

        viewModel.onEvent(PangguaiUiEvent.DebugSetState(PangguaiPreset.LOADING))
        assertIs<PangguaiUiState.Loading>(viewModel.state.value)

        viewModel.onEvent(PangguaiUiEvent.DebugSetState(PangguaiPreset.EMPTY))
        assertIs<PangguaiUiState.Empty>(viewModel.state.value)

        viewModel.onEvent(PangguaiUiEvent.DebugSetState(PangguaiPreset.ERROR))
        assertIs<PangguaiUiState.Error>(viewModel.state.value)

        viewModel.onEvent(PangguaiUiEvent.DebugSetState(PangguaiPreset.MAINTENANCE))
        assertIs<PangguaiUiState.Maintenance>(viewModel.state.value)

        viewModel.onEvent(PangguaiUiEvent.DebugSetState(PangguaiPreset.CONTENT))
        val content = assertIs<PangguaiUiState.Content>(viewModel.state.value)
        assertTrue(content.devices.isNotEmpty())

        // Override for BUS does not affect Pangguai
        val busNotice = MaintenanceNotice("公交维护", "仅公交维护", "https://bus.example.edu.cn")
        config.setModuleAvailabilityOverride(ModuleId.BUS, ModuleAvailability.Maintenance(busNotice))
        assertEquals(ModuleAvailability.Active, entry.availability.value)
        assertIs<PangguaiUiState.Content>(viewModel.state.value)
        config.setModuleAvailabilityOverride(ModuleId.BUS, null)

        // Override for PANGGUAI switches Pangguai to Maintenance without affecting BUS
        val pangguaiNotice = MaintenanceNotice("洗衣维护", "设备检修中", "https://pangguai.example.edu.cn")
        config.setModuleAvailabilityOverride(ModuleId.PANGGUAI, ModuleAvailability.Maintenance(pangguaiNotice))
        val maintenance = assertIs<PangguaiUiState.Maintenance>(viewModel.state.value)
        assertEquals(pangguaiNotice, maintenance.notice)
        assertEquals(ModuleAvailability.Active, busAvailability.value)

        // Clearing override restores local Content state
        config.setModuleAvailabilityOverride(ModuleId.PANGGUAI, null)
        assertIs<PangguaiUiState.Content>(viewModel.state.value)
    }
}
