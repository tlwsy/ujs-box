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
import io.ktor.client.plugins.cookies.ConstantCookiesStorage
import io.ktor.http.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import kotlin.test.*

class LaundryCatalogFlowTest {
    private val nqt = "abc12345-6789-4abc-8def-0123456789aB"
    private val scan = PangguaiUiEvent.BindDeviceByQr("https://h5.qiekj.com/skip?NQT=$nqt")
    private val history = """[
        {"goodsId":"2345","goodsName":"washer","categoryName":"洗衣机","available":true,"NQT":"$nqt"},
        {"goodsId":"3456","goodsName":"other","categoryName":"洗衣机","available":true}
    ]"""
    private val skuPath = "/goods/normal/skus"
    private val success = """{"code":0,"data":[
        {"skuId":"1","name":"标准洗","price":"4.00","unit":35,"scanAvailable":true,"stockState":1}
    ]}"""
    private var skuResponse: suspend () -> String = { success }
    private val detailsPath = "/goods/normal/details"
    private val availabilityPath = "/appoint/checkMachineCanUse"
    private val previewPath = "/trade/preview/v4"
    private val channelPath = "/payChannelRoute/prePay"
    private val pricePaths = listOf(skuPath, detailsPath, availabilityPath, previewPath, channelPath)
    private var modeAvailable = true
    private var quotedSku = "1"
    private var quotedPrice = "4.00"
    private val singleChannel = """{"code":0,"data":[{"method":"13","autoPayState":"0"}]}"""
    private var channelResponse: suspend () -> String = { singleChannel }

    private val engine = MockEngine { request ->
        val path = request.url.encodedPath
        assertEquals("https://userapi.qiekj.com$path", request.url.toString())
        val fields = parseQueryString(request.body.toByteArray().decodeToString())
        if (path in pricePaths) {
            assertEquals(HttpMethod.Post, request.method)
            assertEquals(ContentType.Application.FormUrlEncoded, request.body.contentType?.withoutParameters())
            assertNull(request.headers["NQT"])
            assertFalse(request.headers.entries().toString().contains(nqt, ignoreCase = true))
            assertNull(fields["NQT"])
            assertEquals("fixture-session", request.headers["Authorization"])
            assertEquals(listOf("fixture-session"), fields.getAll("token"))
        }
        when (path) {
            "/user/reg" -> respond("""{"code":0,"data":{"token":"fixture-session"}}""")
            "/user/balance" -> respond("""{"code":0,"data":{"tokenCoin":250}}""")
            "/goods/latestUsed" -> respond("""{"code":0,"data":$history}""")
            skuPath -> {
                assertEquals(setOf("goodsId", "token"), fields.names())
                assertEquals(listOf("2345"), fields.getAll("goodsId"))
                respond(skuResponse())
            }
            detailsPath -> {
                assertEquals(listOf("2345"), fields.getAll("goodsId"))
                respond("""{"code":0,"data":{
                    "goodsId":"2345","categoryCode":"00","payment":"before","isBluetooth":0,
                    "orgId":"1234","imei":"fixture-imei","remainTime":0
                }}""")
            }
            availabilityPath -> {
                assertEquals(listOf("1"), fields.getAll("skuId"))
                respond("""{"code":0,"data":$modeAvailable}""")
            }
            previewPath -> {
                val items = assertNotNull(fields.getAll("items")).single()
                val item = Json.parseToJsonElement(items).jsonArray.single().jsonObject
                assertEquals("2345", item.getValue("goodsId").jsonPrimitive.content)
                assertEquals("1", item.getValue("skuId").jsonPrimitive.content)
                assertEquals("1", item.getValue("amount").jsonPrimitive.content)
                assertEquals(listOf("[]"), fields.getAll("promotions"))
                assertEquals(listOf("0"), fields.getAll("isAutoSelectPromotion"))
                respond("""{"code":0,"data":{
                    "items":[{"goodsId":"2345","skuId":"$quotedSku","amount":"1"}],"realPrice":"$quotedPrice"
                }}""")
            }
            channelPath -> {
                assertEquals("2345", fields["goodsId"])
                assertEquals("1234", fields["shopId"])
                assertEquals("4.00", fields["payPrice"])
                assertEquals("0", fields["useTicket"])
                assertNull(fields["orderNo"])
                respond(channelResponse())
            }
            else -> fail("Unexpected route: $path")
        }
    }
    private val http = HttpClient(engine)
    private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { UjsBoxCache.Schema.create(it) }
    private val cache = NamespacedCacheStore(driver)
    private val api = QiekjApiClient(IsolatedHttpClient(NetworkNamespace.PANGGUAI, http, ConstantCookiesStorage()), null)
    private val secure = InMemorySecureStorage()
    private val repo = PangguaiRepository(api, secure, cache)
    private val content get() = assertIs<PangguaiUiState.Content>(repo.state.value)
    private val catalog get() = assertNotNull(content.catalog)
    private var loginRequests = 0
    private val paths get() = engine.requestHistory.drop(loginRequests).map { it.url.encodedPath }

