package com.ujsbox.app.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.IntOffset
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
import com.ujsbox.app.design.toReadableMessage
import com.ujsbox.core.common.DiagnosticLogStore
import com.ujsbox.schoolauth.CAMPUS_SESSION_EXPIRED_NOTICE
import com.ujsbox.schoolauth.CampusAuthUiEvent
import com.ujsbox.schoolauth.CampusAuthUiState
import com.ujsbox.schoolauth.CampusAuthViewModel
import com.ujsbox.schoolauth.CampusNetworkMode
import com.ujsbox.schoolauth.CampusSessionClient
import kotlin.math.roundToInt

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
    var draftStudentId by remember { mutableStateOf("") }
    var draftPassword by remember { mutableStateOf("") }
    var draftPasswordOwner by remember { mutableStateOf("") }
    var draftPasswordVisible by remember { mutableStateOf(false) }

    fun clearDraftPassword() {
        draftPassword = ""
        draftPasswordOwner = ""
        draftPasswordVisible = false
    }

    fun updateDraftStudentId(next: String) {
        val previousOwner = draftStudentId.trim()
        val nextOwner = next.trim()
        if (nextOwner != previousOwner) {
            draftPasswordVisible = false
        }
        if (draftPassword.isNotEmpty() && draftPasswordOwner != nextOwner) {
            clearDraftPassword()
        }
        draftStudentId = next
    }

    fun updateDraftPassword(ownerStudentId: String, next: String) {
        draftPassword = next
        draftPasswordOwner = if (next.isEmpty()) "" else ownerStudentId.trim()
        if (next.isEmpty()) {
            draftPasswordVisible = false
        }
    }

    fun toggleDraftPasswordVisible(ownerStudentId: String) {
        val owner = ownerStudentId.trim()
        draftPasswordVisible = if (owner.isNotEmpty() && draftPasswordOwner == owner && draftPassword.isNotEmpty()) {
            !draftPasswordVisible
        } else {
            false
        }
    }

    val prefillStudentId = resolvePrefillStudentId(state)
    LaunchedEffect(prefillStudentId) {
        if (draftStudentId.isBlank() && prefillStudentId.isNotBlank()) {
            updateDraftStudentId(prefillStudentId)
        }
    }
    LaunchedEffect(state) {
        when (val current = state) {
            is CampusAuthUiState.Authenticated,
            is CampusAuthUiState.WebLoginRequired,
            -> clearDraftPassword()
            is CampusAuthUiState.CaptchaRequired -> {
                val challengeOwner = current.studentId.trim()
                if (draftPasswordOwner != challengeOwner) {
                    clearDraftPassword()
                }
            }
            else -> Unit
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            clearDraftPassword()
        }
    }

    fun openWebLogin() {
        clearDraftPassword()
        viewModel.onEvent(
            CampusAuthUiEvent.OpenWebLogin(
                studentId = "",
                rememberAccount = true,
            ),
        )
    }

    fun triggerAutoLogin() {
        clearDraftPassword()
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
                        var showManualLogin by remember(autoLogin.isAutoLoginPaused, autoLogin.hasSavedCredentials) {
                            mutableStateOf(autoLogin.isAutoLoginPaused)
                        }

                        Button(
                            onClick = ::triggerAutoLogin,
                            shape = UjsRadius.capsuleShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Text("一键自动登录")
                        }

                        if (showManualLogin) {
                            val normalizedDraftId = draftStudentId.trim()
                            val boundPassword = if (draftPasswordOwner == normalizedDraftId) draftPassword else ""
                            NativeCampusLoginForm(
                                studentId = draftStudentId,
                                onStudentIdChange = ::updateDraftStudentId,
                                password = boundPassword,
                                onPasswordChange = { updateDraftPassword(draftStudentId, it) },
                                passwordVisible = boundPassword.isNotEmpty() && draftPasswordVisible,
                                onTogglePasswordVisible = { toggleDraftPasswordVisible(draftStudentId) },
                                onHidePassword = { draftPasswordVisible = false },
                                enabled = !autoLogin.isAutoLoggingIn,
                                onSubmit = { id, secret ->
                                    if (draftPasswordOwner == id && secret == draftPassword) {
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
                                onOpenWebLogin = ::openWebLogin,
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
                                onClick = ::openWebLogin,
                                shape = UjsRadius.capsuleShape,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                            ) {
                                Text("打开统一身份认证网页登录")
                            }
                        }
                    } else {
                        val normalizedDraftId = draftStudentId.trim()
                        val boundPassword = if (draftPasswordOwner == normalizedDraftId) draftPassword else ""
                        NativeCampusLoginForm(
                            studentId = draftStudentId,
                            onStudentIdChange = ::updateDraftStudentId,
                            password = boundPassword,
                            onPasswordChange = { updateDraftPassword(draftStudentId, it) },
                            passwordVisible = boundPassword.isNotEmpty() && draftPasswordVisible,
                            onTogglePasswordVisible = { toggleDraftPasswordVisible(draftStudentId) },
                            onHidePassword = { draftPasswordVisible = false },
                            enabled = !autoLogin.isAutoLoggingIn,
                            onSubmit = { id, secret ->
                                if (draftPasswordOwner == id && secret == draftPassword) {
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
                            onOpenWebLogin = ::openWebLogin,
                        )
                    }

                    if (autoLogin.hasSavedCredentials) {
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
                    val challengeOwner = current.studentId.trim()
                    val boundPassword = if (draftPasswordOwner == challengeOwner) draftPassword else ""
                    CaptchaRequiredSection(
                        challenge = current,
                        password = boundPassword,
                        onPasswordChange = { updateDraftPassword(challengeOwner, it) },
                        passwordVisible = boundPassword.isNotEmpty() && draftPasswordVisible,
                        onTogglePasswordVisible = { toggleDraftPasswordVisible(challengeOwner) },
                        onHidePassword = { draftPasswordVisible = false },
                        onSubmit = { secret, code ->
                            if (challengeOwner.isNotEmpty() && draftPasswordOwner == challengeOwner && secret == draftPassword) {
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
                        onOpenWebLogin = ::openWebLogin,
                        viewModel = viewModel,
                    )
                }

                is CampusAuthUiState.SliderCaptchaRequired -> {
                    SliderCaptchaRequiredSection(
                        challenge = current,
                        onOpenWebLogin = ::openWebLogin,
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
                        onClick = {
                            draftStudentId = ""
                            clearDraftPassword()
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

                is CampusAuthUiState.VpnConflict -> UjsVpnConflictStateView(
                    error = current.error,
                    onRetry = { viewModel.onEvent(CampusAuthUiEvent.RetryAfterVpnConflict) },
                    onIgnoreAndContinue = { viewModel.onEvent(CampusAuthUiEvent.IgnoreVpnConflictAndRetry) },
                )

                is CampusAuthUiState.Error -> Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
                ) {
                    var showManualLogin by remember(current, autoLogin.hasSavedCredentials, autoLogin.isAutoLoginPaused) {
                        mutableStateOf(!autoLogin.hasSavedCredentials || autoLogin.isAutoLoginPaused)
                    }
                    if (showManualLogin) {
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
                                    text = current.error.toReadableMessage(),
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                        val normalizedDraftId = draftStudentId.trim()
                        val boundPassword = if (draftPasswordOwner == normalizedDraftId) draftPassword else ""
                        NativeCampusLoginForm(
                            studentId = draftStudentId,
                            onStudentIdChange = ::updateDraftStudentId,
                            password = boundPassword,
                            onPasswordChange = { updateDraftPassword(draftStudentId, it) },
                            passwordVisible = boundPassword.isNotEmpty() && draftPasswordVisible,
                            onTogglePasswordVisible = { toggleDraftPasswordVisible(draftStudentId) },
                            onHidePassword = { draftPasswordVisible = false },
                            enabled = !autoLogin.isAutoLoggingIn,
                            onSubmit = { id, secret ->
                                if (draftPasswordOwner == id && secret == draftPassword) {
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
                            onOpenWebLogin = ::openWebLogin,
                        )
                    } else {
                        UjsErrorStateView(
                            error = current.error,
                            onRetry = ::triggerAutoLogin,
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
                            onClick = ::openWebLogin,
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
                            onOpenCredentialEditor = { showCredentialEditor = true },
                            onClearCredentials = {
                                viewModel.onEvent(CampusAuthUiEvent.ClearSavedAutoLoginCredentials)
                            },
                        )
                    }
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
    fun submitCredentials() {
        val trimmedId = studentId.trim()
        val secret = password
        if (!enabled || trimmedId.isEmpty() || secret.isEmpty()) return
        onHidePassword()
        onSubmit(trimmedId, secret)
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
                onClick = ::submitCredentials,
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

internal fun computeSliderMoveLength(
    pieceOffsetPx: Float,
    displayBackgroundWidthPx: Float,
): Int {
    if (displayBackgroundWidthPx <= 0f) return 0
    return ((pieceOffsetPx * 280f) / displayBackgroundWidthPx)
        .roundToInt()
        .coerceIn(0, 278)
}

@Composable
private fun SliderCaptchaRequiredSection(
    challenge: CampusAuthUiState.SliderCaptchaRequired,
    onOpenWebLogin: () -> Unit,
    viewModel: CampusAuthViewModel,
) {
    var decodedPair by remember(challenge.challengeId) { mutableStateOf<Pair<Bitmap, Bitmap>?>(null) }
    var loadCompleted by remember(challenge.challengeId) { mutableStateOf(false) }
    var dragFraction by remember(challenge.challengeId) { mutableFloatStateOf(0f) }
    var isDragging by remember(challenge.challengeId) { mutableStateOf(false) }
    var canvasWidthPx by remember { mutableIntStateOf(0) }
    var gestureChallengeId by remember(challenge.challengeId) { mutableStateOf<String?>(null) }

    LaunchedEffect(challenge.challengeId) {
        decodedPair = null
        loadCompleted = false
        dragFraction = 0f
        isDragging = false
        gestureChallengeId = null
        val images = viewModel.loadSliderCaptchaImages()
        if (images != null && images.challengeId == challenge.challengeId) {
            val bg = runCatching {
                BitmapFactory.decodeByteArray(images.backgroundPng, 0, images.backgroundPng.size)
            }.getOrNull()
            val piece = runCatching {
                BitmapFactory.decodeByteArray(images.piecePng, 0, images.piecePng.size)
            }.getOrNull()
            if (bg != null && piece != null && bg.width > 0 && bg.height > 0 && piece.width > 0 && piece.height > 0) {
                decodedPair = bg to piece
            }
        }
        loadCompleted = true
    }

    val density = LocalDensity.current
    val thumbSizeDp = UjsTouchTarget.minimum
    val thumbSizePx = with(density) { thumbSizeDp.toPx() }
    val interactive = !challenge.isVerifying && decodedPair != null && canvasWidthPx > 0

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
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = challenge.message.ifBlank { "请拖动滑块完成验证" },
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    enabled = !challenge.isVerifying,
                    onClick = { viewModel.onEvent(CampusAuthUiEvent.RefreshSliderCaptcha) },
                    modifier = Modifier.size(UjsTouchTarget.minimum),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_refresh),
                        contentDescription = "刷新滑块",
                    )
                }
            }

            if (challenge.isVerifying) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            val pair = decodedPair
            if (pair != null) {
                val (bgBitmap, pieceBitmap) = pair
                val bgAspect = bgBitmap.width.toFloat() / bgBitmap.height.toFloat()
                val pieceWidthRatio = (pieceBitmap.width.toFloat() / bgBitmap.width.toFloat()).coerceIn(0.05f, 0.95f)
                val maxPieceOffsetPx = (canvasWidthPx * (1f - pieceWidthRatio)).coerceAtLeast(0f)
                val currentPieceOffsetPx = (dragFraction * maxPieceOffsetPx).coerceIn(0f, maxPieceOffsetPx)
                val maxThumbTravelPx = (canvasWidthPx - thumbSizePx).coerceAtLeast(1f)
                val currentThumbOffsetPx = (dragFraction * maxThumbTravelPx).coerceIn(0f, maxThumbTravelPx)

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(bgAspect)
                        .clip(UjsRadius.cardShape)
                        .onSizeChanged { canvasWidthPx = it.width },
                ) {
                    Image(
                        bitmap = bgBitmap.asImageBitmap(),
                        contentDescription = "滑块验证背景图",
                        contentScale = ContentScale.FillBounds,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Image(
                        bitmap = pieceBitmap.asImageBitmap(),
                        contentDescription = "滑块拼图",
                        contentScale = ContentScale.FillBounds,
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(pieceWidthRatio)
                            .offset { IntOffset(currentPieceOffsetPx.roundToInt(), 0) },
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(thumbSizeDp)
                        .clip(UjsRadius.capsuleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                        .pointerInput(challenge.challengeId, interactive, maxThumbTravelPx, maxPieceOffsetPx) {
                            if (!interactive) return@pointerInput
                            detectHorizontalDragGestures(
                                onDragStart = {
                                    isDragging = true
                                    gestureChallengeId = challenge.challengeId
                                },
                                onHorizontalDrag = { change, dragAmount ->
                                    change.consume()
                                    if (maxPieceOffsetPx > 0f) {
                                        val nextPiecePx = (dragFraction * maxPieceOffsetPx + dragAmount)
                                            .coerceIn(0f, maxPieceOffsetPx)
                                        dragFraction = (nextPiecePx / maxPieceOffsetPx).coerceIn(0f, 1f)
                                    }
                                },
                                onDragEnd = {
                                    isDragging = false
                                    val startId = gestureChallengeId
                                    gestureChallengeId = null
                                    if (startId != null && canvasWidthPx > 0) {
                                        val finalPieceOffsetPx = (dragFraction * maxPieceOffsetPx)
                                            .coerceIn(0f, maxPieceOffsetPx)
                                        if (finalPieceOffsetPx < 2f) {
                                            dragFraction = 0f
                                            return@detectHorizontalDragGestures
                                        }
                                        val moveLength = computeSliderMoveLength(
                                            pieceOffsetPx = finalPieceOffsetPx,
                                            displayBackgroundWidthPx = canvasWidthPx.toFloat(),
                                        )
                                        viewModel.onEvent(
                                            CampusAuthUiEvent.SubmitSliderCaptcha(
                                                challengeId = startId,
                                                moveLength = moveLength,
                                            ),
                                        )
                                    }
                                },
                                onDragCancel = {
                                    isDragging = false
                                    gestureChallengeId = null
                                    dragFraction = 0f
                                },
                            )
                        },
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .width(with(density) { (currentThumbOffsetPx + thumbSizePx / 2f).toDp() })
                            .background(MaterialTheme.colorScheme.primaryContainer),
                    )
                    if (!isDragging && dragFraction == 0f) {
                        Text(
                            text = if (challenge.isVerifying) "正在校验…" else "向右拖动滑块拼合缺口",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.align(Alignment.Center),
                        )
                    }
                    Surface(
                        color = if (interactive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = if (interactive) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier
                            .offset { IntOffset(currentThumbOffsetPx.roundToInt(), 0) }
                            .size(thumbSizeDp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                painter = painterResource(R.drawable.ic_chevron_right),
                                contentDescription = "拖动滑块",
                            )
                        }
                    }
                }
            } else if (!loadCompleted) {
                UjsLoadingSkeleton(itemCount = 2)
            } else {
                Text(
                    text = "滑块图片加载失败，可点击刷新重试或改用官方网页登录。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            ) {
                OutlinedButton(
                    onClick = { viewModel.onEvent(CampusAuthUiEvent.CancelSliderCaptcha) },
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("取消")
                }
                TextButton(
                    enabled = !challenge.isVerifying,
                    onClick = onOpenWebLogin,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("改用官方网页登录")
                }
            }
        }
    }
}

@Composable
private fun CaptchaRequiredSection(
    challenge: CampusAuthUiState.CaptchaRequired,
    password: String,
    onPasswordChange: (String) -> Unit,
    passwordVisible: Boolean,
    onTogglePasswordVisible: () -> Unit,
    onHidePassword: () -> Unit,
    onSubmit: (password: String, captchaCode: String) -> Unit,
    onOpenWebLogin: () -> Unit,
    viewModel: CampusAuthViewModel,
) {
    var captchaBitmap by remember(challenge.captchaImageUrl) { mutableStateOf<android.graphics.Bitmap?>(null) }
    var captchaCode by remember(challenge) { mutableStateOf("") }

    DisposableEffect(Unit) {
        onDispose {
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
                    onValueChange = onPasswordChange,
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
                        onHidePassword()
                        captchaCode = ""
                        onSubmit(secret, code)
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
                    captchaCode = ""
                    onOpenWebLogin()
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
