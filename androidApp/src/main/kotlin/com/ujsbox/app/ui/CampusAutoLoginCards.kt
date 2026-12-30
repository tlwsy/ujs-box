package com.ujsbox.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import com.ujsbox.app.R
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.schoolauth.CAMPUS_SESSION_EXPIRED_NOTICE
import com.ujsbox.schoolauth.CampusAutoLoginStatus

@Composable
internal fun CampusAutoLoginSettingsCard(
    autoLogin: CampusAutoLoginStatus,
    showFailureBanner: Boolean,
    onSetAutoLoginEnabled: (Boolean) -> Unit,
    onOpenCredentialEditor: () -> Unit,
    onClearCredentials: () -> Unit,
) {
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
            AutoLoginSettingsHeader(autoLogin = autoLogin)

            if (autoLogin.hasSavedCredentials) {
                AutoLoginSavedCredentialsSection(
                    autoLogin = autoLogin,
                    showFailureBanner = showFailureBanner,
                    onSetAutoLoginEnabled = onSetAutoLoginEnabled,
                    onOpenCredentialEditor = onOpenCredentialEditor,
                    onRequestClearCredentials = { confirmClear = true },
                )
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
        ConfirmClearAutoLoginDialog(
            onConfirm = {
                confirmClear = false
                onClearCredentials()
            },
            onDismiss = { confirmClear = false },
        )
    }
}

@Composable
private fun AutoLoginSettingsHeader(autoLogin: CampusAutoLoginStatus) {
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
}

@Composable
private fun AutoLoginSavedCredentialsSection(
    autoLogin: CampusAutoLoginStatus,
    showFailureBanner: Boolean,
    onSetAutoLoginEnabled: (Boolean) -> Unit,
    onOpenCredentialEditor: () -> Unit,
    onRequestClearCredentials: () -> Unit,
) {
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

    AutoLoginStatusBanner(autoLogin = autoLogin, showFailureBanner = showFailureBanner)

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
            onClick = onRequestClearCredentials,
            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
        ) {
            Text("删除已存密码", color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun AutoLoginStatusBanner(
    autoLogin: CampusAutoLoginStatus,
    showFailureBanner: Boolean,
) {
    val semantic = LocalUjsSemanticColors.current
    val failureMessage = autoLogin.lastFailure?.userMessage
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
                    text = failureMessage
                        ?: "为避免校园账号被锁，自动登录已暂停。请更新密码或手动登录一次以恢复。",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    } else if (showFailureBanner && failureMessage != null) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = UjsRadius.cardShape,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = failureMessage,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(UjsSpacing.md),
            )
        }
    }
}

@Composable
private fun ConfirmClearAutoLoginDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = UjsRadius.cardShape,
        title = { Text("删除已保存的密码？") },
        text = {
            Text("将从本机硬件安全存储中彻底清除已保存的学号与密码并关闭自动登录，不影响当前已登录会话与本地课表。")
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
            ) {
                Text("删除密码", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
            ) {
                Text("取消")
            }
        },
    )
}

private fun sessionRecoveryTitle(autoLogin: CampusAutoLoginStatus): String = when {
    autoLogin.isAutoLoggingIn -> "正在自动恢复校园连接…"
    autoLogin.isAutoLoginPaused -> "自动登录已暂停"
    autoLogin.sessionKickedOut -> "校园会话已下线"
    else -> "当前线路未连接"
}

private fun sessionRecoveryDetail(
    autoLogin: CampusAutoLoginStatus,
    signedOutNotice: String?,
): String {
    val failure = autoLogin.lastFailure?.userMessage
    if (failure != null) {
        return if (autoLogin.sessionKickedOut && !failure.contains("本地数据")) {
            "$failure 本地课表与缓存数据未丢失。"
        } else {
            failure
        }
    }
    val notice = signedOutNotice?.takeIf { it.isNotBlank() }
    return when {
        autoLogin.sessionKickedOut -> notice ?: CAMPUS_SESSION_EXPIRED_NOTICE
        else -> notice ?: "当前网络线路尚未连接，可切换线路或重新连接。"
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
                    text = sessionRecoveryTitle(autoLogin),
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
                Text(
                    text = sessionRecoveryDetail(autoLogin, signedOutNotice),
                    style = MaterialTheme.typography.bodyMedium,
                )
                SessionRecoveryActionRow(
                    hasSavedCredentials = autoLogin.hasSavedCredentials,
                    onTriggerAutoLogin = onTriggerAutoLogin,
                    onLogin = onLogin,
                )
            }
        }
    }
}

@Composable
private fun SessionRecoveryActionRow(
    hasSavedCredentials: Boolean,
    onTriggerAutoLogin: () -> Unit,
    onLogin: () -> Unit,
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
    ) {
        if (hasSavedCredentials) {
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
