package com.ujsbox.feature.pangguai

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.ujsbox.core.common.DomainError
import com.ujsbox.core.network.IsolatedHttpClient
import com.ujsbox.core.network.NetworkNamespace
import com.ujsbox.core.storage.InMemorySecureStorage
import com.ujsbox.core.storage.NamespacedCacheStore
import com.ujsbox.core.storage.StorageNamespace
import com.ujsbox.core.storage.db.UjsBoxCache
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.cookies.ConstantCookiesStorage
import io.ktor.http.HttpStatusCode
import io.ktor.http.parseQueryString
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class PangguaiDeviceFlowTest {
    private val uuid = "abc12345-6789-4abc-8def-0123456789ab"
    private val shortQr = "https://h5.qiekj.com/skip?NQT=$uuid"
    private val longQr = "https://h5.qiekj.com/skip?Company=test&CommunicateType=1&Ver=1&NQT=$uuid"
    private val goodsQr = "https://h5.qiekj.com/scan?goodsId=2345"
    private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { UjsBoxCache.Schema.create(it) }
    private val cache = NamespacedCacheStore(driver)
    private val secure = InMemorySecureStorage()
    private var latestUsed = "[]"
    private var detail = """{"goodsId":"2345"}"""
    private var detailEnvelope: String? = null
    private var detailStatus = HttpStatusCode.OK
    private val engine = MockEngine { request ->
        val body = request.body.toByteArray().decodeToString()
        assertFalse(body.contains(uuid, ignoreCase = true))
        when (request.url.encodedPath) {
            "/user/reg" -> respond("""{"code":0,"data":{"token":"fixture-session"}}""")
            "/user/balance" -> respond("""{"code":0,"data":{"tokenCoin":250}}""")
            "/goods/latestUsed" -> respond("""{"code":0,"data":$latestUsed}""")
            "/goods/normal/details" -> {
                assertEquals("2345", parseQueryString(body)["goodsId"])
                respond(detailEnvelope ?: """{"code":0,"data":$detail}""", detailStatus)
            }
            else -> fail("Unexpected route: ${request.url.encodedPath}")
        }
    }
    private val http = HttpClient(engine)
    private val api = QiekjApiClient(IsolatedHttpClient(NetworkNamespace.PANGGUAI, http, ConstantCookiesStorage()), null)
    private var repo = PangguaiRepository(api, secure, cache)
    private val devices get() = assertIs<PangguaiUiState.Content>(repo.state.value).devices

    @AfterTest fun close() {
        http.close()
        cache.close()
    }

    private suspend fun signIn() {
        repo.handle(PangguaiUiEvent.VerifySmsLogin("fixture-phone", "fixture-code"))
        assertIs<PangguaiAuthState.SignedIn>(repo.authState.value)
    }

    @Test fun scanReportsFaultBeforeAvailabilityOrTimingAndRecoversOnRefresh() = runBlocking {
        signIn()
        detail = """{"name":"washer","available":true,"remainingMinutes":7,"deviceErrorCode":"E01","deviceErrorMsg":"fixture-private"}"""
        repo.handle(PangguaiUiEvent.BindDeviceByQr(goodsQr))
        val fault = devices.single()
        assertTrue(fault.hasFault)
        assertFalse(fault.available)
        assertFalse(fault.canFollow)
        assertNull(fault.remainingMinutes)
        assertContains(fault.statusText, "设备故障")
        val notice = assertIs<PangguaiUiState.Content>(repo.state.value).inlineNotice.orEmpty()
        assertContains(notice, "设备故障")
        assertFalse(notice.contains("fixture-private"))
        assertFalse(cache.read(StorageNamespace.PANGGUAI, "bound_devices").orEmpty().contains("fixture-private"))
        detail = """{"available":true,"deviceErrorCode":"0000","deviceErrorMsg":"无设备故障"}"""
        repo.handle(PangguaiUiEvent.Refresh)
        assertFalse(devices.single().hasFault)
        assertTrue(devices.single().available)
    }

    @Test fun knownQrSeparatesFaultFromNormalOccupancyAndPreservesQueueReminder() = runBlocking {
        latestUsed = """[{"goodsId":"2345","nqt":"$uuid","available":false,"remainingMinutes":12,"deviceErrorMsg":"设备使用中"}]"""
        signIn()
        scanWithoutNetwork(shortQr)
        assertTrue(devices.single().canFollow)
        assertFalse(devices.single().hasFault)
        assertContains(assertIs<PangguaiUiState.Content>(repo.state.value).inlineNotice.orEmpty(), "排队提醒")
        repo.handle(PangguaiUiEvent.StartReminder("2345", false, 0))
        assertEquals(1, repo.reminderPlan.value.alerts.size)
        latestUsed = """[{"goodsId":"2345","nqt":"$uuid","deviceErrorMsg":"设备故障"}]"""
        repo.handle(PangguaiUiEvent.Refresh)
        scanWithoutNetwork(longQr)
        assertContains(assertIs<PangguaiUiState.Content>(repo.state.value).inlineNotice.orEmpty(), "设备故障")
        assertFalse(devices.single().canFollow)
        assertTrue(repo.reminderPlan.value.alerts.isEmpty())
        repo.handle(PangguaiUiEvent.StartReminder("2345", true, 12))
        repo.handle(PangguaiUiEvent.Refresh)
        assertEquals(2, repo.reminderPlan.value.alerts.size)
    }

    @Test fun nonIdleScanWarnsAboutPossibleFaultAndRejectsVendorTextLeakage() = runBlocking<Unit> {
        signIn()
        detail = """{"available":false,"deviceErrorCode":null,"deviceErrorMsg":null}"""
        repo.handle(PangguaiUiEvent.BindDeviceByQr(goodsQr))
        assertFalse(devices.single().hasFault)
        assertContains(assertIs<PangguaiUiState.Content>(repo.state.value).inlineNotice.orEmpty(), "可能是设备故障")
        detailEnvelope = """{"code":123,"msg":"设备故障 fixture-private"}"""
        repo.handle(PangguaiUiEvent.BindDeviceByQr(goodsQr))
        assertTrue(devices.single().hasFault)
        assertFalse(repo.state.value.toString().contains("fixture-private"))
        assertIs<PangguaiAuthState.SignedIn>(repo.authState.value)
    }

    private suspend fun scanWithoutNetwork(qr: String) {
        val before = engine.requestHistory.size
        repo.handle(PangguaiUiEvent.BindDeviceByQr(qr))
        assertEquals(before, engine.requestHistory.size)
        // Include any separate scan-to-device mapping, not just the visible snapshot.
        driver.executeQuery(null, "SELECT cache_key, payload FROM module_cache_entry", { rows ->
            while (rows.next().value) {
                val entry = "${rows.getString(0)} ${rows.getString(1)}"
                assertFalse(entry.contains(uuid, ignoreCase = true))
                assertFalse(entry.contains("h5.qiekj.com/skip", ignoreCase = true))
            }
            QueryResult.Value(Unit)
        }, 0)
    }

    @Test fun bothSkipFormsShareOneLocalIdentityAndPersistRename() = runBlocking {
        signIn()
        scanWithoutNetwork(shortQr)
        val local = devices.single()
        assertTrue(local.isSaved && local.isLocalOnly)
        assertTrue(local.deviceId.isNotBlank())
        assertFalse(local.deviceId.contains(uuid, ignoreCase = true))

        scanWithoutNetwork(longQr)
        assertEquals(local.deviceId, devices.single().deviceId)
        repo.handle(PangguaiUiEvent.RenameDevice(local.deviceId, "North washer"))
        repo = PangguaiRepository(api, secure, cache)
        repo.handle(PangguaiUiEvent.Refresh)
        val restored = devices.single()
        assertTrue(restored.isSaved && restored.isLocalOnly)
        assertEquals(local.deviceId, restored.deviceId)
        assertEquals("North washer", restored.name)
    }

    @Test fun manualLinkMergesOnlyTheSelectedRecentDeviceAndSurvivesRescan() = runBlocking {
        latestUsed = """[{"goodsId":"1234"},{"goodsId":"2345"}]"""
        signIn()
        val target = devices.single { it.deviceId == "2345" }
        scanWithoutNetwork(longQr)
        val local = devices.single { it.isSaved }
        assertTrue(local.isLocalOnly)
        repo.handle(PangguaiUiEvent.LinkDevice(local.deviceId, target.deviceId))

        fun assertMerged() {
            assertEquals(listOf("1234", "2345"), devices.map { it.deviceId }.sorted())
            val linked = devices.single { it.isSaved }
            assertEquals(target.deviceId, linked.deviceId)
            assertFalse(linked.isLocalOnly)
        }
        assertMerged()
        repo = PangguaiRepository(api, secure, cache)
        repo.handle(PangguaiUiEvent.Refresh)
        scanWithoutNetwork(shortQr)
        assertMerged()
    }

    @Test fun lookalikeHostCannotBindEitherKindOfQr() = runBlocking {
        signIn()
        for (qr in listOf(shortQr, goodsQr)) {
            scanWithoutNetwork(qr.replace("qiekj.com", "qiekj.com.invalid"))
            assertTrue(devices.isEmpty())
        }
    }

    @Test fun savedGoodsMissingFromLatestUsedRefreshesDetailsAndDisablesFollowOnFailure() = runBlocking {
        signIn()
        repo.handle(PangguaiUiEvent.BindDeviceByQr(goodsQr))
        assertEquals("2345", devices.single().deviceId)

        suspend fun refreshDevice(): LaundryDeviceSummary {
            val before = engine.requestHistory.size
            repo.handle(PangguaiUiEvent.Refresh)
            assertTrue(engine.requestHistory.drop(before).any { it.url.encodedPath == "/goods/normal/details" })
            val device = devices.single()
            assertEquals("2345", device.deviceId)
            assertTrue(device.isSaved && !device.isLocalOnly)
            return device
        }

        detail = """{"goodsId":"2345","available":true}"""
        val free = refreshDevice()
        assertTrue(free.statusKnown && !free.isStale && free.available)
        assertFalse(free.canFollow)

        detail = """{"goodsId":"2345","available":false,"remainingMinutes":17}"""
        val busy = refreshDevice()
        assertTrue(busy.statusKnown && !busy.isStale && !busy.available)
        assertEquals(17, busy.remainingMinutes)
        assertTrue(busy.canFollow)

        detailStatus = HttpStatusCode.ServiceUnavailable
        val failed = refreshDevice()
        assertTrue(!failed.statusKnown || failed.isStale)
        assertFalse(failed.canFollow)
        assertNotNull(secure.read(StorageNamespace.PANGGUAI, "account"))
        assertEquals(PangguaiAuthState.SignedIn, repo.authState.value)
    }

    @Test fun expiredDetailRefreshInvalidatesOnlyPangguaiSession() = runBlocking {
        secure.write(StorageNamespace.QUZHI, "account", "other-fixture")
        signIn()
        repo.handle(PangguaiUiEvent.BindDeviceByQr(goodsQr))
        detailStatus = HttpStatusCode.Unauthorized
        repo.handle(PangguaiUiEvent.Refresh)
        assertIs<DomainError.AuthExpired>(assertIs<PangguaiAuthState.Error>(repo.authState.value).error)
        assertNull(secure.read(StorageNamespace.PANGGUAI, "account"))
        assertEquals("other-fixture", secure.read(StorageNamespace.QUZHI, "account"))
    }

    @Test fun reminderPlanSurvivesRestartAndClearsOnCancelRemoveAndLogout() = runBlocking {
        signIn()
        scanWithoutNetwork(shortQr)
        val id = devices.single().deviceId
        val pickup = PangguaiUiEvent.StartReminder(id, true, 25)
        repo.handle(pickup)
        val original = repo.reminderPlan.value
        assertTrue(original.ready)
        assertEquals(2, original.alerts.size)
        assertEquals(3 * MINUTE_MS, original.alerts.last().fireAtMillis - original.alerts.first().fireAtMillis)
        assertTrue(assertNotNull(devices.single().reminder).manual)
        repo = PangguaiRepository(api, secure, cache)
        assertFalse(repo.reminderPlan.value.ready)
        repo.handle(PangguaiUiEvent.Refresh)
        assertEquals(original, repo.reminderPlan.value)
        repo.handle(PangguaiUiEvent.StartReminder(id, false, 10))
        assertEquals(1, repo.reminderPlan.value.alerts.size)
        assertFalse(assertNotNull(devices.single().reminder).isPickup)
        repo.handle(PangguaiUiEvent.CancelReminder(id))
        assertEquals(LaundryReminderPlan(true, emptyList()), repo.reminderPlan.value)
        assertNull(devices.single().reminder)
        repo.handle(pickup)
        repo.handle(PangguaiUiEvent.RemoveSavedDevice(id))
        assertTrue(repo.reminderPlan.value.alerts.isEmpty())
        assertTrue(devices.isEmpty())
        scanWithoutNetwork(shortQr)
        repo.handle(pickup)
        repo.handle(PangguaiUiEvent.SignOut)
        assertEquals(LaundryReminderPlan(true, emptyList()), repo.reminderPlan.value)
        assertNull(cache.read(StorageNamespace.PANGGUAI, "reminders"))
    }

    @Test fun matchReportedCodeToDeviceAndRescheduleWhenOnlineEstimateChanges() = runBlocking {
        latestUsed = """[{"goodsId":"2345","goodsName":"洗衣机","nqt":"$uuid","available":false,"remainingMinutes":15}]"""
        signIn()
        scanWithoutNetwork(shortQr)
        val matched = devices.single()
        assertFalse(matched.isLocalOnly)
        assertTrue(matched.canFollow)
        repo.handle(PangguaiUiEvent.StartReminder(matched.deviceId, true, 0))
        val first = repo.reminderPlan.value.alerts
        assertEquals(2, first.size)
        latestUsed = """[{"goodsId":"2345","available":false,"remainingMinutes":8}]"""
        repo.handle(PangguaiUiEvent.Refresh)
        val updated = repo.reminderPlan.value.alerts
        assertEquals(first.map { it.key }, updated.map { it.key })
        assertTrue(updated.last().fireAtMillis < first.last().fireAtMillis)
        assertFalse(assertNotNull(devices.single().reminder).manual)
        latestUsed = "[]"
        detailStatus = HttpStatusCode.Unauthorized
        repo.handle(PangguaiUiEvent.Refresh)
        assertEquals(LaundryReminderPlan(true, emptyList()), repo.reminderPlan.value)
    }

    @Test fun onlineMatchAfterLocalScanTransfersTheManualDeadlineButDoesNotGuessFromNames() = runBlocking {
        signIn()
        scanWithoutNetwork(shortQr)
        val id = devices.single().deviceId
        repo.handle(PangguaiUiEvent.RenameDevice(id, "washer"))
        repo.handle(PangguaiUiEvent.StartReminder(id, true, 25))
        val times = repo.reminderPlan.value.alerts.map { it.fireAtMillis }
        latestUsed = """[{"goodsId":"2345","goodsName":"washer","available":true}]"""
        repo.handle(PangguaiUiEvent.Refresh)
        assertEquals(2, devices.size)
        assertTrue(devices.first().isLocalOnly)
        latestUsed = """[{"goodsId":"2345","goodsName":"washer","qrCode":"$longQr","available":false,"remainingMinutes":8}]"""
        repo.handle(PangguaiUiEvent.Refresh)
        assertEquals("2345", devices.single().deviceId)
        assertTrue(assertNotNull(devices.single().reminder).manual)
        assertEquals(times, repo.reminderPlan.value.alerts.map { it.fireAtMillis })
        scanWithoutNetwork(shortQr)
        assertEquals(1, devices.size)
    }

    @Test fun absentEndAndZeroCounterDoNotImplyVacancyButRealEndCanBeFollowed() = runBlocking {
        latestUsed = """[{"goodsId":"2345","goodsName":"washer","workStatus":10,"endUseTimeValue":null}]"""
        detail = """{"name":"washer","soldState":1,"remainTime":0}"""
        signIn()
        repo.handle(PangguaiUiEvent.Refresh)
        val unknown = devices.single()
        assertFalse(unknown.statusKnown)
        assertFalse(unknown.available)
        assertFalse(unknown.canFollow)
        assertContains(unknown.statusText, "暂无倒计时")
        repo.handle(PangguaiUiEvent.StartReminder("2345", true, 0))
        assertTrue(repo.reminderPlan.value.alerts.isEmpty())
        val end = System.currentTimeMillis() + 12 * MINUTE_MS
        latestUsed = """[{"goodsId":"2345","goodsName":"washer","endUseTimeValue":$end}]"""
        repo.handle(PangguaiUiEvent.Refresh)
        assertTrue(devices.single().canFollow)
        repo.handle(PangguaiUiEvent.StartReminder("2345", true, 0))
        assertEquals(listOf(end - 3 * MINUTE_MS, end), repo.reminderPlan.value.alerts.map { it.fireAtMillis })
    }
}
