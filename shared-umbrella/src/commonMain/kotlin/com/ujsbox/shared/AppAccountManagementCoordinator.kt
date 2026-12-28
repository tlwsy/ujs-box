package com.ujsbox.shared

import com.ujsbox.core.common.DiagnosticLogStore
import com.ujsbox.core.storage.*
import com.ujsbox.feature.card.CardRepository
import com.ujsbox.feature.feedback.FeedbackReplyMonitor
import com.ujsbox.feature.pangguai.PangguaiRepository
import com.ujsbox.feature.parcel.ParcelNativeGateway
import com.ujsbox.feature.parcel.ParcelRepository
import com.ujsbox.feature.quzhi.BathRepository
import com.ujsbox.feature.quzhi.WaterSessionController
import com.ujsbox.schoolauth.CampusAuthRepository
import com.ujsbox.schoolauth.CampusAuthUiState
import com.ujsbox.schoolauth.CampusFeatureCookies
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class AppAccountService { CAMPUS, CARD, QUZHI, BATH, PANGGUAI, PARCEL }

sealed interface AppSignOutResult {
    data object Success : AppSignOutResult
    data class BlockedByUnsettledWater(val orderId: String?, val message: String) : AppSignOutResult
    data class Failed(val message: String) : AppSignOutResult
}

sealed interface AppDataWipeResult {
    data class Success(val clearedNamespaces: List<StorageNamespace>) : AppDataWipeResult
    data class BlockedByUnsettledWater(val orderId: String?, val message: String) : AppDataWipeResult
    data class Failed(val message: String) : AppDataWipeResult
}

/** Serialize writes with terminal erasure, including late completions from feature view models. */
internal class ContainerSecureStorage(private val delegate: SecureStorage) : SecureStorage by delegate {
    private val writes = Mutex()
    private var retired = false
    override suspend fun write(namespace: StorageNamespace, key: String, value: String) = writes.withLock {
        check(!retired)
        delegate.write(namespace, key, value)
    }
    suspend fun retireAndClear() = writes.withLock {
        retired = true
        StorageNamespace.entries.forEach { delegate.clear(it) }
    }
}

class AppAccountManagementCoordinator internal constructor(
    private val water: WaterSessionController,
    private val campus: CampusAuthRepository,
    private val card: CardRepository,
    private val bath: BathRepository,
    private val laundry: PangguaiRepository,
    private val parcel: ParcelRepository,
    private val gateway: ParcelNativeGateway,
    private val cookies: List<CampusFeatureCookies>,
    private val cache: NamespacedCacheStore,
    private val secure: ContainerSecureStorage,
    private val config: RemoteConfigSyncCoordinator,
    private val updates: AppUpdateViewModel,
    private val feedback: FeedbackReplyMonitor,
    private val diagnostics: DiagnosticLogStore,
    private val scope: CoroutineScope,
) {
    private val lock = Mutex()
    private var readyForErasure = false
    fun hasUnsettledWaterSession(): Boolean = water.signOutBlock() != null

    private suspend fun signOutCampus() {
        campus.signOut()
        check(campus.authUiState.value is CampusAuthUiState.SignedOut)
        cookies.forEach { it.invalidate() }
        card.signOut()
    }

    suspend fun signOut(service: AppAccountService): AppSignOutResult = lock.withLock {
        try {
            when (service) {
                AppAccountService.CAMPUS -> signOutCampus()
                AppAccountService.CARD -> card.signOut()
                AppAccountService.QUZHI -> water.signOutIfIdle(retire = false)?.let {
                    return@withLock AppSignOutResult.BlockedByUnsettledWater(it.orderId, it.message)
                }
                AppAccountService.BATH -> bath.signOutLogistics(resetPreferences = false)
                AppAccountService.PANGGUAI -> laundry.signOut()
                AppAccountService.PARCEL -> {
                    gateway.clearSession()
                    parcel.signOutOfficial()
                }
            }
            AppSignOutResult.Success
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            AppSignOutResult.Failed("退出未完成，请重试。")
        }
    }

    private suspend fun prepareForWipe(): AppDataWipeResult.BlockedByUnsettledWater? {
        water.signOutIfIdle(retire = true)?.let {
            return AppDataWipeResult.BlockedByUnsettledWater(it.orderId, it.message)
        }
        // Stop background monitors without closing the driver owned by AppContainer.
        val jobs = scope.coroutineContext.job.children.toList()
        jobs.forEach { it.cancel() }
        jobs.joinAll()
        signOutCampus()
        bath.signOutLogistics(resetPreferences = true)
        laundry.signOut()
        gateway.clearSession()
        parcel.resetAfterWipe()
        feedback.resetAfterWipe()
        updates.retire()
        withContext(Dispatchers.Main.immediate) { config.retire() }
        return null
    }

    suspend fun wipeAllLocalData(): AppDataWipeResult = lock.withLock {
        withContext(NonCancellable) {
            try {
                if (!readyForErasure) {
                    prepareForWipe()?.let { return@withContext it }
                    readyForErasure = true
                }
                secure.retireAndClear()
                cache.retireAndClear()
                diagnostics.clear()
                AppDataWipeResult.Success(StorageNamespace.entries.toList())
            } catch (_: Exception) {
                AppDataWipeResult.Failed("本机数据未完全清除，请重试。")
            }
        }
    }
}
