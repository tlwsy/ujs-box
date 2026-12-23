package com.ujsbox.feature.card

import com.ujsbox.core.common.DomainError
import com.ujsbox.schoolauth.CampusFailure
import kotlinx.serialization.json.*

internal fun invalid(message: String = "暂时无法识别校园卡数据"): Nothing =
    throw CampusFailure(DomainError.ParseFailure(message))
internal fun expired(): Nothing = throw CampusFailure(DomainError.AuthExpired("校园卡授权已过期，请重新授权"))
internal fun JsonObject.str(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull?.trim()
    ?.takeUnless { it.lowercase() in setOf("null", "undefined") }.orEmpty()
internal fun JsonObject.obj(key: String) = this[key] as? JsonObject ?: invalid()
internal fun JsonObject.rows(key: String) = (this[key] as? JsonArray)?.map { it as? JsonObject ?: invalid() } ?: invalid()

private val unsafe = Regex("""(?i)https?|www\.|://|[a-z0-9-]+\.[a-z]{2,}|token|bearer|synjones|[a-z0-9_-]{24,}|\d{12,}|[\p{Cc}<>]""")
internal fun safeText(text: String): String? = text.takeIf { it.length in 1..160 && !unsafe.containsMatchIn(it) }
internal fun parseResponse(raw: String): JsonObject {
    val root = try { Json.parseToJsonElement(raw) as? JsonObject ?: invalid() }
    catch (_: IllegalArgumentException) { invalid() }
    val code = root.str("code").toIntOrNull() ?: invalid()
    if (code == 401) expired()
    val data = root["data"] as? JsonObject
    if (code != 200 || data?.str("retcode").orEmpty() !in setOf("", "0", "0000")) {
        val message = if (code == 200) data?.str("errmsg") else root.str("msg")
        throw CampusFailure(DomainError.HttpFailure(code, message?.let(::safeText) ?: "校园卡服务暂不可用，请稍后重试"))
    }
    return root
}

internal data class CardConfig(val type: String, val feeItem: String?, val codeRefreshSeconds: Int)
internal fun parseConfig(root: JsonObject): CardConfig {
    val data = root.obj("data")
    fun config(key: String): JsonObject = data[key] as? JsonObject ?: try {
        Json.parseToJsonElement(data.str(key)) as? JsonObject ?: invalid()
    } catch (_: IllegalArgumentException) { invalid() }
    val front = config("getFrontConfig")
    val type = config("getEcardConfig").str("type").takeIf { it in setOf("0", "1", "2") } ?: invalid()
    return CardConfig(type, front.str("recharge").takeIf { it.matches(Regex("[0-9]{1,18}")) },
        front.str("codeRefreshTime").toIntOrNull()?.coerceIn(5, 60) ?: 60)
}

// Parse exact decimal units without a floating-point conversion, including integral "123.00" fen.
private fun decimal(text: String, scale: Int): Long? {
    if (!text.matches(Regex("""-?[0-9]+(?:\.[0-9]+)?"""))) return null
    val fraction = text.substringAfter('.', "").trimEnd('0')
    if (fraction.length > scale) return null
    return (text.substringBefore('.') + fraction.padEnd(scale, '0')).toLongOrNull()
}
internal fun yuan(value: String) = decimal(value, 2)?.takeIf { it >= 0 }
private fun JsonObject.fen(key: String) = decimal(str(key), 0)
private fun add(a: Long?, b: Long?): Long? {
    if (a == null || b == null) return null
    if (b > 0 && a > Long.MAX_VALUE - b || b < 0 && a < Long.MIN_VALUE - b) return null
    return a + b
}

internal data class SubAccount(val type: String, val name: String, val balance: Long?)
internal data class CardRecord(
    val account: String, val name: String, val owner: String, val number: String, val db: Long?, val unsettled: Long?,
    val electronic: Long?, val accounts: List<SubAccount>, val blocked: Boolean,
) {
    override fun toString() = "CardRecord([REDACTED])"
    private val electronicTotal get() = electronic ?: accounts.takeIf { it.isNotEmpty() }
        ?.fold<SubAccount, Long?>(0L) { sum, item -> add(sum, item.balance) }

    fun withLiveBalance(live: CardRecord): CardRecord? {
        if (account != live.account || account.isBlank() || live.number.isNotEmpty() && number != live.number) return null
        val pair = live.db != null && live.unsettled != null
        return copy(db = if (pair) live.db else db, unsettled = if (pair) live.unsettled else unsettled,
            electronic = if (live.electronic != null || live.accounts.isNotEmpty()) live.electronicTotal else electronic,
            accounts = live.accounts.ifEmpty { accounts }, blocked = blocked || live.blocked)
    }
    fun summary(type: String, id: String): CardSummary {
        val physical = add(db, unsettled)
        val total = when (type) {
            "0" -> add(physical, electronicTotal)
            "1" -> electronicTotal
            "2" -> physical
            else -> null
        }
        return CardSummary(id, name, owner.take(1).let { if (it.isBlank()) "" else "$it**" },
            if (number.length > 4) "****" + number.takeLast(4) else "", total, electronicTotal, physical, unsettled, blocked)
    }
}
internal fun parseCards(root: JsonObject) = root.obj("data").rows("card").map { row ->
    CardRecord(row.str("account").ifBlank { invalid() }, row.str("cardname").ifBlank { "校园卡" },
        row.str("name"), row.str("sno"), row.fen("db_balance"), row.fen("unsettle_amount"), row.fen("elec_accamt"),
        (row["accinfo"] as? JsonArray).orEmpty().map {
            val sub = it as? JsonObject ?: invalid()
            SubAccount(sub.str("type"), sub.str("name"), sub.fen("balance"))
        }, row.str("lostflag") == "1" || row.str("freezeflag") == "1")
}

internal const val PAGE_SIZE = 30
internal fun billParams(page: Int, filter: BillDirectionFilter, month: String?) = buildMap {
    put("current", page.toString())
    put("size", PAGE_SIZE.toString())
    if (filter != BillDirectionFilter.ALL) put("type", if (filter == BillDirectionFilter.INCOME) "1" else "2")
    if (month != null) {
        if (!month.matches(Regex("""[0-9]{4}-(0[1-9]|1[0-2])"""))) invalid("请选择有效月份")
        val year = month.take(4).toInt()
        val last = when (month.takeLast(2)) {
            "02" -> if (year % 400 == 0 || year % 4 == 0 && year % 100 != 0) 29 else 28
            "04", "06", "09", "11" -> 30
            else -> 31
        }
        put("timeFrom", "$month-01")
        put("timeTo", "$month-$last")
    }
}
internal data class BillPage(val bills: List<CardBill>, val hasMore: Boolean)
internal fun parseBills(root: JsonObject, page: Int): BillPage {
    val data = root.obj("data")
    val records = data.rows("records").map { row ->
        val type = row.str("typeId")
        val merchant = row.str("toMerchant").replace(Regex("_[0-9]+$"), "")
        val pay = row.str("payName")
        val detail = row.str("resume")
        val title = when {
            type == "2" -> when {
                "微信" in pay -> "微信充值"
                "支付宝" in pay -> "支付宝充值"
                "银行" in pay -> "银行卡充值"
                else -> "校园卡充值"
            }
            type == "3" -> "校园卡退款"
            type == "5" -> "补助入账"
            type == "1" && merchant == "宏图" && pay == "电子账户消费" && row.str("tranCode") == "94" -> "洗浴消费"
            else -> listOf(merchant, detail, pay).firstOrNull { it.any(Char::isLetter) } ?: "校园卡消费"
        }
        val direction = when (row.str("typeFrom")) {
            "1" -> BillDirectionFilter.INCOME
            "2" -> BillDirectionFilter.EXPENSE
            else -> when (type) {
                "1", "4" -> BillDirectionFilter.EXPENSE
                "2", "3", "5" -> BillDirectionFilter.INCOME
                else -> BillDirectionFilter.ALL
            }
        }
        CardBill(row.str("orderId"), title, row.str("effectdateStr").ifBlank { row.str("jndatetimeStr") },
            row.fen("tranamt"), row.fen("cardBalance"), direction,
            row.str("turnoverType").ifBlank { row.str("consumeTypeName") }, merchant, pay, detail)
    }
    return BillPage(records, records.isNotEmpty() && (data.str("pages").toIntOrNull()?.let { page < it }
        ?: data.str("total").toLongOrNull()?.let { page.toLong() * PAGE_SIZE < it } ?: (records.size == PAGE_SIZE)))
}

internal class PayMethod(val choice: CodeMethod, val fields: Map<String, String>)
internal fun parseMethods(root: JsonObject) = root.rows("data").mapIndexedNotNull { index, row ->
    if (row.str("status").lowercase() !in setOf("1", "true") || row.str("account").isBlank() ||
        row.str("paytype").isBlank()) return@mapIndexedNotNull null
    PayMethod(CodeMethod(row.str("id").ifBlank { "method-$index" },
        row.str("name").ifBlank { row.str("title").ifBlank { "校园卡付款" } }),
        listOf("account", "payacc", "paytype").associateWith(row::str))
}.distinctBy { it.choice.id }

internal class PaymentPayload(val value: String, val ttl: Int) {
    override fun toString() = "PaymentPayload([REDACTED])"
}
internal fun parseCode(root: JsonObject, limit: Int): PaymentPayload {
    val data = root.obj("data")
    val value = ((data["barcode"] as? JsonArray)?.firstOrNull() as? JsonPrimitive)?.contentOrNull
    val ttl = data.str("expires").toIntOrNull() ?: 0
    if (value.isNullOrBlank() || value.length > 4096 || value.any { it.isWhitespace() || it.isISOControl() } ||
        ttl <= 0) invalid("付款码已失效，请重新获取")
    return PaymentPayload(value, minOf(ttl, limit))
}

internal fun parseRechargeRules(root: JsonObject): CardRechargeRules {
    val fee = root.obj("feeitem")
    val flag = fee.str("flag").getOrNull(7)
    return CardRechargeRules(yuan(fee.str("retain_money")), yuan(fee.str("maxmoney")),
        fee.str("layout").split(',').mapNotNull { yuan(it.trim()) }.distinct(), flag != '1', flag == '2')
}
