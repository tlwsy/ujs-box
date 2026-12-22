package com.ujsbox.feature.pangguai

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.ujsbox.core.network.IsolatedHttpClient
import com.ujsbox.core.network.NetworkNamespace
import com.ujsbox.core.storage.InMemorySecureStorage
import com.ujsbox.core.storage.NamespacedCacheStore
import com.ujsbox.core.storage.StorageNamespace
import com.ujsbox.core.storage.db.UjsBoxCache
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.cookies.ConstantCookiesStorage
import io.ktor.http.HttpStatusCode
import io.ktor.http.encodeURLParameter
import io.ktor.http.parseQueryString
import kotlinx.coroutines.runBlocking
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * P0 characterization safety net locking down Pangguai payment, post-payment sync failure,
 * offline refresh preservation, and timer recovery across restarts before refactoring.
 */
class PangguaiCharacterizationTest {
    private val calls = ConcurrentLinkedQueue<String>()
    private var paid = true
    private var orderStatus = 0
    private var sdkResult: suspend () -> String = { "9000" }
    private var syncStatus = HttpStatusCode.OK
    private var syncBody = """{"code":0,"data":true}"""
    private var detailsStatus = HttpStatusCode.OK
    private var postPayDetailsFail = false
    private var postPayRemainingSeconds: Int? = 1800
    private var latestUsedStatus = HttpStatusCode.OK
    private var balanceStatus = HttpStatusCode.OK
    private var timeoutAllReads = false
    private var cancelEnvelope = """{"code":0,"data":"ok"}"""

    private val authority = object : WasherOrderAuthority {
        override val alipayAppId = "1111111111111111"
        override suspend fun authorize(
            deviceId: String,
            machineId: String,
            modeId: String,
            amount: String,
            timestampMillis: Long,
        ): WasherOrderPermit = WasherOrderPermit("32.198000", "119.512000")
    }

    private fun orderString(): String {
        val biz = """{"out_trade_no":"T1","total_amount":"4.00","product_code":"QUICK_MSECURITY_PAY"}"""
        return "app_id=${authority.alipayAppId}&method=alipay.trade.app.pay&sign_type=RSA2&sign=fixture&biz_content=${biz.encodeURLParameter()}"
    }

    private val cashier = WasherCashier { request ->
        calls.add("cashier")
        request.launchOnce(object : WasherAlipayLauncher {
            override suspend fun launch(orderInfo: String): String {
                calls.add("launch")
                return sdkResult()
            }
        })
    }

    private val http = HttpClient(MockEngine { request ->
        val path = request.url.encodedPath
        calls.add(path)
        if (timeoutAllReads && path in setOf("/goods/latestUsed", "/goods/normal/details", "/user/balance")) {
            throw HttpRequestTimeoutException(request)
        }
        val fields = parseQueryString(request.body.toByteArray().decodeToString())
        when (path) {
            "/user/reg" -> respond("""{"code":0,"data":{"token":"session-${fields["phone"]}"}}""")
            "/user/balance" -> respond("""{"code":0,"data":{"tokenCoin":450}}""", balanceStatus)
            "/goods/latestUsed" -> respond(
                """{"code":0,"data":[{"goodsId":"2345","goodsName":"北区1号洗衣机","categoryName":"洗衣机","available":true},{"goodsId":"9999","goodsName":"北区2号烘干机","categoryName":"烘干机","available":true}]}""",
                latestUsedStatus,
            )
            "/goods/normal/skus" -> respond(
                """{"code":0,"data":[{"skuId":"1","name":"标准洗","price":"4.00","unit":35,"scanAvailable":true,"stockState":1}]}""",
            )
            "/goods/normal/details" -> {
                val afterPay = "/order/pay_status" in calls
                if (afterPay && postPayDetailsFail) {
                    return@MockEngine respond("""{"code":500,"msg":"temporary"}""", HttpStatusCode.ServiceUnavailable)
                }
                val rem = postPayRemainingSeconds
                val payload = if (afterPay && rem != null) {
                    """{"goodsId":"2345","goodsName":"北区1号洗衣机","categoryCode":"00","payment":"before","isBluetooth":0,"orgId":"1234","imei":"fixture-imei","available":false,"remainingSeconds":$rem}"""
                } else {
                    """{"goodsId":"2345","goodsName":"北区1号洗衣机","categoryCode":"00","payment":"before","isBluetooth":0,"orgId":"1234","imei":"fixture-imei","available":true,"remainTime":0}"""
                }
                respond("""{"code":0,"data":$payload}""", detailsStatus)
            }
            "/appoint/checkMachineCanUse" -> respond("""{"code":0,"data":true}""")
            "/trade/preview/v4" -> respond("""{"code":0,"data":{"items":[{"goodsId":"2345","skuId":"1","amount":"1"}],"realPrice":"4.00"}}""")
            "/payChannelRoute/prePay" -> respond("""{"code":0,"data":[{"method":"13","autoPayState":0}]}""")
            "/trade/create" -> respond("""{"code":0,"data":{"orderId":"O1","tradeNo":"T1"}}""")
            "/pay/unify/prePay" -> respond("""{"code":0,"data":{"prepayParam":"${orderString()}"}}""")
            "/order/pay_status" -> respond("""{"code":0,"data":$paid}""")
            "/order/detail" -> respond("""{"code":0,"data":{"id":"O1","orderStatus":$orderStatus}}""")
            "/order/sync" -> respond(syncBody, syncStatus)
            "/order/cancel" -> respond(cancelEnvelope)
            else -> fail("Unexpected mock path: $path")
        }
    })

