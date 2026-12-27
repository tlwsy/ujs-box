package com.ujsbox.feature.pangguai

import kotlinx.serialization.json.*
import kotlin.time.Clock

/** Ephemeral catalogue selection. Do not persist it or use a display label as a product ID. */
internal class WasherItem private constructor(
    val id: String,
    val amount: String,
    val quantity: Int,
    val isTier: Boolean,
) {
    companion object {
        private val money = Regex("""[0-9]{1,6}(?:\.[0-9]{1,2})?""")
        fun yuan(raw: String?): String? {
            val s = raw?.trim()?.takeIf(money::matches) ?: return null
            return "${s.substringBefore('.').toInt()}.${s.substringAfter('.', "").padEnd(2, '0')}"
        }
        fun from(id: String?, price: String?, quantity: Int = 1, isTier: Boolean = quantity != 1): WasherItem? {
            if (quantity !in 1..240 || (!isTier && quantity != 1)) return null
            val valid = id?.takeIf(PangguaiQrParser::isDeviceId) ?: return null
            return WasherItem(valid, yuan(price) ?: return null, quantity, isTier)
        }
    }
}

/** The only allowed purchase is one full-price, non-Bluetooth, prepaid service.
 * Keep both serialized fields from the validated preview, never rebuild them in the UI. */
internal class WasherPurchase(
    val deviceId: String,
    val machineId: String,
    val categoryCode: String,
    val mode: WasherItem,
    val items: String,
    val exclusions: String,
    val thirdChannel: String? = null,
    val outVoucherId: String? = null,
)

internal class QuoteResult(val message: String, val purchase: WasherPurchase? = null)

