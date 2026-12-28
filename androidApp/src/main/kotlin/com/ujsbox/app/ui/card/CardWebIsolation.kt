package com.ujsbox.app.ui.card

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.ujsbox.feature.card.CardNavigationPolicy
import com.ujsbox.feature.card.CardRechargeLaunchPlan
import com.ujsbox.schoolauth.SyncedWebCookie
import com.ujsbox.schoolauth.WrdWebVpnUrlRewriter
import java.io.ByteArrayInputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.json.JSONTokener

internal const val CARD_TOKEN_POLL_INTERVAL_MS = 700L
private const val TEARDOWN_JS_TIMEOUT_MS = 1_500L
private const val TEARDOWN_COOKIE_TIMEOUT_MS = 2_000L
private const val WIPE_RETRY_MAX_ATTEMPTS = 2
private const val WIPE_RETRY_DELAY_MS = 100L
private const val TEARDOWN_RETRY_DELAY_MS = 250L
private const val WEBVPN_HOST = "webvpn.ujs.edu.cn"
internal const val CARD_PROFILE_PREFIX = "ujs_card_"

private const val CARD_TOKEN_SCRIPT = """(() => {
    try {
        const raw = sessionStorage.getItem('access_token') || '';
        return JSON.stringify({ token: raw });
    } catch (_) {
        return JSON.stringify({ token: '' });
    }
})()"""

private const val CLEAR_SESSION_AND_LOCAL_STORAGE_SCRIPT = """(() => {
    try {
        if (typeof window.__ujsboxAbortBootstrap === 'function') {
            window.__ujsboxAbortBootstrap();
        }
    } catch (_) {}
    try {
        sessionStorage.clear();
        localStorage.clear();
        return 'cleared';
    } catch (_) {
        return 'failed';
    }
})()"""

internal val cardCleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
internal val cardWebSessionMutex = Mutex()

internal enum class CardProfileCleanupOutcome {
    /** Cookies & storage wiped and profile removed from ProfileStore immediately. */
    FULLY_DELETED,
    /** Cookies & storage verified wiped; profile deletion deferred to next cold-start sweep (e.g. still loaded). */
    WIPED_DEFERRED_DELETE,
    /** Cookie or WebStorage wipe failed/timed out even after bounded retries. */
    WIPE_FAILED,
}

/**
 * Isolated per-session WebView profile abstraction so campus card sessions never touch
 * the default CookieManager/WebStorage profile shared by other modules.
 */
internal interface CardIsolatedProfileHandle {
    val profileName: String
    fun attach(webView: WebView)
    suspend fun seedCookies(cookies: List<SyncedWebCookie>, fallbackUrl: String)
    /** Clears cookies & storage and attempts profile deletion; returns explicit cleanup outcome. */
    suspend fun clearAndDelete(): CardProfileCleanupOutcome
}

internal interface CardWebIsolationEngine {
    fun createEphemeralProfile(): CardIsolatedProfileHandle?
}

internal interface CardProfileRuntime {
    val name: String
    fun attach(webView: WebView)
    suspend fun clearCookies(): Boolean
    suspend fun seedCookies(cookies: List<SyncedWebCookie>, fallbackUrl: String)
    fun clearWebStorage(): Boolean
}

internal interface CardProfileStoreGateway {
    fun isMultiProfileSupported(): Boolean
    fun allProfileNames(): List<String>
    fun tryListOwnedProfileNames(): List<String>? = if (isMultiProfileSupported()) allProfileNames() else emptyList()
    fun getOrCreateProfile(name: String): CardProfileRuntime?
    fun deleteProfile(name: String): Boolean
}

