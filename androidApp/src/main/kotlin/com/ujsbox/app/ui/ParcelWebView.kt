package com.ujsbox.app.ui

import android.annotation.SuppressLint
import android.content.Context
import android.net.http.SslError
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.SystemClock
import android.provider.Settings
import android.view.WindowManager
import android.webkit.ConsoleMessage
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.ujsbox.app.R
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsEmptyStateView
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.feature.parcel.ParcelIdentitySource
import com.ujsbox.feature.parcel.ParcelNavigationDecision
import com.ujsbox.feature.parcel.ParcelProjectionScripts
import com.ujsbox.feature.parcel.ParcelUiEvent
import com.ujsbox.feature.parcel.ParcelViewModel
import com.ujsbox.feature.parcel.ParcelWebPolicy
import com.ujsbox.feature.parcel.ParcelWebSessionPhase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.json.JSONTokener
import java.io.ByteArrayInputStream
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume

internal const val PARCEL_WEB_PROFILE = "ujsbox_parcel"
private const val PROBE_INTERVAL_MS = 700L
private const val VISIBILITY_INTERVAL_MS = 600L
private const val LOAD_TIMEOUT_MS = 25_000L
private const val POPUP_PROXY_TIMEOUT_MS = 3_000L

internal enum class ParcelWebMode {
    IDENTITY,
    OFFICIAL_PARCELS,
    MAINTENANCE_FALLBACK,
}

internal fun isParcelIsolatedProfileSupported(): Boolean = runCatching {
    WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)
}.getOrDefault(false)

/**
 * Process-scoped registry and view-independent logout coordinator for isolated parcel WebViews.
 * Scopes deduplicated cleanup tasks per (ParcelViewModel instance, logoutRequestToken) so
 * navigating away mid-logout still completes cleanly and new ViewModel instances never collide.
 */
internal object ParcelWebSessionCoordinator {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val logoutMutex = Mutex()
    private val liveWebViews = Collections.newSetFromMap(WeakHashMap<WebView, Boolean>())
    private val tasksByModel = WeakHashMap<ParcelViewModel, MutableMap<Long, Deferred<Pair<Boolean, String?>>>>()

    fun register(webView: WebView) {
        synchronized(liveWebViews) {
            liveWebViews.add(webView)
        }
    }

    fun unregister(webView: WebView) {
        synchronized(liveWebViews) {
            liveWebViews.remove(webView)
        }
    }

    fun requestLogoutCleanup(viewModel: ParcelViewModel, token: Long) {
        if (token == 0L) return
        val weakModel = WeakReference(viewModel)
        val deferred = synchronized(tasksByModel) {
            val perModel = tasksByModel.getOrPut(viewModel) { mutableMapOf() }
            // Prune obsolete tokens for this model while keeping the current token result reusable.
            perModel.keys.retainAll { it == token }
            perModel.getOrPut(token) {
                appScope.async(Dispatchers.Main.immediate) {
                    logoutMutex.withLock {
                        performIsolatedClearOnMain()
                    }
                }
            }
        }
        // Always deliver completion on Main even if the initiating Composable leaves the tree.
        appScope.launch(Dispatchers.Main.immediate) {
            val (success, message) = deferred.await()
            weakModel.get()?.onEvent(
                ParcelUiEvent.CompleteLogoutOfficialSession(
                    token = token,
                    success = success,
                    message = message,
                ),
            )
        }
    }

    private suspend fun performIsolatedClearOnMain(): Pair<Boolean, String?> = withContext(Dispatchers.Main.immediate) {
        if (!isParcelIsolatedProfileSupported()) {
            return@withContext false to "当前系统 WebView 不支持隔离存储，无法执行会话清理"
        }

        // Tear down every active parcel WebView instance before wiping isolated profile data.
        val activeViews = synchronized(liveWebViews) {
            val copy = liveWebViews.toList()
            liveWebViews.clear()
            copy
        }
        activeViews.forEach { view ->
            runCatching {
                view.stopLoading()
                view.clearHistory()
                view.clearFormData()
                view.clearCache(true)
                view.webChromeClient = null
                view.webViewClient = WebViewClient()
                view.destroy()
            }
        }

        try {
            val store = ProfileStore.getInstance()
            val profile = store.getProfile(PARCEL_WEB_PROFILE)
            if (profile != null) {
                val cookieManager = profile.cookieManager
                suspendCancellableCoroutine { continuation ->
                    cookieManager.removeAllCookies {
                        if (continuation.isActive) continuation.resume(Unit)
                    }
                }
                cookieManager.flush()
                profile.webStorage.deleteAllData()
            }
            true to null
        } catch (_: Exception) {
            false to "清理官方网页会话失败，请重试"
        }
    }
}

