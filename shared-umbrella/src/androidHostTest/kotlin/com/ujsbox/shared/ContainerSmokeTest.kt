package com.ujsbox.shared

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.ujsbox.core.ble.*
import com.ujsbox.core.common.*
import com.ujsbox.core.network.*
import com.ujsbox.core.storage.*
import com.ujsbox.core.storage.db.UjsBoxCache
import com.ujsbox.feature.quzhi.*
import com.ujsbox.schoolauth.*
import io.ktor.http.*
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class ContainerSmokeTest {
    @Test fun dashboardPreferencesSurviveViewModelRecreationAndDoNotClearOtherModules() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        UjsBoxCache.Schema.create(driver)
        val cache = NamespacedCacheStore(driver)
        try {
            val hub = com.ujsbox.feature.portal.CampusHubViewModel(cache)
            cache.write(StorageNamespace.ACADEMIC, "dashboard.v1", "unrelated")
            hub.togglePin("ehall")
            hub.togglePin("mail")
            hub.togglePin("unknown")
            hub.toggleCard("bus")
            hub.move("volunteer", -1)
            hub.search("志愿")
            assertEquals("volunteer", hub.state.value.groups.single().services.single().key)
            val restored = com.ujsbox.feature.portal.CampusHubViewModel(cache).state.value
            assertEquals(listOf("ehall", "mail"), restored.pinned.map { it.key })
            assertEquals("volunteer", restored.cards.first().key)
            assertFalse(restored.cards.single { it.key == "bus" }.visible)
            assertTrue(restored.query.isEmpty())
            assertEquals("unrelated", cache.read(StorageNamespace.ACADEMIC, "dashboard.v1"))
        } finally { cache.close() }
    }
    @Test fun clientsAndCookiesAreIsolated() = runBlocking {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        UjsBoxCache.Schema.create(driver)
        val signals = object : PlatformNetworkSignalProvider { override fun currentSignal() = NetworkSignal(false, false, false) }
        val container = AppContainer(PlatformDependencies(NamespacedCacheStore(driver), InMemorySecureStorage(), signals,
            StubBleClient(BleState.Unsupported), OfflineWaterGateway))
        try {
            assertEquals(ModuleId.entries.toSet(), container.moduleEntries.map { it.id }.toSet())
            assertEquals(NetworkNamespace.entries.size, container.httpClientIdentityMap().values.toSet().size)
            val url = Url("https://example.invalid/")
            val auth = container.clients.getValue(NetworkNamespace.SCHOOL_AUTH)
            val card = container.clients.getValue(NetworkNamespace.CARD)
            assertIs<CampusFeatureCookies>(card.cookies)
            assertEquals(ModuleCategory.SCHOOL, container.moduleEntries.single { it.id == ModuleId.CARD }.id.category)
            container.clients.values.filter { it !== card }.forEach {
                assertNotSame(it.client, card.client)
                assertNotSame(it.cookies, card.cookies)
            }
            auth.cookies.addCookie(url, Cookie("isolation", "test"))
            assertTrue(auth.cookies.get(url).isNotEmpty())
            for (other in container.clients.values.filter { it !== auth }) {
                assertNotSame(auth.client, other.client)
                assertNotSame(auth.cookies, other.cookies)
                assertTrue(other.cookies.get(url).isEmpty())
            }
        } finally { container.close() }
    }
    @Test fun signOutRemovesCardSecretsWithoutAnActiveCardScreen() = runBlocking {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        UjsBoxCache.Schema.create(driver)
        val cache = NamespacedCacheStore(driver)
        val secure = InMemorySecureStorage()
        secure.write(StorageNamespace.SCHOOL_AUTH, "privateCacheScope", "scope-a")
        secure.write(StorageNamespace.CARD, "bearer.v1", "scope-a\nfixture-value")
        secure.write(StorageNamespace.MAIL, "marker", "retained")
        cache.write(StorageNamespace.CARD, "owner.v1", "scope-a")
        val signals = object : PlatformNetworkSignalProvider { override fun currentSignal() = NetworkSignal(false, false, false) }
        val container = AppContainer(PlatformDependencies(cache, secure, signals, StubBleClient(BleState.Unsupported), OfflineWaterGateway))
        try {
            container.campusAuthRepository.signOut()
            kotlinx.coroutines.withTimeout(5000) {
                while (secure.read(StorageNamespace.CARD, "bearer.v1") != null ||
                    cache.read(StorageNamespace.CARD, "owner.v1") != null) kotlinx.coroutines.delay(10)
            }
            assertEquals("retained", secure.read(StorageNamespace.MAIL, "marker"))
        } finally { container.close() }
    }

    @Test fun weakVpnSignalNeverOverridesReachableCampus() {
        val probe = VpnConflictProbe()
        val vpn = NetworkSignal(true, true, false)
        assertEquals(VpnConflictVerdict.CLEAR, probe.assess(CampusReachabilityResult.REACHABLE, vpn, false))
        assertEquals(VpnConflictVerdict.INCONCLUSIVE, probe.assess(CampusReachabilityResult.INCONCLUSIVE, vpn, false))
        assertEquals(VpnConflictVerdict.IGNORED, probe.assess(CampusReachabilityResult.UNREACHABLE, vpn, true))
    }
}
