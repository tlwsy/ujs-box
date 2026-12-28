package com.ujsbox.core.ble

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.toList
import kotlin.test.*

class BleClientTest {
    private val unavailable = listOf(BleState.PermissionRequired, BleState.BluetoothDisabled, BleState.Unsupported)

    @Test fun failedProbeDoesNotAttemptConnectionAndRetryCanRecover() = runBlocking {
        var calls = 0
        val client = KableBleClient {
            if (++calls == 1) error("probe failed")
            BleState.BluetoothDisabled
        }
        assertFailsWith<IllegalStateException> { client.connect("missing") }
        assertEquals(BleState.Unsupported, client.state.value)
        assertEquals(BleState.BluetoothDisabled, client.refreshState())
        assertEquals(2, calls)
    }

    @Test fun stubReportsItsConfiguredStateAndNeverInventsDevices() = runBlocking {
        for (initial in unavailable + BleState.Ready) {
            val client = StubBleClient(initial)
            assertEquals(initial, client.refreshState())
            assertEquals(initial, client.state.value)
            if (initial == BleState.Ready) assertTrue(client.scan().toList().isEmpty())
            else assertFailsWith<IllegalStateException> { client.scan().toList() }
            assertFailsWith<UnsupportedOperationException> { client.connect("unknown") }
        }
    }

    @Test fun kableRechecksBeforeScanningAndConnectingEvenAfterReady() = runBlocking {
        var status: BleState = BleState.Ready
        var checks = 0
        val client = KableBleClient { checks++; status }
        val scan = client.scan("fixture")
        assertEquals(0, checks)
        assertEquals(BleState.Unsupported, client.state.value)
        for (blocked in unavailable) {
            status = BleState.Ready
            assertEquals(BleState.Ready, client.refreshState())
            assertEquals(BleState.Ready, client.state.value)
            status = blocked
            assertFailsWith<IllegalStateException> { scan.toList() }
            assertEquals(blocked, client.state.value)
            assertFailsWith<IllegalStateException> { client.connect("unknown") }
            assertEquals(blocked, client.state.value)
        }
        assertEquals(3 * unavailable.size, checks)
        status = BleState.Ready
        assertFailsWith<IllegalArgumentException> { client.connect("unseen") }
        assertEquals(BleState.Ready, client.state.value)
    }

    @Test fun cancelledRefreshDoesNotPublishAResult() = runBlocking {
        val answer = CompletableDeferred<BleState>()
        val client = KableBleClient { answer.await() }
        val refresh = launch(start = CoroutineStart.UNDISPATCHED) { client.refreshState() }
        refresh.cancelAndJoin()
        answer.complete(BleState.Ready)
        assertEquals(BleState.Unsupported, client.state.value)
        assertEquals(BleState.Ready, client.refreshState())
    }
}