private object AndroidXProfileStoreGateway : CardProfileStoreGateway {
    override fun isMultiProfileSupported(): Boolean =
        runCatching { WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) }.getOrDefault(false)

    override fun allProfileNames(): List<String> =
        runCatching { ProfileStore.getInstance().allProfileNames }.getOrDefault(emptyList())

    override fun tryListOwnedProfileNames(): List<String>? {
        val supported = runCatching {
            WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)
        }.getOrNull()
        return when (supported) {
            null -> null
            false -> emptyList()
            true -> runCatching { ProfileStore.getInstance().allProfileNames }.getOrNull()
        }
    }

    override fun getOrCreateProfile(name: String): CardProfileRuntime? {
        val store = runCatching { ProfileStore.getInstance() }.getOrNull() ?: return null
        val profile = runCatching { store.getOrCreateProfile(name) }.getOrNull() ?: return null
        return object : CardProfileRuntime {
            override val name: String = name

            override fun attach(webView: WebView) {
                WebViewCompat.setProfile(webView, name)
                profile.cookieManager.setAcceptCookie(true)
                profile.cookieManager.setAcceptThirdPartyCookies(webView, false)
            }

            override suspend fun clearCookies(): Boolean =
                removeProfileCookiesBounded(profile.cookieManager)

            override suspend fun seedCookies(cookies: List<SyncedWebCookie>, fallbackUrl: String) {
                val manager = profile.cookieManager
                manager.setAcceptCookie(true)
                removeProfileCookiesBounded(manager)
                for (cookie in cookies) {
                    setCardCookieBounded(
                        manager = manager,
                        url = cardCookieOriginUrl(cookie, fallbackUrl),
                        header = formatCardCookieHeader(cookie),
                    )
                }
            }

            override fun clearWebStorage(): Boolean =
                runCatching {
                    profile.webStorage.deleteAllData()
                    true
                }.getOrDefault(false)
        }
    }

    override fun deleteProfile(name: String): Boolean =
        ProfileStore.getInstance().deleteProfile(name)
}

