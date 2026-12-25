package com.ujsbox.feature.quzhi

import kotlinx.serialization.json.*
import kotlin.math.abs

internal object BathBilling {
    private fun fen(raw: String?): Long? {
        val value = raw?.trim() ?: return null
        val unsigned = if (value.startsWith('-') || value.startsWith('+')) value.drop(1) else value
        return when (val amount = probeMoney(unsigned, bill = true)) {
            is MoneyProbe.Found -> if (value.startsWith('-')) -amount.fen else amount.fen
            MoneyProbe.KnownZero -> 0L
            MoneyProbe.Unknown -> null
        }
    }

    private fun JsonObject.money(vararg keys: String) = keys.firstNotNullOfOrNull { fen(text(it)) }

    // Some ledger rows contain zero placeholders alongside the populated amount field.
    private fun amount(vararg values: Long?): Long? =
        values.firstOrNull { it != null && it != 0L } ?: values.firstOrNull { it != null }

    private fun row(item: JsonObject, source: BathSource): BathBill {
        val description = listOf("consumeType", "dealMark", "description", "areaName", "opName", "deviceName", "deviceTypeName")
            .mapNotNull { item.text(it) }.distinct().joinToString(" · ")
        val paid = amount(item.money("xfMoney"), item.money("consumeMoney"))
        val credit = amount(item.money("upMoney"), item.money("upLeadMoney"))
        val general = item.money("dealMoney")
        val kind = when {
            "退款" in description || "退费" in description || "退回" in description -> BathBillKind.REFUND
            "充值" in description || "充入" in description || (credit != null && credit != 0L && (paid ?: 0L) == 0L) -> BathBillKind.RECHARGE
            "吹风" in description || "吹发" in description -> BathBillKind.DRYER
            "热水器" in description -> BathBillKind.WATER_HEATER
            "洗浴" in description || "淋浴" in description -> BathBillKind.BATH
            else -> BathBillKind.OTHER
        }
        val income = kind == BathBillKind.RECHARGE || kind == BathBillKind.REFUND
        val amount = if (income) amount(credit, general, paid) else amount(paid, general, credit)
        val time = item.text("dealDate") ?: item.text("time") ?: item.text("consumeDate")
        return BathBill(source, kind, time, description, amount?.let { if (income) abs(it) else -abs(it) },
            item.money("afterMoney"))
    }

    fun logistics(data: JsonElement?, page: Int, now: Long): BathLedger {
        val obj = data as? JsonObject
        val entries = data as? JsonArray ?: listOf("list", "billList", "rows", "records", "dataList", "pageList")
            .firstNotNullOfOrNull { obj?.get(it) as? JsonArray } ?: invalidData()
        val bills = entries.map { row(it as? JsonObject ?: invalidData(), BathSource.LOGISTICS) }
        val direct = obj?.money("balance", "money", "walletMoney", "accountRealMoney", "accountMoney")
        val recent = bills.filter { it.afterMoneyFen != null }.maxByOrNull {
            val time = it.time
            waterDate(time) ?: when (time?.length) {
                10 -> time.toLongOrNull()?.times(1000L) ?: waterDate("$time 00:00:00")
                13 -> time.toLongOrNull()
                else -> null
            } ?: Long.MIN_VALUE
        }
        val more = obj?.text("hasMore")?.toBooleanStrictOrNull()
            ?: (obj?.text("totalPage") ?: obj?.text("pages"))?.toIntOrNull()?.let { page < it }
            ?: bills.isNotEmpty()
        return BathLedger(bills, direct ?: recent?.afterMoneyFen, when {
            direct != null -> BathBalanceSource.WALLET
            recent != null -> BathBalanceSource.LAST_TRANSACTION
            else -> null
        }, page, more && bills.isNotEmpty(), lastSyncedEpochMillis = now)
    }

    fun campus(data: JsonElement?): List<BathBill> = (data as? JsonArray ?: invalidData()).mapNotNull {
        val wrapper = it as? JsonObject ?: invalidData()
        val bill = wrapper["consumeBillDTO"] as? JsonObject ?: wrapper
        row(bill, BathSource.CAMPUS).takeIf { entry ->
            entry.kind == BathBillKind.DRYER || entry.kind == BathBillKind.WATER_HEATER
        }
    }

    fun wallet(data: JsonElement?) = (data as? JsonObject)?.money("accountRealMoney", "money") ?: invalidData()
}
