package com.ujsbox.feature.quzhi

import com.ujsbox.core.common.DiagnosticLogStore
import com.ujsbox.core.common.DomainError
import com.ujsbox.core.storage.NamespacedCacheStore
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import kotlin.time.Clock

internal sealed interface MoneyProbe {
    data class Found(val fen: Long) : MoneyProbe
    data object KnownZero : MoneyProbe
    data object Unknown : MoneyProbe
}
/** Exact decimal conversion. Bill amounts are yuan, direct consume results are milliyuan. */
internal fun probeMoney(value: String?, bill: Boolean): MoneyProbe {
    if (value == null || !Regex("[0-9]{1,15}(\\.[0-9]{1,3})?").matches(value)) return MoneyProbe.Unknown
    val parts = value.split('.')
    val thousandths = parts[0].toLong()*1000 + parts.getOrNull(1).orEmpty().padEnd(3,'0').toLong()
    if (thousandths == 0L) return MoneyProbe.KnownZero
    val scale = if (bill) 10 else 10_000
    if (thousandths % scale != 0L) return MoneyProbe.Unknown
    return MoneyProbe.Found(thousandths / scale)
}

/** A vendor integration must bind its receipt to this specific order and device. */
interface WaterSettlementPort {
    suspend fun collect(orderId: String, deviceId: String): String?
    suspend fun upload(orderId: String, deviceId: String, record: String): Boolean
    suspend fun acknowledge(orderId: String, deviceId: String, record: String): Boolean
}
@Serializable private class PendingRecord(val order: String, val device: String, val record: String, val uploaded: Boolean = false)
class WaterSettlementOutbox(private val cache: NamespacedCacheStore, private val port: WaterSettlementPort) {
    internal suspend fun flush(order: String, device: String): Boolean {
        val key = "pending-settlement"
        var pending = cache.read(quzhi,key)?.takeUnless { it == "null" }?.let { Json.decodeFromString<PendingRecord>(it) }
        if (cache.read(quzhi,"acknowledged-settlement") == order && pending == null) return true
        if (pending == null) {
            val record = port.collect(order,device)?.takeIf { it.isNotBlank() } ?: return false
            pending = PendingRecord(order,device,record)
            cache.write(quzhi,key,Json.encodeToString(pending))
        }
        if (pending.order != order || pending.device != device) return false
        if (!pending.uploaded) {
            if (!port.upload(order,device,pending.record)) return false
            cache.write(quzhi,key,Json.encodeToString(PendingRecord(order,device,pending.record,true)))
        }
        if (!port.acknowledge(order,device,pending.record)) return false
        cache.write(quzhi,"acknowledged-settlement",order)
        cache.write(quzhi,key,"null")
        return true
    }
}

