package com.ujsbox.app.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ujsbox.app.R
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsErrorStateView
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.UjsVpnConflictStateView
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.core.common.DiagnosticLogStore
import com.ujsbox.schoolauth.CAMPUS_SESSION_EXPIRED_NOTICE
import com.ujsbox.schoolauth.CampusAuthUiEvent
import com.ujsbox.schoolauth.CampusAuthUiState
import com.ujsbox.schoolauth.CampusAuthViewModel
import com.ujsbox.schoolauth.CampusNetworkMode
import com.ujsbox.schoolauth.CampusSessionClient

@Composable
fun CampusAuthSheet(
    viewModel: CampusAuthViewModel,
    campusSessionClient: CampusSessionClient,
    modifier: Modifier = Modifier,
    diagnostics: DiagnosticLogStore? = null,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val autoLogin by viewModel.autoLoginStatus.collectAsStateWithLifecycle()
    var webDialogDismissed by remember(state) { mutableStateOf(false) }
    var showCredentialEditor by remember { mutableStateOf(false) }

    val activeMode = state.activeNetworkMode()
    val isAuthenticated = state is CampusAuthUiState.Authenticated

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
            enabled = !autoLogin.isAutoLoggingIn,
            onSelectMode = { viewModel.onEvent(CampusAuthUiEvent.SelectNetworkMode(it)) },
        )

        if (autoLogin.isAutoLoggingIn) {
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
                        text = "正在自动登录 ${activeMode.displayLabel()}…",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (autoLogin.savedStudentIdHint.isNotBlank()) {
                        Text(
                            text = "已保存账号：${autoLogin.savedStudentIdHint}",
                            style = MaterialTheme.typography.bodyMedium.tabularNumbers(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
        } else {
            when (val current = state) {
                is CampusAuthUiState.SignedOut -> {
                    val notice = current.noticeMessage?.takeIf { it.isNotBlank() }
                        ?: CAMPUS_SESSION_EXPIRED_NOTICE.takeIf { autoLogin.sessionKickedOut }
                    notice?.let { message ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            shape = UjsRadius.cardShape,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(UjsSpacing.lg),
                            )
                        }
                    }

                    if (autoLogin.hasSavedCredentials) {
                        Button(
                            onClick = { viewModel.onEvent(CampusAuthUiEvent.TriggerAutoLogin) },
                            shape = UjsRadius.capsuleShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Text("一键自动登录")
                        }

                        OutlinedButton(
                            onClick = {
                                viewModel.onEvent(
                                    CampusAuthUiEvent.OpenWebLogin(
                                        studentId = "",
                                        rememberAccount = true,
                                    ),
                                )
                            },
                            shape = UjsRadius.capsuleShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Text("打开统一身份认证网页登录")
                        }
                    } else {
                        if (!autoLogin.hasLoggedInBefore) {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                shape = UjsRadius.cardShape,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = "江苏大学统一身份认证采用滑动验证，请在官方网页中完成登录与滑块验证，成功后自动同步会话。",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(UjsSpacing.lg),
                                )
                            }
                        }

                        Button(
                            onClick = {
                                viewModel.onEvent(
                                    CampusAuthUiEvent.OpenWebLogin(
                                        studentId = "",
                                        rememberAccount = true,
                                    ),
                                )
                            },
                            shape = UjsRadius.capsuleShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Text("打开统一身份认证网页登录")
                        }
                    }

                    val noticeAlreadyIncludesFailure = notice != null &&
                        autoLogin.lastFailure?.userMessage?.let { notice.contains(it) } == true
                    CampusAutoLoginSettingsCard(
                        autoLogin = autoLogin,
                        showFailureBanner = !noticeAlreadyIncludesFailure,
                        onSetAutoLoginEnabled = { enabled ->
                            viewModel.onEvent(CampusAuthUiEvent.SetAutoLoginEnabled(enabled))
                        },
                        onOpenCredentialEditor = { showCredentialEditor = true },
                        onClearCredentials = {
                            viewModel.onEvent(CampusAuthUiEvent.ClearSavedAutoLoginCredentials)
                        },
                    )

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
                                text = "正在连接 ${current.networkMode.displayLabel()}…",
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
                    CaptchaRequiredSection(
                        challenge = current,
                        viewModel = viewModel,
                    )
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
                        val webSubmitGate = remember(current.loginUrl, current.viaWebVpn) {
                            CampusAuthWebSubmitGate()
                        }
                        Dialog(
                            onDismissRequest = {
                                if (webSubmitGate.tryCloseForCancel()) {
                                    webDialogDismissed = true
                                    viewModel.onEvent(CampusAuthUiEvent.CancelWebLogin)
                                }
                            },
                            properties = DialogProperties(
                                usePlatformDefaultWidth = false,
                                dismissOnClickOutside = false,
                            ),
                        ) {
                            CampusInteractiveWebLoginDialog(
                                challenge = current,
                                campusSessionClient = campusSessionClient,
                                diagnostics = diagnostics,
                                submitGate = webSubmitGate,
                                onComplete = { landingUrl, capturedCookies ->
                                    if (!webSubmitGate.cancelled) {
                                        webDialogDismissed = true
                                        viewModel.onEvent(
                                            CampusAuthUiEvent.CompleteWebLogin(
                                                studentId = current.studentId.trim(),
                                                rememberAccount = true,
                                                viaWebVpn = current.viaWebVpn,
                                                landingUrl = landingUrl,
                                                cookies = capturedCookies,
                                            ),
                                        )
                                    }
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
                                text = "账号：${current.studentId}",
                                style = MaterialTheme.typography.bodyLarge.tabularNumbers(),
                            )
                            Text(
                                text = "当前网络通道：${current.networkMode.displayLabel()}",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }

                    CampusAutoLoginSettingsCard(
                        autoLogin = autoLogin,
                        showFailureBanner = true,
                        onSetAutoLoginEnabled = { enabled ->
                            viewModel.onEvent(CampusAuthUiEvent.SetAutoLoginEnabled(enabled))
                        },
                        onOpenCredentialEditor = { showCredentialEditor = true },
                        onClearCredentials = {
                            viewModel.onEvent(CampusAuthUiEvent.ClearSavedAutoLoginCredentials)
                        },
                    )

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
                        text = "退出将清除校内凭据、已保存的自动登录密码、Cookie 与本机课表绑定（切换校内账号前请先退出），不影响第三方生活服务。",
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
                        onRetry = {
                            if (autoLogin.hasSavedCredentials) {
                                viewModel.onEvent(CampusAuthUiEvent.TriggerAutoLogin)
                            } else {
                                viewModel.onEvent(
                                    CampusAuthUiEvent.OpenWebLogin(
                                        studentId = "",
                                        rememberAccount = true,
                                    ),
                                )
                            }
                        },
                        retryLabel = if (autoLogin.hasSavedCredentials) "一键自动登录" else "重新打开网页认证登录",
                    )
                    if (autoLogin.hasSavedCredentials) {
                        OutlinedButton(
                            onClick = {
                                viewModel.onEvent(
                                    CampusAuthUiEvent.OpenWebLogin(
                                        studentId = "",
                                        rememberAccount = true,
                                    ),
                                )
                            },
                            shape = UjsRadius.capsuleShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Text("打开统一身份认证网页登录")
                        }
                    }
                    OutlinedButton(
                        onClick = { viewModel.onEvent(CampusAuthUiEvent.RefreshSession) },
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text("重试会话检查")
                    }
                    CampusAutoLoginSettingsCard(
                        autoLogin = autoLogin,
                        showFailureBanner = true,
                        onSetAutoLoginEnabled = { enabled ->
                            viewModel.onEvent(CampusAuthUiEvent.SetAutoLoginEnabled(enabled))
                        },
                        onOpenCredentialEditor = { showCredentialEditor = true },
                        onClearCredentials = {
                            viewModel.onEvent(CampusAuthUiEvent.ClearSavedAutoLoginCredentials)
                        },
                    )
                }
            }
        }
    }

    if (showCredentialEditor) {
        CampusAutoLoginCredentialDialog(
            title = if (autoLogin.hasSavedCredentials) "更新自动登录密码" else "保存自动登录密码",
            prefillStudentId = resolvePrefillStudentId(state),
            initialEnableSilent = if (autoLogin.hasSavedCredentials) autoLogin.autoLoginEnabled else true,
            isAuthenticated = isAuthenticated,
            isBusy = autoLogin.isAutoLoggingIn,
            onSaveCredentials = { studentId, password, enableAutoLogin, triggerLoginIfNeeded ->
                viewModel.onEvent(
                    CampusAuthUiEvent.SaveAutoLoginCredentials(
                        studentId = studentId,
                        password = password,
                        enableAutoLogin = enableAutoLogin,
                        triggerLoginIfNeeded = triggerLoginIfNeeded,
                    ),
                )
            },
            onDismiss = { showCredentialEditor = false },
        )
    }
}

