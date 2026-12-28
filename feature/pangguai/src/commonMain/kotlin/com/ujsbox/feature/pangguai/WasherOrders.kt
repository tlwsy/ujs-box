package com.ujsbox.feature.pangguai

import com.ujsbox.core.common.DiagnosticLogStore
import com.ujsbox.core.storage.SecureStorage
import com.ujsbox.core.storage.StorageNamespace
import com.ujsbox.feature.pangguai.WasherCheckoutStage.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Clock

/** Only an explicit business rejection can retire an intent with no receipt. */
internal class OrderRejected(val code: Int? = null, val detail: String? = null) : Exception()

/** Business rejection during order cancellation, used to detect already-closed race (code 3122). */
internal class CancelOrderRejected(val code: Int? = null, val detail: String? = null) : Exception()

/** Minimal restart record. No authorization, location, payment payload or login token. */
@Serializable
private class WashRecord(
    val deviceId: String, val modeId: String, val device: String, val mode: String,
    val amount: String, val duration: String, val requestedAt: Long, val receipt: WasherReceipt? = null,
    // null disables pickup. Zero keeps live countdowns for cycles with no known duration.
    val pickupMinutes: Int? = 0, val syncRequested: Boolean = false,
) {
    fun created(receipt: WasherReceipt, purchase: WasherPurchase): WashRecord {
        // Use the verified category even when history and post-payment telemetry are sparse or mislabeled.
        val minutes = when {
            purchase.categoryCode == WasherCategory.HAIR_DRYER.code -> null
            purchase.mode.isTier -> purchase.mode.quantity
            else -> pickupMinutes
        }
        return WashRecord(deviceId, modeId, device, mode, amount, duration, requestedAt, receipt, minutes, syncRequested)
    }
    fun synced() = WashRecord(
        deviceId, modeId, device, mode, amount, duration, requestedAt, receipt, pickupMinutes, syncRequested = true,
    )
    fun view(
        stage: WasherCheckoutStage,
        message: String,
        canCheck: Boolean = stage == PENDING && receipt != null,
        canResume: Boolean = false,
        canCancel: Boolean = false,
    ) = WasherCheckout(
        device, mode, "¥$amount", duration, stage, simulated = false, message = message,
        canCheck = canCheck, canResume = canResume, canCancel = canCancel,
    )
}

private class WashAttempt(val key: String, var record: WashRecord) {
    var visible = true
    var persisted = false
    var ui = record.view(PREPARING, "正在创建订单…")
    val busy get() = ui.stage in setOf(PREPARING, CASHIER, CHECKING)
    fun pending(
        message: String = "等待支付确认，请先刷新状态。",
        canResume: Boolean = false,
        canCancel: Boolean = false,
    ) = record.view(
        PENDING,
        if (record.receipt == null)
            "下单结果暂未确认，请在胖乖生活查看订单状态。" else message,
        canCheck = record.receipt != null,
        canResume = canResume && record.receipt != null,
        canCancel = canCancel && record.receipt != null,
    )
}

/**
 * All state and journal mutations use the repository mutex. Network/SDK calls run
 * outside it. Only the exact live attempt may advance to the next external action.
 */
