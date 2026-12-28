package com.ujsbox.feature.parcel

import com.ujsbox.core.common.MaintenanceNotice
import com.ujsbox.core.common.ModuleAvailability
import com.ujsbox.core.common.ModuleId
import com.ujsbox.core.common.RemoteConfigStore
import com.ujsbox.feature.parcel.ParcelUiEvent.CompleteLogoutOfficialSession
import com.ujsbox.feature.parcel.ParcelUiEvent.RequestLogoutOfficialSession
import com.ujsbox.feature.parcel.ParcelUiEvent.SyncOfficialParcels
import com.ujsbox.feature.parcel.ParcelUiEvent.SyncOfficialSessionCookies
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ParcelSessionConcurrencyTest {
    private val config = RemoteConfigStore()
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val data = mutableMapOf<String, String>()
    private var cancelWrite = false
    private val repository = ParcelRepository(data::get) { key, value ->
        if (cancelWrite) throw CancellationException("cancel write")
        data[key] = value
    }
    private val authorize = SyncOfficialSessionCookies(listOf(ParcelSessionCookie("unb", "test", ".taobao.com")))

    private open class Gateway : ParcelNativeGateway by NoOpParcelNativeGateway {
        override suspend fun fetchPendingParcels(): ParcelMtopResult<List<OfficialParcelItem>> =
            ParcelMtopResult.Success(emptyList())
    }

    private fun model(gateway: ParcelNativeGateway) =
        ParcelViewModel(ParcelModuleEntry(config), repository, gateway, { 1_800_000_000_000L }, scope)

    private val ParcelViewModel.content get() = assertIs<ParcelUiState.Content>(state.value)

    private fun ParcelViewModel.logout() {
        onEvent(RequestLogoutOfficialSession)
        onEvent(CompleteLogoutOfficialSession(content.logoutRequestToken, true))
    }

    @AfterTest fun cleanup() = scope.cancel()

    private fun startRefresh(gateway: ParcelNativeGateway): ParcelViewModel {
        val vm = model(gateway)
        listOf("JD00000001", "JD00000002").forEachIndexed { index, number ->
            repository.upsertFromWaybillSearch(WaybillSearchResult(number, "京东", "原始"), index.toLong())
        }
        vm.onEvent(SyncOfficialParcels)
        return vm
    }

    private class LateWaybillGateway : Gateway() {
        val release = CompletableDeferred<Unit>()
        val requests = mutableListOf<String>()
        lateinit var refresh: Job
        var syncCount = 0
        override suspend fun fetchPendingParcels(): ParcelMtopResult<List<OfficialParcelItem>> {
            syncCount++
            return if (syncCount == 1) super.fetchPendingParcels() else ParcelMtopResult.SessionExpired("expired")
        }

        override suspend fun searchWaybill(waybillNo: String): ParcelMtopResult<WaybillSearchResult?> {
            requests += waybillNo
            refresh = currentCoroutineContext().job
            // Simulate a transport that completes successfully after cancellation.
            withContext(NonCancellable) { release.await() }
            return ParcelMtopResult.Success(WaybillSearchResult(waybillNo, "京东", "过期结果"))
        }
    }

    private fun assertRefreshCancelled(interrupt: (ParcelViewModel) -> Unit) {
        val gateway = LateWaybillGateway()
        val vm = startRefresh(gateway)
        assertEquals(1, gateway.requests.size)
        val original = repository.snapshot.value!!.records
        try {
            interrupt(vm)
            assertTrue(gateway.refresh.isCancelled)
        } finally {
            gateway.release.complete(Unit)
        }
        assertTrue(gateway.refresh.isCompleted)
        assertEquals(1, gateway.requests.size)
        assertEquals(original, repository.snapshot.value!!.records)
    }

    @Test fun logoutRejectsLateWaybillsEvenAfterWebLogoutCompletes() =
        assertRefreshCancelled { it.logout() }

    @Test fun nextSyncCancelsRefreshEvenWhenNewSyncCannotStartAnotherRefresh() =
        assertRefreshCancelled { it.onEvent(SyncOfficialParcels) }

    @Test fun maintenanceCancelsRefresh() = assertRefreshCancelled {
        val maintenance = ModuleAvailability.Maintenance(MaintenanceNotice("暂停", "", null))
        config.setModuleAvailabilityOverride(ModuleId.PARCEL, maintenance)
        assertIs<ParcelUiState.Maintenance>(it.state.value)
    }

    @Test fun cancellationThrownByWaybillSearchStopsTheBatch() {
        val calls = mutableListOf<Job>()
        startRefresh(object : Gateway() {
            override suspend fun searchWaybill(waybillNo: String): Nothing {
                calls += currentCoroutineContext().job
                throw CancellationException("cancel search")
            }
        })
        assertTrue(calls.single().isCancelled)
    }

    @Test fun ordinaryWaybillFailureStillAllowsTheNextUpdate() {
        var calls = 0
        val vm = startRefresh(object : Gateway() {
            override suspend fun searchWaybill(waybillNo: String): ParcelMtopResult<WaybillSearchResult?> {
                if (++calls == 1) error("unavailable")
                return ParcelMtopResult.Success(WaybillSearchResult(waybillNo, "京东", "已更新"))
            }
        })
        assertEquals(2, calls)
        assertEquals(1, vm.content.inTransitParcels.count { it.transitStatusLabel == "已更新" })
    }

    @Test fun cancellationThrownWhileWritingWaybillStopsTheBatch() {
        val calls = mutableListOf<Job>()
        val vm = startRefresh(object : Gateway() {
            override suspend fun searchWaybill(waybillNo: String): ParcelMtopResult<WaybillSearchResult?> {
                calls += currentCoroutineContext().job
                cancelWrite = true
                return ParcelMtopResult.Success(WaybillSearchResult(waybillNo, "京东", "已更新"))
            }
        })
        assertTrue(calls.single().isCancelled)
        assertTrue(vm.content.inTransitParcels.all { it.transitStatusLabel == "原始" })
    }

    @Test fun immediateWebCallbackCannotImportBeforeClearIsScheduled() {
        val order = mutableListOf<String>()
        val vm = model(object : Gateway() {
            override suspend fun clearSession() {
                order += "clear"
            }

            override suspend fun importSessionCookies(cookies: List<ParcelSessionCookie>): Boolean {
                order += "import"
                return true
            }
        })
        scope.launch {
            vm.state.first { it is ParcelUiState.Content && it.isLoggingOutOfficialSession }
            vm.onEvent(CompleteLogoutOfficialSession(vm.content.logoutRequestToken, true))
            vm.onEvent(authorize)
        }
        vm.onEvent(RequestLogoutOfficialSession)
        assertEquals(listOf("clear", "import"), order)
        assertTrue(vm.content.hasNativeSession)
    }

    @Test fun clearFailureSurvivesWebCompletionWithoutLeakingExceptionDetails() {
        val vm = model(object : Gateway() {
            override suspend fun clearSession() = error("private failure")
        })
        vm.logout()
        assertEquals("本地登录会话清理失败，请重试", vm.content.inlineError)
        assertNull(vm.content.inlineNotice)
    }

    @Test fun confirmationWaitsForNativeClearAndRejectsLateFailure() {
        for (succeeds in listOf(true, false)) {
            val release = CompletableDeferred<Unit>()
            val vm = model(object : Gateway() {
                override suspend fun clearSession() {
                    release.await()
                    check(succeeds) { "private failure" }
                }
            })
            vm.logout()
            val token = vm.content.logoutRequestToken
            var confirmed: Boolean? = null
            scope.launch { confirmed = vm.confirmOfficialLogout(token) }
            assertNull(confirmed)
            release.complete(Unit)
            assertEquals(succeeds, confirmed)
        }
    }

    @Test fun confirmationRequiresMatchingSuccessfulWebCompletion() {
        val vm = model(object : Gateway() {})
        vm.onEvent(RequestLogoutOfficialSession)
        val first = vm.content.logoutRequestToken
        val results = mutableListOf<Boolean>()
        fun confirm(token: Long) {
            scope.launch { results += vm.confirmOfficialLogout(token) }
        }
        confirm(first)
        vm.onEvent(CompleteLogoutOfficialSession(first, false))
        confirm(first)
        vm.logout()
        confirm(first)
        confirm(vm.content.logoutRequestToken)
        assertEquals(listOf(false, false, false, true), results)
    }

    @Test fun reauthorizationWaitsForNativeClearAfterWebLogoutCompletes() {
        val release = CompletableDeferred<Unit>()
        val order = mutableListOf<String>()
        var session = "old"
        val vm = model(object : Gateway() {
            override suspend fun clearSession() {
                order += "clearing"
                release.await()
                session = ""
                order += "cleared"
            }

            override suspend fun importSessionCookies(cookies: List<ParcelSessionCookie>): Boolean {
                order += "import"
                session = "new"
                return true
            }
        })
        vm.logout()
        var confirmed: Boolean? = null
        val token = vm.content.logoutRequestToken
        scope.launch { confirmed = vm.confirmOfficialLogout(token) }
        assertNull(confirmed)
        vm.onEvent(authorize)
        assertEquals(listOf("clearing"), order)
        assertFalse(vm.content.hasNativeSession)
        release.complete(Unit)
        assertEquals(false, confirmed)
        assertEquals(listOf("clearing", "cleared", "import"), order)
        assertEquals("new", session)
        assertTrue(vm.content.hasNativeSession)
    }

    @Test fun bootstrapSerializesWithImport() {
        val release = CompletableDeferred<Unit>()
        val order = mutableListOf<String>()
        val vm = model(object : Gateway() {
            override suspend fun hasSession(): Boolean {
                order += "checking"
                release.await()
                order += "checked"
                return false
            }

            override suspend fun importSessionCookies(cookies: List<ParcelSessionCookie>): Boolean {
                order += "import"
                return true
            }
        })
        vm.onEvent(authorize)
        assertEquals(listOf("checking"), order)
        release.complete(Unit)
        assertEquals(listOf("checking", "checked", "import"), order)
        assertTrue(vm.content.hasNativeSession)
    }

    @Test fun cancelledBootstrapCannotPublishAndMustReleaseLockBeforeClear() {
        val release = CompletableDeferred<Unit>()
        val order = mutableListOf<String>()
        val vm = model(object : Gateway() {
            override suspend fun hasSession(): Boolean {
                order += "checking"
                withContext(NonCancellable) { release.await() }
                order += "checked"
                return true
            }

            override suspend fun clearSession() {
                order += "clear"
            }
        })
        try {
            vm.logout()
            assertEquals(listOf("checking"), order)
        } finally {
            release.complete(Unit)
        }
        assertEquals(listOf("checking", "checked", "clear"), order)
        assertFalse(vm.content.hasNativeSession)
        assertEquals(ParcelOfficialSyncPhase.IDLE, vm.content.officialSyncPhase)
    }

    @Test fun sessionOperationsPropagateGatewayCancellationWithoutPublishingFallbacks() {
        val jobs = mutableListOf<Job>()
        val vm = model(object : Gateway() {
            private suspend fun cancelled(): Nothing {
                jobs += currentCoroutineContext().job
                throw CancellationException("cancel session operation")
            }

            override suspend fun hasSession(): Boolean = cancelled()
            override suspend fun clearSession(): Unit = cancelled()
            override suspend fun importSessionCookies(cookies: List<ParcelSessionCookie>): Boolean = cancelled()
        })
        assertNull(vm.content.nativeIdentityMessage)
        vm.logout()
        vm.onEvent(authorize)
        assertEquals(3, jobs.size)
        assertTrue(jobs.all { it.isCancelled })
        assertFalse(vm.content.hasNativeSession)
        assertNull(vm.content.inlineError)
    }
}
