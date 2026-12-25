package com.ujsbox.app.ui.quzhi

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import com.ujsbox.app.R
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.app.design.toReadableMessage
import com.ujsbox.feature.quzhi.QuzhiAccountState
import kotlinx.coroutines.delay

@Composable
internal fun QuzhiLoginSheetContent(
    accountState: QuzhiAccountState,
    onRequestSmsCode: (String) -> Unit,
    onLoginWithSms: (String, String) -> Unit,
    onLoginWithPassword: (String, String) -> Unit,
    onClose: () -> Unit,
) {
    var loginTab by rememberSaveable { mutableIntStateOf(0) }
    var phone by rememberSaveable { mutableStateOf("") }
    var smsCode by rememberSaveable { mutableStateOf("") }
    var cooldownSeconds by rememberSaveable { mutableIntStateOf(0) }
    val passwordState = rememberTextFieldState()
    var passwordVisible by remember { mutableStateOf(false) }

    LaunchedEffect(cooldownSeconds) {
        if (cooldownSeconds > 0) {
            delay(1_000L)
            cooldownSeconds -= 1
        }
    }

    val normalizedPhone = phone.trim()
    val phoneValid = normalizedPhone.length == 11 && normalizedPhone.all { it.isDigit() }
    val tabs = listOf("短信登录（推荐）", "密码登录")

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(horizontal = UjsSpacing.lg)
            .padding(bottom = UjsSpacing.xxxl),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        Text(
            text = "登录趣智校园账号",
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )

        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            tabs.forEachIndexed { index, label ->
                SegmentedButton(
                    selected = loginTab == index,
                    onClick = { loginTab = index },
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = tabs.size),
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text(label)
                }
            }
        }

        if (accountState is QuzhiAccountState.SmsCodeSent) {
            val semantic = LocalUjsSemanticColors.current
            Surface(
                color = semantic.successContainer,
                contentColor = semantic.onSuccessContainer,
                shape = UjsRadius.cardShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "验证码已发送至 ${accountState.maskedPhone}，请输入 6 位短信验证码。",
                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                    modifier = Modifier.padding(UjsSpacing.md),
                )
            }
        }

        if (accountState is QuzhiAccountState.Error) {
            Text(
                text = accountState.error.toReadableMessage(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }

        OutlinedTextField(
            value = phone,
            onValueChange = { next ->
                phone = next.filter { it.isDigit() }.take(11)
            },
            label = { Text("手机号") },
            placeholder = { Text("11 位绑定手机号") },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.tabularNumbers(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
            modifier = Modifier.fillMaxWidth(),
        )

        if (loginTab == 0) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = smsCode,
                    onValueChange = { next ->
                        smsCode = next.filter { it.isDigit() }.take(6)
                    },
                    label = { Text("短信验证码") },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.tabularNumbers(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(
                    onClick = {
                        cooldownSeconds = 60
                        onRequestSmsCode(normalizedPhone)
                    },
                    enabled = phoneValid && cooldownSeconds == 0,
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text(
                        text = if (cooldownSeconds > 0) "${cooldownSeconds}s" else "获取验证码",
                        style = MaterialTheme.typography.labelLarge.tabularNumbers(),
                    )
                }
            }

            Button(
                onClick = { onLoginWithSms(normalizedPhone, smsCode.trim()) },
                enabled = phoneValid && smsCode.trim().length >= 4,
                shape = UjsRadius.capsuleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text("验证码登录")
            }
        } else {
            OutlinedSecureTextField(
                state = passwordState,
                label = { Text("趣智密码") },
                textObfuscationMode = if (passwordVisible) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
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
            Button(
                onClick = {
                    val password = passwordState.text.toString()
                    passwordState.edit { replace(0, length, "") }
                    onLoginWithPassword(normalizedPhone, password)
                },
                enabled = phoneValid && passwordState.text.isNotBlank(),
                shape = UjsRadius.capsuleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text("登录趣智")
            }
        }

        Text(
            text = "凭据仅经由系统安全存储加密保存在 QUZHI 命名空间，不与校内账号或胖乖生活互通。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        TextButton(
            onClick = onClose,
            modifier = Modifier
                .align(Alignment.End)
                .defaultMinSize(minHeight = UjsTouchTarget.minimum),
        ) {
            Text("取消")
        }
    }
}
