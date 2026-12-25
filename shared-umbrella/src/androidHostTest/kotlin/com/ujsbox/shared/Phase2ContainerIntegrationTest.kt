package com.ujsbox.shared

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.ujsbox.core.ble.BleState
import com.ujsbox.core.ble.StubBleClient
import com.ujsbox.core.network.NetworkNamespace
import com.ujsbox.core.network.NetworkSignal
import com.ujsbox.core.network.PlatformNetworkSignalProvider
import com.ujsbox.core.storage.InMemorySecureStorage
import com.ujsbox.core.storage.NamespacedCacheStore
import com.ujsbox.core.storage.StorageNamespace
import com.ujsbox.core.storage.db.UjsBoxCache
import com.ujsbox.feature.quzhi.OfflineWaterGateway
import com.ujsbox.schoolauth.CampusAuthSessionState
import com.ujsbox.schoolauth.CampusAuthUiEvent
import com.ujsbox.schoolauth.CampusAuthUiState
import com.ujsbox.schoolauth.CampusFeatureCookies
import com.ujsbox.schoolauth.CampusNetworkMode
import io.ktor.client.plugins.HttpRedirect
import io.ktor.client.plugins.pluginOrNull
import io.ktor.http.Cookie
import io.ktor.http.Url
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Phase2ContainerIntegrationTest {
    @Test
    fun appContainerWiresAuthViewModelAndSignOutOnlyClearsSchoolAuthNamespace() = runBlocking {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        UjsBoxCache.Schema.create(driver)
        val secureStorage = InMemorySecureStorage()
        val signals = object : PlatformNetworkSignalProvider {
            override fun currentSignal() = NetworkSignal(
                hasActiveVpnTransport = false,
                hasSystemProxy = false,
                isMetered = false,
            )
        }
        val container = AppContainer(
            PlatformDependencies(
                NamespacedCacheStore(driver),
                secureStorage,
                signals,
                StubBleClient(BleState.Unsupported),
                OfflineWaterGateway,
            )
        )
        try {
            val viewModel = container.makeCampusAuthViewModel()
            assertIs<CampusAuthUiState.SignedOut>(viewModel.state.value)

            val casUrl = Url("https://pass.ujs.edu.cn/cas/login")
            val schoolCookies = container.clients.getValue(NetworkNamespace.SCHOOL_AUTH).cookies
            for (namespace in listOf(NetworkNamespace.ACADEMIC, NetworkNamespace.PORTAL)) {
                val feature = container.clients.getValue(namespace)
                assertIs<CampusFeatureCookies>(feature.cookies)
                assertNull(feature.client.pluginOrNull(HttpRedirect))
            }
            schoolCookies.addCookie(
                casUrl,
                Cookie(
                    name = "CASTGC",
                    value = "synthetic-tgc",
                    maxAge = 3600,
                    path = "/cas",
                    secure = true,
                ),
            )
            secureStorage.write(StorageNamespace.SCHOOL_AUTH, "savedStudentId", "20260001")
            secureStorage.write(StorageNamespace.SCHOOL_AUTH, "sessionStudentId", "20260001")
            secureStorage.write(StorageNamespace.QUZHI, "quzhi_token", "retain-quzhi")
            secureStorage.write(StorageNamespace.BUS, "bus_token", "retain-bus")

            assertEquals("20260001", container.campusAuthRepository.savedStudentId())
            assertTrue(schoolCookies.get(casUrl).isNotEmpty())

            viewModel.onEvent(CampusAuthUiEvent.SelectNetworkMode(CampusNetworkMode.WEBVPN))
            withTimeout(5000) {
                viewModel.state.first { it is CampusAuthUiState.SignedOut && it.networkMode == CampusNetworkMode.WEBVPN }
            }

            container.campusAuthRepository.signOut()

            assertEquals(CampusAuthSessionState.SignedOut, container.campusAuthRepository.state.value)
            assertEquals("", container.campusAuthRepository.savedStudentId())
            assertNull(secureStorage.read(StorageNamespace.SCHOOL_AUTH, "savedStudentId"))
            assertNull(secureStorage.read(StorageNamespace.SCHOOL_AUTH, "sessionStudentId"))
            assertNull(secureStorage.read(StorageNamespace.SCHOOL_AUTH, "http_cookies"))
            assertTrue(schoolCookies.get(casUrl).isEmpty())

            assertEquals("retain-quzhi", secureStorage.read(StorageNamespace.QUZHI, "quzhi_token"))
            assertEquals("retain-bus", secureStorage.read(StorageNamespace.BUS, "bus_token"))
        } finally {
            container.close()
        }
    }
}
