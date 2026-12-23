package com.ujsbox.feature.card

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

private val keys = listOf("campus", "building", "floor", "room")
internal fun DormBinding.options() = listOf(campus, building, floor, room)
internal fun dormFields(selected: List<DormOption>): Map<String, String> {
    if (selected.size > 4 || selected.any { it.id.isBlank() || it.id.length > 200 }) invalid("宿舍信息不完整")
    return keys.zip(selected.map { it.id }).toMap() + mapOf(
        "feeitemid" to "408", "level" to selected.size.toString(), "type" to if (selected.size == 4) "IEC" else "select")
}
internal fun parseOptions(root: JsonObject) = root.obj("map").rows("data")
    .map { DormOption(it.str("value"), it.str("name")) }
    .filter { it.id.length in 1..200 && it.name.isNotBlank() }.distinctBy { it.id }

private fun plainText(value: String) = value.take(8192)
    .replace(Regex("""(?is)<(script|style)\b[^>]*>.*?</\1\s*>"""), "")
    .replace(Regex("<[^>]*>"), " ").replace("&nbsp;", " ").replace("&amp;", "&")
    .replace(Regex("""\s+"""), " ").trim()

internal fun parseElectricRules(root: JsonObject): ElectricityRules {
    val fee = root.obj("feeitem")
    return ElectricityRules(fee.str("price"), yuan(fee.str("retain_money")), yuan(fee.str("maxmoney")),
        plainText(fee.str("remark")))
}
internal fun parseElectricity(root: JsonObject): ElectricityUiState {
    val map = root.obj("map")
    val kwh = map.obj("data").str("lastSd").toDoubleOrNull()?.takeIf { it.isFinite() && it in 0.0..100000.0 }
        ?: invalid("学校未返回有效的宿舍剩余电量")
    val details = map["showData"] as? JsonObject
    return ElectricityUiState(remainingKwh = kwh,
        showDetails = details?.let { data -> data.keys.map { ElectricityDetailItem(plainText(it), plainText(data.str(it))) } }.orEmpty(),
        customPrice = map.str("customPrice").ifBlank { null }, rechargeBlocked = map.str("notPay") in setOf("1", "true"),
        tip = safeText(plainText(map.str("tipinfo"))), minFen = yuan(map.str("minMoney")), fixedFen = yuan(map.str("money")))
}

@Serializable
internal data class Reading(val at: Long, val kwh: Double)
@Serializable
internal data class MeterHistory(val readings: List<Reading> = emptyList(), val lastCheckedAt: Long? = null) {
    fun record(at: Long, kwh: Double): MeterHistory {
        val last = readings.lastOrNull()
        val updated = when {
            last == null || at < last.at -> listOf(Reading(at, kwh))
            last.kwh == kwh -> readings
            else -> (readings + Reading(at, kwh)).takeLast(64)
        }
        return MeterHistory(updated, at)
    }
    // Recharges start a new consumption interval. Ignore short samples and old academic terms.
    fun estimate(): Double? {
        val end = readings.lastOrNull() ?: return null
        val day = 86_400_000L
        var start = end
        for (previous in readings.asReversed().drop(1)) {
            if (previous.kwh <= start.kwh || previous.at >= start.at || end.at - previous.at > 14 * day) break
            start = previous
        }
        val duration = end.at - start.at
        if (duration < day / 4) return null
        return (end.kwh * duration / day / (start.kwh - end.kwh)).takeIf { it.isFinite() }
    }
}
