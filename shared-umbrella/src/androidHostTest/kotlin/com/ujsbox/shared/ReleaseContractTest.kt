package com.ujsbox.shared

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.ujsbox.core.ble.*
import com.ujsbox.core.common.*
import com.ujsbox.core.network.*
import com.ujsbox.core.storage.*
import com.ujsbox.core.storage.db.UjsBoxCache
import com.ujsbox.feature.quzhi.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.Json
import kotlin.test.*

private const val PRIMARY = "https://config.example.org/feed.json"
private const val FLAGS = """{"modules":[{"key":"bus","active":false}]}"""
private const val RELEASE_JSON = """{"latestVersion":"0.5.1","publishedAt":"2026-12-28","releaseNotes":"fix","githubReleaseUrl":"https://github.com/tlwsy/ujs-box/releases"}"""

private class Source : RemoteConfigDataSource {
    val calls = mutableListOf<String>()
    var responses = mapOf(PRIMARY to RELEASE_JSON)
    var validator: Pair<String?, String?>? = null
    var unavailable = false
    override suspend fun fetch(sourceUrls: List<String>, previousSourceUrl: String?, etag: String?): RemoteConfigFetchResult {
        validator = previousSourceUrl to etag
        if (unavailable) error("offline")
        for (url in sourceUrls) {
            calls += url
            val raw = responses[url] ?: continue
            return if (raw == "304") RemoteConfigFetchResult.NotModified
            else RemoteConfigFetchResult.Updated(raw, url, "revision")
        }
        return RemoteConfigFetchResult.Failed(DomainError.NetworkUnavailable)
    }
}

private fun database() = NamespacedCacheStore(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { UjsBoxCache.Schema.create(it) })

class ReleaseContractTest {
    @Test fun bundledDocumentsAndNoticesAreComplete() {
        val catalog = AppContentCatalog
        assertEquals("UJS Box", catalog.about.name)
        assertEquals("@tlwsy", catalog.about.developer)
        for (doc in listOf(catalog.privacyPolicy, catalog.termsOfService, catalog.openSourceLicenses)) {
            assertTrue(doc.sections.size >= 3)
            assertTrue(doc.sections.all { it.title.isNotBlank() && it.paragraphs.all(String::isNotBlank) })
        }
        val licenses = catalog.openSourceLicenses.sections.joinToString()
        listOf("GPL-3.0-only", "Alipay SDK Linking Exception", "Apple App Store Distribution Exception").forEach {
            assertContains(licenses, it)
        }
        val libraries = catalog.libraries
        assertTrue(libraries.all { it.license.isNotBlank() && it.vendor.isNotBlank() && it.url.startsWith("https://") })
        assertEquals(libraries.size, libraries.distinctBy { it.name }.size)
        assertEquals(2, libraries.count { it.name.startsWith("Alipay", true) })
        assertFalse(libraries.any { it.name.contains("junit", true) })
    }

    @Test fun lastValidFlagsSurviveRestartNotModifiedAndBadResponses() = runBlocking {
        val db = database()
        val source = Source()
        val raw = RAW_CONFIG_ROOT + "remote-config.json"
        val config = RemoteConfigEndpointConfig(PRIMARY)
        val store = RemoteConfigStore()
        try {
            source.responses = mapOf(raw to FLAGS)
            RemoteConfigSyncCoordinator(db, store, source, config).refresh()
            assertEquals(listOf(PRIMARY, raw), source.calls)
            val restored = RemoteConfigStore()
            val sync = RemoteConfigSyncCoordinator(db, restored, source, config)
            assertIs<ModuleAvailability.Maintenance>(restored.availabilityFor(ModuleId.BUS).value)
            val cached = assertNotNull(db.read(StorageNamespace.REMOTE_CONFIG, "flags.v1"))
            for (response in listOf("304", "bad", """{"modules":[{"key":"invalid","active":true}]}""")) {
                source.responses = mapOf(raw to response)
                sync.refresh()
                assertEquals(raw to "revision", source.validator)
                assertEquals(cached, db.read(StorageNamespace.REMOTE_CONFIG, "flags.v1"))
                assertEquals(store.snapshot.value, restored.snapshot.value)
            }
            source.unavailable = true
            sync.refresh()
            assertEquals(store.snapshot.value, restored.snapshot.value)
        } finally { db.close() }
    }

