package com.ujsbox.app.ui.pangguai

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.app.design.toReadableMessage
import com.ujsbox.feature.pangguai.PangguaiAuthState

@Composable
internal fun PangguaiSmsLoginSheetContent(
    authState: PangguaiAuthState,
    onSendCode: (String) -> Unit,
    onVerifyLogin: (String, String) -> Unit,
    onClose: () -> Unit,
) {
    var phone by rememberSaveable { mutableStateOf("") }
    var smsCode by remember { mutableStateOf("") }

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
            text = "胖乖生活短信登录",
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = "验证码仅用于登录胖乖生活，不会保存。登录凭证加密保存在本机。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        when (authState) {
            PangguaiAuthState.CodeSent -> Text(
                text = "验证码已发送，请查收短信并输入验证码。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
            is PangguaiAuthState.Error -> Text(
                text = authState.error.toReadableMessage(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
            else -> Unit
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = phone,
                onValueChange = { phone = it },
                label = { Text("手机号") },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.tabularNumbers(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                modifier = Modifier.weight(1f),
            )
            OutlinedButton(
                onClick = { onSendCode(phone.trim()) },
                enabled = phone.isNotBlank(),
                shape = UjsRadius.capsuleShape,
                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text("发验证码")
            }
        }
        OutlinedTextField(
            value = smsCode,
            onValueChange = { smsCode = it },
            label = { Text("短信验证码") },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.tabularNumbers(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            onClick = {
                val entered = smsCode.trim()
                smsCode = ""
                onVerifyLogin(phone.trim(), entered)
            },
            enabled = phone.isNotBlank() && smsCode.isNotBlank(),
            shape = UjsRadius.capsuleShape,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = UjsTouchTarget.minimum),
        ) {
            Text("确认登录胖乖")
        }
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
