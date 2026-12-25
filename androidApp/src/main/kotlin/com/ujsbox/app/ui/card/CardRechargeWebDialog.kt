package com.ujsbox.app.ui.card

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.webkit.SslErrorHandler
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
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
import com.ujsbox.app.R
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsLoadingSkeleton
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.feature.card.CardNavigationPolicy
import com.ujsbox.feature.card.CardRechargeLaunchPlan
import java.io.ByteArrayInputStream
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock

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