    @BeforeTest fun signIn() = runBlocking<Unit> {
        repo.handle(PangguaiUiEvent.VerifySmsLogin("fixture-phone", "fixture-code"))
        assertIs<PangguaiAuthState.SignedIn>(repo.authState.value)
        loginRequests = engine.requestHistory.size
    }

    @AfterTest fun close() {
        http.close()
        cache.close()
    }

    private suspend fun open(event: PangguaiUiEvent = PangguaiUiEvent.OpenCatalog("2345")) {
        val before = paths
        repo.handle(event)
        assertEquals(before, paths)
        assertEquals("2345", catalog.deviceId)
        assertTrue(catalog.loading)
        assertFalse(catalog.canSetPickup)
    }

    private suspend fun loadOption(): LaundryServiceOption {
        repo.loadPendingCatalog()
        assertFalse(catalog.loading)
        assertNull(catalog.errorMessage)
        assertNull(catalog.selected)
        return catalog.options.single()
    }

    private suspend fun checkPrice() {
        open()
        val option = loadOption()
        repo.handle(PangguaiUiEvent.SelectService(option))
        repo.checkSelectedPrice(option)
        assertFalse(catalog.checkingPrice)
        assertTrue(repo.reminderPlan.value.alerts.isEmpty())
    }

    @Test fun singlePaymentRouteIsOnlyAPreview() = runBlocking {
        checkPrice()
        val notice = assertNotNull(catalog.priceNotice)
        assertContains(notice, "¥4.00")
        assertContains(notice, "支付宝")
        assertEquals(pricePaths, paths)
    }

    @Test fun unavailableModeCannotProceedToQuote() = runBlocking {
        modeAvailable = false
        checkPrice()
        assertEquals(pricePaths.take(3), paths)
        assertContains(catalog.priceNotice.orEmpty(), "不可用")
    }

    @Test fun priceChangeStopsBeforePaymentChannelLookup() = runBlocking {
        quotedPrice = "5.00"
        checkPrice()
        assertEquals(pricePaths.take(4), paths)
        assertContains(catalog.priceNotice.orEmpty(), "¥5.00")
    }

    @Test fun wrongSkuStopsBeforePaymentChannelLookup() = runBlocking {
        quotedSku = "2"
        checkPrice()
        assertEquals(pricePaths.take(4), paths)
        assertContains(catalog.priceNotice.orEmpty(), "不符")
    }

    @Test fun recurringPaymentIsNotASinglePaymentChannel() = runBlocking {
        channelResponse = { """{"code":0,"data":[{"method":"13","autoPayState":1}]}""" }
        checkPrice()
        assertEquals(pricePaths, paths)
        assertFalse(catalog.priceNotice.orEmpty().contains("支持支付宝"))
    }

