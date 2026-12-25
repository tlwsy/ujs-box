package com.ujsbox.app.ui.card

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.http.SslError
import android.webkit.SslErrorHandler
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ujsbox.app.R
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsLoadingSkeleton
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.feature.card.CardNavigationPolicy
import com.ujsbox.feature.card.CardWebAuthPlan
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock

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
