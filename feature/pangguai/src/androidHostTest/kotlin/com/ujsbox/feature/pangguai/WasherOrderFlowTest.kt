package com.ujsbox.feature.pangguai

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.ujsbox.core.network.IsolatedHttpClient
import com.ujsbox.core.network.NetworkNamespace
import com.ujsbox.core.storage.InMemorySecureStorage
import com.ujsbox.core.storage.NamespacedCacheStore
import com.ujsbox.core.storage.StorageNamespace
import com.ujsbox.core.storage.db.UjsBoxCache
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.cookies.ConstantCookiesStorage
import io.ktor.http.*
import kotlinx.coroutines.*
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.test.*

class WasherOrderFlowTest {
    private val create = "/trade/create"
    private val prepay = "/pay/unify/prePay"
    private val status = "/order/pay_status"
    private val detail = "/order/detail"
    private val paidFlow = listOf("authorize", create, prepay, "cashier", "launch", status)
    // Record attempts before responding, including requests that time out. Never retain payloads here.
    private val calls = ConcurrentLinkedQueue<String>()
    private var authorized = true
    private var createTimeout = false
    private var onCreate: suspend () -> Unit = {}
    private var rejectCreate = false
    private var beforePrepareResponse: () -> Unit = {}
    private var wrongOrder = false
    private var previewExtras = ""
    private var prepayAmount = "4.00"
    private var paid = true
    private var orderStatus = 0
    private var sdkResult: suspend () -> String = { "9000" }
    private val authority = object : WasherOrderAuthority {
        override val alipayAppId = "1111111111111111"
        override suspend fun authorize(
            deviceId: String, machineId: String, modeId: String, amount: String, timestampMillis: Long,
        ): WasherOrderPermit? {
            calls.add("authorize")
            assertEquals(listOf("2345", "fixture-imei", "1", "4.00"), listOf(deviceId, machineId, modeId, amount))
            assertTrue(timestampMillis > 0)
            return if (authorized) WasherOrderPermit("1.0", "1.0", "fixture-proof") else null
        }
    }

    private fun fixtureOrder(): String {
        val biz = """{"out_trade_no":"T1","total_amount":"$prepayAmount","product_code":"QUICK_MSECURITY_PAY"}"""
        return "app_id=${authority.alipayAppId}&method=alipay.trade.app.pay&sign_type=RSA2&sign=fixture&biz_content=${biz.encodeURLParameter()}"
    }

    private val fakeLauncher = object : WasherAlipayLauncher {
        override suspend fun launch(orderInfo: String): String {
            calls.add("launch")
            // A failed equality assertion must not include the expected or actual order string.
            assertTrue(orderInfo == fixtureOrder())
            return sdkResult()
        }
    }
    private val cashier = WasherCashier { request ->
        calls.add("cashier")
        request.launchOnce(fakeLauncher)
    }
    private val http = HttpClient(MockEngine { request ->
        val path = request.url.encodedPath
        assertEquals(HttpMethod.Post, request.method)
        assertTrue(request.headers["orderRiskSign"] == if (path == create) "fixture-proof" else null)
        val fields = parseQueryString(request.body.toByteArray().decodeToString())
        if (path in listOf(create, prepay, status, detail)) {
            calls.add(path)
            assertTrue(request.headers["Authorization"] == "session-fixture-a")
        }
        val data = when (path) {
            "/user/reg" -> """{"token":"session-${fields["phone"]}"}"""
            "/user/balance" -> """{"tokenCoin":250}"""
            "/goods/latestUsed" -> """[{"goodsId":"2345","goodsName":"washer","categoryName":"洗衣机","available":true}]"""
            "/goods/normal/skus" -> """[{"skuId":"1","name":"标准洗","price":"4.00","unit":35,"scanAvailable":true,"stockState":1}]"""
            "/goods/normal/details" -> """{"goodsId":"2345","categoryCode":"00","payment":"before","isBluetooth":0,
                "orgId":"1234","imei":"fixture-imei","available":true,"remainTime":0}"""
            "/appoint/checkMachineCanUse" -> "true"
            "/trade/preview/v4" -> """{"items":[{"goodsId":"2345","skuId":"1","amount":"1"}],"realPrice":"4.00"$previewExtras}"""
            "/payChannelRoute/prePay" -> """[{"method":"13","autoPayState":0}]"""
            create -> {
                assertEquals(setOf("items", "promotions", "token"), fields.names())
                assertEquals("fixture-imei", request.headers["imei"])
                assertEquals("00", request.headers["categoryCode"])
                assertEquals(request.headers["timestamp"], request.headers["orderRiskTimestamp"])
                onCreate()
                if (rejectCreate) return@MockEngine respond("""{"code":41,"msg":"fixture rejection"}""")
                if (createTimeout) throw HttpRequestTimeoutException(request)
                """{"orderId":"O1","tradeNo":"T1"}"""
            }
            prepay, status -> {
                assertTrue(fields.getAll("orderNo") == listOf("T1"))
                assertEquals("13", fields["payType"])
                if (path == prepay) {
                    assertEquals("0", fields["againFlag"])
                    beforePrepareResponse()
                    """{"prepayParam":"${fixtureOrder()}"}"""
                } else paid.toString()
            }
            detail -> {
                assertTrue(fields.getAll("orderId") == listOf("O1"))
                """{"id":"${if (wrongOrder) "O2" else "O1"}","orderStatus":$orderStatus}"""
            }
            else -> fail("Unexpected mock route")
        }
        respond("""{"code":0,"data":$data}""")
    })
    private val secure = InMemorySecureStorage()
    private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { UjsBoxCache.Schema.create(it) }
    private val cache = NamespacedCacheStore(driver)
    private fun repository(provider: WasherOrderAuthority? = authority): PangguaiRepository {
        val transport = IsolatedHttpClient(NetworkNamespace.PANGGUAI, http, ConstantCookiesStorage())
        return PangguaiRepository(QiekjApiClient(transport, QiekjRequestSigner("fixture"), provider), secure, cache)
    }
    private var repo = repository()
    private val content get() = assertIs<PangguaiUiState.Content>(repo.state.value)
    private val checkout get() = assertNotNull(content.payment).also { assertFalse(it.simulated) }

