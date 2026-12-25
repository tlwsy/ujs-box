package com.ujsbox.app.ui.bath

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import com.ujsbox.app.R
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.app.design.toReadableMessage
import com.ujsbox.feature.quzhi.BathAlerts
import com.ujsbox.feature.quzhi.BathDryer
import com.ujsbox.feature.quzhi.BathLogistics
import kotlinx.coroutines.delay
import kotlin.math.roundToLong

private const val DRYER_CANDIDATE_TOTAL_SECONDS = 60

@Composable
internal fun BathLogisticsLoginSheetContent(
    logistics: BathLogistics,
    onRequestSmsCode: (String) -> Unit,
    onLoginWithSms: (String, String) -> Unit,
    onLoginWithPassword: (String, String) -> Unit,
    onClose: () -> Unit,
) {
    // Keep sensitive inputs strictly in transient memory (never rememberSaveable / rememberTextFieldState).
    var loginTab by remember { mutableIntStateOf(0) }
    var phone by remember { mutableStateOf("") }
    var smsCode by remember { mutableStateOf("") }
    var cooldownSeconds by remember { mutableIntStateOf(0) }
    val passwordState = remember { TextFieldState() }
    var passwordVisible by remember { mutableStateOf(false) }

    fun clearSecrets() {
        smsCode = ""
        passwordState.edit { replace(0, length, "") }
    }

    DisposableEffect(Unit) {
        onDispose { clearSecrets() }
    }

    LaunchedEffect(cooldownSeconds) {
        if (cooldownSeconds > 0) {
            delay(1_000L)
            cooldownSeconds -= 1
        }
    }

    val normalizedPhone = phone.trim()
    val phoneValid = normalizedPhone.length == 11 && normalizedPhone.all { it in '0'..'9' }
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
            text = "登录趣智后勤热水",
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )

        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            tabs.forEachIndexed { index, label ->
                SegmentedButton(
                    selected = loginTab == index,
                    onClick = {
                        if (loginTab != index) {
                            clearSecrets()
                            loginTab = index
                        }
                    },
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = tabs.size),
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text(label)
                }
            }
        }

        if (logistics.smsSent) {
            val semantic = LocalUjsSemanticColors.current
            Surface(
                color = semantic.successContainer,
                contentColor = semantic.onSuccessContainer,
                shape = UjsRadius.cardShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "短信验证码已发送，请输入 6 位验证码登录趣智后勤。",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(UjsSpacing.md),
                )
            }
        }

        if (logistics.error != null) {
            Text(
                text = logistics.error!!.toReadableMessage(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }

        OutlinedTextField(
            value = phone,
            onValueChange = { next -> phone = next.filter { it in '0'..'9' }.take(11) },
            label = { Text("手机号") },
            placeholder = { Text("11 位后勤绑定手机号") },
            singleLine = true,
            enabled = !logistics.busy,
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
                    onValueChange = { next -> smsCode = next.filter { it in '0'..'9' }.take(6) },
                    label = { Text("6 位验证码") },
                    singleLine = true,
                    enabled = !logistics.busy,
                    textStyle = MaterialTheme.typography.bodyLarge.tabularNumbers(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(
                    onClick = {
                        cooldownSeconds = 60
                        onRequestSmsCode(normalizedPhone)
                    },
                    enabled = !logistics.busy && phoneValid && cooldownSeconds == 0,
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
                onClick = {
                    val codeToSend = smsCode.trim()
                    clearSecrets()
                    onLoginWithSms(normalizedPhone, codeToSend)
                },
                enabled = !logistics.busy && phoneValid && smsCode.trim().length == 6,
                shape = UjsRadius.capsuleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text(if (logistics.busy) "正在登录…" else "验证码登录")
            }
        } else {
            OutlinedSecureTextField(
                state = passwordState,
                label = { Text("后勤账号密码") },
                enabled = !logistics.busy,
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
                    val rawPassword = passwordState.text.toString()
                    clearSecrets()
                    onLoginWithPassword(normalizedPhone, rawPassword)
                },
                enabled = !logistics.busy && phoneValid && passwordState.text.isNotBlank(),
                shape = UjsRadius.capsuleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text(if (logistics.busy) "正在登录…" else "登录趣智后勤")
            }
        }

        Text(
            text = "凭据仅加密保存在独立的 QUZHI_LOGISTICS 命名空间，不与校内账号、趣智校园或胖乖互通。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        TextButton(
            onClick = {
                clearSecrets()
                onClose()
            },
            modifier = Modifier
                .align(Alignment.End)
                .defaultMinSize(minHeight = UjsTouchTarget.minimum),
        ) {
            Text("取消")
        }
    }
}

