package com.ujsbox.feature.quzhi

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.ujsbox.core.ble.BleClient
import com.ujsbox.core.ble.BleState
import com.ujsbox.core.ble.StubBleClient
import com.ujsbox.core.common.DomainError
import com.ujsbox.core.common.RemoteConfigStore
import com.ujsbox.core.storage.NamespacedCacheStore
import com.ujsbox.core.storage.db.UjsBoxCache
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.json.Json
import kotlin.test.*

private fun WaterSessionSnapshot.running(seconds: Long = 0, fen: Long = 0) =
    WaterReply.Dispensing(orderId, deviceId, seconds, fen)

private fun WaterSessionSnapshot.receipt() = WaterReply.Settled(orderId, deviceId, 37, 12,
    if (stopTrigger == WaterStopTrigger.APP_BUTTON) stopTrigger else WaterStopTrigger.DEVICE_PHYSICAL_BUTTON)

private fun pending(reason: WaterRecoveryReason) =
    WaterReply.Unconfirmed(DomainError.Unknown(reason.message), reason)

private fun rateLimited() =
    WaterReply.Unconfirmed(DomainError.HttpFailure(429, "请求过于频繁"), WaterRecoveryReason.QUERY_FAILED)

private class PollFixture(private val ble: BleClient) : WaterGateway {
    private val cache = NamespacedCacheStore(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also {
        UjsBoxCache.Schema.create(it)
    })
    private val ticks = Channel<Unit>()
    private var nextDelay = 0L
    private var uncaught: Throwable? = null
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined + CoroutineExceptionHandler { _, e -> uncaught = e })
    var starts = 0
    var stops = 0
    var lookups = 0
    var onStop: (WaterSessionSnapshot) -> WaterReply = { it.running() }
    var onLookup: suspend (WaterSessionSnapshot) -> WaterReply = { it.receipt() }
    private fun createController() = WaterSessionController(cache, QuzhiModuleEntry(RemoteConfigStore()),
        ble, this, scope).also { controller ->
        controller.pollDelay = { ms ->
            nextDelay = ms
            ticks.receive()
        }
    }

    val controller = createController()
    val state get() = controller.state.value
    val saved get() = Json.decodeFromString<WaterSessionSnapshot>(cache.read(quzhi, "water-session")!!)
    fun event(event: WaterSessionUiEvent) = controller.dispatch(event)

    override suspend fun start(session: WaterSessionSnapshot): WaterReply {
        starts++
        assertEquals(session, saved)
        return session.running()
    }

    override suspend fun stop(session: WaterSessionSnapshot): WaterReply {
        stops++
        assertEquals(WaterPhase.STOPPING, session.phase)
        assertEquals(session, saved)
        return onStop(session)
    }

    override suspend fun lookup(session: WaterSessionSnapshot): WaterReply {
        lookups++
        if (session.phase == WaterPhase.DISPENSING) {
            assertEquals(WaterPhase.DISPENSING, saved.phase)
            assertEquals(session.orderId, saved.orderId)
        } else {
            assertEquals(WaterPhase.RECONCILING, session.phase)
            assertEquals(session, saved)
        }
        return onLookup(session)
    }

    fun tick(ms: Long = 2_000L) {
        assertEquals(ms, nextDelay)
        assertTrue(ticks.trySend(Unit).isSuccess, "No pending poll")
        uncaught?.let { throw it }
    }

    fun stoppedPolling() {
        assertFalse(ticks.trySend(Unit).isSuccess, "Unexpected additional poll")
        assertTrue(scope.coroutineContext.job.children.none())
    }

    fun restore() = createController().state.value

    fun close() {
        scope.cancel()
        cache.close()
        uncaught?.let { throw it }
    }
}

private fun pollingTest(ble: BleClient = StubBleClient(BleState.BluetoothDisabled), block: PollFixture.() -> Unit) {
    val fixture = PollFixture(ble)
    try {
        fixture.event(WaterSessionUiEvent.Start("fixture-device"))
        assertIs<WaterSessionUiState.Dispensing>(fixture.state)
        fixture.block()
        assertEquals(1, fixture.starts)
    } finally {
        fixture.close()
    }
}

