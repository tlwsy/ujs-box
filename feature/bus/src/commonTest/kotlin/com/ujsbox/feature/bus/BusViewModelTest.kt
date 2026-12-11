package com.ujsbox.feature.bus

import com.ujsbox.core.common.*
import kotlin.test.*

class BusViewModelTest {
    @Test
    fun supportsAllPresetsAndIsolatedMaintenanceOverride() {
        val config = RemoteConfigStore()
        val entry = BusModuleEntry(config)
        val pangguaiAvailability = config.availabilityFor(ModuleId.PANGGUAI)
        val viewModel = BusViewModel(entry)

        assertIs<BusUiState.Empty>(viewModel.state.value)
        assertEquals("""{"version":1,"coordinateSystem":"WGS84","lines":[]}""", viewModel.exportActiveCatalogJson())
        assertNull(viewModel.catalogFeedback.value)

        viewModel.onEvent(BusUiEvent.DebugSetState(BusPreset.LOADING))
        assertIs<BusUiState.Loading>(viewModel.state.value)

        viewModel.onEvent(BusUiEvent.DebugSetState(BusPreset.EMPTY))
        assertIs<BusUiState.Empty>(viewModel.state.value)

        viewModel.onEvent(BusUiEvent.DebugSetState(BusPreset.ERROR))
        assertIs<BusUiState.Error>(viewModel.state.value)

        viewModel.onEvent(BusUiEvent.DebugSetState(BusPreset.MAINTENANCE))
        assertIs<BusUiState.Maintenance>(viewModel.state.value)

        viewModel.onEvent(BusUiEvent.DebugSetState(BusPreset.CONTENT))
        val content = assertIs<BusUiState.Content>(viewModel.state.value)
        assertEquals("博学线", content.lines.single().lineNumber)
        assertEquals(UjsCampusMap.bounds, content.campusBounds)

        // Override for PANGGUAI does not affect Bus
        val pangguaiNotice = MaintenanceNotice("洗衣维护", "仅洗衣维护", "https://pangguai.example.edu.cn")
        config.setModuleAvailabilityOverride(ModuleId.PANGGUAI, ModuleAvailability.Maintenance(pangguaiNotice))
        assertEquals(ModuleAvailability.Active, entry.availability.value)
        assertIs<BusUiState.Content>(viewModel.state.value)
        config.setModuleAvailabilityOverride(ModuleId.PANGGUAI, null)

        // Override for BUS switches Bus to Maintenance without affecting PANGGUAI
        val busNotice = MaintenanceNotice("公交维护", "线路调整中", "https://bus.example.edu.cn")
        config.setModuleAvailabilityOverride(ModuleId.BUS, ModuleAvailability.Maintenance(busNotice))
        val maintenance = assertIs<BusUiState.Maintenance>(viewModel.state.value)
        assertEquals(busNotice, maintenance.notice)
        assertEquals(ModuleAvailability.Active, pangguaiAvailability.value)

        // Clearing override restores local Content state
        config.setModuleAvailabilityOverride(ModuleId.BUS, null)
        assertIs<BusUiState.Content>(viewModel.state.value)
    }

    @Test
    fun updateQueryRetainsQueryOnZeroMatchesClearsSelectionAndRestoresLines() {
        val config = RemoteConfigStore()
        val viewModel = BusViewModel(BusModuleEntry(config))
        viewModel.onEvent(BusUiEvent.DebugSetState(BusPreset.CONTENT))

        viewModel.onEvent(BusUiEvent.SelectLine("campus-boxue"))
        assertEquals("campus-boxue", assertIs<BusUiState.Content>(viewModel.state.value).selectedLineId)

        viewModel.onEvent(BusUiEvent.UpdateQuery("不存在的站点"))
        val emptyMatch = assertIs<BusUiState.Content>(viewModel.state.value)
        assertTrue(emptyMatch.lines.isEmpty())
        assertEquals("不存在的站点", emptyMatch.query)
        assertNull(emptyMatch.selectedLineId)

        viewModel.onEvent(BusUiEvent.UpdateQuery(""))
        val restored = assertIs<BusUiState.Content>(viewModel.state.value)
        assertEquals(1, restored.lines.size)
        assertEquals("", restored.query)
        assertEquals("campus-boxue", restored.selectedLineId)
    }
}
