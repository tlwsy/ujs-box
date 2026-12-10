package com.ujsbox.app.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ujsbox.app.R
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsErrorStateView
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.UjsVpnConflictStateView
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.schoolauth.CampusAuthUiEvent
import com.ujsbox.schoolauth.CampusAuthUiState
import com.ujsbox.schoolauth.CampusAuthViewModel
import com.ujsbox.schoolauth.CampusNetworkMode

private val CaptchaPreviewHeight = UjsSpacing.xxxl * 2

@Composable
fun CampusAuthSheet(
    viewModel: CampusAuthViewModel,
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
                        Text(
                            text = "学号：${current.studentId}",
                            style = MaterialTheme.typography.bodyMedium.tabularNumbers(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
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

            is CampusAuthUiState.Error -> UjsErrorStateView(
                error = current.error,
                onRetry = { viewModel.onEvent(CampusAuthUiEvent.RefreshSession) },
            )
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
    is CampusAuthUiState.Authenticated -> networkMode
    is CampusAuthUiState.VpnConflict -> networkMode
    is CampusAuthUiState.Error -> networkMode
}

private fun CampusNetworkMode.displayLabel(): String = when (this) {
    CampusNetworkMode.AUTO -> "自动切换"
    CampusNetworkMode.CAMPUS_DIRECT -> "校内直连"
    CampusNetworkMode.WEBVPN -> "WebVPN"
}
