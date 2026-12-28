package com.ujsbox.feature.quzhi

import com.ujsbox.core.ble.*
import com.ujsbox.core.common.*
import com.ujsbox.core.storage.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlin.time.Clock
import kotlin.uuid.Uuid

private const val LIVE_INTERVAL_MS = 3_000L
private const val SETTLEMENT_INTERVAL_MS = 2_000L
private const val SETTLEMENT_TIMEOUT_MS = 45_000L
private const val MAX_SETTLEMENT_POLLS = 18
private const val RATE_LIMIT_BASE_MS = 6_000L
private const val RATE_LIMIT_MAX_MS = 24_000L

private val WaterSessionUiEvent.interruptsPolling: Boolean
    get() = when (this) {
        WaterSessionUiEvent.Stop, WaterSessionUiEvent.SyncDeviceStop, WaterSessionUiEvent.Reconcile,
        is WaterSessionUiEvent.BindVendorOrder, is WaterSessionUiEvent.RequestArchive,
        is WaterSessionUiEvent.ConfirmArchive,
        WaterSessionUiEvent.DismissSettled -> true
        else -> false
    }

private val WaterReply.rateLimited: Boolean
    get() = this is WaterReply.Unconfirmed && error is DomainError.HttpFailure && error.statusCode == 429

private val WaterReply.Unconfirmed.transientQuery: Boolean
    get() {
        if (rateLimited) return true
        if (reason != null && reason != WaterRecoveryReason.QUERY_FAILED) return false
        return when (error) {
            DomainError.NetworkUnavailable, DomainError.Timeout -> true
            is DomainError.HttpFailure -> error.statusCode in 500..599 || error.statusCode == 408
            is DomainError.Unknown -> reason == WaterRecoveryReason.QUERY_FAILED
            else -> false
        }
    }

private fun WaterReply.Unconfirmed.billPending(physical: Boolean): Boolean =
    error !is DomainError.AuthExpired && error !is DomainError.ParseFailure &&
        (reason == WaterRecoveryReason.WAITING_BILL || reason == WaterRecoveryReason.ZERO_PENDING ||
            (physical && reason == WaterRecoveryReason.BILL_NOT_FOUND))

private val WaterSessionUiState.settling: Boolean
    get() = this is WaterSessionUiState.StoppingConfirming ||
        (this is WaterSessionUiState.ReconcilingUnsettled && isAutoReconciling)

data class WaterSignOutBlock(val orderId: String?, val message: String)

internal fun NamespacedCacheStore.waterSignOutBlock(): WaterSignOutBlock? = try {
    val disk = read(quzhi, "water-session")?.takeUnless { it == "null" }
        ?.let { Json.decodeFromString<WaterSessionSnapshot>(it) }
    when {
        disk != null && disk.phase != WaterPhase.SETTLED -> WaterSignOutBlock(disk.orderId, WATER_PENDING)
        read(quzhi, "pending-settlement")?.takeUnless { it == "null" } != null ->
            WaterSignOutBlock(disk?.orderId, "设备结算记录待同步，请先核对用水订单。")
        else -> null
    }
} catch (_: Exception) {
    WaterSignOutBlock(null, "无法确认本机用水记录，请先恢复并核对订单。")
}

private const val WATER_PENDING = "用水订单尚未结算，请先停水并核对订单。"

