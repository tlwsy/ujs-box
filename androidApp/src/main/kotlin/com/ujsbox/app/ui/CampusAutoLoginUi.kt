package com.ujsbox.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.app.design.toReadableMessage
import com.ujsbox.core.common.DomainError
import com.ujsbox.schoolauth.CAMPUS_SESSION_EXPIRED_NOTICE
import com.ujsbox.schoolauth.CampusAuthUiState
import com.ujsbox.schoolauth.CampusAutoLoginStatus
import com.ujsbox.schoolauth.PendingAutoLoginSave
import kotlinx.coroutines.delay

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
internal fun CampusPendingCredentialSaveDialog(
    pending: PendingAutoLoginSave,
    isBusy: Boolean,
    onConfirm: (promptId: String, enableAutoLogin: Boolean) -> Unit,
    onDiscard: (promptId: String) -> Unit,
    countdownSeconds: Int = AUTO_LOGIN_PROMPT_COUNTDOWN_SECONDS,
) {
    val promptId = pending.promptId
    var remainingSeconds by remember(promptId, countdownSeconds) {
        mutableIntStateOf(countdownSeconds.coerceAtLeast(0))
    }
    var enableSilentAutoLogin by remember(promptId) { mutableStateOf(true) }
    var decided by remember(promptId) { mutableStateOf(false) }
    val interactive = !isBusy && !decided
    val canClose = remainingSeconds == 0 && interactive

    LaunchedEffect(promptId, countdownSeconds) {
        while (remainingSeconds > 0) {
            delay(1_000L)
            remainingSeconds = (remainingSeconds - 1).coerceAtLeast(0)
        }
    }

    val confirmLabel = when {
        pending.isUpdate && enableSilentAutoLogin -> "更新并开启"
        pending.isUpdate -> "仅更新密码"
        enableSilentAutoLogin -> "保存并开启"
        else -> "仅保存密码"
    }

    Dialog(
        onDismissRequest = {
            if (canClose) {
                decided = true
                onDiscard(promptId)
            }
        },
        properties = DialogProperties(
            dismissOnBackPress = canClose,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
        ),
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = UjsRadius.cardShape,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.xl),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(UjsSpacing.xl),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
            ) {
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
                        text = if (pending.isUpdate) "更新自动登录密码" else "保存自动登录密码",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }

                if (!pending.isUpdate) {
                    Text(
                        text = "江苏大学统一身份认证限制单端登录，在其他设备或网页登录后本机会被踢下线（本地课表与缓存不会丢失）。保存后可在下线时自动重登。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = UjsRadius.cardShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(UjsSpacing.lg),
                        verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "学号",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = pending.studentIdHint,
                                style = MaterialTheme.typography.bodyLarge.tabularNumbers(),
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "密码",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = "••••••••",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }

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
                        checked = enableSilentAutoLogin,
                        onCheckedChange = { enableSilentAutoLogin = it },
                        enabled = interactive,
                    )
                }

                Text(
                    text = "凭据仅通过 Android Keystore + Tink 硬件加密存于本机，不上传且不进日志或备份。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Button(
                    enabled = interactive,
                    onClick = {
                        if (!decided) {
                            decided = true
                            onConfirm(promptId, enableSilentAutoLogin)
                        }
                    },
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text(confirmLabel)
                }

                OutlinedButton(
                    enabled = canClose,
                    onClick = {
                        if (canClose) {
                            decided = true
                            onDiscard(promptId)
                        }
                    },
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text(
                        text = if (remainingSeconds > 0) "暂不保存 (${remainingSeconds}s)" else "暂不保存",
                        style = MaterialTheme.typography.labelLarge.tabularNumbers(),
                    )
                }
            }
        }
    }
}

