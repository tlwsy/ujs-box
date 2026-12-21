package com.ujsbox.feature.pangguai

import io.ktor.http.URLDecodeException
import io.ktor.http.decodeURLQueryComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.serialization.json.*

/** A client callback is a hint only. The original merchant order must be checked separately. */
enum class WasherPaymentHint { SUCCESS, CANCELLED, UNCERTAIN }

/** Bound to the initiating foreground activity, never stored in UI state. */
fun interface WasherCashier {
    suspend fun present(request: WasherAlipayRequest): WasherPaymentHint
}

/** Native bridge. Only the signed order travels to the SDK; never pass account data. */
interface WasherAlipayLauncher {
    suspend fun launch(orderInfo: String): String?
}

internal fun paymentHint(code: String?): WasherPaymentHint = when (code) {
    "9000" -> WasherPaymentHint.SUCCESS
    "6001" -> WasherPaymentHint.CANCELLED
    else -> WasherPaymentHint.UNCERTAIN
}

/** Only the authenticated merchant adapter may issue a request. Never accept order strings
 * from QR codes, deep links, saved state or UI events. Not serializable or reusable. */
class WasherAlipayRequest private constructor(raw: String) {
    private val payload = MutableStateFlow<String?>(raw)
    suspend fun launchOnce(launcher: WasherAlipayLauncher): WasherPaymentHint {
        val order = payload.getAndUpdate { null } ?: return WasherPaymentHint.UNCERTAIN
        return try {
            paymentHint(launcher.launch(order))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // SDK exceptions can include the full order. Do not report them or resubmit.
            WasherPaymentHint.UNCERTAIN
        }
    }
    override fun toString() = "WasherAlipayRequest([redacted])"

    internal class ValidationResult(val request: WasherAlipayRequest?, val reason: String? = null)

    internal companion object {
        // Shape and binding checks only. Signature verification belongs to Alipay.
        fun fromMerchant(raw: String, appId: String?, tradeNo: String, amount: String): WasherAlipayRequest? =
            validate(raw, appId, tradeNo, amount).request

        fun validate(raw: String, appId: String?, tradeNo: String, amount: String): ValidationResult {
            if (raw.length !in 1..32768 || raw.any(Char::isISOControl)) return ValidationResult(null, "RAW_SHAPE")
            if (tradeNo.isBlank() || amount == "0.00" || WasherItem.yuan(amount) != amount) return ValidationResult(null, "EXPECTED_AMOUNT")
            if (appId != null && appId.isBlank()) return ValidationResult(null, "EXPECTED_APP_ID")
            val fields = mutableMapOf<String, String>()
            try {
                for (entry in raw.split('&')) {
                    if ('=' !in entry) return ValidationResult(null, "QUERY_ENTRY")
                    val key = entry.substringBefore('=').decodeURLQueryComponent()
                    if (key.isBlank() || key in fields) return ValidationResult(null, "DUPLICATE_KEY")
                    if (key in forbiddenContractKeys) return ValidationResult(null, "CONTRACT_FIELD")
                    fields[key] = entry.substringAfter('=').decodeURLQueryComponent(plusIsSpace = true)
                }
                val actualAppId = fields["app_id"] ?: return ValidationResult(null, "MISSING_APP_ID")
                if (appId != null) {
                    if (actualAppId != appId) return ValidationResult(null, "APP_ID_MISMATCH")
                } else if (!actualAppId.matches(Regex("[0-9]{10,32}"))) {
                    return ValidationResult(null, "APP_ID_FORMAT")
                }
                if (fields["method"] != "alipay.trade.app.pay") return ValidationResult(null, "METHOD_INVALID")
                if (fields["sign_type"] !in setOf("RSA2", "RSA") || fields["sign"].isNullOrBlank()) {
                    return ValidationResult(null, "SIGN_INVALID")
                }
                val biz = Json.parseToJsonElement(fields["biz_content"] ?: return ValidationResult(null, "MISSING_BIZ")) as? JsonObject
                    ?: return ValidationResult(null, "BIZ_OBJECT")
                // Permit only a single app purchase, never agreements, instalments or automatic deductions.
                if (containsForbiddenContract(biz)) return ValidationResult(null, "CONTRACT_BIZ")
                val rawProduct = biz["product_code"]?.takeUnless { it == JsonNull }
                if (rawProduct != null && (rawProduct !is JsonPrimitive || !rawProduct.isString)) {
                    return ValidationResult(null, "PRODUCT_TYPE")
                }
                val product = rawProduct?.contentOrNull.orEmpty()
                if (product.isNotEmpty() && product != "QUICK_MSECURITY_PAY") return ValidationResult(null, "PRODUCT_CODE")
                val outTradeNo = biz["out_trade_no"]?.jsonPrimitive?.contentOrNull
                if (outTradeNo.isNullOrBlank()) return ValidationResult(null, "MISSING_OUT_TRADE_NO")
                if (appId != null && outTradeNo != tradeNo) return ValidationResult(null, "OUT_TRADE_NO_MISMATCH")
                if (WasherItem.yuan(biz["total_amount"]?.jsonPrimitive?.contentOrNull) != amount) {
                    return ValidationResult(null, "AMOUNT_MISMATCH")
                }
                return ValidationResult(WasherAlipayRequest(raw))
            } catch (_: URLDecodeException) {
                return ValidationResult(null, "URL_DECODE")
            } catch (_: IllegalArgumentException) {
                return ValidationResult(null, "JSON_PARSE")
            }
        }

        private fun containsForbiddenContract(element: JsonElement): Boolean = when (element) {
            is JsonObject -> element.entries.any { (k, v) -> k in forbiddenContractKeys || containsForbiddenContract(v) }
            is JsonArray -> element.any(::containsForbiddenContract)
            else -> false
        }

        private val forbiddenContractKeys = setOf(
            "agreement_sign_params", "agreement_no", "period_rule_params",
            "sign_scene", "personal_product_code", "sign_params", "access_params",
        )
    }
}

