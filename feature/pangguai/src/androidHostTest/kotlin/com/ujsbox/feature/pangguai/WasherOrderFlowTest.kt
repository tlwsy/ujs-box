package com.ujsbox.feature.pangguai

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.ujsbox.core.common.DiagnosticLogStore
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
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.test.*

class WasherOrderFlowTest {
    private val create = "/trade/create"
    private val prepay = "/pay/unify/prePay"
    private val status = "/order/pay_status"
    private val detail = "/order/detail"
    private val sync = "/order/sync"
    private val cancel = "/order/cancel"
    private val paidFlow = listOf("authorize", create, prepay, "cashier", "launch", status, sync)
    // Record attempts before responding, including requests that time out. Never retain payloads here.
    private val calls = ConcurrentLinkedQueue<String>()
    private var authorized = true
    private var useSharedRiskSign = false
    private var createTimeout = false
    private var onCreate: suspend () -> Unit = {}
    private var rejectCreate = false
    private var beforePrepareResponse: () -> Unit = {}
    private var wrongOrder = false
    private var previewExtras = ""
    private var previewItemExtras = ""
    private var routes = """[{"method":"13","autoPayState":0}]"""
    private var expectedThirdChannel: String? = null
    private var expectedVoucherId: String? = null
    private var prepayAmount = "4.00"
    private var paid = true
    private var orderStatus = 0
    private var postPayRemainingSeconds: Int? = null
    private var historyCategory = "洗衣机"
    private var historyCode: String? = null
    private var detailCode = "00"
    private var skuRows: String? = null
    private var expectedQuantity = 1
    private var expectedPrice = "4.00"
    private var previewNum = "1"
    private val quoteReads = ConcurrentLinkedQueue<String>()
    private var modeName = "标准洗"
    private var minutes = 35
    private val catalogReads = ConcurrentLinkedQueue<String>()
    private var cancelResponse: () -> String = { """{"code":0,"data":"ok"}""" }
    private var expectedAgainFlag = "0"
    private var sdkResult: suspend () -> String = { "9000" }
    private val authority = object : WasherOrderAuthority {
        override val alipayAppId = "1111111111111111"
        override suspend fun authorize(
            deviceId: String, machineId: String, modeId: String, amount: String, timestampMillis: Long,
        ): WasherOrderPermit? {
            calls.add("authorize")
            assertEquals(listOf("2345", "fixture-imei", "1", expectedPrice), listOf(deviceId, machineId, modeId, amount))
            assertTrue(timestampMillis > 0)
            return if (!authorized) null
            else if (useSharedRiskSign) WasherOrderPermit("32.198000", "119.512000")
            else WasherOrderPermit("1.0", "1.0", "fixture-proof")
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
        if (path == create) {
            if (useSharedRiskSign) {
                val expected = QiekjRequestSigner("fixture").riskSign(
                    channel = QiekjRequestSigner.PROTOCOL_CHANNEL,
                    timestamp = request.headers["orderRiskTimestamp"]!!,
                    token = "session-fixture-a",
                    version = QiekjRequestSigner.PROTOCOL_VERSION,
                    path = create,
                    imei = "fixture-imei",
                    categoryCode = detailCode,
                    latitude = "32.198000",
                    longitude = "119.512000",
                )
                assertEquals(expected, request.headers["orderRiskSign"])
            } else {
                assertEquals("fixture-proof", request.headers["orderRiskSign"])
            }
        } else {
            assertNull(request.headers["orderRiskSign"])
        }
        val fields = parseQueryString(request.body.toByteArray().decodeToString())
        if (path == "/trade/preview/v4" || path == create) {
            val expected = """[{"goodsId":"2345","skuId":"1","amount":"$expectedQuantity",
                "num":"$expectedQuantity","soldType":"1","price":""}]"""
            assertEquals(Json.parseToJsonElement(expected), Json.parseToJsonElement(assertNotNull(fields["items"])))
        }
        if (path in listOf(create, prepay, status, detail, sync, cancel)) {
            calls.add(path)
            assertTrue(request.headers["Authorization"] == "session-fixture-a")
        }
        val data = when (path) {
            "/user/reg" -> """{"token":"session-${fields["phone"]}"}"""
            "/user/balance" -> """{"tokenCoin":250}"""
            "/goods/latestUsed" -> {
                val code = historyCode?.let { ""","categoryCode":"$it"""" }.orEmpty()
                """[{"goodsId":"2345","goodsName":"washer","categoryName":"$historyCategory"$code,"available":true}]"""
            }
            "/goods/normal/skus" -> {
                catalogReads.add(path)
                skuRows ?: """[{"skuId":"1","name":"$modeName","price":"4.00","unit":$minutes,"scanAvailable":true,"stockState":1}]"""
            }
            "/goods/normal/details" -> {
                catalogReads.add(path)
                val rem = postPayRemainingSeconds
                if (rem != null && sync in calls) {
                    """{"goodsId":"2345","payment":"before","isBluetooth":0,
                        "orgId":"1234","imei":"fixture-imei","available":false,"remainingSeconds":$rem,
                        "deviceErrorCode":5066,"deviceErrorMsg":"fixture-private"}"""
                } else if (detailCode.isEmpty()) {
                    """{"goodsId":"2345","available":true}"""
                } else {
                    """{"goodsId":"2345","categoryCode":"$detailCode","payment":"before","isBluetooth":0,
                        "orgId":"1234","imei":"fixture-imei","available":true,"remainTime":0}"""
                }
            }
            "/appoint/checkMachineCanUse" -> {
                quoteReads.add(path)
                "true"
            }
            "/trade/preview/v4" -> {
                quoteReads.add(path)
                """{"items":[{"goodsId":"2345","skuId":"1","amount":"$expectedQuantity","num":"$previewNum"$previewItemExtras}],
                    "realPrice":"$expectedPrice"$previewExtras}"""
            }
            "/payChannelRoute/prePay" -> {
                quoteReads.add(path)
                assertEquals(expectedPrice, fields["payPrice"])
                routes
            }
            create -> {
                assertEquals(setOf("items", "promotions", "token"), fields.names())
                assertEquals("fixture-imei", request.headers["imei"])
                assertEquals(detailCode, request.headers["categoryCode"])
                assertEquals(request.headers["timestamp"], request.headers["orderRiskTimestamp"])
                onCreate()
                if (rejectCreate) return@MockEngine respond("""{"code":41,"msg":"fixture rejection"}""")
                if (createTimeout) throw HttpRequestTimeoutException(request)
                """{"orderId":"O1","tradeNo":"T1"}"""
            }
            prepay, status, sync -> {
                assertTrue(fields.getAll("orderNo") == listOf("T1"))
                assertEquals("13", fields["payType"])
                when (path) {
                    prepay -> {
                        assertEquals(expectedAgainFlag, fields["againFlag"])
                        assertEquals(expectedThirdChannel, fields["thirdChannel"])
                        assertEquals(expectedVoucherId, fields["outVoucherId"])
                        beforePrepareResponse()
                        """{"prepayParam":"${fixtureOrder()}"}"""
                    }
                    sync -> "true"
                    else -> paid.toString()
                }
            }
            detail -> {
                assertTrue(fields.getAll("orderId") == listOf("O1"))
                """{"id":"${if (wrongOrder) "O2" else "O1"}","orderStatus":$orderStatus}"""
            }
            cancel -> {
                assertTrue(fields.getAll("orderId") == listOf("O1"))
                return@MockEngine respond(cancelResponse())
            }
            else -> fail("Unexpected mock route")
        }
        respond("""{"code":0,"data":$data}""")
    })
    private val secure = InMemorySecureStorage()
    private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { UjsBoxCache.Schema.create(it) }
    private val cache = NamespacedCacheStore(driver)
    private val diagnostics = DiagnosticLogStore()
    private val events get() = diagnostics.entries.value.map { it.message }.filterNot { it.startsWith("endpoint=") }
    private fun repository(provider: WasherOrderAuthority? = authority): PangguaiRepository {
        val transport = IsolatedHttpClient(NetworkNamespace.PANGGUAI, http, ConstantCookiesStorage())
        return PangguaiRepository(QiekjApiClient(transport, QiekjRequestSigner("fixture"), provider, diagnostics = diagnostics),
            secure, cache, orderPollDelayMillis = 0L)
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

    @Test fun codedHairDryerChecksAndPaysForOneOutletTierWithoutPickup() = runBlocking {
        verifyDryerCheckout("03", timed = true)
    }

    @Test fun unclassifiedOutletUsesStructuralTiersThenRequiresFreshHairDryerDetails() = runBlocking {
        verifyDryerCheckout("03", timed = true, sparse = true)
    }

    @Test fun timedClothesDryerPaysForMinutesAndSchedulesPickup() = runBlocking {
        verifyDryerCheckout("02", timed = true)
    }

    @Test fun fixedClothesDryerPaysForOneCycleAndSchedulesPickup() = runBlocking {
        verifyDryerCheckout("02", timed = false)
    }

    private suspend fun verifyDryerCheckout(code: String, timed: Boolean, sparse: Boolean = false) {
        useSharedRiskSign = true
        historyCategory = ""
        historyCode = code.takeUnless { sparse }
        detailCode = historyCode.orEmpty()
        modeName = if (code == "03") "左边1号" else "标准烘干"
        if (timed) {
            expectedQuantity = 5
            expectedPrice = "0.80"
            prepayAmount = expectedPrice
            previewNum = if (sparse) "1" else "5"
            val tiers = """[{"time":5,"price":0.8},{"time":1,"price":0.17,"status":null}]"""
            val attrs = if (sparse) """{"perPrice":$tiers}""" else """{"amount":{"perPrice":$tiers}}"""
            skuRows = """[{"skuId":"1","name":"$modeName","price":0.2,"unit":1,"extAttr":$attrs}]"""
        }
        repo.handle(PangguaiUiEvent.VerifySmsLogin("fixture-a", "fixture-code"))
        repo.handle(PangguaiUiEvent.OpenCatalog("2345"))
        repo.loadPendingCatalog()
        val catalog = assertNotNull(content.catalog)
        assertTrue(catalog.directPaymentAvailable)
        assertEquals(if (sparse) listOf("/goods/normal/details", "/goods/normal/skus") else listOf("/goods/normal/skus"),
            catalogReads.toList())
        assertEquals(if (timed) listOf("1 分钟", "5 分钟") else listOf("约 35 分钟"), catalog.options.map { it.durationText })
        val option = catalog.options.last()
        assertEquals(modeName, option.title)
        assertEquals("¥$expectedPrice", option.priceText)
        assertTrue(option.supportsSinglePayment)
        assertEquals(expectedQuantity, option.quoteItem?.quantity)
        assertEquals(if (code == "03") 0 else if (timed) 5 else 35, option.pickupMinutes)
        detailCode = code
        repo.handle(PangguaiUiEvent.SelectService(option))
        assertEquals(code == "02", content.catalog?.canSetPickup)
        repo.checkSelectedPrice(option)
        assertEquals("实付 ¥$expectedPrice · 支持支付宝付款", content.catalog?.priceNotice)
        val preview = listOf("/trade/preview/v4", "/payChannelRoute/prePay")
        assertEquals(preview, quoteReads.toList())
        assertTrue(calls.isEmpty())
        postPayRemainingSeconds = 240
        pay(option)
        assertEquals(preview + preview, quoteReads.toList())
        assertEquals(paidFlow, calls.toList())
        assertEquals(WasherCheckoutStage.PAID, checkout.stage)
        assertEquals("¥$expectedPrice", checkout.priceText)
        val device = content.devices.single()
        assertTrue(device.isSaved)
        if (code == "03") {
            assertEquals("付款成功，已通知设备启动，请查看设备状态。", checkout.message)
            assertNull(device.reminder)
            assertTrue(repo.reminderPlan.value.alerts.isEmpty())
        } else {
            assertEquals("付款成功，已通知设备启动并同步倒计时。", checkout.message)
            assertTrue(assertNotNull(device.reminder).isPickup)
        }
    }

    @Test fun missingWasherNameResolvesFromDetailsBeforeCheckout() = runBlocking {
        verifyCategoryRecovery("", "00", "洗衣机")
    }

    @Test fun nonstandardShoeWasherNameResolvesFromDetailsBeforeCheckout() = runBlocking {
        verifyCategoryRecovery("滚筒", "01", "滚筒")
    }

    private suspend fun verifyCategoryRecovery(label: String, code: String, expectedLabel: String) {
        historyCategory = label
        detailCode = code
        modeName = "大物洗 60min"
        minutes = 60
        postPayRemainingSeconds = 1800
        val details = "/goods/normal/details"
        val skus = "/goods/normal/skus"
        val first = open()
        assertEquals(listOf(details, skus), catalogReads.toList())
        assertEquals("大物洗", first.title)
        assertEquals("约 60 分钟", first.durationText)
        assertEquals("1", assertNotNull(first.quoteItem).id)
        assertEquals(code, content.devices.single().categoryCode)
        assertEquals(expectedLabel, content.devices.single().categoryLabel)
        assertFalse(content.devices.single().isSaved)
        // A new repository and a sparse history refresh still have the resolved metadata.
        repo = repository()
        repo.handle(PangguaiUiEvent.Refresh)
        val option = loadOption(available = true)
        assertEquals(listOf(details, skus, skus), catalogReads.toList())
        repo.handle(PangguaiUiEvent.SelectService(option))
        assertTrue(assertNotNull(content.catalog).canSetPickup)
        repo.checkSelectedPrice(option)
        assertEquals("实付 ¥4.00 · 支持支付宝付款", content.catalog?.priceNotice)
        assertEquals(listOf("/appoint/checkMachineCanUse", "/trade/preview/v4", "/payChannelRoute/prePay"), quoteReads.toList())
        assertTrue(calls.isEmpty())
        pay(option)
        assertEquals(paidFlow, calls.toList())
        assertEquals(WasherCheckoutStage.PAID, checkout.stage)
        assertTrue(content.devices.single().isSaved)
        assertEquals(code, content.devices.single().categoryCode)
    }

    @Test fun paymentRouteForwardsOnlyItsOwnIdentifiersEvenWithDifferentPreviewIds() = runBlocking {
        previewExtras = ""","outVoucherId":"preview-id""""
        previewItemExtras = ""","outVoucherId":"item-id""""
        routes = """[
            {"method":"13","disabled":true,"outVoucherId":"disabled"},
            {"method":"13","autoPayState":1,"outVoucherId":"recurring"},
            {"method":"13","thirdChannel":"fixture-channel","outVoucherId":"route-id"},
            {"method":"13","outVoucherId":"second-id"}
        ]"""
        expectedThirdChannel = "fixture-channel"
        expectedVoucherId = "route-id"
        pay(open())
        assertEquals(paidFlow, calls.toList())
        assertEquals(WasherCheckoutStage.PAID, checkout.stage)
    }

    @Test fun plainAlipayRouteTakesPriorityOverRoutesWithEitherIdentifier() = runBlocking {
        routes = """[
            {"method":"13","outVoucherId":"voucher"},
            {"method":"13","thirdChannel":"fixture-channel"},
            {"method":"13","thirdChannel":"","outVoucherId":""}
        ]"""
        pay(open())
        assertEquals(paidFlow, calls.toList())
        assertEquals(WasherCheckoutStage.PAID, checkout.stage)
    }

    @Test fun resumedOutletKeepsRouteIdentifierAndPickupPolicyAcrossRestart() = runBlocking {
        historyCategory = "烘干机"
        detailCode = "03"
        skuRows = """[{"skuId":"1","name":"左侧","price":0.2,"extAttr":{"perPrice":[{"time":1,"price":4}]}}]"""
        routes = """[{"method":"13","outVoucherId":"route-id"}]"""
        expectedVoucherId = "route-id"
        postPayRemainingSeconds = 60
        paid = false
        sdkResult = { "6001" }
        pay(open())
        assertEquals(WasherCheckoutStage.PENDING, checkout.stage)

        repo = repository()
        repo.handle(PangguaiUiEvent.Refresh)
        repo.handle(PangguaiUiEvent.OpenPayment)
        repo.handle(PangguaiUiEvent.CheckPayment(checkout))
        assertTrue(checkout.canResume)
        expectedAgainFlag = "1"
        sdkResult = {
            paid = true
            "9000"
        }
        repo.handle(PangguaiUiEvent.ResumePayment(checkout, cashier))
        assertEquals(WasherCheckoutStage.PAID, checkout.stage)
        assertEquals(1, calls.count { it == create })
        assertEquals(2, calls.count { it == prepay })
        assertNull(content.devices.single().reminder)
    }

    @Test fun freshDryerCodeOverridesWasherLabelAndSkipsAppointments() = runBlocking {
        useSharedRiskSign = true
        detailCode = "02"
        pay(open())
        assertEquals(listOf("/trade/preview/v4", "/payChannelRoute/prePay"), quoteReads.toList())
        assertEquals(paidFlow, calls.toList())
        assertEquals(WasherCheckoutStage.PAID, checkout.stage)
    }

    @Test fun freshShoeWasherCodeOverridesDryerLabelAndRequiresAppointmentCheck() = runBlocking {
        useSharedRiskSign = true
        historyCategory = "烘干机"
        detailCode = "01"
        pay(open())
        assertEquals(listOf("/appoint/checkMachineCanUse", "/trade/preview/v4", "/payChannelRoute/prePay"), quoteReads.toList())
        assertEquals(paidFlow, calls.toList())
        assertEquals(WasherCheckoutStage.PAID, checkout.stage)
    }

    @Test fun oneMinuteOutletUsesAuthoritativeHairDryerCodeEvenWhenHistorySaysClothesDryer() = runBlocking {
        historyCategory = "烘干机"
        detailCode = "03"
        skuRows = """[{"skuId":"1","name":"左侧","price":0.2,"extAttr":{"perPrice":[{"time":1,"price":4}]}}]"""
        postPayRemainingSeconds = 60
        val option = open()
        assertEquals(1, option.pickupMinutes)
        pay(option)
        assertEquals(paidFlow, calls.toList())
        assertEquals(WasherCheckoutStage.PAID, checkout.stage)
        assertNull(content.devices.single().reminder)
    }

    @Test fun timedClothesDryerWithWasherLabelUsesTierMinutesForPickup() = runBlocking {
        detailCode = "02"
        expectedQuantity = 5
        skuRows = """[{"skuId":"1","name":"烘干","price":0.2,"extAttr":{"perPrice":[{"time":5,"price":4}]}}]"""
        val option = open()
        assertEquals(0, option.pickupMinutes)
        pay(option)
        assertEquals(paidFlow, calls.toList())
        assertTrue(assertNotNull(content.devices.single().reminder).isPickup)
    }

    @Test fun freshHairDryerCodeRejectsFixedCycleEvenWhenQuantityIsOne() = runBlocking {
        val option = open()
        detailCode = "03"
        pay(option)
        assertTrue(calls.isEmpty())
        assertEquals(listOf("quote_start", "quote_reject"), events)
        assertTrue(quoteReads.isEmpty())
        assertEquals(WasherCheckoutStage.FAILED, checkout.stage)
    }

    @Test fun oneMinuteTierCannotBeUsedAsASingleWashCycle() = runBlocking {
        val mode = assertNotNull(WasherItem.from("1", "0.20", quantity = 1, isTier = true))
        for (code in listOf("00", "01")) {
            val result = WasherQuote { path, _ ->
                assertEquals("goods/normal/details", path)
                Json.parseToJsonElement("""{"goodsId":"2345","categoryCode":"$code","payment":"before"}""")
            }.check("2345", mode)
            assertNull(result.purchase)
        }
    }

    @Test fun unclassifiedOutletRequiresAnAvailablePrepaidDeviceBeforePreview() = runBlocking {
        val mode = assertNotNull(WasherItem.from("1", "0.80", quantity = 5))
        fun details(
            goods: String = "2345", code: String = "03", payment: String = "before",
            bluetooth: String = "0", extra: String = "",
        ) = """{"goodsId":"$goods","categoryCode":"$code","payment":"$payment","isBluetooth":$bluetooth$extra}"""
        for (invalid in listOf(
            details(goods = "9999"), details(payment = "after"),
            details(bluetooth = "1"), details(bluetooth = "{}"),
            details(extra = ""","available":false"""),
            details(extra = ""","deviceErrorCode":"5023""""),
            details(extra = ""","deviceErrorMsg":"设备故障""""),
            details(extra = ""","remainingSeconds":1"""),
            details(extra = ""","endUseTime":${System.currentTimeMillis() + MINUTE_MS}"""),
        ) + listOf("00", "01", "04", "05", "08", "11", "99", "").map { details(code = it) }) {
            val result = WasherQuote { path, _ ->
                assertEquals("goods/normal/details", path)
                Json.parseToJsonElement(invalid)
            }.check("2345", mode)
            assertNull(result.purchase)
        }
    }

    @Test fun wrongTierOrTotalCannotReachPaymentRouting() = runBlocking {
        fun item(goods: String = "2345", amount: Int = 5, num: Int = 5, soldType: Int = 1) =
            """{"goodsId":"$goods","skuId":"1","amount":"$amount","num":"$num","soldType":"$soldType"}"""
        suspend fun verifyBlocked(
            items: String = item(), price: String = "0.80", total: String = price,
        ) {
            val mode = assertNotNull(WasherItem.from("1", price, quantity = 5))
            val result = WasherQuote { path, _ ->
                when (path) {
                    "goods/normal/details" -> Json.parseToJsonElement("""{"goodsId":"2345","categoryCode":"03",
                        "payment":"before","orgId":"1234","imei":"fixture-imei"}""")
                    "trade/preview/v4" -> Json.parseToJsonElement("""{"items":[$items],"realPrice":"$total"}""")
                    else -> fail("Unexpected route: $path")
                }
            }.check("2345", mode)
            assertNull(result.purchase)
        }
        verifyBlocked(item(goods = "9999"))
        verifyBlocked("${item()},${item()}")
        verifyBlocked(item(amount = 1))
        verifyBlocked(item(num = 2))
        verifyBlocked(item(soldType = 2))
        verifyBlocked(total = "1.00")
        verifyBlocked(price = "0.00")
    }

    @Test fun washerWithNoCatalogDurationCanStillUseLivePickupTime() = runBlocking {
        minutes = 0
        postPayRemainingSeconds = 1800
        val option = open()
        assertEquals(0, option.pickupMinutes)
        pay(option)
        assertTrue(assertNotNull(content.devices.single().reminder).isPickup)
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
        val pendingAfterFourPolls = listOf("authorize", create, prepay, "cashier", "launch",
            status, detail, status, detail, status, detail, status, detail)
        pay(open())
        assertEquals(WasherCheckoutStage.PENDING, checkout.stage)
        assertTrue(checkout.canResume)
        assertTrue(checkout.canCancel)
        assertEquals(pendingAfterFourPolls, calls.toList())
        repo.handle(PangguaiUiEvent.DismissCheckout(checkout))
        assertNull(content.payment)
        assertEquals(WasherCheckoutStage.PENDING, content.pendingPayment?.stage)
        repo.handle(PangguaiUiEvent.OpenPayment)
        repo.handle(PangguaiUiEvent.CheckPayment(checkout))
        assertEquals(WasherCheckoutStage.PENDING, checkout.stage)
        assertEquals(pendingAfterFourPolls + status + detail, calls.toList())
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
        assertEquals(pendingAfterFourPolls + status + detail + status + sync, calls.toList())
    }

    @Test fun sdkCancellationIsPendingUntilMerchantClosesOrder() = runBlocking<Unit> {
        sdkResult = { "6001" }
        paid = false
        val afterCancel = listOf("authorize", create, prepay, "cashier", "launch", status, detail)
        pay(open())
        assertEquals(WasherCheckoutStage.PENDING, checkout.stage)
        orderStatus = 1
        repo.handle(PangguaiUiEvent.CheckPayment(checkout))
        assertEquals(WasherCheckoutStage.CANCELLED, checkout.stage)
        repo.handle(PangguaiUiEvent.DismissCheckout(checkout))
        assertNull(content.payment)
        assertNull(content.pendingPayment)
        assertEquals(afterCancel + status + detail, calls.toList())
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
        assertEquals("prepay_reject", events.last())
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
        assertEquals(listOf("location_request", "location_missing"), events.takeLast(2))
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
        assertEquals(listOf("authorize", create, prepay, "cashier", "launch",
            status, detail, status, detail, status, detail, status, detail), calls.toList())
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
        assertEquals(listOf("authorize", create, status, sync), calls.toList())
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
        sdkResult = { "6001" }
        pay(open())
        assertEquals(WasherCheckoutStage.PENDING, checkout.stage)
        assertEquals(listOf("authorize", create, prepay, "cashier", "launch", status, detail), calls.toList())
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
        sdkResult = { "6001" }
        pay(open())
        repo = repository(null)
        repo.handle(PangguaiUiEvent.Refresh)
        assertFalse(assertNotNull(content.pendingPayment).canCheck)
        assertEquals(listOf("authorize", create, prepay, "cashier", "launch", status, detail), calls.toList())
    }

    @Test fun sharedRiskSigningSyncsDeviceAndStartsAutoLaundryCountdown() = runBlocking<Unit> {
        useSharedRiskSign = true
        postPayRemainingSeconds = 1800
        pay(open())
        assertEquals(WasherCheckoutStage.PAID, checkout.stage)
        assertEquals(paidFlow, calls.toList())
        val device = content.devices.single { it.deviceId == "2345" }
        assertTrue(device.canFollow && !device.hasFault)
        assertEquals(30, device.remainingMinutes)
        assertEquals(listOf("quote_start", "quote_ok", "location_request", "location_ok", "create_order",
            "prepay_ok", "cashier_launch", "cashier_return", "reconcile_result status=PAID",
            "sync_result device=true timer=true"), events)
        val log = diagnostics.exportText()
        for (secret in listOf("fixture", "2345", "32.198000", "119.512000", "4.00", "O1", "T1", "biz_content", "sign=")) {
            assertFalse(secret in log)
        }
        val reminder = assertNotNull(device.reminder)
        assertTrue(reminder.isPickup)
        assertFalse(reminder.manual)
        assertEquals(2, repo.reminderPlan.value.alerts.size)
    }

    @Test fun unpaidOrderCanResumeWithAgainFlagOrBeCancelledCleanly() = runBlocking<Unit> {
        sdkResult = { "6001" }
        paid = false
        pay(open())
        assertEquals(WasherCheckoutStage.PENDING, checkout.stage)
        assertTrue(checkout.canResume)
        assertTrue(checkout.canCancel)

        expectedAgainFlag = "1"
        repo.handle(PangguaiUiEvent.ResumePayment(checkout, cashier))
        assertEquals(WasherCheckoutStage.PENDING, checkout.stage)

        repo.handle(PangguaiUiEvent.CancelPayment(checkout))
        assertEquals(WasherCheckoutStage.CANCELLED, checkout.stage)
        assertEquals("cancel_result stage=CANCELLED", events.last())
        assertEquals(2, events.count { it == "cashier_return" })
        repo.handle(PangguaiUiEvent.DismissCheckout(checkout))
        assertNull(content.payment)
        assertNull(content.pendingPayment)
        assertEquals(1, calls.count { it == create })
        assertEquals(2, calls.count { it == prepay })
        assertEquals(1, calls.count { it == cancel })
    }
}
