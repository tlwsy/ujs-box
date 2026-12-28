package com.ujsbox.core.ble

import kotlinx.coroutines.*
import kotlin.test.*

class BleAuthorizationTest {
    private var authorization = BleAuthorization.NOT_DETERMINED
    private val monitor = BleAuthorizationMonitor { authorization }
    private var starts = 0
    private val manager by lazy { starts++ }
    private suspend fun inspect(timeout: Long = 2_000) = monitor.inspect("usage", timeout) { manager }

    @Test fun newPermissionPromptForgetsPriorReadyAndDisabledCallbacks() = runBlocking {
        authorization = BleAuthorization.ALLOWED
        monitor.didUpdateState(BleManagerState.POWERED_ON)
        assertEquals(BleState.Ready, inspect())
        authorization = BleAuthorization.NOT_DETERMINED
        assertEquals(BleState.PermissionRequired, inspect(0))
        val waiting = async(start = CoroutineStart.UNDISPATCHED) { inspect() }
        monitor.didUpdateState(BleManagerState.POWERED_OFF)
        assertTrue(waiting.isActive)
        authorization = BleAuthorization.ALLOWED
        monitor.didUpdateState(BleManagerState.POWERED_OFF)
        assertEquals(BleState.BluetoothDisabled, waiting.await())
        authorization = BleAuthorization.RESTRICTED
        assertEquals(BleState.PermissionRequired, inspect())
    }

    @Test fun missingDescriptionAndExplicitRefusalsNeverAccessTheManager() = runBlocking {
        for (description in listOf(null, "", "  ")) {
            val guarded = BleAuthorizationMonitor { error("Read authorization without a usage description") }
            assertEquals(BleState.PermissionRequired, guarded.inspect(description) { error("Initialized Bluetooth") })
        }
        for (refusal in listOf(BleAuthorization.DENIED, BleAuthorization.RESTRICTED)) {
            authorization = refusal
            assertEquals(BleState.PermissionRequired, inspect())
        }
        assertEquals(0, starts)
    }

    @Test fun firstPromptSharesOneManagerAndWaitsForASettledCallback() = runBlocking {
        assertEquals(0, starts)
        val first = async(start = CoroutineStart.UNDISPATCHED) { inspect() }
        val second = async(start = CoroutineStart.UNDISPATCHED) { inspect() }
        val cancelled = async(start = CoroutineStart.UNDISPATCHED) { inspect() }
        assertEquals(1, starts)
        assertTrue(first.isActive && second.isActive)
        cancelled.cancelAndJoin()
        monitor.didUpdateState(BleManagerState.UNAUTHORIZED)
        yield()
        assertTrue(first.isActive && second.isActive)
        authorization = BleAuthorization.ALLOWED
        monitor.didUpdateState(BleManagerState.UNKNOWN)
        yield()
        assertTrue(first.isActive && second.isActive)
        monitor.didUpdateState(BleManagerState.POWERED_ON)
        assertEquals(BleState.Ready, first.await())
        assertEquals(BleState.Ready, second.await())
        assertTrue(cancelled.isCancelled)
    }

    @Test fun refusalWhilePromptIsOpenCompletesWaiter() = runBlocking {
        val result = async(start = CoroutineStart.UNDISPATCHED) { inspect() }
        authorization = BleAuthorization.DENIED
        monitor.didUpdateState(BleManagerState.UNAUTHORIZED)
        assertEquals(BleState.PermissionRequired, result.await())
    }

    @Test fun allowedInitializationAndSubsequentCallbacksMapEverySettledState() = runBlocking {
        authorization = BleAuthorization.ALLOWED
        val first = async(start = CoroutineStart.UNDISPATCHED) { inspect() }
        assertEquals(1, starts)
        assertTrue(first.isActive)
        monitor.didUpdateState(BleManagerState.POWERED_OFF)
        assertEquals(BleState.BluetoothDisabled, first.await())
        monitor.didUpdateState(BleManagerState.POWERED_ON)
        assertEquals(BleState.Ready, inspect())
        monitor.didUpdateState(BleManagerState.UNAUTHORIZED)
        assertEquals(BleState.PermissionRequired, inspect())
        monitor.didUpdateState(BleManagerState.UNSUPPORTED)
        assertEquals(BleState.Unsupported, inspect())
        assertEquals(1, starts)
    }

    @Test fun timedOutWaitersDoNotPreventRetryOrUseStaleReadiness() = runBlocking {
        assertEquals(BleState.PermissionRequired, inspect(timeout = 10))
        authorization = BleAuthorization.ALLOWED
        monitor.didUpdateState(BleManagerState.POWERED_ON)
        assertEquals(BleState.Ready, inspect())
        monitor.didUpdateState(BleManagerState.UNKNOWN)
        assertEquals(BleState.Unsupported, inspect(timeout = 10))
        monitor.didUpdateState(BleManagerState.POWERED_OFF)
        assertEquals(BleState.BluetoothDisabled, inspect())
    }

    @Test fun permissionResetCannotReuseAnEarlierPoweredOnCallback() = runBlocking {
        authorization = BleAuthorization.ALLOWED
        monitor.didUpdateState(BleManagerState.POWERED_ON)
        assertEquals(BleState.Ready, inspect())
        authorization = BleAuthorization.NOT_DETERMINED
        val result = async(start = CoroutineStart.UNDISPATCHED) { inspect() }
        assertTrue(result.isActive)
        authorization = BleAuthorization.ALLOWED
        monitor.didUpdateState(BleManagerState.POWERED_OFF)
        assertEquals(BleState.BluetoothDisabled, result.await())
    }
}