/** Single-attempt in-memory merchant. Its receipts can't be passed to PayTask. */
private class TestMerchant {
    class Order(val item: WasherItem, val device: String)
    private var created: Order? = null
    private var paid: Boolean? = null
    private var delayed = false

    fun create(device: String, item: WasherItem): Order {
        check(created == null)
        return Order(item, device).also { created = it }
    }

    fun prepare(order: Order, device: String, item: WasherItem): Boolean =
        order === created && order.device == device && order.item.id == item.id &&
            order.item.amount == item.amount && item.amount != "0.00"

    fun complete(order: Order, result: WasherSimulationResult): String {
        check(order === created)
        return when (result) {
            WasherSimulationResult.SUCCESS -> { paid = true; "9000" }
            WasherSimulationResult.CANCEL -> { paid = false; "6001" }
            WasherSimulationResult.PENDING -> { delayed = true; "8000" }
        }
    }

    fun query(order: Order): Boolean? {
        if (order !== created) return null
        val previous = paid
        if (delayed) {
            delayed = false
            paid = true
        }
        return previous
    }
}

/** Local simulation. It has no HTTP client, account, persistent store or SDK dependency. */
internal class SimulatedWasherOrder private constructor(
    private val deviceName: String, private val option: LaundryServiceOption,
    private val merchant: TestMerchant, private val order: TestMerchant.Order,
) {
    private var clientHint = WasherPaymentHint.UNCERTAIN

    private fun snapshot(stage: WasherCheckoutStage, message: String) = WasherCheckout(
        deviceName, option.title, option.priceText, option.durationText, stage, simulated = true, message = message,
    )

    var current = snapshot(WasherCheckoutStage.CASHIER, "本机模拟订单，不会唤起真实支付宝。")
        private set

    fun answer(checkout: WasherCheckout, result: WasherSimulationResult) {
        if (checkout !== current || current.stage != WasherCheckoutStage.CASHIER) return
        clientHint = paymentHint(merchant.complete(order, result))
        reconcile()
    }

    fun recheck(checkout: WasherCheckout) {
        if (checkout === current && checkout.stage == WasherCheckoutStage.PENDING) reconcile()
    }

    private fun reconcile() {
        val confirmed = merchant.query(order)
        current = when (settlement(clientHint, confirmed)) {
            WasherCheckoutStage.PAID -> snapshot(WasherCheckoutStage.PAID, "模拟订单已核对成功。未实际扣款或启动设备。")
            WasherCheckoutStage.CANCELLED -> snapshot(WasherCheckoutStage.CANCELLED, "已取消模拟支付，未扣款。")
            else -> snapshot(WasherCheckoutStage.PENDING, "模拟结果待确认。请查询原订单，无需重新付款。")
        }
    }

    companion object {
        fun create(page: LaundryCatalog, option: LaundryServiceOption): SimulatedWasherOrder? {
            if (page.loading || page.checkout != null || page.options.none { it === option }) return null
            val item = option.quoteItem ?: return null
            if (!option.canSimulatePayment || option.priceText != "¥${item.amount}") return null
            val merchant = TestMerchant()
            val order = merchant.create(page.deviceId, item)
            if (!merchant.prepare(order, page.deviceId, item)) return null
            return SimulatedWasherOrder(page.deviceName, option, merchant, order)
        }
    }
}

/** Even a 9000 cannot transition a real or test order to PAID without merchant confirmation. */
internal fun settlement(hint: WasherPaymentHint, paid: Boolean?): WasherCheckoutStage = when {
    paid == true -> WasherCheckoutStage.PAID
    paid == false && hint == WasherPaymentHint.CANCELLED -> WasherCheckoutStage.CANCELLED
    else -> WasherCheckoutStage.PENDING
}