    @Test fun versionPrecedenceAndInvalidSyntax() {
        val versions = listOf("0.5.0-alpha", "0.5.0-alpha.2", "0.5.0-alpha.10", "0.5.0-beta", "v0.5.0",
            "0.5.1", "0.6.0", "1.0.0", "100000000000000000000.0.0")
        versions.zipWithNext().forEach { (a, b) ->
            assertTrue(compareVersions(a, b) < 0)
            assertTrue(compareVersions(b, a) > 0)
        }
        assertEquals(0, compareVersions("v0.5.0+1", "0.5.0+2"))
        listOf("01.2.3", "1.2", "v1.2.3-", "1.2.3-a..b", "1.2.3-01", " 1.2.3").forEach {
            assertFailsWith<IllegalArgumentException> { compareVersions(it, "0.5.0") }
        }
    }

    @Test fun publicFeedFallsBackAfterUnsafeLinks() = runBlocking {
        val api = "https://api.github.com/repos/tlwsy/ujs-box/releases/latest"
        val raw = RAW_CONFIG_ROOT + "release-manifest.json"
        val source = Source()
        source.responses = mapOf(
            PRIMARY to RELEASE_JSON.replace("https:", "http:"),
            raw to "invalid",
            api to """{"tag_name":"v0.6.0","published_at":"2026-12-28","html_url":"https://example.org/",
                "assets":[{"name":"app.apk","browser_download_url":"https://example.org/app.apk"}]}""",
        )
        val feed = AppReleaseFeed(source, PRIMARY)
        val result = assertNotNull(feed.latest())
        assertEquals("0.6.0", result.version)
        assertEquals("https://example.org/app.apk", result.androidDownloadUrl)
        assertEquals(listOf(PRIMARY, raw, api), source.calls)
        val badLinks = listOf("http://bad.test", "https:///missing", "https://user@bad.test", "javascript:noop")
        for (key in listOf("androidDownloadUrl", "iosDownloadUrl", "sha256SummaryUrl", "giteeReleaseUrl")) {
            for (bad in badLinks) {
                assertFails { feed.decode(RELEASE_JSON.dropLast(1) + ""","$key":"$bad"}""") }
            }
        }
    }

    @Test fun throttleAndIgnoreSurviveProcessDeathAndManualFailureIsVisible() {
        val db = database()
        val source = Source()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        fun model() = AppUpdateViewModel(db, AppReleaseFeed(source, PRIMARY), scope)
        try {
            val first = model()
            first.checkOnLaunchIfDue("0.5.0", 0)
            val available = assertIs<AppUpdateStatus.UpdateAvailable>(first.state.value.status)
            assertEquals("0.5.1", available.releaseInfo.version)
            assertTrue(first.state.value.hasUnreadUpdateBadge)
            first.ignoreVersion(available.releaseInfo.version)
            assertFalse(first.state.value.hasUnreadUpdateBadge)
            val next = model()
            next.checkOnLaunchIfDue("0.5.0", 86_399_999)
            assertEquals(1, source.calls.size)
            assertEquals("0.5.1", next.state.value.ignoredVersion)
            assertFalse(next.state.value.hasUnreadUpdateBadge)
            source.responses = mapOf(PRIMARY to RELEASE_JSON.replace("0.5.1", "0.5.2"))
            next.checkOnLaunchIfDue("0.5.0", 86_400_000)
            assertEquals(2, source.calls.size)
            assertTrue(next.state.value.hasUnreadUpdateBadge)
            next.clearIgnoredVersion()
            assertNull(model().state.value.ignoredVersion)
            next.checkManually("0.5.2", 86_400_001)
            assertIs<AppUpdateStatus.UpToDate>(next.state.value.status)
            source.unavailable = true
            next.checkOnLaunchIfDue("0.5.2", 172_800_001)
            assertIs<AppUpdateStatus.UpToDate>(next.state.value.status)
            next.checkManually("0.5.2", 172_800_002)
            assertIs<AppUpdateStatus.Failed>(next.state.value.status)
            assertFalse(next.state.value.hasUnreadUpdateBadge)
        } finally { scope.cancel(); db.close() }
    }
}