@Serializable private data class Binding(val local: String, val device: String, val vendor: String, val month: String)
class QuzhiWaterGateway(
    private val api: QzxyCloudClient, private val accounts: QuzhiAccountRepository,
    private val cache: NamespacedCacheStore, private val outbox: WaterSettlementOutbox? = null,
    private val diagnostics: DiagnosticLogStore? = null
) : WaterGateway {
    internal val hasBleSettlement get() = outbox != null
    internal var clock: Clock = Clock.System
    private fun now() = clock.now().toEpochMilliseconds()
    private fun log(code: String) = diagnostics?.record("QuzhiWater", code)
    private fun pending(message: String) = WaterReply.Unconfirmed(DomainError.Unknown(message))
    private fun unresolved(reason: WaterRecoveryReason, code: String, bind: Boolean = false, archive: Boolean = false): WaterReply {
        log(code)
        return WaterReply.Unconfirmed(DomainError.Unknown(reason.message), reason, bind, archive)
    }
    private fun mismatch(bind: Boolean = false) = unresolved(WaterRecoveryReason.FIELD_MISMATCH, "field_mismatch", bind)

    private fun lastBinding() = cache.read(quzhi, "vendor-order")?.takeUnless { it == "null" }
        ?.let { Json.decodeFromString<Binding>(it) }
    private fun binding(s: WaterSessionSnapshot) = lastBinding()?.takeIf { it.local == s.orderId }?.also {
        if (it.device != s.deviceId || it.vendor.isBlank()) invalidData()
    }
    private fun claimed(s: WaterSessionSnapshot, vendor: String): Boolean {
        val last = lastBinding()
        return (last?.vendor == vendor && last.local != s.orderId) ||
            cache.read(quzhi, "water-claim-$vendor")?.let { it != s.orderId } == true
    }

    // Migrate the old single binding before replacing it. The reverse index is scoped to this account's cache.
    private fun bind(s: WaterSessionSnapshot, vendor: String, month: String) {
        if (vendor.isBlank() || claimed(s, vendor)) invalidData()
        val old = lastBinding()
        if (old != null) {
            if (old.local == s.orderId && (old.device != s.deviceId || old.vendor != vendor)) invalidData()
            if (old.vendor == vendor) return
            cache.write(quzhi, "water-claim-${old.vendor}", old.local)
        }
        cache.write(quzhi, "vendor-order", Json.encodeToString(Binding(s.orderId, s.deviceId, vendor, month)))
    }

    private suspend fun protect(action: suspend () -> WaterReply): WaterReply = try {
        action()
    } catch (e: CancellationException) {
        throw e
    } catch (e: VendorError) {
        val parse = e.reason is DomainError.ParseFailure
        log(if (parse) "field_mismatch" else "query_failed")
        WaterReply.Unconfirmed(e.reason, if (parse) WaterRecoveryReason.FIELD_MISMATCH else WaterRecoveryReason.QUERY_FAILED)
    } catch (_: IllegalArgumentException) {
        mismatch()
    } catch (_: Exception) {
        log("network_failed")
        WaterReply.Unconfirmed(DomainError.NetworkUnavailable, WaterRecoveryReason.QUERY_FAILED)
    }

    override suspend fun start(session: WaterSessionSnapshot): WaterReply = protect {
        val auth = accounts.requiredSession()
        if (binding(session) != null || cache.read(quzhi, "start-attempt") == session.orderId) return@protect lookup(session)
        cache.write(quzhi, "start-attempt", session.orderId)
        val fields = mapOf("snCode" to session.deviceId)
        // A successful downRate often has data=null. Save either receipt immediately, before the next suspension.
        fun capture(data: JsonElement?) {
            val response = data as? JsonObject ?: return
            val vendor = response.vendorNumber() ?: return
            if (!response.matchesContext(session, auth)) invalidData()
            val date = waterDate(response.text("consumeDate"))
            if (date != null && session.startedAtEpochMillis > 0 && !session.matchesStart(date, now())) invalidData()
            bind(session, vendor, waterMonth(date ?: now()))
        }
        capture(api.post("order/tcpDevice/downRate/rateOrder", auth, fields + ("xfModel" to "0")))
        capture(api.post("order/tcpDevice/query/downRateResult", auth, fields))
        lookup(session)
    }

    override suspend fun stop(session: WaterSessionSnapshot): WaterReply = protect {
        val auth = accounts.requiredSession()
        val receipt = binding(session) ?: return@protect unresolved(WaterRecoveryReason.MISSING_BINDING, "stop_missing_binding")
        val fields = mapOf("snCode" to receipt.device, "orderNo" to receipt.vendor)
        api.post("order/tcpDevice/closeOrder", auth, fields)
        api.post("order/tcpDevice/closeOrder/result/query", auth, fields)
        lookup(session)
    }

    override suspend fun lookup(session: WaterSessionSnapshot) = protect { reconcile(session, null) }

    internal fun needsZeroReview(session: WaterSessionSnapshot) = session.chargeFen == 0L &&
        cache.read(quzhi, "water-zero-${session.orderId}")?.toLongOrNull() != null

    internal suspend fun bindOrder(session: WaterSessionSnapshot, vendorOrderNo: String) = protect {
        val vendor = vendorOrderNo.trim()
        if (session.phase != WaterPhase.RECONCILING || session.channel != WaterChannel.CLOUD_4G ||
            !vendor.matches(Regex("[0-9]{7,32}")) || claimed(session, vendor)) return@protect mismatch(true)
        val existing = binding(session)
        if (existing != null && existing.vendor != vendor) return@protect mismatch()
        reconcile(session, vendor)
    }

    private suspend fun flushBle(s: WaterSessionSnapshot, vendor: String): WaterReply? {
        if (outbox == null) return pending("蓝牙结算尚未接入，请使用趣智完成设备端操作后核对云端账单")
        if (!outbox.flush(vendor, s.deviceId)) return pending("设备结算记录待同步")
        return null
    }

    private suspend fun reconcile(s: WaterSessionSnapshot, manual: String?): WaterReply {
        val auth = accounts.requiredSession()
        val receipt = binding(s)
        val attempted = cache.read(quzhi, "start-attempt") == s.orderId
        val cloud = s.channel == WaterChannel.CLOUD_4G
        // The BLE journal has to drain even when the cloud status probe times out or still says running.
        if (!cloud && receipt != null) flushBle(s, receipt.vendor)?.let { return it }
        val status = api.post("order/tcpDevice/query/rateOrder/using", auth, mapOf("xfModel" to "0", "snCode" to s.deviceId))
        val active = status as? JsonObject
        if (active == null && status != JsonNull) return mismatch()
        val running = active?.vendorNumber()
        val owner = active?.text("isOwner")
        val replacement = running != null && owner == "false" && running != receipt?.vendor && running != manual
        if (active != null) {
            // A replacement belongs to another account. Only its device identity is relevant here.
            val matches = if (replacement) active.matchesDeviceSerial(s) else active.matchesContext(s, auth)
            if (!matches || (active.hasValue("isOwner") && owner !in listOf("true", "false"))) return mismatch()
        }
        if (active?.hasValue("state") == true && active.text("state") != "0" &&
            (running == null || active.text("state") != "1"))
            return unresolved(WaterRecoveryReason.ACTIVE_ORDER, "active_order_unknown")
        // A successful null, {}, or null orderNo means idle. A different user's order also ends
        // our use, but only if its number is distinct from any known or manually entered order.
        if (running != null && !replacement) {
            if (manual != null || (receipt == null && !attempted) || owner != "true" || !active.hasDevice() ||
                (receipt != null && running != receipt.vendor) || claimed(s, running))
                return unresolved(WaterRecoveryReason.ACTIVE_ORDER, "active_order_mismatch")
            if (receipt == null) {
                bind(s, running, waterMonth(now()))
                if (!cloud) flushBle(s, running)?.let { return it }
            }
            val charge = (probeMoney(active.text("consumeMoney"), false) as? MoneyProbe.Found)?.fen ?: s.chargeFen
            return WaterReply.Dispensing(s.orderId, s.deviceId, s.elapsed(active, null, now()), charge)
        }

        val at = now()
        var bills: List<JsonObject>? = null
        var candidate: JsonObject? = null
        if (receipt == null && manual == null) {
            log("missing_binding_using_not_owner")
            // Only reached after a fresh successful usage query established this user is no longer running.
            // Neither an old snapshot nor a missing start journal can safely identify a historical bill.
            fun unmatched(reason: WaterRecoveryReason, code: String): WaterReply {
                val archive = cloud && reason.allowsUnmatchedArchive &&
                    cache.read(quzhi, "pending-settlement") in listOf(null, "null")
                return unresolved(reason, code, bind = cloud, archive = archive)
            }
            if (!attempted) return unmatched(WaterRecoveryReason.MISSING_BINDING, "missing_start_attempt")
            if (s.startedAtEpochMillis <= 0) return unmatched(WaterRecoveryReason.MISSING_BINDING, "missing_start_time")
            if (!s.matchesStart(s.startedAtEpochMillis, at)) return mismatch(cloud)
            bills = api.bills(auth, s, s.billingMonths(at, null))
            val matches = mutableListOf<JsonObject>()
            for (bill in bills) {
                if (!bill.inWindow(s, at)) continue
                if (!bill.matchesContext(s, auth)) return mismatch(cloud)
                val resolved = api.withOrderNumber(bill, auth, s)
                if (!claimed(s, resolved.text("orderNo") ?: return mismatch(cloud))) matches.add(resolved)
            }
            if (matches.size > 1) return unmatched(WaterRecoveryReason.AMBIGUOUS, "bill_window_ambiguous")
            candidate = matches.singleOrNull() ?: return unmatched(WaterRecoveryReason.BILL_NOT_FOUND, "bill_window_no_match")
        }
        val vendor = receipt?.vendor ?: manual ?: candidate?.text("orderNo") ?: return mismatch(cloud)
        if (running == vendor || claimed(s, vendor)) return mismatch()
        if (!cloud && receipt == null) {
            if (candidate?.hasDevice() != true) return mismatch()
            bind(s, vendor, waterMonth(s.startedAtEpochMillis))
            flushBle(s, vendor)?.let { return it }
            bills = null // Upload may have changed the bill.
            candidate = null
        }
        return verifyReceipt(s, auth, vendor, manual != null, binding(s), candidate, bills, at)
    }

    private suspend fun verifyReceipt(
        s: WaterSessionSnapshot, auth: LoginSession, vendor: String, manual: Boolean, receipt: Binding?,
        candidate: JsonObject?, bills: List<JsonObject>?, at: Long
    ): WaterReply {
        val data = api.post("order/consumeOrder/result/query", auth, mapOf("snCode" to s.deviceId, "orderNo" to vendor))
        val result = data as? JsonObject
        val canBind = receipt == null && s.channel == WaterChannel.CLOUD_4G
        if (result == null && data != JsonNull) return mismatch(canBind)
        if (result != null && (result.text("orderNo") != vendor || !result.hasDevice() || !result.matchesContext(s, auth)))
            return mismatch(canBind)
        val date = waterDate(result?.text("consumeDate"))
        if (result?.hasValue("consumeDate") == true && date == null) return mismatch(canBind)
        if (receipt == null) {
            // User input is only a hint. Never commit an unverified order or send it to a device.
            if (manual && (result?.text("orderAccountId") != auth.accountId || date == null)) return mismatch(canBind)
            if (date != null && (date > at + 15_000L || (s.startedAtEpochMillis > 0 && !s.matchesStart(date, at))))
                return mismatch(canBind)
            if (candidate != null && !candidate.hasDevice() && result == null) return mismatch(canBind)
        }
        val months = s.billingMonths(at, receipt?.month) + listOfNotNull(date?.let(::waterMonth))
        val rows = bills ?: api.bills(auth, s, months)
        val exact = rows.filter { it.text("orderNo") == vendor }.ifEmpty {
            // Lists that only expose orderId also require detail on subsequent retries after binding.
            if (candidate != null) listOf(candidate) else rows
                .filter { it.text("orderNo") == null && it.inWindow(s, at) }
                .map { api.withOrderNumber(it, auth, s) }.filter { it.text("orderNo") == vendor }
        }
        if (exact.size > 1) return unresolved(WaterRecoveryReason.AMBIGUOUS, "bill_window_ambiguous", canBind)
        val bill = exact.singleOrNull()
        if (bill != null && (!bill.matchesContext(s, auth) || (bill.hasValue("consumeDate") &&
                waterDate(bill.text("consumeDate")) == null))) return mismatch(canBind)
        if (receipt == null) {
            bind(s, vendor, waterMonth(date ?: waterDate(bill?.text("consumeDate")) ?: at))
            log(if (manual) "manual_order_bound" else "bill_order_bound")
        }
        return settlement(s, result, bill, rows, auth, at)
    }

    private fun settlement(
        s: WaterSessionSnapshot, result: JsonObject?, bill: JsonObject?, rows: List<JsonObject>,
        auth: LoginSession, at: Long
    ): WaterReply {
        val direct = probeMoney(result?.text("consumeMoney"), false)
        val billed = probeMoney(bill?.text("consumeMoney"), true)
        val evidence = "water-zero-${s.orderId}"
        if (bill != null && billed !is MoneyProbe.Found) cache.write(quzhi, evidence, "bill_seen")
        val charge = when {
            direct is MoneyProbe.Found && billed is MoneyProbe.Found && direct.fen != billed.fen -> return mismatch()
            billed is MoneyProbe.Found -> billed.fen
            direct is MoneyProbe.Found -> direct.fen
            direct == MoneyProbe.Unknown && result?.hasValue("consumeMoney") == true -> return mismatch()
            billed == MoneyProbe.Unknown && bill?.hasValue("consumeMoney") == true -> return mismatch()
            billed == MoneyProbe.KnownZero && direct == MoneyProbe.KnownZero && bill != null && s.chargeFen == 0L &&
                confirmedZeroBill(bill, at) -> 0L
            direct == MoneyProbe.KnownZero && bill == null &&
                result?.text("orderAccountId") == auth.accountId && s.chargeFen == 0L &&
                waterDate(result.text("consumeDate"))?.let { s.startedAtEpochMillis == 0L || s.matchesStart(it, at) } == true &&
                rows.none { it.text("orderNo") == null && (it.matchesDevice(s) || !it.hasDevice()) } -> {
                // A genuine zero-use order may never create a bill. Require two separated, successful
                // account/device/order probes, confirmed end of use and no placeholder ever seen, even after restart.
                val seen = cache.read(quzhi, evidence)
                val first = seen?.toLongOrNull()
                if (first == null || at - first < 30_000L || (at - first > 86_400_000L && s.phase != WaterPhase.SETTLED)) {
                    if (seen != "bill_seen" && (first == null || at < first || at - first > 86_400_000L))
                        cache.write(quzhi, evidence, at.toString())
                    return unresolved(WaterRecoveryReason.ZERO_PENDING, "zero_amount_waiting_bill")
                }
                log("zero_amount_reconfirmed")
                0L
            }
            direct == MoneyProbe.KnownZero || billed == MoneyProbe.KnownZero ->
                return unresolved(WaterRecoveryReason.ZERO_PENDING, "zero_amount_waiting_bill")
            else -> return unresolved(WaterRecoveryReason.WAITING_BILL, "waiting_bill")
        }
        return WaterReply.Settled(s.orderId, s.deviceId, s.elapsed(result, bill), charge,
            if (s.stopTrigger == WaterStopTrigger.APP_BUTTON) WaterStopTrigger.APP_BUTTON else WaterStopTrigger.DEVICE_PHYSICAL_BUTTON)
    }

    private fun confirmedZeroBill(bill: JsonObject, at: Long): Boolean {
        val deal = waterDate(bill.text("dealDate")) ?: return false
        val start = waterDate(bill.text("consumeDate"))
        if (deal > at + 15_000L || (start != null && deal < start)) return false
        if (bill.hasValue("thirdTradeMoney") && probeMoney(bill.text("thirdTradeMoney"), true) != MoneyProbe.KnownZero)
            return false
        // settled is optional. Without it, require a completed upload as well as the deal timestamp.
        return when (bill.text("settled")) {
            "true" -> true
            null -> !bill.hasValue("settled") && waterDate(bill.text("uploadDate"))?.let { it in deal..(at + 15_000L) } == true
            else -> false
        }
    }
}
