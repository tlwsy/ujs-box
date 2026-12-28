package com.ujsbox.app.ui

import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import androidx.webkit.Profile
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal const val CAMPUS_AUTH_PROFILE_PREFIX = "ujs_campus_auth_"
internal const val CAMPUS_COOKIE_TIMEOUT_MS = 2_000L
private const val FALLBACK_WIPE_RETRY_DELAY_MS = 100L

internal val campusAuthCleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

internal enum class CampusAuthMultiProfileSupport {
    SUPPORTED,
    UNSUPPORTED,
    PROBE_FAILED,
}

internal sealed interface CampusAuthWebSessionAcquisition {
    data class Ready(val handle: CampusAuthWebSessionHandle) : CampusAuthWebSessionAcquisition
    data object Failed : CampusAuthWebSessionAcquisition
}

internal interface CampusAuthWebSessionHandle {
    val isIsolatedProfile: Boolean
    val cookieManager: CookieManager
    fun attach(webView: WebView): Boolean
    suspend fun clearState(): Boolean
    suspend fun cleanup(): Boolean
}

internal interface CampusAuthProfileRuntime {
    val name: String
    val cookieManager: CookieManager
    fun attach(webView: WebView): Boolean
    suspend fun clearCookies(): Boolean
    fun clearWebStorage(): Boolean
}

internal interface CampusAuthProfileStoreGateway {
    fun probeMultiProfileSupport(): CampusAuthMultiProfileSupport
    fun allProfileNames(): List<String>
    fun getOrCreateProfile(name: String): CampusAuthProfileRuntime?
    fun deleteProfile(name: String): Boolean
}

internal object AndroidXCampusAuthProfileStoreGateway : CampusAuthProfileStoreGateway {
    override fun probeMultiProfileSupport(): CampusAuthMultiProfileSupport =
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            CampusAuthMultiProfileSupport.SUPPORTED
        } else {
            CampusAuthMultiProfileSupport.UNSUPPORTED
        }

    override fun allProfileNames(): List<String> = ProfileStore.getInstance().allProfileNames

    override fun getOrCreateProfile(name: String): CampusAuthProfileRuntime {
        val profile = ProfileStore.getInstance().getOrCreateProfile(name)
        check(profile.name == name)
        val manager = checkNotNull(profile.cookieManager)
        val storage = checkNotNull(profile.webStorage)
        return AndroidCampusProfile(name, { manager }, { storage })
    }

    override fun deleteProfile(name: String): Boolean =
        ProfileStore.getInstance().deleteProfile(name)
}

// Only a confirmed UNSUPPORTED probe can construct the default profile.
internal class AndroidCampusProfile(
    override val name: String,
    private val manager: () -> CookieManager,
    private val storage: () -> WebStorage,
) : CampusAuthProfileRuntime {
    override val cookieManager: CookieManager get() = manager()

    override fun attach(webView: WebView): Boolean {
        if (name != Profile.DEFAULT_PROFILE_NAME) WebViewCompat.setProfile(webView, name)
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(webView, false)
        return true
    }

    override suspend fun clearCookies(): Boolean {
        val cookies = cookieManager
        cookies.setAcceptCookie(true)
        removeAllWebCookiesSuspending(cookies)
        cookies.flush()
        return true
    }

    override fun clearWebStorage(): Boolean {
        storage().deleteAllData()
        return true
    }
}

/** One pool per feature. Sweep exactly once, before loading the first live profile. */
internal class CampusWebProfilePool(
    private val prefix: String,
    private val gateway: CampusAuthProfileStoreGateway,
) {
    private val coldStartSwept = AtomicBoolean(false)

    private fun support() = runCatching { gateway.probeMultiProfileSupport() }
        .getOrDefault(CampusAuthMultiProfileSupport.PROBE_FAILED)

    fun sweepStaleProfiles(): Int =
        if (support() == CampusAuthMultiProfileSupport.SUPPORTED) sweepOnce() else 0

    suspend fun wipeOwnedProfiles(): Boolean = when (support()) {
        CampusAuthMultiProfileSupport.UNSUPPORTED -> true
        CampusAuthMultiProfileSupport.PROBE_FAILED -> false
        CampusAuthMultiProfileSupport.SUPPORTED -> {
            val names = runCatching { gateway.allProfileNames() }.getOrNull()
            if (names == null) {
                false
            } else {
                var allCleared = true
                for (name in names.filter { it.startsWith(prefix) }) {
                    if (!wipeSingleProfile(name)) allCleared = false
                }
                allCleared
            }
        }
    }

    private suspend fun wipeSingleProfile(name: String): Boolean = if (deleteProfile(name)) {
        true
    } else {
        val runtime = runCatching { gateway.getOrCreateProfile(name) }.getOrNull()
        if (runtime == null) {
            false
        } else {
            val cookiesOk = runCatching {
                withTimeoutOrNull(CAMPUS_COOKIE_TIMEOUT_MS) { runtime.clearCookies() } == true
            }.getOrDefault(false)
            val storageOk = runCatching { runtime.clearWebStorage() }.getOrDefault(false)
            deleteProfile(name)
            cookiesOk && storageOk
        }
    }

    private fun sweepOnce(): Int {
        if (!coldStartSwept.compareAndSet(false, true)) return 0
        val names = runCatching { gateway.allProfileNames() }.getOrDefault(emptyList())
        return names.count { name -> name.startsWith(prefix) && deleteProfile(name) }
    }

    private fun deleteProfile(name: String): Boolean = try {
        gateway.deleteProfile(name)
    } catch (_: RuntimeException) {
        // WebKit rejects deletion of a loaded profile until the next process start.
        false
    }

    fun acquire(): CampusWebSession? = when (support()) {
        CampusAuthMultiProfileSupport.PROBE_FAILED -> null
        CampusAuthMultiProfileSupport.UNSUPPORTED -> CampusWebSession(
            AndroidCampusProfile(Profile.DEFAULT_PROFILE_NAME, CookieManager::getInstance, WebStorage::getInstance),
        )
        CampusAuthMultiProfileSupport.SUPPORTED -> {
            sweepOnce()
            val name = "$prefix${UUID.randomUUID()}"
            val runtime = runCatching {
                gateway.getOrCreateProfile(name)?.takeIf { it.name == name }
            }.getOrNull()
            if (runtime == null) {
                deleteProfile(name)
                null
            } else {
                CampusWebSession(runtime) { deleteProfile(name) }
            }
        }
    }
}

