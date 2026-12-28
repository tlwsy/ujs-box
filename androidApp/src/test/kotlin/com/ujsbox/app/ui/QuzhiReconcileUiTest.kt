package com.ujsbox.app.ui

import android.app.Application
import android.provider.Settings
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.ujsbox.app.design.UjsBoxTheme
import com.ujsbox.app.ui.quzhi.QuzhiWaterPane
import com.ujsbox.core.ble.BleState
import com.ujsbox.core.ble.StubBleClient
import com.ujsbox.core.common.DiagnosticLogStore
import com.ujsbox.core.common.RemoteConfigStore
import com.ujsbox.core.network.IsolatedHttpClient
import com.ujsbox.core.network.NetworkNamespace
import com.ujsbox.core.storage.InMemorySecureStorage
import com.ujsbox.core.storage.NamespacedCacheStore
import com.ujsbox.core.storage.StorageNamespace
import com.ujsbox.core.storage.db.UjsBoxCache
import com.ujsbox.feature.quzhi.QuzhiAccountRepository
import com.ujsbox.feature.quzhi.QuzhiModuleEntry
import com.ujsbox.feature.quzhi.QuzhiViewModel
import com.ujsbox.feature.quzhi.QuzhiWaterGateway
import com.ujsbox.feature.quzhi.QzxyCloudClient
import com.ujsbox.feature.quzhi.WaterRecoveryReason
import com.ujsbox.feature.quzhi.WaterSessionController
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.cookies.ConstantCookiesStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class QuzhiReconcileUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val chinaFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneOffset.ofHours(8))

    @Before
    fun disableSystemAnimations() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
    }

    private fun seedAccount(secure: InMemorySecureStorage) = kotlinx.coroutines.runBlocking {
        secure.write(
            StorageNamespace.QUZHI,
            "account",
            """{"telephone":"13800000000","loginCode":"fixture-token","userId":"fixture-u","accountId":"fixture-acc","projectId":"fixture-proj"}""",
        )
    }

    private fun waitForText(text: String, substring: Boolean = false) {
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()
    }

    @Test
    fun manualBindMasksInputSettlesZeroAndRechecksDelayedBill() {
        val nowMs = System.currentTimeMillis()
        val startDate = chinaFormatter.format(Instant.ofEpochMilli(nowMs - 60_000L))
        val dealDate = chinaFormatter.format(Instant.ofEpochMilli(nowMs - 18_000L))
        val localOrderId = "12345678-1234-1234-1234-12345678a1b2"
        val vendorOrderNo = "202612220001"
        val delayedCharge = AtomicBoolean(false)

        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { UjsBoxCache.Schema.create(it) }
        val cache = NamespacedCacheStore(driver)
        val secure = InMemorySecureStorage().also(::seedAccount)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val client = HttpClient(MockEngine { req ->
            val charged = delayedCharge.get()
            val data = when (req.url.encodedPath) {
                "/order/tcpDevice/query/rateOrder/using" ->
                    """{"snCode":"SN123456","orderNo":null,"isOwner":true,"state":0}"""
                "/order/consumeOrder/result/query" -> if (charged) {
                    """{"orderNo":"$vendorOrderNo","deviceSnCode":"SN123456","orderAccountId":"fixture-acc","projectId":"fixture-proj","consumeMoney":180,"consumeDate":"$startDate","useTime":42}"""
                } else {
                    """{"orderNo":"$vendorOrderNo","deviceSnCode":"SN123456","orderAccountId":"fixture-acc","projectId":"fixture-proj","consumeMoney":0,"consumeDate":"$startDate","useTime":42}"""
                }
                "/order/query/account/bill/list" -> if (charged) {
                    """[{"consumeBillDTO":{"orderNo":"$vendorOrderNo","deviceSnCode":"SN123456","consumeMoney":"0.18","consumeDate":"$startDate","dealDate":"$dealDate","settled":true,"useTime":42}}]"""
                } else {
                    """[{"consumeBillDTO":{"orderNo":"$vendorOrderNo","deviceSnCode":"SN123456","consumeMoney":"0.00","consumeDate":"$startDate","dealDate":"$dealDate","settled":true,"useTime":42}}]"""
                }
                else -> error("Unexpected path: ${req.url.encodedPath}")
            }
            respond("""{"success":true,"data":$data}""")
        })

        try {
            cache.write(
                StorageNamespace.QUZHI,
                "water-session",
                """{"orderId":"$localOrderId","deviceId":"SN123456","channel":"CLOUD_4G","phase":"RECONCILING","stopTrigger":"UNKNOWN","elapsedSeconds":0,"chargeFen":0,"startedAtEpochMillis":0,"deviceName":"1号饮水机"}""",
            )
            val api = QzxyCloudClient(IsolatedHttpClient(NetworkNamespace.QUZHI, client, ConstantCookiesStorage()))
            val accounts = QuzhiAccountRepository(api, secure, cache)
            val diagnostics = DiagnosticLogStore()
            val gateway = QuzhiWaterGateway(api, accounts, cache, diagnostics = diagnostics)
            val entry = QuzhiModuleEntry(RemoteConfigStore())
            val controller = WaterSessionController(
                cache, entry, StubBleClient(BleState.Ready), gateway, scope, accounts, diagnostics,
            )
            val vm = QuzhiViewModel(controller, entry)

            composeRule.setContent {
                UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                    QuzhiWaterPane(
                        viewModel = vm,
                        scanOnEntry = false,
                        onScanConsumed = {},
                    )
                }
            }
            composeRule.waitForIdle()

            // Full local UUID is masked; structured reason, immediate legacy archive, and manual bind card are shown.
            waitForText(WaterRecoveryReason.MISSING_BINDING.message)
            composeRule.onNodeWithText(localOrderId, substring = true).assertDoesNotExist()
            composeRule.onNodeWithText("订单 ••••a1b2").assertIsDisplayed()
            composeRule.onNodeWithText(WaterRecoveryReason.MISSING_BINDING.message).assertIsDisplayed()
            composeRule.onNodeWithText(WaterRecoveryReason.MISSING_BINDING.nextStep).assertIsDisplayed()
            composeRule.onNodeWithText("1号饮水机 · SN123456").assertIsDisplayed()
            composeRule.onNodeWithText("我已在趣智确认完成，归档记录").performScrollTo().assertIsDisplayed()

            // Enter vendor order number -> Password semantics + obfuscated in UI, button enables.
            composeRule.onNodeWithText("绑定订单号并核对").performScrollTo().assertIsNotEnabled()
            composeRule.onNodeWithText("趣智官方订单号").performScrollTo().performTextInput(vendorOrderNo)
            composeRule.waitForIdle()
            composeRule.onNodeWithText("趣智官方订单号")
                .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Password))
            composeRule.onNodeWithText("已输入 12 位数字，提交或离开后自动清空").performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithText("绑定订单号并核对").performScrollTo().assertIsEnabled().performClick()
            waitForText("已结算 · ¥0.00", substring = true)
            composeRule.onNodeWithText(vendorOrderNo, substring = true).assertDoesNotExist()

            // Real QuzhiWaterGateway.bindOrder settles zero bill with duration backfilled and masked order ID.
            composeRule.onAllNodesWithText("已结算 · ¥0.00", substring = true).onFirst().assertIsDisplayed()
            composeRule.onNodeWithText("00:42").assertIsDisplayed()
            composeRule.onNodeWithText("已确认停水回执，本次费用 ¥0.00").assertIsDisplayed()
            composeRule.onNodeWithText("订单号：••••a1b2").assertIsDisplayed()
            composeRule.onNodeWithText(localOrderId, substring = true).assertDoesNotExist()

            // Explicit zero-amount recheck button triggers a real live lookup and updates charge when delayed bill lands.
            delayedCharge.set(true)
            composeRule.onNodeWithText("再次核对账单").performClick()
            waitForText("已结算 · ¥0.18", substring = true)

            composeRule.onAllNodesWithText("已结算 · ¥0.18", substring = true).onFirst().assertIsDisplayed()
            composeRule.onNodeWithText("已收到停水回执，结算完成").assertIsDisplayed()
        } finally {
            scope.cancel()
            client.close()
            cache.close()
        }
    }

    @Test
    fun archiveFlowCancelsAndConfirmsWithLiveGatewayRecheck() {
        val nowMs = System.currentTimeMillis()
        val startedMs = nowMs - 20_000L
        val localOrderId = "abcdef01-2345-6789-abcd-ef0123459988"
        val usingQueries = AtomicInteger(0)

        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { UjsBoxCache.Schema.create(it) }
        val cache = NamespacedCacheStore(driver)
        val secure = InMemorySecureStorage().also(::seedAccount)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val client = HttpClient(MockEngine { req ->
            val data = when (req.url.encodedPath) {
                "/order/tcpDevice/query/rateOrder/using" -> {
                    usingQueries.incrementAndGet()
                    """{}"""
                }
                "/order/query/account/bill/list" -> "[]"
                else -> error("Unexpected path: ${req.url.encodedPath}")
            }
            respond("""{"success":true,"data":$data}""")
        })

        try {
            cache.write(StorageNamespace.QUZHI, "start-attempt", localOrderId)
            cache.write(
                StorageNamespace.QUZHI,
                "water-session",
                """{"orderId":"$localOrderId","deviceId":"SN998877","channel":"CLOUD_4G","phase":"RECONCILING","stopTrigger":"UNKNOWN","elapsedSeconds":0,"chargeFen":0,"startedAtEpochMillis":$startedMs,"deviceName":"2号饮水机"}""",
            )
            val api = QzxyCloudClient(IsolatedHttpClient(NetworkNamespace.QUZHI, client, ConstantCookiesStorage()))
            val accounts = QuzhiAccountRepository(api, secure, cache)
            val diagnostics = DiagnosticLogStore()
            val gateway = QuzhiWaterGateway(api, accounts, cache, diagnostics = diagnostics)
            val entry = QuzhiModuleEntry(RemoteConfigStore())
            val controller = WaterSessionController(
                cache, entry, StubBleClient(BleState.Ready), gateway, scope, accounts, diagnostics,
            )
            val vm = QuzhiViewModel(controller, entry)

            composeRule.setContent {
                UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                    QuzhiWaterPane(
                        viewModel = vm,
                        scanOnEntry = false,
                        onScanConsumed = {},
                    )
                }
            }
            composeRule.waitForIdle()

            // Initial reconcile finds idle + empty bill after >15 min -> canArchive = true.
            waitForText(WaterRecoveryReason.BILL_NOT_FOUND.message)
            composeRule.onNodeWithText(WaterRecoveryReason.BILL_NOT_FOUND.message).assertIsDisplayed()
            composeRule.onNodeWithText("我已在趣智确认完成，归档记录").performScrollTo().assertIsDisplayed().performClick()
            waitForText("确认已在趣智小程序核实？")

            // Confirmation dialog opens; Cancel keeps the session in ReconcilingUnsettled.
            composeRule.onNodeWithText("确认已在趣智小程序核实？").assertIsDisplayed()
            composeRule.onNodeWithText("取消").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithText("确认已在趣智小程序核实？").assertDoesNotExist()
            composeRule.onNodeWithText(WaterRecoveryReason.BILL_NOT_FOUND.message).performScrollTo().assertIsDisplayed()

            // Re-open and confirm -> triggers live recheck and archives to Idle.
            val queriesBeforeConfirm = usingQueries.get()
            composeRule.onNodeWithText("我已在趣智确认完成，归档记录").performScrollTo().performClick()
            waitForText("确认已在趣智小程序核实？")
            composeRule.onNodeWithText("已官方核实并归档").performClick()
            waitForText("扫码绑定饮水机")

            assertTrue("Expected live recheck before archive", usingQueries.get() > queriesBeforeConfirm)
            composeRule.onAllNodesWithText("扫码绑定饮水机").onFirst().assertIsDisplayed()
        } finally {
            scope.cancel()
            client.close()
            cache.close()
        }
    }

    @Test
    fun normalDispensingHidesTechnicalDetailsAndAutoSettlesAfterStop() {
        val nowMs = System.currentTimeMillis()
        val startDate = chinaFormatter.format(Instant.ofEpochMilli(nowMs))
        val vendorOrderNo = "202612250001"
        val isDispensing = AtomicBoolean(false)
        val settleLookups = AtomicInteger(0)

        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { UjsBoxCache.Schema.create(it) }
        val cache = NamespacedCacheStore(driver)
        val secure = InMemorySecureStorage().also(::seedAccount)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val client = HttpClient(MockEngine { req ->
            val data = when (req.url.encodedPath) {
                "/order/tcpDevice/downRate/rateOrder", "/order/tcpDevice/query/downRateResult" -> {
                    isDispensing.set(true)
                    """{"orderNo":"$vendorOrderNo","snCode":"SN123456","accountId":"fixture-acc","projectId":"fixture-proj"}"""
                }
                "/order/tcpDevice/closeOrder", "/order/tcpDevice/closeOrder/result/query" -> {
                    isDispensing.set(false)
                    "null"
                }
                "/order/tcpDevice/query/rateOrder/using" -> if (isDispensing.get()) {
                    """{"snCode":"SN123456","orderNo":"$vendorOrderNo","isOwner":true,"state":1,"consumeMoney":40}"""
                } else {
                    """{"snCode":"SN123456","orderNo":null,"isOwner":true,"state":0}"""
                }
                "/order/consumeOrder/result/query" -> {
                    val count = settleLookups.incrementAndGet()
                    if (count == 1) {
                        """{"orderNo":"$vendorOrderNo","deviceSnCode":"SN123456","orderAccountId":"fixture-acc","projectId":"fixture-proj","consumeMoney":null,"consumeDate":"$startDate"}"""
                    } else {
                        """{"orderNo":"$vendorOrderNo","deviceSnCode":"SN123456","orderAccountId":"fixture-acc","projectId":"fixture-proj","consumeMoney":260,"consumeDate":"$startDate","useTime":35}"""
                    }
                }
                "/order/query/account/bill/list" -> if (settleLookups.get() >= 2) {
                    """[{"consumeBillDTO":{"orderNo":"$vendorOrderNo","deviceSnCode":"SN123456","consumeMoney":"0.26","consumeDate":"$startDate","useTime":35}}]"""
                } else {
                    "[]"
                }
                else -> error("Unexpected path: ${req.url.encodedPath}")
            }
            respond("""{"success":true,"data":$data}""")
        })

        try {
            cache.write(StorageNamespace.QUZHI, "devices", """[{"deviceId":"SN123456","name":"1号饮水机"}]""")
            val api = QzxyCloudClient(IsolatedHttpClient(NetworkNamespace.QUZHI, client, ConstantCookiesStorage()))
            val accounts = QuzhiAccountRepository(api, secure, cache)
            val diagnostics = DiagnosticLogStore()
            val gateway = QuzhiWaterGateway(api, accounts, cache, diagnostics = diagnostics)
            val entry = QuzhiModuleEntry(RemoteConfigStore())
            val controller = WaterSessionController(
                cache, entry, StubBleClient(BleState.Ready), gateway, scope, accounts, diagnostics,
            )
            val vm = QuzhiViewModel(controller, entry)

            composeRule.setContent {
                UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                    QuzhiWaterPane(
                        viewModel = vm,
                        scanOnEntry = false,
                        onScanConsumed = {},
                    )
                }
            }
            composeRule.waitForIdle()

            // Idle hides verbose channel explanation; saved device opens with a clean primary button.
            waitForText("开启出水")
            composeRule.onNodeWithText("4G 云端主通道").assertDoesNotExist()
            composeRule.onNodeWithText("开启出水").performClick()

            // Active dispensing screen surfaces status, compact channel indicator, metrics, and primary stop button while collapsing details.
            waitForText("正在出水")
            composeRule.onNodeWithText("1号饮水机").assertIsDisplayed()
            composeRule.onNodeWithText("在线").assertIsDisplayed()
            composeRule.onNodeWithText("停水").assertIsDisplayed()
            composeRule.onNodeWithText("4G 云端主通道").assertDoesNotExist()
            composeRule.onNodeWithText("SN123456").assertDoesNotExist()

            // Expanding secondary details reveals channel & device serial on demand.
            composeRule.onNodeWithText("更多详情与操作").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithText("4G 云端主通道").assertIsDisplayed()
            composeRule.onNodeWithText("SN123456").assertIsDisplayed()

            // Stopping enters calm settling and automatically refreshes to Settled without any manual reconcile tap.
            composeRule.onNodeWithText("停水").performClick()
            waitForText("结算中…")
            composeRule.onNodeWithText("未结算 · 请核对订单").assertDoesNotExist()
            composeRule.onNodeWithText("立即核对未结算订单").assertDoesNotExist()

            waitForText("已结算 · ¥0.26", substring = true)
            composeRule.onAllNodesWithText("已结算 · ¥0.26", substring = true).onFirst().assertIsDisplayed()
            composeRule.onNodeWithText("00:35").assertIsDisplayed()
            composeRule.onNodeWithText("已收到停水回执，结算完成").assertIsDisplayed()
        } finally {
            scope.cancel()
            client.close()
            cache.close()
        }
    }

    @Test
    fun settlementAnomalyExpandsDiagnosticDetailsAndSupportsManualRetry() {
        val nowMs = System.currentTimeMillis()
        val startDate = chinaFormatter.format(Instant.ofEpochMilli(nowMs))
        val vendorOrderNo = "202612250002"
        val isDispensing = AtomicBoolean(false)
        val returnMismatch = AtomicBoolean(true)

        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { UjsBoxCache.Schema.create(it) }
        val cache = NamespacedCacheStore(driver)
        val secure = InMemorySecureStorage().also(::seedAccount)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val client = HttpClient(MockEngine { req ->
            val data = when (req.url.encodedPath) {
                "/order/tcpDevice/downRate/rateOrder", "/order/tcpDevice/query/downRateResult" -> {
                    isDispensing.set(true)
                    """{"orderNo":"$vendorOrderNo","snCode":"SN654321","accountId":"fixture-acc","projectId":"fixture-proj"}"""
                }
                "/order/tcpDevice/closeOrder", "/order/tcpDevice/closeOrder/result/query" -> {
                    isDispensing.set(false)
                    "null"
                }
                "/order/tcpDevice/query/rateOrder/using" -> if (isDispensing.get()) {
                    """{"snCode":"SN654321","orderNo":"$vendorOrderNo","isOwner":true,"state":1,"consumeMoney":20}"""
                } else {
                    """{"snCode":"SN654321","orderNo":null,"isOwner":true,"state":0}"""
                }
                "/order/consumeOrder/result/query" -> if (returnMismatch.get()) {
                    """{"orderNo":"$vendorOrderNo","deviceSnCode":"SN654321","orderAccountId":"wrong-acc","projectId":"fixture-proj","consumeMoney":150,"consumeDate":"$startDate","useTime":20}"""
                } else {
                    """{"orderNo":"$vendorOrderNo","deviceSnCode":"SN654321","orderAccountId":"fixture-acc","projectId":"fixture-proj","consumeMoney":150,"consumeDate":"$startDate","useTime":20}"""
                }
                "/order/query/account/bill/list" -> if (returnMismatch.get()) {
                    "[]"
                } else {
                    """[{"consumeBillDTO":{"orderNo":"$vendorOrderNo","deviceSnCode":"SN654321","consumeMoney":"0.15","consumeDate":"$startDate","useTime":20}}]"""
                }
                else -> error("Unexpected path: ${req.url.encodedPath}")
            }
            respond("""{"success":true,"data":$data}""")
        })

        try {
            cache.write(StorageNamespace.QUZHI, "devices", """[{"deviceId":"SN654321","name":"3号饮水机"}]""")
            val api = QzxyCloudClient(IsolatedHttpClient(NetworkNamespace.QUZHI, client, ConstantCookiesStorage()))
            val accounts = QuzhiAccountRepository(api, secure, cache)
            val diagnostics = DiagnosticLogStore()
            val gateway = QuzhiWaterGateway(api, accounts, cache, diagnostics = diagnostics)
            val entry = QuzhiModuleEntry(RemoteConfigStore())
            val controller = WaterSessionController(
                cache, entry, StubBleClient(BleState.Ready), gateway, scope, accounts, diagnostics,
            )
            val vm = QuzhiViewModel(controller, entry)

            composeRule.setContent {
                UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                    QuzhiWaterPane(
                        viewModel = vm,
                        scanOnEntry = false,
                        onScanConsumed = {},
                    )
                }
            }
            composeRule.waitForIdle()

            waitForText("开启出水")
            composeRule.onNodeWithText("开启出水").performClick()
            waitForText("正在出水")

            // Stopping hits a receipt mismatch -> immediately expands full diagnostics and manual reconcile action.
            composeRule.onNodeWithText("停水").performClick()
            waitForText("未结算 · 请核对订单")
            composeRule.onNodeWithText(WaterRecoveryReason.FIELD_MISMATCH.message).assertIsDisplayed()
            composeRule.onNodeWithText("3号饮水机 · SN654321").assertIsDisplayed()
            composeRule.onNodeWithText("立即核对未结算订单").assertIsDisplayed()

            // Manual retry recovers and settles once the authoritative receipt matches.
            returnMismatch.set(false)
            composeRule.onNodeWithText("立即核对未结算订单").performClick()
            waitForText("已结算 · ¥0.15", substring = true)
            composeRule.onAllNodesWithText("已结算 · ¥0.15", substring = true).onFirst().assertIsDisplayed()
            composeRule.onNodeWithText("00:20").assertIsDisplayed()
        } finally {
            scope.cancel()
            client.close()
            cache.close()
        }
    }
}
