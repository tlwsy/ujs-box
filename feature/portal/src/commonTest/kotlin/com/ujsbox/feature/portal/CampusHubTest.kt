package com.ujsbox.feature.portal

import kotlin.test.*

class CampusHubTest {
    @Test fun preferencesMigrateWithRegistry() {
        val state = CampusServiceRegistry.restore("mail,removed,mail,ehall|-bus,mail,bus,removed")
        assertEquals(listOf("mail", "ehall"), state.pinned.map { it.key })
        assertEquals(listOf("bus", "mail", "academic", "volunteer", "parcel"), state.cards.map { it.key })
        val group = CampusServiceRegistry.state("身份码", state.pinned, state.cards).groups.single()
        assertEquals("宿舍与生活", group.title)
        assertEquals(CampusServiceId.PARCEL, group.services.single().id)
        val saved = CampusServiceRegistry.restore("parcel|-parcel,bus")
        assertEquals("parcel", saved.pinned.single().key)
        assertEquals(DashboardCard("parcel", "驿站取件", false), saved.cards.first())
        assertFalse(state.cards.first().visible)
        assertEquals(state.shortcuts.distinct(), state.shortcuts)
        assertEquals(curated.map { it.serviceId }, state.groups.flatMap { it.services }.filter { it.web }.map { it.key })
        assertEquals("water", CampusServiceRegistry.state("控水", state.pinned, state.cards).groups.single().services.single().key)
    }
}