private class PendingPermission : BleClient by StubBleClient(BleState.Unsupported) {
    val answer = CompletableDeferred<BleState>()
    var checks = 0
    override suspend fun refreshState(): BleState {
        checks++
        return answer.await()
    }
}

class WaterPollingTest {
    @Test fun appStopWaitsForFinalBillWithoutRepeatingClose() = pollingTest {
        onLookup = { if (lookups == 1) pending(WaterRecoveryReason.WAITING_BILL) else it.receipt() }
        event(WaterSessionUiEvent.Stop)
        assertIs<WaterSessionUiState.StoppingConfirming>(state)
        tick()
        val waiting = assertIs<WaterSessionUiState.ReconcilingUnsettled>(state)
        assertTrue(waiting.isAutoReconciling)
        assertEquals(WaterRecoveryReason.WAITING_BILL, waiting.reason)
        assertEquals(waiting.session, saved)
        tick()
        val result = assertIs<WaterSessionUiState.Settled>(state).session
        assertEquals(WaterStopTrigger.APP_BUTTON, result.stopTrigger)
        assertEquals(12, result.chargeFen)
        assertEquals(37, result.elapsedSeconds)
        assertEquals(result, saved)
        assertEquals(1, stops)
        assertEquals(2, lookups)
        stoppedPolling()
    }

    @Test fun immediateReceiptNeedsNoFurtherLookup() = pollingTest {
        onStop = { it.receipt() }
        event(WaterSessionUiEvent.Stop)
        assertIs<WaterSessionUiState.Settled>(state)
        assertEquals(0, lookups)
        assertEquals(1, stops)
        stoppedPolling()
    }

    @Test fun stopTimeoutChecksImmediatelyThenRetriesTransientErrors() = pollingTest {
        onStop = { WaterReply.Unconfirmed(DomainError.Timeout) }
        onLookup = { if (lookups == 1) WaterReply.Unconfirmed(DomainError.NetworkUnavailable) else it.receipt() }
        event(WaterSessionUiEvent.Stop)
        assertEquals(1, lookups)
        assertTrue(assertIs<WaterSessionUiState.ReconcilingUnsettled>(state).isAutoReconciling)
        tick()
        assertIs<WaterSessionUiState.Settled>(state)
        assertEquals(1, stops)
        stoppedPolling()
    }

    @Test fun physicalStopDetectsDelayedBillAndUsesAuthoritativeValues() {
        for (reason in listOf(WaterRecoveryReason.BILL_NOT_FOUND, WaterRecoveryReason.WAITING_BILL)) pollingTest {
            onLookup = { if (lookups == 1) pending(reason) else it.receipt() }
            tick(3_000)
            val waiting = assertIs<WaterSessionUiState.ReconcilingUnsettled>(state)
            assertTrue(waiting.isAutoReconciling)
            assertEquals(reason, waiting.reason)
            assertEquals(WaterStopTrigger.DEVICE_PHYSICAL_BUTTON, saved.stopTrigger)
            tick()
            val result = assertIs<WaterSessionUiState.Settled>(state).session
            assertEquals(WaterStopTrigger.DEVICE_PHYSICAL_BUTTON, result.stopTrigger)
            assertEquals(37, result.elapsedSeconds)
            assertEquals(12, result.chargeFen)
            assertEquals(0, stops)
            stoppedPolling()
        }
    }

    @Test fun transientLiveFailuresKeepStopAvailableUntilNextReadingAndPhysicalReceipt() = pollingTest {
        val initial = state
        onLookup = { when (lookups) {
            1 -> WaterReply.Unconfirmed(DomainError.NetworkUnavailable)
            2 -> WaterReply.Unconfirmed(DomainError.Timeout)
            3 -> pending(WaterRecoveryReason.QUERY_FAILED)
            4 -> it.running(24, 6)
            else -> it.receipt()
        } }
        repeat(3) {
            tick(3_000)
            assertEquals(initial, state)
            assertEquals(WaterPhase.DISPENSING, saved.phase)
        }
        tick(3_000)
        val updated = assertIs<WaterSessionUiState.Dispensing>(state).session
        assertEquals(24, updated.elapsedSeconds)
        assertEquals(6, updated.chargeFen)
        tick(3_000)
        assertEquals(WaterStopTrigger.DEVICE_PHYSICAL_BUTTON, assertIs<WaterSessionUiState.Settled>(state).session.stopTrigger)
        assertEquals(0, stops)
        stoppedPolling()
    }

