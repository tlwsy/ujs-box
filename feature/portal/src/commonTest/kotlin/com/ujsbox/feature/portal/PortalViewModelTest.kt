package com.ujsbox.feature.portal

import kotlin.test.*

class PortalViewModelTest {
    @Test
    fun supportsAllPresetsAndVpnConflictActions() {
        val viewModel = PortalViewModel()
        assertIs<PortalUiState.Empty>(viewModel.state.value)

        viewModel.onEvent(PortalUiEvent.DebugSetState(PortalPreset.LOADING))
        assertIs<PortalUiState.Loading>(viewModel.state.value)

        viewModel.onEvent(PortalUiEvent.DebugSetState(PortalPreset.EMPTY))
        assertIs<PortalUiState.Empty>(viewModel.state.value)

        viewModel.onEvent(PortalUiEvent.DebugSetState(PortalPreset.ERROR))
        assertIs<PortalUiState.Error>(viewModel.state.value)

        viewModel.onEvent(PortalUiEvent.DebugSetState(PortalPreset.CONTENT))
        val content = assertIs<PortalUiState.Content>(viewModel.state.value)
        assertEquals(listOf("jwxt", "ehall", "jwc", "lib", "cas"), content.services.map { it.serviceId })
        assertEquals("http://jwxt.ujs.edu.cn/sso/jziotlogin", content.services.first().targetUrl)

        viewModel.onEvent(PortalUiEvent.DebugSetState(PortalPreset.VPN_CONFLICT))
        val conflict = assertIs<PortalUiState.VpnConflict>(viewModel.state.value)
        assertTrue(conflict.error.canIgnore)

        viewModel.onEvent(PortalUiEvent.RetryAfterVpnConflict)
        assertIs<PortalUiState.Empty>(viewModel.state.value)

        viewModel.onEvent(PortalUiEvent.DebugSetState(PortalPreset.VPN_CONFLICT))
        assertIs<PortalUiState.VpnConflict>(viewModel.state.value)
        viewModel.onEvent(PortalUiEvent.IgnoreVpnConflictAndRetry)
        assertIs<PortalUiState.Empty>(viewModel.state.value)
    }
}