@Composable
internal fun BathPrefixEditorDialog(
    localOnly: Boolean,
    projectLabel: String,
    suffix: String?,
    busy: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit,
) {
    var prefix by remember { mutableStateOf("") }
    var confirmPrefix by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            prefix = ""
            confirmPrefix = ""
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        shape = UjsRadius.cardShape,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                Text(if (localOnly) "补录已有前 5 位" else "设置洗浴使用码前 5 位")
                if (projectLabel.isNotBlank()) {
                    Text(
                        text = projectLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.md)) {
                Text(
                    text = if (localOnly) {
                        val suffixNote = suffix?.let { "当前后缀为 $it。" }.orEmpty()
                        "${suffixNote}仅将你之前设置过的前 5 位加密保存到本机，不修改服务端配置。"
                    } else {
                        "设置新的 5 位自定义前缀，提交后由服务端结合随机 3 位后缀生成 8 位使用码。"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = prefix,
                    onValueChange = { next ->
                        prefix = next.filter { it in '0'..'9' }.take(5)
                        errorMsg = null
                    },
                    label = { Text("5 位数字前缀") },
                    singleLine = true,
                    enabled = !busy,
                    textStyle = MaterialTheme.typography.bodyLarge.tabularNumbers(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (!localOnly) {
                    OutlinedTextField(
                        value = confirmPrefix,
                        onValueChange = { next ->
                            confirmPrefix = next.filter { it in '0'..'9' }.take(5)
                            errorMsg = null
                        },
                        label = { Text("再次输入确认") },
                        singleLine = true,
                        enabled = !busy,
                        textStyle = MaterialTheme.typography.bodyLarge.tabularNumbers(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                errorMsg?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !busy,
                shape = UjsRadius.capsuleShape,
                onClick = {
                    val validation = if (localOnly) {
                        if (prefix.length == 5 && prefix.all { it in '0'..'9' }) null else "请输入 5 位数字"
                    } else {
                        validateBathPrefixInput(prefix, confirmPrefix)
                    }
                    if (validation != null) {
                        errorMsg = validation
                    } else {
                        val value = prefix
                        prefix = ""
                        confirmPrefix = ""
                        onSubmit(value)
                    }
                },
                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text(if (busy) "正在提交…" else if (localOnly) "保存到本机" else "提交保存")
            }
        },
        dismissButton = {
            TextButton(
                enabled = !busy,
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text("取消")
            }
        },
    )
}

@Composable
internal fun BathDryerCandidateSheetContent(
    dryer: BathDryer,
    onGenerate: () -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val hasCandidate = !dryer.candidate.isNullOrBlank() && dryer.candidateSeconds > 0
    val blockedReason = when {
        dryer.resetAllowed == false -> dryer.resetWarning?.takeIf { it.isNotBlank() } ?: "今日暂不可更换吹风机使用码"
        dryer.remainTimes == 0 -> "今日换码次数已用完，请明天再试"
        else -> null
    }
    val canGenerate = !dryer.busy && blockedReason == null
    val progress = (dryer.candidateSeconds.toFloat() / DRYER_CANDIDATE_TOTAL_SECONDS.toFloat()).coerceIn(0f, 1f)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = UjsSpacing.lg)
            .padding(bottom = UjsSpacing.xxxl),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("更换吹风机使用码", style = MaterialTheme.typography.titleLarge)
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = UjsRadius.capsuleShape,
            ) {
                Text(
                    text = dryer.remainTimes?.let { "剩余 $it 次" } ?: "剩余 — 次",
                    style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                    modifier = Modifier.padding(horizontal = UjsSpacing.md, vertical = UjsSpacing.xs),
                )
            }
        }

        Text(
            text = "仅预览候选码不会影响当前生效使用码；点击「确认替换」后才会在趣智校园服务端生效（候选码不支持直接复制）。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (dryer.error != null) {
            Text(
                text = dryer.error!!.toReadableMessage(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }

        if (hasCandidate) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = UjsRadius.cardShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(UjsSpacing.lg),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = "候选使用码（未生效）",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = formatBathCodeGrouped(dryer.candidate!!),
                        style = MaterialTheme.typography.headlineLarge.tabularNumbers().copy(
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                        ),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "预览有效期",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = "${dryer.candidateSeconds} 秒",
                            style = MaterialTheme.typography.labelLarge.tabularNumbers(),
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                }
            }
        } else {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = UjsRadius.cardShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = blockedReason ?: "点击下方「生成候选码」预览新使用码。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(UjsSpacing.lg),
                )
            }
        }

        if (blockedReason != null && hasCandidate) {
            Text(
                text = "${blockedReason}；当前候选码仍在有效期内，可继续点击「确认替换」。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        ) {
            OutlinedButton(
                onClick = onGenerate,
                enabled = canGenerate,
                shape = UjsRadius.capsuleShape,
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text(if (hasCandidate) "换一个" else "生成候选码")
            }
            Button(
                onClick = onConfirm,
                enabled = !dryer.busy && hasCandidate,
                shape = UjsRadius.capsuleShape,
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text(if (dryer.busy) "提交中…" else "确认替换")
            }
        }

        TextButton(
            onClick = onDismiss,
            modifier = Modifier
                .align(Alignment.End)
                .defaultMinSize(minHeight = UjsTouchTarget.minimum),
        ) {
            Text("取消")
        }
    }
}

