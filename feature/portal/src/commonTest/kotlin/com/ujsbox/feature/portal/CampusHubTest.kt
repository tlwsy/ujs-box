package com.ujsbox.feature.portal

import kotlin.test.*

class CampusHubTest {
    @Test fun preferencesMigrateWithRegistry() {
        val state = CampusServiceRegistry.restore("mail,removed,mail,ehall|-bus,mail,bus,removed")
        assertEquals(listOf("mail", "ehall", "water", "bus", "volunteer"), state.pinned.map { it.key })
        assertEquals(state.shortcuts, state.pinned)
        assertEquals(listOf("bus", "mail", "academic", "volunteer", "study", "parcel", "card"), state.cards.map { it.key })
        val space = state.groups.single { it.title == "出行与空间" }
        assertEquals(listOf(CampusServiceId.BUS, CampusServiceId.STUDY), space.services.map { it.id })
        assertEquals(DashboardCard("study", "去哪自习"), state.cards.single { it.key == "study" })
        val restored = CampusServiceRegistry.restore("study|-study,bus,mail,academic,volunteer")
        assertFalse(restored.cards.first().visible)
        assertEquals("study", restored.shortcuts.first().key)
        val parcelGroup = CampusServiceRegistry.state("身份码", state.pinned, state.cards).groups.single()
        assertEquals("宿舍与生活", parcelGroup.title)
        assertEquals(CampusServiceId.PARCEL, parcelGroup.services.single().id)
        val saved = CampusServiceRegistry.restore("parcel|-parcel,bus")
        assertEquals(listOf("parcel", "water", "bus", "mail", "volunteer"), saved.pinned.map { it.key })
        assertEquals(DashboardCard("parcel", "驿站取件", false), saved.cards.first())
        val cardGroup = CampusServiceRegistry.state("电费", emptyList(), state.cards).groups.single()
        assertEquals("宿舍与生活", cardGroup.title)
        assertEquals(CampusServiceId.CARD, cardGroup.services.single().id)
        assertFalse(state.cards.first().visible)
        assertEquals(state.shortcuts.distinct(), state.shortcuts)
        assertEquals(curated.map { it.serviceId }, state.groups.flatMap { it.services }.filter { it.web }.map { it.key })
        assertEquals("water", CampusServiceRegistry.state("控水", state.pinned, state.cards).groups.single().services.single().key)
    }
}