    @AfterTest fun close() {
        http.close()
        cache.close()
    }

    private suspend fun open(configured: Boolean = true): LaundryServiceOption {
        if (!configured) repo = repository(null)
        repo.handle(PangguaiUiEvent.VerifySmsLogin("fixture-a", "fixture-code"))
        return loadOption(available = configured)
    }

    private suspend fun loadOption(available: Boolean): LaundryServiceOption {
        repo.handle(PangguaiUiEvent.OpenCatalog("2345"))
        repo.loadPendingCatalog()
        val catalog = assertNotNull(content.catalog)
        assertEquals(available, catalog.directPaymentAvailable)
        return catalog.options.single().also { assertTrue(it.supportsSinglePayment) }
    }

    private suspend fun pay(option: LaundryServiceOption) {
        repo.handle(PangguaiUiEvent.PayWithAlipay(option, cashier))
    }

    @Test fun concurrentTapsDeliverOnceAndOnlyMerchantConfirmationSettles() = runBlocking<Unit> {
        val option = open()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        sdkResult = { entered.complete(Unit); release.await(); "9000" }
        withTimeout(5_000) {
            launch { pay(option) }
            try {
                entered.await()
                assertEquals(WasherCheckoutStage.CASHIER, checkout.stage)
                launch(start = CoroutineStart.UNDISPATCHED) { pay(option) }
            } finally {
                release.complete(Unit)
            }
        }
        assertEquals(WasherCheckoutStage.PAID, checkout.stage)
        assertEquals(paidFlow, calls.toList())
        repo.handle(PangguaiUiEvent.DismissCheckout(checkout))
        assertNull(content.payment)
        assertNull(content.pendingPayment)
    }

    @Test fun sdkSuccessRemainsPendingAndRestartChecksOnlyOriginalOrder() = runBlocking<Unit> {
        paid = false
        pay(open())
        assertEquals(WasherCheckoutStage.PENDING, checkout.stage)
        assertEquals(paidFlow + detail, calls.toList())
        repo.handle(PangguaiUiEvent.DismissCheckout(checkout))
        assertNull(content.payment)
        assertEquals(WasherCheckoutStage.PENDING, content.pendingPayment?.stage)
        repo.handle(PangguaiUiEvent.OpenPayment)
        repo.handle(PangguaiUiEvent.CheckPayment(checkout))
        assertEquals(WasherCheckoutStage.PENDING, checkout.stage)
        assertEquals(paidFlow + detail + status + detail, calls.toList())
        repo.handle(PangguaiUiEvent.DismissCheckout(checkout))

        repo = repository()
        repo.handle(PangguaiUiEvent.Refresh)
        assertNull(content.payment)
        assertEquals(WasherCheckoutStage.PENDING, content.pendingPayment?.stage)
        repo.handle(PangguaiUiEvent.OpenPayment)
        val restored = checkout
        assertTrue(restored.canCheck)
        assertEquals(WasherCheckoutStage.PENDING, restored.stage)
        paid = true
        repo.handle(PangguaiUiEvent.CheckPayment(restored))
        assertEquals(WasherCheckoutStage.PAID, checkout.stage)
        assertEquals(paidFlow + detail + status + detail + status, calls.toList())
    }

