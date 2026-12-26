package com.ujsbox.app.ui.academic.reminders

import android.Manifest
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.res.painterResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ujsbox.app.AcademicAlarms
import com.ujsbox.app.AlarmIssue
import com.ujsbox.app.R
import com.ujsbox.app.widget.ExamCountdownWidgetReceiver
import com.ujsbox.app.widget.TodayTimetableWidgetReceiver
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.feature.academic.CourseReminderSettings
import com.ujsbox.feature.academic.EveningDisplayMode
import com.ujsbox.feature.academic.TimetableDisplayPrefs
import com.ujsbox.feature.academic.TimetableGridDensity
import com.ujsbox.feature.academic.WeekendDisplayMode
import com.ujsbox.app.ui.academic.components.*
import com.ujsbox.app.ui.academic.editors.*
import com.ujsbox.app.ui.academic.grades.*
import com.ujsbox.app.ui.academic.share.*
import com.ujsbox.app.ui.academic.timetable.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TimetableSettingsSheet(
    prefs: TimetableDisplayPrefs,
    reminderSettings: CourseReminderSettings,
    scheduledAlertCount: Int?,
    effectiveHolidaySwapCount: Int,
    friendCount: Int,
    alarms: AcademicAlarms,
    onUpdatePrefs: (TimetableDisplayPrefs) -> Unit,
    onToggleExamOverlay: (Boolean) -> Unit,
    onOpenHolidaySwaps: () -> Unit,
    onOpenCalendarExport: () -> Unit,
    onOpenShareAndCompare: () -> Unit,
    onUpdateReminderSettings: (CourseReminderSettings) -> Unit,
    onRetryReminders: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    val context = LocalContext.current
    val alarmIssue by alarms.issue.collectAsStateWithLifecycle()
    var notificationsBlocked by remember { mutableStateOf(false) }
    var showExactHint by remember { mutableStateOf(false) }
    var settingsFeedback by remember { mutableStateOf<String?>(null) }
    var pendingReminderUpdate by remember { mutableStateOf<CourseReminderSettings?>(null) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val pending = pendingReminderUpdate
        pendingReminderUpdate = null
        if (granted) {
            notificationsBlocked = !alarms.canNotify()
            if (pending != null) onUpdateReminderSettings(pending)
        } else {
            notificationsBlocked = true
            settingsFeedback = "未授予通知权限，课前提醒无法送达。可在系统设置中随时开启。"
        }
    }

    fun applyReminderChange(next: CourseReminderSettings) {
        settingsFeedback = null
        val turningOn = (next.enabled && !reminderSettings.enabled) ||
            (next.eveningDigestEnabled && !reminderSettings.eveningDigestEnabled)
        if (turningOn && alarms.needsPermission()) {
            pendingReminderUpdate = next
            try {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } catch (_: RuntimeException) {
                pendingReminderUpdate = null
                notificationsBlocked = true
                settingsFeedback = "无法拉起通知权限弹窗，请前往系统设置开启通知。"
            }
            return
        }
        if (turningOn && !alarms.canNotify()) {
            notificationsBlocked = true
        }
        onUpdateReminderSettings(next)
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val canNotifyNow = alarms.canNotify()
        notificationsBlocked = (reminderSettings.enabled || reminderSettings.eveningDigestEnabled) && !canNotifyNow
        if (canNotifyNow && alarmIssue == AlarmIssue.NotificationsOff) {
            onRetryReminders()
        }
        showExactHint = runCatching { !alarms.canScheduleExact() }.getOrDefault(false)
    }

    val pinSupported = remember(context) {
        runCatching {
            AppWidgetManager.getInstance(context)?.isRequestPinAppWidgetSupported == true
        }.getOrDefault(false)
    }
    val remindersActive = reminderSettings.enabled || reminderSettings.eveningDigestEnabled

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
            Text(
                text = "课表显示与提醒设置",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )

            SettingsSwitchRow(
                title = "显示非本周课程（幽灵态）",
                description = "用低饱和虚线框标出其他周次的排课，方便一眼确认空余时段。",
                checked = prefs.showNonCurrentWeekCourses,
                onCheckedChange = { onUpdatePrefs(prefs.copy(showNonCurrentWeekCourses = it)) },
            )

            SettingsSwitchRow(
                title = "格子内显示江大精准开课时间",
                description = "直接展示错峰后的实际开课时间（如三山楼 10:20、三江楼 10:10）。",
                checked = prefs.showClockTimeOnGrid,
                onCheckedChange = { onUpdatePrefs(prefs.copy(showClockTimeOnGrid = it)) },
            )

            SettingsSwitchRow(
                title = "叠加显示考试周日程",
                description = "自动将已公布时间的考试卡片投影到对应日期网格、小组件与考前提醒。",
                checked = prefs.showExamOverlay,
                onCheckedChange = onToggleExamOverlay,
            )

            SettingsSwitchRow(
                title = "隐藏已标记停课的课程",
                description = "关闭时停课将以淡化删除线保留在网格，点击可一键撤销停课。",
                checked = prefs.hideCancelledCourses,
                onCheckedChange = { onUpdatePrefs(prefs.copy(hideCancelledCourses = it)) },
            )

            Surface(
                onClick = onOpenHolidaySwaps,
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = UjsRadius.cardShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.md),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                    ) {
                        Text(
                            text = "法定节假日与调休管理",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = if (effectiveHolidaySwapCount > 0) {
                                "当前学期已生效 $effectiveHolidaySwapCount 条放假 / 补课规则"
                            } else {
                                "配置放假停课或周末补班按指定日课表上课"
                            },
                            style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Icon(
                        painter = painterResource(R.drawable.ic_chevron_right),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Surface(
                onClick = onOpenCalendarExport,
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = UjsRadius.cardShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.md),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                    ) {
                        Text(
                            text = "系统日历同步与 .ics 导出",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "精确展开夏冬令时与错峰时间，支持独立本地日历或导出 .ics 文件",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Icon(
                        painter = painterResource(R.drawable.ic_chevron_right),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Surface(
                onClick = onOpenShareAndCompare,
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = UjsRadius.cardShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.md),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                    ) {
                        Text(
                            text = "课表分享与共同空课对比",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = if (friendCount > 0) {
                                "已保存 $friendCount 位好友课表 · 支持仅忙闲脱敏分享与扫码导入"
                            } else {
                                "生成脱敏分享码/二维码，导入好友课表一键查找共同空闲时段"
                            },
                            style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Icon(
                        painter = painterResource(R.drawable.ic_chevron_right),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            SettingsSegmentedRow(
                title = "网格行高密度",
                options = listOf(
                    TimetableGridDensity.COMPACT to "紧凑",
                    TimetableGridDensity.STANDARD to "标准",
                    TimetableGridDensity.COMFORTABLE to "舒适",
                ),
                selected = prefs.gridDensity,
                onSelect = { onUpdatePrefs(prefs.copy(gridDensity = it)) },
            )

            SettingsSegmentedRow(
                title = "周末列显示",
                options = listOf(
                    WeekendDisplayMode.AUTO to "智能",
                    WeekendDisplayMode.ALWAYS_SHOW to "始终",
                    WeekendDisplayMode.HIDE_EMPTY to "无课隐藏",
                ),
                selected = prefs.weekendDisplayMode,
                onSelect = { onUpdatePrefs(prefs.copy(weekendDisplayMode = it)) },
            )

            SettingsSegmentedRow(
                title = "晚间节次（第 9–11 节）",
                options = listOf(
                    EveningDisplayMode.AUTO to "智能",
                    EveningDisplayMode.ALWAYS_SHOW to "始终",
                    EveningDisplayMode.HIDE_EMPTY to "无课隐藏",
                ),
                selected = prefs.eveningDisplayMode,
                onSelect = { onUpdatePrefs(prefs.copy(eveningDisplayMode = it)) },
            )

            HorizontalDivider()

            Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.md)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "智能课前提醒",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (remindersActive && scheduledAlertCount != null) {
                        Text(
                            text = "已排 $scheduledAlertCount 条",
                            style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }

                SettingsSwitchRow(
                    title = "课前自动提醒",
                    description = "按江大各教学楼错峰开课时间与调休规则提前推送，附带教室与跨楼提示。",
                    checked = reminderSettings.enabled,
                    onCheckedChange = { enabled ->
                        applyReminderChange(reminderSettings.copy(enabled = enabled))
                    },
                )

                if (reminderSettings.enabled) {
                    SettingsSegmentedRow(
                        title = "课前提前量",
                        options = listOf(
                            10 to "10分",
                            15 to "15分",
                            20 to "20分",
                            30 to "30分",
                        ),
                        selected = reminderSettings.leadMinutes,
                        onSelect = { minutes ->
                            applyReminderChange(reminderSettings.copy(leadMinutes = minutes))
                        },
                    )

                    SettingsSwitchRow(
                        title = "仅提醒当日第一节课",
                        description = "适合早八防睡过，后续连堂课程不再重复打扰。",
                        checked = reminderSettings.onlyFirstClassOfDay,
                        onCheckedChange = { onlyFirst ->
                            applyReminderChange(reminderSettings.copy(onlyFirstClassOfDay = onlyFirst))
                        },
                    )
                }

                SettingsSwitchRow(
                    title = "晚间明日课表预告",
                    description = "次日有课时在指定整点推送首节时间与教室，方便提前准备。",
                    checked = reminderSettings.eveningDigestEnabled,
                    onCheckedChange = { enabled ->
                        applyReminderChange(reminderSettings.copy(eveningDigestEnabled = enabled))
                    },
                )

                if (reminderSettings.eveningDigestEnabled) {
                    SettingsSegmentedRow(
                        title = "晚间预告时间",
                        options = listOf(
                            20 to "20:00",
                            21 to "21:00",
                            22 to "22:00",
                        ),
                        selected = reminderSettings.eveningDigestHour,
                        onSelect = { hour ->
                            applyReminderChange(reminderSettings.copy(eveningDigestHour = hour))
                        },
                    )
                }

                if (notificationsBlocked || alarmIssue == AlarmIssue.NotificationsOff) {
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
                                text = "系统通知未开启，课表提醒无法送达。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = {
                                    runCatching { context.startActivity(alarms.notificationSettings()) }
                                        .onFailure { settingsFeedback = "请在系统设置 → 应用 → 通知中允许 UJS Box。" }
                                },
                                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                            ) {
                                Text("去设置")
                            }
                        }
                    }
                } else if (alarmIssue == AlarmIssue.SchedulingFailed) {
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
                                text = "部分系统提醒未能排入队列，可点击重试。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = onRetryReminders,
                                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                            ) {
                                Text("重试")
                            }
                        }
                    }
                }

                if (remindersActive && showExactHint) {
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
                                text = "系统省电可能推迟普通提醒；允许「闹钟和提醒」可让课前通知更准时。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = {
                                    runCatching { context.startActivity(alarms.exactAlarmSettings()) }
                                        .onFailure { settingsFeedback = "可在系统设置中搜索“闹钟和提醒”授权。" }
                                },
                                modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                            ) {
                                Text("准时提醒")
                            }
                        }
                    }
                }

                settingsFeedback?.let { feedback ->
                    Text(
                        text = feedback,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            HorizontalDivider()

            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = UjsRadius.cardShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(UjsSpacing.lg),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                ) {
                    Text(
                        text = "桌面小组件（Material 3 动态取色）",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "支持 2×2 下节大字卡、4×2 今日清单与 4×4 全日时间轴，晚间结课后自动预告明日课程，长按桌面即可调整尺寸。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (pinSupported) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            FilledTonalButton(
                                onClick = {
                                    val manager = AppWidgetManager.getInstance(context)
                                    val provider = ComponentName(context, TodayTimetableWidgetReceiver::class.java)
                                    val requested = runCatching {
                                        manager.requestPinAppWidget(provider, null, null)
                                    }.getOrDefault(false)
                                    settingsFeedback = if (requested) {
                                        "已向系统桌面发起添加课表小组件请求。"
                                    } else {
                                        "当前桌面不支持快捷添加，请长按桌面空白处选择「小组件 → UJS Box 课表」。"
                                    }
                                },
                                shape = UjsRadius.capsuleShape,
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                            ) {
                                Text("添加课表组件")
                            }
                            FilledTonalButton(
                                onClick = {
                                    val manager = AppWidgetManager.getInstance(context)
                                    val provider = ComponentName(context, ExamCountdownWidgetReceiver::class.java)
                                    val requested = runCatching {
                                        manager.requestPinAppWidget(provider, null, null)
                                    }.getOrDefault(false)
                                    settingsFeedback = if (requested) {
                                        "已向系统桌面发起添加考试倒计时小组件请求。"
                                    } else {
                                        "当前桌面不支持快捷添加，请长按桌面空白处选择「小组件 → UJS Box 考试倒计时」。"
                                    }
                                },
                                shape = UjsRadius.capsuleShape,
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                            ) {
                                Text("添加考试组件")
                            }
                        }
                    }
                }
            }
        }
    }
}
