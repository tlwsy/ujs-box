package com.ujsbox.feature.pangguai

import io.ktor.http.encodeURLParameter
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.*

class WasherPaymentTest {
    private fun order(
        amount: String = "4.00", product: String = "QUICK_MSECURITY_PAY", extra: String = "",
    ): String {
        val details = """{"out_trade_no":"test-trade","total_amount":"$amount","product_code":"$product"$extra}"""
        // Not a signature. All tests stop at the fake launcher.
        return "app_id=test-app&method=alipay.trade.app.pay&sign_type=RSA2&sign=fixture&biz_content=${details.encodeURLParameter()}"
    }

    private fun parse(raw: String) = WasherAlipayRequest.fromMerchant(raw, "test-app", "test-trade", "4.00")

    @Test fun acceptsStandardSinglePaymentFieldsAndOptionalAppIdLock() {
        val raw = order(extra = ""","disable_pay_channels":"credit_group","extend_params":{"sys_service_provider_id":"2088"}""")
            .replace("app_id=test-app", "app_id=2021001234567890")
        assertNotNull(WasherAlipayRequest.fromMerchant(raw, null, "test-trade", "4.00"))
        assertNull(WasherAlipayRequest.fromMerchant(raw.replace("2021001234567890", "not-16-digits"), null, "test-trade", "4.00"))
    }

    @Test fun rejectsWrongMerchantAmountOrderAndContract() {
        for (bad in listOf(
            order("0"), order("4.01"), order("-4"), order("4.001"), order(product = "OTHER"),
            order(extra = ""","agreement_sign_params":{"test":true}"""),
            order(extra = ""","agreement_no":"test""""),
            order().replace("test-app", "other-app"), order().replace("test-trade", "wrong"),
            order().replace("sign=fixture", "sign="), order().replace("app.pay", "other"),
            order() + "&app_id=second", order() + "&%61pp_id=second", order() + "&sign_scene=other",
            "https://h5.qiekj.com/skip?NQT=invalid", "biz_content=%",
        )) assertNull(parse(bad))
    }

    @Test fun oneAttemptLaunchesOnceAndNeverLogsParameters() = runBlocking {
        val raw = order()
        val request = assertNotNull(parse(raw))
        assertFalse(request.toString().contains("fixture"))
        val reached = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var calls = 0
        val sdk = object : WasherAlipayLauncher {
            override suspend fun launch(orderInfo: String): String {
                assertEquals(raw, orderInfo)
                calls++
                reached.complete(Unit)
                release.await()
                return "9000"
            }
        }
        withTimeout(5_000) {
            val first = async { request.launchOnce(sdk) }
            reached.await()
            assertEquals(WasherPaymentHint.UNCERTAIN, request.launchOnce(sdk))
            release.complete(Unit)
            assertEquals(WasherPaymentHint.SUCCESS, first.await())
        }
        assertEquals(WasherPaymentHint.UNCERTAIN, request.launchOnce(sdk))
        assertEquals(1, calls)
    }

    @Test fun clientResultCannotSettleAnOrderWithoutIndependentConfirmation() {
        assertEquals(WasherCheckoutStage.PENDING, settlement(paymentHint("9000"), null))
        assertEquals(WasherCheckoutStage.PENDING, settlement(paymentHint("9000"), false))
        assertEquals(WasherCheckoutStage.PAID, settlement(paymentHint("6001"), true))
        assertEquals(WasherCheckoutStage.CANCELLED, settlement(paymentHint("6001"), false))
        for (code in listOf("8000", "6004", "6002", "4000", "unknown", null)) {
            assertEquals(WasherCheckoutStage.PENDING, settlement(paymentHint(code), null))
        }
    }

    @Test fun launcherFailureDoesNotRetry() = runBlocking {
        val request = assertNotNull(parse(order()))
        var calls = 0
        val sdk = object : WasherAlipayLauncher {
            override suspend fun launch(orderInfo: String): String {
                calls++
                error("fixture")
            }
        }
        repeat(2) { assertEquals(WasherPaymentHint.UNCERTAIN, request.launchOnce(sdk)) }
        assertEquals(1, calls)
    }

    @Test fun platformBridgeCallbacksAreSingleShot() = runBlocking {
        val authority = WasherPlatformBridge.createOrderAuthority { callback ->
            callback.complete("32.198000", "119.512000")
            callback.complete("0.0", "0.0")
        }
        val permit = assertNotNull(authority.authorize("d", "m", "s", "4.00", 1L))
        assertEquals("32.198000", permit.latitude)
        assertEquals("119.512000", permit.longitude)

        val request = assertNotNull(parse(order()))
        val cashier = WasherPlatformBridge.createCashier { _, callback ->
            callback.complete("9000")
            callback.complete("6001")
        }
        assertEquals(WasherPaymentHint.SUCCESS, cashier.present(request))
    }
}
