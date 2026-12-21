package com.ujsbox.feature.pangguai

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import kotlin.time.Clock

/**
 * A trusted, locally provisioned integration, not a switch in remote config.
 * The provider must obtain a fresh, consented location and the vendor's authorization
 * for this particular purchase. It never receives login credentials or payment data.
 */
interface WasherOrderAuthority {
    val alipayAppId: String
    suspend fun authorize(
        deviceId: String, machineId: String, modeId: String, amount: String, timestampMillis: Long,
    ): WasherOrderPermit?
}

/** Supplied by the authorized integration. Not serializable; never log or cache. */
class WasherOrderPermit(
    internal val latitude: String, internal val longitude: String, internal val proof: String,
) {
    internal fun valid(): Boolean {
        fun coordinate(value: String, limit: Double): Boolean =
            value.matches(Regex("-?[0-9]{1,3}(?:[.][0-9]{1,15})?")) &&
                value.toDoubleOrNull()?.let { it in -limit..limit } == true
        return coordinate(latitude, 90.0) && coordinate(longitude, 180.0) &&
            proof.length in 1..1024 && proof.all { it.code in 33..126 }
    }
}

internal class ApprovedWash(val purchase: WasherPurchase, val time: Long, val permit: WasherOrderPermit) {
    fun fresh() = Clock.System.now().toEpochMilliseconds() - time in 0L..30_000L
}

@Serializable
internal class WasherReceipt(val id: String, val number: String)

internal enum class WasherStatus { UNPAID, CLOSED, PAID, REFUNDING, REFUNDED, UNKNOWN }

/** Transactional routes are fixed. No balance debit, agreement, device command or automatic retry. */
internal class WasherMerchant(
    private val authority: WasherOrderAuthority,
    private val post: suspend (path: String, fields: Map<String, String>, approval: ApprovedWash?) -> JsonElement?,
) {
    private val appId = authority.alipayAppId
    private fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull

    suspend fun approve(purchase: WasherPurchase): ApprovedWash? {
        val time = Clock.System.now().toEpochMilliseconds()
        val permit = authority.authorize(purchase.deviceId, purchase.machineId, purchase.mode.id,
            purchase.mode.amount, time) ?: return null
        return ApprovedWash(purchase, time, permit).takeIf { permit.valid() && it.fresh() }
    }

    suspend fun create(approval: ApprovedWash): WasherReceipt? {
        val wash = approval.purchase
        val result = post("trade/create", mapOf("items" to wash.items, "promotions" to wash.exclusions),
            approval) as? JsonObject ?: return null
        val id = result.text("orderId")?.takeIf(PangguaiQrParser::isDeviceId) ?: return null
        val number = result.text("tradeNo")?.takeIf(PangguaiQrParser::isDeviceId) ?: return null
        return WasherReceipt(id, number)
    }

    private fun paymentFields(receipt: WasherReceipt) = mapOf("orderNo" to receipt.number, "payType" to "13")

    suspend fun prepare(receipt: WasherReceipt, amount: String): WasherAlipayRequest? {
        val result = post("pay/unify/prePay", paymentFields(receipt) + ("againFlag" to "0"), null)
            as? JsonObject ?: return null
        return WasherAlipayRequest.fromMerchant(result.text("prepayParam") ?: return null, appId, receipt.number, amount)
    }

    suspend fun query(receipt: WasherReceipt): WasherStatus {
        val paid = post("order/pay_status", paymentFields(receipt), null)
        if (paid == JsonPrimitive(true)) return WasherStatus.PAID
        if (paid != JsonPrimitive(false)) return WasherStatus.UNKNOWN
        val detail = post("order/detail", mapOf("orderId" to receipt.id), null) as? JsonObject
            ?: return WasherStatus.UNKNOWN
        if (detail.text("id") != receipt.id ||
            ("orderNo" in detail && detail.text("orderNo") != receipt.number)) return WasherStatus.UNKNOWN
        return when (detail.text("orderStatus")) {
            "0" -> WasherStatus.UNPAID
            "1" -> WasherStatus.CLOSED
            "4" -> WasherStatus.REFUNDING
            "5" -> WasherStatus.REFUNDED
            // A conflicting machine state is not proof that this payment succeeded.
            else -> WasherStatus.UNKNOWN
        }
    }
}