    @Test fun liveRateLimitBacksOffWithoutLosingStopOrChangingTheSavedOrder() = pollingTest {
        val initial = assertIs<WaterSessionUiState.Dispensing>(state)
        onLookup = { rateLimited() }
        for (interval in listOf(3_000L, 6_000L, 12_000L, 24_000L, 24_000L)) {
            tick(interval)
            assertEquals(initial, state)
            assertEquals(initial.session, saved)
        }
        event(WaterSessionUiEvent.Stop)
        assertEquals(1, stops)
        assertIs<WaterSessionUiState.StoppingConfirming>(state)
        onLookup = { it.receipt() }
        tick()
        val settled = assertIs<WaterSessionUiState.Settled>(state).session
        assertEquals(initial.session.orderId, settled.orderId)
        assertEquals(WaterStopTrigger.APP_BUTTON, settled.stopTrigger)
        assertEquals(1, stops)
        stoppedPolling()
    }

    @Test fun stopQueuedDuringRateLimitedLiveLookupWinsOverLateResponse() = pollingTest {
        onLookup = {
            event(WaterSessionUiEvent.Stop)
            rateLimited()
        }
        tick(3_000)
        assertEquals(1, stops)
        assertEquals(WaterPhase.STOPPING, saved.phase)
        onLookup = { it.receipt() }
        tick()
        assertIs<WaterSessionUiState.Settled>(state)
        stoppedPolling()
    }

    @Test fun rateLimitedStopAndSettlementWaitBeforeRetryingAndResetAfterSuccess() = pollingTest {
        onStop = { rateLimited() }
        onLookup = { when (lookups) {
            1 -> rateLimited()
            2 -> pending(WaterRecoveryReason.WAITING_BILL)
            else -> it.receipt()
        } }
        event(WaterSessionUiEvent.Stop)
        assertEquals(0, lookups)
        assertTrue(assertIs<WaterSessionUiState.ReconcilingUnsettled>(state).isAutoReconciling)
        tick(6_000)
        assertTrue(assertIs<WaterSessionUiState.ReconcilingUnsettled>(state).isAutoReconciling)
        assertEquals(WaterPhase.RECONCILING, saved.phase)
        tick(12_000)
        tick(2_000)
        assertIs<WaterSessionUiState.Settled>(state)
        assertEquals(1, stops)
        assertEquals(3, lookups)
        stoppedPolling()
    }

    @Test fun explicitPhysicalSyncKeepsPollingThroughThirtySecondZeroWindow() = pollingTest {
        onLookup = { if (lookups <= 15) pending(WaterRecoveryReason.ZERO_PENDING) else it.receipt().copy(chargeFen = 0) }
        event(WaterSessionUiEvent.SyncDeviceStop)
        repeat(15) {
            val waiting = assertIs<WaterSessionUiState.ReconcilingUnsettled>(state)
            assertEquals(WaterRecoveryReason.ZERO_PENDING, waiting.reason)
            assertTrue(waiting.isAutoReconciling)
            tick()
        }
        assertEquals(0, assertIs<WaterSessionUiState.Settled>(state).session.chargeFen)
        assertEquals(0, stops)
        stoppedPolling()
    }

    @Test fun exhaustedBudgetPreservesDiagnosticAndAllowsManualRetry() = pollingTest {
        onStop = { pending(WaterRecoveryReason.WAITING_BILL) }
        onLookup = { pending(WaterRecoveryReason.WAITING_BILL) }
        event(WaterSessionUiEvent.Stop)
        val original = saved
        repeat(18) { tick() }
        val recovery = assertIs<WaterSessionUiState.ReconcilingUnsettled>(state)
        assertFalse(recovery.isAutoReconciling)
        assertEquals(WaterRecoveryReason.WAITING_BILL, recovery.reason)
        assertEquals(original, saved)
        stoppedPolling()
        onLookup = { it.receipt() }
        event(WaterSessionUiEvent.Reconcile)
        assertEquals(original.orderId, assertIs<WaterSessionUiState.Settled>(state).session.orderId)
        assertEquals(1, stops)
        stoppedPolling()
    }

