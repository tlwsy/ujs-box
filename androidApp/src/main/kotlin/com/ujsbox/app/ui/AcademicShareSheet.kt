package com.ujsbox.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SheetValue
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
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
import com.ujsbox.feature.academic.FreeSlotComparator
import com.ujsbox.feature.academic.IcsCalendarExporter
import com.ujsbox.feature.academic.MAX_SAVED_FRIENDS
import com.ujsbox.feature.academic.PeriodFreeSlotCell
import com.ujsbox.feature.academic.ShareDecodeResult
import com.ujsbox.feature.academic.SharePrivacyMode
import com.ujsbox.feature.academic.SharedTimetable
import com.ujsbox.feature.academic.TermCalendarConfig
import com.ujsbox.feature.academic.TimetableShareCodec
import com.ujsbox.feature.academic.UjsAcademicCalendar
import com.ujsbox.feature.academic.WeekFreeSlotMatrix
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class AcademicEcosystemTab {
    CALENDAR,
    SHARE,
    COMPARE,
}

private enum class PendingCalendarAction {
    SYNC,
    CLEAR,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AcademicEcosystemSheet(
    content: AcademicUiState.Content,
    initialTab: AcademicEcosystemTab,
    onImportFriend: (shareCode: String, nicknameOverride: String?) -> Unit,
    onRenameFriend: (id: String, nickname: String) -> Unit,
    onRemoveFriend: (id: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    var activeTab by rememberSaveable { mutableStateOf(initialTab) }

    val termConfig = remember(content.selectedTerm, content.calendarState, content.effectiveHolidaySwaps) {
        val cal = content.calendarState ?: return@remember null
        TermCalendarConfig(
            termKey = UjsAcademicCalendar.termKeyFor(content.selectedTerm),
            firstMondayIso = cal.firstMondayIso,
            totalWeeks = cal.totalWeeks,
            source = cal.source,
            holidaySwaps = content.effectiveHolidaySwaps,
        )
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
                .imePadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = UjsSpacing.xl)
                .padding(bottom = UjsSpacing.xxl),
            verticalArrangement = Arrangement.spacedBy(UjsSpacing.lg),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                    Text(
                        text = "日历同步与空课分享",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = content.termLabel.ifBlank { content.selectedTerm.displayLabel },
                        style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Text("完成")
                }
            }

            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                val tabs = listOf(
                    AcademicEcosystemTab.CALENDAR to "日历同步",
                    AcademicEcosystemTab.SHARE to "分享课表",
                    AcademicEcosystemTab.COMPARE to "共同空课",
                )
                tabs.forEachIndexed { index, (tab, label) ->
                    SegmentedButton(
                        selected = activeTab == tab,
                        onClick = { activeTab = tab },
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = tabs.size),
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }

            if (termConfig == null) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = UjsRadius.cardShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "校历信息尚未就绪，请先刷新教务数据或校准本学期开学日期。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(UjsSpacing.lg),
                    )
                }
            } else {
                when (activeTab) {
                    AcademicEcosystemTab.CALENDAR -> CalendarExportPane(
                        content = content,
                        termConfig = termConfig,
                    )

                    AcademicEcosystemTab.SHARE -> ShareCodePane(
                        content = content,
                        termConfig = termConfig,
                    )

                    AcademicEcosystemTab.COMPARE -> FreeSlotComparePane(
                        content = content,
                        termConfig = termConfig,
                        onImportFriend = onImportFriend,
                        onRenameFriend = onRenameFriend,
                        onRemoveFriend = onRemoveFriend,
                    )
                }
            }
        }
    }
}

