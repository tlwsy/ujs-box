package com.ujsbox.feature.quzhi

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
class QuzhiWaterGateway(private val api: QzxyCloudClient, private val accounts: QuzhiAccountRepository,
    private val cache: NamespacedCacheStore, private val outbox: WaterSettlementOutbox? = null) : WaterGateway {
    internal val hasBleSettlement get() = outbox != null
    private fun pending(message: String) = WaterReply.Unconfirmed(DomainError.Unknown(message))
    private fun binding(s: WaterSessionSnapshot) = cache.read(quzhi,"vendor-order")?.let { Json.decodeFromString<Binding>(it) }?.takeIf { it.local == s.orderId && it.device == s.deviceId }
    private suspend fun using(auth: LoginSession, device: String) = api.post("order/tcpDevice/query/rateOrder/using",auth,mapOf("xfModel" to "0","snCode" to device)) as? JsonObject
    private suspend fun protect(action: suspend () -> WaterReply): WaterReply = try { action() }
        catch (e: CancellationException) { throw e }
        catch (e: VendorError) { WaterReply.Unconfirmed(e.reason) }
        catch (_: IllegalArgumentException) { WaterReply.Unconfirmed(DomainError.ParseFailure("请重新核对订单响应")) }
        catch (_: Exception) { WaterReply.Unconfirmed(DomainError.NetworkUnavailable) }
    override suspend fun start(session: WaterSessionSnapshot): WaterReply = protect {
        val auth = accounts.requiredSession()
        if (binding(session) != null) return@protect lookup(session)
        // Persist the attempt before sending a non-idempotent vendor command. Never replay after a timeout.
        if (cache.read(quzhi,"start-attempt") == session.orderId) return@protect pending("启动已提交，请核对订单")
        cache.write(quzhi,"start-attempt",session.orderId)
        val fields = mapOf("snCode" to session.deviceId)
        val response = api.post("order/tcpDevice/downRate/rateOrder", auth, fields + ("xfModel" to "0")) as? JsonObject
        val vendor = response?.text("orderNo") ?: return@protect pending("尚未取得服务商订单号，请在趣智核对")
        if (response.text("snCode")?.let { it != session.deviceId } == true) return@protect pending("设备回执不匹配")
        val receipt = Binding(session.orderId,session.deviceId,vendor,Clock.System.now().plus(kotlin.time.Duration.parse("8h")).toString().take(7))
        cache.write(quzhi,"vendor-order",Json.encodeToString(receipt))
        api.post("order/tcpDevice/query/downRateResult",auth,fields)
        lookup(session)
    }
    override suspend fun stop(session: WaterSessionSnapshot): WaterReply = protect {
        val auth = accounts.requiredSession()
        val receipt = binding(session) ?: return@protect pending("缺少服务商订单号，请核对订单")
        val fields = mapOf("snCode" to receipt.device,"orderNo" to receipt.vendor)
        api.post("order/tcpDevice/closeOrder",auth,fields)
        api.post("order/tcpDevice/closeOrder/result/query",auth,fields)
        lookup(session)
    }
    override suspend fun lookup(session: WaterSessionSnapshot): WaterReply = protect {
        val auth = accounts.requiredSession()
        val receipt = binding(session) ?: run {
            if (cache.read(quzhi,"start-attempt") != session.orderId) return@protect pending("尚未取得可匹配的订单回执")
            val owned = using(auth,session.deviceId)
            if (owned?.text("isOwner") != "true" || owned.text("snCode") != session.deviceId) return@protect pending("请在趣智核对本次订单")
            val order = owned.text("orderNo") ?: return@protect pending("等待订单回执")
            Binding(session.orderId,session.deviceId,order,Clock.System.now().plus(kotlin.time.Duration.parse("8h")).toString().take(7))
                .also { cache.write(quzhi,"vendor-order",Json.encodeToString(it)) }
        }
        if (session.channel == WaterChannel.BLE_FALLBACK) {
            if (outbox == null) return@protect pending("蓝牙结算尚未接入，请使用趣智完成设备端操作后核对云端账单")
            if (!outbox.flush(receipt.vendor,receipt.device)) return@protect pending("设备结算记录待同步")
        }
        val active = using(auth,receipt.device)
        if (active?.text("orderNo") == receipt.vendor && (active.text("snCode") != receipt.device || active.text("isOwner") == "false"))
            return@protect pending("使用中的订单与设备或账号不匹配")
        if (active?.text("orderNo") == receipt.vendor)
            return@protect WaterReply.Dispensing(session.orderId,session.deviceId,session.elapsedSeconds,session.chargeFen)
        val result = api.post("order/consumeOrder/result/query",auth,mapOf("snCode" to receipt.device,"orderNo" to receipt.vendor)) as? JsonObject
        val matched = result?.takeIf { it.text("orderNo") == receipt.vendor && it.text("deviceSnCode") == receipt.device && it.text("orderAccountId")?.let { id -> id == auth.accountId } != false }
        val direct = probeMoney(matched?.text("consumeMoney"),false)
        val bills = api.get("order/query/account/bill/list",auth,mapOf("month" to receipt.month,"billRequestType" to "2")) as? JsonArray
        val bill = bills.orEmpty().mapNotNull { (it as? JsonObject)?.get("consumeBillDTO") as? JsonObject }.singleOrNull { it.text("orderNo") == receipt.vendor }
        val charge = when (val billed = probeMoney(bill?.text("consumeMoney"),true)) {
            is MoneyProbe.Found -> billed.fen
            MoneyProbe.KnownZero -> if (direct == MoneyProbe.KnownZero && bill?.text("settled") == "true" && bill.text("dealDate") != null) 0L else return@protect pending("零金额待核对")
            MoneyProbe.Unknown -> (direct as? MoneyProbe.Found)?.fen ?: return@protect pending("等待消费账单")
        }
        WaterReply.Settled(session.orderId,session.deviceId,session.elapsedSeconds,charge,
            if (session.stopTrigger == WaterStopTrigger.APP_BUTTON) WaterStopTrigger.APP_BUTTON else WaterStopTrigger.DEVICE_PHYSICAL_BUTTON)
    }
}