    @Test fun persistentRunningAfterStopBecomesManualRecovery() = pollingTest {
        onLookup = { it.running() }
        event(WaterSessionUiEvent.Stop)
        repeat(18) { tick() }
        val recovery = assertIs<WaterSessionUiState.ReconcilingUnsettled>(state)
        assertFalse(recovery.isAutoReconciling)
        assertEquals(DomainError.Timeout, recovery.error)
        assertEquals(WaterPhase.RECONCILING, saved.phase)
        assertEquals(1, stops)
        stoppedPolling()
    }

    @Test fun hardStopFailuresAndRestoreNeverStartRetries() {
        val failures = listOf(
            pending(WaterRecoveryReason.FIELD_MISMATCH),
            pending(WaterRecoveryReason.AMBIGUOUS),
            pending(WaterRecoveryReason.MISSING_BINDING),
            pending(WaterRecoveryReason.ACTIVE_ORDER),
            pending(WaterRecoveryReason.BILL_NOT_FOUND),
            WaterReply.Unconfirmed(DomainError.AuthExpired("expired"), WaterRecoveryReason.QUERY_FAILED),
        )
        for (failure in failures) pollingTest {
            onStop = { failure }
            event(WaterSessionUiEvent.Stop)
            val recovery = assertIs<WaterSessionUiState.ReconcilingUnsettled>(state)
            assertFalse(recovery.isAutoReconciling)
            assertEquals(failure.error, recovery.error)
            assertEquals(failure.reason, recovery.reason)
            assertEquals(0, lookups)
            stoppedPolling()
            onLookup = { failure }
            assertEquals(recovery, restore())
            assertEquals(1, lookups)
            stoppedPolling()
        }
    }

    @Test fun hardFailureDuringRetriesPreservesManualActions() = pollingTest {
        onLookup = { WaterReply.Unconfirmed(DomainError.Unknown("ambiguous"), WaterRecoveryReason.AMBIGUOUS,
            canBindOrder = true, canArchive = true) }
        event(WaterSessionUiEvent.Stop)
        tick()
        val recovery = assertIs<WaterSessionUiState.ReconcilingUnsettled>(state)
        assertFalse(recovery.isAutoReconciling)
        assertTrue(recovery.canBindOrder && recovery.canArchive)
        assertFalse(recovery.archiveConfirmationRequested)
        assertEquals(1, lookups)
        stoppedPolling()
    }

    @Test fun stopCancelsAnInFlightLiveLookupAndIgnoresLateReply() = pollingTest {
        var cancelled = false
        onLookup = {
            try { awaitCancellation() } catch (_: CancellationException) {
                cancelled = true
                it.receipt()
            }
        }
        tick(3_000)
        event(WaterSessionUiEvent.Stop)
        assertTrue(cancelled)
        assertIs<WaterSessionUiState.StoppingConfirming>(state)
        assertEquals(1, stops)
        onLookup = { it.receipt() }
        tick()
        assertEquals(WaterStopTrigger.APP_BUTTON, assertIs<WaterSessionUiState.Settled>(state).session.stopTrigger)
        stoppedPolling()
    }

    @Test fun duplicateStopNeverReplaysOrLeavesAnUnmonitoredSpinner() = pollingTest {
        event(WaterSessionUiEvent.Stop)
        event(WaterSessionUiEvent.Stop)
        val pending = assertIs<WaterSessionUiState.ReconcilingUnsettled>(state)
        assertFalse(pending.isAutoReconciling)
        assertEquals(WaterRecoveryReason.ACTIVE_ORDER, pending.reason)
        assertEquals(1, stops)
        assertEquals(0, lookups)
        stoppedPolling()
        event(WaterSessionUiEvent.Reconcile)
        assertIs<WaterSessionUiState.Settled>(state)
    }