    @Test fun sdkCancellationIsPendingUntilMerchantClosesOrder() = runBlocking<Unit> {
        sdkResult = { "6001" }
        paid = false
        pay(open())
        assertEquals(WasherCheckoutStage.PENDING, checkout.stage)
        orderStatus = 1
        repo.handle(PangguaiUiEvent.CheckPayment(checkout))
        assertEquals(WasherCheckoutStage.CANCELLED, checkout.stage)
        repo.handle(PangguaiUiEvent.DismissCheckout(checkout))
        assertNull(content.payment)
        assertNull(content.pendingPayment)
        assertEquals(paidFlow + detail + status + detail, calls.toList())
    }

    @Test fun createTimeoutWithoutReceiptCannotRetryOrLaunch() = runBlocking<Unit> {
        createTimeout = true
        pay(open())
        assertEquals(WasherCheckoutStage.PENDING, checkout.stage)
        assertFalse(checkout.canCheck)
        repo.handle(PangguaiUiEvent.CheckPayment(checkout))
        repo = repository()
        repo.handle(PangguaiUiEvent.Refresh)
        assertFalse(assertNotNull(content.pendingPayment).canCheck)
        pay(loadOption(available = false))
        assertEquals(listOf("authorize", create), calls.toList())
    }

    @Test fun amountMismatchNeverReachesCashier() = runBlocking<Unit> {
        prepayAmount = "4.01"
        paid = false
        pay(open())
        assertEquals(listOf("authorize", create, prepay), calls.toList())
        assertEquals(WasherCheckoutStage.PENDING, checkout.stage)
        assertTrue(checkout.canCheck)
    }

    @Test fun missingAuthorityCannotCreateEvenFromDirectEvent() = runBlocking<Unit> {
        pay(open(configured = false))
        assertTrue(calls.isEmpty())
    }

    @Test fun deniedPermitStopsBeforeCreation() = runBlocking<Unit> {
        authorized = false
        pay(open())
        assertEquals(listOf("authorize"), calls.toList())
        assertEquals(WasherCheckoutStage.FAILED, checkout.stage)
    }

    @Test fun nextAccountCannotResumeOrQueryPreviousOrder() = runBlocking<Unit> {
        paid = false
        pay(open())
        val old = checkout
        assertEquals(WasherCheckoutStage.PENDING, old.stage)
        repo.handle(PangguaiUiEvent.SignOut)
        repo.handle(PangguaiUiEvent.VerifySmsLogin("fixture-b", "fixture-code"))
        assertIs<PangguaiAuthState.SignedIn>(repo.authState.value)
        assertNull(content.pendingPayment)
        repo.handle(PangguaiUiEvent.OpenPayment)
        repo.handle(PangguaiUiEvent.CheckPayment(old))
        assertNull(content.payment)
        assertNull(content.pendingPayment)
        repo.handle(PangguaiUiEvent.VerifySmsLogin("fixture-a", "fixture-code"))
        assertEquals(WasherCheckoutStage.PENDING, content.pendingPayment?.stage)
        assertEquals(paidFlow + detail, calls.toList())
    }

