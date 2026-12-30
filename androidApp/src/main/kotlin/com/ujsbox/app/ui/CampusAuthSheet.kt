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
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.res.painterResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ujsbox.app.R
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.UjsVpnConflictStateView
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.core.common.DiagnosticLogStore
import com.ujsbox.schoolauth.CampusAuthUiEvent
import com.ujsbox.schoolauth.CampusAuthUiState
import com.ujsbox.schoolauth.CampusAuthViewModel
import com.ujsbox.schoolauth.CampusAutoLoginStatus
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
    var showCredentialEditor by remember { mutableStateOf(false) }
    val draft = remember { CampusAuthDraftState() }

    val prefillStudentId = resolvePrefillStudentId(state)
    LaunchedEffect(prefillStudentId) {
        if (draft.studentId.isBlank() && prefillStudentId.isNotBlank()) {
            draft.updateStudentId(prefillStudentId)
        }
    }
    LaunchedEffect(state) {
        syncDraftWithAuthState(state, draft)
    }
    DisposableEffect(Unit) {
        onDispose { draft.clearPassword() }
    }

    val openWebLogin: () -> Unit = {
        draft.clearPassword()
        viewModel.onEvent(CampusAuthUiEvent.OpenWebLogin(studentId = "", rememberAccount = true))
    }
    val triggerAutoLogin: () -> Unit = {
        draft.clearPassword()
        viewModel.onEvent(CampusAuthUiEvent.TriggerAutoLogin)
    }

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
            enabled = !autoLogin.isAutoLoggingIn &&
                (state as? CampusAuthUiState.SliderCaptchaRequired)?.isVerifying != true,
            onSelectMode = { viewModel.onEvent(CampusAuthUiEvent.SelectNetworkMode(it)) },
        )

        if (autoLogin.isAutoLoggingIn) {
            AutoLoggingInStatusCard(
                activeMode = activeMode,
                savedStudentIdHint = autoLogin.savedStudentIdHint,
            )
        } else {
            CampusAuthStateContent(
                state = state,
                autoLogin = autoLogin,
                draft = draft,
                viewModel = viewModel,
                campusSessionClient = campusSessionClient,
                diagnostics = diagnostics,
                onOpenWebLogin = openWebLogin,
                onTriggerAutoLogin = triggerAutoLogin,
                onOpenCredentialEditor = { showCredentialEditor = true },
            )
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

private fun syncDraftWithAuthState(
    state: CampusAuthUiState,
    draft: CampusAuthDraftState,
) {
    when (state) {
        is CampusAuthUiState.Authenticated,
        is CampusAuthUiState.WebLoginRequired,
        -> draft.clearPassword()
        is CampusAuthUiState.CaptchaRequired -> {
            if (draft.passwordOwner != state.studentId.trim()) {
                draft.clearPassword()
            }
        }
        else -> Unit
    }
}

@Composable
private fun AutoLoggingInStatusCard(
    activeMode: CampusNetworkMode,
    savedStudentIdHint: String,
) {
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
            if (savedStudentIdHint.isNotBlank()) {
                Text(
                    text = "已保存账号：$savedStudentIdHint",
                    style = MaterialTheme.typography.bodyMedium.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun CampusAuthStateContent(
    state: CampusAuthUiState,
    autoLogin: CampusAutoLoginStatus,
    draft: CampusAuthDraftState,
    viewModel: CampusAuthViewModel,
    campusSessionClient: CampusSessionClient,
    diagnostics: DiagnosticLogStore?,
    onOpenWebLogin: () -> Unit,
    onTriggerAutoLogin: () -> Unit,
    onOpenCredentialEditor: () -> Unit,
) {
    when (state) {
        is CampusAuthUiState.SignedOut -> SignedOutAuthSection(
            current = state,
            autoLogin = autoLogin,
            draft = draft,
            viewModel = viewModel,
            onOpenWebLogin = onOpenWebLogin,
            onTriggerAutoLogin = onTriggerAutoLogin,
            onOpenCredentialEditor = onOpenCredentialEditor,
        )
        is CampusAuthUiState.SigningIn -> SigningInStatusCard(current = state)
        is CampusAuthUiState.CaptchaRequired -> CaptchaRequiredStateSection(
            current = state,
            draft = draft,
            viewModel = viewModel,
            onOpenWebLogin = onOpenWebLogin,
        )
        is CampusAuthUiState.SliderCaptchaRequired -> SliderCaptchaRequiredSection(
            challenge = state,
            onOpenWebLogin = onOpenWebLogin,
            viewModel = viewModel,
        )
        is CampusAuthUiState.WebLoginRequired -> WebLoginRequiredSection(
            current = state,
            viewModel = viewModel,
            campusSessionClient = campusSessionClient,
            diagnostics = diagnostics,
        )
        is CampusAuthUiState.Authenticated -> AuthenticatedAuthSection(
            current = state,
            autoLogin = autoLogin,
            draft = draft,
            viewModel = viewModel,
            onOpenCredentialEditor = onOpenCredentialEditor,
        )
        is CampusAuthUiState.VpnConflict -> UjsVpnConflictStateView(
            error = state.error,
            onRetry = { viewModel.onEvent(CampusAuthUiEvent.RetryAfterVpnConflict) },
            onIgnoreAndContinue = { viewModel.onEvent(CampusAuthUiEvent.IgnoreVpnConflictAndRetry) },
        )
        is CampusAuthUiState.Error -> ErrorAuthSection(
            current = state,
            autoLogin = autoLogin,
            draft = draft,
            viewModel = viewModel,
            onOpenWebLogin = onOpenWebLogin,
            onTriggerAutoLogin = onTriggerAutoLogin,
            onOpenCredentialEditor = onOpenCredentialEditor,
        )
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
internal fun SecurityPrivacyNote() {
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
    is CampusAuthUiState.SliderCaptchaRequired -> networkMode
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
