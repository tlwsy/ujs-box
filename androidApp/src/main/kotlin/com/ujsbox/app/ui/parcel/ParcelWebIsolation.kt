package com.ujsbox.app.ui.parcel

import android.annotation.SuppressLint
import android.content.Context
import android.net.http.SslError
import android.os.Handler
import android.os.Looper
import android.os.Message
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
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.ujsbox.feature.parcel.ParcelNavigationDecision
import com.ujsbox.feature.parcel.ParcelSessionCookie
import com.ujsbox.feature.parcel.ParcelUiEvent
import com.ujsbox.feature.parcel.ParcelViewModel
import com.ujsbox.feature.parcel.ParcelWebPolicy
import java.io.ByteArrayInputStream
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.WeakHashMap
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal const val PARCEL_WEB_PROFILE = "ujsbox_parcel"
private const val POPUP_PROXY_TIMEOUT_MS = 3_000L
private const val PARCEL_COOKIE_WIPE_TIMEOUT_MS = 4_000L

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

    /**
     * Reads session cookies ONLY from the isolated [PARCEL_WEB_PROFILE] profile for allowlisted
     * Taobao/Cainiao origins. Never reads the default CookieManager or logs cookie values.
     */
    fun extractIsolatedTaobaoCookies(): List<ParcelSessionCookie> {
        if (!isParcelIsolatedProfileSupported()) return emptyList()
        return runCatching {
            val cookieManager = ProfileStore.getInstance().getProfile(PARCEL_WEB_PROFILE)?.cookieManager
                ?: return@runCatching emptyList()
            cookieManager.flush()
            val origins = listOf(
                "https://h5api.m.taobao.com/" to ".taobao.com",
                "https://acs.m.taobao.com/" to ".taobao.com",
                "https://pages-fast.m.taobao.com/" to ".taobao.com",
                "https://m.taobao.com/" to ".taobao.com",
                "https://login.m.taobao.com/" to ".taobao.com",
                "https://taobao.com/" to ".taobao.com",
                "https://page.cainiao.com/" to ".cainiao.com",
            )
            val dedup = LinkedHashMap<Pair<String, String>, ParcelSessionCookie>()
            for ((origin, domain) in origins) {
                val rawHeader = cookieManager.getCookie(origin) ?: continue
                rawHeader.split(';').forEach { segment ->
                    val eq = segment.indexOf('=')
                    if (eq <= 0) return@forEach
                    val name = segment.substring(0, eq).trim()
                    val value = segment.substring(eq + 1).trim()
                    if (name.isEmpty() || value.isEmpty()) return@forEach
                    dedup[domain to name] = ParcelSessionCookie(
                        name = name,
                        value = value,
                        domain = domain,
                        path = "/",
                        secure = true,
                    )
                }
            }
            dedup.values.toList()
        }.getOrDefault(emptyList())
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

    suspend fun clearIsolatedSession(): Pair<Boolean, String?> = logoutMutex.withLock {
        performIsolatedClearOnMain()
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
                val cookiesCleared = withTimeoutOrNull(PARCEL_COOKIE_WIPE_TIMEOUT_MS) {
                    suspendCancellableCoroutine { continuation ->
                        cookieManager.removeAllCookies {
                            if (continuation.isActive) continuation.resume(true)
                        }
                    }
                } == true
                cookieManager.flush()
                profile.webStorage.deleteAllData()
                if (!cookiesCleared) {
                    return@withContext false to "清理官方网页会话超时，请重试"
                }
            }
            true to null
        } catch (_: Exception) {
            false to "清理官方网页会话失败，请重试"
        }
    }
}

private fun isNoOpJavascriptHref(raw: String): Boolean {
    val normalized = raw.trim().lowercase()
    return normalized == "javascript:void(0)" ||
        normalized == "javascript:void(0);" ||
        normalized == "javascript:;" ||
        normalized == "javascript:"
}