@Composable
private fun CaptchaRequiredSection(
    challenge: CampusAuthUiState.CaptchaRequired,
    viewModel: CampusAuthViewModel,
) {
    var captchaBitmap by remember(challenge.captchaImageUrl) { mutableStateOf<android.graphics.Bitmap?>(null) }
    var password by remember(challenge) { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var captchaCode by remember(challenge) { mutableStateOf("") }

    DisposableEffect(Unit) {
        onDispose {
            password = ""
            passwordVisible = false
            captchaCode = ""
        }
    }

    LaunchedEffect(challenge.captchaImageUrl) {
        captchaBitmap = viewModel.loadCaptchaImage()?.let { bytes ->
            runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull()
        }
    }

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
                text = challenge.message.ifBlank { "统一身份认证需要图形验证码，可输入验证码登录或直接打开官方网页登录。" },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            captchaBitmap?.let { bmp ->
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = "统一认证图形验证码",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(UjsTouchTarget.minimum + UjsSpacing.lg),
                )
            }
            if (challenge.studentId.isNotBlank()) {
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    singleLine = true,
                    label = { Text("统一身份认证密码") },
                    visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(
                            onClick = { passwordVisible = !passwordVisible },
                            modifier = Modifier.size(UjsTouchTarget.minimum),
                        ) {
                            Icon(
                                painter = painterResource(
                                    if (passwordVisible) R.drawable.ic_visibility_off else R.drawable.ic_visibility,
                                ),
                                contentDescription = if (passwordVisible) "隐藏密码" else "显示密码",
                            )
                        }
                    },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Next,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = captchaCode,
                    onValueChange = { captchaCode = it },
                    singleLine = true,
                    label = { Text("图形验证码") },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Ascii,
                        imeAction = ImeAction.Done,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    enabled = password.isNotEmpty() && captchaCode.trim().isNotEmpty(),
                    onClick = {
                        val secret = password
                        val code = captchaCode.trim()
                        password = ""
                        passwordVisible = false
                        captchaCode = ""
                        viewModel.onEvent(
                            CampusAuthUiEvent.SubmitLogin(
                                studentId = challenge.studentId,
                                password = secret,
                                rememberAccount = true,
                                captchaCode = code,
                            ),
                        )
                    },
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("提交验证码登录")
                }
            }
            OutlinedButton(
                onClick = {
                    password = ""
                    passwordVisible = false
                    captchaCode = ""
                    viewModel.onEvent(
                        CampusAuthUiEvent.OpenWebLogin(
                            studentId = challenge.studentId,
                            rememberAccount = true,
                        ),
                    )
                },
                shape = UjsRadius.capsuleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text("改用官方网页登录")
            }
        }
    }
}

@Composable
private fun NetworkModeSelector(
    selectedMode: CampusNetworkMode,
    enabled: Boolean,
    onSelectMode: (CampusNetworkMode) -> Unit,
) {
    val modes = CampusNetworkMode.entries
    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
        modes.forEachIndexed { index, mode ->
            SegmentedButton(
                selected = selectedMode == mode,
                enabled = enabled,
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

internal fun CampusAuthUiState.activeNetworkMode(): CampusNetworkMode = when (this) {
    is CampusAuthUiState.SignedOut -> networkMode
    is CampusAuthUiState.SigningIn -> networkMode
    is CampusAuthUiState.CaptchaRequired -> networkMode
    is CampusAuthUiState.WebLoginRequired -> networkMode
    is CampusAuthUiState.Authenticated -> networkMode
    is CampusAuthUiState.VpnConflict -> networkMode
    is CampusAuthUiState.Error -> networkMode
}

internal fun CampusNetworkMode.displayLabel(): String = when (this) {
    CampusNetworkMode.AUTO -> "自动切换"
    CampusNetworkMode.CAMPUS_DIRECT -> "校内直连"
    CampusNetworkMode.WEBVPN -> "WebVPN"
}