@Composable
internal fun CampusAutoLoginPromptDialog(
    prefillStudentId: String,
    isAuthenticated: Boolean,
    isBusy: Boolean,
    authError: DomainError? = null,
    onSaveCredentials: (studentId: String, password: String, enableAutoLogin: Boolean, triggerLoginIfNeeded: Boolean) -> Unit,
    onDismissPrompt: () -> Unit,
    countdownSeconds: Int = AUTO_LOGIN_PROMPT_COUNTDOWN_SECONDS,
) {
    var remainingSeconds by remember(countdownSeconds) { mutableIntStateOf(countdownSeconds.coerceAtLeast(0)) }
    var editingCredentials by remember { mutableStateOf(false) }
    var studentId by remember(prefillStudentId) { mutableStateOf(prefillStudentId) }
    var password by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var enableSilentAutoLogin by remember { mutableStateOf(true) }
    var submitting by remember { mutableStateOf(false) }
    var saveAttemptId by remember { mutableIntStateOf(0) }
    var actionError by remember { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            password = ""
            passwordVisible = false
        }
    }

    LaunchedEffect(countdownSeconds) {
        while (remainingSeconds > 0) {
            delay(1_000L)
            remainingSeconds = (remainingSeconds - 1).coerceAtLeast(0)
        }
    }

    LaunchedEffect(saveAttemptId) {
        if (saveAttemptId > 0) {
            // Settle guard: if storage fails synchronously with an identical Error,
            // unlock the form even when authError equality prevents a separate change event.
            delay(350L)
            if (!isBusy && submitting) {
                submitting = false
                if (authError != null) {
                    actionError = authError.toReadableMessage()
                }
            }
        }
    }

    LaunchedEffect(authError) {
        if (authError != null && saveAttemptId > 0) {
            submitting = false
            actionError = authError.toReadableMessage()
        }
    }

    val effectiveBusy = isBusy || submitting
    val canClose = remainingSeconds == 0 && !isBusy

    Dialog(
        onDismissRequest = {
            if (canClose && !editingCredentials) {
                password = ""
                passwordVisible = false
                onDismissPrompt()
            }
        },
        properties = DialogProperties(
            dismissOnBackPress = canClose && !editingCredentials,
            dismissOnClickOutside = false,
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
                        text = if (editingCredentials) "保存自动登录密码" else "开启自动登录，避免被踢下线",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }

                actionError?.let { errorText ->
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

                if (!editingCredentials) {
                    Text(
                        text = "江苏大学统一身份认证限制单端登录。在网页或其他设备登录后，本机会被服务端强制踢下线（本地课表与缓存数据不会丢失）。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "你可以自动保存学号与密码，在账号下线时实现后台静默自动登录或一键重登，无需反复手动输入。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = UjsRadius.cardShape,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(UjsSpacing.md),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_lock),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(UjsSpacing.lg),
                            )
                            Text(
                                text = "凭据仅通过 Android Keystore + Tink 硬件加密存于本机，不上传、不进日志或备份，随时可关闭或删除。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    Button(
                        enabled = !effectiveBusy,
                        onClick = {
                            actionError = null
                            editingCredentials = true
                        },
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text("保存密码并开启")
                    }

                    OutlinedButton(
                        enabled = canClose,
                        onClick = {
                            password = ""
                            passwordVisible = false
                            actionError = null
                            onDismissPrompt()
                        },
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text(
                            text = if (remainingSeconds > 0) "暂不开启 (${remainingSeconds}s)" else "暂不开启",
                            style = MaterialTheme.typography.labelLarge.tabularNumbers(),
                        )
                    }
                } else {
                    AutoLoginCredentialFields(
                        studentId = studentId,
                        onStudentIdChange = {
                            studentId = it
                            actionError = null
                        },
                        password = password,
                        onPasswordChange = {
                            password = it
                            actionError = null
                        },
                        passwordVisible = passwordVisible,
                        onTogglePasswordVisible = { passwordVisible = !passwordVisible },
                        enableSilentAutoLogin = enableSilentAutoLogin,
                        onEnableSilentAutoLoginChange = { enableSilentAutoLogin = it },
                        enabled = !effectiveBusy,
                    )

                    val canSave = studentId.trim().isNotEmpty() && password.isNotEmpty() && !effectiveBusy
                    Button(
                        enabled = canSave,
                        onClick = {
                            val trimmedId = studentId.trim()
                            val secret = password
                            password = ""
                            passwordVisible = false
                            actionError = null
                            submitting = true
                            saveAttemptId++
                            onSaveCredentials(trimmedId, secret, enableSilentAutoLogin, !isAuthenticated)
                        },
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text(if (effectiveBusy) "保存中…" else "保存并开启")
                    }

                    OutlinedButton(
                        enabled = !isBusy,
                        onClick = {
                            password = ""
                            passwordVisible = false
                            actionError = null
                            submitting = false
                            editingCredentials = false
                        },
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text("返回")
                    }
                }
            }
        }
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
private fun AutoLoginCredentialFields(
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
            checked = enableSilentAutoLogin,
            onCheckedChange = onEnableSilentAutoLoginChange,
            enabled = enabled,
        )
    }
    Text(
        text = "学号密码仅加密存储于本机 Android Keystore + Tink，不上传且不进日志或备份。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
internal fun CampusAutoLoginSettingsCard(
    autoLogin: CampusAutoLoginStatus,
    showFailureBanner: Boolean,
    onSetAutoLoginEnabled: (Boolean) -> Unit,
    onOpenCredentialEditor: () -> Unit,
    onClearCredentials: () -> Unit,
) {
    val semantic = LocalUjsSemanticColors.current
    var confirmClear by remember { mutableStateOf(false) }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = UjsRadius.cardShape,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(UjsSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_lock),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(UjsSpacing.xl),
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                    Text("自动登录与密码管理", style = MaterialTheme.typography.titleMedium)
                    if (autoLogin.hasSavedCredentials && autoLogin.savedStudentIdHint.isNotBlank()) {
                        Text(
                            text = "已加密保存账号：${autoLogin.savedStudentIdHint}",
                            style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (autoLogin.hasSavedCredentials) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = UjsTouchTarget.minimum),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md),
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                        Text("会话失效时后台静默自动登录", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            text = if (autoLogin.autoLoginEnabled) {
                                "被其他端踢下线时自动恢复连接"
                            } else {
                                "已关闭静默登录，仍保留已存密码用于一键登录"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = autoLogin.autoLoginEnabled,
                        onCheckedChange = onSetAutoLoginEnabled,
                        enabled = !autoLogin.isAutoLoggingIn,
                    )
                }

                if (autoLogin.isAutoLoginPaused) {
                    Surface(
                        color = semantic.warningContainer,
                        contentColor = semantic.onWarningContainer,
                        shape = UjsRadius.cardShape,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(UjsSpacing.md),
                            verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                        ) {
                            Text("后台自动重试已暂停", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = autoLogin.lastFailure?.userMessage
                                    ?: "为避免校园账号被锁，自动登录已暂停。请更新密码或手动登录一次以恢复。",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                } else if (showFailureBanner && autoLogin.lastFailure != null) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = UjsRadius.cardShape,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = autoLogin.lastFailure!!.userMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(UjsSpacing.md),
                        )
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                ) {
                    OutlinedButton(
                        enabled = !autoLogin.isAutoLoggingIn,
                        onClick = onOpenCredentialEditor,
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text("更新密码")
                    }
                    TextButton(
                        enabled = !autoLogin.isAutoLoggingIn,
                        onClick = { confirmClear = true },
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text("删除已存密码", color = MaterialTheme.colorScheme.error)
                    }
                }
            } else {
                Text(
                    text = "因学校限制单端登录，保存学号与密码后，在其他设备登录导致本机下线时可自动恢复连接。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(
                    enabled = !autoLogin.isAutoLoggingIn,
                    onClick = onOpenCredentialEditor,
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("保存密码并开启自动登录")
                }
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            shape = UjsRadius.cardShape,
            title = { Text("删除已保存的密码？") },
            text = {
                Text("将从本机硬件安全存储中彻底清除已保存的学号与密码并关闭自动登录，不影响当前已登录会话与本地课表。")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClear = false
                        onClearCredentials()
                    },
                    modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
                ) {
                    Text("删除密码", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { confirmClear = false },
                    modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
                ) {
                    Text("取消")
                }
            },
        )
    }
}