    private val secure = InMemorySecureStorage()
    private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { UjsBoxCache.Schema.create(it) }
    private val cache = NamespacedCacheStore(driver)

    private fun newRepository(): PangguaiRepository {
        val transport = IsolatedHttpClient(NetworkNamespace.PANGGUAI, http, ConstantCookiesStorage())
        return PangguaiRepository(
            api = QiekjApiClient(transport, QiekjRequestSigner("fixture"), authority),
            secure = secure,
            cache = cache,
            orderPollDelayMillis = 0L,
        )
    }

    private var repo = newRepository()
    private val content get() = assertIs<PangguaiUiState.Content>(repo.state.value)
    private val checkout get() = assertNotNull(content.payment)
    private val journalKey = "wash:" + sha256("order-owner:fixture-user")

    @AfterTest
    fun tearDown() {
        http.close()
        cache.close()
    }

    private suspend fun signInAndLoadOption(): LaundryServiceOption {
        repo.handle(PangguaiUiEvent.VerifySmsLogin("fixture-user", "fixture-code"))
        repo.handle(PangguaiUiEvent.OpenCatalog("2345"))
        repo.loadPendingCatalog()
        val catalog = assertNotNull(content.catalog)
        assertTrue(catalog.directPaymentAvailable)
        return catalog.options.single()
    }

    @Test
    fun paymentSuccessSettlesOrderSyncsDeviceStartsAutoTimerAndClearsJournal() = runBlocking<Unit> {
        val option = signInAndLoadOption()

        repo.handle(PangguaiUiEvent.PayWithAlipay(option, cashier))

        assertEquals(WasherCheckoutStage.PAID, checkout.stage)
        assertContains(checkout.message, "付款成功")
        assertContains(checkout.message, "倒计时")
        assertNull(secure.read(StorageNamespace.PANGGUAI, journalKey))
        assertTrue("/order/sync" in calls)

        val device = content.devices.single { it.deviceId == "2345" }
        assertTrue(device.isSaved)
        val reminder = assertNotNull(device.reminder)
        assertTrue(reminder.isPickup)
        assertFalse(reminder.manual)
        assertEquals(2, repo.reminderPlan.value.alerts.size)

        repo.handle(PangguaiUiEvent.DismissCheckout(checkout))
        assertNull(content.payment)
        assertNull(content.pendingPayment)
    }

    @Test
    fun paymentCancelClosesPendingOrderAndHandlesAlreadyClosedRace() = runBlocking<Unit> {
        sdkResult = { "6001" }
        paid = false
        val option = signInAndLoadOption()

        repo.handle(PangguaiUiEvent.PayWithAlipay(option, cashier))
        assertEquals(WasherCheckoutStage.PENDING, checkout.stage)
        assertTrue(checkout.canResume)
        assertTrue(checkout.canCancel)
        assertNotNull(secure.read(StorageNamespace.PANGGUAI, journalKey))

        // Simulate code 3122 race where order closed on merchant side right before cancel.
        cancelEnvelope = """{"code":3122,"msg":"订单已关闭"}"""
        orderStatus = 1
        repo.handle(PangguaiUiEvent.CancelPayment(checkout))

        assertEquals(WasherCheckoutStage.CANCELLED, checkout.stage)
        assertNull(secure.read(StorageNamespace.PANGGUAI, journalKey))
        repo.handle(PangguaiUiEvent.DismissCheckout(checkout))
        assertNull(content.payment)
        assertNull(content.pendingPayment)

        // New order should now be permitted on the same device.
        repo.handle(PangguaiUiEvent.OpenCatalog("2345"))
        repo.loadPendingCatalog()
        assertTrue(assertNotNull(content.catalog).directPaymentAvailable)
    }