private data class ProbeOutcome(
    val phase: ParcelWebSessionPhase,
    val scanCodeVisible: Boolean,
)

private fun parseProbeOutcome(rawEvaluation: String?, isIdentity: Boolean): ProbeOutcome? {
    if (rawEvaluation.isNullOrBlank() || rawEvaluation == "null") return null
    return runCatching {
        val decoded = JSONTokener(rawEvaluation).nextValue()
        val jsonText = when (decoded) {
            is String -> decoded
            is JSONObject -> decoded.toString()
            else -> return null
        }
        val obj = JSONObject(jsonText)
        val phase = when (obj.optString("phase")) {
            "loading" -> ParcelWebSessionPhase.LOADING
            "login" -> ParcelWebSessionPhase.LOGIN_REQUIRED
            "challenge" -> ParcelWebSessionPhase.CHALLENGE_REQUIRED
            "ready" -> ParcelWebSessionPhase.READY
            "expired" -> if (isIdentity) ParcelWebSessionPhase.EXPIRED else ParcelWebSessionPhase.LOADING
            else -> ParcelWebSessionPhase.LOADING
        }
        val visible = isIdentity && phase == ParcelWebSessionPhase.READY && obj.optBoolean("scanCodeVisible", false)
        ProbeOutcome(phase, visible)
    }.getOrNull()
}

private fun parseBooleanEval(rawEvaluation: String?): Boolean {
    if (rawEvaluation.isNullOrBlank()) return false
    return runCatching {
        when (val decoded = JSONTokener(rawEvaluation).nextValue()) {
            is Boolean -> decoded
            is String -> decoded.equals("true", ignoreCase = true)
            else -> false
        }
    }.getOrDefault(false)
}

private fun phaseCopyFor(phase: ParcelWebSessionPhase, isIdentity: Boolean): String? = when (phase) {
    ParcelWebSessionPhase.IDLE -> null
    ParcelWebSessionPhase.LOADING -> if (isIdentity) "正在加载官方身份码…" else "正在加载官方待取包裹…"
    ParcelWebSessionPhase.LOGIN_REQUIRED -> "请在官方页面完成淘宝登录后查看"
    ParcelWebSessionPhase.CHALLENGE_REQUIRED -> "请完成官方安全验证后继续"
    ParcelWebSessionPhase.READY -> null
    ParcelWebSessionPhase.EXPIRED -> "身份码已过期，请点击刷新获取新码"
    ParcelWebSessionPhase.ERROR -> "官方页面加载失败，请点击重试"
}

private fun matchesEntryUrl(mode: ParcelWebMode, source: ParcelIdentitySource, url: String?): Boolean {
    val target = url ?: return false
    return when (mode) {
        ParcelWebMode.IDENTITY -> when (source) {
            ParcelIdentitySource.TAOBAO -> ParcelWebPolicy.isTaobaoIdentityEntry(target)
            ParcelIdentitySource.CAINIAO -> ParcelWebPolicy.isCainiaoIdentityEntry(target)
        }
        ParcelWebMode.OFFICIAL_PARCELS -> ParcelWebPolicy.isTaobaoParcelsEntry(target)
        ParcelWebMode.MAINTENANCE_FALLBACK -> false
    }
}

private fun entryUrlFor(mode: ParcelWebMode, source: ParcelIdentitySource, overrideUrl: String?): String = when (mode) {
    ParcelWebMode.IDENTITY -> when (source) {
        ParcelIdentitySource.TAOBAO -> ParcelWebPolicy.TAOBAO_IDENTITY_URL
        ParcelIdentitySource.CAINIAO -> ParcelWebPolicy.CAINIAO_IDENTITY_URL
    }
    ParcelWebMode.OFFICIAL_PARCELS -> overrideUrl?.takeIf(ParcelWebPolicy::isAllowedNavigationUrl)
        ?: ParcelWebPolicy.TAOBAO_PARCELS_URL
    ParcelWebMode.MAINTENANCE_FALLBACK -> overrideUrl?.takeIf(ParcelWebPolicy::isAllowedNavigationUrl)
        ?: ParcelWebPolicy.TAOBAO_IDENTITY_URL
}