@Composable
private fun CalendarExportPane(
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

@Composable
private fun ShareCodePane(
    content: AcademicUiState.Content,
    termConfig: TermCalendarConfig,
) {
    val context = LocalContext.current
    var nickname by rememberSaveable { mutableStateOf("") }
    var busyOnly by rememberSaveable { mutableStateOf(true) }
    var copyFeedback by remember { mutableStateOf<String?>(null) }

    val privacyMode = if (busyOnly) SharePrivacyMode.BUSY_ONLY else SharePrivacyMode.FULL

    val shareCode by produceState(
        initialValue = "",
        nickname,
        content.selectedTerm,
        content.termLabel,
        content.courses,
        termConfig,
        content.overlay,
        privacyMode,
    ) {
        value = withContext(Dispatchers.Default) {
            TimetableShareCodec.encode(
                nickname = nickname,
                term = content.selectedTerm,
                termLabel = content.termLabel.ifBlank { content.selectedTerm.displayLabel },
                courses = content.courses,
                termConfig = termConfig,
                overlay = content.overlay,
                privacyMode = privacyMode,
            )
        }
    }

    val qrBitmap by produceState<Bitmap?>(initialValue = null, shareCode) {
        value = if (shareCode.isNotEmpty() && shareCode.length <= 2200) {
            withContext(Dispatchers.Default) { generateQrBitmap(shareCode, sizePx = 560) }
        } else {
            null
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.md)) {
        OutlinedTextField(
            value = nickname,
            onValueChange = { if (it.length <= 24) nickname = it },
            label = { Text("显示昵称（选填，默认“同学”）") },
            placeholder = { Text("例如：302室友、小明") },
            supportingText = { Text("请勿填写学号、手机号等私人信息；分享码仅编码不加密。") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer,
            shape = UjsRadius.cardShape,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .toggleable(value = busyOnly, role = Role.Switch, onValueChange = { busyOnly = it })
                    .defaultMinSize(minHeight = UjsTouchTarget.minimum)
                    .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.md),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md),
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                    Text(
                        text = "隐私仅看空课模式（推荐）",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = if (busyOnly) {
                            "彻底剔除课程名称、教室、教师与备注，仅保留占用节次，适合约饭、约球与小组讨论。"
                        } else {
                            "完整模式将包含课名与教室，仍严格不含学号、教师、成绩、学分与个人备注。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = busyOnly, onCheckedChange = null)
            }
        }

        if (shareCode.isEmpty()) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                shape = UjsRadius.cardShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "当前课表日程超出单条分享码容量上限，请开启「隐私仅看空课模式」或精简多余自定义日程后重试。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(UjsSpacing.lg),
                )
            }
        } else {
            // Local QR code card (zero network upload)
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = UjsRadius.cardShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(UjsSpacing.lg),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                ) {
                    if (qrBitmap != null) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerLowest,
                            shape = UjsRadius.cardShape,
                        ) {
                            Image(
                                bitmap = qrBitmap!!.asImageBitmap(),
                                contentDescription = "课表分享二维码",
                                modifier = Modifier
                                    .size(200.dp)
                                    .padding(UjsSpacing.sm),
                            )
                        }
                        Text(
                            text = "本机离线生成 · 好友在「共同空课」扫码或粘贴口令即可导入",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    } else {
                        Text(
                            text = "分享码较长（${shareCode.length} 字符），已省略二维码，请直接复制口令发送给好友。",
                            style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }

                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = UjsRadius.smallShape,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = shareCode,
                            style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(UjsSpacing.md),
                        )
                    }
                }
            }

            copyFeedback?.let { feedback ->
                Text(
                    text = feedback,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            ) {
                Button(
                    onClick = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        if (clipboard != null) {
                            clipboard.setPrimaryClip(ClipData.newPlainText("UJS Box 课表分享码", shareCode))
                            copyFeedback = "已复制课表分享码，可直接发给微信/QQ 好友。"
                        } else {
                            copyFeedback = "无法访问系统剪贴板，请改用「分享口令」。"
                        }
                    },
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_content_copy),
                        contentDescription = stringResource(R.string.cd_copy_share_code),
                        modifier = Modifier.size(UjsSpacing.xl),
                    )
                    Spacer(modifier = Modifier.width(UjsSpacing.xs))
                    Text("复制分享码")
                }

                FilledTonalButton(
                    onClick = {
                        val modeLabel = if (busyOnly) "仅忙闲空课" else "完整课表"
                        val label = nickname.trim().ifBlank { "同学" }
                        val message = "【UJS Box 课表分享 · $modeLabel】$label 的课表（复制整段到 UJS Box 共同空课即可导入）：\n$shareCode"
                        AcademicCalendarBridge.sharePlainText(
                            context = context,
                            subject = "UJS Box 课表分享",
                            text = message,
                        ).onFailure {
                            copyFeedback = "拉起系统分享失败，请直接点击「复制分享码」。"
                        }
                    },
                    shape = UjsRadius.capsuleShape,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_share),
                        contentDescription = null,
                        modifier = Modifier.size(UjsSpacing.xl),
                    )
                    Spacer(modifier = Modifier.width(UjsSpacing.xs))
                    Text("分享口令")
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FreeSlotComparePane(
    content: AcademicUiState.Content,
    termConfig: TermCalendarConfig,
    onImportFriend: (shareCode: String, nicknameOverride: String?) -> Unit,
    onRenameFriend: (id: String, nickname: String) -> Unit,
    onRemoveFriend: (id: String) -> Unit,
) {
    val context = LocalContext.current
    val semantic = LocalUjsSemanticColors.current

    var compareWeek by rememberSaveable(content.selectedWeek) { mutableIntStateOf(content.selectedWeek.coerceIn(1, 30)) }
    var excludedFriendIds by remember { mutableStateOf(setOf<String>()) }
    var showImportForm by remember { mutableStateOf(false) }
    var showQrScanner by remember { mutableStateOf(false) }
    var shareCodeDraft by remember { mutableStateOf("") }
    var nicknameOverrideDraft by remember { mutableStateOf("") }
    var renamingFriend by remember { mutableStateOf<SharedTimetable?>(null) }
    var renameDraft by remember { mutableStateOf("") }
    var selectedCellKey by remember { mutableStateOf<Pair<Int, Int>?>(null) }

    val friends = content.friendTimetables
    val activeFriendIds = remember(friends, excludedFriendIds) {
        friends.map { it.id }.filterNot { it in excludedFriendIds }
    }

    val matrix by produceState<WeekFreeSlotMatrix?>(
        initialValue = null,
        content.courses,
        termConfig,
        content.overlay,
        content.exams,
        content.displayPrefs,
        friends,
        compareWeek,
        activeFriendIds,
    ) {
        value = withContext(Dispatchers.Default) {
            FreeSlotComparator.compareWeek(
                selfNickname = "我",
                courses = content.courses,
                termConfig = termConfig,
                overlay = content.overlay,
                exams = content.exams,
                displayPrefs = content.displayPrefs,
                friends = if (activeFriendIds.isEmpty()) emptyList() else friends,
                week = compareWeek,
                selectedFriendIds = activeFriendIds,
            )
        }
    }

    val decodePreview = remember(shareCodeDraft) {
        if (shareCodeDraft.isBlank()) null else TimetableShareCodec.decode(shareCodeDraft)
    }

    Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.md)) {
        // Saved friends header & controls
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
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_group),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(UjsSpacing.xl),
                        )
                        Text(
                            text = "已导入好友（${friends.size}/$MAX_SAVED_FRIENDS）",
                            style = MaterialTheme.typography.titleSmall.tabularNumbers(),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    FilledTonalButton(
                        onClick = { showImportForm = !showImportForm },
                        enabled = friends.size < MAX_SAVED_FRIENDS || showImportForm,
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier.defaultMinSize(minHeight = UjsTouchTarget.minimum),
                    ) {
                        Text(if (showImportForm) "收起导入" else "导入好友")
                    }
                }

                if (friends.isEmpty()) {
                    Text(
                        text = "尚未导入好友课表。点击「导入好友」粘贴对方分享的 UJSKB1 口令或扫码，即可一眼看出本周全员共同空闲时段。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                        friends.forEach { friend ->
                            val selected = friend.id !in excludedFriendIds
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                            ) {
                                FilterChip(
                                    selected = selected,
                                    onClick = {
                                        excludedFriendIds = if (selected) {
                                            excludedFriendIds + friend.id
                                        } else {
                                            excludedFriendIds - friend.id
                                        }
                                    },
                                    label = {
                                        val modeTag = if (friend.privacyMode == SharePrivacyMode.BUSY_ONLY) "仅忙闲" else "完整"
                                        Text(
                                            text = "${friend.nickname} · $modeTag",
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                                )
                                IconButton(
                                    onClick = {
                                        renamingFriend = friend
                                        renameDraft = friend.nickname
                                    },
                                    modifier = Modifier.defaultMinSize(
                                        minWidth = UjsTouchTarget.minimum,
                                        minHeight = UjsTouchTarget.minimum,
                                    ),
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_edit),
                                        contentDescription = "重命名 ${friend.nickname}",
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        excludedFriendIds = excludedFriendIds - friend.id
                                        onRemoveFriend(friend.id)
                                    },
                                    modifier = Modifier.defaultMinSize(
                                        minWidth = UjsTouchTarget.minimum,
                                        minHeight = UjsTouchTarget.minimum,
                                    ),
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_delete),
                                        contentDescription = "移除 ${friend.nickname}",
                                        tint = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Inline import panel
        if (showImportForm) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = UjsRadius.cardShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(UjsSpacing.lg),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                ) {
                    Text(
                        text = "导入好友课表口令",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    OutlinedTextField(
                        value = shareCodeDraft,
                        onValueChange = { shareCodeDraft = it },
                        label = { Text("粘贴 UJSKB1:... 分享码或整段聊天文本") },
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                    ) {
                        OutlinedButton(
                            onClick = {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                val pasted = clipboard?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
                                if (!pasted.isNullOrBlank()) {
                                    shareCodeDraft = pasted
                                }
                            },
                            shape = UjsRadius.capsuleShape,
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Text("粘贴剪贴板")
                        }
                        FilledTonalButton(
                            onClick = { showQrScanner = true },
                            shape = UjsRadius.capsuleShape,
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_qr_code_scanner),
                                contentDescription = stringResource(R.string.cd_scan_qr),
                                modifier = Modifier.size(UjsSpacing.xl),
                            )
                            Spacer(modifier = Modifier.width(UjsSpacing.xs))
                            Text("扫码导入")
                        }
                    }

                    when (val preview = decodePreview) {
                        is ShareDecodeResult.Success -> {
                            val t = preview.timetable
                            val modeLabel = if (t.privacyMode == SharePrivacyMode.BUSY_ONLY) "仅忙闲隐私模式" else "完整课表模式"
                            Surface(
                                color = semantic.successContainer,
                                shape = UjsRadius.smallShape,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = "识别成功：${t.nickname} · ${t.termLabel} · $modeLabel（${t.slots.size} 条课程槽）",
                                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                                    color = semantic.onSuccessContainer,
                                    modifier = Modifier.padding(UjsSpacing.md),
                                )
                            }
                            OutlinedTextField(
                                value = nicknameOverrideDraft,
                                onValueChange = { if (it.length <= 24) nicknameOverrideDraft = it },
                                label = { Text("自定义备注名（选填，留空沿用「${t.nickname}」）") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Button(
                                onClick = {
                                    onImportFriend(
                                        shareCodeDraft,
                                        nicknameOverrideDraft.trim().takeIf { it.isNotEmpty() },
                                    )
                                    shareCodeDraft = ""
                                    nicknameOverrideDraft = ""
                                    showImportForm = false
                                },
                                shape = UjsRadius.capsuleShape,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                            ) {
                                Text("确认导入并对比空课")
                            }
                        }

                        is ShareDecodeResult.Failure -> {
                            Surface(
                                color = MaterialTheme.colorScheme.errorContainer,
                                shape = UjsRadius.smallShape,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = preview.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.padding(UjsSpacing.md),
                                )
                            }
                        }

                        null -> Unit
                    }
                }
            }
        }

        // Week switcher for comparison
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = { if (compareWeek > 1) compareWeek-- },
                enabled = compareWeek > 1,
                modifier = Modifier.defaultMinSize(
                    minWidth = UjsTouchTarget.minimum,
                    minHeight = UjsTouchTarget.minimum,
                ),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_chevron_left),
                    contentDescription = stringResource(R.string.cd_previous_week),
                )
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = "第 $compareWeek 周共同空课",
                    style = MaterialTheme.typography.titleMedium.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                matrix?.let { m ->
                    Text(
                        text = "参与对比 ${m.participants.size} 人 · 全员共空 ${m.totalAllFreeSlots} 节",
                        style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            IconButton(
                onClick = { if (compareWeek < 30) compareWeek++ },
                enabled = compareWeek < 30,
                modifier = Modifier.defaultMinSize(
                    minWidth = UjsTouchTarget.minimum,
                    minHeight = UjsTouchTarget.minimum,
                ),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_chevron_right),
                    contentDescription = stringResource(R.string.cd_next_week),
                )
            }
        }

        matrix?.let { m ->
            if (m.commonFreeBlocks.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                    Text(
                        text = "推荐共同空闲时段",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                        verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                    ) {
                        m.commonFreeBlocks.take(10).forEach { block ->
                            Surface(
                                color = semantic.successContainer,
                                contentColor = semantic.onSuccessContainer,
                                shape = UjsRadius.capsuleShape,
                            ) {
                                Text(
                                    text = "${block.dayLabel} ${block.periodLabel}",
                                    style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                                    modifier = Modifier.padding(horizontal = UjsSpacing.md, vertical = UjsSpacing.xs),
                                )
                            }
                        }
                    }
                }
            }

            // Selected cell detail inspector
            val inspectedCell: PeriodFreeSlotCell? = selectedCellKey?.let { (wd, p) ->
                m.days.firstOrNull { it.weekday == wd }?.cells?.firstOrNull { it.period == p }
            }
            inspectedCell?.let { cell ->
                val daySummary = m.days.firstOrNull { it.weekday == cell.weekday }
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = UjsRadius.cardShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(UjsSpacing.md),
                        verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "${daySummary?.dayLabel ?: "周${cell.weekday}"}（${daySummary?.dateLabel.orEmpty()}）第 ${cell.period} 节",
                                style = MaterialTheme.typography.titleSmall.tabularNumbers(),
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = if (cell.isAllFree) "全员空闲" else "${cell.busyCount}/${cell.totalParticipants} 人有课",
                                style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                                color = if (cell.isAllFree) semantic.onSuccessContainer else MaterialTheme.colorScheme.primary,
                            )
                        }
                        if (cell.freeNames.isNotEmpty()) {
                            Text(
                                text = "空闲：${cell.freeNames.joinToString("、")}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        if (cell.busyDetails.isNotEmpty()) {
                            HorizontalDivider(modifier = Modifier.padding(vertical = UjsSpacing.xs))
                            cell.busyDetails.forEach { detail ->
                                val detailText = if (detail.title != null) {
                                    listOfNotNull(detail.title, detail.room?.takeIf { it.isNotBlank() }).joinToString(" · ")
                                } else {
                                    "有课（仅忙闲模式）"
                                }
                                Text(
                                    text = "${detail.nickname}：$detailText",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }

            // 7x11 free-slot matrix with horizontally scrollable accessible touch targets (>= 48dp)
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = UjsRadius.cardShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                val hScroll = rememberScrollState()
                Column(
                    modifier = Modifier
                        .horizontalScroll(hScroll)
                        .padding(UjsSpacing.md),
                    verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                ) {
                    // Header row
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                    ) {
                        Box(modifier = Modifier.width(32.dp))
                        m.days.forEach { day ->
                            Column(
                                modifier = Modifier.width(UjsTouchTarget.minimum),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    text = day.dayLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = day.dateLabel,
                                    style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    // 11 period rows
                    for (period in 1..11) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                        ) {
                            Text(
                                text = "$period",
                                style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.width(32.dp),
                            )
                            m.days.forEach { day ->
                                val cell = day.cells.firstOrNull { it.period == period }
                                val isSelected = selectedCellKey == (day.weekday to period)
                                val bgColor = when {
                                    cell == null -> MaterialTheme.colorScheme.surfaceContainerHigh
                                    cell.isAllFree -> semantic.successContainer
                                    cell.busyCount < cell.totalParticipants -> MaterialTheme.colorScheme.surfaceContainerHigh
                                    else -> MaterialTheme.colorScheme.surfaceContainerHighest
                                }
                                val fgColor = when {
                                    cell == null -> MaterialTheme.colorScheme.onSurfaceVariant
                                    cell.isAllFree -> semantic.onSuccessContainer
                                    cell.busyCount < cell.totalParticipants -> MaterialTheme.colorScheme.onSurface
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                                }
                                Surface(
                                    color = bgColor,
                                    contentColor = fgColor,
                                    shape = UjsRadius.smallShape,
                                    border = if (isSelected) {
                                        BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
                                    } else {
                                        null
                                    },
                                    modifier = Modifier
                                        .size(UjsTouchTarget.minimum)
                                        .clickable {
                                            selectedCellKey = day.weekday to period
                                        },
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        val cellLabel = when {
                                            cell == null -> "-"
                                            cell.isAllFree -> "空"
                                            else -> "${cell.busyCount}忙"
                                        }
                                        Text(
                                            text = cellLabel,
                                            style = MaterialTheme.typography.labelSmall.tabularNumbers().copy(
                                                fontWeight = if (cell?.isAllFree == true) FontWeight.SemiBold else FontWeight.Normal,
                                            ),
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showQrScanner) {
        QrScannerDialog(
            title = "扫描好友课表码",
            hint = "将镜头对准好友分享的 UJS Box 课表二维码，或从相册选择二维码截图。",
            onScanned = { raw ->
                showQrScanner = false
                shareCodeDraft = raw
            },
            onDismiss = { showQrScanner = false },
        )
    }

    renamingFriend?.let { friend ->
        AlertDialog(
            onDismissRequest = { renamingFriend = null },
            title = { Text("修改好友备注名") },
            text = {
                OutlinedTextField(
                    value = renameDraft,
                    onValueChange = { if (it.length <= 24) renameDraft = it },
                    label = { Text("备注名") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val cleaned = renameDraft.trim()
                        if (cleaned.isNotEmpty()) {
                            onRenameFriend(friend.id, cleaned)
                        }
                        renamingFriend = null
                    },
                    enabled = renameDraft.trim().isNotEmpty(),
                ) {
                    Text("保存")
                }
            },
            dismissButton = {
                TextButton(onClick = { renamingFriend = null }) {
                    Text("取消")
                }
            },
        )
    }
}

private fun generateQrBitmap(content: String, sizePx: Int): Bitmap? = runCatching {
    val hints = mapOf(
        EncodeHintType.CHARACTER_SET to "UTF-8",
        EncodeHintType.MARGIN to 1,
    )
    val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
    val width = matrix.width
    val height = matrix.height
    val pixels = IntArray(width * height)
    for (y in 0 until height) {
        val offset = y * width
        for (x in 0 until width) {
            pixels[offset + x] = if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE
        }
    }
    Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
        setPixels(pixels, 0, width, 0, 0, width, height)
    }
}.getOrNull()
