package com.ujsbox.app.ui.academic.grades

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.ujsbox.app.GradeWatchBridge
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.app.ui.academic.components.SettingsSegmentedRow
import com.ujsbox.app.ui.academic.components.SettingsSwitchRow
import com.ujsbox.feature.academic.GradeWatchCadence
import com.ujsbox.feature.academic.GradeWatchPhase
import com.ujsbox.feature.academic.GradeWatchSettings
import com.ujsbox.feature.academic.GradeWatchUiState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GradeWatchSheet(
    watchState: GradeWatchUiState,
    isRefreshing: Boolean,
    onUpdateSettings: (GradeWatchSettings) -> Unit,
    onCheckNow: () -> Unit,
    onOpenAuthSheet: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    val context = LocalContext.current
    val semantic = LocalUjsSemanticColors.current
    val settings = watchState.settings
    val status = watchState.status
    var notificationsBlocked by remember {
        mutableStateOf(settings.enabled && !GradeWatchBridge.canNotify(context))
    }
    var pendingEnableSettings by remember { mutableStateOf<GradeWatchSettings?>(null) }
    var feedback by remember { mutableStateOf<String?>(null) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val pending = pendingEnableSettings
        pendingEnableSettings = null
        if (granted) {
            notificationsBlocked = !GradeWatchBridge.canNotify(context)
            if (pending != null) onUpdateSettings(pending)
        } else {
            notificationsBlocked = true
            feedback = "未授予通知权限，新成绩提醒无法在后台送达。可在系统设置中随时开启。"
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        notificationsBlocked = settings.enabled && !GradeWatchBridge.canNotify(context)
    }

    fun applySettings(next: GradeWatchSettings) {
        feedback = null
        val turningOn = next.enabled && !settings.enabled
        if (turningOn && GradeWatchBridge.needsPermission(context)) {
            pendingEnableSettings = next
            try {
                permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } catch (_: RuntimeException) {
                pendingEnableSettings = null
                notificationsBlocked = true
                feedback = "无法拉起通知权限弹窗，请前往系统设置开启通知。"
            }
            return
        }
        if (turningOn && !GradeWatchBridge.canNotify(context)) {
            notificationsBlocked = true
        }
        onUpdateSettings(next)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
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
            Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                Text(
                    text = "出分提醒设置",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "仅在本地通过你的教务会话定期比对新成绩，不上传账号密码，首次开启自动以当前成绩建立基线。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            SettingsSwitchRow(
                title = "开启出分自动提醒",
                description = "后台检测到新发布或更新的成绩时发送本地通知，点击直达成绩页并高亮课程。",
                checked = settings.enabled,
                onCheckedChange = { enabled ->
                    applySettings(settings.copy(enabled = enabled))
                },
            )

            if (settings.enabled || status.phase == GradeWatchPhase.SESSION_EXPIRED) {
                val isExpired = status.phase == GradeWatchPhase.SESSION_EXPIRED
                val isWarning = status.phase in setOf(
                    GradeWatchPhase.EVALUATION_BLOCKED,
                    GradeWatchPhase.VPN_CONFLICT,
                    GradeWatchPhase.ERROR,
                )
                val containerColor = when {
                    isExpired -> MaterialTheme.colorScheme.errorContainer
                    isWarning -> semantic.warningContainer
                    else -> MaterialTheme.colorScheme.surfaceContainer
                }
                val contentColor = when {
                    isExpired -> MaterialTheme.colorScheme.onErrorContainer
                    isWarning -> semantic.onWarningContainer
                    else -> MaterialTheme.colorScheme.onSurface
                }

                Surface(
                    color = containerColor,
                    contentColor = contentColor,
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
                                text = gradeWatchPhaseTitle(status.phase, status.isPeakSeason),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = formatWatchIntervalLabel(watchState.recommendedIntervalMinutes),
                                style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                            )
                        }

                        val detailText = when (status.phase) {
                            GradeWatchPhase.SESSION_EXPIRED ->
                                "教务登录状态已失效，后台出分检测已自动停止。重新登录统一身份认证后将自动恢复监控。"
                            GradeWatchPhase.EVALUATION_BLOCKED ->
                                "教务系统提示存在未完成的教学质量评价，当前保留已有基线，完成评教后自动恢复比对。"
                            GradeWatchPhase.VPN_CONFLICT ->
                                "上次检测遇到校园网或 VPN 冲突，保留基线，稍后将按计划重试。"
                            GradeWatchPhase.ERROR ->
                                status.lastErrorMessage?.takeIf { it.isNotBlank() }
                                    ?: "上次检测暂未成功，保留基线，稍后自动重试。"
                            GradeWatchPhase.ACTIVE -> buildString {
                                if (!status.baselineInitialized) {
                                    append("待首次同步建立本地基线。")
                                } else {
                                    append("本地基线已就绪，不会重复提醒旧成绩。")
                                }
                                formatGradesSyncTimestamp(status.lastCheckedAtEpochMillis)?.let {
                                    append("\n上次检测：")
                                    append(it)
                                }
                                formatGradesSyncTimestamp(status.nextRecommendedCheckAtEpochMillis)?.let {
                                    append(" · 预计下次：")
                                    append(it)
                                }
                            }
                            GradeWatchPhase.DISABLED -> "出分提醒当前已关闭。"
                        }

                        Text(
                            text = detailText,
                            style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                        )

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (isExpired) {
                                Button(
                                    onClick = {
                                        onDismiss()
                                        onOpenAuthSheet()
                                    },
                                    shape = UjsRadius.capsuleShape,
                                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                                ) {
                                    Text("去重新登录")
                                }
                            } else if (settings.enabled) {
                                FilledTonalButton(
                                    onClick = onCheckNow,
                                    enabled = !isRefreshing,
                                    shape = UjsRadius.capsuleShape,
                                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                                ) {
                                    Text(if (isRefreshing) "检测中…" else "立即检测一次")
                                }
                            }
                        }
                    }
                }
            }

            if (settings.enabled) {
                HorizontalDivider()

                SettingsSegmentedRow(
                    title = "检测频率（克制防风控）",
                    options = listOf(
                        GradeWatchCadence.SMART to "智能",
                        GradeWatchCadence.MINUTES_30 to "30分",
                        GradeWatchCadence.HOURS_1 to "1小时",
                        GradeWatchCadence.HOURS_3 to "3小时",
                        GradeWatchCadence.HOURS_6 to "6小时",
                    ),
                    selected = settings.cadence,
                    onSelect = { cadence ->
                        applySettings(settings.copy(cadence = cadence))
                    },
                )

                Text(
                    text = if (settings.cadence == GradeWatchCadence.SMART) {
                        "智能模式：考试周与出分高峰每 1 小时检测，平时每 6 小时检测，兼顾及时性与教务系统负载。"
                    } else {
                        "系统后台调度受电量与网络策略影响，实际触发时间可能略有顺延；最低间隔锁定为 30 分钟。"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                SettingsSwitchRow(
                    title = "通知中显示具体分数",
                    description = "默认关闭：锁屏和通知栏仅显示课程名，保护成绩隐私；开启后会在通知正文展示分数与绩点。",
                    checked = settings.showScoreInNotification,
                    onCheckedChange = { showScore ->
                        applySettings(settings.copy(showScoreInNotification = showScore))
                    },
                )

                SettingsSwitchRow(
                    title = "夜间免打扰（23:00–07:00）",
                    description = "北京时间夜间时段跳过后台网络检测，避免深夜打扰并降低耗电。",
                    checked = settings.quietHoursEnabled,
                    onCheckedChange = { quiet ->
                        applySettings(settings.copy(quietHoursEnabled = quiet))
                    },
                )

                if (notificationsBlocked) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = UjsRadius.cardShape,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = UjsSpacing.md, vertical = UjsSpacing.sm),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                        ) {
                            Text(
                                text = "系统通知权限未开启，后台出分提醒将无法弹出。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = {
                                    runCatching { context.startActivity(GradeWatchBridge.notificationSettingsIntent(context)) }
                                        .onFailure { feedback = "请在系统设置 → 应用 → 通知中允许 UJS Box。" }
                                },
                                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                            ) {
                                Text("去设置")
                            }
                        }
                    }
                }

                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = UjsRadius.cardShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = UjsSpacing.md, vertical = UjsSpacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                    ) {
                        Text(
                            text = "如希望后台检测更准时，可在系统电池优化中将 UJS Box 设为不受限制（可选）。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(
                            onClick = {
                                runCatching { context.startActivity(GradeWatchBridge.batterySettingsIntent(context)) }
                                    .onFailure { feedback = "请在系统电池设置中允许 UJS Box 后台运行。" }
                            },
                            shape = UjsRadius.capsuleShape,
                            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Text("电池设置")
                        }
                    }
                }
            }

            feedback?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

internal fun gradeWatchPhaseTitle(phase: GradeWatchPhase, isPeakSeason: Boolean): String = when (phase) {
    GradeWatchPhase.DISABLED -> "出分提醒已关闭"
    GradeWatchPhase.ACTIVE -> if (isPeakSeason) "监控中 · 考试周模式" else "监控中"
    GradeWatchPhase.SESSION_EXPIRED -> "登录已失效 · 已暂停检测"
    GradeWatchPhase.EVALUATION_BLOCKED -> "待评教 · 保留本地基线"
    GradeWatchPhase.VPN_CONFLICT -> "网络/VPN 冲突"
    GradeWatchPhase.ERROR -> "上次检测异常"
}

internal fun formatWatchIntervalLabel(minutes: Int): String = when {
    minutes < 60 -> "每 ${minutes} 分钟"
    minutes % 60 == 0 -> "每 ${minutes / 60} 小时"
    else -> "每 ${minutes} 分钟"
}
