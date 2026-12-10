package com.ujsbox.feature.quzhi

import com.ujsbox.core.ble.*
import com.ujsbox.core.common.*
import com.ujsbox.core.storage.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlin.uuid.Uuid

/** One controller per app container. View recreation does not cancel an in-flight order. */
class WaterSessionController(
    private val cache: NamespacedCacheStore, private val entry: QuzhiModuleEntry,
    private val ble: BleClient, private val gateway: WaterGateway, private val scope: CoroutineScope
) {
    private val lock = Mutex()
    private var session: WaterSessionSnapshot? = null
    private var restored = false
    private val screen = MutableStateFlow<WaterSessionUiState>(WaterSessionUiState.Loading)
    internal val state = screen.asStateFlow()
    init { scope.launch { perform(WaterSessionUiEvent.Reconcile) } }

    internal fun dispatch(event: WaterSessionUiEvent) { scope.launch { perform(event) } }
    private fun save(next: WaterSessionSnapshot) {
        cache.write(StorageNamespace.QUZHI, "water-session", Json.encodeToString(next))
        session = next
    }
    private suspend fun perform(event: WaterSessionUiEvent) = lock.withLock {
        try {
            if (!restored) {
                session = cache.read(StorageNamespace.QUZHI, "water-session")?.let { Json.decodeFromString<WaterSessionSnapshot>(it) }
                restored = true
            }
            val previous = session
            val active = previous?.takeUnless { it.phase == WaterPhase.SETTLED }
            when (event) {
                is WaterSessionUiEvent.Start -> {
                    if (active != null || entry.availability.value != ModuleAvailability.Active || event.deviceId.isBlank()) return@withLock
                    val next = WaterSessionSnapshot(Uuid.random().toString(), event.deviceId, WaterChannel.CLOUD_4G,
                        WaterPhase.STARTING, WaterStopTrigger.UNKNOWN, 0, 0)
                    save(next)
                    screen.value = WaterSessionUiState.Starting(next)
                    command(next) { gateway.start(next) }
                }
                WaterSessionUiEvent.Stop -> if (active != null && active.phase != WaterPhase.STOPPING) {
                    val next = active.copy(phase = WaterPhase.STOPPING, stopTrigger = WaterStopTrigger.APP_BUTTON)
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
                    else reconcile(active.copy(channel = WaterChannel.BLE_FALLBACK))
                }
                WaterSessionUiEvent.SyncDeviceStop, WaterSessionUiEvent.Reconcile -> when {
                    active != null -> reconcile(active)
                    previous != null -> screen.value = WaterSessionUiState.Settled(previous)
                    else -> screen.value = WaterSessionUiState.Idle(emptyList())
                }
                is WaterSessionUiEvent.DebugSetState -> Unit // Preview state is owned by the view model.
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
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
            screen.value = WaterSessionUiState.ReconcilingUnsettled(unresolved,
                (reply as? WaterReply.Unconfirmed)?.error ?: DomainError.ParseFailure("回执与当前订单不匹配"))
        } else {
            save(next)
            screen.value = when (next.phase) {
                WaterPhase.SETTLED -> WaterSessionUiState.Settled(next)
                WaterPhase.STOPPING -> WaterSessionUiState.StoppingConfirming(next)
                else -> WaterSessionUiState.Dispensing(next)
            }
        }
    }
}
