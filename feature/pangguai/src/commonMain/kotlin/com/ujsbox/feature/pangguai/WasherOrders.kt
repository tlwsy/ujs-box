package com.ujsbox.feature.pangguai

import com.ujsbox.core.storage.SecureStorage
import com.ujsbox.core.storage.StorageNamespace
import com.ujsbox.feature.pangguai.WasherCheckoutStage.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Clock

/** Only an explicit business rejection can retire an intent with no receipt. */
internal class OrderRejected : Exception()

/** Minimal restart record. No authorization, location, payment payload or login token. */
@Serializable
private class WashRecord(
    val deviceId: String, val modeId: String, val device: String, val mode: String,
    val amount: String, val duration: String, val requestedAt: Long, val receipt: WasherReceipt? = null,
) {
    fun created(receipt: WasherReceipt) = WashRecord(deviceId, modeId, device, mode, amount, duration, requestedAt, receipt)
    fun view(stage: WasherCheckoutStage, message: String, canCheck: Boolean = stage == PENDING && receipt != null) =
        WasherCheckout(device, mode, "¥$amount", duration, stage, simulated = false, message = message, canCheck = canCheck)
}

private class WashAttempt(val key: String, var record: WashRecord) {
    var visible = true
    var persisted = false
    var ui = record.view(PREPARING, "正在核对设备和价格…")
    val busy get() = ui.stage in setOf(PREPARING, CASHIER, CHECKING)
    fun pending(message: String = "付款结果待确认，请查询原订单，不要重复付款。") =
        record.view(PENDING, if (record.receipt == null)
            "下单结果未知，未取得订单号。请在胖乖生活核对，暂时不能再次下单。" else message)
}

/**
 * All state and journal mutations use the repository mutex. Network/SDK calls run
 * outside it. Only the exact live attempt may advance to the next external action.
 */
