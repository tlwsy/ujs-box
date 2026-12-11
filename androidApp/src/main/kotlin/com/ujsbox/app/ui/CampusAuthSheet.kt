package com.ujsbox.app.ui

import android.annotation.SuppressLint
import android.graphics.BitmapFactory
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ujsbox.app.R
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsErrorStateView
import com.ujsbox.app.design.UjsLoadingSkeleton
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.UjsVpnConflictStateView
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.schoolauth.CampusAuthUiEvent
import com.ujsbox.schoolauth.CampusAuthUiState
import com.ujsbox.schoolauth.CampusAuthViewModel
import com.ujsbox.schoolauth.CampusNetworkMode
import com.ujsbox.schoolauth.CampusSessionClient
import com.ujsbox.schoolauth.SyncedWebCookie
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

private val CaptchaPreviewHeight = UjsSpacing.xxxl * 2

@Composable
fun CampusAuthSheet(
    viewModel: CampusAuthViewModel,
    campusSessionClient: CampusSessionClient,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    var studentId by rememberSaveable { mutableStateOf("") }
    val passwordState = rememberTextFieldState()
    var rememberAccount by rememberSaveable { mutableStateOf(true) }
    var captchaCode by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var showPasswordFieldInCaptcha by remember { mutableStateOf(false) }
    var captchaReloadNonce by remember { mutableIntStateOf(0) }
    var captchaBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var webDialogDismissed by remember(state) { mutableStateOf(false) }

    LaunchedEffect(state) {
        when (val current = state) {
            is CampusAuthUiState.SignedOut -> {
                if (studentId.isBlank() && current.savedStudentId.isNotBlank()) {
                    studentId = current.savedStudentId
                }
                passwordState.edit { replace(0, length, "") }
                showPasswordFieldInCaptcha = false
                captchaCode = ""
                captchaBitmap = null
            }
            is CampusAuthUiState.Authenticated -> {
                passwordState.edit { replace(0, length, "") }
                showPasswordFieldInCaptcha = false
                captchaCode = ""
                captchaBitmap = null
            }
            is CampusAuthUiState.CaptchaRequired -> {
                if (studentId.isBlank() && current.studentId.isNotBlank()) {
                    studentId = current.studentId
                }
                showPasswordFieldInCaptcha = passwordState.text.isBlank()
                captchaCode = ""
            }
            is CampusAuthUiState.WebLoginRequired -> {
                if (studentId.isBlank() && current.studentId.isNotBlank()) {
                    studentId = current.studentId
                }
                captchaCode = ""
                captchaBitmap = null
            }
            else -> Unit
        }
    }

    val activeMode = state.activeNetworkMode()
    val captchaState = state as? CampusAuthUiState.CaptchaRequired
    LaunchedEffect(captchaState?.captchaImageUrl, captchaReloadNonce) {
        if (captchaState != null) {
            val bytes = viewModel.loadCaptchaImage()
            captchaBitmap = bytes?.let { data ->
                BitmapFactory.decodeByteArray(data, 0, data.size)?.asImageBitmap()
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(horizontal = UjsSpacing.lg)
            .padding(bottom = UjsSpacing.xxxl),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.lg),
    ) {
        Text(
            text = "江苏大学统一身份认证",
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )

        NetworkModeSelector(
            selectedMode = activeMode,
            onSelectMode = { viewModel.onEvent(CampusAuthUiEvent.SelectNetworkMode(it)) },
        )

        when (val current = state) {
            is CampusAuthUiState.SignedOut -> {
                current.noticeMessage?.takeIf { it.isNotBlank() }?.let { notice ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = UjsRadius.cardShape,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = notice,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(UjsSpacing.lg),
                        )
                    }
                }

                OutlinedTextField(
                    value = studentId,
                    onValueChange = { studentId = it },
                    label = { Text("学号") },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.tabularNumbers(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedSecureTextField(
                    state = passwordState,
                    label = { Text("统一身份认证密码") },
                    textObfuscationMode = if (passwordVisible) {
                        TextObfuscationMode.Visible
                    } else {
                        TextObfuscationMode.Hidden
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    trailingIcon = {
                        IconButton(
                            onClick = { passwordVisible = !passwordVisible },
                            modifier = Modifier.defaultMinSize(
                                minWidth = UjsTouchTarget.minimum,
                                minHeight = UjsTouchTarget.minimum,
                            ),
                        ) {
                            Icon(
                                painter = painterResource(
                                    if (passwordVisible) R.drawable.ic_visibility_off else R.drawable.ic_visibility
                                ),
                                contentDescription = stringResource(R.string.cd_toggle_password),
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "记住学号（下次自动填充）",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Switch(
                        checked = rememberAccount,
                        onCheckedChange = { rememberAccount = it },
                    )
                }

                Button(
                    onClick = {
                        viewModel.onEvent(
                            CampusAuthUiEvent.SubmitLogin(
                                studentId = studentId,
                                password = passwordState.text.toString(),
                                rememberAccount = rememberAccount,
                                captchaCode = null,
                            )
                        )
                    },
                    enabled = studentId.isNotBlank() && passwordState.text.isNotBlank(),
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("登录统一身份认证")
                }

                OutlinedButton(
                    onClick = {
                        viewModel.onEvent(
                            CampusAuthUiEvent.OpenWebLogin(
                                studentId = studentId.trim(),
                                rememberAccount = rememberAccount,
                            )
                        )
                    },
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("网页认证登录（支持滑动验证）")
                }

                SecurityPrivacyNote()
            }

            is CampusAuthUiState.SigningIn -> {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = UjsRadius.cardShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(UjsSpacing.lg),
                        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
                    ) {
                        Text(
                            text = "正在连接 ${current.networkMode.displayLabel()}...",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        if (current.studentId.isNotBlank()) {
                            Text(
                                text = "学号：${current.studentId}",
                                style = MaterialTheme.typography.bodyMedium.tabularNumbers(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
            }

            is CampusAuthUiState.CaptchaRequired -> {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = UjsRadius.cardShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(UjsSpacing.lg),
                        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
                    ) {
                        Text(
                            text = current.message.ifBlank { "请输入学校统一认证页面中的图形验证码" },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md),
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(CaptchaPreviewHeight)
                                    .clip(UjsRadius.smallShape)
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                                contentAlignment = Alignment.Center,
                            ) {
                                val decoded = captchaBitmap
                                if (decoded != null) {
                                    Image(
                                        bitmap = decoded,
                                        contentDescription = "图形验证码",
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                } else {
                                    Text(
                                        text = "验证码预览不可用",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }

                            TextButton(
                                onClick = { captchaReloadNonce++ },
                                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                            ) {
                                Text("换一张")
                            }
                        }

                        if (showPasswordFieldInCaptcha) {
                            OutlinedSecureTextField(
                                state = passwordState,
                                label = { Text("统一身份认证密码") },
                                textObfuscationMode = if (passwordVisible) {
                                    TextObfuscationMode.Visible
                                } else {
                                    TextObfuscationMode.Hidden
                                },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                trailingIcon = {
                                    IconButton(
                                        onClick = { passwordVisible = !passwordVisible },
                                        modifier = Modifier.defaultMinSize(
                                            minWidth = UjsTouchTarget.minimum,
                                            minHeight = UjsTouchTarget.minimum,
                                        ),
                                    ) {
                                        Icon(
                                            painter = painterResource(
                                                if (passwordVisible) R.drawable.ic_visibility_off else R.drawable.ic_visibility
                                            ),
                                            contentDescription = stringResource(R.string.cd_toggle_password),
                                        )
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }

                        OutlinedTextField(
                            value = captchaCode,
                            onValueChange = { captchaCode = it },
                            label = { Text("图形验证码") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )

                        Button(
                            onClick = {
                                viewModel.onEvent(
                                    CampusAuthUiEvent.SubmitLogin(
                                        studentId = current.studentId.ifBlank { studentId },
                                        password = passwordState.text.toString(),
                                        rememberAccount = rememberAccount,
                                        captchaCode = captchaCode,
                                    )
                                )
                            },
                            enabled = captchaCode.isNotBlank() && passwordState.text.isNotBlank(),
                            shape = UjsRadius.capsuleShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Text("提交验证码")
                        }
                    }
                }
            }

            is CampusAuthUiState.WebLoginRequired -> {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = UjsRadius.cardShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(UjsSpacing.lg),
                        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
                    ) {
                        Text(
                            text = current.message.ifBlank { "请在官方页面中拖动滑块并完成统一身份认证登录。" },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Button(
                            onClick = { webDialogDismissed = false },
                            shape = UjsRadius.capsuleShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Text("打开官方滑动验证页")
                        }
                        OutlinedButton(
                            onClick = { viewModel.onEvent(CampusAuthUiEvent.CancelWebLogin) },
                            shape = UjsRadius.capsuleShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Text("取消")
                        }
                    }
                }

                if (!webDialogDismissed) {
                    Dialog(
                        onDismissRequest = {
                            webDialogDismissed = true
                            viewModel.onEvent(CampusAuthUiEvent.CancelWebLogin)
                        },
                        properties = DialogProperties(
                            usePlatformDefaultWidth = false,
                            dismissOnClickOutside = false,
                        ),
                    ) {
                        CampusInteractiveWebLoginDialog(
                            challenge = current,
                            campusSessionClient = campusSessionClient,
                            onComplete = { landingUrl, capturedCookies ->
                                webDialogDismissed = true
                                viewModel.onEvent(
                                    CampusAuthUiEvent.CompleteWebLogin(
                                        studentId = current.studentId.ifBlank { studentId }.trim(),
                                        rememberAccount = rememberAccount,
                                        viaWebVpn = current.viaWebVpn,
                                        landingUrl = landingUrl,
                                        cookies = capturedCookies,
                                    )
                                )
                            },
                            onCancel = {
                                webDialogDismissed = true
                                viewModel.onEvent(CampusAuthUiEvent.CancelWebLogin)
                            },
                        )
                    }
                }
            }

            is CampusAuthUiState.Authenticated -> {
                val semantic = LocalUjsSemanticColors.current
                Surface(
                    color = semantic.successContainer,
                    contentColor = semantic.onSuccessContainer,
                    shape = UjsRadius.cardShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(UjsSpacing.lg),
                        verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_check_circle),
                                contentDescription = null,
                                modifier = Modifier.size(UjsSpacing.xxl),
                            )
                            Text(
                                text = "已连接江苏大学统一身份认证",
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                        Text(
                            text = "学号：${current.studentId}",
                            style = MaterialTheme.typography.bodyLarge.tabularNumbers(),
                        )
                        Text(
                            text = "当前网络通道：${current.networkMode.displayLabel()}",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }

                OutlinedButton(
                    onClick = { viewModel.onEvent(CampusAuthUiEvent.RefreshSession) },
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("刷新会话状态")
                }

                Button(
                    onClick = { viewModel.onEvent(CampusAuthUiEvent.SignOut) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("退出校内登录")
                }

                Text(
                    text = "仅清除校内鉴权域凭据与 Cookie，不影响第三方生活服务。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            is CampusAuthUiState.VpnConflict -> UjsVpnConflictStateView(
                error = current.error,
                onRetry = { viewModel.onEvent(CampusAuthUiEvent.RetryAfterVpnConflict) },
                onIgnoreAndContinue = { viewModel.onEvent(CampusAuthUiEvent.IgnoreVpnConflictAndRetry) },
            )

            is CampusAuthUiState.Error -> Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
            ) {
                UjsErrorStateView(
                    error = current.error,
                    onRetry = { viewModel.onEvent(CampusAuthUiEvent.RefreshSession) },
                )
                OutlinedButton(
                    onClick = {
                        viewModel.onEvent(
                            CampusAuthUiEvent.OpenWebLogin(
                                studentId = studentId.trim(),
                                rememberAccount = rememberAccount,
                            )
                        )
                    },
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("改用网页认证登录（滑动验证）")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun CampusInteractiveWebLoginDialog(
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
                                        cookies.any { it.domain == "webvpn.ujs.edu.cn" } && !onLoginPage
                                    } else {
                                        cookies.any { it.name.equals("CASTGC", ignoreCase = true) && it.value.isNotBlank() } ||
                                            (cookies.isNotEmpty() && !onLoginPage)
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

private fun sanitizeLandingUrl(
    currentUrl: String,
    fallbackLoginUrl: String,
    campusSessionClient: CampusSessionClient,
): String = if (runCatching { campusSessionClient.resolveTargetUrl(currentUrl) }.isSuccess) {
    currentUrl
} else {
    fallbackLoginUrl
}

private fun captureNativeCampusCookies(
    cookieManager: CookieManager,
    viaWebVpn: Boolean,
    loginUrl: String,
    currentUrl: String,
): List<SyncedWebCookie> {
    val result = linkedMapOf<Triple<String, String, String>, SyncedWebCookie>()

    fun collectFromUrl(
        targetUrl: String,
        domain: String,
        path: String,
        secure: Boolean,
        httpOnly: Boolean,
        skipExistingRootNames: Set<String> = emptySet(),
    ) {
        val raw = runCatching { cookieManager.getCookie(targetUrl) }.getOrNull().orEmpty()
        if (raw.isBlank()) return
        for (pair in raw.split(';')) {
            val eqIdx = pair.indexOf('=')
            if (eqIdx <= 0) continue
            val name = pair.substring(0, eqIdx).trim()
            val value = pair.substring(eqIdx + 1).trim()
            if (name.isEmpty() || value.isEmpty()) continue
            if (name in skipExistingRootNames && !name.equals("CASTGC", ignoreCase = true)) continue
            result[Triple(domain, path, name)] = SyncedWebCookie(
                name = name,
                value = value,
                domain = domain,
                path = path,
                secure = secure,
                httpOnly = httpOnly,
            )
        }
    }

    if (viaWebVpn) {
        collectFromUrl("https://webvpn.ujs.edu.cn/", "webvpn.ujs.edu.cn", "/", secure = true, httpOnly = true)
        if (loginUrl.startsWith("https://webvpn.ujs.edu.cn/", ignoreCase = true)) {
            collectFromUrl(loginUrl, "webvpn.ujs.edu.cn", "/", secure = true, httpOnly = true)
        }
        val parsed = runCatching { Uri.parse(currentUrl) }.getOrNull()
        if (parsed?.host.equals("webvpn.ujs.edu.cn", ignoreCase = true)) {
            collectFromUrl(currentUrl, "webvpn.ujs.edu.cn", "/", secure = true, httpOnly = true)
        }
    } else {
        collectFromUrl("https://pass.ujs.edu.cn/", "pass.ujs.edu.cn", "/", secure = true, httpOnly = true)
        val rootNames = result.keys.filter { it.first == "pass.ujs.edu.cn" && it.second == "/" }.map { it.third }.toSet()
        collectFromUrl(
            targetUrl = "https://pass.ujs.edu.cn/cas/login",
            domain = "pass.ujs.edu.cn",
            path = "/cas",
            secure = true,
            httpOnly = true,
            skipExistingRootNames = rootNames,
        )
        val parsed = runCatching { Uri.parse(currentUrl) }.getOrNull()
        val host = parsed?.host?.lowercase().orEmpty()
        if ((host == "ujs.edu.cn" || host.endsWith(".ujs.edu.cn")) && host != "pass.ujs.edu.cn") {
            val isHttps = parsed?.scheme.equals("https", ignoreCase = true)
            collectFromUrl(currentUrl, host, "/", secure = isHttps, httpOnly = false)
        }
    }

    return result.values.toList()
}

private suspend fun removeAllWebCookiesSuspending(manager: CookieManager) {
    suspendCancellableCoroutine { continuation ->
        manager.removeAllCookies {
            if (continuation.isActive) continuation.resume(Unit)
        }
    }
}

@Composable
private fun NetworkModeSelector(
    selectedMode: CampusNetworkMode,
    onSelectMode: (CampusNetworkMode) -> Unit,
) {
    val modes = CampusNetworkMode.entries
    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
        modes.forEachIndexed { index, mode ->
            SegmentedButton(
                selected = selectedMode == mode,
                onClick = { onSelectMode(mode) },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = modes.size),
                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text(mode.displayLabel())
            }
        }
    }
}

@Composable
private fun SecurityPrivacyNote() {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = UjsRadius.cardShape,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(UjsSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_lock),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(UjsSpacing.xl),
            )
            Text(
                text = "凭据仅通过 Android Keystore + Tink 硬件加密存储于本机，直连学校 CAS/WebVPN，零第三方上传。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun CampusAuthUiState.activeNetworkMode(): CampusNetworkMode = when (this) {
    is CampusAuthUiState.SignedOut -> networkMode
    is CampusAuthUiState.SigningIn -> networkMode
    is CampusAuthUiState.CaptchaRequired -> networkMode
    is CampusAuthUiState.WebLoginRequired -> networkMode
    is CampusAuthUiState.Authenticated -> networkMode
    is CampusAuthUiState.VpnConflict -> networkMode
    is CampusAuthUiState.Error -> networkMode
}

private fun CampusNetworkMode.displayLabel(): String = when (this) {
    CampusNetworkMode.AUTO -> "自动切换"
    CampusNetworkMode.CAMPUS_DIRECT -> "校内直连"
    CampusNetworkMode.WEBVPN -> "WebVPN"
}