    @Test fun pendingBleSwitchDoesNotBlockStopOrReplaceTheReceipt() {
        val permission = PendingPermission()
        pollingTest(permission) {
            assertEquals(0, permission.checks)
            event(WaterSessionUiEvent.SwitchToBleFallback)
            event(WaterSessionUiEvent.SwitchToBleFallback)
            assertEquals(1, permission.checks)
            onStop = { it.receipt() }
            event(WaterSessionUiEvent.Stop)
            val receipt = assertIs<WaterSessionUiState.Settled>(state).session
            assertEquals(1, stops)
            assertEquals(WaterChannel.CLOUD_4G, receipt.channel)
            permission.answer.complete(BleState.Ready)
            assertEquals(0, lookups)
            assertEquals(receipt, saved)
            assertEquals(receipt, assertIs<WaterSessionUiState.Settled>(state).session)
            stoppedPolling()
        }
    }

    @Test fun cloudPollingStillDetectsPhysicalStopDuringThePrompt() {
        val permission = PendingPermission()
        pollingTest(permission) {
            event(WaterSessionUiEvent.SwitchToBleFallback)
            tick(3_000)
            val receipt = assertIs<WaterSessionUiState.Settled>(state).session
            assertEquals(WaterStopTrigger.DEVICE_PHYSICAL_BUTTON, receipt.stopTrigger)
            stoppedPolling()
            permission.answer.complete(BleState.PermissionRequired)
            assertEquals(receipt, assertIs<WaterSessionUiState.Settled>(state).session)
            assertEquals(receipt, saved)
        }
    }

    @Test fun manualReconcileSupersedesFallbackWhileScanWaitsIndependently() {
        val permission = PendingPermission()
        pollingTest(permission) {
            event(WaterSessionUiEvent.ScanBleDevices)
            event(WaterSessionUiEvent.SwitchToBleFallback)
            assertEquals(2, permission.checks)
            event(WaterSessionUiEvent.Reconcile)
            val receipt = assertIs<WaterSessionUiState.Settled>(state).session
            permission.answer.complete(BleState.PermissionRequired)
            assertEquals(DomainError.BluetoothPermissionDenied, assertIs<QuzhiAccountState.Error>(controller.accountState.value).error)
            assertEquals(receipt, assertIs<WaterSessionUiState.Settled>(state).session)
            assertEquals(1, lookups)
            stoppedPolling()
        }
    }

    @Test fun bleTimeoutKeepsOneRecoveryCheckWithoutPollingTheOutbox() = pollingTest(StubBleClient(BleState.Ready)) {
        onLookup = { if (lookups == 1) it.running() else pending(WaterRecoveryReason.WAITING_BILL) }
        event(WaterSessionUiEvent.SwitchToBleFallback)
        assertEquals(WaterChannel.BLE_FALLBACK, assertIs<WaterSessionUiState.Dispensing>(state).session.channel)
        stoppedPolling()
        onStop = { WaterReply.Unconfirmed(DomainError.Timeout) }
        event(WaterSessionUiEvent.Stop)
        assertEquals(1, stops)
        assertEquals(2, lookups)
        assertFalse(assertIs<WaterSessionUiState.ReconcilingUnsettled>(state).isAutoReconciling)
        assertEquals(WaterChannel.BLE_FALLBACK, saved.channel)
        stoppedPolling()
    }

    @Test fun explicitReconcileCancelsAutoReconciliation() = pollingTest {
        onStop = { pending(WaterRecoveryReason.WAITING_BILL) }
        event(WaterSessionUiEvent.Stop)
        event(WaterSessionUiEvent.Reconcile)
        assertIs<WaterSessionUiState.Settled>(state)
        assertEquals(1, lookups)
        assertEquals(1, stops)
        stoppedPolling()
    }

    @Test fun scopeCancellationPreservesTheRecoverySnapshot() = pollingTest {
        onStop = { pending(WaterRecoveryReason.ZERO_PENDING) }
        event(WaterSessionUiEvent.Stop)
        scope.cancel()
        stoppedPolling()
        assertEquals(WaterPhase.RECONCILING, saved.phase)
        assertEquals(0, lookups)
    }

    @Test fun bleSwitchCancelsPendingTicks() = pollingTest {
        event(WaterSessionUiEvent.Stop)
        event(WaterSessionUiEvent.SwitchToBleFallback)
        assertIs<WaterSessionUiState.BlePermissionNeeded>(state)
        stoppedPolling()
        event(WaterSessionUiEvent.Reconcile)
        assertIs<WaterSessionUiState.Settled>(state)
        assertEquals(1, lookups)
        assertEquals(1, stops)
        stoppedPolling()
    }
}
