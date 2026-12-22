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

/** One controller per app container. View recreation does not cancel an in-flight order. */
class WaterSessionController(
    private val cache: NamespacedCacheStore, private val entry: QuzhiModuleEntry,
    private val ble: BleClient, private val gateway: WaterGateway, private val scope: CoroutineScope,
    private val accounts: QuzhiAccountRepository? = null,
    private val diagnostics: DiagnosticLogStore? = null
) {
    private val lock = Mutex()
    internal var clock: Clock = Clock.System
    private var session: WaterSessionSnapshot? = null
    private var restored = false
    private val screen = MutableStateFlow<WaterSessionUiState>(WaterSessionUiState.Loading)
    internal val state = screen.asStateFlow()
    private val account = MutableStateFlow<QuzhiAccountState>(QuzhiAccountState.SignedOut)
    internal val accountState = account.asStateFlow()
    private var balanceText: String? = null
    private val results = MutableStateFlow(emptyList<BleAdvertisement>())
    internal val bleScanResults = results.asStateFlow()
    private var scanJob: Job? = null
    private fun idle() = WaterSessionUiState.Idle(accounts?.devices().orEmpty())
    init { scope.launch { perform(WaterSessionUiEvent.Reconcile, restoring = true) } }

    internal fun dispatch(event: WaterSessionUiEvent) { scope.launch { perform(event) } }
    private fun save(next: WaterSessionSnapshot) {
        cache.write(StorageNamespace.QUZHI, "water-session", Json.encodeToString(next))
        session = next
    }
    private suspend fun perform(event: WaterSessionUiEvent, restoring: Boolean = false) = lock.withLock {
        try {
            if (!restored) {
                session = cache.read(StorageNamespace.QUZHI, "water-session")?.takeIf { it != "null" }?.let { Json.decodeFromString<WaterSessionSnapshot>(it) }
                if (accounts?.session() != null) account.value = QuzhiAccountState.SignedIn()
                restored = true
            }
            val previous = session
            val active = previous?.takeUnless { it.phase == WaterPhase.SETTLED }
            when (event) {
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
                            }
                            WaterSessionUiEvent.SignOut -> {
                                if (active != null) throw VendorError(DomainError.Unknown("订单尚未结算，请先核对订单后再退出"))
                                accounts.signOut(); balanceText = null; session = null; account.value = QuzhiAccountState.SignedOut
                                scanJob?.cancelAndJoin(); results.value = emptyList()
                            }
                            WaterSessionUiEvent.RefreshAccount -> {
                                val signedIn = accounts.session() != null
                                balanceText = if (signedIn) accounts.balance() else null
                                account.value = if (signedIn) QuzhiAccountState.SignedIn(balanceText) else QuzhiAccountState.SignedOut
                            }
                            is WaterSessionUiEvent.LookupDeviceByMac, is WaterSessionUiEvent.BindDeviceByQr -> {
                                val mac = if (event is WaterSessionUiEvent.LookupDeviceByMac) event.macAddress
                                    else QuzhiQrParser.extractMac((event as WaterSessionUiEvent.BindDeviceByQr).qrContent)
                                        ?: throw VendorError(DomainError.ParseFailure("未识别到有效的趣智饮水机二维码，请扫描机身水控二维码"))
                                accounts.lookup(mac)
                                account.value = QuzhiAccountState.SignedIn(balanceText)
                            }
                            is WaterSessionUiEvent.RemoveSavedDevice -> if (event.deviceId != active?.deviceId) accounts.remove(event.deviceId)
                        }
                        if (session == null) screen.value = idle()
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (failure: Exception) { account.value = QuzhiAccountState.Error((failure as? VendorError)?.reason ?: DomainError.Unknown("趣智账号操作失败，请重试")) }
                }
                WaterSessionUiEvent.DismissSettled -> if (previous?.phase == WaterPhase.SETTLED) {
                    cache.write(StorageNamespace.QUZHI,"water-session","null"); session = null; screen.value = idle()
                }
                WaterSessionUiEvent.ScanBleDevices -> if (scanJob?.isActive != true && entry.availability.value == ModuleAvailability.Active) {
                    scanJob = scope.launch {
                        results.value = emptyList()
                        try {
                            val reason = when (ble.refreshState()) {
                                BleState.Ready -> null
                                BleState.PermissionRequired -> DomainError.BluetoothPermissionDenied
                                BleState.BluetoothDisabled -> DomainError.BluetoothOff
                                BleState.Unsupported -> DomainError.Unknown("此设备不支持蓝牙")
                            }
                            if (reason != null) account.value = QuzhiAccountState.Error(reason)
                            else withTimeoutOrNull(8_000) {
                                ble.scan(QzxyBtProtocol.DEVICE_NAME_PREFIX).collect { item -> results.update { list -> (list.filterNot { it.identifier == item.identifier } + item).takeLast(64) } }
                            }
                        } catch (cancelled: CancellationException) { throw cancelled }
                        catch (_: Exception) { account.value = QuzhiAccountState.Error(DomainError.Unknown("蓝牙扫描失败，请检查系统设置")) }
                    }
                }
                is WaterSessionUiEvent.Start -> {
                    if (active != null || entry.availability.value != ModuleAvailability.Active || event.deviceId.isBlank()) return@withLock
                    val device = accounts?.devices()?.find { it.deviceId == event.deviceId }
                    if (accounts != null && (accounts.session() == null || device == null)) {
                        screen.value = WaterSessionUiState.Error(DomainError.Unknown("请先登录并绑定设备")); return@withLock
                    }
                    val next = WaterSessionSnapshot(Uuid.random().toString(), event.deviceId, WaterChannel.CLOUD_4G,
                        WaterPhase.STARTING, WaterStopTrigger.UNKNOWN, 0, 0,
                        clock.now().toEpochMilliseconds(), device?.name.orEmpty())
                    save(next)
                    screen.value = WaterSessionUiState.Starting(next)
                    command(next) { gateway.start(next) }
                }
                // A queued second tap after a timeout must never replay closeOrder during reconciliation.
                WaterSessionUiEvent.Stop -> if (active?.phase == WaterPhase.DISPENSING) {
                    val next = active.copy(phase = WaterPhase.STOPPING, stopTrigger = WaterStopTrigger.APP_BUTTON,
                        elapsedSeconds = active.elapsedAt(clock.now().toEpochMilliseconds()))
                    save(next)
                    screen.value = WaterSessionUiState.StoppingConfirming(next)
                    command(next) { gateway.stop(next) }
                }
                WaterSessionUiEvent.SwitchToBleFallback -> if (active != null) {
                    val reason = when (ble.refreshState()) {
                        BleState.Ready -> null
                        BleState.BluetoothDisabled -> DomainError.BluetoothOff
                        BleState.PermissionRequired -> DomainError.BluetoothPermissionDenied
                        BleState.Unsupported -> DomainError.Unknown("此设备不支持蓝牙")
                    }
                    if (reason != null) screen.value = WaterSessionUiState.BlePermissionNeeded(active, reason)
                    else if (gateway is QuzhiWaterGateway && !gateway.hasBleSettlement) {
                        screen.value = WaterSessionUiState.ReconcilingUnsettled(active, DomainError.Unknown("蓝牙结算服务尚未接入，请在趣智完成设备端操作后核对云端账单"))
                    } else reconcile(active.copy(channel = WaterChannel.BLE_FALLBACK))
                }
                WaterSessionUiEvent.SyncDeviceStop, WaterSessionUiEvent.Reconcile -> when {
                    active != null -> {
                        // Only an explicit stop sync from a live session can supply a local fallback.
                        // A restart or a late retry must not count time spent waiting for a bill.
                        val observed = if (event == WaterSessionUiEvent.SyncDeviceStop && active.phase == WaterPhase.DISPENSING)
                            active.copy(elapsedSeconds = active.elapsedAt(clock.now().toEpochMilliseconds()))
                        else active
                        reconcile(observed)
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
                            if (fresh is WaterReply.Unconfirmed && fresh.canArchive &&
                                fresh.reason == WaterRecoveryReason.BILL_NOT_FOUND) {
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
            diagnostics?.record("QuzhiWater", "session_recovery_failed", DiagnosticLogLevel.ERROR)
            val error = DomainError.Unknown("订单记录或设备响应不可用，请重新核对")
            screen.value = session?.takeUnless { it.phase == WaterPhase.SETTLED }?.let { WaterSessionUiState.ReconcilingUnsettled(it, error) }
                ?: WaterSessionUiState.Error(error)
        }
    }
    private suspend fun boundedReply(request: suspend () -> WaterReply): WaterReply = try {
        withTimeoutOrNull(15_000L) { request() } ?: WaterReply.Unconfirmed(DomainError.Timeout)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        WaterReply.Unconfirmed(DomainError.NetworkUnavailable)
    }
    private suspend fun command(next: WaterSessionSnapshot, request: suspend () -> WaterReply) {
        accept(next, boundedReply(request))
        if (screen.value is WaterSessionUiState.ReconcilingUnsettled) reconcile(next)
    }
    private suspend fun reconcile(active: WaterSessionSnapshot) {
        val pending = active.copy(phase = WaterPhase.RECONCILING)
        save(pending)
        screen.value = WaterSessionUiState.ReconcilingUnsettled(pending, null)
        accept(pending, boundedReply { gateway.lookup(pending) })
    }
    private fun accept(pending: WaterSessionSnapshot, reply: WaterReply) {
        val next = when (reply) {
            is WaterReply.Dispensing -> if (reply.orderId == pending.orderId && reply.deviceId == pending.deviceId &&
                reply.chargeFen >= 0 && reply.elapsedSeconds >= 0) pending.copy(
                    phase = if (pending.stopTrigger == WaterStopTrigger.APP_BUTTON) WaterPhase.STOPPING else WaterPhase.DISPENSING,
                    elapsedSeconds = reply.elapsedSeconds, chargeFen = reply.chargeFen) else null
            is WaterReply.Settled -> if (reply.orderId == pending.orderId && reply.deviceId == pending.deviceId &&
                reply.chargeFen >= 0 && reply.elapsedSeconds >= 0) pending.copy(phase = WaterPhase.SETTLED,
                    stopTrigger = reply.trigger, elapsedSeconds = reply.elapsedSeconds, chargeFen = reply.chargeFen) else null
            is WaterReply.Unconfirmed -> null
        }
        if (next == null) {
            val unresolved = pending.copy(phase = WaterPhase.RECONCILING)
            save(unresolved)
            val failure = reply as? WaterReply.Unconfirmed
            val reason = failure?.reason ?: when {
                failure == null || failure.error is DomainError.ParseFailure -> WaterRecoveryReason.FIELD_MISMATCH
                failure.error == DomainError.Timeout || failure.error == DomainError.NetworkUnavailable -> WaterRecoveryReason.QUERY_FAILED
                else -> null
            }
            diagnostics?.record("QuzhiWater", "pending_${reason?.name?.lowercase() ?: "unconfirmed"}", DiagnosticLogLevel.WARN)
            screen.value = WaterSessionUiState.ReconcilingUnsettled(
                unresolved, failure?.error ?: DomainError.ParseFailure("回执与当前订单不匹配"),
                reason, failure?.canBindOrder == true, failure?.canArchive == true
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
