package com.ujsbox.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ujsbox.app.R
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.app.design.toReadableMessage
import com.ujsbox.core.common.DomainError
import com.ujsbox.schoolauth.PendingAutoLoginSave
import kotlinx.coroutines.delay

private fun pendingSaveConfirmLabel(isUpdate: Boolean, enableSilentAutoLogin: Boolean): String = when {
    isUpdate && enableSilentAutoLogin -> "更新并开启"
    isUpdate -> "仅更新密码"
    enableSilentAutoLogin -> "保存并开启"
    else -> "仅保存密码"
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
                AutoLoginLockTitleRow(
                    title = if (pending.isUpdate) "更新自动登录密码" else "保存自动登录密码",
                )

                if (!pending.isUpdate) {
                    Text(
                        text = "江苏大学统一身份认证限制单端登录，在其他设备或网页登录后本机会被踢下线（本地课表与缓存不会丢失）。保存后可在下线时自动重登。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                PendingCredentialSummaryCard(studentIdHint = pending.studentIdHint)

                SilentAutoLoginSwitchRow(
                    checked = enableSilentAutoLogin,
                    enabled = interactive,
                    onCheckedChange = { enableSilentAutoLogin = it },
                )

                Text(
                    text = "凭据仅通过 Android Keystore + Tink 硬件加密存于本机，不上传且不进日志或备份。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                PendingCredentialSaveActions(
                    confirmLabel = pendingSaveConfirmLabel(pending.isUpdate, enableSilentAutoLogin),
                    interactive = interactive,
                    canClose = canClose,
                    remainingSeconds = remainingSeconds,
                    onConfirm = {
                        if (!decided) {
                            decided = true
                            onConfirm(promptId, enableSilentAutoLogin)
                        }
                    },
                    onDiscard = {
                        if (canClose) {
                            decided = true
                            onDiscard(promptId)
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun PendingCredentialSummaryCard(studentIdHint: String) {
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
                    text = studentIdHint,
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
}

@Composable
private fun PendingCredentialSaveActions(
    confirmLabel: String,
    interactive: Boolean,
    canClose: Boolean,
    remainingSeconds: Int,
    onConfirm: () -> Unit,
    onDiscard: () -> Unit,
) {
    Button(
        enabled = interactive,
        onClick = onConfirm,
        shape = UjsRadius.capsuleShape,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = UjsTouchTarget.minimum),
    ) {
        Text(confirmLabel)
    }

    OutlinedButton(
        enabled = canClose,
        onClick = onDiscard,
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

private data class AutoLoginEditorUiState(
    val studentId: String,
    val password: String,
    val passwordVisible: Boolean,
    val enableSilentAutoLogin: Boolean,
    val isBusy: Boolean,
    val effectiveBusy: Boolean,
)

private data class AutoLoginPromptBodyState(
    val editingCredentials: Boolean,
    val actionError: String?,
    val canClose: Boolean,
    val remainingSeconds: Int,
    val editor: AutoLoginEditorUiState,
)

private data class AutoLoginPromptCallbacks(
    val onStartEditing: () -> Unit,
    val onDismiss: () -> Unit,
    val onStudentIdChange: (String) -> Unit,
    val onPasswordChange: (String) -> Unit,
    val onTogglePasswordVisible: () -> Unit,
    val onEnableSilentAutoLoginChange: (Boolean) -> Unit,
    val onSave: () -> Unit,
    val onBack: () -> Unit,
)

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

    val clearTransientPassword: () -> Unit = {
        password = ""
        passwordVisible = false
    }

    AutoLoginPromptEffects(
        countdownSeconds = countdownSeconds,
        onUpdateRemaining = { remainingSeconds = it },
        saveAttemptId = saveAttemptId,
        isBusy = isBusy,
        submitting = submitting,
        authError = authError,
        onUnlockWithError = { message ->
            submitting = false
            if (message != null) {
                actionError = message
            }
        },
        onDisposePassword = clearTransientPassword,
    )

    val effectiveBusy = isBusy || submitting
    val canClose = remainingSeconds == 0 && !isBusy

    Dialog(
        onDismissRequest = {
            if (canClose && !editingCredentials) {
                clearTransientPassword()
                onDismissPrompt()
            }
        },
        properties = DialogProperties(
            dismissOnBackPress = canClose && !editingCredentials,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
        ),
    ) {
        AutoLoginPromptBody(
            state = AutoLoginPromptBodyState(
                editingCredentials = editingCredentials,
                actionError = actionError,
                canClose = canClose,
                remainingSeconds = remainingSeconds,
                editor = AutoLoginEditorUiState(
                    studentId = studentId,
                    password = password,
                    passwordVisible = passwordVisible,
                    enableSilentAutoLogin = enableSilentAutoLogin,
                    isBusy = isBusy,
                    effectiveBusy = effectiveBusy,
                ),
            ),
            callbacks = AutoLoginPromptCallbacks(
                onStartEditing = {
                    actionError = null
                    editingCredentials = true
                },
                onDismiss = {
                    clearTransientPassword()
                    actionError = null
                    onDismissPrompt()
                },
                onStudentIdChange = {
                    studentId = it
                    actionError = null
                },
                onPasswordChange = {
                    password = it
                    actionError = null
                },
                onTogglePasswordVisible = { passwordVisible = !passwordVisible },
                onEnableSilentAutoLoginChange = { enableSilentAutoLogin = it },
                onSave = {
                    val trimmedId = studentId.trim()
                    val secret = password
                    clearTransientPassword()
                    actionError = null
                    submitting = true
                    saveAttemptId++
                    onSaveCredentials(trimmedId, secret, enableSilentAutoLogin, !isAuthenticated)
                },
                onBack = {
                    clearTransientPassword()
                    actionError = null
                    submitting = false
                    editingCredentials = false
                },
            ),
        )
    }
}

@Composable
private fun AutoLoginPromptEffects(
    countdownSeconds: Int,
    onUpdateRemaining: (Int) -> Unit,
    saveAttemptId: Int,
    isBusy: Boolean,
    submitting: Boolean,
    authError: DomainError?,
    onUnlockWithError: (String?) -> Unit,
    onDisposePassword: () -> Unit,
) {
    val latestIsBusy by rememberUpdatedState(isBusy)
    val latestSubmitting by rememberUpdatedState(submitting)
    val latestAuthError by rememberUpdatedState(authError)
    val latestOnUpdateRemaining by rememberUpdatedState(onUpdateRemaining)
    val latestOnUnlockWithError by rememberUpdatedState(onUnlockWithError)
    val latestOnDisposePassword by rememberUpdatedState(onDisposePassword)

    DisposableEffect(Unit) {
        onDispose { latestOnDisposePassword() }
    }

    LaunchedEffect(countdownSeconds) {
        var left = countdownSeconds.coerceAtLeast(0)
        while (left > 0) {
            delay(1_000L)
            left = (left - 1).coerceAtLeast(0)
            latestOnUpdateRemaining(left)
        }
    }

    LaunchedEffect(saveAttemptId) {
        if (saveAttemptId > 0) {
            // Settle guard: if storage fails synchronously with an identical Error,
            // unlock the form even when authError equality prevents a separate change event.
            delay(350L)
            if (!latestIsBusy && latestSubmitting) {
                latestOnUnlockWithError(latestAuthError?.toReadableMessage())
            }
        }
    }

    LaunchedEffect(authError) {
        if (authError != null && saveAttemptId > 0) {
            latestOnUnlockWithError(authError.toReadableMessage())
        }
    }
}

@Composable
private fun AutoLoginPromptBody(
    state: AutoLoginPromptBodyState,
    callbacks: AutoLoginPromptCallbacks,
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
            AutoLoginLockTitleRow(
                title = if (state.editingCredentials) "保存自动登录密码" else "开启自动登录，避免被踢下线",
            )

            state.actionError?.let { AutoLoginErrorBanner(it) }

            if (!state.editingCredentials) {
                AutoLoginPromptIntroSection(
                    effectiveBusy = state.editor.effectiveBusy,
                    canClose = state.canClose,
                    remainingSeconds = state.remainingSeconds,
                    onStartEditing = callbacks.onStartEditing,
                    onDismiss = callbacks.onDismiss,
                )
            } else {
                AutoLoginPromptEditorSection(
                    state = state.editor,
                    onStudentIdChange = callbacks.onStudentIdChange,
                    onPasswordChange = callbacks.onPasswordChange,
                    onTogglePasswordVisible = callbacks.onTogglePasswordVisible,
                    onEnableSilentAutoLoginChange = callbacks.onEnableSilentAutoLoginChange,
                    onSave = callbacks.onSave,
                    onBack = callbacks.onBack,
                )
            }
        }
    }
}

@Composable
private fun AutoLoginPromptIntroSection(
    effectiveBusy: Boolean,
    canClose: Boolean,
    remainingSeconds: Int,
    onStartEditing: () -> Unit,
    onDismiss: () -> Unit,
) {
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
        onClick = onStartEditing,
        shape = UjsRadius.capsuleShape,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = UjsTouchTarget.minimum),
    ) {
        Text("保存密码并开启")
    }

    OutlinedButton(
        enabled = canClose,
        onClick = onDismiss,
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
}

@Composable
private fun AutoLoginPromptEditorSection(
    state: AutoLoginEditorUiState,
    onStudentIdChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onTogglePasswordVisible: () -> Unit,
    onEnableSilentAutoLoginChange: (Boolean) -> Unit,
    onSave: () -> Unit,
    onBack: () -> Unit,
) {
    AutoLoginCredentialFields(
        studentId = state.studentId,
        onStudentIdChange = onStudentIdChange,
        password = state.password,
        onPasswordChange = onPasswordChange,
        passwordVisible = state.passwordVisible,
        onTogglePasswordVisible = onTogglePasswordVisible,
        enableSilentAutoLogin = state.enableSilentAutoLogin,
        onEnableSilentAutoLoginChange = onEnableSilentAutoLoginChange,
        enabled = !state.effectiveBusy,
    )

    val canSave = state.studentId.trim().isNotEmpty() && state.password.isNotEmpty() && !state.effectiveBusy
    Button(
        enabled = canSave,
        onClick = onSave,
        shape = UjsRadius.capsuleShape,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = UjsTouchTarget.minimum),
    ) {
        Text(if (state.effectiveBusy) "保存中…" else "保存并开启")
    }

    OutlinedButton(
        enabled = !state.isBusy,
        onClick = onBack,
        shape = UjsRadius.capsuleShape,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = UjsTouchTarget.minimum),
    ) {
        Text("返回")
    }
}
