package com.ujsbox.app.ui.settings

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ujsbox.app.GradeWatchBridge
import com.ujsbox.app.R
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.feature.academic.AcademicUiEvent
import com.ujsbox.feature.academic.AcademicUiState
import com.ujsbox.feature.academic.AcademicViewModel
import com.ujsbox.feature.academic.GradeWatchPhase
import com.ujsbox.feature.card.CardUiEvent
import com.ujsbox.feature.card.CardUiState
import com.ujsbox.feature.card.CardViewModel
import com.ujsbox.feature.pangguai.PangguaiUiState
import com.ujsbox.feature.pangguai.PangguaiViewModel
import com.ujsbox.feature.parcel.ParcelViewModel
import com.ujsbox.feature.portal.AppUxPreferencesViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NotificationCenterSheet(
    uxPrefs: AppUxPreferencesViewModel,
    academic: AcademicViewModel,
    card: CardViewModel,
    laundry: PangguaiViewModel,
    parcel: ParcelViewModel,
    onOpenTimetable: () -> Unit,
    onOpenGrades: () -> Unit,
    onOpenNative: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val prefs by uxPrefs.state.collectAsStateWithLifecycle()
    val academicState by academic.state.collectAsStateWithLifecycle()
    val cardState by card.state.collectAsStateWithLifecycle()
    val laundryState by laundry.state.collectAsStateWithLifecycle()
    val parcelHeadline by parcel.headline.collectAsStateWithLifecycle()

    val manager = remember(context) { context.getSystemService(NotificationManager::class.java) }
    val checkNotificationsAllowed: () -> Boolean = {
        !GradeWatchBridge.needsPermission(context) && manager?.areNotificationsEnabled() != false
    }
    var notificationsEnabled by remember(manager, context) {
        mutableStateOf(checkNotificationsAllowed())
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) {
        notificationsEnabled = checkNotificationsAllowed()
    }
    val requestNotificationPermissionIfNeeded: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && GradeWatchBridge.needsPermission(context)) {
            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        notificationsEnabled = checkNotificationsAllowed()
    }

    val academicContent = academicState as? AcademicUiState.Content
    val cardContent = cardState as? CardUiState.Content
    val activeLaundryCount = (laundryState as? PangguaiUiState.Content)?.devices?.count { it.reminder != null } ?: 0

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
            Text("通知与提醒", style = MaterialTheme.typography.titleLarge)

            if (!notificationsEnabled) {
                Surface(
                    shape = UjsRadius.cardShape,
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(UjsSpacing.lg),
                        verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                    ) {
                        Text("系统通知已关闭", style = MaterialTheme.typography.titleSmall)
                        Text("开启系统通知权限后，课前、出分、洗衣和取件提醒才能正常送达。", style = MaterialTheme.typography.bodySmall)
                        OutlinedButton(
                            onClick = {
                                runCatching {
                                    context.startActivity(
                                        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
                                    )
                                }
                            },
                            shape = UjsRadius.capsuleShape,
                            modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Text("前往系统设置")
                        }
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
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                            Text("免打扰时段", style = MaterialTheme.typography.titleSmall)
                            Text(
                                if (prefs.dndEnabled) {
                                    "每日 ${formatHour(prefs.dndStartHour)}–${formatHour(prefs.dndEndHour)} 静默后台出分等非紧急通知"
                                } else {
                                    "未开启，全天正常提醒"
                                },
                                style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = prefs.dndEnabled,
                            onCheckedChange = uxPrefs::setDndEnabled,
                        )
                    }
                    if (prefs.dndEnabled) {
                        val presets = listOf(22 to 7, 23 to 7, 0 to 7, 23 to 8)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
                            presets.forEach { (start, end) ->
                                FilterChip(
                                    selected = prefs.dndStartHour == start && prefs.dndEndHour == end,
                                    onClick = { uxPrefs.setDndWindow(start, end) },
                                    label = {
                                        Text(
                                            "${formatHour(start)}–${formatHour(end)}",
                                            style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                                        )
                                    },
                                    modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
                                )
                            }
                        }
                    }
                }
            }

            Surface(
                shape = UjsRadius.cardShape,
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.sm)) {
                    NotificationToggleRow(
                        title = "课前与晚间课表提醒",
                        detail = if (academicContent != null) {
                            val r = academicContent.reminderSettings
                            when {
                                r.enabled && r.eveningDigestEnabled -> "课前 ${r.leadMinutes} 分钟 + 晚间预告"
                                r.enabled -> "课前 ${r.leadMinutes} 分钟"
                                r.eveningDigestEnabled -> "仅晚间明日预告"
                                else -> "已关闭"
                            }
                        } else {
                            "登录校内账号后配置"
                        },
                        checked = academicContent?.let { it.reminderSettings.enabled || it.reminderSettings.eveningDigestEnabled },
                        onToggle = academicContent?.let { content ->
                            { enabled ->
                                if (enabled) requestNotificationPermissionIfNeeded()
                                academic.onEvent(
                                    AcademicUiEvent.UpdateReminderSettings(
                                        content.reminderSettings.copy(
                                            enabled = enabled,
                                            eveningDigestEnabled = if (enabled) content.reminderSettings.eveningDigestEnabled else false,
                                        ),
                                    ),
                                )
                            }
                        },
                        onOpen = {
                            onDismiss()
                            onOpenTimetable()
                        },
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
                    NotificationToggleRow(
                        title = "出分提醒",
                        detail = if (academicContent != null) {
                            val watch = academicContent.gradesState.gradeWatch
                            if (watch.settings.enabled) {
                                when (watch.status.phase) {
                                    GradeWatchPhase.SESSION_EXPIRED -> "已暂停 · 需重新登录"
                                    GradeWatchPhase.EVALUATION_BLOCKED -> "已暂停 · 需先完成评教"
                                    GradeWatchPhase.VPN_CONFLICT -> "已暂停 · 检查校园网或 VPN"
                                    GradeWatchPhase.ERROR -> "上次检查失败 · 点此查看"
                                    GradeWatchPhase.ACTIVE -> "已开启 · 每 ${watch.recommendedIntervalMinutes} 分钟检查"
                                    GradeWatchPhase.DISABLED -> "已开启"
                                }
                            } else {
                                "已关闭"
                            }
                        } else {
                            "登录校内账号后配置"
                        },
                        checked = academicContent?.gradesState?.gradeWatch?.settings?.enabled,
                        onToggle = academicContent?.let { content ->
                            { enabled ->
                                if (enabled) requestNotificationPermissionIfNeeded()
                                academic.onEvent(
                                    AcademicUiEvent.UpdateGradeWatchSettings(
                                        content.gradesState.gradeWatch.settings.copy(enabled = enabled),
                                    ),
                                )
                            }
                        },
                        onOpen = {
                            onDismiss()
                            onOpenGrades()
                        },
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
                    NotificationToggleRow(
                        title = "校园卡低余额 / 宿舍低电量预警",
                        detail = if (cardContent != null) {
                            val balanceOn = cardContent.alertsEnabled
                            val elecOn = cardContent.electricity.alertsEnabled
                            when {
                                balanceOn && elecOn -> "余额与电费预警均已开启"
                                balanceOn -> "仅低余额预警"
                                elecOn -> "仅低电量预警"
                                else -> "已关闭"
                            }
                        } else {
                            "授权校园一卡通后配置"
                        },
                        checked = cardContent?.let { it.alertsEnabled || it.electricity.alertsEnabled },
                        onToggle = cardContent?.let { content ->
                            { enabled ->
                                card.onEvent(CardUiEvent.SetBalanceAlert(enabled, content.lowBalanceThresholdFen))
                                card.onEvent(
                                    CardUiEvent.SetElectricityAlert(
                                        enabled,
                                        content.electricity.lowElectricityThresholdKwh,
                                    ),
                                )
                            }
                        },
                        onOpen = {
                            onDismiss()
                            onOpenNative("card")
                        },
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
                    NotificationLinkRow(
                        title = "胖乖洗衣结束提醒",
                        detail = if (activeLaundryCount > 0) "$activeLaundryCount 台设备正在计时" else "在洗衣页按设备开启",
                        onOpen = {
                            onDismiss()
                            onOpenNative("laundry")
                        },
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
                    NotificationLinkRow(
                        title = "驿站滞留与取件提醒",
                        detail = when {
                            parcelHeadline.overdueCount > 0 -> "${parcelHeadline.overdueCount} 件包裹滞留预警"
                            parcelHeadline.pendingCount > 0 -> "${parcelHeadline.pendingCount} 件待取"
                            else -> "在驿站页配置滞留提醒"
                        },
                        onOpen = {
                            onDismiss()
                            onOpenNative("parcel")
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun NotificationToggleRow(
    title: String,
    detail: String,
    checked: Boolean?,
    onToggle: ((Boolean) -> Unit)?,
    onOpen: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = UjsTouchTarget.minimum)
            .clickable(role = Role.Button, onClick = onOpen)
            .padding(vertical = UjsSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodySmall.tabularNumbers(), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (checked != null && onToggle != null) {
            Switch(checked = checked, onCheckedChange = onToggle)
        } else {
            Icon(painterResource(R.drawable.ic_chevron_right), null, modifier = Modifier.size(UjsSpacing.lg))
        }
    }
}

@Composable
private fun NotificationLinkRow(
    title: String,
    detail: String,
    onOpen: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = UjsTouchTarget.minimum)
            .clickable(role = Role.Button, onClick = onOpen)
            .padding(vertical = UjsSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodySmall.tabularNumbers(), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(painterResource(R.drawable.ic_chevron_right), null, modifier = Modifier.size(UjsSpacing.lg))
    }
}

private fun formatHour(hour: Int): String = "${hour.coerceIn(0, 23).toString().padStart(2, '0')}:00"