internal class ProfileBackedCardWebIsolationEngine(
    private val gateway: CardProfileStoreGateway,
    private val wipeRetryDelayMs: Long = WIPE_RETRY_DELAY_MS,
) : CardWebIsolationEngine {
    private val coldStartSwept = AtomicBoolean(false)

    /**
     * Sweeps any stale `ujs_card_*` profiles left behind by a prior process run BEFORE any card profile
     * is loaded into memory (avoiding AndroidX WebKit's loaded-profile IllegalStateException).
     * Never touches default or non-card profiles.
     */
    fun sweepStaleProfiles(): Int {
        if (!gateway.isMultiProfileSupported()) return 0
        var removed = 0
        for (name in gateway.allProfileNames()) {
            if (!name.startsWith(CARD_PROFILE_PREFIX)) continue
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

    suspend fun wipeOwnedProfiles(): Boolean {
        val names = gateway.tryListOwnedProfileNames() ?: return false
        var allCleared = true
        for (name in names.filter { it.startsWith(CARD_PROFILE_PREFIX) }) {
            if (!wipeSingleProfile(name)) allCleared = false
        }
        return allCleared
    }

    private suspend fun wipeSingleProfile(name: String): Boolean =
        if (runCatching { gateway.deleteProfile(name) }.getOrDefault(false)) {
            true
        } else {
            val runtime = runCatching { gateway.getOrCreateProfile(name) }.getOrNull()
            if (runtime == null) {
                false
            } else {
                val cookiesOk = runCatching { runtime.clearCookies() }.getOrDefault(false)
                val storageOk = runCatching { runtime.clearWebStorage() }.getOrDefault(false)
                runCatching { gateway.deleteProfile(name) }
                cookiesOk && storageOk
            }
        }

    override fun createEphemeralProfile(): CardIsolatedProfileHandle? {
        if (!gateway.isMultiProfileSupported()) return null
        if (coldStartSwept.compareAndSet(false, true)) {
            sweepStaleProfiles()
        }
        val name = "$CARD_PROFILE_PREFIX${UUID.randomUUID()}"
        val runtime = gateway.getOrCreateProfile(name) ?: return null
        val cleanupMutex = Mutex()
        var lastOutcome: CardProfileCleanupOutcome? = null
        return object : CardIsolatedProfileHandle {
            override val profileName: String = name

            override fun attach(webView: WebView) {
                runtime.attach(webView)
            }

            override suspend fun seedCookies(cookies: List<SyncedWebCookie>, fallbackUrl: String) {
                runtime.seedCookies(cookies, fallbackUrl)
            }

            override suspend fun clearAndDelete(): CardProfileCleanupOutcome = withContext(NonCancellable) {
                cleanupMutex.withLock {
                    if (lastOutcome == CardProfileCleanupOutcome.FULLY_DELETED) {
                        return@withLock CardProfileCleanupOutcome.FULLY_DELETED
                    }
                    var cookiesCleared = lastOutcome == CardProfileCleanupOutcome.WIPED_DEFERRED_DELETE
                    var storageCleared = lastOutcome == CardProfileCleanupOutcome.WIPED_DEFERRED_DELETE
                    if (!cookiesCleared || !storageCleared) {
                        for (attempt in 1..WIPE_RETRY_MAX_ATTEMPTS) {
                            if (!cookiesCleared) {
                                cookiesCleared = runCatching { runtime.clearCookies() }.getOrDefault(false)
                            }
                            if (!storageCleared) {
                                storageCleared = runCatching { runtime.clearWebStorage() }.getOrDefault(false)
                            }
                            if (cookiesCleared && storageCleared) break
                            if (attempt < WIPE_RETRY_MAX_ATTEMPTS && wipeRetryDelayMs > 0L) {
                                delay(wipeRetryDelayMs)
                            }
                        }
                    }
                    if (!cookiesCleared || !storageCleared) {
                        lastOutcome = CardProfileCleanupOutcome.WIPE_FAILED
                        return@withLock CardProfileCleanupOutcome.WIPE_FAILED
                    }
                    // AndroidX WebKit 1.18 ProfileStore.deleteProfile throws IllegalStateException if a profile
                    // remains loaded in memory; cookies/storage are verified wiped and cold-start sweep removes disk state.
                    val profileDeleted = try {
                        gateway.deleteProfile(name)
                    } catch (_: IllegalStateException) {
                        false
                    } catch (_: RuntimeException) {
                        false
                    }
                    val outcome = if (profileDeleted) {
                        CardProfileCleanupOutcome.FULLY_DELETED
                    } else {
                        CardProfileCleanupOutcome.WIPED_DEFERRED_DELETE
                    }
                    lastOutcome = outcome
                    outcome
                }
            }
        }
    }
}

internal val AndroidXProfileWebIsolationEngine = ProfileBackedCardWebIsolationEngine(AndroidXProfileStoreGateway)

internal fun matchesCardPlanRoute(url: String, viaWebVpn: Boolean): Boolean {
    val host = Uri.parse(url).host?.lowercase().orEmpty()
    if (host.isEmpty()) return false
    return if (viaWebVpn) host == WEBVPN_HOST else host != WEBVPN_HOST
}

private val cardWebVpnRewriter = WrdWebVpnUrlRewriter()

internal fun isCardLoginLandingUrl(url: String, viaWebVpn: Boolean): Boolean {
    if (!CardNavigationPolicy.isCardOrigin(url) || !matchesCardPlanRoute(url, viaWebVpn)) return false
    val upstreamUrl = if (viaWebVpn) cardWebVpnRewriter.restore(url) ?: return false else url
    val rawPath = Uri.parse(upstreamUrl).path.orEmpty().lowercase()
    val normalized = rawPath.trimEnd('/')
    val isRootPlat = normalized == "/plat" || normalized.startsWith("/plat/")
    val isLoginForm = normalized == "/plat/login" || normalized.startsWith("/plat/login/")
    return isRootPlat && !isLoginForm
}

/**
 * Pins the committed top-level card upstream and navigation generation strictly from onPageCommitVisible
 * so neither uncommitted navigations, late onPageFinished callbacks from prior navigations, nor SPA
 * history.pushState/replaceState updates can ever promote a non-card upstream (e.g. pass.ujs.edu.cn under WebVPN)
 * into a token-readable campus card landing document.
 */
internal class CardAuthDocumentTracker(private val viaWebVpn: Boolean) {
    var documentGeneration: Long = 0L
        private set
    var committedCardDocument: Boolean = false
        private set
    var committedTopUrl: String = ""
        private set
    private var committedGeneration: Long = -1L
    private var committedOriginVerified: Boolean = false

    fun onPageStarted() {
        documentGeneration += 1L
        committedGeneration = -1L
        committedOriginVerified = false
        committedCardDocument = false
        committedTopUrl = ""
    }

    fun onPageCommitVisible(url: String) {
        if (documentGeneration <= 0L) return
        committedGeneration = documentGeneration
        val validAllowed = CardNavigationPolicy.isAllowedAuthUrl(url) && matchesCardPlanRoute(url, viaWebVpn)
        committedOriginVerified = validAllowed && CardNavigationPolicy.isCardOrigin(url)
        committedCardDocument = false
        committedTopUrl = if (validAllowed) url else ""
    }

    fun onPageFinished(url: String) {
        // Strictly require an already-committed document belonging to the current navigation generation.
        // Uncommitted navigations and late onPageFinished callbacks arriving after a newer onPageStarted
        // are ignored without consuming or mutating the in-flight navigation.
        if (committedGeneration != documentGeneration || documentGeneration <= 0L) {
            return
        }
        val validAllowed = CardNavigationPolicy.isAllowedAuthUrl(url) && matchesCardPlanRoute(url, viaWebVpn)
        if (!validAllowed) {
            documentGeneration += 1L
            committedGeneration = -1L
            committedOriginVerified = false
            committedCardDocument = false
            committedTopUrl = ""
            return
        }
        committedTopUrl = url
        // Only grant readable card-document trust when onPageCommitVisible verified the card upstream
        // for this exact navigation generation; pre-finish JS history.replaceState on pass.ujs.edu.cn cannot grant trust.
        committedCardDocument = committedOriginVerified && CardNavigationPolicy.isCardOrigin(url)
    }

    fun onReset() {
        documentGeneration += 1L
        committedGeneration = -1L
        committedOriginVerified = false
        committedCardDocument = false
        committedTopUrl = ""
    }

    /**
     * Handles SPA history updates (doUpdateVisitedHistory). Only keeps reading active when the
     * already-committed document is on the card upstream and the new URL stays on the same card upstream.
     */
    fun onHistoryUpdated(url: String) {
        if (!committedCardDocument || committedGeneration != documentGeneration) return
        if (CardNavigationPolicy.isCardOrigin(url) && matchesCardPlanRoute(url, viaWebVpn)) {
            committedTopUrl = url
        } else {
            documentGeneration += 1L
            committedGeneration = -1L
            committedOriginVerified = false
            committedCardDocument = false
            committedTopUrl = ""
        }
    }

    fun canReadToken(expectedGeneration: Long, liveUrl: String): Boolean =
        committedCardDocument &&
            committedGeneration == documentGeneration &&
            documentGeneration == expectedGeneration &&
            isCardLoginLandingUrl(liveUrl, viaWebVpn)
}

internal enum class CardRechargeInterceptDecision {
    ALLOW_NETWORK,
    SERVE_BOOTSTRAP,
    BLOCK_INACTIVE,
    BLOCK_DISALLOWED,
    BLOCK_WEBVPN_CROSS_UPSTREAM,
}

/**
 * Thread-safe request gate for CardRechargeWebDialog.shouldInterceptRequest (which executes on WebView IO threads).
 * Revokes one-shot bootstrap and blocks late network requests as soon as the plan is deactivated.
 */
internal class CardRechargeRequestGate(private val plan: CardRechargeLaunchPlan) {
    private val active = AtomicBoolean(true)
    private val bootstrapPending = AtomicBoolean(false)

    fun armBootstrap(): Boolean {
        if (!active.get()) return false
        bootstrapPending.set(true)
        return true
    }

    fun deactivate() {
        active.set(false)
        bootstrapPending.set(false)
    }

    fun isBootstrapArmed(): Boolean = bootstrapPending.get()

    fun evaluate(
        candidate: String,
        isMainFrame: Boolean,
        isPlanStillActive: Boolean,
    ): CardRechargeInterceptDecision {
        if (!active.get() || !isPlanStillActive) {
            bootstrapPending.set(false)
            return CardRechargeInterceptDecision.BLOCK_INACTIVE
        }
        if (candidate.isBlank() || candidate == "about:blank") {
            return CardRechargeInterceptDecision.ALLOW_NETWORK
        }
        val allowed = CardNavigationPolicy.isAllowedWebUrl(candidate) &&
            matchesCardPlanRoute(candidate, plan.viaWebVpn)
        if (!allowed) {
            return CardRechargeInterceptDecision.BLOCK_DISALLOWED
        }
        if (plan.viaWebVpn && !CardNavigationPolicy.isCardOrigin(candidate)) {
            return CardRechargeInterceptDecision.BLOCK_WEBVPN_CROSS_UPSTREAM
        }
        if (isMainFrame &&
            candidate == plan.targetUrl &&
            CardNavigationPolicy.isCardOrigin(candidate) &&
            bootstrapPending.compareAndSet(true, false)
        ) {
            return CardRechargeInterceptDecision.SERVE_BOOTSTRAP
        }
        return CardRechargeInterceptDecision.ALLOW_NETWORK
    }
}

internal fun blockedWebResponse(): WebResourceResponse = WebResourceResponse(
    "text/plain",
    "utf-8",
    403,
    "Blocked",
    emptyMap(),
    ByteArrayInputStream(ByteArray(0)),
)

internal suspend fun teardownIsolatedCardWebView(
    webView: WebView?,
    profile: CardIsolatedProfileHandle?,
    retryDelayMs: Long = TEARDOWN_RETRY_DELAY_MS,
): CardProfileCleanupOutcome = withContext(NonCancellable) {
    cardWebSessionMutex.withLock {
        if (webView != null) {
            runCatching {
                withTimeoutOrNull(TEARDOWN_JS_TIMEOUT_MS) {
                    clearWebViewSessionStorageSuspending(webView)
                }
            }
            try {
                runCatching { webView.stopLoading() }
                runCatching { webView.clearHistory() }
                runCatching { webView.clearFormData() }
                runCatching { webView.clearCache(false) }
                runCatching { webView.loadUrl("about:blank") }
            } finally {
                runCatching { webView.destroy() }
            }
        }
        if (profile == null) {
            return@withLock CardProfileCleanupOutcome.FULLY_DELETED
        }
        var outcome = runCatching { profile.clearAndDelete() }
            .getOrDefault(CardProfileCleanupOutcome.WIPE_FAILED)
        if (outcome == CardProfileCleanupOutcome.WIPE_FAILED) {
            if (retryDelayMs > 0L) delay(retryDelayMs)
            outcome = runCatching { profile.clearAndDelete() }
                .getOrDefault(CardProfileCleanupOutcome.WIPE_FAILED)
        }
        outcome
    }
}

@SuppressLint("SetJavaScriptEnabled")
internal fun configureIsolatedCardWebView(webView: WebView) {
    webView.settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        cacheMode = WebSettings.LOAD_NO_CACHE
        useWideViewPort = true
        loadWithOverviewMode = true
        allowFileAccess = false
        allowContentAccess = false
        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        setSupportMultipleWindows(false)
    }
    webView.webChromeClient = object : WebChromeClient() {
        override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean = true
        override fun onPermissionRequest(request: PermissionRequest?) {
            request?.deny()
        }
    }
}

private suspend fun clearWebViewSessionStorageSuspending(webView: WebView): Boolean =
    suspendCancellableCoroutine { continuation ->
        webView.evaluateJavascript(CLEAR_SESSION_AND_LOCAL_STORAGE_SCRIPT) { raw ->
            val cleared = raw?.contains("cleared") == true
            if (continuation.isActive) continuation.resume(cleared)
        }
    }

internal suspend fun evaluateTokenSafely(
    webView: WebView,
    viaWebVpn: Boolean,
): String? = withTimeoutOrNull(TEARDOWN_JS_TIMEOUT_MS) {
    suspendCancellableCoroutine { continuation ->
        val currentUrl = webView.url.orEmpty()
        if (!isCardLoginLandingUrl(currentUrl, viaWebVpn)) {
            if (continuation.isActive) continuation.resume(null)
            return@suspendCancellableCoroutine
        }
        webView.evaluateJavascript(CARD_TOKEN_SCRIPT) { raw ->
            val token = runCatching {
                val decoded = JSONTokener(raw.orEmpty()).nextValue() as? String ?: return@runCatching null
                JSONObject(decoded).optString("token").trim().takeIf { it.isNotEmpty() }
            }.getOrNull()
            if (continuation.isActive) continuation.resume(token)
        }
    }
}

internal fun buildCardSessionBootstrapHtml(
    kind: com.ujsbox.feature.card.CardRechargeKind,
    accessToken: String,
): String {
    val quotedToken = JSONObject.quote(accessToken).replace("<", "\\u003c")
    if (kind != com.ujsbox.feature.card.CardRechargeKind.ELECTRICITY) {
        return "<!doctype html><meta charset=\"utf-8\"><script>" +
            "sessionStorage.setItem('access_token',$quotedToken);" +
            "sessionStorage.setItem('token_type','bearer');" +
            "sessionStorage.setItem('agentType','h5');" +
            "location.reload();" +
            "</script>"
    }
    return "<!doctype html><meta charset=\"utf-8\"><script>(async()=>{" +
        "const t=$quotedToken;" +
        "sessionStorage.setItem('access_token',t);" +
        "sessionStorage.setItem('access_token_pay',t);" +
        "sessionStorage.setItem('loginType_pay','1');" +
        "sessionStorage.setItem('token_type','bearer');" +
        "sessionStorage.setItem('agentType','h5');" +
        "let closed=false;" +
        "const c=new AbortController();" +
        "window.__ujsboxAbortBootstrap=()=>{closed=true;try{c.abort();}catch(_){}};" +
        "window.addEventListener('pagehide',window.__ujsboxAbortBootstrap,{once:true});" +
        "const id=setTimeout(()=>c.abort(),1500);" +
        "try{" +
        "const u=new URL('../charge/user/caslogin_userxx',location.href).href;" +
        "const r=await fetch(u,{method:'GET',mode:'same-origin',redirect:'error',cache:'no-store',credentials:'same-origin',headers:{'synjones-auth':'bearer '+t},signal:c.signal});" +
        "if(r.ok){const d=await r.json();if(d&&d.user){sessionStorage.setItem('userInfo_pay',JSON.stringify(d.user));}}" +
        "}catch(_){}finally{clearTimeout(id);delete window.__ujsboxAbortBootstrap;}" +
        "if(!closed){location.reload();}" +
        "})();</script>"
}

private fun cardCookieOriginUrl(cookie: SyncedWebCookie, fallbackUrl: String): String {
    val host = cookie.domain.removePrefix(".").trim()
    if (host.isEmpty()) return fallbackUrl
    val scheme = if (cookie.secure) "https" else "http"
    val path = cookie.path.ifBlank { "/" }.let { if (it.startsWith("/")) it else "/$it" }
    return "$scheme://$host$path"
}

private fun formatCardCookieHeader(cookie: SyncedWebCookie): String = buildString {
    append(cookie.name)
    append('=')
    append(cookie.value)
    append("; Path=")
    append(cookie.path.ifBlank { "/" })
    if (cookie.secure) append("; Secure")
    if (cookie.httpOnly) append("; HttpOnly")
}

internal suspend fun removeProfileCookiesBounded(
    manager: CookieManager,
    timeoutMs: Long = TEARDOWN_COOKIE_TIMEOUT_MS,
): Boolean {
    val removed = withTimeoutOrNull(timeoutMs) {
        suspendCancellableCoroutine { continuation ->
            manager.removeAllCookies {
                if (continuation.isActive) continuation.resume(true)
            }
        }
    } ?: false
    if (!removed) return false
    return runCatching {
        manager.flush()
        true
    }.getOrDefault(false)
}

private suspend fun setCardCookieBounded(manager: CookieManager, url: String, header: String) {
    withTimeoutOrNull(TEARDOWN_COOKIE_TIMEOUT_MS) {
        suspendCancellableCoroutine { continuation ->
            manager.setCookie(url, header) {
                if (continuation.isActive) continuation.resume(Unit)
            }
        }
    }
}
