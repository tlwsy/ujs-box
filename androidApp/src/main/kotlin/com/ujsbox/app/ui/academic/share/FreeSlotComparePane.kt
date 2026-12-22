package com.ujsbox.app.ui.academic.share

import com.ujsbox.app.ui.QrScannerDialog

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ujsbox.app.R
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.feature.academic.AcademicUiState
import com.ujsbox.feature.academic.FreeSlotComparator
import com.ujsbox.feature.academic.MAX_SAVED_FRIENDS
import com.ujsbox.feature.academic.PeriodFreeSlotCell
import com.ujsbox.feature.academic.ShareDecodeResult
import com.ujsbox.feature.academic.SharePrivacyMode
import com.ujsbox.feature.academic.SharedTimetable
import com.ujsbox.feature.academic.TermCalendarConfig
import com.ujsbox.feature.academic.TimetableShareCodec
import com.ujsbox.feature.academic.WeekFreeSlotMatrix
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.ujsbox.app.ui.academic.components.*
import com.ujsbox.app.ui.academic.editors.*
import com.ujsbox.app.ui.academic.grades.*
import com.ujsbox.app.ui.academic.reminders.*
import com.ujsbox.app.ui.academic.timetable.*

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FreeSlotComparePane(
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
