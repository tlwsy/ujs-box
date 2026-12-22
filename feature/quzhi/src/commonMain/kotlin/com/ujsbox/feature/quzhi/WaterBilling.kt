package com.ujsbox.feature.quzhi

import kotlinx.serialization.json.*
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

// Billing is by Chinese calendar month, independent of the phone's time zone.
internal fun waterMonth(ms: Long) = (Instant.fromEpochMilliseconds(ms) + 8.hours).toString().take(7)

private val localDate = Regex("""\d{4}-\d{2}-\d{2}[ T]\d{2}:\d{2}:\d{2}(\.\d{1,3})?""")
private val compactDate = Regex("""(\d{4})(\d{2})(\d{2})(\d{2})(\d{2})(\d{2})""")
internal fun waterDate(value: String?): Long? {
    if (value == null) return null
    val date = compactDate.replace(value, "$1-$2-$3T$4:$5:$6")
    if (!localDate.matches(date)) return null
    return Instant.parseOrNull(date.replace(' ', 'T') + "+08:00")?.toEpochMilliseconds()
}

private const val MAX_SECONDS = 2 * 60 * 60L
private const val CLOCK_SLACK = 15_000L
internal fun WaterSessionSnapshot.matchesStart(ms: Long, now: Long): Boolean =
    startedAtEpochMillis in 1..(now + CLOCK_SLACK) && ms <= now + CLOCK_SLACK &&
        ms - startedAtEpochMillis in -CLOCK_SLACK..90_000L

internal fun WaterSessionSnapshot.billingMonths(now: Long, receiptMonth: String?): Set<String> = buildSet {
    receiptMonth?.let { add(it) }
    if (startedAtEpochMillis in 1..(now + CLOCK_SLACK)) {
        add(waterMonth(startedAtEpochMillis - CLOCK_SLACK))
        add(waterMonth(startedAtEpochMillis))
        add(waterMonth(minOf(now + CLOCK_SLACK, startedAtEpochMillis + MAX_SECONDS * 1000)))
    }
    add(waterMonth(now))
}

internal fun WaterSessionSnapshot.elapsedAt(now: Long) = elapsed(null, null, now)

internal fun WaterSessionSnapshot.elapsed(result: JsonObject?, bill: JsonObject?, liveAt: Long? = null): Long {
    // createTime changes on every query. consumeDate usually denotes the start, not the duration.
    val previous = elapsedSeconds.takeIf { it in 0..MAX_SECONDS } ?: 0L
    for (source in listOfNotNull(result, bill)) {
        for (key in listOf("useTime", "time")) {
            val seconds = source.text(key)?.toLongOrNull()
            if (seconds != null && seconds in 1..MAX_SECONDS) return seconds
        }
    }
    val start = waterDate(bill?.text("consumeDate")) ?: waterDate(result?.text("consumeDate"))
        ?: startedAtEpochMillis.takeIf { it > 0 } ?: return previous
    val end = liveAt ?: waterDate(bill?.text("dealDate")) ?: waterDate(result?.text("dealDate"))
        ?: waterDate(result?.text("consumeTime")) ?: return previous
    val duration = (end - start).takeIf { it in 1..MAX_SECONDS * 1000 }?.div(1000) ?: return previous
    return if (liveAt != null) maxOf(duration, previous) else duration
}

internal fun JsonObject.hasValue(key: String) = get(key)?.let { it !is JsonNull } == true
internal fun JsonObject.vendorNumber(): String? {
    if (!hasValue("orderNo")) return null
    val number = text("orderNo") ?: invalidData()
    if (!number.matches(Regex("[A-Za-z0-9_-]{1,64}")) || number in listOf("true", "false", "null")) invalidData()
    return number
}
internal fun JsonObject.hasDevice() = hasValue("deviceSnCode") || hasValue("snCode")
internal fun JsonObject.matchesDeviceSerial(session: WaterSessionSnapshot): Boolean =
    listOf("snCode", "deviceSnCode").all { !hasValue(it) || text(it) == session.deviceId }
internal fun JsonObject.matchesContext(session: WaterSessionSnapshot, auth: LoginSession): Boolean =
    matchesDeviceSerial(session) &&
        listOf("accountId", "orderAccountId", "sourceAccountId").all { !hasValue(it) || text(it) == auth.accountId } &&
        listOf("projectId", "sourceProjectId").all { !hasValue(it) || text(it) == auth.projectId }

private val nonConsumption = listOf("rechargeBillDTO", "refundBillDTO", "monthCardBillDTO", "laundryBillDTO")
internal suspend fun QzxyCloudClient.bills(
    auth: LoginSession, session: WaterSessionSnapshot, months: Set<String>
): List<JsonObject> = buildList {
    for (month in months) {
        val rows = get("order/query/account/bill/list", auth, mapOf("month" to month, "billRequestType" to "2"))
            as? JsonArray ?: invalidData()
        for (item in rows) {
            val row = item as? JsonObject ?: invalidData()
            if (nonConsumption.any(row::hasValue)) continue
            val bill = row["consumeBillDTO"] as? JsonObject ?: invalidData()
            if (!row.matchesContext(session, auth)) invalidData()
            add(bill)
        }
    }
}.distinct()

internal fun JsonObject.matchesDevice(session: WaterSessionSnapshot): Boolean {
    if (hasDevice()) return matchesDeviceSerial(session)
    val name = session.deviceName.trim().takeIf { it.isNotEmpty() } ?: return false
    val description = text("description")?.replace('：', ':')?.substringAfter(':')?.trim()
    return (text("deviceName")?.trim() ?: description) == name
}

internal fun JsonObject.inWindow(session: WaterSessionSnapshot, at: Long): Boolean {
    // Missing identifiers cannot prove that a row belongs to another device, even for archiving.
    if (!hasDevice() && text("deviceName") == null && text("description") == null &&
        waterDate(text("consumeDate"))?.let { session.matchesStart(it, at) } != false) invalidData()
    if (!matchesDevice(session)) return false
    return session.matchesStart(waterDate(text("consumeDate")) ?: invalidData(), at)
}

// A bill sequence (orderId) is only a detail lookup key. It must never become an orderNo.
internal suspend fun QzxyCloudClient.withOrderNumber(
    bill: JsonObject, auth: LoginSession, session: WaterSessionSnapshot
): JsonObject {
    if (bill.vendorNumber() != null) return bill
    val id = bill.text("orderId") ?: invalidData()
    val date = bill.text("consumeDate") ?: invalidData()
    val detail = billDetail(id, date) as? JsonObject ?: invalidData()
    if (detail.text("orderId") != id || waterDate(detail.text("consumeDate")) != waterDate(date) ||
        !detail.matchesContext(session, auth) || !detail.hasDevice() || detail.vendorNumber() == null) invalidData()
    return JsonObject(bill + ("orderNo" to detail.getValue("orderNo")) + ("deviceSnCode" to JsonPrimitive(session.deviceId)))
}
