package com.ujsbox.app.ui

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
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
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.schoolauth.CampusAuthUiState
import com.ujsbox.schoolauth.CampusSessionClient
import com.ujsbox.schoolauth.SyncedWebCookie

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun CampusInteractiveWebLoginDialog(
    challenge: CampusAuthUiState.WebLoginRequired,
    campusSessionClient: CampusSessionClient,
    onComplete: (String, List<SyncedWebCookie>) -> Unit,
    onCancel: () -> Unit,
) {
    val semantic = LocalUjsSemanticColors.current
    var cookiesCleared by remember(challenge.loginUrl) { mutableStateOf(false) }
    var blockedNotice by remember(challenge.loginUrl) { mutableStateOf<String?>(null) }
    var currentUrl by remember(challenge.loginUrl) { mutableStateOf(challenge.loginUrl) }
    var autoSubmitted by remember(challenge.loginUrl) { mutableStateOf(false) }
    var hostedWebView by remember(challenge.loginUrl) { mutableStateOf<WebView?>(null) }

    LaunchedEffect(challenge.loginUrl) {
        cookiesCleared = false
        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        removeAllWebCookiesSuspending(cookieManager)
        WebStorage.getInstance().deleteAllData()
        cookiesCleared = true
    }

    DisposableEffect(challenge.loginUrl) {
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
                        onClick = onCancel,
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
                        onClick = {
                            val cookieManager = CookieManager.getInstance()
                            cookieManager.flush()
                            val cookies = captureNativeCampusCookies(
                                cookieManager = cookieManager,
                                viaWebVpn = challenge.viaWebVpn,
                                loginUrl = challenge.loginUrl,
                                currentUrl = currentUrl,
                            )
                            val verifiedLanding = sanitizeLandingUrl(currentUrl, challenge.loginUrl, campusSessionClient)
                            onComplete(verifiedLanding, cookies)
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
                    Text(
                        text = notice,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.sm),
                    )
                }
            }

            if (cookiesCleared) {
                AndroidView(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    factory = { context ->
                        WebView(context).apply {
                            val cookieManager = CookieManager.getInstance()
                            cookieManager.setAcceptCookie(true)
                            cookieManager.setAcceptThirdPartyCookies(this, true)
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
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
                                    val valid = runCatching {
                                        campusSessionClient.resolveTargetUrl(candidate)
                                    }.isSuccess
                                    if (!valid) {
                                        blockedNotice = "已拦截非校内目标链接，仅允许校内官方认证与受控校园域名"
                                        return true
                                    }
                                    blockedNotice = null
                                    return false
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    val finishedUrl = url?.trim().orEmpty()
                                    if (finishedUrl.isBlank() || finishedUrl == "about:blank") return
                                    currentUrl = finishedUrl
                                    if (autoSubmitted) return

                                    val cm = CookieManager.getInstance()
                                    cm.flush()
                                    val cookies = captureNativeCampusCookies(
                                        cookieManager = cm,
                                        viaWebVpn = challenge.viaWebVpn,
                                        loginUrl = challenge.loginUrl,
                                        currentUrl = finishedUrl,
                                    )
                                    val onLoginPage = finishedUrl.contains("/cas/login", ignoreCase = true)
                                    val hasVerifiedGrant = if (challenge.viaWebVpn) {
                                        !onLoginPage &&
                                            !finishedUrl.contains("/login", ignoreCase = true) &&
                                            cookies.any { it.domain == "webvpn.ujs.edu.cn" && it.value.isNotBlank() }
                                    } else {
                                        !onLoginPage &&
                                            cookies.any { it.name.equals("CASTGC", ignoreCase = true) && it.value.isNotBlank() }
                                    }
                                    if (hasVerifiedGrant) {
                                        autoSubmitted = true
                                        val landing = sanitizeLandingUrl(finishedUrl, challenge.loginUrl, campusSessionClient)
                                        onComplete(landing, cookies)
                                    }
                                }
                            }
                            hostedWebView = this
                        }
                    },
                    update = { webView ->
                        if (webView.tag != challenge.loginUrl) {
                            webView.tag = challenge.loginUrl
                            webView.loadUrl(challenge.loginUrl)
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
