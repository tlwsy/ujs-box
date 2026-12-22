package com.ujsbox.feature.pangguai

import kotlinx.serialization.json.*

internal enum class WasherCategory(val code: String, val label: String) {
    CLOTHES("00", "洗衣机"),
    SHOES("01", "洗鞋机");

    companion object {
        fun fromCode(code: String?) = entries.firstOrNull { it.code == code }
    }
}

/** Only catalogue fields checked against the vendor's device pages. No order parameters. */
internal object LaundryServices {
    private fun washerName(label: String) = WasherCategory.entries.any { it.label in label }

    fun needsCategory(device: LaundryDeviceSummary) =
        WasherCategory.fromCode(device.categoryCode) == null &&
            !washerName(device.categoryLabel) && "吹风机" !in device.categoryLabel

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
        // An explicit non-washer code vetoes a misleading name. Dryer outlets always use tiers.
        val laundry = if (categoryCode.isNullOrBlank()) washerName(category) else WasherCategory.fromCode(categoryCode) != null
        val dryer = category.contains("吹风机")
        var malformed = false
        val services = buildList {
            for (element in rows) {
                val row = element as? JsonObject
                val name = row?.label("name", 48)
                if (row == null || name == null) {
                    malformed = true
                    continue
                }
                if (row.value("scanAvailable") in listOf("false", "0") || row.value("stockState") == "0") continue
                if (dryer) {
                    // Each row is an outlet. Its base unit price is NOT a selectable tier.
                    val tiers = row.tiers()
                    if (tiers == null) {
                        malformed = true
                        continue
                    }
                    for (tier in tiers.filterIsInstance<JsonObject>()) {
                        if (tier.value("status") !in listOf("true", "1") ||
                            tier.value("delFlag") !in listOf(null, "false", "0")) continue
                        val minutes = tier.minutes("time") ?: continue
                        add(LaundryServiceOption(name, "$minutes 分钟", tier.price(), ""))
                    }
                } else {
                    val minutes = if (laundry) row.minutes("unit") else null
                    val suffix = trailingMinutes.find(name)
                    val title = if (minutes != null && suffix?.groupValues?.get(1)?.toIntOrNull() == minutes)
                        name.removeSuffix(suffix.value).ifBlank { name } else name
                    add(LaundryServiceOption(
                        title = title, durationText = minutes?.let { "约 $it 分钟" }.orEmpty(),
                        priceText = row.price(), detailText = row.label("feature", 160).orEmpty(),
                        pickupMinutes = minutes ?: 0,
                        quoteItem = if (laundry) WasherItem.from(row.value("skuId"), row.value("price")) else null,
                    ))
                }
            }
        }
        if (services.isEmpty() && malformed) throw IllegalArgumentException("Invalid service options")
        return services
    }

    private fun JsonObject.tiers(): JsonArray? {
        val attrs = when (val ext = this["extAttr"]) {
            is JsonObject -> ext
            is JsonPrimitive -> try {
                ext.contentOrNull?.let { Json.parseToJsonElement(it) as? JsonObject }
            } catch (_: IllegalArgumentException) {
                // Discard this outlet, not the valid one beside it.
                null
            }
            else -> null
        }
        return ((attrs?.get("amount") as? JsonObject)?.get("perPrice") ?: attrs?.get("perPrice")) as? JsonArray
    }
}
