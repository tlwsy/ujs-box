package com.ujsbox.feature.quzhi

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.ujsbox.core.ble.BleState
import com.ujsbox.core.ble.StubBleClient
import com.ujsbox.core.common.*
import com.ujsbox.core.network.*
import com.ujsbox.core.storage.*
import com.ujsbox.core.storage.db.UjsBoxCache
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.cookies.ConstantCookiesStorage
import io.ktor.http.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlin.test.*
import kotlin.time.Clock
import kotlin.time.Instant

private const val vendor = "98765432109876543210"
private const val other = "98765432109876543211"
private const val device = "fixture-serial"
private const val account = "fixture-account"
private const val started = "2026-01-31 23:59:54"
private const val ended = "2026-02-01 00:00:13"
private const val idle = """{"orderNo":null,"isOwner":true}"""
private const val running = """{"orderNo":"$vendor","snCode":"$device","isOwner":true,"consumeMoney":40}"""
private const val receipt = """{"orderNo":"$vendor","accountId":"$account","deviceSnCode":"$device","consumeDate":"20260131235954"}"""
private fun result(money: String = "0", extra: String = "") =
    """{"orderNo":"$vendor","orderAccountId":"$account","deviceSnCode":"$device","consumeMoney":$money,"consumeDate":"$started"$extra}"""
private fun bill(no: String = vendor, amount: String = "0.04", extra: String = "") =
    """{"consumeBillDTO":{"orderNo":"$no","consumeMoney":"$amount","description":"饮水机:东楼一层","consumeDate":"$started"$extra}}"""

private class WaterFixture {
    val cache = NamespacedCacheStore(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { UjsBoxCache.Schema.create(it) })
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    val logs = DiagnosticLogStore()
    val session = WaterSessionSnapshot("local-order", device, WaterChannel.CLOUD_4G, WaterPhase.RECONCILING,
        WaterStopTrigger.UNKNOWN, 0, 0, Instant.parse("2026-01-31T15:59:54Z").toEpochMilliseconds(), "东楼一层")
    var nowMs = session.startedAtEpochMillis + 19_000L
    var using = idle
    var usingEnvelope: String? = null
    var direct = result()
    var start = "null"
    var startResult = receipt
    var jan = "[]"
    var feb = "[]"
    var detail = "null"
    var failure = ""
    var failureStatus = HttpStatusCode.ServiceUnavailable
    var occupied = false
    val paths = mutableListOf<String>()
    val months = mutableListOf<String>()
    val requestedOrders = mutableListOf<String>()
    val client = HttpClient(MockEngine { req ->
        val path = req.url.encodedPath
        paths.add(path)
        if (failure.isNotEmpty() && path.endsWith(failure)) return@MockEngine respond("{}", failureStatus)
        val data = when (path) {
            "/order/tcpDevice/downRate/rateOrder" -> start
            "/order/tcpDevice/query/downRateResult" -> startResult
            "/order/tcpDevice/query/rateOrder/using" -> {
                usingEnvelope?.let { return@MockEngine respond(it) }
                if (occupied) return@MockEngine respond("""{"success":false,"errorCode":307,"data":$using}""")
                using
            }
            "/order/consumeOrder/result/query" -> {
                val fields = parseQueryString(req.body.toByteArray().decodeToString())
                requestedOrders.add(assertNotNull(fields["orderNo"]))
                direct
            }
            "/order/query/account/bill/list" -> {
                assertEquals("2", req.url.parameters["billRequestType"])
                assertEquals(account, req.url.parameters["accountId"])
                val month = assertNotNull(req.url.parameters["month"])
                months.add(month)
                when (month) {
                    "2026-01" -> jan
                    "2026-02" -> feb
                    else -> fail("Unexpected month")
                }
            }
            "/order/query/account/bill/detail" -> {
                assertEquals(setOf("orderId", "consumeDate"), req.url.parameters.names())
                assertEquals("1234567", req.url.parameters["orderId"])
                assertEquals(started, req.url.parameters["consumeDate"])
                detail
            }
            else -> fail("Unexpected device command or route")
        }
        respond("""{"success":true,"data":$data}""")
    })
    private val api = QzxyCloudClient(IsolatedHttpClient(NetworkNamespace.QUZHI, client, ConstantCookiesStorage()))
    private val secure = InMemorySecureStorage()
    val accounts = QuzhiAccountRepository(api, secure, cache)
    fun newGateway() = QuzhiWaterGateway(api, accounts, cache, diagnostics = logs).also {
        it.clock = object : Clock { override fun now(): Instant = Instant.fromEpochMilliseconds(nowMs) }
    }
    val gateway = newGateway()