    @Test
    fun postPaymentOrderSyncFailureStillSettlesPaidOrderAndStartsAutoTimer() = runBlocking<Unit> {
        syncStatus = HttpStatusCode.ServiceUnavailable
        syncBody = """{"code":500,"msg":"sync failed"}"""
        val option = signInAndLoadOption()

        repo.handle(PangguaiUiEvent.PayWithAlipay(option, cashier))

        assertEquals(WasherCheckoutStage.PAID, checkout.stage)
        assertContains(checkout.message, "付款成功")
        assertContains(checkout.message, "倒计时")
        assertNull(secure.read(StorageNamespace.PANGGUAI, journalKey))
        val device = content.devices.single { it.deviceId == "2345" }
        assertTrue(device.isSaved)
        assertNotNull(device.reminder)
        assertEquals(2, repo.reminderPlan.value.alerts.size)
    }

    @Test
    fun postPaymentDeviceDetailsFailureStillSettlesPaidOrderWithFallbackTimer() = runBlocking<Unit> {
        postPayDetailsFail = true
        val option = signInAndLoadOption()

        repo.handle(PangguaiUiEvent.PayWithAlipay(option, cashier))

        assertEquals(WasherCheckoutStage.PAID, checkout.stage)
        assertContains(checkout.message, "付款成功")
        assertNull(secure.read(StorageNamespace.PANGGUAI, journalKey))
        val device = content.devices.single { it.deviceId == "2345" }
        assertTrue(device.isSaved)
        // Fallback countdown from option.pickupMinutes (35 min) should still be started.
        val reminder = assertNotNull(device.reminder)
        assertTrue(reminder.isPickup)
        assertFalse(reminder.manual)
        assertEquals(2, repo.reminderPlan.value.alerts.size)
    }

    @Test
    fun refreshFailurePreservesPreviouslyLoadedDevicesBalanceAndTimers() = runBlocking<Unit> {
        repo.handle(PangguaiUiEvent.VerifySmsLogin("fixture-user", "fixture-code"))
        repo.handle(PangguaiUiEvent.BindDeviceByQr("2345"))
        repo.handle(PangguaiUiEvent.StartReminder("2345", isPickup = true, minutes = 25))
        val beforeDevices = content.devices.map { it.deviceId }
        val beforeBalance = content.balanceText
        val beforeAlerts = repo.reminderPlan.value.alerts
        assertEquals(listOf("2345", "9999"), beforeDevices)
        assertEquals("4.50", beforeBalance)
        assertEquals(2, beforeAlerts.size)

        timeoutAllReads = true
        repo.handle(PangguaiUiEvent.Refresh)

        assertEquals(PangguaiAuthState.SignedIn, repo.authState.value)
        assertNotNull(secure.read(StorageNamespace.PANGGUAI, "account"))
        assertTrue(content.isOfflineCached)
        assertNotNull(content.inlineNotice)
        assertEquals(beforeDevices, content.devices.map { it.deviceId })
        assertTrue(content.devices.all { it.isStale })
        assertEquals(beforeBalance, content.balanceText)
        assertEquals(beforeAlerts, repo.reminderPlan.value.alerts)
        assertNotNull(content.devices.single { it.deviceId == "2345" }.reminder)
    }

    @Test
    fun autoPostPaymentTimerSurvivesProcessRestartEvenWhenOffline() = runBlocking<Unit> {
        val option = signInAndLoadOption()
        repo.handle(PangguaiUiEvent.PayWithAlipay(option, cashier))
        assertEquals(WasherCheckoutStage.PAID, checkout.stage)
        val originalPlan = repo.reminderPlan.value
        assertTrue(originalPlan.ready)
        assertEquals(2, originalPlan.alerts.size)

        // Simulate process death & offline restart.
        latestUsedStatus = HttpStatusCode.ServiceUnavailable
        detailsStatus = HttpStatusCode.ServiceUnavailable
        balanceStatus = HttpStatusCode.ServiceUnavailable
        repo = newRepository()
        assertFalse(repo.reminderPlan.value.ready)

        repo.handle(PangguaiUiEvent.Refresh)

        assertEquals(PangguaiAuthState.SignedIn, repo.authState.value)
        assertEquals(originalPlan, repo.reminderPlan.value)
        val restoredDevice = content.devices.single { it.deviceId == "2345" }
        assertTrue(restoredDevice.isSaved)
        val restoredReminder = assertNotNull(restoredDevice.reminder)
        assertTrue(restoredReminder.isPickup)
        assertFalse(restoredReminder.manual)
        assertEquals("4.50", content.balanceText)
        assertTrue(content.isOfflineCached)
    }
}
