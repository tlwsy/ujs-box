package com.ujsbox.feature.portal

import com.ujsbox.feature.portal.DashboardCardDensity.COMPACT
import com.ujsbox.feature.portal.DashboardCardDensity.DETAILED
import kotlin.test.*

class DashboardPreferencesTest {
    private val defaults = listOf("water", "bus", "mail", "volunteer")
    private val cardKeys = listOf("academic", "volunteer", "mail", "bus", "study", "parcel", "card", "bath")

    private class Store {
        val values = mutableMapOf<String, String>()
        val reads = mutableListOf<String>()
        var unreadable: String? = null
        var failWrite = false
        var writes = 0

        fun open() = CampusHubViewModel(
            read = { key ->
                reads += key
                check(key != unreadable)
                values[key]
            },
            write = { key, value ->
                writes++
                check(!failWrite)
                values[key] = value
            },
        )
    }

    private val CampusHubViewModel.current get() = state.value
    private fun CampusHubViewModel.assertShortcuts(expected: List<String>) {
        assertEquals(expected, current.shortcuts.map { it.key })
        assertEquals(current.shortcuts, current.pinned)
    }

    @Test fun newUserGetsRegistryDefaultsAndTheFullCatalogDuringSearch() {
        val store = Store()
        val hub = store.open()
        hub.assertShortcuts(defaults)
        val cards = hub.current.cards
        assertEquals(cardKeys, DashboardCardRegistry.specs.map { it.key })
        assertEquals(cardKeys, cards.map { it.key })
        assertEquals(listOf("今日课程", "志愿服务", "校园邮箱", "实时公交", "去哪自习", "驿站取件", "校园卡", "洗浴热水"),
            cards.map { it.title })
        for ((spec, card) in DashboardCardRegistry.specs.zip(cards)) {
            val academic = card.key == "academic"
            val adjustable = card.key !in listOf("bus", "parcel", "bath")
            val defaultVisible = card.key != "bath"
            assertEquals(defaultVisible, spec.defaultVisible)
            assertEquals(defaultVisible, card.visible)
            assertEquals(adjustable, card.supportsDensity)
            assertEquals(adjustable, card.requiresCampusAccess)
            assertEquals(if (academic) COMPACT else DETAILED, card.density)
            assertEquals(if (academic) "下一节课" else "简洁", card.compactLabel)
            assertEquals(if (academic) "全天列表" else "详细", card.detailedLabel)
        }
        val services = hub.current.groups.flatMap { it.services }
        assertEquals(CampusServiceId.entries.toSet(), services.map { it.id }.toSet())
        hub.search("志愿")
        assertEquals("volunteer", hub.current.groups.single().services.single().key)
        assertEquals(services, hub.current.allServices)
        hub.assertShortcuts(defaults)
        assertTrue(store.values.isEmpty())
    }

    @Test fun v1PreservesActualDisplayOrderAndFirstVisibilityThenAppendsMissingCards() {
        val store = Store()
        val legacy = "mail,removed,mail,ehall,water,|removed,-bus,mail,bus,-mail,-academic"
        store.values["dashboard.v1"] = legacy
        val hub = store.open()
        hub.assertShortcuts(listOf("mail", "ehall", "water", "bus", "volunteer"))
        val cards = hub.current.cards
        assertEquals(listOf("bus", "mail", "academic", "volunteer", "study", "parcel", "card", "bath"), cards.map { it.key })
        assertEquals(listOf("bus", "academic", "bath"), cards.filterNot { it.visible }.map { it.key })
        for (card in cards) assertEquals(DashboardCardRegistry.find(card.key)?.defaultDensity, card.density)
        assertEquals(legacy, store.values["dashboard.v1"])
        assertNotNull(store.values["dashboard.v2"])
        store.reads.clear()
        assertEquals(hub.current, store.open().current)
        assertEquals(listOf("dashboard.v2"), store.reads)
        assertEquals(1, store.writes)
    }

