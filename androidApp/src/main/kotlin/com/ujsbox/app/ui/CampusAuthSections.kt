package com.ujsbox.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ujsbox.app.R
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsErrorStateView
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.app.design.toReadableMessage
import com.ujsbox.core.common.DiagnosticLogStore
import com.ujsbox.schoolauth.CAMPUS_SESSION_EXPIRED_NOTICE
import com.ujsbox.schoolauth.CampusAuthUiEvent
import com.ujsbox.schoolauth.CampusAuthUiState
import com.ujsbox.schoolauth.CampusAuthViewModel
import com.ujsbox.schoolauth.CampusAutoLoginStatus
import com.ujsbox.schoolauth.CampusSessionClient

@Composable
internal fun DraftNativeCampusLoginForm(
    draft: CampusAuthDraftState,
    enabled: Boolean,
    viewModel: CampusAuthViewModel,
    onOpenWebLogin: () -> Unit,
) {
    NativeCampusLoginForm(
        studentId = draft.studentId,
        onStudentIdChange = draft::updateStudentId,
        password = draft.boundPasswordFor(draft.studentId),
        onPasswordChange = { draft.updatePassword(draft.studentId, it) },
        passwordVisible = draft.isPasswordVisibleFor(draft.studentId),
        onTogglePasswordVisible = { draft.togglePasswordVisible(draft.studentId) },
        onHidePassword = { draft.passwordVisible = false },
        enabled = enabled,
        onSubmit = { id, secret ->
            if (draft.matchesBoundPassword(id, secret)) {
                viewModel.onEvent(
                    CampusAuthUiEvent.SubmitLogin(
                        studentId = id,
                        password = secret,
                        rememberAccount = true,
                        captchaCode = null,
                    ),
                )
            }
        },
        onOpenWebLogin = onOpenWebLogin,
    )
}

@Composable
internal fun SignedOutAuthSection(
    current: CampusAuthUiState.SignedOut,
    autoLogin: CampusAutoLoginStatus,
    draft: CampusAuthDraftState,
    viewModel: CampusAuthViewModel,
    onOpenWebLogin: () -> Unit,
    onTriggerAutoLogin: () -> Unit,
    onOpenCredentialEditor: () -> Unit,
) {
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
        SavedCredentialsSignedOutActions(
            autoLogin = autoLogin,
            draft = draft,
            viewModel = viewModel,
            onTriggerAutoLogin = onTriggerAutoLogin,
            onOpenWebLogin = onOpenWebLogin,
        )
        val noticeAlreadyIncludesFailure = notice != null &&
            autoLogin.lastFailure?.userMessage?.let { notice.contains(it) } == true
        CampusAutoLoginSettingsCard(
            autoLogin = autoLogin,
            showFailureBanner = !noticeAlreadyIncludesFailure,
            onSetAutoLoginEnabled = { enabled ->
                viewModel.onEvent(CampusAuthUiEvent.SetAutoLoginEnabled(enabled))
            },
            onOpenCredentialEditor = onOpenCredentialEditor,
            onClearCredentials = {
                viewModel.onEvent(CampusAuthUiEvent.ClearSavedAutoLoginCredentials)
            },
        )
    } else {
        DraftNativeCampusLoginForm(
            draft = draft,
            enabled = !autoLogin.isAutoLoggingIn,
            viewModel = viewModel,
            onOpenWebLogin = onOpenWebLogin,
        )
    }

    SecurityPrivacyNote()
}

@Composable
private fun SavedCredentialsSignedOutActions(
    autoLogin: CampusAutoLoginStatus,
    draft: CampusAuthDraftState,
    viewModel: CampusAuthViewModel,
    onTriggerAutoLogin: () -> Unit,
    onOpenWebLogin: () -> Unit,
) {
    var showManualLogin by remember(autoLogin.isAutoLoginPaused, autoLogin.hasSavedCredentials) {
        mutableStateOf(autoLogin.isAutoLoginPaused)
    }

    Button(
        onClick = onTriggerAutoLogin,
        shape = UjsRadius.capsuleShape,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = UjsTouchTarget.minimum),
    ) {
        Text("一键自动登录")
    }

    if (showManualLogin) {
        DraftNativeCampusLoginForm(
            draft = draft,
            enabled = !autoLogin.isAutoLoggingIn,
            viewModel = viewModel,
            onOpenWebLogin = onOpenWebLogin,
        )
    } else {
        OutlinedButton(
            onClick = { showManualLogin = true },
            shape = UjsRadius.capsuleShape,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = UjsTouchTarget.minimum),
        ) {
            Text("账号密码登录")
        }
        OutlinedButton(
            onClick = onOpenWebLogin,
            shape = UjsRadius.capsuleShape,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = UjsTouchTarget.minimum),
        ) {
            Text("打开统一身份认证网页登录")
        }
    }
}