@Composable
internal fun BathAlertSettingsSheetContent(
    alerts: BathAlerts,
    onSave: (Boolean, Long) -> Unit,
    onClose: () -> Unit,
) {
    var enabled by remember(alerts) { mutableStateOf(alerts.alertsEnabled) }
    var yuanInput by remember(alerts) {
        val yuan = alerts.lowBalanceThresholdFen / 100.0
        val formatted = if (alerts.lowBalanceThresholdFen % 100L == 0L) {
            (alerts.lowBalanceThresholdFen / 100L).toString()
        } else {
            String.format(java.util.Locale.US, "%.2f", yuan)
        }
        mutableStateOf(formatted)
    }
    var validationError by remember { mutableStateOf<String?>(null) }
    val presetFenOptions = listOf(500L, 1000L, 2000L, 3000L)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(horizontal = UjsSpacing.lg)
            .padding(bottom = UjsSpacing.xxxl),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        Text("余额不足提醒", style = MaterialTheme.typography.titleLarge)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("开启低余额提醒", style = MaterialTheme.typography.bodyLarge)
                Text(
                    text = "后勤或趣智校园任一已知余额低于阈值时在首页与本页提醒",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = enabled, onCheckedChange = { enabled = it })
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
        ) {
            presetFenOptions.forEach { fen ->
                val yuanText = (fen / 100L).toString()
                FilterChip(
                    selected = yuanInput == yuanText,
                    onClick = {
                        yuanInput = yuanText
                        validationError = null
                    },
                    enabled = enabled,
                    label = { Text(formatBathYuanFromFen(fen), style = MaterialTheme.typography.labelLarge.tabularNumbers()) },
                )
            }
        }

        OutlinedTextField(
            value = yuanInput,
            onValueChange = { next ->
                val filtered = next.filter { it in '0'..'9' || it == '.' }
                if (filtered.count { it == '.' } <= 1) {
                    yuanInput = filtered.take(8)
                    validationError = null
                }
            },
            label = { Text("自定义阈值（元）") },
            singleLine = true,
            enabled = enabled,
            textStyle = MaterialTheme.typography.bodyLarge.tabularNumbers(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.fillMaxWidth(),
        )

        validationError?.let { msg ->
            Text(text = msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        ) {
            OutlinedButton(
                onClick = onClose,
                shape = UjsRadius.capsuleShape,
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text("取消")
            }
            Button(
                onClick = {
                    if (!enabled) {
                        onSave(false, alerts.lowBalanceThresholdFen)
                        onClose()
                        return@Button
                    }
                    val parsedYuan = yuanInput.trim().toDoubleOrNull()
                    if (parsedYuan == null || !parsedYuan.isFinite() || parsedYuan < 0.0 || parsedYuan > 10_000.0) {
                        validationError = "请输入 0 到 10000 之间的有效金额"
                    } else {
                        onSave(true, (parsedYuan * 100.0).roundToLong())
                        onClose()
                    }
                },
                shape = UjsRadius.capsuleShape,
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text("保存设置")
            }
        }
    }
}