/** All reads are non-transactional. A channel listing is NOT an Alipay cashier order. */
internal class WasherQuote(
    private val read: suspend (String, Map<String, String>) -> JsonElement?,
) {
    private fun JsonObject.field(name: String) = (this[name] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.optional(name: String, vararg allowed: String): Boolean =
        this[name] == null || this[name] == JsonNull || field(name) in allowed

    // Even an unchanged total is unsafe if a voucher or account asset was selected.
    private fun noSelectedBenefits(quote: JsonObject, exclusion: JsonObject?): Boolean {
        val raw = quote["promotions"]?.takeUnless { it == JsonNull } ?: return true
        val groups = raw as? JsonArray ?: return false
        fun unused(item: JsonObject) = item["isUsed"] == null || item["isUsed"] == JsonNull ||
            item["isUsed"] == JsonPrimitive(false)
        for (group in groups) {
            if (group !is JsonObject) return false
            var excluded = false
            for (key in listOf("options", "participateList")) {
                val options = group[key]?.takeUnless { it == JsonNull } ?: continue
                if (options !is JsonArray) return false
                for (option in options) {
                    if (option !is JsonObject) return false
                    if (unused(option)) continue
                    // Some previews mark the explicit "do not use coins" choice as selected.
                    if (option["isUsed"] != JsonPrimitive(true) || exclusion == null ||
                        group.field("promotionType") != "4" ||
                        exclusion.keys.any { option.field(it) != exclusion.field(it) }) return false
                    excluded = true
                }
            }
            if (!unused(group) && !(excluded && group["isUsed"] == JsonPrimitive(true))) return false
        }
        return true
    }

    suspend fun check(goods: String, mode: WasherItem): QuoteResult {
        if (!PangguaiQrParser.isDeviceId(goods)) return QuoteResult("设备编号无效，请重新扫码。")
        val device = read("goods/normal/details", mapOf("goodsId" to goods)) as? JsonObject
            ?: return QuoteResult("暂时无法核对设备，请稍后重试。")
        val category = WasherCategory.fromCode(device.field("categoryCode"))
        if (device.field("goodsId") != goods || category == null ||
            (category.requiresAppointmentCheck && (mode.quantity != 1 || mode.isTier)) ||
            (category == WasherCategory.HAIR_DRYER && !mode.isTier) ||
            device.field("payment") != "before" || !device.optional("isBluetooth", "0", "false")) {
            return QuoteResult("此设备暂不支持在线下单，请用支付宝扫码。")
        }
        if (!device.optional("deviceErrorCode", "", "0", "0000") || !device.optional("deviceErrorMsg", "") ||
            !device.optional("available", "true", "1") ||
            DeviceCountdowns.untilEnd(device.field("endUseTimeValue"), Clock.System.now().toEpochMilliseconds(),
                device.field("endUseTime")) != null ||
            listOf("remainTime", "remainingSeconds", "remainingMinutes").any { !device.optional(it, "0") }) {
            return QuoteResult("设备当前不可用，请刷新状态后再试。")
        }
        if (category.requiresAppointmentCheck) {
            val usable = read("appoint/checkMachineCanUse", mapOf("skuId" to mode.id)) as? JsonPrimitive
            if (usable == null || usable.isString || usable.booleanOrNull == null) return QuoteResult("暂时无法确认模式可用性。")
            if (usable.booleanOrNull != true) return QuoteResult("当前模式暂不可用，请稍后再试。")
        }
        val org = device.field("orgId")?.takeIf { it.matches(Regex("[0-9]{1,19}")) && it.toLongOrNull() != null }
        val quantity = mode.quantity.toString()
        val request = buildJsonArray {
            addJsonObject {
                put("goodsId", goods)
                put("skuId", mode.id)
                put("amount", quantity)
                put("num", quantity)
                put("soldType", "1")
                put("price", "")
            }
        }
        val exclusion = org?.let {
            buildJsonObject {
                put("promotionType", "4")
                put("promotionId", "0")
                put("assetId", "0")
                put("oldPromotionId", "3482")
                put("orgId", it)
            }
        }
        val fields = buildMap {
            put("items", request.toString())
            put("promotions", "[]")
            put("isAutoSelectPromotion", "0")
            if (exclusion != null) put("forbiddenPromotions", JsonArray(listOf(exclusion)).toString())
        }
        val quote = read("trade/preview/v4", fields) as? JsonObject ?: return QuoteResult("尚未取得报价，请在官方页面确认。")
        val item = (quote["items"] as? JsonArray)?.singleOrNull() as? JsonObject
        if (item == null || item.field("goodsId") != goods || item.field("skuId") != mode.id ||
            item.field("amount") != quantity || !item.optional("num", quantity, "1") || !item.optional("soldType", "1")) {
            return QuoteResult("报价项目与所选模式不符，请重新扫码。")
        }
        if (!quote.optional("tradeType", "0", "1") || !noSelectedBenefits(quote, exclusion)) {
            return QuoteResult("该模式含特殊优惠或套餐，请用支付宝扫码启动。")
        }
        val amount = WasherItem.yuan(quote.field("realPrice")) ?: return QuoteResult("实付金额待确认。")
        if (amount != mode.amount) return QuoteResult("价格已变动为 ¥$amount，请刷新后确认。")
        if (amount == "0.00") return QuoteResult("免费模式（¥0.00），请用支付宝扫码启动。")
        val price = "实付 ¥$amount"
        val imei = device.field("imei")?.takeIf(PangguaiQrParser::isDeviceId)
        if (org == null || imei == null) return QuoteResult("$price，支付方式待确认。")
        val channels = read("payChannelRoute/prePay", mapOf(
            "goodsId" to goods, "imei" to imei, "shopId" to org, "payPrice" to amount,
            "hitAd" to "0", "useTicket" to "0", "combineOrderStatus" to "false",
            "confirmSelectedStatus" to "false",
        )) as? JsonArray ?: return QuoteResult("$price，支付方式待确认。")
        val alipayRoutes = channels.filterIsInstance<JsonObject>().filter { channel ->
            channel.field("method") == "13" &&
                channel.optional("autoPayState", "0", "false") &&
                channel.optional("disabled", "false", "0")
        }
        val chosen = alipayRoutes.firstOrNull {
            it.optional("thirdChannel", "") && it.optional("outVoucherId", "")
        } ?: alipayRoutes.firstOrNull()
            ?: return QuoteResult("$price · 暂无法用支付宝直接付款")
        val thirdChannel = chosen.field("thirdChannel")?.takeIf(String::isNotBlank)
        val outVoucherId = chosen.field("outVoucherId")?.takeIf(String::isNotBlank)
        return QuoteResult(
            "$price · 支持支付宝付款",
            WasherPurchase(
                deviceId = goods,
                machineId = imei,
                categoryCode = category.code,
                mode = mode,
                items = fields.getValue("items"),
                exclusions = fields.getValue("forbiddenPromotions"),
                thirdChannel = thirdChannel,
                outVoucherId = outVoucherId,
            ),
        )
    }
}