@Composable
internal fun TodayCampusSessionRecoveryCard(
    autoLogin: CampusAutoLoginStatus,
    signedOutNotice: String? = null,
    onTriggerAutoLogin: () -> Unit,
    onLogin: () -> Unit,
) {
    val semantic = LocalUjsSemanticColors.current
    Surface(
        shape = UjsRadius.cardShape,
        color = if (autoLogin.isAutoLoginPaused) semantic.warningContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = if (autoLogin.isAutoLoginPaused) semantic.onWarningContainer else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(UjsSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            ) {
                Icon(
                    painter = painterResource(
                        if (autoLogin.isAutoLoggingIn) R.drawable.ic_refresh else R.drawable.ic_warning,
                    ),
                    contentDescription = null,
                    tint = if (autoLogin.isAutoLoginPaused) semantic.onWarningContainer else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(UjsSpacing.xl),
                )
                Text(
                    text = when {
                        autoLogin.isAutoLoggingIn -> "正在自动恢复校园连接…"
                        autoLogin.isAutoLoginPaused -> "自动登录已暂停"
                        autoLogin.sessionKickedOut -> "校园会话已下线"
                        else -> "当前线路未连接"
                    },
                    style = MaterialTheme.typography.titleMedium,
                )
            }

            if (autoLogin.isAutoLoggingIn) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(
                    text = "本地课表与缓存数据已安全保留，正在尝试自动重新连接。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                val detail = when {
                    autoLogin.lastFailure != null -> {
                        val failure = autoLogin.lastFailure!!.userMessage
                        if (autoLogin.sessionKickedOut && !failure.contains("本地数据")) {
                            "$failure 本地课表与缓存数据未丢失。"
                        } else {
                            failure
                        }
                    }
                    autoLogin.sessionKickedOut -> signedOutNotice?.takeIf { it.isNotBlank() } ?: CAMPUS_SESSION_EXPIRED_NOTICE
                    else -> signedOutNotice?.takeIf { it.isNotBlank() } ?: "当前网络线路尚未连接，可切换线路或重新连接。"
                }
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodyMedium,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                ) {
                    if (autoLogin.hasSavedCredentials) {
                        Button(
                            onClick = onTriggerAutoLogin,
                            shape = UjsRadius.capsuleShape,
                            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Text("一键自动登录")
                        }
                        OutlinedButton(
                            onClick = onLogin,
                            shape = UjsRadius.capsuleShape,
                            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Text("手动登录")
                        }
                    } else {
                        Button(
                            onClick = onLogin,
                            shape = UjsRadius.capsuleShape,
                            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Text("重新连接")
                        }
                    }
                }
            }
        }
    }
}
