package com.ujsbox.app.ui.settings

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.feature.portal.AppAppearanceMode
import com.ujsbox.feature.portal.AppUxPreferencesViewModel
import com.ujsbox.shared.AppDataWipeResult
import kotlinx.coroutines.launch

internal const val ANDROID_UX_PREFS_NAME = "ujs_android_ux_prefs"
internal const val KEY_DYNAMIC_COLOR = "dynamic_color_enabled"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppearanceSettingsSheet(
    uxPrefs: AppUxPreferencesViewModel,
    dynamicColorEnabled: Boolean,
    onSetDynamicColor: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val prefs by uxPrefs.state.collectAsStateWithLifecycle()
    val modes = AppAppearanceMode.entries

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = UjsRadius.sheetShape,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = UjsSpacing.xl)
                .padding(bottom = UjsSpacing.xxl),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.lg),
        ) {
            Text("外观主题", style = MaterialTheme.typography.titleLarge)

            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                modes.forEachIndexed { index, mode ->
                    SegmentedButton(
                        selected = prefs.appearanceMode == mode,
                        onClick = { uxPrefs.setAppearanceMode(mode) },
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = modes.size),
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text(mode.displayLabel())
                    }
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Surface(
                    shape = UjsRadius.cardShape,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(UjsSpacing.lg),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                            Text("跟随系统动态取色", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "关闭后使用默认低饱和度校园蓝主题",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = dynamicColorEnabled, onCheckedChange = onSetDynamicColor)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DataAndCacheSheet(
    hasUnsettledWaterSession: () -> Boolean,
    onClearCaches: () -> Unit,
    onResetDashboard: () -> Unit,
    onReopenOnboarding: () -> Unit,
    onWipeAllData: suspend () -> AppDataWipeResult,
    onOpenWater: () -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var feedback by remember { mutableStateOf<String?>(null) }
    var showConfirmWipe by remember { mutableStateOf(false) }
    var wiping by remember { mutableStateOf(false) }
    var blockedWaterMessage by remember { mutableStateOf<String?>(null) }
    var wipeError by remember { mutableStateOf<String?>(null) }
    val waterActiveAtOpen = remember { hasUnsettledWaterSession() }

    ModalBottomSheet(
        onDismissRequest = { if (!wiping) onDismiss() },
        sheetState = sheetState,
        shape = UjsRadius.sheetShape,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = UjsSpacing.xl)
                .padding(bottom = UjsSpacing.xxl),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.lg),
        ) {
            Text("数据与缓存", style = MaterialTheme.typography.titleLarge)

            SafeCacheCleanupCard(
                enabled = !wiping,
                onClearCaches = {
                    onClearCaches()
                    feedback = "已清理非凭据缓存与诊断日志"
                },
            )
            PreferenceResetCard(
                enabled = !wiping,
                onResetDashboard = {
                    onResetDashboard()
                    feedback = "今日页快捷栏与卡片已恢复默认"
                },
                onReopenOnboarding = {
                    onReopenOnboarding()
                    onDismiss()
                },
            )
            FullDataWipeCard(
                wiping = wiping,
                waterActiveAtOpen = waterActiveAtOpen,
                onRequestWipe = {
                    wipeError = null
                    showConfirmWipe = true
                },
            )

            wipeError?.let { errorMessage ->
                Text(errorMessage, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            feedback?.let { message ->
                Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
        }
    }

    if (showConfirmWipe) {
        ConfirmFullWipeDialog(
            wiping = wiping,
            onDismiss = { showConfirmWipe = false },
            onConfirm = {
                showConfirmWipe = false
                wiping = true
                wipeError = null
                scope.launch {
                    when (val result = onWipeAllData()) {
                        is AppDataWipeResult.Success -> {
                            wiping = false
                            onDismiss()
                        }
                        is AppDataWipeResult.BlockedByUnsettledWater -> {
                            wiping = false
                            blockedWaterMessage = result.message
                        }
                        is AppDataWipeResult.Failed -> {
                            wiping = false
                            wipeError = result.message
                        }
                    }
                }
            },
        )
    }

    blockedWaterMessage?.let { message ->
        WaterBlockedWipeDialog(
            message = message,
            onOpenWater = {
                blockedWaterMessage = null
                onDismiss()
                onOpenWater()
            },
            onDismiss = { blockedWaterMessage = null },
        )
    }
}

@Suppress("FunctionNaming")
@Composable
private fun SafeCacheCleanupCard(enabled: Boolean, onClearCaches: () -> Unit) {
    Surface(
        shape = UjsRadius.cardShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(UjsSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        ) {
            Text("安全清理范围", style = MaterialTheme.typography.titleSmall)
            Text(
                "仅清理公交线路缓存、远程配置缓存与本地诊断日志；不会删除任何账号登录凭据、自定义课表或未结算控水订单。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(
                enabled = enabled,
                onClick = onClearCaches,
                shape = UjsRadius.capsuleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text("清理非凭据缓存")
            }
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun PreferenceResetCard(
    enabled: Boolean,
    onResetDashboard: () -> Unit,
    onReopenOnboarding: () -> Unit,
) {
    Surface(
        shape = UjsRadius.cardShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(UjsSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        ) {
            OutlinedButton(
                enabled = enabled,
                onClick = onResetDashboard,
                shape = UjsRadius.capsuleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text("恢复默认今日页布局")
            }
            OutlinedButton(
                enabled = enabled,
                onClick = onReopenOnboarding,
                shape = UjsRadius.capsuleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text("重新显示新手引导")
            }
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun FullDataWipeCard(
    wiping: Boolean,
    waterActiveAtOpen: Boolean,
    onRequestWipe: () -> Unit,
) {
    Surface(
        shape = UjsRadius.cardShape,
        color = MaterialTheme.colorScheme.errorContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(UjsSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
        ) {
            Text(
                text = "清除全部本地数据",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            Text(
                text = "将退出全部服务并清除本机加密凭据、离线课表/缓存、隔离网页会话、提醒、桌面小组件与匿名反馈历史访问权（已公开的 GitHub Issue 不会删除）。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            if (waterActiveAtOpen) {
                Text(
                    text = "检测到未结算的趣智用水订单，请先在趣智饮水页完成停水与结算核对后再执行清除。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Button(
                enabled = !wiping,
                onClick = onRequestWipe,
                shape = UjsRadius.capsuleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text(if (wiping) "正在清除…" else "清除全部本地数据（重置应用）")
            }
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun ConfirmFullWipeDialog(
    wiping: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!wiping) onDismiss() },
        shape = UjsRadius.cardShape,
        title = { Text("确认清除全部本地数据？") },
        text = {
            Text("此操作不可撤销：将清空所有校园与第三方登录凭据、本地缓存、自定义课表与网页会话，且无法继续在应用内查看此前提交的匿名反馈回复（已公开 Issue 仍保留）。若存在未结算用水订单，系统将自动阻止清除。")
        },
        confirmButton = {
            TextButton(
                enabled = !wiping,
                onClick = onConfirm,
                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text("确认清除", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(
                enabled = !wiping,
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text("取消")
            }
        },
    )
}

@Suppress("FunctionNaming")
@Composable
private fun WaterBlockedWipeDialog(
    message: String,
    onOpenWater: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = UjsRadius.cardShape,
        title = { Text("暂不可清除数据") },
        text = { Text(message) },
        confirmButton = {
            TextButton(
                onClick = onOpenWater,
                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text("前往趣智饮水核对")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Text("知道了")
            }
        },
    )
}

internal fun AppAppearanceMode.displayLabel(): String = when (this) {
    AppAppearanceMode.SYSTEM -> "跟随系统"
    AppAppearanceMode.LIGHT -> "浅色"
    AppAppearanceMode.DARK -> "深色"
}
