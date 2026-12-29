package com.ujsbox.app.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.http.SslError
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.GeolocationPermissions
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
import java.io.ByteArrayInputStream
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import com.ujsbox.app.R
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsLoadingSkeleton
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.core.common.DiagnosticLogStore
import com.ujsbox.schoolauth.CampusAuthUiState
import com.ujsbox.schoolauth.CampusSessionClient
import com.ujsbox.schoolauth.CampusWebLoginDiagnostics
import com.ujsbox.schoolauth.SyncedWebCookie
import com.ujsbox.schoolauth.WebLoginFrameKind
import com.ujsbox.schoolauth.WebLoginNavigationPhase

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun CampusInteractiveWebLoginDialog(
    challenge: CampusAuthUiState.WebLoginRequired,
    campusSessionClient: CampusSessionClient,
    onComplete: (String, List<SyncedWebCookie>) -> Unit,
    onCancel: () -> Unit,
    diagnostics: DiagnosticLogStore? = null,
    submitGate: CampusAuthWebSubmitGate = remember(challenge.loginUrl, challenge.viaWebVpn) {
        CampusAuthWebSubmitGate()
    },
) {
    val semantic = LocalUjsSemanticColors.current
    val challengeKey = challenge.loginUrl to challenge.viaWebVpn
    val sessionAcquisition = remember(challengeKey) { AndroidXCampusAuthWebIsolationEngine.acquireSession() }
    val webSession = (sessionAcquisition as? CampusAuthWebSessionAcquisition.Ready)?.handle
    var cookiesCleared by remember(challengeKey) { mutableStateOf(false) }
    var initFailed by remember(challengeKey) { mutableStateOf(webSession == null) }
    var sessionTerminated by remember(challengeKey) { mutableStateOf(false) }
    var blockedNotice by remember(challengeKey) {
        mutableStateOf(if (webSession == null) "独立认证容器初始化失败，请关闭后重试" else null)
    }
    var blockedDetail by remember(challengeKey) { mutableStateOf<String?>(null) }
    var sessionEnded by remember(challengeKey) { mutableStateOf(false) }
    var hostedWebView by remember(challengeKey) { mutableStateOf<WebView?>(null) }
    val activeWebViewRef = remember(challengeKey) { AtomicReference<WebView?>(null) }
    val sessionActive = remember(challengeKey) { AtomicBoolean(false) }
    val disposed = remember(challengeKey) { AtomicBoolean(false) }
    val destroyedViews = remember(challengeKey) { Collections.newSetFromMap(WeakHashMap<WebView, Boolean>()) }
    val validatedWebVpnCasPaths = remember(challengeKey) { linkedSetOf<String>() }

    fun destroyViewOnce(view: WebView, renderProcessGone: Boolean) {
        if (!destroyedViews.add(view)) return
        if (renderProcessGone) {
            destroyRenderGoneCampusWebView(view)
        } else {
            destroyActiveCampusWebView(view)
        }
    }

    fun recordWebVpnCasPath(url: String) {
        if (!challenge.viaWebVpn) return
        extractValidatedWebVpnCasPath(url, campusSessionClient)?.let { validatedWebVpnCasPaths += it }
    }

    fun launchSessionCleanup(
        completedNotice: String? = null,
        failedNotice: String? = null,
    ) {
        val handle = webSession
        if (handle == null) {
            if (completedNotice != null && !disposed.get()) {
                blockedNotice = completedNotice
            }
            return
        }
        campusAuthCleanupScope.launch {
            val cleaned = runCatching { handle.cleanup() }.getOrDefault(false)
            if (!disposed.get()) {
                val updated = if (cleaned) completedNotice else failedNotice
                if (updated != null) {
                    blockedNotice = updated
                }
            }
        }
    }

    fun terminateSession(
        pendingReason: String,
        completedReason: String,
        failedCleanupReason: String,
        targetView: WebView? = null,
        renderProcessGone: Boolean = false,
        destroyTargetImmediately: Boolean = true,
    ) {
        submitGate.blockSubmission()
        sessionActive.set(false)
        sessionEnded = true
        sessionTerminated = true
        cookiesCleared = false
        blockedNotice = if (webSession != null) pendingReason else completedReason
        blockedDetail = null
        validatedWebVpnCasPaths.clear()

        val activeView = activeWebViewRef.getAndSet(null)
        val trackedView = hostedWebView
        hostedWebView = null
        if (destroyTargetImmediately) {
            val viewToDestroy = targetView ?: activeView ?: trackedView
            if (viewToDestroy != null) {
                destroyViewOnce(viewToDestroy, renderProcessGone)
            }
            if (activeView != null && activeView !== viewToDestroy) {
                destroyViewOnce(activeView, renderProcessGone = false)
            }
        }
        launchSessionCleanup(
            completedNotice = completedReason,
            failedNotice = failedCleanupReason,
        )
    }

    fun closeForCancel() {
        if (!submitGate.tryCloseForCancel()) return
        sessionActive.set(false)
        sessionEnded = true
        activeWebViewRef.get()?.let { runCatching { it.stopLoading() } }
        onCancel()
    }

    LaunchedEffect(challengeKey) {
        cookiesCleared = false
        sessionTerminated = false
        sessionActive.set(false)
        validatedWebVpnCasPaths.clear()
        val handle = webSession
        if (handle == null) {
            submitGate.blockSubmission()
            initFailed = true
            blockedNotice = "独立认证容器初始化失败，请关闭后重试"
            return@LaunchedEffect
        }
        if (!campusSessionClient.isAllowedWebLoginUrl(challenge.loginUrl, challenge.viaWebVpn)) {
            initFailed = true
            terminateSession(
                pendingReason = "无效的学校认证页面地址，正在清理临时会话…",
                completedReason = "无效的学校认证页面地址，已清理本次临时会话，请关闭后重试。",
                failedCleanupReason = "无效的学校认证页面地址，且临时会话清理未完成，建议重试或重启应用后再试。",
            )
            return@LaunchedEffect
        }
        val cleared = handle.clearState()
        if (!cleared) {
            initFailed = true
            terminateSession(
                pendingReason = "认证容器历史会话清理失败，正在释放临时会话…",
                completedReason = "认证容器历史会话清理失败，请关闭后重试。",
                failedCleanupReason = "认证容器历史会话清理失败，且临时会话释放未完成，建议重试或重启应用后再试。",
            )
            return@LaunchedEffect
        }
        initFailed = false
        cookiesCleared = true
    }

    DisposableEffect(challengeKey) {
        onDispose {
            disposed.set(true)
            submitGate.closeForCancel()
            sessionActive.set(false)
            sessionEnded = true
            validatedWebVpnCasPaths.clear()
            val viewToDestroy = activeWebViewRef.getAndSet(null) ?: hostedWebView
            hostedWebView = null
            if (viewToDestroy != null) {
                destroyViewOnce(viewToDestroy, renderProcessGone = false)
            }
            launchSessionCleanup()
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "统一身份认证（滑动验证）",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = if (challenge.viaWebVpn) "WebVPN 网关通道" else "校内直连通道",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                ),
                navigationIcon = {
                    IconButton(
                        onClick = ::closeForCancel,
                        modifier = Modifier.defaultMinSize(
                            minWidth = UjsTouchTarget.minimum,
                            minHeight = UjsTouchTarget.minimum,
                        ),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_close),
                            contentDescription = stringResource(R.string.cd_close),
                        )
                    }
                },
                actions = {
                    TextButton(
                        enabled = cookiesCleared &&
                            !initFailed &&
                            !sessionTerminated &&
                            !sessionEnded &&
                            !submitGate.submitBlocked &&
                            webSession != null,
                        onClick = {
                            val handle = webSession ?: return@TextButton
                            if (!cookiesCleared ||
                                initFailed ||
                                sessionTerminated ||
                                !sessionActive.get() ||
                                submitGate.closed ||
                                submitGate.submitBlocked
                            ) return@TextButton
                            val activeUrl = activeWebViewRef.get()?.url?.trim().orEmpty()
                            if (activeUrl.isBlank() ||
                                !campusSessionClient.isAllowedWebLoginUrl(activeUrl, challenge.viaWebVpn)
                            ) {
                                blockedNotice = "当前认证页面尚未就绪或地址不受信任，暂不可同步"
                                return@TextButton
                            }
                            val cookies = runCatching {
                                val cookieManager = handle.cookieManager
                                cookieManager.flush()
                                captureNativeCampusCookies(
                                    cookieManager = cookieManager,
                                    viaWebVpn = challenge.viaWebVpn,
                                    loginUrl = challenge.loginUrl,
                                    currentUrl = activeUrl,
                                    validatedWebVpnCasPaths = validatedWebVpnCasPaths.toSet(),
                                )
                            }.getOrNull()
                            if (cookies == null) {
                                terminateSession(
                                    pendingReason = "认证会话状态已失效，正在清理临时会话…",
                                    completedReason = "认证会话状态已失效，已清理本次临时会话，请关闭后重试。",
                                    failedCleanupReason = "认证会话状态已失效，且临时会话清理未完成，建议重试或重启应用后再试。",
                                )
                                return@TextButton
                            }
                            if (!submitGate.tryBeginSubmit()) return@TextButton
                            sessionActive.set(false)
                            sessionEnded = true
                            onComplete(activeUrl, cookies)
                        },
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text("完成同步")
                    }
                },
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
                    text = "请在下方页面输入账号密码并拖动滑块完成验证；登录成功后会自动同步会话，如未自动跳转请点右上角「完成同步」。",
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
                    Column(
                        modifier = Modifier.padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.sm),
                    ) {
                        Text(
                            text = notice,
                            style = MaterialTheme.typography.bodySmall,
                        )
                        blockedDetail?.let { detail ->
                            Text(
                                text = detail,
                                style = MaterialTheme.typography.labelSmall,
                                color = semantic.onWarningContainer.copy(alpha = 0.85f),
                            )
                        }
                    }
                }
            }

            if (initFailed || sessionTerminated) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(UjsSpacing.lg),
                    contentAlignment = Alignment.Center,
                ) {
                    Button(
                        onClick = ::closeForCancel,
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text("关闭并返回")
                    }
                }
            } else if (cookiesCleared && webSession != null) {
                AndroidView(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    factory = { context ->
                        WebView(context).apply {
                            val currentView = this
                            val attached = runCatching { webSession.attach(currentView) }.getOrDefault(false)
                            if (!attached) {
                                detachUnattachedCampusWebView(currentView)
                                initFailed = true
                                terminateSession(
                                    pendingReason = "独立认证容器绑定失败，正在清理临时会话…",
                                    completedReason = "独立认证容器绑定失败，已清理本次临时会话，请关闭后重试。",
                                    failedCleanupReason = "独立认证容器绑定失败，且临时会话清理未完成，建议重试或重启应用后再试。",
                                    targetView = null,
                                    renderProcessGone = false,
                                    destroyTargetImmediately = false,
                                )
                                return@apply
                            }
                            activeWebViewRef.set(currentView)
                            hostedWebView = currentView
                            sessionActive.set(true)
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            settings.setSupportMultipleWindows(false)
                            webChromeClient = createRestrictedCampusWebChromeClient()
                            webViewClient = createCampusAuthWebViewClient(
                                currentView = currentView,
                                viaWebVpn = challenge.viaWebVpn,
                                loginUrl = challenge.loginUrl,
                                campusSessionClient = campusSessionClient,
                                diagnostics = diagnostics,
                                webSession = webSession,
                                submitGate = submitGate,
                                activeWebViewRef = activeWebViewRef,
                                sessionActive = sessionActive,
                                onNotice = { notice, detail ->
                                    blockedNotice = notice
                                    blockedDetail = detail
                                },
                                onRecordWebVpnCasPath = ::recordWebVpnCasPath,
                                snapshotValidatedCasPaths = { validatedWebVpnCasPaths.toSet() },
                                onAutoComplete = { landedUrl, cookies ->
                                    if (!submitGate.tryBeginSubmit()) return@createCampusAuthWebViewClient
                                    sessionActive.set(false)
                                    sessionEnded = true
                                    onComplete(landedUrl, cookies)
                                },
                                onSslFailure = { failedView ->
                                    terminateSession(
                                        pendingReason = "学校认证页面安全证书校验失败，已终止连接，正在清理临时会话…",
                                        completedReason = "学校认证页面安全证书校验失败，已终止连接并清理临时会话，请关闭后检查网络或系统时间再试。",
                                        failedCleanupReason = "学校认证页面安全证书校验失败，已终止连接，但临时会话清理未完成，建议重试或重启应用后再试。",
                                        targetView = failedView,
                                        renderProcessGone = false,
                                    )
                                },
                                onRenderGoneActive = { deadView ->
                                    terminateSession(
                                        pendingReason = "认证网页渲染进程异常退出，正在清理临时会话…",
                                        completedReason = "认证网页渲染进程异常退出，已清理本次临时会话，请关闭后重试。",
                                        failedCleanupReason = "认证网页渲染进程异常退出，且临时会话清理未完成，建议重试或重启应用后再试。",
                                        targetView = deadView,
                                        renderProcessGone = true,
                                    )
                                },
                                onRenderGoneStale = { deadView ->
                                    destroyViewOnce(deadView, renderProcessGone = true)
                                },
                            )
                        }
                    },
                    update = { webView ->
                        if (!initFailed &&
                            !sessionTerminated &&
                            sessionActive.get() &&
                            activeWebViewRef.get() === webView &&
                            !submitGate.closed &&
                            !submitGate.submitBlocked &&
                            webView.tag != challengeKey
                        ) {
                            webView.tag = challengeKey
                            if (campusSessionClient.isAllowedWebLoginUrl(challenge.loginUrl, challenge.viaWebVpn)) {
                                blockedNotice = null
                                blockedDetail = null
                                recordWebVpnCasPath(challenge.loginUrl)
                                webView.loadUrl(challenge.loginUrl)
                            } else {
                                terminateSession(
                                    pendingReason = "无效的学校认证页面地址，正在清理临时会话…",
                                    completedReason = "无效的学校认证页面地址，已清理本次临时会话，请关闭后重试。",
                                    failedCleanupReason = "无效的学校认证页面地址，且临时会话清理未完成，建议重试或重启应用后再试。",
                                    targetView = webView,
                                    renderProcessGone = false,
                                )
                            }
                        }
                    },
                    onRelease = { releasedView ->
                        if (activeWebViewRef.get() === releasedView) {
                            activeWebViewRef.set(null)
                        }
                        if (hostedWebView === releasedView) {
                            hostedWebView = null
                        }
                        destroyViewOnce(releasedView, renderProcessGone = false)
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

internal fun createRestrictedCampusWebChromeClient(): WebChromeClient = object : WebChromeClient() {
    override fun onPermissionRequest(request: PermissionRequest?) {
        request?.deny()
    }

    override fun onGeolocationPermissionsShowPrompt(
        origin: String?,
        callback: GeolocationPermissions.Callback?,
    ) {
        callback?.invoke(origin, false, false)
    }

    override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean = true
}

internal fun createCampusAuthWebViewClient(
    currentView: WebView,
    viaWebVpn: Boolean,
    loginUrl: String,
    campusSessionClient: CampusSessionClient,
    webSession: CampusAuthWebSessionHandle,
    submitGate: CampusAuthWebSubmitGate,
    activeWebViewRef: AtomicReference<WebView?>,
    sessionActive: AtomicBoolean,
    onNotice: (String?, String?) -> Unit,
    onRecordWebVpnCasPath: (String) -> Unit,
    snapshotValidatedCasPaths: () -> Set<String>,
    onAutoComplete: (String, List<SyncedWebCookie>) -> Unit,
    onSslFailure: (WebView) -> Unit,
    onRenderGoneActive: (WebView) -> Unit,
    onRenderGoneStale: (WebView) -> Unit,
    diagnostics: DiagnosticLogStore? = null,
): WebViewClient = object : WebViewClient() {
    private val currentPhase = AtomicReference(WebLoginNavigationPhase.OPEN_PAGE)

    private fun advancePhaseForRequest(url: String, method: String?, isMainFrame: Boolean) {
        val lower = url.lowercase()
        when {
            lower.contains("slidercaptcha") || lower.contains("needcaptcha") || lower.contains("verifyslider") -> {
                currentPhase.set(WebLoginNavigationPhase.SLIDER_CAPTCHA)
            }
            isMainFrame && method.equals("POST", ignoreCase = true) -> {
                currentPhase.set(WebLoginNavigationPhase.SUBMIT_LOGIN)
            }
            isMainFrame && currentPhase.get() == WebLoginNavigationPhase.SUBMIT_LOGIN &&
                method.equals("GET", ignoreCase = true) -> {
                currentPhase.set(WebLoginNavigationPhase.POST_LOGIN_CALLBACK)
            }
        }
    }

    private fun recordBlocked(
        url: String?,
        method: String?,
        frameKind: WebLoginFrameKind,
        callbackSource: String,
    ) {
        CampusWebLoginDiagnostics.recordBlockedNavigation(
            diagnostics = diagnostics,
            platform = "Android",
            viaWebVpn = viaWebVpn,
            frameKind = frameKind,
            method = method,
            phase = currentPhase.get(),
            rawUrl = url,
            callbackSource = callbackSource,
        )
    }

    private fun isCurrentActive(view: WebView?): Boolean =
        view != null &&
            view === currentView &&
            activeWebViewRef.get() === currentView &&
            sessionActive.get()

    override fun shouldOverrideUrlLoading(
        view: WebView?,
        request: WebResourceRequest?,
    ): Boolean {
        if (!isCurrentActive(view)) return true
        val candidate = request?.url?.toString().orEmpty()
        val isMainFrame = request?.isForMainFrame != false
        advancePhaseForRequest(candidate, request?.method, isMainFrame)
        val unwrapped = if (isMainFrame && request?.method.equals("GET", ignoreCase = true)) {
            campusSessionClient.unwrapWebVpnLoginCallbackUrl(candidate, viaWebVpn)
        } else {
            null
        }
        if (unwrapped != null) {
            onNotice(null, null)
            view?.loadUrl(unwrapped)
            return true
        }
        val valid = campusSessionClient.isAllowedWebLoginUrl(candidate, viaWebVpn)
        if (!valid) {
            recordBlocked(
                url = candidate,
                method = request?.method,
                frameKind = if (isMainFrame) WebLoginFrameKind.MAIN_FRAME else WebLoginFrameKind.SUB_FRAME,
                callbackSource = "override",
            )
            if (isMainFrame) {
                onNotice(
                    CampusWebLoginDiagnostics.blockedUserNotice(candidate),
                    CampusWebLoginDiagnostics.formatBlockedBannerDetail(
                        frameKind = WebLoginFrameKind.MAIN_FRAME,
                        method = request?.method,
                        phase = currentPhase.get(),
                        rawUrl = candidate,
                    ),
                )
            }
            return true
        }
        if (isMainFrame) {
            onNotice(null, null)
            onRecordWebVpnCasPath(candidate)
        }
        return false
    }

    override fun shouldInterceptRequest(
        view: WebView?,
        request: WebResourceRequest?,
    ): WebResourceResponse? {
        if (!isCurrentActive(view)) {
            return blockedCampusWebResponse()
        }
        val candidate = request?.url?.toString().orEmpty()
        val isMainFrame = request?.isForMainFrame == true
        advancePhaseForRequest(candidate, request?.method, isMainFrame)
        val unwrapped = if (isMainFrame && request.method.equals("GET", ignoreCase = true)) {
            campusSessionClient.unwrapWebVpnLoginCallbackUrl(candidate, viaWebVpn)
        } else {
            null
        }
        if (unwrapped != null) {
            view?.post {
                if (isCurrentActive(view)) {
                    onNotice(null, null)
                    view.loadUrl(unwrapped)
                }
            }
            return blockedCampusWebResponse()
        }
        val secFetchDest = request?.requestHeaders?.entries
            ?.firstOrNull { it.key.equals("Sec-Fetch-Dest", ignoreCase = true) }
            ?.value
        val blocked = shouldBlockCampusWebLoginRequest(
            url = candidate,
            method = request?.method,
            isForMainFrame = isMainFrame,
            secFetchDest = secFetchDest,
            viaWebVpn = viaWebVpn,
            campusSessionClient = campusSessionClient,
        )
        if (!blocked) return null
        recordBlocked(
            url = candidate,
            method = request?.method,
            frameKind = if (isMainFrame) WebLoginFrameKind.MAIN_FRAME else WebLoginFrameKind.SUB_FRAME,
            callbackSource = "intercept",
        )
        if (isMainFrame) {
            val detail = CampusWebLoginDiagnostics.formatBlockedBannerDetail(
                frameKind = WebLoginFrameKind.MAIN_FRAME,
                method = request.method,
                phase = currentPhase.get(),
                rawUrl = candidate,
            )
            view?.post {
                if (isCurrentActive(view)) {
                    onNotice(CampusWebLoginDiagnostics.blockedUserNotice(candidate), detail)
                    view.stopLoading()
                }
            }
        }
        return blockedCampusWebResponse()
    }

    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
        if (!isCurrentActive(view)) return
        val startedUrl = url?.trim().orEmpty()
        if (startedUrl.isBlank() || startedUrl == "about:blank") return
        if (!campusSessionClient.isAllowedWebLoginUrl(startedUrl, viaWebVpn)) {
            recordBlocked(
                url = startedUrl,
                method = "GET",
                frameKind = WebLoginFrameKind.MAIN_FRAME,
                callbackSource = "started",
            )
            onNotice(
                CampusWebLoginDiagnostics.blockedUserNotice(startedUrl),
                CampusWebLoginDiagnostics.formatBlockedBannerDetail(
                    frameKind = WebLoginFrameKind.MAIN_FRAME,
                    method = "GET",
                    phase = currentPhase.get(),
                    rawUrl = startedUrl,
                ),
            )
            view?.stopLoading()
            return
        }
        onRecordWebVpnCasPath(startedUrl)
    }

    override fun onPageFinished(view: WebView?, url: String?) {
        if (!isCurrentActive(view)) return
        val finishedUrl = url?.trim().orEmpty()
        if (finishedUrl.isBlank()) return
        if (!campusSessionClient.isAllowedWebLoginUrl(finishedUrl, viaWebVpn)) {
            if (finishedUrl != "about:blank") {
                recordBlocked(
                    url = finishedUrl,
                    method = "GET",
                    frameKind = WebLoginFrameKind.MAIN_FRAME,
                    callbackSource = "finished",
                )
                onNotice(
                    CampusWebLoginDiagnostics.blockedUserNotice(finishedUrl),
                    CampusWebLoginDiagnostics.formatBlockedBannerDetail(
                        frameKind = WebLoginFrameKind.MAIN_FRAME,
                        method = "GET",
                        phase = currentPhase.get(),
                        rawUrl = finishedUrl,
                    ),
                )
                view?.stopLoading()
            }
            return
        }
        if (finishedUrl.contains("/cas/login", ignoreCase = true) &&
            currentPhase.get() == WebLoginNavigationPhase.OPEN_PAGE
        ) {
            currentPhase.set(WebLoginNavigationPhase.SLIDER_CAPTCHA)
        }
        onRecordWebVpnCasPath(finishedUrl)
        if (submitGate.closed || submitGate.submitBlocked) return

        val cookies = runCatching {
            val cm = webSession.cookieManager
            cm.flush()
            captureNativeCampusCookies(
                cookieManager = cm,
                viaWebVpn = viaWebVpn,
                loginUrl = loginUrl,
                currentUrl = finishedUrl,
                validatedWebVpnCasPaths = snapshotValidatedCasPaths(),
            )
        }.getOrNull() ?: return
        val currentTopUrl = view?.url?.trim().orEmpty()
        if (!isCurrentActive(view) ||
            currentTopUrl != finishedUrl ||
            submitGate.closed ||
            submitGate.submitBlocked
        ) return
        if (shouldAutoSubmitWebLogin(
                landedUrl = finishedUrl,
                viaWebVpn = viaWebVpn,
                cookies = cookies,
                campusSessionClient = campusSessionClient,
            )
        ) {
            onAutoComplete(finishedUrl, cookies)
        }
    }

    override fun onReceivedSslError(
        view: WebView?,
        handler: SslErrorHandler?,
        error: SslError?,
    ) {
        handler?.cancel()
        if (!isCurrentActive(view)) return
        onSslFailure(currentView)
    }

    override fun onReceivedError(
        view: WebView?,
        request: WebResourceRequest?,
        error: WebResourceError?,
    ) {
        if (request?.isForMainFrame == true &&
            error?.errorCode == ERROR_FAILED_SSL_HANDSHAKE &&
            isCurrentActive(view)
        ) {
            onSslFailure(currentView)
        }
    }

    override fun onRenderProcessGone(
        view: WebView?,
        detail: RenderProcessGoneDetail?,
    ): Boolean {
        val deadView = view ?: currentView
        if (activeWebViewRef.get() === deadView) {
            onRenderGoneActive(deadView)
        } else {
            onRenderGoneStale(deadView)
        }
        return true
    }
}

internal fun blockedCampusWebResponse(): WebResourceResponse = WebResourceResponse(
    "text/plain",
    "utf-8",
    403,
    "Blocked",
    emptyMap(),
    ByteArrayInputStream(ByteArray(0)),
)

internal fun detachUnattachedCampusWebView(webView: WebView) {
    runCatching { webView.settings.javaScriptEnabled = false }
    runCatching { webView.webChromeClient = null }
    runCatching { webView.webViewClient = WebViewClient() }
    runCatching { webView.stopLoading() }
}

internal fun destroyActiveCampusWebView(webView: WebView) {
    try {
        runCatching { webView.webChromeClient = null }
        runCatching { webView.webViewClient = WebViewClient() }
        runCatching { webView.stopLoading() }
        runCatching { webView.clearHistory() }
        runCatching { webView.clearFormData() }
        runCatching { webView.clearCache(false) }
    } finally {
        runCatching { (webView.parent as? ViewGroup)?.removeView(webView) }
        runCatching { webView.destroy() }
    }
}

internal fun destroyRenderGoneCampusWebView(webView: WebView) {
    runCatching { webView.webChromeClient = null }
    runCatching { webView.webViewClient = WebViewClient() }
    runCatching { (webView.parent as? ViewGroup)?.removeView(webView) }
    runCatching { webView.destroy() }
}
