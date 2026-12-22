package com.ujsbox.app.ui.academic.share

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import com.ujsbox.app.AcademicCalendarBridge
import com.ujsbox.app.CalendarClearOutcome
import com.ujsbox.app.CalendarSyncOutcome
import com.ujsbox.app.R
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.feature.academic.AcademicUiState
import com.ujsbox.feature.academic.CalendarExportOptions
import com.ujsbox.feature.academic.CalendarExportResult
import com.ujsbox.feature.academic.IcsCalendarExporter
import com.ujsbox.feature.academic.TermCalendarConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.ujsbox.app.ui.academic.components.*
import com.ujsbox.app.ui.academic.editors.*
import com.ujsbox.app.ui.academic.grades.*
import com.ujsbox.app.ui.academic.reminders.*
import com.ujsbox.app.ui.academic.timetable.*

internal enum class PendingCalendarAction {
    SYNC,
    CLEAR,
}


@Composable
internal fun CalendarExportPane(
    content: AcademicUiState.Content,
    termConfig: TermCalendarConfig,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val primaryColorArgb = MaterialTheme.colorScheme.primary.toArgb()

    var includeExams by rememberSaveable { mutableStateOf(true) }
    var reminderMinutes by rememberSaveable { mutableIntStateOf(15) }
    var isWorking by remember { mutableStateOf(false) }
    var feedbackMessage by remember { mutableStateOf<String?>(null) }
    var feedbackIsError by remember { mutableStateOf(false) }
    var showSyncConfirmDialog by remember { mutableStateOf(false) }
    var showClearConfirmDialog by remember { mutableStateOf(false) }
    var pendingAction by remember { mutableStateOf<PendingCalendarAction?>(null) }
    var syncMeta by remember { mutableStateOf(AcademicCalendarBridge.readSyncMetadata(context)) }

    val options = remember(includeExams, reminderMinutes) {
        CalendarExportOptions(
            includeExams = includeExams,
            reminderMinutes = reminderMinutes.takeIf { it > 0 },
        )
    }

    val exportResult by produceState<CalendarExportResult?>(
        initialValue = null,
        content.selectedTerm,
        content.termLabel,
        content.courses,
        termConfig,
        content.overlay,
        content.exams,
        options,
    ) {
        value = withContext(Dispatchers.Default) {
            IcsCalendarExporter.exportTerm(
                term = content.selectedTerm,
                termLabel = content.termLabel.ifBlank { content.selectedTerm.displayLabel },
                courses = content.courses,
                termConfig = termConfig,
                overlay = content.overlay,
                exams = content.exams,
                options = options,
            )
        }
    }

    fun executeSync(result: CalendarExportResult) {
        isWorking = true
        feedbackMessage = null
        scope.launch {
            val outcome = AcademicCalendarBridge.syncToDedicatedCalendar(
                context = context,
                result = result,
                calendarColorArgb = primaryColorArgb,
            )
            isWorking = false
            syncMeta = AcademicCalendarBridge.readSyncMetadata(context)
            when (outcome) {
                is CalendarSyncOutcome.Success -> {
                    feedbackIsError = outcome.failedCount > 0
                    feedbackMessage = if (outcome.failedCount == 0) {
                        "已将 ${outcome.syncedCount} 条日程同步至专属本地日历「${outcome.calendarName}」。"
                    } else {
                        "已同步 ${outcome.syncedCount} 条日程，另有 ${outcome.failedCount} 条写入失败。"
                    }
                }

                CalendarSyncOutcome.PermissionRequired -> {
                    feedbackIsError = true
                    feedbackMessage = "未授予日历权限，无法写入系统日历；你仍可直接导出 .ics 文件（无需日历权限）。"
                }

                CalendarSyncOutcome.EmptySchedule -> {
                    feedbackIsError = true
                    feedbackMessage = "当前学期没有可同步的有效课程或考试。"
                }

                is CalendarSyncOutcome.Error -> {
                    feedbackIsError = true
                    feedbackMessage = outcome.message
                }
            }
        }
    }

    fun executeClear() {
        isWorking = true
        feedbackMessage = null
        scope.launch {
            val outcome = AcademicCalendarBridge.clearDedicatedCalendar(context)
            isWorking = false
            syncMeta = AcademicCalendarBridge.readSyncMetadata(context)
            when (outcome) {
                is CalendarClearOutcome.Success -> {
                    feedbackIsError = false
                    feedbackMessage = "已清除专属日历「UJS Box 课表」（共移除 ${outcome.removedEvents} 条日程），个人主日历未受任何影响。"
                }

                CalendarClearOutcome.PermissionRequired -> {
                    feedbackIsError = true
                    feedbackMessage = "未授予日历权限，无法清理专属日历。"
                }

                CalendarClearOutcome.NothingToClear -> {
                    feedbackIsError = false
                    feedbackMessage = "未在系统日历中检测到「UJS Box 课表」。"
                }

                is CalendarClearOutcome.Error -> {
                    feedbackIsError = true
                    feedbackMessage = outcome.message
                }
            }
        }
    }

    val calendarPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        val allGranted = AcademicCalendarBridge.requiredCalendarPermissions.all { grants[it] == true }
        val action = pendingAction
        pendingAction = null
        if (!allGranted) {
            feedbackIsError = true
            feedbackMessage = "未授予系统日历读写权限；你仍可点击「导出 .ics 日历文件」，无需日历权限。"
            return@rememberLauncherForActivityResult
        }
        when (action) {
            PendingCalendarAction.SYNC -> exportResult?.let(::executeSync)
            PendingCalendarAction.CLEAR -> executeClear()
            null -> Unit
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.md)) {
        // Summary card
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer,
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
                        text = "全学期精确日程展开",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    val countText = exportResult?.let { "共 ${it.events.size} 条" } ?: "计算中..."
                    Text(
                        text = countText,
                        style = MaterialTheme.typography.labelLarge.tabularNumbers(),
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Text(
                    text = "自动按江大各教学楼错峰时间、4 月/10 月夏冬令时切换、法定调休与你的单周调课/停课/自定义日程逐日展开，绝不出现夏冬令时偏移。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (syncMeta.hasDedicatedCalendar && syncMeta.lastSyncedCount > 0) {
                    Text(
                        text = "上次同步：${syncMeta.lastSyncedTerm ?: "已同步"}（${syncMeta.lastSyncedCount} 条 · 独立日历「UJS Box 课表」）",
                        style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }

        // Export options
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer,
            shape = UjsRadius.cardShape,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .toggleable(value = includeExams, role = Role.Switch, onValueChange = { includeExams = it })
                    .defaultMinSize(minHeight = UjsTouchTarget.minimum)
                    .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.md),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md),
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                    Text(
                        text = "导出时包含考试周日程",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "将已解析的考试日期、考场与座位号一并写入日历。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = includeExams, onCheckedChange = null)
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
            Text(
                text = "日历事件提前提醒",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            val reminderOptions = listOf(0 to "无提醒", 10 to "10分", 15 to "15分", 30 to "30分")
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                reminderOptions.forEachIndexed { index, (mins, label) ->
                    SegmentedButton(
                        selected = reminderMinutes == mins,
                        onClick = { reminderMinutes = mins },
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = reminderOptions.size),
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }

        // Privacy notice
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = UjsRadius.cardShape,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = "隐私提示：导出内容仅包含课名、教室、时间与备注，绝不含学号、教师、成绩或凭据。若你填写了自定义备注，导出或写入系统日历后可能随系统账号同步或被接收人查看。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(UjsSpacing.md),
            )
        }

        if (isWorking) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        feedbackMessage?.let { msg ->
            Surface(
                color = if (feedbackIsError) {
                    MaterialTheme.colorScheme.errorContainer
                } else {
                    LocalUjsSemanticColors.current.successContainer
                },
                shape = UjsRadius.cardShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (feedbackIsError) {
                        MaterialTheme.colorScheme.onErrorContainer
                    } else {
                        LocalUjsSemanticColors.current.onSuccessContainer
                    },
                    modifier = Modifier.padding(UjsSpacing.md),
                )
            }
        }

        val readyResult = exportResult
        val hasEvents = readyResult != null && readyResult.events.isNotEmpty()

        // Action 1: .ics export
        FilledTonalButton(
            onClick = {
                val res = readyResult ?: return@FilledTonalButton
                AcademicCalendarBridge.shareIcsFile(context, res)
                    .onSuccess {
                        feedbackIsError = false
                        feedbackMessage = "已生成 ${res.filename}（${res.events.size} 条日程），请在系统面板中选择日历或保存。"
                    }
                    .onFailure {
                        feedbackIsError = true
                        feedbackMessage = "导出 .ics 文件失败，请稍后重试。"
                    }
            },
            enabled = hasEvents && !isWorking,
            shape = UjsRadius.capsuleShape,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = UjsTouchTarget.minimum),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_share),
                contentDescription = null,
                modifier = Modifier.size(UjsSpacing.xl),
            )
            Spacer(modifier = Modifier.width(UjsSpacing.sm))
            Text("导出 .ics 日历文件（无需日历权限）")
        }

        // Action 2: Dedicated system calendar sync
        Button(
            onClick = { showSyncConfirmDialog = true },
            enabled = hasEvents && !isWorking,
            shape = UjsRadius.capsuleShape,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = UjsTouchTarget.minimum),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_calendar_today),
                contentDescription = null,
                modifier = Modifier.size(UjsSpacing.xl),
            )
            Spacer(modifier = Modifier.width(UjsSpacing.sm))
            Text("一键写入系统独立日历「UJS Box 课表」")
        }

        OutlinedButton(
            onClick = { showClearConfirmDialog = true },
            enabled = !isWorking,
            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
            shape = UjsRadius.capsuleShape,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = UjsTouchTarget.minimum),
        ) {
            Text("一键清除已同步的「UJS Box 课表」")
        }
    }

    if (showSyncConfirmDialog && exportResult != null) {
        val res = exportResult!!
        val reminderDesc = reminderMinutes.takeIf { it > 0 }?.let { "提前 $it 分钟提醒" } ?: "不设置提醒"
        AlertDialog(
            onDismissRequest = { showSyncConfirmDialog = false },
            title = { Text("确认同步至系统日历") },
            text = {
                Text(
                    text = "将在本机创建或复用专属日历「${res.calendarName}」，清空该专属日历内旧课程后写入 ${res.events.size} 条日程（$reminderDesc）。\n\n绝不会修改或删除你的个人主日历。",
                    style = MaterialTheme.typography.bodyMedium.tabularNumbers(),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showSyncConfirmDialog = false
                        if (AcademicCalendarBridge.hasCalendarPermissions(context)) {
                            executeSync(res)
                        } else {
                            pendingAction = PendingCalendarAction.SYNC
                            calendarPermissionLauncher.launch(AcademicCalendarBridge.requiredCalendarPermissions)
                        }
                    },
                ) {
                    Text("确认写入")
                }
            },
            dismissButton = {
                TextButton(onClick = { showSyncConfirmDialog = false }) {
                    Text("取消")
                }
            },
        )
    }

    if (showClearConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showClearConfirmDialog = false },
            title = { Text("清除已同步的课表日历") },
            text = {
                Text(
                    text = "仅删除本应用创建的独立本地日历「UJS Box 课表」及其中的课程日程，不会影响你的任何其他日历。",
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearConfirmDialog = false
                        if (AcademicCalendarBridge.hasCalendarPermissions(context)) {
                            executeClear()
                        } else {
                            pendingAction = PendingCalendarAction.CLEAR
                            calendarPermissionLauncher.launch(AcademicCalendarBridge.requiredCalendarPermissions)
                        }
                    },
                ) {
                    Text("确认清除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirmDialog = false }) {
                    Text("取消")
                }
            },
        )
    }
}