// Hold ownership for the full fallback session, including asynchronous disposal.
// A competing session fails before it can read, overwrite or wipe the owner's data.
private val defaultCampusProfileLease = Mutex()

internal class CampusWebSession(
    private val runtime: CampusAuthProfileRuntime,
    private val deleteProfile: (() -> Boolean)? = null,
) : CampusAuthWebSessionHandle {
    private val operations = Mutex()
    var closed = false
        private set
    private var cleaned = false
    private var ready = false
    override val isIsolatedProfile: Boolean = deleteProfile != null
    override val cookieManager: CookieManager
        get() {
            check(ready && !closed)
            return runtime.cookieManager
        }

    override fun attach(webView: WebView): Boolean {
        if (!ready || closed) return false
        ready = runCatching { runtime.attach(webView) }.getOrDefault(false)
        return ready
    }

    private suspend fun wipe(): Boolean {
        val cookiesOk = runCatching {
            withTimeoutOrNull(CAMPUS_COOKIE_TIMEOUT_MS) { runtime.clearCookies() } == true
        }.getOrDefault(false)
        val storageOk = runCatching { runtime.clearWebStorage() }.getOrDefault(false)
        return cookiesOk && storageOk
    }

    override suspend fun clearState(): Boolean = prepare { true }

    suspend fun prepare(seed: suspend (CampusAuthProfileRuntime) -> Boolean): Boolean = operations.withLock {
        if (closed) return@withLock false
        if (!isIsolatedProfile && !defaultCampusProfileLease.holdsLock(this) &&
            !defaultCampusProfileLease.tryLock(this)
        ) return@withLock false

        ready = false
        if (!withContext(NonCancellable) { wipe() } || closed) return@withLock false
        currentCoroutineContext().ensureActive()
        val seeded = try {
            seed(runtime)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: RuntimeException) {
            false
        }
        ready = seeded && !closed
        ready
    }

    override suspend fun cleanup(): Boolean = withContext(NonCancellable) {
        closed = true
        operations.withLock {
            if (cleaned) return@withLock true
            if (!isIsolatedProfile && !defaultCampusProfileLease.holdsLock(this@CampusWebSession)) {
                return@withLock false
            }
            cleaned = wipe()
            if (!cleaned && !isIsolatedProfile) {
                delay(FALLBACK_WIPE_RETRY_DELAY_MS)
                cleaned = wipe()
            }
            // A failed fallback wipe quarantines the default profile. Only this
            // closed handle may retry cleanup, e.g. when the dialog is disposed.
            if (!cleaned) return@withLock false
            if (isIsolatedProfile) deleteProfile?.invoke()
            else defaultCampusProfileLease.unlock(this@CampusWebSession)
            true
        }
    }
}

internal class CampusAuthWebIsolationEngine(
    gateway: CampusAuthProfileStoreGateway = AndroidXCampusAuthProfileStoreGateway,
) {
    private val profiles = CampusWebProfilePool(CAMPUS_AUTH_PROFILE_PREFIX, gateway)

    fun sweepStaleProfiles(): Int = profiles.sweepStaleProfiles()

    suspend fun wipeOwnedProfiles(): Boolean = profiles.wipeOwnedProfiles()

    fun acquireSession(): CampusAuthWebSessionAcquisition {
        val session = profiles.acquire() ?: return CampusAuthWebSessionAcquisition.Failed
        return CampusAuthWebSessionAcquisition.Ready(session)
    }
}

internal val AndroidXCampusAuthWebIsolationEngine = CampusAuthWebIsolationEngine()