@Composable
internal fun SigningInStatusCard(current: CampusAuthUiState.SigningIn) {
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

@Composable
internal fun CaptchaRequiredStateSection(
    current: CampusAuthUiState.CaptchaRequired,
    draft: CampusAuthDraftState,
    viewModel: CampusAuthViewModel,
    onOpenWebLogin: () -> Unit,
) {
    val challengeOwner = current.studentId.trim()
    CaptchaRequiredSection(
        challenge = current,
        password = draft.boundPasswordFor(challengeOwner),
        onPasswordChange = { draft.updatePassword(challengeOwner, it) },
        passwordVisible = draft.isPasswordVisibleFor(challengeOwner),
        onTogglePasswordVisible = { draft.togglePasswordVisible(challengeOwner) },
        onHidePassword = { draft.passwordVisible = false },
        onSubmit = { secret, code ->
            if (challengeOwner.isNotEmpty() && draft.matchesBoundPassword(challengeOwner, secret)) {
                viewModel.onEvent(
                    CampusAuthUiEvent.SubmitLogin(
                        studentId = challengeOwner,
                        password = secret,
                        rememberAccount = true,
                        captchaCode = code,
                    ),
                )
            }
        },
        onOpenWebLogin = onOpenWebLogin,
        viewModel = viewModel,
    )
}

@Composable
internal fun WebLoginRequiredSection(
    current: CampusAuthUiState.WebLoginRequired,
    viewModel: CampusAuthViewModel,
    campusSessionClient: CampusSessionClient,
    diagnostics: DiagnosticLogStore?,
) {
    var webDialogDismissed by remember(current) { mutableStateOf(false) }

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
                                studentId = "",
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

@Composable
internal fun AuthenticatedAuthSection(
    current: CampusAuthUiState.Authenticated,
    autoLogin: CampusAutoLoginStatus,
    draft: CampusAuthDraftState,
    viewModel: CampusAuthViewModel,
    onOpenCredentialEditor: () -> Unit,
) {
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
        onOpenCredentialEditor = onOpenCredentialEditor,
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
        onClick = {
            draft.clearAll()
            viewModel.onEvent(CampusAuthUiEvent.SignOut)
        },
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

@Composable
internal fun ErrorAuthSection(
    current: CampusAuthUiState.Error,
    autoLogin: CampusAutoLoginStatus,
    draft: CampusAuthDraftState,
    viewModel: CampusAuthViewModel,
    onOpenWebLogin: () -> Unit,
    onTriggerAutoLogin: () -> Unit,
    onOpenCredentialEditor: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        var showManualLogin by remember(current, autoLogin.hasSavedCredentials, autoLogin.isAutoLoginPaused) {
            mutableStateOf(!autoLogin.hasSavedCredentials || autoLogin.isAutoLoginPaused)
        }
        if (showManualLogin) {
            AuthErrorBanner(message = current.error.toReadableMessage())
            DraftNativeCampusLoginForm(
                draft = draft,
                enabled = !autoLogin.isAutoLoggingIn,
                viewModel = viewModel,
                onOpenWebLogin = onOpenWebLogin,
            )
        } else {
            UjsErrorStateView(
                error = current.error,
                onRetry = onTriggerAutoLogin,
                retryLabel = "一键自动登录",
            )
            OutlinedButton(
                onClick = { showManualLogin = true },
                shape = UjsRadius.capsuleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text("账号密码登录")
            }
            OutlinedButton(
                onClick = onOpenWebLogin,
                shape = UjsRadius.capsuleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text("打开统一身份认证网页登录")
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
        }
        if (autoLogin.hasSavedCredentials) {
            CampusAutoLoginSettingsCard(
                autoLogin = autoLogin,
                showFailureBanner = true,
                onSetAutoLoginEnabled = { enabled ->
                    viewModel.onEvent(CampusAuthUiEvent.SetAutoLoginEnabled(enabled))
                },
                onOpenCredentialEditor = onOpenCredentialEditor,
                onClearCredentials = {
                    viewModel.onEvent(CampusAuthUiEvent.ClearSavedAutoLoginCredentials)
                },
            )
        }
    }
}

@Composable
private fun AuthErrorBanner(message: String) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = UjsRadius.cardShape,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(UjsSpacing.lg),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_warning),
                contentDescription = null,
                modifier = Modifier.size(UjsSpacing.xxl),
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun NativeCampusLoginForm(
    studentId: String,
    onStudentIdChange: (String) -> Unit,
    password: String,
    onPasswordChange: (String) -> Unit,
    passwordVisible: Boolean,
    onTogglePasswordVisible: () -> Unit,
    onHidePassword: () -> Unit,
    enabled: Boolean,
    onSubmit: (studentId: String, password: String) -> Unit,
    onOpenWebLogin: () -> Unit,
) {
    val canSubmit = enabled && studentId.trim().isNotEmpty() && password.isNotEmpty()
    val submitCredentials: () -> Unit = {
        val trimmedId = studentId.trim()
        val secret = password
        if (enabled && trimmedId.isNotEmpty() && secret.isNotEmpty()) {
            onHidePassword()
            onSubmit(trimmedId, secret)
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
            OutlinedTextField(
                value = studentId,
                onValueChange = onStudentIdChange,
                enabled = enabled,
                singleLine = true,
                label = { Text("学号 / 统一认证账号") },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Ascii,
                    imeAction = ImeAction.Next,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { contentType = ContentType.Username },
            )
            OutlinedTextField(
                value = password,
                onValueChange = onPasswordChange,
                enabled = enabled,
                singleLine = true,
                label = { Text("统一身份认证密码") },
                visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(
                        onClick = onTogglePasswordVisible,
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
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(
                    onDone = { submitCredentials() },
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { contentType = ContentType.Password },
            )
            Button(
                enabled = canSubmit,
                onClick = submitCredentials,
                shape = UjsRadius.capsuleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text("登录")
            }
            TextButton(
                enabled = enabled,
                onClick = onOpenWebLogin,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text("改用官方网页登录")
            }
        }
    }
}
