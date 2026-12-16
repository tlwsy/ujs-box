package com.ujsbox.feature.portal

import kotlin.test.*

class CampusHubTest {
    @Test fun preferencesMigrateWithRegistry() {
        val state = CampusServiceRegistry.restore("mail,removed,mail,ehall|-bus,mail,bus,removed")
        assertEquals(listOf("mail", "ehall"), state.pinned.map { it.key })
        assertEquals(listOf("bus", "mail", "academic", "volunteer"), state.cards.map { it.key })
        assertFalse(state.cards.first().visible)
        assertEquals(state.shortcuts.distinct(), state.shortcuts)
        assertEquals(curated.map { it.serviceId }, state.groups.flatMap { it.services }.filter { it.web }.map { it.key })
        assertEquals("water", CampusServiceRegistry.state("控水", state.pinned, state.cards).groups.single().services.single().key)
    }
}
