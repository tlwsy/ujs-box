package com.ujsbox.shared

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.ujsbox.core.ble.*
import com.ujsbox.core.common.*
import com.ujsbox.core.network.*
import com.ujsbox.core.storage.*
import com.ujsbox.core.storage.db.UjsBoxCache
import com.ujsbox.feature.parcel.ParcelModuleEntry
import com.ujsbox.feature.quzhi.*
import com.ujsbox.schoolauth.*
import io.ktor.http.*
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class ContainerSmokeTest {
    @Test fun parcelNamespaceDoesNotOverlapPortalOrCampusAuth() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        UjsBoxCache.Schema.create(driver)
        val cache = NamespacedCacheStore(driver)
        try {
            for (namespace in listOf(StorageNamespace.PORTAL, StorageNamespace.SCHOOL_AUTH, StorageNamespace.PARCEL)) {
                cache.write(namespace, "parcels.v1", namespace.name)
            }
            cache.clear(StorageNamespace.PARCEL)
            assertNull(cache.read(StorageNamespace.PARCEL, "parcels.v1"))
            assertEquals("PORTAL", cache.read(StorageNamespace.PORTAL, "parcels.v1"))
            assertEquals("SCHOOL_AUTH", cache.read(StorageNamespace.SCHOOL_AUTH, "parcels.v1"))
        } finally { cache.close() }
    }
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
            val parcel = assertIs<ParcelModuleEntry>(container.moduleEntries.single { it.id == ModuleId.PARCEL })
            assertNull(container.remoteConfigStore.applyJson("""{"modules":[{"key":"parcel","active":false}]}"""))
            assertIs<ModuleAvailability.Maintenance>(parcel.availability.value)
            assertEquals(NetworkNamespace.entries.size, container.httpClientIdentityMap().values.toSet().size)
            val url = Url("https://example.invalid/")
            val auth = container.clients.getValue(NetworkNamespace.SCHOOL_AUTH)
            auth.cookies.addCookie(url, Cookie("isolation", "test"))
            assertTrue(auth.cookies.get(url).isNotEmpty())
            for (other in container.clients.values.filter { it !== auth }) {
                assertNotSame(auth.client, other.client)
                assertNotSame(auth.cookies, other.cookies)
                assertTrue(other.cookies.get(url).isEmpty())
            }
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