    suspend fun seed() {
        secure.write(quzhi, "account", Json.encodeToString(LoginSession("fixture-phone", "fixture-login", "fixture-user", account, "project")))
        cache.write(quzhi, "start-attempt", session.orderId)
    }

    fun saveBinding(local: String = session.orderId, order: String = vendor) {
        cache.write(quzhi, "vendor-order", """{"local":"$local","device":"$device","vendor":"$order","month":"2026-01"}""")
    }

    fun controller(snapshot: WaterSessionSnapshot = session): WaterSessionController {
        cache.write(quzhi, "water-session", Json.encodeToString(snapshot))
        return WaterSessionController(cache, QuzhiModuleEntry(RemoteConfigStore()), StubBleClient(BleState.BluetoothDisabled),
            gateway, scope, accounts, logs)
    }

    suspend fun lookup() = gateway.lookup(session)
    fun assertReadOnly() = assertTrue(paths.none { it.endsWith("rateOrder") || it.contains("closeOrder") })
    fun close() {
        scope.cancel()
        client.close()
        cache.close()
    }
}

private fun waterTest(block: suspend WaterFixture.() -> Unit) = runBlocking {
    val fixture = WaterFixture()
    try { withTimeout(5_000) { fixture.seed(); fixture.block() } } finally { fixture.close() }
}

private suspend fun WaterSessionController.pending(reason: WaterRecoveryReason) =
    state.first { (it as? WaterSessionUiState.ReconcilingUnsettled)?.reason == reason } as WaterSessionUiState.ReconcilingUnsettled

class WaterBillingTest {
    @Test fun nullStartDataGetsOrderFromResultBeforeLookupFailure() = waterTest {
        cache.write(quzhi, "start-attempt", "older")
        failure = "/using"
        assertIs<WaterReply.Unconfirmed>(gateway.start(session))
        assertContains(cache.read(quzhi, "vendor-order").orEmpty(), vendor)
        failure = ""
        using = running
        occupied = true
        val live = assertIs<WaterReply.Dispensing>(gateway.start(session))
        assertEquals(19, live.elapsedSeconds)
        assertEquals(4, live.chargeFen)
        assertEquals(1, paths.count { it.endsWith("/rateOrder") })
        assertEquals(1, paths.count { it.endsWith("/downRateResult") })
    }

    @Test fun initialReceiptSurvivesResultFailure() = waterTest {
        cache.write(quzhi, "start-attempt", "older")
        start = receipt
        failure = "/downRateResult"
        assertIs<WaterReply.Unconfirmed>(gateway.start(session))
        assertContains(cache.read(quzhi, "vendor-order").orEmpty(), vendor)
        direct = result("40", ""","useTime":17""")
        val settled = assertIs<WaterReply.Settled>(newGateway().lookup(session))
        assertEquals(17, settled.elapsedSeconds)
        assertEquals(4, settled.chargeFen)
    }

