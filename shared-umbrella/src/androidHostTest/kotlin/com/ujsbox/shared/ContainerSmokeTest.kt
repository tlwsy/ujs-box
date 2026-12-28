package com.ujsbox.shared

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.ujsbox.core.ble.*
import com.ujsbox.core.common.*
import com.ujsbox.core.network.*
import com.ujsbox.core.storage.*
import com.ujsbox.core.storage.db.UjsBoxCache
import com.ujsbox.feature.academic.EmptyClassroomUiEvent
import com.ujsbox.feature.academic.EmptyClassroomUiState
import com.ujsbox.feature.library.LibraryUiEvent
import com.ujsbox.feature.library.LibraryUiState
import com.ujsbox.feature.parcel.ParcelModuleEntry
import com.ujsbox.feature.feedback.*
import com.ujsbox.feature.portal.CampusHubViewModel
import com.ujsbox.feature.portal.DashboardCardDensity
import io.ktor.client.plugins.HttpRedirect
import io.ktor.client.plugins.cookies.ConstantCookiesStorage
import io.ktor.client.plugins.pluginOrNull
import com.ujsbox.feature.quzhi.*
import com.ujsbox.schoolauth.*
import io.ktor.http.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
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
            cache.write(StorageNamespace.ACADEMIC, "dashboard.v1", "unrelated")
            val otherNamespaces = StorageNamespace.entries.filterNot { it == StorageNamespace.PORTAL }
            for (namespace in otherNamespaces) cache.write(namespace, "dashboard.v2", namespace.name)
            val hub = CampusHubViewModel(cache)
            hub.togglePin("ehall")
            hub.togglePin("mail")
            hub.togglePin("unknown")
            hub.toggleCard("bus")
            hub.setCardDensity("academic", DashboardCardDensity.DETAILED)
            hub.toggleCardDensity("volunteer")
            hub.move("volunteer", -1)
            hub.search("志愿")
            assertEquals("volunteer", hub.state.value.groups.single().services.single().key)
            assertNotNull(cache.read(StorageNamespace.PORTAL, "dashboard.v2"))
            assertNull(cache.read(StorageNamespace.PORTAL, "dashboard.v1"))
            val restored = CampusHubViewModel(cache).state.value
            assertFalse(restored.preferenceError)
            assertEquals(listOf("water", "bus", "volunteer", "ehall"), restored.pinned.map { it.key })
            assertEquals(restored.pinned, restored.shortcuts)
            assertEquals("volunteer", restored.cards.first().key)
            assertEquals(DashboardCardDensity.COMPACT, restored.cards.first().density)
            assertEquals(DashboardCardDensity.DETAILED, restored.cards.single { it.key == "academic" }.density)
            assertFalse(restored.cards.single { it.key == "bus" }.visible)
            assertTrue(restored.query.isEmpty())
            assertEquals("unrelated", cache.read(StorageNamespace.ACADEMIC, "dashboard.v1"))
            for (namespace in otherNamespaces) assertEquals(namespace.name, cache.read(namespace, "dashboard.v2"))
        } finally { cache.close() }
    }
    @Test fun clientsAndCookiesAreIsolated() = runBlocking {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        UjsBoxCache.Schema.create(driver)
        val signals = object : PlatformNetworkSignalProvider { override fun currentSignal() = NetworkSignal(false, false, false) }
        val container = AppContainer(PlatformDependencies(NamespacedCacheStore(driver), InMemorySecureStorage(), signals,
            StubBleClient(BleState.Unsupported), OfflineWaterGateway))
        try {
            val classrooms = container.makeEmptyClassroomViewModel()
            assertIs<EmptyClassroomUiState.Loading>(classrooms.state.value)
            classrooms.onEvent(EmptyClassroomUiEvent.LoadInitial)
            val signedOut = withTimeout(5000) { classrooms.state.first { it is EmptyClassroomUiState.Error } }
            assertIs<DomainError.AuthExpired>((signedOut as EmptyClassroomUiState.Error).error)
            assertFalse(classrooms.headline.value.available)
            assertEquals(ModuleId.entries.toSet(), container.moduleEntries.map { it.id }.toSet())
            val feedback = container.makeFeedbackViewModel()
            assertIs<ConstantCookiesStorage>(container.clients.getValue(NetworkNamespace.FEEDBACK).cookies)
            assertSame(container.feedbackReplyMonitor.state, feedback.summaryState)
            assertFalse(feedback.relaySettings.value.relayConfigured)
            withTimeout(5000) { feedback.listState.first { it is FeedbackListUiState.Empty } }
            feedback.onEvent(FeedbackUiEvent.SetTitle("反馈标题"))
            feedback.onEvent(FeedbackUiEvent.SetDescription("反馈正文"))
            feedback.onEvent(FeedbackUiEvent.SetDeviceInfo(FeedbackDeviceInfo("1.0", "Android", "Model")))
            feedback.onEvent(FeedbackUiEvent.Submit)
            val localId = withTimeout(5000) { feedback.composerState.first { it.lastEnqueuedLocalId != null } }.lastEnqueuedLocalId!!
            feedback.onEvent(FeedbackUiEvent.OpenDetail(localId))
            feedback.onEvent(FeedbackUiEvent.SetFollowUpText("补充信息"))
            feedback.onEvent(FeedbackUiEvent.SendFollowUpComment)
            val offlineTicket = withTimeout(5000) { feedback.detailState.first { it?.ticket?.pendingComments?.size == 1 } }!!.ticket!!
            assertEquals(FeedbackOutboxState.PENDING, offlineTicket.outboxState)
            assertEquals("Model", offlineTicket.deviceInfo?.deviceModel)
            assertFalse(withTimeout(5000) { feedback.summaryState.first { it.pendingOutboxCount == 2 } }.shouldRunBackgroundChecks)
            assertNull(container.remoteConfigStore.applyJson("""{"modules":[{"key":"feedback","active":false}]}"""))
            withTimeout(5000) { feedback.listState.first { it is FeedbackListUiState.Maintenance } }
            assertEquals(FeedbackError.MAINTENANCE, container.feedbackReplyMonitor.checkAndSync(FeedbackSyncSource.MANUAL).error)
            assertNull(container.remoteConfigStore.applyJson("""{"modules":[]}"""))
            val parcel = assertIs<ParcelModuleEntry>(container.moduleEntries.single { it.id == ModuleId.PARCEL })
            assertNull(container.remoteConfigStore.applyJson("""{"modules":[{"key":"parcel","active":false}]}"""))
            assertIs<ModuleAvailability.Maintenance>(parcel.availability.value)
            assertNull(container.remoteConfigStore.applyJson("""{"modules":[{"key":"parcel","active":true}]}"""))
            assertEquals(ModuleAvailability.Active, parcel.availability.value)
            assertEquals(NetworkNamespace.entries.size, container.httpClientIdentityMap().values.toSet().size)
            assertEquals(NetworkNamespace.entries.size, container.clients.values.map { it.cookies }.toSet().size)
            for ((namespace, isolated) in container.clients) {
                assertEquals(namespace, isolated.namespace)
                assertNull(isolated.client.pluginOrNull(HttpRedirect), namespace.name)
            }
            for (namespace in listOf(NetworkNamespace.QUZHI, NetworkNamespace.PANGGUAI, NetworkNamespace.BUS)) {
                assertIs<ConstantCookiesStorage>(container.clients.getValue(namespace).cookies)
            }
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
            val library = container.clients.getValue(NetworkNamespace.LIBRARY)
            val logistics = container.clients.getValue(NetworkNamespace.QUZHI_LOGISTICS)
            val campus = container.clients.getValue(NetworkNamespace.QUZHI)
            assertNotSame(campus, logistics)
            assertNotSame(campus.client, logistics.client)
            assertNotSame(campus.cookies, logistics.cookies)
            assertIs<ConstantCookiesStorage>(logistics.cookies)
            logistics.cookies.addCookie(url, Cookie("ignored", "fixture"))
            assertTrue(logistics.cookies.get(url).isEmpty())
            assertIs<BathModuleEntry>(container.moduleEntries.single { it.id == ModuleId.BATH })
            val bath = container.makeBathViewModel()
            bath.onEvent(BathUiEvent.LoadInitial)
            withTimeout(5000) { bath.state.first { it is BathUiState.Empty } }
            assertNull(container.remoteConfigStore.applyJson("""{"modules":[{"key":"bath","active":false}]}"""))
            withTimeout(5000) { bath.state.first { it is BathUiState.Maintenance } }
            assertTrue(container.moduleEntries.single { it.id == ModuleId.QUZHI }.availability.value == ModuleAvailability.Active)
            assertNull(container.remoteConfigStore.applyJson("""{"modules":[]}"""))
            withTimeout(5000) { bath.state.first { it is BathUiState.Empty } }
            assertIs<ConstantCookiesStorage>(library.cookies)
            library.cookies.addCookie(url, Cookie("ignored", "fixture"))
            assertTrue(library.cookies.get(url).isEmpty())
            val entry = container.moduleEntries.single { it.id == ModuleId.LIBRARY }
            assertEquals(ModuleCategory.THIRD_PARTY, entry.id.category)
            val model = container.makeLibraryViewModel()
            model.onEvent(LibraryUiEvent.LoadInitial)
            withTimeout(5000) { model.state.first { it is LibraryUiState.AuthRequired } }
            assertTrue(model.headline.value.needsAuth)
            val notice = MaintenanceNotice("维护", "测试", null)
            container.remoteConfigStore.setModuleAvailabilityOverride(ModuleId.LIBRARY, ModuleAvailability.Maintenance(notice))
            withTimeout(5000) { model.state.first { it == LibraryUiState.Maintenance(notice) } }
            assertTrue(model.headline.value.isMaintenance)
            assertTrue(container.moduleEntries.filter { it != entry }.all { it.availability.value == ModuleAvailability.Active })
            container.remoteConfigStore.setModuleAvailabilityOverride(ModuleId.LIBRARY, null)
            withTimeout(5000) { model.state.first { it is LibraryUiState.AuthRequired } }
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

    @Test fun clearNonEssentialCachesPreservesCredentialsAndWaterSession() = runBlocking {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        UjsBoxCache.Schema.create(driver)
        val cache = NamespacedCacheStore(driver)
        val secure = InMemorySecureStorage()
        secure.write(StorageNamespace.SCHOOL_AUTH, "token", "keep-secret")
        cache.write(StorageNamespace.BUS, "catalog", "bus-cache")
        cache.write(StorageNamespace.REMOTE_CONFIG, "etag", "rc-cache")
        cache.write(StorageNamespace.QUZHI, "water-session", "unsettled-order")
        cache.write(StorageNamespace.ACADEMIC, "overlay", "user-timetable")
        cache.write(StorageNamespace.PORTAL, "dashboard.v2", "user-layout")
        val signals = object : PlatformNetworkSignalProvider { override fun currentSignal() = NetworkSignal(false, false, false) }
        val container = AppContainer(PlatformDependencies(cache, secure, signals, StubBleClient(BleState.Unsupported), OfflineWaterGateway))
        try {
            container.diagnosticLogStore.record("TEST", "sample")
            assertTrue(container.diagnosticLogStore.entries.value.isNotEmpty())
            container.clearNonEssentialCaches()
            assertNull(cache.read(StorageNamespace.BUS, "catalog"))
            assertNull(cache.read(StorageNamespace.REMOTE_CONFIG, "etag"))
            assertTrue(container.diagnosticLogStore.entries.value.isEmpty())
            assertEquals("keep-secret", secure.read(StorageNamespace.SCHOOL_AUTH, "token"))
            assertEquals("unsettled-order", cache.read(StorageNamespace.QUZHI, "water-session"))
            assertEquals("user-timetable", cache.read(StorageNamespace.ACADEMIC, "overlay"))
            assertEquals("user-layout", cache.read(StorageNamespace.PORTAL, "dashboard.v2"))

            val uxVm = container.makeAppUxPreferencesViewModel()
            uxVm.setDndEnabled(true)
            uxVm.setDndWindow(22, 6)
            val snapshot = container.readAppUxPreferences()
            assertTrue(snapshot.dndEnabled)
            assertTrue(snapshot.isQuietHour(23))
            assertFalse(snapshot.isQuietHour(6))
        } finally { container.close() }
    }
}