    @Test fun alipayRouteWithVoucherIdentifierStillOffersDirectPayment() = runBlocking {
        channelResponse = { """{"code":0,"data":[{"method":"13","outVoucherId":"voucher"}]}""" }
        checkPrice()
        assertEquals(pricePaths, paths)
        assertContains(catalog.priceNotice.orEmpty(), "支持支付宝")
    }

    @Test fun quoteCompletingAfterDismissalDoesNotReopenCatalog() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        channelResponse = { started.complete(Unit); release.await(); singleChannel }
        open()
        val option = loadOption()
        repo.handle(PangguaiUiEvent.SelectService(option))
        withTimeout(5_000) {
            val pending = launch { repo.checkSelectedPrice(option) }
            try {
                started.await()
                assertTrue(catalog.checkingPrice)
                repo.checkSelectedPrice(option)
                repo.handle(PangguaiUiEvent.CloseCatalog)
            } finally {
                release.complete(Unit)
            }
            pending.join()
        }
        assertNull(content.catalog)
        assertEquals(pricePaths, paths)
    }

    private suspend fun handleOffline(event: PangguaiUiEvent) {
        val before = paths
        repo.handle(event)
        assertEquals(before, paths)
        assertTrue(repo.reminderPlan.value.alerts.isEmpty())
        val page = repo.state.value
        if (page is PangguaiUiState.Content) assertTrue(page.devices.none { it.reminder != null })
    }

    private fun assertSimulatedCheckout(option: LaundryServiceOption, stage: WasherCheckoutStage): WasherCheckout {
        val checkout = assertNotNull(catalog.checkout)
        assertEquals(stage, checkout.stage)
        assertTrue(checkout.simulated)
        assertEquals(catalog.deviceName, checkout.deviceName)
        assertEquals(option.title, checkout.modeName)
        assertEquals(option.priceText, checkout.priceText)
        return checkout
    }

    private suspend fun startSimulation(option: LaundryServiceOption): WasherCheckout {
        assertTrue(option.canSimulatePayment)
        handleOffline(PangguaiUiEvent.SimulatePayment(option))
        return assertSimulatedCheckout(option, WasherCheckoutStage.CASHIER)
    }

    @Test fun simulatedPaymentOpensOneCashierAndCanBePaidAndDismissed() = runBlocking {
        open()
        val option = loadOption()
        val cashier = startSimulation(option)
        handleOffline(PangguaiUiEvent.SimulatePayment(option))
        assertSame(cashier, catalog.checkout)

        handleOffline(PangguaiUiEvent.SimulationResult(cashier, WasherSimulationResult.SUCCESS))
        val paid = assertSimulatedCheckout(option, WasherCheckoutStage.PAID)
        handleOffline(PangguaiUiEvent.DismissCheckout(paid))
        assertNull(catalog.checkout)
        assertEquals(listOf(skuPath), paths)
    }

    @Test fun lateSuccessFromCancelledCashierCannotPayAnotherAttemptForTheSameMode() = runBlocking {
        open()
        val option = loadOption()
        val first = startSimulation(option)
        handleOffline(PangguaiUiEvent.SimulationResult(first, WasherSimulationResult.CANCEL))
        val cancelled = assertSimulatedCheckout(option, WasherCheckoutStage.CANCELLED)
        handleOffline(PangguaiUiEvent.DismissCheckout(cancelled))
        assertNull(catalog.checkout)

        val current = startSimulation(option)
        assertNotSame(first, current)
        handleOffline(PangguaiUiEvent.SimulationResult(first, WasherSimulationResult.SUCCESS))
        assertSame(current, catalog.checkout)
        handleOffline(PangguaiUiEvent.SimulationResult(current, WasherSimulationResult.SUCCESS))
        assertSimulatedCheckout(option, WasherCheckoutStage.PAID)
        assertEquals(listOf(skuPath), paths)
    }

    @Test fun pendingSimulationIsPaidByRecheckingThatCheckoutOffline() = runBlocking {
        open()
        val option = loadOption()
        val cashier = startSimulation(option)
        handleOffline(PangguaiUiEvent.SimulationResult(cashier, WasherSimulationResult.PENDING))
        val pending = assertSimulatedCheckout(option, WasherCheckoutStage.PENDING)
        handleOffline(PangguaiUiEvent.SimulatePayment(option))
        assertSame(pending, catalog.checkout)

        handleOffline(PangguaiUiEvent.CheckPayment(pending))
        val paid = assertSimulatedCheckout(option, WasherCheckoutStage.PAID)
        handleOffline(PangguaiUiEvent.DismissCheckout(paid))
        assertNull(catalog.checkout)
        assertEquals(listOf(skuPath), paths)
    }

    @Test fun signOutInvalidatesSimulationAndPendingRecheck() = runBlocking {
        open()
        val option = loadOption()
        val cashier = startSimulation(option)
        handleOffline(PangguaiUiEvent.SimulationResult(cashier, WasherSimulationResult.PENDING))
        val pending = assertSimulatedCheckout(option, WasherCheckoutStage.PENDING)
        repo.handle(PangguaiUiEvent.SignOut)

        handleOffline(PangguaiUiEvent.CheckPayment(pending))
        handleOffline(PangguaiUiEvent.SimulationResult(cashier, WasherSimulationResult.SUCCESS))
        handleOffline(PangguaiUiEvent.SimulatePayment(option))
        assertEquals(PangguaiAuthState.SignedOut, repo.authState.value)
        assertEquals(PangguaiUiState.Empty, repo.state.value)
        assertEquals(listOf(skuPath), paths)
    }

    @Test fun zeroPriceCannotStartSimulation() = runBlocking {
        skuResponse = { success.replace("4.00", "0.00") }
        open()
        val option = loadOption()
        assertEquals("¥0.00", option.priceText)
        assertFalse(option.canSimulatePayment)
        handleOffline(PangguaiUiEvent.SimulatePayment(option))
        assertNull(catalog.checkout)
        assertEquals(listOf(skuPath), paths)
    }

    @Test fun identicalReloadedSkuCannotBeSimulatedWithTheOldOption() = runBlocking {
        open()
        val old = loadOption()
        repo.handle(PangguaiUiEvent.CloseCatalog)
        open()
        val current = loadOption()
        handleOffline(PangguaiUiEvent.SimulatePayment(old))
        assertNull(catalog.checkout)
        startSimulation(current)
        assertEquals(listOf(skuPath, skuPath), paths)
    }

    @Test fun onlyExplicitTimerStartSchedulesManualPickupWithoutOrdering() = runBlocking {
        open()
        assertNull(catalog.handoff)
        val option = loadOption()
        assertEquals(listOf(skuPath), paths)
        assertEquals("标准洗", option.title)
        assertEquals("¥4.00", option.priceText)
        assertContains(option.durationText, "35")
        assertFalse(catalog.canSetPickup)

        repo.handle(PangguaiUiEvent.SelectService(option))
        assertSame(option, catalog.selected)
        assertTrue(catalog.canSetPickup)
        assertTrue(repo.reminderPlan.value.alerts.isEmpty())
        assertTrue(content.devices.none { it.reminder != null })

        repo.handle(PangguaiUiEvent.StartModeTimer(option))
        assertNull(content.catalog)
        assertEquals(2, repo.reminderPlan.value.alerts.size)
        val timer = assertNotNull(content.devices.single { it.deviceId == "2345" }.reminder)
        assertTrue(timer.manual && timer.isPickup)
        assertEquals(listOf(skuPath), paths)
    }

    private suspend fun loadFailure() {
        skuResponse = { """{"code":1,"msg":"fixture-rejected"}""" }
        open()
        repo.loadPendingCatalog()
        assertFalse(catalog.loading)
        assertFalse(catalog.errorMessage.isNullOrBlank())
        assertTrue(catalog.options.isEmpty())
        assertFalse(catalog.canSetPickup)
        assertIs<PangguaiAuthState.SignedIn>(repo.authState.value)
    }

    @Test fun failedReadCanBeRetriedInPlace() = runBlocking {
        loadFailure()
        skuResponse = { success }
        open()
        loadOption()
        assertEquals(listOf(skuPath, skuPath), paths)
    }

    @Test fun failedReadCanBeDismissed() = runBlocking {
        loadFailure()
        repo.handle(PangguaiUiEvent.CloseCatalog)
        assertNull(content.catalog)
        assertEquals(listOf(skuPath), paths)
    }

    @Test fun emptyCatalogOffersNoPickup() = runBlocking {
        skuResponse = { """{"code":0,"data":[]}""" }
        open()
        repo.loadPendingCatalog()
        assertFalse(catalog.loading)
        assertNull(catalog.errorMessage)
        assertTrue(catalog.options.isEmpty())
        assertFalse(catalog.canSetPickup)
        assertTrue(repo.reminderPlan.value.alerts.isEmpty())
    }

    @Test fun coldScanPinsNewAndExistingMachinesWithoutLosingDiskBindingsOrOrdering() = runBlocking {
        val store = DefaultPangguaiDeviceStore(secure, cache)
        store.pin(LaundryDeviceSummary("4567", "saved", false, null))
        val cold = PangguaiRepository(api, secure, cache)
        val qr = PangguaiUiEvent.BindDeviceByQr("https://qiekj.com/goods/2345")
        repeat(2) {
            cold.handle(qr)
            assertEquals(PangguaiAuthState.SignedIn, cold.authState.value)
            assertTrue(assertNotNull(assertIs<PangguaiUiState.Content>(cold.state.value).catalog).loading)
            cold.loadPendingCatalog()
            val page = assertIs<PangguaiUiState.Content>(cold.state.value)
            assertEquals(listOf("2345", "4567"), page.devices.filter { it.isSaved }.map { it.deviceId })
            val modes = assertNotNull(page.catalog)
            assertEquals("2345", modes.deviceId)
            assertEquals(1, modes.options.size)
            assertFalse(modes.loading)
            assertNull(page.payment)
            assertNull(modes.selected)
        }
        store.restore(0)
        assertEquals(listOf("2345", "4567"), store.saved.map { it.deviceId })
        assertEquals(2, paths.count { it == skuPath })
        assertTrue(paths.all { it == detailsPath || it == skuPath })
    }

    @Test fun signedOutScanSurvivesRefreshAndResumesOnceAfterSmsLogin() = runBlocking {
        repo.handle(PangguaiUiEvent.SignOut)
        repo.handle(scan)
        repo.handle(PangguaiUiEvent.Refresh)
        assertNull(cache.read(StorageNamespace.PANGGUAI, "bound_devices"))
        assertTrue(paths.isEmpty())
        val login = PangguaiUiEvent.VerifySmsLogin("fixture-phone", "fixture-code")
        repo.handle(login)
        assertEquals("2345", catalog.deviceId)
        assertTrue(content.devices.first().isSaved)
        assertFalse(catalog.loading)
        assertEquals(1, catalog.options.size)
        assertNull(content.payment)
        assertFalse(nqt in cache.read(StorageNamespace.PANGGUAI, "bound_devices").orEmpty())
        repo.handle(login)
        assertNull(content.catalog)
        repo.handle(PangguaiUiEvent.SignOut)
        repo.handle(scan)
        repo.handle(PangguaiUiEvent.SignOut)
        repo.handle(login)
        assertNull(content.catalog)
        assertEquals(1, paths.count { it == skuPath })
    }

    @Test fun matchedScanGivesOnlyTheScannedMachineAHandoff() = runBlocking {
        open(scan)
        val handoff = assertNotNull(catalog.handoff)
        loadOption()
        assertSame(handoff, catalog.handoff)
        repo.handle(PangguaiUiEvent.OpenCatalog("3456"))
        assertEquals("3456", catalog.deviceId)
        assertTrue(catalog.loading)
        assertNull(catalog.handoff)
        assertEquals(listOf(skuPath), paths)
    }

    @Test fun signOutRevokesHandoffAndDiscardsPendingRead() = runBlocking {
        open(scan)
        val handoff = assertNotNull(catalog.handoff)
        repo.handle(PangguaiUiEvent.SignOut)
        repo.loadPendingCatalog()
        assertNull(handoff.takeLaunchUri())
        assertEquals(PangguaiAuthState.SignedOut, repo.authState.value)
        assertEquals(PangguaiUiState.Empty, repo.state.value)
        assertTrue(repo.reminderPlan.value.alerts.isEmpty())
        assertTrue(paths.isEmpty())
    }

    @Test fun handoffDuringLoadingIsNotAnOrderAndDoesNotLoseTheFailureNotice() = runBlocking {
        open(scan)
        val action = assertNotNull(catalog.handoff)
        assertNotNull(action.takeLaunchUri())
        repo.handle(PangguaiUiEvent.HandoffResult(action, false))
        assertNull(catalog.handoff)
        assertContains(catalog.notice.orEmpty(), "未能打开支付宝")
        loadOption()
        assertContains(catalog.notice.orEmpty(), "未能打开支付宝")
        assertTrue(repo.reminderPlan.value.alerts.isEmpty())
        assertEquals(listOf(skuPath), paths)
    }

    @Test fun acceptedHandoffDoesNotStartOrReplaceAnExistingReminder() = runBlocking {
        repo.handle(PangguaiUiEvent.StartReminder("2345", false, 15))
        val original = repo.reminderPlan.value
        open(scan)
        val action = assertNotNull(catalog.handoff)
        val mode = loadOption()
        repo.handle(PangguaiUiEvent.SelectService(mode))
        assertFalse(catalog.canSetPickup)
        assertNotNull(action.takeLaunchUri())
        repo.handle(PangguaiUiEvent.HandoffResult(action, true))
        assertNull(catalog.handoff)
        assertSame(mode, catalog.selected)
        repo.handle(PangguaiUiEvent.StartModeTimer(mode))
        assertEquals(original, repo.reminderPlan.value)
        assertEquals(listOf(skuPath), paths)
    }

    @Test fun staleOptionCannotSelectOrStartEvenForIdenticalReloadedSkus() = runBlocking {
        open()
        val old = loadOption()
        repo.handle(PangguaiUiEvent.SelectService(old))
        repo.handle(PangguaiUiEvent.CloseCatalog)
        open()
        val current = loadOption()
        repo.handle(PangguaiUiEvent.SelectService(old))
        assertNull(catalog.selected)
        assertFalse(catalog.canSetPickup)
        repo.handle(PangguaiUiEvent.SelectService(current))
        repo.handle(PangguaiUiEvent.StartModeTimer(old))
        assertSame(current, catalog.selected)
        assertTrue(repo.reminderPlan.value.alerts.isEmpty())
    }

    @Test fun lateResponseCannotReopenDismissedCatalog() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        skuResponse = { started.complete(Unit); release.await(); success }
        open()
        withTimeout(5_000) {
            val load = launch { repo.loadPendingCatalog() }
            try {
                started.await()
                repo.loadPendingCatalog()
                repo.handle(PangguaiUiEvent.CloseCatalog)
                assertNull(content.catalog)
            } finally {
                release.complete(Unit)
            }
            load.join()
        }
        assertNull(content.catalog)
        assertEquals(listOf(skuPath), paths)
    }
}
