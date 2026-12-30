package com.ujsbox.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.schoolauth.CampusAuthUiState
import com.ujsbox.schoolauth.CampusAutoLoginStatus
import com.ujsbox.schoolauth.PendingAutoLoginSave

internal const val AUTO_LOGIN_PROMPT_COUNTDOWN_SECONDS = 3
private const val ANONYMOUS_WEB_ACCOUNT_LABEL = "校内已认证账号"

internal fun resolvePendingCredentialSave(
    authState: CampusAuthUiState,
    autoLogin: CampusAutoLoginStatus,
): PendingAutoLoginSave? = autoLogin.pendingCredentialSave?.takeIf {
    !autoLogin.isAutoLoggingIn && authState is CampusAuthUiState.Authenticated
}

internal fun shouldPresentAutoLoginPrompt(
    authState: CampusAuthUiState,
    autoLogin: CampusAutoLoginStatus,
): Boolean = autoLogin.shouldPromptSetup &&
    autoLogin.pendingCredentialSave == null &&
    !autoLogin.isAutoLoggingIn &&
    authState !is CampusAuthUiState.SigningIn &&
    authState !is CampusAuthUiState.WebLoginRequired &&
    authState !is CampusAuthUiState.CaptchaRequired &&
    authState !is CampusAuthUiState.SliderCaptchaRequired

internal fun interactiveChallengeKey(authState: CampusAuthUiState): String? = when (authState) {
    is CampusAuthUiState.WebLoginRequired -> "web:${authState.loginUrl}:${authState.viaWebVpn}"
    is CampusAuthUiState.CaptchaRequired -> "captcha:${authState.studentId}:${authState.captchaImageUrl.orEmpty()}"
    is CampusAuthUiState.SliderCaptchaRequired -> "slider:${authState.challengeId}"
    else -> null
}

internal fun resolvePrefillStudentId(authState: CampusAuthUiState): String = when (authState) {
    is CampusAuthUiState.Authenticated -> authState.studentId.trim()
        .takeIf { it.isNotEmpty() && it != ANONYMOUS_WEB_ACCOUNT_LABEL && !it.startsWith("*") }.orEmpty()
    is CampusAuthUiState.SignedOut -> authState.savedStudentId.trim()
        .takeIf { it.isNotEmpty() && it != ANONYMOUS_WEB_ACCOUNT_LABEL && !it.startsWith("*") }.orEmpty()
    is CampusAuthUiState.CaptchaRequired -> authState.studentId.trim()
        .takeIf { it.isNotEmpty() && it != ANONYMOUS_WEB_ACCOUNT_LABEL && !it.startsWith("*") }.orEmpty()
    is CampusAuthUiState.SliderCaptchaRequired -> authState.studentId.trim()
        .takeIf { it.isNotEmpty() && it != ANONYMOUS_WEB_ACCOUNT_LABEL && !it.startsWith("*") }.orEmpty()
    else -> ""
}

@Composable
internal fun AutoLoginLockTitleRow(title: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_lock),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(UjsSpacing.xxl),
        )
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
internal fun AutoLoginErrorBanner(errorText: String) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = UjsRadius.cardShape,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = errorText,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(UjsSpacing.md),
        )
    }
}

@Composable
internal fun SilentAutoLoginSwitchRow(
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = UjsTouchTarget.minimum),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
            Text("下线时后台静默自动登录", style = MaterialTheme.typography.bodyMedium)
            Text(
                text = "关闭后仍可点击按钮一键自动登录",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
        )
    }
}

@Composable
internal fun CampusAutoLoginCredentialDialog(
    title: String,
    prefillStudentId: String,
    initialEnableSilent: Boolean,
    isAuthenticated: Boolean,
    isBusy: Boolean,
    onSaveCredentials: (studentId: String, password: String, enableAutoLogin: Boolean, triggerLoginIfNeeded: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var studentId by remember(prefillStudentId) { mutableStateOf(prefillStudentId) }
    var password by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var enableSilentAutoLogin by remember(initialEnableSilent) { mutableStateOf(initialEnableSilent) }

    DisposableEffect(Unit) {
        onDispose {
            password = ""
            passwordVisible = false
        }
    }

    Dialog(
        onDismissRequest = {
            if (!isBusy) {
                password = ""
                passwordVisible = false
                onDismiss()
            }
        },
        properties = DialogProperties(
            dismissOnBackPress = !isBusy,
            dismissOnClickOutside = !isBusy,
            usePlatformDefaultWidth = false,
        ),
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = UjsRadius.cardShape,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.xl)
                .imePadding(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(UjsSpacing.xl),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                AutoLoginCredentialFields(
                    studentId = studentId,
                    onStudentIdChange = { studentId = it },
                    password = password,
                    onPasswordChange = { password = it },
                    passwordVisible = passwordVisible,
                    onTogglePasswordVisible = { passwordVisible = !passwordVisible },
                    enableSilentAutoLogin = enableSilentAutoLogin,
                    onEnableSilentAutoLoginChange = { enableSilentAutoLogin = it },
                    enabled = !isBusy,
                )
                val canSave = studentId.trim().isNotEmpty() && password.isNotEmpty() && !isBusy
                Button(
                    enabled = canSave,
                    onClick = {
                        val trimmedId = studentId.trim()
                        val secret = password
                        password = ""
                        passwordVisible = false
                        onSaveCredentials(trimmedId, secret, enableSilentAutoLogin, !isAuthenticated)
                        onDismiss()
                    },
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text(if (isAuthenticated) "保存密码" else "保存并登录")
                }
                OutlinedButton(
                    enabled = !isBusy,
                    onClick = {
                        password = ""
                        passwordVisible = false
                        onDismiss()
                    },
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("取消")
                }
            }
        }
    }
}

@Composable
internal fun AutoLoginCredentialFields(
    studentId: String,
    onStudentIdChange: (String) -> Unit,
    password: String,
    onPasswordChange: (String) -> Unit,
    passwordVisible: Boolean,
    onTogglePasswordVisible: () -> Unit,
    enableSilentAutoLogin: Boolean,
    onEnableSilentAutoLoginChange: (Boolean) -> Unit,
    enabled: Boolean,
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
        modifier = Modifier
            .fillMaxWidth()
            .semantics { contentType = ContentType.Password },
    )
    SilentAutoLoginSwitchRow(
        checked = enableSilentAutoLogin,
        enabled = enabled,
        onCheckedChange = onEnableSilentAutoLoginChange,
    )
    Text(
        text = "学号密码仅加密存储于本机 Android Keystore + Tink，不上传且不进日志或备份。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