@SuppressLint("SetJavaScriptEnabled")
internal fun createIsolatedParcelWebView(
    context: Context,
    initialUrl: String,
    onBlockedExternal: (WebView, String) -> Unit,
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
                    if (isNoOpJavascriptHref(hitExtra) || hitExtra.equals("about:blank", ignoreCase = true)) {
                        return false
                    }
                    val upgraded = ParcelWebPolicy.upgradeAllowedHttpUrl(hitExtra)
                    when {
                        upgraded != null -> hostView.loadUrl(upgraded)
                        ParcelWebPolicy.classifyNavigation(hitExtra) != ParcelNavigationDecision.BLOCK_EXTERNAL ->
                            hostView.loadUrl(hitExtra)
                        else -> onBlockedExternal(hostView, ParcelWebPolicy.formatBlockedNotice(hitExtra))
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
                            if (candidate != null && (isNoOpJavascriptHref(candidate) || candidate.equals("about:blank", true))) {
                                destroyPopup(proxyView)
                                return true
                            }
                            val upgraded = candidate?.let(ParcelWebPolicy::upgradeAllowedHttpUrl)
                            if (isVerifiedGet && upgraded != null) {
                                hostView.loadUrl(upgraded)
                            } else if (isVerifiedGet && !candidate.isNullOrBlank() &&
                                ParcelWebPolicy.classifyNavigation(candidate) != ParcelNavigationDecision.BLOCK_EXTERNAL
                            ) {
                                hostView.loadUrl(candidate)
                            } else {
                                onBlockedExternal(hostView, ParcelWebPolicy.formatBlockedNotice(candidate.orEmpty()))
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
                                    if (!isNoOpJavascriptHref(candidate) && !candidate.equals("about:blank", true)) {
                                        val upgraded = ParcelWebPolicy.upgradeAllowedHttpUrl(candidate)
                                        if (isVerifiedGet && upgraded != null) {
                                            hostView.loadUrl(upgraded)
                                        } else if (isVerifiedGet &&
                                            ParcelWebPolicy.classifyNavigation(candidate) != ParcelNavigationDecision.BLOCK_EXTERNAL
                                        ) {
                                            hostView.loadUrl(candidate)
                                        } else {
                                            onBlockedExternal(hostView, ParcelWebPolicy.formatBlockedNotice(candidate))
                                        }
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
                            onBlockedExternal(hostView, ParcelWebPolicy.formatBlockedNotice(url))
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
                val isMainFrame = request?.isForMainFrame ?: true
                if (isNoOpJavascriptHref(candidate)) return true
                if (!isMainFrame) {
                    if (candidate.equals("about:blank", ignoreCase = true)) return false
                    return ParcelWebPolicy.classifyNavigation(candidate) == ParcelNavigationDecision.BLOCK_EXTERNAL
                }
                val upgraded = ParcelWebPolicy.upgradeAllowedHttpUrl(candidate)
                if (upgraded != null) {
                    view?.loadUrl(upgraded)
                    return true
                }
                return if (ParcelWebPolicy.classifyNavigation(candidate) == ParcelNavigationDecision.BLOCK_EXTERNAL) {
                    onBlockedExternal(isolatedWebView, ParcelWebPolicy.formatBlockedNotice(candidate))
                    true
                } else {
                    false
                }
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                val target = url ?: return
                val upgraded = ParcelWebPolicy.upgradeAllowedHttpUrl(target)
                if (upgraded != null) {
                    view?.stopLoading()
                    view?.loadUrl(upgraded)
                    return
                }
                if (ParcelWebPolicy.classifyNavigation(target) == ParcelNavigationDecision.BLOCK_EXTERNAL) {
                    view?.stopLoading()
                    onBlockedExternal(isolatedWebView, ParcelWebPolicy.formatBlockedNotice(target))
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
            onBlockedExternal(isolatedWebView, ParcelWebPolicy.formatBlockedNotice(initialUrl))
        }
    }
    return webView to ::cleanupAllPopups
}
