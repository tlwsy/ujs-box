package com.ujsbox.app.ui.parcel

import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.webkit.ProfileStore
import com.ujsbox.app.R
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsEmptyStateView
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.feature.parcel.ParcelSessionCookie
import com.ujsbox.feature.parcel.ParcelWebPolicy
import kotlinx.coroutines.delay

/**
 * Isolated official Taobao Login / Security Challenge modal dialog.
 * Detects authenticated Taobao cookies immediately upon redirect off login/verify hosts,
 * exports allowlisted isolated cookies, and auto-closes back to 100% native UI.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ParcelTaobaoAuthDialog(
    initialUrl: String,
    title: String,
    onAuthenticated: (List<ParcelSessionCookie>) -> Unit,
    onDismiss: () -> Unit,
) {
    val safeUrl = remember(initialUrl) {
        initialUrl.takeIf(ParcelWebPolicy::isAllowedNavigationUrl) ?: ParcelWebPolicy.TAOBAO_LOGIN_URL
    }
    val multiProfileSupported = remember { isParcelIsolatedProfileSupported() }
    var refreshNonce by remember { mutableIntStateOf(0) }
    var blockedNotice by remember { mutableStateOf<String?>(null) }
    var statusCopy by remember { mutableStateOf("请在淘宝官方页面完成登录或安全验证，完成后将自动返回原生页面") }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var popupCleanerRef by remember { mutableStateOf<(() -> Unit)?>(null) }
    var completed by remember { mutableStateOf(false) }

    val latestOnAuthenticated by rememberUpdatedState(onAuthenticated)
    val latestOnDismiss by rememberUpdatedState(onDismiss)

    fun tryCompleteIfAuthenticated(currentUrl: String?, forceCheck: Boolean = false): Boolean {
        if (completed) return true
        val url = currentUrl.orEmpty()
        if (!forceCheck && (url.isBlank() || ParcelWebPolicy.isAuthOrChallengeUrl(url))) {
            return false
        }
        val cookies = ParcelWebSessionCoordinator.extractIsolatedTaobaoCookies()
        if (ParcelWebPolicy.hasAuthenticatedTaobaoCookie(cookies.map { it.name })) {
            completed = true
            latestOnAuthenticated(cookies)
            latestOnDismiss()
            return true
        }
        return false
    }

    // Periodically check isolated cookies after login redirects so SPA logins never miss completion.
    LaunchedEffect(multiProfileSupported, webViewRef, completed) {
        if (!multiProfileSupported || completed) return@LaunchedEffect
        while (!completed) {
            delay(900L)
            val currentUrl = webViewRef?.url
            if (tryCompleteIfAuthenticated(currentUrl)) break
        }
    }

    DisposableEffect(refreshNonce) {
        onDispose {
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

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = false,
        ),
    ) {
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
                    actions = {
                        IconButton(
                            onClick = {
                                blockedNotice = null
                                refreshNonce += 1
                            },
                            modifier = Modifier.defaultMinSize(UjsTouchTarget.minimum, UjsTouchTarget.minimum),
                        ) {
                            Icon(painterResource(R.drawable.ic_refresh), stringResource(R.string.cd_refresh))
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
                val semantic = LocalUjsSemanticColors.current
                Surface(
                    color = if (blockedNotice != null) semantic.warningContainer
                    else MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = if (blockedNotice != null) semantic.onWarningContainer
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = blockedNotice ?: statusCopy,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.sm),
                    )
                }

                if (!multiProfileSupported) {
                    UjsEmptyStateView(
                        iconRes = R.drawable.ic_warning,
                        title = "需要支持隔离会话的 WebView",
                        description = "请先更新系统 Android System WebView 后再进行淘宝账号授权。",
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        androidx.compose.runtime.key(safeUrl, refreshNonce) {
                            AndroidView(
                                modifier = Modifier.fillMaxSize(),
                                factory = { viewContext ->
                                    val (created, cleanupPopups) = createIsolatedParcelWebView(
                                        context = viewContext,
                                        initialUrl = safeUrl,
                                        onBlockedExternal = { _, notice ->
                                            blockedNotice = notice
                                        },
                                        onPageStarted = { _, startedUrl ->
                                            blockedNotice = null
                                            statusCopy = if (ParcelWebPolicy.isAuthOrChallengeUrl(startedUrl)) {
                                                "请完成淘宝官方登录或安全验证，完成后将自动返回"
                                            } else {
                                                "正在确认淘宝授权状态…"
                                            }
                                        },
                                        onPageFinished = { view, finishedUrl ->
                                            runCatching {
                                                ProfileStore.getInstance().getProfile(PARCEL_WEB_PROFILE)?.cookieManager?.flush()
                                            }
                                            if (!ParcelWebPolicy.isAuthOrChallengeUrl(finishedUrl)) {
                                                // Small grace window so initial page script populates _m_h5_tk before handoff.
                                                Handler(Looper.getMainLooper()).postDelayed({
                                                    tryCompleteIfAuthenticated(view.url ?: finishedUrl)
                                                }, 600L)
                                            }
                                        },
                                        onError = { _, _, msg ->
                                            statusCopy = msg
                                        },
                                        onRenderGone = {
                                            statusCopy = "登录页面组件已停止，请点击右上角刷新"
                                        },
                                    )
                                    webViewRef = created
                                    popupCleanerRef = cleanupPopups
                                    ParcelWebSessionCoordinator.register(created)
                                    created.loadUrl(safeUrl)
                                    created
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