    @Test fun v1BlankEmptyPinsOrMissingCardSectionStillGetsDefaults() {
        for (raw in listOf("", "  ", "|", ",,|", "removed|", "|-mail")) {
            val store = Store()
            store.values["dashboard.v1"] = raw
            val hub = store.open()
            hub.assertShortcuts(defaults)
            if (raw == "|-mail") assertEquals(DashboardCard("mail", "校园邮箱", false), hub.current.cards.first())
            else assertEquals(cardKeys, hub.current.cards.map { it.key })
            assertEquals(hub.current, store.open().current)
        }
        val store = Store()
        store.values["dashboard.v1"] = "card,card"
        store.open().assertShortcuts(listOf("card") + defaults)
    }

    @Test fun v2DropsRemovedItemsAndResolvesUnsupportedOrUnknownDensitiesFromRegistry() {
        val store = Store()
        store.values["dashboard.v2"] = "lib,removed,lib|-study:COMPACT,removed:COMPACT,study:DETAILED,bus:COMPACT,academic:BAD"
        val hub = store.open()
        hub.assertShortcuts(listOf("lib"))
        val cards = hub.current.cards
        assertEquals(listOf("study", "bus", "academic", "volunteer", "mail", "parcel", "card", "bath"), cards.map { it.key })
        assertEquals(DashboardCard("study", "去哪自习", false, COMPACT), cards.first())
        assertEquals(DETAILED, cards[1].density)
        assertEquals(COMPACT, cards[2].density)
        assertTrue(cards.drop(3).dropLast(1).all { it.visible && it.density == DETAILED })
        assertFalse(cards.last().visible)
    }

    @Test fun shortcutsSharePinMembershipAndOrderingIncludingEmptyOnRestart() {
        val store = Store()
        store.values["dashboard.v1"] = "water|"
        val hub = store.open()
        hub.togglePin("water")
        hub.assertShortcuts(defaults.drop(1))
        hub.togglePin("ehall")
        hub.assertShortcuts(listOf("bus", "mail", "volunteer", "ehall"))
        hub.addShortcut("parcel")
        hub.removeShortcut("mail")
        hub.moveShortcut(3, 0)
        hub.assertShortcuts(listOf("parcel", "bus", "volunteer", "ehall"))
        hub.moveShortcut(1, 3)
        hub.assertShortcuts(listOf("parcel", "volunteer", "ehall", "bus"))
        hub.reorderShortcuts(listOf("ehall", "removed", "mail", "bus", "ehall"))
        hub.assertShortcuts(listOf("ehall", "bus", "parcel", "volunteer"))
        assertEquals(hub.current, store.open().current)
        for (service in hub.current.shortcuts) hub.removeShortcut(service.key)
        hub.assertShortcuts(emptyList())
        val reopened = store.open()
        reopened.assertShortcuts(emptyList())
        for (service in reopened.current.allServices) reopened.addShortcut(service.key)
        store.open().assertShortcuts(reopened.current.allServices.map { it.key })
    }

    @Test fun cardEditsPersistTogetherAndResetPreservesOnlyTheSearch() {
        val store = Store()
        val hub = store.open()
        val initial = hub.current
        hub.search("志愿")
        hub.removeShortcut("water")
        hub.toggleCard("bus")
        hub.setCardVisible("mail", false)
        hub.toggleCardDensity("academic")
        hub.setCardDensity("mail", COMPACT)
        hub.move("volunteer", -1)
        assertEquals("volunteer", hub.current.cards.first().key)
        hub.moveCard(2, 7)
        assertEquals("mail", hub.current.cards.last().key)
        hub.reorderCards(listOf("mail", "mail", "removed", "bus"))
        val cards = hub.current.cards
        assertEquals(listOf("mail", "bus", "volunteer", "academic", "study", "parcel", "card", "bath"), cards.map { it.key })
        assertEquals(DashboardCard("mail", "校园邮箱", false, COMPACT), cards.first())
        assertFalse(cards[1].visible)
        assertEquals(DETAILED, cards[3].density)
        val restored = store.open()
        assertEquals(cards, restored.current.cards)
        restored.assertShortcuts(defaults.drop(1))
        assertEquals("", restored.current.query)
        hub.resetDashboardPreferences()
        assertEquals("志愿", hub.current.query)
        assertEquals("volunteer", hub.current.groups.single().services.single().key)
        assertEquals(initial, store.open().current)
    }