internal class WasherOrders(
    private val secure: SecureStorage,
    private val lock: Mutex,
    private val publish: () -> Unit,
    private val handleSessionFailure: (Exception) -> Boolean,
) {
    private val namespace = StorageNamespace.PANGGUAI
    private var current: WashAttempt? = null
    val visible get() = current?.takeIf { it.visible }?.ui
    val hidden get() = current?.takeUnless { it.visible }?.ui
    val busy get() = current?.busy == true
    val clearToOrder get() = current == null

    private fun key(phone: String) = "wash:" + sha256("order-owner:" + phone.trim())

    fun reset() { current = null }

    fun restore(phone: String, configured: Boolean) {
        val key = key(phone)
        val value = secure.read(namespace, key) ?: return
        current = WashAttempt(key, Json.decodeFromString<WashRecord>(value)).apply {
            persisted = true
            visible = false
            ui = if (configured || record.receipt == null) pending()
                else record.view(PENDING, "本版本未配置订单查询，请在胖乖生活核对原订单。", canCheck = false)
        }
    }

    fun open() { current?.visible = true }
    fun dismiss(view: WasherCheckout) {
        val attempt = current ?: return
        if (view !== attempt.ui || attempt.busy) return
        if (attempt.persisted) attempt.visible = false else current = null
    }

    /** Reserve synchronously before releasing the repository lock. */
    fun start(
        phone: String, page: LaundryCatalog, event: PangguaiUiEvent.PayWithAlipay,
        merchant: WasherMerchant, active: () -> Boolean, quote: suspend (WasherItem) -> QuoteResult,
    ): (suspend () -> Unit)? {
        val option = event.option
        val mode = option.quoteItem ?: return null
        if (current != null || page.loading || page.checkout != null || page.options.none { it === option } ||
            !option.supportsSinglePayment || option.priceText != "¥${mode.amount}") return null
        val key = key(phone)
        if (secure.read(namespace, key) != null) {
            restore(phone, configured = true)
            open()
            publish()
            return null
        }
        val attempt = WashAttempt(key, WashRecord(page.deviceId, mode.id, page.deviceName,
            option.title, mode.amount, option.durationText, Clock.System.now().toEpochMilliseconds()))
        current = attempt
        return {
            execute(attempt) {
                if (!live(attempt, active)) return@execute interrupted(attempt)
                val result = quote(mode)
                val purchase = result.purchase ?: return@execute attempt.record.view(FAILED, result.message)
                if (!live(attempt, active)) return@execute interrupted(attempt)
                val approval = merchant.approve(purchase)
                    ?: return@execute attempt.record.view(FAILED, "未获得下单授权或定位，未提交订单。请在胖乖生活确认。")
                lock.withLock {
                    if (current !== attempt || !active() || !approval.fresh()) return@execute interrupted(attempt)
                    secure.write(namespace, key, Json.encodeToString(attempt.record))
                    attempt.persisted = true
                }
                val receipt = merchant.create(approval) ?: return@execute attempt.pending()
                // Preserve a late receipt for the original owner, even after logout.
                withContext(NonCancellable) {
                    lock.withLock {
                        if (secure.read(namespace, key) != Json.encodeToString(attempt.record)) return@withLock
                        val confirmed = attempt.record.created(receipt)
                        secure.write(namespace, key, Json.encodeToString(confirmed))
                        attempt.record = confirmed
                        val restored = current
                        if (restored !== attempt && restored?.key == key && restored.persisted) {
                            restored.record = confirmed
                            restored.ui = restored.pending()
                            publish()
                        }
                    }
                }
                if (attempt.record.receipt == null || !live(attempt, active)) return@execute attempt.pending()
                val request = merchant.prepare(receipt, mode.amount)
                    ?: return@execute attempt.pending("付款参数与订单不符，未打开支付宝。请核对原订单。")
                if (!live(attempt, active, CASHIER, "正在打开支付宝，请核对收款方和金额。")) {
                    return@execute attempt.pending()
                }
                val hint = event.cashier.present(request)
                if (!live(attempt, active, CHECKING, "正在向胖乖生活核对付款结果…")) return@execute attempt.pending()
                reconcile(attempt, merchant, receipt, hint)
            }
        }
    }

    fun recheck(
        view: WasherCheckout, merchant: WasherMerchant, active: () -> Boolean,
    ): (suspend () -> Unit)? {
        val attempt = current ?: return null
        val receipt = attempt.record.receipt ?: return null
        if (view !== visible || view.stage != PENDING) return null
        attempt.ui = attempt.record.view(CHECKING, "正在查询原订单…")
        return {
            execute(attempt) {
                if (!live(attempt, active)) attempt.pending()
                else reconcile(attempt, merchant, receipt, WasherPaymentHint.UNCERTAIN)
            }
        }
    }

    private suspend fun live(
        attempt: WashAttempt, active: () -> Boolean,
        stage: WasherCheckoutStage? = null, message: String = "",
    ): Boolean = lock.withLock {
        if (current !== attempt || !active()) return@withLock false
        if (stage != null) {
            attempt.ui = attempt.record.view(stage, message)
            publish()
        }
        true
    }

    private suspend fun reconcile(
        attempt: WashAttempt, merchant: WasherMerchant, receipt: WasherReceipt, hint: WasherPaymentHint,
    ): WasherCheckout = when (merchant.query(receipt)) {
        WasherStatus.PAID -> attempt.record.view(PAID, "胖乖生活已确认付款。请核对洗衣机运行状态。")
        WasherStatus.CLOSED -> attempt.record.view(CANCELLED, "胖乖生活已关闭此订单。")
        WasherStatus.REFUNDED -> attempt.record.view(CANCELLED, "胖乖生活显示此订单已退款。")
        WasherStatus.REFUNDING -> attempt.pending("正在退款，请稍后查询原订单。")
        WasherStatus.UNPAID -> attempt.pending(if (hint == WasherPaymentHint.CANCELLED)
            "已退出支付宝，原订单仍待支付。请在胖乖生活处理原订单。" else "原订单仍待支付，请稍后查询，勿重复下单。")
        WasherStatus.UNKNOWN -> attempt.pending()
    }

    private fun interrupted(attempt: WashAttempt) = if (attempt.persisted) attempt.pending()
        else attempt.record.view(FAILED, "下单前核对中断，未提交订单。请稍后重试。")

    private suspend fun execute(attempt: WashAttempt, work: suspend () -> WasherCheckout) {
        var outcome: WasherCheckout? = null
        var failure: Exception? = null
        try {
            outcome = work()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: OrderRejected) {
            outcome = attempt.record.view(FAILED, "胖乖生活未接受订单，请重新确认设备和价格。")
        } catch (error: Exception) {
            failure = error
        } finally {
            withContext(NonCancellable) {
                lock.withLock {
                    val result = outcome ?: interrupted(attempt)
                    // A rejected create can finish after logout. Retire only the exact
                    // journaled intent, never a later login's unrelated order.
                    val detached = current !== attempt
                    if (detached && (!attempt.persisted || result.stage != FAILED)) return@withLock
                    if (!detached && failure?.let(handleSessionFailure) == true) return@withLock
                    if (attempt.persisted && result.stage != PENDING) {
                        try {
                            if (detached && secure.read(namespace, attempt.key) != Json.encodeToString(attempt.record)) {
                                return@withLock
                            }
                            secure.delete(namespace, attempt.key)
                            attempt.persisted = false
                        } catch (_: Exception) {
                            attempt.ui = attempt.pending("未能保存核对结果，请稍后再次查询原订单。")
                            if (!detached) publish()
                            return@withLock
                        }
                    }
                    if (detached) {
                        if (current?.key != attempt.key) return@withLock
                        current = null
                    } else attempt.ui = result
                    publish()
                }
            }
        }
    }
}