/** One controller per app container. View recreation does not cancel an in-flight order. */
class WaterSessionController(
    private val cache: NamespacedCacheStore, private val entry: QuzhiModuleEntry,
    private val ble: BleClient, private val gateway: WaterGateway, private val scope: CoroutineScope,
    private val accounts: QuzhiAccountRepository? = null,
    private val diagnostics: DiagnosticLogStore? = null
) {
    private val lock = Mutex()
    internal var clock: Clock = Clock.System
    internal var pollDelay: suspend (Long) -> Unit = { delay(it) }
    // Cancel from dispatch even while lookup holds the order lock for the gateway's local journal.
    private val polling = MutableStateFlow<Job?>(null)
    private val live = MutableStateFlow<WaterSessionSnapshot?>(null)
    private var session: WaterSessionSnapshot?
        get() = live.value
        set(value) { live.value = value }
    private var retired = false

    fun signOutBlock(): WaterSignOutBlock? =
        live.value?.takeUnless { it.phase == WaterPhase.SETTLED }?.let { WaterSignOutBlock(it.orderId, WATER_PENDING) }
            ?: cache.waterSignOutBlock()

    // Recheck under the same lock as Start. A wiped container cannot accept queued water commands.
    suspend fun signOutIfIdle(retire: Boolean): WaterSignOutBlock? {
        signOutBlock()?.let { return it }
        return lock.withLock {
            signOutBlock()?.let { return@withLock it }
            signOutLocked()
            if (retire) retired = true
            null
        }
    }

    private suspend fun signOutLocked() {
        accounts?.signOut()
        pendingScanMac = null
        balanceText = null
        session = null
        account.value = QuzhiAccountState.SignedOut
        scanJob?.cancelAndJoin()
        results.value = emptyList()
        screen.value = WaterSessionUiState.Idle(emptyList())
    }
    private var restored = false
    private val screen = MutableStateFlow<WaterSessionUiState>(WaterSessionUiState.Loading)
    internal val state = screen.asStateFlow()
    private val account = MutableStateFlow<QuzhiAccountState>(QuzhiAccountState.SignedOut)
    internal val accountState = account.asStateFlow()
    private var balanceText: String? = null
    private val results = MutableStateFlow(emptyList<BleAdvertisement>())
    internal val bleScanResults = results.asStateFlow()
    private var scanJob: Job? = null
    private var fallbackCheck: Job? = null
    private var pendingScanMac: String? = null

    private fun clearFocus() {
        val current = screen.value as? WaterSessionUiState.Idle ?: return
        if (current.focusedDevice != null) screen.value = current.copy(focusedDevice = null)
    }

    private fun idle(): WaterSessionUiState.Idle {
        val devices = accounts?.devices().orEmpty()
        val focusedId = (screen.value as? WaterSessionUiState.Idle)?.focusedDevice?.deviceId
        return WaterSessionUiState.Idle(devices, devices.firstOrNull { it.deviceId == focusedId })
    }

    // Called only under the order lock. QR payloads never enter the session journal.
    private suspend fun focusScan(repository: QuzhiAccountRepository, mac: String) {
        if (session != null || entry.availability.value != ModuleAvailability.Active) return
        val device = repository.boundDevice(mac) ?: run {
            screen.value = WaterSessionUiState.Idle(repository.devices(), isResolvingScan = true)
            repository.lookup(mac)
        }
        screen.value = WaterSessionUiState.Idle(repository.devices(), focusedDevice = device)
        account.value = QuzhiAccountState.SignedIn(balanceText)
    }
    init { scope.launch { perform(WaterSessionUiEvent.Reconcile, restoring = true) } }

    internal fun dispatch(event: WaterSessionUiEvent) {
        // A scan during a suspended start/stop must not queue behind it and dismiss its receipt.
        if (event is WaterSessionUiEvent.BindDeviceByQr) when (screen.value) {
            is WaterSessionUiState.Starting, is WaterSessionUiState.Dispensing,
            is WaterSessionUiState.StoppingConfirming, is WaterSessionUiState.ReconcilingUnsettled,
            is WaterSessionUiState.BlePermissionNeeded -> return
            else -> Unit
        }
        if (event == WaterSessionUiEvent.SignOut) {
            signOutBlock()?.let {
                account.value = QuzhiAccountState.Error(DomainError.Unknown(it.message))
                return
            }
        }
        if (event.interruptsPolling) polling.value?.cancel()
        scope.launch { perform(event) }
    }
    private fun save(next: WaterSessionSnapshot) {
        cache.write(StorageNamespace.QUZHI, "water-session", Json.encodeToString(next))
        session = next
        if (next.phase == WaterPhase.SETTLED) fallbackCheck?.cancel()
    }

    private suspend fun bleFailure(): DomainError? = try {
        when (ble.refreshState()) {
            BleState.Ready -> null
            BleState.PermissionRequired -> DomainError.BluetoothPermissionDenied
            BleState.BluetoothDisabled -> DomainError.BluetoothOff
            BleState.Unsupported -> DomainError.Unknown("此设备不支持蓝牙")
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        DomainError.Unknown("蓝牙状态检查失败，请检查系统设置")
    }

    // Called under lock. Keep cloud polling and stop/recovery available throughout the system prompt.
    private fun requestBleFallback(requested: WaterSessionSnapshot) {
        if (fallbackCheck?.isActive == true) return
        fallbackCheck = scope.launch {
            val reason = bleFailure()
            lock.withLock {
                currentCoroutineContext().ensureActive()
                fallbackCheck = null
                val active = session ?: return@withLock
                if (active.orderId != requested.orderId || active.phase != requested.phase) return@withLock
                polling.value?.cancel()
                try {
                    if (reason != null) screen.value = WaterSessionUiState.BlePermissionNeeded(active, reason)
                    else if (gateway is QuzhiWaterGateway && !gateway.hasBleSettlement) {
                        screen.value = WaterSessionUiState.ReconcilingUnsettled(active, DomainError.Unknown("蓝牙结算服务尚未接入，请在趣智完成设备端操作后核对云端账单"))
                    } else reconcile(active.copy(channel = WaterChannel.BLE_FALLBACK))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    recoveryFailed()
                }
            }
        }
    }
    private suspend fun perform(event: WaterSessionUiEvent, restoring: Boolean = false) = lock.withLock {
        if (retired) return@withLock
        try {
            if (event.interruptsPolling) {
                fallbackCheck?.cancel()
                polling.value?.cancel()
                val current = screen.value
                if (current is WaterSessionUiState.ReconcilingUnsettled && current.isAutoReconciling)
                    screen.value = current.copy(isAutoReconciling = false)
                // A duplicate tap or refused sign-out must not leave an unmonitored spinner.
                if (current is WaterSessionUiState.StoppingConfirming && event != WaterSessionUiEvent.Reconcile &&
                    event != WaterSessionUiEvent.SyncDeviceStop)
                    requireStopCheck(current.session)
            }
            if (!restored) {
                session = cache.read(StorageNamespace.QUZHI, "water-session")?.takeIf { it != "null" }?.let { Json.decodeFromString<WaterSessionSnapshot>(it) }
                if (accounts?.session() != null) account.value = QuzhiAccountState.SignedIn()
                restored = true
            }
            val previous = session
            val active = previous?.takeUnless { it.phase == WaterPhase.SETTLED }
            when (event) {
                WaterSessionUiEvent.ClearFocusedDevice -> clearFocus()
                is WaterSessionUiEvent.RequestSmsCode, is WaterSessionUiEvent.LoginWithSms,
                is WaterSessionUiEvent.Login, WaterSessionUiEvent.SignOut, WaterSessionUiEvent.RefreshAccount,
                is WaterSessionUiEvent.LookupDeviceByMac, is WaterSessionUiEvent.BindDeviceByQr, is WaterSessionUiEvent.RemoveSavedDevice -> {
                    if (accounts == null) return@withLock
                    try {
                        when (event) {
                            is WaterSessionUiEvent.RequestSmsCode -> {
                                if (active != null && accounts.session()?.telephone != event.phone)
                                    throw VendorError(DomainError.Unknown("订单尚未结算，请使用原账号核对"))
                                accounts.requestSmsCode(event.phone)
                                account.value = QuzhiAccountState.SmsCodeSent(event.phone.take(3) + "****" + event.phone.takeLast(4))
                            }
                            is WaterSessionUiEvent.Login, is WaterSessionUiEvent.LoginWithSms -> {
                                if (event is WaterSessionUiEvent.Login) accounts.login(event.phone, event.password, active != null)
                                else if (event is WaterSessionUiEvent.LoginWithSms) accounts.loginWithSms(event.phone, event.smsCode, active != null)
                                if (previous?.phase == WaterPhase.SETTLED && cache.read(StorageNamespace.QUZHI,"water-session") == null) session = null
                                balanceText = null
                                account.value = QuzhiAccountState.SignedIn()
                                pendingScanMac?.let { mac ->
                                    pendingScanMac = null
                                    focusScan(accounts, mac)
                                    return@withLock
                                }
                            }
                            WaterSessionUiEvent.SignOut -> {
                                signOutBlock()?.let { throw VendorError(DomainError.Unknown(it.message)) }
                                signOutLocked()
                            }
                            WaterSessionUiEvent.RefreshAccount -> {
                                val signedIn = accounts.session() != null
                                balanceText = if (signedIn) accounts.balance() else null
                                account.value = if (signedIn) QuzhiAccountState.SignedIn(balanceText) else QuzhiAccountState.SignedOut
                            }
                            is WaterSessionUiEvent.LookupDeviceByMac -> {
                                accounts.lookup(event.macAddress)
                                account.value = QuzhiAccountState.SignedIn(balanceText)
                            }
                            is WaterSessionUiEvent.BindDeviceByQr -> {
                                if (active != null || entry.availability.value != ModuleAvailability.Active) return@withLock
                                pendingScanMac = null
                                val mac = QuzhiQrParser.extractMac(event.qrContent)
                                    ?: throw VendorError(DomainError.ParseFailure("未识别到有效的趣智饮水机二维码，请扫描机身水控二维码"))
                                if (previous?.phase == WaterPhase.SETTLED) {
                                    cache.write(quzhi, "water-session", "null")
                                    session = null
                                }
                                if (accounts.session() == null) {
                                    pendingScanMac = mac
                                    account.value = QuzhiAccountState.SignedOut
                                } else {
                                    focusScan(accounts, mac)
                                    return@withLock
                                }
                            }
                            is WaterSessionUiEvent.RemoveSavedDevice -> if (event.deviceId != active?.deviceId) accounts.remove(event.deviceId)
                        }
                        if (session == null) screen.value = idle()
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (failure: Exception) {
                        if ((screen.value as? WaterSessionUiState.Idle)?.isResolvingScan == true) screen.value = idle()
                        if (event is WaterSessionUiEvent.BindDeviceByQr) clearFocus()
                        account.value = QuzhiAccountState.Error((failure as? VendorError)?.reason ?: DomainError.Unknown("趣智账号操作失败，请重试"))
                    }
                }
                WaterSessionUiEvent.DismissSettled -> if (previous?.phase == WaterPhase.SETTLED) {
                    cache.write(StorageNamespace.QUZHI,"water-session","null"); session = null; screen.value = idle()
                }
                WaterSessionUiEvent.ScanBleDevices -> if (scanJob?.isActive != true && entry.availability.value == ModuleAvailability.Active) {
                    scanJob = scope.launch {
                        results.value = emptyList()
                        try {
                            val reason = bleFailure()
                            if (reason != null) account.value = QuzhiAccountState.Error(reason)
                            else withTimeoutOrNull(8_000) {
                                ble.scan(QzxyBtProtocol.DEVICE_NAME_PREFIX).collect { item -> results.update { list -> (list.filterNot { it.identifier == item.identifier } + item).takeLast(64) } }
                            }
                        } catch (cancelled: CancellationException) { throw cancelled }
                        catch (_: Exception) { account.value = QuzhiAccountState.Error(DomainError.Unknown("蓝牙扫描失败，请检查系统设置")) }
                    }
                }
                is WaterSessionUiEvent.Start -> {
                    if (active != null || entry.availability.value != ModuleAvailability.Active || event.deviceId.isBlank()) {
                        clearFocus()
                        return@withLock
                    }
                    val device = accounts?.devices()?.find { it.deviceId == event.deviceId }
                    if (accounts != null && (accounts.session() == null || device == null)) {
                        screen.value = WaterSessionUiState.Error(DomainError.Unknown("请先登录并绑定设备")); return@withLock
                    }
                    val next = WaterSessionSnapshot(Uuid.random().toString(), event.deviceId, WaterChannel.CLOUD_4G,
                        WaterPhase.STARTING, WaterStopTrigger.UNKNOWN, 0, 0,
                        clock.now().toEpochMilliseconds(), device?.name.orEmpty())
                    save(next)
                    screen.value = WaterSessionUiState.Starting(next)
                    accept(next, boundedReply { gateway.start(next) })
                    if (screen.value is WaterSessionUiState.ReconcilingUnsettled) reconcile(next)
                }
                // A queued second tap after a timeout must never replay closeOrder during reconciliation.
                WaterSessionUiEvent.Stop -> if (active?.phase == WaterPhase.DISPENSING) {
                    val next = active.copy(phase = WaterPhase.STOPPING, stopTrigger = WaterStopTrigger.APP_BUTTON,
                        elapsedSeconds = active.elapsedAt(clock.now().toEpochMilliseconds()))
                    save(next)
                    screen.value = WaterSessionUiState.StoppingConfirming(next)
                    val reply = boundedReply { gateway.stop(next) }
                    // Preserve one immediate check after an uncertain closeOrder, including BLE outbox recovery.
                    val checkImmediately = reply is WaterReply.Unconfirmed && reply.transientQuery && !reply.rateLimited
                    if (checkImmediately && next.channel == WaterChannel.BLE_FALLBACK) reconcile(next)
                    else accept(next, reply, afterStop = true, immediate = checkImmediately)
                }
                WaterSessionUiEvent.SwitchToBleFallback -> if (active != null) requestBleFallback(active)
                WaterSessionUiEvent.SyncDeviceStop, WaterSessionUiEvent.Reconcile -> when {
                    active != null -> {
                        // Only an explicit stop sync from a live session can supply a local fallback.
                        // A restart or a late retry must not count time spent waiting for a bill.
                        val observed = if (event == WaterSessionUiEvent.SyncDeviceStop && active.phase == WaterPhase.DISPENSING)
                            active.copy(elapsedSeconds = active.elapsedAt(clock.now().toEpochMilliseconds()))
                        else active
                        reconcile(observed, afterStop = event == WaterSessionUiEvent.SyncDeviceStop)
                    }
                    previous != null && !restoring && event == WaterSessionUiEvent.Reconcile && previous.chargeFen == 0L -> {
                        // Both native clients offer an explicit review for every zero receipt, including uploaded bills.
                        // Keep the last settled snapshot intact if the read-only check cannot reach the service.
                        screen.value = WaterSessionUiState.Loading
                        val reviewed = boundedReply { gateway.lookup(previous) }
                        if (reviewed is WaterReply.Unconfirmed && (reviewed.reason == WaterRecoveryReason.QUERY_FAILED ||
                                reviewed.error == DomainError.Timeout || reviewed.error == DomainError.NetworkUnavailable)) {
                            diagnostics?.record("QuzhiWater", "zero_review_failed", DiagnosticLogLevel.WARN)
                            if (reviewed.error is DomainError.AuthExpired) account.value = QuzhiAccountState.Error(reviewed.error)
                            screen.value = WaterSessionUiState.Error(reviewed.error)
                        } else accept(previous, reviewed)
                    }
                    previous != null -> {
                        screen.value = WaterSessionUiState.Settled(previous)
                        // Also review inferred zeros on restore without requiring an explicit tap.
                        if (gateway is QuzhiWaterGateway && gateway.needsZeroReview(previous)) {
                            val reviewed = boundedReply { gateway.lookup(previous) }
                            if (reviewed is WaterReply.Settled || reviewed is WaterReply.Dispensing ||
                                (reviewed is WaterReply.Unconfirmed && reviewed.reason == WaterRecoveryReason.ZERO_PENDING))
                                accept(previous, reviewed)
                        }
                    }
                    else -> screen.value = idle()
                }
                is WaterSessionUiEvent.BindVendorOrder, is WaterSessionUiEvent.RequestArchive,
                is WaterSessionUiEvent.ConfirmArchive -> {
                    val current = screen.value as? WaterSessionUiState.ReconcilingUnsettled ?: return@withLock
                    if (active == null || active != current.session || active.phase != WaterPhase.RECONCILING ||
                        active.channel != WaterChannel.CLOUD_4G || gateway !is QuzhiWaterGateway) return@withLock
                    when (event) {
                        is WaterSessionUiEvent.BindVendorOrder -> if (current.canBindOrder && active.orderId == event.orderId) {
                            screen.value = WaterSessionUiState.ReconcilingUnsettled(active, null)
                            accept(active, boundedReply { gateway.bindOrder(active, event.vendorOrderNo) })
                        }
                        is WaterSessionUiEvent.RequestArchive -> if (current.canArchive && active.orderId == event.orderId) {
                            screen.value = current.copy(archiveConfirmationRequested = true)
                        }
                        is WaterSessionUiEvent.ConfirmArchive -> if (current.canArchive &&
                            current.archiveConfirmationRequested && active.orderId == event.orderId) {
                            if (!event.officialVerified) {
                                screen.value = current.copy(archiveConfirmationRequested = false)
                                return@withLock
                            }
                            // A stale dialog is never sufficient. Re-run all checks under the same order lock.
                            screen.value = WaterSessionUiState.ReconcilingUnsettled(active, null)
                            val fresh = boundedReply { gateway.lookup(active) }
                            if (fresh is WaterReply.Unconfirmed && fresh.canArchive && fresh.reason.allowsUnmatchedArchive) {
                                cache.write(quzhi, "water-archive-${active.orderId}", Json.encodeToString(active))
                                cache.write(quzhi, "water-session", "null")
                                session = null
                                diagnostics?.record("QuzhiWater", "officially_verified_archive")
                                screen.value = idle()
                            } else {
                                diagnostics?.record("QuzhiWater", "archive_recheck_blocked")
                                accept(active, fresh)
                            }
                        }
                    }
                }
                is WaterSessionUiEvent.DebugSetState -> Unit // Preview state is owned by the view model.
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            polling.value?.cancel()
            recoveryFailed()
        }
    }
    private fun recoveryFailed() {
        diagnostics?.record("QuzhiWater", "session_recovery_failed", DiagnosticLogLevel.ERROR)
        val error = DomainError.Unknown("订单记录或设备响应不可用，请重新核对")
        screen.value = session?.takeUnless { it.phase == WaterPhase.SETTLED }?.let { WaterSessionUiState.ReconcilingUnsettled(it, error) }
            ?: WaterSessionUiState.Error(error)
    }
    private suspend fun boundedReply(request: suspend () -> WaterReply): WaterReply = try {
        withTimeoutOrNull(15_000L) { request() } ?: WaterReply.Unconfirmed(DomainError.Timeout)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: VendorError) {
        WaterReply.Unconfirmed(failure.reason)
    } catch (failure: Exception) {
        WaterReply.Unconfirmed(DomainError.NetworkUnavailable)
    }
    private suspend fun reconcile(active: WaterSessionSnapshot, afterStop: Boolean = false) {
        val pending = active.copy(phase = WaterPhase.RECONCILING)
        save(pending)
        screen.value = WaterSessionUiState.ReconcilingUnsettled(pending, null,
            isAutoReconciling = afterStop && pending.channel == WaterChannel.CLOUD_4G)
        accept(pending, boundedReply { gateway.lookup(pending) }, afterStop)
    }

    private fun requireStopCheck(active: WaterSessionSnapshot) {
        val reason = WaterRecoveryReason.ACTIVE_ORDER
        applyReply(active, WaterReply.Unconfirmed(DomainError.Unknown(reason.message), reason))
    }

    private fun accept(
        pending: WaterSessionSnapshot, reply: WaterReply, afterStop: Boolean = false, immediate: Boolean = false
    ) {
        applyReply(pending, reply, afterStop)
        // BLE lookup can drain the upload/acknowledgement outbox. Keep that on the explicit recovery path.
        if (pending.channel != WaterChannel.CLOUD_4G) {
            (screen.value as? WaterSessionUiState.StoppingConfirming)?.let { requireStopCheck(it.session) }
            return
        }
        if (screen.value !is WaterSessionUiState.Dispensing && !screen.value.settling) return
        val firstDelay = nextPollDelay(reply, previousMs = 0L, immediate = immediate)
        val job = scope.launch(start = CoroutineStart.LAZY) { watchOrder(pending.orderId, firstDelay) }
        polling.value = job
        job.invokeOnCompletion { polling.compareAndSet(job, null) }
        job.start()
    }

    // Rate limits affect only automatic reads. An explicit Stop cancels this wait immediately.
    private fun nextPollDelay(reply: WaterReply, previousMs: Long, immediate: Boolean = false): Long = when {
        reply.rateLimited -> (previousMs * 2).coerceIn(RATE_LIMIT_BASE_MS, RATE_LIMIT_MAX_MS)
        immediate -> 0L
        screen.value is WaterSessionUiState.Dispensing -> LIVE_INTERVAL_MS
        else -> SETTLEMENT_INTERVAL_MS
    }

    private suspend fun watchOrder(orderId: String, firstDelay: Long) {
        try {
            var delayMs = firstDelay
            while (true) {
                while (screen.value is WaterSessionUiState.Dispensing) {
                    pollDelay(delayMs)
                    delayMs = pollOnce(orderId, live = true, previousMs = delayMs) ?: return
                }
                if (!screen.value.settling) return
                // Leave room for the gateway's two zero probes at least 30 seconds apart.
                withTimeoutOrNull(SETTLEMENT_TIMEOUT_MS) {
                    repeat(MAX_SETTLEMENT_POLLS) {
                        if (delayMs > 0L) pollDelay(delayMs)
                        delayMs = pollOnce(orderId, live = false, previousMs = delayMs) ?: return@withTimeoutOrNull
                        if (!screen.value.settling) return@withTimeoutOrNull
                    }
                }
                if (screen.value is WaterSessionUiState.Dispensing) continue
                lock.withLock {
                    currentCoroutineContext().ensureActive()
                    if (session?.orderId != orderId) return
                    when (val current = screen.value) {
                        is WaterSessionUiState.StoppingConfirming ->
                            applyReply(current.session, WaterReply.Unconfirmed(DomainError.Timeout))
                        is WaterSessionUiState.ReconcilingUnsettled ->
                            if (current.isAutoReconciling) screen.value = current.copy(isAutoReconciling = false)
                        else -> return
                    }
                }
                return
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            lock.withLock {
                currentCoroutineContext().ensureActive()
                if (session?.orderId == orderId) recoveryFailed()
            }
        }
    }

    private suspend fun pollOnce(orderId: String, live: Boolean, previousMs: Long): Long? = lock.withLock {
        currentCoroutineContext().ensureActive()
        val active = session ?: return@withLock null
        if (active.orderId != orderId || active.channel != WaterChannel.CLOUD_4G) return@withLock null
        val pending = if (live) {
            if (screen.value !is WaterSessionUiState.Dispensing) return@withLock null
            active.copy(elapsedSeconds = active.elapsedAt(clock.now().toEpochMilliseconds()))
        } else {
            if (!screen.value.settling) return@withLock null
            if (active.phase == WaterPhase.RECONCILING) active
            else active.copy(phase = WaterPhase.RECONCILING).also(::save)
        }
        val reply = boundedReply { gateway.lookup(pending) }
        currentCoroutineContext().ensureActive()
        val keepDispensing = live && reply is WaterReply.Unconfirmed && reply.transientQuery
        if (!keepDispensing) applyReply(pending, reply, afterStop = true)
        nextPollDelay(reply, previousMs)
    }

    private fun applyReply(pending: WaterSessionSnapshot, reply: WaterReply, afterStop: Boolean = false) {
        val next = when (reply) {
            is WaterReply.Dispensing -> if (reply.orderId == pending.orderId && reply.deviceId == pending.deviceId &&
                reply.chargeFen >= 0 && reply.elapsedSeconds >= 0) pending.copy(
                    phase = if (pending.stopTrigger == WaterStopTrigger.APP_BUTTON) WaterPhase.STOPPING else WaterPhase.DISPENSING,
                    stopTrigger = if (pending.stopTrigger == WaterStopTrigger.APP_BUTTON) pending.stopTrigger else WaterStopTrigger.UNKNOWN,
                    elapsedSeconds = reply.elapsedSeconds, chargeFen = reply.chargeFen) else null
            is WaterReply.Settled -> if (reply.orderId == pending.orderId && reply.deviceId == pending.deviceId &&
                reply.chargeFen >= 0 && reply.elapsedSeconds >= 0) pending.copy(phase = WaterPhase.SETTLED,
                    stopTrigger = reply.trigger, elapsedSeconds = reply.elapsedSeconds, chargeFen = reply.chargeFen) else null
            is WaterReply.Unconfirmed -> null
        }
        if (next == null) {
            val failure = reply as? WaterReply.Unconfirmed
            val physical = pending.stopTrigger != WaterStopTrigger.APP_BUTTON
            val billPending = failure?.billPending(physical) == true
            val auto = afterStop && pending.channel == WaterChannel.CLOUD_4G &&
                (billPending || failure?.transientQuery == true)
            val unresolved = pending.copy(phase = WaterPhase.RECONCILING,
                stopTrigger = if (auto && physical && billPending) WaterStopTrigger.DEVICE_PHYSICAL_BUTTON else pending.stopTrigger)
            if (unresolved != session) save(unresolved)
            val reason = failure?.reason ?: when {
                failure == null || failure.error is DomainError.ParseFailure -> WaterRecoveryReason.FIELD_MISMATCH
                failure.error == DomainError.Timeout || failure.error == DomainError.NetworkUnavailable -> WaterRecoveryReason.QUERY_FAILED
                else -> null
            }
            diagnostics?.record("QuzhiWater", "pending_${reason?.name?.lowercase() ?: "unconfirmed"}", DiagnosticLogLevel.WARN)
            screen.value = WaterSessionUiState.ReconcilingUnsettled(
                unresolved, failure?.error ?: DomainError.ParseFailure("回执与当前订单不匹配"),
                reason, failure?.canBindOrder == true, failure?.canArchive == true && reason.allowsUnmatchedArchive,
                isAutoReconciling = auto
            )
        } else {
            save(next)
            diagnostics?.record("QuzhiWater", "phase_${next.phase.name.lowercase()}")
            screen.value = when (next.phase) {
                WaterPhase.SETTLED -> WaterSessionUiState.Settled(next)
                WaterPhase.STOPPING -> WaterSessionUiState.StoppingConfirming(next)
                else -> WaterSessionUiState.Dispensing(next)
            }
        }
    }
}
