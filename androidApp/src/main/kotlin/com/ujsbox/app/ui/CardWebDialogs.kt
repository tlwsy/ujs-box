package com.ujsbox.app.ui

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.ujsbox.app.R
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsLoadingSkeleton
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.feature.card.CardNavigationPolicy
import com.ujsbox.feature.card.CardRechargeLaunchPlan
import com.ujsbox.feature.card.CardWebAuthPlan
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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.json.JSONTokener

private const val CARD_TOKEN_POLL_INTERVAL_MS = 700L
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

private val cardCleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
private val cardWebSessionMutex = Mutex()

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
    fun getOrCreateProfile(name: String): CardProfileRuntime?
    fun deleteProfile(name: String): Boolean
}

private object AndroidXProfileStoreGateway : CardProfileStoreGateway {
    override fun isMultiProfileSupported(): Boolean =
        runCatching { WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) }.getOrDefault(false)

    override fun allProfileNames(): List<String> =
        runCatching { ProfileStore.getInstance().allProfileNames }.getOrDefault(emptyList())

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

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun CardWebAuthDialog(
    plan: CardWebAuthPlan,
    guard: CardLaunchGuardViewModel,
    isPlanActive: () -> Boolean,
    onComplete: (String) -> Unit,
    onCancel: () -> Unit,
    isolationEngine: CardWebIsolationEngine = AndroidXProfileWebIsolationEngine,
    onCleanupResult: (CardProfileCleanupOutcome) -> Unit = {},
) {
    val latestIsPlanActive by rememberUpdatedState(isPlanActive)
    val latestComplete by rememberUpdatedState(onComplete)
    val latestCancel by rememberUpdatedState(onCancel)
    val latestCleanupResult by rememberUpdatedState(onCleanupResult)
    val semantic = LocalUjsSemanticColors.current

    // Atomically register first-load across Activity recreation / rotation so an incomplete auth never reopens.
    val canLaunchFresh = remember(plan) { guard.tryStartAuth(plan) }

    var profileHandle by remember(plan) { mutableStateOf<CardIsolatedProfileHandle?>(null) }
    var ready by remember(plan) { mutableStateOf(false) }
    var settled by remember(plan) { mutableStateOf(guard.isAuthPlanSettled(plan)) }
    var securityTerminated by remember(plan) { mutableStateOf(false) }
    var blockedNotice by remember(plan) { mutableStateOf<String?>(null) }
    val documentTracker = remember(plan) { CardAuthDocumentTracker(plan.viaWebVpn) }
    val authRequestActive = remember(plan) { AtomicBoolean(true) }
    var committedTopUrl by remember(plan) { mutableStateOf("") }
    var documentGeneration by remember(plan) { mutableLongStateOf(0L) }
    var committedCardReady by remember(plan) { mutableStateOf(false) }
    var hostedWebView by remember(plan) { mutableStateOf<WebView?>(null) }

    fun syncTrackerSnapshot() {
        documentGeneration = documentTracker.documentGeneration
        committedTopUrl = documentTracker.committedTopUrl
        committedCardReady = documentTracker.committedCardDocument
    }

    fun handleCleanupOutcome(outcome: CardProfileCleanupOutcome) {
        guard.recordCleanupOutcome(outcome)
        latestCleanupResult(outcome)
        if (outcome == CardProfileCleanupOutcome.WIPE_FAILED && !settled) {
            blockedNotice = "临时会话数据清理失败，建议重启应用以由冷启动清扫彻底移除残留数据。"
        }
    }

    fun releaseWebResources() {
        authRequestActive.set(false)
        documentTracker.onReset()
        syncTrackerSnapshot()
        val viewToDestroy = hostedWebView
        val profileToDelete = profileHandle
        hostedWebView = null
        profileHandle = null
        if (viewToDestroy != null || profileToDelete != null) {
            cardCleanupScope.launch {
                val outcome = teardownIsolatedCardWebView(viewToDestroy, profileToDelete)
                handleCleanupOutcome(outcome)
            }
        }
    }

    fun finishWithToken(token: String) {
        if (settled || securityTerminated) return
        settled = true
        val didSettle = guard.markAuthPlanSettled(plan)
        releaseWebResources()
        if (didSettle && latestIsPlanActive()) latestComplete(token)
    }

    fun cancelOnce() {
        if (settled) return
        settled = true
        val didSettle = guard.markAuthPlanSettled(plan)
        releaseWebResources()
        if (didSettle && latestIsPlanActive()) latestCancel()
    }

    fun terminateAuthForSecurityFailure(reason: String) {
        if (securityTerminated) return
        securityTerminated = true
        blockedNotice = reason
        releaseWebResources()
    }

    LaunchedEffect(plan) {
        ready = false
        if (!canLaunchFresh) {
            // Activity recreated while this auth plan was already launched: auto-cancel once safely without reopening.
            cancelOnce()
            return@LaunchedEffect
        }
        if (settled || securityTerminated || !latestIsPlanActive()) return@LaunchedEffect
        var created: CardIsolatedProfileHandle? = null
        var handedOff = false
        try {
            created = cardWebSessionMutex.withLock {
                isolationEngine.createEphemeralProfile()
            }
            if (created == null) {
                terminateAuthForSecurityFailure("当前系统 WebView 版本不支持独立会话隔离，已停止本次网页授权。请更新 Android System WebView 后重试。")
                return@LaunchedEffect
            }
            created.seedCookies(plan.syncedCookies, plan.loginUrl)
            if (isActive && !settled && !securityTerminated && latestIsPlanActive()) {
                profileHandle = created
                handedOff = true
                ready = true
            }
        } finally {
            if (!handedOff && created != null) {
                val outcome = teardownIsolatedCardWebView(webView = null, profile = created)
                handleCleanupOutcome(outcome)
            }
        }
    }

    // Read sessionStorage.access_token ONLY from a committed top-level card landing document,
    // re-verifying plan, route, committed card upstream, document generation, URL, and cancellation before and after JS evaluation.
    LaunchedEffect(plan, committedTopUrl, documentGeneration, committedCardReady, ready) {
        if (!ready || !committedCardReady || settled || securityTerminated || !latestIsPlanActive()) return@LaunchedEffect
        val targetUrl = committedTopUrl
        val targetGeneration = documentGeneration
        if (!documentTracker.canReadToken(targetGeneration, targetUrl)) return@LaunchedEffect
        while (isActive && !settled && !securityTerminated && latestIsPlanActive()) {
            val webView = hostedWebView ?: break
            val liveUrl = webView.url.orEmpty()
            if (!documentTracker.canReadToken(targetGeneration, liveUrl)) {
                break
            }
            val token = evaluateTokenSafely(webView, viaWebVpn = plan.viaWebVpn)
            if (!isActive || settled || securityTerminated || !latestIsPlanActive()) break
            val verifiedUrl = webView.url.orEmpty()
            if (!token.isNullOrBlank() &&
                documentTracker.canReadToken(targetGeneration, verifiedUrl)
            ) {
                finishWithToken(token)
                break
            }
            delay(CARD_TOKEN_POLL_INTERVAL_MS)
        }
    }

    DisposableEffect(plan) {
        onDispose {
            releaseWebResources()
        }
    }

    Dialog(
        onDismissRequest = ::cancelOnce,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = false,
        ),
    ) {
        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text("校园卡会话授权", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = if (plan.viaWebVpn) "WebVPN 网关通道 · 独立隔离" else "校内直连通道 · 独立隔离",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(
                            onClick = ::cancelOnce,
                            modifier = Modifier.size(UjsTouchTarget.minimum),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_close),
                                contentDescription = stringResource(R.string.cd_close),
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                        titleContentColor = MaterialTheme.colorScheme.onSurface,
                    ),
                )
            },
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .imePadding(),
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "正在独立的临时会话中连接学校官方认证，完成后将立即销毁该临时配置文件与网页数据。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.sm),
                    )
                }

                blockedNotice?.let { notice ->
                    Surface(
                        color = semantic.warningContainer,
                        contentColor = semantic.onWarningContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = notice,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.sm),
                        )
                    }
                }

                if (securityTerminated) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(UjsSpacing.lg),
                        contentAlignment = Alignment.Center,
                    ) {
                        Button(
                            onClick = ::cancelOnce,
                            shape = UjsRadius.capsuleShape,
                            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Text("关闭并返回")
                        }
                    }
                } else if (ready && profileHandle != null) {
                    val activeProfile = profileHandle!!
                    AndroidView(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        factory = { context ->
                            WebView(context).apply {
                                activeProfile.attach(this)
                                configureIsolatedCardWebView(this)
                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                    ): Boolean {
                                        val candidate = request?.url?.toString().orEmpty()
                                        if (!CardNavigationPolicy.isAllowedAuthUrl(candidate) ||
                                            !matchesCardPlanRoute(candidate, plan.viaWebVpn)
                                        ) {
                                            blockedNotice = "已拦截非校内认证链接，仅允许校园卡与统一身份认证官方站点。"
                                            return true
                                        }
                                        blockedNotice = null
                                        return false
                                    }

                                    override fun shouldInterceptRequest(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                    ): WebResourceResponse? {
                                        if (!authRequestActive.get() || !latestIsPlanActive()) {
                                            return blockedWebResponse()
                                        }
                                        val candidate = request?.url?.toString().orEmpty()
                                        if (candidate.isBlank() || candidate == "about:blank") return null
                                        if (!CardNavigationPolicy.isAllowedAuthUrl(candidate) ||
                                            !matchesCardPlanRoute(candidate, plan.viaWebVpn)
                                        ) {
                                            return blockedWebResponse()
                                        }
                                        return null
                                    }

                                    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                        val started = url.orEmpty()
                                        documentTracker.onPageStarted()
                                        syncTrackerSnapshot()
                                        if (started.isNotBlank() &&
                                            started != "about:blank" &&
                                            (!CardNavigationPolicy.isAllowedAuthUrl(started) ||
                                                !matchesCardPlanRoute(started, plan.viaWebVpn))
                                        ) {
                                            terminateAuthForSecurityFailure("检测到非校内认证跳转，已终止连接并销毁临时会话。")
                                        }
                                    }

                                    override fun onPageCommitVisible(view: WebView?, url: String?) {
                                        documentTracker.onPageCommitVisible(url.orEmpty())
                                        syncTrackerSnapshot()
                                    }

                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        val finished = url.orEmpty()
                                        documentTracker.onPageFinished(finished)
                                        syncTrackerSnapshot()
                                    }

                                    override fun doUpdateVisitedHistory(
                                        view: WebView?,
                                        url: String?,
                                        isReload: Boolean,
                                    ) {
                                        val updated = url.orEmpty()
                                        if (updated.isBlank() || updated == "about:blank") return
                                        if (!CardNavigationPolicy.isAllowedAuthUrl(updated) ||
                                            !matchesCardPlanRoute(updated, plan.viaWebVpn)
                                        ) {
                                            terminateAuthForSecurityFailure("检测到非校内认证跳转，已终止连接并销毁临时会话。")
                                            return
                                        }
                                        // Only tracks SPA history.pushState/replaceState transitions within an already-committed
                                        // campus card upstream document; cross-upstream updates stop reading immediately.
                                        documentTracker.onHistoryUpdated(updated)
                                        syncTrackerSnapshot()
                                    }

                                    override fun onReceivedSslError(
                                        view: WebView?,
                                        handler: SslErrorHandler?,
                                        error: SslError?,
                                    ) {
                                        handler?.cancel()
                                        terminateAuthForSecurityFailure("学校安全证书校验失败，已终止连接并销毁临时会话。")
                                    }
                                }
                                hostedWebView = this
                            }
                        },
                        update = { webView ->
                            if (webView.tag !== plan) {
                                webView.tag = plan
                                if (CardNavigationPolicy.isAllowedAuthUrl(plan.loginUrl) &&
                                    matchesCardPlanRoute(plan.loginUrl, plan.viaWebVpn)
                                ) {
                                    webView.loadUrl(plan.loginUrl)
                                } else {
                                    terminateAuthForSecurityFailure("认证地址未通过安全校验，已中止加载。")
                                }
                            }
                        },
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        UjsLoadingSkeleton(itemCount = 2)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun CardRechargeWebDialog(
    plan: CardRechargeLaunchPlan,
    guard: CardLaunchGuardViewModel,
    isPlanActive: () -> Boolean,
    onFinished: (String?) -> Unit,
    isolationEngine: CardWebIsolationEngine = AndroidXProfileWebIsolationEngine,
    onCleanupResult: (CardProfileCleanupOutcome) -> Unit = {},
) {
    val context = LocalContext.current
    val semantic = LocalUjsSemanticColors.current
    val latestIsPlanActive by rememberUpdatedState(isPlanActive)
    val latestFinished by rememberUpdatedState(onFinished)
    val latestCleanupResult by rememberUpdatedState(onCleanupResult)

    val retainedState = remember(plan) { guard.rechargeState(plan) }
    // Atomically claim first-launch across Activity recreation / rotation before creating any profile or WebView.
    val canLaunchFresh = remember(plan) { guard.tryStartRecharge(plan) }
    val resumedAfterRecreation = !canLaunchFresh

    var profileHandle by remember(plan) { mutableStateOf<CardIsolatedProfileHandle?>(null) }
    var storageReady by remember(plan) { mutableStateOf(false) }
    var settled by remember(plan) { mutableStateOf(retainedState.settled) }
    var isolationTerminated by remember(plan) { mutableStateOf(false) }
    var blockedNotice by remember(plan) { mutableStateOf<String?>(null) }
    var handedToWechat by remember(plan) { mutableStateOf(retainedState.handedToWechat) }
    var pendingWechatConfirmationUrl by remember(plan) { mutableStateOf<String?>(null) }
    var refererOrigin by remember(plan) { mutableStateOf("https://ykt.ujs.edu.cn/") }
    var hostedWebView by remember(plan) { mutableStateOf<WebView?>(null) }
    val requestGate = remember(plan) { CardRechargeRequestGate(plan) }

    fun handleCleanupOutcome(outcome: CardProfileCleanupOutcome) {
        guard.recordCleanupOutcome(outcome)
        latestCleanupResult(outcome)
        if (outcome == CardProfileCleanupOutcome.WIPE_FAILED && !settled) {
            blockedNotice = "临时充值会话数据清理失败，建议重启应用以由冷启动清扫彻底移除残留数据。"
        }
    }

    fun releaseWebResources() {
        requestGate.deactivate()
        val viewToDestroy = hostedWebView
        val profileToDelete = profileHandle
        hostedWebView = null
        profileHandle = null
        if (viewToDestroy != null || profileToDelete != null) {
            cardCleanupScope.launch {
                val outcome = teardownIsolatedCardWebView(viewToDestroy, profileToDelete)
                handleCleanupOutcome(outcome)
            }
        }
    }

    fun finishOnce() {
        if (settled) return
        settled = true
        requestGate.deactivate()
        pendingWechatConfirmationUrl = null
        releaseWebResources()
        val (didSettle, capturedOrderId) = guard.settleRecharge(plan)
        if (didSettle && latestIsPlanActive()) {
            latestFinished(capturedOrderId)
        }
    }

    fun terminateForIsolationFailure(reason: String) {
        if (isolationTerminated) return
        isolationTerminated = true
        requestGate.deactivate()
        pendingWechatConfirmationUrl = null
        blockedNotice = reason
        releaseWebResources()
    }

    fun launchWechatOnce(url: String) {
        if (settled || isolationTerminated || !latestIsPlanActive()) return
        if (!CardNavigationPolicy.isAllowedWechatPayUrl(url)) return
        if (!guard.tryBeginWechatHandoff(plan)) return
        handedToWechat = true
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .setPackage("com.tencent.mm")
                .addCategory(Intent.CATEGORY_BROWSABLE)
            context.startActivity(intent)
            blockedNotice = null
        } catch (_: ActivityNotFoundException) {
            guard.rollbackWechatHandoff(plan)
            handedToWechat = false
            blockedNotice = "未找到微信客户端，无法拉起微信支付，原订单已保留。"
        } catch (_: SecurityException) {
            guard.rollbackWechatHandoff(plan)
            handedToWechat = false
            blockedNotice = "系统限制了拉起微信支付，请返回核对订单状态。"
        }
    }

    LaunchedEffect(plan) {
        storageReady = false
        if (!canLaunchFresh) {
            // Activity recreated after recharge already started: auto-return once with preserved orderId (no reload).
            finishOnce()
            return@LaunchedEffect
        }
        if (settled || isolationTerminated || !latestIsPlanActive()) return@LaunchedEffect
        var created: CardIsolatedProfileHandle? = null
        var handedOff = false
        try {
            created = cardWebSessionMutex.withLock {
                isolationEngine.createEphemeralProfile()
            }
            if (created == null) {
                terminateForIsolationFailure("当前系统 WebView 版本不支持独立会话隔离，已停止本次官方充值交接。请更新 Android System WebView 后重试。")
                return@LaunchedEffect
            }
            if (isActive && !settled && !isolationTerminated && latestIsPlanActive()) {
                profileHandle = created
                handedOff = true
                storageReady = true
            }
        } finally {
            if (!handedOff && created != null) {
                val outcome = teardownIsolatedCardWebView(webView = null, profile = created)
                handleCleanupOutcome(outcome)
            }
        }
    }

    DisposableEffect(plan) {
        onDispose {
            releaseWebResources()
        }
    }

    Dialog(
        onDismissRequest = ::finishOnce,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = false,
        ),
    ) {
        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text(plan.title, style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = if (plan.viaWebVpn) "学校官方充值 · WebVPN 独立隔离" else "学校官方充值 · 独立隔离",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(
                            onClick = ::finishOnce,
                            modifier = Modifier.size(UjsTouchTarget.minimum),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_close),
                                contentDescription = stringResource(R.string.cd_close),
                            )
                        }
                    },
                    actions = {
                        TextButton(
                            onClick = ::finishOnce,
                            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Text("完成返回")
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                        titleContentColor = MaterialTheme.colorScheme.onSurface,
                    ),
                )
            },
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .imePadding(),
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = if (handedToWechat || resumedAfterRecreation) {
                            "本次官方充值已发起，为防止重复扣款不会重新提交页面。完成后请点击「返回并核对余额」。"
                        } else {
                            "金额选择与支付确认均在独立隔离的学校官方页面完成；关闭后将自动销毁临时配置并刷新余额或电量。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.sm),
                    )
                }

                blockedNotice?.let { notice ->
                    Surface(
                        color = semantic.warningContainer,
                        contentColor = semantic.onWarningContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.sm),
                            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = notice,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f),
                            )
                            Button(
                                onClick = ::finishOnce,
                                shape = UjsRadius.capsuleShape,
                                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                            ) {
                                Text("返回核对")
                            }
                        }
                    }
                }

                if (isolationTerminated || resumedAfterRecreation) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(UjsSpacing.lg),
                        contentAlignment = Alignment.Center,
                    ) {
                        Button(
                            onClick = ::finishOnce,
                            shape = UjsRadius.capsuleShape,
                            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Text("返回并核对余额")
                        }
                    }
                } else if (storageReady && profileHandle != null) {
                    val activeProfile = profileHandle!!
                    AndroidView(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        factory = { ctx ->
                            WebView(ctx).apply {
                                activeProfile.attach(this)
                                configureIsolatedCardWebView(this)
                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                    ): Boolean {
                                        val candidate = request?.url?.toString().orEmpty()
                                        val isMainFrame = request?.isForMainFrame == true
                                        val hasUserGesture = request?.hasGesture() == true
                                        if (CardNavigationPolicy.isAllowedWechatPayUrl(candidate)) {
                                            val topUrl = view?.url.orEmpty()
                                            val trustedTop = CardNavigationPolicy.isAllowedWebUrl(topUrl) &&
                                                matchesCardPlanRoute(topUrl, plan.viaWebVpn)
                                            if (!isMainFrame ||
                                                !trustedTop ||
                                                !latestIsPlanActive() ||
                                                settled ||
                                                isolationTerminated ||
                                                guard.rechargeState(plan).handedToWechat
                                            ) {
                                                return true
                                            }
                                            if (hasUserGesture) {
                                                launchWechatOnce(candidate)
                                            } else {
                                                pendingWechatConfirmationUrl = candidate
                                            }
                                            return true
                                        }
                                        if (!CardNavigationPolicy.isAllowedWebUrl(candidate) ||
                                            !matchesCardPlanRoute(candidate, plan.viaWebVpn)
                                        ) {
                                            if (plan.viaWebVpn) {
                                                terminateForIsolationFailure("WebVPN 模式下检测到跨站或非允许跳转，已终止本次交接并清理会话。")
                                            } else if (isMainFrame) {
                                                blockedNotice = "已拦截不受信任的外部链接，仅允许学校官方充值与收银台。"
                                            }
                                            return true
                                        }
                                        if (plan.viaWebVpn && !CardNavigationPolicy.isCardOrigin(candidate)) {
                                            terminateForIsolationFailure("WebVPN 下离开一卡通上游无法保证令牌隔离，已终止本次交接并清理会话。")
                                            return true
                                        }
                                        if (isMainFrame) {
                                            CardNavigationPolicy.extractCheckoutOrderId(candidate)?.let { orderId ->
                                                guard.recordCheckoutOrderId(plan, orderId)
                                            }
                                        }
                                        val host = Uri.parse(candidate).host?.lowercase()
                                        if (isMainFrame && (host == "ykt.ujs.edu.cn" || host == "ecardpay.ujs.edu.cn")) {
                                            refererOrigin = "https://$host/"
                                        }
                                        if (isMainFrame && host == "wx.tenpay.com") {
                                            view?.loadUrl(candidate, mapOf("Referer" to refererOrigin))
                                            return true
                                        }
                                        blockedNotice = null
                                        return false
                                    }

                                    override fun shouldInterceptRequest(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                    ): WebResourceResponse? {
                                        val candidate = request?.url?.toString().orEmpty()
                                        return when (
                                            requestGate.evaluate(
                                                candidate = candidate,
                                                isMainFrame = request?.isForMainFrame == true,
                                                isPlanStillActive = latestIsPlanActive(),
                                            )
                                        ) {
                                            CardRechargeInterceptDecision.ALLOW_NETWORK -> null
                                            CardRechargeInterceptDecision.BLOCK_INACTIVE -> blockedWebResponse()
                                            CardRechargeInterceptDecision.BLOCK_DISALLOWED -> {
                                                if (plan.viaWebVpn) {
                                                    cardCleanupScope.launch {
                                                        terminateForIsolationFailure("WebVPN 模式下拦截到跨站请求，已终止充值会话并销毁临时配置。")
                                                    }
                                                }
                                                blockedWebResponse()
                                            }
                                            CardRechargeInterceptDecision.BLOCK_WEBVPN_CROSS_UPSTREAM -> {
                                                cardCleanupScope.launch {
                                                    terminateForIsolationFailure("WebVPN 下检测到非一卡通上游请求，已终止充值会话并销毁临时配置。")
                                                }
                                                blockedWebResponse()
                                            }
                                            CardRechargeInterceptDecision.SERVE_BOOTSTRAP -> {
                                                val html = buildCardSessionBootstrapHtml(
                                                    kind = plan.kind,
                                                    accessToken = plan.accessToken,
                                                )
                                                WebResourceResponse(
                                                    "text/html",
                                                    "utf-8",
                                                    200,
                                                    "OK",
                                                    mapOf("Cache-Control" to "no-store, no-cache, must-revalidate"),
                                                    ByteArrayInputStream(html.toByteArray(Charsets.UTF_8)),
                                                )
                                            }
                                        }
                                    }

                                    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                        val started = url.orEmpty()
                                        if (started.isBlank() || started == "about:blank") return
                                        if (!CardNavigationPolicy.isAllowedWebUrl(started) ||
                                            !matchesCardPlanRoute(started, plan.viaWebVpn) ||
                                            (plan.viaWebVpn && !CardNavigationPolicy.isCardOrigin(started))
                                        ) {
                                            terminateForIsolationFailure("检测到不安全的页面跳转，已终止充值会话并清理数据。")
                                            return
                                        }
                                        CardNavigationPolicy.extractCheckoutOrderId(started)?.let { orderId ->
                                            guard.recordCheckoutOrderId(plan, orderId)
                                        }
                                        val host = Uri.parse(started).host?.lowercase()
                                        if (host == "ykt.ujs.edu.cn" || host == "ecardpay.ujs.edu.cn") {
                                            refererOrigin = "https://$host/"
                                        }
                                    }

                                    override fun onReceivedSslError(
                                        view: WebView?,
                                        handler: SslErrorHandler?,
                                        error: SslError?,
                                    ) {
                                        handler?.cancel()
                                        terminateForIsolationFailure("安全证书校验失败，已终止充值页面加载并清理会话。")
                                    }
                                }
                                hostedWebView = this
                            }
                        },
                        update = { webView ->
                            if (webView.tag !== plan) {
                                webView.tag = plan
                                if (!CardNavigationPolicy.isAllowedWebUrl(plan.targetUrl) ||
                                    !CardNavigationPolicy.isCardOrigin(plan.targetUrl) ||
                                    !matchesCardPlanRoute(plan.targetUrl, plan.viaWebVpn) ||
                                    !matchesCardPlanRoute(plan.originUrl, plan.viaWebVpn)
                                ) {
                                    terminateForIsolationFailure("充值入口未通过安全校验，已中止加载。")
                                } else if (guard.markRechargeBootstrapped(plan) && requestGate.armBootstrap()) {
                                    webView.loadUrl(plan.targetUrl)
                                }
                            }
                        },
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        UjsLoadingSkeleton(itemCount = 2)
                    }
                }
            }
        }
    }

    pendingWechatConfirmationUrl?.let { targetUrl ->
        AlertDialog(
            onDismissRequest = { pendingWechatConfirmationUrl = null },
            title = { Text("打开微信完成支付") },
            text = { Text("学校官方收银台请求拉起微信支付。请确认金额无误后前往微信，支付完成后返回核对余额。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingWechatConfirmationUrl = null
                        launchWechatOnce(targetUrl)
                    },
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("前往微信支付")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { pendingWechatConfirmationUrl = null },
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("取消")
                }
            },
        )
    }
}

@SuppressLint("SetJavaScriptEnabled")
private fun configureIsolatedCardWebView(webView: WebView) {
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

private suspend fun evaluateTokenSafely(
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