    @Test fun recoverAcrossMonthsByUniqueNameAndTimeIgnoringOtherDevicesAndMixedBills() = waterTest {
        using = """{"isOwner":false}"""
        val valid = bill(extra = ""","dealDate":"$ended"""")
        val wrongDevice = bill(other, extra = ""","snCode":"other-device"""")
        val old = bill(other).replace(started, "2026-01-31 23:50:00")
        val mixed = listOf("refund", "recharge", "monthCard", "laundry").joinToString(",") {
            bill(other).replaceFirst("{", """{"${it}BillDTO":{},""")
        }
        jan = """[$wrongDevice,$old,$mixed]"""
        feb = "[$valid]"
        repeat(3) {
            val settled = assertIs<WaterReply.Settled>(newGateway().lookup(session))
            assertEquals(19, settled.elapsedSeconds)
            assertEquals(4, settled.chargeFen)
            assertEquals(WaterStopTrigger.DEVICE_PHYSICAL_BUTTON, settled.trigger)
        }
        assertEquals(setOf("2026-01", "2026-02"), months.toSet())
        assertEquals(List(3) { vendor }, requestedOrders)
        assertContains(cache.read(quzhi, "vendor-order").orEmpty(), vendor)
        assertReadOnly()
    }

    @Test fun billSequenceIsOnlyUsedForDetailAndNeverAsVendorNumber() = waterTest {
        jan = """[${bill().replace("orderNo", "orderId").replace(vendor, "1234567")}]"""
        detail = """{"orderId":"1234567","orderNo":"$vendor","consumeDate":"$started","deviceSnCode":"other"}"""
        assertIs<WaterReply.Unconfirmed>(lookup())
        assertNull(cache.read(quzhi, "vendor-order"))
        detail = detail.replace("other", device)
        repeat(2) { assertIs<WaterReply.Settled>(lookup()) }
        assertEquals(listOf(vendor, vendor), requestedOrders)
        assertReadOnly()
    }

    @Test fun previouslyClaimedOrdersCannotBeReboundAfterFurtherOrders() = waterTest {
        saveBinding("previous", other)
        jan = "[${bill(other)}]"
        assertEquals(WaterRecoveryReason.BILL_NOT_FOUND, assertIs<WaterReply.Unconfirmed>(lookup()).reason)
        jan = "[${bill(other)},${bill()}]"
        assertIs<WaterReply.Settled>(lookup())
        cache.write(quzhi, "start-attempt", "third")
        val third = session.copy(orderId = "third")
        assertIs<WaterReply.Unconfirmed>(gateway.lookup(third))
        assertIs<WaterReply.Unconfirmed>(gateway.bindOrder(third, other))
        assertEquals(listOf(vendor), requestedOrders)
        assertReadOnly()
    }

    @Test fun ambiguousCandidatesRequireVerifiedManualInputAndSanitizedLogs() = waterTest {
        jan = "[${bill()},${bill(other)}]"
        val controller = controller()
        val pending = controller.pending(WaterRecoveryReason.AMBIGUOUS)
        assertTrue(pending.canBindOrder)
        assertTrue(pending.canArchive)
        assertNull(cache.read(quzhi, "vendor-order"))
        val bind = WaterSessionUiEvent.BindVendorOrder(session.orderId, " $vendor ")
        assertFalse(bind.toString().contains(vendor))
        controller.dispatch(WaterSessionUiEvent.BindVendorOrder("stale", vendor))
        controller.dispatch(WaterSessionUiEvent.BindVendorOrder(session.orderId, "not a number"))
        controller.pending(WaterRecoveryReason.FIELD_MISMATCH)
        assertTrue(requestedOrders.isEmpty())
        for (bad in listOf(result().replace(account, "other"), result().replace(device, "other"),
                result().replace(vendor, other), result().replace(started, "2025-01-01 00:00:00"))) {
            direct = bad
            assertIs<WaterReply.Unconfirmed>(gateway.bindOrder(session, vendor))
            assertNull(cache.read(quzhi, "vendor-order"))
        }
        direct = result()
        controller.dispatch(bind)
        controller.state.first { it is WaterSessionUiState.Settled }
        assertIs<WaterReply.Settled>(gateway.bindOrder(session, vendor))
        assertIs<WaterReply.Unconfirmed>(gateway.bindOrder(session, other))
        assertReadOnly()
        val export = logs.exportText()
        for (code in listOf("missing_binding_using_not_owner", "bill_window_ambiguous", "field_mismatch", "manual_order_bound"))
            assertContains(export, code)
        for (secret in listOf(vendor, other, device, session.orderId, "fixture-phone", "fixture-login", account, "fixture-user", "东楼一层"))
            assertFalse(export.contains(secret))
    }

    @Test fun placeholderThenDelayedChargeAndNoFalseZeroOnMissingBill() = waterTest {
        saveBinding()
        jan = """[${bill(amount = "0.0", extra = ""","uploadDate":null""")}]"""
        assertEquals(WaterRecoveryReason.ZERO_PENDING, assertIs<WaterReply.Unconfirmed>(lookup()).reason)
        jan = "[]"
        repeat(2) {
            nowMs += 60_000
            assertIs<WaterReply.Unconfirmed>(newGateway().lookup(session))
        }
        feb = "[${bill(amount = "0.41")}]"
        assertEquals(41, assertIs<WaterReply.Settled>(lookup()).chargeFen)
        assertContains(logs.exportText(), "zero_amount_waiting_bill")
        assertReadOnly()
    }

    @Test fun zeroBillWithCompletedUploadDoesNotRequireUndocumentedSettledFlag() = waterTest {
        val fields = ""","dealDate":"$ended","uploadDate":"2026-02-01 00:00:14""""
        feb = "[${bill(amount = "0.00", extra = fields)}]"
        val settled = assertIs<WaterReply.Settled>(lookup())
        assertEquals(0, settled.chargeFen)
        assertEquals(19, settled.elapsedSeconds)
        feb = "[${bill(amount = "0.00", extra = fields + ""","settled":false""")}]"
        assertIs<WaterReply.Unconfirmed>(lookup())
        direct = result("40")
        assertEquals(4, assertIs<WaterReply.Settled>(lookup()).chargeFen)
    }

    @Test fun noBillZeroRequiresTwoSeparatedSuccessfulProbesAndConfirmedEndOfUse() = waterTest {
        saveBinding()
        failure = "/bill/list"
        assertEquals(WaterRecoveryReason.QUERY_FAILED, assertIs<WaterReply.Unconfirmed>(lookup()).reason)
        failure = ""
        nowMs += 60_000
        assertIs<WaterReply.Unconfirmed>(lookup())
        nowMs += 29_000
        assertIs<WaterReply.Unconfirmed>(lookup())
        nowMs += 1_000
        using = """{"state":1}"""
        assertIs<WaterReply.Unconfirmed>(lookup())
        using = "{}"
        failure = "/result/query"
        assertIs<WaterReply.Unconfirmed>(lookup())
        failure = ""
        direct = result().replace(account, "other")
        assertIs<WaterReply.Unconfirmed>(lookup())
        direct = result("0", ""","time":9""")
        val settled = assertIs<WaterReply.Settled>(newGateway().lookup(session))
        assertEquals(0, settled.chargeFen)
        assertEquals(9, settled.elapsedSeconds)
        assertReadOnly()
    }

    @Test fun invalidMoneyAccountOrResponsesCannotSettle() = waterTest {
        saveBinding()
        for (bad in listOf(result("-1"), result("null"), result().replace("consumeMoney", "preDeductMoney"),
                result().replace(account, "wrong"), result().replace(device, "wrong"), "[]")) {
            direct = bad
            assertIs<WaterReply.Unconfirmed>(lookup())
        }
        direct = result()
        for (bad in listOf("null", "{}", "[{}]", """[{"consumeBillDTO":null}]""",
                "[${bill(amount = "invalid")}]", "[${bill(extra = ""","deviceSnCode":"other"""")}]")) {
            feb = bad
            assertIs<WaterReply.Unconfirmed>(lookup())
        }
        assertReadOnly()
    }

    @Test fun malformedEvidenceCannotAuthorizeBindingArchiveOrFreeOrder() = waterTest {
        nowMs += 20 * 60_000
        for (row in listOf("""{"consumeBillDTO":{"consumeDate":"$started"}}""",
                bill().replace("\"$vendor\"", "false"), bill().replace(started, "invalid"))) {
            jan = "[$row]"
            val pending = assertIs<WaterReply.Unconfirmed>(lookup())
            assertFalse(pending.canArchive)
            assertEquals(WaterRecoveryReason.FIELD_MISMATCH, pending.reason)
            assertNull(cache.read(quzhi, "vendor-order"))
        }
        saveBinding()
        val fields = ""","dealDate":"$ended","settled":true,"thirdTradeMoney":"0.125""""
        jan = "[${bill(amount = "0.00", extra = fields)}]"
        assertIs<WaterReply.Unconfirmed>(lookup())
        jan = "[${bill(amount = "0.00", extra = fields.replace("0.125", "0.00"))}]"
        direct = result().replace(started, "invalid")
        assertIs<WaterReply.Unconfirmed>(lookup())
        direct = result()
        assertEquals(0, assertIs<WaterReply.Settled>(lookup()).chargeFen)
        assertReadOnly()
    }

    @Test fun legacySnapshotNeverGuessesTimeAndStillSupportsManualRecovery() = waterTest {
        val old = Json.decodeFromString<WaterSessionSnapshot>(
            """{"orderId":"local-order","deviceId":"$device","channel":"CLOUD_4G","phase":"RECONCILING",
                "stopTrigger":"UNKNOWN","elapsedSeconds":0,"chargeFen":0}""")
        assertEquals(0, old.startedAtEpochMillis)
        assertEquals("", old.deviceName)
        jan = "[${bill()}]"
        val controller = controller(old)
        val missing = controller.pending(WaterRecoveryReason.MISSING_BINDING)
        assertTrue(missing.canBindOrder)
        assertTrue(missing.canArchive)
        controller.dispatch(WaterSessionUiEvent.BindVendorOrder(old.orderId, vendor))
        controller.state.first { it is WaterSessionUiState.Settled }
        assertReadOnly()
    }

    @Test fun archiveNeedsFreshIdleAndNoBillAfterExplicitSecondConfirmation() = waterTest {
        nowMs += 20 * 60_000
        val controller = controller()
        val initial = controller.pending(WaterRecoveryReason.BILL_NOT_FOUND)
        assertTrue(initial.canArchive)
        val request = WaterSessionUiEvent.RequestArchive(session.orderId)
        val confirm = WaterSessionUiEvent.ConfirmArchive(session.orderId, true)
        controller.dispatch(confirm)
        controller.dispatch(request)
        controller.dispatch(WaterSessionUiEvent.ConfirmArchive(session.orderId, false))
        assertEquals(initial, controller.state.value)
        controller.dispatch(request)
        assertTrue(assertIs<WaterSessionUiState.ReconcilingUnsettled>(controller.state.value).archiveConfirmationRequested)
        using = running
        controller.dispatch(confirm)
        controller.state.first { it is WaterSessionUiState.Dispensing }
        controller.dispatch(confirm)
        assertNull(cache.read(quzhi, "water-archive-${session.orderId}"))
        assertContains(cache.read(quzhi, "water-session").orEmpty(), session.orderId)
        assertContains(logs.exportText(), "archive_recheck_blocked")
        assertReadOnly()
    }

    @Test fun archiveRetainsSnapshotAndDoesNotInventSettlement() = waterTest {
        nowMs += 20 * 60_000
        val controller = controller()
        assertTrue(controller.pending(WaterRecoveryReason.BILL_NOT_FOUND).canArchive)
        controller.dispatch(WaterSessionUiEvent.RequestArchive(session.orderId))
        controller.dispatch(WaterSessionUiEvent.ConfirmArchive(session.orderId, true))
        controller.state.first { it is WaterSessionUiState.Idle }
        assertEquals(session, Json.decodeFromString<WaterSessionSnapshot>(cache.read(quzhi, "water-archive-${session.orderId}")!!))
        assertEquals("null", cache.read(quzhi, "water-session"))
        assertContains(logs.exportText(), "officially_verified_archive")
        assertContains(logs.exportText(), "bill_window_no_match")
        assertReadOnly()
    }

    @Test fun recentOrderAllowsArchiveOnlyAfterSuccessfulUsageAndBillQueries() = waterTest {
        for (status in listOf("null", "{}", """{"orderNo":null}""", idle,
                """{"orderNo":"$other","isOwner":false,"state":1,"snCode":"$device","accountId":"replacement"}""")) {
            using = status
            val pending = assertIs<WaterReply.Unconfirmed>(lookup())
            assertEquals(WaterRecoveryReason.BILL_NOT_FOUND, pending.reason)
            assertTrue(pending.canArchive, status)
        }
        failure = "/bill/list"
        assertFalse(assertIs<WaterReply.Unconfirmed>(lookup()).canArchive)
        failure = ""
        assertFalse(assertIs<WaterReply.Unconfirmed>(gateway.lookup(session.copy(channel = WaterChannel.BLE_FALLBACK))).canArchive)
        cache.write(quzhi, "pending-settlement", "pending")
        assertFalse(assertIs<WaterReply.Unconfirmed>(lookup()).canArchive)
        assertReadOnly()
    }

    @Test fun clockJumpsAndMalformedDurationsDoNotInflateElapsedTime() = waterTest {
        saveBinding()
        direct = result("40", ""","useTime":-2,"time":99999999,"createTime":1789715194,"dealDate":"2026-02-03 02:00:00"""")
        assertEquals(0, assertIs<WaterReply.Settled>(lookup()).elapsedSeconds)
        using = running
        nowMs = session.startedAtEpochMillis - 100_000
        assertEquals(0, assertIs<WaterReply.Dispensing>(lookup()).elapsedSeconds)
        assertNull(waterDate("2026-02-30 01:00:00"))
        assertEquals(session.startedAtEpochMillis, waterDate("2026-01-31T23:59:54.000"))
    }

    @Test fun reconfirmedZeroIsRecheckedForVeryLateChargeOnRestore() = waterTest {
        saveBinding()
        assertIs<WaterReply.Unconfirmed>(lookup())
        nowMs += 31_000
        assertIs<WaterReply.Settled>(lookup())
        feb = "[${bill(amount = "0.23")}]"
        val restored = controller(session.copy(phase = WaterPhase.SETTLED))
        restored.state.first { (it as? WaterSessionUiState.Settled)?.session?.chargeFen == 23L }
        assertReadOnly()
    }

    @Test fun explicitZeroReviewAlsoChecksAnAlreadyUploadedBill() = waterTest {
        saveBinding()
        val fields = ""","dealDate":"$ended","uploadDate":"2026-02-01 00:00:14""""
        feb = "[${bill(amount = "0.00", extra = fields)}]"
        val controller = controller()
        controller.state.first { it is WaterSessionUiState.Settled && it.session.chargeFen == 0L }
        feb = "[${bill(amount = "0.18")}]"
        controller.dispatch(WaterSessionUiEvent.Reconcile)
        controller.state.first { it is WaterSessionUiState.Settled && it.session.chargeFen == 18L }
        assertEquals(listOf(vendor, vendor), requestedOrders)
        assertReadOnly()
    }

    @Test fun manualBindingCannotResolveLegacyOrderWithUnknownOrBusyDevice() = waterTest {
        val old = session.copy(startedAtEpochMillis = 0, deviceName = "")
        jan = "[${bill()}]"
        for (status in listOf("""{"state":1}""", """{"orderNo":"$other"}""", """{"orderNo":"$vendor","isOwner":false}""", running)) {
            using = status
            val pending = assertIs<WaterReply.Unconfirmed>(gateway.bindOrder(old, vendor))
            assertEquals(WaterRecoveryReason.ACTIVE_ORDER, pending.reason)
            assertNull(cache.read(quzhi, "vendor-order"))
        }
        assertTrue(requestedOrders.isEmpty())
        assertReadOnly()
    }

    @Test fun explicitZeroReviewOutagePreservesReceiptAndSupportsRetry() = waterTest {
        saveBinding()
        val snapshot = session.copy(phase = WaterPhase.SETTLED)
        val controller = controller(snapshot)
        controller.state.first { it is WaterSessionUiState.Settled }
        failure = "/using"
        controller.dispatch(WaterSessionUiEvent.Reconcile)
        controller.state.first { it is WaterSessionUiState.Error }
        assertEquals(snapshot, Json.decodeFromString<WaterSessionSnapshot>(cache.read(quzhi, "water-session")!!))
        failure = ""
        jan = "[${bill()}]"
        controller.dispatch(WaterSessionUiEvent.Reconcile)
        controller.state.first { it is WaterSessionUiState.Settled && it.session.chargeFen == 4L }
        assertReadOnly()
    }

    @Test fun expiredZeroReviewOffersLoginWithoutDeletingOrder() = waterTest {
        saveBinding()
        val snapshot = session.copy(phase = WaterPhase.SETTLED)
        val controller = controller(snapshot)
        controller.state.first { it is WaterSessionUiState.Settled }
        failure = "/using"
        failureStatus = HttpStatusCode.Unauthorized
        controller.dispatch(WaterSessionUiEvent.Reconcile)
        controller.state.first { it is WaterSessionUiState.Error && it.error is DomainError.AuthExpired }
        assertIs<QuzhiAccountState.Error>(controller.accountState.value)
        assertEquals(snapshot, Json.decodeFromString<WaterSessionSnapshot>(cache.read(quzhi, "water-session")!!))
        assertReadOnly()
    }

    @Test fun newBillDuringArchiveConfirmationAlwaysWins() = waterTest {
        val controller = controller()
        assertTrue(controller.pending(WaterRecoveryReason.BILL_NOT_FOUND).canArchive)
        controller.dispatch(WaterSessionUiEvent.RequestArchive(session.orderId))
        jan = "[${bill()}]"
        controller.dispatch(WaterSessionUiEvent.ConfirmArchive(session.orderId, true))
        controller.state.first { it is WaterSessionUiState.Settled }
        assertNull(cache.read(quzhi, "water-archive-${session.orderId}"))
        assertReadOnly()
    }

    @Test fun legacyWithoutAttemptCanArchiveAfterTwoOnlineChecksWithoutGuessingABill() = waterTest {
        cache.write(quzhi, "start-attempt", "unrelated")
        val old = session.copy(startedAtEpochMillis = 0, deviceName = "")
        jan = "[${bill()}]"
        using = "null"
        val controller = controller(old)
        val missing = controller.pending(WaterRecoveryReason.MISSING_BINDING)
        assertEquals(1, paths.count { it.endsWith("/using") })
        assertTrue(missing.canArchive && missing.canBindOrder)
        val confirm = WaterSessionUiEvent.ConfirmArchive(old.orderId, true)
        controller.dispatch(confirm)
        controller.dispatch(WaterSessionUiEvent.RequestArchive(old.orderId))
        controller.dispatch(WaterSessionUiEvent.ConfirmArchive(old.orderId, false))
        assertEquals(missing, controller.state.value)
        assertNull(cache.read(quzhi, "water-archive-${old.orderId}"))
        using = "{}"
        controller.dispatch(WaterSessionUiEvent.RequestArchive(old.orderId))
        controller.dispatch(confirm)
        controller.state.first { it is WaterSessionUiState.Idle }
        assertEquals(2, paths.size)
        assertTrue(paths.all { it.endsWith("/using") })
        assertEquals(old, Json.decodeFromString<WaterSessionSnapshot>(cache.read(quzhi, "water-archive-${old.orderId}")!!))
        assertEquals("null", cache.read(quzhi, "water-session"))
        assertContains(logs.exportText(), "missing_start_attempt")
        assertReadOnly()
    }

    @Test fun missingAttemptStillChecksUsingEvenForTimestampedOrders() = waterTest {
        cache.write(quzhi, "start-attempt", "unrelated")
        using = running
        assertFalse(assertIs<WaterReply.Unconfirmed>(lookup()).canArchive)
        failure = "/using"
        assertEquals(WaterRecoveryReason.QUERY_FAILED, assertIs<WaterReply.Unconfirmed>(lookup()).reason)
        failure = ""
        using = """{"orderNo":"$other","isOwner":false}"""
        assertTrue(assertIs<WaterReply.Unconfirmed>(lookup()).canArchive)
        assertEquals(3, paths.count { it.endsWith("/using") })
        assertNull(cache.read(quzhi, "vendor-order"))
        assertReadOnly()
    }

    @Test fun ambiguousRecentOrderCanArchiveIfStillAmbiguousAndAnotherPersonUsesDevice() = waterTest {
        jan = "[${bill()},${bill(other)}]"
        using = """{"orderNo":"1234567890","isOwner":false,"state":1}"""
        val controller = controller()
        assertTrue(controller.pending(WaterRecoveryReason.AMBIGUOUS).canArchive)
        controller.dispatch(WaterSessionUiEvent.RequestArchive(session.orderId))
        controller.dispatch(WaterSessionUiEvent.ConfirmArchive(session.orderId, true))
        controller.state.first { it is WaterSessionUiState.Idle }
        assertEquals(2, paths.count { it.endsWith("/using") })
        assertEquals(2, months.count { it == "2026-01" })
        assertNotNull(cache.read(quzhi, "water-archive-${session.orderId}"))
        assertNull(cache.read(quzhi, "vendor-order"))
        assertTrue(requestedOrders.isEmpty())
        assertReadOnly()
    }

    @Test fun legacyArchiveFailsClosedOnBusyInvalidOrFailedUsage() = waterTest {
        val old = session.copy(startedAtEpochMillis = 0)
        for (status in listOf("""{"state":1}""", """{"state":42}""", """{"isOwner":"unknown"}""",
                """{"orderNo":"$other","isOwner":false,"state":7}""", """{"orderNo":"$other"}""",
                """{"orderNo":"$other","isOwner":false,"snCode":"wrong"}""", "[]")) {
            using = status
            assertFalse(assertIs<WaterReply.Unconfirmed>(gateway.lookup(old)).canArchive, status)
        }
        for (envelope in listOf("""{"success":false,"data":null}""", """{"errorCode":0,"data":{}}""",
                """{"success":true}""", """{"success":true,"errorCode":307,"data":null}""",
                """{"success":false,"errorCode":307,"data":{"orderNo":"$other","isOwner":false}}""",
                """{"success":true,"errorCode":99,"data":{}}""")) {
            usingEnvelope = envelope
            assertFalse(assertIs<WaterReply.Unconfirmed>(gateway.lookup(old)).canArchive, envelope)
        }
        assertNull(cache.read(quzhi, "vendor-order"))
        assertReadOnly()
    }

    @Test fun legacyRecheckBlocksNewBleRecordOrNetworkLossAndPreservesSnapshot() = waterTest {
        val old = session.copy(startedAtEpochMillis = 0)
        val controller = controller(old)
        val request = WaterSessionUiEvent.RequestArchive(old.orderId)
        val confirm = WaterSessionUiEvent.ConfirmArchive(old.orderId, true)
        assertTrue(controller.pending(WaterRecoveryReason.MISSING_BINDING).canArchive)
        controller.dispatch(request)
        failure = "/using"
        controller.dispatch(confirm)
        assertFalse(controller.pending(WaterRecoveryReason.QUERY_FAILED).canArchive)
        failure = ""
        controller.dispatch(WaterSessionUiEvent.Reconcile)
        assertTrue(controller.pending(WaterRecoveryReason.MISSING_BINDING).canArchive)
        controller.dispatch(request)
        cache.write(quzhi, "pending-settlement", "pending")
        controller.dispatch(confirm)
        controller.state.first { it is WaterSessionUiState.ReconcilingUnsettled && it.error != null && !it.canArchive }
        assertEquals("pending", cache.read(quzhi, "pending-settlement"))
        assertEquals(old, Json.decodeFromString<WaterSessionSnapshot>(cache.read(quzhi, "water-session")!!))
        assertNull(cache.read(quzhi, "water-archive-${old.orderId}"))
        assertReadOnly()
    }

    @Test fun legacyWithStartAttemptAndNoTimestampRequiresFreshCheckAndCanResumeAfterBusy() = waterTest {
        val old = session.copy(startedAtEpochMillis = 0, deviceName = "")
        using = """{"orderNo":null}"""
        val controller = controller(old)
        val request = WaterSessionUiEvent.RequestArchive(old.orderId)
        val confirm = WaterSessionUiEvent.ConfirmArchive(old.orderId, true)
        assertTrue(controller.pending(WaterRecoveryReason.MISSING_BINDING).canArchive)
        controller.dispatch(request)
        using = """{"orderNo":"$other","isOwner":false}"""
        occupied = true
        controller.dispatch(confirm)
        assertFalse(controller.pending(WaterRecoveryReason.QUERY_FAILED).canArchive)
        assertNull(cache.read(quzhi, "water-archive-${old.orderId}"))
        assertNotEquals("null", cache.read(quzhi, "water-session"))
        occupied = false
        controller.dispatch(WaterSessionUiEvent.Reconcile)
        assertTrue(controller.pending(WaterRecoveryReason.MISSING_BINDING).canArchive)
        controller.dispatch(request)
        controller.dispatch(confirm)
        controller.state.first { it is WaterSessionUiState.Idle }
        assertEquals(4, paths.count { it.endsWith("/using") })
        assertTrue(months.isEmpty())
        assertContains(logs.exportText(), "missing_start_time")
        assertNotNull(cache.read(quzhi, "water-archive-${old.orderId}"))
        assertReadOnly()
    }

    @Test fun boundPendingChargeOrConflictingOwnershipNeverUsesUnmatchedArchive() = waterTest {
        saveBinding()
        using = """{"orderNo":"$vendor","isOwner":false}"""
        val conflict = assertIs<WaterReply.Unconfirmed>(lookup())
        assertEquals(WaterRecoveryReason.ACTIVE_ORDER, conflict.reason)
        assertFalse(conflict.canArchive)
        using = "null"
        jan = "[${bill(amount = "0.00")}]"
        val placeholder = assertIs<WaterReply.Unconfirmed>(lookup())
        assertEquals(WaterRecoveryReason.ZERO_PENDING, placeholder.reason)
        assertFalse(placeholder.canArchive)
        assertFalse(placeholder.canBindOrder)
        jan = "[${bill()}]"
        assertEquals(4, assertIs<WaterReply.Settled>(lookup()).chargeFen)
        assertReadOnly()
    }

    @Test fun physicalStopSyncCapturesElapsedWhenServerOnlyReportsStartTime() = waterTest {
        nowMs = session.startedAtEpochMillis
        using = running
        val controller = controller().also { it.clock = gateway.clock }
        controller.state.first { it is WaterSessionUiState.Dispensing }
        nowMs += 40_000L
        using = idle
        direct = """{"orderNo":"$vendor","deviceSnCode":"$device","consumeMoney":40}"""
        controller.dispatch(WaterSessionUiEvent.SyncDeviceStop)
        val settled = controller.state.first { it is WaterSessionUiState.Settled } as WaterSessionUiState.Settled
        assertEquals(40, settled.session.elapsedSeconds)
        assertReadOnly()
    }

    @Test fun bleJournalDrainsBeforeCloudOutageAndDoesNotRepeat() = waterTest {
        saveBinding()
        val calls = mutableListOf<String>()
        val outbox = WaterSettlementOutbox(cache, object : WaterSettlementPort {
            override suspend fun collect(orderId: String, deviceId: String): String {
                assertEquals(vendor, orderId)
                assertEquals(device, deviceId)
                calls.add("collect")
                return "record"
            }
            override suspend fun upload(orderId: String, deviceId: String, record: String) = calls.add("upload")
            override suspend fun acknowledge(orderId: String, deviceId: String, record: String) = calls.add("ack")
        })
        val bleGateway = QuzhiWaterGateway(QzxyCloudClient(IsolatedHttpClient(NetworkNamespace.QUZHI, client,
            ConstantCookiesStorage())), accounts, cache, outbox).also { it.clock = gateway.clock }
        val ble = session.copy(channel = WaterChannel.BLE_FALLBACK)
        failure = "/using"
        assertIs<WaterReply.Unconfirmed>(bleGateway.lookup(ble))
        assertEquals(listOf("collect", "upload", "ack"), calls)
        failure = ""
        jan = "[${bill()}]"
        assertIs<WaterReply.Settled>(bleGateway.lookup(ble))
        assertEquals(3, calls.size)
        assertReadOnly()
    }
}
