package com.ujsbox.feature.pangguai

import com.ujsbox.core.common.DiagnosticLogStore
import com.ujsbox.core.common.DomainError
import com.ujsbox.core.storage.SecureStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Coordinates pre-order catalog/price loading, real Alipay washer checkout, post-payment
 * reconciliation/retry, post-payment device sync + automatic countdown creation, and simulated
 * debug orders. Preserves WasherOrders state-machine semantics and journal recovery logic.
 */
internal class PangguaiOrderCoordinator(
    private val api: QiekjApiClient,
    private val store: PangguaiDeviceStore,
    secure: SecureStorage,
    private val lock: Mutex,
    private val isSignedIn: () -> Boolean,
    private val now: () -> Long,
    private val publish: (String?) -> Unit,
    private val onReminderPlanUpdated: (LaundryReminderPlan) -> Unit,
    private val onInvalidateRefreshClock: () -> Unit,
    private val handleFailure: suspend (Exception) -> Unit,
    private val orderPollDelayMillis: Long = 1_500L,
    private val diagnostics: DiagnosticLogStore? = null,
) {
    private val orders = WasherOrders(
        secure = secure,
        lock = lock,
        publish = { publish(null) },
        handleSessionFailure = { failure ->
            if (failure.domainError() is DomainError.AuthExpired) {
                handleFailure(failure)
                true
            } else {
                false
            }
        },
        onOrderPaid = ::syncAfterPayment,
        pollDelayMillis = orderPollDelayMillis,
        diagnostics = diagnostics,
    )

    private var simulation: SimulatedWasherOrder? = null
    private var loadingCatalog: LaundryCatalog? = null
    var catalogHandoffNotice: String? = null
    var catalog: LaundryCatalog? = null
        set(value) {
            if (value?.checkout == null) simulation = null
            field = value
        }

    val visible: WasherCheckout? get() = orders.visible
    val hidden: WasherCheckout? get() = orders.hidden
    val busy: Boolean get() = orders.busy
    val clearToOrder: Boolean get() = orders.clearToOrder

    fun reset() {
        orders.reset()
        catalog = null
        loadingCatalog = null
        catalogHandoffNotice = null
    }

    suspend fun restore(phone: String) = orders.restore(phone, api.ordersEnabled)
    fun open() = orders.open()
    fun dismiss(view: WasherCheckout) = orders.dismiss(view)

    fun beginCatalog(device: LaundryDeviceSummary) {
        catalogHandoffNotice = null
        if (!device.isLocalOnly) catalog = LaundryCatalog(device.deviceId, device.name, loading = true)
    }

    fun buildVisibleCatalog(timed: List<LaundryDeviceSummary>, handoff: PangguaiHandoff?): LaundryCatalog? =
        catalog?.let { page ->
            val device = timed.firstOrNull { it.deviceId == page.deviceId && !it.isLocalOnly }
            if (device == null) {
                catalog = null
                return@let null
            }
            val reminderExists = device.reminder != null && (page.selected?.pickupMinutes ?: 0) > 0
            page.copy(
                deviceName = device.name,
                directPaymentAvailable = canOrder(page),
                handoff = handoff?.takeIf { device.scanKey != null && it.scanKey == device.scanKey },
                canSetPickup = !reminderExists && (page.selected?.pickupMinutes ?: 0) in 1..240,
                notice = catalogHandoffNotice ?: when {
                    reminderExists -> "该设备已设置提醒，可在设备卡片中管理。"
                    device.hasFault || device.isResting || device.isOccupied || device.canFollow -> device.statusText
                    else -> null
                },
            )
        }

    fun isOrderAction(event: PangguaiUiEvent): Boolean =
        event is PangguaiUiEvent.PayWithAlipay ||
            event is PangguaiUiEvent.ResumePayment ||
            event is PangguaiUiEvent.CancelPayment ||
            (event is PangguaiUiEvent.CheckPayment && !event.checkout.simulated)

    fun canOrder(page: LaundryCatalog): Boolean {
        if (!api.ordersEnabled || !orders.clearToOrder || page.loading || page.checkout != null) return false
        val device = store.devices().firstOrNull { it.deviceId == page.deviceId && !it.isLocalOnly } ?: return false
        return !device.isStale && !device.hasFault && !device.isResting && !device.isOccupied &&
            device.hasCountdown != true && device.remainingMinutes == null &&
            (!device.statusKnown || device.available)
    }

    fun handleSimulatedOrCheckoutEdit(event: PangguaiUiEvent, clearHandoff: () -> Unit): Boolean {
        if (event == PangguaiUiEvent.OpenPayment) {
            if (orders.hidden != null) {
                clearHandoff()
                catalog = null
                orders.open()
                publish(null)
            }
            return true
        }
        if (event is PangguaiUiEvent.DismissCheckout && !event.checkout.simulated) {
            orders.dismiss(event.checkout)
            publish(null)
            return true
        }
        val page = catalog
        if (page != null && event is PangguaiUiEvent.SimulatePayment) {
            val order = SimulatedWasherOrder.create(page, event.option) ?: return true
            simulation = order
            clearHandoff()
            catalogHandoffNotice = null
            catalog = page.copy(checkout = order.current, selected = null, checkingPrice = false, priceNotice = null)
            publish(null)
            return true
        }
        if (page?.checkout != null) {
            val order = simulation ?: return true
            when (event) {
                is PangguaiUiEvent.SimulationResult -> order.answer(event.checkout, event.result)
                is PangguaiUiEvent.CheckPayment -> order.recheck(event.checkout)
                is PangguaiUiEvent.DismissCheckout -> {
                    if (event.checkout !== order.current) return true
                    catalog = page.copy(checkout = null)
                    publish(null)
                    return true
                }
                PangguaiUiEvent.CloseCatalog -> {
                    catalog = null
                    publish(null)
                    return true
                }
                else -> return true
            }
            catalog = page.copy(checkout = order.current)
            publish(null)
            return true
        }
        return false
    }

    suspend fun handleOrderEvent(
        event: PangguaiUiEvent,
        active: () -> Boolean,
        onBeforeOrderStarted: () -> Unit,
    ) {
        val work = lock.withLock {
            if (!active() || !isSignedIn() || orders.busy) return
            try {
                val account = store.readAccount() ?: authExpired()
                val merchant = api.merchant(account.token)
                    ?: return publish("暂不支持直接付款，请在胖乖生活核对。")
                val sessionActive = { active() && isSignedIn() }
                val action = when (event) {
                    is PangguaiUiEvent.PayWithAlipay -> {
                        val page = catalog ?: return
                        if (!canOrder(page)) return
                        orders.start(account.phone, page, event, merchant, sessionActive) { mode ->
                            quote(account.token, page.deviceId, mode)
                        }
                    }
                    is PangguaiUiEvent.CheckPayment -> orders.recheck(event.checkout, merchant, sessionActive)
                    is PangguaiUiEvent.ResumePayment -> orders.resume(event.checkout, event.cashier, merchant, sessionActive)
                    is PangguaiUiEvent.CancelPayment -> orders.cancel(event.checkout, merchant, sessionActive)
                    else -> null
                } ?: return
                catalog = null
                onBeforeOrderStarted()
                publish(null)
                action
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                handleFailure(failure)
                return
            }
        }
        work()
    }

    // Do not hold the repository mutex during a service read. A newer scan,
    // dismissal, account change or retry invalidates the earlier request by identity.
    suspend fun loadPendingCatalog() {
        val (page, device, account) = lock.withLock {
            val page = catalog?.takeIf { it.loading && it !== loadingCatalog } ?: return
            if (!isSignedIn()) return
            val device = store.devices().firstOrNull { !it.isLocalOnly && it.deviceId == page.deviceId } ?: return
            val current = try {
                store.readAccount() ?: authExpired()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                handleFailure(failure)
                return
            }
            loadingCatalog = page
            Triple(page, device, current)
        }
        try {
            val result = readForRefresh { api.serviceOptions(account.token, device) }
            lock.withLock {
                if (catalog !== page) return
                val error = when (result.error) {
                    null -> null
                    DomainError.Timeout -> "查询超时，请重试。"
                    DomainError.NetworkUnavailable -> "网络不可用，请检查网络后重试。"
                    is DomainError.ParseFailure -> "暂时无法读取模式和价格，请在官方页面核对。"
                    else -> "未能获取模式和价格，请稍后重试。"
                }
                result.value?.detail?.let { store.rememberCategory(device, it) }
                catalog = page.copy(loading = false, options = result.value?.options.orEmpty(), errorMessage = error)
                publish(null)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            lock.withLock { if (catalog === page) handleFailure(failure) }
        } finally {
            withContext(NonCancellable) {
                lock.withLock {
                    if (loadingCatalog === page) loadingCatalog = null
                    if (catalog === page) {
                        catalog = page.copy(loading = false, errorMessage = "查询已中断，请重试。")
                        publish(null)
                    }
                }
            }
        }
    }

    private suspend fun quote(token: String, deviceId: String, mode: WasherItem): QuoteResult {
        diagnostics?.record("Pangguai", "quote_start")
        var accepted = false
        try {
            val result = api.quote(token, deviceId, mode)
            accepted = result.purchase != null
            return result
        } finally {
            diagnostics?.record("Pangguai", if (accepted) "quote_ok" else "quote_reject")
        }
    }

    suspend fun checkSelectedPrice(option: LaundryServiceOption) {
        val mode = option.quoteItem ?: return
        val (page, account) = lock.withLock {
            val current = catalog ?: return
            if (current.selected !== option || current.checkingPrice || !isSignedIn()) return
            val account = try {
                store.readAccount() ?: authExpired()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                handleFailure(failure)
                return
            }
            val pending = current.copy(checkingPrice = true, priceNotice = null)
            catalog = pending
            publish(null)
            pending to account
        }
        try {
            val result = readForRefresh { quote(account.token, page.deviceId, mode) }
            lock.withLock {
                if (catalog !== page) return
                val message = result.value?.message ?: when (result.error) {
                    DomainError.Timeout -> "核价超时，可重新选择模式。"
                    DomainError.NetworkUnavailable -> "网络不可用，暂时无法核价。"
                    else -> "暂时无法核价，请在官方页面确认。"
                }
                catalog = page.copy(checkingPrice = false, priceNotice = message)
                publish(null)
            }
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) {
                lock.withLock {
                    if (catalog === page) {
                        catalog = page.copy(checkingPrice = false, priceNotice = "核价已中断，请重试。")
                        publish(null)
                    }
                }
            }
            throw cancelled
        } catch (failure: Exception) {
            lock.withLock { if (catalog === page) handleFailure(failure) }
        }
    }

    private suspend fun syncAfterPayment(deviceId: String, pickupMinutes: Int?): Boolean {
        val account = lock.withLock {
            if (!isSignedIn()) return false
            try {
                store.readAccount()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                null
            }
        } ?: return false
        var latest: LaundryDeviceSummary? = null
        for (attempt in 0..1) {
            val sample = readForRefresh { api.deviceDetails(account.token, deviceId) }
            val detail = sample.value
            if (detail != null) {
                latest = detail.withCategoryFallback(latest)
                if (detail.canFollow) break
            }
            if (attempt == 0 && orderPollDelayMillis > 0L) delay(orderPollDelayMillis)
        }
        return lock.withLock {
            if (!isSignedIn()) return@withLock false
            val existing = store.devices().firstOrNull { it.deviceId == deviceId }
            val fresh = latest
            val target = when {
                fresh != null && existing != null -> fresh.withCategoryFallback(existing).copy(
                    isSaved = true,
                    name = existing.name,
                    scanKey = existing.scanKey ?: fresh.scanKey,
                    locationLabel = fresh.locationLabel.ifBlank { existing.locationLabel },
                )
                fresh != null -> fresh.copy(isSaved = true)
                existing != null -> existing
                else -> return@withLock false
            }
            store.pin(target)
            val nowMs = now()
            val timer = pickupMinutes?.let { LaundryTimer.startAutoAfterPayment(target, it, nowMs) }
            if (timer != null) {
                val others = store.timers.filter { it.endMillis > nowMs && it.deviceId != target.deviceId }
                if (others.size < 20) {
                    store.saveTimers(others + timer, nowMs)?.let(onReminderPlanUpdated)
                }
            }
            onInvalidateRefreshClock()
            publish(null)
            timer != null
        }
    }
}
