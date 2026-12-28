package com.ujsbox.app.ui

import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal const val CAMPUS_AUTH_PROFILE_PREFIX = "ujs_campus_auth_"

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

/**
 * Ephemeral WebView profile isolation for interactive campus CAS/WebVPN login so
 * login cookies and WebStorage never collide with the default profile used by Portal.
 */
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

private object AndroidXCampusAuthProfileStoreGateway : CampusAuthProfileStoreGateway {
    override fun probeMultiProfileSupport(): CampusAuthMultiProfileSupport = try {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            CampusAuthMultiProfileSupport.SUPPORTED
        } else {
            CampusAuthMultiProfileSupport.UNSUPPORTED
        }
    } catch (_: Throwable) {
        CampusAuthMultiProfileSupport.PROBE_FAILED
    }

    override fun allProfileNames(): List<String> =
        runCatching { ProfileStore.getInstance().allProfileNames }.getOrDefault(emptyList())

    override fun getOrCreateProfile(name: String): CampusAuthProfileRuntime? = runCatching {
        val store = ProfileStore.getInstance()
        val profile = store.getOrCreateProfile(name)
        val manager = profile.cookieManager
        val storage = profile.webStorage
        object : CampusAuthProfileRuntime {
            override val name: String = name
            override val cookieManager: CookieManager = manager

            override fun attach(webView: WebView): Boolean = runCatching {
                WebViewCompat.setProfile(webView, name)
                manager.setAcceptCookie(true)
                manager.setAcceptThirdPartyCookies(webView, true)
                true
            }.getOrDefault(false)

            override suspend fun clearCookies(): Boolean = runCatching {
                removeAllWebCookiesSuspending(manager)
                manager.flush()
                true
            }.getOrDefault(false)

            override fun clearWebStorage(): Boolean = runCatching {
                storage.deleteAllData()
                true
            }.getOrDefault(false)
        }
    }.getOrNull()

    override fun deleteProfile(name: String): Boolean =
        ProfileStore.getInstance().deleteProfile(name)
}

internal class CampusAuthWebIsolationEngine(
    private val gateway: CampusAuthProfileStoreGateway = AndroidXCampusAuthProfileStoreGateway,
) {
    private val coldStartSwept = AtomicBoolean(false)

    fun sweepStaleProfiles(): Int {
        if (gateway.probeMultiProfileSupport() != CampusAuthMultiProfileSupport.SUPPORTED) return 0
        var removed = 0
        for (name in gateway.allProfileNames()) {
            if (!name.startsWith(CAMPUS_AUTH_PROFILE_PREFIX)) continue
            val deleted = try {
                gateway.deleteProfile(name)
            } catch (_: IllegalStateException) {
                false
            } catch (_: RuntimeException) {
                false
            }
            if (deleted) removed += 1
        }
        coldStartSwept.set(true)
        return removed
    }

    fun acquireSession(): CampusAuthWebSessionAcquisition {
        return when (gateway.probeMultiProfileSupport()) {
            CampusAuthMultiProfileSupport.PROBE_FAILED -> CampusAuthWebSessionAcquisition.Failed
            CampusAuthMultiProfileSupport.UNSUPPORTED -> CampusAuthWebSessionAcquisition.Ready(
                DefaultFallbackCampusAuthWebSessionHandle(),
            )
            CampusAuthMultiProfileSupport.SUPPORTED -> {
                if (coldStartSwept.compareAndSet(false, true)) {
                    sweepStaleProfiles()
                }
                val name = "$CAMPUS_AUTH_PROFILE_PREFIX${UUID.randomUUID()}"
                val runtime = runCatching { gateway.getOrCreateProfile(name) }.getOrNull()
                    ?: return CampusAuthWebSessionAcquisition.Failed
                val cleanupMutex = Mutex()
                CampusAuthWebSessionAcquisition.Ready(
                    object : CampusAuthWebSessionHandle {
                        override val isIsolatedProfile: Boolean = true
                        override val cookieManager: CookieManager
                            get() = runtime.cookieManager

                        override fun attach(webView: WebView): Boolean =
                            runCatching { runtime.attach(webView) }.getOrDefault(false)

                        override suspend fun clearState(): Boolean = withContext(NonCancellable) {
                            val cookiesOk = runtime.clearCookies()
                            val storageOk = runtime.clearWebStorage()
                            cookiesOk && storageOk
                        }

                        override suspend fun cleanup(): Boolean = withContext(NonCancellable) {
                            cleanupMutex.withLock {
                                val cookiesOk = runtime.clearCookies()
                                val storageOk = runtime.clearWebStorage()
                                if (cookiesOk && storageOk) {
                                    runCatching { gateway.deleteProfile(name) }
                                }
                                cookiesOk && storageOk
                            }
                        }
                    },
                )
            }
        }
    }
}

private class DefaultFallbackCampusAuthWebSessionHandle : CampusAuthWebSessionHandle {
    override val isIsolatedProfile: Boolean = false
    override val cookieManager: CookieManager
        get() = CookieManager.getInstance()

    override fun attach(webView: WebView): Boolean = runCatching {
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(webView, true)
        true
    }.getOrDefault(false)

    override suspend fun clearState(): Boolean = withContext(NonCancellable) {
        runCatching {
            cookieManager.setAcceptCookie(true)
            removeAllWebCookiesSuspending(cookieManager)
            cookieManager.flush()
            WebStorage.getInstance().deleteAllData()
            true
        }.getOrDefault(false)
    }

    override suspend fun cleanup(): Boolean = clearState()
}

internal val AndroidXCampusAuthWebIsolationEngine = CampusAuthWebIsolationEngine()