internal class WasherOrders(
    private val secure: SecureStorage,
    private val lock: Mutex,
    private val publish: () -> Unit,
    private val handleSessionFailure: suspend (Exception) -> Boolean,
    private val onOrderPaid: suspend (deviceId: String, pickupMinutes: Int?) -> Boolean = { _, _ -> false },
    private val pollDelayMillis: Long = 1_500L,
    private val diagnostics: DiagnosticLogStore? = null,
) {
    private val namespace = StorageNamespace.PANGGUAI
    private var current: WashAttempt? = null
    val visible get() = current?.takeIf { it.visible }?.ui
    val hidden get() = current?.takeUnless { it.visible }?.ui
    val busy get() = current?.busy == true
    val clearToOrder get() = current == null

    private fun key(phone: String) = "wash:" + sha256("order-owner:" + phone.trim())

    fun reset() { current = null }

    suspend fun restore(phone: String, configured: Boolean) {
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

    /** Reserve before releasing the repository lock. */
    suspend fun start(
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
        val attempt = WashAttempt(key, WashRecord(
            page.deviceId, mode.id, page.deviceName, option.title, mode.amount, option.durationText,
            Clock.System.now().toEpochMilliseconds(), pickupMinutes = option.pickupMinutes,
        ))
        current = attempt
        return {
            execute(attempt) {
                if (!live(attempt, active)) return@execute interrupted(attempt)
                val result = quote(mode)
                val purchase = result.purchase ?: return@execute attempt.record.view(FAILED, result.message)
                if (!live(attempt, active)) return@execute interrupted(attempt)
                val approval = merchant.requestLocation(purchase)
                    ?: return@execute attempt.record.view(FAILED, "无法获取当前位置，请开启定位服务后重试。")
                lock.withLock {
                    if (current !== attempt || !active() || !approval.fresh()) return@execute interrupted(attempt)
                    secure.write(namespace, key, Json.encodeToString(attempt.record))
                    attempt.persisted = true
                }
                diagnostics?.record("Pangguai", "create_order")
                val receipt = merchant.create(approval) ?: return@execute attempt.pending()
                // Preserve a late receipt for the original owner, even after logout.
                withContext(NonCancellable) {
                    lock.withLock {
                        if (secure.read(namespace, key) != Json.encodeToString(attempt.record)) return@withLock
                        val confirmed = attempt.record.created(receipt, purchase)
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
                val request = merchant.prepay(receipt, mode.amount, again = false) ?: return@execute attempt.pending(
                    "支付参数校验未通过，未打开支付宝，可刷新状态或取消订单。",
                    canCancel = true,
                )
                if (!live(attempt, active, CASHIER, "正在打开支付宝…")) {
                    return@execute attempt.pending(canResume = true, canCancel = true)
                }
                val hint = event.cashier.presentWithDiagnostics(request)
                if (!live(attempt, active, CHECKING, "正在确认付款结果…")) return@execute attempt.pending()
                reconcileAfterCashier(attempt, merchant, receipt, hint)
            }
        }
    }

    private suspend fun WasherMerchant.requestLocation(purchase: WasherPurchase): ApprovedWash? {
        diagnostics?.record("Pangguai", "location_request")
        var approval: ApprovedWash? = null
        try {
            approval = approve(purchase)
            return approval
        } finally {
            diagnostics?.record("Pangguai", if (approval != null) "location_ok" else "location_missing")
        }
    }

    private suspend fun WasherMerchant.prepay(
        receipt: WasherReceipt, amount: String, again: Boolean,
    ): WasherAlipayRequest? {
        var request: WasherAlipayRequest? = null
        try {
            request = prepare(receipt, amount, again).request
            return request
        } finally {
            diagnostics?.record("Pangguai", if (request != null) "prepay_ok" else "prepay_reject")
        }
    }

    private suspend fun WasherCashier.presentWithDiagnostics(request: WasherAlipayRequest): WasherPaymentHint {
        diagnostics?.record("Pangguai", "cashier_launch")
        try {
            return present(request)
        } finally {
            diagnostics?.record("Pangguai", "cashier_return")
        }
    }

    private suspend fun WasherMerchant.readStatus(receipt: WasherReceipt): WasherStatus {
        var status = WasherStatus.UNKNOWN
        try {
            status = query(receipt)
            return status
        } finally {
            diagnostics?.record("Pangguai", "reconcile_result status=$status")
        }
    }

    fun recheck(
        view: WasherCheckout, merchant: WasherMerchant, active: () -> Boolean,
    ): (suspend () -> Unit)? {
        val attempt = current ?: return null
        val receipt = attempt.record.receipt ?: return null
        if (view !== visible || view.stage != PENDING) return null
        attempt.ui = attempt.record.view(CHECKING, "正在刷新订单状态…")
        return {
            execute(attempt) {
                if (!live(attempt, active)) attempt.pending()
                else reconcile(attempt, merchant, receipt, WasherPaymentHint.UNCERTAIN)
            }
        }
    }

    fun resume(
        view: WasherCheckout, cashier: WasherCashier, merchant: WasherMerchant, active: () -> Boolean,
    ): (suspend () -> Unit)? {
        val attempt = current ?: return null
        val receipt = attempt.record.receipt ?: return null
        if (view !== visible || view.stage != PENDING || !view.canResume) return null
        attempt.ui = attempt.record.view(CHECKING, "正在核对订单…")
        return {
            execute(attempt) {
                if (!live(attempt, active)) return@execute attempt.pending()
                when (merchant.readStatus(receipt)) {
                    WasherStatus.PAID -> settlePaid(attempt, merchant, receipt)
                    WasherStatus.CLOSED -> attempt.record.view(CANCELLED, "订单已关闭。")
                    WasherStatus.REFUNDED -> attempt.record.view(CANCELLED, "订单已退款。")
                    WasherStatus.REFUNDING -> attempt.pending("订单退款中，请稍后刷新状态。")
                    WasherStatus.UNKNOWN -> attempt.pending()
                    WasherStatus.UNPAID -> {
                        val request = merchant.prepay(receipt, attempt.record.amount, again = true) ?: return@execute attempt.pending(
                            "未能获取支付参数，请刷新状态或取消订单。",
                            canCancel = true,
                        )
                        if (!live(attempt, active, CASHIER, "正在打开支付宝…")) {
                            return@execute attempt.pending(canResume = true, canCancel = true)
                        }
                        val hint = cashier.presentWithDiagnostics(request)
                        if (!live(attempt, active, CHECKING, "正在确认付款结果…")) return@execute attempt.pending()
                        reconcileAfterCashier(attempt, merchant, receipt, hint)
                    }
                }
            }
        }
    }

    fun cancel(
        view: WasherCheckout, merchant: WasherMerchant, active: () -> Boolean,
    ): (suspend () -> Unit)? {
        val attempt = current ?: return null
        val receipt = attempt.record.receipt ?: return null
        if (view !== visible || view.stage != PENDING || !view.canCancel) return null
        attempt.ui = attempt.record.view(CHECKING, "正在取消订单…")
        return {
            execute(attempt, cancelling = true) {
                if (!live(attempt, active)) return@execute attempt.pending()
                when (merchant.readStatus(receipt)) {
                    WasherStatus.PAID -> settlePaid(attempt, merchant, receipt)
                    WasherStatus.CLOSED -> attempt.record.view(CANCELLED, "订单已关闭。")
                    WasherStatus.REFUNDED -> attempt.record.view(CANCELLED, "订单已退款。")
                    WasherStatus.REFUNDING -> attempt.pending("订单退款中，请稍后刷新状态。")
                    WasherStatus.UNKNOWN -> attempt.pending("暂未获取到订单状态，请稍后刷新。")
                    WasherStatus.UNPAID -> {
                        try {
                            if (merchant.cancel(receipt)) {
                                attempt.record.view(CANCELLED, "订单已取消。")
                            } else {
                                attempt.pending("取消结果待确认，请刷新状态。", canResume = true, canCancel = true)
                            }
                        } catch (rejected: CancelOrderRejected) {
                            // Code 3122 indicates the order already expired/closed between detail and cancel.
                            if (rejected.code == 3122) {
                                reconcile(attempt, merchant, receipt, WasherPaymentHint.CANCELLED)
                            } else {
                                val detail = rejected.detail?.let { "（$it）" }.orEmpty()
                                attempt.pending("未能取消订单$detail，请刷新状态。", canResume = true, canCancel = true)
                            }
                        }
                    }
                }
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

    private suspend fun reconcileAfterCashier(
        attempt: WashAttempt, merchant: WasherMerchant, receipt: WasherReceipt, hint: WasherPaymentHint,
    ): WasherCheckout {
        val attempts = if (hint == WasherPaymentHint.CANCELLED) 1 else 4
        var lastStatus = WasherStatus.UNKNOWN
        repeat(attempts) { index ->
            lastStatus = merchant.readStatus(receipt)
            if (lastStatus != WasherStatus.UNPAID && lastStatus != WasherStatus.UNKNOWN) {
                return resolveStatus(attempt, merchant, receipt, lastStatus, hint)
            }
            if (index + 1 < attempts && pollDelayMillis > 0L) delay(pollDelayMillis)
        }
        return resolveStatus(attempt, merchant, receipt, lastStatus, hint)
    }

    private suspend fun reconcile(
        attempt: WashAttempt, merchant: WasherMerchant, receipt: WasherReceipt, hint: WasherPaymentHint,
    ): WasherCheckout = resolveStatus(attempt, merchant, receipt, merchant.readStatus(receipt), hint)

    private suspend fun resolveStatus(
        attempt: WashAttempt,
        merchant: WasherMerchant,
        receipt: WasherReceipt,
        status: WasherStatus,
        hint: WasherPaymentHint,
    ): WasherCheckout = when (status) {
        WasherStatus.PAID -> settlePaid(attempt, merchant, receipt)
        WasherStatus.CLOSED -> attempt.record.view(CANCELLED, "订单已关闭。")
        WasherStatus.REFUNDED -> attempt.record.view(CANCELLED, "订单已退款。")
        WasherStatus.REFUNDING -> attempt.pending("订单退款中，请稍后刷新状态。")
        WasherStatus.UNPAID -> attempt.pending(
            if (hint == WasherPaymentHint.CANCELLED)
                "已退出支付宝，订单仍保留，可继续付款或取消订单。"
            else
                "订单尚未完成付款，可刷新状态、继续付款或取消订单。",
            canResume = true,
            canCancel = true,
        )
        WasherStatus.UNKNOWN -> attempt.pending()
    }

    private suspend fun settlePaid(
        attempt: WashAttempt, merchant: WasherMerchant, receipt: WasherReceipt,
    ): WasherCheckout {
        var syncRequested = attempt.record.syncRequested
        var syncOk = syncRequested
        if (!syncRequested) {
            syncOk = try {
                merchant.sync(receipt)
                true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
            attempt.record = attempt.record.synced()
            if (attempt.persisted) {
                try {
                    lock.withLock { secure.write(namespace, attempt.key, Json.encodeToString(attempt.record)) }
                } catch (_: Exception) {
                    diagnostics?.record("Pangguai", "sync_result journal=false")
                }
            }
        }
        val timerSynced = try {
            onOrderPaid(attempt.record.deviceId, attempt.record.pickupMinutes)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
        diagnostics?.record("Pangguai", "sync_result device=$syncOk timer=$timerSynced")
        val message = when {
            syncOk && timerSynced -> "付款成功，已通知设备启动并同步倒计时。"
            syncOk -> "付款成功，已通知设备启动，请查看设备状态。"
            timerSynced -> "付款成功，已开启倒计时，请留意设备是否启动。"
            else -> "付款成功，请留意设备是否启动。"
        }
        return attempt.record.view(PAID, message)
    }

    private fun interrupted(attempt: WashAttempt) = if (attempt.persisted) attempt.pending()
        else attempt.record.view(FAILED, "下单已中断，请稍后重试。")

    private suspend fun execute(attempt: WashAttempt, cancelling: Boolean = false, work: suspend () -> WasherCheckout) {
        var outcome: WasherCheckout? = null
        var failure: Exception? = null
        try {
            outcome = work()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (rejected: OrderRejected) {
            val detail = rejected.detail?.takeIf(String::isNotBlank)?.let { "（$it）" }.orEmpty()
            outcome = attempt.record.view(FAILED, "下单未成功$detail，请稍后重试。")
        } catch (error: Exception) {
            failure = error
        } finally {
            withContext(NonCancellable) {
                lock.withLock {
                    val result = outcome ?: interrupted(attempt)
                    if (cancelling) diagnostics?.record("Pangguai", "cancel_result stage=${result.stage}")
                    // A rejected create can finish after logout. Retire only the exact
                    // journaled intent, never a later login's unrelated order.
                    val detached = current !== attempt
                    if (detached && (!attempt.persisted || result.stage != FAILED)) return@withLock
                    if (!detached && failure?.let { handleSessionFailure(it) } == true) return@withLock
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