    @Test fun signOutDuringCreateKeepsLateReceiptOnlyForOriginalAccount() = runBlocking<Unit> {
        val option = open()
        val arrived = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        onCreate = { arrived.complete(Unit); release.await() }
        withTimeout(5_000) {
            launch { pay(option) }
            try {
                arrived.await()
                val key = "wash:" + sha256("order-owner:fixture-a")
                val journal = assertNotNull(secure.read(StorageNamespace.PANGGUAI, key))
                assertTrue(listOf("session-", "fixture-proof", "fixture-imei", "prepayParam").none { it in journal })
                repo.handle(PangguaiUiEvent.SignOut)
                repo.handle(PangguaiUiEvent.VerifySmsLogin("fixture-b", "fixture-code"))
            } finally {
                release.complete(Unit)
            }
        }
        assertNull(content.payment)
        assertNull(content.pendingPayment)
        assertEquals(listOf("authorize", create), calls.toList())
        repo.handle(PangguaiUiEvent.SignOut)
        repo.handle(PangguaiUiEvent.VerifySmsLogin("fixture-a", "fixture-code"))
        assertTrue(assertNotNull(content.pendingPayment).canCheck)
        repo.handle(PangguaiUiEvent.OpenPayment)
        repo.handle(PangguaiUiEvent.CheckPayment(checkout))
        assertEquals(WasherCheckoutStage.PAID, checkout.stage)
        assertEquals(listOf("authorize", create, status), calls.toList())
    }

    @Test fun maintenanceBeforeCashierCannotLaunchOrDiscardCreatedOrder() = runBlocking<Unit> {
        var active = true
        beforePrepareResponse = { active = false }
        repo.handle(PangguaiUiEvent.PayWithAlipay(open(), cashier)) { active }
        assertEquals(listOf("authorize", create, prepay), calls.toList())
        assertEquals(WasherCheckoutStage.PENDING, checkout.stage)
        assertTrue(checkout.canCheck)
    }

    @Test fun explicitRejectionAllowsANewSelectionButNeverRetriesItself() = runBlocking<Unit> {
        rejectCreate = true
        pay(open())
        assertEquals(WasherCheckoutStage.FAILED, checkout.stage)
        repo.handle(PangguaiUiEvent.DismissCheckout(checkout))
        loadOption(available = true)
        assertEquals(listOf("authorize", create), calls.toList())
    }

    @Test fun anotherOrdersClosureCannotReleaseTheLock() = runBlocking<Unit> {
        paid = false
        wrongOrder = true
        orderStatus = 1
        pay(open())
        assertEquals(WasherCheckoutStage.PENDING, checkout.stage)
        assertEquals(paidFlow + detail, calls.toList())
    }

    @Test fun nonstandardTradesOrSelectedBenefitsStopBeforeAuthorization() = runBlocking<Unit> {
        for (extra in listOf(
            ""","tradeType":2""", ""","tradeType":{}""", ""","promotions":[{"options":{}}]""",
            ""","promotions":[{"isUsed":true}]""", ""","promotions":[{"participateList":[{"isUsed":true}]}]""",
        )) {
            previewExtras = extra
            pay(open())
            assertEquals(WasherCheckoutStage.FAILED, checkout.stage)
            repo.handle(PangguaiUiEvent.DismissCheckout(checkout))
        }
        assertTrue(calls.isEmpty())
    }

    @Test fun onlyExplicitCoinOptOutForThisShopIsAccepted() = runBlocking<Unit> {
        previewExtras = ""","tradeType":null,"promotions":[{"promotionType":"4","isUsed":true,"options":[
            {"promotionType":"4","isUsed":true,"assetId":"0","promotionId":"0","orgId":"999","oldPromotionId":"3482"}
        ]}]"""
        pay(open())
        assertTrue(calls.isEmpty())
        repo.handle(PangguaiUiEvent.DismissCheckout(checkout))
        previewExtras = previewExtras.replace("999", "1234")
        pay(loadOption(available = true))
        assertEquals(paidFlow, calls.toList())
    }

    @Test fun rejectionAfterSignOutDoesNotPermanentlyBlockTheSameAccount() = runBlocking<Unit> {
        rejectCreate = true
        onCreate = { repo.handle(PangguaiUiEvent.SignOut) }
        pay(open())
        assertIs<PangguaiAuthState.SignedOut>(repo.authState.value)
        open()
        assertNull(content.pendingPayment)
        assertEquals(listOf("authorize", create), calls.toList())
    }

    @Test fun appWithoutMerchantConfigurationCanStillShowUnfinishedOrder() = runBlocking<Unit> {
        paid = false
        pay(open())
        repo = repository(null)
        repo.handle(PangguaiUiEvent.Refresh)
        assertFalse(assertNotNull(content.pendingPayment).canCheck)
        assertEquals(paidFlow + detail, calls.toList())
    }
}
