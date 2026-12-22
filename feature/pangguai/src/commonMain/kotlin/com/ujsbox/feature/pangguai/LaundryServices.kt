package com.ujsbox.feature.pangguai

import kotlinx.serialization.json.*

internal enum class WasherCategory(val code: String, val label: String) {
    CLOTHES("00", "洗衣机"),
    SHOES("01", "洗鞋机"),
    CLOTHES_DRYER("02", "烘干机"),
    HAIR_DRYER("03", "吹风机");

    val requiresAppointmentCheck get() = this == CLOTHES || this == SHOES

    companion object {
        fun fromCode(code: String?) = entries.firstOrNull { it.code == code }
        fun fromLabel(label: String) = entries.firstOrNull { it.label in label }

        // Display-only categories must stay outside the prepaid allowlist.
        fun labelForCode(code: String?): String? = when (code) {
            "04" -> "饮水机"
            "05" -> "充电"
            "08" -> "淋浴"
            "11" -> "空调"
            else -> fromCode(code)?.label
        }
    }
}

/** Only catalogue fields checked against the vendor's device pages. No order parameters. */
internal object LaundryServices {
    fun needsCategory(device: LaundryDeviceSummary) =
        WasherCategory.labelForCode(device.categoryCode) == null &&
            WasherCategory.fromLabel(device.categoryLabel) == null

    private val trailingMinutes = Regex("""\s*([0-9]{1,3})\s*min$""", RegexOption.IGNORE_CASE)

    private fun JsonObject.value(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull?.trim()
    private fun JsonObject.label(key: String, limit: Int) = value(key)?.takeIf {
        it.isNotBlank() && it.length <= limit && it.none(Char::isISOControl) && !it.contains("://")
    }

    // Prices are decimal yuan. Don't guess units, apply discounts or round binary floats.
    private fun JsonObject.price(): String =
        WasherItem.yuan(value("price"))?.let { "¥$it" } ?: "价格待确认"

    private fun JsonObject.minutes(key: String) =
        value(key)?.removeSuffix(".0")?.toIntOrNull()?.takeIf { it in 1..240 }

    fun parse(data: JsonElement?, category: String, categoryCode: String? = null): List<LaundryServiceOption> {
        if (data == null || data == JsonNull) return emptyList()
        val rows = data as? JsonArray ?: throw IllegalArgumentException("Invalid device catalog")
        val kind = if (categoryCode.isNullOrBlank()) {
            WasherCategory.fromLabel(category)
        } else {
            WasherCategory.fromCode(categoryCode)
        }
        val hairDryer = kind == WasherCategory.HAIR_DRYER || "吹风机" in category
        val clothesDryer = kind == WasherCategory.CLOTHES_DRYER && !hairDryer
        val canQuoteTier = categoryCode.isNullOrBlank() || kind == WasherCategory.CLOTHES_DRYER ||
            kind == WasherCategory.HAIR_DRYER
        var malformed = false
        val services = buildList {
            for (element in rows) {
                val row = element as? JsonObject
                val name = row?.label("name", 48)
                if (row == null || name == null) {
                    malformed = true
                    continue
                }
                val attrs = row.attributes()
                val scanAvailable = row.value("scanAvailable") ?: attrs?.value("scanAvailable")
                if (scanAvailable in listOf("false", "0") || row.value("stockState") == "0") continue
                val nested = (attrs?.get("amount") as? JsonObject)?.get("perPrice")
                val direct = attrs?.get("perPrice")
                // Even an empty or malformed tier list must never expose an outlet's base rate.
                if (hairDryer || nested != null || direct != null) {
                    val tiers = nested as? JsonArray ?: direct as? JsonArray
                    if (tiers == null) {
                        malformed = true
                        continue
                    }
                    val active = tiers.filterIsInstance<JsonObject>().mapNotNull { tier ->
                        if (tier["status"] != null && tier["status"] != JsonNull &&
                            tier.value("status") !in listOf("true", "1")) return@mapNotNull null
                        if (tier["delFlag"] != null && tier["delFlag"] != JsonNull &&
                            tier.value("delFlag") !in listOf("false", "0")) return@mapNotNull null
                        tier.minutes("time")?.let { it to tier }
                    }
                    for ((minutes, tier) in active.sortedBy { it.first }) {
                        add(LaundryServiceOption(
                            title = name, durationText = "$minutes 分钟", priceText = tier.price(), detailText = "",
                            pickupMinutes = if (clothesDryer) minutes else 0,
                            quoteItem = if (canQuoteTier) WasherItem.from(
                                row.value("skuId"), tier.value("price"), quantity = minutes, isTier = true,
                            ) else null,
                        ))
                    }
                } else {
                    val minutes = if (kind != null) row.minutes("unit") else null
                    val suffix = trailingMinutes.find(name)
                    val title = if (minutes != null && suffix?.groupValues?.get(1)?.toIntOrNull() == minutes)
                        name.removeSuffix(suffix.value).ifBlank { name } else name
                    add(LaundryServiceOption(
                        title = title, durationText = minutes?.let { "约 $it 分钟" }.orEmpty(),
                        priceText = row.price(), detailText = row.label("feature", 160).orEmpty(),
                        pickupMinutes = minutes ?: 0,
                        quoteItem = if (kind != null) WasherItem.from(row.value("skuId"), row.value("price")) else null,
                    ))
                }
            }
        }
        if (services.isEmpty() && malformed) throw IllegalArgumentException("Invalid service options")
        return services
    }

    private fun JsonObject.attributes(): JsonObject? =
        when (val ext = this["extAttr"]) {
            is JsonObject -> ext
            is JsonPrimitive -> try {
                ext.contentOrNull?.let { Json.parseToJsonElement(it) as? JsonObject }
            } catch (_: IllegalArgumentException) {
                // Discard this outlet, not the valid one beside it.
                null
            }
            else -> null
        }
}