class AppDataWipeTest {
    private val signals = object : PlatformNetworkSignalProvider {
        override fun currentSignal() = NetworkSignal(false, false, false)
    }

    private fun app(cache: NamespacedCacheStore, secure: SecureStorage) =
        AppContainer(PlatformDependencies(cache, secure, signals, StubBleClient(BleState.Unsupported), OfflineWaterGateway))

    @Test fun activeUnknownAndPendingSettlementRecordsPreventAllDeletion() = runBlocking {
        val orders = WaterPhase.entries.filterNot { it == WaterPhase.SETTLED }.map {
            Json.encodeToString(WaterSessionSnapshot("order", "meter", WaterChannel.CLOUD_4G, it, WaterStopTrigger.UNKNOWN, 1, 0))
        }
        for (record in orders + listOf("bad-json", "null")) {
            val db = database()
            val secure = InMemorySecureStorage()
            db.write(StorageNamespace.QUZHI, "water-session", record)
            if (record == "null") db.write(StorageNamespace.QUZHI, "pending-settlement", "pending")
            secure.write(StorageNamespace.PANGGUAI, "marker", "keep")
            db.write(StorageNamespace.BUS, "marker", "keep")
            val container = app(db, secure)
            try {
                assertTrue(container.hasUnsettledWaterSession())
                val blocked = assertIs<AppDataWipeResult.BlockedByUnsettledWater>(container.wipeAllLocalData())
                if (record in orders) assertEquals("order", blocked.orderId)
                assertIs<AppSignOutResult.BlockedByUnsettledWater>(container.accountManagement.signOut(AppAccountService.QUZHI))
                assertEquals("keep", secure.read(StorageNamespace.PANGGUAI, "marker"))
                assertEquals("keep", db.read(StorageNamespace.BUS, "marker"))
                assertNotNull(db.read(StorageNamespace.QUZHI, "water-session"))
            } finally { container.close() }
        }
    }

    @Test fun secureStorageFailureNeverReportsSuccess() = runBlocking<Unit> {
        val db = database()
        val faulty = object : SecureStorage by InMemorySecureStorage() {
            override suspend fun clear(namespace: StorageNamespace) {
                if (namespace == StorageNamespace.BUS) error("Storage failure")
            }
        }
        val app = app(db, faulty)
        try {
            assertIs<AppDataWipeResult.Failed>(app.wipeAllLocalData())
        } finally { app.close() }
    }

    @Test fun idleWipeClearsEveryNamespaceAndResetsOverrides() = runBlocking {
        val db = database()
        val secure = InMemorySecureStorage()
        val app = app(db, secure)
        try {
            StorageNamespace.entries.forEach {
                db.write(it, "marker", "present")
                secure.write(it, "marker", "present")
            }
            app.remoteConfigStore.applyJson(FLAGS)
            app.remoteConfigStore.setModuleAvailabilityOverride(ModuleId.BATH,
                ModuleAvailability.Maintenance(MaintenanceNotice("notice", "", null)))
            app.diagnosticLogStore.record("test", "sample")
            app.campusAuthRepository.saveAutoLoginCredentials("fixture", "fixture-secret", true, false)
            assertTrue(app.campusAuthRepository.autoLoginStatus.value.hasSavedCredentials)
            assertFalse(app.hasUnsettledWaterSession())
            val result = assertIs<AppDataWipeResult.Success>(app.wipeAllLocalData())
            assertFalse(app.campusAuthRepository.autoLoginStatus.value.hasSavedCredentials)
            assertNull(secure.read(StorageNamespace.SCHOOL_AUTH, "autoLoginCredentials"))
            assertNull(secure.read(StorageNamespace.SCHOOL_AUTH, "autoLoginPromptDismissed"))
            assertEquals(StorageNamespace.entries.toList(), result.clearedNamespaces)
            StorageNamespace.entries.forEach {
                assertNull(db.read(it, "marker"))
                assertNull(secure.read(it, "marker"))
            }
            assertEquals(BundledDefaultConfig.snapshot, app.remoteConfigStore.snapshot.value)
            assertTrue(app.diagnosticLogStore.entries.value.isEmpty())
        } finally { app.close() }
    }
}
