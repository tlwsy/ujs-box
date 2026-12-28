package com.ujsbox.app.ui.settings

import android.content.Intent
import android.os.Build
import androidx.core.net.toUri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ujsbox.app.BuildConfig
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.feature.portal.AppAppearanceMode
import com.ujsbox.feature.portal.AppUxPreferencesViewModel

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
    onClearCaches: () -> Unit,
    onResetDashboard: () -> Unit,
    onReopenOnboarding: () -> Unit,
    onDismiss: () -> Unit,
) {
    var feedback by remember { mutableStateOf<String?>(null) }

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
            Text("数据与缓存", style = MaterialTheme.typography.titleLarge)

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
                        onClick = {
                            onClearCaches()
                            feedback = "已清理非凭据缓存与诊断日志"
                        },
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text("清理非凭据缓存")
                    }
                }
            }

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
                        onClick = {
                            onResetDashboard()
                            feedback = "今日页快捷栏与卡片已恢复默认"
                        },
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text("恢复默认今日页布局")
                    }
                    OutlinedButton(
                        onClick = {
                            onReopenOnboarding()
                            onDismiss()
                        },
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text("重新显示新手引导")
                    }
                }
            }

            feedback?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AboutUjsBoxSheet(
    onOpenGuide: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current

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
            Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                Text("UJS Box", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "版本 ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Surface(
                shape = UjsRadius.cardShape,
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(UjsSpacing.lg),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                ) {
                    Text("隐私与免责声明", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "本应用为非官方开源校园工具，所有认证与业务请求均由本机直连学校及第三方服务商，凭据仅加密存储在系统安全存储中，不上传至任何自有服务器。数据以学校及服务方官方系统为准。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                context.startActivity(
                                    Intent(Intent.ACTION_VIEW, "https://github.com/tlwsy/ujs-box".toUri()),
                                )
                            }
                        },
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text("查看开源仓库（GitHub）")
                    }
                    OutlinedButton(
                        onClick = {
                            onDismiss()
                            onOpenGuide()
                        },
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text("查看新手引导与账号说明")
                    }
                }
            }
        }
    }
}

internal fun AppAppearanceMode.displayLabel(): String = when (this) {
    AppAppearanceMode.SYSTEM -> "跟随系统"
    AppAppearanceMode.LIGHT -> "浅色"
    AppAppearanceMode.DARK -> "深色"
}