private fun isReducedMotionEnabled(context: Context): Boolean = runCatching {
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
}.getOrDefault(false)

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun ParcelIsolatedWebView(
    mode: ParcelWebMode,
    identitySource: ParcelIdentitySource,
    overrideUrl: String? = null,
    refreshToken: Int = 0,
    active: Boolean = true,
    onReportPhase: (ParcelWebSessionPhase, String?) -> Unit = { _, _ -> },
    onReportScanVisibility: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val darkTheme = isSystemInDarkTheme()
    val reducedMotion = remember(context) { isReducedMotionEnabled(context) }
    val multiProfileSupported = remember { isParcelIsolatedProfileSupported() }
    val targetUrl = remember(mode, identitySource, overrideUrl) {
        entryUrlFor(mode, identitySource, overrideUrl)
    }

    if (!multiProfileSupported) {
        LaunchedEffect(mode, identitySource) {
            onReportPhase(
                ParcelWebSessionPhase.ERROR,
                "当前系统 WebView 不支持隔离会话存储，请更新 Android System WebView 后重试；本地取件码仍可正常使用。",
            )
            if (mode == ParcelWebMode.IDENTITY) onReportScanVisibility(false)
        }
        UjsEmptyStateView(
            iconRes = R.drawable.ic_warning,
            title = "需要支持隔离会话的 WebView",
            description = "为保证淘宝与校内会话彻底隔离，请先更新系统 Android System WebView；您仍可正常使用本机取件码与短信粘贴功能。",
            modifier = modifier,
        )
        return
    }

    var isResumed by remember { mutableStateOf(true) }
    var blockedNotice by remember(targetUrl) { mutableStateOf<String?>(null) }
    var lastPhase by remember(targetUrl) { mutableStateOf(ParcelWebSessionPhase.IDLE) }
    var loadingSince by remember(targetUrl) { mutableStateOf<Long?>(null) }
    var errorLocked by remember(targetUrl) { mutableStateOf(false) }
    var renderTerminated by remember(targetUrl) { mutableStateOf(false) }
    var activeMainFrameUrl by remember(targetUrl) { mutableStateOf<String?>(targetUrl) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var popupCleanerRef by remember { mutableStateOf<(() -> Unit)?>(null) }
    var lastAppliedRefresh by remember(targetUrl) { mutableIntStateOf(refreshToken) }
    val generation = remember { AtomicInteger(0) }
    var recreateNonce by remember { mutableIntStateOf(0) }

    val effectiveActive = active && isResumed
    val latestActive by rememberUpdatedState(effectiveActive)
    val latestDarkTheme by rememberUpdatedState(darkTheme)
    val latestReducedMotion by rememberUpdatedState(reducedMotion)
    val latestSource by rememberUpdatedState(identitySource)
    val latestReportPhase by rememberUpdatedState(onReportPhase)
    val latestReportScanVisibility by rememberUpdatedState(onReportScanVisibility)

    // Invalidate in-flight callbacks on inactive transition, and surface deferred render termination on resume.
    LaunchedEffect(effectiveActive, renderTerminated) {
        if (!effectiveActive) {
            generation.incrementAndGet()
            loadingSince = null
            if (mode == ParcelWebMode.IDENTITY) latestReportScanVisibility(false)
        } else if (renderTerminated) {
            errorLocked = true
            lastPhase = ParcelWebSessionPhase.ERROR
            latestReportPhase(ParcelWebSessionPhase.ERROR, "网页组件已停止，请点击重新加载")
            if (mode == ParcelWebMode.IDENTITY) latestReportScanVisibility(false)
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        isResumed = true
        webViewRef?.onResume()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        isResumed = false
        generation.incrementAndGet()
        loadingSince = null
        webViewRef?.onPause()
        if (mode == ParcelWebMode.IDENTITY) latestReportScanVisibility(false)
    }

    fun emitPhase(
        view: WebView?,
        token: Int?,
        phase: ParcelWebSessionPhase,
        customMessage: String? = null,
        visible: Boolean? = null,
        lockError: Boolean = false,
    ) {
        if (view != null && webViewRef !== view) return
        if (token != null && token != generation.get()) return
        if (!latestActive && phase != ParcelWebSessionPhase.IDLE) return
        if (errorLocked && phase != ParcelWebSessionPhase.ERROR) return
        if (phase == ParcelWebSessionPhase.ERROR && lockError) {
            errorLocked = true
        }
        lastPhase = phase
        loadingSince = if (phase == ParcelWebSessionPhase.LOADING) {
            loadingSince ?: SystemClock.elapsedRealtime()
        } else {
            null
        }
        latestReportPhase(phase, customMessage ?: phaseCopyFor(phase, mode == ParcelWebMode.IDENTITY))
        if (mode == ParcelWebMode.IDENTITY) {
            val scan = visible ?: false
            latestReportScanVisibility(if (phase == ParcelWebSessionPhase.READY) scan else false)
        }
    }

    // Handle explicit refresh button from host screen.
    LaunchedEffect(refreshToken, webViewRef, targetUrl) {
        if (refreshToken == lastAppliedRefresh) return@LaunchedEffect
        lastAppliedRefresh = refreshToken
        blockedNotice = null
        if (renderTerminated || webViewRef == null) {
            renderTerminated = false
            errorLocked = false
            recreateNonce += 1
            return@LaunchedEffect
        }
        val webView = webViewRef ?: return@LaunchedEffect
        val currentUrl = webView.url
        if (mode == ParcelWebMode.IDENTITY && lastPhase == ParcelWebSessionPhase.READY &&
            !errorLocked && matchesEntryUrl(mode, latestSource, currentUrl)
        ) {
            webView.evaluateJavascript("window.__ujsboxParcelRefresh && window.__ujsboxParcelRefresh();", null)
        } else {
            errorLocked = false
            activeMainFrameUrl = targetUrl
            val nextToken = generation.incrementAndGet()
            loadingSince = SystemClock.elapsedRealtime()
            emitPhase(webView, nextToken, ParcelWebSessionPhase.LOADING, visible = false)
            webView.loadUrl(targetUrl)
        }
    }

    // Periodic SPA probe & lightweight scan visibility check while active.
    LaunchedEffect(effectiveActive, targetUrl, darkTheme, reducedMotion, webViewRef, recreateNonce, errorLocked, renderTerminated) {
        val webView = webViewRef ?: return@LaunchedEffect
        if (!effectiveActive || errorLocked || renderTerminated) {
            if (mode == ParcelWebMode.IDENTITY) latestReportScanVisibility(false)
            return@LaunchedEffect
        }
        if (mode == ParcelWebMode.MAINTENANCE_FALLBACK) return@LaunchedEffect

        while (latestActive && webViewRef === webView && !errorLocked && !renderTerminated) {
            val token = generation.get()
            val currentUrl = webView.url
            if (matchesEntryUrl(mode, latestSource, currentUrl)) {
                val script = when (mode) {
                    ParcelWebMode.IDENTITY -> ParcelProjectionScripts.buildIdentityProbeAndProjectScript(
                        source = latestSource,
                        isDark = latestDarkTheme,
                        reducedMotion = latestReducedMotion,
                    )
                    ParcelWebMode.OFFICIAL_PARCELS -> ParcelProjectionScripts.buildParcelsProbeAndProjectScript(
                        isDark = latestDarkTheme,
                    )
                    ParcelWebMode.MAINTENANCE_FALLBACK -> null
                }
                if (script != null) {
                    webView.evaluateJavascript(script) { raw ->
                        if (token != generation.get() || webViewRef !== webView || !latestActive || errorLocked) {
                            return@evaluateJavascript
                        }
                        val parsed = parseProbeOutcome(raw, mode == ParcelWebMode.IDENTITY)
                        val now = SystemClock.elapsedRealtime()
                        if (parsed != null) {
                            if (parsed.phase == ParcelWebSessionPhase.LOADING) {
                                val started = loadingSince ?: now.also { loadingSince = it }
                                if (now - started >= LOAD_TIMEOUT_MS) {
                                    emitPhase(
                                        webView,
                                        token,
                                        ParcelWebSessionPhase.ERROR,
                                        "官方页面加载超时，请点击重试",
                                        visible = false,
                                        lockError = true,
                                    )
                                } else {
                                    emitPhase(webView, token, ParcelWebSessionPhase.LOADING, visible = false)
                                }
                            } else {
                                emitPhase(webView, token, parsed.phase, visible = parsed.scanCodeVisible)
                            }
                        } else {
                            val started = loadingSince
                            if (started != null && now - started >= LOAD_TIMEOUT_MS && lastPhase == ParcelWebSessionPhase.LOADING) {
                                emitPhase(
                                    webView,
                                    token,
                                    ParcelWebSessionPhase.ERROR,
                                    "官方页面响应超时，请点击重试",
                                    visible = false,
                                    lockError = true,
                                )
                            }
                        }
                    }
                }
            } else if (!currentUrl.isNullOrBlank()) {
                when (ParcelWebPolicy.classifyNavigation(currentUrl)) {
                    ParcelNavigationDecision.ALLOW_AUTH_OR_CHALLENGE -> {
                        val phase = if (currentUrl.contains("punish", ignoreCase = true) ||
                            currentUrl.contains("verify", ignoreCase = true) ||
                            currentUrl.contains("baxia", ignoreCase = true)
                        ) {
                            ParcelWebSessionPhase.CHALLENGE_REQUIRED
                        } else {
                            ParcelWebSessionPhase.LOGIN_REQUIRED
                        }
                        if (lastPhase != phase) emitPhase(webView, token, phase, visible = false)
                    }
                    ParcelNavigationDecision.ALLOW_CONTENT -> {
                        loadingSince = null
                        if (mode == ParcelWebMode.IDENTITY) latestReportScanVisibility(false)
                    }
                    ParcelNavigationDecision.BLOCK_EXTERNAL -> {
                        emitPhase(
                            webView,
                            token,
                            ParcelWebSessionPhase.ERROR,
                            "已拦截非官方页面地址，请点击重试",
                            visible = false,
                            lockError = true,
                        )
                    }
                }
            } else {
                val started = loadingSince
                if (started != null && SystemClock.elapsedRealtime() - started >= LOAD_TIMEOUT_MS &&
                    lastPhase == ParcelWebSessionPhase.LOADING
                ) {
                    emitPhase(
                        webView,
                        token,
                        ParcelWebSessionPhase.ERROR,
                        "官方页面加载超时，请点击重试",
                        visible = false,
                        lockError = true,
                    )
                }
            }

            delay(if (lastPhase == ParcelWebSessionPhase.READY) VISIBILITY_INTERVAL_MS else PROBE_INTERVAL_MS)

            if (mode == ParcelWebMode.IDENTITY && latestActive && webViewRef === webView && !errorLocked &&
                lastPhase == ParcelWebSessionPhase.READY &&
                matchesEntryUrl(mode, latestSource, webView.url)
            ) {
                val visToken = generation.get()
                webView.evaluateJavascript(ParcelProjectionScripts.SCAN_CODE_VISIBILITY_SCRIPT) { raw ->
                    if (visToken != generation.get() || webViewRef !== webView || !latestActive || errorLocked) {
                        return@evaluateJavascript
                    }
                    latestReportScanVisibility(parseBooleanEval(raw))
                }
            }
        }
    }

    DisposableEffect(targetUrl, recreateNonce) {
        onDispose {
            generation.incrementAndGet()
            loadingSince = null
            if (mode == ParcelWebMode.IDENTITY) latestReportScanVisibility(false)
            popupCleanerRef?.invoke()
            popupCleanerRef = null
            webViewRef?.let { view ->
                ParcelWebSessionCoordinator.unregister(view)
                runCatching {
                    view.stopLoading()
                    view.webChromeClient = null
                    view.webViewClient = WebViewClient()
                    view.destroy()
                }
            }
            webViewRef = null
        }
    }

    val semantic = LocalUjsSemanticColors.current
    Column(modifier = modifier.fillMaxSize()) {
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
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = notice,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = { blockedNotice = null },
                        modifier = Modifier.defaultMinSize(UjsTouchTarget.minimum, UjsTouchTarget.minimum),
                    ) {
                        Icon(painterResource(R.drawable.ic_close), stringResource(R.string.cd_close))
                    }
                }
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            androidx.compose.runtime.key(targetUrl, recreateNonce) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { viewContext ->
                        val activeNavToken = AtomicInteger(0)
                        val (created, cleanupPopups) = createIsolatedParcelWebView(
                            context = viewContext,
                            initialUrl = targetUrl,
                            onBlockedExternal = { view ->
                                if (webViewRef === view && latestActive) {
                                    blockedNotice = "已拦截非淘宝/菜鸟官方页面跳转，应用内不会拉起外部 App"
                                }
                            },
                            onPageStarted = { view, startedUrl ->
                                if (webViewRef !== view) return@createIsolatedParcelWebView
                                val token = generation.incrementAndGet()
                                activeNavToken.set(token)
                                activeMainFrameUrl = startedUrl
                                errorLocked = false
                                blockedNotice = null
                                when (ParcelWebPolicy.classifyNavigation(startedUrl)) {
                                    ParcelNavigationDecision.BLOCK_EXTERNAL -> {
                                        blockedNotice = "已拦截非淘宝/菜鸟官方页面跳转"
                                        emitPhase(
                                            view,
                                            token,
                                            ParcelWebSessionPhase.ERROR,
                                            "已拦截非官方地址，请重试",
                                            visible = false,
                                            lockError = true,
                                        )
                                    }
                                    ParcelNavigationDecision.ALLOW_AUTH_OR_CHALLENGE -> {
                                        val authPhase = if (startedUrl.contains("punish", true) ||
                                            startedUrl.contains("verify", true) ||
                                            startedUrl.contains("baxia", true)
                                        ) {
                                            ParcelWebSessionPhase.CHALLENGE_REQUIRED
                                        } else {
                                            ParcelWebSessionPhase.LOGIN_REQUIRED
                                        }
                                        emitPhase(view, token, authPhase, visible = false)
                                    }
                                    ParcelNavigationDecision.ALLOW_CONTENT -> {
                                        if (mode != ParcelWebMode.MAINTENANCE_FALLBACK) {
                                            loadingSince = SystemClock.elapsedRealtime()
                                            emitPhase(view, token, ParcelWebSessionPhase.LOADING, visible = false)
                                        }
                                    }
                                }
                            },
                            onPageFinished = { view, finishedUrl ->
                                val navToken = activeNavToken.get()
                                val matchesCurrentNav = finishedUrl == activeMainFrameUrl || finishedUrl == view.url
                                if (webViewRef !== view || !latestActive || errorLocked || !matchesCurrentNav ||
                                    navToken != generation.get()
                                ) {
                                    return@createIsolatedParcelWebView
                                }
                                runCatching {
                                    ProfileStore.getInstance().getProfile(PARCEL_WEB_PROFILE)?.cookieManager?.flush()
                                }
                                if (mode == ParcelWebMode.MAINTENANCE_FALLBACK) return@createIsolatedParcelWebView
                                if (matchesEntryUrl(mode, latestSource, finishedUrl)) {
                                    val script = when (mode) {
                                        ParcelWebMode.IDENTITY -> ParcelProjectionScripts.buildIdentityProbeAndProjectScript(
                                            source = latestSource,
                                            isDark = latestDarkTheme,
                                            reducedMotion = latestReducedMotion,
                                        )
                                        ParcelWebMode.OFFICIAL_PARCELS -> ParcelProjectionScripts.buildParcelsProbeAndProjectScript(
                                            isDark = latestDarkTheme,
                                        )
                                        ParcelWebMode.MAINTENANCE_FALLBACK -> null
                                    }
                                    if (script != null) {
                                        view.evaluateJavascript(script) { raw ->
                                            if (navToken != generation.get() || webViewRef !== view || !latestActive || errorLocked) {
                                                return@evaluateJavascript
                                            }
                                            parseProbeOutcome(raw, mode == ParcelWebMode.IDENTITY)?.let { parsed ->
                                                emitPhase(view, navToken, parsed.phase, visible = parsed.scanCodeVisible)
                                            }
                                        }
                                    }
                                }
                            },
                            onError = { view, failingUrl, fixedMessage ->
                                val navToken = activeNavToken.get()
                                val matchesCurrentNav = failingUrl == null ||
                                    failingUrl == activeMainFrameUrl ||
                                    failingUrl == view.url
                                if (webViewRef !== view || !latestActive || !matchesCurrentNav ||
                                    navToken != generation.get()
                                ) {
                                    return@createIsolatedParcelWebView
                                }
                                emitPhase(view, navToken, ParcelWebSessionPhase.ERROR, fixedMessage, visible = false, lockError = true)
                            },
                            onRenderGone = { view ->
                                if (webViewRef !== view) return@createIsolatedParcelWebView
                                ParcelWebSessionCoordinator.unregister(view)
                                webViewRef = null
                                loadingSince = null
                                renderTerminated = true
                                errorLocked = true
                                lastPhase = ParcelWebSessionPhase.ERROR
                                generation.incrementAndGet()
                                if (latestActive) {
                                    latestReportPhase(ParcelWebSessionPhase.ERROR, "网页组件已停止，请点击重新加载")
                                    if (mode == ParcelWebMode.IDENTITY) latestReportScanVisibility(false)
                                }
                            },
                        )
                        webViewRef = created
                        popupCleanerRef = cleanupPopups
                        ParcelWebSessionCoordinator.register(created)
                        activeMainFrameUrl = targetUrl
                        renderTerminated = false
                        errorLocked = false
                        val initToken = generation.incrementAndGet()
                        activeNavToken.set(initToken)
                        if (mode != ParcelWebMode.MAINTENANCE_FALLBACK) {
                            loadingSince = SystemClock.elapsedRealtime()
                            emitPhase(created, initToken, ParcelWebSessionPhase.LOADING, visible = false)
                        }
                        created.loadUrl(targetUrl)
                        created
                    },
                    update = { view ->
                        if (effectiveActive) view.onResume() else view.onPause()
                    },
                )
            }

            if (lastPhase == ParcelWebSessionPhase.ERROR && mode != ParcelWebMode.MAINTENANCE_FALLBACK) {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(UjsSpacing.lg),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        UjsEmptyStateView(
                            iconRes = R.drawable.ic_warning,
                            title = "官方页面暂不可用",
                            description = "请检查网络连接后重试；若持续异常，可在下方查看或手动录入本机取件码。",
                            actionLabel = "重新加载",
                            onAction = {
                                blockedNotice = null
                                renderTerminated = false
                                errorLocked = false
                                recreateNonce += 1
                            },
                        )
                    }
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
private fun createIsolatedParcelWebView(
    context: Context,
    initialUrl: String,
    onBlockedExternal: (WebView) -> Unit,
    onPageStarted: (WebView, String) -> Unit,
    onPageFinished: (WebView, String) -> Unit,
    onError: (WebView, String?, String) -> Unit,
    onRenderGone: (WebView) -> Unit,
): Pair<WebView, () -> Unit> {
    val mainHandler = Handler(Looper.getMainLooper())
    val activePopups = mutableSetOf<WebView>()

    fun destroyPopup(popup: WebView) {
        if (!activePopups.remove(popup)) return
        ParcelWebSessionCoordinator.unregister(popup)
        runCatching {
            popup.stopLoading()
            popup.webChromeClient = null
            popup.webViewClient = WebViewClient()
            popup.destroy()
        }
    }

    fun cleanupAllPopups() {
        mainHandler.removeCallbacksAndMessages(null)
        activePopups.toList().forEach(::destroyPopup)
    }

    val webView = WebView(context).apply {
        val isolatedWebView = this
        // Assign isolated profile BEFORE configuring settings or loading any URL.
        WebViewCompat.setProfile(isolatedWebView, PARCEL_WEB_PROFILE)
        ProfileStore.getInstance().getOrCreateProfile(PARCEL_WEB_PROFILE).cookieManager.apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(isolatedWebView, true)
        }
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        settings.setSupportZoom(false)
        settings.builtInZoomControls = false
        settings.displayZoomControls = false
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.setSupportMultipleWindows(true)

        webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest?) {
                request?.deny()
            }

            override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean = true

            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message?,
            ): Boolean {
                val hostView = view ?: return false
                // Fast-path ONLY genuine anchor links (strictly GET) without allocating a proxy WebView.
                val hit = hostView.hitTestResult
                val isAnchorLink = hit.type == WebView.HitTestResult.SRC_ANCHOR_TYPE ||
                    hit.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE
                val hitExtra = hit.extra
                if (isAnchorLink && !hitExtra.isNullOrBlank()) {
                    if (ParcelWebPolicy.classifyNavigation(hitExtra) != ParcelNavigationDecision.BLOCK_EXTERNAL) {
                        hostView.loadUrl(hitExtra)
                    } else {
                        onBlockedExternal(hostView)
                    }
                    return false
                }
                val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                // Script-initiated window.open: JS-disabled proxy that ONLY forwards verified GET requests.
                // Non-GET (POST) or method-unknown loads are strictly blocked and never forwarded.
                val proxy = WebView(context).apply {
                    val proxyView = this
                    WebViewCompat.setProfile(proxyView, PARCEL_WEB_PROFILE)
                    settings.javaScriptEnabled = false
                    settings.domStorageEnabled = false
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            popup: WebView?,
                            request: WebResourceRequest?,
                        ): Boolean {
                            proxyView.stopLoading()
                            val candidate = request?.url?.toString()
                            val isVerifiedGet = request?.method.equals("GET", ignoreCase = true)
                            if (isVerifiedGet && !candidate.isNullOrBlank() &&
                                ParcelWebPolicy.classifyNavigation(candidate) != ParcelNavigationDecision.BLOCK_EXTERNAL
                            ) {
                                hostView.loadUrl(candidate)
                            } else {
                                onBlockedExternal(hostView)
                            }
                            destroyPopup(proxyView)
                            return true
                        }

                        override fun shouldInterceptRequest(
                            popup: WebView?,
                            request: WebResourceRequest?,
                        ): WebResourceResponse? {
                            if (request?.isForMainFrame == true) {
                                val candidate = request.url?.toString().orEmpty()
                                val isVerifiedGet = request.method.equals("GET", ignoreCase = true)
                                mainHandler.post {
                                    proxyView.stopLoading()
                                    if (isVerifiedGet &&
                                        ParcelWebPolicy.classifyNavigation(candidate) != ParcelNavigationDecision.BLOCK_EXTERNAL
                                    ) {
                                        hostView.loadUrl(candidate)
                                    } else {
                                        onBlockedExternal(hostView)
                                    }
                                    destroyPopup(proxyView)
                                }
                                return WebResourceResponse(
                                    "text/plain",
                                    "UTF-8",
                                    403,
                                    "Blocked",
                                    emptyMap(),
                                    ByteArrayInputStream(ByteArray(0)),
                                )
                            }
                            return null
                        }

                        override fun onPageStarted(
                            popup: WebView?,
                            url: String?,
                            favicon: android.graphics.Bitmap?,
                        ) {
                            if (url.isNullOrBlank() || url == "about:blank") return
                            // onPageStarted does not expose HTTP method; never forward blindly.
                            proxyView.stopLoading()
                            onBlockedExternal(hostView)
                            destroyPopup(proxyView)
                        }
                    }
                }
                activePopups.add(proxy)
                ParcelWebSessionCoordinator.register(proxy)
                mainHandler.postDelayed({ destroyPopup(proxy) }, POPUP_PROXY_TIMEOUT_MS)
                transport.webView = proxy
                resultMsg.sendToTarget()
                return true
            }
        }

        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val candidate = request?.url?.toString().orEmpty()
                return if (ParcelWebPolicy.classifyNavigation(candidate) == ParcelNavigationDecision.BLOCK_EXTERNAL) {
                    onBlockedExternal(isolatedWebView)
                    true
                } else {
                    false
                }
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                val target = url ?: return
                if (ParcelWebPolicy.classifyNavigation(target) == ParcelNavigationDecision.BLOCK_EXTERNAL) {
                    view?.stopLoading()
                    onBlockedExternal(isolatedWebView)
                    return
                }
                onPageStarted(isolatedWebView, target)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                if (view != null && url != null) onPageFinished(isolatedWebView, url)
            }

            override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
                handler?.cancel()
                onError(isolatedWebView, error?.url, "官方页面安全连接校验失败，请检查网络或系统时间后重试")
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?,
            ) {
                if (request?.isForMainFrame == true) {
                    onError(isolatedWebView, request.url?.toString(), "官方页面暂时无法连接，请检查网络后重试")
                }
            }

            override fun onReceivedHttpError(
                view: WebView?,
                request: WebResourceRequest?,
                errorResponse: WebResourceResponse?,
            ) {
                if (request?.isForMainFrame == true && (errorResponse?.statusCode ?: 0) >= 400) {
                    onError(isolatedWebView, request.url?.toString(), "官方页面暂时返回异常，请稍后重试")
                }
            }

            override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                cleanupAllPopups()
                onRenderGone(isolatedWebView)
                return true
            }
        }

        if (ParcelWebPolicy.classifyNavigation(initialUrl) == ParcelNavigationDecision.BLOCK_EXTERNAL) {
            onBlockedExternal(isolatedWebView)
        }
    }
    return webView to ::cleanupAllPopups
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ParcelIsolatedFallbackDialog(
    url: String,
    title: String,
    onDismiss: () -> Unit,
) {
    val safeUrl = remember(url) {
        url.takeIf(ParcelWebPolicy::isAllowedNavigationUrl) ?: ParcelWebPolicy.TAOBAO_IDENTITY_URL
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = false,
        ),
    ) {
        // Protect fallback identity page in screenshots and Android Recents snapshots.
        val dialogWindow = (LocalView.current.parent as? DialogWindowProvider)?.window
        DisposableEffect(dialogWindow) {
            dialogWindow?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            onDispose {
                dialogWindow?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
        ParcelWindowProtectionEffect(secureEnabled = true, boostBrightness = false)

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            topBar = {
                TopAppBar(
                    title = { Text(title, style = MaterialTheme.typography.titleMedium) },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                        titleContentColor = MaterialTheme.colorScheme.onSurface,
                    ),
                    navigationIcon = {
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.defaultMinSize(UjsTouchTarget.minimum, UjsTouchTarget.minimum),
                        ) {
                            Icon(painterResource(R.drawable.ic_close), stringResource(R.string.cd_close))
                        }
                    },
                )
            },
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                ParcelIsolatedWebView(
                    mode = ParcelWebMode.MAINTENANCE_FALLBACK,
                    identitySource = ParcelIdentitySource.TAOBAO,
                    overrideUrl = safeUrl,
                    active = true,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}
