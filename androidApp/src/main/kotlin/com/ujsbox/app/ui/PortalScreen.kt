package com.ujsbox.app.ui

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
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
import com.ujsbox.schoolauth.SyncedWebCookie
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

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
    var cookiesReady by remember(plan) { mutableStateOf(false) }
    var blockedNotice by remember(plan) { mutableStateOf<String?>(null) }
    var hostedWebView by remember(plan) { mutableStateOf<WebView?>(null) }

    LaunchedEffect(plan) {
        cookiesReady = false
        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        removeAllCookiesSuspending(cookieManager)
        for (cookie in plan.syncedCookies) {
            setCookieSuspending(
                cookieManager,
                cookieOriginUrl(cookie, plan.resolvedUrl),
                formatHostOnlyCookieHeader(cookie),
            )
        }
        cookieManager.flush()
        cookiesReady = true
    }

    DisposableEffect(plan) {
        onDispose {
            hostedWebView?.let { webView ->
                runCatching {
                    webView.stopLoading()
                    webView.clearHistory()
                    webView.clearCache(true)
                    webView.destroy()
                }
            }
            hostedWebView = null
            runCatching {
                val cookieManager = CookieManager.getInstance()
                cookieManager.removeAllCookies(null)
                cookieManager.flush()
                WebStorage.getInstance().deleteAllData()
            }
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

            if (cookiesReady) {
                AndroidView(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    factory = { context ->
                        WebView(context).apply {
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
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
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                ): Boolean {
                                    val candidate = request?.url?.toString().orEmpty()
                                    val valid = runCatching { campusSessionClient.resolveTargetUrl(candidate) }.isSuccess
                                    if (!valid) {
                                        blockedNotice = "已拦截非校内目标链接，仅允许校内 HTTPS 服务、直连 ehall/jwxt.ujs.edu.cn 或有效 WebVPN 地址"
                                        return true
                                    }
                                    blockedNotice = null
                                    return false
                                }
                            }
                            hostedWebView = this
                        }
                    },
                    update = { webView ->
                        if (webView.tag != plan.resolvedUrl) {
                            webView.tag = plan.resolvedUrl
                            webView.loadUrl(plan.resolvedUrl)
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

@DrawableRes
internal fun portalServiceIconRes(serviceId: String): Int = when (serviceId) {
    "jwxt" -> R.drawable.ic_school
    "ehall" -> R.drawable.ic_account_balance
    "jwc" -> R.drawable.ic_calendar_today
    "lib" -> R.drawable.ic_local_library
    "cas" -> R.drawable.ic_lock
    else -> R.drawable.ic_apps
}

private fun cookieOriginUrl(cookie: SyncedWebCookie, fallbackUrl: String): String {
    val host = cookie.domain.removePrefix(".").trim()
    if (host.isEmpty()) return fallbackUrl
    val scheme = if (cookie.secure) "https" else "http"
    val path = cookie.path.ifBlank { "/" }.let { if (it.startsWith("/")) it else "/$it" }
    return "$scheme://$host$path"
}

private fun formatHostOnlyCookieHeader(cookie: SyncedWebCookie): String = buildString {
    append(cookie.name)
    append('=')
    append(cookie.value)
    append("; Path=")
    append(cookie.path.ifBlank { "/" })
    if (cookie.secure) append("; Secure")
    if (cookie.httpOnly) append("; HttpOnly")
}

private suspend fun removeAllCookiesSuspending(manager: CookieManager) {
    suspendCancellableCoroutine { continuation ->
        manager.removeAllCookies {
            if (continuation.isActive) continuation.resume(Unit)
        }
    }
}

private suspend fun setCookieSuspending(manager: CookieManager, url: String, header: String) {
    suspendCancellableCoroutine { continuation ->
        manager.setCookie(url, header) {
            if (continuation.isActive) continuation.resume(Unit)
        }
    }
}
