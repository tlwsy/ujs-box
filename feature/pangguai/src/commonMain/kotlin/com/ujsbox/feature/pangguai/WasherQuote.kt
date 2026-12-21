package com.ujsbox.feature.pangguai

import kotlinx.serialization.json.*

/** Ephemeral catalogue selection. Do not persist it or use a display label as a product ID. */
internal class WasherItem private constructor(val id: String, val amount: String) {
    companion object {
        private val money = Regex("""[0-9]{1,6}(?:\.[0-9]{1,2})?""")
        fun yuan(raw: String?): String? {
            val s = raw?.trim()?.takeIf(money::matches) ?: return null
            return "${s.substringBefore('.').toInt()}.${s.substringAfter('.', "").padEnd(2, '0')}"
        }
        fun from(id: String?, price: String?): WasherItem? {
            val valid = id?.takeIf(PangguaiQrParser::isDeviceId) ?: return null
            return WasherItem(valid, yuan(price) ?: return null)
        }
    }
}

/** All reads are non-transactional. A channel listing is NOT an Alipay cashier order. */
internal class WasherQuote(
    private val read: suspend (String, Map<String, String>) -> JsonElement?,
) {
    private fun JsonObject.field(name: String) = (this[name] as? JsonPrimitive)?.contentOrNull

    suspend fun check(goods: String, mode: WasherItem): String {
        val device = read("goods/normal/details", mapOf("goodsId" to goods)) as? JsonObject
            ?: return "暂时无法核对设备，请稍后重试。"
        if (device.field("goodsId") != goods || device.field("categoryCode") != "00" ||
            device.field("payment") != "before" || device.field("isBluetooth") !in listOf("0", "false")) {
            return "此设备暂不支持核价，请在官方页面确认。"
        }
        if (device.field("deviceErrorCode") !in listOf(null, "", "0", "0000") ||
            !device.field("deviceErrorMsg").isNullOrBlank() ||
            (device.field("remainTime")?.toLongOrNull() ?: 0L) > 0L) {
            return "设备暂不可用，请先核对实时状态。"
        }
        val usable = read("appoint/checkMachineCanUse", mapOf("skuId" to mode.id)) as? JsonPrimitive
        if (usable == null || usable.isString || usable.booleanOrNull == null) return "暂时无法确认模式可用性。"
        if (usable.booleanOrNull != true) return "当前模式暂不可用，请稍后再试。"
        val org = device.field("orgId")?.takeIf { it.matches(Regex("[0-9]{1,32}")) }
        val request = buildJsonArray {
            addJsonObject {
                put("goodsId", goods)
                put("skuId", mode.id)
                put("amount", "1")
                put("num", "1")
                put("soldType", "1")
                put("price", "")
            }
        }
        val fields = buildMap {
            put("items", request.toString())
            put("promotions", "[]")
            put("isAutoSelectPromotion", "0")
            if (org != null) put("forbiddenPromotions", buildJsonArray {
                addJsonObject {
                    put("promotionType", "4")
                    put("promotionId", "0")
                    put("assetId", "0")
                    put("oldPromotionId", "3482")
                    put("orgId", org)
                }
            }.toString())
        }
        val quote = read("trade/preview/v4", fields) as? JsonObject ?: return "尚未取得报价，请在官方页面确认。"
        val item = (quote["items"] as? JsonArray)?.singleOrNull() as? JsonObject
        if (item == null || item.field("goodsId") != goods || item.field("skuId") != mode.id ||
            item.field("amount") != "1" || item.field("num") !in listOf(null, "1")) {
            return "报价项目与所选模式不符，请重新扫码。"
        }
        val amount = WasherItem.yuan(quote.field("realPrice")) ?: return "实付金额待确认。"
        if (amount != mode.amount) return "报价已变为 ¥$amount，请在官方页面核对。"
        if (amount == "0.00") return "服务报价 ¥0.00，请在官方页面确认是否启动。"
        val price = "服务报价 ¥$amount"
        val imei = device.field("imei")?.takeIf { it.isNotBlank() }
        if (org == null || imei == null) return "$price，支付方式待确认。"
        val channels = read("payChannelRoute/prePay", mapOf(
            "goodsId" to goods, "imei" to imei, "shopId" to org, "payPrice" to amount,
            "hitAd" to "0", "useTicket" to "0", "combineOrderStatus" to "false",
            "confirmSelectedStatus" to "false",
        )) as? JsonArray ?: return "$price，支付方式待确认。"
        val alipay = channels.filterIsInstance<JsonObject>().any { channel ->
            channel.field("method") == "13" && channel.field("autoPayState") in listOf("0", "false") &&
                channel.field("disabled") !in listOf("true", "1")
        }
        return if (alipay) "$price · 支持支付宝单次支付，尚未下单。"
            else "$price · 未确认支付宝单次支付渠道。"
    }
}