    @Test fun invalidOrUnchangedActionsDoNotWrite() {
        val store = Store()
        val hub = store.open()
        val initial = hub.current
        hub.addShortcut("water")
        hub.addShortcut("removed")
        hub.removeShortcut("study")
        hub.togglePin("removed")
        hub.reorderShortcuts(emptyList())
        hub.reorderCards(listOf("removed"))
        hub.moveShortcut(-1, 1)
        hub.moveShortcut(0, defaults.size)
        hub.moveCard(-1, 0)
        hub.moveCard(0, cardKeys.size)
        hub.moveCard(1, 1)
        hub.move("academic", Int.MIN_VALUE)
        hub.move("removed", 1)
        hub.toggleCard("removed")
        hub.setCardVisible("removed", false)
        hub.setCardVisible("academic", true)
        for (key in listOf("removed", "bus", "parcel", "bath")) {
            hub.setCardDensity(key, COMPACT)
            hub.toggleCardDensity(key)
        }
        assertEquals(initial, hub.current)
        assertEquals(0, store.writes)
    }

    @Test fun readFailuresCannotOverwriteEitherVersionAndRecoverBeforeEditing() {
        for (key in listOf("dashboard.v1", "dashboard.v2")) {
            val store = Store()
            store.values[key] = "parcel|-card"
            store.unreadable = key
            val hub = store.open()
            assertTrue(hub.current.preferenceError)
            hub.search("控水")
            hub.addShortcut("study")
            assertTrue(hub.current.preferenceError)
            assertEquals(0, store.writes)
            store.unreadable = null
            hub.addShortcut("study")
            assertFalse(hub.current.preferenceError)
            assertEquals("控水", hub.current.query)
            assertFalse(hub.current.cards.first().visible)
            val original = if (key == "dashboard.v1") listOf("parcel") + defaults else listOf("parcel")
            store.open().assertShortcuts(original + "study")
        }
    }

    @Test fun onlyExplicitResetReplacesAnUnreadableRecord() {
        val store = Store()
        store.values["dashboard.v2"] = "truncated"
        val hub = store.open()
        assertTrue(hub.current.preferenceError)
        hub.togglePin("mail")
        assertEquals(0, store.writes)
        store.failWrite = true
        hub.resetDashboardPreferences()
        assertTrue(hub.current.preferenceError)
        assertEquals("truncated", store.values["dashboard.v2"])
        store.failWrite = false
        hub.resetDashboardPreferences()
        assertFalse(hub.current.preferenceError)
        store.open().assertShortcuts(defaults)
        hub.togglePin("mail")
        store.open().assertShortcuts(defaults - "mail")
    }

    @Test fun migrationAndEditWriteFailuresRetainLastGoodStateAndSurfaceErrors() {
        val store = Store()
        store.values["dashboard.v1"] = "lib|-mail"
        store.failWrite = true
        val hub = store.open()
        hub.assertShortcuts(listOf("lib") + defaults)
        assertTrue(hub.current.preferenceError)
        assertFalse(hub.current.cards.first().visible)
        assertNull(store.values["dashboard.v2"])
        store.failWrite = false
        hub.toggleCardDensity("mail")
        assertFalse(hub.current.preferenceError)
        val good = hub.current
        store.failWrite = true
        hub.resetDashboardPreferences()
        hub.removeShortcut("lib")
        hub.setCardVisible("mail", true)
        assertEquals(good.copy(preferenceError = true), hub.current)
        assertEquals(good, store.open().current)
        hub.search("邮件")
        assertTrue(hub.current.preferenceError)
        store.failWrite = false
        hub.removeShortcut("lib")
        assertFalse(hub.current.preferenceError)
        store.open().assertShortcuts(defaults)
    }
}
