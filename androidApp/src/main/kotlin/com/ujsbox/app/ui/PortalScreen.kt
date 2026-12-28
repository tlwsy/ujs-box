package com.ujsbox.app.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.http.SslError
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ujsbox.app.BuildConfig
import com.ujsbox.app.R
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsEmptyStateView
import com.ujsbox.app.design.UjsErrorStateView
import com.ujsbox.app.design.UjsLoadingSkeleton
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.UjsVpnConflictStateView
import com.ujsbox.feature.portal.PortalLaunchPlan
import com.ujsbox.feature.portal.PortalPreset
import com.ujsbox.feature.portal.PortalUiEvent
import com.ujsbox.feature.portal.PortalUiState
import com.ujsbox.feature.portal.PortalViewModel
import com.ujsbox.schoolauth.CampusSessionClient
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.launch

@Composable
fun PortalScreen(
    viewModel: PortalViewModel,
    campusSessionClient: CampusSessionClient,
    modifier: Modifier = Modifier,
    onDismissService: (() -> Unit)? = null,
    onOpenCard: (() -> Unit)? = null,
    onLogin: (() -> Unit)? = null,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val activeLaunchPlan by viewModel.activeLaunchPlan.collectAsStateWithLifecycle()

    Box(modifier = modifier.fillMaxSize()) {
        when (val current = state) {
            PortalUiState.Loading -> UjsLoadingSkeleton()

            PortalUiState.Empty -> Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                UjsEmptyStateView(
                    iconRes = R.drawable.ic_apps,
                    title = "校内门户入口未加载",
                    description = "网上办事大厅、校园卡等服务入口将在接入统一身份认证后展示。",
                    actionLabel = "刷新门户入口",
                    onAction = { viewModel.onEvent(PortalUiEvent.Refresh) },
                )
                if (BuildConfig.DEBUG) {
                    OutlinedButton(
                        onClick = { viewModel.onEvent(PortalUiEvent.DebugSetState(PortalPreset.CONTENT)) },
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text("预览门户服务")
                    }
                }
            }

            is PortalUiState.Error -> {
                val loginAction = onLogin
                val isAuth = current.error is com.ujsbox.core.common.DomainError.AuthExpired && loginAction != null
                UjsErrorStateView(
                    error = current.error,
                    retryLabel = if (isAuth) "重新登录" else "重试",
                    onRetry = {
                        if (isAuth) loginAction.invoke()
                        else viewModel.onEvent(PortalUiEvent.Refresh)
                    },
                )
            }

            is PortalUiState.VpnConflict -> UjsVpnConflictStateView(
                error = current.error,
                onRetry = { viewModel.onEvent(PortalUiEvent.RetryAfterVpnConflict) },
                onIgnoreAndContinue = { viewModel.onEvent(PortalUiEvent.IgnoreVpnConflictAndRetry) },
            )

            is PortalUiState.Content -> {
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "点击服务将在校内受控会话中打开",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        IconButton(
                            onClick = { viewModel.onEvent(PortalUiEvent.Refresh) },
                            modifier = Modifier.defaultMinSize(
                                minWidth = UjsTouchTarget.minimum,
                                minHeight = UjsTouchTarget.minimum,
                            ),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_refresh),
                                contentDescription = stringResource(R.string.cd_refresh),
                            )
                        }
                    }

                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentPadding = PaddingValues(UjsSpacing.lg),
                        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
                    ) {
                        items(current.services, key = { it.serviceId }) { service ->
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                shape = UjsRadius.cardShape,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = UjsTouchTarget.minimum)
                                    .clickable {
                                        viewModel.onEvent(PortalUiEvent.OpenService(service.serviceId))
                                    },
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(UjsSpacing.lg),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md),
                                ) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        shape = UjsRadius.smallShape,
                                        modifier = Modifier.size(UjsTouchTarget.minimum),
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                painter = painterResource(portalServiceIconRes(service.serviceId)),
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(UjsSpacing.xxl),
                                            )
                                        }
                                    }
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                                    ) {
                                        Text(
                                            text = service.title,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                        Text(
                                            text = service.subtitle,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    Icon(
                                        painter = painterResource(R.drawable.ic_open_in_new),
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(UjsSpacing.xl),
                                    )
                                }
                            }
                        }

                        item(key = "campus-card-native-entry") {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                shape = UjsRadius.cardShape,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = UjsTouchTarget.minimum)
                                    .then(if (onOpenCard != null) Modifier.clickable(onClick = onOpenCard) else Modifier),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(UjsSpacing.lg),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md),
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_credit_card),
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(UjsSpacing.xxl),
                                    )
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                                    ) {
                                        Text(
                                            text = "校园一卡通已原生接入",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                        Text(
                                            text = "付款码、余额账单、宿舍电费与官方充值直达均可在「校园卡」页直接使用。",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    if (onOpenCard != null) {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_chevron_right),
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(UjsSpacing.xl),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    activeLaunchPlan?.let { launchPlan ->
        val dismiss = onDismissService ?: { viewModel.onEvent(PortalUiEvent.DismissLaunchPlan) }
        Dialog(
            onDismissRequest = dismiss,
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                dismissOnClickOutside = false,
            ),
        ) {
            CampusPortalWebViewDialog(
                plan = launchPlan,
                campusSessionClient = campusSessionClient,
                onDismiss = dismiss,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun CampusPortalWebViewDialog(
    plan: PortalLaunchPlan,
    campusSessionClient: CampusSessionClient,
    onDismiss: () -> Unit,
) {
    val semantic = LocalUjsSemanticColors.current
    val sessionAcquisition = remember(plan) { AndroidXPortalWebIsolationEngine.acquireSession() }
    val webSession = (sessionAcquisition as? PortalWebSessionAcquisition.Ready)?.handle
    var cookiesReady by remember(plan) { mutableStateOf(false) }
    var initFailed by remember(plan) { mutableStateOf(webSession == null) }
    var sessionTerminated by remember(plan) { mutableStateOf(false) }
    var blockedNotice by remember(plan) {
        mutableStateOf(if (webSession == null) "独立门户会话容器初始化失败，请关闭后重试" else null)
    }
    var hostedWebView by remember(plan) { mutableStateOf<WebView?>(null) }
    val activeWebViewRef = remember(plan) { AtomicReference<WebView?>(null) }
    val sessionActive = remember(plan) { AtomicBoolean(false) }
    val disposed = remember(plan) { AtomicBoolean(false) }
    val destroyedViews = remember(plan) { Collections.newSetFromMap(WeakHashMap<WebView, Boolean>()) }

    fun destroyViewOnce(view: WebView, renderProcessGone: Boolean) {
        if (!destroyedViews.add(view)) return
        if (renderProcessGone) {
            destroyRenderGoneCampusWebView(view)
        } else {
            destroyActiveCampusWebView(view)
        }
    }

    fun launchPortalCleanup(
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
        portalCleanupScope.launch {
            val cleaned = runCatching { handle.cleanup() }.getOrDefault(false)
            if (!disposed.get()) {
                val updated = if (cleaned) completedNotice else failedNotice
                if (updated != null) {
                    blockedNotice = updated
                }
            }
        }
    }

    fun terminatePortalSession(
        pendingReason: String,
        completedReason: String,
        failedCleanupReason: String,
        targetView: WebView? = null,
        renderProcessGone: Boolean = false,
        destroyTargetImmediately: Boolean = true,
    ) {
        sessionActive.set(false)
        cookiesReady = false
        sessionTerminated = true
        blockedNotice = if (webSession != null) pendingReason else completedReason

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
        launchPortalCleanup(
            completedNotice = completedReason,
            failedNotice = failedCleanupReason,
        )
    }

    LaunchedEffect(plan) {
        cookiesReady = false
        sessionTerminated = false
        sessionActive.set(false)
        val handle = webSession
        if (handle == null) {
            initFailed = true
            blockedNotice = "独立门户会话容器初始化失败，请关闭后重试"
            return@LaunchedEffect
        }
        if (!isAllowedPortalUrl(plan.resolvedUrl, plan.viaWebVpn, campusSessionClient)) {
            initFailed = true
            terminatePortalSession(
                pendingReason = "校内门户目标地址未通过安全校验，正在清理临时会话…",
                completedReason = "校内门户目标地址未通过安全校验，已中止加载并清理临时会话。",
                failedCleanupReason = "校内门户目标地址未通过安全校验，已中止加载，但临时会话清理未完成，建议重试或重启应用后再试。",
            )
            return@LaunchedEffect
        }
        val seeded = handle.seedCookies(plan.syncedCookies, plan.resolvedUrl)
        if (!seeded) {
            initFailed = true
            terminatePortalSession(
                pendingReason = "门户会话容器初始化失败，正在释放临时会话…",
                completedReason = "门户会话容器初始化失败，请关闭后重试。",
                failedCleanupReason = "门户会话容器初始化失败，且临时会话清理未完成，建议重试或重启应用后再试。",
            )
            return@LaunchedEffect
        }
        initFailed = false
        cookiesReady = true
    }

    DisposableEffect(plan) {
        onDispose {
            disposed.set(true)
            sessionActive.set(false)
            val viewToDestroy = activeWebViewRef.getAndSet(null) ?: hostedWebView
            hostedWebView = null
            if (viewToDestroy != null) {
                destroyViewOnce(viewToDestroy, renderProcessGone = false)
            }
            launchPortalCleanup()
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = plan.title,
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = if (plan.viaWebVpn) "WebVPN 网关会话" else "校内直连会话",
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
                        onClick = onDismiss,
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
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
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

            if (initFailed || sessionTerminated) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(UjsSpacing.lg),
                    contentAlignment = Alignment.Center,
                ) {
                    Button(
                        onClick = onDismiss,
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text("关闭并返回")
                    }
                }
            } else if (cookiesReady && webSession != null) {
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
                                terminatePortalSession(
                                    pendingReason = "独立门户容器绑定失败，正在清理临时会话…",
                                    completedReason = "独立门户容器绑定失败，已清理本次临时会话，请关闭后重试。",
                                    failedCleanupReason = "独立门户容器绑定失败，且临时会话清理未完成，建议重试或重启应用后再试。",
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
                            settings.useWideViewPort = true
                            settings.loadWithOverviewMode = true
                            settings.setSupportZoom(true)
                            settings.builtInZoomControls = true
                            settings.displayZoomControls = false
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            settings.setSupportMultipleWindows(false)
                            webChromeClient = createRestrictedCampusWebChromeClient()
                            webViewClient = createPortalWebViewClient(
                                currentView = currentView,
                                viaWebVpn = plan.viaWebVpn,
                                campusSessionClient = campusSessionClient,
                                activeWebViewRef = activeWebViewRef,
                                sessionActive = sessionActive,
                                onNotice = { blockedNotice = it },
                                onSslFailure = { failedView ->
                                    terminatePortalSession(
                                        pendingReason = "校内页面安全证书校验失败，已终止连接，正在清理临时会话…",
                                        completedReason = "校内页面安全证书校验失败，已终止连接并清理临时会话，请关闭后检查网络或系统时间再试。",
                                        failedCleanupReason = "校内页面安全证书校验失败，已终止连接，但临时会话清理未完成，建议重试或重启应用后再试。",
                                        targetView = failedView,
                                        renderProcessGone = false,
                                    )
                                },
                                onRenderGoneActive = { deadView ->
                                    terminatePortalSession(
                                        pendingReason = "门户网页渲染进程异常退出，正在清理临时会话…",
                                        completedReason = "门户网页渲染进程异常退出，已清理本次临时会话，请关闭后重试。",
                                        failedCleanupReason = "门户网页渲染进程异常退出，且临时会话清理未完成，建议重试或重启应用后再试。",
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
                            webView.tag != plan.resolvedUrl
                        ) {
                            webView.tag = plan.resolvedUrl
                            if (isAllowedPortalUrl(plan.resolvedUrl, plan.viaWebVpn, campusSessionClient)) {
                                blockedNotice = null
                                webView.loadUrl(plan.resolvedUrl)
                            } else {
                                terminatePortalSession(
                                    pendingReason = "校内门户目标地址未通过安全校验，正在清理临时会话…",
                                    completedReason = "校内门户目标地址未通过安全校验，已中止加载并清理临时会话。",
                                    failedCleanupReason = "校内门户目标地址未通过安全校验，已中止加载，但临时会话清理未完成，建议重试或重启应用后再试。",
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

internal fun createPortalWebViewClient(
    currentView: WebView,
    viaWebVpn: Boolean,
    campusSessionClient: CampusSessionClient,
    activeWebViewRef: AtomicReference<WebView?>,
    sessionActive: AtomicBoolean,
    onNotice: (String?) -> Unit,
    onSslFailure: (WebView) -> Unit,
    onRenderGoneActive: (WebView) -> Unit,
    onRenderGoneStale: (WebView) -> Unit,
): WebViewClient = object : WebViewClient() {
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
        val valid = isAllowedPortalUrl(candidate, viaWebVpn, campusSessionClient)
        if (!valid) {
            if (isMainFrame) {
                onNotice("已拦截非校内目标链接，仅允许当前通道的校内受控服务地址")
            }
            return true
        }
        if (isMainFrame) {
            onNotice(null)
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
        val secFetchDest = request?.requestHeaders?.entries
            ?.firstOrNull { it.key.equals("Sec-Fetch-Dest", ignoreCase = true) }
            ?.value
        val blocked = shouldBlockPortalWebRequest(
            url = candidate,
            method = request?.method,
            isForMainFrame = isMainFrame,
            secFetchDest = secFetchDest,
            viaWebVpn = viaWebVpn,
            campusSessionClient = campusSessionClient,
        )
        if (!blocked) return null
        if (isMainFrame) {
            view?.post {
                if (isCurrentActive(view)) {
                    onNotice("已拦截非校内目标链接，仅允许当前通道的校内受控服务地址")
                    view.stopLoading()
                }
            }
        }
        return blockedCampusWebResponse()
    }

    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
        if (!isCurrentActive(view)) return
        val started = url?.trim().orEmpty()
        if (started.isBlank() || started == "about:blank") return
        if (!isAllowedPortalUrl(started, viaWebVpn, campusSessionClient)) {
            onNotice("已拦截非校内目标链接，仅允许当前通道的校内受控服务地址")
            view?.stopLoading()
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

@DrawableRes
internal fun portalServiceIconRes(serviceId: String): Int = when (serviceId) {
    "jwxt" -> R.drawable.ic_school
    "ehall" -> R.drawable.ic_account_balance
    "jwc" -> R.drawable.ic_calendar_today
    "lib" -> R.drawable.ic_local_library
    "cas" -> R.drawable.ic_lock
    else -> R.drawable.ic_apps
}
