package com.ujsbox.feature.portal

import kotlin.test.*

class CampusHubTest {
    @Test fun preferencesMigrateWithRegistry() {
        val state = CampusServiceRegistry.restore("mail,removed,mail,ehall|-bus,mail,bus,removed")
        assertEquals(listOf("mail", "ehall", "water", "bus", "volunteer"), state.pinned.map { it.key })
        assertEquals(state.shortcuts, state.pinned)
        assertEquals(listOf("bus", "mail", "academic", "volunteer", "study", "parcel", "card", "bath"), state.cards.map { it.key })
        assertFalse(state.cards.last().visible)
        val bath = CampusServiceRegistry.state("吹风使用码", emptyList(), state.cards).groups.single()
        assertEquals("宿舍与生活", bath.title)
        assertEquals(CampusService(CampusServiceId.BATH, "洗浴热水", "洗浴与吹风使用码、余额账单"), bath.services.single())
        assertTrue(CampusServiceRegistry.restore("bath|bath").cards.first().visible)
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

    @Test fun globalSearchReturnsDirectFeatureActionsForTaskQueries() {
        val defaults = CampusServiceRegistry.restore("")
        assertTrue(defaults.quickActions.isEmpty())

        assertEquals(
            CampusActionTarget.CARD_ELECTRICITY,
            CampusServiceRegistry.state("电费", defaults.shortcuts, defaults.cards).quickActions.first().target,
        )
        assertEquals(
            CampusActionTarget.CARD_PAYMENT_CODE,
            CampusServiceRegistry.state("付款码", defaults.shortcuts, defaults.cards).quickActions.first().target,
        )
        assertEquals(
            CampusActionTarget.PARCEL_IDENTITY_CODE,
            CampusServiceRegistry.state("身份码", defaults.shortcuts, defaults.cards).quickActions.first().target,
        )
        assertEquals(
            CampusActionTarget.ACADEMIC_GRADES,
            CampusServiceRegistry.state("GPA", defaults.shortcuts, defaults.cards).quickActions.first().target,
        )
        assertEquals(
            CampusActionTarget.ACADEMIC_EXAMS,
            CampusServiceRegistry.state("考试", defaults.shortcuts, defaults.cards).quickActions.first().target,
        )
        assertEquals(
            CampusActionTarget.SCAN,
            CampusServiceRegistry.state("美团单车", defaults.shortcuts, defaults.cards).quickActions.first().target,
        )
        assertEquals(
            CampusActionTarget.SETTINGS,
            CampusServiceRegistry.state("深色", defaults.shortcuts, defaults.cards).quickActions.first().target,
        )
        assertTrue(
            CampusServiceRegistry.state("校园卡 账单", defaults.shortcuts, defaults.cards)
                .quickActions.any { it.target == CampusActionTarget.CARD_BILLS },
        )
        assertTrue(CampusServiceRegistry.state("   ", defaults.shortcuts, defaults.cards).quickActions.isEmpty())
    }
}
